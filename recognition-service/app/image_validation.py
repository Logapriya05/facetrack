"""Input validation: type, size, dimensions and decodability. No image is written to disk or logged."""
from dataclasses import dataclass
from typing import Optional, Tuple

import cv2
import numpy as np

from .contract import ReasonCode

ALLOWED_CONTENT_TYPES = {"image/jpeg", "image/png"}
# Magic numbers, so a renamed/mislabelled file is still rejected.
_JPEG_MAGIC = b"\xff\xd8\xff"
_PNG_MAGIC = b"\x89PNG\r\n\x1a\n"


@dataclass
class ValidationResult:
    gray: Optional[np.ndarray] = None
    reason: Optional[ReasonCode] = None

    @property
    def ok(self) -> bool:
        return self.reason is None


def image_size(data: bytes) -> Optional[Tuple[int, int]]:
    """(width, height) from the PNG or JPEG header, read without decoding any pixels."""
    if data.startswith(_PNG_MAGIC):
        if len(data) < 24 or data[12:16] != b"IHDR":
            return None
        return int.from_bytes(data[16:20], "big"), int.from_bytes(data[20:24], "big")
    i = 2  # JPEG: walk the segments until a start-of-frame marker
    while i + 9 <= len(data):
        if data[i] != 0xFF:
            return None
        marker = data[i + 1]
        if marker == 0xFF:  # fill byte
            i += 1
            continue
        if 0xC0 <= marker <= 0xCF and marker not in (0xC4, 0xC8, 0xCC):
            return int.from_bytes(data[i + 7:i + 9], "big"), int.from_bytes(data[i + 5:i + 7], "big")
        i += 2 + int.from_bytes(data[i + 2:i + 4], "big")
    return None


def validate_image(data: bytes, content_type: Optional[str], max_bytes: int, max_pixels: int = 20_000_000) -> ValidationResult:
    if not data:
        return ValidationResult(reason=ReasonCode.EMPTY_FILE)
    if len(data) > max_bytes:
        return ValidationResult(reason=ReasonCode.TOO_LARGE)
    if content_type not in ALLOWED_CONTENT_TYPES:
        return ValidationResult(reason=ReasonCode.UNSUPPORTED_TYPE)
    if not (data.startswith(_JPEG_MAGIC) or data.startswith(_PNG_MAGIC)):
        return ValidationResult(reason=ReasonCode.UNSUPPORTED_TYPE)

    size = image_size(data)
    if size is None:
        return ValidationResult(reason=ReasonCode.UNDECODABLE)
    if size[0] * size[1] > max_pixels:
        return ValidationResult(reason=ReasonCode.BAD_DIMENSIONS)

    buf = np.frombuffer(data, dtype=np.uint8)
    img = cv2.imdecode(buf, cv2.IMREAD_GRAYSCALE)
    if img is None or img.size == 0:
        return ValidationResult(reason=ReasonCode.UNDECODABLE)
    return ValidationResult(gray=img)
