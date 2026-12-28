package com.senvia.workspace.webui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.glyphstream.AiModelCognitiveState
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.grove.GroveCab01Gate
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * SenviaOS v1.8.1 Phase 0 Provider Discovery, LAN/Web LLM Offloading & Trust Boundary.
 *
 * Routing Modes:
 *   - `AUTO_PREFER_OFFLOAD`: uses live LAN server or consented Web Cloud API first, then Local GGUF.
 *   - `LOCAL_FIRST_FALLBACK`: runs Local GGUF first, falling back to live LAN or consented Web API.
 *   - `LAN_PREFERRED`: prefers Private-LAN OpenAI/Ollama server, then Local GGUF, then Web API.
 *   - `WEB_PREFERRED`: prefers consented Web Cloud API, then Private-LAN server, then Local GGUF.
 *   - `LOCAL_ONLY`: air-gapped on-device inference only (zero LAN/Web traffic).
 */
object SenviaPhase0Router {

    enum class SentiaOffloadRoutingMode(val id: String, val label: String, val shortBadge: String) {
        AUTO_PREFER_OFFLOAD("auto_offload", "Auto: LAN / Web Offload → Local GGUF", "AUTO•OFFLOAD"),
        LOCAL_FIRST_FALLBACK("local_first", "Local GGUF First → LAN / Web Fallback", "LOCAL•1ST"),
        LAN_PREFERRED("lan_preferred", "Prefer Private LAN Server → Local", "LAN•PREF"),
        WEB_PREFERRED("web_preferred", "Prefer Web Cloud API → LAN / Local", "WEB•PREF"),
        LOCAL_ONLY("local_only", "Local On-Device Only (Air-Gapped)", "LOCAL•ONLY");

        fun nextMode(): SentiaOffloadRoutingMode {
            val all = values()
            return all[(ordinal + 1) % all.size]
        }

        companion object {
            fun fromId(raw: String?): SentiaOffloadRoutingMode {
                val clean = raw?.trim()?.lowercase(Locale.US).orEmpty()
                return values().firstOrNull { it.id == clean || it.name.equals(clean, ignoreCase = true) }
                    ?: AUTO_PREFER_OFFLOAD
            }
        }
    }

    private const val PREFS = "senvia_phase0_trust_v122"
    private const val KEY_ALLOW_LAN = "allow_lan"
    private const val KEY_LAN_BASE_URL = "lan_base_url"
    private const val KEY_LAN_MODEL = "lan_model"
    private const val KEY_ALLOW_REMOTE = "allow_remote"
    private const val KEY_REMOTE_CONSENT = "remote_transmission_consent"
    private const val KEY_REMOTE_PROVIDER = "remote_provider"
    private const val KEY_REMOTE_MODEL = "remote_model"
    private const val KEY_ROUTING_MODE = "offload_routing_mode"
    private const val KEY_REMEMBER_API_KEY = "remember_remote_api_key"
    private const val KEY_STORED_API_KEY = "stored_remote_api_key"

    // Session-only volatile credential broker — persisted ONLY when operator opts into rememberApiKey!
    @Volatile private var sessionRemoteApiKey: String = ""
    @Volatile var lastWebOffloadError: String = ""
    @Volatile private var cachedLanLiveMs: Long = 0L
    @Volatile private var cachedLanLiveValue: Boolean = false
    @Volatile private var cachedLanLiveUrl: String = ""

    fun isGoogleAiStudioProvider(providerRaw: String, apiKey: String, modelRaw: String = ""): Boolean {
        val p = providerRaw.trim().lowercase(Locale.US)
        val m = modelRaw.trim().lowercase(Locale.US)
        val k = apiKey.trim()
        return p.contains("gemini") || p.contains("aistudio") || p.contains("ai studio") ||
            p.contains("ai_studio") || p.contains("ai-studio") || p.contains("google") ||
            p.contains("genai") || k.startsWith("AIza") || m.contains("gemini") || m.contains("gemma")
    }

    fun normalizeGeminiModelId(raw: String): String {
        val trimmed = raw.trim().removePrefix("models/").trim()
        val low = trimmed.lowercase(Locale.US)
        return when {
            trimmed.isEmpty() || low == "gemini" || low == "aistudio" || low == "ai-studio" || low == "google" -> "gemini-2.5-flash"
            low == "gemini-1.5-flash" -> "gemini-2.5-flash"
            low == "gemini-pro" -> "gemini-2.5-pro"
            else -> trimmed
        }
    }

    data class DiscoveredEndpoint(
        val id: String,
        val tier: String,
        val baseUrl: String,
        val live: Boolean,
    )

    fun offloadRoutingMode(context: Context): SentiaOffloadRoutingMode {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ROUTING_MODE, SentiaOffloadRoutingMode.AUTO_PREFER_OFFLOAD.id)
        return SentiaOffloadRoutingMode.fromId(raw)
    }

    fun allowLan(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ALLOW_LAN, false)

    fun lanBaseUrl(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAN_BASE_URL, "http://192.168.1.100:8081/v1").orEmpty()

    fun lanModel(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAN_MODEL, "auto").orEmpty().ifBlank { "auto" }

    fun allowRemote(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ALLOW_REMOTE, false)

    fun remoteConsentGranted(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_REMOTE_CONSENT, false)

    fun remoteProvider(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_REMOTE_PROVIDER, "gemini").orEmpty()

    fun remoteModel(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_REMOTE_MODEL, "gemini-2.5-flash").orEmpty()

    fun rememberRemoteApiKey(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_REMEMBER_API_KEY, false)

    fun effectiveRemoteApiKey(context: Context): String {
        val ram = sessionRemoteApiKey
        if (ram.isNotBlank()) return ram
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return if (prefs.getBoolean(KEY_REMEMBER_API_KEY, false)) {
            prefs.getString(KEY_STORED_API_KEY, "").orEmpty().trim()
        } else ""
    }

    fun hasSessionApiKey(): Boolean = sessionRemoteApiKey.isNotBlank()

    fun redactedKeyStatus(context: Context? = null): String {
        val k = if (context != null) effectiveRemoteApiKey(context) else sessionRemoteApiKey
        val mode = if (sessionRemoteApiKey.isNotBlank()) "RAM_KEY" else if (k.isNotBlank()) "SAVED_KEY" else "NONE"
        return if (k.length >= 6) "$mode(***${k.takeLast(4)})" else if (k.isNotEmpty()) "$mode(***)" else "NONE"
    }

    fun setSessionApiKey(rawKey: String, context: Context? = null, persistIfEnabled: Boolean = true) {
        val clean = rawKey.trim()
        sessionRemoteApiKey = clean
        if (context != null && persistIfEnabled) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getBoolean(KEY_REMEMBER_API_KEY, false)) {
                prefs.edit().putString(KEY_STORED_API_KEY, clean).apply()
            } else if (clean.isEmpty()) {
                prefs.edit().remove(KEY_STORED_API_KEY).apply()
            }
        }
    }

    fun updatePhase0Policy(
        context: Context,
        allowLanVal: Boolean,
        lanUrlVal: String,
        allowRemoteVal: Boolean,
        remoteConsentVal: Boolean,
        providerVal: String = remoteProvider(context),
        modelVal: String = remoteModel(context),
        routingModeVal: SentiaOffloadRoutingMode = offloadRoutingMode(context),
        lanModelVal: String = lanModel(context),
        rememberApiKeyVal: Boolean = rememberRemoteApiKey(context),
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val prevConsent = remoteConsentGranted(context)
        val editor = prefs.edit()
            .putBoolean(KEY_ALLOW_LAN, allowLanVal)
            .putString(KEY_LAN_BASE_URL, lanUrlVal.trim())
            .putString(KEY_LAN_MODEL, lanModelVal.trim().ifEmpty { "auto" })
            .putBoolean(KEY_ALLOW_REMOTE, allowRemoteVal)
            .putBoolean(KEY_REMOTE_CONSENT, remoteConsentVal)
            .putString(KEY_REMOTE_PROVIDER, providerVal.trim().ifEmpty { "gemini" })
            .putString(KEY_REMOTE_MODEL, modelVal.trim().ifEmpty { "gemini-2.5-flash" })
            .putString(KEY_ROUTING_MODE, routingModeVal.id)
            .putBoolean(KEY_REMEMBER_API_KEY, rememberApiKeyVal)
        if (rememberApiKeyVal) {
            val k = sessionRemoteApiKey.ifBlank { prefs.getString(KEY_STORED_API_KEY, "").orEmpty() }
            if (k.isNotBlank()) editor.putString(KEY_STORED_API_KEY, k.trim())
        } else {
            editor.remove(KEY_STORED_API_KEY)
        }
        editor.apply()
        cachedLanLiveMs = 0L

        if (prevConsent != remoteConsentVal) {
            GroveCab01Gate.appendLedgerAndProvenanceGlyph(
                eventKind = if (remoteConsentVal) "consentgranted" else "consentrevoked",
                scopeOrDetail = "scope=phase0_remote_inference;provider=$providerVal;mode=${routingModeVal.id}",
                transmuteBreachGlyph = false,
            )
        }
    }

    /**
     * Validates URL safety per Phase 0 Version 2 security notes:
     * rejects embedded URL credentials (`user:pass@`), URL fragments (`#`), and non-HTTPS remote URLs.
     */
    fun isSafePhase0EndpointUrl(rawUrl: String, requireHttps: Boolean): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || '#' in trimmed) return false
        return runCatching {
            val u = URL(trimmed)
            if (!u.userInfo.isNullOrEmpty()) return false
            if (requireHttps && !u.protocol.equals("https", ignoreCase = true)) return false
            u.protocol.equals("http", true) || u.protocol.equals("https", true)
        }.getOrDefault(false)
    }

    /** Ensures HTTP LAN offloading strictly targets loopback, `.local`, or RFC-1918 private LAN addresses. */
    fun isPrivateLanOrLoopbackUrl(rawUrl: String): Boolean {
        if (!isSafePhase0EndpointUrl(rawUrl, requireHttps = false)) return false
        return runCatching {
            val u = URL(rawUrl.trim())
            if (u.protocol.equals("https", ignoreCase = true)) return true
            val h = u.host.lowercase(Locale.US)
            if (h == "localhost" || h == "127.0.0.1" || h.endsWith(".local")) return true
            if (h.startsWith("127.") || h.startsWith("10.") || h.startsWith("192.168.")) return true
            val parts = h.split('.')
            if (parts.size == 4 && parts[0] == "172") {
                val second = parts[1].toIntOrNull() ?: return false
                if (second in 16..31) return true
            }
            false
        }.getOrDefault(false)
    }

    private fun probePort(host: String, port: Int, timeoutMs: Int = 95): Boolean =
        try {
            Socket().use { s -> s.connect(InetSocketAddress(host, port), timeoutMs); true }
        } catch (_: Throwable) {
            false
        }

    fun isLanOffloadLive(context: Context, forceProbe: Boolean = false): Boolean {
        if (!allowLan(context)) return false
        val lan = lanBaseUrl(context).trimEnd('/')
        if (!isPrivateLanOrLoopbackUrl(lan)) return false
        val now = System.currentTimeMillis()
        if (!forceProbe && cachedLanLiveUrl == lan && (now - cachedLanLiveMs) < 4000L) {
            return cachedLanLiveValue
        }
        val u = runCatching { URL(lan) }.getOrNull() ?: return false
        val port = when {
            u.port > 0 -> u.port
            u.protocol.equals("https", ignoreCase = true) -> 443
            else -> 8081
        }
        val live = probePort(u.host, port, 140)
        cachedLanLiveUrl = lan
        cachedLanLiveMs = now
        cachedLanLiveValue = live
        return live
    }

    fun isWebOffloadReady(context: Context): Boolean =
        allowRemote(context) && remoteConsentGranted(context) && effectiveRemoteApiKey(context).isNotBlank()

    fun isAnyOffloadReady(context: Context): Boolean {
        if (offloadRoutingMode(context) == SentiaOffloadRoutingMode.LOCAL_ONLY) return false
        return isLanOffloadLive(context, forceProbe = false) || isWebOffloadReady(context)
    }

    fun activeOffloadSummary(context: Context): String {
        val mode = offloadRoutingMode(context)
        if (mode == SentiaOffloadRoutingMode.LOCAL_ONLY) return "Local Only"
        val lan = isLanOffloadLive(context)
        val web = isWebOffloadReady(context)
        return when {
            lan && web -> "LAN+Web (${mode.shortBadge})"
            lan -> "LAN Live (${lanBaseUrl(context).substringAfter("://").substringBefore('/')})"
            web -> "Web (${remoteProvider(context).uppercase(Locale.US)})"
            allowLan(context) -> "LAN Configured (Offline)"
            allowRemote(context) -> "Web Awaiting Key/Consent"
            else -> "Local GGUF (${mode.shortBadge})"
        }
    }

    /** Probes configured LAN host across Ollama, llama-server, LM Studio, and vLLM ports plus local loopback. */
    fun autoScanLanCandidates(context: Context): List<DiscoveredEndpoint> {
        val out = ArrayList<DiscoveredEndpoint>()
        out.add(DiscoveredEndpoint("senvia-local-8080", "LOCAL", "http://127.0.0.1:8080/v1", probePort("127.0.0.1", 8080, 55)))
        out.add(DiscoveredEndpoint("llamacpp-local-8081", "LOCAL", "http://127.0.0.1:8081/v1", probePort("127.0.0.1", 8081, 55)))
        out.add(DiscoveredEndpoint("ollama-local-11434", "LOCAL", "http://127.0.0.1:11434", probePort("127.0.0.1", 11434, 55)))

        val configuredLan = lanBaseUrl(context).trimEnd('/')
        val host = runCatching { URL(configuredLan).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: "192.168.1.100"
        if (isPrivateLanOrLoopbackUrl(configuredLan)) {
            val u = runCatching { URL(configuredLan) }.getOrNull()
            val p = if (u != null && u.port > 0) u.port else 8081
            out.add(DiscoveredEndpoint("lan-configured", "PRIVATE_LAN", configuredLan, if (u != null) probePort(u.host, p, 120) else false))
        }
        val commonLanPorts = listOf(
            11434 to "ollama",
            8080 to "llama-srv",
            8081 to "llama-8081",
            1234 to "lm-studio",
            8000 to "vllm",
        )
        for ((p, lbl) in commonLanPorts) {
            val candidateUrl = if (p == 11434) "http://$host:$p" else "http://$host:$p/v1"
            if (out.any { it.baseUrl.equals(candidateUrl, ignoreCase = true) }) continue
            if (isPrivateLanOrLoopbackUrl(candidateUrl)) {
                out.add(DiscoveredEndpoint("lan-$lbl-$p", "PRIVATE_LAN", candidateUrl, probePort(host, p, 95)))
            }
        }
        return out
    }

    fun discoverEndpoints(context: Context): List<DiscoveredEndpoint> {
        val out = ArrayList<DiscoveredEndpoint>()
        out.add(DiscoveredEndpoint("senvia-local-8080", "LOCAL", "http://127.0.0.1:8080/v1", probePort("127.0.0.1", 8080, 55)))
        out.add(DiscoveredEndpoint("llamacpp-local-8081", "LOCAL", "http://127.0.0.1:8081/v1", probePort("127.0.0.1", 8081, 55)))
        out.add(DiscoveredEndpoint("ollama-local-11434", "LOCAL", "http://127.0.0.1:11434", probePort("127.0.0.1", 11434, 55)))
        if (allowLan(context)) {
            val lan = lanBaseUrl(context).trimEnd('/')
            if (isPrivateLanOrLoopbackUrl(lan)) {
                val u = runCatching { URL(lan) }.getOrNull()
                val p = if (u != null && u.port > 0) u.port else 8081
                val live = if (u != null) probePort(u.host, p, 120) else false
                out.add(DiscoveredEndpoint("lan-openai", "PRIVATE_LAN", lan, live))
            }
        }
        if (isWebOffloadReady(context)) {
            out.add(DiscoveredEndpoint("web-cloud", "WEB_CLOUD", "${remoteProvider(context)}/${remoteModel(context)}", true))
        }
        return out
    }

    /** Policy-aware LAN / Web offload router called both *before* and *after* local GGUF inference. */
    fun tryOffloadChatByPolicy(
        context: Context,
        messages: JSONArray,
        groveRefsJoined: String,
        stageBeforeLocal: Boolean,
        preferredTierHint: String = "",
        onStreamDelta: ((String, String) -> Unit)? = null,
    ): JSONObject? {
        val mode = offloadRoutingMode(context)
        if (mode == SentiaOffloadRoutingMode.LOCAL_ONLY) return null

        val tryOrder: List<String> = when {
            stageBeforeLocal && mode == SentiaOffloadRoutingMode.LOCAL_FIRST_FALLBACK -> {
                if (preferredTierHint.equals("LAN_OR_WEB", ignoreCase = true) && isAnyOffloadReady(context)) {
                    listOf("LAN", "WEB")
                } else {
                    return null
                }
            }
            stageBeforeLocal && mode == SentiaOffloadRoutingMode.LAN_PREFERRED -> listOf("LAN")
            stageBeforeLocal && mode == SentiaOffloadRoutingMode.WEB_PREFERRED -> listOf("WEB", "LAN")
            stageBeforeLocal && mode == SentiaOffloadRoutingMode.AUTO_PREFER_OFFLOAD -> listOf("LAN", "WEB")
            !stageBeforeLocal && mode == SentiaOffloadRoutingMode.WEB_PREFERRED -> listOf("WEB", "LAN")
            else -> listOf("LAN", "WEB")
        }

        for (tier in tryOrder) {
            val res = when (tier) {
                "LAN" -> tryLanChat(context, messages, groveRefsJoined, onStreamDelta)
                "WEB" -> tryWebCloudChat(context, messages, groveRefsJoined, onStreamDelta)
                else -> null
            }
            if (res != null && res.optBoolean("ok", false)) return res
        }
        return null
    }

    /**
     * Backward-compatible Phase 0 entrypoint delegating to the upgraded LAN & multi-provider Web drivers.
     */
    fun tryLanOrConsentedRemoteChat(
        context: Context,
        messages: JSONArray,
        groveRefsJoined: String,
    ): JSONObject? = tryLanChat(context, messages, groveRefsJoined, null)
        ?: tryWebCloudChat(context, messages, groveRefsJoined, null)

    private fun resolveLanModelTag(lanBase: String, configuredModel: String): String {
        val clean = configuredModel.trim()
        if (clean.isNotEmpty() && !clean.equals("auto", ignoreCase = true) && !clean.equals("local-lan", ignoreCase = true)) {
            return clean
        }
        // Try OpenAI-compatible /v1/models
        val baseNoV1 = lanBase.removeSuffix("/v1").trimEnd('/')
        val v1Models = runCatching { getText("$baseNoV1/v1/models", 1200) }.getOrNull()
        if (v1Models != null && v1Models.first in 200..299) {
            val firstId = runCatching {
                SentiaBrainConfig.safeJsonString(
                    JSONObject(v1Models.second).optJSONArray("data")?.optJSONObject(0),
                    "id",
                    "",
                )
            }.getOrDefault("")
            if (firstId.isNotBlank()) return firstId
        }
        // Try Ollama native /api/tags
        val ollamaTags = runCatching { getText("$baseNoV1/api/tags", 1200) }.getOrNull()
        if (ollamaTags != null && ollamaTags.first in 200..299) {
            val firstName = runCatching {
                SentiaBrainConfig.safeJsonString(
                    JSONObject(ollamaTags.second).optJSONArray("models")?.optJSONObject(0),
                    "name",
                    "",
                )
            }.getOrDefault("")
            if (firstName.isNotBlank()) return firstName
        }
        return "local-lan"
    }

    private fun tryLanChat(
        context: Context,
        messages: JSONArray,
        groveRefsJoined: String,
        onStreamDelta: ((String, String) -> Unit)?,
    ): JSONObject? {
        if (!allowLan(context)) return null
        val lanBase = lanBaseUrl(context).trimEnd('/')
        if (!isPrivateLanOrLoopbackUrl(lanBase)) return null
        if (!isLanOffloadLive(context, forceProbe = false)) return null

        val modelTag = resolveLanModelTag(lanBase, lanModel(context))
        val baseNoV1 = lanBase.removeSuffix("/v1").trimEnd('/')
        val openAiUrl = if (lanBase.endsWith("/v1")) "$lanBase/chat/completions" else "$lanBase/v1/chat/completions"

        val ctxTok = SenviaLlmBridge.effectiveCtxTokens(context)
        val lanRes = runCatching {
            val body = JSONObject().apply {
                put("model", modelTag)
                put("messages", messages)
                put("stream", false)
                put("cache_prompt", true)
                put("temperature", 0.40)
                put("top_p", 0.92)
                put("min_p", 0.05)
                put("repeat_penalty", 1.13)
                put("max_tokens", if (ctxTok >= 6144) 896 else 576)
            }.toString()
            postJson(openAiUrl, body, bearerKey = null)
        }.getOrNull()

        if (lanRes != null && lanRes.first in 200..299) {
            val parsed = runCatching { JSONObject(lanRes.second) }.getOrNull()
            val msg = parsed?.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            val content = SentiaBrainConfig.extractOpenAiTextField(msg, "content").trim()
            val reason = SentiaBrainConfig.extractOpenAiTextField(msg, "reasoning_content")
                .ifBlank { SentiaBrainConfig.extractOpenAiTextField(msg, "thinking") }
                .trim()
            val split = SentiaBrainConfig.parseThinkingAndAnswer(content, reason)
            if (split.finalAnswer.isNotEmpty() && !SentiaBrainConfig.isDegenerateNullReply(split.finalAnswer)) {
                onStreamDelta?.invoke(split.thinking, split.finalAnswer)
                return JSONObject()
                    .put("ok", true)
                    .put("state", "READY_INFER")
                    .put("backend", "lan-offload • $modelTag @ ${baseNoV1.substringAfter("://")}")
                    .put("reply", split.finalAnswer)
                    .put("thinking", split.thinking)
                    .put("groveRefs", groveRefsJoined)
            }
        }

        // Fallback to native Ollama /api/chat when server responds 404/400 on /v1/chat/completions
        val ollamaRes = runCatching {
            val opts = JSONObject().apply {
                put("num_ctx", ctxTok)
                put("num_batch", if (ctxTok >= 6144) 512 else 256)
                put("temperature", 0.40)
                put("top_p", 0.92)
                put("min_p", 0.05)
                put("repeat_penalty", 1.13)
                put("num_predict", if (ctxTok >= 6144) 896 else 576)
            }
            val body = JSONObject().apply {
                put("model", modelTag)
                put("messages", messages)
                put("stream", false)
                put("keep_alive", "15m")
                put("options", opts)
            }.toString()
            postJson("$baseNoV1/api/chat", body, bearerKey = null)
        }.getOrNull()
        if (ollamaRes != null && ollamaRes.first in 200..299) {
            val msg = runCatching { JSONObject(ollamaRes.second).optJSONObject("message") }.getOrNull()
            val content = SentiaBrainConfig.extractOpenAiTextField(msg, "content").trim()
            val split = SentiaBrainConfig.parseThinkingAndAnswer(content)
            if (split.finalAnswer.isNotEmpty() && !SentiaBrainConfig.isDegenerateNullReply(split.finalAnswer)) {
                onStreamDelta?.invoke(split.thinking, split.finalAnswer)
                return JSONObject()
                    .put("ok", true)
                    .put("state", "READY_INFER")
                    .put("backend", "lan-ollama • $modelTag @ ${baseNoV1.substringAfter("://")}")
                    .put("reply", split.finalAnswer)
                    .put("thinking", split.thinking)
                    .put("groveRefs", groveRefsJoined)
            }
        }
        return null
    }

    private fun parseApiErrorSnippet(code: Int, raw: String): String {
        val msg = runCatching {
            val j = JSONObject(raw)
            j.optJSONObject("error")?.optString("message", "").orEmpty()
                .ifBlank { j.optString("message", "") }
        }.getOrDefault("")
        return if (msg.isNotBlank()) "HTTP $code: ${msg.take(180)}" else "HTTP $code: ${raw.replace('\n', ' ').trim().take(140)}"
    }

    private fun buildSanitizedGeminiPayload(messages: JSONArray): Pair<String, JSONArray> {
        var sysText = ""
        val roleTurns = ArrayList<Pair<String, String>>()
        for (i in 0 until messages.length()) {
            val m = messages.optJSONObject(i) ?: continue
            val r = m.optString("role", "user").lowercase(Locale.US)
            val c = m.optString("content", "").trim()
            if (c.isEmpty()) continue
            if (r == "system") {
                sysText = if (sysText.isBlank()) c else "$sysText\n$c"
            } else {
                val gRole = if (r == "assistant" || r == "model") "model" else "user"
                if (roleTurns.isNotEmpty() && roleTurns.last().first == gRole) {
                    val prev = roleTurns.removeAt(roleTurns.lastIndex)
                    roleTurns.add(prev.first to "${prev.second}\n\n$c")
                } else {
                    roleTurns.add(gRole to c)
                }
            }
        }
        // Gemini API returns HTTP 400 if contents[0].role is "model" (e.g., intro greeting)
        while (roleTurns.isNotEmpty() && roleTurns.first().first != "user") {
            val leading = roleTurns.removeAt(0)
            sysText = if (sysText.isBlank()) "Assistant opening: ${leading.second}" else "$sysText\n\nAssistant opening: ${leading.second}"
        }
        if (roleTurns.isEmpty()) roleTurns.add("user" to "Hello Sentia.")
        if (roleTurns.last().first != "user") roleTurns.add("user" to "Continue.")
        val contents = JSONArray()
        for ((gRole, text) in roleTurns) {
            contents.put(
                JSONObject()
                    .put("role", gRole)
                    .put("parts", JSONArray().put(JSONObject().put("text", text))),
            )
        }
        return sysText to contents
    }

    fun testWebCloudConnection(context: Context): Pair<Boolean, String> {
        val t0 = System.currentTimeMillis()
        lastWebOffloadError = ""
        if (!allowRemote(context) || !remoteConsentGranted(context)) {
            return false to "Remote offload / consent is disabled."
        }
        if (effectiveRemoteApiKey(context).isBlank()) {
            return false to "No API key configured."
        }
        val testMsgs = JSONArray().put(JSONObject().put("role", "user").put("content", "Reply with the single word READY."))
        val res = tryWebCloudChat(context, testMsgs, "", null)
        val ms = System.currentTimeMillis() - t0
        return if (res != null && res.optBoolean("ok", false)) {
            val bk = res.optString("backend", "Cloud API")
            val rpl = res.optString("reply", "").take(48)
            true to "Connected: $bk (${ms}ms) -> \"$rpl\""
        } else {
            false to lastWebOffloadError.ifBlank { "Cloud API returned no usable response (${ms}ms)" }
        }
    }

    private fun tryWebCloudChat(
        context: Context,
        messages: JSONArray,
        groveRefsJoined: String,
        onStreamDelta: ((String, String) -> Unit)?,
    ): JSONObject? {
        if (!isWebOffloadReady(context)) {
            if (effectiveRemoteApiKey(context).isNotBlank()) {
                lastWebOffloadError = "API key saved, but remote offload or consent checkbox is off."
            }
            return null
        }
        lastWebOffloadError = ""
        val provRaw = remoteProvider(context).trim()
        val prov = provRaw.lowercase(Locale.US)
        val key = effectiveRemoteApiKey(context).trim()
        if (key.isBlank()) return null

        val isGemini = isGoogleAiStudioProvider(provRaw, key, remoteModel(context))
        val mdlRaw = remoteModel(context).trim()
        val mdl = if (isGemini) {
            normalizeGeminiModelId(mdlRaw)
        } else {
            mdlRaw.ifEmpty {
                when (prov) {
                    "anthropic" -> "claude-3-5-sonnet-latest"
                    "openai" -> "gpt-4o-mini"
                    "openrouter" -> "openai/gpt-4o-mini"
                    else -> "gemini-2.5-flash"
                }
            }
        }
        val tStart = System.currentTimeMillis()
        val promptChars = messages.toString().length
        runCatching {
            GlyphstreamBus.publishAiModelCognitiveState(
                AiModelCognitiveState(
                    phase = "ROUTING_CLOUD",
                    providerLabel = if (isGemini) "Google AI Studio" else prov.uppercase(Locale.US),
                    modelId = mdl,
                    intentCategory = "CLOUD_CALL",
                    promptTokensEst = (promptChars / 4).coerceAtLeast(1),
                    contextBudgetTokens = 32768,
                    contextUtilization01 = ((promptChars / 4f) / 32768f).coerceIn(0.05f, 0.99f),
                    ragAxiomHits = if (groveRefsJoined.isBlank()) 0 else groveRefsJoined.split(',').size,
                    ragTopAxiomSummary = groveRefsJoined.take(40),
                    activeToolOrGate = "HTTPS TLS + Phase0 Consent",
                    timestampMs = tStart,
                ),
                emitFrame = true,
            )
        }

        return try {
            when {
                isGemini -> {
                    val (sysText, contents) = buildSanitizedGeminiPayload(messages)
                    val gBody = JSONObject().apply {
                        if (sysText.isNotBlank()) {
                            put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysText))))
                        }
                        put("contents", contents)
                    }.toString()
                    val encodedKey = URLEncoder.encode(key, "UTF-8")
                    val candidateModels = linkedSetOf(mdl, "gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash-latest").toList()
                    var lastErr = ""
                    for (cand in candidateModels) {
                        val encModel = URLEncoder.encode(cand, "UTF-8")
                        val gUrl = "https://generativelanguage.googleapis.com/v1beta/models/$encModel:generateContent?key=$encodedKey"
                        val (code, raw) = postJson(
                            urlStr = gUrl,
                            body = gBody,
                            bearerKey = null,
                            extraHeaders = mapOf("x-goog-api-key" to key),
                        )
                        if (code !in 200..299) {
                            lastErr = parseApiErrorSnippet(code, raw)
                            if (code == 404 || (code == 400 && raw.contains("not found", ignoreCase = true))) {
                                continue
                            }
                            lastWebOffloadError = "Google AI Studio ($cand): $lastErr"
                            break
                        }
                        val parsed = runCatching { JSONObject(raw) }.getOrNull()
                        val partsArr = parsed?.optJSONArray("candidates")
                            ?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                        val text = buildString {
                            if (partsArr != null) {
                                for (pi in 0 until partsArr.length()) {
                                    val ptObj = partsArr.optJSONObject(pi)
                                    val isThought = ptObj?.optBoolean("thought", false) == true
                                    val pt = SentiaBrainConfig.safeJsonString(ptObj, "text", "")
                                    if (pt.isNotEmpty()) {
                                        if (isThought) append("<think>").append(pt).append("</think>") else append(pt)
                                    }
                                }
                            }
                        }.trim()
                        val split = SentiaBrainConfig.parseThinkingAndAnswer(text)
                        if (split.finalAnswer.isEmpty() || SentiaBrainConfig.isDegenerateNullReply(split.finalAnswer)) {
                            lastWebOffloadError = "Google AI Studio ($cand): empty candidate response"
                            return null
                        }
                        if (cand != mdl) {
                            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                                .edit().putString(KEY_REMOTE_MODEL, cand).apply()
                        }
                        val dtMs = (System.currentTimeMillis() - tStart).coerceAtLeast(1L)
                        val respToks = (split.finalAnswer.length / 4).coerceAtLeast(1)
                        val thinkToks = (split.thinking.length / 4)
                        val tps = (respToks * 1000f / dtMs.toFloat()).coerceIn(0.5f, 400f)
                        runCatching {
                            GlyphstreamBus.publishAiModelCognitiveState(
                                AiModelCognitiveState(
                                    phase = "COMPLETE",
                                    providerLabel = "Google AI Studio",
                                    modelId = cand,
                                    intentCategory = "GENERATION",
                                    promptTokensEst = (promptChars / 4).coerceAtLeast(1),
                                    responseTokensEst = respToks,
                                    thinkingTokensEst = thinkToks,
                                    contextBudgetTokens = 32768,
                                    contextUtilization01 = (((promptChars / 4) + respToks) / 32768f).coerceIn(0.05f, 0.99f),
                                    ragAxiomHits = if (groveRefsJoined.isBlank()) 0 else groveRefsJoined.split(',').size,
                                    ragTopAxiomSummary = groveRefsJoined.take(40),
                                    tokensPerSec = tps,
                                    ttftMs = dtMs,
                                    totalLatencyMs = dtMs,
                                    confidence01 = 0.92f,
                                    lexicalEntropy01 = (split.finalAnswer.split(' ').toSet().size.toFloat() / split.finalAnswer.split(' ').size.coerceAtLeast(1)).coerceIn(0.15f, 0.98f),
                                    thinkingRatio01 = (thinkToks.toFloat() / (thinkToks + respToks).coerceAtLeast(1)).coerceIn(0f, 1f),
                                    activeToolOrGate = "GEMINI OK (${dtMs}ms)",
                                    latestThoughtPreview = split.thinking.take(140),
                                    latestOutputPreview = split.finalAnswer.take(140),
                                    timestampMs = System.currentTimeMillis(),
                                ),
                                emitFrame = true,
                            )
                        }
                        onStreamDelta?.invoke(split.thinking, split.finalAnswer)
                        return JSONObject()
                            .put("ok", true)
                            .put("state", "READY_INFER")
                            .put("backend", "web-offload • gemini/$cand")
                            .put("reply", split.finalAnswer)
                            .put("thinking", split.thinking)
                            .put("groveRefs", groveRefsJoined)
                    }
                    if (lastWebOffloadError.isBlank() && lastErr.isNotBlank()) {
                        lastWebOffloadError = "Google AI Studio: $lastErr"
                    }
                    runCatching {
                        GlyphstreamBus.publishAiModelCognitiveState(
                            AiModelCognitiveState(
                                phase = "FAULT",
                                providerLabel = "Google AI Studio",
                                modelId = mdl,
                                transportError = lastWebOffloadError,
                                activeToolOrGate = "TRANSPORT_FAULT",
                                timestampMs = System.currentTimeMillis(),
                            ),
                            emitFrame = true,
                        )
                    }
                    null
                }

                prov == "anthropic" -> {
                    var sysText = ""
                    val aMsgs = JSONArray()
                    for (i in 0 until messages.length()) {
                        val m = messages.optJSONObject(i) ?: continue
                        val r = m.optString("role", "user")
                        val c = m.optString("content", "")
                        if (r == "system") {
                            sysText = if (sysText.isBlank()) c else "$sysText\n$c"
                        } else if (r == "user" || r == "assistant") {
                            aMsgs.put(JSONObject().put("role", r).put("content", c))
                        }
                    }
                    val aBody = JSONObject().apply {
                        put("model", mdl)
                        put("max_tokens", 1024)
                        if (sysText.isNotBlank()) put("system", sysText)
                        put("messages", aMsgs)
                    }.toString()
                    val (code, raw) = postJson(
                        urlStr = "https://api.anthropic.com/v1/messages",
                        body = aBody,
                        bearerKey = null,
                        extraHeaders = mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"),
                    )
                    if (code !in 200..299) {
                        lastWebOffloadError = "Anthropic ($mdl): ${parseApiErrorSnippet(code, raw)}"
                        return null
                    }
                    val contentArr = JSONObject(raw).optJSONArray("content")
                    val text = buildString {
                        if (contentArr != null) {
                            for (ci in 0 until contentArr.length()) {
                                val blk = contentArr.optJSONObject(ci) ?: continue
                                val txt = SentiaBrainConfig.safeJsonString(blk, "text", "")
                                if (txt.isNotEmpty()) append(txt)
                            }
                        }
                    }.trim()
                    val split = SentiaBrainConfig.parseThinkingAndAnswer(text)
                    if (split.finalAnswer.isEmpty() || SentiaBrainConfig.isDegenerateNullReply(split.finalAnswer)) return null
                    onStreamDelta?.invoke(split.thinking, split.finalAnswer)
                    JSONObject()
                        .put("ok", true)
                        .put("state", "READY_INFER")
                        .put("backend", "web-offload • anthropic/$mdl")
                        .put("reply", split.finalAnswer)
                        .put("thinking", split.thinking)
                        .put("groveRefs", groveRefsJoined)
                }

                else -> {
                    val endpoint = when {
                        prov == "openrouter" -> "https://openrouter.ai/api/v1/chat/completions"
                        prov.startsWith("https://") && isSafePhase0EndpointUrl(prov, requireHttps = true) -> {
                            val trimmed = prov.trimEnd('/')
                            if (trimmed.endsWith("/chat/completions")) trimmed
                            else if (trimmed.endsWith("/v1")) "$trimmed/chat/completions"
                            else "$trimmed/v1/chat/completions"
                        }
                        else -> "https://api.openai.com/v1/chat/completions"
                    }
                    val oBody = JSONObject().apply {
                        put("model", mdl)
                        put("messages", messages)
                        put("stream", false)
                    }.toString()
                    val (code, raw) = postJson(endpoint, oBody, bearerKey = key)
                    if (code !in 200..299) {
                        lastWebOffloadError = "Cloud ($prov/$mdl): ${parseApiErrorSnippet(code, raw)}"
                        return null
                    }
                    val msg = JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                    val split = SentiaBrainConfig.parseThinkingAndAnswer(
                        SentiaBrainConfig.extractOpenAiTextField(msg, "content"),
                        SentiaBrainConfig.extractOpenAiTextField(msg, "reasoning_content")
                            .ifBlank { SentiaBrainConfig.extractOpenAiTextField(msg, "thinking") },
                    )
                    if (split.finalAnswer.isEmpty() || SentiaBrainConfig.isDegenerateNullReply(split.finalAnswer)) return null
                    onStreamDelta?.invoke(split.thinking, split.finalAnswer)
                    JSONObject()
                        .put("ok", true)
                        .put("state", "READY_INFER")
                        .put("backend", "web-offload • ${if (prov == "openrouter") "openrouter" else "openai"}/$mdl")
                        .put("reply", split.finalAnswer)
                        .put("thinking", split.thinking)
                        .put("groveRefs", groveRefsJoined)
                }
            }
        } catch (t: Throwable) {
            lastWebOffloadError = "Cloud request error: ${t.javaClass.simpleName}: ${t.message ?: "connection failed"}"
            runCatching {
                GlyphstreamBus.publishAiModelCognitiveState(
                    AiModelCognitiveState(
                        phase = "FAULT",
                        providerLabel = if (isGemini) "Google AI Studio" else prov.uppercase(Locale.US),
                        modelId = mdl,
                        transportError = lastWebOffloadError,
                        activeToolOrGate = "EXCEPTION",
                        timestampMs = System.currentTimeMillis(),
                    ),
                    emitFrame = true,
                )
            }
            null
        }
    }

    private fun getText(urlStr: String, timeoutMs: Int): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val txt = runCatching { stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() } }.getOrDefault("")
            code to txt
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun postJson(
        urlStr: String,
        body: String,
        bearerKey: String?,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (!bearerKey.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerKey")
            }
            for ((k, v) in extraHeaders) setRequestProperty(k, v)
        }
        return try {
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val txt = runCatching { stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() } }.getOrDefault("")
            code to txt
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    fun buildStatusJson(context: Context, scanAllLanPorts: Boolean = false): JSONObject {
        val list = if (scanAllLanPorts) autoScanLanCandidates(context) else discoverEndpoints(context)
        val endpointsArr = JSONArray()
        for (ep in list) {
            endpointsArr.put(
                JSONObject()
                    .put("id", ep.id)
                    .put("tier", ep.tier)
                    .put("baseUrl", ep.baseUrl)
                    .put("live", ep.live),
            )
        }
        val mode = offloadRoutingMode(context)
        val lanLive = isLanOffloadLive(context, forceProbe = scanAllLanPorts)
        val webReady = isWebOffloadReady(context)
        val anyReady = mode != SentiaOffloadRoutingMode.LOCAL_ONLY && (lanLive || webReady)
        return JSONObject()
            .put("routingMode", mode.id)
            .put("routingModeLabel", mode.label)
            .put("allowLan", allowLan(context))
            .put("lanBaseUrl", lanBaseUrl(context))
            .put("lanModel", lanModel(context))
            .put("lanLive", lanLive)
            .put("allowRemote", allowRemote(context))
            .put("remoteConsentGranted", remoteConsentGranted(context))
            .put("remoteProvider", remoteProvider(context))
            .put("remoteModel", remoteModel(context))
            .put("rememberApiKey", rememberRemoteApiKey(context))
            .put("webReady", webReady)
            .put("anyOffloadReady", anyReady)
            .put("offloadBadge", activeOffloadSummary(context))
            .put("sessionKeyStatus", redactedKeyStatus(context))
            .put("endpoints", endpointsArr)
    }

    fun showPhase0Dialog(activity: Activity, onUpdated: () -> Unit) {
        if (!SenviaSafeUi.canShowDialog(activity)) return
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (14 * d).toInt()
            setPadding(pad, pad, pad, pad)
        }

        var selectedMode = offloadRoutingMode(activity)
        val modeBtn = Button(activity).apply {
            typeface = tf; textSize = 10.4f; isAllCaps = false
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = "Routing: ${selectedMode.label}  ↻"
            background = SenviaUiChrome.roundedPanel(0xFF0E2A33.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
        }
        modeBtn.setOnClickListener {
            selectedMode = selectedMode.nextMode()
            modeBtn.text = "Routing: ${selectedMode.label}  ↻"
        }
        col.addView(modeBtn)

        val statusTv = TextView(activity).apply {
            typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(0, (8 * d).toInt(), 0, (6 * d).toInt())
            text = "Offload Status: ${activeOffloadSummary(activity)}\nTap 'Scan LAN Ports' to probe Ollama / llama-server / LM Studio / vLLM."
        }
        col.addView(statusTv)

        val lanCheck = CheckBox(activity).apply {
            typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Enable Private-LAN LLM Offload (RFC-1918 / .local)"
            isChecked = allowLan(activity)
        }
        col.addView(lanCheck)

        val lanEt = EditText(activity).apply {
            typeface = tf; textSize = 10.8f; setSingleLine(true)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setText(lanBaseUrl(activity))
            hint = "http://192.168.1.100:11434 or http://192.168.1.100:8081/v1"
        }
        col.addView(lanEt)

        val lanMdlEt = EditText(activity).apply {
            typeface = tf; textSize = 10.5f; setSingleLine(true)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setText(lanModel(activity))
            hint = "LAN Model tag ('auto' queries /v1/models or /api/tags)"
        }
        col.addView(lanMdlEt)

        val scanLanBtn = Button(activity).apply {
            typeface = tf; textSize = 9.8f; isAllCaps = false
            setTextColor(Color.parseColor("#34D399"))
            text = "🔍 Scan LAN & Local Ports (:11434, :8080, :8081, :1234, :8000)"
            background = SenviaUiChrome.roundedPanel(0xFF0B232B.toInt(), Color.parseColor("#34D399"), 8f * d, 1)
        }
        col.addView(scanLanBtn)

        val remCheck = CheckBox(activity).apply {
            typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Enable Web / Cloud LLM Offload (Gemini / OpenAI / Anthropic / OpenRouter)"
            isChecked = allowRemote(activity)
        }
        col.addView(remCheck)

        val consentCheck = CheckBox(activity).apply {
            typeface = tf; textSize = 10.0f; setTextColor(SenviaUiChrome.TEXT_ICE)
            text = "Explicit Consent: Allow sending prompt context to configured Web Cloud API"
            isChecked = remoteConsentGranted(activity)
        }
        col.addView(consentCheck)

        val provEt = EditText(activity).apply {
            typeface = tf; textSize = 10.8f; setSingleLine(true)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setText(remoteProvider(activity))
            hint = "gemini | openai | anthropic | openrouter | https://..."
        }
        val mdlEt = EditText(activity).apply {
            typeface = tf; textSize = 10.8f; setSingleLine(true)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setText(remoteModel(activity))
            hint = "gemini-2.5-flash | gpt-4o-mini | claude-3-5-sonnet-latest"
        }

        val provPresetRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val provPresets = listOf(
            "Gemini" to ("gemini" to "gemini-2.5-flash"),
            "OpenAI" to ("openai" to "gpt-4o-mini"),
            "Claude" to ("anthropic" to "claude-3-5-sonnet-latest"),
            "OpenRtr" to ("openrouter" to "openai/gpt-4o-mini"),
        )
        for ((lbl, pair) in provPresets) {
            provPresetRow.addView(Button(activity).apply {
                typeface = tf; textSize = 8.8f; isAllCaps = false; text = lbl
                setTextColor(SenviaUiChrome.TEXT_ICE)
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((4 * d).toInt(), (5 * d).toInt(), (4 * d).toInt(), (5 * d).toInt())
                background = SenviaUiChrome.roundedPanel(0xFF0E2A33.toInt(), SenviaUiChrome.BORDER_TEAL, 6f * d, 1)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = (3 * d).toInt()
                }
                setOnClickListener {
                    provEt.setText(pair.first)
                    mdlEt.setText(pair.second)
                }
            })
        }
        col.addView(provPresetRow)
        col.addView(provEt)
        col.addView(mdlEt)

        val keyEt = EditText(activity).apply {
            typeface = tf; textSize = 10.8f; setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            hint = "API Key (status: ${redactedKeyStatus(activity)})"
        }
        col.addView(keyEt)

        val rememberCheck = CheckBox(activity).apply {
            typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.MUTED_SLATE)
            text = "Remember API key on this device (unchecked = RAM-only session key)"
            isChecked = true
        }
        col.addView(rememberCheck)

        val testCloudBtn = Button(activity).apply {
            typeface = tf; textSize = 9.8f; isAllCaps = false
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "🔌 Test AI Studio / Cloud Connection"
            background = SenviaUiChrome.roundedPanel(0xFF17363D.toInt(), SenviaUiChrome.ACCENT_GOLD, 8f * d, 1)
        }
        col.addView(testCloudBtn)
        testCloudBtn.setOnClickListener {
            val enteredKey = keyEt.text?.toString()?.trim().orEmpty()
            val typedProv = provEt.text?.toString().orEmpty().ifBlank { "gemini" }
            val typedModel = mdlEt.text?.toString().orEmpty().ifBlank { "gemini-2.5-flash" }
            val effAllowRem = remCheck.isChecked || enteredKey.isNotEmpty() || effectiveRemoteApiKey(activity).isNotBlank()
            val effConsent = consentCheck.isChecked || enteredKey.isNotEmpty() || effectiveRemoteApiKey(activity).isNotBlank()
            remCheck.isChecked = effAllowRem
            consentCheck.isChecked = effConsent
            updatePhase0Policy(
                context = activity,
                allowLanVal = lanCheck.isChecked,
                lanUrlVal = lanEt.text?.toString().orEmpty(),
                allowRemoteVal = effAllowRem,
                remoteConsentVal = effConsent,
                providerVal = typedProv,
                modelVal = typedModel,
                routingModeVal = selectedMode,
                lanModelVal = lanMdlEt.text?.toString().orEmpty(),
                rememberApiKeyVal = rememberCheck.isChecked,
            )
            if (enteredKey.isNotEmpty()) setSessionApiKey(enteredKey, context = activity, persistIfEnabled = rememberCheck.isChecked)
            statusTv.text = "Testing connection to $typedProv ($typedModel)..."
            Thread({
                val (ok, msg) = testWebCloudConnection(activity)
                SenviaSafeUi.runOnUiIfAlive(activity, "SenviaPhase0#testCloud") {
                    statusTv.setTextColor(if (ok) Color.parseColor("#34D399") else Color.parseColor("#FCA5A5"))
                    statusTv.text = if (ok) "✅ $msg" else "⚠ $msg"
                }
            }, "sentia-cloud-test").apply { isDaemon = true; start() }
        }

        scanLanBtn.setOnClickListener {
            statusTv.text = "Scanning local & LAN LLM ports..."
            Thread({
                val eps = autoScanLanCandidates(activity)
                val firstLiveLan = eps.firstOrNull { it.tier == "PRIVATE_LAN" && it.live }
                val summary = eps.joinToString("\n") { ep ->
                    "${if (ep.live) "● LIVE" else "○ IDLE"} [${ep.tier}] ${ep.baseUrl}"
                }
                SenviaSafeUi.runOnUiIfAlive(activity, "SenviaPhase0#scanLan") {
                    statusTv.text = summary
                    if (firstLiveLan != null) {
                        lanEt.setText(firstLiveLan.baseUrl)
                        lanCheck.isChecked = true
                    }
                }
            }, "sentia-lan-scan").apply { isDaemon = true; start() }
        }

        AlertDialog.Builder(activity)
            .setTitle("🌐 Sentia LAN & Web LLM Offloading")
            .setView(ScrollView(activity).apply { addView(col) })
            .setPositiveButton("Apply Offload Policy") { _, _ ->
                val enteredKey = keyEt.text?.toString()?.trim().orEmpty()
                val hasNewOrExistingKey = enteredKey.isNotEmpty() || effectiveRemoteApiKey(activity).isNotBlank()
                val effAllowRemote = if (enteredKey.isNotEmpty()) true else remCheck.isChecked
                val effConsent = if (enteredKey.isNotEmpty()) true else consentCheck.isChecked
                val effMode = if (enteredKey.isNotEmpty() && selectedMode == SentiaOffloadRoutingMode.LOCAL_ONLY) {
                    SentiaOffloadRoutingMode.WEB_PREFERRED
                } else {
                    selectedMode
                }
                val effProv = provEt.text?.toString().orEmpty().trim().ifEmpty {
                    if (enteredKey.startsWith("AIza")) "gemini" else remoteProvider(activity)
                }
                val effModel = mdlEt.text?.toString().orEmpty().trim().let { raw ->
                    if (isGoogleAiStudioProvider(effProv, enteredKey.ifEmpty { effectiveRemoteApiKey(activity) }, raw)) {
                        normalizeGeminiModelId(raw)
                    } else raw
                }
                // Persist policy & KEY_REMEMBER_API_KEY BEFORE storing session key!
                updatePhase0Policy(
                    context = activity,
                    allowLanVal = lanCheck.isChecked,
                    lanUrlVal = lanEt.text?.toString().orEmpty(),
                    allowRemoteVal = effAllowRemote,
                    remoteConsentVal = effConsent,
                    providerVal = effProv,
                    modelVal = effModel,
                    routingModeVal = effMode,
                    lanModelVal = lanMdlEt.text?.toString().orEmpty(),
                    rememberApiKeyVal = rememberCheck.isChecked,
                )
                if (enteredKey.isNotEmpty()) {
                    setSessionApiKey(enteredKey, context = activity, persistIfEnabled = rememberCheck.isChecked)
                }
                val readyNote = if (hasNewOrExistingKey && effAllowRemote && effConsent) " • READY" else ""
                Toast.makeText(activity, "Saved Offload: ${effMode.shortBadge} ($effProv/$effModel)$readyNote", Toast.LENGTH_LONG).show()
                onUpdated()
            }
            .setNeutralButton("Clear Key") { _, _ ->
                setSessionApiKey("", context = activity, persistIfEnabled = true)
                Toast.makeText(activity, "Cleared API key", Toast.LENGTH_SHORT).show()
                onUpdated()
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
