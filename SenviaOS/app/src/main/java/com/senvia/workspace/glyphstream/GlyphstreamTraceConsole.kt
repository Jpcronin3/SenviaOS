package com.senvia.workspace.glyphstream

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * SenviaOS Glyphstream Shell Renderer & Operator Instrument (`senvia:trace>`).
 *
 * Designed as a scientific instrument crossed with a serial terminal, answering four questions
 * at a glance: what Senvia observed, what it inferred, how certain it is, and what remains unresolved.
 *
 * Color Status Grammar (strictly epistemic — RED means conflict/fault, never merely low confidence):
 *   - GREEN  (#22C55E): Grounded / Verified / Nominal / Pass
 *   - CYAN   (#38BDF8): Observation (`OBS`)
 *   - AMBER  (#F59E0B): Provisional interpretation (`PROVISIONAL`, `?`)
 *   - VIOLET (#A78BFA): Relationship (`REL`, relational arrows & vectors)
 *   - RED    (#EF4444): Conflict / Integrity failure (`CONFLICTED`, `INVALID`, `FAIL`, `DEVIATION`)
 *   - GRAY   (#94A3B8): Unknown / Unresolved (`<UNKNOWN>`, `UNK`, `UNRESOLVED`)
 *   - WHITE  (#E2E8F0): Ordinary structural chrome, headers & dividers
 */
enum class GlyphstreamShellMode(val label: String) {
    TRACE("TRACE"),
    HUMAN("HUMAN"),
    GLYPH("GLYPH"),
}

enum class TraceConsoleSubView {
    DASHBOARD,
    LIVE,
    FRAME,
    FEATURE,
    GRAPH,
    INTEGRITY,
    CUSTOM_OUTPUT,
}

enum class TraceGraphDisplayMode {
    LABELS,
    GLYPHS,
    BOTH,
}

object GlyphstreamTraceColorizer {
    const val COLOR_GREEN = 0xFF22C55E.toInt()
    const val COLOR_CYAN = 0xFF38BDF8.toInt()
    const val COLOR_AMBER = 0xFFF59E0B.toInt()
    const val COLOR_VIOLET = 0xFFA78BFA.toInt()
    const val COLOR_RED = 0xFFEF4444.toInt()
    const val COLOR_GRAY = 0xFF94A3B8.toInt()
    const val COLOR_WHITE = 0xFFE2E8F0.toInt()

    fun appendColored(sb: SpannableStringBuilder, text: String, color: Int) {
        if (text.isEmpty()) return
        val start = sb.length
        sb.append(text)
        sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    fun appendLineColored(sb: SpannableStringBuilder, text: String, color: Int) {
        appendColored(sb, text + "\n", color)
    }

    fun colorForConceptStatus(concept: GlyphstreamConcept): Int {
        if (concept.conceptId == "DEVIATION") return COLOR_RED
        return when (concept.status) {
            GlyphGroundingStatus.VERIFIED, GlyphGroundingStatus.GROUNDED -> COLOR_GREEN
            GlyphGroundingStatus.PROVISIONAL -> COLOR_AMBER
        }
    }

    fun colorForResultStatus(status: GlyphstreamResultStatus): Int = when (status) {
        GlyphstreamResultStatus.COMPLETE_STABLE, GlyphstreamResultStatus.PARTIAL_STABLE -> COLOR_GREEN
        GlyphstreamResultStatus.PARTIAL_PROVISIONAL -> COLOR_AMBER
        GlyphstreamResultStatus.CONFLICTED, GlyphstreamResultStatus.INVALID -> COLOR_RED
    }

    fun colorForGate(verdict: IntegrityGateVerdict): Int = when (verdict) {
        IntegrityGateVerdict.PASS -> COLOR_GREEN
        IntegrityGateVerdict.FAIL -> COLOR_RED
        IntegrityGateVerdict.NOT_TESTED -> COLOR_GRAY
    }

    fun colorForEvent(ev: GlyphstreamTraceEvent): Int {
        if (ev.provisional) return COLOR_AMBER
        return when (ev.kind) {
            TraceEventKind.OBS -> COLOR_CYAN
            TraceEventKind.MAP -> COLOR_GREEN
            TraceEventKind.REL -> COLOR_VIOLET
            TraceEventKind.UNK -> COLOR_GRAY
            TraceEventKind.FLT -> COLOR_RED
        }
    }

    fun buildConfidenceBar19(value: Float): String {
        val v = value.coerceIn(0f, 1f)
        val filled = (v * 19f).roundToInt().coerceIn(0, 19)
        return "█".repeat(filled) + "░".repeat(19 - filled)
    }

    fun formatTimestampHmsMs(tsMs: Long): String {
        val sdf = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return sdf.format(Date(tsMs))
    }

    fun formatConfDot(value: Float): String {
        val v = value.coerceIn(0f, 1f)
        return if (v >= 0.9995f) "1.00" else String.format(Locale.US, ".%03d", (v * 1000f).toInt().coerceIn(0, 999))
    }
}

object GlyphstreamTraceConsoleFormatter {

    fun renderDashboard(frame: GlyphstreamFrame, verbose: Boolean = false): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        val ruleEq = "══════════════════════════════════════════════════════════════════════"
        GlyphstreamTraceColorizer.appendLineColored(sb, "SENVIA OS // GLYPHSTREAM TRACE", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendLineColored(sb, ruleEq, GlyphstreamTraceColorizer.COLOR_WHITE)

        val modeLabel = if (GlyphstreamBus.livePaused) "PAUSED" else "LIVE"
        val modeColor = if (GlyphstreamBus.livePaused) GlyphstreamTraceColorizer.COLOR_AMBER else GlyphstreamTraceColorizer.COLOR_GREEN
        val intBadge = frame.integrity.resultStatus.headerBadge
        val intColor = GlyphstreamTraceColorizer.colorForResultStatus(frame.integrity.resultStatus)

        GlyphstreamTraceColorizer.appendColored(sb, String.format(Locale.US, "SESSION  %-16s", frame.sessionHex), GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendColored(sb, "MODE ", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendColored(sb, String.format(Locale.US, "%-13s", modeLabel), modeColor)
        GlyphstreamTraceColorizer.appendColored(sb, "INTEGRITY ", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendLineColored(sb, intBadge, intColor)

        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            String.format(
                Locale.US,
                "SOURCE   %-16sDECODER %-10sFRAME %06d",
                frame.sourceHeaderLabel().take(15),
                frame.decoderVersion,
                frame.frameId,
            ),
            GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        sb.append("\n")

        // Event trace block
        for (ev in frame.traceEvents.takeLast(8)) {
            val tStr = GlyphstreamTraceColorizer.formatTimestampHmsMs(ev.timestampMs)
            val cCol = GlyphstreamTraceColorizer.colorForEvent(ev)
            GlyphstreamTraceColorizer.appendColored(sb, "$tStr  ", GlyphstreamTraceColorizer.COLOR_WHITE)
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                String.format(
                    Locale.US,
                    "%-4s %-10s %-24s c=%s",
                    ev.kind.token,
                    ev.channel.take(10),
                    ev.summary.take(24),
                    ev.formatConfidence(3),
                ),
                cCol,
            )
        }

        sb.append("\n")
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            "──────────────────────── SEMANTIC FIELD ──────────────────────────────",
            GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        sb.append("\n")

        for (c in frame.concepts) {
            val bar = GlyphstreamTraceColorizer.buildConfidenceBar19(c.confidence)
            val col = GlyphstreamTraceColorizer.colorForConceptStatus(c)
            val confStr = GlyphstreamTraceColorizer.formatConfDot(c.confidence)
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                String.format(Locale.US, "  %-6s  %-18s  %s   %-4s  %s", c.glyphCode, c.conceptId.take(18), bar, confStr, c.status.badge),
                col,
            )
        }
        for (u in frame.unknowns) {
            val bar = GlyphstreamTraceColorizer.buildConfidenceBar19(u.activation)
            val confStr = GlyphstreamTraceColorizer.formatConfDot(u.activation)
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                String.format(Locale.US, "  %-6s  %-18s  %s   %-4s  %s", u.displayCode(), "<UNKNOWN>", bar, confStr, u.status.badge),
                GlyphstreamTraceColorizer.COLOR_GRAY,
            )
        }

        sb.append("\n")
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            "──────────────────────── RELATION FIELD ──────────────────────────────",
            GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        sb.append("\n")

        val waterRel = frame.relations.firstOrNull { it.objectId == "WATER" }
        if (waterRel != null && frame.concepts.any { it.conceptId == "ANIMAL" }) {
            val rCol = if (waterRel.provisional) GlyphstreamTraceColorizer.COLOR_AMBER else GlyphstreamTraceColorizer.COLOR_VIOLET
            GlyphstreamTraceColorizer.appendLineColored(sb, "  ANIMAL ──[MOTION]──────► WATER", rCol)
            GlyphstreamTraceColorizer.appendLineColored(sb, "             │", rCol)
            GlyphstreamTraceColorizer.appendLineColored(sb, "             └─ vector: ${waterRel.vectorTag}", rCol)
            GlyphstreamTraceColorizer.appendLineColored(sb, "                confidence: ${waterRel.formatConfidence3()}", rCol)
        } else if (frame.relations.isNotEmpty()) {
            for (r in frame.relations) {
                val rCol = if (r.provisional) GlyphstreamTraceColorizer.COLOR_AMBER else GlyphstreamTraceColorizer.COLOR_VIOLET
                GlyphstreamTraceColorizer.appendLineColored(
                    sb,
                    "  ${r.subjectId} ──[${r.predicateId}]──► ${r.objectId}  (${r.formatConfidence3()})",
                    rCol,
                )
            }
        } else {
            GlyphstreamTraceColorizer.appendLineColored(sb, "  (no active relational bindings in frame)", GlyphstreamTraceColorizer.COLOR_GRAY)
        }

        val aiSt = GlyphstreamBus.latestAiModelState
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            "──────────────────────── AI MODEL COGNITIVE STATE ────────────────────",
            GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        val aiPhaseColor = when {
            aiSt.transportError.isNotBlank() -> GlyphstreamTraceColorizer.COLOR_RED
            aiSt.phase == "IDLE" -> GlyphstreamTraceColorizer.COLOR_GRAY
            aiSt.phase == "THINKING" || aiSt.phase == "PRE_DISPATCH" -> GlyphstreamTraceColorizer.COLOR_AMBER
            else -> GlyphstreamTraceColorizer.COLOR_CYAN
        }
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            String.format(
                Locale.US,
                "  PHASE %-12s PROVIDER %-16s MODEL %s",
                aiSt.phase,
                aiSt.providerLabel.take(15),
                aiSt.modelId.ifBlank { "(standby)" }.take(20),
            ),
            aiPhaseColor,
        )
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            String.format(
                Locale.US,
                "  INTENT %-11s CTX %d/%d tok (%.0f%%)  RAG %d axioms",
                aiSt.intentCategory.take(11),
                aiSt.promptTokensEst + aiSt.responseTokensEst,
                aiSt.contextBudgetTokens,
                aiSt.contextUtilization01 * 100f,
                aiSt.ragAxiomHits,
            ),
            GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            String.format(
                Locale.US,
                "  RATE %.1f tok/s    TTFT %dms    <think> %dt    CONF %.0f%%  H=%.2f",
                aiSt.tokensPerSec,
                aiSt.ttftMs,
                aiSt.thinkingTokensEst,
                aiSt.confidence01 * 100f,
                aiSt.lexicalEntropy01,
            ),
            GlyphstreamTraceColorizer.COLOR_GREEN,
        )
        if (aiSt.transportError.isNotBlank()) {
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                "  TRANSPORT FAULT    ${aiSt.transportError.take(58)}",
                GlyphstreamTraceColorizer.COLOR_RED,
            )
        } else if (aiSt.latestThoughtPreview.isNotBlank()) {
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                "  THOUGHT            ${aiSt.latestThoughtPreview.replace('\n', ' ').take(58)}",
                GlyphstreamTraceColorizer.COLOR_AMBER,
            )
        }
        sb.append("\n")

        sb.append("\n")
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            "──────────────────────── INTEGRITY ───────────────────────────────────",
            GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        sb.append("\n")

        val rep = frame.integrity
        GlyphstreamTraceColorizer.appendLineColored(sb, String.format(Locale.US, "  OBSERVATIONS        %02d", rep.observationCount), GlyphstreamTraceColorizer.COLOR_CYAN)
        GlyphstreamTraceColorizer.appendLineColored(sb, String.format(Locale.US, "  GROUNDED            %02d", rep.groundedCount), GlyphstreamTraceColorizer.COLOR_GREEN)
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            String.format(Locale.US, "  PROVISIONAL         %02d", rep.provisionalCount),
            if (rep.provisionalCount > 0) GlyphstreamTraceColorizer.COLOR_AMBER else GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            String.format(Locale.US, "  CONFLICTED          %02d", rep.conflictedCount),
            if (rep.conflictedCount > 0) GlyphstreamTraceColorizer.COLOR_RED else GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            String.format(Locale.US, "  UNKNOWN             %02d", rep.unknownCount),
            if (rep.unknownCount > 0) GlyphstreamTraceColorizer.COLOR_GRAY else GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        sb.append("\n")

        GlyphstreamTraceColorizer.appendColored(sb, "  FRAME STATUS        ", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendLineColored(sb, rep.resultStatus.displayLabel, GlyphstreamTraceColorizer.colorForResultStatus(rep.resultStatus))

        GlyphstreamTraceColorizer.appendColored(sb, "  DECODING LOSS       ", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendLineColored(sb, rep.roundTripGate.label, GlyphstreamTraceColorizer.colorForGate(rep.roundTripGate))

        val provPass = rep.provenanceGate == IntegrityGateVerdict.PASS
        GlyphstreamTraceColorizer.appendColored(sb, "  PROVENANCE          ", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            if (provPass) "PRESERVED" else "IMPAIRED",
            if (provPass) GlyphstreamTraceColorizer.COLOR_GREEN else GlyphstreamTraceColorizer.COLOR_RED,
        )

        if (frame.calibration != null) {
            val cal = frame.calibration
            GlyphstreamTraceColorizer.appendColored(sb, "  GROVE CALIBRATION   ", GlyphstreamTraceColorizer.COLOR_WHITE)
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                if (verbose) cal.summary else if (cal.calibratedMatch) "MATCHED SIMULATOR TRUTH" else "DRIFT DETECTED",
                if (cal.calibratedMatch) GlyphstreamTraceColorizer.COLOR_GREEN else GlyphstreamTraceColorizer.COLOR_AMBER,
            )
        }

        GlyphstreamTraceColorizer.appendColored(sb, ruleEq, GlyphstreamTraceColorizer.COLOR_WHITE)
        return sb
    }

    fun renderLiveEvents(filterToken: String): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        val mode = if (GlyphstreamBus.livePaused) "PAUSED" else "LIVE"
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            "GLYPHSTREAM LIVE EVENT STREAM // MODE=$mode  FILTER=$filterToken",
            GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        sb.append("\n")
        val events = GlyphstreamBus.recentEvents(40).filter { ev ->
            if (filterToken == "ALL") true
            else ev.channel.equals(filterToken, ignoreCase = true) || ev.kind.token.equals(filterToken, ignoreCase = true)
        }
        if (events.isEmpty()) {
            GlyphstreamTraceColorizer.appendLineColored(sb, "(stream empty — tap '+ Pulse Grove' or resume live capture)", GlyphstreamTraceColorizer.COLOR_GRAY)
            return sb
        }
        for (ev in events) {
            val tStr = GlyphstreamTraceColorizer.formatTimestampHmsMs(ev.timestampMs)
            val col = GlyphstreamTraceColorizer.colorForEvent(ev)
            GlyphstreamTraceColorizer.appendColored(sb, "$tStr ", GlyphstreamTraceColorizer.COLOR_WHITE)
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                String.format(Locale.US, "%-4s %-8s %-28s %s", ev.kind.token, ev.channel.take(8), ev.summary.take(28), ev.formatConfidence(2)),
                col,
            )
        }
        return sb
    }

    fun renderFrameInspector(frame: GlyphstreamFrame, verbose: Boolean): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        GlyphstreamTraceColorizer.appendLineColored(sb, "FRAME       ${frame.frameId}", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            "TIMESTAMP   ${GlyphstreamTraceColorizer.formatTimestampHmsMs(frame.timestampMs)}",
            GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        val srcJoined = frame.sources.joinToString(" + "); GlyphstreamTraceColorizer.appendLineColored(sb, "SOURCE      $srcJoined", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendColored(sb, "STATUS      ", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            frame.integrity.resultStatus.displayLabel,
            GlyphstreamTraceColorizer.colorForResultStatus(frame.integrity.resultStatus),
        )
        sb.append("\n")

        GlyphstreamTraceColorizer.appendLineColored(sb, "CONCEPTS", GlyphstreamTraceColorizer.COLOR_WHITE)
        for (c in frame.concepts) {
            val extra = if (verbose) "  [${c.glyphCode} ${c.glyphSymbol} | ${c.evidence}]" else ""
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                String.format(Locale.US, "  %-20s %.3f   %s%s", c.conceptId, c.confidence, c.status.badge, extra),
                GlyphstreamTraceColorizer.colorForConceptStatus(c),
            )
        }

        sb.append("\n")
        GlyphstreamTraceColorizer.appendLineColored(sb, "UNRESOLVED", GlyphstreamTraceColorizer.COLOR_WHITE)
        if (frame.unknowns.isEmpty()) {
            GlyphstreamTraceColorizer.appendLineColored(sb, "  (none)", GlyphstreamTraceColorizer.COLOR_GRAY)
        } else {
            for (u in frame.unknowns) {
                GlyphstreamTraceColorizer.appendLineColored(
                    sb,
                    String.format(Locale.US, "  %-20s %.3f   (%s)", u.displayCode(), u.activation, u.seenLayer),
                    GlyphstreamTraceColorizer.COLOR_GRAY,
                )
            }
        }

        sb.append("\n")
        GlyphstreamTraceColorizer.appendLineColored(sb, "RELATIONS", GlyphstreamTraceColorizer.COLOR_WHITE)
        if (frame.relations.isEmpty()) {
            GlyphstreamTraceColorizer.appendLineColored(sb, "  (none)", GlyphstreamTraceColorizer.COLOR_GRAY)
        } else {
            for (r in frame.relations) {
                val col = if (r.provisional) GlyphstreamTraceColorizer.COLOR_AMBER else GlyphstreamTraceColorizer.COLOR_VIOLET
                GlyphstreamTraceColorizer.appendLineColored(
                    sb,
                    String.format(Locale.US, "  %-20s %s", "${r.subjectId} → ${r.objectId}", r.formatConfidence3()),
                    col,
                )
            }
        }

        sb.append("\n")
        GlyphstreamTraceColorizer.appendLineColored(sb, "PROVENANCE", GlyphstreamTraceColorizer.COLOR_WHITE)
        for (c in frame.concepts) {
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                String.format(Locale.US, "  %-18s %s", c.conceptId, c.provenance),
                GlyphstreamTraceColorizer.COLOR_CYAN,
            )
        }
        if (frame.calibration != null) {
            sb.append("\n")
            GlyphstreamTraceColorizer.appendLineColored(sb, "CALIBRATION VS GROVE SIMULATOR", GlyphstreamTraceColorizer.COLOR_WHITE)
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                "  ${frame.calibration.summary}",
                if (frame.calibration.calibratedMatch) GlyphstreamTraceColorizer.COLOR_GREEN else GlyphstreamTraceColorizer.COLOR_AMBER,
            )
        }
        return sb
    }

    fun renderFeatureInspector(rawFeatureId: String, verbose: Boolean): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        val found = GlyphstreamBus.findFeatureAcrossRecentFrames(rawFeatureId)
        if (found == null) {
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                "FEATURE ${rawFeatureId.uppercase(Locale.US)} NOT FOUND IN ACTIVE FRAME BUFFER",
                GlyphstreamTraceColorizer.COLOR_AMBER,
            )
            return sb
        }
        val (ownerFrame, feat) = found
        GlyphstreamTraceColorizer.appendLineColored(sb, "FEATURE     ${feat.displayCode()}", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendColored(sb, "STATUS      ", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendLineColored(sb, feat.status.badge, GlyphstreamTraceColorizer.COLOR_GRAY)
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            String.format(Locale.US, "ACTIVATION  %.3f", feat.activation),
            GlyphstreamTraceColorizer.COLOR_CYAN,
        )
        sb.append("\n")
        GlyphstreamTraceColorizer.appendLineColored(sb, "SEEN        ${feat.seenLayer}  (frame #${ownerFrame.frameId})", GlyphstreamTraceColorizer.COLOR_WHITE)
        sb.append("\n")
        GlyphstreamTraceColorizer.appendLineColored(sb, "CANDIDATES", GlyphstreamTraceColorizer.COLOR_WHITE)
        for (cand in feat.candidates) {
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                String.format(Locale.US, "  %-23s %.2f", cand.label, cand.score),
                GlyphstreamTraceColorizer.COLOR_GRAY,
            )
        }
        sb.append("\n")
        GlyphstreamTraceColorizer.appendLineColored(sb, "GROUNDING   ${feat.groundingVerdict}", GlyphstreamTraceColorizer.COLOR_AMBER)
        GlyphstreamTraceColorizer.appendLineColored(sb, "ACTION      ${feat.actionTaken}", GlyphstreamTraceColorizer.COLOR_WHITE)
        if (verbose) {
            sb.append("\n")
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                "DECODER POLICY (${GlyphstreamDecoder.VERSION}): Plurality score alone cannot promote an ungrounded feature (requires >= 0.75 score & >= 0.22 margin over competing hypotheses).",
                GlyphstreamTraceColorizer.COLOR_WHITE,
            )
        }
        return sb
    }

    fun renderGraphView(frame: GlyphstreamFrame, mode: TraceGraphDisplayMode): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        var parityFault = false
        for (c in frame.concepts) {
            if (!GlyphstreamRegistry.verifyConceptParity(c)) {
                parityFault = true
            }
        }
        if (parityFault) {
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                "INTEGRITY FAULT: GLYPH / TEXT LABEL DISAGREEMENT DETECTED IN ${GlyphstreamRegistry.VERSION}",
                GlyphstreamTraceColorizer.COLOR_RED,
            )
            sb.append("\n")
        }

        fun formatNode(conceptId: String): String {
            val c = frame.concepts.firstOrNull { it.conceptId == conceptId }
            val conf = String.format(Locale.US, "%.2f", (c?.confidence ?: 0f)).removePrefix("0")
            val sym = c?.glyphSymbol ?: "?"
            return when (mode) {
                TraceGraphDisplayMode.LABELS -> "[$conceptId:$conf]"
                TraceGraphDisplayMode.GLYPHS -> "[$sym:$conf]"
                TraceGraphDisplayMode.BOTH -> "[$sym $conceptId:$conf]"
            }
        }

        val animal = frame.concepts.firstOrNull { it.conceptId == "ANIMAL" }
        val motion = frame.concepts.firstOrNull { it.conceptId == "MOTION" }
        val water = frame.concepts.firstOrNull { it.conceptId == "WATER" }
        val waterRel = frame.relations.firstOrNull { it.objectId == "WATER" }

        if (animal != null && motion != null && water != null && waterRel != null) {
            val mConf = String.format(Locale.US, "%.2f", motion.confidence).removePrefix("0")
            val mTag = when (mode) {
                TraceGraphDisplayMode.LABELS -> "MOTION:$mConf"
                TraceGraphDisplayMode.GLYPHS -> "${motion.glyphSymbol}:$mConf"
                TraceGraphDisplayMode.BOTH -> "${motion.glyphSymbol} MOTION:$mConf"
            }
            GlyphstreamTraceColorizer.appendLineColored(sb, formatNode("ANIMAL"), GlyphstreamTraceColorizer.COLOR_GREEN)
            GlyphstreamTraceColorizer.appendLineColored(sb, "     │", GlyphstreamTraceColorizer.COLOR_VIOLET)
            GlyphstreamTraceColorizer.appendColored(sb, "     └──$mTag──► ", GlyphstreamTraceColorizer.COLOR_VIOLET)
            GlyphstreamTraceColorizer.appendLineColored(sb, formatNode("WATER"), GlyphstreamTraceColorizer.COLOR_GREEN)
            GlyphstreamTraceColorizer.appendLineColored(sb, "             │", GlyphstreamTraceColorizer.COLOR_VIOLET)
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                "             └──${waterRel.vectorTag}:${waterRel.formatConfidence2()}",
                if (waterRel.provisional) GlyphstreamTraceColorizer.COLOR_AMBER else GlyphstreamTraceColorizer.COLOR_VIOLET,
            )
            sb.append("\n")
        }

        for (c in frame.concepts) {
            if (c.conceptId !in setOf("ANIMAL", "MOTION", "WATER", "TOWARD", "AWAY")) {
                GlyphstreamTraceColorizer.appendLineColored(
                    sb,
                    formatNode(c.conceptId),
                    GlyphstreamTraceColorizer.colorForConceptStatus(c),
                )
            }
        }

        for (u in frame.unknowns) {
            val act = String.format(Locale.US, "%.2f", u.activation).removePrefix("0")
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                "[UNKNOWN:${u.displayCode()}:$act]",
                GlyphstreamTraceColorizer.COLOR_GRAY,
            )
        }
        return sb
    }

    fun renderIntegrityReport(frame: GlyphstreamFrame, verbose: Boolean): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        val rtOk = GlyphstreamFrame.verifyGs1RoundTrip(frame)
        val rtGate = if (rtOk) IntegrityGateVerdict.PASS else IntegrityGateVerdict.FAIL
        val rep = frame.integrity

        GlyphstreamTraceColorizer.appendLineColored(sb, "GLYPHSTREAM INTEGRITY REPORT", GlyphstreamTraceColorizer.COLOR_WHITE)
        sb.append("\n")
        GlyphstreamTraceColorizer.appendLineColored(sb, String.format(Locale.US, "decoder         %s", rep.decoderVersion), GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendLineColored(sb, String.format(Locale.US, "registry        %s", rep.registryVersion), GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendLineColored(sb, String.format(Locale.US, "frames          %d", GlyphstreamBus.totalFramesDecoded()), GlyphstreamTraceColorizer.COLOR_WHITE)
        sb.append("\n")

        fun gateRow(name: String, gate: IntegrityGateVerdict) {
            GlyphstreamTraceColorizer.appendColored(sb, String.format(Locale.US, "%-16s", name), GlyphstreamTraceColorizer.COLOR_WHITE)
            GlyphstreamTraceColorizer.appendLineColored(sb, gate.label, GlyphstreamTraceColorizer.colorForGate(gate))
        }

        gateRow("grounding", rep.groundingGate)
        gateRow("provenance", rep.provenanceGate)
        gateRow("relations", rep.relationsGate)
        gateRow("glyph-parity", rep.glyphParityGate)
        gateRow("serialization", rep.serializationGate)
        sb.append("\n")

        GlyphstreamTraceColorizer.appendLineColored(sb, String.format(Locale.US, "unknown         %d", rep.unknownCount), GlyphstreamTraceColorizer.COLOR_GRAY)
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            String.format(Locale.US, "conflicted      %d", rep.conflictedCount),
            if (rep.conflictedCount > 0) GlyphstreamTraceColorizer.COLOR_RED else GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            String.format(Locale.US, "orphaned        %d", rep.orphanedCount),
            if (rep.orphanedCount > 0) GlyphstreamTraceColorizer.COLOR_RED else GlyphstreamTraceColorizer.COLOR_WHITE,
        )
        sb.append("\n")

        gateRow("round-trip", rtGate)
        sb.append("\n")

        GlyphstreamTraceColorizer.appendColored(sb, "RESULT          ", GlyphstreamTraceColorizer.COLOR_WHITE)
        GlyphstreamTraceColorizer.appendLineColored(
            sb,
            rep.resultStatus.displayLabel,
            GlyphstreamTraceColorizer.colorForResultStatus(rep.resultStatus),
        )

        if (verbose && frame.calibration != null) {
            sb.append("\n")
            GlyphstreamTraceColorizer.appendLineColored(
                sb,
                "CALIBRATION     ${frame.calibration.summary}",
                if (frame.calibration.calibratedMatch) GlyphstreamTraceColorizer.COLOR_GREEN else GlyphstreamTraceColorizer.COLOR_AMBER,
            )
        }
        return sb
    }
}

object GlyphstreamTraceConsoleOverlay {
    const val OVERLAY_TAG = "senvia_glyphstream_trace_console_overlay"

    fun isOverlayOpen(activity: Activity): Boolean {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        return content.findViewWithTag<View>(OVERLAY_TAG) != null
    }

    fun closeIfOpen(activity: Activity): Boolean {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        val existing = content.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        (existing.tag as? Any)?.let { _ -> Unit }
        content.removeView(existing)
        return true
    }

    fun open(
        activity: Activity,
        embeddedHost: ViewGroup? = null,
        onSwitchToObservatoryEmbedded: (() -> Unit)? = null,
    ) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val isEmbedded = embeddedHost != null
        val content = embeddedHost ?: activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (isEmbedded) {
            content.removeAllViews()
        } else if (closeIfOpen(activity)) {
            // Re-open fresh below
        }

        GlyphstreamBus.ensureSeededOrSampled()

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val monoTf = com.senvia.workspace.config.SenviaPreferences.activeTypeface(activity)
        val uiHandler = Handler(Looper.getMainLooper())

        var shellMode = GlyphstreamShellMode.TRACE
        var activeSubView = TraceConsoleSubView.DASHBOARD
        var activeGraphMode = TraceGraphDisplayMode.LABELS
        var pinnedFrameId: Long? = null
        var inspectedFeatureId: String = "F7730"
        var verboseFlag: Boolean = false
        var customCommandOutput: SpannableStringBuilder? = null
        var lastCommandBanner: String = "trace dashboard"
        var lastAutoSampleMs: Long = System.currentTimeMillis()

        val consoleTextView = TextView(activity).apply {
            typeface = monoTf
            textSize = 11.2f
            setTextColor(GlyphstreamTraceColorizer.COLOR_WHITE)
            setTextIsSelectable(true)
            setLineSpacing(2f * d, 1.04f)
            setPadding((10 * d).roundToInt(), (10 * d).roundToInt(), (10 * d).roundToInt(), (14 * d).roundToInt())
        }

        val statusPillTv = TextView(activity).apply {
            typeface = monoTf
            textSize = 10.0f
            setTextColor(GlyphstreamTraceColorizer.COLOR_GREEN)
            setPadding((8 * d).roundToInt(), (3 * d).roundToInt(), (8 * d).roundToInt(), (3 * d).roundToInt())
        }

        val modeButtons = ArrayList<Pair<GlyphstreamShellMode, Button>>()

        fun refreshConsoleDisplay() {
            val targetFrame = pinnedFrameId?.let { GlyphstreamBus.frameById(it) }
                ?: GlyphstreamBus.latestFrame()
            if (targetFrame == null) {
                consoleTextView.text = "Awaiting SenviaObservationBus frames..."
                return
            }

            statusPillTv.text = if (GlyphstreamBus.livePaused) "● PAUSED" else "● LIVE #${targetFrame.frameId}"
            statusPillTv.setTextColor(
                if (GlyphstreamBus.livePaused) GlyphstreamTraceColorizer.COLOR_AMBER else GlyphstreamTraceColorizer.COLOR_GREEN
            )

            for ((m, btn) in modeButtons) {
                val active = (m == shellMode)
                btn.background = SenviaUiChrome.roundedPanel(
                    fillColor = if (active) SenviaUiChrome.CARD_TOP else SenviaUiChrome.BG_DEEP,
                    strokeColor = if (active) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                    radiusPx = 10f * d,
                    strokeWidthPx = if (active) 2 else 1,
                )
                btn.setTextColor(if (active) SenviaUiChrome.TEXT_ICE else SenviaUiChrome.MUTED_SLATE)
            }

            when (shellMode) {
                GlyphstreamShellMode.HUMAN -> {
                    val sb = SpannableStringBuilder()
                    GlyphstreamTraceColorizer.appendLineColored(sb, "SENVIA OS // GLYPHSTREAM [HUMAN VIEW]", GlyphstreamTraceColorizer.COLOR_WHITE)
                    GlyphstreamTraceColorizer.appendLineColored(sb, "══════════════════════════════════════════════════════", GlyphstreamTraceColorizer.COLOR_WHITE)
                    sb.append("\n")
                    GlyphstreamTraceColorizer.appendLineColored(
                        sb,
                        targetFrame.toHumanView(),
                        GlyphstreamTraceColorizer.colorForResultStatus(targetFrame.integrity.resultStatus),
                    )
                    consoleTextView.text = sb
                }
                GlyphstreamShellMode.GLYPH -> {
                    val sb = SpannableStringBuilder()
                    GlyphstreamTraceColorizer.appendLineColored(
                        sb,
                        targetFrame.toGlyphView(),
                        GlyphstreamTraceColorizer.COLOR_VIOLET,
                    )
                    consoleTextView.text = sb
                }
                GlyphstreamShellMode.TRACE -> {
                    val rendered = when (activeSubView) {
                        TraceConsoleSubView.DASHBOARD -> GlyphstreamTraceConsoleFormatter.renderDashboard(targetFrame, verboseFlag)
                        TraceConsoleSubView.LIVE -> GlyphstreamTraceConsoleFormatter.renderLiveEvents(GlyphstreamBus.activeFilterToken)
                        TraceConsoleSubView.FRAME -> GlyphstreamTraceConsoleFormatter.renderFrameInspector(targetFrame, verboseFlag)
                        TraceConsoleSubView.FEATURE -> GlyphstreamTraceConsoleFormatter.renderFeatureInspector(inspectedFeatureId, verboseFlag)
                        TraceConsoleSubView.GRAPH -> GlyphstreamTraceConsoleFormatter.renderGraphView(targetFrame, activeGraphMode)
                        TraceConsoleSubView.INTEGRITY -> GlyphstreamTraceConsoleFormatter.renderIntegrityReport(targetFrame, verboseFlag)
                        TraceConsoleSubView.CUSTOM_OUTPUT -> customCommandOutput ?: GlyphstreamTraceConsoleFormatter.renderDashboard(targetFrame, verboseFlag)
                    }
                    val headerCmd = SpannableStringBuilder()
                    GlyphstreamTraceColorizer.appendLineColored(headerCmd, "senvia:trace> $lastCommandBanner", GlyphstreamTraceColorizer.COLOR_CYAN)
                    headerCmd.append("\n")
                    headerCmd.append(rendered)
                    consoleTextView.text = headerCmd
                }
            }
        }

        fun executeTraceCommand(rawCmd: String) {
            val trimmed = rawCmd.trim()
            if (trimmed.isEmpty()) return
            shellMode = GlyphstreamShellMode.TRACE
            lastCommandBanner = trimmed
            val rawTokens = trimmed.split(Regex("\\s+"))
            verboseFlag = rawTokens.any { it == "-v" || it == "--verbose" }
            val tokens = rawTokens.filter { it != "-v" && it != "--verbose" }
            if (tokens.isEmpty()) return

            val head = tokens[0].lowercase(Locale.US)
            val sub = tokens.getOrNull(1)?.lowercase(Locale.US) ?: ""

            when {
                head == "trace" && (sub.isEmpty() || sub == "dashboard") -> {
                    pinnedFrameId = null
                    activeSubView = TraceConsoleSubView.DASHBOARD
                }
                head == "trace" && sub == "live" -> {
                    GlyphstreamBus.livePaused = false
                    pinnedFrameId = null
                    activeSubView = TraceConsoleSubView.LIVE
                }
                head == "trace" && sub == "pause" -> {
                    GlyphstreamBus.livePaused = true
                }
                head == "trace" && sub == "resume" -> {
                    GlyphstreamBus.livePaused = false
                    pinnedFrameId = null
                }
                head == "trace" && sub == "frame" -> {
                    val reqId = tokens.getOrNull(2)?.toLongOrNull()
                    pinnedFrameId = reqId ?: GlyphstreamBus.latestFrame()?.frameId
                    activeSubView = TraceConsoleSubView.FRAME
                }
                head == "trace" && sub == "feature" -> {
                    inspectedFeatureId = tokens.getOrNull(2) ?: "F7730"
                    activeSubView = TraceConsoleSubView.FEATURE
                }
                head == "trace" && sub == "graph" -> {
                    val flag = tokens.getOrNull(2)?.lowercase(Locale.US) ?: "--labels"
                    activeGraphMode = when (flag) {
                        "--glyphs" -> TraceGraphDisplayMode.GLYPHS
                        "--both" -> TraceGraphDisplayMode.BOTH
                        else -> TraceGraphDisplayMode.LABELS
                    }
                    activeSubView = TraceConsoleSubView.GRAPH
                }
                head == "trace" && sub == "integrity" -> {
                    activeSubView = TraceConsoleSubView.INTEGRITY
                }
                (head == "trace" && (sub == "ai" || sub == "model" || sub == "llm")) || head == "ai" -> {
                    val s = GlyphstreamBus.latestAiModelState
                    val out = SpannableStringBuilder()
                    GlyphstreamTraceColorizer.appendLineColored(out, "SENTIA AI MODEL INTERNAL COGNITIVE TRACE", GlyphstreamTraceColorizer.COLOR_WHITE)
                    GlyphstreamTraceColorizer.appendLineColored(out, "════════════════════════════════════════════════════════", GlyphstreamTraceColorizer.COLOR_WHITE)
                    GlyphstreamTraceColorizer.appendLineColored(out, "  PHASE        ${s.phase}", if (s.transportError.isNotBlank()) GlyphstreamTraceColorizer.COLOR_RED else GlyphstreamTraceColorizer.COLOR_CYAN)
                    GlyphstreamTraceColorizer.appendLineColored(out, "  PROVIDER     ${s.providerLabel}  (${s.modelId.ifBlank { "unassigned" }})", GlyphstreamTraceColorizer.COLOR_WHITE)
                    GlyphstreamTraceColorizer.appendLineColored(out, "  INTENT       ${s.intentCategory}  [route: ${s.preDispatchRoute.ifBlank { "direct" }}]", GlyphstreamTraceColorizer.COLOR_GREEN)
                    GlyphstreamTraceColorizer.appendLineColored(out, "  CONTEXT      ${s.promptTokensEst} prompt + ${s.thinkingTokensEst} think + ${s.responseTokensEst} out / ${s.contextBudgetTokens} (${(s.contextUtilization01 * 100f).toInt()}%)", GlyphstreamTraceColorizer.COLOR_WHITE)
                    GlyphstreamTraceColorizer.appendLineColored(out, "  RAG AXIOMS   ${s.ragAxiomHits} hit(s)  ${s.ragTopAxiomSummary}", GlyphstreamTraceColorizer.COLOR_VIOLET)
                    GlyphstreamTraceColorizer.appendLineColored(out, String.format(Locale.US, "  DYNAMICS     %.1f tok/s | TTFT %dms | Latency %dms | Think %.0f%%", s.tokensPerSec, s.ttftMs, s.totalLatencyMs, s.thinkingRatio01 * 100f), GlyphstreamTraceColorizer.COLOR_CYAN)
                    GlyphstreamTraceColorizer.appendLineColored(out, String.format(Locale.US, "  CONFIDENCE   %.0f%%  %s", s.confidence01 * 100f, GlyphstreamTraceColorizer.buildConfidenceBar19(s.confidence01)), GlyphstreamTraceColorizer.COLOR_GREEN)
                    GlyphstreamTraceColorizer.appendLineColored(out, String.format(Locale.US, "  ENTROPY      %.2f  %s", s.lexicalEntropy01, GlyphstreamTraceColorizer.buildConfidenceBar19(s.lexicalEntropy01)), GlyphstreamTraceColorizer.COLOR_AMBER)
                    GlyphstreamTraceColorizer.appendLineColored(out, "  GATE / TOOL  ${s.activeToolOrGate}", GlyphstreamTraceColorizer.COLOR_WHITE)
                    if (s.latestThoughtPreview.isNotBlank()) {
                        GlyphstreamTraceColorizer.appendLineColored(out, "  <think>      ${s.latestThoughtPreview.take(180)}", GlyphstreamTraceColorizer.COLOR_AMBER)
                    }
                    if (s.latestOutputPreview.isNotBlank()) {
                        GlyphstreamTraceColorizer.appendLineColored(out, "  OUTPUT       ${s.latestOutputPreview.take(180)}", GlyphstreamTraceColorizer.COLOR_WHITE)
                    }
                    if (s.transportError.isNotBlank()) {
                        GlyphstreamTraceColorizer.appendLineColored(out, "  ERROR        ${s.transportError}", GlyphstreamTraceColorizer.COLOR_RED)
                    }
                    customCommandOutput = out
                    activeSubView = TraceConsoleSubView.CUSTOM_OUTPUT
                }
                head == "trace" && sub == "soak" -> {
                    val out = SpannableStringBuilder()
                    val report = GlyphstreamBus.onQuerySoakSummary?.invoke()
                        ?: "GroveSelfObserver not yet wired — open Grove or Sanctuary Sim to initialize."
                    GlyphstreamTraceColorizer.appendLineColored(out, report, GlyphstreamTraceColorizer.COLOR_CYAN)
                    customCommandOutput = out
                    activeSubView = TraceConsoleSubView.CUSTOM_OUTPUT
                }
                head == "trace" && sub == "sources" -> {
                    val out = SpannableStringBuilder()
                    GlyphstreamTraceColorizer.appendLineColored(out, "ACTIVE GLYPHSTREAM OBSERVATION SOURCES", GlyphstreamTraceColorizer.COLOR_WHITE)
                    out.append("\n")
                    for ((src, cnt) in GlyphstreamBus.sourceStatistics()) {
                        GlyphstreamTraceColorizer.appendLineColored(
                            out,
                            String.format(Locale.US, "  %-16s %d frames", src, cnt),
                            GlyphstreamTraceColorizer.COLOR_CYAN,
                        )
                    }
                    customCommandOutput = out
                    activeSubView = TraceConsoleSubView.CUSTOM_OUTPUT
                }
                head == "trace" && sub == "filter" -> {
                    val fTok = tokens.getOrNull(2)?.uppercase(Locale.US) ?: "ALL"
                    GlyphstreamBus.activeFilterToken = fTok
                    activeSubView = TraceConsoleSubView.LIVE
                }
                head == "trace" && sub == "clear" -> {
                    GlyphstreamBus.clearLiveStreamBuffer()
                    activeSubView = TraceConsoleSubView.LIVE
                }
                head == "trace" && sub == "export" -> {
                    val reqId = tokens.getOrNull(2)?.toLongOrNull()
                    val frame = (reqId?.let { GlyphstreamBus.frameById(it) } ?: GlyphstreamBus.latestFrame())
                    val out = SpannableStringBuilder()
                    if (frame != null) {
                        val wire = frame.toCanonicalGs1Wire()
                        val exportDir = File(activity.filesDir, "Senvia/Glyphstream")
                        exportDir.mkdirs()
                        val outFile = File(exportDir, "frame_${frame.frameId}.gs1")
                        runCatching { outFile.writeText(wire) }
                        GlyphstreamTraceColorizer.appendLineColored(
                            out,
                            "EXPORTED CANONICAL GS/1 ARTIFACT (ready for downstream ARK-64 archiving):",
                            GlyphstreamTraceColorizer.COLOR_GREEN,
                        )
                        GlyphstreamTraceColorizer.appendLineColored(out, "  path: ${outFile.absolutePath}", GlyphstreamTraceColorizer.COLOR_WHITE)
                        out.append("\n")
                        GlyphstreamTraceColorizer.appendLineColored(out, wire, GlyphstreamTraceColorizer.COLOR_CYAN)
                    }
                    customCommandOutput = out
                    activeSubView = TraceConsoleSubView.CUSTOM_OUTPUT
                }
                head == "trace" && sub == "ledger" -> {
                    val f = pinnedFrameId?.let { GlyphstreamBus.frameById(it) } ?: GlyphstreamBus.latestFrame()
                    val out = SpannableStringBuilder()
                    if (f != null) {
                        GlyphstreamTraceColorizer.appendLineColored(out, f.evidenceLedger.exportAuditReport(), GlyphstreamTraceColorizer.COLOR_CYAN)
                    } else {
                        GlyphstreamTraceColorizer.appendLineColored(out, "No decoded frame in active ring yet.", GlyphstreamTraceColorizer.COLOR_GRAY)
                    }
                    customCommandOutput = out
                    activeSubView = TraceConsoleSubView.CUSTOM_OUTPUT
                }
                head == "explain" -> {
                    inspectedFeatureId = tokens.getOrNull(1) ?: "F7730"
                    verboseFlag = true
                    activeSubView = TraceConsoleSubView.FEATURE
                }
                head == "why" || head == "provenance" -> {
                    val targetConcept = tokens.getOrNull(1)?.uppercase(Locale.US) ?: "WATER"
                    val frame = GlyphstreamBus.latestFrame()
                    val c = frame?.concepts?.firstOrNull { it.conceptId == targetConcept }
                    val out = SpannableStringBuilder()
                    if (c != null) {
                        GlyphstreamTraceColorizer.appendLineColored(out, "CONCEPT INTERROGATION // ${c.conceptId} (${c.glyphCode} ${c.glyphSymbol})", GlyphstreamTraceColorizer.COLOR_WHITE)
                        out.append("\n")
                        GlyphstreamTraceColorizer.appendLineColored(out, "  STATUS      ${c.status.badge}", GlyphstreamTraceColorizer.colorForConceptStatus(c))
                        GlyphstreamTraceColorizer.appendLineColored(out, String.format(Locale.US, "  CONFIDENCE  %.3f", c.confidence), GlyphstreamTraceColorizer.COLOR_GREEN)
                        GlyphstreamTraceColorizer.appendLineColored(out, "  PROVENANCE  ${c.provenance}", GlyphstreamTraceColorizer.COLOR_CYAN)
                        GlyphstreamTraceColorizer.appendLineColored(out, "  EVIDENCE    ${c.evidence}", GlyphstreamTraceColorizer.COLOR_WHITE)
                    } else {
                        GlyphstreamTraceColorizer.appendLineColored(out, "Concept `$targetConcept` is not grounded in the active frame.", GlyphstreamTraceColorizer.COLOR_GRAY)
                    }
                    customCommandOutput = out
                    activeSubView = TraceConsoleSubView.CUSTOM_OUTPUT
                }
                head == "compare" && sub == "frame" -> {
                    val idA = tokens.getOrNull(2)?.toLongOrNull()
                    val idB = tokens.getOrNull(3)?.toLongOrNull()
                    val fA = idA?.let { GlyphstreamBus.frameById(it) }
                    val fB = idB?.let { GlyphstreamBus.frameById(it) } ?: GlyphstreamBus.latestFrame()
                    val out = SpannableStringBuilder()
                    if (fA != null && fB != null) {
                        GlyphstreamTraceColorizer.appendLineColored(out, "FRAME DELTA // #${fA.frameId} vs #${fB.frameId}", GlyphstreamTraceColorizer.COLOR_WHITE)
                        out.append("\n")
                        val idsA = fA.concepts.map { it.conceptId }.toSet()
                        val idsB = fB.concepts.map { it.conceptId }.toSet()
                        val sharedTxt = idsA.intersect(idsB).joinToString(", ").ifEmpty { "(none)" }
                        val gainedTxt = (idsB - idsA).joinToString(", ").ifEmpty { "(none)" }
                        val droppedTxt = (idsA - idsB).joinToString(", ").ifEmpty { "(none)" }
                        GlyphstreamTraceColorizer.appendLineColored(out, "  SHARED    $sharedTxt", GlyphstreamTraceColorizer.COLOR_GREEN)
                        GlyphstreamTraceColorizer.appendLineColored(out, "  GAINED    $gainedTxt", GlyphstreamTraceColorizer.COLOR_CYAN)
                        GlyphstreamTraceColorizer.appendLineColored(out, "  DROPPED   $droppedTxt", GlyphstreamTraceColorizer.COLOR_AMBER)
                        GlyphstreamTraceColorizer.appendLineColored(out, "  STATUS    ${fA.integrity.resultStatus.displayLabel} -> ${fB.integrity.resultStatus.displayLabel}", GlyphstreamTraceColorizer.COLOR_WHITE)
                    } else {
                        GlyphstreamTraceColorizer.appendLineColored(out, "Usage: compare frame <idA> <idB> (within recent 256-frame ring)", GlyphstreamTraceColorizer.COLOR_AMBER)
                    }
                    customCommandOutput = out
                    activeSubView = TraceConsoleSubView.CUSTOM_OUTPUT
                }
                else -> {
                    val out = SpannableStringBuilder()
                    GlyphstreamTraceColorizer.appendLineColored(out, "GLYPHSTREAM TRACE COMMAND REFERENCE", GlyphstreamTraceColorizer.COLOR_WHITE)
                    out.append("\n")
                    val helpLines = listOf(
                        "trace                    Verbose operator instrument dashboard",
                        "trace live               Real-time semantic observation & relation stream",
                        "trace pause | resume     Freeze or resume live bus capture",
                        "trace frame [<id>] [-v]  Inspect single semantic frame & Grove calibration",
                        "trace feature <id> [-v]  Inspect unresolved feature candidates (e.g. F7730)",
                        "trace graph [--labels|--glyphs|--both]  Semantic relation graph & parity check",
                        "trace integrity [-v]     Engineering gate audit + live GS/1 round-trip check",
                        "trace ledger             Semantic Evidence Ledger & attribution audit",
                        "trace soak               6-domain GroveSelfObserver integrity & JSONL status",
                        "trace sources            Active observation producers & frame counts",
                        "trace filter <tok|ALL>   Filter live stream by source or event kind",
                        "trace export [<id>]      Export canonical GS/1 record for ARK-64 archiving",
                        "trace clear              Clear live event stream buffer",
                        "explain <F-id>           Verbose grounding & non-promotion rationale",
                        "why <CONCEPT>            Provenance & physical evidence for grounded concept",
                        "compare frame <a> <b>    Semantic concept delta between two frames",
                    )
                    for (hl in helpLines) {
                        GlyphstreamTraceColorizer.appendLineColored(out, "  $hl", GlyphstreamTraceColorizer.COLOR_CYAN)
                    }
                    customCommandOutput = out
                    activeSubView = TraceConsoleSubView.CUSTOM_OUTPUT
                }
            }
            refreshConsoleDisplay()
        }

        val busListener = GlyphstreamBus.FrameListener {
            lastAutoSampleMs = System.currentTimeMillis()
            SenviaSafeUi.runOnUiIfAlive(activity, "GlyphstreamTrace#frame") {
                if (pinnedFrameId == null) {
                    refreshConsoleDisplay()
                }
            }
        }
        GlyphstreamBus.addListener(busListener)

        val overlayRoot = object : FrameLayout(activity) {
            private val autoSampler = object : Runnable {
                override fun run() {
                    if (!isAttachedToWindow) return
                    val now = System.currentTimeMillis()
                    if (!GlyphstreamBus.livePaused && (now - lastAutoSampleMs) >= 520L) {
                        GlyphstreamBus.onRequestCalibrationStep?.invoke()
                    }
                    uiHandler.postDelayed(this, 560L)
                }
            }

            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                uiHandler.postDelayed(autoSampler, 560L)
            }

            override fun onDetachedFromWindow() {
                uiHandler.removeCallbacks(autoSampler)
                GlyphstreamBus.removeListener(busListener)
                super.onDetachedFromWindow()
            }
        }.apply {
            tag = OVERLAY_TAG
            setBackgroundColor(Color.parseColor("#F4050B10"))
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    closeIfOpen(activity)
                    true
                } else {
                    false
                }
            }
        }

        val mainCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((10 * d).roundToInt(), ((if (isEmbedded) 6 else 24) * d).roundToInt(), (10 * d).roundToInt(), (10 * d).roundToInt())
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        // Top Bar: Title + Shell Modes (TRACE | HUMAN | GLYPH) + Live Status + Close
        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SenviaUiChrome.roundedPanel(
                fillColor = SenviaUiChrome.CARD_BOTTOM,
                strokeColor = SenviaUiChrome.BORDER_TEAL,
                radiusPx = 14f * d,
                strokeWidthPx = 2,
            )
            setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
        }

        val titleTv = TextView(activity).apply {
            text = "GLYPHSTREAM // GD-0.1"
            typeface = monoTf
            textSize = 11.5f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(titleTv)
        topBar.addView(statusPillTv)

        for (m in GlyphstreamShellMode.values()) {
            val btn = Button(activity).apply {
                text = m.label
                typeface = monoTf
                textSize = 9.5f
                isAllCaps = true
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((9 * d).roundToInt(), (5 * d).roundToInt(), (9 * d).roundToInt(), (5 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins((3 * d).roundToInt(), 0, (3 * d).roundToInt(), 0) }
                setOnClickListener {
                    shellMode = m
                    refreshConsoleDisplay()
                }
            }
            modeButtons.add(Pair(m, btn))
            topBar.addView(btn)
        }

        val obsBtn = Button(activity).apply {
            text = "◈ Observatory"
            typeface = monoTf
            textSize = 9.5f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((9 * d).roundToInt(), (5 * d).roundToInt(), (9 * d).roundToInt(), (5 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                fillColor = SenviaUiChrome.BG_DEEP,
                strokeColor = 0xFF818CF8.toInt(),
                radiusPx = 10f * d,
                strokeWidthPx = 1,
            )
            setTextColor(0xFFC7D2FE.toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins((4 * d).roundToInt(), 0, 0, 0) }
            setOnClickListener {
                if (onSwitchToObservatoryEmbedded != null) {
                    onSwitchToObservatoryEmbedded.invoke()
                } else {
                    closeIfOpen(activity)
                    GlyphstreamLatentObservatoryOverlay.open(activity)
                }
            }
        }
        topBar.addView(obsBtn)

        val closeBtn = Button(activity).apply {
            text = "×"
            typeface = monoTf
            textSize = 12f
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((10 * d).roundToInt(), (4 * d).roundToInt(), (10 * d).roundToInt(), (4 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                fillColor = SenviaUiChrome.BG_DEEP,
                strokeColor = SenviaUiChrome.ACCENT_GOLD,
                radiusPx = 10f * d,
                strokeWidthPx = 1,
            )
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins((4 * d).roundToInt(), 0, 0, 0) }
            setOnClickListener { closeIfOpen(activity) }
        }
        if (!isEmbedded) topBar.addView(closeBtn)
        mainCol.addView(topBar)

        // Quick Instrument Command Strip
        val quickScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (6 * d).roundToInt(), 0, (6 * d).roundToInt())
        }
        val quickRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        fun quickCmdChip(label: String, action: () -> Unit): Button = Button(activity).apply {
            text = label
            typeface = monoTf
            textSize = 9.5f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((10 * d).roundToInt(), (5 * d).roundToInt(), (10 * d).roundToInt(), (5 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                fillColor = SenviaUiChrome.BG_DEEP,
                strokeColor = SenviaUiChrome.BORDER_TEAL,
                radiusPx = 10f * d,
                strokeWidthPx = 1,
            )
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0) }
            setOnClickListener { action() }
        }

        quickRow.addView(quickCmdChip("Dashboard") { executeTraceCommand("trace") })
        quickRow.addView(quickCmdChip("trace ai") { executeTraceCommand("trace ai") })
        quickRow.addView(quickCmdChip("trace live") { executeTraceCommand("trace live") })
        quickRow.addView(quickCmdChip("trace frame -v") { executeTraceCommand("trace frame -v") })
        quickRow.addView(quickCmdChip("trace integrity -v") { executeTraceCommand("trace integrity -v") })
        quickRow.addView(quickCmdChip("trace feature F7730 -v") { executeTraceCommand("trace feature F7730 -v") })
        quickRow.addView(quickCmdChip("graph --labels") { executeTraceCommand("trace graph --labels") })
        quickRow.addView(quickCmdChip("graph --both") { executeTraceCommand("trace graph --both") })
        quickRow.addView(quickCmdChip("Pause / Resume") {
            executeTraceCommand(if (GlyphstreamBus.livePaused) "trace resume" else "trace pause")
        })
        quickRow.addView(quickCmdChip("+ Pulse Grove") {
            val cb = GlyphstreamBus.onRequestCalibrationStep
            if (cb != null) {
                cb.invoke()
            } else {
                GlyphstreamBus.ensureSeededOrSampled()
            }
            refreshConsoleDisplay()
        })
        quickRow.addView(quickCmdChip("export GS/1") {
            executeTraceCommand("trace export")
            Toast.makeText(activity, "Exported canonical GS/1 frame", Toast.LENGTH_SHORT).show()
        })
        quickRow.addView(quickCmdChip("trace help") { executeTraceCommand("trace help") })
        quickScroll.addView(quickRow)
        mainCol.addView(quickScroll)

        // Serial Terminal Output Viewport
        val consoleScroll = ScrollView(activity).apply {
            isFillViewport = true
            background = SenviaUiChrome.roundedPanel(
                fillColor = Color.parseColor("#FF04080C"),
                strokeColor = SenviaUiChrome.BORDER_TEAL,
                radiusPx = 12f * d,
                strokeWidthPx = 1,
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        val hConsoleScroll = HorizontalScrollView(activity).apply {
            isFillViewport = true
        }
        hConsoleScroll.addView(consoleTextView)
        consoleScroll.addView(hConsoleScroll)
        mainCol.addView(consoleScroll)

        // Persistent Bottom Prompt Line: `senvia:trace> _`
        val promptBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SenviaUiChrome.roundedPanel(
                fillColor = Color.parseColor("#FF071118"),
                strokeColor = SenviaUiChrome.PRIMARY_CYAN,
                radiusPx = 12f * d,
                strokeWidthPx = 1,
            )
            setPadding((10 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt(), (4 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, (6 * d).roundToInt(), 0, 0) }
        }

        val promptPrefix = TextView(activity).apply {
            text = "senvia:trace> "
            typeface = monoTf
            textSize = 11.5f
            setTextColor(GlyphstreamTraceColorizer.COLOR_GREEN)
        }
        val promptInput = EditText(activity).apply {
            hint = "trace frame | trace feature F7730 -v | why WATER"
            typeface = monoTf
            textSize = 11.5f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEND
            setBackgroundColor(Color.TRANSPARENT)
            setTextColor(GlyphstreamTraceColorizer.COLOR_WHITE)
            setHintTextColor(Color.parseColor("#6694A3B8"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnEditorActionListener { tv, actionId, event ->
                val enterKey = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE || enterKey) {
                    val cmd = tv.text?.toString().orEmpty()
                    if (cmd.isNotBlank()) {
                        executeTraceCommand(cmd)
                        tv.text = ""
                    }
                    true
                } else {
                    false
                }
            }
        }
        val runBtn = Button(activity).apply {
            text = "RUN"
            typeface = monoTf
            textSize = 10f
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((12 * d).roundToInt(), (6 * d).roundToInt(), (12 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                fillColor = SenviaUiChrome.CARD_TOP,
                strokeColor = SenviaUiChrome.PRIMARY_CYAN,
                radiusPx = 9f * d,
                strokeWidthPx = 1,
            )
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setOnClickListener {
                val cmd = promptInput.text?.toString().orEmpty()
                if (cmd.isNotBlank()) {
                    executeTraceCommand(cmd)
                    promptInput.setText("")
                } else {
                    refreshConsoleDisplay()
                }
            }
        }

        promptBar.addView(promptPrefix)
        promptBar.addView(promptInput)
        promptBar.addView(runBtn)
        mainCol.addView(promptBar)

        overlayRoot.addView(mainCol)
        SenviaPreferences.applyGlobalTypography(overlayRoot, activity, forceTraversal = true)
        content.addView(overlayRoot)
        if (!isEmbedded) overlayRoot.requestFocus()
        refreshConsoleDisplay()
    }
}
