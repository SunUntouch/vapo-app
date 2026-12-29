#!/usr/bin/env python3
"""Puts the plain store screenshots into a phone frame with a headline above (1080 x 1920).

Usage: python tools/store_frames.py <folder with <de|en>-<name>.png> <output folder> [--only control,balloon,...]

The input is what `tools/store_screenshots.py --raw <folder>` leaves behind. For stores that want such pictures: Google Play takes no
picture that is more than twice as high as wide, which the plain ones are. The glow behind the phone has the color of
what the page is about: orange for heat, blue for the pump. Needs Pillow.
"""
import argparse
import pathlib

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

ROOT = pathlib.Path(__file__).resolve().parent.parent
FONT = ROOT / "shared/src/desktopManual/resources/fonts/roboto/Roboto-w700.ttf"
SIZE = WIDTH, HEIGHT = 1080, 1920
PHONE_WIDTH, PHONE_TOP = 800, 350
BEZEL, RADIUS = 14, 70
SMOOTH = 3  # corners are drawn this much larger, then scaled down
BACKGROUND, TEXT = (23, 22, 21), (232, 228, 226)
HEAT, AIR = (226, 83, 28), (21, 151, 180)
HEADLINES = {
    "control": (HEAT, "Set the temperature\nwith one finger", "Die Temperatur\nmit einem Finger"),
    "balloon": (AIR, "The pump stops when\nthe balloon is full", "Die Pumpe stoppt,\nwenn der Ballon voll ist"),
    "workflows": (HEAT, "One tap runs\nthe whole workflow", "Ein Tipp startet\nden ganzen Ablauf"),
    "editor": (AIR, "Build workflows\nstep by step", "Abläufe bauen,\nSchritt für Schritt"),
    "running": (AIR, "Big buttons\nwhile it runs", "Große Knöpfe,\nsolange es läuft"),
    "session": (HEAT, "Every session\nas a curve", "Jede Sitzung\nals Kurve"),
    "statistics": (HEAT, "Your sessions\nin numbers", "Deine Sitzungen\nin Zahlen"),
    "widgets": (HEAT, "At hand on\nthe home screen", "Griffbereit auf dem\nStartbildschirm"),
    "shade": (HEAT, "Control it without\nopening the app", "Steuern, ohne die\nApp zu öffnen"),
    "design": (HEAT, "Colors the way\nyou like them", "Farben, wie sie\ndir gefallen"),
}


def rounded(size, radius):
    mask = Image.new("L", (size[0] * SMOOTH, size[1] * SMOOTH))
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, mask.width - 1, mask.height - 1), radius * SMOOTH, fill=255)
    return mask.resize(size, Image.LANCZOS)


def backdrop(color):
    """Dark, with a soft light behind the upper part of the phone."""
    small = Image.new("RGB", (WIDTH // 4, HEIGHT // 4))
    ImageDraw.Draw(small).ellipse((20, 90, small.width - 20, 330), fill=tuple(part * 3 // 5 for part in color))
    light = small.filter(ImageFilter.GaussianBlur(34)).resize(SIZE, Image.BICUBIC)
    return ImageChops.add(Image.new("RGB", SIZE, BACKGROUND), light)


def framed(picture, headline, color):
    """The phone runs out of the picture at the bottom, so that its content stays large enough to read."""
    canvas = backdrop(color)
    ImageDraw.Draw(canvas).multiline_text((WIDTH / 2, PHONE_TOP / 2 + 6), headline, font=ImageFont.truetype(str(FONT), 82), fill=TEXT, anchor="mm", align="center", spacing=16)
    screen = picture.resize((PHONE_WIDTH, round(picture.height * PHONE_WIDTH / picture.width)), Image.LANCZOS)
    left = (WIDTH - PHONE_WIDTH) // 2
    for grow, shade in ((BEZEL + 2, (82, 75, 71)), (BEZEL, (10, 9, 9))):
        case = (screen.width + 2 * grow, screen.height + 2 * grow)
        canvas.paste(shade, (left - grow, PHONE_TOP + BEZEL - grow), rounded(case, RADIUS + grow))
    canvas.paste(screen, (left, PHONE_TOP + BEZEL), rounded(screen.size, RADIUS))
    return canvas


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("raw", type=pathlib.Path)
    parser.add_argument("out", type=pathlib.Path)
    parser.add_argument("--only", default=",".join(HEADLINES), help="the pictures, in this order")
    arguments = parser.parse_args()
    for language in ("en", "de"):
        folder = arguments.out / language
        folder.mkdir(parents=True, exist_ok=True)
        for number, name in enumerate(arguments.only.split(","), 1):
            color, english, german = HEADLINES[name]
            with Image.open(arguments.raw / f"{language}-{name}.png") as picture:
                framed(picture.convert("RGB"), english if language == "en" else german, color).save(folder / f"{number}_{name}.png", optimize=True)


if __name__ == "__main__":
    main()
