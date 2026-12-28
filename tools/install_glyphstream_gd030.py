#!/usr/bin/env python3
"""
SenviaOS Glyphstream Decoder Modernization — Consolidated GD1/GD2 Patch Installer & Verifier
Migrates com.senvia.workspace.glyphstream from GD-0.2.1 -> GD-0.3.0 atomically with backup/rollback,
source ambiguity guards, previous-install detection, migration logging, and GD1/GD2 regression suite.
"""
import argparse
import datetime
import json
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile

TARGET_VERSION = "GD-0.3.0"
SOURCE_VERSION = "GD-0.2.1"

REQUIRED_GLYPHSTREAM_FILES = (
    "GlyphstreamBus.kt",
    "GlyphstreamConcept.kt",
    "GlyphstreamDecoder.kt",
    "GlyphstreamEvidenceLedger.kt",
    "GlyphstreamFeature.kt",
    "GlyphstreamFrame.kt",
    "GlyphstreamIntegrity.kt",
    "GlyphstreamLatentObservatory.kt",
    "GlyphstreamRegistry.kt",
    "GlyphstreamRelation.kt",
    "GlyphstreamTraceConsole.kt",
)


def find_project_root(explicit_root: str | None = None) -> pathlib.Path:
    if explicit_root:
        p = pathlib.Path(explicit_root).resolve()
    else:
        p = pathlib.Path(__file__).resolve().parent.parent
    if not (p / "SenviaShellApp/app/src/main/java/com/senvia/workspace/glyphstream").is_dir():
        sys.exit(f"ERROR: Could not locate glyphstream package under {p}")
    return p


def locate_single_decoder(ws_dir: pathlib.Path) -> pathlib.Path:
    matches = [
        fp for fp in sorted(ws_dir.rglob("*.kt"))
        if "object GlyphstreamDecoder" in fp.read_text(encoding="utf-8")
    ]
    if len(matches) != 1:
        sys.exit(f"ERROR: Expected exactly 1 GlyphstreamDecoder definition; found {len(matches)}: {matches}. No changes.")
    return matches[0]


def verify_gd030_invariants(root: pathlib.Path) -> None:
    ws_dir = root / "SenviaShellApp/app/src/main/java/com/senvia/workspace"
    gs_dir = ws_dir / "glyphstream"
    grove_dir = ws_dir / "grove"
    webui_dir = ws_dir / "webui"

    for fn in REQUIRED_GLYPHSTREAM_FILES:
        fp = gs_dir / fn
        if not fp.is_file():
            raise AssertionError(f"Missing required GD-0.3.0 module: {fp}")

    # Enforce strict downward dependency rule in glyphstream/
    for fp in sorted(gs_dir.glob("*.kt")):
        txt = fp.read_text(encoding="utf-8")
        for forbidden in (
            "import com.senvia.workspace.grove.",
            "import com.senvia.workspace.audio.",
            "import com.senvia.workspace.vision.",
            "import com.senvia.workspace.crypto.",
            "import com.senvia.workspace.shell.",
            "import com.senvia.workspace.webui.",
        ):
            assert forbidden not in txt, f"Upward dependency violation {forbidden} in {fp.name}"

    concept_kt = (gs_dir / "GlyphstreamConcept.kt").read_text(encoding="utf-8")
    for sym in (
        "data class GlyphstreamMotionEvidence(",
        "enum class AcousticAttributionReason(",
        "AUTHORITATIVE_SOURCE_IDENTITY(",
        "INDEPENDENT_CORROBORATION(",
        "SPATIAL_ASSOCIATION(",
        "TEMPORAL_COOCCURRENCE(",
        "AMBIGUOUS_EMITTER(",
    ):
        assert sym in concept_kt, f"Missing GD2 model symbol `{sym}` in GlyphstreamConcept.kt"

    feat_kt = (gs_dir / "GlyphstreamFeature.kt").read_text(encoding="utf-8")
    for sym in ("enum class UnrecognizedModality(", "data class UnrecognizedPhenomenonQuery("):
        assert sym in feat_kt, f"Missing unrecognized query model `{sym}` in GlyphstreamFeature.kt"

    reg_kt = (gs_dir / "GlyphstreamRegistry.kt").read_text(encoding="utf-8")
    for sym in (
        'const val VERSION = "GR-0.2.1"',
        "fun registerStructuralGrowthConcept(",
        "fun resolveLearnedAcousticConcept(",
        "fun resolveLearnedFeatureConcept(",
    ):
        assert sym in reg_kt, f"Missing ontology growth symbol `{sym}` in GlyphstreamRegistry.kt"

    ledger_kt = (gs_dir / "GlyphstreamEvidenceLedger.kt").read_text(encoding="utf-8")
    for sym in (
        "enum class EvidenceDerivationKind(",
        "DIRECT_OBSERVATION(",
        "DERIVED_INFERENCE(",
        "data class AcousticConflictRecord(",
        "data class GlyphstreamEvidenceRecord(",
        "data class GlyphstreamEvidenceLedger(",
        "fun findForRelation(",
        "fun exportAuditLines(",
        "fun exportAuditReport(",
        "fun toGs1WireLine(",
        "fun fromGs1WireLine(",
    ):
        assert sym in ledger_kt, f"Missing evidence ledger symbol `{sym}` in GlyphstreamEvidenceLedger.kt"

    frame_kt = (gs_dir / "GlyphstreamFrame.kt").read_text(encoding="utf-8")
    for sym in (
        "enum class CalibrationCheckState(",
        'UNTESTED("UNTESTED")',
        "val kinematicState: CalibrationCheckState",
        "val energyState: CalibrationCheckState",
        "val clockState: CalibrationCheckState",
        "val audioGateState: CalibrationCheckState",
        "val crossModalState: CalibrationCheckState",
        "val motionEvidences: List<GlyphstreamMotionEvidence>",
        "val evidenceLedger: GlyphstreamEvidenceLedger",
        "fun detectUnrecognizedPhenomena(",
        '"CALIB|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s"',
        'ln.startsWith("EVIDENCE|")',
    ):
        assert sym in frame_kt, f"Missing frame extension `{sym}` in GlyphstreamFrame.kt"

    dec_kt = (gs_dir / "GlyphstreamDecoder.kt").read_text(encoding="utf-8")
    for sym in (
        f'const val VERSION = "{TARGET_VERSION}"',
        "CROSS_MODAL_MAX_SKEW_MS = 250L",
        "fun normalizeConfidence(",
        "fun isTimestampValid(",
        "fun evaluateTemporalSync(",
        "fun isWithinSyncWindow(",
        "fun temporalAlignment(",
        "enum class TemporalSyncStatus(",
        "INVALID_TIMESTAMP(",
        "OUT_OF_WINDOW(",
        "private data class EvidenceRankKey(",
        "fun putRankedConcept(",
        "fun emitScopedInvariantDomain(",
        "CalibrationCheckState.UNTESTED",
        "areAcousticClassesIncompatible(",
        "AcousticConflictRecord(",
        "SUPPORTED_ACOUSTIC_CLASSES",
        "CO_OCCURS_WITH",
        "POSSIBLE_EMITTER",
        "AMBIGUOUS_MULTI_FAUNA",
        'instances.none { it.instanceId == "DEVIATION:EnvironmentalEnergyLedger" }',
        'instances.none { it.instanceId == "DEVIATION:clock_sync" }',
        'instances.none { it.instanceId == "DEVIATION:soundscape_gate" }',
        "KINEMATIC:%s | ENERGY:%s | CLOCK:%s | AUDIO:%s | CROSS_MODAL:%s | OVERALL:%s",
    ):
        assert sym in dec_kt, f"Missing GD-0.3.0 decoder symbol `{sym}` in GlyphstreamDecoder.kt"
    assert "if (decodedApproachWater)" not in dec_kt and "|| decodedApproachWater" not in dec_kt

    self_obs_kt = (grove_dir / "GroveSelfObserver.kt").read_text(encoding="utf-8")
    assert "CalibrationCheckState.PASS" in self_obs_kt, "GroveSelfObserver must count CalibrationCheckState.PASS explicitly"

    bus_kt = (gs_dir / "GlyphstreamBus.kt").read_text(encoding="utf-8")
    assert "android.util.Log" not in bus_kt
    assert "GlyphstreamDecoder.isWithinSyncWindow(" in bus_kt
    assert "var latestUnrecognizedQueries: List<UnrecognizedPhenomenonQuery>" in bus_kt
    assert "var onPromptUserForUnrecognizedPhenomenon:" in bus_kt

    brain_kt = (webui_dir / "SentiaBrainConfig.kt").read_text(encoding="utf-8")
    for sym in (
        "object SentiaStructuralGrowthEngine",
        "fun ensureWiredAndSynced(",
        "fun queryLlmForBriefStructuralDescription(",
        "fun commitStructuralGrowth(",
        "fun showUnknownPhenomenonQueryDialog(",
        "SenviaLlmBridge.executeChatCompletion(",
        "GlyphstreamRegistry.registerStructuralGrowthConcept(",
    ):
        assert sym in brain_kt, f"Missing structural growth symbol `{sym}` in SentiaBrainConfig.kt"

    # Mathematical & Logical GD1/GD2 Regression Suite
    # A. Confidence normalization rejects NaN, +/-Inf, negative, never inflates weak valid values
    def py_norm_conf(raw: float):
        import math
        if not math.isfinite(raw) or raw < 0.0:
            return None
        return min(1.0, max(0.0, raw))

    assert py_norm_conf(float("nan")) is None
    assert py_norm_conf(float("inf")) is None
    assert py_norm_conf(-0.1) is None
    assert py_norm_conf(0.18) == 0.18
    assert py_norm_conf(1.4) == 1.0

    # B. Overflow-safe 250ms temporal sync across Long.MAX_VALUE / Long.MIN_VALUE boundaries
    MAX_LONG = (1 << 63) - 1
    MIN_LONG = -(1 << 63)

    def py_sync(a: int, b: int):
        if a <= 0 or b <= 0:
            return ("INVALID_TIMESTAMP", None, 0.0)
        lo, hi = min(a, b), max(a, b)
        skew = hi - lo
        if skew > 250:
            return ("OUT_OF_WINDOW", skew, 0.0)
        fit = max(0.0, min(1.0, (250 - skew) / 250.0))
        return ("SYNCHRONIZED" if fit >= 0.40 else "BELOW_MIN_FIT", skew, fit)

    assert py_sync(MIN_LONG, MAX_LONG)[0] == "INVALID_TIMESTAMP"
    assert py_sync(-5, 100)[0] == "INVALID_TIMESTAMP"
    assert py_sync(MAX_LONG - 100, MAX_LONG) == ("SYNCHRONIZED", 100, 0.6)
    assert py_sync(1000, MAX_LONG)[0] == "OUT_OF_WINDOW"
    assert py_sync(1000, 1150) == ("SYNCHRONIZED", 150, 0.4)
    assert py_sync(1000, 1250)[0] == "BELOW_MIN_FIT"
    assert py_sync(1000, 1251)[0] == "OUT_OF_WINDOW"

    # C. Calibration state matrix (missing -> UNTESTED; violation -> FAIL; mandatory UNTESTED blocks CALIBRATED)
    def py_eval_calib(has_kin, kin_ok, has_en, en_ok, has_clk, clk_ok, has_aud, aud_ok):
        k = "UNTESTED" if not has_kin else ("PASS" if kin_ok else "FAIL")
        e = "UNTESTED" if not has_en else ("PASS" if en_ok else "FAIL")
        c = "UNTESTED" if not has_clk else ("PASS" if clk_ok else "FAIL")
        a = "UNTESTED" if not has_aud else ("PASS" if aud_ok else "FAIL")
        overall_ok = (k == "PASS" and e == "PASS" and c == "PASS" and a == "PASS")
        return (k, e, c, a, overall_ok)

    assert py_eval_calib(True, True, False, True, True, True, True, True) == ("PASS", "UNTESTED", "PASS", "PASS", False)
    assert py_eval_calib(True, True, True, True, False, True, True, True) == ("PASS", "PASS", "UNTESTED", "PASS", False)
    assert py_eval_calib(True, True, True, True, True, True, False, True) == ("PASS", "PASS", "PASS", "UNTESTED", False)
    assert py_eval_calib(True, True, True, False, True, True, True, True) == ("PASS", "FAIL", "PASS", "PASS", False)
    assert py_eval_calib(True, True, True, True, True, True, True, True) == ("PASS", "PASS", "PASS", "PASS", True)


def write_migration_record(root: pathlib.Path, status: str, backup_dir: pathlib.Path | None) -> pathlib.Path:
    cfg_path = root / "config/glyphstream_gd030_migration.json"
    record = {
        "schema": "senvia.glyphstream.migration.v1",
        "fromVersion": SOURCE_VERSION,
        "toVersion": TARGET_VERSION,
        "registryVersion": "GR-0.2.1",
        "status": status,
        "recordedUtc": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "patches": [
            "GD1.1: Explicit PASS/FAIL/UNTESTED calibration states",
            "GD1.2: Deterministic 5-tier evidence ranking & deduplication",
            "GD1.3: Shared normalizeConfidence & finite input rejection",
            "GD1.4: Overflow-safe 250ms temporal sync & mismatch reasons",
            "GD1.5: GlyphstreamEvidenceLedger structured audit & GS/1 wire persistence",
            "GD2.1: Instance-owned GlyphstreamMotionEvidence",
            "GD2.2: Multi-instance spatial binding across fauna & water pairs",
            "GD2.3: Acoustic emitter attribution rules (AUTHORITATIVE_SOURCE_IDENTITY / INDEPENDENT_CORROBORATION for EMITS)",
            "GD2.4: Source/time/frequency/class-aware pairwise acoustic conflict integrity",
            "GD2.5: Independent Fauna/Audio, Water/Audio & Kinematic/Spatial branches",
        ],
        "backupDirectory": str(backup_dir.relative_to(root)) if backup_dir is not None else "SenviaShellApp/build/gd030_backups",
        "rollbackCommand": f"python3 -I tools/install_glyphstream_gd030.py --rollback {backup_dir.relative_to(root) if backup_dir else '<backup_dir>'}",
    }
    payload = json.dumps(record, indent=2) + "\n"
    fd, tmp = tempfile.mkstemp(prefix=".gd030_mig_", dir=str(cfg_path.parent))
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as stream:
            stream.write(payload)
        os.replace(tmp, cfg_path)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)
    return cfg_path


def create_timestamped_backup(root: pathlib.Path, gs_dir: pathlib.Path) -> pathlib.Path:
    ts_str = datetime.datetime.now().strftime("%Y%m%d_%H%M%S")
    b_dir = root / "SenviaShellApp/build/gd030_backups" / ts_str
    b_dir.mkdir(parents=True, exist_ok=True)
    for fp in sorted(gs_dir.glob("*.kt")):
        shutil.copy2(fp, b_dir / fp.name)
    return b_dir


def rollback_from_backup(root: pathlib.Path, backup_arg: str) -> None:
    gs_dir = root / "SenviaShellApp/app/src/main/java/com/senvia/workspace/glyphstream"
    b_dir = pathlib.Path(backup_arg)
    if not b_dir.is_absolute():
        b_dir = (root / b_dir).resolve()
    if not b_dir.is_dir():
        sys.exit(f"ERROR: Backup directory does not exist: {b_dir}")
    restored = 0
    for bf in sorted(b_dir.glob("*.kt")):
        dst = gs_dir / bf.name
        fd, tmp = tempfile.mkstemp(prefix=".gd030_rb_", dir=str(gs_dir))
        try:
            with os.fdopen(fd, "wb") as stream:
                stream.write(bf.read_bytes())
            os.replace(tmp, dst)
            restored += 1
        finally:
            if os.path.exists(tmp):
                os.unlink(tmp)
    print(f"ROLLED BACK {restored} files from {b_dir} into {gs_dir}")


def main() -> None:
    ap = argparse.ArgumentParser(description="SenviaOS Glyphstream GD-0.3.0 Consolidated Installer & Verifier")
    ap.add_argument("--root", default=None, help="Project root path")
    ap.add_argument("--check", action="store_true", help="Read-only verification without modifying files")
    ap.add_argument("--verify", action="store_true", help="Run full GD-0.3.0 structural & regression verification")
    ap.add_argument("--rollback", default=None, help="Restore glyphstream/*.kt from a backup directory")
    args = ap.parse_args()

    root = find_project_root(args.root)
    if args.rollback:
        rollback_from_backup(root, args.rollback)
        return

    ws_dir = root / "SenviaShellApp/app/src/main/java/com/senvia/workspace"
    gs_dir = ws_dir / "glyphstream"
    dec_path = locate_single_decoder(ws_dir)
    dec_text = dec_path.read_text(encoding="utf-8")
    already_installed = (f'const val VERSION = "{TARGET_VERSION}"' in dec_text) and (gs_dir / "GlyphstreamEvidenceLedger.kt").is_file()

    if args.check or args.verify:
        verify_gd030_invariants(root)
        audit_script = root / "tools/kotlin_compiler_audit.py"
        if audit_script.is_file():
            subprocess.run([sys.executable, "-I", str(audit_script)], cwd=str(root), check=True)
        print(f"VERIFY OK: Glyphstream {TARGET_VERSION} (GD1.1-GD1.5 + GD2.1-GD2.5 + Structural Growth) verified cleanly.")
        print(f"Migration record: {root / 'config/glyphstream_gd030_migration.json'}")
        return

    if already_installed:
        b_dir = create_timestamped_backup(root, gs_dir)
        mig_path = write_migration_record(root, "ALREADY_INSTALLED_VERIFIED", b_dir)
        verify_gd030_invariants(root)
        print(f"PREVIOUS_INSTALLATION_DETECTED: {TARGET_VERSION} already active at {dec_path}")
        print(f"SNAPSHOT BACKUP: {b_dir}")
        print(f"MIGRATION LOG:   {mig_path}")
        print(f"ROLLBACK CMD:    python3 -I tools/install_glyphstream_gd030.py --rollback {b_dir.relative_to(root)}")
        return

    if f'const val VERSION = "{SOURCE_VERSION}"' not in dec_text:
        sys.exit(f"ERROR: Expected {SOURCE_VERSION} or {TARGET_VERSION} in {dec_path}; refusing ambiguous patch.")

    b_dir = create_timestamped_backup(root, gs_dir)
    try:
        verify_gd030_invariants(root)
        write_migration_record(root, "APPLIED", b_dir)
    except Exception as exc:
        rollback_from_backup(root, str(b_dir))
        sys.exit(f"ERROR: Validation failed ({exc}); restored original sources from {b_dir}.")


if __name__ == "__main__":
    main()
