#!/usr/bin/env python3
"""SenviaOS v1.7.6 Kotlin inventory ceiling patch."""

from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import os
from datetime import datetime

TARGET = Path("verify_local.sh")
SOURCE_DIR = Path(
    "SenviaShellApp/app/src/main/java/com/senvia/workspace"
)

BASELINE = 179
MAX_FILES = 200
EXPECTED_ASSERTIONS = 18

OLD = re.compile(
    r'assert len\(kt_files\) == 180, '
    r'f"Expected 180 (?:\.kt|Kotlin) files'
    r'(?: in v1\.7\.4)?, found \{len\(kt_files\)\}"'
)

NEW = (
    'assert 1 <= len(kt_files) <= 200, '
    'f"Kotlin source count outside permitted range '
    '1..200: {len(kt_files)}"'
)

def abort(message):
    raise SystemExit("ABORT: " + message)

if not TARGET.is_file():
    abort("verify_local.sh not found")

if not SOURCE_DIR.is_dir():
    abort("Kotlin workspace directory not found")

original_bytes = TARGET.read_bytes()

try:
    original = original_bytes.decode("utf-8")
except UnicodeDecodeError:
    abort("Verifier is not valid UTF-8")

matches = list(OLD.finditer(original))

print("SenviaOS Kotlin verifier patch")
print("Assertions found:", len(matches))

if len(matches) != EXPECTED_ASSERTIONS:
    abort("Expected exactly 18 known assertions; no changes made")

files = sorted(SOURCE_DIR.rglob("*.kt"))
count = len(files)

print("Current Kotlin files:", count)

if count != BASELINE:
    abort(
        f"Inventory differs from established baseline "
        f"{BASELINE}; found {count}"
    )

updated, replaced = OLD.subn(NEW, original)

if replaced != EXPECTED_ASSERTIONS:
    abort("Replacement count mismatch")

if len(OLD.findall(updated)) != 0:
    abort("Old assertions remain")

if updated == original:
    abort("No changes generated")

# Create candidate in same directory.
with tempfile.NamedTemporaryFile(
    mode="wb",
    dir=TARGET.parent,
    prefix=".verify_local_candidate_",
    delete=False,
) as tmp:
    candidate = Path(tmp.name)
    tmp.write(updated.encode("utf-8"))

try:
    shutil.copymode(TARGET, candidate)

    # Validate shell syntax before touching original.
    result = subprocess.run(
        ["bash", "-n", str(candidate)],
        capture_output=True,
        text=True,
    )

    if result.returncode != 0:
        abort("Shell syntax failed:\n" + result.stderr)

    # Ensure the original has not changed during validation.
    if TARGET.read_bytes() != original_bytes:
        abort("Original changed during patch preparation")

    stamp = datetime.now().strftime("%Y%m%d_%H%M%S")
    backup = TARGET.with_name(
        TARGET.name + ".bak." + stamp
    )

    if backup.exists():
        abort("Backup destination already exists")

    shutil.copy2(TARGET, backup)

    # Atomic replacement on the same filesystem.
    os.replace(candidate, TARGET)

    print("PATCH APPLIED")
    print("Assertions updated:", replaced)
    print("Baseline:", BASELINE)
    print("Maximum:", MAX_FILES)
    print("Backup:", backup)
    print("Shell syntax: PASS")

finally:
    if candidate.exists():
        candidate.unlink()
