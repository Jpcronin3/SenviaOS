package com.senvia.workspace.grove

import kotlin.math.max

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * SenviaOS v1.8.5 Grove Knowledgebase Ingestor & Ranked Multi-Keyword Recall Engine.
 *
 * Lets the operator ingest Markdown/text notes, files (`.md`, `.txt`, `.json`, `.csv`, `.tsv`, `.log`, `.html`),
 * entire folders (`/sdcard/Senvia/Grove/Ingest` & `Library`), or shell/URL snapshots directly into Grove
 * `ACCEPTED_K` (chunked cleanly for 1024..2048-ctx local GGUF models), and recalls relevant Grove entries
 * using stopword-filtered keyword scoring so natural-language questions reliably hit Grove!
 */
object GroveKnowledgeIngestor {

    private const val CHUNK_MAX_CHARS = 1500
    private const val PREFS_RAG_PINS = "senvia_grove_rag_pins_v1"
    private const val KEY_PINNED_IDS = "pinned_artifact_ids_csv"
    private const val MAX_PINNED_ARTIFACTS = 6

    private val pinLock = Any()
    private val pinnedIdsMem = LinkedHashSet<String>()
    @Volatile private var pinsLoaded: Boolean = false

    enum class RagTopicDomain(val label: String) {
        PHYSICS_MATH("PHYSICS_MATH"),
        AUDIO_MIDI("AUDIO_MIDI"),
        HERITAGE_SCROLL("HERITAGE_SCROLL"),
        CLASSICAL_LEXICON("CLASSICAL_LEXICON"),
        GROVE_ECOLOGY("GROVE_ECOLOGY"),
        ENGINEERING_CAD("ENGINEERING_CAD"),
        SYSTEM_OS("SYSTEM_OS"),
    }

    private val DOMAIN_KEYWORDS: Map<RagTopicDomain, Set<String>> = mapOf(
        RagTopicDomain.PHYSICS_MATH to setOf(
            "physics", "math", "euclid", "geometry", "axiom", "thermo", "thermodynamics", "mechanics",
            "aero", "aerodynamics", "orbital", "quadrivium", "shunya", "eka", "phi", "pi", "cab-01",
            "dimensional", "energy", "force", "equation", "calculus", "gravity", "entropy", "nsb", "comp",
        ),
        RagTopicDomain.AUDIO_MIDI to setOf(
            "audio", "midi", "synth", "bpm", "drum", "soundbank", "oscillator", "dsp", "vdj",
            "baritone", "vocal", "spectrum", "chord", "arp", "arpeggiator", "acoustic", "ear", "music", "song",
        ),
        RagTopicDomain.HERITAGE_SCROLL to setOf(
            "heritage", "potos", "covenant", "scroll", "sacred", "scripture", "provenance", "torah",
            "quran", "veda", "rigveda", "dhammapada", "dao", "indigenous", "salish", "lummi", "governance",
        ),
        RagTopicDomain.CLASSICAL_LEXICON to setOf(
            "lexicon", "dictionary", "translate", "translation", "greek", "hebrew", "latin", "sanskrit",
            "arabic", "etymology", "lemma", "gloss", "define", "definition", "meaning", "language", "lex",
        ),
        RagTopicDomain.GROVE_ECOLOGY to setOf(
            "grove", "sanctuary", "tree", "forest", "squirrel", "fox", "deer", "otter", "bird", "heron",
            "egret", "frog", "turtle", "tortoise", "puma", "coati", "guanaco", "pond", "dew", "lantern",
            "steward", "tea", "biome", "wildlife", "ecology", "weather", "rain", "cloud", "sky",
        ),
        RagTopicDomain.ENGINEERING_CAD to setOf(
            "cad", "obj", "mesh", "drone", "flight", "mech", "submarine", "rov", "car", "track",
            "obd", "pid", "hardware", "rpi", "motor", "bridge", "quarry", "stone", "chisel", "saw", "stress",
        ),
        RagTopicDomain.SYSTEM_OS to setOf(
            "senvia", "sentia", "magisk", "guard", "firewall", "terminal", "cpu", "core", "ram",
            "battery", "llama", "ollama", "context", "rag", "artifact", "pin", "unpin", "directory",
            "index", "lookup", "recall", "telemetry", "state", "memory",
        ),
    )

    private val STOP_WORDS = setOf(
        "a", "an", "and", "are", "as", "at", "be", "but", "by", "can", "could", "did", "do", "does",
        "explain", "for", "from", "give", "had", "has", "have", "hello", "help", "hey", "hi", "how",
        "i", "if", "in", "into", "is", "it", "its", "know", "let", "me", "my", "of", "on", "or", "our",
        "please", "senvia", "sentia", "show", "so", "some", "summarize", "tell", "that", "the", "their",
        "them", "then", "there", "these", "they", "this", "to", "us", "use", "using", "was", "we",
        "were", "what", "when", "where", "which", "who", "why", "will", "with", "would", "you", "your",
    )

    data class RecallBundle(
        val hits: List<GroveObject>,
        val inventorySummary: String,
        val explicitGroveCommand: Boolean,
        val supplementalContext: String = "",
        val pinnedIds: Set<String> = emptySet(),
        val activeDomains: Set<RagTopicDomain> = emptySet(),
        val compactDirectoryHint: String = "",
    )

    private fun ensurePinsLoaded(context: Context) {
        if (pinsLoaded) return
        synchronized(pinLock) {
            if (pinsLoaded) return
            val raw = runCatching {
                context.applicationContext.getSharedPreferences(PREFS_RAG_PINS, Context.MODE_PRIVATE)
                    .getString(KEY_PINNED_IDS, "").orEmpty()
            }.getOrDefault("")
            pinnedIdsMem.clear()
            for (tok in raw.split(',')) {
                val id = tok.trim()
                if (id.isNotEmpty() && pinnedIdsMem.size < MAX_PINNED_ARTIFACTS) pinnedIdsMem.add(id)
            }
            pinsLoaded = true
        }
    }

    private fun savePins(context: Context) {
        val csv = synchronized(pinLock) { pinnedIdsMem.joinToString(",") }
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_RAG_PINS, Context.MODE_PRIVATE)
                .edit().putString(KEY_PINNED_IDS, csv).apply()
        }
    }

    fun pinArtifact(context: Context, idRaw: String): Boolean {
        ensurePinsLoaded(context)
        val clean = idRaw.trim().trim('[', ']')
        if (clean.isEmpty()) return false
        val added = synchronized(pinLock) {
            if (pinnedIdsMem.size >= MAX_PINNED_ARTIFACTS && clean !in pinnedIdsMem) {
                val first = pinnedIdsMem.firstOrNull()
                if (first != null) pinnedIdsMem.remove(first)
            }
            pinnedIdsMem.add(clean)
        }
        savePins(context)
        return added || clean in listPinnedArtifactIds(context)
    }

    fun unpinArtifact(context: Context, idRaw: String): Boolean {
        ensurePinsLoaded(context)
        val clean = idRaw.trim().trim('[', ']')
        val removed = synchronized(pinLock) {
            pinnedIdsMem.remove(clean) || pinnedIdsMem.removeAll { it.equals(clean, ignoreCase = true) }
        }
        if (removed) savePins(context)
        return removed
    }

    fun clearPinnedArtifacts(context: Context) {
        ensurePinsLoaded(context)
        synchronized(pinLock) { pinnedIdsMem.clear() }
        savePins(context)
    }

    fun listPinnedArtifactIds(context: Context): List<String> {
        ensurePinsLoaded(context)
        return synchronized(pinLock) { pinnedIdsMem.toList() }
    }

    fun inferActiveDomains(rawText: String): Set<RagTopicDomain> {
        val low = rawText.lowercase(Locale.US)
        val tokens = tokenizeQueryKeywords(rawText).toSet()
        val matched = LinkedHashSet<RagTopicDomain>()
        for ((dom, keys) in DOMAIN_KEYWORDS) {
            var hits = 0
            for (k in keys) {
                if (k in tokens || (k.length >= 4 && k in low)) hits++
            }
            if (hits > 0) matched.add(dom)
        }
        return matched
    }

    fun classifyArtifactDomain(obj: GroveObject): RagTopicDomain {
        val domLow = obj.domain.lowercase(Locale.US)
        val idLow = obj.id.value.lowercase(Locale.US)
        val titleLow = obj.title.lowercase(Locale.US)
        return when {
            domLow.startsWith("potos.heritage") || "heritage" in idLow || "covenant" in idLow || "scroll" in domLow -> RagTopicDomain.HERITAGE_SCROLL
            "lex:" in idLow || "dict" in domLow || "lexicon" in domLow || "lang" in domLow -> RagTopicDomain.CLASSICAL_LEXICON
            "audio" in domLow || "midi" in domLow || "sound" in domLow || "vocal" in idLow || "baritone" in idLow || "synth" in titleLow -> RagTopicDomain.AUDIO_MIDI
            "grove" in domLow || "ecolog" in domLow || "botan" in domLow || "fauna" in domLow || "weather" in domLow -> RagTopicDomain.GROVE_ECOLOGY
            "cad" in domLow || "eng." in domLow || "aero" in domLow || "mech" in domLow || "obd" in domLow || "rpi" in domLow -> RagTopicDomain.ENGINEERING_CAD
            "phys" in domLow || "math" in domLow || "euclid" in idLow || "axiom:" in idLow || "quadrivium" in idLow -> RagTopicDomain.PHYSICS_MATH
            else -> RagTopicDomain.SYSTEM_OS
        }
    }

    /**
     * Builds a compact grouped directory index of Grove ACCEPTED_K artifacts (counts + IDs/titles)
     * so Sentia / Gemini can browse all 200+ artifacts and fetch exact items on demand without context bloat.
     */
    fun buildCompactDirectoryIndex(context: Context, domainFilter: String = "", limit: Int = 36): String {
        val grove = runCatching { SenviaWorkspaceRoot.get(context.applicationContext).grove }.getOrNull()
            ?: return "Grove unavailable"
        val all = runCatching { grove.search(GroveQuery(text = "", limit = 300)) }.getOrElse { emptyList() }
        val domReq = domainFilter.trim().uppercase(Locale.US)
        val byDom = LinkedHashMap<RagTopicDomain, ArrayList<GroveObject>>()
        for (d in RagTopicDomain.values()) byDom[d] = ArrayList()
        for (obj in all) {
            byDom[classifyArtifactDomain(obj)]?.add(obj)
        }
        val pins = listPinnedArtifactIds(context)
        val sb = StringBuilder()
        sb.append("Grove Artifact Directory (${all.size} indexed")
        if (pins.isNotEmpty()) sb.append(" | Pinned: ${pins.joinToString(", ")}")
        sb.appendLine("):")
        sb.append("Domains: ")
        sb.appendLine(byDom.entries.filter { it.value.isNotEmpty() }.joinToString(", ") { "${it.key.label}(${it.value.size})" })

        var shown = 0
        val cap = limit.coerceIn(6, 80)
        for ((dom, list) in byDom) {
            if (list.isEmpty()) continue
            if (domReq.isNotEmpty() && dom.label != domReq && !dom.label.contains(domReq)) continue
            val takeN = if (domReq.isNotEmpty()) cap else max(2, (cap / 6)).coerceAtMost(list.size)
            for (obj in list.take(takeN)) {
                if (shown >= cap) break
                val pinMark = if (obj.id.value in pins) "*PIN* " else ""
                sb.append("- ").append(pinMark).append('[').append(obj.id.value).append("] (").append(dom.label).append(") ")
                    .appendLine(obj.title.take(54))
                shown++
            }
        }
        return sb.toString().trim()
    }

    /**
     * Direct on-demand lookup by exact ID (`axiom:nsb-18800`, `document:scroll-...`) or title/keyword query.
     */
    fun lookupArtifactByIdOrQuery(context: Context, idOrQuery: String, limit: Int = 5): List<GroveObject> {
        val grove = runCatching { SenviaWorkspaceRoot.get(context.applicationContext).grove }.getOrNull()
            ?: return emptyList()
        val clean = idOrQuery.trim().trim('[', ']')
        if (clean.isEmpty()) return emptyList()
        val exact = runCatching { grove.get(GroveId(clean)) }.getOrNull()
        if (exact != null) return listOf(exact)
        val hits = ArrayList<GroveObject>()
        val all = runCatching { grove.search(GroveQuery(text = "", limit = 300)) }.getOrElse { emptyList() }
        val low = clean.lowercase(Locale.US)
        for (obj in all) {
            if (obj.id.value.equals(clean, ignoreCase = true) || low in obj.id.value.lowercase(Locale.US)) {
                hits.add(obj)
            }
        }
        if (hits.size < limit) {
            val fts = runCatching { grove.search(GroveQuery(text = clean, limit = limit * 2)) }.getOrElse { emptyList() }
            for (f in fts) {
                if (hits.none { it.id.value == f.id.value }) hits.add(f)
            }
        }
        return hits.take(limit.coerceIn(1, 12))
    }

    fun tokenizeQueryKeywords(rawText: String): List<String> =
        rawText.lowercase(Locale.US)
            .replaceFirst(Regex("^(?:@grove|/grove)\\s*", RegexOption.IGNORE_CASE), "")
            .split(Regex("[^a-z0-9:_.-]+"))
            .map { it.trim('.', '-', '_') }
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .distinct()

    fun ingestFolder(context: Context): File {
        val dir = File(Environment.getExternalStorageDirectory(), "Senvia/Grove/Ingest")
        runCatching { dir.mkdirs() }
        return dir
    }

    /**
     * Splits long text on paragraph/line boundaries into `<= CHUNK_MAX_CHARS` sections and upserts
     * each into `GroveObjects` (`ACCEPTED_K`) + FTS4 index. Returns number of chunks stored.
     */
    fun ingestTextDocument(
        context: Context,
        title: String,
        domain: String = "kb.ingested",
        type: GroveObjectType = GroveObjectType.DOCUMENT,
        rawBody: String,
        idSlugPrefix: String? = null,
    ): Int {
        val cleanTitle = title.trim().ifEmpty { "Ingested Knowledge" }
        val cleanBody = normalizeBodyText(rawBody)
        if (cleanBody.isEmpty()) return 0

        val grove = SenviaWorkspaceRoot.get(context.applicationContext).grove
        val chunks = splitIntoChunks(cleanBody, CHUNK_MAX_CHARS)
        val baseSlug = (idSlugPrefix ?: cleanTitle)
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(28)
            .ifEmpty { "doc-${System.currentTimeMillis() / 1000L}" }

        for ((idx, chunk) in chunks.withIndex()) {
            val partTitle = if (chunks.size == 1) cleanTitle else "$cleanTitle (Part ${idx + 1}/${chunks.size})"
            val idRaw = if (chunks.size == 1) "${type.name.lowercase(Locale.US)}:$baseSlug" else "${type.name.lowercase(Locale.US)}:$baseSlug-p${idx + 1}"
            grove.upsertAxiom(
                idRaw = idRaw,
                type = type,
                title = partTitle,
                domain = domain.trim().ifEmpty { "kb.ingested" },
                symbolicRepr = if (chunks.size > 1) "chunk=${idx + 1}/${chunks.size}" else null,
                bodyText = chunk,
            )
        }
        return chunks.size
    }

    fun ingestFile(context: Context, file: File, customDomain: String = "kb.files"): Int {
        if (!file.isFile || !file.canRead()) return 0
        val raw = runCatching {
            file.inputStream().bufferedReader(StandardCharsets.UTF_8).use { r ->
                val buf = CharArray(64 * 1024)
                val n = r.read(buf)
                if (n > 0) String(buf, 0, n) else ""
            }
        }.getOrDefault("")
        if (raw.isBlank()) return 0
        val body = if (file.extension.lowercase(Locale.US) in setOf("html", "htm")) {
            raw.replace(Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("<[^>]+>"), " ")
        } else {
            raw
        }
        val docType = when (file.extension.lowercase(Locale.US)) {
            "md" -> GroveObjectType.DOCUMENT
            "sql", "json" -> GroveObjectType.ARTIFACT
            else -> GroveObjectType.DOCUMENT
        }
        return ingestTextDocument(
            context = context,
            title = file.nameWithoutExtension,
            domain = customDomain,
            type = docType,
            rawBody = body,
            idSlugPrefix = file.nameWithoutExtension,
        )
    }

    fun ingestUri(context: Context, uri: Uri, fallbackName: String = "picked_doc"): Int {
        val raw = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(StandardCharsets.UTF_8)?.use { r ->
                val buf = CharArray(64 * 1024)
                val n = r.read(buf)
                if (n > 0) String(buf, 0, n) else ""
            }.orEmpty()
        }.getOrDefault("")
        if (raw.isBlank()) return 0
        val leaf = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.substringBeforeLast('.') ?: fallbackName
        val isHtml = raw.trimStart().startsWith("<!DOCTYPE", ignoreCase = true) || raw.trimStart().startsWith("<html", ignoreCase = true)
        val cleaned = if (isHtml) raw.replace(Regex("<[^>]+>"), " ") else raw
        return ingestTextDocument(
            context = context,
            title = leaf.ifBlank { fallbackName },
            domain = "kb.imported",
            type = GroveObjectType.DOCUMENT,
            rawBody = cleaned,
            idSlugPrefix = leaf,
        )
    }

    fun syncGroveFolders(context: Context): Pair<Int, Int> {
        val ext = Environment.getExternalStorageDirectory()
        val folders = listOf(
            ingestFolder(context) to "kb.ingest",
            File(ext, "Senvia/Grove/Library") to "kb.library",
            File(ext, "Senvia/Grove/Scrolls") to "kb.scrolls",
        )
        val allowedExts = setOf("md", "txt", "json", "csv", "tsv", "log", "conf", "yaml", "yml")
        var filesIngested = 0
        var chunksStored = 0
        for ((dir, dom) in folders) {
            if (!dir.isDirectory) continue
            runCatching {
                dir.walkTopDown().maxDepth(3).forEach { f ->
                    if (f.isFile && f.extension.lowercase(Locale.US) in allowedExts && f.length() in 4L..(512 * 1024L)) {
                        // Skip vendor seed scrolls already seeded as scroll:001 / scroll:altar-init
                        if (f.name in setOf("SCROLL_001.md", "SCROLL_ALTAR_INIT.md", "SCROLL_ALPHEU_CULTIVATION.md", "SCROLL_PERSONA_TRANSMISSION.md")) return@forEach
                        val n = ingestFile(context, f, dom)
                        if (n > 0) {
                            filesIngested++
                            chunksStored += n
                        }
                    }
                }
            }
        }
        return filesIngested to chunksStored
    }

    /**
     * Multi-keyword scored Grove recall for Sentia LLM prompts.
     * Supports explicit `@grove` / `/grove` directives as well as automatic keyword recall
     * across all `ACCEPTED_K` objects (Axioms, Scrolls, Documents, Protocols, Concepts, Ambience).
     */
    fun retrieveForPrompt(
        context: Context,
        rawUserPrompt: String,
        maxHits: Int = 5,
        ctxTokens: Int = 2048,
    ): RecallBundle {
        val grove = runCatching { SenviaWorkspaceRoot.get(context.applicationContext).grove }.getOrNull()
            ?: return RecallBundle(emptyList(), "", false)

        val effectiveMaxHits = when {
            ctxTokens >= 8192 -> max(maxHits, 8)
            ctxTokens >= 6144 -> max(maxHits, 7)
            ctxTokens >= 4096 -> max(maxHits, 6)
            else -> maxHits
        }
        val trimmed = rawUserPrompt.trim()
        val explicitGrove = trimmed.startsWith("@grove", ignoreCase = true) ||
            trimmed.startsWith("/grove", ignoreCase = true) ||
            "grove" in trimmed.lowercase(Locale.US)

        // Handle inline natural-language pin / unpin commands cleanly across turns
        val pinMatch = Regex("\\bpin\\s+\\[?([a-z0-9:._-]+)\\]?", RegexOption.IGNORE_CASE).find(trimmed)
        val unpinMatch = Regex("\\bunpin\\s+\\[?([a-z0-9:._-]+)\\]?", RegexOption.IGNORE_CASE).find(trimmed)
        if ("clear pins" in trimmed.lowercase(Locale.US) || "unpin all" in trimmed.lowercase(Locale.US)) {
            clearPinnedArtifacts(context)
        } else {
            if (unpinMatch != null) unpinArtifact(context, unpinMatch.groupValues[1])
            if (pinMatch != null && !trimmed.lowercase(Locale.US).contains("unpin")) {
                val candPin = pinMatch.groupValues[1]
                if (":" in candPin || "-" in candPin || "." in candPin) pinArtifact(context, candPin)
            }
        }

        val cleanedQuery = trimmed
            .replaceFirst(Regex("^(?:@grove|/grove)\\s*", RegexOption.IGNORE_CASE), "")
            .trim()
        val cleanedLow = cleanedQuery.lowercase(Locale.US)
        val activeDomains = inferActiveDomains(cleanedQuery)

        val allRecent = runCatching {
            grove.search(GroveQuery(text = "", limit = 300))
        }.getOrElse { emptyList() }
        val totalGroveCount = runCatching { grove.status().objectCount }.getOrNull() ?: allRecent.size.toLong()

        val byDomCounts = allRecent.groupingBy { classifyArtifactDomain(it).label }.eachCount()
        val pinnedList = listPinnedArtifactIds(context)
        val invSummary = "Grove ACCEPTED_K Inventory ($totalGroveCount total | Pinned=${pinnedList.size} | Domains: " +
            byDomCounts.entries.joinToString(", ") { "${it.key}=${it.value}" } + ")"

        // Resolve all currently pinned artifacts first so they NEVER swap out across follow-up turns!
        val pinnedObjects = ArrayList<GroveObject>()
        val pinnedResolvedSet = HashSet<String>()
        for (pid in pinnedList) {
            val found = runCatching { grove.get(GroveId(pid)) }.getOrNull()
                ?: allRecent.firstOrNull { it.id.value.equals(pid, ignoreCase = true) || it.id.value.endsWith(":$pid", ignoreCase = true) }
            if (found != null && pinnedResolvedSet.add(found.id.value)) {
                pinnedObjects.add(found)
            }
        }

        val wantsDirectory = "directory" in cleanedLow || "artifact index" in cleanedLow || "list artifacts" in cleanedLow ||
            "200" in cleanedLow && "artifact" in cleanedLow
        val dirHint = if (wantsDirectory || explicitGrove) {
            buildCompactDirectoryIndex(context, domainFilter = if (activeDomains.size == 1) activeDomains.first().label else "", limit = 20)
        } else ""

        // Extract meaningful keywords (len >= 2, non-stopword, plus COMP_xxx / scroll:xxx IDs)
        val rawTokens = tokenizeQueryKeywords(if (cleanedQuery.isNotEmpty()) cleanedQuery else trimmed)

        if (rawTokens.isEmpty()) {
            val recent = if (pinnedObjects.isNotEmpty()) {
                pinnedObjects
            } else if (explicitGrove) {
                allRecent.sortedByDescending {
                    (if (it.provenance.kindWire != "VENDOR_SEED") 1_000_000_000_000L else 0L) + it.updatedAtMs
                }.take(effectiveMaxHits)
            } else emptyList()
            return RecallBundle(recent, if (explicitGrove || pinnedObjects.isNotEmpty()) invSummary else "", explicitGrove, "", pinnedResolvedSet, activeDomains, dirHint)
        }

        // Build contiguous 2-word key phrases for exact-phrase proximity boosting!
        val bigrams = ArrayList<String>()
        for (i in 0 until (rawTokens.size - 1).coerceAtMost(5)) {
            bigrams.add("${rawTokens[i]} ${rawTokens[i + 1]}")
        }

        // 1. Run full-database indexed FTS4/LIKE query first so items outside the top 300 are always recalled!
        val candidateMap = LinkedHashMap<String, GroveObject>()
        val indexedHits = runCatching {
            grove.search(GroveQuery(text = if (cleanedQuery.isNotEmpty()) cleanedQuery else trimmed, limit = (effectiveMaxHits * 5).coerceAtLeast(24)))
        }.getOrElse { emptyList() }
        for (h in indexedHits) candidateMap.putIfAbsent(h.id.value, h)
        for (h in allRecent) candidateMap.putIfAbsent(h.id.value, h)

        val scored = ArrayList<Pair<Int, GroveObject>>()
        for (obj in candidateMap.values) {
            if (obj.id.value in pinnedResolvedSet) continue
            val idLow = obj.id.value.lowercase(Locale.US)
            val titleLow = obj.title.lowercase(Locale.US)
            val domLow = obj.domain.lowercase(Locale.US)
            val symLow = obj.symbolicRepr?.lowercase(Locale.US).orEmpty()
            val bodyLow = obj.bodyText.lowercase(Locale.US)
            val objDomain = classifyArtifactDomain(obj)

            var score = 0
            var matchedUnique = 0
            var exactIdHit = false
            for (tok in rawTokens) {
                var hitTok = false
                if (tok == idLow || idLow.endsWith(":$tok")) { score += 26; hitTok = true; exactIdHit = true }
                else if (tok in idLow) { score += 10; hitTok = true }
                if (tok in titleLow) { score += 12; hitTok = true }
                if (tok in domLow) { score += 8; hitTok = true }
                if (symLow.isNotEmpty() && tok in symLow) { score += 7; hitTok = true }
                if (tok in bodyLow) { score += 4; hitTok = true }
                if (hitTok) matchedUnique++
            }
            if (score > 0) {
                val exactPhrase = cleanedLow.length >= 6 && (cleanedLow in titleLow || cleanedLow in bodyLow)
                // Domain Tag Filtering: prevent unrelated cross-domain clutter inside the 8K context budget!
                if (activeDomains.isNotEmpty() && !exactIdHit && !exactPhrase) {
                    if (objDomain in activeDomains) {
                        score += 18
                    } else if (objDomain != RagTopicDomain.SYSTEM_OS || activeDomains.size == 1) {
                        // Drop off-topic unrelated domain matches unless overwhelmingly exact!
                        if (matchedUnique < 2 || score < 24) continue
                        score -= 12
                    }
                }
                if (exactPhrase) score += 24
                for (bg in bigrams) {
                    if (bg in titleLow) score += 14
                    else if (bg in bodyLow) score += 8
                }
                val coverageBonus = ((matchedUnique * 16) / rawTokens.size.coerceAtLeast(1))
                score += coverageBonus
                if (obj.provenance.kindWire != "VENDOR_SEED") score += 4
                if (score > 0) scored.add(score to obj)
            }
        }

        scored.sortWith(compareByDescending<Pair<Int, GroveObject>> { it.first }.thenByDescending { it.second.updatedAtMs })
        // Prepend pinned artifacts first, then fill remaining slots with deduplicated domain-filtered hits!
        val deduped = ArrayList<GroveObject>(effectiveMaxHits)
        val seenKeys = HashSet<String>()
        for (pObj in pinnedObjects) {
            val sig = "${pObj.title.lowercase(Locale.US).take(48)}|${pObj.bodyText.lowercase(Locale.US).take(72)}"
            seenKeys.add(sig)
            deduped.add(pObj)
        }
        for ((_, obj) in scored) {
            if (deduped.size >= effectiveMaxHits) break
            val sig = "${obj.title.lowercase(Locale.US).take(48)}|${obj.bodyText.lowercase(Locale.US).take(72)}"
            if (seenKeys.add(sig)) deduped.add(obj)
        }
        val finalHits = if (deduped.isEmpty() && explicitGrove) {
            allRecent.take(effectiveMaxHits)
        } else {
            deduped
        }

        // 2. Domain-gated supplemental recall (never mixes unrelated Hebrew/Greek lexicon entries into audio/ecology chats!)
        val suppSb = StringBuilder()
        val querySeed = rawTokens.take(6).joinToString(" ")
        val suppLimit = if (ctxTokens >= 6144) 3 else 2
        val allowCompDb = activeDomains.isEmpty() || RagTopicDomain.SYSTEM_OS in activeDomains ||
            RagTopicDomain.ENGINEERING_CAD in activeDomains || RagTopicDomain.AUDIO_MIDI in activeDomains
        if (allowCompDb) {
            runCatching {
                val compHits = com.senvia.workspace.webui.SentiaLearningComponentDb.searchComponents(context, querySeed, limit = suppLimit)
                if (compHits.isNotEmpty()) {
                    suppSb.appendLine("Sentia Learning Component Database Matches:")
                    for (c in compHits) {
                        suppSb.append("- [comp:").append(c.id).append("] ").append(c.name)
                            .append(" (").append(c.category).append(", ").append(c.domainScope).append("): ")
                            .appendLine(c.description.take(if (ctxTokens >= 6144) 280 else 200))
                    }
                }
            }
        }
        val allowLocus = explicitGrove || RagTopicDomain.PHYSICS_MATH in activeDomains ||
            RagTopicDomain.HERITAGE_SCROLL in activeDomains || RagTopicDomain.CLASSICAL_LEXICON in activeDomains
        if (allowLocus && (finalHits.size < effectiveMaxHits || explicitGrove || ctxTokens >= 6144)) {
            runCatching {
                val locusHits = GroveLocusRepository.searchLocusFts(context, querySeed, limit = suppLimit)
                if (locusHits.isNotEmpty()) {
                    suppSb.appendLine("Canonical Grove Locus Library Matches:")
                    for (lh in locusHits) {
                        suppSb.append("- [").append(lh.workId).append(" ").append(lh.shortRef).append("] ")
                            .append(lh.workTitle).append(": ").appendLine(lh.snippetText.take(if (ctxTokens >= 6144) 300 else 220))
                    }
                }
            }
        }
        // Strictly gate multilingual dictionary recall to CLASSICAL_LEXICON queries so unrelated [lex:heb:...] never leaks!
        if (RagTopicDomain.CLASSICAL_LEXICON in activeDomains) {
            runCatching {
                val dictToken = rawTokens.firstOrNull { it.length >= 3 }
                if (dictToken != null) {
                    val dictHits = GroveLocusRepository.searchDictionary(context, dictToken, limit = 2)
                    if (dictHits.isNotEmpty()) {
                        suppSb.appendLine("Grove Multilingual Lexicon Matches:")
                        for (dh in dictHits) {
                            suppSb.append("- [lex:").append(dh.langCode).append(":").append(dh.lemmaBare).append("] ")
                                .append(dh.lemma).append(" — ").appendLine(dh.shortGloss.take(200))
                        }
                    }
                }
            }
        }

        val supplemental = suppSb.toString().trim()
        return RecallBundle(
            hits = finalHits,
            inventorySummary = if (explicitGrove || finalHits.isNotEmpty() || supplemental.isNotEmpty()) invSummary else "",
            explicitGroveCommand = explicitGrove,
            supplementalContext = supplemental,
            pinnedIds = pinnedResolvedSet,
            activeDomains = activeDomains,
            compactDirectoryHint = dirHint,
        )
    }

    private fun normalizeBodyText(raw: String): String =
        raw.replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()
            .joinToString("\n") { it.trimEnd() }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

    private fun splitIntoChunks(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val out = ArrayList<String>()
        val paras = text.split("\n\n")
        val cur = StringBuilder()
        for (p in paras) {
            val piece = p.trim()
            if (piece.isEmpty()) continue
            if (cur.length + piece.length + 2 <= maxChars) {
                if (cur.isNotEmpty()) cur.append("\n\n")
                cur.append(piece)
            } else {
                if (cur.isNotEmpty()) {
                    out.add(cur.toString())
                    cur.setLength(0)
                }
                if (piece.length <= maxChars) {
                    cur.append(piece)
                } else {
                    var start = 0
                    while (start < piece.length) {
                        val end = (start + maxChars).coerceAtMost(piece.length)
                        out.add(piece.substring(start, end))
                        start = end
                    }
                }
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    fun showIngestHubDialog(
        activity: Activity,
        onPickFileRequested: (() -> Unit)? = null,
        onIngested: (() -> Unit)? = null,
    ) {
        val options = buildList {
            add("Paste / Write Knowledge Note or Document -> Grove")
            if (onPickFileRequested != null) {
                add("Import File (.md / .txt / .json / .csv / .html) via Picker")
            }
            add("Sync /sdcard/Senvia/Grove/Ingest & Library Folders")
            add("Capture Shell Command or URL Text -> Grove")
        }.toTypedArray()

        SenviaSafeUi.showDialogSafely(activity) { b ->
            b.setTitle("Ingest Knowledge into Grove (ACCEPTED_K)")
                .setItems(options) { _, which ->
                val hasPicker = onPickFileRequested != null
                when {
                    which == 0 -> showPasteNoteIngestDialog(activity, onIngested)
                    hasPicker && which == 1 -> onPickFileRequested?.invoke()
                    (!hasPicker && which == 1) || (hasPicker && which == 2) -> {
                        Thread {
                            val (files, chunks) = syncGroveFolders(activity)
                            SenviaSafeUi.runOnUiIfAlive(activity, "GroveKnowledgeIngestor#syncFolders") {
                                Toast.makeText(
                                    activity,
                                    "Synced $files file(s) ($chunks chunk(s)) from Senvia/Grove/{Ingest,Library}!",
                                    Toast.LENGTH_LONG,
                                ).show()
                                onIngested?.invoke()
                            }
                        }.start()
                    }
                    else -> showShellOrUrlIngestDialog(activity, onIngested)
                }
            }
                .setNegativeButton("Close", null)
        }
    }

    private fun showPasteNoteIngestDialog(activity: Activity, onIngested: (() -> Unit)?) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 20, 32, 12)
        }
        fun field(hint: String, init: String, minLn: Int = 1): EditText = EditText(activity).apply {
            this.hint = hint; setText(init); typeface = tf; textSize = 11.5f; minLines = minLn
            setTextColor(SenviaUiChrome.TEXT_ICE); setHintTextColor(SenviaUiChrome.MUTED_SLATE)
        }.also { col.addView(it) }

        val titleEt = field("Document / Knowledge Title", "")
        val domEt = field("Domain tag (e.g. kb.notes, eng.nuu, local.field)", "kb.notes")
        val bodyEt = field("Paste notes, facts, specs, or reference text (auto-chunked for Sentia RAG)...", "", minLn = 6)

        SenviaSafeUi.showDialogSafely(activity) { b ->
            b.setTitle("Ingest Note / Document -> Grove")
            .setView(ScrollView(activity).apply { addView(col) })
            .setPositiveButton("Ingest -> ACCEPTED_K") { _, _ ->
                val chunks = ingestTextDocument(
                    context = activity,
                    title = titleEt.text?.toString().orEmpty().ifBlank { "Operator Note" },
                    domain = domEt.text?.toString().orEmpty().ifBlank { "kb.notes" },
                    type = GroveObjectType.DOCUMENT,
                    rawBody = bodyEt.text?.toString().orEmpty(),
                )
                Toast.makeText(activity, "Ingested $chunks Grove knowledge chunk(s) — ready for Sentia recall!", Toast.LENGTH_SHORT).show()
                onIngested?.invoke()
            }
                .setNegativeButton("Cancel", null)
        }
    }

    private fun showShellOrUrlIngestDialog(activity: Activity, onIngested: (() -> Unit)?) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 20, 32, 12)
        }
        val titleEt = EditText(activity).apply {
            hint = "Title (e.g. NUU X7 Hardware Snapshot)"; typeface = tf; textSize = 11.5f
            setTextColor(SenviaUiChrome.TEXT_ICE); setHintTextColor(SenviaUiChrome.MUTED_SLATE)
        }
        val srcEt = EditText(activity).apply {
            hint = "https://... URL or shell command (e.g. cat /proc/cpuinfo)"
            setText("uname -a; cat /proc/meminfo | head -n 12")
            typeface = tf; textSize = 11.5f; minLines = 2
            setTextColor(SenviaUiChrome.TEXT_ICE); setHintTextColor(SenviaUiChrome.MUTED_SLATE)
        }
        col.addView(titleEt)
        col.addView(srcEt)

        SenviaSafeUi.showDialogSafely(activity) { b ->
            b.setTitle("Capture URL or Shell Output -> Grove")
            .setView(col)
            .setPositiveButton("Capture & Ingest") { _, _ ->
                val target = srcEt.text?.toString()?.trim().orEmpty()
                val ttl = titleEt.text?.toString()?.trim().orEmpty().ifEmpty { target.take(32) }
                if (target.isEmpty()) return@setPositiveButton
                Thread {
                    val captured = runCatching {
                        if (target.startsWith("http://") || target.startsWith("https://")) {
                            val c = (URL(target).openConnection() as HttpURLConnection).apply {
                                connectTimeout = 8000; readTimeout = 12000
                            }
                            val raw = c.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                            raw.replace(Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                                .replace(Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                                .replace(Regex("<[^>]+>"), " ")
                        } else {
                            val p = ProcessBuilder("/system/bin/sh", "-c", target).redirectErrorStream(true).start()
                            val txt = p.inputStream.bufferedReader().readText()
                            p.waitFor()
                            txt
                        }
                    }.getOrElse { "" }
                    val n = if (captured.isNotBlank()) {
                        ingestTextDocument(activity, ttl, "kb.captured", GroveObjectType.DOCUMENT, captured)
                    } else 0
                    SenviaSafeUi.runOnUiIfAlive(activity, "GroveKnowledgeIngestor#captureUrl") {
                        Toast.makeText(
                            activity,
                            if (n > 0) "Captured & ingested $n chunk(s) into Grove!" else "Capture returned empty text",
                            Toast.LENGTH_SHORT,
                        ).show()
                        if (n > 0) onIngested?.invoke()
                    }
                }.start()
            }
                .setNegativeButton("Cancel", null)
        }
    }
}
