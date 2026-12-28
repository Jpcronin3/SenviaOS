package com.senvia.workspace.webui

import android.content.Context
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.grove.GeneratedProposal
import com.senvia.workspace.grove.GroveKnowledgeIngestor
import com.senvia.workspace.grove.GroveObjectType
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

class SenviaWebUiServer(private val context: Context) {
    private val running = AtomicBoolean(false)

    private data class HttpReq(val method: String, val path: String, val bodyUtf8: String)

    fun ensureStarted(port: Int = DEFAULT_PORT) {
        if (!running.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        val htmlBytes = appCtx.assets.open("webui/index.html").use { it.readBytes() }
        Thread({
            runCatching {
                val srv = ServerSocket(port, 16, InetAddress.getByName("127.0.0.1"))
                while (running.get()) {
                    val client = srv.accept()
                    Thread({
                        runCatching {
                            client.use { sock ->
                                sock.soTimeout = 180_000
                                val req = parseHttpRequest(sock.getInputStream()) ?: return@use
                                val os = sock.getOutputStream()
                                when {
                                    req.path.startsWith("/api/status") || req.path.startsWith("/api/senvia-init") -> {
                                        if (req.path.contains("trigger=1")) {
                                            SenviaLlmBridge.ensureInitializedAsync(appCtx)
                                        }
                                        writeResponse(os, "application/json; charset=utf-8", SenviaLlmBridge.buildStatusJson(appCtx))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/start") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val modelPath = j.optString("modelPath", "").takeIf { it.isNotBlank() }
                                        val setupBins = j.optBoolean("setupBinaries", false)
                                        val safeCtx = j.optBoolean("safe512", false)
                                        if (safeCtx) {
                                            SenviaLlmBridge.enableSafeLowRamAndRestartAsync(appCtx, modelPath)
                                        } else {
                                            SenviaLlmBridge.ensureInitializedAsync(
                                                context = appCtx,
                                                requestedModelPath = modelPath,
                                                forceInstallBinaries = setupBins,
                                                forceRestartServer = !modelPath.isNullOrBlank(),
                                            )
                                        }
                                        val ack = JSONObject().put("started", true).toString().toByteArray(StandardCharsets.UTF_8)
                                        writeResponse(os, "application/json; charset=utf-8", ack)
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/threads") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val curT = com.senvia.workspace.config.SenviaPreferences.llmThreads(appCtx)
                                        val curTb = com.senvia.workspace.config.SenviaPreferences.llmBatchThreads(appCtx)
                                        val nextT = j.optInt("threads", curT).coerceIn(1, 8)
                                        val nextTb = j.optInt("batchThreads", curTb).coerceIn(1, 8)
                                        SenviaLlmBridge.applyLiveThreadScaling(appCtx, nextT, nextTb)
                                        writeResponse(os, "application/json; charset=utf-8", SenviaLlmBridge.buildStatusJson(appCtx))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/stop") -> {
                                        SenviaLlmBridge.stopManagedServer()
                                        SenviaLlmBridge.clearDiagnosticState(appCtx)
                                        writeResponse(os, "application/json; charset=utf-8", SenviaLlmBridge.buildStatusJson(appCtx))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/clear-diagnostic") -> {
                                        SenviaLlmBridge.clearDiagnosticState(appCtx)
                                        writeResponse(os, "application/json; charset=utf-8", SenviaLlmBridge.buildStatusJson(appCtx))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/download-model") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val id = j.optString("id", "qwen2.5-0.5b-q4").trim()
                                        SenviaLlmBridge.downloadCatalogGgufAsync(appCtx, id, autoStartAfterDownload = true)
                                        val ack = JSONObject().put("started", true).put("id", id).toString().toByteArray(StandardCharsets.UTF_8)
                                        writeResponse(os, "application/json; charset=utf-8", ack)
                                    }
                                    req.method == "GET" && req.path.startsWith("/api/session") -> {
                                        writeResponse(os, "application/json; charset=utf-8", SenviaWebUiSessionStore.buildSessionApiJson(appCtx))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/session") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        when (j.optString("action", "")) {
                                            "new" -> SenviaWebUiSessionStore.startNewSession(appCtx, j.optString("modelPath", ""))
                                            "switch" -> SenviaWebUiSessionStore.switchSession(appCtx, j.optString("sessionId", ""))
                                            "clear" -> SenviaWebUiSessionStore.clearActiveSessionTurns(appCtx)
                                            "draft" -> SenviaWebUiSessionStore.updateComposerState(
                                                appCtx,
                                                draftPrompt = j.optString("draftPrompt", ""),
                                                selectedModelPath = j.optString("modelPath", "").takeIf { it.isNotBlank() },
                                                useGroveAxioms = if (j.has("useGroveAxioms")) j.optBoolean("useGroveAxioms", true) else null,
                                            )
                                        }
                                        writeResponse(os, "application/json; charset=utf-8", SenviaWebUiSessionStore.buildSessionApiJson(appCtx))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/thinking") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val enabled = j.optBoolean("enabled", false)
                                        SentiaBrainConfig.setThinkingEnabled(appCtx, enabled)
                                        val ack = JSONObject().put("ok", true).put("thinkingEnabled", enabled).toString().toByteArray(StandardCharsets.UTF_8)
                                        writeResponse(os, "application/json; charset=utf-8", ack)
                                    }
                                    req.method == "GET" && req.path.startsWith("/api/intro-script") -> {
                                        val presetParam = if ("preset=" in req.path) {
                                            req.path.substringAfter("preset=").substringBefore('&')
                                        } else ""
                                        val contentTxt = if (presetParam.isNotBlank()) {
                                            SentiaBrainConfig.presetIntroTemplate(appCtx, presetParam)
                                        } else {
                                            SentiaBrainConfig.readRawIntroScript(appCtx)
                                        }
                                        val out = JSONObject()
                                            .put("ok", true)
                                            .put("enabled", SentiaBrainConfig.introScriptEnabled(appCtx))
                                            .put("content", contentTxt)
                                            .toString().toByteArray(StandardCharsets.UTF_8)
                                        writeResponse(os, "application/json; charset=utf-8", out)
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/intro-script") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        if (j.has("enabled")) SentiaBrainConfig.setIntroScriptEnabled(appCtx, j.optBoolean("enabled", true))
                                        if (j.has("content")) SentiaBrainConfig.saveIntroScript(appCtx, j.optString("content", ""))
                                        val out = JSONObject().put("ok", true).put("enabled", SentiaBrainConfig.introScriptEnabled(appCtx))
                                            .toString().toByteArray(StandardCharsets.UTF_8)
                                        writeResponse(os, "application/json; charset=utf-8", out)
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/grove-ingest") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val out = runCatching {
                                            if (j.optBoolean("syncFolders", false)) {
                                                val (files, chunks) = GroveKnowledgeIngestor.syncGroveFolders(appCtx)
                                                JSONObject().put("ok", true).put("files", files).put("chunks", chunks)
                                            } else {
                                                val chunks = GroveKnowledgeIngestor.ingestTextDocument(
                                                    context = appCtx,
                                                    title = j.optString("title", "WebUI Ingested Knowledge"),
                                                    domain = j.optString("domain", "kb.webui"),
                                                    type = GroveObjectType.DOCUMENT,
                                                    rawBody = j.optString("bodyText", ""),
                                                )
                                                JSONObject().put("ok", chunks > 0).put("chunks", chunks)
                                            }
                                        }.getOrElse { err ->
                                            JSONObject().put("ok", false).put("diagnostic", err.message ?: "ingest error")
                                        }
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.method == "GET" && req.path.startsWith("/api/phase0") -> {
                                        val out = SenviaPhase0Router.buildStatusJson(appCtx).toString().toByteArray(StandardCharsets.UTF_8)
                                        writeResponse(os, "application/json; charset=utf-8", out)
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/phase0") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val rMode = SenviaPhase0Router.SentiaOffloadRoutingMode.fromId(
                                            SentiaBrainConfig.safeJsonString(j, "routingMode", SenviaPhase0Router.offloadRoutingMode(appCtx).id),
                                        )
                                        val remKey = if (j.has("rememberApiKey")) j.optBoolean("rememberApiKey", false) else SenviaPhase0Router.rememberRemoteApiKey(appCtx)
                                        SenviaPhase0Router.updatePhase0Policy(
                                            context = appCtx,
                                            allowLanVal = j.optBoolean("allowLan", SenviaPhase0Router.allowLan(appCtx)),
                                            lanUrlVal = SentiaBrainConfig.safeJsonString(j, "lanBaseUrl", SenviaPhase0Router.lanBaseUrl(appCtx)),
                                            allowRemoteVal = j.optBoolean("allowRemote", SenviaPhase0Router.allowRemote(appCtx)),
                                            remoteConsentVal = j.optBoolean("remoteConsentGranted", SenviaPhase0Router.remoteConsentGranted(appCtx)),
                                            providerVal = SentiaBrainConfig.safeJsonString(j, "remoteProvider", SenviaPhase0Router.remoteProvider(appCtx)),
                                            modelVal = SentiaBrainConfig.safeJsonString(j, "remoteModel", SenviaPhase0Router.remoteModel(appCtx)),
                                            routingModeVal = rMode,
                                            lanModelVal = SentiaBrainConfig.safeJsonString(j, "lanModel", SenviaPhase0Router.lanModel(appCtx)),
                                            rememberApiKeyVal = remKey,
                                        )
                                        if (j.has("sessionApiKey")) {
                                            SenviaPhase0Router.setSessionApiKey(SentiaBrainConfig.safeJsonString(j, "sessionApiKey", ""), context = appCtx, persistIfEnabled = true)
                                        }
                                        val scanAll = j.optBoolean("scanLan", false)
                                        val out = SenviaPhase0Router.buildStatusJson(appCtx, scanAllLanPorts = scanAll).toString().toByteArray(StandardCharsets.UTF_8)
                                        writeResponse(os, "application/json; charset=utf-8", out)
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/pre-dispatch") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val prompt = SentiaBrainConfig.safeJsonString(j, "prompt", "")
                                        val allowFx = j.optBoolean("execute", false)
                                        val dec = SentiaPreDispatchParser.parseAndManageRequest(appCtx, prompt, allowSideEffects = allowFx)
                                        writeResponse(os, "application/json; charset=utf-8", dec.toJson().toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/cancel-chat") -> {
                                        val stopped = SenviaWebUiSessionStore.cancelActiveInference()
                                        val out = JSONObject().put("ok", true).put("stopped", stopped)
                                            .toString().toByteArray(StandardCharsets.UTF_8)
                                        writeResponse(os, "application/json; charset=utf-8", out)
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/chat-stream") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val sseHdr = (
                                            "HTTP/1.1 200 OK\r\n" +
                                                "Content-Type: text/event-stream; charset=utf-8\r\n" +
                                                "Cache-Control: no-cache\r\n" +
                                                "Connection: close\r\n\r\n"
                                            ).toByteArray(StandardCharsets.US_ASCII)
                                        os.write(sseHdr)
                                        os.flush()

                                        val streamLock = Any()
                                        fun sendSseEvent(eventName: String, payloadJson: JSONObject) {
                                            synchronized(streamLock) {
                                                runCatching {
                                                    val frame = "event: $eventName\ndata: $payloadJson\n\n"
                                                    os.write(frame.toByteArray(StandardCharsets.UTF_8))
                                                    os.flush()
                                                }
                                            }
                                        }

                                        val msgsIn = j.optJSONArray("messages")
                                        val lastUserIn = if (msgsIn != null && msgsIn.length() > 0) {
                                            SentiaBrainConfig.extractOpenAiTextField(msgsIn.optJSONObject(msgsIn.length() - 1), "content")
                                        } else ""
                                        val preStream = if (lastUserIn.isNotBlank()) {
                                            SentiaPreDispatchParser.parseAndManageRequest(appCtx, lastUserIn, allowSideEffects = true)
                                        } else null
                                        val res = if (preStream?.immediateDeterministicReply != null) {
                                            JSONObject()
                                                .put("ok", true)
                                                .put("reply", preStream.immediateDeterministicReply)
                                                .put("backend", "sentia-predispatch • ${preStream.routeBadge}")
                                                .put("groveRefs", "Pre-Dispatch Parser + CAB-01 7-D SI Gate")
                                        } else {
                                            if (preStream != null) {
                                                if (preStream.enrichedSystemNote.isNotBlank()) j.put("preDispatchNote", preStream.enrichedSystemNote)
                                                j.put("preferredOffloadTier", preStream.preferredOffloadTier)
                                                j.put("preDispatchBadge", preStream.routeBadge)
                                            }
                                            SenviaLlmBridge.executeChatCompletion(appCtx, j) { liveThink, liveAns ->
                                                val safeThink = SentiaBrainConfig.sanitizeLlmText(liveThink)
                                                val safeAns = SentiaBrainConfig.sanitizeLlmText(liveAns)
                                                if (safeThink.isNotEmpty() || safeAns.isNotEmpty()) {
                                                    sendSseEvent(
                                                        "delta",
                                                        JSONObject()
                                                            .put("thinking", safeThink)
                                                            .put("reply", safeAns)
                                                            .put("groveRefs", SenviaLlmBridge.liveStreamGroveRefs),
                                                    )
                                                }
                                            }
                                        }
                                        val rawReply = SentiaBrainConfig.sanitizeLlmText(SentiaBrainConfig.safeJsonString(res, "reply", ""))
                                        val finalReply = if (res.optBoolean("ok", false) && rawReply.isNotEmpty() && preStream?.immediateDeterministicReply == null) {
                                            runCatching { SentiaEngineeringToolPipeline.interceptAndExecuteToolCalls(appCtx, rawReply) }
                                                .getOrDefault(rawReply)
                                        } else {
                                            rawReply
                                        }
                                        val cleanThinking = SentiaBrainConfig.sanitizeLlmText(SentiaBrainConfig.safeJsonString(res, "thinking", ""))
                                        val cleanRefs = SentiaBrainConfig.safeJsonString(res, "groveRefs", "").trim()
                                        res.put("reply", finalReply)
                                        res.put("thinking", cleanThinking)
                                        if (finalReply.isEmpty() || SentiaBrainConfig.isDegenerateNullReply(finalReply)) {
                                            res.put("ok", false)
                                        }
                                        if (!j.optBoolean("ephemeral", false) && res.optBoolean("ok", false)) {
                                            val msgs = j.optJSONArray("messages")
                                            val lastUser = if (msgs != null && msgs.length() > 0) {
                                                SentiaBrainConfig.extractOpenAiTextField(msgs.optJSONObject(msgs.length() - 1), "content")
                                            } else ""
                                            if (lastUser.isNotBlank() && finalReply.isNotBlank()) {
                                                SenviaWebUiSessionStore.recordCompletedTurnPair(
                                                    context = appCtx,
                                                    userText = lastUser,
                                                    assistantReply = finalReply,
                                                    backend = SentiaBrainConfig.safeJsonString(res, "backend", "local"),
                                                    thinking = cleanThinking,
                                                    groveRefs = cleanRefs,
                                                    modelPath = SentiaBrainConfig.safeJsonString(j, "model", ""),
                                                )
                                            }
                                        }
                                        sendSseEvent("done", res)
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/chat") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val msgsIn = j.optJSONArray("messages")
                                        val lastUserIn = if (msgsIn != null && msgsIn.length() > 0) {
                                            SentiaBrainConfig.extractOpenAiTextField(msgsIn.optJSONObject(msgsIn.length() - 1), "content")
                                        } else ""
                                        val preChat = if (lastUserIn.isNotBlank()) {
                                            SentiaPreDispatchParser.parseAndManageRequest(appCtx, lastUserIn, allowSideEffects = true)
                                        } else null
                                        val res = if (preChat?.immediateDeterministicReply != null) {
                                            JSONObject()
                                                .put("ok", true)
                                                .put("reply", preChat.immediateDeterministicReply)
                                                .put("backend", "sentia-predispatch • ${preChat.routeBadge}")
                                                .put("groveRefs", "Pre-Dispatch Parser + CAB-01 7-D SI Gate")
                                        } else {
                                            if (preChat != null) {
                                                if (preChat.enrichedSystemNote.isNotBlank()) j.put("preDispatchNote", preChat.enrichedSystemNote)
                                                j.put("preferredOffloadTier", preChat.preferredOffloadTier)
                                                j.put("preDispatchBadge", preChat.routeBadge)
                                            }
                                            SenviaLlmBridge.executeChatCompletion(appCtx, j)
                                        }
                                        val rawReply = SentiaBrainConfig.sanitizeLlmText(SentiaBrainConfig.safeJsonString(res, "reply", ""))
                                        val finalReply = if (res.optBoolean("ok", false) && rawReply.isNotEmpty() && preChat?.immediateDeterministicReply == null) {
                                            runCatching { SentiaEngineeringToolPipeline.interceptAndExecuteToolCalls(appCtx, rawReply) }
                                                .getOrDefault(rawReply)
                                        } else {
                                            rawReply
                                        }
                                        val cleanThinking = SentiaBrainConfig.sanitizeLlmText(SentiaBrainConfig.safeJsonString(res, "thinking", ""))
                                        val cleanRefs = SentiaBrainConfig.safeJsonString(res, "groveRefs", "").trim()
                                        res.put("reply", finalReply)
                                        res.put("thinking", cleanThinking)
                                        if (finalReply.isEmpty() || SentiaBrainConfig.isDegenerateNullReply(finalReply)) {
                                            res.put("ok", false)
                                        }
                                        if (!j.optBoolean("ephemeral", false) && res.optBoolean("ok", false)) {
                                            val msgs = j.optJSONArray("messages")
                                            val lastUser = if (msgs != null && msgs.length() > 0) {
                                                SentiaBrainConfig.extractOpenAiTextField(msgs.optJSONObject(msgs.length() - 1), "content")
                                            } else ""
                                            if (lastUser.isNotBlank() && finalReply.isNotBlank()) {
                                                SenviaWebUiSessionStore.recordCompletedTurnPair(
                                                    context = appCtx,
                                                    userText = lastUser,
                                                    assistantReply = finalReply,
                                                    backend = SentiaBrainConfig.safeJsonString(res, "backend", "local"),
                                                    thinking = cleanThinking,
                                                    groveRefs = cleanRefs,
                                                    modelPath = SentiaBrainConfig.safeJsonString(j, "model", ""),
                                                )
                                            }
                                        }
                                        writeResponse(os, "application/json; charset=utf-8", res.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.method == "GET" && req.path.startsWith("/api/grove/search") -> {
                                        val rawQ = if ("q=" in req.path) {
                                            runCatching { java.net.URLDecoder.decode(req.path.substringAfter("q=").substringBefore('&'), "UTF-8") }.getOrDefault("")
                                        } else ""
                                        val out = runCatching {
                                            val grove = SenviaWorkspaceRoot.get(appCtx).grove
                                            val gHits = grove.search(com.senvia.workspace.grove.GroveQuery(text = rawQ, limit = 25))
                                            val gArr = org.json.JSONArray()
                                            for (h in gHits) {
                                                gArr.put(
                                                    JSONObject()
                                                        .put("id", h.id.value)
                                                        .put("type", h.type.name)
                                                        .put("title", h.title)
                                                        .put("domain", h.domain)
                                                        .put("snippet", h.bodyText.take(260))
                                                )
                                            }
                                            val lHits = if (rawQ.isNotBlank()) com.senvia.workspace.grove.GroveLocusRepository.searchLocusFts(appCtx, rawQ, limit = 10) else emptyList()
                                            val lArr = org.json.JSONArray()
                                            for (lh in lHits) {
                                                lArr.put(
                                                    JSONObject()
                                                        .put("workId", lh.workId)
                                                        .put("workTitle", lh.workTitle)
                                                        .put("shortRef", lh.shortRef)
                                                        .put("lang", lh.langCode)
                                                        .put("snippet", lh.snippetText)
                                                )
                                            }
                                            JSONObject()
                                                .put("ok", true)
                                                .put("query", rawQ)
                                                .put("groveCount", gHits.size)
                                                .put("groveHits", gArr)
                                                .put("locusCount", lHits.size)
                                                .put("locusHits", lArr)
                                        }.getOrElse { err ->
                                            JSONObject().put("ok", false).put("error", err.message ?: "grove search failed")
                                        }
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.method == "GET" && req.path.startsWith("/api/components") -> {
                                        val rawQ = if ("q=" in req.path) {
                                            runCatching { java.net.URLDecoder.decode(req.path.substringAfter("q=").substringBefore('&'), "UTF-8") }.getOrDefault("")
                                        } else ""
                                        val out = SentiaLearningComponentDb.toCatalogJson(appCtx, query = rawQ)
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/components") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val action = SentiaBrainConfig.safeJsonString(j, "action", "list").lowercase()
                                        val out = when (action) {
                                            "delete" -> {
                                                val id = SentiaBrainConfig.safeJsonString(j, "id", "")
                                                if (id.isNotBlank()) SentiaLearningComponentDb.deleteUserComponent(appCtx, id)
                                                SentiaLearningComponentDb.toCatalogJson(appCtx)
                                            }
                                            else -> SentiaLearningComponentDb.toCatalogJson(appCtx, SentiaBrainConfig.safeJsonString(j, "query", ""))
                                        }
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/propose") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val out = runCatching {
                                            val grove = SenviaWorkspaceRoot.get(appCtx).grove
                                            val pid = grove.proposeGenerated(
                                                GeneratedProposal(
                                                    proposedType = GroveObjectType.AXIOM,
                                                    proposedTitle = SentiaBrainConfig.safeJsonString(j, "title", "Sentia WebUI Note").take(96),
                                                    domain = SentiaBrainConfig.safeJsonString(j, "domain", "eng.sentia"),
                                                    symbolicRepr = SentiaBrainConfig.safeJsonString(j, "symbolicRepr", "").takeIf { it.isNotBlank() },
                                                    bodyText = SentiaBrainConfig.safeJsonString(j, "bodyText", "").trim(),
                                                    engine = "sentia-webui",
                                                    model = SentiaBrainConfig.safeJsonString(j, "model", "local-gguf"),
                                                )
                                            )
                                            JSONObject().put("ok", true).put("proposalId", pid.value)
                                        }.getOrElse { err ->
                                            JSONObject().put("ok", false).put("diagnostic", err.message ?: "propose skipped")
                                        }
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.path.startsWith("/api/tools/schema") -> {
                                        val schema = SentiaEngineeringToolPipeline.toolSchemaJson().toString(2)
                                        writeResponse(os, "application/json; charset=utf-8", schema.toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.path.startsWith("/api/tools/telemetry") -> {
                                        val snap = SentiaEngineeringToolPipeline.toolSimReadTelemetrySnapshot(JSONObject().put("sim_target", "ALL"))
                                        writeResponse(os, "application/json; charset=utf-8", snap.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.method == "GET" && req.path.startsWith("/api/world/status") -> {
                                        val st = com.senvia.workspace.sims.SenviaWorldContinuityEngine.buildWorldContinuityStatusJson(appCtx)
                                        writeResponse(os, "application/json; charset=utf-8", st.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/world/bundle") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val action = SentiaBrainConfig.safeJsonString(j, "action", "export").lowercase()
                                        val out = when (action) {
                                            "corridor" -> {
                                                val corName = SentiaBrainConfig.safeJsonString(j, "corridor", "")
                                                val cor = com.senvia.workspace.sims.SenviaWorldCorridor.fromIdOrName(corName)
                                                if (cor != null) {
                                                    com.senvia.workspace.sims.SenviaWorldContinuityEngine.executeCorridorTransition(appCtx, cor)
                                                } else {
                                                    JSONObject().put("ok", false).put("error", "Unknown corridor: $corName")
                                                }
                                            }
                                            "import" -> {
                                                val p = SentiaBrainConfig.safeJsonString(j, "path", "")
                                                val f = java.io.File(p)
                                                com.senvia.workspace.sims.SenviaWorldContinuityEngine.importScenarioBundle(appCtx, f).fold(
                                                    onSuccess = { tab -> JSONObject().put("ok", true).put("restoredTab", tab) },
                                                    onFailure = { e -> JSONObject().put("ok", false).put("error", e.message ?: "import failed") },
                                                )
                                            }
                                            else -> {
                                                val ttl = SentiaBrainConfig.safeJsonString(j, "title", "sentia_world_snapshot")
                                                val outF = com.senvia.workspace.sims.SenviaWorldContinuityEngine.exportScenarioBundle(appCtx, ttl)
                                                JSONObject().put("ok", true).put("path", outF.absolutePath).put("name", outF.name).put("sizeBytes", outF.length())
                                            }
                                        }
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/tools/call") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val toolName = SentiaBrainConfig.safeJsonString(j, "tool", SentiaBrainConfig.safeJsonString(j, "name", ""))
                                        val args = j.optJSONObject("arguments") ?: j.optJSONObject("args") ?: j
                                        val out = runCatching {
                                            SentiaEngineeringToolPipeline.executeToolCall(appCtx, toolName, args)
                                        }.getOrElse { err ->
                                            JSONObject().put("ok", false).put("error", err.message ?: "tool execution failed")
                                        }
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.method == "POST" && req.path.startsWith("/api/tools/design-loop") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val brief = SentiaBrainConfig.safeJsonString(j, "brief", "Design a high-L/D carbon fiber drone for a Storm Gale flight test")
                                        val maxIter = j.optInt("max_iterations", 3).coerceIn(1, 4)
                                        val out = runCatching {
                                            val rep = SentiaEngineeringToolPipeline.runDesignTestRefineLoop(appCtx, brief, maxIter)
                                            JSONObject().put("ok", true).put("report", rep.toJson()).put("summary", rep.formatHumanSummary())
                                        }.getOrElse { err ->
                                            JSONObject().put("ok", false).put("error", err.message ?: "design loop failed")
                                        }
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.path.startsWith("/api/objects") -> {
                                        val reg = com.senvia.workspace.grove.SenviaWorldObjectRegistry
                                        reg.loadAdaptedStatesFromDisk(appCtx)
                                        val out = if (req.method == "POST") {
                                            val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                            val res = SentiaEngineeringToolPipeline.executeToolCall(appCtx, "object_inspect_adapt", j)
                                            reg.saveAdaptedStatesToDisk(appCtx)
                                            res
                                        } else {
                                            reg.exportAllObjectsJson()
                                        }
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.path.startsWith("/api/ascii/render") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val out = SentiaEngineeringToolPipeline.executeToolCall(appCtx, "ascii_render_scene", j)
                                            .put("gbnf", com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.LLAMA_CPP_GBNF_GRAMMAR)
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.path.startsWith("/api/quadrivium/grow") -> {
                                        val j = runCatching { JSONObject(req.bodyUtf8) }.getOrElse { JSONObject() }
                                        val spec = com.senvia.workspace.grove.QuadriviumSpec(
                                            seed = j.optLong("seed", 16180339L),
                                            maxDepth = j.optInt("depth", j.optInt("maxDepth", 5)).coerceIn(1, 8),
                                            scaleRatio = j.optDouble("phi", j.optDouble("scaleRatio", 0.61803398875)),
                                            angleRad = Math.toRadians(j.optDouble("angleDeg", 32.0)),
                                            angularPhaseRad = Math.toRadians(j.optDouble("phaseDeg", 0.0)),
                                            spatial3D = j.optBoolean("spatial3D", false),
                                        )
                                        val snap = com.senvia.workspace.grove.SenviaQuadriviumService.generate(spec)
                                        val out = snap.toJson()
                                            .put("ok", true)
                                            .put("ascii", com.senvia.workspace.grove.SenviaQuadriviumService.renderSnapshotToAscii(snap).joinToString("\n"))
                                            .put("braille", com.senvia.workspace.grove.SenviaQuadriviumService.renderSnapshotToBraille(snap).joinToString("\n"))
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    req.method == "GET" && req.path.startsWith("/api/sentia/mind-state") -> {
                                        val m = com.senvia.workspace.audio.SentiaMindSharedBus.mind
                                        val u = com.senvia.workspace.audio.SentiaMindSharedBus.userState
                                        val out = JSONObject()
                                            .put("ok", true)
                                            .put("thoughtSummary", m.thoughtSummary)
                                            .put("spoofVerdict", m.spoofVerdict.name)
                                            .put("userStatusCaption", u.statusCaption)
                                            .put("asciiExpressionEnabled", com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.expressionEnabled)
                                            .put("asciiGrammarEnforced", com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.enforceGrammarInLlm)
                                        writeResponse(os, "application/json; charset=utf-8", out.toString().toByteArray(StandardCharsets.UTF_8))
                                    }
                                    else -> {
                                        writeResponse(os, "text/html; charset=utf-8", htmlBytes)
                                    }
                                }
                            }
                        }
                    }, "senvia-webui-req").start()
                }
            }.onFailure { running.set(false) }
        }, "senvia-webui-loopback").apply { isDaemon = true; start() }
    }

    private fun parseHttpRequest(ins: InputStream): HttpReq? {
        val hdrBuf = ByteArrayOutputStream(512)
        var state = 0
        while (hdrBuf.size() < 16384) {
            val b = ins.read()
            if (b < 0) break
            hdrBuf.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) break
        }
        if (hdrBuf.size() == 0) return null
        val hdrText = String(hdrBuf.toByteArray(), StandardCharsets.US_ASCII)
        val lines = hdrText.split("\r\n")
        val reqParts = lines.firstOrNull()?.split(' ') ?: return null
        val method = reqParts.getOrNull(0) ?: "GET"
        val path = reqParts.getOrNull(1) ?: "/"

        var contentLength = 0
        for (ln in lines.drop(1)) {
            if (ln.startsWith("Content-Length:", ignoreCase = true)) {
                contentLength = ln.substringAfter(':').trim().toIntOrNull() ?: 0
            }
        }
        val cappedLen = contentLength.coerceIn(0, 2 * 1024 * 1024)
        val bodyBytes = ByteArray(cappedLen)
        var readTotal = 0
        while (readTotal < cappedLen) {
            val n = ins.read(bodyBytes, readTotal, cappedLen - readTotal)
            if (n <= 0) break
            readTotal += n
        }
        return HttpReq(method, path, String(bodyBytes, 0, readTotal, StandardCharsets.UTF_8))
    }

    private fun writeResponse(os: OutputStream, contentType: String, body: ByteArray) {
        val hdr = (
            "HTTP/1.1 200 OK\r\n" +
                "Content-Type: $contentType\r\n" +
                "Content-Length: ${body.size}\r\n" +
                "Cache-Control: no-store\r\n" +
                "Connection: close\r\n\r\n"
            ).toByteArray(StandardCharsets.US_ASCII)
        os.write(hdr)
        os.write(body)
        os.flush()
    }

    companion object { const val DEFAULT_PORT = 8088 }
}
