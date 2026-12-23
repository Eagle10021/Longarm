"""Wallpapers for the Longarm app: lists the pictures in the configured folders, sets one, and stores uploads."""
import hashlib
import os
import pathlib
import re
import shutil
import subprocess
import threading

PICTURES = (".jpg", ".jpeg", ".png", ".webp")
MAX_PICTURES = 5000
UPLOADS = "Longarm uploads"  # made inside the first folder
MAX_UPLOAD_BYTES = 40 * 1024 * 1024
CACHE = pathlib.Path(os.environ.get("XDG_CACHE_HOME", pathlib.Path.home() / ".cache")) / "longarm/wallpapers"
PLASMA = "plasma-apply-wallpaperimage"


def _kind(start):
    """The file extension for a picture's first bytes, or None if it isn't a supported picture."""
    if start.startswith(b"\xff\xd8\xff"):
        return ".jpg"
    if start.startswith(b"\x89PNG\r\n\x1a\n"):
        return ".png"
    if start[:4] == b"RIFF" and start[8:12] == b"WEBP":
        return ".webp"
    return None


class Wallpapers:
    """
    Settings: wallpaper_folders lists the folders; uploads get a folder of their own inside the first. wallpaper_command is run
    with a picture's path to set it, and without one to print the current picture. Without a command, Plasma's is used.
    """

    def __init__(self, config):
        self.config = config
        self._listed = {}
        self._thumb_lock = threading.Lock()  # one at a time: a phone asks for many together

    def _folders(self):
        return [pathlib.Path(os.path.expanduser(f)) for f in self.config.get("wallpaper_folders") or []]

    def available(self):
        return bool(self._folders()) and bool(self.config.get("wallpaper_command") or shutil.which(PLASMA))

    def _pictures(self):
        """{id: path}. The id is made from the path, so a phone can only name pictures that were listed."""
        found = {}
        for folder in self._folders():
            for root, folders, names in os.walk(folder):
                folders[:] = sorted(f for f in folders if not f.startswith("."))
                for name in sorted(names, key=str.lower):
                    if name.lower().endswith(PICTURES) and not name.startswith("."):
                        path = pathlib.Path(root) / name
                        found[hashlib.sha256(os.fsencode(path)).hexdigest()[:20]] = path
                        if len(found) >= MAX_PICTURES:
                            return found
        return found

    def _path(self, picture):
        """Where a listed picture is, or None. The folders are only read again for one that isn't known yet."""
        if picture not in self._listed:
            self._listed = self._pictures()
        path = self._listed.get(picture)
        return path if path and path.is_file() else None

    def _command(self, *args):
        command = [os.path.expanduser(part) for part in self.config.get("wallpaper_command") or []]
        if not command:
            if not args:
                return None
            command = [PLASMA]
        try:
            done = subprocess.run([*command, *args], capture_output=True, text=True, timeout=20, check=False)
        except (OSError, subprocess.TimeoutExpired):
            return None
        return done.stdout.strip() if done.returncode == 0 else None

    def listing(self):
        current = self._command() or ""
        self._listed = self._pictures()
        return {"wallpapers": [{"id": i, "name": path.stem, "folder": path.parent.name, "current": str(path) == current}
                               for i, path in self._listed.items()]}

    def thumbnail(self, picture):
        """A small JPEG as bytes, or None."""
        path = self._path(picture)
        if path is None:
            return None
        try:
            small = CACHE / f"{picture}-{int(path.stat().st_mtime)}.jpg"
            with self._thumb_lock:
                if not small.exists():
                    CACHE.mkdir(parents=True, exist_ok=True)
                    partial = small.with_suffix(".part.jpg")
                    subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", str(path), "-frames:v", "1",
                                    "-vf", "scale=480:-2", "-q:v", "4", str(partial)],
                                   check=True, timeout=30, stdin=subprocess.DEVNULL, capture_output=True)
                    partial.replace(small)
            return small.read_bytes()
        except (OSError, subprocess.SubprocessError):
            return None

    def apply(self, body):
        """POST /wallpapers/set with {"id"}."""
        path = self._path(body.get("id"))
        if path is None:
            return 404, {"error": "That wallpaper is no longer there"}
        return (200, {"ok": True}) if self._command(str(path)) is not None else (502, {"error": "not set"})

    def upload(self, name, stream, length):
        """Stores a picture in the uploads folder. The name is only a suggestion; the type comes from the content."""
        if not 0 < length <= MAX_UPLOAD_BYTES:
            return 413, {"error": f"Pictures can be up to {MAX_UPLOAD_BYTES // 1048576} MB"}
        start = stream.read(min(length, 16))
        kind = _kind(start)
        if kind is None:
            return 415, {"error": "Only JPEG, PNG and WebP pictures can be used"}
        folder = self._folders()[0] / UPLOADS
        folder.mkdir(parents=True, exist_ok=True)
        stem = re.sub(r"[^\w\- ]+", "_", pathlib.PurePath(name.replace("\\", "/")).stem).strip(" _")[:80] or "Wallpaper"
        path, number = folder / f"{stem}{kind}", 2
        while path.exists():
            path, number = folder / f"{stem} {number}{kind}", number + 1
        partial = folder / f".{path.name}.part"
        try:
            with open(partial, "wb") as f:
                f.write(start)
                left = length - len(start)
                while left:
                    part = stream.read(min(left, 65536))
                    if not part:
                        return 400, {"error": "The upload was cut off"}
                    f.write(part)
                    left -= len(part)
            partial.replace(path)
        finally:
            partial.unlink(missing_ok=True)
        return 200, {"id": hashlib.sha256(os.fsencode(path)).hexdigest()[:20], "name": path.stem}
