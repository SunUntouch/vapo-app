#!/usr/bin/env python3
"""Render the 512 x 512 store icon (F-Droid) from the adaptive launcher icon.

Pure Python standard library, no network and no image packages: the script parses
ic_launcher_background.xml (a <shape> with a linear <gradient>) and
ic_launcher_foreground.xml (a <vector> with one <group> and filled paths of M/C/Z
commands), rasterises them with 4 x 4 supersampling (non-zero fill rule) and writes
an RGB PNG. The visible launcher area, the middle 72 dp of the 108 dp canvas
(x/y 18..90), is scaled to 512 px. No mask: the store rounds the icon itself.

Deterministic: the same input always gives a byte-identical PNG.

Usage (from the repository root):  python3 tools/render_store_icon.py
"""
import math
import re
import struct
import xml.etree.ElementTree as ET
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "androidApp/src/main/res/drawable"
OUTPUTS = [ROOT / f"fastlane/metadata/android/{loc}/images/icon.png" for loc in ("en-US", "de-DE")]
A = "{http://schemas.android.com/apk/res/android}"
SIZE = 512
CANVAS = 108.0
CROP0, CROP = 18.0, 72.0  # visible launcher area in dp
SS = 4  # supersampling per axis


def color(hex_str):
    """Parse #RRGGBB or #AARRGGBB into (r, g, b, a) floats 0..255."""
    h = hex_str.lstrip("#")
    if len(h) == 6:
        h = "FF" + h
    a, r, g, b = (int(h[i:i + 2], 16) for i in range(0, 8, 2))
    return (r, g, b, a)


def background():
    """Return a function y_dp -> (r, g, b) for the vertical gradient of the shape."""
    grad = ET.parse(RES / "ic_launcher_background.xml").getroot().find("gradient")
    angle = int(grad.get(A + "angle", "0")) % 360
    if angle not in (90, 270):
        raise SystemExit(f"unsupported gradient angle {angle}")
    start, end = color(grad.get(A + "startColor")), color(grad.get(A + "endColor"))
    if angle == 90:  # Android 90 = bottom to top
        start, end = end, start

    def at(y):
        t = min(max(y / CANVAS, 0.0), 1.0)  # 270 = top (start) to bottom (end) over the whole shape
        return tuple(start[i] + (end[i] - start[i]) * t for i in range(3))
    return at


def bezier(p0, p1, p2, p3, steps=32):
    for i in range(1, steps + 1):
        t = i / steps
        u = 1 - t
        yield (u ** 3 * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t ** 3 * p3[0],
               u ** 3 * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t ** 3 * p3[1])


def parse_path(data):
    """Flatten absolute M/L/C/Z path data into closed polygons."""
    tokens = re.findall(r"[MLCZmlcz]|-?\d*\.?\d+(?:e-?\d+)?", data)
    polys, cur, i, cmd, pos = [], [], 0, None, (0.0, 0.0)
    while i < len(tokens):
        if tokens[i].isalpha():
            cmd = tokens[i]
            i += 1
            if cmd in "Zz":
                if cur:
                    polys.append(cur)
                cur = []
                continue
        if cmd not in "MLC":
            raise SystemExit(f"unsupported path command {cmd!r}")
        n = 6 if cmd == "C" else 2
        v = [float(t) for t in tokens[i:i + n]]
        i += n
        if cmd == "M":
            if cur:
                polys.append(cur)
            pos = (v[0], v[1])
            cur = [pos]
            cmd = "L"  # following pairs are implicit line-tos
        elif cmd == "L":
            pos = (v[0], v[1])
            cur.append(pos)
        else:
            pts = list(bezier(pos, (v[0], v[1]), (v[2], v[3]), (v[4], v[5])))
            cur.extend(pts)
            pos = pts[-1]
    if cur:
        polys.append(cur)
    return polys


def group_matrix(g):
    """Android group transform: translate * pivot * rotate * scale * -pivot, as (a, b, c, d, e, f)."""
    f = lambda k, d: float(g.get(A + k, d))
    sx, sy, rot = f("scaleX", 1), f("scaleY", 1), math.radians(f("rotation", 0))
    px, py, tx, ty = f("pivotX", 0), f("pivotY", 0), f("translateX", 0), f("translateY", 0)
    cos, sin = math.cos(rot), math.sin(rot)
    a, b, c, d = cos * sx, sin * sx, -sin * sy, cos * sy
    return (a, b, c, d, px + tx - (a * px + c * py), py + ty - (b * px + d * py))


def foreground():
    """Return [(rgba, polygons)] in canvas dp, transforms applied."""
    shapes = []

    def walk(node, m):
        for child in node:
            tag = child.tag
            if tag == "group":
                g = group_matrix(child)
                walk(child, (m[0] * g[0] + m[2] * g[1], m[1] * g[0] + m[3] * g[1],
                             m[0] * g[2] + m[2] * g[3], m[1] * g[2] + m[3] * g[3],
                             m[0] * g[4] + m[2] * g[5] + m[4], m[1] * g[4] + m[3] * g[5] + m[5]))
            elif tag == "path" and child.get(A + "fillColor"):
                polys = [[(m[0] * x + m[2] * y + m[4], m[1] * x + m[3] * y + m[5]) for x, y in p]
                         for p in parse_path(child.get(A + "pathData"))]
                shapes.append((color(child.get(A + "fillColor")), polys))
    walk(ET.parse(RES / "ic_launcher_foreground.xml").getroot(), (1, 0, 0, 1, 0, 0))
    return shapes


def coverage(polys):
    """Per-pixel coverage 0..1 (non-zero rule) for polygons in canvas dp."""
    scale = SIZE * SS / CROP
    edges = []
    for p in polys:
        pts = [((x - CROP0) * scale, (y - CROP0) * scale) for x, y in p]
        for (x0, y0), (x1, y1) in zip(pts, pts[1:] + pts[:1]):
            if y0 != y1:
                edges.append((x0, y0, x1, y1, 1 if y1 > y0 else -1))
    cov = [0.0] * (SIZE * SIZE)
    n = SIZE * SS
    for sy in range(n):
        yc = sy + 0.5
        xs = sorted((x0 + (yc - y0) * (x1 - x0) / (y1 - y0), w) for x0, y0, x1, y1, w in edges
                    if min(y0, y1) <= yc < max(y0, y1))
        wind, row = 0, (sy // SS) * SIZE
        for k, (x, w) in enumerate(xs):
            wind += w
            if wind != 0 and k + 1 < len(xs):
                for sx in range(max(0, math.ceil(x - 0.5)), min(n, math.ceil(xs[k + 1][0] - 0.5))):
                    cov[row + sx // SS] += 1.0 / (SS * SS)
    return cov


def png(rgb_rows):
    raw = b"".join(b"\x00" + bytes(r) for r in rgb_rows)
    chunk = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", SIZE, SIZE, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


def main():
    bg = background()
    px = []
    for y in range(SIZE):
        c = bg(CROP0 + (y + 0.5) * CROP / SIZE)
        px.extend([list(c) for _ in range(SIZE)])
    for (r, g, b, a), polys in foreground():
        for i, cv in enumerate(coverage(polys)):
            if cv > 0:
                t = cv * a / 255.0
                p = px[i]
                p[0] += (r - p[0]) * t
                p[1] += (g - p[1]) * t
                p[2] += (b - p[2]) * t
    rows = [[min(255, max(0, round(v))) for p in px[y * SIZE:(y + 1) * SIZE] for v in p] for y in range(SIZE)]
    data = png(rows)
    for out in OUTPUTS:
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_bytes(data)
        print(f"wrote {out.relative_to(ROOT)} ({len(data)} bytes)")


if __name__ == "__main__":
    main()
