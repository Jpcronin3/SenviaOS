package com.senvia.workspace.keypad

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.exp
import kotlin.math.max
import org.json.JSONArray
import org.json.JSONObject

/**
 * SenviaOS v1.8.4 Adaptive T9 & Predictive Text Engine powered by `TrigramKneserNey`
 * (`D = 0.75` interpolated Kneser-Ney smoothing with unique-predecessor continuation counts)
 * and `PathwayMemory` / `PathwayBias` reinforcement & decay (`senvia_t9_kneser_ney.json`).
 */
object KeypadAlphabetEngine {
    const val KEYPAD_LEXICON_SCHEMA_VERSION = 1

    enum class InputMode(val label: String) {
        ABC_MULTITAP("ABC Multi-Tap"),
        T9_PREDICT("T9 Predict"),
        DIAL_123("123 Dial"),
    }

    enum class CaseState(val label: String) {
        SENTENCE("Abc"),
        LOWER("abc"),
        UPPER("ABC"),
    }

    data class KeyCap(
        val key: Char,
        val primary: String,
        val sub: String,
        val cycleChars: String,
    )

    private const val DISCOUNT_D = 0.75

    val KEYPAD_GRID: List<List<KeyCap>> = listOf(
        listOf(
            KeyCap('1', "1", ".,?!", ".,?!'\"-@:/1"),
            KeyCap('2', "2", "ABC", "abc2"),
            KeyCap('3', "3", "DEF", "def3"),
        ),
        listOf(
            KeyCap('4', "4", "GHI", "ghi4"),
            KeyCap('5', "5", "JKL", "jkl5"),
            KeyCap('6', "6", "MNO", "mno6"),
        ),
        listOf(
            KeyCap('7', "7", "PQRS", "pqrs7"),
            KeyCap('8', "8", "TUV", "tuv8"),
            KeyCap('9', "9", "WXYZ", "wxyz9"),
        ),
        listOf(
            KeyCap('*', "*", "SHIFT", ""),
            KeyCap('0', "0", "␣ +", " 0+"),
            KeyCap('#', "#", "NEXT ↵", ""),
        ),
    )

    private val CHAR_TO_DIGIT: Map<Char, Char> = buildMap {
        for (c in "abc") put(c, '2')
        for (c in "def") put(c, '3')
        for (c in "ghi") put(c, '4')
        for (c in "jkl") put(c, '5')
        for (c in "mno") put(c, '6')
        for (c in "pqrs") put(c, '7')
        for (c in "tuv") put(c, '8')
        for (c in "wxyz") put(c, '9')
    }

    private val CORE_VOCAB = listOf(
        "the", "and", "you", "that", "was", "for", "are", "with", "his", "they", "this", "have", "from",
        "one", "had", "word", "but", "not", "what", "all", "were", "when", "your", "can", "said", "there",
        "use", "each", "which", "she", "how", "their", "will", "other", "about", "out", "many", "then",
        "them", "these", "some", "her", "would", "make", "like", "him", "into", "time", "has", "look",
        "two", "more", "write", "see", "number", "way", "could", "people", "than", "first", "water",
        "been", "call", "who", "oil", "its", "now", "find", "long", "down", "day", "did", "get", "come",
        "made", "may", "part", "hello", "hey", "hi", "yes", "no", "okay", "thanks", "thank", "please",
        "good", "great", "nice", "cool", "ready", "home", "work", "phone", "text", "message", "send",
        "today", "tonight", "tomorrow", "soon", "later", "meet", "where", "here", "need", "help",
        "status", "check", "update", "online", "offline", "running", "server", "terminal", "shell", "ssh",
        "senvia", "sentia", "grove", "canopy", "audio", "model", "curl", "wget", "ollama", "llama",
        "config", "install", "stage", "system", "log", "network", "guard", "root", "linux", "android",
        "keypad", "test", "start", "stop", "open", "close", "file", "files", "build", "clear", "port",
        "approve", "deny", "restrict", "activity", "socket", "scan", "entropy", "formant", "flanger",
        "delay", "drive", "sequencer", "drumpad", "midi", "tempo", "beat", "recorder", "player",
        "collapse", "opaque", "memory", "disk", "processor", "branding", "manual", "license", "registry",
        "page", "tile", "cognitive", "core", "shinbashira", "axiom", "scroll", "ferrite", "lyapunov",
        "hilbert", "kurtosis", "route", "packet", "socket", "voice", "speech", "synth", "filter",
        "resonance", "alpheu", "engram", "coherence", "sanctuary",
        "i", "a", "mom", "dad", "mama", "papa", "mother", "father", "brother", "sister", "family",
        "friend", "friends", "love", "miss", "sorry", "sure", "fine", "maybe", "really", "always",
        "never", "want", "know", "think", "feel", "give", "take", "tell", "ask", "wait", "walk",
        "talk", "eat", "sleep", "play", "read", "watch", "buy", "pay", "bring", "leave", "stay",
        "live", "happy", "busy", "tired", "hungry", "house", "car", "dog", "cat", "food", "money",
        "school", "store", "doctor", "dinner", "lunch", "breakfast", "coffee", "morning", "night",
        "weekend", "fred", "john", "sarah", "mike", "david", "mary", "chris", "alex", "sam", "lisa",
        "anna", "tom", "bob", "joe", "dan", "ben", "amy", "kate", "emma", "noah", "james", "mark",
        "paul", "steve", "kevin", "brian", "ryan", "eric", "scott", "frank", "jack", "adam", "peter",
    )

    private val SEED_CORPUS = listOf(
        "senvia system online canopy coherence ready",
        "check grove scrolls and sentia status",
        "running local llama server on port",
        "thank you see you soon at home",
        "please call me when you are ready",
        "hey mom and dad i am on my way home",
        "tell fred i will meet him for lunch today",
        "engine ear midi studio filter resonance",
        "guard firewall rules active and verified",
    )

    // TrigramKneserNey counts & unique predecessor continuation sets
    private val unigramCounts = HashMap<String, Int>()
    private val bigramCounts = HashMap<String, MutableMap<String, Int>>()
    private val trigramCounts = HashMap<String, MutableMap<String, Int>>()
    private val uniquePredecessors = HashMap<String, MutableSet<String>>()
    private var totalBigramTypes = 0

    // PathwayMemory & PathwayBias (pathwayName -> token -> reinforced weight)
    private val pathwayMemory = HashMap<String, MutableMap<String, Double>>()
    @Volatile var activePathway: String = "sms_chat"

    private val t9Index: MutableMap<String, MutableList<String>> = HashMap()
    private val userLearnedWords: LinkedHashSet<String> = LinkedHashSet()
    @Volatile private var prevWord2: String = "<s>"
    @Volatile private var prevWord1: String = "<s>"
    @Volatile private var loadedFromDisk = false
    @Volatile private var loadedAssetsSeed = false

    init {
        resetAndSeedLanguageModel()
    }

    private fun indexSeedWord(word: String, freq: Int) {
        val clean = word.trim().lowercase(Locale.US).filter { it in 'a'..'z' }
        if (clean.isEmpty()) return
        if (clean.length < 2 && clean != "a" && clean != "i") return
        val code = wordToDigits(clean)
        if (code.isEmpty()) return
        val list = t9Index.getOrPut(code) { ArrayList() }
        if (!list.contains(clean)) list.add(clean)
        val prev = unigramCounts[clean] ?: 0
        if (freq > prev) unigramCounts[clean] = freq
    }

    @Synchronized
    fun resetAndSeedLanguageModel() {
        unigramCounts.clear()
        bigramCounts.clear()
        trigramCounts.clear()
        uniquePredecessors.clear()
        totalBigramTypes = 0
        pathwayMemory.clear()
        t9Index.clear()
        userLearnedWords.clear()
        loadedAssetsSeed = false

        CORE_VOCAB.forEachIndexed { idx, w ->
            indexSeedWord(w, (360 - idx).coerceAtLeast(25))
        }
        for (line in SEED_CORPUS) {
            ingestSentence(line, pathway = "senvia_ops")
        }
        prevWord2 = "<s>"
        prevWord1 = "<s>"
    }

    fun wordToDigits(word: String): String {
        val sb = StringBuilder(word.length)
        for (ch in word.lowercase(Locale.US)) {
            val d = CHAR_TO_DIGIT[ch] ?: return ""
            sb.append(d)
        }
        return sb.toString()
    }

    @Synchronized
    fun learnWord(word: String) {
        val clean = word.trim().lowercase(Locale.US).filter { it in 'a'..'z' }
        if (clean.isEmpty()) return
        if (clean.length < 2 && clean != "a" && clean != "i") return
        val code = wordToDigits(clean)
        if (code.isEmpty()) return
        val list = t9Index.getOrPut(code) { ArrayList() }
        if (!list.contains(clean)) list.add(0, clean)
        unigramCounts[clean] = (unigramCounts[clean] ?: 20) + 6
        userLearnedWords.add(clean)
    }

    private fun recordNgramTransition(w2: String, w1: String, w: String) {
        learnWord(w)
        unigramCounts[w] = (unigramCounts[w] ?: 15) + 12

        val bgNext = bigramCounts.getOrPut(w1) { HashMap() }
        val prevBg = bgNext[w] ?: 0
        bgNext[w] = prevBg + 1
        val preds = uniquePredecessors.getOrPut(w) { HashSet() }
        if (preds.add(w1)) {
            totalBigramTypes++
        }

        val triKey = "$w2|$w1"
        val tgNext = trigramCounts.getOrPut(triKey) { HashMap() }
        tgNext[w] = (tgNext[w] ?: 0) + 1
    }

    @Synchronized
    fun ingestSentence(sentence: String, pathway: String = activePathway) {
        val tokens = sentence.lowercase(Locale.US)
            .split(Regex("[^a-z]+"))
            .filter { it.length >= 2 }
        if (tokens.isEmpty()) return
        var u2 = "<s>"
        var u1 = "<s>"
        for (tok in tokens) {
            recordNgramTransition(u2, u1, tok)
            reinforcePathway(pathway, tok, 0.45)
            u2 = u1
            u1 = tok
        }
        prevWord2 = u2
        prevWord1 = u1
    }

    @Synchronized
    fun reinforcePathway(pathway: String, word: String, delta: Double) {
        val pName = pathway.trim().ifEmpty { "sms_chat" }
        val clean = word.trim().lowercase(Locale.US).filter { it in 'a'..'z' }
        if (clean.isEmpty()) return
        val map = pathwayMemory.getOrPut(pName) { HashMap() }
        map[clean] = ((map[clean] ?: 0.0) + delta).coerceIn(-4.0, 12.0)
    }

    @Synchronized
    fun decayPathways(factor: Double = 0.96) {
        val f = factor.coerceIn(0.50, 0.999)
        for ((_, map) in pathwayMemory) {
            val it = map.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                val nextVal = e.value * f
                if (nextVal < 0.05 && nextVal > -0.05) it.remove() else e.setValue(nextVal)
            }
        }
    }

    /**
     * Interpolated Kneser-Ney probability `P_KN(w | w2, w1)` with discount `D = 0.75`
     * modulated by `PathwayBias` (`exp(0.15 * b)`).
     */
    @Synchronized
    fun kneserNeyProbability(w2: String, w1: String, word: String, pathway: String = activePathway): Double {
        val clean = word.lowercase(Locale.US)
        // Base continuation probability P_cont(w)
        val predCnt = uniquePredecessors[clean]?.size ?: 0
        val pCont = if (totalBigramTypes > 0 && predCnt > 0) {
            predCnt.toDouble() / totalBigramTypes.toDouble()
        } else {
            ((unigramCounts[clean] ?: 10).toDouble()) / 60_000.0
        }

        // Bigram Kneser-Ney: P_KN(w | w1) = max(c(w1,w) - D, 0)/c(w1,.) + lambda(w1)*P_cont(w)
        val bgMap = bigramCounts[w1]
        val pBigram = if (bgMap != null && bgMap.isNotEmpty()) {
            val denom = bgMap.values.sum().coerceAtLeast(1).toDouble()
            val cBg = (bgMap[clean] ?: 0).toDouble()
            val lambda1 = (DISCOUNT_D * bgMap.size.toDouble()) / denom
            (max(cBg - DISCOUNT_D, 0.0) / denom) + lambda1 * pCont
        } else {
            pCont
        }

        // Trigram Kneser-Ney: P_KN(w | w2, w1) = max(c(w2,w1,w) - D, 0)/c(w2,w1,.) + lambda(w2,w1)*P_KN(w | w1)
        val tgMap = trigramCounts["$w2|$w1"]
        val pTrigram = if (tgMap != null && tgMap.isNotEmpty()) {
            val denom = tgMap.values.sum().coerceAtLeast(1).toDouble()
            val cTg = (tgMap[clean] ?: 0).toDouble()
            val lambda2 = (DISCOUNT_D * tgMap.size.toDouble()) / denom
            (max(cTg - DISCOUNT_D, 0.0) / denom) + lambda2 * pBigram
        } else {
            pBigram
        }

        val bias = pathwayMemory[pathway]?.get(clean) ?: 0.0
        return pTrigram * exp(0.15 * bias)
    }

    @Synchronized
    fun recordWordSelection(word: String) {
        val clean = word.trim().lowercase(Locale.US).filter { it in 'a'..'z' }
        if (clean.isEmpty()) return
        recordNgramTransition(prevWord2, prevWord1, clean)
        reinforcePathway(activePathway, clean, 0.85)
        prevWord2 = prevWord1
        prevWord1 = clean
    }

    @Synchronized
    fun predictNextWords(
        w2: String = prevWord2,
        w1: String = prevWord1,
        pathway: String = activePathway,
        k: Int = 6,
    ): List<String> {
        val candidates = LinkedHashSet<String>()
        trigramCounts["$w2|$w1"]?.keys?.let { candidates.addAll(it) }
        bigramCounts[w1]?.keys?.let { candidates.addAll(it) }
        pathwayMemory[pathway]?.entries?.sortedByDescending { it.value }?.take(12)?.forEach { candidates.add(it.key) }
        if (candidates.size < k) {
            CORE_VOCAB.take(16).forEach { candidates.add(it) }
        }
        return candidates
            .sortedByDescending { cand -> kneserNeyProbability(w2, w1, cand, pathway) }
            .take(k)
    }

    fun predictAutocomplete(prefix: String, caseState: CaseState, atSentenceStart: Boolean): List<String> {
        val p = prefix.trim().lowercase(Locale.US)
        if (p.isEmpty()) {
            return predictNextWords(k = 6).map { applyCase(it, caseState, atSentenceStart) }
        }
        return unigramCounts.keys
            .filter { it.startsWith(p) }
            .sortedByDescending { w ->
                kneserNeyProbability(prevWord2, prevWord1, w, activePathway) * 10000.0 - (w.length - p.length) * 2.5
            }
            .take(6)
            .map { applyCase(it, caseState, atSentenceStart) }
    }

    @Synchronized
    fun predictT9(digitSeq: String, caseState: CaseState, atSentenceStart: Boolean): List<String> {
        if (digitSeq.isEmpty()) return predictAutocomplete("", caseState, atSentenceStart)
        if (digitSeq.any { it !in '2'..'9' }) return predictAutocomplete(digitSeq, caseState, atSentenceStart)

        val exact = t9Index[digitSeq].orEmpty().sortedByDescending { w ->
            kneserNeyProbability(prevWord2, prevWord1, w, activePathway) * 10000.0 + (unigramCounts[w] ?: 10) * 1.15
        }
        val prefixMatches = if (exact.size < 6) {
            t9Index.entries
                .filter { it.key.startsWith(digitSeq) && it.key != digitSeq }
                .flatMap { it.value }
                .distinct()
                .sortedByDescending { w ->
                    kneserNeyProbability(prevWord2, prevWord1, w, activePathway) * 8000.0 +
                        (unigramCounts[w] ?: 10) * 0.45 - (w.length - digitSeq.length) * 14.0
                }
                .take(8 - exact.size)
        } else {
            emptyList()
        }
        val combined = (exact + prefixMatches + listOf(fallbackLiteralForDigits(digitSeq))).distinct().take(6)
        return combined.map { applyCase(it, caseState, atSentenceStart) }
    }

    @Synchronized
    fun loadBundledT9LexiconAsset(context: Context) {
        if (loadedAssetsSeed) return
        loadedAssetsSeed = true
        runCatching {
            context.applicationContext.assets.open("t9_lexicon_seed.tsv").bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                lines.forEach { raw ->
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith("#")) return@forEach
                    val tab = line.indexOf('\t')
                    if (tab <= 0) return@forEach
                    val word = line.substring(0, tab)
                    val freq = line.substring(tab + 1).trim().toIntOrNull() ?: 400
                    indexSeedWord(word, freq)
                }
            }
        }
    }

    private fun modelFile(context: Context): File {
        val hasShared = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        val ext = File(Environment.getExternalStorageDirectory(), "Senvia/Config")
        if (hasShared && (ext.isDirectory || runCatching { ext.mkdirs() }.getOrDefault(false))) {
            if (ext.canWrite()) return File(ext, "senvia_t9_kneser_ney.json")
        }
        return File(context.applicationContext.filesDir, "senvia_t9_kneser_ney.json")
    }

    @Synchronized
    fun ensureLoaded(context: Context) {
        loadBundledT9LexiconAsset(context)
        if (loadedFromDisk) return
        loadedFromDisk = true
        val f = modelFile(context)
        if (!f.isFile || f.length() < 16L) return
        runCatching {
            val root = JSONObject(f.readText(StandardCharsets.UTF_8))
            val wordsArr = root.optJSONArray("learnedWords") ?: JSONArray()
            for (i in 0 until wordsArr.length()) {
                learnWord(wordsArr.optString(i, ""))
            }
            val sentencesArr = root.optJSONArray("recentCorpus") ?: JSONArray()
            for (i in 0 until sentencesArr.length()) {
                val item = sentencesArr.optJSONObject(i) ?: continue
                ingestSentence(item.optString("text", ""), item.optString("pathway", "sms_chat"))
            }
        }
    }

    @Synchronized
    fun saveState(context: Context, lastSentence: String? = null) {
        runCatching {
            val f = modelFile(context)
            val prevCorpus = ArrayList<Pair<String, String>>()
            if (f.isFile) {
                runCatching {
                    val old = JSONObject(f.readText(StandardCharsets.UTF_8)).optJSONArray("recentCorpus") ?: JSONArray()
                    for (i in 0 until old.length()) {
                        val o = old.optJSONObject(i) ?: continue
                        prevCorpus.add(o.optString("text", "") to o.optString("pathway", "sms_chat"))
                    }
                }
            }
            if (!lastSentence.isNullOrBlank()) {
                prevCorpus.add(lastSentence.trim() to activePathway)
            }
            val corpusArr = JSONArray()
            for ((txt, pw) in prevCorpus.filter { it.first.isNotBlank() }.takeLast(80)) {
                corpusArr.put(JSONObject().put("text", txt).put("pathway", pw))
            }
            val learnedArr = JSONArray()
            userLearnedWords.take(250).forEach { learnedArr.put(it) }

            val out = JSONObject()
                .put("schemaVersion", KEYPAD_LEXICON_SCHEMA_VERSION)
                .put("discountD", DISCOUNT_D)
                .put("learnedWords", learnedArr)
                .put("recentCorpus", corpusArr)
            f.parentFile?.mkdirs()
            f.writeText(out.toString(2), StandardCharsets.UTF_8)
        }
    }

    fun cycleCharForKey(key: Char, tapIndex: Int, caseState: CaseState, atSentenceStart: Boolean): Char {
        val cap = KEYPAD_GRID.flatten().firstOrNull { it.key == key } ?: return key
        if (cap.cycleChars.isEmpty()) return key
        val raw = cap.cycleChars[tapIndex % cap.cycleChars.length]
        return when (caseState) {
            CaseState.UPPER -> raw.uppercaseChar()
            CaseState.SENTENCE -> if (atSentenceStart) raw.uppercaseChar() else raw
            CaseState.LOWER -> raw
        }
    }

    private fun fallbackLiteralForDigits(digits: String): String {
        val sb = StringBuilder(digits.length)
        for (d in digits) {
            val cap = KEYPAD_GRID.flatten().firstOrNull { it.key == d }
            sb.append(cap?.cycleChars?.firstOrNull() ?: d)
        }
        return sb.toString()
    }

    private fun applyCase(word: String, caseState: CaseState, atSentenceStart: Boolean): String =
        when (caseState) {
            CaseState.UPPER -> word.uppercase(Locale.US)
            CaseState.SENTENCE -> if (atSentenceStart || word == "i") word.replaceFirstChar { it.uppercaseChar() } else word
            CaseState.LOWER -> word
        }
}
