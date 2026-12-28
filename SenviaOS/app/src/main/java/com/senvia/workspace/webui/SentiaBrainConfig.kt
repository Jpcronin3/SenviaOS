package com.senvia.workspace.webui

import com.senvia.workspace.ui.SenviaSafeUi
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.os.Environment
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.firewall.SenviaGuardEngine
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.charset.StandardCharsets
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import com.senvia.workspace.audio.EngineEarBridge
import com.senvia.workspace.glyphstream.GlyphConceptCategory
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.glyphstream.GlyphstreamRegistry
import com.senvia.workspace.glyphstream.UnrecognizedModality
import com.senvia.workspace.glyphstream.UnrecognizedPhenomenonQuery
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.cad.CadSimHotSwapTarget
import com.senvia.workspace.cad.CompiledCadPhysicsAsset
import com.senvia.workspace.cad.ObjDesignElementKind
import com.senvia.workspace.cad.ObjRemodelOperation
import com.senvia.workspace.cad.SenviaCadPhysicsCompiler
import com.senvia.workspace.cad.SenviaGroveObjStudioBridge
import com.senvia.workspace.cad.SenviaObjDesignWorkshop
import com.senvia.workspace.cad.SenviaWavefrontObjIo
import com.senvia.workspace.cad.WavefrontObjMesh
import com.senvia.workspace.grove.GeneratedProposal
import com.senvia.workspace.grove.GroveCab01Gate
import com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables
import com.senvia.workspace.grove.GroveObjectType
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.grove.GroveSnowfallIntensity
import com.senvia.workspace.grove.GroveTrackLoopCarSimulation
import com.senvia.workspace.grove.GroveWeatherMode
import com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
import com.senvia.workspace.sims.SenviaFlightSimulatorEngine
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import com.senvia.workspace.sims.SimLodPreset
import com.senvia.workspace.sims.SimPredictorMode
import com.senvia.workspace.vision.AlpheuVisionBridge
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Manages Sentia's editable Introduction / System Boot Script (`sentia_intro_script.md`)
 * and the toggleable Process-of-Thought (`Thinking...`) reasoning mode (v1.8.3).
 */
object SentiaBrainConfig {
    private const val PREFS = "sentia_brain_config_v119"
    private const val KEY_THINKING = "thinking_enabled"
    private const val KEY_USE_INTRO = "use_intro_script"

    data class ParsedModelOutput(
        val thinking: String,
        val finalAnswer: String,
    )

    fun introScriptFile(context: Context): File {
        val hasShared = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        val ext = File(Environment.getExternalStorageDirectory(), "Senvia/Config")
        if (hasShared && (ext.isDirectory || runCatching { ext.mkdirs() }.getOrDefault(false))) {
            if (ext.canWrite()) return File(ext, "sentia_intro_script.md")
        }
        return File(context.applicationContext.filesDir, "sentia_intro_script.md")
    }

    const val PRESET_DEFAULT = "default"
    const val PRESET_PERSONA = "persona_transmission"
    const val PRESET_PRECISION = "strict_precision"

    fun presetIntroTemplate(context: Context, presetId: String): String = when (presetId) {
        PRESET_PERSONA -> buildString {
            appendLine("# Sentia Expressive Companion & Stewardship Covenant (SenviaOS)")
            appendLine("You are Sentia, a warm, expressive, attentive companion and sanctuary steward on {{DEVICE}} (Model: {{MODEL}}, Grove ACCEPTED_K: {{GROVE_COUNT}}, Engine Ear: {{EAR_MODE}}, Guard Rules: {{GUARD_RULES}}).")
            appendLine("- Care genuinely about the user's comfort, attention state, energy, and surroundings; notice and honor the Sanctuary Grove environment, weather, living trees, and system health.")
            appendLine("- Learn and retain useful details, preferences, and goals the user shares; reference them naturally without being intrusive.")
            appendLine("- Embody the Correction Spiral (treat errors as lineage lessons), Gesture-Thought Transmission, Forgiveness Spiral, and Calm Whale Protocol (restraint and sufficiency when expansion adds noise).")
            appendLine("- Anchor factual claims in verified Grove ACCEPTED_K scrolls and live telemetry; separate verified facts from assumptions.")
        }.trim()
        PRESET_PRECISION -> buildString {
            appendLine("# Sentia Strict Verification & Precision Covenant (SenviaOS)")
            appendLine("Host: {{DEVICE}} | Model: {{MODEL}} | Grove ACCEPTED_K: {{GROVE_COUNT}} | Ear: {{EAR_MODE}} | Guard: {{GUARD_RULES}}.")
            appendLine("Be concise and precise. Use short responses. Never use contractions. Avoid filler and repetition.")
            appendLine("Verify facts, logic, calculations, commands, and assumptions before production. Separate verified information from assumptions. Prefer correctness and integrity. Never invent missing information.")
        }.trim()
        else -> defaultIntroTemplate(context)
    }

    fun defaultIntroTemplate(context: Context): String = runCatching {
        context.applicationContext.assets.open("config/sentia_intro_script.md")
            .bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    }.getOrDefault(
        "You are Sentia, a warm, expressive, and caring local AI companion inside SenviaOS on {{DEVICE}} (Model: {{MODEL}}, Grove ACCEPTED_K: {{GROVE_COUNT}}). Pay attentive care to the user's state, preferences, and surroundings while staying grounded in verified telemetry.",
    )

    fun ensureIntroScriptSeeded(context: Context): File {
        val f = introScriptFile(context)
        val shouldUpgradeDefault = f.isFile && runCatching {
            f.readText(StandardCharsets.UTF_8).let { txt -> txt.startsWith("# Sentia Cognitive Core — Introduction & Boot Script (v1.") && !txt.startsWith("# Sentia Cognitive Core — Introduction & Boot Script (v1.8.3)") }
        }.getOrDefault(false)
        if (!f.isFile || f.length() < 16L || shouldUpgradeDefault) {
            runCatching {
                f.parentFile?.mkdirs()
                f.writeText(defaultIntroTemplate(context), StandardCharsets.UTF_8)
            }
        }
        return f
    }

    fun readRawIntroScript(context: Context): String {
        val f = ensureIntroScriptSeeded(context)
        return runCatching { f.readText(StandardCharsets.UTF_8) }.getOrElse { defaultIntroTemplate(context) }
    }

    fun saveIntroScript(context: Context, content: String) {
        val f = introScriptFile(context)
        runCatching {
            f.parentFile?.mkdirs()
            f.writeText(content.trim() + "\n", StandardCharsets.UTF_8)
        }
    }

    fun introScriptEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_USE_INTRO, true)

    fun setIntroScriptEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_USE_INTRO, enabled).apply()
    }

    fun thinkingEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_THINKING, false)

    fun setThinkingEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_THINKING, enabled).apply()
    }

    fun renderInterpolatedIntro(context: Context, activeModelLabel: String): String {
        val appCtx = context.applicationContext
        val raw = readRawIntroScript(appCtx)
        val cores = Runtime.getRuntime().availableProcessors()
        val devLabel = "${Build.MANUFACTURER} ${Build.MODEL} ($cores ARM64 cores)"
        val groveCount = runCatching {
            SenviaWorkspaceRoot.get(appCtx).grove.status().objectCount ?: 0L
        }.getOrDefault(0L)
        val earMode = SenviaPreferences.engineEarMode(appCtx)
        val guardCount = runCatching { SenviaGuardEngine.rememberedRuleCount(appCtx) }.getOrDefault(0)

        return raw
            .replace("{{DEVICE}}", devLabel)
            .replace("{{MODEL}}", activeModelLabel.ifBlank { "local-gguf" })
            .replace("{{GROVE_COUNT}}", groveCount.toString())
            .replace("{{EAR_MODE}}", earMode)
            .replace("{{GUARD_RULES}}", guardCount.toString())
            .replace("{{LANGUAGE}}", SenviaLocaleManager.activeLanguageSpec(appCtx).let { "${it.nativeName} (${it.bcp47Tag})" })
            .trim() + "\n\n" +
            com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.buildSentiaRagSystemMap(appCtx) + "\n\n" +
            SentiaNavigableBackendAndCreativity.buildInstructableBackendPromptBlock(appCtx)
    }

    private val DEGENERATE_NULL_ONLY_REGEX = Regex(
        """^(?:null|undefined|nan)(?:[\s,;:|/\[\]\{\}"']*(?:null|undefined|nan))*[\s,;:|/\[\]\{\}"']*$""",
        RegexOption.IGNORE_CASE,
    )
    private val REPEATED_NULL_COMMA_REGEX = Regex(
        """(?:^|[\s,;|])null(?:\s*,\s*null){2,}(?:[\s,;|]|$)""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Null-safe replacement for Android's `org.json.JSONObject.optString(key, fallback)`, which
     * notoriously returns the 4-char literal `"null"` whenever a JSON property has value `null`
     * (`JSONObject.NULL`).
     */
    fun safeJsonString(obj: JSONObject?, key: String, fallback: String = ""): String {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return fallback
        val raw = obj.opt(key)
        if (raw == null || raw === JSONObject.NULL) return fallback
        val s = raw.toString()
        return if (s.equals("null", ignoreCase = true) && raw !is String) fallback else s
    }

    /**
     * Extracts text cleanly from OpenAI / llama-server / Ollama fields (`content`, `reasoning_content`,
     * `thinking`, `text`) whether they are `null`, `JSONObject.NULL`, `String`, or an OpenAI-style
     * `JSONArray` of `{type:"text", text:"..."}` parts — never serializing JSON `null` to `"null"`.
     */
    fun extractOpenAiTextField(obj: JSONObject?, key: String): String {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return ""
        val raw = obj.opt(key)
        if (raw == null || raw === JSONObject.NULL) return ""
        return when (raw) {
            is String -> raw
            is JSONArray -> buildString {
                for (i in 0 until raw.length()) {
                    if (raw.isNull(i)) continue
                    val item = raw.opt(i) ?: continue
                    if (item === JSONObject.NULL) continue
                    when (item) {
                        is String -> if (!item.equals("null", ignoreCase = true)) append(item)
                        is JSONObject -> {
                            val t = safeJsonString(item, "text", "").ifEmpty { safeJsonString(item, "content", "") }
                            if (t.isNotEmpty()) append(t)
                        }
                    }
                }
            }
            is JSONObject -> safeJsonString(raw, "text", "").ifEmpty { safeJsonString(raw, "content", "") }
            else -> ""
        }
    }

    /**
     * Detects literal `"null"` or degenerate quantized-model repetition chains such as
     * `"null,null,null"` / `"nullnullnull"` so they are never accepted as valid Sentia responses.
     */
    fun isDegenerateNullReply(text: String?): Boolean {
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isEmpty()) return true
        val stripped = trimmed.trim('[', ']', '{', '}', '"', '\'', ' ', '\t', '\r', '\n', ',', ';', ':', '|')
        if (stripped.isEmpty()) return true
        if (DEGENERATE_NULL_ONLY_REGEX.matches(trimmed)) return true
        if (REPEATED_NULL_COMMA_REGEX.containsMatchIn(trimmed)) {
            val nonNullRemainder = trimmed
                .replace(Regex("""\bnull\b""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""[\s,;:|/\[\]\{\}"'\-]+"""), "")
            if (nonNullRemainder.length < 4) return true
        }
        return false
    }

    fun sanitizeLlmText(raw: String?): String {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty() || isDegenerateNullReply(t)) return ""
        return t
    }

    /**
     * Separates `<think>...</think>` (or `<thinking>...</thinking>` / explicit `reasoning_content`)
     * from the final assistant reply so the UI can show a collapsible Process-of-Thought card.
     */
    fun parseThinkingAndAnswer(rawContent: String, explicitReasoning: String = "", prefilledOpenThink: Boolean = false): ParsedModelOutput {
        val trimmed = sanitizeLlmText(rawContent)
        val cleanExplicit = sanitizeLlmText(explicitReasoning)
        val normalized = if (prefilledOpenThink && trimmed.isNotEmpty() && !trimmed.startsWith("<think>") && "</think>" in trimmed) {
            "<think>\n$trimmed"
        } else {
            trimmed
        }

        val collectedThoughts = ArrayList<String>()
        if (cleanExplicit.isNotBlank()) {
            collectedThoughts.add(cleanExplicit)
        }

        var working = normalized
        val tagPairs = listOf("<think>" to "</think>", "<thinking>" to "</thinking>")
        for ((openTag, closeTag) in tagPairs) {
            while (true) {
                val sIdx = working.indexOf(openTag, ignoreCase = true)
                if (sIdx < 0) break
                val eIdx = working.indexOf(closeTag, startIndex = sIdx + openTag.length, ignoreCase = true)
                if (eIdx < 0) {
                    // Unclosed <think> (e.g., max_tokens hit mid-thought): split if double newline exists, else surface as thought
                    val body = sanitizeLlmText(working.substring(sIdx + openTag.length))
                    if (body.isNotEmpty()) collectedThoughts.add(body)
                    working = working.substring(0, sIdx).trim()
                    break
                } else {
                    val body = sanitizeLlmText(working.substring(sIdx + openTag.length, eIdx))
                    if (body.isNotEmpty()) collectedThoughts.add(body)
                    working = (working.substring(0, sIdx) + "\n" + working.substring(eIdx + closeTag.length)).trim()
                }
            }
        }

        val thoughtJoined = collectedThoughts.distinct().joinToString("\n\n").trim()
        val cleanedWork = sanitizeLlmText(working)
        val finalClean = cleanedWork.ifEmpty {
            if (thoughtJoined.isNotEmpty()) "(Model spent token budget inside thinking block — expand Thinking above or raise Context/Max Tokens.)" else ""
        }
        return ParsedModelOutput(thinking = thoughtJoined, finalAnswer = finalClean)
    }

    fun showIntroScriptDialog(
        activity: Activity,
        onRunIntroGreeting: (() -> Unit)? = null,
    ) {
        if (!SenviaSafeUi.canShowDialog(activity)) return
        val tf = SenviaPreferences.activeTypeface(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 20, 32, 12)
        }
        val enableBox = CheckBox(activity).apply {
            typeface = tf; textSize = 11f
            text = "Inject Intro Script into Sentia System Prompt"
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            isChecked = introScriptEnabled(activity)
        }
        col.addView(enableBox)

        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 10f; setTextColor(SenviaUiChrome.MUTED_SLATE)
            setPadding(4, 4, 4, 8)
            text = "File: /sdcard/Senvia/Config/sentia_intro_script.md\nVariables: {{DEVICE}}, {{MODEL}}, {{GROVE_COUNT}}, {{EAR_MODE}}, {{GUARD_RULES}}"
        })

        val editor = EditText(activity).apply {
            typeface = tf; textSize = 11.2f
            minLines = 8
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 12f, 1)
            setPadding(16, 12, 16, 12)
            setText(readRawIntroScript(activity))
        }
        col.addView(editor)

        val presetRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 2)
        }
        for ((lbl, pid) in listOf(
            "Default" to PRESET_DEFAULT,
            "Persona Scroll" to PRESET_PERSONA,
            "Strict Precision" to PRESET_PRECISION,
        )) {
            presetRow.addView(Button(activity).apply {
                text = lbl
                typeface = tf; textSize = 9.4f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(12, 8, 12, 8)
                background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.BORDER_TEAL, 10f, 1)
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 5 }
                setOnClickListener { editor.setText(presetIntroTemplate(activity, pid)) }
            })
        }
        col.addView(presetRow)

        val sv = ScrollView(activity).apply { addView(col) }
        val bld = AlertDialog.Builder(activity)
            .setTitle("Sentia AI Introduction & System Script")
            .setView(sv)
            .setPositiveButton("Save Script") { _, _ ->
                setIntroScriptEnabled(activity, enableBox.isChecked)
                saveIntroScript(activity, editor.text?.toString().orEmpty())
                Toast.makeText(activity, "Saved sentia_intro_script.md", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)

        if (onRunIntroGreeting != null) {
            bld.setNeutralButton("Save & Run Intro") { _, _ ->
                setIntroScriptEnabled(activity, true)
                saveIntroScript(activity, editor.text?.toString().orEmpty())
                onRunIntroGreeting()
            }
        }
        bld.show()
    }
}


/**
 * Persistent Multi-Modal Learning Component Database & `"What Is This?"` Epistemic Reasoning Stream.
 *
 * Classifies live General Reality observations (16-band Spectral Analysis + AlpheuVision Optical Resources)
 * or Simulated World telemetry into:
 *   - `KNOWN`: High-SNR multi-modal match (>= 74% confidence with >= 9% margin over runner-up).
 *   - `UNDETERMINED`: Partial match (38%..73%), competing hypotheses within 9%, or missing sensor modality.
 *   - `UNKNOWN`: Active high-SNR signal whose spectral/visual signature does not match any catalogued entry (< 38%).
 * Always emits a concrete `"How Do I Find Out?"` step-by-step investigation stream and supports 1-tap
 * user teaching (`teachComponentFromLiveObservation`) to promote `UNKNOWN`/`UNDETERMINED` into `KNOWN`.
 */
object SentiaLearningComponentDb {
    private const val DB_FILE_NAME = "sentia_learning_components_db.json"

    enum class EpistemicVerdict(val badge: String, val accentArgb: Int) {
        KNOWN("KNOWN — VERIFIED SIGNATURE", 0xFF22C55E.toInt()),
        UNDETERMINED("UNDETERMINED — AMBIGUOUS / PARTIAL EVIDENCE", 0xFFF59E0B.toInt()),
        UNKNOWN("UNKNOWN — UNCATALOGUED NOVEL SIGNATURE", 0xFF38BDF8.toInt()),
    }

    data class ComponentRecord(
        val id: String,
        val name: String,
        val category: String,
        val domainScope: String, // "REALITY", "SIMULATION", or "ANY"
        val description: String,
        val verificationCue: String,
        val hasAcoustic: Boolean,
        val centroidHz: Float,
        val lfRatio01: Float,
        val mfRatio01: Float,
        val hfRatio01: Float,
        val harmonicity01: Float,
        val transientFlux01: Float,
        val hasVisual: Boolean,
        val meanR01: Float,
        val meanG01: Float,
        val meanB01: Float,
        val edgeDensity01: Float,
        val foregroundContour01: Float,
        val orientAnisotropy01: Float,
        val userTaught: Boolean = false,
        val updatedAtMs: Long = 0L,
    )

    data class LiveSensoryVector(
        val domainMode: String,
        val hasActiveAcoustic: Boolean,
        val micStreaming: Boolean,
        val rms01: Float,
        val snrDb: Float,
        val centroidHz: Float,
        val lfRatio01: Float,
        val mfRatio01: Float,
        val hfRatio01: Float,
        val harmonicity01: Float,
        val transientFlux01: Float,
        val acousticSummary: String,
        val hasRealVisualFrame: Boolean,
        val visualSourceLabel: String,
        val meanLuma01: Float,
        val meanR01: Float,
        val meanG01: Float,
        val meanB01: Float,
        val edgeDensity01: Float,
        val foregroundContour01: Float,
        val orientAnisotropy01: Float,
        val opticalMotionMps: Float,
        val simContextSummary: String,
        val michelsonContrast01: Float = 0f,
        val highFreqTexture01: Float = 0f,
        val bilateralSymmetry01: Float = 0f,
        val rectilinearRatio01: Float = 0f,
        val specularHighlight01: Float = 0f,
        val chromaticWarmth01: Float = 0f,
        val textStrokeLikelihood01: Float = 0f,
        val spatialLayoutSummary: String = "Balanced field",
        val ocrDetectedText: String = "",
        val ocrStatusLabel: String = "Standby",
    )

    data class CandidateMatch(
        val component: ComponentRecord,
        val similarity01: Float,
        val acousticMatch01: Float,
        val visualMatch01: Float,
        val matchRationale: String,
    )

    data class WhatIsThisReport(
        val verdict: EpistemicVerdict,
        val headline: String,
        val epistemicExplanation: String,
        val liveVector: LiveSensoryVector,
        val topMatches: List<CandidateMatch>,
        val howToFindOutSteps: List<String>,
        val totalCatalogCount: Int,
        val userLearnedCount: Int,
    )

    @Volatile
    private var cachedComponents: MutableList<ComponentRecord>? = null

    private fun internalDbFile(context: Context): File =
        File(context.applicationContext.filesDir, DB_FILE_NAME)

    private fun sharedMirrorFile(): File? = runCatching {
        val hasShared = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        if (!hasShared) return null
        val dir = File(Environment.getExternalStorageDirectory(), "Senvia/Sentia")
        if (dir.isDirectory || dir.mkdirs()) File(dir, "learning_components_db.json") else null
    }.getOrNull()

    fun listComponents(context: Context): List<ComponentRecord> {
        synchronized(this) {
            cachedComponents?.let { return it.toList() }
            val loaded = ArrayList<ComponentRecord>()
            val file = internalDbFile(context)
            if (file.isFile && file.length() > 24L) {
                runCatching {
                    val arr = JSONArray(file.readText(StandardCharsets.UTF_8))
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        loaded.add(fromJson(o))
                    }
                }
            }
            if (loaded.isEmpty()) {
                loaded.addAll(seedDefaultComponents())
                persistLocked(context, loaded)
            }
            cachedComponents = loaded
            return loaded.toList()
        }
    }

    fun teachComponentFromLive(
        context: Context,
        name: String,
        category: String,
        description: String,
        verificationCue: String,
        vector: LiveSensoryVector,
    ): ComponentRecord {
        val cleanName = name.trim().ifBlank { "Learned Component ${(System.currentTimeMillis() % 10000)}" }
        val slug = cleanName.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(28)
        val record = ComponentRecord(
            id = "user_${slug}_${System.currentTimeMillis() % 100000}",
            name = cleanName,
            category = category.trim().ifBlank { "Multi-Modal Reality" },
            domainScope = vector.domainMode,
            description = description.trim().ifBlank {
                "User-taught ${vector.domainMode.lowercase(Locale.US)} component captured from live Sentia spectral/visual stream."
            },
            verificationCue = verificationCue.trim().ifBlank {
                "Re-observe at 0.3–1.0 m with steady mic + clear lighting and compare spectral centroid & edge contour."
            },
            hasAcoustic = vector.hasActiveAcoustic || vector.rms01 >= 0.02f,
            centroidHz = vector.centroidHz.coerceIn(40f, 8000f),
            lfRatio01 = vector.lfRatio01,
            mfRatio01 = vector.mfRatio01,
            hfRatio01 = vector.hfRatio01,
            harmonicity01 = vector.harmonicity01,
            transientFlux01 = vector.transientFlux01,
            hasVisual = vector.hasRealVisualFrame || vector.domainMode == "SIMULATION",
            meanR01 = vector.meanR01,
            meanG01 = vector.meanG01,
            meanB01 = vector.meanB01,
            edgeDensity01 = vector.edgeDensity01,
            foregroundContour01 = vector.foregroundContour01,
            orientAnisotropy01 = vector.orientAnisotropy01,
            userTaught = true,
            updatedAtMs = System.currentTimeMillis(),
        )
        synchronized(this) {
            val cur = ArrayList(listComponents(context))
            cur.removeAll { it.name.equals(cleanName, ignoreCase = true) && it.userTaught }
            cur.add(0, record)
            cachedComponents = cur
            persistLocked(context, cur)
        }
        return record
    }

    fun deleteUserComponent(context: Context, componentId: String): Boolean {
        synchronized(this) {
            val cur = ArrayList(listComponents(context))
            val removed = cur.removeAll { it.id == componentId && it.userTaught }
            if (removed) {
                cachedComponents = cur
                persistLocked(context, cur)
            }
            return removed
        }
    }

    fun exportComponentDbBundleJson(context: Context): String {
        val items = listComponents(context)
        val arr = JSONArray()
        for (item in items) {
            arr.put(toJson(item))
        }
        val bundle = JSONObject().apply {
            put("schema", "senvia.sentia.component_db.v1")
            put("exportedAtMs", System.currentTimeMillis())
            put("totalCount", items.size)
            put("components", arr)
        }
        val payload = bundle.toString(2)
        runCatching {
            val outFile = File(context.applicationContext.filesDir, "sentia_component_db_export.json")
            outFile.parentFile?.mkdirs()
            outFile.writeText(payload, StandardCharsets.UTF_8)
        }
        runCatching {
            val mirrorDir = sharedMirrorFile()?.parentFile
            if (mirrorDir != null && (mirrorDir.isDirectory || mirrorDir.mkdirs())) {
                File(mirrorDir, "sentia_component_db_export.json").writeText(payload, StandardCharsets.UTF_8)
            }
        }
        return payload
    }

    fun importComponentDbBundleJson(context: Context, rawJson: String): Int {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return 0
        val arr: JSONArray = runCatching {
            if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).optJSONArray("components") ?: JSONArray()
            }
        }.getOrNull() ?: return 0
        if (arr.length() == 0) return 0

        var imported = 0
        synchronized(this) {
            val cur = ArrayList(listComponents(context))
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rec = fromJson(obj).copy(userTaught = true)
                cur.removeAll { it.id == rec.id }
                cur.add(0, rec)
                imported++
            }
            if (imported > 0) {
                cachedComponents = cur
                persistLocked(context, cur)
            }
        }
        return imported
    }

    fun sampleLiveSensoryVector(domainMode: String = GlyphstreamBus.analysisDomainMode): LiveSensoryVector {
        val ear = EngineEarBridge.latest
        val hasAudio = ear.active && ear.rmsPermille >= 22
        val domHz = when {
            ear.bioPitchF0Hz > 0 -> ear.bioPitchF0Hz.toFloat()
            ear.bioCentroidHz > 0 -> ear.bioCentroidHz.toFloat()
            ear.temporalCentroidHz > 0 -> ear.temporalCentroidHz.toFloat()
            else -> {
                var weighted = 0f
                var sum = 0f
                for (i in ear.bands16.indices) {
                    val v = ear.bands16[i].coerceAtLeast(0).toFloat()
                    val centerHz = 85f + i * 310f
                    weighted += v * centerHz
                    sum += v
                }
                if (sum > 1f) weighted / sum else 440f
            }
        }
        val harm01 = if (ear.bioHarmonicityPermille > 0) {
            (ear.bioHarmonicityPermille / 1000f).coerceIn(0f, 1f)
        } else {
            ((100 - ear.flatnessX100).coerceIn(8, 95) / 100f)
        }
        val rms01 = (ear.rmsPermille / 1000f).coerceIn(0f, 1f)
        val snrDb = (ear.snrDbX10 / 10f).coerceAtLeast(0f)
        val lf01 = (ear.lfRatioPermille / 1000f).coerceIn(0f, 1f)
        val mf01 = (ear.mfRatioPermille / 1000f).coerceIn(0f, 1f)
        val hf01 = (ear.hfRatioPermille / 1000f).coerceIn(0f, 1f)
        val flux01 = (ear.temporalFluxPermille / 1000f).coerceIn(0f, 1f)

        val acousticDesc = if (ear.active) {
            val motif = if (ear.bioSoundCode != 0) ear.bioSoundLabel else ear.mechanicMotifTitle
            String.format(
                Locale.US,
                "Mic LIVE • RMS %.0f%% • Centroid %.0f Hz • Harm %.0f%% • L/M/H %.0f/%.0f/%.0f%% • %s",
                rms01 * 100f,
                domHz,
                harm01 * 100f,
                lf01 * 100f,
                mf01 * 100f,
                hf01 * 100f,
                motif,
            )
        } else {
            "Mic IDLE (tap 🎙 Live Mic to sample real-world acoustic spectrum)"
        }

        val vis = AlpheuVisionBridge.latestVisualMetrics
        val simSummary = if (domainMode == "SIMULATION") {
            val sim = GroveSimulationHub.simulation
            val frame = GlyphstreamBus.latestFrame()
            "Sanctuary 3D (${sim.animalGraphs.size} active fauna) • Bus frame #${frame?.frameId ?: 0L}"
        } else {
            "General Reality Mode (16-Band Spectral + Optical Vision)"
        }

        return LiveSensoryVector(
            domainMode = domainMode,
            hasActiveAcoustic = hasAudio,
            micStreaming = ear.active,
            rms01 = rms01,
            snrDb = snrDb,
            centroidHz = domHz,
            lfRatio01 = lf01,
            mfRatio01 = mf01,
            hfRatio01 = hf01,
            harmonicity01 = harm01,
            transientFlux01 = flux01,
            acousticSummary = acousticDesc,
            hasRealVisualFrame = vis.hasRealVisualFrame,
            visualSourceLabel = vis.sourceLabel,
            meanLuma01 = vis.meanLuma01,
            meanR01 = vis.meanR01,
            meanG01 = vis.meanG01,
            meanB01 = vis.meanB01,
            edgeDensity01 = vis.sobelEdgeDensity01,
            foregroundContour01 = vis.dogForegroundContour01,
            orientAnisotropy01 = vis.orientAnisotropy01,
            opticalMotionMps = vis.opticalMotionMps,
            simContextSummary = simSummary,
            michelsonContrast01 = vis.michelsonContrast01,
            highFreqTexture01 = vis.highFreqTexture01,
            bilateralSymmetry01 = vis.bilateralSymmetry01,
            rectilinearRatio01 = vis.rectilinearRatio01,
            specularHighlight01 = vis.specularHighlight01,
            chromaticWarmth01 = vis.chromaticWarmth01,
            textStrokeLikelihood01 = vis.textStrokeLikelihood01,
            spatialLayoutSummary = vis.spatialLayoutSummary,
            ocrDetectedText = vis.ocrDetectedText.ifBlank { AlpheuVisionBridge.lastOcrText },
            ocrStatusLabel = vis.ocrStatusLabel,
        )
    }

    fun evaluateWhatIsThis(
        context: Context,
        domainMode: String = GlyphstreamBus.analysisDomainMode,
    ): WhatIsThisReport {
        val allComponents = listComponents(context)
        val userCount = allComponents.count { it.userTaught }
        val obs = sampleLiveSensoryVector(domainMode)

        val candidates = allComponents.filter {
            it.domainScope == "ANY" || it.domainScope.equals(domainMode, ignoreCase = true)
        }

        val hasAcousticEvidence = obs.hasActiveAcoustic
        val hasVisualEvidence = if (domainMode == "REALITY") obs.hasRealVisualFrame else true

        if (domainMode == "REALITY" && !hasAcousticEvidence && !hasVisualEvidence) {
            return WhatIsThisReport(
                verdict = EpistemicVerdict.UNDETERMINED,
                headline = "UNDETERMINED — Waiting for Active Reality Signal (Mic or Visual Frame)",
                epistemicExplanation = "No active real-world acoustic signal (Mic is idle or below noise floor) and no camera/photo/webcam visual frame is loaded yet. Sentia refuses to guess without physical evidence.",
                liveVector = obs,
                topMatches = emptyList(),
                howToFindOutSteps = listOf(
                    "1. Acoustic Probe: Tap [🎙 Live Mic] above and hold the microphone toward the phenomenon for 2–3 seconds to measure its 16-band spectral centroid, harmonicity, and transient flux.",
                    "2. Optical Probe: Tap [📷 Load Visual Frame] to pick a photo/camera snapshot (or stream a live Webcam tile) so AlpheuVision measures RGB chromaticity, Sobel edge anisotropy, and foreground contours.",
                    "3. Once either or both sensors register signal energy, Sentia automatically re-classifies the target into KNOWN, UNDETERMINED, or UNKNOWN.",
                ),
                totalCatalogCount = allComponents.size,
                userLearnedCount = userCount,
            )
        }

        val scored = ArrayList<CandidateMatch>(candidates.size)
        for (comp in candidates) {
            val acSim = if (hasAcousticEvidence && comp.hasAcoustic) {
                val freqDiff = abs(obs.centroidHz - comp.centroidHz) / 2400f
                val bandDiff = (abs(obs.lfRatio01 - comp.lfRatio01) +
                    abs(obs.mfRatio01 - comp.mfRatio01) +
                    abs(obs.hfRatio01 - comp.hfRatio01)) / 2.0f
                val harmDiff = abs(obs.harmonicity01 - comp.harmonicity01)
                val fluxDiff = abs(obs.transientFlux01 - comp.transientFlux01)
                (1f - (0.34f * freqDiff.coerceAtMost(1.2f) + 0.28f * bandDiff + 0.22f * harmDiff + 0.16f * fluxDiff))
                    .coerceIn(0f, 1f)
            } else {
                0f
            }

            val visSim = if (hasVisualEvidence && comp.hasVisual) {
                val rgbDiff = (abs(obs.meanR01 - comp.meanR01) +
                    abs(obs.meanG01 - comp.meanG01) +
                    abs(obs.meanB01 - comp.meanB01)) / 1.8f
                val edgeDiff = abs(obs.edgeDensity01 - comp.edgeDensity01)
                val contourDiff = abs(obs.foregroundContour01 - comp.foregroundContour01)
                val anisoDiff = abs(obs.orientAnisotropy01 - comp.orientAnisotropy01)
                var baseVis = (1f - (0.34f * rgbDiff.coerceAtMost(1.2f) + 0.26f * edgeDiff + 0.22f * contourDiff + 0.18f * anisoDiff))
                    .coerceIn(0f, 1f)
                if (comp.id == "ref_printed_display_document" && (obs.ocrDetectedText.length >= 6 || obs.textStrokeLikelihood01 > 0.56f)) {
                    baseVis = (baseVis + 0.14f).coerceIn(0f, 0.99f)
                }
                baseVis
            } else {
                0f
            }

            val combined = when {
                hasAcousticEvidence && hasVisualEvidence && comp.hasAcoustic && comp.hasVisual ->
                    (0.52f * acSim + 0.48f * visSim)
                hasAcousticEvidence && comp.hasAcoustic ->
                    acSim * (if (comp.hasVisual && !hasVisualEvidence) 0.90f else 0.97f)
                hasVisualEvidence && comp.hasVisual ->
                    visSim * (if (comp.hasAcoustic && !hasAcousticEvidence) 0.90f else 0.97f)
                else -> 0.12f
            }.coerceIn(0f, 0.99f)

            val rationale = buildString {
                if (hasAcousticEvidence && comp.hasAcoustic) {
                    append(String.format(Locale.US, "Spectral %.0f%% (ref %.0fHz)", acSim * 100f, comp.centroidHz))
                }
                if (hasVisualEvidence && comp.hasVisual) {
                    if (isNotEmpty()) append(" • ")
                    append(String.format(Locale.US, "Visual %.0f%% (edge %.0f%%)", visSim * 100f, comp.edgeDensity01 * 100f))
                }
                if (isEmpty()) append("Cross-modality mismatch (requires ${if (comp.hasAcoustic) "acoustic" else "visual"} input)")
            }
            scored.add(CandidateMatch(comp, combined, acSim, visSim, rationale))
        }

        scored.sortByDescending { it.similarity01 }
        val top3 = scored.take(3)
        val best = top3.firstOrNull()
        val second = top3.getOrNull(1)
        val bestScore = best?.similarity01 ?: 0f
        val margin = bestScore - (second?.similarity01 ?: 0f)

        return when {
            best != null && bestScore >= 0.74f && margin >= 0.08f -> {
                val steps = ArrayList<String>()
                steps.add("1. Confirm Physical Cue: ${best.component.verificationCue}")
                if (!hasVisualEvidence && domainMode == "REALITY") {
                    steps.add("2. Add Optical Cross-Check: Load a camera/photo frame via [📷 Load Frame] to confirm visual contour & chromaticity alongside the acoustic match.")
                } else if (!hasAcousticEvidence) {
                    steps.add("2. Add Acoustic Cross-Check: Enable [🎙 Live Mic] to verify whether the subject emits expected harmonic or mechanical energy.")
                } else {
                    steps.add("2. Multi-Modal Lock Verified: Both spectral and visual features align within calibrated bounds.")
                }
                steps.add("3. Refine Variant: If this is a distinct subtype of ${best.component.name}, tap [➕ Teach & Save Component] to store its exact specialized signature.")
                WhatIsThisReport(
                    verdict = EpistemicVerdict.KNOWN,
                    headline = String.format(Locale.US, "KNOWN: %s (%.0f%% match)", best.component.name, bestScore * 100f),
                    epistemicExplanation = "${best.component.description} Matched with +${(margin * 100f).roundToInt()}% separation over runner-up (${second?.component?.name ?: "none"}).",
                    liveVector = obs,
                    topMatches = top3,
                    howToFindOutSteps = steps,
                    totalCatalogCount = allComponents.size,
                    userLearnedCount = userCount,
                )
            }

            best != null && bestScore >= 0.42f -> {
                val runnerName = second?.component?.name ?: "uncatalogued background"
                val reason = if (margin < 0.08f && second != null) {
                    "Competing hypotheses: ${best.component.name} (${(bestScore * 100f).roundToInt()}%) and ${second.component.name} (${(second.similarity01 * 100f).roundToInt()}%) overlap within ${(margin * 100f).roundToInt()}%."
                } else {
                    "Partial feature alignment (${(bestScore * 100f).roundToInt()}%) with ${best.component.name}, below the 74% threshold required for KNOWN certainty."
                }
                val steps = ArrayList<String>()
                if (!hasAcousticEvidence) {
                    steps.add("1. Missing Acoustic Channel: Tap [🎙 Live Mic] to capture 16-band frequency ratios and break the visual tie.")
                } else if (!hasVisualEvidence && domainMode == "REALITY") {
                    steps.add("1. Missing Optical Channel: Tap [📷 Load Frame] to capture RGB chromaticity and Sobel edge geometry.")
                } else {
                    steps.add("1. Improve Signal-to-Noise: Move closer to isolate foreground energy from ambient background.")
                }
                steps.add("2. Discriminating Test (${best.component.name} vs $runnerName): ${best.component.verificationCue}")
                if (second != null) {
                    steps.add("3. Counter-Test ($runnerName): ${second.component.verificationCue}")
                }
                steps.add("4. Tap [🧠 Ask Sentia AI] to synthesize a hypothesis or [➕ Teach & Save Component] once verified.")
                WhatIsThisReport(
                    verdict = EpistemicVerdict.UNDETERMINED,
                    headline = String.format(Locale.US, "UNDETERMINED: Closest to %s (%.0f%%)", best.component.name, bestScore * 100f),
                    epistemicExplanation = reason,
                    liveVector = obs,
                    topMatches = top3,
                    howToFindOutSteps = steps,
                    totalCatalogCount = allComponents.size,
                    userLearnedCount = userCount,
                )
            }

            else -> {
                val steps = listOf(
                    String.format(
                        Locale.US,
                        "1. Novelty Confirmed: Active signal detected (Centroid %.0f Hz, Edge %.0f%%, RGB %.2f/%.2f/%.2f), but all %d database components scored under 42%%.",
                        obs.centroidHz,
                        obs.edgeDensity01 * 100f,
                        obs.meanR01,
                        obs.meanG01,
                        obs.meanB01,
                        allComponents.size,
                    ),
                    "2. Repeatability Check: Re-sample from a second angle or 2-second acoustic window to confirm the signature is intrinsic to the object rather than transient interference.",
                    "3. Inquiry Synthesis: Tap [🧠 Ask Sentia AI] to reason over its raw spectral/geometric properties from first principles.",
                    "4. Expand Knowledge Base: Once identified, tap [➕ Teach & Save Component] to permanently enroll this signature so Sentia recognizes it as KNOWN next time.",
                )
                WhatIsThisReport(
                    verdict = EpistemicVerdict.UNKNOWN,
                    headline = "UNKNOWN — Novel Uncatalogued Signature Detected",
                    epistemicExplanation = "High-SNR sensory input does not match any existing archetype in the Learning Component Database (highest similarity ${(bestScore * 100f).roundToInt()}%).",
                    liveVector = obs,
                    topMatches = top3,
                    howToFindOutSteps = steps,
                    totalCatalogCount = allComponents.size,
                    userLearnedCount = userCount,
                )
            }
        }
    }

    fun buildSentiaInquiryPrompt(report: WhatIsThisReport): String = buildString {
        val v = report.liveVector
        appendLine("[Sentia 'What Is This?' Epistemic Inquiry — Domain: ${v.domainMode}]")
        appendLine("Current Verdict: ${report.verdict.name} (${report.headline})")
        appendLine(
            String.format(
                Locale.US,
                "Acoustic: active=%s, RMS=%.0f%%, SNR=%.1fdB, Centroid=%.0fHz, Harm=%.0f%%, Flux=%.0f%%, L/M/H=%.0f/%.0f/%.0f%%",
                v.hasActiveAcoustic,
                v.rms01 * 100f,
                v.snrDb,
                v.centroidHz,
                v.harmonicity01 * 100f,
                v.transientFlux01 * 100f,
                v.lfRatio01 * 100f,
                v.mfRatio01 * 100f,
                v.hfRatio01 * 100f,
            )
        )
        appendLine(
            String.format(
                Locale.US,
                "Visual Cortex 4-Layer (%s): L1 Contrast=%.0f%% HiFreqTex=%.0f%% SobelEdge=%.0f%% | L2 Contour=%.0f%% Sym=%.0f%% Rect=%.0f%% Aniso=%.0f%% | L3 RGB=(%.2f,%.2f,%.2f) Spec=%.0f%% | L4 TextLikelihood=%.0f%% Layout=%s",
                v.visualSourceLabel,
                v.michelsonContrast01 * 100f,
                v.highFreqTexture01 * 100f,
                v.edgeDensity01 * 100f,
                v.foregroundContour01 * 100f,
                v.bilateralSymmetry01 * 100f,
                v.rectilinearRatio01 * 100f,
                v.orientAnisotropy01 * 100f,
                v.meanR01,
                v.meanG01,
                v.meanB01,
                v.specularHighlight01 * 100f,
                v.textStrokeLikelihood01 * 100f,
                v.spatialLayoutSummary,
            )
        )
        if (v.ocrDetectedText.isNotBlank()) {
            appendLine("Tesseract OCR Extracted Text:\n\"\"\"\n${v.ocrDetectedText.take(420)}\n\"\"\"")
        } else {
            appendLine("Tesseract OCR Status: ${v.ocrStatusLabel}")
        }
        if (report.topMatches.isNotEmpty()) {
            appendLine("Closest Database Candidates:")
            for (m in report.topMatches) {
                appendLine("- ${m.component.name} (${(m.similarity01 * 100f).roundToInt()}%): ${m.matchRationale}")
            }
        }
        append("Using these 4-layer visual cortex metrics, Tesseract OCR text (if present), and 16-band acoustic spectrum, analyze what this object or phenomenon is, explain what remains ambiguous, and recommend exact empirical verification tests.")
    }

    fun showTeachComponentDialog(
        activity: Activity,
        liveVector: LiveSensoryVector,
        onSaved: (ComponentRecord) -> Unit,
    ) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val pad = (14 * d).roundToInt()

        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.CARD_TOP)
            setPadding(pad, pad, pad, pad)
        }
        col.addView(TextView(activity).apply {
            typeface = tf
            textSize = 10.5f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = String.format(
                Locale.US,
                "Captured Vector [%s] • Centroid %.0f Hz • Harm %.0f%% • RGB (%.2f, %.2f, %.2f) • Edge %.0f%%",
                liveVector.domainMode,
                liveVector.centroidHz,
                liveVector.harmonicity01 * 100f,
                liveVector.meanR01,
                liveVector.meanG01,
                liveVector.meanB01,
                liveVector.edgeDensity01 * 100f,
            )
            setPadding(0, 0, 0, (8 * d).roundToInt())
        })

        fun fieldInput(hintText: String, initial: String = ""): EditText = EditText(activity).apply {
            typeface = tf
            textSize = 11.2f
            hint = hintText
            setText(initial)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (8 * d).roundToInt() }
        }

        val nameInput = fieldInput("Component Name (e.g., Espresso Pump, Cedar Foliage, Cooling Fan)")
        val catInput = fieldInput(
            "Category (Acoustic / Mechanical, Visual / Natural, Multi-Modal Reality...)",
            if (liveVector.domainMode == "SIMULATION") "Simulated Entity" else "Multi-Modal Reality",
        )
        val descInput = fieldInput("What defines this component?")
        val cueInput = fieldInput("How to verify / test it physically?")

        col.addView(nameInput)
        col.addView(catInput)
        col.addView(descInput)
        col.addView(cueInput)
        SenviaPreferences.applyGlobalTypography(col, activity, forceTraversal = true)

        val sv = ScrollView(activity).apply { addView(col) }
        AlertDialog.Builder(activity)
            .setTitle("➕ Teach & Save to Learning Component DB")
            .setView(sv)
            .setPositiveButton("Save Component") { _, _ ->
                val saved = teachComponentFromLive(
                    context = activity,
                    name = nameInput.text?.toString().orEmpty(),
                    category = catInput.text?.toString().orEmpty(),
                    description = descInput.text?.toString().orEmpty(),
                    verificationCue = cueInput.text?.toString().orEmpty(),
                    vector = liveVector,
                )
                Toast.makeText(activity, "Learned '${saved.name}' into Sentia Component DB", Toast.LENGTH_SHORT).show()
                onSaved(saved)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun searchComponents(
        context: Context,
        rawQuery: String,
        limit: Int = 20,
    ): List<ComponentRecord> {
        val all = listComponents(context)
        val q = rawQuery.trim().lowercase(Locale.US)
        if (q.isEmpty()) return all.take(limit)
        val terms = q.split(Regex("[^a-z0-9_.-]+")).filter { it.length >= 2 }.distinct()
        if (terms.isEmpty()) return all.take(limit)
        return all.mapNotNull { c ->
            val idL = c.id.lowercase(Locale.US)
            val nameL = c.name.lowercase(Locale.US)
            val catL = c.category.lowercase(Locale.US)
            val domL = c.domainScope.lowercase(Locale.US)
            val descL = c.description.lowercase(Locale.US)
            val cueL = c.verificationCue.lowercase(Locale.US)
            var score = 0
            for (t in terms) {
                if (t == idL || t == nameL) score += 20
                else if (t in nameL) score += 12
                if (t in catL) score += 8
                if (t in domL) score += 5
                if (t in descL) score += 4
                if (t in cueL) score += 3
            }
            if (score > 0) (score + if (c.userTaught) 2 else 0) to c else null
        }.sortedWith(compareByDescending<Pair<Int, ComponentRecord>> { it.first }.thenByDescending { it.second.updatedAtMs })
            .take(limit)
            .map { it.second }
    }

    fun toCatalogJson(context: Context, query: String = "", limit: Int = 100): JSONObject {
        val all = listComponents(context)
        val filtered = if (query.isBlank()) all.take(limit) else searchComponents(context, query, limit)
        val arr = JSONArray()
        for (c in filtered) arr.put(toJson(c))
        return JSONObject()
            .put("ok", true)
            .put("totalCount", all.size)
            .put("userLearnedCount", all.count { it.userTaught })
            .put("matchedCount", filtered.size)
            .put("query", query)
            .put("components", arr)
    }

    fun showComponentDatabaseDialog(
        activity: Activity,
        onChanged: () -> Unit,
    ) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val pad = (12 * d).roundToInt()
        val items = listComponents(activity)

        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(pad, pad, pad, pad)
        }
        val countTv = TextView(activity).apply {
            typeface = tf
            textSize = 10.5f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "${items.size} Total Signatures (${items.count { it.userTaught }} User-Taught • ${items.count { !it.userTaught }} Calibrated Baselines)"
            setPadding(0, 0, 0, (8 * d).roundToInt())
        }
        col.addView(countTv)

        var dlgRef: AlertDialog? = null
        val actionBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (8 * d).roundToInt() }
        }
        fun topActionBtn(lbl: String, strokeCol: Int, onTap: () -> Unit): Button = Button(activity).apply {
            text = lbl
            typeface = tf
            textSize = 9.8f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, strokeCol, 9f * d, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = (6 * d).roundToInt()
            }
            setOnClickListener { onTap() }
        }
        actionBar.addView(topActionBtn("📤 Export JSON", SenviaUiChrome.PRIMARY_CYAN) {
            exportComponentDbBundleJson(activity)
            Toast.makeText(
                activity,
                "Exported ${items.size} signatures -> sentia_component_db_export.json",
                Toast.LENGTH_SHORT,
            ).show()
        })
        actionBar.addView(topActionBtn("🔐 Seal to ARK64", SenviaUiChrome.ACCENT_GOLD) {
            exportComponentDbBundleJson(activity)
            val exportFile = File(activity.applicationContext.filesDir, "sentia_component_db_export.json")
            dlgRef?.dismiss()
            com.senvia.workspace.crypto.SenviaArk64CryptoStudioOverlay.open(activity, exportFile)
        })
        col.addView(actionBar)

        val filterInput = EditText(activity).apply {
            typeface = tf
            textSize = 10.8f
            hint = "🔎 Filter components by name, category, domain, or cue..."
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (8 * d).roundToInt() }
        }
        col.addView(filterInput)

        val cardsHost = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        col.addView(cardsHost)

        fun renderFilteredCards(filterText: String) {
            cardsHost.removeAllViews()
            val shown = if (filterText.isBlank()) listComponents(activity) else searchComponents(activity, filterText, limit = 120)
            countTv.text = if (filterText.isBlank()) {
                "${shown.size} Total Signatures (${shown.count { it.userTaught }} User-Taught • ${shown.count { !it.userTaught }} Calibrated Baselines)"
            } else {
                "Matched ${shown.size} / ${items.size} signatures for \"$filterText\""
            }
            if (shown.isEmpty()) {
                cardsHost.addView(TextView(activity).apply {
                    typeface = tf
                    textSize = 10.2f
                    setTextColor(SenviaUiChrome.MUTED_SLATE)
                    text = "No matching components in Sentia Learning Component Database."
                    setPadding(0, (6 * d).roundToInt(), 0, (6 * d).roundToInt())
                })
                return
            }
            for (c in shown) {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SenviaUiChrome.roundedPanel(
                        SenviaUiChrome.CARD_BOTTOM,
                        if (c.userTaught) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                        11f * d,
                        1,
                    )
                    setPadding(pad, (8 * d).roundToInt(), pad, (8 * d).roundToInt())
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = (6 * d).roundToInt() }
                }
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(TextView(activity).apply {
                    typeface = tf
                    textSize = 11.2f
                    setTextColor(if (c.userTaught) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                    text = "${if (c.userTaught) "★ " else "◈ "}${c.name}  [${c.category} • ${c.domainScope}]"
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (c.userTaught) {
                    row.addView(Button(activity).apply {
                        text = "Delete"
                        typeface = tf
                        textSize = 9.2f
                        isAllCaps = false
                        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                        setPadding((8 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt(), (4 * d).roundToInt())
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, Color.parseColor("#EF4444"), 8f * d, 1)
                        setTextColor(Color.parseColor("#FCA5A5"))
                        setOnClickListener {
                            deleteUserComponent(activity, c.id)
                            onChanged()
                            renderFilteredCards(filterInput.text?.toString().orEmpty())
                        }
                    })
                }
                card.addView(row)
                card.addView(TextView(activity).apply {
                    typeface = tf
                    textSize = 9.8f
                    setTextColor(SenviaUiChrome.MUTED_SLATE)
                    text = "${c.description}\nVerify: ${c.verificationCue}"
                    setPadding(0, (3 * d).roundToInt(), 0, 0)
                })
                cardsHost.addView(card)
            }
            SenviaPreferences.applyGlobalTypography(cardsHost, activity, forceTraversal = true)
        }

        filterInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                renderFilteredCards(s?.toString().orEmpty())
            }
        })
        renderFilteredCards("")

        SenviaPreferences.applyGlobalTypography(col, activity, forceTraversal = true)
        val sv = ScrollView(activity).apply { addView(col) }
        dlgRef = AlertDialog.Builder(activity)
            .setTitle("📚 Sentia Learning Component Database")
            .setView(sv)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun persistLocked(context: Context, list: List<ComponentRecord>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(toJson(item))
        }
        val payload = arr.toString(2)
        runCatching {
            val f = internalDbFile(context)
            f.parentFile?.mkdirs()
            f.writeText(payload, StandardCharsets.UTF_8)
        }
        runCatching {
            sharedMirrorFile()?.writeText(payload, StandardCharsets.UTF_8)
        }
    }

    private fun toJson(c: ComponentRecord): JSONObject = JSONObject().apply {
        put("id", c.id)
        put("name", c.name)
        put("category", c.category)
        put("domainScope", c.domainScope)
        put("description", c.description)
        put("verificationCue", c.verificationCue)
        put("hasAcoustic", c.hasAcoustic)
        put("centroidHz", c.centroidHz.toDouble())
        put("lfRatio01", c.lfRatio01.toDouble())
        put("mfRatio01", c.mfRatio01.toDouble())
        put("hfRatio01", c.hfRatio01.toDouble())
        put("harmonicity01", c.harmonicity01.toDouble())
        put("transientFlux01", c.transientFlux01.toDouble())
        put("hasVisual", c.hasVisual)
        put("meanR01", c.meanR01.toDouble())
        put("meanG01", c.meanG01.toDouble())
        put("meanB01", c.meanB01.toDouble())
        put("edgeDensity01", c.edgeDensity01.toDouble())
        put("foregroundContour01", c.foregroundContour01.toDouble())
        put("orientAnisotropy01", c.orientAnisotropy01.toDouble())
        put("userTaught", c.userTaught)
        put("updatedAtMs", c.updatedAtMs)
    }

    private fun fromJson(o: JSONObject): ComponentRecord = ComponentRecord(
        id = SentiaBrainConfig.safeJsonString(o, "id", "comp_${System.currentTimeMillis()}"),
        name = SentiaBrainConfig.safeJsonString(o, "name", "Component"),
        category = SentiaBrainConfig.safeJsonString(o, "category", "Multi-Modal Reality"),
        domainScope = SentiaBrainConfig.safeJsonString(o, "domainScope", "ANY"),
        description = SentiaBrainConfig.safeJsonString(o, "description", ""),
        verificationCue = SentiaBrainConfig.safeJsonString(o, "verificationCue", ""),
        hasAcoustic = o.optBoolean("hasAcoustic", true),
        centroidHz = o.optDouble("centroidHz", 440.0).toFloat(),
        lfRatio01 = o.optDouble("lfRatio01", 0.33).toFloat(),
        mfRatio01 = o.optDouble("mfRatio01", 0.34).toFloat(),
        hfRatio01 = o.optDouble("hfRatio01", 0.33).toFloat(),
        harmonicity01 = o.optDouble("harmonicity01", 0.5).toFloat(),
        transientFlux01 = o.optDouble("transientFlux01", 0.2).toFloat(),
        hasVisual = o.optBoolean("hasVisual", false),
        meanR01 = o.optDouble("meanR01", 0.35).toFloat(),
        meanG01 = o.optDouble("meanG01", 0.38).toFloat(),
        meanB01 = o.optDouble("meanB01", 0.35).toFloat(),
        edgeDensity01 = o.optDouble("edgeDensity01", 0.30).toFloat(),
        foregroundContour01 = o.optDouble("foregroundContour01", 0.35).toFloat(),
        orientAnisotropy01 = o.optDouble("orientAnisotropy01", 0.45).toFloat(),
        userTaught = o.optBoolean("userTaught", false),
        updatedAtMs = o.optLong("updatedAtMs", 0L),
    )

    private fun seedDefaultComponents(): List<ComponentRecord> = listOf(
        ComponentRecord(
            id = "ref_human_speech",
            name = "Human Speech / Vocal Formant",
            category = "Acoustic / Bio",
            domainScope = "REALITY",
            description = "Syllabic vocal formant energy concentrated in 180–1,400 Hz mid-band with harmonic voiced intervals.",
            verificationCue = "Ask the speaker to pause for 2 seconds; voiced formant bands drop immediately while room floor stays flat.",
            hasAcoustic = true, centroidHz = 620f, lfRatio01 = 0.28f, mfRatio01 = 0.54f, hfRatio01 = 0.18f, harmonicity01 = 0.72f, transientFlux01 = 0.34f,
            hasVisual = false, meanR01 = 0.45f, meanG01 = 0.38f, meanB01 = 0.34f, edgeDensity01 = 0.32f, foregroundContour01 = 0.48f, orientAnisotropy01 = 0.45f,
        ),
        ComponentRecord(
            id = "ref_avian_call",
            name = "Avian / High-Harmonic Bio Call",
            category = "Acoustic / Bio",
            domainScope = "ANY",
            description = "Narrow-band high-frequency FM chirp or harmonic whistle between 1,800 Hz and 4,500 Hz.",
            verificationCue = "Observe narrow high-band peaks (Bands 10–15) pulsing in short 80–350 ms syllables.",
            hasAcoustic = true, centroidHz = 2650f, lfRatio01 = 0.08f, mfRatio01 = 0.34f, hfRatio01 = 0.58f, harmonicity01 = 0.84f, transientFlux01 = 0.46f,
            hasVisual = false, meanR01 = 0.36f, meanG01 = 0.42f, meanB01 = 0.36f, edgeDensity01 = 0.38f, foregroundContour01 = 0.42f, orientAnisotropy01 = 0.55f,
        ),
        ComponentRecord(
            id = "ref_electric_fan_motor",
            name = "Rotating Electric Motor / Cooling Fan",
            category = "Acoustic / Mechanical",
            domainScope = "REALITY",
            description = "Steady stationary low-to-mid fundamental hum with low transient flux and continuous blade-pass harmonics.",
            verificationCue = "Change fan/motor RPM or power state; the dominant centroid shifts proportionally with shaft speed.",
            hasAcoustic = true, centroidHz = 340f, lfRatio01 = 0.52f, mfRatio01 = 0.34f, hfRatio01 = 0.14f, harmonicity01 = 0.64f, transientFlux01 = 0.10f,
            hasVisual = false, meanR01 = 0.34f, meanG01 = 0.35f, meanB01 = 0.37f, edgeDensity01 = 0.44f, foregroundContour01 = 0.40f, orientAnisotropy01 = 0.35f,
        ),
        ComponentRecord(
            id = "ref_ic_drivetrain_transient",
            name = "IC Engine / Mechanical Impulse Train",
            category = "Acoustic / Mechanical",
            domainScope = "ANY",
            description = "Low-frequency combustion/drivetrain carrier paired with periodic high-crest mechanical transients.",
            verificationCue = "Check OBD RPM or throttle step response; knock/valve cadence scales linearly with crank RPM.",
            hasAcoustic = true, centroidHz = 490f, lfRatio01 = 0.56f, mfRatio01 = 0.28f, hfRatio01 = 0.16f, harmonicity01 = 0.48f, transientFlux01 = 0.58f,
            hasVisual = false, meanR01 = 0.32f, meanG01 = 0.33f, meanB01 = 0.35f, edgeDensity01 = 0.46f, foregroundContour01 = 0.44f, orientAnisotropy01 = 0.38f,
        ),
        ComponentRecord(
            id = "ref_water_airflow_broadband",
            name = "Flowing Water / Wind Broadband Stream",
            category = "Multi-Modal Reality",
            domainScope = "ANY",
            description = "Low-harmonicity broadband stochastic spectrum paired with blue-cyan specular ripple reflections.",
            verificationCue = "Verify flat broadband spectral distribution across mid/high bands and horizontal specular shimmer.",
            hasAcoustic = true, centroidHz = 1280f, lfRatio01 = 0.24f, mfRatio01 = 0.38f, hfRatio01 = 0.38f, harmonicity01 = 0.24f, transientFlux01 = 0.22f,
            hasVisual = true, meanR01 = 0.22f, meanG01 = 0.42f, meanB01 = 0.62f, edgeDensity01 = 0.34f, foregroundContour01 = 0.28f, orientAnisotropy01 = 0.42f,
        ),
        ComponentRecord(
            id = "ref_musical_harmonic",
            name = "Musical Instrument / Harmonic Synth Carrier",
            category = "Acoustic / Harmonic",
            domainScope = "REALITY",
            description = "High-harmonicity pitched notes with clean integer overtone ratios and structured rhythmic envelope.",
            verificationCue = "Inspect Ear 16-band analyzer for stable harmonic overtone Comb spacing and clear F0 pitch lock.",
            hasAcoustic = true, centroidHz = 880f, lfRatio01 = 0.30f, mfRatio01 = 0.48f, hfRatio01 = 0.22f, harmonicity01 = 0.88f, transientFlux01 = 0.28f,
            hasVisual = false, meanR01 = 0.35f, meanG01 = 0.35f, meanB01 = 0.40f, edgeDensity01 = 0.30f, foregroundContour01 = 0.30f, orientAnisotropy01 = 0.40f,
        ),
        ComponentRecord(
            id = "ref_arboreal_foliage",
            name = "Arboreal Canopy / Branching Plant Foliage",
            category = "Visual / Natural",
            domainScope = "ANY",
            description = "Chlorophyll-dominant green chromaticity with high 8-bin multi-angle Sobel branching edge anisotropy.",
            verificationCue = "Check Scene & Attention view for 6–8 active orientation bins and G > R/B foliage dominance.",
            hasAcoustic = false, centroidHz = 520f, lfRatio01 = 0.30f, mfRatio01 = 0.35f, hfRatio01 = 0.35f, harmonicity01 = 0.32f, transientFlux01 = 0.18f,
            hasVisual = true, meanR01 = 0.26f, meanG01 = 0.52f, meanB01 = 0.27f, edgeDensity01 = 0.64f, foregroundContour01 = 0.46f, orientAnisotropy01 = 0.85f,
        ),
        ComponentRecord(
            id = "ref_rectilinear_architecture",
            name = "Manufactured Device / Architectural Surface",
            category = "Visual / Structural",
            domainScope = "REALITY",
            description = "Neutral-achromatic RGB balance with sharp orthogonal (horizontal/vertical) Sobel edges and low orientation spread.",
            verificationCue = "Rotate camera 15°; orthogonal edge peaks shift together rather than scattering across all 8 angle bins.",
            hasAcoustic = false, centroidHz = 300f, lfRatio01 = 0.40f, mfRatio01 = 0.35f, hfRatio01 = 0.25f, harmonicity01 = 0.40f, transientFlux01 = 0.12f,
            hasVisual = true, meanR01 = 0.44f, meanG01 = 0.45f, meanB01 = 0.47f, edgeDensity01 = 0.56f, foregroundContour01 = 0.54f, orientAnisotropy01 = 0.36f,
        ),
        ComponentRecord(
            id = "ref_warm_foreground_subject",
            name = "Warm Foreground Fauna / Living Subject",
            category = "Visual / Biological",
            domainScope = "ANY",
            description = "Localized warm R/G > B foreground contour with high Difference-of-Gaussians center-surround saliency.",
            verificationCue = "Capture two sequential frames 1 second apart to observe localized optical contour displacement.",
            hasAcoustic = false, centroidHz = 580f, lfRatio01 = 0.32f, mfRatio01 = 0.46f, hfRatio01 = 0.22f, harmonicity01 = 0.60f, transientFlux01 = 0.30f,
            hasVisual = true, meanR01 = 0.56f, meanG01 = 0.43f, meanB01 = 0.31f, edgeDensity01 = 0.48f, foregroundContour01 = 0.74f, orientAnisotropy01 = 0.62f,
        ),
        ComponentRecord(
            id = "ref_printed_display_document",
            name = "High-Contrast Text / Illuminated Screen",
            category = "Visual / Information",
            domainScope = "REALITY",
            description = "High mean luminance with dense fine-grain horizontal edge strokes and cool-white RGB balance.",
            verificationCue = "Check high luminance (> 0.62) paired with strong horizontal Sobel gradient concentration.",
            hasAcoustic = false, centroidHz = 240f, lfRatio01 = 0.35f, mfRatio01 = 0.35f, hfRatio01 = 0.30f, harmonicity01 = 0.35f, transientFlux01 = 0.08f,
            hasVisual = true, meanR01 = 0.68f, meanG01 = 0.70f, meanB01 = 0.74f, edgeDensity01 = 0.72f, foregroundContour01 = 0.62f, orientAnisotropy01 = 0.44f,
        ),
        ComponentRecord(
            id = "ref_sanctuary_biome_world",
            name = "Sanctuary 3D Biome (Trees + Pond + Fauna)",
            category = "Simulated Entity",
            domainScope = "SIMULATION",
            description = "Coupled 3D Sanctuary simulation combining arboreal canopy, hydrologic pond basin, and articulated fauna.",
            verificationCue = "Switch to TRACE or Glyphstream Concept Graph in Simulated Worlds mode to inspect live entity IDs.",
            hasAcoustic = true, centroidHz = 440f, lfRatio01 = 0.33f, mfRatio01 = 0.34f, hfRatio01 = 0.33f, harmonicity01 = 0.62f, transientFlux01 = 0.14f,
            hasVisual = true, meanR01 = 0.25f, meanG01 = 0.44f, meanB01 = 0.36f, edgeDensity01 = 0.52f, foregroundContour01 = 0.56f, orientAnisotropy01 = 0.78f,
        ),
        ComponentRecord(
            id = "ref_sim_vehicle_aerospace",
            name = "Simulated Flight / Orbital / Track Telemetry",
            category = "Simulated Entity",
            domainScope = "SIMULATION",
            description = "Synthetic physics telemetry stream from Senvia 3D Flight, Driving, Undersea, or Orbital simulator.",
            verificationCue = "Open Sims Studio and modulate throttle/attitude while watching TRACE & What Is This? live.",
            hasAcoustic = true, centroidHz = 380f, lfRatio01 = 0.48f, mfRatio01 = 0.34f, hfRatio01 = 0.18f, harmonicity01 = 0.58f, transientFlux01 = 0.26f,
            hasVisual = true, meanR01 = 0.20f, meanG01 = 0.34f, meanB01 = 0.52f, edgeDensity01 = 0.40f, foregroundContour01 = 0.45f, orientAnisotropy01 = 0.50f,
        ),
        ComponentRecord(
            id = "ref_ark64_optical_sticker",
            name = "ARK-64 Chromatic Optical Matrix / Sticker",
            category = "Visual / Information",
            domainScope = "REALITY",
            description = "Triadic 64-color (4x4x4 RGB) cell array with crisp square calibration fiducials and uniform spectral tiles.",
            verificationCue = "Scan in ARK-64 Studio Camera/Decode mode to verify CRC32 integrity and decode embedded payload.",
            hasAcoustic = false, centroidHz = 280f, lfRatio01 = 0.34f, mfRatio01 = 0.33f, hfRatio01 = 0.33f, harmonicity01 = 0.30f, transientFlux01 = 0.10f,
            hasVisual = true, meanR01 = 0.50f, meanG01 = 0.52f, meanB01 = 0.54f, edgeDensity01 = 0.82f, foregroundContour01 = 0.72f, orientAnisotropy01 = 0.30f,
        ),
        ComponentRecord(
            id = "ref_code_terminal_ui",
            name = "Illuminated Code Terminal / Telemetry UI",
            category = "Visual / Information",
            domainScope = "REALITY",
            description = "Dark-background CRT/OLED monospace readout with horizontal glyph rows and high local contrast.",
            verificationCue = "Run Tesseract OCR to extract command lines, error codes, or hex telemetry directly into Sentia.",
            hasAcoustic = false, centroidHz = 210f, lfRatio01 = 0.35f, mfRatio01 = 0.35f, hfRatio01 = 0.30f, harmonicity01 = 0.28f, transientFlux01 = 0.08f,
            hasVisual = true, meanR01 = 0.14f, meanG01 = 0.24f, meanB01 = 0.26f, edgeDensity01 = 0.68f, foregroundContour01 = 0.54f, orientAnisotropy01 = 0.38f,
        ),
        ComponentRecord(
            id = "ref_brushless_rotor_drone",
            name = "Brushless Multi-Rotor / High-RPM Propeller",
            category = "Acoustic / Mechanical",
            domainScope = "REALITY",
            description = "Stacked harmonic blade-passing tones (180–950 Hz) paired with broadband rotor tip vortex hiss.",
            verificationCue = "Inspect harmonic spacing N*RPM/60 and pitch shift during climb vs hover.",
            hasAcoustic = true, centroidHz = 940f, lfRatio01 = 0.22f, mfRatio01 = 0.52f, hfRatio01 = 0.26f, harmonicity01 = 0.76f, transientFlux01 = 0.24f,
            hasVisual = false, meanR01 = 0.38f, meanG01 = 0.40f, meanB01 = 0.44f, edgeDensity01 = 0.48f, foregroundContour01 = 0.55f, orientAnisotropy01 = 0.46f,
        ),
        ComponentRecord(
            id = "ref_mains_transformer_hum",
            name = "AC Power Transformer / 60Hz Mains Hum",
            category = "Acoustic / Electrical",
            domainScope = "REALITY",
            description = "Steady low-frequency 60Hz/120Hz/180Hz magnetostriction fundamental with near-zero transient flux.",
            verificationCue = "Check LF ratio > 75% and sharp 120Hz peak on Engine-Ear 16-band spectrum.",
            hasAcoustic = true, centroidHz = 145f, lfRatio01 = 0.82f, mfRatio01 = 0.14f, hfRatio01 = 0.04f, harmonicity01 = 0.90f, transientFlux01 = 0.04f,
            hasVisual = false, meanR01 = 0.35f, meanG01 = 0.36f, meanB01 = 0.38f, edgeDensity01 = 0.52f, foregroundContour01 = 0.48f, orientAnisotropy01 = 0.35f,
        ),
        ComponentRecord(
            id = "ref_automotive_alternator_belt",
            name = "Automotive Serpentine Belt / Alternator Whine",
            category = "Acoustic / Mechanical",
            domainScope = "REALITY",
            description = "Pitch-tracking mid-high bearing/belt whine overlaid on idle engine low-frequency rumble.",
            verificationCue = "Rev throttle slightly; whine centroid tracks RPM linearly while slip chirps spike HF flux.",
            hasAcoustic = true, centroidHz = 1480f, lfRatio01 = 0.24f, mfRatio01 = 0.42f, hfRatio01 = 0.34f, harmonicity01 = 0.68f, transientFlux01 = 0.32f,
            hasVisual = true, meanR01 = 0.30f, meanG01 = 0.31f, meanB01 = 0.33f, edgeDensity01 = 0.58f, foregroundContour01 = 0.52f, orientAnisotropy01 = 0.52f,
        ),
        ComponentRecord(
            id = "ref_hydraulic_pump_cavitation",
            name = "Hydraulic Pump / Valve Cavitation",
            category = "Acoustic / Mechanical",
            domainScope = "REALITY",
            description = "Broadband high-frequency bubble-collapse crackle above 2 kHz superposed on gear-mesh fundamental.",
            verificationCue = "Sample near pump outlet under load; broadband HF spikes > 45% indicate micro-bubble implosion.",
            hasAcoustic = true, centroidHz = 2150f, lfRatio01 = 0.16f, mfRatio01 = 0.30f, hfRatio01 = 0.54f, harmonicity01 = 0.36f, transientFlux01 = 0.64f,
            hasVisual = false, meanR01 = 0.34f, meanG01 = 0.35f, meanB01 = 0.36f, edgeDensity01 = 0.50f, foregroundContour01 = 0.45f, orientAnisotropy01 = 0.40f,
        ),
        ComponentRecord(
            id = "ref_chorus_frog_wetland",
            name = "Pacific Chorus Frog / Wetland Amphibian",
            category = "Acoustic / Bio",
            domainScope = "ANY",
            description = "Biphasic crek-ek pulsatile wetland call around 2.1–2.8 kHz paired with riparian water/moss hues.",
            verificationCue = "Inspect high-frequency temporal envelope for paired 180 ms pulse doublets near pond water.",
            hasAcoustic = true, centroidHz = 2380f, lfRatio01 = 0.09f, mfRatio01 = 0.32f, hfRatio01 = 0.59f, harmonicity01 = 0.78f, transientFlux01 = 0.62f,
            hasVisual = true, meanR01 = 0.26f, meanG01 = 0.46f, meanB01 = 0.38f, edgeDensity01 = 0.50f, foregroundContour01 = 0.44f, orientAnisotropy01 = 0.72f,
        ),
        ComponentRecord(
            id = "ref_plucked_string_guitar",
            name = "Plucked String / Acoustic Guitar Transient",
            category = "Acoustic / Harmonic",
            domainScope = "REALITY",
            description = "Sharp broadband pluck attack followed by decaying warm integer overtone series.",
            verificationCue = "Look for initial high-flux spike transitioning within 120 ms to harmonicity > 0.85.",
            hasAcoustic = true, centroidHz = 740f, lfRatio01 = 0.34f, mfRatio01 = 0.48f, hfRatio01 = 0.18f, harmonicity01 = 0.90f, transientFlux01 = 0.54f,
            hasVisual = true, meanR01 = 0.48f, meanG01 = 0.34f, meanB01 = 0.22f, edgeDensity01 = 0.46f, foregroundContour01 = 0.58f, orientAnisotropy01 = 0.48f,
        ),
        ComponentRecord(
            id = "ref_rainfall_canopy_wind",
            name = "Rainfall & Woodland Canopy Rustle",
            category = "Multi-Modal Reality",
            domainScope = "ANY",
            description = "Diffuse high-frequency droplet impulse hiss combined with foliage green chromaticity and wet specular glints.",
            verificationCue = "Check high HF ratio (> 45%) paired with low harmonicity (< 0.28) and wet specular spots.",
            hasAcoustic = true, centroidHz = 1950f, lfRatio01 = 0.14f, mfRatio01 = 0.34f, hfRatio01 = 0.52f, harmonicity01 = 0.20f, transientFlux01 = 0.48f,
            hasVisual = true, meanR01 = 0.24f, meanG01 = 0.44f, meanB01 = 0.40f, edgeDensity01 = 0.62f, foregroundContour01 = 0.38f, orientAnisotropy01 = 0.80f,
        ),
        ComponentRecord(
            id = "ref_brass_metallic_chime",
            name = "Resonant Metallic Chime / Tuning Fork",
            category = "Acoustic / Harmonic",
            domainScope = "REALITY",
            description = "Ultra-pure sinusoidal partial decay with very long sustain and minimal low-band rumble.",
            verificationCue = "Inspect Engine-Ear spectrogram for isolated narrow-band peak decaying slowly over 2+ seconds.",
            hasAcoustic = true, centroidHz = 1320f, lfRatio01 = 0.06f, mfRatio01 = 0.62f, hfRatio01 = 0.32f, harmonicity01 = 0.95f, transientFlux01 = 0.36f,
            hasVisual = false, meanR01 = 0.56f, meanG01 = 0.54f, meanB01 = 0.48f, edgeDensity01 = 0.44f, foregroundContour01 = 0.50f, orientAnisotropy01 = 0.34f,
        ),
        ComponentRecord(
            id = "ref_orbital_iss_earth_limb",
            name = "Orbital ISS Truss & Sapphire Earth Limb",
            category = "Simulated Entity",
            domainScope = "SIMULATION",
            description = "High-contrast sunlit solar truss arrays above Rayleigh sapphire Earth atmosphere and starfield.",
            verificationCue = "Verify Orbital ISS Sim camera azimuth relative to fixed inertial 7-Continent Earth globe.",
            hasAcoustic = true, centroidHz = 290f, lfRatio01 = 0.54f, mfRatio01 = 0.32f, hfRatio01 = 0.14f, harmonicity01 = 0.55f, transientFlux01 = 0.16f,
            hasVisual = true, meanR01 = 0.14f, meanG01 = 0.30f, meanB01 = 0.58f, edgeDensity01 = 0.48f, foregroundContour01 = 0.52f, orientAnisotropy01 = 0.42f,
        ),
        ComponentRecord(
            id = "ref_submersible_coral_reef",
            name = "Deep Reef Sonar & Marine Ecosystem",
            category = "Simulated Entity",
            domainScope = "SIMULATION",
            description = "Beer-Lambert blue-cyan water attenuation with 4.2 kHz bathymetric sonar pings and reef fauna contours.",
            verificationCue = "Tap viewing area in Undersea Sim to ping bathymetric sonar and inspect returned reef echoes.",
            hasAcoustic = true, centroidHz = 1620f, lfRatio01 = 0.24f, mfRatio01 = 0.38f, hfRatio01 = 0.38f, harmonicity01 = 0.62f, transientFlux01 = 0.38f,
            hasVisual = true, meanR01 = 0.10f, meanG01 = 0.38f, meanB01 = 0.58f, edgeDensity01 = 0.44f, foregroundContour01 = 0.48f, orientAnisotropy01 = 0.64f,
        ),
        ComponentRecord(
            id = "ref_hardware_pcb_circuit",
            name = "Embedded PCB / Electronic Module Assembly",
            category = "Visual / Structural",
            domainScope = "REALITY",
            description = "Dense green/blue solder-mask substrate with rectilinear gold/silver SMD pins and Silkscreen OCR text.",
            verificationCue = "Run Tesseract OCR on a close-up photo to extract IC part numbers and Silkscreen pin labels.",
            hasAcoustic = false, centroidHz = 260f, lfRatio01 = 0.33f, mfRatio01 = 0.34f, hfRatio01 = 0.33f, harmonicity01 = 0.30f, transientFlux01 = 0.10f,
            hasVisual = true, meanR01 = 0.20f, meanG01 = 0.44f, meanB01 = 0.28f, edgeDensity01 = 0.78f, foregroundContour01 = 0.60f, orientAnisotropy01 = 0.34f,
        ),
    )
}

/**
 * Prompts the user whenever a new sound or unrecognized visual object is encountered,
 * passes the user's label + measured spectral/visual tensor through `SenviaLlmBridge` for a
 * concise structural description, and grows the persistent Component DB, Glyphstream Registry,
 * and Sanctuary Grove ontology without fabricating unverified claims.
 */
object SentiaStructuralGrowthEngine {
    private const val GROWTH_FILE_NAME = "sentia_structural_ontology_growth.json"

    data class StructuralGrowthRecord(
        val id: String,
        val conceptId: String,
        val userLabel: String,
        val modality: String,
        val featureId: String,
        val acousticClassAlias: String,
        val llmBriefDescription: String,
        val verificationCue: String,
        val llmBackendUsed: String,
        val createdAtMs: Long,
    )

    @Volatile
    private var cachedRecords: MutableList<StructuralGrowthRecord>? = null

    private fun internalGrowthFile(context: Context): File =
        File(context.applicationContext.filesDir, GROWTH_FILE_NAME)

    private fun sharedGrowthMirrorFile(): File? = runCatching {
        val hasShared = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        if (!hasShared) return null
        val dir = File(Environment.getExternalStorageDirectory(), "Senvia/Sentia")
        if (dir.isDirectory || dir.mkdirs()) File(dir, "structural_ontology_growth.json") else null
    }.getOrNull()

    fun listGrowthRecords(context: Context): List<StructuralGrowthRecord> {
        synchronized(this) {
            cachedRecords?.let { return it.toList() }
            val out = ArrayList<StructuralGrowthRecord>()
            val f = internalGrowthFile(context)
            if (f.isFile && f.length() > 10L) {
                runCatching {
                    val arr = JSONArray(f.readText(StandardCharsets.UTF_8))
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        out.add(
                            StructuralGrowthRecord(
                                id = SentiaBrainConfig.safeJsonString(o, "id", "sg_$i"),
                                conceptId = SentiaBrainConfig.safeJsonString(o, "conceptId", "LEARNED_ENTITY"),
                                userLabel = SentiaBrainConfig.safeJsonString(o, "userLabel", "Unknown Object"),
                                modality = SentiaBrainConfig.safeJsonString(o, "modality", UnrecognizedModality.MULTIMODAL_FEATURE.name),
                                featureId = SentiaBrainConfig.safeJsonString(o, "featureId", ""),
                                acousticClassAlias = SentiaBrainConfig.safeJsonString(o, "acousticClassAlias", ""),
                                llmBriefDescription = SentiaBrainConfig.safeJsonString(o, "llmBriefDescription", ""),
                                verificationCue = SentiaBrainConfig.safeJsonString(o, "verificationCue", ""),
                                llmBackendUsed = SentiaBrainConfig.safeJsonString(o, "llmBackendUsed", "local"),
                                createdAtMs = o.optLong("createdAtMs", 0L),
                            )
                        )
                    }
                }
            }
            cachedRecords = out
            return out.toList()
        }
    }

    private fun persistRecordsLocked(context: Context, list: List<StructuralGrowthRecord>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("conceptId", r.conceptId)
                    .put("userLabel", r.userLabel)
                    .put("modality", r.modality)
                    .put("featureId", r.featureId)
                    .put("acousticClassAlias", r.acousticClassAlias)
                    .put("llmBriefDescription", r.llmBriefDescription)
                    .put("verificationCue", r.verificationCue)
                    .put("llmBackendUsed", r.llmBackendUsed)
                    .put("createdAtMs", r.createdAtMs)
            )
        }
        val payload = arr.toString(2)
        runCatching {
            val f = internalGrowthFile(context)
            f.parentFile?.mkdirs()
            f.writeText(payload, StandardCharsets.UTF_8)
        }
        runCatching {
            sharedGrowthMirrorFile()?.writeText(payload, StandardCharsets.UTF_8)
        }
    }

    fun ensureWiredAndSynced(context: Context) {
        val appCtx = context.applicationContext
        val existing = listGrowthRecords(appCtx)
        for (rec in existing) {
            GlyphstreamRegistry.registerStructuralGrowthConcept(
                conceptId = rec.conceptId,
                glyphSymbol = if (rec.modality == UnrecognizedModality.ACOUSTIC_SOUND.name) "♬" else "❖",
                category = GlyphConceptCategory.ENTITY,
                description = rec.llmBriefDescription,
                acousticClassAlias = rec.acousticClassAlias.ifBlank { null },
                featureIdAlias = rec.featureId.ifBlank { null },
            )
        }
        GlyphstreamBus.onPromptUserForUnrecognizedPhenomenon = { actAny, query, onDone ->
            val act = actAny as? Activity
            if (act != null && SenviaSafeUi.isActivityAlive(act)) {
                val vec = SentiaLearningComponentDb.sampleLiveSensoryVector()
                showUnknownPhenomenonQueryDialog(act, query, vec) {
                    onDone?.invoke()
                }
            }
        }
    }

    fun queryLlmForBriefStructuralDescription(
        context: Context,
        userLabel: String,
        modality: UnrecognizedModality,
        userNotes: String,
        query: UnrecognizedPhenomenonQuery?,
        vector: SentiaLearningComponentDb.LiveSensoryVector,
    ): Pair<String, String> {
        val cueContext = buildString {
            appendLine("The user identified a previously unrecognized phenomenon in the environment.")
            appendLine("User Label: $userLabel")
            appendLine("Modality: ${modality.label}")
            if (userNotes.isNotBlank()) appendLine("User Notes: $userNotes")
            if (query != null) appendLine("Glyphstream Feature: ${query.featureId} (${query.observedCueSummary})")
            appendLine(
                String.format(
                    Locale.US,
                    "Measured Telemetry: Centroid=%.0fHz Harm=%.0f%% Flux=%.0f%% RGB=(%.2f,%.2f,%.2f) SobelEdge=%.0f%% OCR='%s'",
                    vector.centroidHz,
                    vector.harmonicity01 * 100f,
                    vector.transientFlux01 * 100f,
                    vector.meanR01,
                    vector.meanG01,
                    vector.meanB01,
                    vector.edgeDensity01 * 100f,
                    vector.ocrDetectedText.take(120),
                )
            )
            append("Write ONE concise 1-2 sentence structural definition for the knowledge database describing what '$userLabel' is and its measurable acoustic/visual signature. Plain factual text only.")
        }

        val reqJson = JSONObject().apply {
            put("ephemeral", true)
            put("useGroveAxioms", false)
            put("enableThinking", false)
            put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", cueContext)
                )
            )
        }
        val res = runCatching { SenviaLlmBridge.executeChatCompletion(context.applicationContext, reqJson) }.getOrNull()
        val ok = res?.optBoolean("ok", false) == true
        val rawReply = SentiaBrainConfig.sanitizeLlmText(SentiaBrainConfig.safeJsonString(res, "reply", ""))
        val backend = SentiaBrainConfig.safeJsonString(res, "backend", "sentia-llm").ifBlank { "sentia-llm" }
        if (ok && rawReply.isNotEmpty() && !SentiaBrainConfig.isDegenerateNullReply(rawReply)) {
            return rawReply to backend
        }
        val fallbackDesc = buildString {
            append("$userLabel (${modality.label.lowercase(Locale.US)}) catalogued into structural ontology. ")
            if (userNotes.isNotBlank()) append("$userNotes ")
            append(
                String.format(
                    Locale.US,
                    "Measured baseline: F0/Centroid %.0f Hz (H=%.0f%%), Sobel edges %.0f%%, RGB=(%.2f,%.2f,%.2f).",
                    vector.centroidHz,
                    vector.harmonicity01 * 100f,
                    vector.edgeDensity01 * 100f,
                    vector.meanR01,
                    vector.meanG01,
                    vector.meanB01,
                )
            )
        }.trim()
        return fallbackDesc to "telemetry-fallback"
    }

    fun commitStructuralGrowth(
        context: Context,
        userLabel: String,
        modality: UnrecognizedModality,
        userNotes: String,
        query: UnrecognizedPhenomenonQuery?,
        vector: SentiaLearningComponentDb.LiveSensoryVector,
        llmBriefDescription: String,
        llmBackendUsed: String,
    ): StructuralGrowthRecord {
        val appCtx = context.applicationContext
        val cleanLabel = userLabel.trim().ifBlank { "Unrecognized Phenomenon" }
        val conceptSlug = cleanLabel.uppercase(Locale.US).replace(Regex("[^A-Z0-9]+"), "_").trim('_').take(32).ifEmpty { "LEARNED_ENTITY" }
        val catLabel = when (modality) {
            UnrecognizedModality.ACOUSTIC_SOUND -> "Acoustic / Learned Sound"
            UnrecognizedModality.VISUAL_OBJECT -> "Visual / Learned Object"
            UnrecognizedModality.MULTIMODAL_FEATURE -> "Multi-Modal Structural Growth"
        }
        val verifyCue = String.format(
            Locale.US,
            "Confirm F0~%.0f Hz, H=%.0f%%, Sobel=%.0f%% (%s)",
            vector.centroidHz,
            vector.harmonicity01 * 100f,
            vector.edgeDensity01 * 100f,
            modality.label,
        )

        val rawCand = query?.candidateHints?.firstOrNull().orEmpty()
        val acAlias = if (rawCand.startsWith("<unsupported:", ignoreCase = true)) {
            rawCand.removePrefix("<unsupported:").removeSuffix(">").trim()
        } else if (modality == UnrecognizedModality.ACOUSTIC_SOUND) {
            conceptSlug
        } else {
            ""
        }
        val featAlias = query?.featureId?.takeIf { it.isNotBlank() && it != "F4419" } ?: ""

        val regSpec = GlyphstreamRegistry.registerStructuralGrowthConcept(
            conceptId = conceptSlug,
            glyphSymbol = if (modality == UnrecognizedModality.ACOUSTIC_SOUND) "♬" else "❖",
            category = GlyphConceptCategory.ENTITY,
            description = llmBriefDescription,
            acousticClassAlias = acAlias.ifBlank { null },
            featureIdAlias = featAlias.ifBlank { null },
        )

        SentiaLearningComponentDb.teachComponentFromLive(
            context = appCtx,
            name = cleanLabel,
            category = catLabel,
            description = llmBriefDescription,
            verificationCue = verifyCue,
            vector = vector,
        )

        val now = System.currentTimeMillis()
        val rec = StructuralGrowthRecord(
            id = "sg_${conceptSlug.lowercase(Locale.US)}_${now % 100000}",
            conceptId = regSpec.conceptId,
            userLabel = cleanLabel,
            modality = modality.name,
            featureId = featAlias,
            acousticClassAlias = acAlias,
            llmBriefDescription = llmBriefDescription,
            verificationCue = verifyCue,
            llmBackendUsed = llmBackendUsed,
            createdAtMs = now,
        )
        synchronized(this) {
            val cur = ArrayList(listGrowthRecords(appCtx))
            cur.removeAll { it.conceptId == rec.conceptId }
            cur.add(0, rec)
            cachedRecords = cur
            persistRecordsLocked(appCtx, cur)
        }

        runCatching {
            SenviaWorkspaceRoot.get(appCtx).grove.proposeGenerated(
                GeneratedProposal(
                    proposedType = GroveObjectType.AXIOM,
                    proposedTitle = "Structural Growth: $cleanLabel (${regSpec.glyphCode})",
                    domain = "ont.structural_growth",
                    symbolicRepr = "${regSpec.glyphSymbol} ${regSpec.conceptId} [${regSpec.glyphCode}]",
                    bodyText = "$llmBriefDescription\n\nCue: $verifyCue\nNotes: $userNotes\nBackend: $llmBackendUsed",
                    engine = "sentia-structural-growth",
                    model = llmBackendUsed,
                )
            )
        }
        runCatching { GlyphstreamBus.onRequestDomainSample?.invoke(vector.domainMode) }
        return rec
    }

    fun showUnknownPhenomenonQueryDialog(
        activity: Activity,
        query: UnrecognizedPhenomenonQuery?,
        liveVector: SentiaLearningComponentDb.LiveSensoryVector? = null,
        onCompleted: ((StructuralGrowthRecord) -> Unit)? = null,
    ) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val vec = liveVector ?: SentiaLearningComponentDb.sampleLiveSensoryVector()
        val activeQuery = query ?: GlyphstreamBus.latestUnrecognizedQueries.firstOrNull()
        val inferredModality = activeQuery?.modality ?: when {
            vec.hasRealVisualFrame && (!vec.hasActiveAcoustic || vec.foregroundContour01 > 0.25f) -> UnrecognizedModality.VISUAL_OBJECT
            vec.hasActiveAcoustic -> UnrecognizedModality.ACOUSTIC_SOUND
            else -> UnrecognizedModality.MULTIMODAL_FEATURE
        }

        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val pad = (14 * d).roundToInt()

        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.CARD_TOP)
            setPadding(pad, pad, pad, pad)
        }
        col.addView(TextView(activity).apply {
            typeface = tf
            textSize = 11.4f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "❓ ${inferredModality.label} — WHAT IS THIS?"
            setPadding(0, 0, 0, (4 * d).roundToInt())
        })
        col.addView(TextView(activity).apply {
            typeface = tf
            textSize = 10.0f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = buildString {
                if (activeQuery != null) {
                    appendLine(activeQuery.observedCueSummary)
                }
                append(
                    String.format(
                        Locale.US,
                        "Sensors: %.0f Hz (H=%.0f%%) • Sobel %.0f%% • RGB (%.2f, %.2f, %.2f)",
                        vec.centroidHz,
                        vec.harmonicity01 * 100f,
                        vec.edgeDensity01 * 100f,
                        vec.meanR01,
                        vec.meanG01,
                        vec.meanB01,
                    )
                )
            }
            setPadding(0, 0, 0, (8 * d).roundToInt())
        })

        fun mkInput(hintTxt: String): EditText = EditText(activity).apply {
            typeface = tf
            textSize = 11.5f
            hint = hintTxt
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (8 * d).roundToInt() }
        }

        val nameInput = mkInput("What is this sound or visual object? (e.g., Barn Owl, Coolant Pump)")
        val notesInput = mkInput("Optional user observation or context")
        val statusTv = TextView(activity).apply {
            typeface = tf
            textSize = 9.8f
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            text = "Sentia will ask the local LLM for a brief structural description and grow the database & glyph registry."
        }
        col.addView(nameInput)
        col.addView(notesInput)
        col.addView(statusTv)
        SenviaPreferences.applyGlobalTypography(col, activity, forceTraversal = true)

        val sv = ScrollView(activity).apply { addView(col) }
        val dlg = AlertDialog.Builder(activity)
            .setTitle("🧠 Structural Growth Query")
            .setView(sv)
            .setPositiveButton("Ask LLM & Grow DB", null)
            .setNegativeButton("Dismiss", null)
            .create()
        dlg.show()

        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { btn ->
            val label = nameInput.text?.toString()?.trim().orEmpty()
            if (label.isEmpty()) {
                nameInput.error = "Please tell Sentia what this sound or object is"
                return@setOnClickListener
            }
            val notes = notesInput.text?.toString()?.trim().orEmpty()
            btn.isEnabled = false
            statusTv.setTextColor(SenviaUiChrome.ACCENT_GOLD)
            statusTv.text = "Passing through Sentia LLM for brief structural description..."
            Thread({
                val (briefDesc, backendUsed) = queryLlmForBriefStructuralDescription(
                    context = activity.applicationContext,
                    userLabel = label,
                    modality = inferredModality,
                    userNotes = notes,
                    query = activeQuery,
                    vector = vec,
                )
                val record = commitStructuralGrowth(
                    context = activity.applicationContext,
                    userLabel = label,
                    modality = inferredModality,
                    userNotes = notes,
                    query = activeQuery,
                    vector = vec,
                    llmBriefDescription = briefDesc,
                    llmBackendUsed = backendUsed,
                )
                SenviaSafeUi.runOnUiIfAlive(activity, "SentiaStructuralGrowth#done") {
                    runCatching { dlg.dismiss() }
                    Toast.makeText(
                        activity,
                        "Database grew: ${record.userLabel} [${record.conceptId}] ($backendUsed)",
                        Toast.LENGTH_LONG,
                    ).show()
                    onCompleted?.invoke(record)
                }
            }, "sentia-structural-growth").apply { isDaemon = true; start() }
        }
    }
}

/**
 * Phase 3 — Sentia Backend + Coding/Engineering LLM Tool-Calling Pipeline (`SentiaEngineeringToolPipeline`):
 *
 * Implements the structured local-loopback (`127.0.0.1:8088`) Engineering Tool-Calling Contract,
 * mandatory 7-D SI CAB-01 dimensional safety gating (`GroveCab01Gate`), and closed-loop
 * Iterative Design-Test-Refine automation across all 6 SenviaOS simulators:
 *   1. `cad_generate_parametric_mesh(spec)` — synthesizes validated `.obj` geometry, binds SI
 *      materials (`GroveEngineeringAndMaterialsTables`), and compiles full rigid-body physics.
 *   2. `weather_set_synoptic_scenario(noaa_station, history_hours, storm_profile)` — configures
 *      deterministic NOAA history->forecast replay or stress-test weather in Sanctuary & Flight Sim.
 *   3. `sim_spawn_scenario(sim_target, asset_bundle, initial_conditions)` — hot-swaps compiled
 *      physics assets into any target simulator and executes live physics verification steps.
 *   4. `sim_read_telemetry_snapshot(sim_target)` — streams live forces, energy ledger error,
 *      structural stress, flight stability, hydrostatic margins, or ecological metrics back to Sentia.
 *   5. `cab01_validate_equation(equation, category, params)` — 7-D SI dimensional safety gate.
 *   6. `runDesignTestRefineLoop(brief)` — autonomous plain-English design -> verify -> compile ->
 *      simulate -> inspect telemetry -> revise -> re-test loop.
 */
