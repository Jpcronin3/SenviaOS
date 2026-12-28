#!/usr/bin/env python3
"""Safely upgrade an existing SenviaOS 1.1.4–1.3.5 folder to v1.3.5 with full pre-write backup & protected user state."""

from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import sys
import time
import zipfile
from pathlib import Path

PROTECTED_PREFIXES = (
    "grove/backups/",
    "grove/quarantine/",
    "scrolls/",
    "exports/",
    "Scrolls/",
    "Exports/",
    "Heritage/",
    "heritage/",
    "Logs/",
    "logs/",
)
PROTECTED_EXACT = {
    "grove/cortex.db",
    "grove/proposals.db",
    "grove/axioms_user.json",
    "guard/auto_rules.json",
    "guard_network_rules_export.json",
    "guard_network_connections.csv",
    "senvia_custom_pages.json",
    "senvia_saved_tiles_vault.json",
    "mechanic_ear_episodic_ledger.json",
    "mechanic_ear_profiles.json",
    "sentia_webui_sessions.json",
    "sentia_intro_script.md",
    "senvia_t9_kneser_ney.json",
    "potos_heritage_registry.json",
    "logs/crash_last.txt",
    "logs/crash_history.log",
    "Logs/crash_last.txt",
    "Logs/crash_history.log",
    "PROVENANCE.md",
    ".jan/LEDGER.csv",
}

def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()

def is_protected(rel_posix: str) -> bool:
    if rel_posix in PROTECTED_EXACT:
        return True
    return any(rel_posix.startswith(prefix) for prefix in PROTECTED_PREFIXES)

def main() -> int:
    parser = argparse.ArgumentParser(
        description="Backup and patch an existing SenviaOS 1.1.4–1.3.5 folder to v1.3.5."
    )
    parser.add_argument("--target", type=Path, required=True, help="Path to existing SenviaOS folder")
    parser.add_argument(
        "--zip",
        type=Path,
        default=Path("SenviaOS-Magisk-UI-Kit-v1.3.5.zip"),
        help="Path to SenviaOS-Magisk-UI-Kit-v1.3.5.zip",
    )
    parser.add_argument("--dry-run", action="store_true", help="Preview changes without modifying disk")
    args = parser.parse_args()

    target_dir = args.target.resolve()
    zip_path = args.zip.resolve()
    if not target_dir.is_dir():
        print(f"[PATCH ERROR] Target directory not found: {target_dir}", file=sys.stderr)
        return 1
    if not zip_path.is_file():
        print(f"[PATCH ERROR] v1.3.5 ZIP archive not found: {zip_path}", file=sys.stderr)
        return 1

    timestamp = time.strftime("%Y%m%d_%H%M%S")
    backup_dir = target_dir.parent / f"{target_dir.name}_backup_pre_1.3.5_{timestamp}"

    to_update: list[tuple[str, bytes]] = []
    to_add: list[tuple[str, bytes]] = []
    unchanged: list[str] = []
    skipped_protected: list[str] = []

    with zipfile.ZipFile(zip_path, "r") as zf:
        infos = [i for i in zf.infolist() if not i.is_dir()]
        parts = [i.filename.split("/", 1) for i in infos]
        strip_top = len({p[0] for p in parts if len(p) > 1}) == 1 and all(len(p) > 1 for p in parts)

        for info in sorted(infos, key=lambda i: i.filename):
            raw_rel = info.filename.split("/", 1)[1] if strip_top else info.filename
            rel_posix = Path(raw_rel).as_posix()
            dest_path = (target_dir / rel_posix).resolve()
            if target_dir not in dest_path.parents and dest_path != target_dir:
                print(f"[PATCH ERROR] Unsafe path in archive: {rel_posix}", file=sys.stderr)
                return 1
            if is_protected(rel_posix):
                skipped_protected.append(rel_posix)
                continue
            new_data = zf.read(info.filename)
            if len(new_data) < 6:
                print(f"[PATCH ERROR] Truncated archive entry (<6 bytes): {rel_posix}", file=sys.stderr)
                return 1
            if dest_path.is_file():
                if sha256_bytes(dest_path.read_bytes()) == sha256_bytes(new_data):
                    unchanged.append(rel_posix)
                else:
                    to_update.append((rel_posix, new_data))
            else:
                to_add.append((rel_posix, new_data))

    print("=== SenviaOS -> v1.3.5 Safe Patch Plan ===")
    print(f"Target folder     : {target_dir}")
    print(f"Backup location   : {backup_dir}")
    print(f"Files to overwrite: {len(to_update)}")
    print(f"New files to add  : {len(to_add)}")
    print(f"Already identical : {len(unchanged)}")
    print(f"Protected skipped : {len(skipped_protected)}")

    if args.dry_run:
        return 0
    if not to_update and not to_add:
        print("Target folder is already at v1.3.5; nothing to patch.")
        return 0

    backup_dir.mkdir(parents=True, exist_ok=False)
    rollback_record = {
        "source_target": str(target_dir),
        "backup_dir": str(backup_dir),
        "timestamp": timestamp,
        "overwritten_files": [],
        "added_files": [rel for rel, _ in to_add],
    }
    for rel_posix, _ in to_update:
        src_file = target_dir / rel_posix
        bak_file = backup_dir / rel_posix
        bak_file.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src_file, bak_file)
        rollback_record["overwritten_files"].append(
            {"path": rel_posix, "original_sha256": sha256_bytes(src_file.read_bytes())}
        )
    (backup_dir / "rollback_manifest.json").write_text(json.dumps(rollback_record, indent=2) + "\n", encoding="utf-8")

    for rel_posix, data in to_update + to_add:
        dest_file = target_dir / rel_posix
        dest_file.parent.mkdir(parents=True, exist_ok=True)
        dest_file.write_bytes(data)
        if rel_posix.endswith(".sh") or "/bin/" in rel_posix:
            dest_file.chmod(0o755)

    print(f"Applied {len(to_update)} update(s) and {len(to_add)} new file(s) for SenviaOS v1.3.5.")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
