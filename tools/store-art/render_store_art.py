#!/usr/bin/env python3
"""Draws the feature graphic (1024 x 500, both languages) and the social preview (1280 x 640) from graphic.html.

Usage (from anywhere):  python tools/store-art/render_store_art.py [--all <folder>]

Without options it writes the chosen variants to their places in the repository:
fastlane/metadata/android/<locale>/images/featureGraphic.png and docs/images/social-preview.png (GitHub takes the
latter only by hand: repository settings > General > Social preview). With --all it writes every variant into <folder>
instead, for choosing. Needs Pillow and Chrome, Chromium or Edge (environment variable CHROME for another place).
"""
import argparse
import os
import pathlib
import shutil
import subprocess
import tempfile

from PIL import Image

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parent.parent
VARIANTS = ["ring", "horizon", "curve", "phone"]
FEATURE, SOCIAL = "ring", "ring"  # the chosen ones
LOCALES = {"en": "en-US", "de": "de-DE"}
BROWSERS = ["google-chrome", "chromium", "chromium-browser", "C:/Program Files/Google/Chrome/Application/chrome.exe",
            "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"]


def browser():
    for name in filter(None, [os.environ.get("CHROME"), *BROWSERS]):
        if found := shutil.which(name):
            return found
    raise SystemExit("no Chrome, Chromium or Edge found, set CHROME")


def render(variant, language, size, target):
    """Takes the picture at twice the size and scales it down: smoother edges than the browser draws."""
    width, height = size
    address = f"{(HERE / 'graphic.html').as_uri()}?variant={variant}&lang={language}&height={round(1024 * height / width)}"
    with tempfile.TemporaryDirectory() as folder:
        raw = pathlib.Path(folder, "raw.png")
        subprocess.run([browser(), "--headless=new", f"--user-data-dir={folder}/profile", "--allow-file-access-from-files", "--hide-scrollbars",
                        f"--window-size={width},{height}", "--force-device-scale-factor=2", "--virtual-time-budget=4000", f"--screenshot={raw}", address],
                       check=True, stderr=subprocess.DEVNULL, stdout=subprocess.DEVNULL)
        with Image.open(raw) as picture:
            target.parent.mkdir(parents=True, exist_ok=True)
            # The stores refuse an alpha channel
            picture.convert("RGB").resize(size, Image.LANCZOS).save(target, optimize=True)
    print(target)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--all", type=pathlib.Path, metavar="folder", help="write every variant there")
    folder = parser.parse_args().all
    if folder is None:
        for language, locale in LOCALES.items():
            render(FEATURE, language, (1024, 500), ROOT / "fastlane/metadata/android" / locale / "images/featureGraphic.png")
        render(SOCIAL, "en", (1280, 640), ROOT / "docs/images/social-preview.png")
        return
    for variant in VARIANTS:
        for language in LOCALES:
            render(variant, language, (1024, 500), folder / f"feature-{variant}-{language}.png")
        render(variant, "en", (1280, 640), folder / f"social-{variant}.png")


if __name__ == "__main__":
    main()
