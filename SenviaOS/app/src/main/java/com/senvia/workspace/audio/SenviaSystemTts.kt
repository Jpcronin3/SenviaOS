package com.senvia.workspace.audio

import android.content.Context
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.config.SenviaPreferences
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sin

/**
 * Multi-Language Google TTS (`com.google.android.tts`) Male & Female Voice Engine.
 *
 * Binds explicitly to Google Speech Services (`com.google.android.tts`) when present on the
 * device (with automatic fallback to the system default `TextToSpeech` engine), resolves real
 * offline Male & Female Google `Voice` packs across all 13 SenviaOS locales (`en-US`, `es-ES`,
 * `fr-FR`, `de-DE`, `pt-BR`, `it-IT`, `ja-JP`, `ko-KR`, `zh-CN`, `zh-TW`, `ar-SA`, `hi-IN`,
 * `ru-RU`), supports WAV synthesis via `synthesizeToFile`, and drives the 3-column
 * `ConsoleVoiceModulatorView` while speaking.
 */
object SenviaSystemTts {

    const val GOOGLE_TTS_PACKAGE = "com.google.android.tts"

    data class VoiceChoice(
        val name: String,
        val genderTag: String,
        val localeTag: String,
        val offline: Boolean,
    )

    private var tts: TextToSpeech? = null
    private var boundEnginePkg: String = ""
    private val ready = AtomicBoolean(false)
    private val initializing = AtomicBoolean(false)
    private val speakingNow = AtomicBoolean(false)
    private val seq = AtomicInteger(1)
    private val pending = ConcurrentLinkedQueue<Pair<String, Boolean>>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ttsWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-tts-worker").apply { isDaemon = true }
    }
    @Volatile private var cachedVoices: Set<Voice>? = null
    @Volatile private var cachedVoicesEngine: TextToSpeech? = null
    @Volatile private var lastProsodySig: String = ""
    private var animPhase: Double = 0.0

    @Volatile var activeVoiceSummary: String = "Google TTS (Initializing...)"
        private set

    private val modulatorTick = object : Runnable {
        override fun run() {
            if (!speakingNow.get()) {
                EngineEarBridge.pushModulatorBars(0, 0, 0)
                return
            }
            animPhase += 0.52
            val low = (380 + (sin(animPhase * 1.1) * 260.0).toInt()).coerceIn(110, 920)
            val mid = (540 + (sin(animPhase * 1.7 + 0.8) * 340.0).toInt()).coerceIn(180, 980)
            val hi = (320 + (sin(animPhase * 2.3 + 1.6) * 250.0).toInt()).coerceIn(90, 880)
            EngineEarBridge.pushModulatorBars(low, mid, hi)
            mainHandler.postDelayed(this, 55L)
        }
    }

    val isSpeaking: Boolean
        get() = speakingNow.get()

    fun init(context: Context, forceRebind: Boolean = false) {
        val appCtx = context.applicationContext
        val preferGoogle = SenviaPreferences.ttsEngineMode(appCtx) == SenviaPreferences.TTS_ENGINE_GOOGLE
        val desiredPkg = if (preferGoogle && isPackageInstalled(appCtx, GOOGLE_TTS_PACKAGE)) {
            GOOGLE_TTS_PACKAGE
        } else {
            ""
        }

        if (!forceRebind && tts != null && (ready.get() || initializing.get()) && boundEnginePkg == desiredPkg) {
            val existing = tts
            if (existing != null && ready.get() && currentProsodySig(appCtx) != lastProsodySig) {
                ttsWorker.execute { runCatching { applySelectedVoiceAndProsody(appCtx, existing) } }
            }
            return
        }
        if (!initializing.compareAndSet(false, true)) return

        runCatching { tts?.shutdown() }
        ready.set(false)
        cachedVoices = null
        cachedVoicesEngine = null
        lastProsodySig = ""
        boundEnginePkg = desiredPkg

        val listener = TextToSpeech.OnInitListener { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts
                if (engine != null) {
                    ttsWorker.execute {
                        runCatching { configureEngineInstance(appCtx, engine) }
                        ready.set(true)
                        initializing.set(false)
                        drainPending(appCtx)
                    }
                } else {
                    initializing.set(false)
                }
            } else if (desiredPkg.isNotEmpty()) {
                // Fallback cleanly to default Android TTS engine if Google TTS package rejected bind
                boundEnginePkg = ""
                tts = TextToSpeech(appCtx) { fbStatus ->
                    if (fbStatus == TextToSpeech.SUCCESS) {
                        val fbEngine = tts
                        if (fbEngine != null) {
                            ttsWorker.execute {
                                runCatching { configureEngineInstance(appCtx, fbEngine) }
                                ready.set(true)
                                initializing.set(false)
                                drainPending(appCtx)
                            }
                        } else {
                            initializing.set(false)
                        }
                    } else {
                        initializing.set(false)
                    }
                }
            } else {
                initializing.set(false)
            }
        }

        tts = if (desiredPkg.isNotEmpty()) {
            TextToSpeech(appCtx, listener, desiredPkg)
        } else {
            TextToSpeech(appCtx, listener)
        }
    }

    private fun isPackageInstalled(context: Context, pkg: String): Boolean =
        runCatching {
            context.packageManager.getPackageInfo(pkg, 0)
            true
        }.getOrDefault(false)

    private fun configureEngineInstance(context: Context, engine: TextToSpeech) {
        bindTargetLocale(context, engine)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                speakingNow.set(true)
                mainHandler.post {
                    mainHandler.removeCallbacks(modulatorTick)
                    mainHandler.post(modulatorTick)
                }
            }

            override fun onDone(utteranceId: String?) {
                speakingNow.set(false)
                mainHandler.post { EngineEarBridge.pushModulatorBars(0, 0, 0) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                speakingNow.set(false)
                mainHandler.post { EngineEarBridge.pushModulatorBars(0, 0, 0) }
            }
        })
        applySelectedVoiceAndProsody(context, engine)
    }

    fun normalizeLanguageCode(raw: String): String = when (raw.trim().lowercase(Locale.US)) {
        "iw" -> "he"
        "ji" -> "yi"
        "tl", "tgl" -> "fil"
        "swa" -> "sw"
        "no", "nob", "nn", "no-no", "nor" -> "nb"
        "gre", "ell" -> "el"
        "dut", "nld" -> "nl"
        "cze", "ces" -> "cs"
        "rum", "ron" -> "ro"
        "ukr" -> "uk"
        "pol" -> "pl"
        "swe" -> "sv"
        "hun" -> "hu"
        "fin" -> "fi"
        else -> raw.trim().lowercase(Locale.US)
    }

    /**
     * Phonetic Greek-to-Latin romanizer used when the device TTS engine lacks an `el-GR` voice pack.
     */
    fun transliterateGreekForFallback(text: String): String {
        val norm = text
            .replace("ού", "ou").replace("ου", "ou").replace("Ού", "Ou").replace("ΟΥ", "OU")
            .replace("αί", "ai").replace("αι", "e").replace("Αι", "E").replace("ΑΙ", "E")
            .replace("εί", "i").replace("ει", "i").replace("Ει", "I").replace("ΕΙ", "I")
            .replace("οί", "i").replace("οι", "i").replace("Οι", "I").replace("ΟΙ", "I")
            .replace("αύ", "av").replace("αυ", "av").replace("εύ", "ev").replace("ευ", "ev")
            .replace("μπ", "b").replace("Μπ", "B").replace("ντ", "d").replace("Ντ", "D")
            .replace("γκ", "g").replace("γγ", "ng")
        val map = mapOf(
            'Α' to "A", 'Ά' to "A", 'α' to "a", 'ά' to "a", 'Β' to "V", 'β' to "v",
            'Γ' to "G", 'γ' to "g", 'Δ' to "D", 'δ' to "d", 'Ε' to "E", 'Έ' to "E", 'ε' to "e", 'έ' to "e",
            'Ζ' to "Z", 'ζ' to "z", 'Η' to "I", 'Ή' to "I", 'η' to "i", 'ή' to "i",
            'Θ' to "Th", 'θ' to "th", 'Ι' to "I", 'Ί' to "I", 'ί' to "i", 'ι' to "i", 'ϊ' to "i", 'ΐ' to "i",
            'Κ' to "K", 'κ' to "k", 'Λ' to "L", 'λ' to "l", 'Μ' to "M", 'μ' to "m",
            'Ν' to "N", 'ν' to "n", 'Ξ' to "X", 'ξ' to "x", 'Ο' to "O", 'Ό' to "O", 'ο' to "o", 'ό' to "o",
            'Π' to "P", 'π' to "p", 'Ρ' to "R", 'ρ' to "r", 'Σ' to "S", 'σ' to "s", 'ς' to "s",
            'Τ' to "T", 'τ' to "t", 'Υ' to "Y", 'Ύ' to "Y", 'υ' to "i", 'ύ' to "i", 'ϋ' to "i", 'ΰ' to "i",
            'Φ' to "F", 'φ' to "f", 'Χ' to "Ch", 'χ' to "ch", 'Ψ' to "Ps", 'ψ' to "ps",
            'Ω' to "O", 'Ώ' to "O", 'ω' to "o", 'ώ' to "o",
        )
        return buildString(norm.length * 2) {
            for (ch in norm) append(map[ch] ?: ch)
        }
    }

    /**
     * Phonetic Ukrainian Cyrillic-to-Latin romanizer used when the device TTS engine lacks `uk`/`ru`.
     */
    fun transliterateUkrainianCyrillicForFallback(text: String): String {
        val map = mapOf(
            'А' to "A", 'а' to "a", 'Б' to "B", 'б' to "b", 'В' to "V", 'в' to "v",
            'Г' to "H", 'г' to "h", 'Ґ' to "G", 'ґ' to "g", 'Д' to "D", 'д' to "d",
            'Е' to "E", 'е' to "e", 'Є' to "Ye", 'є' to "ye", 'Ж' to "Zh", 'ж' to "zh",
            'З' to "Z", 'з' to "z", 'И' to "Y", 'и' to "y", 'І' to "I", 'і' to "i",
            'Ї' to "Yi", 'ї' to "yi", 'Й' to "Y", 'й' to "y", 'К' to "K", 'к' to "k",
            'Л' to "L", 'л' to "l", 'М' to "M", 'м' to "m", 'Н' to "N", 'н' to "n",
            'О' to "O", 'о' to "o", 'П' to "P", 'п' to "p", 'Р' to "R", 'р' to "r",
            'С' to "S", 'с' to "s", 'Т' to "T", 'т' to "t", 'У' to "U", 'у' to "u",
            'Ф' to "F", 'ф' to "f", 'Х' to "Kh", 'х' to "kh", 'Ц' to "Ts", 'ц' to "ts",
            'Ч' to "Ch", 'ч' to "ch", 'Ш' to "Sh", 'ш' to "sh", 'Щ' to "Shch", 'щ' to "shch",
            'Ь' to "", 'ь' to "", 'Ю' to "Yu", 'ю' to "yu", 'Я' to "Ya", 'я' to "ya",
        )
        return buildString(text.length * 2) {
            for (ch in text) append(map[ch] ?: ch)
        }
    }

    /**
     * Converts YIVO Yiddish orthography/diacritics to Hebrew phonetic approximations so a
     * Hebrew (`he-IL`/`iw-IL`) voice pack speaks Yiddish intelligibly when no native `yi` pack exists.
     */
    fun transliterateYiddishForHebrewBridge(yiddishText: String): String {
        return yiddishText
            .replace("ײַ", "איי")
            .replace("אַ", "א")
            .replace("אָ", "או")
            .replace("ײ", "יי")
            .replace("װ", "וו")
            .replace("ױ", "אוי")
            .replace("פֿ", "פ")
            .replace("פּ", "פ")
            .replace("בֿ", "ב")
            .replace("כּ", "כ")
            .replace("תּ", "ת")
            .replace("שׂ", "ס")
            .replace("יִ", "י")
            .replace("וּ", "ו")
            .replace("ע", "א")
    }

    /**
     * Lightweight Ge'ez (Amharic) syllable romanizer used only when the device TTS engine lacks
     * an `am-ET` voice pack, preventing silent dropped glyphs.
     */
    fun transliterateEthiopicAmharicForFallback(text: String): String {
        val baseChars = mapOf(
            0x1200 to "h", 0x1208 to "l", 0x1210 to "h", 0x1218 to "m", 0x1220 to "s",
            0x1228 to "r", 0x1230 to "s", 0x1238 to "sh", 0x1240 to "q", 0x1260 to "b",
            0x1270 to "t", 0x1278 to "ch", 0x1280 to "h", 0x1290 to "n", 0x1298 to "ny",
            0x12A0 to "", 0x12A8 to "k", 0x12C8 to "w", 0x12D0 to "", 0x12D8 to "z",
            0x12E8 to "y", 0x12F0 to "d", 0x1300 to "j", 0x1308 to "g", 0x1320 to "t",
            0x1328 to "ch", 0x1330 to "p", 0x1338 to "ts", 0x1348 to "f", 0x1350 to "p",
        )
        val vowels = arrayOf("e", "u", "i", "a", "ie", "", "o")
        val sb = StringBuilder(text.length * 2)
        for (ch in text) {
            val code = ch.code
            if (code in 0x1200..0x1357) {
                val base = code and 0xFFF8
                val form = code and 0x0007
                val cons = baseChars[base]
                if (cons != null && form in 0..6) {
                    sb.append(cons).append(vowels[form])
                } else {
                    sb.append(ch)
                }
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun bindTargetLocale(context: Context, engine: TextToSpeech): Locale {
        val activeSpec = SenviaLocaleManager.activeLanguageSpec(context)
        val desired = activeSpec.toLocale()
        val r1 = runCatching { engine.setLanguage(desired) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (r1 != TextToSpeech.LANG_MISSING_DATA && r1 != TextToSpeech.LANG_NOT_SUPPORTED) {
            return desired
        }
        val normLang = normalizeLanguageCode(desired.language)
        val candidates = when (normLang) {
            "yi" -> listOf("ji", "he-IL", "iw-IL", "de-DE")
            "he" -> listOf("iw-IL", "he-IL", "iw")
            "fil" -> listOf("fil-PH", "tl-PH", "tl")
            "sw" -> listOf("sw-KE", "sw-TZ", "sw")
            "am" -> listOf("am-ET", "am")
            "yo" -> listOf("yo-NG", "yo")
            "zu" -> listOf("zu-ZA", "zu")
            "ha" -> listOf("ha-NG", "ha")
            "th" -> listOf("th-TH", "th")
            "vi" -> listOf("vi-VN", "vi")
            "ko" -> listOf("ko-KR", "ko")
            "nl" -> listOf("nl-NL", "nl-BE", "nl")
            "pl" -> listOf("pl-PL", "pl")
            "el" -> listOf("el-GR", "el")
            "sv" -> listOf("sv-SE", "sv")
            "uk" -> listOf("uk-UA", "uk", "ru-RU")
            "cs" -> listOf("cs-CZ", "cs")
            "ro" -> listOf("ro-RO", "ro")
            "hu" -> listOf("hu-HU", "hu")
            "nb" -> listOf("nb-NO", "no-NO", "nn-NO", "nb")
            "fi" -> listOf("fi-FI", "fi")
            else -> listOf(desired.language)
        }.map { Locale.forLanguageTag(it) }
        for (cand in candidates) {
            val r = runCatching { engine.setLanguage(cand) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED) {
                return cand
            }
        }
        val r3 = runCatching { engine.setLanguage(Locale.US) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (r3 == TextToSpeech.LANG_MISSING_DATA || r3 == TextToSpeech.LANG_NOT_SUPPORTED) {
            runCatching { engine.setLanguage(Locale.ENGLISH) }
        }
        return Locale.US
    }

    private fun matchesLanguageSpec(voiceLocale: Locale?, spec: SenviaLocaleManager.HumanLanguageSpec): Boolean {
        if (voiceLocale == null) return false
        val vLang = normalizeLanguageCode(voiceLocale.language)
        val sLoc = spec.toLocale()
        val sLang = normalizeLanguageCode(sLoc.language)
        if (sLang == "zh") {
            if (vLang != "zh" && vLang != "cmn") return false
            val vCountry = voiceLocale.country.uppercase(Locale.US)
            val vScript = voiceLocale.script.lowercase(Locale.US)
            val wantsTrad = spec.code.equals("zh-TW", ignoreCase = true)
            return if (wantsTrad) {
                vCountry in setOf("TW", "HK", "MO") || vScript == "hant"
            } else {
                vCountry !in setOf("TW", "HK", "MO") && vScript != "hant"
            }
        }
        if (sLang == "yi") {
            return vLang == "yi" || vLang == "he"
        }
        return vLang == sLang
    }

    private fun getVoicesCached(engine: TextToSpeech): Set<Voice> {
        val cached = cachedVoices
        if (cachedVoicesEngine === engine && cached != null) return cached
        val fetched = runCatching { engine.voices }.getOrNull().orEmpty()
        if (fetched.isNotEmpty()) {
            cachedVoicesEngine = engine
            cachedVoices = fetched
        }
        return fetched
    }

    private fun peekOrLoadVoicesSafe(engine: TextToSpeech): Set<Voice> {
        val cached = cachedVoices
        if (cachedVoicesEngine === engine && cached != null) return cached
        if (Looper.myLooper() == Looper.getMainLooper()) {
            ttsWorker.execute { getVoicesCached(engine) }
            return emptySet()
        }
        return getVoicesCached(engine)
    }

    private fun currentProsodySig(context: Context): String =
        listOf(
            boundEnginePkg,
            SenviaLocaleManager.activeLanguageSpec(context).code,
            SenviaPreferences.ttsVoiceGender(context),
            SenviaPreferences.ttsExplicitVoiceName(context),
            SenviaPreferences.ttsGooglePitch(context).toString(),
            SenviaPreferences.ttsCadenceSpeed(context).toString(),
        ).joinToString("|")

    fun listInstalledVoicesForActiveLanguage(context: Context): List<VoiceChoice> {
        init(context)
        val engine = tts ?: return emptyList()
        val activeSpec = SenviaLocaleManager.activeLanguageSpec(context)
        val rawVoices = peekOrLoadVoicesSafe(engine)
        return rawVoices
            .filter { v -> matchesLanguageSpec(v.locale, activeSpec) }
            .map { v ->
                VoiceChoice(
                    name = v.name,
                    genderTag = classifyVoiceGender(v),
                    localeTag = v.locale?.toLanguageTag() ?: activeSpec.bcp47Tag,
                    offline = !v.isNetworkConnectionRequired,
                )
            }
            .sortedWith(compareBy<VoiceChoice>({ !it.offline }, { it.genderTag }, { it.name }))
    }

    fun listAllInstalledVoices(context: Context): List<VoiceChoice> {
        init(context)
        val engine = tts ?: return emptyList()
        val rawVoices = peekOrLoadVoicesSafe(engine)
        return rawVoices
            .map { v ->
                VoiceChoice(
                    name = v.name,
                    genderTag = classifyVoiceGender(v),
                    localeTag = v.locale?.toLanguageTag() ?: "und",
                    offline = !v.isNetworkConnectionRequired,
                )
            }
            .sortedWith(compareBy<VoiceChoice>({ !it.offline }, { it.localeTag }, { it.genderTag }, { it.name }))
    }

    fun listInstalledEnglishVoices(context: Context): List<VoiceChoice> {
        init(context)
        val engine = tts ?: return emptyList()
        val rawVoices = peekOrLoadVoicesSafe(engine)
        return rawVoices
            .filter { v -> v.locale?.language?.startsWith("en", ignoreCase = true) == true }
            .map { v ->
                VoiceChoice(
                    name = v.name,
                    genderTag = classifyVoiceGender(v),
                    localeTag = v.locale?.toLanguageTag() ?: "en-US",
                    offline = !v.isNetworkConnectionRequired,
                )
            }
            .sortedWith(compareBy<VoiceChoice>({ !it.offline }, { it.genderTag }, { it.name }))
    }

    private fun classifyVoiceGender(v: Voice): String {
        val low = (v.name + " " + v.features.joinToString(" ")).lowercase(Locale.US)
        // Multi-language Google TTS (`com.google.android.tts`) Male & Female pack markers across 13 locales
        val maleMarkers = listOf(
            "#male", "gender=male", "_male", "-male",
            "-iom", "-iog", "-iol", "-tpd", "-rjs", "-gbd",
            "-eed", "-eef", "-frd", "-frb", "-ded", "-deb", "-ptd", "-itd",
            "-jad", "-jac", "-kod", "-koc", "-ccd", "-ccc", "-ard", "-arb", "-hid", "-rud",
            "-nld", "-nlb", "-pld", "-plb", "-eld", "-svd", "-ukd", "-csd", "-rod", "-hud", "-nbd", "-fid",
        )
        val femaleMarkers = listOf(
            "#female", "gender=female", "_female", "-female",
            "-sfg", "-iob", "-tpf", "-tpc", "-tpg", "-gba", "-gbc",
            "-eea", "-eec", "-fra", "-frc", "-dea", "-pta", "-ita",
            "-jaa", "-jab", "-koa", "-kob", "-cca", "-ccb", "-ara", "-hia", "-rua",
            "-nla", "-nlc", "-pla", "-plc", "-ela", "-sva", "-uka", "-csa", "-roa", "-hua", "-nba", "-fia",
        )
        return when {
            maleMarkers.any { it in low } -> SenviaPreferences.TTS_GENDER_MALE
            femaleMarkers.any { it in low } -> SenviaPreferences.TTS_GENDER_FEMALE
            else -> "NEUTRAL"
        }
    }

    private fun applySelectedVoiceAndProsody(context: Context, engine: TextToSpeech, force: Boolean = false) {
        val sig = currentProsodySig(context)
        if (!force && sig == lastProsodySig && cachedVoicesEngine === engine) return
        val activeSpec = SenviaLocaleManager.activeLanguageSpec(context)
        val preferredCountry = activeSpec.toLocale().country.uppercase(Locale.US)
        bindTargetLocale(context, engine)

        val genderWanted = SenviaPreferences.ttsVoiceGender(context)
        val explicitName = SenviaPreferences.ttsExplicitVoiceName(context)
        val allVoices = getVoicesCached(engine)
        val matchingLangVoices = allVoices
            .filter { matchesLanguageSpec(it.locale, activeSpec) }
            .sortedWith(
                compareBy<Voice>(
                    { it.isNetworkConnectionRequired },
                    { !(it.locale?.country.equals(preferredCountry, ignoreCase = true)) },
                    { it.name },
                )
            )

        val chosenVoice: Voice? = when {
            explicitName.isNotBlank() -> allVoices.firstOrNull { it.name == explicitName }
            matchingLangVoices.isNotEmpty() -> {
                val exactGender = matchingLangVoices.firstOrNull { classifyVoiceGender(it) == genderWanted }
                if (exactGender != null) {
                    exactGender
                } else if (matchingLangVoices.size >= 2) {
                    if (genderWanted == SenviaPreferences.TTS_GENDER_MALE) matchingLangVoices.last() else matchingLangVoices.first()
                } else {
                    matchingLangVoices.firstOrNull()
                }
            }
            else -> null
        }

        var matchedGenderPack = false
        if (chosenVoice != null) {
            runCatching { engine.voice = chosenVoice }
            matchedGenderPack = classifyVoiceGender(chosenVoice) == genderWanted
        }

        val userPitch = SenviaPreferences.ttsGooglePitch(context)
        val effectivePitch = if (!matchedGenderPack && explicitName.isBlank()) {
            // Ensure unmistakable Male vs Female timbre even if only a single neutral voice pack is installed offline
            if (genderWanted == SenviaPreferences.TTS_GENDER_FEMALE) {
                userPitch.coerceAtLeast(1.14f)
            } else {
                userPitch.coerceAtMost(0.84f)
            }
        } else {
            userPitch
        }

        engine.setPitch(effectivePitch)
        val effRate = (SenviaPreferences.ttsCadenceSpeed(context) * PotosHumanCoordinationHub.effectiveTtsRateMultiplier(context))
            .coerceIn(0.65f, 1.80f)
        engine.setSpeechRate(effRate)
        val engTag = if (boundEnginePkg == GOOGLE_TTS_PACKAGE) "Google TTS" else "System TTS"
        val voiceLabel = chosenVoice?.name?.substringAfterLast('-')?.take(14) ?: activeSpec.bcp47Tag
        activeVoiceSummary = "$engTag • ${activeSpec.bcp47Tag} • $genderWanted ($voiceLabel • ${"%.2f".format(Locale.US, effectivePitch)}x pitch)"
        lastProsodySig = sig
    }

    fun stop() {
        speakingNow.set(false)
        EngineEarBridge.stopFormantSpeech()
        runCatching { tts?.stop() }
        mainHandler.post { EngineEarBridge.pushModulatorBars(0, 0, 0) }
    }

    fun speak(
        context: Context,
        text: String,
        urgentFlush: Boolean = false,
        forceSpeakEvenIfSystemMuted: Boolean = false,
    ) {
        val appCtx = context.applicationContext
        if (!forceSpeakEvenIfSystemMuted && !SenviaPreferences.systemTtsEnabled(appCtx)) return
        val clean = text.trim()
        if (clean.isEmpty()) return

        init(appCtx)
        if (!ready.get() || tts == null) {
            pending.offer(clean to urgentFlush)
            return
        }
        ttsWorker.execute {
            val engine = tts ?: return@execute
            runCatching {
                applySelectedVoiceAndProsody(appCtx, engine)
                val activeSpec = SenviaLocaleManager.activeLanguageSpec(appCtx)
                val phoneticText = com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes
                    .applyContextualBrandPhonemesForTts(clean, activeSpec.code)
                val voiceLang = normalizeLanguageCode(engine.voice?.locale?.language.orEmpty())
                val spoken = when {
                    activeSpec.code == "yi" && voiceLang == "he" -> transliterateYiddishForHebrewBridge(phoneticText)
                    activeSpec.code == "am" && voiceLang != "am" -> transliterateEthiopicAmharicForFallback(phoneticText)
                    activeSpec.code == "el" && voiceLang != "el" -> transliterateGreekForFallback(phoneticText)
                    activeSpec.code == "uk" && voiceLang !in setOf("uk", "ru") -> transliterateUkrainianCyrillicForFallback(phoneticText)
                    else -> phoneticText
                }
                val mode = if (urgentFlush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f) }
                engine.speak(spoken, mode, params, "senvia_gtts_${seq.getAndIncrement()}")
            }
        }
    }

    fun exportGoogleTtsWav(context: Context, text: String, onDone: (File?) -> Unit) {
        val appCtx = context.applicationContext
        init(appCtx)
        val engine = tts
        if (!ready.get() || engine == null) {
            onDone(null)
            return
        }
        applySelectedVoiceAndProsody(appCtx, engine)
        val activeSpec = SenviaLocaleManager.activeLanguageSpec(appCtx)
        val rawWavText = text.ifBlank { activeSpec.ttsReadyGreeting }
        val phoneticWavText = com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes
            .applyContextualBrandPhonemesForTts(rawWavText, activeSpec.code)
        val outDir = File(Environment.getExternalStorageDirectory(), "Senvia/Media/Audio").apply { mkdirs() }
        val genderSlug = SenviaPreferences.ttsVoiceGender(appCtx).lowercase(Locale.US)
        val langSlug = activeSpec.code.lowercase(Locale.US).replace('-', '_')
        val outFile = File(outDir, "senvia_gtts_${langSlug}_${genderSlug}_${System.currentTimeMillis() / 1000L}.wav")
        val uttId = "senvia_wav_${seq.getAndIncrement()}"
        val res = runCatching {
            engine.synthesizeToFile(phoneticWavText, Bundle(), outFile, uttId)
        }.getOrDefault(TextToSpeech.ERROR)
        if (res == TextToSpeech.SUCCESS) {
            mainHandler.postDelayed({ onDone(outFile.takeIf { it.isFile }) }, 900L)
        } else {
            onDone(null)
        }
    }

    private fun drainPending(context: Context) {
        while (true) {
            val item = pending.poll() ?: break
            speak(context, item.first, item.second)
        }
    }
}
