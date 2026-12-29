#!/usr/bin/env python3
"""
SenviaOS v1.8.5 — Linux Peripheral Bus (USB-Serial, HID, Parallel IEEE-1284, BT),
Bidirectional Braille Translation (UEB Grade 1/2, 8-dot .BRF), Blind TTS Bridge,
and "Worth Saying" Salience & Advisement Gate (Python 3 stdlib only).
"""
from __future__ import annotations

import argparse
import glob
import json
import shutil
import subprocess
from pathlib import Path
from typing import Any

DOT1, DOT2, DOT3, DOT4, DOT5, DOT6, DOT7, DOT8 = (1 << i for i in range(8))
CELL_CAP = DOT6
CELL_NUM = 0x3C

LETTER_TO_CELL = {
    "a": 0x01, "b": 0x03, "c": 0x09, "d": 0x19, "e": 0x11,
    "f": 0x0B, "g": 0x1B, "h": 0x13, "i": 0x0A, "j": 0x1A,
    "k": 0x05, "l": 0x07, "m": 0x0D, "n": 0x1D, "o": 0x15,
    "p": 0x0F, "q": 0x1F, "r": 0x17, "s": 0x0E, "t": 0x1E,
    "u": 0x25, "v": 0x27, "w": 0x3A, "x": 0x2D, "y": 0x3D,
    "z": 0x35,
}
CELL_TO_LETTER = {v: k for k, v in LETTER_TO_CELL.items()}
DIGIT_TO_LETTER = {"1": "a", "2": "b", "3": "c", "4": "d", "5": "e", "6": "f", "7": "g", "8": "h", "9": "i", "0": "j"}
LETTER_TO_DIGIT = {v: k for k, v in DIGIT_TO_LETTER.items()}
PUNCT_TO_CELL = {",": 0x02, ";": 0x06, ":": 0x12, ".": 0x32, "!": 0x16, "?": 0x26, "'": 0x04, "-": 0x24}
CELL_TO_PUNCT = {v: k for k, v in PUNCT_TO_CELL.items()}

STRONG_SIGNS = [("with", 0x3E), ("and", 0x2F), ("for", 0x3F), ("the", 0x2E), ("of", 0x37)]
DIGRAPH_SIGNS = [
    ("ing", 0x2C), ("ch", 0x21), ("gh", 0x23), ("sh", 0x29), ("th", 0x39), ("wh", 0x31),
    ("ed", 0x2B), ("er", 0x3B), ("ou", 0x33), ("ow", 0x2A), ("st", 0x0C), ("ar", 0x1C),
]
G2_CELL_TO_TEXT = {mask: tok for tok, mask in STRONG_SIGNS + DIGRAPH_SIGNS}
WORDSIGNS = {
    "but": "b", "can": "c", "do": "d", "every": "e", "from": "f", "go": "g", "have": "h",
    "just": "j", "knowledge": "k", "like": "l", "more": "m", "not": "n", "people": "p",
    "quite": "q", "rather": "r", "so": "s", "that": "t", "us": "u", "very": "v", "will": "w",
    "it": "x", "you": "y",
}
CHAR_TO_WORDSIGN = {v: k for k, v in WORDSIGNS.items()}
BRF_TABLE_64 = " A1B'K2L@CIF/MSP\"E3H9O6R^DJG>NTQ,*5<-U8V.%[$+X!&;:4\\0Z7(_?W]#Y)="


def discover_linux_peripherals() -> dict[str, list[str]]:
    def _g(pat: str) -> list[str]:
        return sorted(glob.glob(pat))[:16]

    return {
        "bt_rfcomm": _g("/dev/rfcomm*") + _g("/sys/class/bluetooth/*"),
        "usb_serial": _g("/dev/ttyACM*") + _g("/dev/ttyUSB*"),
        "usb_bt_hid": _g("/dev/hidraw*"),
        "parallel_ieee1284": _g("/dev/usb/lp*") + _g("/dev/lp[0-3]") + _g("/dev/parport[0-3]"),
    }


def translate_to_cells(text: str, mode: str = "grade2") -> list[int]:
    out: list[int] = []
    if mode == "brf8":
        for ch in text:
            if ch in " \n\t":
                out.append(0)
            elif "a" <= ch <= "z":
                out.append(LETTER_TO_CELL[ch])
            elif "A" <= ch <= "Z":
                out.append(LETTER_TO_CELL[ch.lower()] | DOT7)
            elif ch in DIGIT_TO_LETTER:
                out.append(LETTER_TO_CELL[DIGIT_TO_LETTER[ch]] | DOT8)
            elif ch in PUNCT_TO_CELL:
                out.append(PUNCT_TO_CELL[ch])
            elif ch in BRF_TABLE_64 and ch != " ":
                out.append(BRF_TABLE_64.index(ch) | DOT8)
            else:
                out.append(0x26 | DOT8)
        return out

    contracted = mode == "grade2"
    in_num = False
    i = 0
    while i < len(text):
        ch = text[i]
        if ch.isspace():
            in_num = False
            out.append(0)
            i += 1
            continue
        if ch.isdigit():
            if not in_num:
                out.append(CELL_NUM)
                in_num = True
            out.append(LETTER_TO_CELL[DIGIT_TO_LETTER[ch]])
            i += 1
            continue
        in_num = False
        if ch in PUNCT_TO_CELL:
            out.append(PUNCT_TO_CELL[ch])
            i += 1
            continue
        if contracted and ch.isalpha() and ord(ch) < 128:
            st = i
            while i < len(text) and text[i].isalpha() and ord(text[i]) < 128:
                i += 1
            word = text[st:i]
            low = word.lower()
            cap_first = word[0].isupper() and word[1:].islower()
            if low in WORDSIGNS and (len(word) == 1 or not word.isupper()):
                if cap_first:
                    out.append(CELL_CAP)
                out.append(LETTER_TO_CELL[WORDSIGNS[low]])
                continue
            strong_hit = next((m for t, m in STRONG_SIGNS if t == low), None)
            if strong_hit is not None and not word.isupper():
                if cap_first:
                    out.append(CELL_CAP)
                out.append(strong_hit)
                continue
            wi = 0
            while wi < len(word):
                if word[wi].isupper():
                    out.append(CELL_CAP)
                rem = low[wi:]
                ms = next(((t, m) for t, m in STRONG_SIGNS if rem.startswith(t)), None)
                if ms:
                    out.append(ms[1]); wi += len(ms[0]); continue
                md = next(((t, m) for t, m in DIGRAPH_SIGNS if rem.startswith(t) and not (t == "ing" and wi == 0)), None)
                if md:
                    out.append(md[1]); wi += len(md[0]); continue
                out.append(LETTER_TO_CELL.get(word[wi].lower(), 0))
                wi += 1
            continue
        if ch.isupper():
            out.append(CELL_CAP)
        out.append(LETTER_TO_CELL.get(ch.lower(), 0))
        i += 1
    return out


def cells_to_unicode(cells: list[int]) -> str:
    return "".join(chr(0x2800 + (c & 0xFF)) for c in cells)


def translate_from_cells(cells: list[int], mode: str = "grade2") -> str:
    out: list[str] = []
    cap_next = False
    in_num = False
    for idx, raw in enumerate(cells):
        c = raw & 0x3F
        if c == 0:
            cap_next = False; in_num = False; out.append(" "); continue
        if c == CELL_CAP:
            cap_next = True; continue
        if c == CELL_NUM:
            in_num = True; continue
        if in_num and c in CELL_TO_LETTER and CELL_TO_LETTER[c] in LETTER_TO_DIGIT:
            out.append(LETTER_TO_DIGIT[CELL_TO_LETTER[c]]); continue
        in_num = False
        if c in CELL_TO_PUNCT:
            out.append(CELL_TO_PUNCT[c]); cap_next = False; continue
        if mode == "grade2" and c in G2_CELL_TO_TEXT:
            tok = G2_CELL_TO_TEXT[c]
        else:
            prev_sp = idx == 0 or (cells[idx - 1] & 0x3F) == 0 or ((cells[idx - 1] & 0x3F) == CELL_CAP and (idx <= 1 or (cells[idx - 2] & 0x3F) == 0))
            next_brk = idx + 1 >= len(cells) or (cells[idx + 1] & 0x3F) == 0 or (cells[idx + 1] & 0x3F) in CELL_TO_PUNCT
            l = CELL_TO_LETTER.get(c, "")
            tok = CHAR_TO_WORDSIGN[l] if (mode == "grade2" and prev_sp and next_brk and l in CHAR_TO_WORDSIGN) else l
        if cap_next and tok:
            tok = tok[0].upper() + tok[1:]
            cap_next = False
        out.append(tok)
    return "".join(out)


def frame_usb_hid_0x41(cells: list[int]) -> bytes:
    n = max(1, min(80, len(cells)))
    return bytes([0x01, n] + [(c & 0xFF) for c in cells[:n]])


def frame_openbraille_baum(cells: list[int]) -> bytes:
    out = bytearray([0x1B, 0x01, len(cells) & 0xFF])
    xor = 0x01 ^ (len(cells) & 0xFF)
    for c in cells:
        b = c & 0xFF
        xor ^= b
        out.append(b)
        if b == 0x1B:
            out.append(0x1B)
    out.append(xor & 0xFF)
    return bytes(out)


def format_parallel_brf_doc(text: str, cols: int = 40, rows: int = 25) -> bytes:
    cells = translate_to_cells(text, "brf8")
    brf = "".join(BRF_TABLE_64[c & 0x3F] for c in cells)
    lines = [brf[i : i + cols] for i in range(0, len(brf), cols)] or [""]
    chunks: list[str] = []
    for idx, ln in enumerate(lines):
        chunks.append(ln.rstrip() + "\r\n")
        if (idx + 1) % rows == 0 and idx + 1 < len(lines):
            chunks.append("\x0c")
    chunks.append("\x0c")
    return "".join(chunks).encode("ascii", errors="replace")


def evaluate_worth_saying(
    tier: str,
    utility: float,
    confidence: float,
    urgency: float,
    occ: str = "OPEN",
    posture_weight: float = 0.55,
    idle_sec: float = 8.0,
    braille_active: bool = True,
) -> dict[str, Any]:
    if tier in ("SAFETY_CRITICAL", "USER_INVITED"):
        return {"verdict": "SPEAK_AND_BRAILLE_NOW", "net": 1.0}
    if tier == "AMBIENT_TRIVIA":
        return {"verdict": "SUPPRESS_LOW_VALUE", "net": -1.0}
    if tier == "PROACTIVE_ADVICE_OFFER" and confidence < 0.72:
        return {"verdict": "SUPPRESS_LOW_CERTAINTY", "net": 0.0}
    occ_cost = {"SLEEP": 0.98, "FOCUS": 0.85, "DRIVE": 0.72, "MUSIC": 0.65, "OPEN": 0.18}.get(occ.upper(), 0.40)
    cost = min(1.35, occ_cost + (0.35 if idle_sec < 2.5 else 0.0))
    net = (0.45 * utility + 0.35 * urgency + 0.15) * confidence - cost * posture_weight
    if net >= 0.28:
        v = "SPEAK_AND_BRAILLE_NOW"
    elif braille_active and net >= 0.14:
        v = "BRAILLE_SILENT_CELLS_ONLY"
    else:
        v = "SUPPRESS_HIGH_INTERRUPTION_COST"
    return {"verdict": v, "net": round(net, 3)}


def try_speak_local(text: str) -> bool:
    for cmd in (["espeak-ng", text], ["spd-say", text], ["say", text]):
        if shutil.which(cmd[0]):
            try:
                subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                return True
            except OSError:
                continue
    return False


def _self_test() -> None:
    sample = "The Sanctuary Grove with Braille and voice"
    cells = translate_to_cells(sample, "grade2")
    rev = translate_from_cells(cells, "grade2")
    assert rev == sample, f"Grade 2 round-trip mismatch: {rev!r} vs {sample!r}"
    assert len(cells) < len(sample), "Grade 2 must contract text"
    hid = frame_usb_hid_0x41(cells[:40])
    assert hid[0] == 0x01 and hid[1] == min(40, len(cells))
    baum = frame_openbraille_baum([0x1B, 0x01, 0x2E])
    assert baum[:3] == b"\x1b\x01\x03" and baum.count(0x1B) >= 3
    brf_bytes = format_parallel_brf_doc(sample)
    assert brf_bytes.endswith(b"\x0c") and b"\r\n" in brf_bytes
    assert evaluate_worth_saying("SAFETY_CRITICAL", 1.0, 1.0, 1.0, "SLEEP")["verdict"] == "SPEAK_AND_BRAILLE_NOW"
    assert evaluate_worth_saying("AMBIENT_TRIVIA", 0.2, 0.9, 0.0)["verdict"] == "SUPPRESS_LOW_VALUE"
    assert evaluate_worth_saying("PROACTIVE_ADVICE_OFFER", 0.8, 0.4, 0.5)["verdict"] == "SUPPRESS_LOW_CERTAINTY"
    print("SENVIA_BRAILLE_HID_SELF_TEST_OK", json.dumps({
        "grade2_cells": len(cells),
        "raw_chars": len(sample),
        "unicode_sample": cells_to_unicode(cells[:12]),
        "hid_bytes": len(hid),
    }))


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS Linux Braille / USB-HID / Parallel / Blind TTS Pipeline")
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--status-json", action="store_true")
    ap.add_argument("--translate", nargs=2, metavar=("MODE", "TEXT"))
    ap.add_argument("--speak", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        _self_test(); return
    if args.translate:
        mode, txt = args.translate
        cells = translate_to_cells(txt, mode)
        if args.speak:
            try_speak_local(txt)
        print(json.dumps({"mode": mode, "unicode": cells_to_unicode(cells), "reverse": translate_from_cells(cells, mode), "cells": len(cells)}))
        return
    print(json.dumps({"event": "linux_braille_status", "peripherals": discover_linux_peripherals(), "tts_bins": [b for b in ("espeak-ng", "spd-say", "say") if shutil.which(b)]}, indent=2))


if __name__ == "__main__":
    main()
