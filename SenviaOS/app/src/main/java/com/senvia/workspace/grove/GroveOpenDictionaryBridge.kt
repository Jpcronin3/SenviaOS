package com.senvia.workspace.grove

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class OpenDictLookupHit(
    val headword: String,
    val langCode: String,
    val posTag: String,
    val phonetic: String?,
    val shortGloss: String,
    val fullDefinition: String,
    val licenseSource: String,
    val cachedLemmaId: Long?,
)

data class CoreSeedLemmaSpec(
    val langCode: String,
    val lemma: String,
    val posTag: String,
    val rootForm: String?,
    val shortGloss: String,
    val fullEntry: String,
    val sourceDict: String,
    val extraSurfaceForms: List<Pair<String, String>>,
)

/**
 * Multi-Script Classical & Scientific Phonetic Spelling Engine (`GrovePhoneticSpellingEngine`):
 * Produces paired International Phonetic Alphabet (`/…/`) and intuitive English phonetic respelling (`[…]`)
 * across Ancient Greek (`grc`), Biblical Hebrew (`heb`), Babylonian Aramaic (`arc`), Classical Latin (`lat`),
 * Classical Chinese (`zho`), Scientific German (`deu`), and English (`eng`), while honoring any explicit
 * Wiktionary / FreeDict IPA cached in `rootForm` or `fullEntry`.
 */
object GrovePhoneticSpellingEngine {

    private val CURATED_PHONETICS: Map<String, String> = mapOf(
        // Ancient Greek (Euclid, Aristotle, Archimedes, Plato, Hippocrates, Septuagint/NT)
        "σημειον" to "/seː.mêi.on/  •  [say-MAY-on]",
        "ειμι" to "/eː.mí/  •  [ay-MEE]",
        "ος" to "/hós/  •  [HOS]",
        "μερος" to "/mé.ros/  •  [MEH-ros]",
        "ουδεις" to "/uː.děːs/  •  [oo-DAYS]",
        "γραμμη" to "/ɡram.mɛ̌ː/  •  [gram-MAY]",
        "δε" to "/dé/  •  [DEH]",
        "και" to "/kǎi/  •  [KYE]",
        "ο" to "/ho/  •  [HOH]",
        "εν" to "/en/  •  [EN]",
        "απο" to "/a.pó/  •  [ah-POH]",
        "μηκος" to "/mɛ̂ː.kos/  •  [MAY-kos]",
        "απλατης" to "/a.pla.tɛ̌ːs/  •  [ah-plah-TAYS]",
        "περας" to "/pé.ras/  •  [PEH-rahs]",
        "ευθυς" to "/eu.thýs/  •  [eh-oo-THOOS]",
        "ισος" to "/í.sos/  •  [EE-sos]",
        "επιφανεια" to "/e.pi.phá.neː.a/  •  [eh-pee-FAH-nay-ah]",
        "πλατος" to "/plá.tos/  •  [PLAH-tos]",
        "γωνια" to "/ɡɔː.ní.a/  •  [goh-NEE-ah]",
        "ορθος" to "/or.thós/  •  [or-THOS]",
        "κυκλος" to "/ký.klos/  •  [KOO-klos]",
        "κεντρον" to "/kén.tron/  •  [KEN-tron]",
        "πλευρα" to "/pleu.rǎː/  •  [pleh-oo-RAH]",
        "τριγωνον" to "/trí.ɡɔː.non/  •  [TREE-goh-non]",
        "τετραγωνον" to "/te.trá.ɡɔː.non/  •  [teh-TRAH-goh-non]",
        "υποτεινουσα" to "/hy.po.tei.nûː.sa/  •  [hoo-po-tay-NOO-sah]",
        "υποτεινουσης" to "/hy.po.tei.nǔː.sɛːs/  •  [hoo-po-tay-NOO-says]",
        "περιεχω" to "/pe.ri.é.kʰɔː/  •  [peh-ree-EKH-oh]",
        "ολος" to "/hó.los/  •  [HOH-los]",
        "μεγας" to "/mé.ɡas/  •  [MEH-gahs]",
        "λογος" to "/ló.ɡos/  •  [LOH-gos]",
        "αρχη" to "/ar.kʰɛ̌ː/  •  [ar-KHAY]",
        "φως" to "/pʰɔ̂ːs/  •  [FOHS]",
        "σοφια" to "/so.pʰí.a/  •  [so-FEE-ah]",
        "ψυχη" to "/psyː.kʰɛ̌ː/  •  [psoo-KHAY]",
        "κοσμος" to "/kóz.mos/  •  [KOZ-mos]",
        "αληθεια" to "/a.lɛ̌ː.tʰeː.a/  •  [ah-LAY-thay-ah]",
        // Classical Latin (Newton Principia, Virgil Aeneid)
        "cano" to "/ˈka.noː/  •  [KAH-noh]",
        "arma" to "/ˈar.ma/  •  [AR-mah]",
        "vir" to "/wir/  •  [WEER]",
        "virumque" to "/wi.ˈrum.kʷe/  •  [wi-ROOM-kweh]",
        "primus" to "/ˈpriː.mus/  •  [PREE-moos]",
        "ora" to "/ˈoː.ra/  •  [OH-rah]",
        "litus" to "/ˈliː.tus/  •  [LEE-toos]",
        "litora" to "/ˈliː.to.ra/  •  [LEE-toh-rah]",
        "fatum" to "/ˈfaː.tum/  •  [FAH-toom]",
        "profugus" to "/ˈpro.fu.ɡus/  •  [PROH-foo-goos]",
        "venio" to "/ˈwe.ni.oː/  •  [WEH-nee-oh]",
        "corpus" to "/ˈkor.pus/  •  [KOR-poos]",
        "motus" to "/ˈmoː.tus/  •  [MOH-toos]",
        "vis" to "/wiːs/  •  [WEES]",
        "lex" to "/leːks/  •  [LAYKS]",
        "quantitas" to "/ˈkʷan.ti.taːs/  •  [KWAN-tee-tahs]",
        "materia" to "/maː.ˈte.ri.a/  •  [mah-TEH-ree-ah]",
        "gravitas" to "/ˈɡra.wi.taːs/  •  [GRAH-wee-tahs]",
        "principium" to "/priːn.ˈki.pi.um/  •  [preen-KIP-ee-oom]",
        "principia" to "/priːn.ˈki.pi.a/  •  [preen-KIP-ee-ah]",
        // Biblical Hebrew & Babylonian Aramaic (BDB & Jastrow)
        "בראשית" to "/bə.reː.ˈʃiːθ/  •  [beh-ray-SHEET]",
        "ברא" to "/baː.ˈraː/  •  [bah-RAH]",
        "אלהים" to "/ʔɛ.loː.ˈhiːm/  •  [eh-loh-HEEM]",
        "אור" to "/ʔoːr/  •  [OHR]",
        "אשרי" to "/ʔaʃ.ˈreː/  •  [ash-RAY]",
        "תורה" to "/toː.ˈraː/  •  [toh-RAH]",
        "בתורתו" to "/bə.θoː.raː.ˈθoː/  •  [beh-thoh-rah-THOH]",
        "לא" to "/loː/  •  [LOH]",
        "את" to "/ʔeːθ/  •  [AYTH]",
        "כל" to "/koːl/  •  [KOHL]",
        "יום" to "/joːm/  •  [YOHM]",
        "לילה" to "/ˈlaj.laː/  •  [LYE-lah]",
        "איש" to "/ʔiːʃ/  •  [EESH]",
        "דרך" to "/ˈdɛ.rɛx/  •  [DEH-rekh]",
        "חכמה" to "/ħox.ˈmaː/  •  [khokh-MAH]",
        "לב" to "/leːv/  •  [LAYV]",
        "נפש" to "/ˈnɛ.fɛʃ/  •  [NEH-fesh]",
        "שלום" to "/ʃaː.ˈloːm/  •  [shah-LOHM]",
        "רוח" to "/ˈruː.aħ/  •  [ROO-akh]",
        "מאימתי" to "/meː.ʔeː.maː.ˈθaj/  •  [may-ay-mah-THYE]",
        "בתרומתן" to "/biθ.ruː.maː.ˈθaːn/  •  [bith-roo-mah-THAHN]",
        "קרא" to "/qaː.ˈraː/  •  [kah-RAH]",
        "שעה" to "/ʃaː.ˈʕaː/  •  [shah-AH]",
        "כהן" to "/koː.ˈheːn/  •  [koh-HAYN]",
        "אכל" to "/ʔaː.ˈxal/  •  [ah-KHAL]",
        // Scientific German
        "ereignis" to "/ɛɐ̯.ˈʔaɪɡ.nɪs/  •  [ehr-EYEG-nis]",
        "bezugskorper" to "/bə.ˈtsuːks.ˌkœʁ.pɐ/  •  [beh-TSOOKS-kur-per]",
        "gleichzeitig" to "/ˈɡlaɪç.ˌtsaɪ.tɪç/  •  [GLYKHY-tsye-tikh]",
        "gleichzeitigkeit" to "/ˈɡlaɪç.tsaɪ.tɪç.kaɪt/  •  [GLYKHY-tsye-tikh-kyte]",
        "bewegen" to "/bə.ˈveː.ɡn̩/  •  [beh-VAY-gen]",
        "relativitat" to "/ʁe.la.ti.vi.ˈtɛːt/  •  [reh-lah-tee-vee-TAYT]",
        // Classical Chinese (Pinyin + IPA + Intuitive Respelling)
        "道" to "/tɑʊ˥˩/  •  Pinyin: dào  [DOW]",
        "德" to "/tɤ˧˥/  •  Pinyin: dé  [DUH]",
        "仁" to "/ʐən˧˥/  •  Pinyin: rén  [ZHUHN]",
        "義" to "/i˥˩/  •  Pinyin: yì  [YEE]",
        "义" to "/i˥˩/  •  Pinyin: yì  [YEE]",
        "禮" to "/li˨˩˦/  •  Pinyin: lǐ  [LEE]",
        "礼" to "/li˨˩˦/  •  Pinyin: lǐ  [LEE]",
        "智" to "/ʈʂʅ˥˩/  •  Pinyin: zhì  [JIH]",
        "心" to "/ɕin˥˥/  •  Pinyin: xīn  [SHEEN]",
        "天" to "/tʰjɛn˥˥/  •  Pinyin: tiān  [TYEN]",
        "明月" to "/miŋ˧˥ ɥɛ˥˩/  •  Pinyin: míng yuè  [MING YWEH]",
        "兵" to "/piŋ˥˥/  •  Pinyin: bīng  [BING]",
        "陰陽" to "/in˥˥ jɑŋ˧˥/  •  Pinyin: yīn yáng  [YEEN YAHNG]",
    )

    private val REGEX_IPA_SLASH = Regex("/[^/\\n]{2,48}/")

    fun formatPhoneticSpelling(
        langCode: String,
        lemma: String,
        lemmaBare: String,
        rootForm: String? = null,
        fullEntry: String? = null,
    ): String {
        // 1. Honor explicit Wiktionary / FreeDict IPA if already present in rootForm or fullEntry
        if (!rootForm.isNullOrBlank() && (rootForm.startsWith("/") || rootForm.startsWith("["))) {
            return "$rootForm  •  [${approximateEnglishRespellingFromIpa(rootForm, lemmaBare)}]"
        }
        if (!fullEntry.isNullOrBlank()) {
            val m = REGEX_IPA_SLASH.find(fullEntry)
            if (m != null) {
                val ipa = m.value
                return "$ipa  •  [${approximateEnglishRespellingFromIpa(ipa, lemmaBare)}]"
            }
        }
        // 2. Check high-precision curated classical & scientific table
        val key = lemmaBare.trim().lowercase(Locale.ROOT)
        CURATED_PHONETICS[key]?.let { return it }
        CURATED_PHONETICS[lemma.trim()]?.let { return it }

        // 3. Deterministic script-specific grapheme-to-phoneme phonetic transcription
        return when (langCode.lowercase(Locale.US)) {
            "grc", "ell" -> transcribeGreekPhonetics(lemma, key)
            "heb", "arc" -> transcribeHebrewAramaicPhonetics(lemma)
            "lat" -> transcribeLatinPhonetics(lemma, key)
            "deu" -> transcribeGermanPhonetics(lemma)
            "zho" -> transcribeChinesePhonetics(lemma, rootForm, fullEntry)
            else -> transcribeEnglishOrRomancePhonetics(lemma)
        }
    }

    private fun transcribeGreekPhonetics(vocalized: String, bare: String): String {
        val nfd = java.text.Normalizer.normalize(vocalized.trim(), java.text.Normalizer.Form.NFD)
        val hasRough = nfd.contains('\u0314')
        val ipa = StringBuilder(if (hasRough) "h" else "")
        val resp = StringBuilder(if (hasRough) "h" else "")
        val s = bare.ifEmpty { vocalized.lowercase(Locale.ROOT) }
        var i = 0
        while (i < s.length) {
            val pair = if (i + 1 < s.length) s.substring(i, i + 2) else ""
            when (pair) {
                "αι" -> { ipa.append("ai"); resp.append("eye"); i += 2; continue }
                "ει" -> { ipa.append("eː"); resp.append("ay"); i += 2; continue }
                "οι" -> { ipa.append("oi"); resp.append("oy"); i += 2; continue }
                "ου" -> { ipa.append("uː"); resp.append("oo"); i += 2; continue }
                "αυ" -> { ipa.append("au"); resp.append("ow"); i += 2; continue }
                "ευ", "ηυ" -> { ipa.append("eu"); resp.append("eh-oo"); i += 2; continue }
                "γγ" -> { ipa.append("ŋɡ"); resp.append("ng"); i += 2; continue }
                "γκ" -> { ipa.append("ŋk"); resp.append("nk"); i += 2; continue }
                "γχ" -> { ipa.append("ŋkʰ"); resp.append("nkh"); i += 2; continue }
            }
            when (s[i]) {
                'α' -> { ipa.append("a"); resp.append("ah") }
                'β' -> { ipa.append("b"); resp.append("b") }
                'γ' -> { ipa.append("ɡ"); resp.append("g") }
                'δ' -> { ipa.append("d"); resp.append("d") }
                'ε' -> { ipa.append("e"); resp.append("eh") }
                'ζ' -> { ipa.append("zd"); resp.append("z") }
                'η' -> { ipa.append("ɛː"); resp.append("ay") }
                'θ' -> { ipa.append("tʰ"); resp.append("th") }
                'ι' -> { ipa.append("i"); resp.append("ee") }
                'κ' -> { ipa.append("k"); resp.append("k") }
                'λ' -> { ipa.append("l"); resp.append("l") }
                'μ' -> { ipa.append("m"); resp.append("m") }
                'ν' -> { ipa.append("n"); resp.append("n") }
                'ξ' -> { ipa.append("ks"); resp.append("ks") }
                'ο' -> { ipa.append("o"); resp.append("o") }
                'π' -> { ipa.append("p"); resp.append("p") }
                'ρ' -> { ipa.append("r"); resp.append("r") }
                'σ', 'ς' -> { ipa.append("s"); resp.append("s") }
                'τ' -> { ipa.append("t"); resp.append("t") }
                'υ' -> { ipa.append("y"); resp.append("oo") }
                'φ' -> { ipa.append("pʰ"); resp.append("f") }
                'χ' -> { ipa.append("kʰ"); resp.append("kh") }
                'ψ' -> { ipa.append("ps"); resp.append("ps") }
                'ω' -> { ipa.append("ɔː"); resp.append("oh") }
                else -> if (s[i].isLetter()) { ipa.append(s[i]); resp.append(s[i]) }
            }
            i++
        }
        return "/${ipa}/  •  [${syllabifyRespelling(resp.toString())}]"
    }

    private fun transcribeHebrewAramaicPhonetics(vocalized: String): String {
        val ipa = StringBuilder()
        val resp = StringBuilder()
        var i = 0
        while (i < vocalized.length) {
            val ch = vocalized[i]
            val nextMark = if (i + 1 < vocalized.length) vocalized[i + 1] else '\u0000'
            when (ch) {
                'א' -> ipa.append("ʔ")
                'ב' -> if (nextMark == '\u05BC') { ipa.append("b"); resp.append("b") } else { ipa.append("v"); resp.append("v") }
                'ג' -> { ipa.append("ɡ"); resp.append("g") }
                'ד' -> { ipa.append("d"); resp.append("d") }
                'ה' -> { ipa.append("h"); resp.append("h") }
                'ו' -> if (nextMark == '\u05BC') { ipa.append("uː"); resp.append("oo") }
                else if (nextMark == '\u05B9') { ipa.append("oː"); resp.append("oh") }
                else { ipa.append("v"); resp.append("v") }
                'ז' -> { ipa.append("z"); resp.append("z") }
                'ח' -> { ipa.append("ħ"); resp.append("kh") }
                'ט' -> { ipa.append("t"); resp.append("t") }
                'י' -> { ipa.append("j"); resp.append("y") }
                'כ', 'ך' -> if (nextMark == '\u05BC') { ipa.append("k"); resp.append("k") } else { ipa.append("x"); resp.append("kh") }
                'ל' -> { ipa.append("l"); resp.append("l") }
                'מ', 'ם' -> { ipa.append("m"); resp.append("m") }
                'נ', 'ן' -> { ipa.append("n"); resp.append("n") }
                'ס' -> { ipa.append("s"); resp.append("s") }
                'ע' -> ipa.append("ʕ")
                'פ', 'ף' -> if (nextMark == '\u05BC') { ipa.append("p"); resp.append("p") } else { ipa.append("f"); resp.append("f") }
                'צ', 'ץ' -> { ipa.append("ts"); resp.append("ts") }
                'ק' -> { ipa.append("q"); resp.append("k") }
                'ר' -> { ipa.append("r"); resp.append("r") }
                'ש' -> if (nextMark == '\u05C2') { ipa.append("s"); resp.append("s") } else { ipa.append("ʃ"); resp.append("sh") }
                'ת' -> { ipa.append("t"); resp.append("t") }
                '\u05B7', '\u05B2' -> { ipa.append("a"); resp.append("ah") }
                '\u05B8', '\u05C7' -> { ipa.append("aː"); resp.append("ah") }
                '\u05B5' -> { ipa.append("eː"); resp.append("ay") }
                '\u05B6', '\u05B1' -> { ipa.append("ɛ"); resp.append("eh") }
                '\u05B4' -> { ipa.append("i"); resp.append("ee") }
                '\u05B9' -> if (i == 0 || vocalized[i - 1] != 'ו') { ipa.append("oː"); resp.append("oh") }
                '\u05BB' -> { ipa.append("u"); resp.append("oo") }
                '\u05B0' -> { ipa.append("ə"); resp.append("eh") }
            }
            i++
        }
        // Unpointed fallback: insert natural 'ah/eh' vowel bridge so consonant-only strings remain readable
        if (resp.isNotEmpty() && resp.none { it in "aeiouAEIOU" }) {
            val bridged = resp.toString().chunked(2).joinToString("-ah-")
            return "/${ipa.ifEmpty { bridged }}/  •  [${bridged.uppercase(Locale.US)}]"
        }
        return "/${ipa}/  •  [${syllabifyRespelling(resp.toString(), stressFinal = true)}]"
    }

    private fun transcribeLatinPhonetics(lemma: String, bare: String): String {
        val s = bare.ifEmpty { lemma.lowercase(Locale.US) }
        val ipa = StringBuilder()
        val resp = StringBuilder()
        var i = 0
        while (i < s.length) {
            val pair = if (i + 1 < s.length) s.substring(i, i + 2) else ""
            when (pair) {
                "ae" -> { ipa.append("ae̯"); resp.append("eye"); i += 2; continue }
                "oe" -> { ipa.append("oe̯"); resp.append("oy"); i += 2; continue }
                "au" -> { ipa.append("au̯"); resp.append("ow"); i += 2; continue }
                "qu" -> { ipa.append("kʷ"); resp.append("kw"); i += 2; continue }
                "ph" -> { ipa.append("pʰ"); resp.append("f"); i += 2; continue }
                "th" -> { ipa.append("tʰ"); resp.append("th"); i += 2; continue }
                "ch" -> { ipa.append("kʰ"); resp.append("kh"); i += 2; continue }
            }
            when (s[i]) {
                'a' -> { ipa.append("a"); resp.append("ah") }
                'c' -> { ipa.append("k"); resp.append("k") }
                'e' -> { ipa.append("e"); resp.append("eh") }
                'g' -> { ipa.append("ɡ"); resp.append("g") }
                'i' -> { ipa.append("i"); resp.append("ee") }
                'j' -> { ipa.append("j"); resp.append("y") }
                'o' -> { ipa.append("o"); resp.append("oh") }
                'u' -> { ipa.append("u"); resp.append("oo") }
                'v' -> { ipa.append("w"); resp.append("w") }
                'x' -> { ipa.append("ks"); resp.append("ks") }
                'y' -> { ipa.append("y"); resp.append("oo") }
                else -> if (s[i].isLetter()) { ipa.append(s[i]); resp.append(s[i]) }
            }
            i++
        }
        return "/ˈ${ipa}/  •  [${syllabifyRespelling(resp.toString())}]"
    }

    private fun transcribeGermanPhonetics(lemma: String): String {
        val s = lemma.trim().lowercase(Locale.GERMAN)
        val ipa = StringBuilder()
        val resp = StringBuilder()
        var i = 0
        while (i < s.length) {
            val tri = if (i + 2 < s.length) s.substring(i, i + 3) else ""
            if (tri == "sch") { ipa.append("ʃ"); resp.append("sh"); i += 3; continue }
            val pair = if (i + 1 < s.length) s.substring(i, i + 2) else ""
            when (pair) {
                "ch" -> { ipa.append("ç"); resp.append("kh"); i += 2; continue }
                "ei", "ai" -> { ipa.append("aɪ"); resp.append("eye"); i += 2; continue }
                "ie" -> { ipa.append("iː"); resp.append("ee"); i += 2; continue }
                "eu", "äu" -> { ipa.append("ɔʏ"); resp.append("oy"); i += 2; continue }
                "au" -> { ipa.append("aʊ"); resp.append("ow"); i += 2; continue }
                "sp" -> { ipa.append("ʃp"); resp.append("shp"); i += 2; continue }
                "st" -> { ipa.append("ʃt"); resp.append("sht"); i += 2; continue }
            }
            when (s[i]) {
                'ä' -> { ipa.append("ɛ"); resp.append("eh") }
                'ö' -> { ipa.append("ø"); resp.append("ur") }
                'ü' -> { ipa.append("y"); resp.append("ue") }
                'ß' -> { ipa.append("s"); resp.append("ss") }
                'j' -> { ipa.append("j"); resp.append("y") }
                'v' -> { ipa.append("f"); resp.append("f") }
                'w' -> { ipa.append("v"); resp.append("v") }
                'z' -> { ipa.append("ts"); resp.append("ts") }
                else -> if (s[i].isLetter()) { ipa.append(s[i]); resp.append(s[i]) }
            }
            i++
        }
        return "/ˈ${ipa}/  •  [${syllabifyRespelling(resp.toString())}]"
    }

    private fun transcribeChinesePhonetics(lemma: String, rootForm: String?, fullEntry: String?): String {
        val pinyinMatch = Regex("\\(([a-zA-Zāáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜ\\s]{1,28})\\)").find(fullEntry.orEmpty())
        val py = pinyinMatch?.groupValues?.getOrNull(1)
            ?: rootForm?.takeIf { it.any { c -> c in 'a'..'z' || c in 'A'..'Z' } }
        return if (!py.isNullOrBlank()) {
            "Pinyin: $py  •  [${py.uppercase(Locale.US)}]"
        } else {
            "CJK Headword: $lemma  •  [Tap 🔊 Pronounce]"
        }
    }

    private fun transcribeEnglishOrRomancePhonetics(lemma: String): String {
        val s = lemma.trim().lowercase(Locale.US)
        if (s.isEmpty()) return "/--/"
        val ipa = StringBuilder()
        val resp = StringBuilder()
        var i = 0
        while (i < s.length) {
            val tri = if (i + 2 < s.length) s.substring(i, i + 3) else ""
            if (tri == "igh") { ipa.append("aɪ"); resp.append("eye"); i += 3; continue }
            if (tri == "tion") { ipa.append("ʃən"); resp.append("shuhn"); i += 4; continue }
            val pair = if (i + 1 < s.length) s.substring(i, i + 2) else ""
            when (pair) {
                "sh" -> { ipa.append("ʃ"); resp.append("sh"); i += 2; continue }
                "ch" -> { ipa.append("tʃ"); resp.append("ch"); i += 2; continue }
                "th" -> { ipa.append("θ"); resp.append("th"); i += 2; continue }
                "ph" -> { ipa.append("f"); resp.append("f"); i += 2; continue }
                "ee", "ea" -> { ipa.append("iː"); resp.append("ee"); i += 2; continue }
                "oo" -> { ipa.append("uː"); resp.append("oo"); i += 2; continue }
                "ou", "ow" -> { ipa.append("aʊ"); resp.append("ow"); i += 2; continue }
                "ai", "ay" -> { ipa.append("eɪ"); resp.append("ay"); i += 2; continue }
                "oi", "oy" -> { ipa.append("ɔɪ"); resp.append("oy"); i += 2; continue }
                "qu" -> { ipa.append("kw"); resp.append("kw"); i += 2; continue }
            }
            when (s[i]) {
                'a' -> { ipa.append("æ"); resp.append("a") }
                'c' -> if (i + 1 < s.length && s[i + 1] in "eiy") { ipa.append("s"); resp.append("s") } else { ipa.append("k"); resp.append("k") }
                'e' -> if (i == s.lastIndex && s.length > 3) { /* silent trailing e */ } else { ipa.append("ɛ"); resp.append("eh") }
                'i' -> { ipa.append("ɪ"); resp.append("ih") }
                'o' -> { ipa.append("ɒ"); resp.append("oh") }
                'u' -> { ipa.append("ʌ"); resp.append("uh") }
                'x' -> { ipa.append("ks"); resp.append("ks") }
                'y' -> { ipa.append("i"); resp.append("ee") }
                else -> if (s[i].isLetter()) { ipa.append(s[i]); resp.append(s[i]) }
            }
            i++
        }
        return "/ˈ${ipa}/  •  [${syllabifyRespelling(resp.toString())}]"
    }

    private fun approximateEnglishRespellingFromIpa(ipaRaw: String, fallback: String): String {
        val clean = ipaRaw.trim('/', '[', ']', ' ')
            .replace("ˈ", "")
            .replace("ˌ", "-")
            .replace(".", "-")
            .replace("ʃ", "sh")
            .replace("ʒ", "zh")
            .replace("θ", "th")
            .replace("ð", "dh")
            .replace("ŋ", "ng")
            .replace("ɑː", "ah")
            .replace("iː", "ee")
            .replace("uː", "oo")
            .replace("ɔː", "aw")
            .replace("ɛ", "eh")
            .replace("ɪ", "ih")
            .replace("ə", "uh")
            .replace("æ", "a")
            .replace("ʌ", "uh")
            .replace("ɡ", "g")
            .replace("ː", "")
        return clean.ifBlank { fallback }
    }

    private fun syllabifyRespelling(raw: String, stressFinal: Boolean = false): String {
        val cleaned = raw.trim('-')
        if (cleaned.length <= 4) return cleaned.uppercase(Locale.US)
        val parts = ArrayList<String>()
        val cur = StringBuilder()
        var sawVowel = false
        for (idx in cleaned.indices) {
            val c = cleaned[idx]
            val isV = c.lowercaseChar() in "aeiouy"
            cur.append(c)
            if (isV) {
                sawVowel = true
            } else if (sawVowel && cur.length >= 2 && idx < cleaned.lastIndex - 1) {
                val nextIsV = cleaned[idx + 1].lowercaseChar() in "aeiouy"
                if (nextIsV) {
                    val tailCons = cur.last()
                    cur.setLength(cur.length - 1)
                    if (cur.isNotEmpty()) parts.add(cur.toString())
                    cur.clear()
                    cur.append(tailCons)
                    sawVowel = false
                }
            }
        }
        if (cur.isNotEmpty()) parts.add(cur.toString())
        if (parts.isEmpty()) return cleaned.uppercase(Locale.US)
        val stressIdx = if (stressFinal) parts.lastIndex else (parts.size - 2).coerceAtLeast(0)
        return parts.mapIndexed { i, p ->
            if (i == stressIdx) p.uppercase(Locale.US) else p.lowercase(Locale.US)
        }.joinToString("-")
    }
}

object GroveOpenDictionaryBridge {

    private const val META_EXPANDED_LEX_KEY = "expanded_core_lexicon_rev"
    private const val META_EXPANDED_LEX_VAL = "r3_expanded_open_lex_v164"

    private val ISO_TO_WIKTIONARY_SECTION: Map<String, List<String>> = mapOf(
        "grc" to listOf("grc", "el", "ancient greek", "greek"),
        "ell" to listOf("el", "grc", "greek", "ancient greek"),
        "lat" to listOf("la", "latin"),
        "heb" to listOf("he", "hbo", "hebrew", "biblical hebrew"),
        "arc" to listOf("arc", "he", "aramaic", "jewish babylonian aramaic"),
        "deu" to listOf("de", "german"),
        "zho" to listOf("zh", "chinese"),
        "fra" to listOf("fr", "french"),
        "spa" to listOf("es", "spanish"),
        "ara" to listOf("ar", "arabic"),
        "eng" to listOf("en", "english"),
    )

    private val CORE_SUPPLEMENTAL_LEMMAS: List<CoreSeedLemmaSpec> = listOf(
        // Euclid Book I Definitions, Postulates, Common Notions & Propositions (Ancient Greek — LSJ Public Domain)
        CoreSeedLemmaSpec("grc", "σημεῖον", "N", "σημα-", "point, sign, mathematical mark", "LSJ (Public Domain): σημεῖον, τό — mathematical point ('that which has no part', Euclid I Def. 1); sign, mark, token.", "LSJ (PD)", listOf("σημειον" to "N-NOM/ACC-SG", "σημεια" to "N-NOM/ACC-PL", "σημειου" to "N-GEN-SG", "σημειοις" to "N-DAT-PL")),
        CoreSeedLemmaSpec("grc", "εἰμί", "V", "ἐσ-", "to be, exist, equal", "LSJ (Public Domain): εἰμί — to be, exist, hold true; 3sg ἐστί(ν), 3pl εἰσί(ν), inf. εἶναι.", "LSJ (PD)", listOf("εστι" to "V-3SG-PRES", "εστιν" to "V-3SG-PRES-N", "εισιν" to "V-3PL-PRES", "ειναι" to "V-PRES-INF", "εστω" to "V-3SG-IMPV")),
        CoreSeedLemmaSpec("grc", "ὅς", "PRON", "ὁ-", "who, which, that which", "LSJ (Public Domain): ὅς, ἥ, ὅ — relative pronoun: who, which, that; gen. οὗ ('of which').", "LSJ (PD)", listOf("ου" to "PRON-REL-GEN-SG", "η" to "PRON-REL-NOM-FSG", "ο" to "PRON-REL-NOM-NSG", "ων" to "PRON-REL-GEN-PL", "οις" to "PRON-REL-DAT-PL")),
        CoreSeedLemmaSpec("grc", "μέρος", "N", "μερ-", "part, portion, share", "LSJ (Public Domain): μέρος, τό — part, component, division, geometric portion (Euclid I Def. 1 & CN 5).", "LSJ (PD)", listOf("μερος" to "N-NOM/ACC-SG", "μερη" to "N-NOM/ACC-PL", "μερους" to "N-GEN-SG")),
        CoreSeedLemmaSpec("grc", "οὐδείς", "ADJ", "οὐ-εἷς", "no one, nothing, none", "LSJ (Public Domain): οὐδείς / οὐθείς, οὐδεμία, οὐδέν / οὐθέν — none, no part, nothing.", "LSJ (PD)", listOf("ουθεν" to "ADJ-NOM/ACC-NSG", "ουδεν" to "ADJ-NOM/ACC-NSG", "ουδεις" to "ADJ-NOM-MSG")),
        CoreSeedLemmaSpec("grc", "γραμμή", "N", "γραφ-", "line, geometric curve or stroke", "LSJ (Public Domain): γραμμή, ἡ — line, breadthless length (Euclid I Def. 2); εὐθεῖα γραμμή = straight line.", "LSJ (PD)", listOf("γραμμη" to "N-NOM-SG", "γραμμης" to "N-GEN-SG", "γραμμην" to "N-ACC-SG", "γραμμαι" to "N-NOM-PL", "γραμμων" to "N-GEN-PL")),
        CoreSeedLemmaSpec("grc", "δέ", "CONJ", "δε", "and, but, now, moreover", "LSJ (Public Domain): δέ — postpositive connective particle marking continuation or mild contrast (elided δ').", "LSJ (PD)", listOf("δε" to "PART-CONN", "δ" to "PART-ELIDED")),
        CoreSeedLemmaSpec("grc", "καί", "CONJ", "και", "and, also, even, both", "LSJ (Public Domain): καί — coordinating conjunction: and, also, even.", "LSJ (PD)", listOf("και" to "CONJ-COORD")),
        CoreSeedLemmaSpec("grc", "ὁ", "ART", "ὁ/το-", "the (definite article)", "LSJ (Public Domain): ὁ, ἡ, τό — definite article across all genders, numbers, and cases.", "LSJ (PD)", listOf("ο" to "ART-NOM-MSG", "η" to "ART-NOM-FSG", "το" to "ART-NOM/ACC-NSG", "του" to "ART-GEN-MSG/NSG", "της" to "ART-GEN-FSG", "τω" to "ART-DAT-MSG/NSG", "τη" to "ART-DAT-FSG", "τον" to "ART-ACC-MSG", "την" to "ART-ACC-FSG", "οι" to "ART-NOM-MPL", "αι" to "ART-NOM-FPL", "τα" to "ART-NOM/ACC-NPL", "των" to "ART-GEN-PL", "τοις" to "ART-DAT-MPL/NPL", "ταις" to "ART-DAT-FPL", "τους" to "ART-ACC-MPL", "τας" to "ART-ACC-FPL")),
        CoreSeedLemmaSpec("grc", "ἐν", "PREP", "ἐν", "in, within, among (+ dat.)", "LSJ (Public Domain): ἐν — preposition with dative: in, within, on, among.", "LSJ (PD)", listOf("εν" to "PREP-DAT")),
        CoreSeedLemmaSpec("grc", "ἀπό", "PREP", "ἀπ-", "from, away from, constructed upon (+ gen.)", "LSJ (Public Domain): ἀπό — preposition with genitive: from, off, away from; τὸ ἀπὸ πλευρᾶς τετράγωνον = the square on a side.", "LSJ (PD)", listOf("απο" to "PREP-GEN", "απ" to "PREP-ELIDED", "αφ" to "PREP-ASP")),
        CoreSeedLemmaSpec("grc", "μῆκος", "N", "μηκ-", "length, magnitude", "LSJ (Public Domain): μῆκος, τό — length, linear dimension (Euclid I Def. 2).", "LSJ (PD)", listOf("μηκος" to "N-NOM/ACC-SG", "μηκει" to "N-DAT-SG")),
        CoreSeedLemmaSpec("grc", "ἀπλατής", "ADJ", "ἀ-πλατ-", "breadthless, without width", "LSJ (Public Domain): ἀπλατής, -ές — without breadth or width (Euclid I Def. 2: μῆκος ἀπλατές).", "LSJ (PD)", listOf("απλατες" to "ADJ-NOM/ACC-NSG")),
        CoreSeedLemmaSpec("grc", "πέρας", "N", "περ-", "extremity, boundary, limit, endpoint", "LSJ (Public Domain): πέρας, -ατος, τό — end, extremity, boundary of a line or surface (Euclid I Def. 3 & 6).", "LSJ (PD)", listOf("περας" to "N-NOM/ACC-SG", "περατα" to "N-NOM/ACC-PL")),
        CoreSeedLemmaSpec("grc", "εὐθύς", "ADJ", "εὐθ-", "straight, direct, right", "LSJ (Public Domain): εὐθύς, εὐθεῖα, εὐθύ — straight; εὐθεῖα (sc. γραμμή) = straight line.", "LSJ (PD)", listOf("ευθεια" to "ADJ-NOM-FSG", "ευθειας" to "ADJ-GEN-FSG", "ευθειαν" to "ADJ-ACC-FSG", "ευθειαι" to "ADJ-NOM-FPL")),
        CoreSeedLemmaSpec("grc", "ἴσος", "ADJ", "ἰσ-", "equal, equivalent, congruent", "LSJ (Public Domain): ἴσος, ἴση, ἴσον — equal in magnitude, area, or angle; ἐξ ἴσου = equally.", "LSJ (PD)", listOf("ισος" to "ADJ-NOM-MSG", "ισον" to "ADJ-NOM/ACC-NSG", "ιση" to "ADJ-NOM-FSG", "ισα" to "ADJ-NOM/ACC-NPL", "ισοις" to "ADJ-DAT-NPL", "ισου" to "ADJ-GEN-NSG")),
        CoreSeedLemmaSpec("grc", "ἐπιφάνεια", "N", "φαν-", "surface, plane face", "LSJ (Public Domain): ἐπιφάνεια, ἡ — geometric surface having length and breadth only (Euclid I Def. 5).", "LSJ (PD)", listOf("επιφανεια" to "N-NOM-SG", "επιφανειας" to "N-GEN-SG")),
        CoreSeedLemmaSpec("grc", "πλάτος", "N", "πλατ-", "breadth, width", "LSJ (Public Domain): πλάτος, τό — breadth, width (Euclid I Def. 5).", "LSJ (PD)", listOf("πλατος" to "N-NOM/ACC-SG")),
        CoreSeedLemmaSpec("grc", "γωνία", "N", "γων-", "angle, corner", "LSJ (Public Domain): γωνία, ἡ — geometric angle, inclination of two lines meeting one another.", "LSJ (PD)", listOf("γωνια" to "N-NOM-SG", "γωνιαν" to "N-ACC-SG", "γωνιας" to "N-GEN-SG", "γωνιαι" to "N-NOM-PL")),
        CoreSeedLemmaSpec("grc", "ὀρθός", "ADJ", "ὀρθ-", "upright, right (90° angle)", "LSJ (Public Domain): ὀρθός, -ή, -όν — upright, perpendicular; ὀρθὴ γωνία = right angle.", "LSJ (PD)", listOf("ορθη" to "ADJ-NOM-FSG", "ορθην" to "ADJ-ACC-FSG", "ορθαι" to "ADJ-NOM-FPL", "ορθων" to "ADJ-GEN-PL")),
        CoreSeedLemmaSpec("grc", "κύκλος", "N", "κυκλ-", "circle, ring, cycle", "LSJ (Public Domain): κύκλος, ὁ — plane figure bounded by one line equidistant from a center (Euclid I Def. 15).", "LSJ (PD)", listOf("κυκλος" to "N-NOM-SG", "κυκλου" to "N-GEN-SG", "κυκλον" to "N-ACC-SG")),
        CoreSeedLemmaSpec("grc", "κέντρον", "N", "κεντρ-", "center of a circle, pivot point", "LSJ (Public Domain): κέντρον, τό — stationary point / center of a circle or balance.", "LSJ (PD)", listOf("κεντρον" to "N-NOM/ACC-SG", "κεντρου" to "N-GEN-SG", "κεντρω" to "N-DAT-SG")),
        CoreSeedLemmaSpec("grc", "πλευρά", "N", "πλευρ-", "side of a triangle or polygon", "LSJ (Public Domain): πλευρά, ἡ — geometric side or rib bounding a rectilinear figure.", "LSJ (PD)", listOf("πλευρα" to "N-NOM-SG", "πλευρας" to "N-GEN-SG", "πλευραν" to "N-ACC-SG", "πλευρων" to "N-GEN-PL", "πλευραις" to "N-DAT-PL")),
        CoreSeedLemmaSpec("grc", "τρίγωνον", "N", "τρι-γων-", "triangle", "LSJ (Public Domain): τρίγωνον, τό — three-sided rectilinear figure, triangle.", "LSJ (PD)", listOf("τριγωνον" to "N-NOM/ACC-SG", "τριγωνου" to "N-GEN-SG", "τριγωνοις" to "N-DAT-PL", "τριγωνα" to "N-NOM/ACC-PL")),
        CoreSeedLemmaSpec("grc", "περιέχω", "V", "περι-εχ-", "to contain, enclose, bound an angle", "LSJ (Public Domain): περιέχω — to encompass, contain, enclose (e.g., sides containing the right angle).", "LSJ (PD)", listOf("περιεχουσων" to "V-PTCP-PRES-GEN-FPL", "περιεχεται" to "V-3SG-PRES-PASS")),
        CoreSeedLemmaSpec("grc", "ὅλος", "ADJ", "ὁλ-", "whole, entire, complete", "LSJ (Public Domain): ὅλος, -η, -ον — whole, entire (Euclid CN 5: τὸ ὅλον τοῦ μέρους μεῖζόν ἐστιν).", "LSJ (PD)", listOf("ολον" to "ADJ-NOM/ACC-NSG", "ολου" to "ADJ-GEN-NSG")),
        CoreSeedLemmaSpec("grc", "μέγας", "ADJ", "μεγ-", "great, large; comp. μείζων ('greater')", "LSJ (Public Domain): μέγας, μεγάλη, μέγα; comparative μείζων, μεῖζον — greater in magnitude.", "LSJ (PD)", listOf("μειζον" to "ADJ-COMP-NSG", "μειζων" to "ADJ-COMP-MSG/FSG")),

        // Classical Latin (Virgil Aeneid — Lewis & Short Public Domain)
        CoreSeedLemmaSpec("lat", "cano", "V", "can-", "to sing, chant, celebrate in verse", "Lewis & Short (Public Domain): cănō, cănĕre, cĕcĭnī, cantum — to sing, recite, proclaim in epic meter (Aeneid 1.1: Arma virumque canō).", "Lewis & Short (PD)", listOf("cano" to "V-1SG-PRES-IND")),
        CoreSeedLemmaSpec("lat", "primus", "ADJ", "pri-", "first, foremost, earliest", "Lewis & Short (Public Domain): prīmus, -a, -um — first in time or order.", "Lewis & Short (PD)", listOf("primus" to "ADJ-NOM-MSG", "prima" to "ADJ-NOM-FSG", "primum" to "ADJ-ACC-NSG")),
        CoreSeedLemmaSpec("lat", "ora", "N", "or-", "coast, shore, border, region", "Lewis & Short (Public Domain): ōra, -ae, f. — coast, sea-shore, boundary (ab ōrīs = from the shores).", "Lewis & Short (PD)", listOf("ora" to "N-NOM/ABL-SG", "oris" to "N-ABL/DAT-PL")),
        CoreSeedLemmaSpec("lat", "fatum", "N", "fa-", "fate, destiny, prophetic utterance", "Lewis & Short (Public Domain): fātum, -ī, n. — prophetic declaration, destiny, fate (fātō profugus = exiled by fate).", "Lewis & Short (PD)", listOf("fato" to "N-ABL/DAT-SG", "fata" to "N-NOM/ACC-PL")),
        CoreSeedLemmaSpec("lat", "profugus", "ADJ", "pro-fug-", "fugitive, exiled, banished", "Lewis & Short (Public Domain): prŏfŭgus, -a, -um — fleeing, exiled, wandering.", "Lewis & Short (PD)", listOf("profugus" to "ADJ-NOM-MSG")),
        CoreSeedLemmaSpec("lat", "venio", "V", "ven-", "to come, arrive, reach", "Lewis & Short (Public Domain): vĕnĭō, vĕnīre, vēnī, ventum — to come, arrive (vēnit = 3sg perf. 'came').", "Lewis & Short (PD)", listOf("venit" to "V-3SG-PERF/PRES")),

        // Biblical Hebrew (BDB Public Domain — Psalms & Proverbs high-frequency words)
        CoreSeedLemmaSpec("heb", "לֹא", "ADV", "לא", "not, no", "BDB (Public Domain): לֹא — negative particle: not, no, never.", "BDB (PD)", listOf("לא" to "NEG-PART")),
        CoreSeedLemmaSpec("heb", "אֵת", "PART", "את", "direct-object marker / with", "BDB (Public Domain): אֵת / אֶת־ — definite direct-object marker; homograph preposition 'with'.", "BDB (PD)", listOf("את" to "OBJ-MARKER")),
        CoreSeedLemmaSpec("heb", "כֹּל", "N", "כלל", "all, whole, every", "BDB (Public Domain): כֹּל / כָּל־ — the whole, all, every, totality.", "BDB (PD)", listOf("כל" to "N-CONSTR", "בכל" to "PREP+N")),
        CoreSeedLemmaSpec("heb", "יוֹם", "N", "יום", "day, daylight, time", "BDB (Public Domain): יוֹם — day, period of light; pl. יָמִים, יְמֵי.", "BDB (PD)", listOf("יום" to "N-SG", "יומם" to "ADV-BY-DAY", "ימים" to "N-MPL", "ימי" to "N-MPL-CONSTR")),
        CoreSeedLemmaSpec("heb", "לַיְלָה", "N", "ליל", "night", "BDB (Public Domain): לַיְלָה — night; וָלַיְלָה = and by night.", "BDB (PD)", listOf("לילה" to "N-SG", "ולילה" to "CONJ+N-SG")),
        CoreSeedLemmaSpec("heb", "אִישׁ", "N", "אישׁ", "man, person, each one", "BDB (Public Domain): אִישׁ — man, human being, individual (Psalm 1:1: אַשְׁרֵי הָאִישׁ).", "BDB (PD)", listOf("איש" to "N-MSG", "האיש" to "ART+N-MSG", "אנשים" to "N-MPL")),
        CoreSeedLemmaSpec("heb", "דֶּרֶךְ", "N", "דרך", "way, road, path, conduct", "BDB (Public Domain): דֶּרֶךְ — road, journey, moral path or manner of life.", "BDB (PD)", listOf("דרך" to "N-SG", "בדרך" to "PREP+N-SG", "דרכי" to "N-PL-CONSTR")),
        CoreSeedLemmaSpec("heb", "חָכְמָה", "N", "חכם", "wisdom, skill, discernment", "BDB (Public Domain): חָכְמָה — practical and spiritual wisdom, foundational insight (Proverbs 1:2, 8:1).", "BDB (PD)", listOf("חכמה" to "N-FSG", "בחכמה" to "PREP+N-FSG")),
        CoreSeedLemmaSpec("heb", "לֵב", "N", "לבב", "heart, mind, inner understanding", "BDB (Public Domain): לֵב / לֵבָב — heart, seat of thought, will, and conscience.", "BDB (PD)", listOf("לב" to "N-MSG", "לבב" to "N-MSG", "לבו" to "N-MSG+3MSG", "לבך" to "N-MSG+2MSG")),
        CoreSeedLemmaSpec("heb", "נֶפֶשׁ", "N", "נפשׁ", "soul, life, living being, breath", "BDB (Public Domain): נֶפֶשׁ — breath, soul, living self (Psalm 23:3: נַפְשִׁי יְשׁוֹבֵב).", "BDB (PD)", listOf("נפש" to "N-FSG", "נפשי" to "N-FSG+1CSG", "נפשו" to "N-FSG+3MSG")),

        // Babylonian Aramaic & Mishnaic Hebrew (Jastrow 1903 Public Domain — Talmud Berakhot)
        CoreSeedLemmaSpec("arc", "קָרָא", "V", "קרא", "to read, recite, proclaim, call", "Jastrow (1903 PD): קָרָא — to read Scripture, recite the Shema (קוֹרִין = m.pl. ptcp. 'they recite').", "Jastrow (1903 PD)", listOf("קורין" to "V-PTCP-MPL", "לקרות" to "V-INF")),
        CoreSeedLemmaSpec("arc", "שָׁעָה", "N", "שׁעה", "hour, time, moment", "Jastrow (1903 PD): שָׁעָה / שַׁעְתָּא — hour, designated time (מִשָּׁעָה = from the hour/time).", "Jastrow (1903 PD)", listOf("שעה" to "N-FSG", "משעה" to "PREP+N-FSG")),
        CoreSeedLemmaSpec("arc", "כֹּהֵן", "N", "כהן", "priest (Kohen)", "Jastrow (1903 PD): כֹּהֵן — priest; pl. כֹּהֲנִים ('the priests', Berakhot 2a).", "Jastrow (1903 PD)", listOf("כהן" to "N-MSG", "כהנים" to "N-MPL", "הכהנים" to "ART+N-MPL", "שהכהנים" to "REL+ART+N-MPL")),
        CoreSeedLemmaSpec("arc", "אָכַל", "V", "אכל", "to eat, consume, partake", "Jastrow (1903 PD): אָכַל — to eat; inf. לֶאֱכוֹל ('to eat [their Terumah]').", "Jastrow (1903 PD)", listOf("אכל" to "V-PERF-3MSG", "לאכול" to "PREP+V-INF")),

        // Scientific German (Einstein 1917 Relativity — Public Domain)
        CoreSeedLemmaSpec("deu", "Ereignis", "N", "ereign-", "event, spacetime occurrence", "Scientific German (PD): das Ereignis, pl. Ereignisse — localized physical event (x, y, z, t) in a reference frame.", "Sci-Deu (PD)", listOf("ereignis" to "N-NOM-SG", "ereignisse" to "N-NOM/ACC-PL")),
        CoreSeedLemmaSpec("deu", "Bezugskörper", "N", "bezug-körper", "reference body, coordinate frame", "Scientific German (PD): der Bezugskörper — rigid reference body / inertial frame K or K' (Einstein 1917 §9).", "Sci-Deu (PD)", listOf("bezugskorper" to "N-SG/PL", "bezugskoerper" to "N-SG/PL")),
        CoreSeedLemmaSpec("deu", "gleichzeitig", "ADJ", "gleich-zeit", "simultaneous, occurring at the same time", "Scientific German (PD): gleichzeitig — simultaneous relative to a specified reference frame K.", "Sci-Deu (PD)", listOf("gleichzeitig" to "ADJ-PRED", "gleichzeitigkeit" to "N-FSG")),
        CoreSeedLemmaSpec("deu", "bewegen", "V", "beweg-", "to move, set in motion; bewegt = moving", "Scientific German (PD): bewegen; bewegt (ptcp./adj.) — moving (den bewegten Bezugskörper K').", "Sci-Deu (PD)", listOf("bewegt" to "ADJ/PTCP", "bewegten" to "ADJ-ACC/DAT-SG")),
        CoreSeedLemmaSpec("deu", "Relativität", "N", "relativ-", "relativity", "Scientific German (PD): die Relativität — physical principle of relativity.", "Sci-Deu (PD)", listOf("relativitat" to "N-FSG")),
    )

    @Synchronized
    fun ensureExpandedCoreLexiconSeeded(conn: SQLiteDatabase) {
        runCatching {
            val cur = conn.rawQuery("SELECT value FROM grove_meta WHERE key = ?", arrayOf(META_EXPANDED_LEX_KEY)).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            if (cur == META_EXPANDED_LEX_VAL) return

            conn.beginTransaction()
            try {
                for (spec in CORE_SUPPLEMENTAL_LEMMAS) {
                    upsertLemmaAndForms(
                        conn = conn,
                        langCode = spec.langCode,
                        lemma = spec.lemma,
                        posTag = spec.posTag,
                        rootForm = spec.rootForm,
                        shortGloss = spec.shortGloss,
                        fullEntry = spec.fullEntry,
                        sourceDict = spec.sourceDict,
                        extraForms = spec.extraSurfaceForms,
                    )
                }
                val cv = ContentValues().apply {
                    put("key", META_EXPANDED_LEX_KEY)
                    put("value", META_EXPANDED_LEX_VAL)
                }
                conn.insertWithOnConflict("grove_meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                conn.setTransactionSuccessful()
            } finally {
                conn.endTransaction()
            }
        }
    }

    fun upsertLemmaAndForms(
        conn: SQLiteDatabase,
        langCode: String,
        lemma: String,
        posTag: String,
        rootForm: String?,
        shortGloss: String,
        fullEntry: String,
        sourceDict: String,
        extraForms: List<Pair<String, String>>,
    ): Long {
        val lemmaBare = GroveLocusRepository.stripDiacritics(lemma).ifEmpty { lemma.lowercase(Locale.ROOT).trim() }
        var existingId = -1L
        conn.rawQuery(
            "SELECT lemma_id FROM lexicon_lemmas WHERE lang_code = ? AND lemma_bare = ? LIMIT 1",
            arrayOf(langCode, lemmaBare),
        ).use { c ->
            if (c.moveToFirst()) existingId = c.getLong(0)
        }

        if (existingId < 0L) {
            val cv = ContentValues().apply {
                put("lang_code", langCode)
                put("lemma", lemma)
                put("lemma_bare", lemmaBare)
                put("pos_tag", posTag)
                if (!rootForm.isNullOrBlank()) put("root_form", rootForm)
                put("short_gloss", shortGloss)
                put("full_entry", fullEntry)
                put("source_dict", sourceDict)
            }
            existingId = conn.insertWithOnConflict("lexicon_lemmas", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            if (existingId < 0L) {
                conn.rawQuery(
                    "SELECT lemma_id FROM lexicon_lemmas WHERE lang_code = ? AND lemma_bare = ? LIMIT 1",
                    arrayOf(langCode, lemmaBare),
                ).use { c ->
                    if (c.moveToFirst()) existingId = c.getLong(0)
                }
            }
        }

        if (existingId > 0L) {
            val allForms = ArrayList<Pair<String, String>>(extraForms.size + 1)
            allForms.add(lemmaBare to "HEADWORD")
            for ((sRaw, mCode) in extraForms) {
                val sb = GroveLocusRepository.stripDiacritics(sRaw).ifEmpty { sRaw.lowercase(Locale.ROOT).trim() }
                if (sb.isNotEmpty()) allForms.add(sb to mCode)
            }
            for ((surfBare, mCode) in allForms) {
                val fcv = ContentValues().apply {
                    put("lang_code", langCode)
                    put("surface_bare", surfBare)
                    put("lemma_id", existingId)
                    put("morph_code", mCode)
                }
                conn.insertWithOnConflict("lexicon_forms", null, fcv, SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
        return existingId
    }

    /**
     * Inflectional stemmer fallback against `lexicon_lemmas` & `lexicon_forms` in `cortex.db`:
     * Catches inflected case/tense/number/suffix endings even when that exact surface form wasn't listed in `lexicon_forms`.
     */
    fun analyzeInflectedStemOffline(
        conn: SQLiteDatabase,
        langCode: String,
        cleanedToken: String,
        bareToken: String,
    ): List<GroveLocusRepository.LexiconParseHit> {
        if (bareToken.length < 2) return emptyList()
        val candidateStems = LinkedHashMap<String, String>()

        when (langCode) {
            "grc", "ell" -> {
                val grcEndings = listOf(
                    "ουσης" to "PTCP-GEN-FSG (-ούσης)",
                    "ουσων" to "PTCP-GEN-FPL (-ουσῶν)",
                    "ουσα" to "PTCP-NOM-FSG (-οῦσα)",
                    "μενος" to "PTCP-MID/PASS (-μενος)",
                    "μενον" to "PTCP-MID/PASS (-μενον)",
                    "αις" to "DAT-FPL (-αις)",
                    "οις" to "DAT-MPL/NPL (-οις)",
                    "ους" to "ACC-MPL (-ους)",
                    "ων" to "GEN-PL (-ων)",
                    "ου" to "GEN-SG (-ου)",
                    "ης" to "GEN-FSG (-ης)",
                    "ην" to "ACC-FSG (-ην)",
                    "ον" to "NOM/ACC-SG (-ον)",
                    "ος" to "NOM-MSG (-ος)",
                    "ας" to "GEN-FSG/ACC-FPL (-ας)",
                    "αι" to "NOM-FPL (-αι)",
                    "οι" to "NOM-MPL (-οι)",
                    "ατα" to "NOM/ACC-NPL (-ατα)",
                    "ατος" to "GEN-NSG (-ατος)",
                    "ει" to "DAT-SG/3SG (-ει)",
                    "α" to "INFL (-α)",
                    "η" to "INFL (-η)",
                    "ω" to "DAT/1SG (-ω)",
                )
                for ((suf, tag) in grcEndings) {
                    if (bareToken.endsWith(suf) && bareToken.length - suf.length >= 3) {
                        val stem = bareToken.removeSuffix(suf)
                        candidateStems.putIfAbsent(stem, tag)
                        for (nomSuf in listOf("ος", "ον", "η", "α", "ης", "ις", "ω", "μα")) {
                            candidateStems.putIfAbsent(stem + nomSuf, tag)
                        }
                    }
                }
            }
            "lat" -> {
                val latEndings = listOf(
                    "ibus" to "DAT/ABL-PL (-ibus)",
                    "orum" to "GEN-MPL/NPL (-ōrum)",
                    "arum" to "GEN-FPL (-ārum)",
                    "tur" to "3SG-PASS (-tur)",
                    "ntur" to "3PL-PASS (-ntur)",
                    "mus" to "1PL (-mus)",
                    "tis" to "2PL (-tis)",
                    "em" to "ACC-SG (-em)",
                    "es" to "NOM/ACC-PL (-ēs)",
                    "is" to "GEN-SG/ABL-PL (-is)",
                    "os" to "ACC-MPL (-ōs)",
                    "as" to "ACC-FPL (-ās)",
                    "um" to "ACC-SG/NOM-NSG (-um)",
                    "us" to "NOM-MSG (-us)",
                    "ae" to "GEN/DAT-SG/NOM-PL (-ae)",
                    "am" to "ACC-FSG (-am)",
                    "o" to "DAT/ABL-SG (-ō)",
                    "i" to "GEN-SG/NOM-PL (-ī)",
                    "a" to "NOM/ABL-SG/NPL (-a)",
                )
                for ((suf, tag) in latEndings) {
                    if (bareToken.endsWith(suf) && bareToken.length - suf.length >= 3) {
                        val stem = bareToken.removeSuffix(suf)
                        candidateStems.putIfAbsent(stem, tag)
                        for (nomSuf in listOf("us", "um", "a", "is", "o", "or", "io")) {
                            candidateStems.putIfAbsent(stem + nomSuf, tag)
                        }
                    }
                }
            }
            "heb", "arc" -> {
                val semSuffixes = listOf(
                    "יהם" to "PL+3MPL (-ֵיהֶם)",
                    "יהן" to "PL+3FPL (-ֵיהֶן)",
                    "ינו" to "PL+1CPL (-ֵינוּ)",
                    "תא" to "ARAM-DEF-FSG (-תָּא)",
                    "יא" to "ARAM-DEF-MPL (-ַיָּא)",
                    "ין" to "ARAM-MPL (-ִין)",
                    "ים" to "HEB-MPL (-ִים)",
                    "ות" to "FPL (-וֹת)",
                    "נו" to "1CPL (-נוּ)",
                    "כם" to "2MPL (-כֶם)",
                    "הם" to "3MPL (-הֶם)",
                    "תן" to "3FPL (-תָן)",
                    "ו" to "3MSG-SUFF (-וֹ/-וּ)",
                    "י" to "1CSG/CONSTR (-ִי/-ֵי)",
                    "ך" to "2SG-SUFF (-ךָ/-ֵךְ)",
                    "ה" to "FSG/3FSG (-ָה)",
                    "א" to "ARAM-DEF (-ָא)",
                )
                for ((suf, tag) in semSuffixes) {
                    if (bareToken.endsWith(suf) && bareToken.length - suf.length >= 2) {
                        val stem = bareToken.removeSuffix(suf)
                        candidateStems.putIfAbsent(stem, tag)
                        candidateStems.putIfAbsent(stem + "ה", tag)
                    }
                }
            }
            "deu" -> {
                for ((suf, tag) in listOf(
                    "keiten" to "N-PL (-keiten)",
                    "keit" to "N-FSG (-keit)",
                    "ungen" to "N-PL (-ungen)",
                    "ung" to "N-FSG (-ung)",
                    "ischen" to "ADJ (-ischen)",
                    "ische" to "ADJ (-ische)",
                    "ten" to "INFL (-ten)",
                    "en" to "PL/INF (-en)",
                    "er" to "INFL (-er)",
                    "es" to "GEN/NSG (-es)",
                    "em" to "DAT (-em)",
                    "e" to "INFL (-e)",
                    "s" to "GEN (-s)",
                )) {
                    if (bareToken.endsWith(suf) && bareToken.length - suf.length >= 3) {
                        candidateStems.putIfAbsent(bareToken.removeSuffix(suf), tag)
                    }
                }
            }
            else -> {
                for ((suf, tag) in listOf("ing" to "V-GER", "ed" to "V-PAST", "ies" to "PL", "es" to "PL/3SG", "s" to "PL/3SG", "ly" to "ADV")) {
                    if (bareToken.endsWith(suf) && bareToken.length - suf.length >= 3) {
                        val st = bareToken.removeSuffix(suf)
                        candidateStems.putIfAbsent(st, tag)
                        if (suf == "ies") candidateStems.putIfAbsent(st + "y", tag)
                        if (suf == "ing" || suf == "ed") candidateStems.putIfAbsent(st + "e", tag)
                    }
                }
            }
        }

        val hits = ArrayList<GroveLocusRepository.LexiconParseHit>()
        for ((cand, morphDesc) in candidateStems) {
            conn.rawQuery(
                """
                SELECT lemma_id, lang_code, lemma, COALESCE(pos_tag, 'N'), root_form, short_gloss, full_entry, source_dict
                FROM lexicon_lemmas
                WHERE lang_code = ? AND lemma_bare = ?
                LIMIT 2
                """.trimIndent(),
                arrayOf(langCode, cand),
            ).use { c ->
                while (c.moveToNext()) {
                    hits.add(
                        GroveLocusRepository.LexiconParseHit(
                            surfaceToken = cleanedToken,
                            surfaceBare = bareToken,
                            procliticNote = "Stemmed -> $cand",
                            morphCode = morphDesc,
                            lemmaId = c.getLong(0),
                            langCode = c.getString(1),
                            lemma = c.getString(2),
                            posTag = c.getString(3),
                            rootForm = if (c.isNull(4)) null else c.getString(4),
                            shortGloss = c.getString(5),
                            fullEntry = c.getString(6),
                            sourceDict = c.getString(7),
                        )
                    )
                }
            }
            if (hits.isNotEmpty()) break
        }
        return hits
    }

    /**
     * Queries keyless, free-license / open-source dictionary APIs:
     *   1. Wiktionary REST Definition API (`en.wiktionary.org/api/rest_v1/page/definition/<word>`, CC BY-SA 4.0)
     *   2. Free Dictionary API (`api.dictionaryapi.dev/api/v2/entries/en/<word>`, Wiktionary CC BY-SA 3.0/4.0)
     *   3. Wiktionary MediaWiki Plaintext Extract API (`en.wiktionary.org/w/api.php`, CC BY-SA 4.0)
     * and caches the resolved lemma & surface form permanently into `cortex.db`!
     */
    fun lookupAndCacheOpenDictionary(
        context: Context,
        conn: SQLiteDatabase?,
        rawWord: String,
        preferredLangCode: String?,
    ): List<OpenDictLookupHit> {
        val cleaned = rawWord.trim { ch ->
            !ch.isLetterOrDigit() && ch.category != CharCategory.NON_SPACING_MARK && ch != '-' && ch != '\''
        }.replace("־", "")
        if (cleaned.isEmpty()) return emptyList()

        val bare = GroveLocusRepository.stripDiacritics(cleaned)
        val effLang = preferredLangCode?.takeIf { it.isNotBlank() && it != "auto" }
            ?: GroveLocusRepository.detectScriptLang(cleaned, fallback = "eng")

        val outHits = ArrayList<OpenDictLookupHit>()

        // Candidate lookup strings: exact token first (preserves Greek polytonic / German capitalization), then lowercase/bare
        val candidates = LinkedHashSet<String>()
        candidates.add(cleaned)
        candidates.add(cleaned.lowercase(Locale.ROOT))
        if (effLang == "deu" && cleaned.isNotEmpty()) {
            candidates.add(cleaned.substring(0, 1).uppercase(Locale.ROOT) + cleaned.substring(1))
        }
        if (bare.isNotEmpty()) candidates.add(bare)

        // 1. Wiktionary REST v1 Definition Endpoint (multilingual, CC BY-SA 4.0)
        for (cand in candidates) {
            if (outHits.isNotEmpty()) break
            val wiktHits = queryWiktionaryRestApi(cand, effLang)
            outHits.addAll(wiktHits)
        }

        // 2. Free Dictionary API (`api.dictionaryapi.dev`, CC BY-SA) — fast rich English definitions + IPA phonetics
        if (outHits.isEmpty() && (effLang == "eng" || bare.all { it in 'a'..'z' })) {
            for (cand in listOf(cleaned.lowercase(Locale.US), bare)) {
                if (cand.isBlank()) continue
                val freeHits = queryFreeDictionaryApi(cand)
                if (freeHits.isNotEmpty()) {
                    outHits.addAll(freeHits)
                    break
                }
            }
        }

        // 3. Wiktionary MediaWiki Action API (`action=query&prop=extracts&explaintext=1&redirects=1`) fallback
        if (outHits.isEmpty()) {
            for (cand in candidates) {
                val mwHit = queryWiktionaryMediaWikiExtract(cand, effLang)
                if (mwHit != null) {
                    outHits.add(mwHit)
                    break
                }
            }
        }

        // Permanently cache into cortex.db (`lexicon_lemmas` + `lexicon_forms`) so offline taps & searches keep it forever!
        if (conn != null && outHits.isNotEmpty()) {
            val cachedOut = ArrayList<OpenDictLookupHit>(outHits.size)
            for (h in outHits) {
                val savedId = runCatching {
                    upsertLemmaAndForms(
                        conn = conn,
                        langCode = h.langCode,
                        lemma = h.headword,
                        posTag = h.posTag,
                        rootForm = h.phonetic,
                        shortGloss = h.shortGloss,
                        fullEntry = h.fullDefinition,
                        sourceDict = h.licenseSource,
                        extraForms = listOf(
                            cleaned to "OPEN_DICT",
                            bare to "OPEN_DICT_BARE",
                        ),
                    )
                }.getOrDefault(-1L)
                cachedOut.add(h.copy(cachedLemmaId = if (savedId > 0L) savedId else null))
            }
            return cachedOut
        }
        return outHits
    }

    fun stripHtmlTagsClean(html: String): String {
        val noTags = html.replace(Regex("""<[^>]+>"""), " ")
        return noTags
            .replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun queryWiktionaryRestApi(word: String, preferredLang: String): List<OpenDictLookupHit> {
        return runCatching {
            val enc = URLEncoder.encode(word, "UTF-8").replace("+", "%20")
            val url = URL("https://en.wiktionary.org/api/rest_v1/page/definition/$enc")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 3800
            conn.readTimeout = 4500
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (compatible; SenviaOS-GroveLexicon; +https://en.wiktionary.org)",
            )
            conn.setRequestProperty("Accept", "application/json")
            try {
                if (conn.responseCode != 200) return emptyList()
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseWiktionaryRestJson(word, preferredLang, body)
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(emptyList())
    }

    fun parseWiktionaryRestJson(word: String, preferredLang: String, jsonText: String): List<OpenDictLookupHit> {
        val root = JSONObject(jsonText)
        val keys = ArrayList<String>()
        val iter = root.keys()
        while (iter.hasNext()) keys.add(iter.next())
        if (keys.isEmpty()) return emptyList()

        val wantedPrefs = ISO_TO_WIKTIONARY_SECTION[preferredLang].orEmpty()
        val orderedKeys = keys.sortedBy { k ->
            val lowK = k.lowercase(Locale.US)
            val idx = wantedPrefs.indexOfFirst { lowK == it }
            if (idx >= 0) idx else 50
        }

        val results = ArrayList<OpenDictLookupHit>()
        for (secKey in orderedKeys) {
            val arr = root.optJSONArray(secKey) ?: continue
            for (i in 0 until arr.length()) {
                val secObj = arr.optJSONObject(i) ?: continue
                val langName = secObj.optString("language", secKey)
                val pos = secObj.optString("partOfSpeech", "Lexeme").ifBlank { "Lexeme" }
                val defsArr = secObj.optJSONArray("definitions") ?: continue
                val cleanDefs = ArrayList<String>()
                for (dIdx in 0 until defsArr.length()) {
                    val dObj = defsArr.optJSONObject(dIdx) ?: continue
                    val rawDef = stripHtmlTagsClean(dObj.optString("definition", ""))
                    if (rawDef.isNotBlank()) {
                        val exArr = dObj.optJSONArray("examples")
                        val firstEx = if (exArr != null && exArr.length() > 0) {
                            stripHtmlTagsClean(exArr.optString(0, ""))
                        } else ""
                        val combined = if (firstEx.isNotBlank()) "$rawDef (e.g., \"$firstEx\")" else rawDef
                        cleanDefs.add(combined)
                    }
                    if (cleanDefs.size >= 4) break
                }
                if (cleanDefs.isNotEmpty()) {
                    val mappedIso = mapWiktionaryKeyToGroveIso(secKey, langName, preferredLang)
                    val shortG = cleanDefs.first().take(120)
                    val fullD = "[$langName • $pos] " + cleanDefs.mapIndexed { idx, s -> "${idx + 1}. $s" }.joinToString("  ")
                    results.add(
                        OpenDictLookupHit(
                            headword = word,
                            langCode = mappedIso,
                            posTag = pos.uppercase(Locale.US).take(12),
                            phonetic = null,
                            shortGloss = shortG,
                            fullDefinition = fullD,
                            licenseSource = "Wiktionary REST (CC BY-SA 4.0)",
                            cachedLemmaId = null,
                        )
                    )
                }
                if (results.size >= 4) break
            }
            if (results.isNotEmpty()) break
        }
        return results
    }

    private fun queryFreeDictionaryApi(word: String): List<OpenDictLookupHit> {
        return runCatching {
            val enc = URLEncoder.encode(word, "UTF-8").replace("+", "%20")
            val url = URL("https://api.dictionaryapi.dev/api/v2/entries/en/$enc")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 3800
            conn.readTimeout = 4500
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (compatible; SenviaOS-GroveLexicon; +https://dictionaryapi.dev)",
            )
            try {
                if (conn.responseCode != 200) return emptyList()
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseFreeDictionaryApiJson(word, body)
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(emptyList())
    }

    fun parseFreeDictionaryApiJson(fallbackWord: String, jsonText: String): List<OpenDictLookupHit> {
        val arr = JSONArray(jsonText)
        if (arr.length() == 0) return emptyList()
        val first = arr.optJSONObject(0) ?: return emptyList()
        val hw = first.optString("word", fallbackWord).ifBlank { fallbackWord }
        var phonetic = first.optString("phonetic", "").takeIf { it.isNotBlank() }
        if (phonetic == null) {
            val phArr = first.optJSONArray("phonetics")
            if (phArr != null) {
                for (i in 0 until phArr.length()) {
                    val t = phArr.optJSONObject(i)?.optString("text", "").orEmpty()
                    if (t.isNotBlank()) {
                        phonetic = t
                        break
                    }
                }
            }
        }
        val licenseName = first.optJSONObject("license")?.optString("name", "CC BY-SA 3.0") ?: "CC BY-SA 3.0"
        val meanings = first.optJSONArray("meanings") ?: return emptyList()
        val out = ArrayList<OpenDictLookupHit>()
        for (mIdx in 0 until meanings.length()) {
            val mObj = meanings.optJSONObject(mIdx) ?: continue
            val pos = mObj.optString("partOfSpeech", "word").uppercase(Locale.US)
            val defs = mObj.optJSONArray("definitions") ?: continue
            val lines = ArrayList<String>()
            for (dIdx in 0 until minOf(4, defs.length())) {
                val dObj = defs.optJSONObject(dIdx) ?: continue
                val dTxt = dObj.optString("definition", "").trim()
                val exTxt = dObj.optString("example", "").trim()
                if (dTxt.isNotBlank()) {
                    lines.add(if (exTxt.isNotBlank()) "$dTxt (\"$exTxt\")" else dTxt)
                }
            }
            if (lines.isNotEmpty()) {
                out.add(
                    OpenDictLookupHit(
                        headword = hw,
                        langCode = "eng",
                        posTag = pos.take(12),
                        phonetic = phonetic,
                        shortGloss = lines.first().take(120),
                        fullDefinition = lines.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("  "),
                        licenseSource = "Free Dictionary API / Wiktionary ($licenseName)",
                        cachedLemmaId = null,
                    )
                )
            }
            if (out.size >= 3) break
        }
        return out
    }

    private fun queryWiktionaryMediaWikiExtract(word: String, preferredLang: String): OpenDictLookupHit? {
        return runCatching {
            val enc = URLEncoder.encode(word, "UTF-8")
            val url = URL("https://en.wiktionary.org/w/api.php?action=query&prop=extracts&explaintext=1&redirects=1&exchars=900&format=json&titles=$enc")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 3800
            conn.readTimeout = 4500
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (compatible; SenviaOS-GroveLexicon; +https://en.wiktionary.org)",
            )
            try {
                if (conn.responseCode != 200) return null
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val pages = JSONObject(body).optJSONObject("query")?.optJSONObject("pages") ?: return null
                val pKeys = pages.keys()
                while (pKeys.hasNext()) {
                    val pk = pKeys.next()
                    if (pk == "-1") continue
                    val pObj = pages.optJSONObject(pk) ?: continue
                    val title = pObj.optString("title", word)
                    val extract = pObj.optString("extract", "").trim()
                    if (extract.isNotBlank()) {
                        val compact = extract.lines()
                            .map { it.trim() }
                            .filter { it.isNotBlank() && !it.startsWith("===") && !it.startsWith("==") }
                            .take(5)
                            .joinToString(" • ")
                        if (compact.isNotBlank()) {
                            return OpenDictLookupHit(
                                headword = title,
                                langCode = preferredLang,
                                posTag = "LEX",
                                phonetic = null,
                                shortGloss = compact.take(120),
                                fullDefinition = compact.take(650),
                                licenseSource = "Wiktionary MediaWiki (CC BY-SA 4.0)",
                                cachedLemmaId = null,
                            )
                        }
                    }
                }
                null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun mapWiktionaryKeyToGroveIso(secKey: String, langName: String, fallback: String): String {
        val k = secKey.lowercase(Locale.US)
        val n = langName.lowercase(Locale.US)
        return when {
            k == "grc" || "ancient greek" in n -> "grc"
            k == "el" || "greek" in n -> "grc"
            k == "la" || "latin" in n -> "lat"
            k == "he" || k == "hbo" || "hebrew" in n -> "heb"
            k == "arc" || "aramaic" in n -> "arc"
            k == "de" || "german" in n -> "deu"
            k == "zh" || "chinese" in n -> "zho"
            k == "fr" || "french" in n -> "fra"
            k == "es" || "spanish" in n -> "spa"
            k == "ar" || "arabic" in n -> "ara"
            k == "en" || "english" in n -> "eng"
            else -> fallback
        }
    }
}
