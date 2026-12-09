#!/usr/bin/env python3
"""Render the Tandem icon PNGs from the Weave brand kit.

Usage: generate-icon-assets.py KIT_DIRECTORY

The kit is the master. This script only fits its artwork into the shapes Android asks for, so a
change to the kit reaches the app with one command. It needs rsvg-convert and Pillow, and it
writes:

  app/src/main/res/drawable-*/tandem_foreground.png
      the adaptive icon's foreground and monochrome layers: a 108dp canvas, one PNG per density
  app/src/main/res/drawable-nodpi/tandem_notification.png
      the small icon of the room notification: white with alpha only
  app/src/main/res/mipmap-*/tandem.png
      the icon tile as one bitmap per density, for tools that read the icon from the APK
  brand/foreground.png, brand/background.png, brand/Tandem-Preview.png
      the 1080px layers and a 512px preview of the icon

The tile colour behind the adaptive icon is the one thing set by hand, in
app/src/main/res/values/tandem_colors.xml; the script stops if it is not the kit's tile colour.
"""
import argparse
import copy
import io
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
LAYER_DP = 108  # an adaptive icon layer
VIEWPORT_DP = 72  # the part of it a launcher mask keeps; the 18dp around it is for motion
LEGACY_DP = 48  # the launcher icon bitmap, for readers that have no adaptive icons
NOTIFICATION_DP = 24  # the frame Android gives a notification's small icon
NOTIFICATION_LIVE_DP = 20  # what a status bar icon fills inside that frame
NOTIFICATION_PX = 576  # 24 pixels per dp: the PNG is nodpi, so Android scales it to the 24dp frame
MASTER_PX = 1080
PREVIEW_PX = 512
SVG = "http://www.w3.org/2000/svg"

parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
parser.add_argument("kit", type=Path, help="the brand kit: icon/ and mark/ live in it")
args = parser.parse_args()
ET.register_namespace("", SVG)


def tag(name):
    return f"{{{SVG}}}{name}"


def render(svg, pixels):
    """Rasterise an SVG document, given as text, into a square RGBA image."""
    png = subprocess.run(
        ["rsvg-convert", "-w", str(pixels), "-h", str(pixels)],
        input=svg.encode(), capture_output=True, check=True,
    ).stdout
    return Image.open(io.BytesIO(png)).convert("RGBA")


def side_of(document):
    """The width of an SVG's square viewBox."""
    return float(document.get("viewBox").split()[2])


def foreground_layer(icon):
    """The kit icon's mark alone, placed so the layer's viewport is the kit's tile.

    Launchers show the middle 72dp of a 108dp layer and cut it to their own shape. The kit icon
    is that viewport drawn as a rounded square, so its tile is scaled to 72dp and centred. The
    mark then sits at the size the kit gives it, whichever mask the launcher applies. The About
    and update sheets count on this ratio when they scale the foreground onto a tile.
    """
    layer = ET.Element(tag("svg"), {"viewBox": f"0 0 {LAYER_DP} {LAYER_DP}"})
    mark = copy.deepcopy(icon.find(tag("g")))
    found = re.fullmatch(r"translate\(([\d.]+),([\d.]+)\) ?scale\(([\d.]+)\)", mark.get("transform", ""))
    if found is None:
        sys.exit(f"the icon's group has a transform this script does not read: {mark.get('transform')}")
    x, y, scale = (float(part) for part in found.groups())
    ratio = VIEWPORT_DP / side_of(icon)
    margin = (LAYER_DP - VIEWPORT_DP) / 2
    mark.set("transform", f"translate({margin + x * ratio:.6f},{margin + y * ratio:.6f}) scale({scale * ratio:.6f})")
    layer.append(mark)
    return ET.tostring(layer, encoding="unicode")


def notification_mark(small):
    """The small-size cut of the mark in white, filling the live area of a status bar icon.

    Android draws a notification's small icon in one colour, so the gaps of the weave are all
    that keep the two triangles apart. The kit cuts a heavier mark for sizes this small; that is
    the one used here.
    """
    root = copy.deepcopy(small)
    root.remove(root.find(tag("rect")))  # the tile behind the mark
    for triangle in root.findall(tag("g")):
        for path in triangle.findall(tag("path")):
            path.set("stroke", "#FFFFFF")
    source = ET.tostring(root, encoding="unicode")

    # Measure the mark from a render: its strokes end in round joins, which the paths do not show.
    probe = 1024
    left, top, right, bottom = render(source, probe).getchannel("A").getbbox()
    side = side_of(small)
    left, top, right, bottom = (value * side / probe for value in (left, top, right, bottom))
    scale = NOTIFICATION_LIVE_DP / max(right - left, bottom - top)
    x = NOTIFICATION_DP / 2 - (left + right) * scale / 2
    y = NOTIFICATION_DP / 2 - (top + bottom) * scale / 2

    framed = ET.Element(tag("svg"), {"viewBox": f"0 0 {NOTIFICATION_DP} {NOTIFICATION_DP}"})
    framed.append(ET.Element(tag("g"), {"transform": f"translate({x:.6f},{y:.6f}) scale({scale:.6f})"}))
    framed[0].extend(root)
    return ET.tostring(framed, encoding="unicode")


def save_white_alpha(image, path):
    """Keep the coverage and drop the colour: a small icon carries no colour of its own."""
    alpha = image.getchannel("A")
    white = Image.new("L", alpha.size, 255)
    Image.merge("RGBA", (white, white, white, alpha)).save(path)


icon = ET.parse(args.kit / "icon/tandem-icon.svg").getroot()
tile_fill = icon.find(tag("rect")).get("fill")
colors = RES / "values/tandem_colors.xml"
if tile_fill.upper() not in colors.read_text().upper():
    sys.exit(f"{colors} does not carry the kit's tile colour {tile_fill}")

# The adaptive icon, drawn at its own pixels on every density.
layer = foreground_layer(icon)
for density, factor in DENSITIES.items():
    render(layer, int(LAYER_DP * factor)).save(RES / f"drawable-{density}/tandem_foreground.png")

save_white_alpha(render(notification_mark(ET.parse(args.kit / "mark/weave-small.svg").getroot()), NOTIFICATION_PX),
                 RES / "drawable-nodpi/tandem_notification.png")

# The tile in one piece, for a store listing or an APK reader that knows no adaptive icons.
icon_svg = ET.tostring(icon, encoding="unicode")
for density, factor in DENSITIES.items():
    render(icon_svg, int(LEGACY_DP * factor)).save(RES / f"mipmap-{density}/tandem.png")

# The masters the next handoff or store upload starts from.
render(layer, MASTER_PX).save(ROOT / "brand/foreground.png")
Image.new("RGB", (MASTER_PX, MASTER_PX), tile_fill).save(ROOT / "brand/background.png")
render(icon_svg, PREVIEW_PX).save(ROOT / "brand/Tandem-Preview.png")
