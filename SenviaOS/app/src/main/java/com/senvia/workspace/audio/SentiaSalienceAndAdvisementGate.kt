package com.senvia.workspace.audio

import java.util.Locale
import kotlin.math.min

/**
 * Pure-Kotlin "What Is Worth Saying — When to Offer Advice or Help" Salience & Advisement Gate.
 *
 * Enforces five stewardship rules before any proactive TTS utterance or Braille alert fires:
 *   1. SAFETY_CRITICAL & USER_INVITED always speak + refresh Braille immediately.
 *   2. AMBIENT_TRIVIA is always suppressed.
 *   3. Epistemic Grounding Gate: proactive advice with confidence < 0.72f or unverified heuristic provenance abstains.
 *   4. Interruption Cost Gate: weighs occupation state + active typing/chording (`userIdleSec < 2.5f`).
 *   5. Cooldown & Respectful Backoff: exponential per-topic cooldown; 3 dismissals mute topic for the session.
 *
 * Zero `android.*` and zero `org.json.*` imports so host JVM unit tests verify every rule directly.
 */
object SentiaSalienceAndAdvisementGate {
    enum class AdvisementPosture(val id: String, val label: String, val interruptionWeight: Float) {
        SILENT_ON_DEMAND("silent", "Silent / On-Demand Only", 1.40f),
        MINIMAL_STEWARD("minimal", "Minimal Steward (Default)", 0.85f),
        BLIND_EYES_FREE_NAVIGATOR("blind_nav", "Blind / Eyes-Free Navigator", 0.55f),
        SOCRATIC_MENTOR("socratic", "Socratic Learning Mentor", 0.65f),
        ;

        companion object {
            fun fromId(raw: String?): AdvisementPosture {
                val k = raw?.trim()?.lowercase(Locale.US).orEmpty()
                return values().firstOrNull { it.id == k || it.name.lowercase(Locale.US) == k } ?: MINIMAL_STEWARD
            }
        }
    }

    enum class UtteranceTier {
        SAFETY_CRITICAL,
        USER_INVITED,
        NAVIGATION_ORIENTATION,
        PROACTIVE_ADVICE_OFFER,
        AMBIENT_TRIVIA,
    }

    enum class AdvisementVerdict {
        SPEAK_AND_BRAILLE_NOW,
        BRAILLE_SILENT_CELLS_ONLY,
        SUPPRESS_LOW_CERTAINTY,
        SUPPRESS_HIGH_INTERRUPTION_COST,
        SUPPRESS_COOLDOWN_OR_BACKOFF,
        SUPPRESS_POSTURE_SILENT,
        SUPPRESS_LOW_VALUE,
    }

    data class UtteranceCandidate(
        val topicKey: String,
        val tier: UtteranceTier,
        val spokenText: String,
        val brailleSummaryText: String = spokenText,
        val utility01: Float,
        val confidence01: Float,
        val urgency01: Float,
        val provenance: String = "SYSTEM_TELEMETRY",
    )

    data class UserReceptivityContext(
        val posture: AdvisementPosture,
        val occupationTag: String,
        val deferPrompts: Boolean,
        val quietChimes: Boolean,
        val userIdleSec: Float,
        val repeatFrictionCount: Int = 0,
        val brailleDisplayActive: Boolean = false,
        val nowMs: Long = System.currentTimeMillis(),
    )

    data class AdvisementDecision(
        val verdict: AdvisementVerdict,
        val netScore: Float,
        val interruptionCost: Float,
        val spokenPayload: String,
        val braillePayload40: String,
        val rationale: String,
    )

    private data class TopicHistory(var lastEmittedMs: Long = 0L, var dismissalCount: Int = 0)

    private const val BASE_COOLDOWN_MS = 90_000L
    private const val MAX_DISMISSALS_BEFORE_MUTE = 3
    private val historyLock = Any()
    private val topicHistory = HashMap<String, TopicHistory>()

    fun compactTo40Cells(text: String): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= 40) return clean
        val slice = clean.substring(0, 39)
        val lastSpace = slice.lastIndexOf(' ')
        return (if (lastSpace >= 20) slice.substring(0, lastSpace) else slice).trimEnd() + "."
    }

    fun occupationInterruptionCost(occupationTag: String): Float = when (occupationTag.uppercase(Locale.US)) {
        "SLEEP", "SLEEPING" -> 0.98f
        "TALK", "IN_CONVERSATION" -> 0.88f
        "FOCUS", "DEEP_FOCUS" -> 0.85f
        "VIDEO", "WATCHING_VIDEO" -> 0.78f
        "DRIVE", "DRIVING" -> 0.72f
        "MUSIC", "LISTENING_MUSIC" -> 0.65f
        "OPEN", "AVAILABLE", "BREAK", "RECHARGING_BREAK" -> 0.18f
        else -> 0.40f
    }

    fun evaluateWorthSaying(
        candidate: UtteranceCandidate,
        ctx: UserReceptivityContext,
        recordIfEmitted: Boolean = true,
    ): AdvisementDecision {
        val braille40 = compactTo40Cells(candidate.brailleSummaryText)

        // Law 1: Safety-critical and explicit user requests always emit
        if (candidate.tier == UtteranceTier.SAFETY_CRITICAL || candidate.tier == UtteranceTier.USER_INVITED) {
            if (recordIfEmitted) recordEmitted(candidate.topicKey, ctx.nowMs)
            return AdvisementDecision(
                verdict = AdvisementVerdict.SPEAK_AND_BRAILLE_NOW,
                netScore = 1.0f,
                interruptionCost = 0f,
                spokenPayload = candidate.spokenText,
                braillePayload40 = braille40,
                rationale = "${candidate.tier.name}: immediate override",
            )
        }

        // Law 2: Ambient trivia is never worth interrupting for
        if (candidate.tier == UtteranceTier.AMBIENT_TRIVIA) {
            return AdvisementDecision(
                verdict = AdvisementVerdict.SUPPRESS_LOW_VALUE,
                netScore = -1.0f,
                interruptionCost = 0f,
                spokenPayload = "",
                braillePayload40 = "",
                rationale = "AMBIENT_TRIVIA suppressed (low value)",
            )
        }

        // Silent posture suppresses proactive chatter (allows silent Braille nav only when active)
        if (ctx.posture == AdvisementPosture.SILENT_ON_DEMAND) {
            val v = if (ctx.brailleDisplayActive && candidate.tier == UtteranceTier.NAVIGATION_ORIENTATION) {
                AdvisementVerdict.BRAILLE_SILENT_CELLS_ONLY
            } else AdvisementVerdict.SUPPRESS_POSTURE_SILENT
            return AdvisementDecision(
                verdict = v,
                netScore = 0f,
                interruptionCost = 1.0f,
                spokenPayload = "",
                braillePayload40 = if (v == AdvisementVerdict.BRAILLE_SILENT_CELLS_ONLY) braille40 else "",
                rationale = "Posture SILENT_ON_DEMAND",
            )
        }

        // Law 3: Epistemic Grounding Gate
        if (candidate.tier == UtteranceTier.PROACTIVE_ADVICE_OFFER &&
            (candidate.confidence01 < 0.72f || candidate.provenance.equals("HEURISTIC_UNVERIFIED", ignoreCase = true))
        ) {
            return AdvisementDecision(
                verdict = AdvisementVerdict.SUPPRESS_LOW_CERTAINTY,
                netScore = 0f,
                interruptionCost = 0f,
                spokenPayload = "",
                braillePayload40 = "",
                rationale = String.format(Locale.US, "Low certainty (conf=%.2f, prov=%s)", candidate.confidence01, candidate.provenance),
            )
        }

        // Law 5: Cooldown & Exponential Dismissal Backoff
        val hist = synchronized(historyLock) { topicHistory[candidate.topicKey]?.copy() }
        if (hist != null) {
            if (hist.dismissalCount >= MAX_DISMISSALS_BEFORE_MUTE) {
                return AdvisementDecision(
                    verdict = AdvisementVerdict.SUPPRESS_COOLDOWN_OR_BACKOFF,
                    netScore = 0f,
                    interruptionCost = 0f,
                    spokenPayload = "",
                    braillePayload40 = "",
                    rationale = "Muted after ${hist.dismissalCount} dismissals",
                )
            }
            val cooldownMs = BASE_COOLDOWN_MS * (1L shl min(hist.dismissalCount, 4))
            val elapsed = ctx.nowMs - hist.lastEmittedMs
            if (hist.lastEmittedMs > 0L && elapsed in 0L until cooldownMs) {
                return AdvisementDecision(
                    verdict = AdvisementVerdict.SUPPRESS_COOLDOWN_OR_BACKOFF,
                    netScore = 0f,
                    interruptionCost = 0f,
                    spokenPayload = "",
                    braillePayload40 = "",
                    rationale = "Cooldown ${(cooldownMs - elapsed) / 1000L}s left",
                )
            }
        }

        // Law 4: Interruption Cost vs Net Utility
        val baseOccCost = occupationInterruptionCost(ctx.occupationTag)
        val activeInputPenalty = if (ctx.userIdleSec < 2.5f) 0.35f else 0f
        val interruptionCost = (baseOccCost + activeInputPenalty).coerceIn(0f, 1.35f)
        val frictionBoost = (ctx.repeatFrictionCount.coerceIn(0, 4) / 4f)
        val valueScore = (0.45f * candidate.utility01.coerceIn(0f, 1f) +
            0.35f * candidate.urgency01.coerceIn(0f, 1f) +
            0.20f * frictionBoost) * candidate.confidence01.coerceIn(0f, 1f)
        val net = valueScore - interruptionCost * ctx.posture.interruptionWeight

        // Navigation orientation for blind eyes-free navigator gets gentle priority during non-sleep states
        val navBoostOk = ctx.posture == AdvisementPosture.BLIND_EYES_FREE_NAVIGATOR &&
            candidate.tier == UtteranceTier.NAVIGATION_ORIENTATION &&
            !ctx.quietChimes && ctx.userIdleSec >= 1.5f

        val verdict = when {
            (net >= 0.28f || navBoostOk) && !ctx.quietChimes && !ctx.deferPrompts -> AdvisementVerdict.SPEAK_AND_BRAILLE_NOW
            ctx.brailleDisplayActive && net >= 0.14f -> AdvisementVerdict.BRAILLE_SILENT_CELLS_ONLY
            else -> AdvisementVerdict.SUPPRESS_HIGH_INTERRUPTION_COST
        }
        if (recordIfEmitted && (verdict == AdvisementVerdict.SPEAK_AND_BRAILLE_NOW || verdict == AdvisementVerdict.BRAILLE_SILENT_CELLS_ONLY)) {
            recordEmitted(candidate.topicKey, ctx.nowMs)
        }
        return AdvisementDecision(
            verdict = verdict,
            netScore = net,
            interruptionCost = interruptionCost,
            spokenPayload = if (verdict == AdvisementVerdict.SPEAK_AND_BRAILLE_NOW) candidate.spokenText else "",
            braillePayload40 = if (verdict != AdvisementVerdict.SUPPRESS_HIGH_INTERRUPTION_COST) braille40 else "",
            rationale = String.format(Locale.US, "net=%.2f (val=%.2f cost=%.2f×%.2f)", net, valueScore, interruptionCost, ctx.posture.interruptionWeight),
        )
    }

    private fun recordEmitted(topicKey: String, nowMs: Long) {
        synchronized(historyLock) {
            val h = topicHistory.getOrPut(topicKey) { TopicHistory() }
            h.lastEmittedMs = nowMs
        }
    }

    fun recordUserDismissed(topicKey: String, nowMs: Long = System.currentTimeMillis()) {
        synchronized(historyLock) {
            val h = topicHistory.getOrPut(topicKey) { TopicHistory() }
            h.dismissalCount++
            h.lastEmittedMs = nowMs
        }
    }

    fun recordUserAccepted(topicKey: String) {
        synchronized(historyLock) {
            topicHistory[topicKey]?.let { it.dismissalCount = 0 }
        }
    }

    fun dismissalCountFor(topicKey: String): Int =
        synchronized(historyLock) { topicHistory[topicKey]?.dismissalCount ?: 0 }

    fun resetHistoryForTests() {
        synchronized(historyLock) { topicHistory.clear() }
    }

    fun buildPromptDirectiveLine(posture: AdvisementPosture): String =
        "- Advisement Gate: Posture=${posture.label} — speak proactively only when high-confidence, useful, and non-interruptive; keep Braille summaries <=40 cells; suppress ambient trivia."
}
