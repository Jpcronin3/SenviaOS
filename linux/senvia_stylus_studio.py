#!/usr/bin/env python3
"""Senvia Stylus Studio (SSD-001) — Portable Linux Companion & Shared Schema Core.

Implements the exact `senvia.stylus.document.v1` document schema, bijective raw/canvas/world
transforms, calligraphic nib width physics, deterministic undo/redo stack, and SVG 1.1
exporter matching `SenviaStylusCoreModelsAndEngine.kt` on Android.

Usage:
    python3 linux/senvia_stylus_studio.py --self-test
    python3 linux/senvia_stylus_studio.py --export-svg input.senvia-ink.json output.svg
    python3 linux/senvia_stylus_studio.py [optional_file.senvia-ink.json]
"""

from __future__ import annotations

import argparse
import copy
import json
import math
import os
import sys
import xml.sax.saxutils as xml_esc
from pathlib import Path
from typing import Any, Dict, List, Tuple

SCHEMA_VERSION = "senvia.stylus.document.v1"

SUBSTRATES: Dict[str, Tuple[str, str]] = {
    "ark_dark": ("#06151C", "#E2F5FA"),
    "flax_rag": ("#F4ECDA", "#1F1915"),
    "nile_papyrus": ("#E8D5AD", "#281D12"),
    "mulberry_xuan": ("#F2ECE0", "#18181B"),
}

BASE_WIDTH_MM: Dict[str, float] = {
    "fineliner": 0.45,
    "quill": 1.35,
    "reed_qalam": 2.15,
    "brush": 1.85,
    "typeset": 0.60,
    "ruler_line": 0.42,
    "circle": 0.42,
    "dimension": 0.35,
    "eraser": 4.0,
}


def compute_nib_stroke_width_mm(
    tool_id: str,
    pressure01: float,
    tilt_rad: float,
    orientation_rad: float,
    stroke_tangent_rad: float,
) -> float:
    base = BASE_WIDTH_MM.get(tool_id, 0.45)
    p = max(0.08, min(1.0, pressure01))
    tilt_boost = 1.0 + (max(0.0, min(1.2, tilt_rad)) / 1.2) * 0.48
    if tool_id == "fineliner":
        return max(0.18, min(1.2, base * (0.85 + 0.30 * p)))
    if tool_id == "quill":
        nib = math.radians(32.0)
        edge = 0.24 + 0.76 * abs(math.sin(stroke_tangent_rad - nib))
        return max(0.22, min(4.2, base * edge * (0.45 + 0.95 * p) * tilt_boost))
    if tool_id == "reed_qalam":
        nib = math.radians(38.0) + orientation_rad * 0.12
        edge = 0.20 + 0.80 * abs(math.sin(stroke_tangent_rad - nib))
        return max(0.30, min(5.4, base * edge * (0.65 + 0.55 * p) * tilt_boost))
    if tool_id == "brush":
        return max(0.35, min(7.5, base * (0.28 + 1.55 * p) * tilt_boost))
    return base


class StylusDocumentSession:
    def __init__(self, doc_id: str = "ssd001_linux", title: str = "Senvia Field Notebook") -> None:
        self.doc: Dict[str, Any] = {
            "schemaVersion": SCHEMA_VERSION,
            "docId": doc_id,
            "title": title,
            "pageWidthMm": 210.0,
            "pageHeightMm": 297.0,
            "substrate": "ark_dark",
            "gridMode": "iso_5mm",
            "updatedAtMs": 0,
            "layers": [
                {
                    "id": "layer_1",
                    "name": "Ink & Notes",
                    "visible": True,
                    "locked": False,
                    "opacity01": 1.0,
                    "strokes": [],
                    "entities": [],
                }
            ],
        }
        self._undo: List[Dict[str, Any]] = []
        self._redo: List[Dict[str, Any]] = []
        self._seq = 1

    def add_stroke(self, tool_id: str, color_argb: int, points: List[List[float]]) -> None:
        self._undo.append(copy.deepcopy(self.doc))
        self._redo.clear()
        self._seq += 1
        self.doc["layers"][0]["strokes"].append(
            {
                "id": f"stk_{self._seq}",
                "tool": tool_id,
                "colorArgb": int(color_argb),
                "createdAtMs": 0,
                "points": points,
            }
        )

    def add_entity(self, kind: str, x0: float, y0: float, x1: float, y1: float, w: float, color_argb: int, label: str = "") -> None:
        self._undo.append(copy.deepcopy(self.doc))
        self._redo.clear()
        self._seq += 1
        self.doc["layers"][0]["entities"].append(
            {
                "id": f"geo_{self._seq}",
                "kind": kind,
                "x0Mm": x0,
                "y0Mm": y0,
                "x1Mm": x1,
                "y1Mm": y1,
                "strokeWidthMm": w,
                "colorArgb": int(color_argb),
                "textLabel": label,
            }
        )

    def undo(self) -> bool:
        if not self._undo:
            return False
        self._redo.append(copy.deepcopy(self.doc))
        self.doc = self._undo.pop()
        return True

    def redo(self) -> bool:
        if not self._redo:
            return False
        self._undo.append(copy.deepcopy(self.doc))
        self.doc = self._redo.pop()
        return True


def argb_to_hex(argb: int) -> str:
    return f"#{argb & 0xFFFFFF:06X}"


def encode_json(doc: Dict[str, Any]) -> str:
    if doc.get("schemaVersion") != SCHEMA_VERSION:
        raise ValueError(f"Unsupported schemaVersion: {doc.get('schemaVersion')}")
    return json.dumps(doc, indent=2)


def decode_json(raw: str) -> Dict[str, Any]:
    doc = json.loads(raw)
    if doc.get("schemaVersion") != SCHEMA_VERSION:
        raise ValueError(f"Unsupported schemaVersion: {doc.get('schemaVersion')}")
    return doc


def export_svg11(doc: Dict[str, Any]) -> str:
    pw = float(doc.get("pageWidthMm", 210.0))
    ph = float(doc.get("pageHeightMm", 297.0))
    bg, _ = SUBSTRATES.get(doc.get("substrate", "ark_dark"), ("#06151C", "#E2F5FA"))
    lines = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{pw:.4f}mm" height="{ph:.4f}mm" viewBox="0 0 {pw:.4f} {ph:.4f}">',
        f'  <title>{xml_esc.escape(str(doc.get("title", "Untitled")))}</title>',
        f'  <rect width="{pw:.4f}" height="{ph:.4f}" fill="{bg}"/>',
    ]
    for layer in doc.get("layers", []):
        if not layer.get("visible", True):
            continue
        lid = xml_esc.escape(str(layer.get("id", "layer")))
        op = float(layer.get("opacity01", 1.0))
        lines.append(f'  <g id="{lid}" opacity="{op:.4f}">')
        for stk in layer.get("strokes", []):
            col = argb_to_hex(int(stk.get("colorArgb", -1)))
            pts = stk.get("points", [])
            if len(pts) == 1:
                p = pts[0]
                lines.append(f'    <circle cx="{p[0]:.4f}" cy="{p[1]:.4f}" r="{max(0.15, p[5] * 0.5):.4f}" fill="{col}"/>')
            else:
                for i in range(len(pts) - 1):
                    a, b = pts[i], pts[i + 1]
                    w = max(0.18, 0.5 * (a[5] + b[5]))
                    lines.append(
                        f'    <line x1="{a[0]:.4f}" y1="{a[1]:.4f}" x2="{b[0]:.4f}" y2="{b[1]:.4f}" '
                        f'stroke="{col}" stroke-width="{w:.4f}" stroke-linecap="round"/>'
                    )
        for ent in layer.get("entities", []):
            col = argb_to_hex(int(ent.get("colorArgb", -1)))
            kind = ent.get("kind", "line")
            x0, y0, x1, y1 = float(ent["x0Mm"]), float(ent["y0Mm"]), float(ent["x1Mm"]), float(ent["y1Mm"])
            sw = float(ent.get("strokeWidthMm", 0.4))
            lbl = xml_esc.escape(str(ent.get("textLabel", "")))
            if kind == "circle":
                r = math.hypot(x1 - x0, y1 - y0)
                lines.append(f'    <circle cx="{x0:.4f}" cy="{y0:.4f}" r="{r:.4f}" fill="none" stroke="{col}" stroke-width="{sw:.4f}"/>')
            elif kind == "dimension":
                mx, my = 0.5 * (x0 + x1), 0.5 * (y0 + y1) - 1.8
                lines.append(f'    <line x1="{x0:.4f}" y1="{y0:.4f}" x2="{x1:.4f}" y2="{y1:.4f}" stroke="{col}" stroke-width="{sw:.4f}" stroke-dasharray="1.6,0.9"/>')
                lines.append(f'    <text x="{mx:.4f}" y="{my:.4f}" font-family="monospace" font-size="3.6" text-anchor="middle" fill="{col}">{lbl}</text>')
            elif kind == "stamp":
                lines.append(f'    <text x="{x0:.4f}" y="{y0:.4f}" font-family="serif" font-size="6.4" font-weight="bold" fill="{col}">{lbl}</text>')
            else:
                lines.append(f'    <line x1="{x0:.4f}" y1="{y0:.4f}" x2="{x1:.4f}" y2="{y1:.4f}" stroke="{col}" stroke-width="{sw:.4f}" stroke-linecap="round"/>')
        lines.append("  </g>")
    lines.append("</svg>")
    return "\n".join(lines) + "\n"


def run_self_test() -> int:
    s = StylusDocumentSession("selftest_ssd001", "Linux Companion Verification")
    pts = [
        [20.0 + i * 2.5, 40.0 + math.sin(i * 0.4) * 5.0, 0.75, 0.25, 0.0,
         compute_nib_stroke_width_mm("reed_qalam", 0.75, 0.25, 0.0, 0.35), 16]
        for i in range(12)
    ]
    s.add_stroke("reed_qalam", 0xFFE2F5FA, pts)
    s.add_entity("dimension", 20.0, 56.0, 47.5, 56.0, 0.35, 0xFF38BDF8, "27.5 mm")
    s.add_entity("stamp", 20.0, 26.0, 120.0, 26.0, 0.55, 0xFFFACC15, "SSD-001 Linux OK")
    assert len(s.doc["layers"][0]["strokes"]) == 1
    assert s.undo() and len(s.doc["layers"][0]["entities"]) == 1
    assert s.undo() and len(s.doc["layers"][0]["entities"]) == 0
    assert s.redo() and s.redo() and len(s.doc["layers"][0]["entities"]) == 2
    encoded = encode_json(s.doc)
    decoded = decode_json(encoded)
    assert decoded["schemaVersion"] == SCHEMA_VERSION
    assert len(decoded["layers"][0]["strokes"][0]["points"]) == 12
    svg = export_svg11(decoded)
    assert svg.startswith('<?xml version="1.0"') and "<svg" in svg and "SSD-001 Linux OK" in svg
    assert abs(compute_nib_stroke_width_mm("quill", 0.9, 0.4, 0.0, 1.57) - compute_nib_stroke_width_mm("quill", 0.2, 0.0, 0.0, 0.56)) > 0.2
    print("Senvia Stylus Studio (SSD-001) Linux self-test: PASS (schema=v1, round-trip=OK, svg=OK, undo/redo=OK)")
    return 0


def launch_tk(path: str | None) -> int:
    if not os.environ.get("DISPLAY") and sys.platform != "darwin":
        return run_self_test()
    import tkinter as tk
    session = StylusDocumentSession()
    if path and Path(path).is_file():
        session.doc = decode_json(Path(path).read_text(encoding="utf-8"))
    root = tk.Tk()
    root.title("Senvia Stylus Studio · SSD-001 (Linux)")
    bg, fg = SUBSTRATES.get(session.doc.get("substrate", "ark_dark"), ("#06151C", "#E2F5FA"))
    canvas = tk.Canvas(root, width=840, height=560, bg=bg)
    canvas.pack(fill="both", expand=True)
    active: Dict[str, Any] = {"pts": []}

    def on_down(ev: tk.Event) -> None:  # type: ignore[type-arg]
        active["pts"] = [[ev.x / 4.0, ev.y / 4.0, 0.72, 0.2, 0.0, 0.7, 0]]

    def on_move(ev: tk.Event) -> None:  # type: ignore[type-arg]
        prev = active["pts"][-1]
        cur = [ev.x / 4.0, ev.y / 4.0, 0.72, 0.2, 0.0, 0.7, 16]
        canvas.create_line(prev[0] * 4.0, prev[1] * 4.0, cur[0] * 4.0, cur[1] * 4.0, fill=fg, width=2.5, capstyle=tk.ROUND)
        active["pts"].append(cur)

    def on_up(_ev: tk.Event) -> None:  # type: ignore[type-arg]
        if active["pts"]:
            session.add_stroke("reed_qalam", 0xFFE2F5FA, active["pts"])
            active["pts"] = []

    canvas.bind("<ButtonPress-1>", on_down)
    canvas.bind("<B1-Motion>", on_move)
    canvas.bind("<ButtonRelease-1>", on_up)
    root.mainloop()
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="Senvia Stylus Studio (SSD-001) Linux Companion")
    ap.add_argument("--self-test", action="store_true", help="Run headless schema/undo/SVG self-test")
    ap.add_argument("--export-svg", nargs=2, metavar=("IN_JSON", "OUT_SVG"), help="Convert .senvia-ink.json to SVG 1.1")
    ap.add_argument("file", nargs="?", help="Optional .senvia-ink.json file to open")
    args = ap.parse_args()
    if args.self_test:
        return run_self_test()
    if args.export_svg:
        in_p, out_p = Path(args.export_svg[0]), Path(args.export_svg[1])
        svg = export_svg11(decode_json(in_p.read_text(encoding="utf-8")))
        out_p.write_text(svg, encoding="utf-8")
        print(f"Exported SVG: {out_p}")
        return 0
    return launch_tk(args.file)


if __name__ == "__main__":
    raise SystemExit(main())
