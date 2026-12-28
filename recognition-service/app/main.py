"""Internal recognition API. Not for browsers: every request needs the shared service token."""
import hmac
import json
import logging
import re
import time
from typing import List, Optional

from anyio import CapacityLimiter
from anyio.to_thread import run_sync
from fastapi import Depends, FastAPI, File, Form, Header, Request, UploadFile
from fastapi.responses import JSONResponse
from pydantic import BaseModel

from .config import Settings
from .contract import ErrorResponse, RecognitionResponse, RecognitionStatus
from .engine import ModelUnavailable, RecognitionEngine, haar_detector, load_lbph, load_model_version
from .enrollment import FaceStore, NotEnoughData, SampleResult, StoreBusy, valid_code
from .face_crypto import FaceCrypto, FaceDataLocked
from .image_validation import validate_image

log = logging.getLogger("recognition")


def build_engine(settings: Settings) -> RecognitionEngine:
    try:
        predictor, codes = load_lbph(settings.model_dir, FaceCrypto(settings.face_data_key))
        log.info("LBPH model loaded, version=%s labels=%d", settings.model_version, len(codes))
    except ModelUnavailable as e:
        # Start anyway so /health reports the problem; recognitions return 503.
        log.warning("LBPH model not loaded (%s); recognitions will return 503", e)
        predictor, codes = None, {}
    engine = RecognitionEngine(settings, haar_detector(), predictor, codes)
    engine.model_version = load_model_version(settings.model_dir, settings.model_version)
    return engine


def create_app(settings: Optional[Settings] = None, engine: Optional[RecognitionEngine] = None) -> FastAPI:
    settings = settings or Settings.from_env()
    if not settings.service_token:
        raise RuntimeError("RECOGNITION_SERVICE_TOKEN must be set")
    engine = engine or build_engine(settings)
    store = FaceStore(engine)
    workers = CapacityLimiter(max(settings.workers, 1))
    app = FastAPI(title="FaceTrack recognition service", version="1", docs_url=None, redoc_url=None, openapi_url=None)

    def require_token(x_internal_token: Optional[str] = Header(default=None)):
        if not x_internal_token or not hmac.compare_digest(x_internal_token, settings.service_token):
            raise _Unauthorized()

    @app.middleware("http")
    async def log_request(request: Request, call_next):
        started = time.perf_counter()
        response = await call_next(request)
        # The route template, not the URL: enrollment URLs contain student codes.
        route = request.scope.get("route")
        log.info("request", extra={"fields": {
            "requestId": _request_id(request.headers.get("x-request-id")), "method": request.method,
            "route": getattr(route, "path", "unmatched"), "httpStatus": response.status_code,
            "ms": int((time.perf_counter() - started) * 1000)}})
        return response

    @app.exception_handler(_Unauthorized)
    async def _unauthorized(_: Request, __: Exception):
        return JSONResponse(status_code=401, content=ErrorResponse(error="UNAUTHORIZED", detail="invalid service token").model_dump())

    @app.exception_handler(_Overloaded)
    async def _overloaded(_: Request, __: Exception):
        return JSONResponse(status_code=504, content=ErrorResponse(error="OVERLOADED", detail="too many photos are waiting").model_dump())

    @app.exception_handler(ModelUnavailable)
    async def _model_unavailable(_: Request, __: Exception):
        return JSONResponse(status_code=503, content=ErrorResponse(error="MODEL_UNAVAILABLE", detail="recognition model is not loaded").model_dump())

    @app.exception_handler(FaceDataLocked)
    async def _locked(_: Request, e: Exception):
        log.error("face data cannot be read: %s", e)
        return JSONResponse(status_code=503, content=ErrorResponse(error="FACE_DATA_LOCKED", detail="stored face data cannot be decrypted").model_dump())

    @app.exception_handler(StoreBusy)
    async def _busy(_: Request, __: Exception):
        return JSONResponse(status_code=409, content=ErrorResponse(error="TRAINING_IN_PROGRESS", detail="a training run is in progress").model_dump())

    @app.get("/internal/v1/health", dependencies=[Depends(require_token)])
    def health():
        return {"contractVersion": "1", "modelLoaded": engine.ready, "modelVersion": engine.model_version}

    @app.post("/internal/v1/recognitions", response_model=RecognitionResponse, dependencies=[Depends(require_token)])
    async def recognize(image: UploadFile = File(...), x_request_id: Optional[str] = Header(default=None)):
        started = time.perf_counter()
        data = await image.read(settings.max_image_bytes + 1)

        def check() -> RecognitionResponse:
            if time.perf_counter() - started > settings.max_wait_seconds:
                raise _Overloaded()
            checked = validate_image(data, image.content_type, settings.max_image_bytes, settings.max_image_pixels)
            if not checked.ok:
                return RecognitionResponse(status=RecognitionStatus.INVALID_IMAGE, reasonCode=checked.reason, modelVersion=engine.model_version)
            return engine.recognize(checked.gray)

        result = await run_sync(check, limiter=workers)  # the others wait in line
        result.requestId = _request_id(x_request_id)
        result.processingMs = int((time.perf_counter() - started) * 1000)
        log.info("recognition", extra={"fields": {
            "requestId": result.requestId, "status": result.status.value,
            "reason": result.reasonCode.value if result.reasonCode else None, "ms": result.processingMs}})
        return result

    # ---------------- enrollment (face samples + retraining) ----------------

    def _code(code: str) -> str:
        if not valid_code(code):
            raise _BadCode()
        return code

    @app.exception_handler(_BadCode)
    async def _bad_code(_: Request, __: Exception):
        return JSONResponse(status_code=400, content=ErrorResponse(error="INVALID_STUDENT_CODE", detail="invalid student code").model_dump())

    @app.post("/internal/v1/enrollments/{student_code}/samples", dependencies=[Depends(require_token)])
    async def add_sample(student_code: str, image: UploadFile = File(...), display_name: str = Form(default="student")):
        code = _code(student_code)
        data = await image.read(settings.max_image_bytes + 1)

        def save():
            checked = validate_image(data, image.content_type, settings.max_image_bytes, settings.max_image_pixels)
            if not checked.ok:
                return SampleResult("INVALID_IMAGE", checked.reason, store.sample_count(code))
            return store.add_sample(code, display_name, checked.gray)

        # In a worker thread: this can wait for the face store, and the event loop must stay free for check-ins.
        r = await run_sync(save)
        log.info("enrollment sample", extra={"fields": {"status": r.status}})  # never the image or the student
        return {"contractVersion": "1", "studentCode": code, "status": r.status,
                "reasonCode": r.reason.value if r.reason else None, "sampleCount": r.sample_count}

    @app.get("/internal/v1/enrollments/{student_code}", dependencies=[Depends(require_token)])
    def enrollment(student_code: str):
        code = _code(student_code)
        return {"contractVersion": "1", "studentCode": code, "sampleCount": store.sample_count(code)}

    @app.delete("/internal/v1/enrollments/{student_code}", dependencies=[Depends(require_token)])
    def delete_enrollment(student_code: str):
        code = _code(student_code)
        n, in_model = store.delete(code)
        log.info("enrollment deleted", extra={"fields": {"samples": n}})
        return {"contractVersion": "1", "studentCode": code, "deletedSamples": n, "stillInModel": in_model}

    @app.post("/internal/v1/model/training", dependencies=[Depends(require_token)])
    def train(request: TrainingRequest):
        try:
            r = store.train(set(request.studentCodes), request.unloadIfEmpty)
        except NotEnoughData as e:
            return JSONResponse(status_code=409, content=ErrorResponse(error="NOT_ENOUGH_DATA", detail=str(e)).model_dump())
        log.info("model retrained", extra={"fields": {
            "modelVersion": r.model_version, "identities": r.identities, "samples": r.samples}})
        return {"contractVersion": "1", "modelVersion": r.model_version, "identities": r.identities,
                "samples": r.samples, "skippedStudentCodes": r.skipped_student_codes}

    return app


class TrainingRequest(BaseModel):
    studentCodes: List[str]  # students with consent; every other folder is ignored
    unloadIfEmpty: bool = False


class _BadCode(Exception):
    pass


class _Overloaded(Exception):
    """The photo waited so long that nobody is waiting for the answer any more."""


class _Unauthorized(Exception):
    pass


def _request_id(value: Optional[str]) -> Optional[str]:
    """Only a plain id is logged or echoed, so a header cannot inject text into the logs."""
    return value if value and re.fullmatch(r"[A-Za-z0-9._-]{1,64}", value) else None


class JsonFormatter(logging.Formatter):
    """One JSON object per line. Values passed as extra={"fields": {...}} become top-level keys."""

    def format(self, record: logging.LogRecord) -> str:
        entry = {"time": self.formatTime(record, "%Y-%m-%dT%H:%M:%S%z"), "level": record.levelname,
                 "logger": record.name, "message": record.getMessage(), **getattr(record, "fields", {})}
        if record.exc_info:
            entry["exception"] = self.formatException(record.exc_info)
        return json.dumps(entry)


def app_factory() -> FastAPI:  # used by uvicorn --factory
    handler = logging.StreamHandler()
    handler.setFormatter(JsonFormatter())
    logging.basicConfig(level=logging.INFO, handlers=[handler])
    # uvicorn's own access log prints full URLs, which contain student codes; log_request replaces it.
    logging.getLogger("uvicorn.access").disabled = True
    return create_app()
