#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.11"
# dependencies = ["pillow>=11", "resvg-py>=0.5"]
# ///
"""Builds the Messenfeur logo from its geometry.

Two plump speech bubbles face each other on a white tile. The front one speaks from the lower
left and catches the light: a lavender glow at its top melts into electric ultramarine. The
back one, deep night blue, answers from the upper right and takes the front bubble's soft
shadow. The outline of each bubble is a superellipse (exponent 2.7), between a circle and a
squircle, with a tapered tail.

Writes:
- design/logo.svg, design/logo.png   master, 1024 x 1024, on its white squircle
- design/logo-glyph.svg              the glyph alone, transparent
- design/logo-mono.svg               one colour, a gap between the bubbles (themed icons)
- docs/assets/img/logo.svg, icon.png website and README (round, 512 x 512)
- ios/.../AppIcon.appiconset/        light, dark and tinted 1024 x 1024 icons
- android/app/src/main/res/          adaptive icon: foreground PNG per density, white
                                     background, monochrome layer, notification icon

Usage: uv run design/build-logo.py   (uv installs Pillow and resvg-py in its cache)
"""

import io
import json
import math
from pathlib import Path

import resvg_py
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent

# Palette (design/IDENTITY.md). GLOW is the logo's own highlight.
WHITE = "#FFFFFF"
MIST = "#EDEFFF"            # bottom right of the white tile
NIGHT = "#05061C"
CONTAINER = "#14177A"
DEEP = "#080A3A"
GLOW = "#D9CCFF"
ELECTRIC = "#4C57FF"
ULTRAMARINE = "#2F36E4"
BACK_TOP = "#232AC8"
BACK_BOTTOM = "#10137A"
SHADOW = "#03042E"

# Geometry, in glyph units, the front bubble centred on the origin.
EXPONENT = 2.7                  # superellipse: 2 is a circle, higher is squarer
FRONT_RADII = (318.0, 285.0)
BACK_RADII = (250.0, 222.0)
BACK_CENTRE = (185.0, -150.0)
FRONT_TAIL = math.radians(135)  # towards the lower left (SVG y points down)
BACK_TAIL = math.radians(45)    # towards the lower right: the two bubbles face each other
TAIL_SPREAD = 0.36              # half-angle where the tail leaves the outline
TAIL_LENGTH = 1.34              # tip distance from the centre, in outline radii
MONO_GAP = 22.0                 # gap between the bubbles in the one-colour version


def fmt(value):
    text = f"{value:.2f}".rstrip("0").rstrip(".")
    return "0" if text == "-0" else text


def outline_point(centre, radii, angle):
    c, s = math.cos(angle), math.sin(angle)
    return (centre[0] + radii[0] * math.copysign(abs(c) ** (2 / EXPONENT), c),
            centre[1] + radii[1] * math.copysign(abs(s) ** (2 / EXPONENT), s))


def bubble(centre, radii, tail, length=TAIL_LENGTH, steps=240):
    """The superellipse outline, clockwise, with a tail whose edges curve inwards."""
    def at(k, angle):
        x, y = outline_point(centre, radii, angle)
        return (centre[0] + (x - centre[0]) * k, centre[1] + (y - centre[1]) * k)

    start, end = tail + TAIL_SPREAD, tail - TAIL_SPREAD + 2 * math.pi
    points = [outline_point(centre, radii, start + (end - start) * i / steps) for i in range(steps + 1)]
    tip, outer, inner = at(length, tail + 0.04), at(1.03, tail - 0.10), at(1.03, tail + 0.14)
    data = "M" + "L".join(f"{fmt(x)} {fmt(y)}" for x, y in points)
    data += (f"Q{fmt(outer[0])} {fmt(outer[1])} {fmt(tip[0])} {fmt(tip[1])}"
             f"Q{fmt(inner[0])} {fmt(inner[1])} {fmt(points[0][0])} {fmt(points[0][1])}Z")
    return data, points + [tip]


FRONT, FRONT_POINTS = bubble((0.0, 0.0), FRONT_RADII, FRONT_TAIL)
BACK, BACK_POINTS = bubble(BACK_CENTRE, BACK_RADII, BACK_TAIL)
# The front bubble grown by the gap, for the one-colour cut-out.
FRONT_GROWN, _ = bubble((0.0, 0.0), (FRONT_RADII[0] + MONO_GAP, FRONT_RADII[1] + MONO_GAP), FRONT_TAIL,
                        length=TAIL_LENGTH + MONO_GAP / FRONT_RADII[1] * 0.6)

_xs = [x for x, _ in FRONT_POINTS + BACK_POINTS]
_ys = [y for _, y in FRONT_POINTS + BACK_POINTS]
CENTRE = ((min(_xs) + max(_xs)) / 2, (min(_ys) + max(_ys)) / 2)   # centre of the glyph's box
EXTENT = max(max(_xs) - min(_xs), max(_ys) - min(_ys))             # its longer side
REACH = max(math.hypot(x - CENTRE[0], y - CENTRE[1]) for x, y in FRONT_POINTS + BACK_POINTS)


def placed(canvas, side):
    """Transform putting the glyph's box, `side` units long, at the centre of `canvas`."""
    s = side / EXTENT
    return f"translate({fmt(canvas / 2)} {fmt(canvas / 2)}) scale({s:.5f}) translate({fmt(-CENTRE[0])} {fmt(-CENTRE[1])})"


def squircle(size, exponent=5.0, steps=180):
    half = size / 2
    points = []
    for i in range(steps):
        t = 2 * math.pi * i / steps
        c, s = math.cos(t), math.sin(t)
        x = half + half * math.copysign(abs(c) ** (2 / exponent), c)
        y = half + half * math.copysign(abs(s) ** (2 / exponent), s)
        points.append(f"{fmt(x)} {fmt(y)}")
    return "M" + "L".join(points) + "Z"


def glyph_defs(prefix=""):
    p = prefix
    return f"""    <linearGradient id="{p}front" x1="0" y1="0" x2="0.15" y2="1">
      <stop offset="0" stop-color="{GLOW}"/>
      <stop offset="0.46" stop-color="{ELECTRIC}"/>
      <stop offset="1" stop-color="{ULTRAMARINE}"/>
    </linearGradient>
    <linearGradient id="{p}back" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="{BACK_TOP}"/>
      <stop offset="1" stop-color="{BACK_BOTTOM}"/>
    </linearGradient>
    <radialGradient id="{p}sheen" gradientUnits="userSpaceOnUse" cx="-192" cy="-528" r="720">
      <stop offset="0" stop-color="#FFFFFF" stop-opacity="0.3"/>
      <stop offset="1" stop-color="#FFFFFF" stop-opacity="0"/>
    </radialGradient>
    <clipPath id="{p}inBack"><path d="{BACK}"/></clipPath>
    <clipPath id="{p}inFront"><path d="{FRONT}"/></clipPath>
    <filter id="{p}cast" x="-40%" y="-40%" width="180%" height="180%"><feGaussianBlur stdDeviation="24"/></filter>
    <filter id="{p}ambient" x="-40%" y="-40%" width="180%" height="180%"><feGaussianBlur stdDeviation="36"/></filter>
    <filter id="{p}rim" x="-10%" y="-10%" width="120%" height="120%"><feGaussianBlur stdDeviation="6"/></filter>"""


def glyph_body(transform, prefix="", ambient=(ELECTRIC, 0.2)):
    p = prefix
    shade = ""
    if ambient:
        colour, opacity = ambient
        shade = (f'\n    <g id="ambient-shadow" filter="url(#{p}ambient)" opacity="{opacity}" transform="translate(0 28)">'
                 f'<path d="{BACK}" fill="{colour}"/><path d="{FRONT}" fill="{colour}"/></g>')
    return f"""  <g id="glyph" transform="{transform}">{shade}
    <path id="bubble-back" d="{BACK}" fill="url(#{p}back)"/>
    <g id="cast-shadow" clip-path="url(#{p}inBack)"><path d="{FRONT}" fill="{SHADOW}" opacity="0.5" filter="url(#{p}cast)" transform="translate(12 20)"/></g>
    <path id="bubble-front" d="{FRONT}" fill="url(#{p}front)"/>
    <g id="sheen" clip-path="url(#{p}inFront)"><rect x="-700" y="-700" width="1400" height="1400" fill="url(#{p}sheen)"/></g>
    <g id="rim" clip-path="url(#{p}inFront)"><path d="{FRONT}" fill="none" stroke="#FFFFFF" stroke-width="12" opacity="0.2" filter="url(#{p}rim)" transform="translate(0 5)"/></g>
  </g>"""


def document(size, background, body, defs=""):
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="0 0 {size} {size}">
  <title>Messenfeur</title>
  <defs>
    <linearGradient id="tile" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="{WHITE}"/>
      <stop offset="1" stop-color="{MIST}"/>
    </linearGradient>
    <linearGradient id="night" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="{CONTAINER}"/>
      <stop offset="1" stop-color="{DEEP}"/>
    </linearGradient>
{glyph_defs()}{defs}
  </defs>
{background}{body}
</svg>
"""


# Glyph sizes, as the longer side of its box in each canvas.
MASTER_SIDE = 0.67 * 1024       # on the 1024 tile (also the iOS icon)
ROUND_SIDE = 0.60 * 512         # in the 512 round website icon


def master():
    return document(1024, f'  <path id="background" d="{squircle(1024)}" fill="url(#tile)"/>\n',
                    glyph_body(placed(1024, MASTER_SIDE)))


def ios_icon(appearance):
    if appearance == "light":
        background = '  <rect id="background" width="1024" height="1024" fill="url(#tile)"/>\n'
        return document(1024, background, glyph_body(placed(1024, MASTER_SIDE)))
    # Dark: the system draws its own dark tile behind a transparent icon.
    return document(1024, "", glyph_body(placed(1024, MASTER_SIDE), ambient=None))


def round_icon():
    return document(512, '  <circle id="background" cx="256" cy="256" r="256" fill="url(#tile)"/>\n',
                    glyph_body(placed(512, ROUND_SIDE)))


def glyph_only():
    return document(1024, "", glyph_body(placed(1024, 0.9 * 1024)))


def cut_out(colour, transform):
    """Both bubbles in one colour, the back one cut around the grown front one."""
    # The clip is a large counter-clockwise square around the clockwise grown front bubble:
    # with the non-zero rule, the inside of the bubble is outside the clip.
    return f"""  <defs><clipPath id="aroundFront"><path d="M-2000 -2000V2000H2000V-2000Z{FRONT_GROWN}"/></clipPath></defs>
  <g transform="{transform}">
    <path d="{BACK}" fill="{colour}" clip-path="url(#aroundFront)"/>
    <path d="{FRONT}" fill="{colour}"/>
  </g>"""


def mono():
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">
  <title>Messenfeur</title>
{cut_out("#000", placed(1024, 0.9 * 1024))}
</svg>
"""


def render(svg, size):
    return Image.open(io.BytesIO(resvg_py.svg_to_bytes(svg_string=svg, width=size, height=size))).convert("RGBA")


def write(path, data):
    target = ROOT / path
    target.parent.mkdir(parents=True, exist_ok=True)
    if isinstance(data, Image.Image):
        data.save(target, optimize=True)
    else:
        target.write_text(data)
    print("wrote", path)


# Android adaptive icon: 108 dp, of which a 72 dp circle shows at most and a 66 dp circle
# always does. The glyph's farthest point (a tail tip) stays 33 dp from the centre, on the safe circle.
ADAPTIVE_REACH_DP = 33.0
ADAPTIVE_SIDE_DP = ADAPTIVE_REACH_DP / REACH * EXTENT
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}


def adaptive_foreground():
    return document(108, "", glyph_body(placed(108, ADAPTIVE_SIDE_DP)))


def vector(body, viewport, size_dp=108):
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- Generated by design/build-logo.py: edit the script, not this file. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="{size_dp}dp" android:height="{size_dp}dp"
    android:viewportWidth="{viewport}" android:viewportHeight="{viewport}">
{body}
</vector>
"""


def vector_cut_out(colour, canvas, side):
    s = side / EXTENT
    return f"""    <group android:translateX="{fmt(canvas / 2)}" android:translateY="{fmt(canvas / 2)}"
        android:scaleX="{s:.5f}" android:scaleY="{s:.5f}">
        <group android:translateX="{fmt(-CENTRE[0])}" android:translateY="{fmt(-CENTRE[1])}">
            <group>
                <clip-path android:pathData="M-2000 -2000V2000H2000V-2000Z{FRONT_GROWN}" />
                <path android:fillColor="{colour}" android:pathData="{BACK}" />
            </group>
            <path android:fillColor="{colour}" android:pathData="{FRONT}" />
        </group>
    </group>"""


def ios_contents():
    entry = {"filename": "icon-1024.png", "idiom": "universal", "platform": "ios", "size": "1024x1024"}
    dark = dict(entry, filename="icon-1024-dark.png", appearances=[{"appearance": "luminosity", "value": "dark"}])
    tinted = dict(entry, filename="icon-1024-tinted.png", appearances=[{"appearance": "luminosity", "value": "tinted"}])
    return json.dumps({"images": [entry, dark, tinted], "info": {"author": "xcode", "version": 1}}) + "\n"


def main():
    write("design/logo.svg", master())
    write("design/logo.png", render(master(), 1024))
    write("design/logo-glyph.svg", glyph_only())
    write("design/logo-mono.svg", mono())
    write("docs/assets/img/logo.svg", master())
    write("docs/assets/img/icon.png", render(round_icon(), 512))

    icons = "ios/Messenfeur/Resources/Assets.xcassets/AppIcon.appiconset/"
    write(icons + "icon-1024.png", render(ios_icon("light"), 1024).convert("RGB"))
    dark = render(ios_icon("dark"), 1024)
    write(icons + "icon-1024-dark.png", dark)
    tinted = dark.convert("LA").convert("RGBA")   # grayscale; iOS applies the tint
    write(icons + "icon-1024-tinted.png", tinted)
    write(icons + "Contents.json", ios_contents())

    res = "android/app/src/main/res/"
    for density, factor in DENSITIES.items():
        write(f"{res}mipmap-{density}/ic_launcher_foreground.png", render(adaptive_foreground(), round(108 * factor)))
    write(res + "drawable/ic_launcher_background.xml", vector(f"""    <path android:pathData="M0 0H108V108H0Z">
        <aapt:attr name="android:fillColor">
            <gradient android:type="linear" android:startX="0" android:startY="0" android:endX="108" android:endY="108">
                <item android:offset="0" android:color="#FF{WHITE[1:]}" />
                <item android:offset="1" android:color="#FF{MIST[1:]}" />
            </gradient>
        </aapt:attr>
    </path>""", viewport=108))
    write(res + "drawable/ic_launcher_monochrome.xml",
          vector(vector_cut_out("#FF000000", 108, ADAPTIVE_SIDE_DP), viewport=108))
    # Status bar: the white silhouette fills 22 of its 24 dp.
    write(res + "drawable/ic_notification.xml",
          vector(vector_cut_out("#FFFFFFFF", 24, 22), viewport=24, size_dp=24))


if __name__ == "__main__":
    main()
