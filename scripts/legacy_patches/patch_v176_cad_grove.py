#!/usr/bin/env python3
"""SenviaOS v1.7.6: CAD reference and Grove import repair."""

from pathlib import Path
from datetime import datetime
import sys
import shutil
import re

ROOT = Path.cwd()
BASE = ROOT / "SenviaShellApp/app/src/main/java/com/senvia/workspace"

AUDIO = BASE / "audio/SenviaAudioActivity.kt"
GROVE = BASE / "grove/GroveEcologyAndAtmosphere.kt"
CAD = BASE / "cad/SenviaWavefrontObjCadStudio.kt"

OLD_CALL = (
    "com.senvia.workspace.cad."
    "SenviaWavefrontObjCadStudio.open(this, objFile)"
)
NEW_CALL = (
    "com.senvia.workspace.cad."
    "SenviaWavefrontObjCadStudioOverlay.open(this, objFile)"
)

IMPORT = "import kotlin.math.roundToInt"
CHECK = "--check" in sys.argv

def fail(message):
    raise SystemExit("[ABORT] " + message)

for path in (AUDIO, GROVE, CAD):
    if not path.is_file():
        fail(f"Missing required file: {path}")

audio = AUDIO.read_text(encoding="utf-8")
grove = GROVE.read_text(encoding="utf-8")
cad = CAD.read_text(encoding="utf-8")

# Verify actual CAD entry point.
if not re.search(
    r"\bobject\s+SenviaWavefrontObjCadStudioOverlay\b",
    cad
):
    fail("CAD overlay declaration not found")

if not re.search(
    r"\bfun\s+open\s*\(\s*activity\s*:\s*Activity\s*,"
    r"\s*initialObjFile\s*:\s*File\?",
    cad
):
    fail("Expected CAD open(Activity, File?) API not found")

# Prepare CAD correction.
old_count = audio.count(OLD_CALL)
new_count = audio.count(NEW_CALL)

if old_count == 1 and new_count == 0:
    new_audio = audio.replace(OLD_CALL, NEW_CALL, 1)
    audio_status = "PATCH"
elif old_count == 0 and new_count == 1:
    new_audio = audio
    audio_status = "ALREADY FIXED"
else:
    fail(
        f"Unexpected CAD call inventory: "
        f"old={old_count}, new={new_count}"
    )

# Prepare Grove import correction.
if not re.search(
    r"^\s*package\s+com\.senvia\.workspace\.grove\s*$",
    grove,
    re.MULTILINE
):
    fail("Unexpected Grove package declaration")

if re.search(
    r"^\s*import\s+kotlin\.math\.roundToInt\s*$",
    grove,
    re.MULTILINE
):
    new_grove = grove
    grove_status = "ALREADY FIXED"
else:
    lines = grove.splitlines(keepends=True)
    package_positions = [
        i for i, line in enumerate(lines)
        if line.startswith("package ")
    ]

    if len(package_positions) != 1:
        fail("Unexpected package layout")

    pos = package_positions[0] + 1
    lines.insert(pos, "\n" + IMPORT + "\n")
    new_grove = "".join(lines)
    grove_status = "PATCH"

print("SenviaOS v1.7.6 patch inspection")
print("CAD reference:", audio_status)
print("Grove import:", grove_status)

if CHECK:
    print("[CHECK] No files modified")
    sys.exit(0)

changes = [
    (AUDIO, new_audio),
    (GROVE, new_grove)
]

changes = [
    (path, content)
    for path, content in changes
    if path.read_text(encoding="utf-8") != content
]

if not changes:
    print("[OK] Both fixes already present")
    sys.exit(0)

stamp = datetime.now().strftime("%Y%m%d_%H%M%S")
backup_dir = ROOT / f".senvia_patch_backup_{stamp}"
backup_dir.mkdir(exist_ok=False)

# Back up every file before writing anything.
for path, _ in changes:
    shutil.copy2(path, backup_dir / path.name)

print("Backups:", backup_dir)

# Apply only validated changes.
for path, content in changes:
    path.write_text(content, encoding="utf-8")
    print("[UPDATED]", path.name)

# Verify both results.
assert NEW_CALL in AUDIO.read_text(encoding="utf-8")
assert IMPORT in GROVE.read_text(encoding="utf-8")

print("[SUCCESS] Both corrections verified")
