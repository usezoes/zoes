#!/usr/bin/env python3
"""Turns the desktop's SVG icons into Android vector drawables.

laptop, branch, worktree, commit, merge and pull_request* are not here: they are the outlines iOS draws in DesktopIcon.swift.

Run from the repo root: python3 -I packages/android/scripts/icons.py
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ICONS = """
    settings search arrow-up chevron-down chevron-right back plus x copy check pencil layers terminal reload circle-check
    circle-x shield-check list-checks compose qr-code trash arrow-down chevron-up more file file-plus folder globe agent-map
    eye pin image paperclip keyboard external warning lock bell bolt cpu list-tree list filter undo discard quote phone
    expand shrink clock bulb comment tag play info sliders tool diff-split text-wrap unfold minus diff-multiple conversation
    people reply send code status-todo claude openai cursor grok opencode pi omp fx hermes antigravity copilot kimi cline
    vibe sparkle
""".split()

ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "packages/desktop/crates/theme/assets/icons"
TARGET = ROOT / "packages/android/app/src/main/res/drawable"

PAINT = {"fill", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin", "fill-rule"}
GEOMETRY = {
    "path": {"d"},
    "circle": {"cx", "cy", "r"},
    "ellipse": {"cx", "cy", "rx", "ry"},
    "rect": {"x", "y", "width", "height", "rx", "ry"},
    "line": {"x1", "y1", "x2", "y2"},
}
# aapt2 cannot hold a longer string.
MAX_PATH = 32767
NUMBER = re.compile(r"[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?")


class Unsupported(Exception):
    pass


def num(value):
    return f"{value:.4f}".rstrip("0").rstrip(".")


def ellipse(cx, cy, rx, ry):
    arc = f"A{num(rx)} {num(ry)} 0 1 0"
    return f"M{num(cx - rx)} {num(cy)}{arc} {num(cx + rx)} {num(cy)}{arc} {num(cx - rx)} {num(cy)}Z"


def rect(x, y, w, h, rx, ry):
    if not rx or not ry:
        return f"M{num(x)} {num(y)}H{num(x + w)}V{num(y + h)}H{num(x)}Z"
    rx, ry = min(rx, w / 2), min(ry, h / 2)
    arc = f"A{num(rx)} {num(ry)} 0 0 1"
    return (
        f"M{num(x + rx)} {num(y)}H{num(x + w - rx)}{arc} {num(x + w)} {num(y + ry)}"
        f"V{num(y + h - ry)}{arc} {num(x + w - rx)} {num(y + h)}"
        f"H{num(x + rx)}{arc} {num(x)} {num(y + h - ry)}"
        f"V{num(y + ry)}{arc} {num(x + rx)} {num(y)}Z"
    )


def path_data(tag, a):
    def get(name):
        return float(a.get(name, 0))

    if tag == "path":
        d = " ".join(a["d"].split())
        # Android's parser misreads arc flags written without a separator, as in "0 01.5".
        for arc in re.findall(r"[Aa]([^A-Za-df-z]*)", d):
            args = NUMBER.findall(arc)
            if len(args) % 7 or any(flag not in ("0", "1") for flag in args[3::7] + args[4::7]):
                raise Unsupported(f"arc flags run together: {arc.strip()}")
        return d
    if tag == "circle":
        return ellipse(get("cx"), get("cy"), get("r"), get("r"))
    if tag == "ellipse":
        return ellipse(get("cx"), get("cy"), get("rx"), get("ry"))
    if tag == "rect":
        rx = float(a.get("rx", a.get("ry", 0)))
        ry = float(a.get("ry", a.get("rx", 0)))
        return rect(get("x"), get("y"), get("width"), get("height"), rx, ry)
    return f"M{num(get('x1'))} {num(get('y1'))}L{num(get('x2'))} {num(get('y2'))}"


def colour(value):
    if value == "currentColor":
        return "#FF000000"
    if re.fullmatch(r"#[0-9a-fA-F]{3}", value):
        value = "#" + "".join(c * 2 for c in value[1:])
    if not re.fullmatch(r"#[0-9a-fA-F]{6}", value):
        raise Unsupported(f"colour {value}")
    return "#FF" + value[1:].upper()


def path_element(tag, a):
    data = path_data(tag, a)
    if len(data) > MAX_PATH:
        raise Unsupported(f"path of {len(data)} characters")
    out = {"pathData": data}
    fill = a.get("fill", "#000")
    if fill != "none" and tag != "line":
        out["fillColor"] = colour(fill)
        if a.get("fill-rule") == "evenodd":
            out["fillType"] = "evenOdd"
    if a.get("stroke", "none") != "none":
        out["strokeColor"] = colour(a["stroke"])
        out["strokeWidth"] = a.get("stroke-width", "1")
        if "stroke-linecap" in a:
            out["strokeLineCap"] = a["stroke-linecap"]
        if "stroke-linejoin" in a:
            out["strokeLineJoin"] = a["stroke-linejoin"]
    return "<path\n" + "\n".join(f'    android:{k}="{v}"' for k, v in out.items()) + " />"


def drawable(source):
    svg = ET.parse(source).getroot()
    extra = set(svg.attrib) - PAINT - {"width", "height", "viewBox"}
    if extra:
        raise Unsupported(f"<svg> attributes {sorted(extra)}")
    inherited = {k: v for k, v in svg.attrib.items() if k in PAINT}
    paths = []
    for element in svg:
        tag = element.tag.rpartition("}")[2]
        if tag not in GEOMETRY or len(element):
            raise Unsupported(f"<{tag}>")
        extra = set(element.attrib) - PAINT - GEOMETRY[tag]
        if extra:
            raise Unsupported(f"<{tag}> attributes {sorted(extra)}")
        paths.append(path_element(tag, inherited | element.attrib))

    # A vector drawable's viewport is square here and starts at 0,0; a viewBox need be neither.
    left, top, width, height = map(float, svg.attrib["viewBox"].split())
    side = max(width, height)
    dx, dy = (side - width) / 2 - left, (side - height) / 2 - top
    body = "\n".join(paths)
    if dx or dy:
        body = f'<group\n    android:translateX="{num(dx)}"\n    android:translateY="{num(dy)}">\n{indent(body)}\n</group>'
    return (
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="24dp"\n'
        '    android:height="24dp"\n'
        f'    android:viewportWidth="{num(side)}"\n'
        f'    android:viewportHeight="{num(side)}">\n'
        f"{indent(body)}\n"
        "</vector>\n"
    )


def indent(text):
    return "\n".join("    " + line for line in text.split("\n"))


def main():
    TARGET.mkdir(parents=True, exist_ok=True)
    failed = []
    for name in ICONS:
        try:
            xml = drawable(SOURCE / f"{name}.svg")
        except (Unsupported, OSError) as error:
            failed.append(f"{name}: {error}")
            continue
        (TARGET / f"ic_{name.replace('-', '_')}.xml").write_text(xml)
    print(f"{len(ICONS) - len(failed)} of {len(ICONS)} icons written")
    if failed:
        sys.exit("\n".join(failed))


if __name__ == "__main__":
    main()
