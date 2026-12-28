#!/usr/bin/env python3
"""
SenviaOS v1.8.4 — Glyphstream Cross-Module Event Bus & Provenance Ledger.
Shared lightweight JSONL ledger with chained SHA-256 digests connecting all 10 SenviaOS Mariner
desktop modules (Hub, PID, Sentia Brain, Grove 3D, VDJ/Synth, Simulators, OBD-II, SenviaGuard,
Files/CAD, and XFCE Canopy HUD).
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import time
from pathlib import Path

DEFAULT_LEDGER_PATHS = (
    Path("/var/log/senvia/glyphstream.jsonl"),
    Path.home() / ".local/share/senvia/glyphstream.jsonl",
    Path("/tmp/senvia_glyphstream.jsonl"),
)


def resolve_ledger_path(explicit: Path | None = None) -> Path:
    if explicit is not None:
        explicit.parent.mkdir(parents=True, exist_ok=True)
        return explicit
    for cand in DEFAULT_LEDGER_PATHS:
        try:
            cand.parent.mkdir(parents=True, exist_ok=True)
            if os.access(cand.parent, os.W_OK):
                return cand
        except Exception:
            continue
    return Path("/tmp/senvia_glyphstream.jsonl")


def emit_event(module: str, kind: str, summary: str, payload: dict | None = None, ledger_path: Path | None = None) -> dict:
    p = resolve_ledger_path(ledger_path)
    prev_hash = "0" * 16
    if p.is_file():
        try:
            lines = p.read_text(encoding="utf-8").splitlines()
            if lines:
                prev_hash = json.loads(lines[-1]).get("sha256", prev_hash)
        except Exception:
            pass
    rec = {
        "ts_ms": int(time.time() * 1000),
        "module": module,
        "kind": kind,
        "summary": summary,
        "payload": payload or {},
        "prev_sha256": prev_hash,
    }
    digest = hashlib.sha256(json.dumps(rec, sort_keys=True).encode("utf-8")).hexdigest()[:16]
    rec["sha256"] = digest
    with p.open("a", encoding="utf-8") as f:
        f.write(json.dumps(rec) + "\n")
    return rec


def tail_events(limit: int = 20, ledger_path: Path | None = None) -> list[dict]:
    p = resolve_ledger_path(ledger_path)
    if not p.is_file():
        return []
    out = []
    for line in p.read_text(encoding="utf-8").splitlines()[-limit:]:
        try:
            out.append(json.loads(line))
        except Exception:
            continue
    return out


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS Glyphstream Event Ledger CLI")
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--tail", type=int, default=0)
    args = ap.parse_args()

    if args.self_test:
        tmp = Path("/tmp/senvia_glyphstream_selftest.jsonl")
        if tmp.exists():
            tmp.unlink()
        e1 = emit_event("grove_3d", "QUADRIVIUM_STEP", "Generated 12-level cedar", {"depth": 12}, tmp)
        e2 = emit_event("sentia_brain", "STATE_TRANSITION", "User state -> FOCUSED", {"state": "FOCUSED"}, tmp)
        assert e2["prev_sha256"] == e1["sha256"]
        events = tail_events(10, tmp)
        assert len(events) == 2
        tmp.unlink(missing_ok=True)
        print("SENVIA_GLYPHSTREAM_SELF_TEST_OK", json.dumps({"events": 2, "chain_tip": e2["sha256"]}))
        return

    if args.tail > 0:
        print(json.dumps(tail_events(args.tail), indent=2))
        return
    print(json.dumps(tail_events(15), indent=2))


if __name__ == "__main__":
    main()
