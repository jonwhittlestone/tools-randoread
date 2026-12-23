#!/usr/bin/env python3
"""Generates the launcher icon from the web app's static/icon-maskable-512.png
(design doc 05.09.04, D6): the same pink "R" as the PWA had.

The maskable PNG is full-bleed with the R well inside the safe zone (measured:
the R spans the middle 31%; an adaptive icon shows the middle 67%), so it is
the adaptive icon's background layer as-is. Run with `make icons`.
"""
import pathlib, sys
from PIL import Image

root = pathlib.Path(__file__).resolve().parents[1]
src = Image.open(root.parent / "static" / "icon-maskable-512.png").convert("RGBA")
res = root / "app" / "src" / "main" / "res"
# An adaptive icon layer is 108dp square.
for density, px in {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}.items():
    out = res / f"mipmap-{density}" / "ic_launcher_background.png"
    out.parent.mkdir(parents=True, exist_ok=True)
    src.resize((px, px), Image.LANCZOS).save(out, optimize=True)
    print(out.relative_to(root), file=sys.stderr)
