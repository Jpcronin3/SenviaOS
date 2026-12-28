#!/usr/bin/env python3
"""
SenviaOS Permanent Upstream Carry-Forward Repair & Regression Gate (`tools/repair_carry_forward.py`).
May be executed from either the repository root or `SenviaShellApp/`.
Pass `--verify-only` in CI / `verify_local.sh` to assert all 14 repairs are already present without mutating files.
"""
import argparse
import re
import shutil
import sys
from pathlib import Path


def resolve_shell_app_root(start: Path) -> Path:
    if (start / "app/build.gradle.kts").is_file():
        return start
    if (start / "SenviaShellApp/app/build.gradle.kts").is_file():
        return start / "SenviaShellApp"
    script_kit = Path(__file__).resolve().parent.parent
    if (script_kit / "SenviaShellApp/app/build.gradle.kts").is_file():
        return script_kit / "SenviaShellApp"
    raise SystemExit(f"Could not locate SenviaShellApp from {start}")


def main() -> int:
    ap = argparse.ArgumentParser(description="SenviaOS idempotent carry-forward repair & verifier")
    ap.add_argument("--root", default=".", help="Kit root or SenviaShellApp directory")
    ap.add_argument("--verify-only", action="store_true", help="Fail if any repair is not already applied")
    ap.add_argument("--backups", action="store_true", help="Write .bak-repair backups when patching")
    args = ap.parse_args()

    root = resolve_shell_app_root(Path(args.root).resolve())
    changed = []
    errors = []

    def load(rel: str):
        path = root / rel
        if not path.is_file():
            errors.append(f"Missing file: {rel}")
            return None, None
        return path, path.read_text(encoding="utf-8")

    def save(path: Path, text: str, label: str) -> None:
        if args.verify_only:
            errors.append(f"VERIFY FAILED (unpatched form detected): {label} in {path}")
            return
        if args.backups:
            backup = path.with_suffix(path.suffix + ".bak-repair")
            if not backup.exists():
                shutil.copy2(path, backup)
        path.write_text(text, encoding="utf-8")
        changed.append(str(path.relative_to(root)))

    def replace_once(rel: str, old: str, new: str, label: str) -> None:
        path, text = load(rel)
        if path is None or text is None:
            return
        if new in text and old not in text:
            print(f"ALREADY FIXED: {label}")
            return
        count = text.count(old)
        if count != 1:
            errors.append(f"{label}: expected exactly one old form in {rel}, found {count}")
            return
        save(path, text.replace(old, new, 1), label)
        if not args.verify_only:
            print(f"PATCHED: {label}")

    # 1. EngineEarBridge: invalid static-style Kotlin pow call.
    replace_once(
        "app/src/main/java/com/senvia/workspace/audio/EngineEarBridge.kt",
        "kotlin.math.pow(0.5 + 0.5 * kotlin.math.sin(2.0 * Math.PI * 26.0 * tGlobal), 2.0)",
        "Math.pow(0.5 + 0.5 * kotlin.math.sin(2.0 * Math.PI * 26.0 * tGlobal), 2.0)",
        "Engine Ear pow expression",
    )

    # 2. ARK-64: AxiomSpec property is symbolicRepr.
    replace_once(
        "app/src/main/java/com/senvia/workspace/crypto/SenviaArk64CryptoImageStudio.kt",
        "ax.symbolic.hashCode()",
        "ax.symbolicRepr.hashCode()",
        "ARK-64 symbolicRepr property",
    )

    # 3. MachineProfile property is name.
    replace_once(
        "app/src/main/java/com/senvia/workspace/audio/SenviaSpeechCommandEngine.kt",
        "${prof.displayName}",
        "${prof.name}",
        "speech profile name",
    )

    # 4. StewardTraversalState lanternLit property.
    replace_once(
        "app/src/main/java/com/senvia/workspace/grove/GroveCoupledSolvers.kt",
        "    var walkCyclePhase: Float = 0f,\n    var hasTapTarget: Boolean = false,\n",
        "    var walkCyclePhase: Float = 0f,\n    var lanternLit: Boolean = false,\n    var hasTapTarget: Boolean = false,\n",
        "steward lantern state",
    )

    # 5. Controlled cloud-coverage mutation API.
    cloud_rel = "app/src/main/java/com/senvia/workspace/grove/GroveEcologyAndAtmosphere.kt"
    cloud_path, cloud_text = load(cloud_rel)
    if cloud_path is not None and cloud_text is not None:
        method = (
            "    fun applyExternalCloudCoverage(value: Float) {\n"
            "        cloudCoverageFraction = value.coerceIn(0.0f, 1.0f)\n"
            "        cloudPresence = cloudCoverageFraction > 0.08f\n"
            "        cloudOpticalTransmission =\n"
            "            exp(-0.82f * cloudWaterContentKgM2 * cloudCoverageFraction)\n"
            "                .coerceIn(0.24f, 0.98f)\n"
            "    }\n\n"
        )
        anchor = "    fun resetSky(season: GroveSeason) {\n"
        if "fun applyExternalCloudCoverage(" in cloud_text:
            print("ALREADY FIXED: cloud coverage API")
        elif cloud_text.count(anchor) != 1:
            errors.append(f"cloud coverage API: expected one resetSky anchor, found {cloud_text.count(anchor)}")
        else:
            save(cloud_path, cloud_text.replace(anchor, method + anchor, 1), "cloud coverage API")
            if not args.verify_only:
                print("PATCHED: cloud coverage API")

    # 6. Replace illegal external cloud setter call.
    replace_once(
        "app/src/main/java/com/senvia/workspace/grove/GroveStoneLibraryAndWorldEngine.kt",
        "        sim.skyClouds.cloudCoverageFraction = when {\n"
        "            activeBiome.isAridDesert -> 0.10f\n"
        "            noaaHumidity01 > 0.82f -> 0.72f\n"
        "            else -> (noaaHumidity01 * 0.65f).coerceIn(0.14f, 0.82f)\n"
        "        }\n",
        "        sim.skyClouds.applyExternalCloudCoverage(\n"
        "            when {\n"
        "                activeBiome.isAridDesert -> 0.10f\n"
        "                noaaHumidity01 > 0.82f -> 0.72f\n"
        "                else -> (noaaHumidity01 * 0.65f).coerceIn(0.14f, 0.82f)\n"
        "            }\n"
        "        )\n",
        "external cloud coverage call",
    )

    # 7. Replace immutable BasaltOutcropBoulder entries with data-class copies.
    replace_once(
        "app/src/main/java/com/senvia/workspace/grove/GroveStoneLibraryAndWorldEngine.kt",
        "        for (bIdx in sim.volumetricCycle.basaltBoulders.indices) {\n"
        "            val b = sim.volumetricCycle.basaltBoulders[bIdx]\n"
        "            val rScale = rockOutcropDensity.coerceIn(0.4f, 1.8f)\n"
        "            b.radiusX = (b.radiusX * 0.7f + 0.28f * rScale).coerceIn(0.25f, 1.45f)\n"
        "            b.radiusZ = (b.radiusZ * 0.7f + 0.26f * rScale).coerceIn(0.25f, 1.45f)\n"
        "        }\n",
        "        for (bIdx in sim.volumetricCycle.basaltBoulders.indices) {\n"
        "            val b = sim.volumetricCycle.basaltBoulders[bIdx]\n"
        "            val rScale = rockOutcropDensity.coerceIn(0.4f, 1.8f)\n"
        "            sim.volumetricCycle.basaltBoulders[bIdx] = b.copy(\n"
        "                radiusX = (b.radiusX * 0.7f + 0.28f * rScale).coerceIn(0.25f, 1.45f),\n"
        "                radiusZ = (b.radiusZ * 0.7f + 0.26f * rScale).coerceIn(0.25f, 1.45f),\n"
        "            )\n"
        "        }\n",
        "immutable basalt boulder resizing",
    )

    # 8. Pin AndroidX Core 1.15.0 for FileProvider.
    gradle_rel = "app/build.gradle.kts"
    gradle_path, gradle_text = load(gradle_rel)
    if gradle_path is not None and gradle_text is not None:
        dep_pattern = re.compile(r'implementation\("androidx\.core:core:[^"]+"\)')
        desired = 'implementation("androidx.core:core:1.15.0")'
        if dep_pattern.search(gradle_text):
            updated = dep_pattern.sub(desired, gradle_text, count=1)
            if updated == gradle_text:
                print("ALREADY FIXED: AndroidX Core dependency")
            else:
                save(gradle_path, updated, "AndroidX Core dependency")
                if not args.verify_only:
                    print("PATCHED: pinned AndroidX Core to 1.15.0")
        elif gradle_text.count("dependencies {") == 1:
            updated = gradle_text.replace("dependencies {", "dependencies {\n    " + desired, 1)
            save(gradle_path, updated, "AndroidX Core dependency")
            if not args.verify_only:
                print("PATCHED: added AndroidX Core 1.15.0")
        else:
            errors.append("AndroidX Core dependency: dependencies block missing or ambiguous")

    # 9. Enable AndroidX in project gradle.properties.
    props_rel = "gradle.properties"
    props_path, props_text = load(props_rel)
    if props_path is not None and props_text is not None:
        pattern = re.compile(r"^android\.useAndroidX=.*$", flags=re.MULTILINE)
        if pattern.search(props_text):
            updated = pattern.sub("android.useAndroidX=true", props_text, count=1)
        else:
            updated = props_text.rstrip() + "\n\nandroid.useAndroidX=true\n"
        if updated == props_text:
            print("ALREADY FIXED: AndroidX enabled")
        else:
            save(props_path, updated, "AndroidX enabled")
            if not args.verify_only:
                print("PATCHED: AndroidX enabled")


    # 10. SanctuaryGroveSimulation: Long stepCount modulo arithmetic.
    replace_once(
        "app/src/main/java/com/senvia/workspace/grove/SanctuaryGroveSimulation.kt",
        "        if ((solver.stepCount % 75) == 0) {",
        "        if ((solver.stepCount % 75L) == 0L) {",
        "SanctuaryGroveSimulation stepCount % 75L",
    )
    replace_once(
        "app/src/main/java/com/senvia/workspace/grove/SanctuaryGroveSimulation.kt",
        "            } else if (solarTracker.sunAboveHorizon && (solver.stepCount % 225) == 0) {\n"
        "                GroveSoundSynthesizer.triggerWoodlandBirdChirp((solver.stepCount / 225) and 1)",
        "            } else if (solarTracker.sunAboveHorizon && (solver.stepCount % 225L) == 0L) {\n"
        "                GroveSoundSynthesizer.triggerWoodlandBirdChirp(((solver.stepCount / 225L) and 1L).toInt())",
        "SanctuaryGroveSimulation stepCount % 225L",
    )

    # 11. LivingCanopyNatureEngine: FlowerClusterSpec array -> List for drawHomeHummingbirds.
    replace_once(
        "app/src/main/java/com/senvia/workspace/shell/LivingCanopyNatureEngine.kt",
        "        drawHomeHummingbirds(canvas, clusters, tSec, duskMode, isLandscape, showLowerGarlands)",
        "        drawHomeHummingbirds(canvas, clusters.toList(), tSec, duskMode, isLandscape, showLowerGarlands)",
        "LivingCanopyNatureEngine clusters.toList()",
    )

    # 12. SenviaFlightFluidAndParachute: explicit kotlin.math.roundToInt import.
    fluid_rel = "app/src/main/java/com/senvia/workspace/sims/SenviaFlightFluidAndParachute.kt"
    fluid_path, fluid_text = load(fluid_rel)
    if fluid_path is not None and fluid_text is not None:
        if "import kotlin.math.roundToInt" in fluid_text:
            print("ALREADY FIXED: SenviaFlightFluidAndParachute roundToInt import")
        elif "import kotlin.math.pow\n" in fluid_text:
            save(
                fluid_path,
                fluid_text.replace("import kotlin.math.pow\n", "import kotlin.math.pow\nimport kotlin.math.roundToInt\n", 1),
                "SenviaFlightFluidAndParachute roundToInt import",
            )
            if not args.verify_only:
                print("PATCHED: SenviaFlightFluidAndParachute roundToInt import")
        else:
            errors.append("SenviaFlightFluidAndParachute roundToInt import: missing import anchor")

    # 13. SenviaFlightSimulatorEngine: explicit roundToInt import & Float->Int Color.argb alpha.
    flight_rel = "app/src/main/java/com/senvia/workspace/sims/SenviaFlightSimulatorEngine.kt"
    flight_path, flight_text = load(flight_rel)
    if flight_path is not None and flight_text is not None:
        if "import kotlin.math.roundToInt" in flight_text:
            print("ALREADY FIXED: SenviaFlightSimulatorEngine roundToInt import")
        elif "import kotlin.math.pow\n" in flight_text:
            save(
                flight_path,
                flight_text.replace("import kotlin.math.pow\n", "import kotlin.math.pow\nimport kotlin.math.roundToInt\n", 1),
                "SenviaFlightSimulatorEngine roundToInt import",
            )
            if not args.verify_only:
                print("PATCHED: SenviaFlightSimulatorEngine roundToInt import")
        else:
            errors.append("SenviaFlightSimulatorEngine roundToInt import: missing import anchor")
    replace_once(
        flight_rel,
        "linePaint.color = Color.argb((vAlpha * 0.72f).coerceIn(12, 140), 224, 246, 255)",
        "linePaint.color = Color.argb((vAlpha * 0.72f).roundToInt().coerceIn(12, 140), 224, 246, 255)",
        "SenviaFlightSimulatorEngine vAlpha roundToInt",
    )

    # 14. GroveStoneLibraryAndWorldEngine: exhaustive TROPICAL_JUNGLE_PYRAMID & CYPRESS_SWAMP_BAYOU branches.
    biome_rel = "app/src/main/java/com/senvia/workspace/grove/GroveStoneLibraryAndWorldEngine.kt"
    biome_path, biome_text = load(biome_rel)
    if biome_path is not None and biome_text is not None:
        if (
            "GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> {" in biome_text
            and "GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> {" in biome_text
        ):
            print("ALREADY FIXED: GroveStoneLibraryAndWorldEngine exhaustive biome when branches")
        else:
            errors.append("GroveStoneLibraryAndWorldEngine exhaustive biome when branches missing")

    if errors:
        print("\nCARRY-FORWARD REPAIR ERRORS:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print("Carry-forward verification/repair complete (14/14 invariants clean).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
