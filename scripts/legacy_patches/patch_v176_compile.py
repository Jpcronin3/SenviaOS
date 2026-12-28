#!/usr/bin/env python3
"""SenviaOS v1.7.6 targeted compilation repair."""

from pathlib import Path
from datetime import datetime
import argparse
import os
import re
import shutil
import sys
import tempfile

parser = argparse.ArgumentParser()
parser.add_argument("--check", action="store_true")
args = parser.parse_args()

BASE = (
    Path.cwd()
    / "SenviaShellApp/app/src/main/java/com/senvia/workspace"
)

QUAD = BASE / "grove/GroveQuadriviumGrowthEngine.kt"
MIND = BASE / "audio/SentiaSituationalMindAndUserState.kt"
TERM = BASE / "terminal/SenviaTerminalActivity.kt"
PLAYER = BASE / "audio/SenviaAudioPlayer.kt"


def abort(message):
    raise SystemExit("[ABORT] " + message)


# Validate required files.
files = (QUAD, MIND, TERM, PLAYER)

for path in files:
    if not path.is_file():
        abort("Missing file: " + str(path))

original = {}

for path in files:
    original[path] = path.read_bytes()

sources = {}

for path in files:
    try:
        sources[path] = original[path].decode("utf-8")
    except UnicodeDecodeError:
        abort("Invalid UTF-8: " + str(path))


# Validate video player API.
player_source = sources.get(PLAYER, "")

if not re.search(
    r"\bobject\s+SenviaVideoPlayerUi\b",
    player_source
):
    abort("Video player declaration missing")

if "primaryPlayerViewportAttached" not in player_source:
    abort("Video player property missing")

if not re.search(
    r"^package\s+com\.senvia\.workspace\.audio\s*$",
    player_source,
    re.MULTILINE
):
    abort("Unexpected video player package")


changes = {}


def replace_once(path, old, new):
    source = sources.get(path, "")

    old_count = source.count(old)
    new_count = source.count(new)

    if old_count == 1 and new_count == 0:
        changes[path] = source.replace(old, new, 1)
        print("[PATCH]", path.name)

    elif old_count == 0 and new_count == 1:
        print("[SKIP] Already corrected:", path.name)

    else:
        abort(
            "Unexpected pattern in "
            + path.name
            + ": old="
            + str(old_count)
            + ", new="
            + str(new_count)
        )


# FIX 1: SplitMix64 unsigned constant.
replace_once(
    QUAD,
    "0x9E3779B97F4A7C15L.toLong()",
    "0x9E3779B97F4A7C15UL.toLong()"
)


# FIX 2: Video player namespace.
replace_once(
    MIND,
    "com.senvia.workspace.files.SenviaVideoPlayerUi",
    "com.senvia.workspace.audio.SenviaVideoPlayerUi"
)


# FIX 3: Terminal ViewGroup import.
term_source = sources.get(TERM, "")

required_import = "import android.view.ViewGroup"

if re.search(
    r"^import\s+android\.view\.ViewGroup\s*$",
    term_source,
    re.MULTILINE
):
    print("[SKIP] ViewGroup already imported")

else:
    lines = term_source.splitlines(keepends=True)

    package_positions = [
        index
        for index, line in enumerate(lines)
        if line.strip()
        == "package com.senvia.workspace.terminal"
    ]

    if len(package_positions) != 1:
        abort("Unexpected Terminal package declaration")

    position = package_positions[0] + 1

    lines.insert(
        position,
        "\n" + required_import + "\n"
    )

    changes[TERM] = "".join(lines)
    print("[PATCH]", TERM.name)


print()
print("Planned file changes:", len(changes))

if args.check:
    print("[CHECK PASS] No files modified")
    sys.exit(0)

if not changes:
    print("[OK] All corrections already present")
    sys.exit(0)


# Check for concurrent source modifications.
for path in changes:
    if path.read_bytes() != original.get(path):
        abort("Source changed during inspection: " + path.name)


# Unique backup directory outside source tree.
timestamp = datetime.now().strftime("%Y%m%d_%H%M%S_%f")

backup_dir = (
    Path.home()
    / ".senvia_patch_backups"
    / ("v176_compile_" + timestamp)
)

backup_dir.mkdir(parents=True, exist_ok=False)

for path in changes:
    shutil.copy2(
        path,
        backup_dir / path.name
    )

print("[BACKUP]", backup_dir)


# Prepare replacement files before changing originals.
candidates = {}

try:
    for path, content in changes.items():
        with tempfile.NamedTemporaryFile(
            mode="wb",
            dir=path.parent,
            prefix=".senvia_candidate_",
            delete=False
        ) as temporary:
            candidate = Path(temporary.name)
            temporary.write(content.encode("utf-8"))

        candidates[path] = candidate
        shutil.copymode(path, candidate)

    # Recheck originals before committing.
    for path in changes:
        if path.read_bytes() != original.get(path):
            raise RuntimeError(
                "Source changed before commit: " + path.name
            )

    # Commit replacements.
    for path, candidate in candidates.items():
        os.replace(candidate, path)
        print("[UPDATED]", path.name)

    # Verify all three final corrections.
    assert (
        "0x9E3779B97F4A7C15UL.toLong()"
        in QUAD.read_text(encoding="utf-8")
    )

    assert (
        "com.senvia.workspace.audio.SenviaVideoPlayerUi"
        in MIND.read_text(encoding="utf-8")
    )

    assert re.search(
        r"^import\s+android\.view\.ViewGroup\s*$",
        TERM.read_text(encoding="utf-8"),
        re.MULTILINE
    )

except Exception as error:
    print("[ERROR]", error)
    print("[ROLLBACK] Restoring original files")

    for path in changes:
        backup = backup_dir / path.name
        if backup.is_file():
            shutil.copy2(backup, path)

    abort("Patch failed; originals restored")

finally:
    for candidate in candidates.values():
        if candidate.exists():
            candidate.unlink()


print()
print("[SUCCESS] All three corrections verified")
print("[BACKUPS]", backup_dir)
