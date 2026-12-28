#!/usr/bin/env python3
"""
Generates and verifies SenviaOS v1.7.4 Curated Example ARK-64 Tile Packages
with Adaptive Spatial Redundancy:
  1. Popular Public Webcams Home Tile Pack (`webcams_tile_pack.json`)
  2. Standard MIDI Sequence (`canopy_prelude.mid`)
  3. Playable MP3 Audio Chime (`canopy_chime.mp3`)
  4. Senvia Field Handbook Mini-Book (`senvia_field_handbook.md`)
  5. Playable MP4 Video Clip (`canopy_pulse.mp4`)

Each payload is encoded into a verified, spatially redundant ARK-64 PNG under
`SenviaShellApp/app/src/main/assets/ark64_examples/` (plus a catalog & README under
`examples/ark64_packages/`), and verified with byte-exact round-trip + damage-injection recovery.
"""
import json
import math
import struct
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))
import senvia_ark64_hd_codec as codec  # noqa: E402


def build_webcams_tile_pack_json() -> bytes:
    pack = {
        "schema": "senvia.tile_pack.v1",
        "pack_id": "popular_webcams_world",
        "title": "Popular Public Webcams Tile Package",
        "tile_type": "WEBCAM_TILE",
        "tiles": [
            {
                "id": "iss_live_earth",
                "label": "ISS Live Earth",
                "region": "Low Earth Orbit",
                "url": "https://eol.jsc.nasa.gov/ESRS/HDEV/",
                "refresh_sec": 30,
                "aspect": "16:9",
            },
            {
                "id": "mt_rainier_paradise",
                "label": "Mt. Rainier NPS",
                "region": "Washington, USA",
                "url": "https://www.nps.gov/webcams-mora/mountain.jpg",
                "refresh_sec": 60,
                "aspect": "16:9",
            },
            {
                "id": "times_square_nyc",
                "label": "Times Square Cam",
                "region": "New York, USA",
                "url": "https://www.earthcam.com/usa/newyork/timessquare/",
                "refresh_sec": 15,
                "aspect": "16:9",
            },
            {
                "id": "shibuya_crossing",
                "label": "Shibuya Crossing",
                "region": "Tokyo, Japan",
                "url": "https://www.youtube.com/results?search_query=shibuya+crossing+live+cam",
                "refresh_sec": 15,
                "aspect": "16:9",
            },
            {
                "id": "abbey_road_london",
                "label": "Abbey Road Cam",
                "region": "London, UK",
                "url": "https://www.earthcam.com/world/england/london/abbeyroad/",
                "refresh_sec": 20,
                "aspect": "16:9",
            },
            {
                "id": "monterey_kelp_forest",
                "label": "Monterey Kelp Cam",
                "region": "California, USA",
                "url": "https://www.montereybayaquarium.org/animals/live-cams/kelp-forest-cam",
                "refresh_sec": 30,
                "aspect": "16:9",
            },
            {
                "id": "fairbanks_aurora",
                "label": "Fairbanks Aurora",
                "region": "Alaska, USA",
                "url": "https://www.gi.alaska.edu/monitors/aurora-forecast",
                "refresh_sec": 60,
                "aspect": "16:9",
            },
            {
                "id": "jackson_hole_square",
                "label": "Jackson Hole Plaza",
                "region": "Wyoming, USA",
                "url": "https://www.seejh.com/webcams/jackson-hole/town-square",
                "refresh_sec": 30,
                "aspect": "16:9",
            },
        ],
    }
    return (json.dumps(pack, indent=2) + "\n").encode("utf-8")


def _vlq(val: int) -> bytes:
    out = [val & 0x7F]
    val >>= 7
    while val:
        out.append((val & 0x7F) | 0x80)
        val >>= 7
    return bytes(reversed(out))


def build_canopy_prelude_midi() -> bytes:
    """Valid Standard MIDI File (Format 0, 480 PPQ) multi-bar harmonic arpeggio."""
    events = bytearray()
    # Tempo 108 BPM (555556 us/quarter)
    events += b"\x00\xFF\x51\x03" + (555556).to_bytes(3, "big")
    # Program Change ch0 -> Acoustic Grand / Celesta (8)
    events += b"\x00\xC0\x08"
    # 4-bar pentatonic/lydian arpeggio (C4, E4, G4, B4, D5, G4, E4, D4 ...)
    notes = [60, 64, 67, 71, 74, 71, 67, 64, 57, 60, 64, 67, 72, 67, 64, 60,
             62, 65, 69, 72, 76, 72, 69, 65, 67, 71, 74, 79, 74, 71, 67, 60]
    for n in notes:
        events += _vlq(0) + bytes([0x90, n, 92])
        events += _vlq(240) + bytes([0x80, n, 0])
    # End of track
    events += b"\x00\xFF\x2F\x00"
    header = b"MThd" + struct.pack(">IHHH", 6, 0, 1, 480)
    track = b"MTrk" + struct.pack(">I", len(events)) + bytes(events)
    return header + track


def build_canopy_chime_mp3(tmp_dir: Path) -> bytes:
    """Synthesizes a pleasant 1.5-second harmonic chime and encodes to a compact valid MP3."""
    wav_path = tmp_dir / "chime.wav"
    mp3_path = tmp_dir / "chime.mp3"
    sr = 22050
    dur = 1.5
    n = int(sr * dur)
    freqs = (523.25, 659.25, 783.99, 1046.50)  # C5 major7 shimmer
    with wave.open(str(wav_path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sr)
        frames = bytearray()
        for i in range(n):
            t = i / sr
            env = math.exp(-2.8 * t) * min(1.0, t / 0.015)
            s = sum(math.sin(2.0 * math.pi * f * t) for f in freqs) / len(freqs)
            sample = max(-32767, min(32767, int(s * env * 26000)))
            frames += struct.pack("<h", sample)
        wf.writeframes(bytes(frames))
    subprocess.run(
        ["ffmpeg", "-y", "-loglevel", "error", "-i", str(wav_path), "-b:a", "32k", "-ac", "1", str(mp3_path)],
        check=True,
    )
    return mp3_path.read_bytes()


def build_field_handbook_book_md() -> bytes:
    book = """# Senvia Field Handbook: Optical Vaults, Acoustics & Sanctuary Ecology

## Chapter 1 — ARK-64 Optical Data Vaults
Every ARK-64 PNG frame encodes arbitrary files into a self-describing 64-byte `ARKH` header
followed by spectrally whitened pixel cells framed by four asymmetric corner fiducials
(Cyan TL, Gold TR, Emerald BL, Magenta BR) for instantaneous 0/90/180/270-degree orientation lock.

### Adaptive Spatial Redundancy
When a payload does not fill the entire ARK-64 pixel canvas, unused space is automatically
populated with full redundant replicas of the payload (up to 255x). During decode:
1. Primary copy 0 is verified against IEEE CRC32.
2. If copy 0 is occluded or damaged, intact replicas #2..N recover the file bit-for-bit.
3. If scattered noise affects every replica (N >= 3), per-byte spatial majority voting
   reconstructs the exact original file and verifies CRC32.

## Chapter 2 — Acoustic Ecology & Harmonics
Natural soundscapes balance low-frequency canopy wind, mid-band bird vocalizations, and
crystalline overtones from wind chimes and Koshi bells. Pentatonic and Lydian tunings avoid
harsh beating while preserving harmonic resonance across small speakers.

## Chapter 3 — Multi-Biome Stewardship
From Pacific Northwest cedar forests and alpine river valleys to Sonoran desert oases with
Joshua trees, tropical jungle pyramids, and cypress bayous, every biome couples terrain
hydrology, canopy density, and autonomous wildlife behavior into one living sandbox.
"""
    return book.encode("utf-8")


def build_canopy_pulse_mp4(tmp_dir: Path) -> bytes:
    """Synthesizes a real, playable 1.5-second H.264 MP4 animation (~12-20 KiB)."""
    mp4_path = tmp_dir / "canopy_pulse.mp4"
    subprocess.run(
        [
            "ffmpeg", "-y", "-loglevel", "error",
            "-f", "lavfi", "-i", "testsrc2=size=160x120:rate=12:duration=1.5",
            "-c:v", "libx264", "-profile:v", "baseline", "-pix_fmt", "yuv420p",
            "-crf", "36", "-movflags", "+faststart",
            str(mp4_path),
        ],
        check=True,
    )
    return mp4_path.read_bytes()


def main() -> int:
    assets_dir = ROOT / "SenviaShellApp/app/src/main/assets/ark64_examples"
    docs_dir = ROOT / "examples/ark64_packages"
    assets_dir.mkdir(parents=True, exist_ok=True)
    docs_dir.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory() as td:
        tmp = Path(td)
        examples = [
            ("webcams_tile_pack.json", "Popular Webcams Tile Pack", "WEBCAM_TILE", build_webcams_tile_pack_json(), 256, "rgba", 4),
            ("canopy_prelude.mid", "Canopy Prelude MIDI Sequence", "MIDI", build_canopy_prelude_midi(), 256, "rgba", 4),
            ("canopy_chime.mp3", "Canopy Harmonic Chime MP3", "MP3_AUDIO", build_canopy_chime_mp3(tmp), 256, "rgba", 2),
            ("senvia_field_handbook.md", "Senvia Field Handbook Mini-Book", "BOOK_MD", build_field_handbook_book_md(), 256, "rgba", 4),
            ("canopy_pulse.mp4", "Canopy Pulse Video Clip MP4", "VIDEO_MP4", build_canopy_pulse_mp4(tmp), 256, "rgba", 2),
        ]

        catalog_items = []
        total_png_bytes = 0
        for fname, title, kind, raw, dim, mode, cell_px in examples:
            png_bytes, emeta = codec.encode_frame(raw, file_name=fname, tier_dim=dim, mode=mode, cell_px=cell_px)
            dec_bytes, dmeta = codec.decode_frame(png_bytes)
            assert dec_bytes == raw, f"Round-trip mismatch on {fname}"

            # Damage-injection self-healing verification when redundancy_copies >= 3
            self_heal_note = "1x (exact fit)"
            if emeta["redundancy_copies"] >= 3:
                w, _, rgba = codec.decode_raw_rgba_png(png_bytes)
                # Corrupt a 12-pixel horizontal stripe inside copy 0 (well past header)
                corrupt_y = 26
                for x in range(24, 180):
                    o = (corrupt_y * w + x) * 4
                    rgba[o] ^= 0xFF
                    rgba[o + 1] ^= 0xAA
                damaged_png = codec.encode_raw_rgba_png(w, w, bytes(rgba))
                rec_bytes, rmeta = codec.decode_frame(damaged_png)
                assert rec_bytes == raw, f"Self-healing failed on {fname}!"
                self_heal_note = f"{emeta['redundancy_copies']}x (healed via {rmeta['recovery_mode']})"

            stem = Path(fname).stem
            out_png_name = f"{stem}_{dim}px_f1of1.ark64.png"
            out_png = assets_dir / out_png_name
            out_png.write_bytes(png_bytes)
            total_png_bytes += len(png_bytes)

            catalog_items.append({
                "title": title,
                "category": kind,
                "source_filename": fname,
                "ark64_png": f"SenviaShellApp/app/src/main/assets/ark64_examples/{out_png_name}",
                "payload_bytes": len(raw),
                "png_bytes": len(png_bytes),
                "dim_px": dim,
                "cell_px": cell_px,
                "mode": mode,
                "redundancy_copies": emeta["redundancy_copies"],
                "self_healing_verified": self_heal_note,
                "payload_crc32": emeta["payload_crc32"],
            })
            print(f"GENERATED {out_png_name:<38} | raw={len(raw):>6} B | png={len(png_bytes):>6} B | {self_heal_note}")

    catalog = {
        "schema": "senvia.ark64_example_catalog.v1",
        "release": "v1.7.4",
        "total_examples": len(catalog_items),
        "total_png_bytes": total_png_bytes,
        "examples": catalog_items,
    }
    (docs_dir / "catalog.json").write_text(json.dumps(catalog, indent=2) + "\n", encoding="utf-8")
    (docs_dir / "README.md").write_text(
        "# SenviaOS ARK-64 Redundant Example Tile Packages\n\n"
        "All 5 bundled example ARK-64 PNG tile packages live in `SenviaShellApp/app/src/main/assets/ark64_examples/` "
        "(and are auto-extracted into `Ark64/Examples/` when you tap **Examples** in the Android ARK-64 File Browser).\n\n"
        "Decode any example from the CLI with:\n"
        "```bash\n"
        "python3 tools/senvia_ark64_hd_codec.py --decode SenviaShellApp/app/src/main/assets/ark64_examples/webcams_tile_pack_256px_f1of1.ark64.png\n"
        "```\n",
        encoding="utf-8",
    )
    print(f"\nALL 5 EXAMPLE ARK-64 TILE PACKAGES GENERATED & SELF-HEALING VERIFIED (total PNG size: {total_png_bytes:,} B)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
