"""Draws cartoon faces that the Haar cascade detects, so tests and CI never need a photo of a real person.

    python synthetic_face.py --out <folder>     # writes known_1.png .. known_6.png and stranger.png
"""
import argparse
import os

import cv2
import numpy as np


def draw_face(person: int, shot: int = 0, size: int = 480) -> np.ndarray:
    """Grey image of one drawn face. `person` changes the features, `shot` only the noise and a small shift."""
    look = np.random.default_rng(person)
    noise = np.random.default_rng(1000 * person + shot)
    img = np.full((size, size), 90, np.uint8)
    cx, cy = size // 2 + int(noise.integers(-6, 7)), size // 2 + int(noise.integers(-6, 7))
    eye_dx, brow = int(look.integers(42, 50)), int(look.integers(7, 14))
    mouth_w, nose_w = int(look.integers(28, 46)), int(look.integers(8, 16))

    cv2.ellipse(img, (cx, cy), (105, 140), 0, 0, 360, 200, -1)  # head
    cv2.ellipse(img, (cx, cy - 95), (108, 60), 0, 180, 360, int(look.integers(30, 80)), -1)  # hair
    for side in (-1, 1):
        ex = cx + side * eye_dx
        cv2.ellipse(img, (ex, cy - 28), (30, 20), 0, 0, 360, 130, -1)  # eye socket
        cv2.ellipse(img, (ex, cy - 25), (20, 10), 0, 0, 360, 235, -1)
        cv2.circle(img, (ex, cy - 25), 9, 25, -1)
        cv2.line(img, (ex - 26, cy - 52), (ex + 26, cy - 52), 50, brow)
    cv2.line(img, (cx, cy - 20), (cx, cy + 25), 225, nose_w)  # nose bridge is brighter than the eyes
    cv2.ellipse(img, (cx, cy + 32), (nose_w + 8, 7), 0, 0, 360, 140, -1)
    cv2.ellipse(img, (cx, cy + 75), (mouth_w, 11), 0, 0, 360, 80, -1)
    img = cv2.GaussianBlur(img, (9, 9), 0)
    # LBPH compares fine texture, so each person gets their own stripe direction.
    y, x = np.mgrid[0:size, 0:size]
    angle = person * np.pi / 5
    stripes = 10 * np.sin((x * np.cos(angle) + y * np.sin(angle)) * 2 * np.pi / 8)
    return (img + stripes + noise.normal(0, 1, img.shape)).clip(0, 255).astype(np.uint8)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--out", required=True)
    out = p.parse_args().out
    os.makedirs(out, exist_ok=True)
    for shot in range(1, 7):
        cv2.imwrite(os.path.join(out, f"known_{shot}.png"), draw_face(1, shot))
    cv2.imwrite(os.path.join(out, "stranger.png"), draw_face(2))


if __name__ == "__main__":
    main()
