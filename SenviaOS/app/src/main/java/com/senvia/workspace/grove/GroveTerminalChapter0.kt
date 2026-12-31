package com.senvia.workspace.grove

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import com.senvia.workspace.webui.SentiaNavigableBackendAndCreativity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Chapter 0: The Departure from the Actual SenviaOS Terminal into Sanctuary Grove.
 *
 * Design principle (John, Dec 2026):
 *   The player's actual place, time, and terminal remain their Origin.
 *   They do not begin inside the Sanctuary or with an assigned destination.
 *   They arrive as themselves on unfamiliar ground; curiosity may lead to the
 *   Grove, the wisps, the Library, or the sky.
 */
object GroveTerminalChapter0 {

    fun executeGroveTerminalCommand(
        context: Context,
        args: List<String>,
        onOut: (String) -> Unit,
    ): Int {
        val sub = args.firstOrNull()?.lowercase(Locale.US) ?: "status"
        val lang = SenviaLocaleManager.activeLanguageCode(context).let {
            if (it == SenviaLocaleManager.LANG_AUTO) "en" else it
        }
        return when (sub) {
            "status", "intro" -> {
                onOut(formatDepartureBanner(lang))
                0
            }
            "whereami" -> {
                onOut(formatWhereAmI(lang))
                0
            }
            "look" -> {
                onOut(formatLookAround(lang))
                0
            }
            "enter" -> {
                onOut(enterUnfamiliarGround(context, lang))
                0
            }
            "library" -> {
                val wantOpen = args.getOrNull(1)?.equals("open", ignoreCase = true) == true
                onOut(formatLibraryOverview(lang))
                if (wantOpen) {
                    val act = (context as? Activity) ?: SentiaNavigableBackendAndCreativity.lastActiveActivityRef?.get()
                    if (act != null && !act.isFinishing && !act.isDestroyed) {
                        Handler(Looper.getMainLooper()).post {
                            runCatching {
                                act.startActivity(
                                    Intent(act, SenviaGroveActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                                )
                            }
                        }
                        onOut("\nOpening Stone Grove Library...\n")
                    }
                }
                0
            }
            "help", "-h", "--help" -> {
                onOut(formatHelp(lang))
                0
            }
            else -> {
                onOut("grove: unknown subcommand '$sub'\n")
                onOut(formatHelp(lang))
                1
            }
        }
    }

    fun formatDepartureBanner(langCode: String): String {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val originLine = GroveAxiomOrderAndProofs.localizedUiTerm(langCode, "origin_own")
        val destLine = GroveAxiomOrderAndProofs.localizedUiTerm(langCode, "dest_unspecified")
        val noPath = GroveAxiomOrderAndProofs.localizedUiTerm(langCode, "no_path")
        val greeting = GroveAxiomOrderAndProofs.localizedUiTerm(langCode, "lotus_greeting")
        val sim = GroveSimulationHub.simulation
        val seg = ((sim.activeDodecagramSegment % 12) + 12) % 12
        val virtue = GroveOriginAndDodecagramSanctuary.virtueTitle(seg)
        return buildString {
            appendLine("SENVIA OS / TERMINAL  —  CHAPTER 0")
            appendLine(greeting)
            appendLine()
            appendLine("GROVE  Local exploration environment ready.")
            appendLine("  Time:      $now (local)")
            appendLine("  Location:  $originLine")
            appendLine("  Dest:      $destLine")
            appendLine("  Hour Tone: ${seg + 1}/12 • $virtue")
            appendLine()
            appendLine(noPath)
            appendLine()
            appendLine("Commands: grove look | grove whereami | grove enter | grove library [open] | grove help")
        }
    }

    fun formatWhereAmI(langCode: String): String {
        val sim = GroveSimulationHub.simulation
        val biome = SenviaNoaaBiomeAndWorldManager.activeBiome
        val solar = sim.solarTracker
        val now = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val originLine = GroveAxiomOrderAndProofs.localizedUiTerm(langCode, "origin_own")
        val seg = ((sim.activeDodecagramSegment % 12) + 12) % 12
        return buildString {
            appendLine("=== ${GroveAxiomOrderAndProofs.localizedUiTerm(langCode, "origin")} ===")
            appendLine("Your actual place is your Origin — $originLine.")
            appendLine("Local clock:    $now")
            appendLine("Sky elevation:  ${String.format(Locale.US, "%.1f°", solar.solarElevationDeg)} (${if (solar.sunAboveHorizon) "daylight" else "night sky"})")
            appendLine("Environment:    ${biome.displayName}")
            appendLine("Sector:         (${SenviaNoaaBiomeAndWorldManager.sectorX}, ${SenviaNoaaBiomeAndWorldManager.sectorZ})")
            appendLine("Diurnal tone:   ${seg + 1}/12 • ${GroveOriginAndDodecagramSanctuary.virtueTitle(seg)}")
            appendLine()
            appendLine("Nothing is required of you here. Use 'grove look' or 'grove enter' when curious.")
        }
    }

    fun formatLookAround(langCode: String): String {
        val sim = GroveSimulationHub.simulation
        val weather = sim.skyClouds.weatherMode.name.replace('_', ' ').lowercase(Locale.US)
        val season = sim.microEcology.currentSeason.name.lowercase(Locale.US)
        val noPath = GroveAxiomOrderAndProofs.localizedUiTerm(langCode, "no_path")
        return buildString {
            appendLine("You stand on cool, unfamiliar ground under a $season sky ($weather).")
            appendLine("Conifers and deciduous boughs shift quietly above damp moss and basalt.")
            appendLine(if (sim.solarTracker.sunAboveHorizon) {
                "Filtered sunlight crosses the clearing toward water."
            } else {
                "Starlight and a faint cyan glow drift between distant trunks."
            })
            appendLine("From somewhere unseen, a frog answers the water and a bird calls in the canopy.")
            appendLine("Stone rises faintly in the middle distance; wisps pass without asking anything of you.")
            appendLine()
            appendLine(noPath)
        }
    }

    fun enterUnfamiliarGround(context: Context, langCode: String): String {
        val sim = GroveSimulationHub.simulation
        val reg = sim.fieldRegistry
        val wx = reg.worldExtentX()
        val wz = reg.worldExtentZ()
        SenviaNoaaBiomeAndWorldManager.sectorX = 0
        SenviaNoaaBiomeAndWorldManager.sectorZ = 0
        sim.steward.hasTapTarget = false
        sim.steward.vx = 0f
        sim.steward.vz = 0f
        val startX = (wx * 0.24f).coerceIn(1.5f, wx - 1.5f)
        val startZ = (wz * 0.80f).coerceIn(1.5f, wz - 1.5f)
        sim.steward.x = startX
        sim.steward.z = startZ
        sim.steward.y = reg.terrainHeightAt(startX, startZ)
        sim.steward.headingRad = kotlin.math.atan2(wz * 0.45f - startZ, wx * 0.50f - startX)
        sim.thirdPersonRig.yawOffsetRad = 0f
        sim.thirdPersonRig.pitchRad = 0.20f

        val act = (context as? Activity) ?: SentiaNavigableBackendAndCreativity.lastActiveActivityRef?.get()
        if (act != null && !act.isFinishing && !act.isDestroyed) {
            Handler(Looper.getMainLooper()).post {
                runCatching {
                    SenviaSimulatorsStudioOverlay.open(act, SenviaSimulatorsStudioOverlay.TAB_SANCTUARY)
                }
            }
        }
        return buildString {
            appendLine("Opening environment...")
            appendLine("You are standing on unfamiliar ground. The landscape extends beyond your view.")
            appendLine(GroveAxiomOrderAndProofs.localizedUiTerm(langCode, "no_path"))
        }
    }

    fun formatLibraryOverview(langCode: String): String {
        val axioms = GroveAxiom18kPackageEngine.cached18000Corpus
        val counts = GroveAxiomOrderAndProofs.orderedOperationalCounts(axioms)
        val worksCount = 17 + GroveCanonicalLibraryExpansion.ALL_EXPANDED_WORKS.size
        return buildString {
            appendLine("=== ${GroveAxiomOrderAndProofs.localizedUiTerm(langCode, "ordered_axioms")} ===")
            appendLine("Canonical Works: $worksCount  •  Compiled Axioms: ${axioms.size}  •  Proof Laws: ${GroveAxiomOrderAndProofs.CANONICAL_LAWS_WITH_PROOFS.size}")
            for ((op, cnt) in counts) {
                appendLine(String.format(Locale.US, "  %02d. %-36s %5d", op.orderIndex, GroveAxiomOrderAndProofs.localizedOpClassName(langCode, op), cnt))
            }
            appendLine("Run 'grove library open' to browse proofs, references, and translations.")
        }
    }

    fun formatHelp(langCode: String): String = buildString {
        appendLine("grove — ${GroveAxiomOrderAndProofs.localizedUiTerm(langCode, "origin")} & Sanctuary entry (Chapter 0)")
        appendLine("  grove             Show arrival prompt (your real location is your Origin)")
        appendLine("  grove look        Observe the surrounding terrain, weather, and sky")
        appendLine("  grove whereami    Show real-time clock, sky elevation, and sector state")
        appendLine("  grove enter       Enter the 3D Grove on unfamiliar ground (no preset quest)")
        appendLine("  grove library     Inspect ordered 18,000-axiom counts ('open' launches UI)")
        appendLine("  grove help        Show this help")
    }
}
