#!/usr/bin/env python3
"""Builds the Messenfeur logo from its geometry.

Two speech bubbles converge along the diagonal: the back one (electric ultramarine) speaks
from the lower left, the front one (acid periwinkle) from the upper right. Where they
overlap, the conversation is one: that lens is the acid lime accent. The drawing is
point-symmetric around the centre of the canvas.

Writes:
- design/logo.svg            master, 1024 x 1024, on its night-blue squircle
- design/logo-glyph.svg      the glyph alone, transparent
- design/logo-mono.svg       one colour, the lens cut out (themed icons, notifications)
- android/app/src/main/res/drawable/ic_launcher_{foreground,background,monochrome}.xml
- android/app/src/main/res/drawable/ic_notification.xml
- docs/assets/img/logo.svg   copy used by the website

PNG exports (logo.png, the iOS icon, the README icon) come from design/build-artwork.js in
Sketch, which reads logo.svg.

Usage: python3 design/build-logo.py   (no dependencies)
"""

import math
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# Palette (design/IDENTITY.md)
NIGHT = "#05061C"
CONTAINER = "#14177A"
DEEP = "#080A3A"
ULTRAMARINE = "#2B2FD6"
ULTRAMARINE_LIGHT = "#4650FF"
ACID = "#8C96FF"
ACID_BRIGHT = "#C3C8FF"
LIME = "#D6FF3D"

SIZE = 1024.0
R = 236.0                       # bubble radius
OFFSET = (134.0, 92.0)          # each centre's distance from the canvas centre
TAIL_SPREAD = 0.36              # half-angle (radians) where the tail leaves the circle
TAIL_LENGTH = 1.38              # tip distance from the centre, in radii

CENTRE_A = (SIZE / 2 - OFFSET[0], SIZE / 2 - OFFSET[1])
CENTRE_B = (SIZE / 2 + OFFSET[0], SIZE / 2 + OFFSET[1])
TAIL_A = math.radians(132)      # towards the lower left (SVG y points down)
TAIL_B = TAIL_A + math.pi       # point symmetry: towards the upper right


def point(centre, radius, angle):
    return (centre[0] + radius * math.cos(angle), centre[1] + radius * math.sin(angle))


def fmt(value):
    text = f"{value:.2f}".rstrip("0").rstrip(".")
    return "0" if text == "-0" else text


def bubble(centre, tail):
    """A circle with a curved tail, as one closed path."""
    start = point(centre, R, tail + TAIL_SPREAD)
    end = point(centre, R, tail - TAIL_SPREAD)
    tip = point(centre, R * TAIL_LENGTH, tail + 0.04)
    # Both edges of the tail curve inwards, so it tapers like a drawn speech bubble.
    outer = point(centre, R * 1.04, tail - 0.08)
    inner = point(centre, R * 1.04, tail + 0.16)
    return (
        f"M{fmt(start[0])} {fmt(start[1])}"
        f"A{fmt(R)} {fmt(R)} 0 1 1 {fmt(end[0])} {fmt(end[1])}"
        f"Q{fmt(outer[0])} {fmt(outer[1])} {fmt(tip[0])} {fmt(tip[1])}"
        f"Q{fmt(inner[0])} {fmt(inner[1])} {fmt(start[0])} {fmt(start[1])}Z"
    )


def lens():
    """The overlap of the two circles: two arcs between their intersections."""
    (ax, ay), (bx, by) = CENTRE_A, CENTRE_B
    dx, dy = bx - ax, by - ay
    d = math.hypot(dx, dy)
    mx, my = (ax + bx) / 2, (ay + by) / 2
    h = math.sqrt(R * R - (d / 2) ** 2)
    nx, ny = -dy / d, dx / d
    p1 = (mx + nx * h, my + ny * h)
    p2 = (mx - nx * h, my - ny * h)
    # From p1 to p2 along circle A's minor arc (it bulges towards B), back along B's.
    return (
        f"M{fmt(p1[0])} {fmt(p1[1])}"
        f"A{fmt(R)} {fmt(R)} 0 0 0 {fmt(p2[0])} {fmt(p2[1])}"
        f"A{fmt(R)} {fmt(R)} 0 0 0 {fmt(p1[0])} {fmt(p1[1])}Z"
    )


def squircle(size, exponent=5.0, steps=180):
    """A superellipse, the shape of the app icon's background."""
    half = size / 2
    points = []
    for i in range(steps):
        t = 2 * math.pi * i / steps
        c, s = math.cos(t), math.sin(t)
        x = half + half * math.copysign(abs(c) ** (2 / exponent), c)
        y = half + half * math.copysign(abs(s) ** (2 / exponent), s)
        points.append(f"{fmt(x)} {fmt(y)}")
    return "M" + "L".join(points) + "Z"


A, B, LENS = bubble(CENTRE_A, TAIL_A), bubble(CENTRE_B, TAIL_B), lens()


def glyph_group(transform=""):
    attribute = f' transform="{transform}"' if transform else ""
    return f"""  <g id="glyph"{attribute}>
    <path id="bubble-back" d="{A}" fill="url(#back)"/>
    <path id="bubble-front" d="{B}" fill="url(#front)"/>
    <path id="lens" d="{LENS}" fill="{LIME}"/>
  </g>"""


GRADIENTS = f"""    <linearGradient id="back" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="{ULTRAMARINE_LIGHT}"/>
      <stop offset="1" stop-color="{ULTRAMARINE}"/>
    </linearGradient>
    <linearGradient id="front" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="{ACID_BRIGHT}"/>
      <stop offset="1" stop-color="{ACID}"/>
    </linearGradient>"""


def master():
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">
  <title>Messenfeur</title>
  <defs>
    <linearGradient id="night" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="{CONTAINER}"/>
      <stop offset="1" stop-color="{DEEP}"/>
    </linearGradient>
{GRADIENTS}
  </defs>
  <path id="background" d="{squircle(SIZE)}" fill="url(#night)"/>
{glyph_group("translate(61.44 61.44) scale(0.88)")}
</svg>
"""


def glyph_only():
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">
  <title>Messenfeur</title>
  <defs>
{GRADIENTS}
  </defs>
{glyph_group()}
</svg>
"""


def mono():
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">
  <title>Messenfeur</title>
  <path d="{A}{LENS}" fill="#000" fill-rule="evenodd"/>
  <path d="{B}{LENS}" fill="#000" fill-rule="evenodd"/>
</svg>
"""


def vector(paths, viewport, size_dp=108, group=""):
    body = "\n".join(paths)
    if group:
        body = f"    <group {group}>\n{body}\n    </group>"
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- Generated by design/build-logo.py: edit the script, not this file. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="{size_dp}dp" android:height="{size_dp}dp"
    android:viewportWidth="{viewport}" android:viewportHeight="{viewport}">
{body}
</vector>
"""


def vector_gradient_path(data, start, end, colors, extra=""):
    stops = "\n".join(f'                    <item android:offset="{o}" android:color="#FF{c[1:]}" />' for o, c in colors)
    return f"""        <path android:pathData="{data}"{extra}>
            <aapt:attr name="android:fillColor">
                <gradient android:type="linear" android:startX="{start[0]}" android:startY="{start[1]}" android:endX="{end[0]}" android:endY="{end[1]}">
{stops}
                </gradient>
            </aapt:attr>
        </path>"""


# The adaptive icon is 108 dp with a 66 dp safe zone: the 1024 glyph canvas is drawn at
# 74 dp, centred; its farthest point is then 28 dp from the centre, inside every mask.
GLYPH_DP = 74.0
GLYPH_SCALE = GLYPH_DP / SIZE
GLYPH_GROUP = f'android:scaleX="{GLYPH_SCALE:.5f}" android:scaleY="{GLYPH_SCALE:.5f}" android:translateX="{(108 - GLYPH_DP) / 2:g}" android:translateY="{(108 - GLYPH_DP) / 2:g}"'


def write(path, text):
    target = ROOT / path
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(text)
    print("wrote", path)


def main():
    write("design/logo.svg", master())
    write("design/logo-glyph.svg", glyph_only())
    write("design/logo-mono.svg", mono())
    write("docs/assets/img/logo.svg", master())
    res = "android/app/src/main/res/drawable/"
    write(res + "ic_launcher_foreground.xml", vector([
        vector_gradient_path(A, (0, 0), (SIZE, SIZE), [(0, ULTRAMARINE_LIGHT), (1, ULTRAMARINE)]),
        vector_gradient_path(B, (0, 0), (SIZE, SIZE), [(0, ACID_BRIGHT), (1, ACID)]),
        f'        <path android:fillColor="{LIME}" android:pathData="{LENS}" />',
    ], viewport=int(SIZE), group=GLYPH_GROUP).replace('android:viewportWidth="1024" android:viewportHeight="1024"', 'android:viewportWidth="1024" android:viewportHeight="1024"'))
    write(res + "ic_launcher_monochrome.xml", vector([
        f'        <path android:fillColor="#FF000000" android:fillType="evenOdd" android:pathData="{A}{LENS}" />',
        f'        <path android:fillColor="#FF000000" android:fillType="evenOdd" android:pathData="{B}{LENS}" />',
    ], viewport=int(SIZE), group=GLYPH_GROUP))
    write(res + "ic_launcher_background.xml", vector([
        vector_gradient_path("M0 0H108V108H0Z", (0, 0), (108, 108), [(0, CONTAINER), (1, DEEP)]),
    ], viewport=108))
    # Status bar: a white silhouette, the lens cut out, drawn larger in its 24 dp box.
    write(res + "ic_notification.xml", vector([
        f'        <path android:fillColor="#FFFFFFFF" android:fillType="evenOdd" android:pathData="{A}{LENS}" />',
        f'        <path android:fillColor="#FFFFFFFF" android:fillType="evenOdd" android:pathData="{B}{LENS}" />',
    ], viewport=int(SIZE), size_dp=24, group='android:pivotX="512" android:pivotY="512" android:scaleX="1.18" android:scaleY="1.18"'))


if __name__ == "__main__":
    main()
