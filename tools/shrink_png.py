#!/usr/bin/env python3
"""Makes the PNG pictures of the manual and the stores small before they are committed (about a third of the size).

Usage: uv run --no-project --with pillow --with imagequant --with pyoxipng python tools/shrink_png.py [file or folder ...]

Without arguments: docs/manual/images, docs/images and the pictures under fastlane/metadata, except the icon, which
render_store_icon.py draws byte for byte. At most 256 colors per picture, chosen and dithered by libimagequant; a picture that
would visibly suffer (quality below 90 of 100) keeps all its colors. The same input always gives the same file, and a
picture that is already small is left alone, so the script may run over everything after every change.
"""
import io
import pathlib
import sys

import imagequant
import oxipng
from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parent.parent
PLACES = ["docs/manual/images", "docs/images", "fastlane/metadata/android"]
QUALITY = 90


def shrink(path):
    with Image.open(path) as picture:
        if picture.mode == "P":
            return 0
        picture = picture.convert("RGB")
    try:
        small = imagequant.quantize_pil_image(picture.convert("RGBA"), dithering_level=1.0, max_colors=256, min_quality=QUALITY, max_quality=100)
    except RuntimeError:  # 256 colors are not enough for the quality asked for
        small = picture
    file = io.BytesIO()
    small.save(file, "PNG")
    before = path.stat().st_size
    path.write_bytes(oxipng.optimize_from_memory(file.getvalue(), level=4))
    return before - path.stat().st_size


def main():
    places = [pathlib.Path(argument) for argument in sys.argv[1:]] or [ROOT / place for place in PLACES]
    files = [file for place in places for file in ([place] if place.is_file() else sorted(place.rglob("*.png"))) if file.name != "icon.png"]
    saved = sum(shrink(file) for file in files)
    print(f"{len(files)} pictures, {sum(file.stat().st_size for file in files) / 1e6:.1f} MB, {saved / 1e6:.1f} MB saved")


if __name__ == "__main__":
    main()
