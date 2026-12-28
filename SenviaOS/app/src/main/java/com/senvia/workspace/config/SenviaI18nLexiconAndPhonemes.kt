package com.senvia.workspace.config

import android.content.Context
import java.util.Locale

/**
 * Multi-Language UI Catalog, Home/Nav Localization, Contextual Replacement Words,
 * and TTS Phoneme Lexicon for "Senvia" & "Sentia" across all 33 SenviaLocaleManager languages.
 *
 * Pure Kotlin (zero `org.json.*` or Android View dependencies) so host JVM unit tests verify
 * every locale, phoneme rule, and UI string directly.
 */
object SenviaI18nLexiconAndPhonemes {

    data class BrandLanguageLexicon(
        val code: String,
        val senviaNative: String,
        val sentiaNative: String,
        val senviaMeaningGloss: String,
        val sentiaMeaningGloss: String,
        val senviaTtsPhoneme: String,
        val sentiaTtsPhoneme: String,
        val senviaIpa: String,
        val sentiaIpa: String,
    )

    val BRAND_LEXICON: Map<String, BrandLanguageLexicon> = mapOf(
        "en" to BrandLanguageLexicon("en", "Senvia", "Sentia", "Sentient Way", "Perceptive Mind", "Sen-vee-ah", "Sen-tee-ah", "/ˈsɛn.vi.ə/", "/ˈsɛn.ti.ə/"),
        "es" to BrandLanguageLexicon("es", "Senvia", "Sentia", "Senda Sensible", "Mente Sensible", "Sén-via", "Sén-tia", "/ˈsen.bja/", "/ˈsen.tja/"),
        "fr" to BrandLanguageLexicon("fr", "Senvia", "Sentia", "Voie Sensible", "Esprit Attentif", "Sèn-via", "Sèn-tia", "/sɛn.vja/", "/sɛn.tja/"),
        "de" to BrandLanguageLexicon("de", "Senvia", "Sentia", "Sinnesweg", "Wahrnehmender Geist", "Sén-wia", "Sén-tia", "/ˈzɛn.vi.a/", "/ˈzɛn.ti.a/"),
        "pt" to BrandLanguageLexicon("pt", "Senvia", "Sentia", "Caminho Sensível", "Mente Sensível", "Sên-via", "Sên-tia", "/ˈsẽ.vjɐ/", "/ˈsẽ.tjɐ/"),
        "it" to BrandLanguageLexicon("it", "Senvia", "Sentia", "Via Sensibile", "Mente Attenta", "Sèn-via", "Sèn-tia", "/ˈsɛn.vja/", "/ˈsɛn.tja/"),
        "ja" to BrandLanguageLexicon("ja", "センヴィア", "センティア", "感性の道", "感知する心", "センヴィア", "センティア", "/seɴ.bi.a/", "/seɴ.ti.a/"),
        "ko" to BrandLanguageLexicon("ko", "센비아", "센티아", "감성의 길", "느끼는 마음", "센비아", "센티아", "/sʰen.bi.a/", "/sʰen.tʰi.a/"),
        "zh-CN" to BrandLanguageLexicon("zh-CN", "森维亚", "森蒂亚", "感知之道", "觉察之心", "森维亚", "森蒂亚", "/sən.wěi.jà/", "/sən.dì.jà/"),
        "zh-TW" to BrandLanguageLexicon("zh-TW", "森維亞", "森蒂亞", "感知之道", "覺察之心", "森維亞", "森蒂亞", "/sən.wěi.jà/", "/sən.dì.jà/"),
        "ar" to BrandLanguageLexicon("ar", "سينفيا", "سينتيا", "مسار الإدراك", "الوعي الحسي", "سِنْفِيا", "سِنْتِيا", "/ˈsin.fi.ja/", "/ˈsin.ti.ja/"),
        "hi" to BrandLanguageLexicon("hi", "सेन्विया", "सेंटिया", "संवेदना पथ", "सजग मन", "सेन-विया", "सेन-टिया", "/ˈseːn.ʋi.jaː/", "/ˈseːn.ʈi.jaː/"),
        "ru" to BrandLanguageLexicon("ru", "Сенвия", "Сентия", "Путь чувства", "Чуткий разум", "Сэ́н-вия", "Сэ́н-тия", "/ˈsɛn.vʲɪ.jə/", "/ˈsɛn.tʲɪ.jə/"),
        "he" to BrandLanguageLexicon("he", "סנביה", "סנטיה", "נתיב־חישה", "תודעה קשובה", "סֶנְוִיה", "סֶנְטִיָה", "/senˈvi.ja/", "/senˈti.ja/"),
        "yi" to BrandLanguageLexicon("yi", "סענוויאַ", "סענטיאַ", "געפֿיל־וועג", "וואַכער גײַסט", "סענוויאַ", "סענטיאַ", "/ˈsɛn.vi.a/", "/ˈsɛn.ti.a/"),
        "th" to BrandLanguageLexicon("th", "เซนเวีย", "เซนเทีย", "วิถีแห่งการรับรู้", "จิตที่ตื่นรู้", "เซน-เวีย", "เซน-เทีย", "/sēn.wīa/", "/sēn.tʰīa/"),
        "vi" to BrandLanguageLexicon("vi", "Senvia", "Sentia", "Lối Cảm Nhận", "Tâm Thức Nhạy Bén", "Sen-vi-a", "Sen-ti-a", "/sɛn.vi.a/", "/sɛn.ti.a/"),
        "fil" to BrandLanguageLexicon("fil", "Senvia", "Sentia", "Landas ng Pandama", "Mapagdamang Isip", "Sen-bi-ya", "Sen-ti-ya", "/ˈsen.bi.ja/", "/ˈsen.ti.ja/"),
        "sw" to BrandLanguageLexicon("sw", "Senvia", "Sentia", "Njia ya Hisia", "Akili Sikivu", "Sen-vi-a", "Sen-ti-a", "/ˈsɛn.vi.a/", "/ˈsɛn.ti.a/"),
        "am" to BrandLanguageLexicon("am", "ሴንቪያ", "ሴንቲያ", "የስሜት መንገድ", "አስተዋይ ልብ", "ሴን-ቪያ", "ሴን-ቲያ", "/ˈsɛn.vi.ja/", "/ˈsɛn.ti.ja/"),
        "yo" to BrandLanguageLexicon("yo", "Senvia", "Sentia", "Ọ̀nà Ìmọ̀lára", "Ọkàn Olùṣọ́", "Sẹ́n-fí-à", "Sẹ́n-tí-à", "/ˈsɛ̃.vi.a/", "/ˈsɛ̃.ti.a/"),
        "zu" to BrandLanguageLexicon("zu", "Senvia", "Sentia", "Indlela Yokuzwa", "Ingqondo Eqaphelayo", "Sen-vi-ya", "Sen-ti-ya", "/ˈsɛn.vi.ja/", "/ˈsɛn.ti.ja/"),
        "ha" to BrandLanguageLexicon("ha", "Senvia", "Sentia", "Hanyar Fahimta", "Zuciya Mai Lura", "Sen-vi-ya", "Sen-ti-ya", "/ˈsɛn.vi.ja/", "/ˈsɛn.ti.ja/"),
        "nl" to BrandLanguageLexicon("nl", "Senvia", "Sentia", "Zintuigpad", "Opmerkzame Geest", "Sen-vie-ja", "Sen-tie-ja", "/ˈsɛn.vi.a/", "/ˈsɛn.ti.a/"),
        "pl" to BrandLanguageLexicon("pl", "Senvia", "Sentia", "Ścieżka Zmysłów", "Uważny Umysł", "Sen-wija", "Sen-tija", "/ˈsɛn.vja/", "/ˈsɛn.tja/"),
        "el" to BrandLanguageLexicon("el", "Σένβια", "Σέντια", "Οδός Αίσθησης", "Αντιληπτικός Νους", "Σέν-βια", "Σέν-τια", "/ˈsɛn.vi.a/", "/ˈsɛn.ti.a/"),
        "sv" to BrandLanguageLexicon("sv", "Senvia", "Sentia", "Sinnesväg", "Lyhört Sinne", "Sen-via", "Sen-tia", "/ˈsɛn.vi.a/", "/ˈsɛn.ti.a/"),
        "uk" to BrandLanguageLexicon("uk", "Сенвія", "Сентія", "Шлях відчуття", "Чутливий розум", "Се́н-вія", "Се́н-тія", "/ˈsɛn.ʋʲi.ja/", "/ˈsɛn.tʲi.ja/"),
        "cs" to BrandLanguageLexicon("cs", "Senvia", "Sentia", "Cesta Vnímání", "Vnímavá Mysl", "Sen-vija", "Sen-tija", "/ˈsɛn.vɪ.ja/", "/ˈsɛn.tɪ.ja/"),
        "ro" to BrandLanguageLexicon("ro", "Senvia", "Sentia", "Calea Simțirii", "Minte Atentă", "Sen-via", "Sen-tia", "/ˈsen.vi.a/", "/ˈsen.ti.a/"),
        "hu" to BrandLanguageLexicon("hu", "Senvia", "Sentia", "Érzékelés Útja", "Figyelő Elme", "Szen-via", "Szen-tia", "/ˈsɛn.vi.ɒ/", "/ˈsɛn.ti.ɒ/"),
        "nb" to BrandLanguageLexicon("nb", "Senvia", "Sentia", "Sansevei", "Våkent Sinn", "Sen-via", "Sen-tia", "/ˈsɛn.vi.a/", "/ˈsɛn.ti.a/"),
        "fi" to BrandLanguageLexicon("fi", "Senvia", "Sentia", "Aistipolku", "Tarkkaavainen Mieli", "Sen-vi-a", "Sen-ti-a", "/ˈsen.ʋi.ɑ/", "/ˈsen.ti.ɑ/"),
    )

    // Guarded word boundary regexes: never rewrite inside package names (com.senvia.workspace) or file paths (/sdcard/Senvia/...)
    private val RX_SENVIA_OS = Regex("(?<![A-Za-z0-9_./\\\\-])Senvia\\s*OS(?![A-Za-z0-9_./\\\\-])", RegexOption.IGNORE_CASE)
    private val RX_SENVIA_WORD = Regex("(?<![A-Za-z0-9_./\\\\-])Senvia(?![A-Za-z0-9_./\\\\-])", RegexOption.IGNORE_CASE)
    private val RX_SENTIA_WORD = Regex("(?<![A-Za-z0-9_./\\\\-])Sentia(?![A-Za-z0-9_./\\\\-])", RegexOption.IGNORE_CASE)

    fun lexiconFor(langCode: String): BrandLanguageLexicon =
        BRAND_LEXICON[langCode] ?: BRAND_LEXICON.getValue("en")

    /**
     * Replaces standalone "Senvia" / "Sentia" / "SenviaOS" tokens with locale-accurate TTS phonemes
     * while strictly preserving dotted package IDs, paths, and identifiers.
     */
    fun applyContextualBrandPhonemesForTts(rawText: String, langCode: String): String {
        val lex = lexiconFor(langCode)
        var out = RX_SENVIA_OS.replace(rawText) { "${lex.senviaTtsPhoneme} O S" }
        out = RX_SENVIA_WORD.replace(out) { lex.senviaTtsPhoneme }
        out = RX_SENTIA_WORD.replace(out) { lex.sentiaTtsPhoneme }
        return out
    }

    /**
     * Adapts display brand words to native script (for non-Latin locales) or contextual meaning gloss.
     */
    fun adaptUiBrandTokens(text: String, langCode: String, contextualGlossMode: Boolean = false): String {
        val lex = lexiconFor(langCode)
        val sTarget = if (contextualGlossMode) lex.senviaMeaningGloss else lex.senviaNative
        val tTarget = if (contextualGlossMode) lex.sentiaMeaningGloss else lex.sentiaNative
        var out = RX_SENVIA_OS.replace(text) { "$sTarget OS" }
        out = RX_SENVIA_WORD.replace(out) { sTarget }
        out = RX_SENTIA_WORD.replace(out) { tTarget }
        return out
    }

    // Complete 33-language nav tab table (including "config" spelled out & "nav" QuickNav pill!)
    val EXTRA_NAV_TRANSLATIONS: Map<String, Map<String, String>> = mapOf(
        "en" to mapOf("shell" to "Shell", "keypad" to "Phone", "apps" to "Apps", "files" to "Files", "grove" to "Library", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Guard", "config" to "Config", "sims" to "Sims", "obd" to "OBD", "nav" to "🧭Nav"),
        "es" to mapOf("shell" to "Inicio", "keypad" to "Tel", "apps" to "Apps", "files" to "Archivos", "grove" to "Biblio", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Escudo", "config" to "Config", "sims" to "Sims", "obd" to "OBD", "nav" to "🧭Nav"),
        "fr" to mapOf("shell" to "Accueil", "keypad" to "Tél", "apps" to "Applis", "files" to "Fichiers", "grove" to "Biblio", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Garde", "config" to "Config", "sims" to "Sims", "obd" to "OBD", "nav" to "🧭Nav"),
        "de" to mapOf("shell" to "Start", "keypad" to "Tel", "apps" to "Apps", "files" to "Dateien", "grove" to "Biblio", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Schutz", "config" to "Konfig", "sims" to "Sims", "obd" to "OBD", "nav" to "🧭Nav"),
        "pt" to mapOf("shell" to "Início", "keypad" to "Tel", "apps" to "Apps", "files" to "Arquivos", "grove" to "Biblio", "terminal" to "Term", "webui" to "Sentia", "audio" to "Áudio", "firewall" to "Guarda", "config" to "Config", "sims" to "Sims", "obd" to "OBD", "nav" to "🧭Nav"),
        "it" to mapOf("shell" to "Home", "keypad" to "Tel", "apps" to "App", "files" to "File", "grove" to "Biblio", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Scudo", "config" to "Config", "sims" to "Sim", "obd" to "OBD", "nav" to "🧭Nav"),
        "ja" to mapOf("shell" to "ホーム", "keypad" to "電話", "apps" to "アプリ", "files" to "ファイル", "grove" to "図書館", "terminal" to "端末", "webui" to "センティア", "audio" to "音響", "firewall" to "防御", "config" to "設定", "sims" to "シミュ", "obd" to "OBD", "nav" to "🧭移動"),
        "ko" to mapOf("shell" to "홈", "keypad" to "전화", "apps" to "앱", "files" to "파일", "grove" to "도서관", "terminal" to "터미널", "webui" to "센티아", "audio" to "오디오", "firewall" to "보안", "config" to "설정", "sims" to "시뮬", "obd" to "OBD", "nav" to "🧭이동"),
        "zh-CN" to mapOf("shell" to "主页", "keypad" to "电话", "apps" to "应用", "files" to "文件", "grove" to "图书馆", "terminal" to "终端", "webui" to "森蒂亚", "audio" to "声学", "firewall" to "守卫", "config" to "设置", "sims" to "模拟", "obd" to "OBD", "nav" to "🧭导航"),
        "zh-TW" to mapOf("shell" to "首頁", "keypad" to "電話", "apps" to "應用", "files" to "檔案", "grove" to "圖書館", "terminal" to "終端", "webui" to "森蒂亞", "audio" to "聲學", "firewall" to "守衛", "config" to "設定", "sims" to "模擬", "obd" to "OBD", "nav" to "🧭導覽"),
        "ar" to mapOf("shell" to "الرئيسية", "keypad" to "الهاتف", "apps" to "تطبيقات", "files" to "ملفات", "grove" to "المكتبة", "terminal" to "الطرفية", "webui" to "سينتيا", "audio" to "الصوت", "firewall" to "حماية", "config" to "إعدادات", "sims" to "محاكاة", "obd" to "OBD", "nav" to "🧭تنقل"),
        "hi" to mapOf("shell" to "होम", "keypad" to "फ़ोन", "apps" to "ऐप्स", "files" to "फ़ाइलें", "grove" to "पुस्तकालय", "terminal" to "टर्मिनल", "webui" to "सेंटिया", "audio" to "ऑडियो", "firewall" to "सुरक्षा", "config" to "सेटिंग", "sims" to "सिम", "obd" to "OBD", "nav" to "🧭दिशा"),
        "ru" to mapOf("shell" to "Дом", "keypad" to "Тел", "apps" to "Прил", "files" to "Файлы", "grove" to "Библ", "terminal" to "Терм", "webui" to "Сентия", "audio" to "Звук", "firewall" to "Щит", "config" to "Настр", "sims" to "Сим", "obd" to "OBD", "nav" to "🧭Нав"),
        "he" to mapOf("shell" to "בית", "keypad" to "טלפון", "apps" to "יישומים", "files" to "קבצים", "grove" to "ספרייה", "terminal" to "מסוף", "webui" to "סנטיה", "audio" to "שמע", "firewall" to "הגנה", "config" to "הגדרות", "sims" to "הדמיה", "obd" to "OBD", "nav" to "🧭ניווט"),
        "yi" to mapOf("shell" to "היים", "keypad" to "טעל", "apps" to "אַפּס", "files" to "טעקעס", "grove" to "ספרים", "terminal" to "טערם", "webui" to "סענטיאַ", "audio" to "אַודיאָ", "firewall" to "שוץ", "config" to "אָפּציעס", "sims" to "סימול", "obd" to "OBD", "nav" to "🧭נאַוו"),
        "th" to mapOf("shell" to "หลัก", "keypad" to "โทร", "apps" to "แอป", "files" to "ไฟล์", "grove" to "หอสมุด", "terminal" to "เทอร์ม", "webui" to "เซนเทีย", "audio" to "เสียง", "firewall" to "กันภัย", "config" to "ตั้งค่า", "sims" to "จำลอง", "obd" to "OBD", "nav" to "🧭นำทาง"),
        "vi" to mapOf("shell" to "Trang", "keypad" to "Thoại", "apps" to "Ứng dụng", "files" to "Tệp", "grove" to "Thư viện", "terminal" to "Term", "webui" to "Sentia", "audio" to "Âm", "firewall" to "Bảo vệ", "config" to "Cấu hình", "sims" to "Mô phỏng", "obd" to "OBD", "nav" to "🧭Nav"),
        "fil" to mapOf("shell" to "Tahanan", "keypad" to "Tel", "apps" to "Apps", "files" to "Fayl", "grove" to "Aklatan", "terminal" to "Term", "webui" to "Sentia", "audio" to "Tunog", "firewall" to "Bantay", "config" to "Ayos", "sims" to "Sim", "obd" to "OBD", "nav" to "🧭Nav"),
        "sw" to mapOf("shell" to "Nyumbani", "keypad" to "Simu", "apps" to "App", "files" to "Faili", "grove" to "Maktaba", "terminal" to "Term", "webui" to "Sentia", "audio" to "Sauti", "firewall" to "Ulinzi", "config" to "Sanidi", "sims" to "Uigaji", "obd" to "OBD", "nav" to "🧭Nav"),
        "am" to mapOf("shell" to "መነሻ", "keypad" to "ስልክ", "apps" to "መተግ", "files" to "ፋይሎች", "grove" to "መጽሐፍ", "terminal" to "ተርም", "webui" to "ሴንቲያ", "audio" to "ድምፅ", "firewall" to "ጥበቃ", "config" to "ቅንብር", "sims" to "ምስለሳ", "obd" to "OBD", "nav" to "🧭መሪ"),
        "yo" to mapOf("shell" to "Ilé", "keypad" to "Fóònù", "apps" to "Áàpù", "files" to "Fáìlì", "grove" to "Ìkàwé", "terminal" to "Term", "webui" to "Sentia", "audio" to "Ohùn", "firewall" to "Ààbò", "config" to "Ètò", "sims" to "Àfarawé", "obd" to "OBD", "nav" to "🧭Nav"),
        "zu" to mapOf("shell" to "Ikhaya", "keypad" to "Ucingo", "apps" to "Izinhlelo", "files" to "Amafayela", "grove" to "Umtapo", "terminal" to "Term", "webui" to "Sentia", "audio" to "Umsindo", "firewall" to "Uvikelo", "config" to "Hlela", "sims" to "Lingisa", "obd" to "OBD", "nav" to "🧭Nav"),
        "ha" to mapOf("shell" to "Gida", "keypad" to "Waya", "apps" to "Manhaja", "files" to "Fayil", "grove" to "Laburare", "terminal" to "Term", "webui" to "Sentia", "audio" to "Sauti", "firewall" to "Tsaro", "config" to "Saiti", "sims" to "Kwaikwayo", "obd" to "OBD", "nav" to "🧭Nav"),
        // 10 European languages completing 33/33 coverage:
        "nl" to mapOf("shell" to "Start", "keypad" to "Tel", "apps" to "Apps", "files" to "Bestand", "grove" to "Bieb", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Schild", "config" to "Config", "sims" to "Sims", "obd" to "OBD", "nav" to "🧭Nav"),
        "pl" to mapOf("shell" to "Start", "keypad" to "Tel", "apps" to "Apk", "files" to "Pliki", "grove" to "Biblio", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Straż", "config" to "Konfig", "sims" to "Sym", "obd" to "OBD", "nav" to "🧭Naw"),
        "el" to mapOf("shell" to "Αρχή", "keypad" to "Τηλ", "apps" to "Εφαρμ", "files" to "Αρχεία", "grove" to "Βιβλ", "terminal" to "Τερμ", "webui" to "Σέντια", "audio" to "Ήχος", "firewall" to "Φύλαξ", "config" to "Ρυθμ", "sims" to "Προσ", "obd" to "OBD", "nav" to "🧭Πλοή"),
        "sv" to mapOf("shell" to "Hem", "keypad" to "Tel", "apps" to "Appar", "files" to "Filer", "grove" to "Bibl", "terminal" to "Term", "webui" to "Sentia", "audio" to "Ljud", "firewall" to "Skydd", "config" to "Konfig", "sims" to "Sim", "obd" to "OBD", "nav" to "🧭Nav"),
        "uk" to mapOf("shell" to "Дім", "keypad" to "Тел", "apps" to "Заст", "files" to "Файли", "grove" to "Бібл", "terminal" to "Терм", "webui" to "Сентія", "audio" to "Звук", "firewall" to "Щит", "config" to "Налаш", "sims" to "Сим", "obd" to "OBD", "nav" to "🧭Нав"),
        "cs" to mapOf("shell" to "Domů", "keypad" to "Tel", "apps" to "Apk", "files" to "Soub", "grove" to "Knih", "terminal" to "Term", "webui" to "Sentia", "audio" to "Zvuk", "firewall" to "Štít", "config" to "Konfig", "sims" to "Sim", "obd" to "OBD", "nav" to "🧭Nav"),
        "ro" to mapOf("shell" to "Acasă", "keypad" to "Tel", "apps" to "Apl", "files" to "Fiș", "grove" to "Bibl", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Pază", "config" to "Config", "sims" to "Sim", "obd" to "OBD", "nav" to "🧭Nav"),
        "hu" to mapOf("shell" to "Kezdő", "keypad" to "Tel", "apps" to "Alk", "files" to "Fájl", "grove" to "Könyv", "terminal" to "Term", "webui" to "Sentia", "audio" to "Hang", "firewall" to "Véd", "config" to "Konfig", "sims" to "Szim", "obd" to "OBD", "nav" to "🧭Nav"),
        "nb" to mapOf("shell" to "Hjem", "keypad" to "Tel", "apps" to "Apper", "files" to "Filer", "grove" to "Bibl", "terminal" to "Term", "webui" to "Sentia", "audio" to "Lyd", "firewall" to "Vern", "config" to "Konfig", "sims" to "Sim", "obd" to "OBD", "nav" to "🧭Nav"),
        "fi" to mapOf("shell" to "Koti", "keypad" to "Puh", "apps" to "Sov", "files" to "Tied", "grove" to "Kirj", "terminal" to "Term", "webui" to "Sentia", "audio" to "Ääni", "firewall" to "Suoja", "config" to "Aset", "sims" to "Sim", "obd" to "OBD", "nav" to "🧭Nav"),
    )

    // Home Canopy Canvas & HUD label dictionary (8 quick tiles, telemetry meters, Core & Horizon captions)
    private val HOME_CANVAS_LABELS: Map<String, Map<String, String>> = mapOf(
        "es" to mapOf("FILES" to "ARCHIVOS", "APPS" to "APPS", "PLAYER" to "REPROD", "CONFIG" to "CONFIG", "TERM" to "TERM", "SENTIA" to "SENTIA", "AUDIO" to "AUDIO", "GUARD" to "ESCUDO", "CPU" to "CPU", "RAM" to "RAM", "DISK" to "DISCO", "CPU RING STREAM" to "FLUJO ANILLO CPU", "SYS STATUS" to "ESTADO SIS", "BATT TEMP" to "TEMP BAT", "WIRELESS DN/UP" to "INALÁMBRICO B/S", "COGNITIVE CORE" to "NÚCLEO COGNITIVO", "READY" to "LISTO", "3D HORIZON & ORIENTATION" to "HORIZONTE 3D Y ORIENTACIÓN"),
        "fr" to mapOf("FILES" to "FICHIERS", "APPS" to "APPLIS", "PLAYER" to "LECTEUR", "CONFIG" to "CONFIG", "TERM" to "TERM", "SENTIA" to "SENTIA", "AUDIO" to "AUDIO", "GUARD" to "GARDE", "DISK" to "DISQUE", "CPU RING STREAM" to "FLUX CPU", "SYS STATUS" to "ÉTAT SYS", "BATT TEMP" to "TEMP BATT", "WIRELESS DN/UP" to "SANS-FIL B/H", "COGNITIVE CORE" to "CŒUR COGNITIF", "READY" to "PRÊT", "3D HORIZON & ORIENTATION" to "HORIZON 3D & ORIENTATION"),
        "de" to mapOf("FILES" to "DATEIEN", "APPS" to "APPS", "PLAYER" to "PLAYER", "CONFIG" to "KONFIG", "TERM" to "TERM", "SENTIA" to "SENTIA", "AUDIO" to "AUDIO", "GUARD" to "SCHUTZ", "DISK" to "SPEICHER", "CPU RING STREAM" to "CPU-RINGSTROM", "SYS STATUS" to "SYS-STATUS", "BATT TEMP" to "AKKU TEMP", "WIRELESS DN/UP" to "FUNK DN/UP", "COGNITIVE CORE" to "KOGNITIVER KERN", "READY" to "BEREIT", "3D HORIZON & ORIENTATION" to "3D-HORIZONT & AUSRICHTUNG"),
        "pt" to mapOf("FILES" to "ARQUIVOS", "PLAYER" to "PLAYER", "CONFIG" to "CONFIG", "GUARD" to "GUARDA", "DISK" to "DISCO", "SYS STATUS" to "ESTADO SIS", "BATT TEMP" to "TEMP BAT", "COGNITIVE CORE" to "NÚCLEO COGNITIVO", "READY" to "PRONTO", "3D HORIZON & ORIENTATION" to "HORIZONTE 3D & ORIENTAÇÃO"),
        "it" to mapOf("FILES" to "FILE", "PLAYER" to "PLAYER", "CONFIG" to "CONFIG", "GUARD" to "SCUDO", "DISK" to "DISCO", "SYS STATUS" to "STATO SIS", "BATT TEMP" to "TEMP BATT", "COGNITIVE CORE" to "NUCLEO COGNITIVO", "READY" to "PRONTO", "3D HORIZON & ORIENTATION" to "ORIZZONTE 3D & ORIENTAMENTO"),
        "he" to mapOf("FILES" to "קבצים", "APPS" to "יישומים", "PLAYER" to "נגן", "CONFIG" to "הגדרות", "TERM" to "מסוף", "SENTIA" to "סנטיה", "AUDIO" to "שמע", "GUARD" to "הגנה", "CPU" to "מעבד", "RAM" to "זיכרון", "DISK" to "אחסון", "CPU RING STREAM" to "זרם טבעת מעבד", "SYS STATUS" to "מצב מערכת", "BATT TEMP" to "טמפ' סוללה", "WIRELESS DN/UP" to "אלחוטי הורדה/העלאה", "COGNITIVE CORE" to "ליבה קוגניטיבית", "READY" to "מוכן", "3D HORIZON & ORIENTATION" to "אופק תלת-ממדי והתמצאות"),
        "yi" to mapOf("FILES" to "טעקעס", "APPS" to "אַפּס", "PLAYER" to "שפּילער", "CONFIG" to "אָפּציעס", "TERM" to "טערם", "SENTIA" to "סענטיאַ", "AUDIO" to "אַודיאָ", "GUARD" to "שוץ", "DISK" to "שפּייכל", "SYS STATUS" to "סיסטעם סטאַטוס", "BATT TEMP" to "באַטעריע", "COGNITIVE CORE" to "קאָגניטיווער קערן", "READY" to "גרייט"),
        "ar" to mapOf("FILES" to "ملفات", "APPS" to "تطبيقات", "PLAYER" to "مشغّل", "CONFIG" to "إعدادات", "TERM" to "طرفية", "SENTIA" to "سينتيا", "AUDIO" to "صوت", "GUARD" to "حماية", "DISK" to "قرص", "SYS STATUS" to "حالة النظام", "BATT TEMP" to "حرارة البطارية", "COGNITIVE CORE" to "النواة الإدراكية", "READY" to "جاهز"),
        "ja" to mapOf("FILES" to "ファイル", "APPS" to "アプリ", "PLAYER" to "再生", "CONFIG" to "設定", "TERM" to "端末", "SENTIA" to "センティア", "AUDIO" to "音響", "GUARD" to "防御", "DISK" to "保存", "SYS STATUS" to "システム状態", "BATT TEMP" to "電池温度", "COGNITIVE CORE" to "認知コア", "READY" to "準備完了"),
        "ko" to mapOf("FILES" to "파일", "APPS" to "앱", "PLAYER" to "플레이어", "CONFIG" to "설정", "TERM" to "터미널", "SENTIA" to "센티아", "AUDIO" to "오디오", "GUARD" to "보안", "DISK" to "디스크", "SYS STATUS" to "시스템 상태", "BATT TEMP" to "배터리 온도", "COGNITIVE CORE" to "인지 코어", "READY" to "준비됨"),
        "zh-CN" to mapOf("FILES" to "文件", "APPS" to "应用", "PLAYER" to "播放器", "CONFIG" to "设置", "TERM" to "终端", "SENTIA" to "森蒂亚", "AUDIO" to "声学", "GUARD" to "守卫", "DISK" to "磁盘", "SYS STATUS" to "系统状态", "BATT TEMP" to "电池温度", "COGNITIVE CORE" to "认知核心", "READY" to "就绪"),
        "zh-TW" to mapOf("FILES" to "檔案", "APPS" to "應用", "PLAYER" to "播放器", "CONFIG" to "設定", "TERM" to "終端", "SENTIA" to "森蒂亞", "AUDIO" to "聲學", "GUARD" to "守衛", "DISK" to "磁碟", "SYS STATUS" to "系統狀態", "BATT TEMP" to "電池溫度", "COGNITIVE CORE" to "認知核心", "READY" to "就緒"),
        "hi" to mapOf("FILES" to "फ़ाइलें", "APPS" to "ऐप्स", "PLAYER" to "प्लेयर", "CONFIG" to "सेटिंग", "TERM" to "टर्मिनल", "SENTIA" to "सेंटिया", "AUDIO" to "ऑडियो", "GUARD" to "सुरक्षा", "DISK" to "डिस्क", "SYS STATUS" to "सिस्टम स्थिति", "COGNITIVE CORE" to "संज्ञानात्मक कोर", "READY" to "तैयार"),
        "ru" to mapOf("FILES" to "ФАЙЛЫ", "APPS" to "ПРИЛ", "PLAYER" to "ПЛЕЕР", "CONFIG" to "НАСТР", "TERM" to "ТЕРМ", "SENTIA" to "СЕНТИЯ", "AUDIO" to "ЗВУК", "GUARD" to "ЩИТ", "DISK" to "ДИСК", "SYS STATUS" to "СТАТУС СИС", "BATT TEMP" to "ТЕМП БАТ", "COGNITIVE CORE" to "КОГНИТИВНОЕ ЯДРО", "READY" to "ГОТОВО"),
        "uk" to mapOf("FILES" to "ФАЙЛИ", "APPS" to "ЗАСТ", "PLAYER" to "ПЛЕЄР", "CONFIG" to "НАЛАШ", "TERM" to "ТЕРМ", "SENTIA" to "СЕНТІЯ", "AUDIO" to "ЗВУК", "GUARD" to "ЩИТ", "DISK" to "ДИСК", "SYS STATUS" to "СТАН СИС", "COGNITIVE CORE" to "КОГНІТИВНЕ ЯДРО", "READY" to "ГОТОВО"),
        "el" to mapOf("FILES" to "ΑΡΧΕΙΑ", "APPS" to "ΕΦΑΡΜ", "PLAYER" to "ΑΝΑΠ", "CONFIG" to "ΡΥΘΜ", "TERM" to "ΤΕΡΜ", "SENTIA" to "ΣΕΝΤΙΑ", "AUDIO" to "ΗΧΟΣ", "GUARD" to "ΦΥΛΑΞ", "DISK" to "ΔΙΣΚΟΣ", "SYS STATUS" to "ΚΑΤΑΣΤΑΣΗ ΣΥΣ", "COGNITIVE CORE" to "ΓΝΩΣΤΙΚΟΣ ΠΥΡΗΝΑΣ", "READY" to "ΕΤΟΙΜΟ"),
        "nl" to mapOf("FILES" to "BESTAND", "PLAYER" to "SPELER", "CONFIG" to "CONFIG", "GUARD" to "SCHILD", "DISK" to "SCHIJF", "READY" to "GEREED"),
        "pl" to mapOf("FILES" to "PLIKI", "PLAYER" to "ODTWARZ", "CONFIG" to "KONFIG", "GUARD" to "STRAŻ", "DISK" to "DYSK", "READY" to "GOTOWE"),
        "sv" to mapOf("FILES" to "FILER", "PLAYER" to "SPELARE", "CONFIG" to "KONFIG", "GUARD" to "SKYDD", "DISK" to "DISK", "READY" to "REDO"),
        "cs" to mapOf("FILES" to "SOUBORY", "PLAYER" to "PŘEHR", "CONFIG" to "KONFIG", "GUARD" to "ŠTÍT", "DISK" to "DISK", "READY" to "PŘIPRAVENO"),
        "ro" to mapOf("FILES" to "FIȘIERE", "PLAYER" to "REDARE", "CONFIG" to "CONFIG", "GUARD" to "PAZĂ", "DISK" to "DISC", "READY" to "GATA"),
        "hu" to mapOf("FILES" to "FÁJLOK", "PLAYER" to "LEJÁTSZÓ", "CONFIG" to "KONFIG", "GUARD" to "VÉDELEM", "DISK" to "LEMEZ", "READY" to "KÉSZ"),
        "nb" to mapOf("FILES" to "FILER", "PLAYER" to "SPILLER", "CONFIG" to "KONFIG", "GUARD" to "VERN", "DISK" to "DISK", "READY" to "KLAR"),
        "fi" to mapOf("FILES" to "TIEDOSTOT", "PLAYER" to "SOITIN", "CONFIG" to "ASETUS", "GUARD" to "SUOJA", "DISK" to "LEVY", "READY" to "VALMIS"),
    )

    // Within-page common labels across Config, Audio, Files, Grove, Apps, Guard, Terminal, Keypad & Sentia
    val PAGE_UI_TRANSLATIONS: Map<String, Map<String, String>> = mapOf(
        "es" to mapOf(
            "Expand All" to "Expandir todo", "Compact Cards" to "Compactar tarjetas", "Options" to "Opciones",
            "SYSTEM CONFIGURATION" to "CONFIGURACIÓN DEL SISTEMA", "0. SYSTEMWIDE VISUAL THEMES & GLOBAL FONTS" to "0. TEMAS VISUALES Y FUENTES GLOBALES",
            "COGNITIVE CORE // SENTIA MIND & USER STATE" to "NÚCLEO COGNITIVO // MENTE SENTIA Y USUARIO", "Core ON" to "Núcleo ON", "Core OFF" to "Núcleo OFF",
            "All Domains" to "Todos los dominios", "Canopy & Display" to "Canopy y Pantalla", "Language & Voice" to "Idioma y Voz",
            "Sims & OBD Cockpit" to "Sims y OBD", "Sentia AI & Runtimes" to "Sentia IA y Motores", "System, Audio & Docs" to "Sistema, Audio y Docs",
            "Preferred Home & Phone Roles" to "Roles de inicio y teléfono", "POTOS Biometric Visor" to "Visor Biométrico POTOS",
            "Credits" to "Créditos", "Donate" to "Donar", "Media Player" to "Reproductor", "MIDI Studio" to "Estudio MIDI",
            "VDJ Mixer" to "Mezclador VDJ", "AV Synth" to "Sintetizador AV", "Recorder" to "Grabadora", "Speech / TTS" to "Voz / TTS",
            "Play" to "Reproducir", "Pause" to "Pausa", "Sync" to "Sincronizar", "Loop" to "Bucle", "Search" to "Buscar",
            "New Folder" to "Nueva carpeta", "Clear" to "Limpiar", "Send" to "Enviar", "Dial" to "Marcar", "Contacts" to "Contactos",
            "Messages" to "Mensajes", "Calculator" to "Calculadora", "Add App" to "Añadir app", "All Apps" to "Todas apps",
            "Theme" to "Tema", "Canopy" to "Canopy", "Phone" to "Tel", "Config" to "Config", "World Atlas" to "Atlas Mundial",
            "Field Guides" to "Guías de campo", "Integrity Scan" to "Escaneo integridad", "Connections" to "Conexiones",
        ),
        "fr" to mapOf(
            "Expand All" to "Tout déplier", "Compact Cards" to "Compacter", "Options" to "Options",
            "SYSTEM CONFIGURATION" to "CONFIGURATION SYSTÈME", "0. SYSTEMWIDE VISUAL THEMES & GLOBAL FONTS" to "0. THÈMES VISUELS ET POLICES",
            "COGNITIVE CORE // SENTIA MIND & USER STATE" to "CŒUR COGNITIF // ESPRIT SENTIA & UTILISATEUR", "Core ON" to "Cœur ON", "Core OFF" to "Cœur OFF",
            "All Domains" to "Tous domaines", "Canopy & Display" to "Canopy & Écran", "Language & Voice" to "Langue & Voix",
            "Sims & OBD Cockpit" to "Sims & OBD", "Sentia AI & Runtimes" to "Sentia IA & Moteurs", "System, Audio & Docs" to "Système, Audio & Docs",
            "POTOS Biometric Visor" to "Visière Biométrique POTOS", "Credits" to "Crédits", "Donate" to "Donner",
            "Media Player" to "Lecteur", "MIDI Studio" to "Studio MIDI", "VDJ Mixer" to "Mixeur VDJ", "Play" to "Lire",
            "Pause" to "Pause", "Loop" to "Boucle", "Search" to "Chercher", "Clear" to "Effacer", "Send" to "Envoyer",
            "Add App" to "Ajouter", "All Apps" to "Toutes", "Theme" to "Thème", "Phone" to "Tél", "Config" to "Config",
        ),
        "de" to mapOf(
            "Expand All" to "Alle öffnen", "Compact Cards" to "Kompakt", "Options" to "Optionen",
            "SYSTEM CONFIGURATION" to "SYSTEMKONFIGURATION", "0. SYSTEMWIDE VISUAL THEMES & GLOBAL FONTS" to "0. SYSTEMTHEMEN & SCHRIFTEN",
            "COGNITIVE CORE // SENTIA MIND & USER STATE" to "KOGNITIVER KERN // SENTIA & NUTZER", "Core ON" to "Kern AN", "Core OFF" to "Kern AUS",
            "All Domains" to "Alle Bereiche", "Canopy & Display" to "Canopy & Anzeige", "Language & Voice" to "Sprache & Stimme",
            "Sims & OBD Cockpit" to "Sims & OBD", "Sentia AI & Runtimes" to "Sentia KI & Motoren", "System, Audio & Docs" to "System, Audio & Docs",
            "POTOS Biometric Visor" to "POTOS Biometrie-Visier", "Credits" to "Danksagung", "Donate" to "Spenden",
            "Media Player" to "Player", "MIDI Studio" to "MIDI-Studio", "VDJ Mixer" to "VDJ-Mixer", "Play" to "Abspielen",
            "Pause" to "Pause", "Loop" to "Schleife", "Search" to "Suchen", "Clear" to "Leeren", "Send" to "Senden",
            "Add App" to "App +", "All Apps" to "Alle Apps", "Theme" to "Design", "Phone" to "Tel", "Config" to "Konfig",
        ),
        "he" to mapOf(
            "Expand All" to "הרחב הכל", "Compact Cards" to "צמצם כרטיסים", "Options" to "אפשרויות",
            "SYSTEM CONFIGURATION" to "הגדרות מערכת", "0. SYSTEMWIDE VISUAL THEMES & GLOBAL FONTS" to "0. ערכות עיצוב וגופנים",
            "COGNITIVE CORE // SENTIA MIND & USER STATE" to "ליבה קוגניטיבית // סנטיה ומצב משתמש", "Core ON" to "ליבה פעילה", "Core OFF" to "ליבה כבויה",
            "All Domains" to "כל התחומים", "Canopy & Display" to "חופה ותצוגה", "Language & Voice" to "שפה וקול",
            "Sims & OBD Cockpit" to "הדמיות ו-OBD", "Sentia AI & Runtimes" to "סנטיה ובינה", "System, Audio & Docs" to "מערכת, שמע ומסמכים",
            "POTOS Biometric Visor" to "משקף ביומטרי POTOS", "Credits" to "קרדיטים", "Donate" to "תרומה",
            "Media Player" to "נגן מדיה", "MIDI Studio" to "אולפן MIDI", "VDJ Mixer" to "מיקסר VDJ", "AV Synth" to "סינת' אור-קולי",
            "Recorder" to "מקליט", "Speech / TTS" to "דיבור / TTS", "Play" to "נגן", "Pause" to "השהה",
            "Stop" to "עצור", "Sync" to "סנכרון", "Loop" to "לולאה", "Search" to "חפש", "New Folder" to "תיקייה חדשה",
            "Clear" to "נקה", "Send" to "שלח", "Dial" to "חייג", "Contacts" to "אנשי קשר", "Messages" to "הודעות",
            "Calculator" to "מחשבון", "Add App" to "הוסף יישום", "All Apps" to "כל היישומים", "Theme" to "ערכת נושא",
            "Canopy" to "חופה", "Phone" to "טלפון", "Config" to "הגדרות", "World Atlas" to "אטלס עולמי",
            "Field Guides" to "מדריכי שדה", "Integrity Scan" to "בדיקת תקינות", "Connections" to "חיבורים",
            "0. SYSTEMWIDE VISUAL THEMES" to "0. ערכות עיצוב מערכתיות", "1. DYNAMIC TYPOGRAPHY & FONTS" to "1. טיפוגרפיה וגופנים",
            "2. CANOPY SURFACE & FRAME PACING" to "2. משטח החופה וקצב פריימים", "3. BATTERY THERMAL & 3D GEOSPATIAL CUBE" to "3. סוללה וקוביית אופק תלת-ממד",
            "4. SENTIA LLM RUNTIME & MAINTENANCE" to "4. מנוע סנטיה ותחזוקה",
        ),
        "yi" to mapOf(
            "Expand All" to "אויסברייטן אַלץ", "Compact Cards" to "קאָמפּאַקט", "Options" to "אָפּציעס",
            "SYSTEM CONFIGURATION" to "סיסטעם קאָנפיגוראַציע", "0. SYSTEMWIDE VISUAL THEMES & GLOBAL FONTS" to "0. טעמעס און פֿאָנטן",
            "COGNITIVE CORE // SENTIA MIND & USER STATE" to "קאָגניטיווער קערן // סענטיאַ", "Core ON" to "קערן אַקטיוו", "Core OFF" to "קערן אויס", "All Domains" to "אַלע געביטן",
            "Language & Voice" to "שפּראַך און שטים", "POTOS Biometric Visor" to "POTOS ביאָמעטריק וויזאָר",
            "Credits" to "קרעדיטן", "Media Player" to "מעדיאַ שפּילער", "Play" to "שפּיל", "Pause" to "פּויזע",
            "Search" to "זוכן", "Clear" to "רייניקן", "Send" to "שיקן", "Add App" to "לייג צו אַפּ",
            "All Apps" to "אַלע אַפּס", "Theme" to "טעמע", "Phone" to "טעלעפֿאָן", "Config" to "אָפּציעס",
        ),
        "ar" to mapOf(
            "Expand All" to "توسيع الكل", "Options" to "خيارات", "Language & Voice" to "اللغة والصوت",
            "SYSTEM CONFIGURATION" to "إعدادات النظام", "0. SYSTEMWIDE VISUAL THEMES & GLOBAL FONTS" to "0. السمات والخطوط العامة",
            "COGNITIVE CORE // SENTIA MIND & USER STATE" to "النواة الإدراكية // سينتيا والمستخدم", "Core ON" to "النواة تعمل", "Core OFF" to "النواة متوقفة", "All Domains" to "كل المجالات",
            "POTOS Biometric Visor" to "منظار POTOS الحيوي", "Media Player" to "مشغل الوسائط", "Play" to "تشغيل",
            "Pause" to "إيقاف مؤقت", "Search" to "بحث", "Send" to "إرسال", "Add App" to "إضافة تطبيق", "All Apps" to "كل التطبيقات",
            "Theme" to "السمة", "Phone" to "الهاتف", "Config" to "الإعدادات",
        ),
        "ja" to mapOf(
            "Expand All" to "すべて展開", "Compact Cards" to "折りたたむ", "Options" to "オプション",
            "SYSTEM CONFIGURATION" to "システム設定", "0. SYSTEMWIDE VISUAL THEMES & GLOBAL FONTS" to "0. テーマと全体フォント",
            "COGNITIVE CORE // SENTIA MIND & USER STATE" to "認知コア // センティアと状態", "Core ON" to "コア稼働", "Core OFF" to "コア停止", "All Domains" to "全領域",
            "Language & Voice" to "言語と音声", "POTOS Biometric Visor" to "POTOS 生体バイザー", "Credits" to "クレジット",
            "Media Player" to "メディア再生", "MIDI Studio" to "MIDIスタジオ", "Play" to "再生", "Pause" to "一時停止",
            "Search" to "検索", "Clear" to "消去", "Send" to "送信", "Add App" to "アプリ追加", "All Apps" to "全アプリ",
            "Theme" to "テーマ", "Phone" to "電話", "Config" to "設定",
        ),
        "ko" to mapOf(
            "Expand All" to "모두 펼치기", "Options" to "옵션", "Language & Voice" to "언어 및 음성",
            "SYSTEM CONFIGURATION" to "시스템 설정", "0. SYSTEMWIDE VISUAL THEMES & GLOBAL FONTS" to "0. 테마 및 전역 글꼴",
            "COGNITIVE CORE // SENTIA MIND & USER STATE" to "인지 코어 // 센티아 및 사용자", "Core ON" to "코어 ON", "Core OFF" to "코어 OFF", "All Domains" to "모든 영역",
            "POTOS Biometric Visor" to "POTOS 생체 바이저", "Media Player" to "미디어 플레이어", "Play" to "재생",
            "Pause" to "일시정지", "Search" to "검색", "Send" to "보내기", "Add App" to "앱 추가", "All Apps" to "모든 앱",
            "Theme" to "테마", "Phone" to "전화", "Config" to "설정",
        ),
        "zh-CN" to mapOf(
            "Expand All" to "全部展开", "Options" to "选项", "Language & Voice" to "语言与语音",
            "SYSTEM CONFIGURATION" to "系统配置", "0. SYSTEMWIDE VISUAL THEMES & GLOBAL FONTS" to "0. 全局主题与字体",
            "COGNITIVE CORE // SENTIA MIND & USER STATE" to "认知核心 // 森蒂亚与用户状态", "Core ON" to "核心开", "Core OFF" to "核心关", "All Domains" to "所有域",
            "POTOS Biometric Visor" to "POTOS 生物护目镜", "Media Player" to "媒体播放器", "Play" to "播放",
            "Pause" to "暂停", "Search" to "搜索", "Send" to "发送", "Add App" to "添加应用", "All Apps" to "所有应用",
            "Theme" to "主题", "Phone" to "电话", "Config" to "设置",
        ),
        "ru" to mapOf(
            "Expand All" to "Развернуть все", "Options" to "Опции", "Language & Voice" to "Язык и голос",
            "SYSTEM CONFIGURATION" to "КОНФИГУРАЦИЯ СИСТЕМЫ", "0. SYSTEMWIDE VISUAL THEMES & GLOBAL FONTS" to "0. ТЕМЫ И ШРИФТЫ",
            "COGNITIVE CORE // SENTIA MIND & USER STATE" to "КОГНИТИВНОЕ ЯДРО // СЕНТИЯ И ПОЛЬЗОВАТЕЛЬ", "Core ON" to "Ядро ВКЛ", "Core OFF" to "Ядро ВЫКЛ", "All Domains" to "Все разделы",
            "POTOS Biometric Visor" to "Биовизор POTOS", "Media Player" to "Медиаплеер", "Play" to "Играть",
            "Pause" to "Пауза", "Search" to "Поиск", "Send" to "Отправить", "Add App" to "Добавить", "All Apps" to "Все прил.",
            "Theme" to "Тема", "Phone" to "Тел", "Config" to "Настр",
        ),
        "uk" to mapOf("Options" to "Опції", "Language & Voice" to "Мова та голос", "Play" to "Грати", "Search" to "Пошук", "Config" to "Налаш"),
        "el" to mapOf("Options" to "Επιλογές", "Language & Voice" to "Γλώσσα & Φωνή", "Play" to "Αναπαρ.", "Search" to "Αναζήτηση", "Config" to "Ρυθμίσεις"),
        "nl" to mapOf("Options" to "Opties", "Language & Voice" to "Taal & Stem", "Play" to "Afspelen", "Search" to "Zoeken", "Config" to "Config"),
        "pl" to mapOf("Options" to "Opcje", "Language & Voice" to "Język i głos", "Play" to "Odtwórz", "Search" to "Szukaj", "Config" to "Konfig"),
        "sv" to mapOf("Options" to "Alternativ", "Language & Voice" to "Språk & Röst", "Play" to "Spela", "Search" to "Sök", "Config" to "Konfig"),
        "cs" to mapOf("Options" to "Možnosti", "Language & Voice" to "Jazyk a hlas", "Play" to "Přehrát", "Search" to "Hledat", "Config" to "Konfig"),
        "ro" to mapOf("Options" to "Opțiuni", "Language & Voice" to "Limbă și voce", "Play" to "Redă", "Search" to "Căutare", "Config" to "Config"),
        "hu" to mapOf("Options" to "Opciók", "Language & Voice" to "Nyelv és hang", "Play" to "Lejátszás", "Search" to "Keresés", "Config" to "Konfig"),
        "nb" to mapOf("Options" to "Valg", "Language & Voice" to "Språk og stemme", "Play" to "Spill", "Search" to "Søk", "Config" to "Konfig"),
        "fi" to mapOf("Options" to "Asetukset", "Language & Voice" to "Kieli ja ääni", "Play" to "Toista", "Search" to "Etsi", "Config" to "Asetus"),
    )

    private val LEADING_SYMBOL_PREFIX_RX = Regex("^([^\\p{L}\\p{N}]+)\\s*(.+)$")
    private val TRAILING_SYMBOL_SUFFIX_RX = Regex("^(.+?)\\s*([▾▴▸▾…]+)$")
    private val TRAILING_COUNT_OR_TAG_RX = Regex("^(.+?)\\s*(\\(\\d+\\)|\\[[^\\]]+\\])$")
    private val SECTION_PREFIX_BRACKET_RX = Regex("^(\\[[+-]\\])\\s+(.+?)\\s*(\\[[^\\]]+\\])?$")

    fun localizeNavTab(langCode: String, tabKey: String, englishFallback: String): String {
        val normKey = if (tabKey == "cfg") "config" else tabKey
        if (langCode == "en") return if (normKey == "config") "Config" else englishFallback
        return EXTRA_NAV_TRANSLATIONS[langCode]?.get(normKey) ?: englishFallback
    }

    fun localizeHomeCanvasLabel(context: Context?, rawLabel: String): String {
        val code = context?.let { SenviaLocaleManager.effectiveLanguageCode(it) } ?: "en"
        return localizeHomeCanvasLabelForCode(code, rawLabel)
    }

    fun localizeHomeCanvasLabelForCode(langCode: String, rawLabel: String): String {
        val normalizedRaw = if (rawLabel.equals("CFG", ignoreCase = true)) "CONFIG" else rawLabel
        if (langCode == "en") return normalizedRaw
        val map = HOME_CANVAS_LABELS[langCode]
        if (map != null) {
            map[normalizedRaw]?.let { return it }
            map[normalizedRaw.uppercase(Locale.US)]?.let { return it }
            if (normalizedRaw.contains("COGNITIVE CORE") || normalizedRaw.contains("3D HORIZON & ORIENTATION")) {
                var out = normalizedRaw
                map["COGNITIVE CORE"]?.let { out = out.replace("COGNITIVE CORE", it) }
                map["READY"]?.let { out = out.replace("READY", it) }
                map["3D HORIZON & ORIENTATION"]?.let { out = out.replace("3D HORIZON & ORIENTATION", it) }
                return adaptUiBrandTokens(out, langCode)
            }
        }
        return adaptUiBrandTokens(normalizedRaw, langCode)
    }

    fun translateUiText(langCode: String, rawText: String, baseExactDict: Map<String, String>? = null): String? {
        if (langCode == "en" || rawText.isBlank()) return null
        val pageMap = PAGE_UI_TRANSLATIONS[langCode]
        baseExactDict?.get(rawText)?.let { return it }
        pageMap?.get(rawText)?.let { return it }

        // Support leading emoji/glyph prefix & trailing caret suffix (e.g., "⚙ Config", "▾ Expand All", "Options ▾")
        var prefix = ""
        var suffix = ""
        var core = rawText.trim()
        LEADING_SYMBOL_PREFIX_RX.matchEntire(core)?.let { m ->
            prefix = m.groupValues[1].trimEnd() + " "
            core = m.groupValues[2].trim()
        }
        TRAILING_SYMBOL_SUFFIX_RX.matchEntire(core)?.let { m ->
            core = m.groupValues[1].trim()
            suffix = " " + m.groupValues[2].trimStart()
        }
        // Preserve dynamic trailing counts/brackets & " // " headers (e.g., "All Domains (13)", "SYSTEM CONFIGURATION // ...")
        if (core.startsWith("SYSTEM CONFIGURATION // ")) {
            val base = baseExactDict?.get("SYSTEM CONFIGURATION") ?: pageMap?.get("SYSTEM CONFIGURATION")
            if (base != null) {
                return "$prefix$base // ${core.removePrefix("SYSTEM CONFIGURATION // ")}$suffix"
            }
        }
        SECTION_PREFIX_BRACKET_RX.matchEntire(core)?.let { m ->
            val marker = m.groupValues[1]
            val body = m.groupValues[2].trim()
            val tail = m.groupValues[3]
            val innerBody = baseExactDict?.get(body) ?: pageMap?.get(body)
            if (innerBody != null) {
                val tailTx = if (tail.startsWith("[") && tail.endsWith("]")) {
                    val tk = tail.substring(1, tail.length - 1).trim()
                    " [" + (baseExactDict?.get(tk) ?: pageMap?.get(tk) ?: tk) + "]"
                } else ""
                return "$prefix$marker $innerBody$tailTx$suffix"
            }
        }
        TRAILING_COUNT_OR_TAG_RX.matchEntire(core)?.let { m ->
            val body = m.groupValues[1].trim()
            val tail = m.groupValues[2]
            val innerBody = baseExactDict?.get(body) ?: pageMap?.get(body)
            if (innerBody != null) return "$prefix$innerBody $tail$suffix"
        }
        if (core != rawText.trim()) {
            val inner = baseExactDict?.get(core) ?: pageMap?.get(core)
            if (inner != null) return "$prefix$inner$suffix"
        }
        // Adapt brand tokens in longer UI headers for non-Latin scripts
        val adapted = adaptUiBrandTokens(rawText, langCode, contextualGlossMode = false)
        return if (adapted != rawText) adapted else null
    }
}
