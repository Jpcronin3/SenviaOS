package com.senvia.workspace.webui

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import java.io.File
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

object SenviaWebUiSessionStore {
    const val SESSION_STORE_SCHEMA_VERSION = 1

    data class ChatTurn(
        val role: String,
        val content: String,
        val backend: String = "",
        val thinking: String = "",
        val groveRefs: String = "",
        val timestampMs: Long = System.currentTimeMillis(),
        val toolTrace: String = "",
    )

    data class ChatSession(
        val id: String,
        var title: String,
        val createdAtMs: Long,
        var updatedAtMs: Long,
        var selectedModelPath: String = "",
        var useGroveAxioms: Boolean = true,
        var draftPrompt: String = "",
        val turns: MutableList<ChatTurn> = ArrayList(),
        var compactedSummary: String = "",
        var compactedUpToTurnCount: Int = 0,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioWorker = Executors.newSingleThreadExecutor()
    private val inferWorker = Executors.newSingleThreadExecutor()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private val sessions = ArrayList<ChatSession>()
    @Volatile private var loaded = false
    @Volatile var activeSessionId: String = ""
        private set
    @Volatile var inferringSessionId: String = ""
        private set
    @Volatile var pendingUserPromptPreview: String = ""
        private set
    @Volatile var streamingThinkingPreview: String = ""
        private set
    @Volatile var streamingAnswerPreview: String = ""
        private set
    @Volatile var lastErrorDiagnostic: String = ""
        private set

    fun cancelActiveInference(): Boolean {
        val stopped = SenviaLlmBridge.cancelActiveGeneration()
        notifyListeners()
        return stopped
    }

    fun addListener(l: () -> Unit) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    private fun notifyListeners() {
        mainHandler.post {
            for (l in listeners) runCatching { l() }
        }
    }

    fun storeFile(context: Context): File {
        val hasShared = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        val extDir = File(Environment.getExternalStorageDirectory(), "Senvia/Config")
        if (hasShared && (extDir.isDirectory || runCatching { extDir.mkdirs() }.getOrDefault(false))) {
            if (extDir.canWrite()) return File(extDir, "sentia_webui_sessions.json")
        }
        return File(context.applicationContext.filesDir, "sentia_webui_sessions.json")
    }

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        SentiaBrainConfig.ensureIntroScriptSeeded(context)
        val primary = storeFile(context)
        val fallback = File(context.applicationContext.filesDir, "sentia_webui_sessions.json")
        val srcFile = when {
            primary.isFile && primary.length() > 8L -> primary
            fallback.isFile && fallback.length() > 8L -> fallback
            else -> null
        }

        if (srcFile != null) {
            runCatching {
                val root = JSONObject(srcFile.readText(StandardCharsets.UTF_8))
                activeSessionId = SentiaBrainConfig.safeJsonString(root, "activeSessionId", "")
                val arr = root.optJSONArray("sessions") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val so = arr.optJSONObject(i) ?: continue
                    val turnsList = ArrayList<ChatTurn>()
                    val tArr = so.optJSONArray("turns") ?: JSONArray()
                    for (k in 0 until tArr.length()) {
                        val to = tArr.optJSONObject(k) ?: continue
                        val r = SentiaBrainConfig.safeJsonString(to, "role", "")
                        val c = SentiaBrainConfig.sanitizeLlmText(SentiaBrainConfig.safeJsonString(to, "content", ""))
                        if (r.isNotBlank() && c.isNotBlank()) {
                            turnsList.add(
                                ChatTurn(
                                    role = r,
                                    content = c,
                                    backend = SentiaBrainConfig.safeJsonString(to, "backend", ""),
                                    thinking = SentiaBrainConfig.sanitizeLlmText(SentiaBrainConfig.safeJsonString(to, "thinking", "")),
                                    groveRefs = SentiaBrainConfig.safeJsonString(to, "groveRefs", ""),
                                    timestampMs = to.optLong("timestampMs", System.currentTimeMillis()),
                                    toolTrace = SentiaBrainConfig.safeJsonString(to, "toolTrace", ""),
                                )
                            )
                        }
                    }
                    val sid = SentiaBrainConfig.safeJsonString(so, "id", "chat_${System.currentTimeMillis()}_$i")
                    sessions.add(
                        ChatSession(
                            id = sid,
                            title = SentiaBrainConfig.safeJsonString(so, "title", "Sentia Session").ifBlank { "Sentia Session" },
                            createdAtMs = so.optLong("createdAtMs", System.currentTimeMillis()),
                            updatedAtMs = so.optLong("updatedAtMs", System.currentTimeMillis()),
                            selectedModelPath = SentiaBrainConfig.safeJsonString(so, "selectedModelPath", ""),
                            useGroveAxioms = so.optBoolean("useGroveAxioms", true),
                            draftPrompt = SentiaBrainConfig.safeJsonString(so, "draftPrompt", ""),
                            turns = turnsList,
                            compactedSummary = SentiaBrainConfig.safeJsonString(so, "compactedSummary", ""),
                            compactedUpToTurnCount = so.optInt("compactedUpToTurnCount", 0),
                        )
                    )
                }
            }
        }

        if (sessions.isEmpty()) {
            val init = createNewSessionInternal("Session 1")
            activeSessionId = init.id
        } else if (sessions.none { it.id == activeSessionId }) {
            activeSessionId = sessions.first().id
        }
    }

    private fun createNewSessionInternal(defaultTitle: String): ChatSession {
        val now = System.currentTimeMillis()
        val s = ChatSession(
            id = "chat_${now}_${sessions.size + 1}",
            title = defaultTitle,
            createdAtMs = now,
            updatedAtMs = now,
        )
        sessions.add(0, s)
        return s
    }

    @Synchronized
    fun activeSession(context: Context): ChatSession {
        ensureLoaded(context)
        return sessions.firstOrNull { it.id == activeSessionId } ?: sessions.first().also {
            activeSessionId = it.id
        }
    }

    @Synchronized
    fun listSessions(context: Context): List<ChatSession> {
        ensureLoaded(context)
        return sessions.sortedByDescending { it.updatedAtMs }
    }

    @Synchronized
    fun startNewSession(context: Context, carryModelPath: String = ""): ChatSession {
        ensureLoaded(context)
        val stamp = SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date())
        val created = createNewSessionInternal("Dialogue • $stamp")
        if (carryModelPath.isNotBlank()) created.selectedModelPath = carryModelPath
        activeSessionId = created.id
        persistAsync(context)
        notifyListeners()
        return created
    }

    @Synchronized
    fun switchSession(context: Context, sessionId: String): Boolean {
        ensureLoaded(context)
        if (sessions.none { it.id == sessionId }) return false
        activeSessionId = sessionId
        persistAsync(context)
        notifyListeners()
        return true
    }

    @Synchronized
    fun deleteSession(context: Context, sessionId: String) {
        ensureLoaded(context)
        sessions.removeAll { it.id == sessionId }
        if (sessions.isEmpty()) {
            val fresh = createNewSessionInternal("Session 1")
            activeSessionId = fresh.id
        } else if (activeSessionId == sessionId) {
            activeSessionId = sessions.first().id
        }
        persistAsync(context)
        notifyListeners()
    }

    @Synchronized
    fun clearActiveSessionTurns(context: Context) {
        val cur = activeSession(context)
        cur.turns.clear()
        cur.updatedAtMs = System.currentTimeMillis()
        persistAsync(context)
        notifyListeners()
    }

    @Synchronized
    fun updateComposerState(
        context: Context,
        draftPrompt: String? = null,
        selectedModelPath: String? = null,
        useGroveAxioms: Boolean? = null,
    ) {
        val cur = activeSession(context)
        var changed = false
        if (draftPrompt != null && cur.draftPrompt != draftPrompt) {
            cur.draftPrompt = draftPrompt
            changed = true
        }
        if (selectedModelPath != null && selectedModelPath.isNotBlank() && cur.selectedModelPath != selectedModelPath) {
            cur.selectedModelPath = selectedModelPath
            changed = true
        }
        if (useGroveAxioms != null && cur.useGroveAxioms != useGroveAxioms) {
            cur.useGroveAxioms = useGroveAxioms
            changed = true
        }
        if (changed) persistAsync(context)
    }

    @Synchronized
    fun recordCompletedTurnPair(
        context: Context,
        userText: String,
        assistantReply: String,
        backend: String,
        thinking: String = "",
        groveRefs: String = "",
        modelPath: String = "",
    ) {
        val cur = activeSession(context)
        if (cur.turns.lastOrNull()?.let { it.role == "user" && it.content == userText } != true) {
            cur.turns.add(ChatTurn("user", userText))
        }
        cur.turns.add(ChatTurn("assistant", assistantReply, backend, thinking, groveRefs))
        if (cur.turns.size <= 2 || cur.title.startsWith("Session ") || cur.title.startsWith("Dialogue •")) {
            cur.title = userText.replace('\n', ' ').trim().take(42).ifEmpty { cur.title }
        }
        if (modelPath.isNotBlank()) cur.selectedModelPath = modelPath
        cur.draftPrompt = ""
        cur.updatedAtMs = System.currentTimeMillis()
        persistAsync(context)
        notifyListeners()
    }

    fun submitPromptAsync(
        context: Context,
        promptText: String,
        modelPath: String,
        useGroveAxioms: Boolean,
        enableThinking: Boolean = SentiaBrainConfig.thinkingEnabled(context),
        onFinished: ((Boolean) -> Unit)? = null,
    ) {
        val appCtx = context.applicationContext
        val clean = promptText.trim()
        if (clean.isEmpty() || inferringSessionId.isNotEmpty()) {
            onFinished?.invoke(false)
            return
        }

        lastErrorDiagnostic = ""
        val preparedReq: Pair<String, JSONObject> = synchronized(this) {
            val cur = activeSession(appCtx)
            val sid = cur.id
            cur.draftPrompt = ""
            if (modelPath.isNotBlank()) cur.selectedModelPath = modelPath
            cur.useGroveAxioms = useGroveAxioms
            cur.turns.add(ChatTurn("user", clean))
            if (cur.turns.size == 1 || cur.title.startsWith("Session ") || cur.title.startsWith("Dialogue •")) {
                cur.title = clean.replace('\n', ' ').take(42)
            }
            cur.updatedAtMs = System.currentTimeMillis()
            inferringSessionId = sid
            pendingUserPromptPreview = clean

            // Auto-Compaction Digest: when session history nears 6K/8K token budget, roll older turns into a 4-6 bullet digest!
            val ctxToks = SenviaLlmBridge.effectiveCtxTokens(appCtx).coerceAtLeast(2048)
            val charBudget = (ctxToks * 2.1f).toInt().coerceIn(4800, 17500)
            var totalChars = 0
            for (t in cur.turns) totalChars += t.content.length
            val keepRecent = if (ctxToks >= 6144) 8 else 6
            val messagesJson = JSONArray()
            if (cur.turns.size > keepRecent + 2 && (totalChars > charBudget || cur.turns.size > 16)) {
                val olderCount = cur.turns.size - keepRecent
                if (olderCount > cur.compactedUpToTurnCount || cur.compactedSummary.isBlank()) {
                    val bullets = ArrayList<String>()
                    val step = ((olderCount + 5) / 6).coerceAtLeast(1)
                    var idxT = 0
                    while (idxT < olderCount && bullets.size < 6) {
                        val tOld = cur.turns[idxT]
                        val roleTag = if (tOld.role == "user") "User" else "Sentia"
                        val snip = tOld.content.replace('\n', ' ').trim().take(125)
                        if (snip.isNotEmpty()) bullets.add("- $roleTag: $snip")
                        idxT += step
                    }
                    cur.compactedSummary = "CONVERSATION MEMORY DIGEST (earlier $olderCount turns auto-compacted):\n" +
                        bullets.joinToString("\n")
                    cur.compactedUpToTurnCount = olderCount
                }
                if (cur.compactedSummary.isNotBlank()) {
                    messagesJson.put(JSONObject().put("role", "system").put("content", cur.compactedSummary))
                }
                for (i in olderCount until cur.turns.size) {
                    val t = cur.turns[i]
                    if (t.role == "user" || t.role == "assistant") {
                        messagesJson.put(JSONObject().put("role", t.role).put("content", t.content))
                    }
                }
            } else {
                for (t in cur.turns) {
                    if (t.role == "user" || t.role == "assistant") {
                        messagesJson.put(JSONObject().put("role", t.role).put("content", t.content))
                    }
                }
            }
            val builtReq = JSONObject().apply {
                put("model", cur.selectedModelPath.ifBlank { "local-gguf" })
                put("useGroveAxioms", useGroveAxioms)
                put("enableThinking", enableThinking)
                put("messages", messagesJson)
            }
            persistAsync(appCtx)
            sid to builtReq
        }
        val targetSessionId: String = preparedReq.first
        val reqJson: JSONObject = preparedReq.second
        notifyListeners()

        streamingThinkingPreview = ""
        streamingAnswerPreview = ""
        inferWorker.execute {
            val directSlashResult = runCatching {
                SentiaEngineeringToolPipeline.tryHandleDirectSlashCommand(appCtx, clean)
            }.getOrNull()
            val prePlan = if (directSlashResult == null) {
                runCatching {
                    SentiaPreDispatchParser.parseAndManageRequest(appCtx, clean, allowSideEffects = true)
                }.getOrNull()
            } else null
            var lastUiPush = 0L
            val offloadConfigured = SenviaPhase0Router.isAnyOffloadReady(appCtx)
            val res = if (directSlashResult != null) {
                JSONObject()
                    .put("ok", true)
                    .put("reply", directSlashResult)
                    .put("backend", "sentia-phase3-tools")
                    .put("groveRefs", "CAB-01 7-D SI Gate + Phase 2 CAD Physics Compiler")
            } else if (prePlan?.immediateDeterministicReply != null && !offloadConfigured) {
                JSONObject()
                    .put("ok", true)
                    .put("reply", prePlan.immediateDeterministicReply)
                    .put("backend", "sentia-predispatch • ${prePlan.routeBadge}")
                    .put("groveRefs", "Pre-Dispatch Parser + CAB-01 7-D SI Gate")
            } else {
                if (prePlan != null) {
                    if (prePlan.enrichedSystemNote.isNotBlank()) reqJson.put("preDispatchNote", prePlan.enrichedSystemNote)
                    reqJson.put("preferredOffloadTier", prePlan.preferredOffloadTier)
                    reqJson.put("preDispatchBadge", prePlan.routeBadge)
                }
                val llmRes = runCatching {
                    SenviaLlmBridge.executeChatCompletion(appCtx, reqJson) { liveThink, liveAns ->
                        streamingThinkingPreview = liveThink
                        streamingAnswerPreview = liveAns
                        val now = System.currentTimeMillis()
                        if (now - lastUiPush >= 110L) {
                            lastUiPush = now
                            notifyListeners()
                        }
                    }
                }.getOrElse { err ->
                    JSONObject().put("ok", false).put("diagnostic", err.message ?: "Inference interrupted")
                }
                if (!llmRes.optBoolean("ok", false) && !prePlan?.executedToolsSummary.isNullOrBlank()) {
                    JSONObject()
                        .put("ok", true)
                        .put("reply", prePlan!!.executedToolsSummary)
                        .put("backend", "sentia-predispatch-fallback • ${prePlan.routeBadge}")
                        .put("groveRefs", "CAB-01 7-D SI Gate")
                } else {
                    llmRes
                }
            }
            val ok = res.optBoolean("ok", false)
            val rawReply = SentiaBrainConfig.sanitizeLlmText(SentiaBrainConfig.safeJsonString(res, "reply", ""))
            var finalReply = rawReply
            var finalThinking = SentiaBrainConfig.sanitizeLlmText(SentiaBrainConfig.safeJsonString(res, "thinking", ""))
            var finalToolTrace = ""
            if (ok && rawReply.isNotEmpty() && prePlan?.immediateDeterministicReply == null) {
                val toolExec = runCatching {
                    SentiaEngineeringToolPipeline.executeEmbeddedToolCallsStructured(appCtx, rawReply)
                }.getOrNull()
                if (toolExec != null && toolExec.hasToolCalls) {
                    finalToolTrace = toolExec.toolSummary
                    // Closed-loop 2nd synthesis pass: feed verified local tool JSON back to the LLM!
                    val synthMsgs = JSONArray()
                    val origMsgs = reqJson.optJSONArray("messages")
                    if (origMsgs != null) {
                        for (mi in 0 until origMsgs.length()) synthMsgs.put(origMsgs.get(mi))
                    }
                    synthMsgs.put(JSONObject().put("role", "assistant").put("content", rawReply))
                    synthMsgs.put(
                        JSONObject().put("role", "user").put(
                            "content",
                            "[SENTIA VERIFIED TOOL RESULTS — synthesize a clear, direct, helpful final answer from these outputs without emitting raw <tool_call> tags]:\n" +
                                toolExec.toolLogForModel,
                        )
                    )
                    val synthReq = JSONObject(reqJson.toString()).put("messages", synthMsgs)
                    val synthRes = runCatching {
                        SenviaLlmBridge.executeChatCompletion(appCtx, synthReq) { liveThink, liveAns ->
                            streamingThinkingPreview = liveThink
                            streamingAnswerPreview = liveAns
                            notifyListeners()
                        }
                    }.getOrNull()
                    val synthReply = if (synthRes?.optBoolean("ok", false) == true) {
                        SentiaBrainConfig.sanitizeLlmText(SentiaBrainConfig.safeJsonString(synthRes, "reply", ""))
                            .replace(Regex("<tool_call>[\\s\\S]*?</tool_call>", RegexOption.IGNORE_CASE), "")
                            .trim()
                    } else ""
                    finalReply = if (synthReply.isNotBlank() && !SentiaBrainConfig.isDegenerateNullReply(synthReply)) {
                        synthReply
                    } else {
                        toolExec.cleanedDisplayReply.ifBlank { toolExec.toolSummary }
                    }
                    val synthThink = SentiaBrainConfig.sanitizeLlmText(SentiaBrainConfig.safeJsonString(synthRes, "thinking", ""))
                    if (synthThink.isNotBlank()) finalThinking = synthThink
                }
            }
            val reply = finalReply
            if (!ok || reply.isEmpty() || SentiaBrainConfig.isDegenerateNullReply(reply)) {
                lastErrorDiagnostic = SentiaBrainConfig.safeJsonString(res, "diagnostic", "")
                    .ifBlank { SentiaBrainConfig.safeJsonString(res, "error", "Local LLM engine returned no usable tokens — retry or check Runtime Card above.") }
            }
            val thinking = finalThinking
            val groveRefs = SentiaBrainConfig.safeJsonString(res, "groveRefs", "").trim()
            val backend = SentiaBrainConfig.safeJsonString(res, "backend", "local").ifBlank { "local" }

            synchronized(this@SenviaWebUiSessionStore) {
                val target = sessions.firstOrNull { it.id == targetSessionId }
                if (target != null) {
                    if (ok && reply.isNotEmpty()) {
                        target.turns.add(ChatTurn("assistant", reply, backend, thinking, groveRefs, System.currentTimeMillis(), finalToolTrace))
                        target.updatedAtMs = System.currentTimeMillis()
                    } else {
                        if (target.turns.lastOrNull()?.role == "user" && target.turns.lastOrNull()?.content == clean) {
                            target.turns.removeAt(target.turns.lastIndex)
                        }
                        if (target.draftPrompt.isBlank()) {
                            target.draftPrompt = clean
                        }
                    }
                }
                inferringSessionId = ""
                pendingUserPromptPreview = ""
                streamingThinkingPreview = ""
                streamingAnswerPreview = ""
                persistAsync(appCtx)
            }
            notifyListeners()
            if (onFinished != null) {
                mainHandler.post { onFinished(ok && reply.isNotEmpty()) }
            }
        }
    }

    fun exportActiveSessionMarkdown(context: Context): File? = runCatching {
        val s = activeSession(context)
        val outDir = File(Environment.getExternalStorageDirectory(), "Senvia/Grove/Exports").apply { mkdirs() }
        val safeTitle = s.title.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(32).ifEmpty { "sentia_dialogue" }
        val outFile = File(outDir, "${safeTitle}_${System.currentTimeMillis() / 1000L}.md")
        val md = buildString {
            appendLine("# ${s.title}")
            appendLine()
            for (t in s.turns) {
                if (t.role == "user") {
                    appendLine("## User")
                    appendLine(t.content)
                    appendLine()
                } else {
                    appendLine("## Sentia (${t.backend.ifBlank { "local" }})")
                    if (t.groveRefs.isNotBlank()) appendLine("- **Grove Recall:** ${t.groveRefs}")
                    if (t.thinking.isNotBlank()) {
                        appendLine("<details><summary>Thinking Process</summary>")
                        appendLine()
                        appendLine(t.thinking)
                        appendLine("</details>")
                        appendLine()
                    }
                    appendLine(t.content)
                    appendLine()
                }
            }
        }
        outFile.writeText(md, StandardCharsets.UTF_8)
        outFile
    }.getOrNull()

    @Synchronized
    fun buildSessionApiJson(context: Context): ByteArray {
        ensureLoaded(context)
        val cur = activeSession(context)
        val turnsArr = JSONArray()
        for (t in cur.turns) {
            turnsArr.put(
                JSONObject()
                    .put("role", t.role)
                    .put("content", t.content)
                    .put("backend", t.backend)
                    .put("thinking", t.thinking)
                    .put("groveRefs", t.groveRefs)
                    .put("timestampMs", t.timestampMs)
            )
        }
        val listArr = JSONArray()
        for (s in sessions.sortedByDescending { it.updatedAtMs }) {
            listArr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("turnCount", s.turns.size)
                    .put("updatedAtMs", s.updatedAtMs)
            )
        }
        return JSONObject()
            .put("activeSessionId", cur.id)
            .put("title", cur.title)
            .put("selectedModelPath", cur.selectedModelPath)
            .put("useGroveAxioms", cur.useGroveAxioms)
            .put("thinkingEnabled", SentiaBrainConfig.thinkingEnabled(context))
            .put("draftPrompt", cur.draftPrompt)
            .put("inferring", inferringSessionId == cur.id)
            .put("streamThinking", if (inferringSessionId == cur.id) streamingThinkingPreview else "")
            .put("streamAnswer", if (inferringSessionId == cur.id) streamingAnswerPreview else "")
            .put("turns", turnsArr)
            .put("sessions", listArr)
            .toString()
            .toByteArray(StandardCharsets.UTF_8)
    }

    private fun persistAsync(context: Context) {
        val appCtx = context.applicationContext
        val snapshotJson = synchronized(this) {
            val sArr = JSONArray()
            for (s in sessions.take(24)) {
                val tArr = JSONArray()
                for (t in s.turns.takeLast(120)) {
                    tArr.put(
                        JSONObject()
                            .put("role", t.role)
                            .put("content", t.content)
                            .put("backend", t.backend)
                            .put("thinking", t.thinking)
                            .put("groveRefs", t.groveRefs)
                            .put("timestampMs", t.timestampMs)
                            .put("toolTrace", t.toolTrace)
                    )
                }
                sArr.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("title", s.title)
                        .put("createdAtMs", s.createdAtMs)
                        .put("updatedAtMs", s.updatedAtMs)
                        .put("selectedModelPath", s.selectedModelPath)
                        .put("useGroveAxioms", s.useGroveAxioms)
                        .put("draftPrompt", s.draftPrompt)
                        .put("compactedSummary", s.compactedSummary)
                        .put("compactedUpToTurnCount", s.compactedUpToTurnCount)
                        .put("turns", tArr)
                )
            }
            JSONObject()
                .put("schemaVersion", SESSION_STORE_SCHEMA_VERSION)
                .put("activeSessionId", activeSessionId)
                .put("sessions", sArr)
                .toString(2)
        }

        ioWorker.execute {
            for (target in listOf(
                storeFile(appCtx),
                File(appCtx.filesDir, "sentia_webui_sessions.json"),
            ).distinctBy { it.absolutePath }) {
                runCatching {
                    target.parentFile?.mkdirs()
                    val tmp = File(target.parentFile, "${target.name}.tmp")
                    tmp.writeText(snapshotJson, StandardCharsets.UTF_8)
                    tmp.renameTo(target)
                }
            }
        }
    }
}
