"""Versioned internal recognition contract (v1).

The service returns *candidate evidence only*. It never decides whether
attendance is accepted: the Java backend applies the threshold policy,
session, enrollment and duplicate checks.

The response never contains file paths, images, face crops or LBPH
histograms.
"""
from enum import Enum
from typing import Optional

from pydantic import BaseModel

CONTRACT_VERSION = "1"


class RecognitionStatus(str, Enum):
    MATCH_CANDIDATE = "MATCH_CANDIDATE"  # one face found, LBPH returned a mapped label
    NO_CANDIDATE = "NO_CANDIDATE"  # one face found, but the label has no student mapping
    NO_FACE = "NO_FACE"
    MULTIPLE_FACES = "MULTIPLE_FACES"
    POOR_QUALITY = "POOR_QUALITY"
    INVALID_IMAGE = "INVALID_IMAGE"


class Quality(str, Enum):
    ACCEPTABLE = "ACCEPTABLE"
    POOR = "POOR"
    UNKNOWN = "UNKNOWN"


class ReasonCode(str, Enum):
    UNSUPPORTED_TYPE = "UNSUPPORTED_TYPE"
    TOO_LARGE = "TOO_LARGE"
    EMPTY_FILE = "EMPTY_FILE"
    UNDECODABLE = "UNDECODABLE"
    BAD_DIMENSIONS = "BAD_DIMENSIONS"
    FACE_TOO_SMALL = "FACE_TOO_SMALL"
    TOO_BLURRY = "TOO_BLURRY"
    TOO_DARK = "TOO_DARK"
    TOO_BRIGHT = "TOO_BRIGHT"
    LABEL_NOT_MAPPED = "LABEL_NOT_MAPPED"


class RecognitionResponse(BaseModel):
    contractVersion: str = CONTRACT_VERSION
    requestId: Optional[str] = None
    status: RecognitionStatus
    candidateStudentId: Optional[str] = None
    distance: Optional[float] = None
    modelVersion: Optional[str] = None
    quality: Quality = Quality.UNKNOWN
    reasonCode: Optional[ReasonCode] = None
    faceCount: int = 0
    processingMs: int = 0


class ErrorResponse(BaseModel):
    contractVersion: str = CONTRACT_VERSION
    error: str
    detail: str
