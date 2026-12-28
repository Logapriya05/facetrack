"""Optional encryption of face samples and model files on disk (FACE_DATA_KEY).

It protects copies of the folders: a backup, a synced or lost disk, a shared volume. It does not protect against someone who can
also read the key, so keep .env away from those copies. If the key is lost, the samples cannot be recovered: enroll again.

    python -m app.face_crypto new-key
    python -m app.face_crypto encrypt ../dataset     # existing .jpg/.png samples -> .enc (needs FACE_DATA_KEY)
    python -m app.face_crypto decrypt ../dataset     # and back, e.g. to use trainer.py
"""
import argparse
import os
import sys
from typing import Optional

from cryptography.fernet import Fernet, InvalidToken

SUFFIX = ".enc"
IMAGES = (".jpg", ".png")


class FaceDataLocked(Exception):
    """The file is encrypted and the key is missing or wrong."""


def is_sample(name: str) -> bool:
    return name.lower().removesuffix(SUFFIX).endswith(IMAGES)


class FaceCrypto:
    def __init__(self, key: str = ""):
        try:
            self._fernet: Optional[Fernet] = Fernet(key) if key else None
        except ValueError as e:
            raise RuntimeError("FACE_DATA_KEY is not valid; create one with: python -m app.face_crypto new-key") from e

    @property
    def suffix(self) -> str:
        """Added to the name of every file written."""
        return SUFFIX if self._fernet else ""

    def write(self, path: str, data: bytes) -> str:
        """Writes atomically and returns the real path (path + suffix)."""
        path += self.suffix
        tmp = path + ".tmp"
        with open(tmp, "wb") as f:
            f.write(self._fernet.encrypt(data) if self._fernet else data)
        os.replace(tmp, path)
        return path

    def read(self, path: str) -> bytes:
        """Reads plain and encrypted files, so both can sit side by side."""
        with open(path, "rb") as f:
            data = f.read()
        if not path.endswith(SUFFIX):
            return data
        if not self._fernet:
            raise FaceDataLocked("encrypted face data but no FACE_DATA_KEY")
        try:
            return self._fernet.decrypt(data)
        except InvalidToken as e:
            raise FaceDataLocked("FACE_DATA_KEY does not match the stored face data") from e


def convert(root: str, source: FaceCrypto, target: FaceCrypto) -> int:
    """Rewrites every sample in the target form. An original is deleted only after its replacement reads back equal."""
    count = 0
    for folder, _, files in os.walk(root):
        for name in files:
            if not is_sample(name) or name.endswith(SUFFIX) == bool(target.suffix):
                continue
            old = os.path.join(folder, name)
            data = source.read(old)
            new = target.write(old.removesuffix(SUFFIX), data)
            if target.read(new) != data:
                raise RuntimeError(f"verification failed in {folder}; the original was kept")
            os.remove(old)
            count += 1
    return count


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("action", choices=["new-key", "encrypt", "decrypt"])
    p.add_argument("folder", nargs="?")
    a = p.parse_args()
    if a.action == "new-key":
        print(Fernet.generate_key().decode())
        return
    key = os.environ.get("FACE_DATA_KEY", "")
    if not key or not a.folder or not os.path.isdir(a.folder):
        sys.exit("error: set FACE_DATA_KEY and give an existing folder")
    keyed, plain = FaceCrypto(key), FaceCrypto()
    try:
        n = convert(a.folder, keyed, keyed if a.action == "encrypt" else plain)
    except FaceDataLocked as e:
        sys.exit(f"error: {e}")
    print(f"{n} file(s) {a.action}ed")


if __name__ == "__main__":
    main()
