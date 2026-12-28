import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Settings:
    service_token: str
    model_dir: str
    model_version: str
    max_image_bytes: int
    min_face_px: int
    min_sharpness: float
    min_brightness: float
    max_brightness: float
    # Face samples captured through the dashboard; same layout dataset.py uses (dataset/<code>_<name>/)
    dataset_dir: str = "../dataset"
    min_samples_per_student: int = 5
    # A 2 MB file can decode to a huge image; detection time grows with the pixel count.
    max_image_pixels: int = 20_000_000
    # Empty: face samples and model files are stored unencrypted (see face_crypto.py).
    face_data_key: str = ""
    # Photos checked at the same time. More than one per processor core does not help.
    workers: int = 1
    # Java stops waiting after 5 seconds, so a photo that waited this long is not checked any more.
    max_wait_seconds: float = 4.0
    # How long saving or deleting a face sample waits for a training run before it is refused.
    store_wait_seconds: float = 2.0

    @staticmethod
    def from_env() -> "Settings":
        return Settings(
            service_token=os.environ.get("RECOGNITION_SERVICE_TOKEN", ""),
            # Same layout trainer.py writes: trainer/trainer.yml, labels.json, label_codes.json
            model_dir=os.environ.get("MODEL_DIR", "../trainer"),
            model_version=os.environ.get("MODEL_VERSION", "lbph-baseline"),
            max_image_bytes=int(os.environ.get("MAX_IMAGE_BYTES", str(2 * 1024 * 1024))),
            min_face_px=int(os.environ.get("MIN_FACE_PX", "80")),
            min_sharpness=float(os.environ.get("MIN_SHARPNESS", "30")),
            min_brightness=float(os.environ.get("MIN_BRIGHTNESS", "40")),
            max_brightness=float(os.environ.get("MAX_BRIGHTNESS", "220")),
            dataset_dir=os.environ.get("DATASET_DIR", "../dataset"),
            min_samples_per_student=int(os.environ.get("MIN_SAMPLES_PER_STUDENT", "5")),
            max_image_pixels=int(os.environ.get("MAX_IMAGE_PIXELS", "20000000")),
            face_data_key=os.environ.get("FACE_DATA_KEY", ""),
            workers=int(os.environ.get("RECOGNITION_WORKERS") or min(os.cpu_count() or 1, 4)),
        )
