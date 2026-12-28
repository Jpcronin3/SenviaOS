#!/usr/bin/env python3
"""
SenviaOS ADB Timelapse Screenshot Pull & Animation Frame-Diff Inspector
=======================================================================
Pulls rapid sequential PNG frames from a connected Android device via
`adb exec-out screencap -p` (or optional fast on-device burst mode when
USB latency exceeds the requested interval), computes inter-frame L1
pixel motion deltas, writes `timelapse_report.json`, and stitches a
labeled Timelapse Contact Sheet PNG so animations can be inspected in
a single image.
"""

import argparse
import io
import json
import os
import subprocess
import sys
import time
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont


def pick_adb_bin() -> str:
    env_bin = os.environ.get("ADB_BIN")
    if env_bin and Path(env_bin).is_file():
        return env_bin
    for cand in [
        Path("/Users/Admin/Library/Android/sdk/platform-tools/adb"),
        Path.home() / ".senvia-android-sdk/platform-tools/adb",
    ]:
        if cand.is_file():
            return str(cand)
    return "adb"


def resolve_serial(adb_bin: str, explicit: str) -> str:
    if explicit:
        return explicit
    env_ser = os.environ.get("ANDROID_SERIAL", "").strip()
    if env_ser:
        return env_ser
    res = subprocess.run([adb_bin, "devices"], capture_output=True, text=True, check=False)
    for line in res.stdout.splitlines()[1:]:
        parts = line.strip().split()
        if len(parts) >= 2 and parts[1] == "device":
            return parts[0]
    raise RuntimeError("No connected ADB device found (adb devices returned empty).")


def adb_prefix(adb_bin: str, serial: str) -> list[str]:
    return [adb_bin, "-s", serial] if serial else [adb_bin]


def load_label_font(size: int):
    for fp in [
        "/System/Library/Fonts/Menlo.ttc",
        "/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf",
    ]:
        if Path(fp).is_file():
            try:
                return ImageFont.truetype(fp, size=size)
            except Exception:
                pass
    return ImageFont.load_default()


def capture_frame_usb(adb_cmd: list[str]) -> Image.Image:
    proc = subprocess.run(
        adb_cmd + ["exec-out", "screencap", "-p"],
        capture_output=True,
        check=True,
    )
    return Image.open(io.BytesIO(proc.stdout)).convert("RGB")


def capture_burst_on_device(adb_cmd: list[str], frames: int, interval_ms: int) -> list[tuple[int, Image.Image]]:
    remote_dir = "/data/local/tmp/senvia_tl"
    subprocess.run(adb_cmd + ["shell", f"rm -rf {remote_dir} && mkdir -p {remote_dir}"], check=True)
    sleep_s = max(0.0, interval_ms / 1000.0)
    script = (
        f"i=0; while [ $i -lt {frames} ]; do "
        f"t=$(date +%s%3N 2>/dev/null || echo $((i * {interval_ms}))); "
        f"screencap -p {remote_dir}/f_${{i}}.png; "
        f"echo \"TS $i $t\"; "
        f"i=$((i + 1)); "
        f"if [ $i -lt {frames} ] && [ {interval_ms} -gt 0 ]; then sleep {sleep_s:.3f}; fi; "
        f"done"
    )
    res = subprocess.run(adb_cmd + ["shell", script], capture_output=True, text=True, check=True)
    ts_map = {}
    for line in res.stdout.splitlines():
        parts = line.strip().split()
        if len(parts) == 3 and parts[0] == "TS":
            try:
                ts_map[int(parts[1])] = int(parts[2])
            except ValueError:
                pass
    out: list[tuple[int, Image.Image]] = []
    t0 = ts_map.get(0, 0)
    for i in range(frames):
        raw = subprocess.run(adb_cmd + ["exec-out", "cat", f"{remote_dir}/f_{i}.png"], capture_output=True, check=True).stdout
        img = Image.open(io.BytesIO(raw)).convert("RGB")
        rel_ms = max(0, ts_map.get(i, i * interval_ms) - t0)
        out.append((rel_ms, img))
    subprocess.run(adb_cmd + ["shell", f"rm -rf {remote_dir}"], check=False)
    return out


def compute_deltas(frames: list[tuple[int, Image.Image]]) -> list[dict]:
    metrics = []
    prev_arr = None
    for idx, (t_ms, im) in enumerate(frames):
        small = np.asarray(im.resize((240, int(round(240 * im.height / max(1, im.width))))), dtype=np.int16)
        if prev_arr is None:
            mean_l1 = 0.0
            active_pct = 0.0
        else:
            diff = np.abs(small - prev_arr).mean(axis=2)
            mean_l1 = float(diff.mean())
            active_pct = float((diff > 6.0).mean() * 100.0)
        prev_arr = small
        metrics.append({
            "frame": idx,
            "t_ms": int(t_ms),
            "width": im.width,
            "height": im.height,
            "mean_l1_delta": round(mean_l1, 3),
            "active_pixel_pct": round(active_pct, 2),
        })
    return metrics


def build_contact_sheet(frames: list[tuple[int, Image.Image]], metrics: list[dict], out_path: Path, title: str) -> None:
    n = len(frames)
    cols = min(3, n) if n > 4 else n
    rows = (n + cols - 1) // cols
    first = frames[0][1]
    thumb_w = 340
    thumb_h = max(120, int(round(thumb_w * (first.height / max(1, first.width)))))
    pad = 14
    hdr_top = 42
    cell_hdr = 28
    sheet_w = pad + cols * (thumb_w + pad)
    sheet_h = hdr_top + pad + rows * (thumb_h + cell_hdr + pad)
    sheet = Image.new("RGB", (sheet_w, sheet_h), (6, 16, 22))
    draw = ImageDraw.Draw(sheet)
    f_title = load_label_font(15)
    f_lbl = load_label_font(11)
    max_delta = max((m["active_pixel_pct"] for m in metrics), default=0.0)
    draw.text(
        (pad, 12),
        f"{title}  |  {n} frames  |  peak motion Δ={max_delta:.1f}%",
        font=f_title,
        fill=(217, 197, 152),
    )
    for idx, ((t_ms, im), m) in enumerate(zip(frames, metrics)):
        r = idx // cols
        c = idx % cols
        x0 = pad + c * (thumb_w + pad)
        y0 = hdr_top + pad + r * (thumb_h + cell_hdr + pad)
        thumb = im.resize((thumb_w, thumb_h), Image.Resampling.LANCZOS)
        sheet.paste(thumb, (x0, y0 + cell_hdr))
        is_moving = m["active_pixel_pct"] > 0.25
        border = (52, 211, 153) if is_moving else (99, 213, 216)
        draw.rectangle([x0 - 1, y0 + cell_hdr - 1, x0 + thumb_w, y0 + cell_hdr + thumb_h], outline=border, width=2)
        tag = f"#{idx}  +{t_ms / 1000.0:.2f}s  Δ={m['active_pixel_pct']:.1f}% (L1 {m['mean_l1_delta']:.2f})"
        draw.text((x0 + 3, y0 + 7), tag, font=f_lbl, fill=border if idx > 0 else (232, 248, 248))
    out_path.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out_path, format="PNG")


def main() -> int:
    ap = argparse.ArgumentParser(description="Capture sequential ADB screenshots and stitch an animation timelapse contact sheet.")
    ap.add_argument("--serial", default="", help="ADB device serial (auto-detects if omitted)")
    ap.add_argument("--frames", type=int, default=6, help="Number of frames to capture")
    ap.add_argument("--interval-ms", type=int, default=220, help="Target interval between frames (ms)")
    ap.add_argument("--out-dir", required=True, help="Directory to store individual frame PNGs and JSON report")
    ap.add_argument("--contact-sheet", default="", help="Contact sheet PNG path (defaults to <out-dir>/timelapse_sheet.png)")
    ap.add_argument("--nav", default="", help="Optional SenviaHomeActivity senvia_nav route to fire before capture")
    ap.add_argument("--trigger-cmd", default="", help="Optional SenviaHomeActivity senvia_cmd to fire before capture")
    ap.add_argument("--initial-delay-ms", type=int, default=180, help="Wait time after trigger before Frame 0")
    ap.add_argument("--on-device-burst", action="store_true", help="Write screencap PNGs into /data/local/tmp first for lower jitter")
    ap.add_argument("--title", default="SenviaOS ADB Timelapse", help="Contact sheet header title")
    args = ap.parse_args()

    adb_bin = pick_adb_bin()
    serial = resolve_serial(adb_bin, args.serial)
    adb_cmd = adb_prefix(adb_bin, serial)
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    sheet_path = Path(args.contact_sheet) if args.contact_sheet else (out_dir / "timelapse_sheet.png")

    if args.nav or args.trigger_cmd:
        am = adb_cmd + [
            "shell", "am", "start", "-n", "com.senvia.workspace/.shell.SenviaHomeActivity",
            "--activity-clear-top", "--activity-single-top",
        ]
        if args.nav:
            am += ["--es", "senvia_nav", args.nav]
        if args.trigger_cmd:
            am += ["--es", "senvia_cmd", args.trigger_cmd]
        subprocess.run(am, check=True, stdout=subprocess.DEVNULL)
        time.sleep(max(0.0, args.initial_delay_ms / 1000.0))

    n_frames = max(2, args.frames)
    if args.on_device_burst:
        frames = capture_burst_on_device(adb_cmd, n_frames, args.interval_ms)
    else:
        frames = []
        t0 = time.monotonic()
        for i in range(n_frames):
            t_start = time.monotonic()
            im = capture_frame_usb(adb_cmd)
            rel_ms = int(round((time.monotonic() - t0) * 1000.0))
            frames.append((rel_ms, im))
            if i + 1 < n_frames and args.interval_ms > 0:
                elapsed_ms = (time.monotonic() - t_start) * 1000.0
                rem_s = (args.interval_ms - elapsed_ms) / 1000.0
                if rem_s > 0.0:
                    time.sleep(rem_s)

    for idx, (_, im) in enumerate(frames):
        im.save(out_dir / f"frame_{idx:02d}.png", format="PNG")

    metrics = compute_deltas(frames)
    build_contact_sheet(frames, metrics, sheet_path, args.title)

    report = {
        "serial": serial,
        "frames": n_frames,
        "interval_ms": args.interval_ms,
        "mode": "on_device_burst" if args.on_device_burst else "usb_exec_out",
        "nav": args.nav,
        "trigger_cmd": args.trigger_cmd,
        "contact_sheet": str(sheet_path.resolve()),
        "metrics": metrics,
        "motion_detected": any(m["active_pixel_pct"] > 0.25 for m in metrics[1:]),
    }
    (out_dir / "timelapse_report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
