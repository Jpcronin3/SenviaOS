package com.senvia.workspace.config

import com.senvia.workspace.ui.SenviaSafeUi
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import java.util.Locale

/**
 * Unified Human Language & Regional Locale Manager for SenviaOS.
 *
 * Drives:
 * 1. App UI localization (`WorkspaceNavBar`, section headers, buttons, status badges, and RTL layout for Arabic `ar`).
 * 2. Multi-language Google TTS (`com.google.android.tts`) voice resolution & localized diagnostic speech phrases.
 * 3. Multi-language Tesseract OCR (`tessdata_fast`) traineddata codes (`eng`, `spa`, `fra`, `deu`, `por`, `ita`,
 *    `jpn`, `kor`, `chi_sim`, `chi_tra`, `ara`, `hin`, `rus`).
 * 4. Sentia AI system-prompt reply language & POSIX terminal `LANG` / `LC_ALL` UTF-8 environment.
 */
object SenviaLocaleManager {
    const val LANG_AUTO = "auto"
    private const val PREF_KEY_UI_LANGUAGE = "senvia_ui_language_code"
    private const val PREF_KEY_OCR_LANGUAGE = "senvia_ocr_tess_code"
    private const val PREF_KEY_OCR_BILINGUAL_ENG = "senvia_ocr_bilingual_eng"
    private const val TAG_ORIG_TEXT = 0x53454E4C
    private const val TAG_APPLIED_LOCALE = 0x53454E4D

    data class HumanLanguageSpec(
        val code: String,
        val bcp47Tag: String,
        val posixLocale: String,
        val nativeName: String,
        val englishName: String,
        val tesseractCode: String,
        val isRtl: Boolean,
        val ttsReadyGreeting: String,
        val sampleConsolePhrase: String,
        val sampleTelemetryPhrase: String,
        val sampleMechanicPhrase: String,
    ) {
        fun toLocale(): Locale = Locale.forLanguageTag(bcp47Tag)
    }

    val ALL_LANGUAGES: List<HumanLanguageSpec> = listOf(
        HumanLanguageSpec(
            code = "en",
            bcp47Tag = "en-US",
            posixLocale = "en_US.UTF-8",
            nativeName = "English",
            englishName = "English",
            tesseractCode = "eng",
            isRtl = false,
            ttsReadyGreeting = "English console voice active.",
            sampleConsolePhrase = "Good morning. All Senvia diagnostics are online and nominal.",
            sampleTelemetryPhrase = "Acoustic sensors online. Canopy coherence is locked and clear.",
            sampleMechanicPhrase = "Clutch release confirmed. Zero bearing whine detected on the shaft.",
        ),
        HumanLanguageSpec(
            code = "es",
            bcp47Tag = "es-ES",
            posixLocale = "es_ES.UTF-8",
            nativeName = "Español",
            englishName = "Spanish",
            tesseractCode = "spa",
            isRtl = false,
            ttsReadyGreeting = "Voz de consola en español activa.",
            sampleConsolePhrase = "Buenos días. Todos los diagnósticos de Senvia están en línea y nominales.",
            sampleTelemetryPhrase = "Sensores acústicos activos. Coherencia del sistema estable.",
            sampleMechanicPhrase = "Liberación de embrague confirmada. Sin zumbido de rodamientos.",
        ),
        HumanLanguageSpec(
            code = "fr",
            bcp47Tag = "fr-FR",
            posixLocale = "fr_FR.UTF-8",
            nativeName = "Français",
            englishName = "French",
            tesseractCode = "fra",
            isRtl = false,
            ttsReadyGreeting = "Voix de console française active.",
            sampleConsolePhrase = "Bonjour. Tous les diagnostics Senvia sont en ligne et nominaux.",
            sampleTelemetryPhrase = "Capteurs acoustiques en ligne. Cohérence du système verrouillée.",
            sampleMechanicPhrase = "Relâchement d'embrayage confirmé. Aucun sifflement de roulement détecté.",
        ),
        HumanLanguageSpec(
            code = "de",
            bcp47Tag = "de-DE",
            posixLocale = "de_DE.UTF-8",
            nativeName = "Deutsch",
            englishName = "German",
            tesseractCode = "deu",
            isRtl = false,
            ttsReadyGreeting = "Deutsche Konsolenstimme aktiv.",
            sampleConsolePhrase = "Guten Morgen. Alle Senvia-Diagnosen sind online und im Normalbereich.",
            sampleTelemetryPhrase = "Akustiksensoren aktiv. Systemkohärenz stabil verriegelt.",
            sampleMechanicPhrase = "Kupplungsausrückung bestätigt. Kein Lagergeräusch an der Welle erkannt.",
        ),
        HumanLanguageSpec(
            code = "pt",
            bcp47Tag = "pt-BR",
            posixLocale = "pt_BR.UTF-8",
            nativeName = "Português",
            englishName = "Portuguese",
            tesseractCode = "por",
            isRtl = false,
            ttsReadyGreeting = "Voz do console em português ativa.",
            sampleConsolePhrase = "Bom dia. Todos os diagnósticos do Senvia estão online e nominais.",
            sampleTelemetryPhrase = "Sensores acústicos online. Coerência do painel estabilizada.",
            sampleMechanicPhrase = "Acionamento da embreagem confirmado. Zero ruído de rolamento no eixo.",
        ),
        HumanLanguageSpec(
            code = "it",
            bcp47Tag = "it-IT",
            posixLocale = "it_IT.UTF-8",
            nativeName = "Italiano",
            englishName = "Italian",
            tesseractCode = "ita",
            isRtl = false,
            ttsReadyGreeting = "Voce della console in italiano attiva.",
            sampleConsolePhrase = "Buongiorno. Tutti i sistemi diagnostici Senvia sono online e nominali.",
            sampleTelemetryPhrase = "Sensori acustici attivi. Coerenza della piattaforma bloccata.",
            sampleMechanicPhrase = "Rilascio frizione confermato. Nessun sibilo dei cuscinetti rilevato.",
        ),
        HumanLanguageSpec(
            code = "ja",
            bcp47Tag = "ja-JP",
            posixLocale = "ja_JP.UTF-8",
            nativeName = "日本語",
            englishName = "Japanese",
            tesseractCode = "jpn",
            isRtl = false,
            ttsReadyGreeting = "日本語コンソール音声が有効になりました。",
            sampleConsolePhrase = "おはようございます。Senviaの全診断システムは正常に稼働しています。",
            sampleTelemetryPhrase = "音響センサー稼働中。キャノピーのコヒーレンスは安定しています。",
            sampleMechanicPhrase = "クラッチ解放を確認。シャフトのベアリング異音は検出されません。",
        ),
        HumanLanguageSpec(
            code = "ko",
            bcp47Tag = "ko-KR",
            posixLocale = "ko_KR.UTF-8",
            nativeName = "한국어",
            englishName = "Korean",
            tesseractCode = "kor",
            isRtl = false,
            ttsReadyGreeting = "한국어 콘솔 음성이 활성화되었습니다.",
            sampleConsolePhrase = "좋은 아침입니다. 모든 Senvia 진단 시스템이 정상 작동 중입니다.",
            sampleTelemetryPhrase = "음향 센서 온라인. 시스템 일관성이 안정적으로 잠겼습니다.",
            sampleMechanicPhrase = "클러치 해제 확인됨. 축 베어링 소음이 감지되지 않았습니다.",
        ),
        HumanLanguageSpec(
            code = "zh-CN",
            bcp47Tag = "zh-CN",
            posixLocale = "zh_CN.UTF-8",
            nativeName = "简体中文",
            englishName = "Chinese (Simplified)",
            tesseractCode = "chi_sim",
            isRtl = false,
            ttsReadyGreeting = "简体中文控制台语音已启用。",
            sampleConsolePhrase = "早上好。所有 Senvia 诊断系统均在线且运行正常。",
            sampleTelemetryPhrase = "声学传感器已上线，系统相干性已稳定锁定。",
            sampleMechanicPhrase = "离合器释放已确认，传动轴未检测到轴承异响。",
        ),
        HumanLanguageSpec(
            code = "zh-TW",
            bcp47Tag = "zh-TW",
            posixLocale = "zh_TW.UTF-8",
            nativeName = "繁體中文",
            englishName = "Chinese (Traditional)",
            tesseractCode = "chi_tra",
            isRtl = false,
            ttsReadyGreeting = "繁體中文控制台語音已啟用。",
            sampleConsolePhrase = "早安。所有 Senvia 診斷系統皆在線且運作正常。",
            sampleTelemetryPhrase = "聲學感測器已上線，系統相干性已穩定鎖定。",
            sampleMechanicPhrase = "離合器釋放已確認，傳動軸未偵測到軸承異音。",
        ),
        HumanLanguageSpec(
            code = "ar",
            bcp47Tag = "ar-SA",
            posixLocale = "ar_SA.UTF-8",
            nativeName = "العربية",
            englishName = "Arabic",
            tesseractCode = "ara",
            isRtl = true,
            ttsReadyGreeting = "تم تفعيل الصوت العربي لوحدة التحكم.",
            sampleConsolePhrase = "صباح الخير. جميع أنظمة تشخيص Senvia متصلة وتعمل بشكل طبيعي.",
            sampleTelemetryPhrase = "أجهزة الاستشعار الصوتية متصلة واستقرار النظام مؤكد.",
            sampleMechanicPhrase = "تم تأكيد فصل القابض دون رصد أي ضجيج في المحامل.",
        ),
        HumanLanguageSpec(
            code = "hi",
            bcp47Tag = "hi-IN",
            posixLocale = "hi_IN.UTF-8",
            nativeName = "हिन्दी",
            englishName = "Hindi",
            tesseractCode = "hin",
            isRtl = false,
            ttsReadyGreeting = "हिन्दी कंसोल वॉइस सक्रिय है।",
            sampleConsolePhrase = "सुप्रभात। सभी Senvia डायग्नोस्टिक सिस्टम ऑनलाइन और सामान्य हैं।",
            sampleTelemetryPhrase = "ध्वनिक सेंसर ऑनलाइन हैं और सिस्टम स्थिरता लॉक है।",
            sampleMechanicPhrase = "क्लच रिलीज़ की पुष्टि हुई। शाफ्ट बेयरिंग में कोई असामान्य आवाज़ नहीं है।",
        ),
        HumanLanguageSpec(
            code = "ru",
            bcp47Tag = "ru-RU",
            posixLocale = "ru_RU.UTF-8",
            nativeName = "Русский",
            englishName = "Russian",
            tesseractCode = "rus",
            isRtl = false,
            ttsReadyGreeting = "Русский голос консоли активирован.",
            sampleConsolePhrase = "Доброе утро. Все системы диагностики Senvia в сети и работают штатно.",
            sampleTelemetryPhrase = "Акустические датчики активны. Когерентность контура стабилизирована.",
            sampleMechanicPhrase = "Выжим сцепления подтвержден. Шум подшипников на валу отсутствует.",
        ),
        HumanLanguageSpec(
            code = "he",
            bcp47Tag = "he-IL",
            posixLocale = "he_IL.UTF-8",
            nativeName = "עברית",
            englishName = "Hebrew",
            tesseractCode = "heb",
            isRtl = true,
            ttsReadyGreeting = "קול המסוף בעברית פעיל.",
            sampleConsolePhrase = "בוקר טוב. כל מערכות האבחון של Senvia מחוברות ותקינות.",
            sampleTelemetryPhrase = "החיישנים האקוסטיים פעילים ויציבות המערכת נעולה.",
            sampleMechanicPhrase = "שחרור המצמד אושר. לא זוהה רעש מיסבים בציר.",
        ),
        HumanLanguageSpec(
            code = "yi",
            bcp47Tag = "yi-001",
            posixLocale = "yi_US.UTF-8",
            nativeName = "ייִדיש",
            englishName = "Yiddish",
            tesseractCode = "yid",
            isRtl = true,
            ttsReadyGreeting = "די ייִדישע קאָנסאָל־שטים איז אַקטיוו.",
            sampleConsolePhrase = "גוט מאָרגן. אַלע דיאַגנאָסטיק־סיסטעמען פֿון Senvia זענען אָנליין.",
            sampleTelemetryPhrase = "אַקוסטישע סענסאָרן זענען אַקטיוו און סטאַביל.",
            sampleMechanicPhrase = "דער קופּלונג איז באַשטעטיקט אָן קיין לאַגער־גערויש.",
        ),
        HumanLanguageSpec(
            code = "th",
            bcp47Tag = "th-TH",
            posixLocale = "th_TH.UTF-8",
            nativeName = "ไทย",
            englishName = "Thai",
            tesseractCode = "tha",
            isRtl = false,
            ttsReadyGreeting = "เปิดใช้งานเสียงคอนโซลภาษาไทยแล้ว",
            sampleConsolePhrase = "สวัสดีตอนเช้า ระบบวินิจฉัย Senvia ทั้งหมดออนไลน์และปกติ",
            sampleTelemetryPhrase = "เซ็นเซอร์เสียงทำงานอยู่ ระบบเสถียร",
            sampleMechanicPhrase = "ยืนยันการปล่อยคลัตช์ ไม่พบเสียงลูกปืนเพลา",
        ),
        HumanLanguageSpec(
            code = "vi",
            bcp47Tag = "vi-VN",
            posixLocale = "vi_VN.UTF-8",
            nativeName = "Tiếng Việt",
            englishName = "Vietnamese",
            tesseractCode = "vie",
            isRtl = false,
            ttsReadyGreeting = "Giọng nói bảng điều khiển tiếng Việt đã sẵn sàng.",
            sampleConsolePhrase = "Chào buổi sáng. Mọi chẩn đoán Senvia đều trực tuyến và ổn định.",
            sampleTelemetryPhrase = "Cảm biến âm thanh hoạt động. Hệ thống ổn định.",
            sampleMechanicPhrase = "Đã xác nhận nhả ly hợp. Không phát hiện tiếng ồn ổ trục.",
        ),
        HumanLanguageSpec(
            code = "fil",
            bcp47Tag = "fil-PH",
            posixLocale = "fil_PH.UTF-8",
            nativeName = "Filipino",
            englishName = "Filipino (Tagalog)",
            tesseractCode = "fil",
            isRtl = false,
            ttsReadyGreeting = "Aktibo na ang boses ng konsol sa Filipino.",
            sampleConsolePhrase = "Magandang umaga. Online at maayos ang lahat ng pagsusuri ng Senvia.",
            sampleTelemetryPhrase = "Aktibo ang mga acoustic sensor. Matatag ang sistema.",
            sampleMechanicPhrase = "Nakumpirma ang clutch release. Walang ingay ng bearing sa shaft.",
        ),
        HumanLanguageSpec(
            code = "sw",
            bcp47Tag = "sw-KE",
            posixLocale = "sw_KE.UTF-8",
            nativeName = "Kiswahili",
            englishName = "Swahili",
            tesseractCode = "swa",
            isRtl = false,
            ttsReadyGreeting = "Sauti ya Kiswahili ya kiweko imewashwa.",
            sampleConsolePhrase = "Habari za asubuhi. Mifumo yote ya uchunguzi ya Senvia iko mtandaoni.",
            sampleTelemetryPhrase = "Vihisi vya sauti vinafanya kazi. Mfumo uko thabiti.",
            sampleMechanicPhrase = "Kuchia kwa klachi kumethibitishwa. Hakuna kelele ya fani.",
        ),
        HumanLanguageSpec(
            code = "am",
            bcp47Tag = "am-ET",
            posixLocale = "am_ET.UTF-8",
            nativeName = "አማርኛ",
            englishName = "Amharic",
            tesseractCode = "amh",
            isRtl = false,
            ttsReadyGreeting = "የአማርኛ ኮንሶል ድምጽ ነቅቷል።",
            sampleConsolePhrase = "እንደምን አደሩ። ሁሉም የSenvia ምርመራ ስርዓቶች በመስመር ላይ ናቸው።",
            sampleTelemetryPhrase = "የድምፅ ዳሳሾች ንቁ ናቸው። ስርዓቱ የተረጋጋ ነው።",
            sampleMechanicPhrase = "የክላች መልቀቅ ተረጋግጧል። የቤሪንግ ድምፅ አልተገኘም።",
        ),
        HumanLanguageSpec(
            code = "yo",
            bcp47Tag = "yo-NG",
            posixLocale = "yo_NG.UTF-8",
            nativeName = "Yorùbá",
            englishName = "Yoruba",
            tesseractCode = "yor",
            isRtl = false,
            ttsReadyGreeting = "Ohùn kóńsólù Yorùbá ti ṣiṣẹ́.",
            sampleConsolePhrase = "Ẹ káàárọ̀. Gbogbo ètò àyẹ̀wò Senvia wà lórí ayélujára.",
            sampleTelemetryPhrase = "Àwọn sensọ ohùn ń ṣiṣẹ́ dáadáa.",
            sampleMechanicPhrase = "Ìtúsílẹ̀ klọ́ọ̀ṣì ti fìdí múlẹ̀. Kò sí ariwo béérìngì.",
        ),
        HumanLanguageSpec(
            code = "zu",
            bcp47Tag = "zu-ZA",
            posixLocale = "zu_ZA.UTF-8",
            nativeName = "isiZulu",
            englishName = "Zulu",
            tesseractCode = "zul",
            isRtl = false,
            ttsReadyGreeting = "Izwi lesiZulu lekhonsoli livuliwe.",
            sampleConsolePhrase = "Sawubona. Zonke izinhlelo zokuhlola ze-Senvia zisebenza kahle.",
            sampleTelemetryPhrase = "Izinzwa zomsindo ziyasebenza futhi uhlelo luzinzile.",
            sampleMechanicPhrase = "Ukudedelwa kwe-clutch kuqinisekisiwe. Akukho msindo we-bearing.",
        ),
        HumanLanguageSpec(
            code = "ha",
            bcp47Tag = "ha-NG",
            posixLocale = "ha_NG.UTF-8",
            nativeName = "Hausa",
            englishName = "Hausa",
            tesseractCode = "hau",
            isRtl = false,
            ttsReadyGreeting = "An kunna muryar Hausa ta na'ura.",
            sampleConsolePhrase = "Barka da safiya. Dukkan tsarin gwajin Senvia suna kan layi.",
            sampleTelemetryPhrase = "Na'urorin jin sauti suna aiki lafiya.",
            sampleMechanicPhrase = "An tabbatar da sakin clutch ba tare da karar bearing ba.",
        ),
        HumanLanguageSpec(
            code = "nl",
            bcp47Tag = "nl-NL",
            posixLocale = "nl_NL.UTF-8",
            nativeName = "Nederlands",
            englishName = "Dutch",
            tesseractCode = "nld",
            isRtl = false,
            ttsReadyGreeting = "Nederlandse consolestem actief.",
            sampleConsolePhrase = "Goedemorgen. Alle Senvia-diagnoses zijn online en nominaal.",
            sampleTelemetryPhrase = "Akoestische sensoren actief. Systeemcoherentie is stabiel vergrendeld.",
            sampleMechanicPhrase = "Koppeling vrijgegeven. Geen lagergeluid op de as waargenomen.",
        ),
        HumanLanguageSpec(
            code = "pl",
            bcp47Tag = "pl-PL",
            posixLocale = "pl_PL.UTF-8",
            nativeName = "Polski",
            englishName = "Polish",
            tesseractCode = "pol",
            isRtl = false,
            ttsReadyGreeting = "Polski głos konsoli aktywny.",
            sampleConsolePhrase = "Dzień dobry. Wszystkie systemy diagnostyczne Senvia działają prawidłowo.",
            sampleTelemetryPhrase = "Czujniki akustyczne aktywne. Spójność systemu ustabilizowana.",
            sampleMechanicPhrase = "Rozłączenie sprzęgła potwierdzone. Brak szumu łożysk na wale.",
        ),
        HumanLanguageSpec(
            code = "el",
            bcp47Tag = "el-GR",
            posixLocale = "el_GR.UTF-8",
            nativeName = "Ελληνικά",
            englishName = "Greek",
            tesseractCode = "ell",
            isRtl = false,
            ttsReadyGreeting = "Η ελληνική φωνή κονσόλας είναι ενεργή.",
            sampleConsolePhrase = "Καλημέρα. Όλα τα διαγνωστικά συστήματα Senvia είναι ενεργά και κανονικά.",
            sampleTelemetryPhrase = "Οι ακουστικοί αισθητήρες είναι ενεργοί. Η συνοχή συστήματος είναι σταθερή.",
            sampleMechanicPhrase = "Η αποσύμπλεξη επιβεβαιώθηκε. Δεν εντοπίστηκε θόρυβος ρουλεμάν.",
        ),
        HumanLanguageSpec(
            code = "sv",
            bcp47Tag = "sv-SE",
            posixLocale = "sv_SE.UTF-8",
            nativeName = "Svenska",
            englishName = "Swedish",
            tesseractCode = "swe",
            isRtl = false,
            ttsReadyGreeting = "Svensk konsolröst aktiverad.",
            sampleConsolePhrase = "God morgon. Alla Senvia-diagnostiksystem är online och normala.",
            sampleTelemetryPhrase = "Akustiska sensorer aktiva. Systemkoherensen är stabil.",
            sampleMechanicPhrase = "Kopplingsfriktion frigjord. Inget lagerljud detekterat på axeln.",
        ),
        HumanLanguageSpec(
            code = "uk",
            bcp47Tag = "uk-UA",
            posixLocale = "uk_UA.UTF-8",
            nativeName = "Українська",
            englishName = "Ukrainian",
            tesseractCode = "ukr",
            isRtl = false,
            ttsReadyGreeting = "Український голос консолі активовано.",
            sampleConsolePhrase = "Доброго ранку. Усі системи діагностики Senvia працюють штатно.",
            sampleTelemetryPhrase = "Акустичні датчики активні. Когерентність системи стабільна.",
            sampleMechanicPhrase = "Вимкнення зчеплення підтверджено. Шуму підшипників на валу немає.",
        ),
        HumanLanguageSpec(
            code = "cs",
            bcp47Tag = "cs-CZ",
            posixLocale = "cs_CZ.UTF-8",
            nativeName = "Čeština",
            englishName = "Czech",
            tesseractCode = "ces",
            isRtl = false,
            ttsReadyGreeting = "Český hlas konzole je aktivní.",
            sampleConsolePhrase = "Dobré ráno. Všechny diagnostické systémy Senvia jsou online a v normě.",
            sampleTelemetryPhrase = "Akustické senzory aktivní. Koherence systému je stabilní.",
            sampleMechanicPhrase = "Vypnutí spojky potvrzeno. Na hřídeli není zjištěn hluk ložisek.",
        ),
        HumanLanguageSpec(
            code = "ro",
            bcp47Tag = "ro-RO",
            posixLocale = "ro_RO.UTF-8",
            nativeName = "Română",
            englishName = "Romanian",
            tesseractCode = "ron",
            isRtl = false,
            ttsReadyGreeting = "Vocea română a consolei este activă.",
            sampleConsolePhrase = "Bună dimineața. Toate sistemele de diagnoză Senvia sunt online și nominale.",
            sampleTelemetryPhrase = "Senzorii acustici sunt activi. Coerența sistemului este stabilă.",
            sampleMechanicPhrase = "Decuplarea ambreiajului confirmată. Fără zgomot de rulment pe arbore.",
        ),
        HumanLanguageSpec(
            code = "hu",
            bcp47Tag = "hu-HU",
            posixLocale = "hu_HU.UTF-8",
            nativeName = "Magyar",
            englishName = "Hungarian",
            tesseractCode = "hun",
            isRtl = false,
            ttsReadyGreeting = "Magyar konzolhang aktív.",
            sampleConsolePhrase = "Jó reggelt. Minden Senvia diagnosztikai rendszer online és névleges.",
            sampleTelemetryPhrase = "Az akusztikus érzékelők aktívak. A rendszer stabilan működik.",
            sampleMechanicPhrase = "Kuplungkioldás megerősítve. Nem észlelhető csapágyhang a tengelyen.",
        ),
        HumanLanguageSpec(
            code = "nb",
            bcp47Tag = "nb-NO",
            posixLocale = "nb_NO.UTF-8",
            nativeName = "Norsk Bokmål",
            englishName = "Norwegian",
            tesseractCode = "nor",
            isRtl = false,
            ttsReadyGreeting = "Norsk konsollstemme aktiv.",
            sampleConsolePhrase = "God morgen. Alle Senvia-diagnosesystemer er tilkoblet og normale.",
            sampleTelemetryPhrase = "Akustiske sensorer aktive. Systemkoherensen er stabil.",
            sampleMechanicPhrase = "Clutchfrigjøring bekreftet. Ingen lagerlyd oppdaget på akselen.",
        ),
        HumanLanguageSpec(
            code = "fi",
            bcp47Tag = "fi-FI",
            posixLocale = "fi_FI.UTF-8",
            nativeName = "Suomi",
            englishName = "Finnish",
            tesseractCode = "fin",
            isRtl = false,
            ttsReadyGreeting = "Suomenkielinen konsoliääni käytössä.",
            sampleConsolePhrase = "Hyvää huomenta. Kaikki Senvia-diagnostiikkajärjestelmät ovat linjalla ja kunnossa.",
            sampleTelemetryPhrase = "Akustiset anturit aktiivisia. Järjestelmän tila on vakaa.",
            sampleMechanicPhrase = "Kytkimen vapautus vahvistettu. Akselilla ei havaittu laakeriääntä.",
        ),
    )

    fun normalizeIsoCode(code: String): String = when (code.trim().lowercase(Locale.US)) {
        "iw", "heb" -> "he"
        "ji", "yid" -> "yi"
        "tl", "tgl", "tl-ph" -> "fil"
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
        else -> code.trim()
    }

    fun byCode(code: String?): HumanLanguageSpec? {
        val norm = normalizeIsoCode(code.orEmpty())
        if (norm.isEmpty()) return null
        return ALL_LANGUAGES.firstOrNull { it.code.equals(norm, ignoreCase = true) }
            ?: ALL_LANGUAGES.firstOrNull { it.bcp47Tag.equals(norm, ignoreCase = true) }
            ?: ALL_LANGUAGES.firstOrNull { it.tesseractCode.equals(norm, ignoreCase = true) }
    }

    fun byTesseractCode(tessCode: String): HumanLanguageSpec? =
        ALL_LANGUAGES.firstOrNull { it.tesseractCode.equals(tessCode.trim(), ignoreCase = true) }

    fun configuredLanguageSetting(context: Context): String {
        val raw = context.applicationContext
            .getSharedPreferences("senvia_ui_prefs", Context.MODE_PRIVATE)
            .getString(PREF_KEY_UI_LANGUAGE, LANG_AUTO)
            ?.trim()
            .orEmpty()
        if (raw.equals(LANG_AUTO, ignoreCase = true) || raw.isEmpty()) return LANG_AUTO
        return byCode(raw)?.code ?: LANG_AUTO
    }

    fun resolveSystemLocaleMatch(): HumanLanguageSpec {
        val sys = Locale.getDefault()
        val lang = normalizeIsoCode(sys.language).lowercase(Locale.US)
        val country = sys.country.uppercase(Locale.US)
        val script = sys.script.lowercase(Locale.US)
        if (lang == "zh") {
            return if (country in setOf("TW", "HK", "MO") || script == "hant") {
                byCode("zh-TW") ?: ALL_LANGUAGES.first()
            } else {
                byCode("zh-CN") ?: ALL_LANGUAGES.first()
            }
        }
        return ALL_LANGUAGES.firstOrNull { normalizeIsoCode(it.toLocale().language).lowercase(Locale.US) == lang }
            ?: ALL_LANGUAGES.first()
    }

    fun activeLanguageSpec(context: Context): HumanLanguageSpec {
        val cfg = configuredLanguageSetting(context)
        if (cfg == LANG_AUTO) return resolveSystemLocaleMatch()
        return byCode(cfg) ?: ALL_LANGUAGES.first()
    }

    fun effectiveLanguageCode(context: Context): String = activeLanguageSpec(context).code

    fun setConfiguredLanguage(context: Context, codeOrAuto: String) {
        val normalized = if (codeOrAuto.equals(LANG_AUTO, ignoreCase = true)) {
            LANG_AUTO
        } else {
            byCode(codeOrAuto)?.code ?: LANG_AUTO
        }
        val resolved = if (normalized == LANG_AUTO) resolveSystemLocaleMatch() else (byCode(normalized) ?: ALL_LANGUAGES.first())
        context.applicationContext
            .getSharedPreferences("senvia_ui_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_KEY_UI_LANGUAGE, normalized)
            .putString(PREF_KEY_OCR_LANGUAGE, resolved.tesseractCode)
            .putString("tts_explicit_voice_name", "")
            .apply()
    }

    fun preferredOcrTesseractCode(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences("senvia_ui_prefs", Context.MODE_PRIVATE)
        val stored = prefs.getString(PREF_KEY_OCR_LANGUAGE, "")?.trim().orEmpty()
        return byTesseractCode(stored)?.tesseractCode ?: activeLanguageSpec(context).tesseractCode
    }

    fun setPreferredOcrTesseractCode(context: Context, tessCode: String) {
        val valid = byTesseractCode(tessCode)?.tesseractCode ?: "eng"
        context.applicationContext
            .getSharedPreferences("senvia_ui_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_KEY_OCR_LANGUAGE, valid)
            .apply()
    }

    fun ocrBilingualWithEnglish(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences("senvia_ui_prefs", Context.MODE_PRIVATE)
            .getBoolean(PREF_KEY_OCR_BILINGUAL_ENG, true)

    fun setOcrBilingualWithEnglish(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences("senvia_ui_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PREF_KEY_OCR_BILINGUAL_ENG, enabled)
            .apply()
    }

    fun applyLocaleAndDirectionToActivity(activity: Activity) {
        val spec = activeLanguageSpec(activity)
        val decor = activity.window?.decorView
        val desiredDir = if (spec.isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        val prevTag = decor?.getTag(TAG_APPLIED_LOCALE) as? String
        if (prevTag != spec.bcp47Tag) {
            val loc = spec.toLocale()
            runCatching {
                val res = activity.resources
                val cfg = res.configuration
                val curLoc = if (cfg.locales.isEmpty) Locale.getDefault() else cfg.locales[0]
                if (!curLoc.toLanguageTag().equals(spec.bcp47Tag, ignoreCase = true)) {
                    cfg.setLocale(loc)
                    cfg.setLayoutDirection(loc)
                    @Suppress("DEPRECATION")
                    res.updateConfiguration(cfg, res.displayMetrics)
                }
            }
            decor?.setTag(TAG_APPLIED_LOCALE, spec.bcp47Tag)
        }
        if (decor != null && decor.layoutDirection != desiredDir) {
            decor.layoutDirection = desiredDir
        }
    }

    private val NAV_TRANSLATIONS: Map<String, Map<String, String>> = mapOf(
        "es" to mapOf("shell" to "Inicio", "keypad" to "Tel", "apps" to "Apps", "files" to "Archivos", "grove" to "Biblio", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Escudo", "config" to "Ajustes", "sims" to "Sims"),
        "fr" to mapOf("shell" to "Accueil", "keypad" to "Tél", "apps" to "Applis", "files" to "Fichiers", "grove" to "Biblio", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Garde", "config" to "Config", "sims" to "Sims"),
        "de" to mapOf("shell" to "Start", "keypad" to "Tel", "apps" to "Apps", "files" to "Dateien", "grove" to "Biblio", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Schutz", "config" to "Konfig", "sims" to "Sims"),
        "pt" to mapOf("shell" to "Início", "keypad" to "Tel", "apps" to "Apps", "files" to "Arquivos", "grove" to "Biblio", "terminal" to "Term", "webui" to "Sentia", "audio" to "Áudio", "firewall" to "Guarda", "config" to "Config", "sims" to "Sims"),
        "it" to mapOf("shell" to "Home", "keypad" to "Tel", "apps" to "App", "files" to "File", "grove" to "Biblio", "terminal" to "Term", "webui" to "Sentia", "audio" to "Audio", "firewall" to "Scudo", "config" to "Config", "sims" to "Sim"),
        "ja" to mapOf("shell" to "ホーム", "keypad" to "電話", "apps" to "アプリ", "files" to "ファイル", "grove" to "図書館", "terminal" to "端末", "webui" to "Sentia", "audio" to "音響", "firewall" to "防御", "config" to "設定", "sims" to "シミュ"),
        "ko" to mapOf("shell" to "홈", "keypad" to "전화", "apps" to "앱", "files" to "파일", "grove" to "도서관", "terminal" to "터미널", "webui" to "Sentia", "audio" to "오디오", "firewall" to "보안", "config" to "설정", "sims" to "시뮬"),
        "zh-CN" to mapOf("shell" to "主页", "keypad" to "电话", "apps" to "应用", "files" to "文件", "grove" to "图书馆", "terminal" to "终端", "webui" to "Sentia", "audio" to "声学", "firewall" to "守卫", "config" to "设置", "sims" to "模拟"),
        "zh-TW" to mapOf("shell" to "首頁", "keypad" to "電話", "apps" to "應用", "files" to "檔案", "grove" to "圖書館", "terminal" to "終端", "webui" to "Sentia", "audio" to "聲學", "firewall" to "守衛", "config" to "設定", "sims" to "模擬"),
        "ar" to mapOf("shell" to "الرئيسية", "keypad" to "الهاتف", "apps" to "التطبيقات", "files" to "الملفات", "grove" to "المكتبة", "terminal" to "الطرفية", "webui" to "Sentia", "audio" to "الصوت", "firewall" to "الحماية", "config" to "الإعدادات", "sims" to "محاكاة"),
        "hi" to mapOf("shell" to "होम", "keypad" to "फ़ोन", "apps" to "ऐप्स", "files" to "फ़ाइलें", "grove" to "पुस्तकालय", "terminal" to "टर्मिनल", "webui" to "Sentia", "audio" to "ऑडियो", "firewall" to "सुरक्षा", "config" to "सेटिंग", "sims" to "सिम"),
        "ru" to mapOf("shell" to "Дом", "keypad" to "Тел", "apps" to "Прил", "files" to "Файлы", "grove" to "Библ", "terminal" to "Терм", "webui" to "Sentia", "audio" to "Звук", "firewall" to "Защита", "config" to "Настр", "sims" to "Сим"),
        "he" to mapOf("shell" to "בית", "keypad" to "טלפון", "apps" to "יישומים", "files" to "קבצים", "grove" to "ספרייה", "terminal" to "מסוף", "webui" to "Sentia", "audio" to "שמע", "firewall" to "הגנה", "config" to "הגדרות", "sims" to "הדמיה"),
        "yi" to mapOf("shell" to "היים", "keypad" to "טעלעפֿאָן", "apps" to "אַפּס", "files" to "טעקעס", "grove" to "ביבליאָטעק", "terminal" to "טערמינאַל", "webui" to "Sentia", "audio" to "אַודיאָ", "firewall" to "שוץ", "config" to "אָפּציעס", "sims" to "סימול"),
        "th" to mapOf("shell" to "หน้าหลัก", "keypad" to "โทร", "apps" to "แอป", "files" to "ไฟล์", "grove" to "หอสมุด", "terminal" to "เทอร์ม", "webui" to "Sentia", "audio" to "เสียง", "firewall" to "ป้องกัน", "config" to "ตั้งค่า", "sims" to "จำลอง"),
        "vi" to mapOf("shell" to "Trang", "keypad" to "Thoại", "apps" to "Ứng dụng", "files" to "Tệp", "grove" to "Thư viện", "terminal" to "Term", "webui" to "Sentia", "audio" to "Âm thanh", "firewall" to "Bảo vệ", "config" to "Cài đặt", "sims" to "Mô phỏng"),
        "fil" to mapOf("shell" to "Tahanan", "keypad" to "Tel", "apps" to "Apps", "files" to "Fayl", "grove" to "Aklatan", "terminal" to "Term", "webui" to "Sentia", "audio" to "Tunog", "firewall" to "Bantay", "config" to "Ayos", "sims" to "Sim"),
        "sw" to mapOf("shell" to "Nyumbani", "keypad" to "Simu", "apps" to "App", "files" to "Faili", "grove" to "Maktaba", "terminal" to "Term", "webui" to "Sentia", "audio" to "Sauti", "firewall" to "Ulinzi", "config" to "Mipangilio", "sims" to "Uigaji"),
        "am" to mapOf("shell" to "መነሻ", "keypad" to "ስልክ", "apps" to "መተግበሪያ", "files" to "ፋይሎች", "grove" to "ቤተ-መጽሐፍ", "terminal" to "ተርሚናል", "webui" to "Sentia", "audio" to "ድምፅ", "firewall" to "ጥበቃ", "config" to "ቅንብር", "sims" to "ምስለሳ"),
        "yo" to mapOf("shell" to "Ilé", "keypad" to "Fóònù", "apps" to "Áàpù", "files" to "Fáìlì", "grove" to "Ìkàwé", "terminal" to "Term", "webui" to "Sentia", "audio" to "Ohùn", "firewall" to "Ààbò", "config" to "Ètò", "sims" to "Àfarawé"),
        "zu" to mapOf("shell" to "Ikhaya", "keypad" to "Ucingo", "apps" to "Izinhlelo", "files" to "Amafayela", "grove" to "Umtapo", "terminal" to "Term", "webui" to "Sentia", "audio" to "Umsindo", "firewall" to "Uvikelo", "config" to "Izilungiselelo", "sims" to "Ukulingisa"),
        "ha" to mapOf("shell" to "Gida", "keypad" to "Waya", "apps" to "Manhaja", "files" to "Fayil", "grove" to "Laburare", "terminal" to "Term", "webui" to "Sentia", "audio" to "Sauti", "firewall" to "Tsaro", "config" to "Saiti", "sims" to "Kwaikwayo"),
    )

    private val UI_EXACT_LABELS: Map<String, Map<String, String>> = mapOf(
        "es" to mapOf(
            "Save" to "Guardar", "Save As" to "Guardar como", "Close" to "Cerrar", "Cancel" to "Cancelar",
            "Approve" to "Aprobar", "Reject" to "Rechazar", "Approve All" to "Aprobar todo", "Reject All" to "Rechazar todo",
            "Refresh" to "Actualizar", "Edit" to "Editar", "Stop" to "Detener", "Save WAV" to "Guardar WAV",
            "Sessions" to "Sesiones", "+ New Chat" to "+ Nuevo chat", "Intro Script" to "Guion inicial",
            "SPLIT VIEW" to "VISTA DIVIDIDA", "BROWSER ONLY" to "SOLO ARCHIVOS", "EDITOR ONLY" to "SOLO EDITOR",
            "Run in Term" to "Ejecutar en Term", "Find" to "Buscar", "Revert" to "Revertir",
            "Listen (Live Mic)" to "Escuchar (Mic en vivo)", "Stop Listen" to "Detener escucha",
            "Male Voice" to "Voz masculina", "Female Voice" to "Voz femenina",
            "0. SYSTEMWIDE VISUAL THEMES" to "0. TEMAS VISUALES DEL SISTEMA",
            "1. DYNAMIC TYPOGRAPHY & FONTS" to "1. TIPOGRAFÍA DINÁMICA Y FUENTES",
            "2. CANOPY SURFACE & FRAME PACING" to "2. SUPERFICIE CANOPY Y FPS",
            "3. BATTERY THERMAL & 3D GEOSPATIAL CUBE" to "3. BATERÍA Y CUBO 3D HORIZONTE",
            "4. SENTIA LLM RUNTIME & MAINTENANCE" to "4. MOTOR SENTIA LLM Y MANTENIMIENTO",
        ),
        "fr" to mapOf(
            "Save" to "Enregistrer", "Save As" to "Enregistrer sous", "Close" to "Fermer", "Cancel" to "Annuler",
            "Approve" to "Approuver", "Reject" to "Rejeter", "Approve All" to "Tout approuver", "Reject All" to "Tout rejeter",
            "Refresh" to "Actualiser", "Edit" to "Modifier", "Stop" to "Arrêter", "Save WAV" to "Sauver WAV",
            "Sessions" to "Sessions", "+ New Chat" to "+ Nouveau chat", "Intro Script" to "Script d'intro",
            "SPLIT VIEW" to "VUE SCINDÉE", "BROWSER ONLY" to "FICHIERS SEULS", "EDITOR ONLY" to "ÉDITEUR SEUL",
            "Run in Term" to "Lancer dans Term", "Find" to "Chercher", "Revert" to "Rétablir",
            "Listen (Live Mic)" to "Écouter (Micro)", "Stop Listen" to "Arrêter l'écoute",
            "Male Voice" to "Voix masculine", "Female Voice" to "Voix féminine",
            "0. SYSTEMWIDE VISUAL THEMES" to "0. THÈMES VISUELS DU SYSTÈME",
            "1. DYNAMIC TYPOGRAPHY & FONTS" to "1. TYPOGRAPHIE ET POLICES",
        ),
        "de" to mapOf(
            "Save" to "Speichern", "Save As" to "Speichern unter", "Close" to "Schließen", "Cancel" to "Abbrechen",
            "Approve" to "Erlauben", "Reject" to "Blockieren", "Approve All" to "Alle erlauben", "Reject All" to "Alle blockieren",
            "Refresh" to "Aktualisieren", "Edit" to "Bearbeiten", "Stop" to "Stopp", "Save WAV" to "WAV speichern",
            "Sessions" to "Sitzungen", "+ New Chat" to "+ Neuer Chat", "Intro Script" to "Intro-Skript",
            "SPLIT VIEW" to "GETEILTE ANSICHT", "BROWSER ONLY" to "NUR DATEIEN", "EDITOR ONLY" to "NUR EDITOR",
            "Run in Term" to "Im Term starten", "Find" to "Suchen", "Revert" to "Zurücksetzen",
            "Listen (Live Mic)" to "Hören (Live-Mikro)", "Stop Listen" to "Hören stoppen",
            "Male Voice" to "Männliche Stimme", "Female Voice" to "Weibliche Stimme",
            "0. SYSTEMWIDE VISUAL THEMES" to "0. SYSTEMWEITE FARBTHEMEN",
            "1. DYNAMIC TYPOGRAPHY & FONTS" to "1. DYNAMISCHE SCHRIFTARTEN",
        ),
        "pt" to mapOf(
            "Save" to "Salvar", "Save As" to "Salvar como", "Close" to "Fechar", "Cancel" to "Cancelar",
            "Approve" to "Aprovar", "Reject" to "Rejeitar", "Approve All" to "Aprovar tudo", "Reject All" to "Rejeitar tudo",
            "Refresh" to "Atualizar", "Edit" to "Editar", "Stop" to "Parar", "Save WAV" to "Salvar WAV",
            "Sessions" to "Sessões", "+ New Chat" to "+ Novo chat", "SPLIT VIEW" to "VISTA DIVIDIDA",
            "Run in Term" to "Executar no Term", "Listen (Live Mic)" to "Ouvir (Microfone)",
            "Male Voice" to "Voz masculina", "Female Voice" to "Voz feminina",
        ),
        "it" to mapOf(
            "Save" to "Salva", "Save As" to "Salva come", "Close" to "Chiudi", "Cancel" to "Annulla",
            "Approve" to "Approva", "Reject" to "Rifiuta", "Approve All" to "Approva tutto", "Reject All" to "Rifiuta tutto",
            "Refresh" to "Aggiorna", "Edit" to "Modifica", "Stop" to "Ferma", "Save WAV" to "Salva WAV",
            "Sessions" to "Sessioni", "+ New Chat" to "+ Nuova chat", "SPLIT VIEW" to "VISTA DIVISA",
            "Run in Term" to "Esegui in Term", "Listen (Live Mic)" to "Ascolta (Microfono)",
            "Male Voice" to "Voce maschile", "Female Voice" to "Voce femminile",
        ),
        "ja" to mapOf(
            "Save" to "保存", "Save As" to "別名で保存", "Close" to "閉じる", "Cancel" to "キャンセル",
            "Approve" to "許可", "Reject" to "拒否", "Approve All" to "すべて許可", "Reject All" to "すべて拒否",
            "Refresh" to "更新", "Edit" to "編集", "Stop" to "停止", "Save WAV" to "WAV保存",
            "Sessions" to "履歴", "+ New Chat" to "+ 新規対話", "Intro Script" to "導入スクリプト",
            "SPLIT VIEW" to "分割表示", "BROWSER ONLY" to "一覧のみ", "EDITOR ONLY" to "エディタのみ",
            "Run in Term" to "端末で実行", "Find" to "検索", "Revert" to "元に戻す",
            "Listen (Live Mic)" to "マイク聴取開始", "Stop Listen" to "聴取停止",
            "Male Voice" to "男性音声", "Female Voice" to "女性音声",
            "0. SYSTEMWIDE VISUAL THEMES" to "0. システムビジュアルテーマ",
            "1. DYNAMIC TYPOGRAPHY & FONTS" to "1. フォント・文字サイズ設定",
        ),
        "ko" to mapOf(
            "Save" to "저장", "Save As" to "다른 이름으로 저장", "Close" to "닫기", "Cancel" to "취소",
            "Approve" to "승인", "Reject" to "차단", "Approve All" to "모두 승인", "Reject All" to "모두 차단",
            "Refresh" to "새로고침", "Edit" to "편집", "Stop" to "정지", "Save WAV" to "WAV 저장",
            "Sessions" to "세션", "+ New Chat" to "+ 새 대화", "SPLIT VIEW" to "분할 보기",
            "Run in Term" to "터미널 실행", "Listen (Live Mic)" to "마이크 듣기", "Stop Listen" to "듣기 중지",
            "Male Voice" to "남성 음성", "Female Voice" to "여성 음성",
            "0. SYSTEMWIDE VISUAL THEMES" to "0. 시스템 시각 테마",
            "1. DYNAMIC TYPOGRAPHY & FONTS" to "1. 동적 글꼴 및 크기",
            "2. CANOPY SURFACE & FRAME PACING" to "2. 캐노피 화면 및 FPS",
        ),
        "zh-CN" to mapOf(
            "Save" to "保存", "Save As" to "另存为", "Close" to "关闭", "Cancel" to "取消",
            "Approve" to "允许", "Reject" to "拒绝", "Approve All" to "全部允许", "Reject All" to "全部拒绝",
            "Refresh" to "刷新", "Edit" to "编辑", "Stop" to "停止", "Save WAV" to "保存 WAV",
            "Sessions" to "会话", "+ New Chat" to "+ 新对话", "Intro Script" to "引导脚本",
            "SPLIT VIEW" to "分屏视图", "BROWSER ONLY" to "仅文件浏览", "EDITOR ONLY" to "仅编辑器",
            "Run in Term" to "在终端运行", "Find" to "查找", "Revert" to "还原",
            "Listen (Live Mic)" to "开始监听 (麦克风)", "Stop Listen" to "停止监听",
            "Male Voice" to "男声", "Female Voice" to "女声",
            "0. SYSTEMWIDE VISUAL THEMES" to "0. 全局视觉主题",
            "1. DYNAMIC TYPOGRAPHY & FONTS" to "1. 动态字体与缩放",
        ),
        "zh-TW" to mapOf(
            "Save" to "儲存", "Save As" to "另存新檔", "Close" to "關閉", "Cancel" to "取消",
            "Approve" to "允許", "Reject" to "拒絕", "Approve All" to "全部允許", "Reject All" to "全部拒絕",
            "Refresh" to "重新整理", "Edit" to "編輯", "Stop" to "停止", "Save WAV" to "儲存 WAV",
            "Sessions" to "對話紀錄", "+ New Chat" to "+ 新對話", "SPLIT VIEW" to "分割檢視",
            "Run in Term" to "在終端機執行", "Listen (Live Mic)" to "開始監聽 (麥克風)", "Stop Listen" to "停止監聽",
            "Male Voice" to "男聲", "Female Voice" to "女聲",
        ),
        "ar" to mapOf(
            "Save" to "حفظ", "Save As" to "حفظ باسم", "Close" to "إغلاق", "Cancel" to "إلغاء",
            "Approve" to "سماح", "Reject" to "رفض", "Approve All" to "سماح للكل", "Reject All" to "رفض الكل",
            "Refresh" to "تحديث", "Edit" to "تعديل", "Stop" to "إيقاف", "Save WAV" to "حفظ WAV",
            "Sessions" to "الجلسات", "+ New Chat" to "+ محادثة جديدة", "SPLIT VIEW" to "عرض مقسم",
            "Run in Term" to "تشغيل في الطرفية", "Listen (Live Mic)" to "استماع مباشر", "Stop Listen" to "إيقاف الاستماع",
            "Male Voice" to "صوت رجالي", "Female Voice" to "صوت نسائي",
        ),
        "hi" to mapOf(
            "Save" to "सहेजें", "Save As" to "ऐसे सहेजें", "Close" to "बंद करें", "Cancel" to "रद्द करें",
            "Approve" to "अनुमति दें", "Reject" to "अस्वीकार", "Approve All" to "सभी स्वीकारें", "Reject All" to "सभी अस्वीकारें",
            "Refresh" to "रीफ़्रेश", "Edit" to "संपादित करें", "Stop" to "रोकें", "Save WAV" to "WAV सहेजें",
            "Sessions" to "सत्र", "+ New Chat" to "+ नई चैट", "SPLIT VIEW" to "विभाजित दृश्य",
            "Run in Term" to "टर्मिनल में चलाएँ", "Listen (Live Mic)" to "सुनें (लाइव माइक)", "Stop Listen" to "सुनना रोकें",
            "Male Voice" to "पुरुष आवाज़", "Female Voice" to "महिला आवाज़",
        ),
        "ru" to mapOf(
            "Save" to "Сохранить", "Save As" to "Сохранить как", "Close" to "Закрыть", "Cancel" to "Отмена",
            "Approve" to "Разрешить", "Reject" to "Запретить", "Approve All" to "Разрешить все", "Reject All" to "Запретить все",
            "Refresh" to "Обновить", "Edit" to "Изменить", "Stop" to "Стоп", "Save WAV" to "Сохр. WAV",
            "Sessions" to "Сессии", "+ New Chat" to "+ Новый чат", "SPLIT VIEW" to "РАЗДЕЛЬНЫЙ ВИД",
            "Run in Term" to "Запуск в Term", "Listen (Live Mic)" to "Слушать (Микрофон)", "Stop Listen" to "Стоп прослушки",
            "Male Voice" to "Мужской голос", "Female Voice" to "Женский голос",
        ),
        "he" to mapOf(
            "Save" to "שמור", "Close" to "סגור", "Cancel" to "ביטול", "Refresh" to "רענן",
            "Edit" to "ערוך", "Stop" to "עצור", "Male Voice" to "קול גברי", "Female Voice" to "קול נשי",
        ),
        "yi" to mapOf(
            "Save" to "אויפֿהיטן", "Close" to "פֿאַרמאַכן", "Cancel" to "אַנולירן", "Refresh" to "דערפֿרישן",
            "Edit" to "רעדאַקטירן", "Stop" to "אָפּשטעלן", "Male Voice" to "מענלעך", "Female Voice" to "ווייבלעך",
        ),
        "th" to mapOf(
            "Save" to "บันทึก", "Close" to "ปิด", "Cancel" to "ยกเลิก", "Refresh" to "รีเฟรช",
            "Edit" to "แก้ไข", "Stop" to "หยุด", "Male Voice" to "เสียงผู้ชาย", "Female Voice" to "เสียงผู้หญิง",
        ),
        "vi" to mapOf(
            "Save" to "Lưu", "Close" to "Đóng", "Cancel" to "Hủy", "Refresh" to "Làm mới",
            "Edit" to "Sửa", "Stop" to "Dừng", "Male Voice" to "Giọng nam", "Female Voice" to "Giọng nữ",
        ),
        "fil" to mapOf(
            "Save" to "I-save", "Close" to "Isara", "Cancel" to "Kanselahin", "Refresh" to "I-refresh",
            "Edit" to "I-edit", "Stop" to "Ihinto", "Male Voice" to "Boses ng lalaki", "Female Voice" to "Boses ng babae",
        ),
        "sw" to mapOf(
            "Save" to "Hifadhi", "Close" to "Funga", "Cancel" to "Ghairi", "Refresh" to "Sasisha",
            "Edit" to "Hariri", "Stop" to "Simama", "Male Voice" to "Sauti ya kiume", "Female Voice" to "Sauti ya kike",
        ),
        "am" to mapOf(
            "Save" to "አስቀምጥ", "Close" to "ዝጋ", "Cancel" to "ሰርዝ", "Refresh" to "አድስ",
            "Edit" to "አርትዕ", "Stop" to "አቁም", "Male Voice" to "የወንድ ድምጽ", "Female Voice" to "የሴት ድምጽ",
        ),
        "yo" to mapOf(
            "Save" to "Fipamọ́", "Close" to "Pade", "Cancel" to "Fagilé", "Refresh" to "Sọdọ̀tun",
            "Edit" to "Ṣàtúnṣe", "Stop" to "Dúró", "Male Voice" to "Ohùn ọkùnrin", "Female Voice" to "Ohùn obìnrin",
        ),
        "zu" to mapOf(
            "Save" to "Londoloza", "Close" to "Vala", "Cancel" to "Khansela", "Refresh" to "Vuselela",
            "Edit" to "Hlela", "Stop" to "Misa", "Male Voice" to "Izwi lowesilisa", "Female Voice" to "Izwi lowesifazane",
        ),
        "ha" to mapOf(
            "Save" to "Ajiye", "Close" to "Rufe", "Cancel" to "Soke", "Refresh" to "Sabunta",
            "Edit" to "Gyara", "Stop" to "Tsaya", "Male Voice" to "Muryar namiji", "Female Voice" to "Muryar mace",
        ),
    )

    fun localizeNavTab(context: Context, tabKey: String, englishFallback: String): String {
        val code = effectiveLanguageCode(context)
        return SenviaI18nLexiconAndPhonemes.localizeNavTab(code, tabKey, NAV_TRANSLATIONS[code]?.get(tabKey) ?: englishFallback)
    }

    fun localizeViewTreeLabels(root: View, context: Context) {
        val spec = activeLanguageSpec(context)
        val desiredDir = if (spec.isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        if (root.layoutDirection != desiredDir) {
            root.layoutDirection = desiredDir
        }
        val prevRootLang = root.getTag(TAG_APPLIED_LOCALE) as? String
        if (spec.code == "en" && (prevRootLang == null || prevRootLang == "en")) {
            root.setTag(TAG_APPLIED_LOCALE, "en")
            return
        }
        root.setTag(TAG_APPLIED_LOCALE, spec.code)
        val dict = if (spec.code == "en") null else UI_EXACT_LABELS[spec.code]
        localizeNodeRecursive(root, spec.code, dict)
    }

    private fun localizeNodeRecursive(v: View, langCode: String, dict: Map<String, String>?) {
        if (v is TextView && v !is EditText) {
            val curStr = v.text?.toString().orEmpty()
            val storedOrig = v.getTag(TAG_ORIG_TEXT) as? String
            if (langCode == "en") {
                if (storedOrig != null && curStr != storedOrig) {
                    v.text = storedOrig
                }
            } else if (dict != null || langCode != "en") {
                if (curStr.isNotEmpty() && curStr.length <= 120) {
                    val baseKey = storedOrig ?: curStr
                    val translated = SenviaI18nLexiconAndPhonemes.translateUiText(langCode, baseKey, dict)
                    if (translated != null) {
                        if (storedOrig == null) v.setTag(TAG_ORIG_TEXT, curStr)
                        if (curStr != translated) v.text = translated
                    }
                }
            }
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                localizeNodeRecursive(v.getChildAt(i), langCode, dict)
            }
        }
    }

    fun sentiaLanguageSystemDirective(context: Context): String {
        val spec = activeLanguageSpec(context)
        if (spec.code == "en") return ""
        return "Active SenviaOS user interface language: ${spec.nativeName} (${spec.englishName}, BCP-47 ${spec.bcp47Tag}). " +
            "Reply naturally in ${spec.nativeName} unless the user explicitly writes in or requests another language, " +
            "while keeping file paths, shell commands, code identifiers, and technical symbols exact."
    }

    fun showLanguagePickerDialog(activity: Activity, onSelected: (HumanLanguageSpec) -> Unit) {
        if (!SenviaSafeUi.canShowDialog(activity)) return
        val curSetting = configuredLanguageSetting(activity)
        val sysResolved = resolveSystemLocaleMatch()
        val entries = buildList {
            val autoMark = if (curSetting == LANG_AUTO) "● " else "○ "
            add("${autoMark}System Default (${sysResolved.nativeName} • ${sysResolved.bcp47Tag})" to LANG_AUTO)
            for (spec in ALL_LANGUAGES) {
                val mark = if (curSetting == spec.code) "● " else "○ "
                val rtlBadge = if (spec.isRtl) " • RTL" else ""
                add("$mark${spec.nativeName} — ${spec.englishName} [${spec.bcp47Tag} • OCR:${spec.tesseractCode}$rtlBadge]" to spec.code)
            }
        }
        AlertDialog.Builder(activity)
            .setTitle("SenviaOS Human Language (UI • Google TTS • OCR • Sentia)")
            .setItems(entries.map { it.first }.toTypedArray()) { _, which ->
                val chosenCode = entries.getOrNull(which)?.second ?: return@setItems
                setConfiguredLanguage(activity, chosenCode)
                applyLocaleAndDirectionToActivity(activity)
                onSelected(activeLanguageSpec(activity))
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
