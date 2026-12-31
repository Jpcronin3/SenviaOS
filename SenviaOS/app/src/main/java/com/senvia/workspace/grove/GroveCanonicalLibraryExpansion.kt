package com.senvia.workspace.grove

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.text.Normalizer
import java.util.Locale

/**
 * Canonical Multilingual Library Expansion (`49` Total Canonical Works across Biblical Scripture,
 * Classical Chinese Philosophy/Mathematics/Optics, Sir Isaac Newton's Original Latin Corpus, and
 * Classical Greek Mathematicians, Natural Philosophers & Physicians).
 *
 * Atomically seeds into `cortex.db` after the base 17-work `locus_library_seed.sql` script so all
 * FTS5/FTS4 triggers, diacritic-agnostic search, morphological dictionary lookups, and offline
 * translation bindings work seamlessly across the entire expanded canon.
 */
object GroveCanonicalLibraryExpansion {

    const val EXPANSION_META_KEY = "locus_library_expansion_rev"
    const val EXPANSION_META_REV = "r9_ordered_18k_proofs_open_source_lotus_canon"

    /** Full expanded work list including the 26 open-source & Lotus canon works. */
    val ALL_EXPANDED_WORKS: List<ExpandedWorkSeed> by lazy {
        EXPANDED_WORKS + GroveOpenSourceCanonPack.OPEN_SOURCE_CANON_WORKS
    }

    data class ExpandedLocusSeed(
        val locusSuffix: String,
        val shortRef: String,
        val nodeKind: String,
        val primaryLang: String,
        val primaryEdition: String,
        val primaryBody: String,
        val englishBody: String,
        val extraLatinVulgate: String? = null,
    )

    data class ExpandedWorkSeed(
        val workId: String,
        val domainCode: String,
        val formCode: String,
        val canonicalTitle: String,
        val author: String,
        val origLang: String,
        val eraYear: Int,
        val licenseTag: String,
        val licenseNotes: String,
        val loci: List<ExpandedLocusSeed>,
    )

    data class ExpandedLemmaSeed(
        val langCode: String,
        val lemma: String,
        val posTag: String,
        val rootForm: String,
        val shortGloss: String,
        val fullEntry: String,
        val sourceDict: String,
        val forms: List<Pair<String, String>>,
    )

    val EXPANDED_WORKS: List<ExpandedWorkSeed> = listOf(
        // =====================================================================
        // I. EXPANDED BOOKS OF THE BIBLE (OLD & NEW TESTAMENTS — HEB / GRC / LAT / ENG)
        // =====================================================================
        ExpandedWorkSeed(
            workId = "bible.genesis",
            domainCode = "SACRED",
            formCode = "SCRIPTURE",
            canonicalTitle = "Book of Genesis (Sefer Bereshit — Creation, Light & Breath of Life)",
            author = "Pentateuchal Tradition (Masoretic Hebrew, Latin Vulgate & ASV)",
            origLang = "heb",
            eraYear = -1200,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Westminster Leningrad Codex (CC0/PD), Clementine Vulgate (PD), ASV 1901 (PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "1.1_5", "Gen 1:1–5", "VERSE", "heb", "wlc_masoretic",
                    "בְּרֵאשִׁית בָּרָא אֱלֹהִים אֵת הַשָּׁמַיִם וְאֵת הָאָרֶץ׃ וְהָאָרֶץ הָיְתָה תֹהוּ וָבֹהוּ וְחֹשֶׁךְ עַל־פְּנֵי תְהוֹם וְרוּחַ אֱלֹהִים מְרַחֶפֶת עַל־פְּנֵי הַמָּיִם׃ וַיֹּאמֶר אֱלֹהִים יְהִי אוֹר וַיְהִי־אוֹר׃",
                    "In the beginning God created the heavens and the earth. And the earth was waste and void; and darkness was upon the face of the deep: and the Spirit of God moved upon the face of the waters. And God said, Let there be light: and there was light.",
                    "In principio creavit Deus caelum et terram. Terra autem erat inanis et vacua, et tenebrae erant super faciem abyssi: et spiritus Dei ferebatur super aquas. Dixitque Deus: Fiat lux. Et facta est lux.",
                ),
                ExpandedLocusSeed(
                    "1.26_28", "Gen 1:26–28", "VERSE", "heb", "wlc_masoretic",
                    "וַיֹּאמֶר אֱלֹהִים נַעֲשֶׂה אָדָם בְּצַלְמֵנוּ כִּדְמוּתֵנוּ... וַיִּבְרָא אֱלֹהִים אֶת־הָאָדָם בְּצַלְמוֹ בְּצֶלֶם אֱלֹהִים בָּרָא אֹתוֹ׃",
                    "And God said, Let us make man in our image, after our likeness... And God created man in his own image, in the image of God created he him; male and female created he them.",
                    "Et ait: Faciamus hominem ad imaginem et similitudinem nostram... Et creavit Deus hominem ad imaginem suam.",
                ),
                ExpandedLocusSeed(
                    "2.7_15", "Gen 2:7,15", "VERSE", "heb", "wlc_masoretic",
                    "וַיִּיצֶר יְהוָה אֱלֹהִים אֶת־הָאָדָם עָפָר מִן־הָאֲדָמָה וַיִּפַּח בְּאַפָּיו נִשְׁמַת חַיִּים... וַיִּקַּח יְהוָה אֱלֹהִים אֶת־הָאָדָם וַיַּנִּחֵהוּ בְגַן־עֵדֶן לְעָבְדָהּ וּלְשָׁמְרָהּ׃",
                    "And Jehovah God formed man of the dust of the ground, and breathed into his nostrils the breath of life; and man became a living soul... and put him into the garden of Eden to dress it and to keep it.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "bible.exodus",
            domainCode = "SACRED",
            formCode = "SCRIPTURE",
            canonicalTitle = "Book of Exodus (Sefer Shemot — Divine Name, Song of the Sea & Decalogue)",
            author = "Pentateuchal Tradition (Masoretic Hebrew & ASV 1901)",
            origLang = "heb",
            eraYear = -1200,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Westminster Leningrad Codex (CC0/PD) + ASV 1901 (Public Domain).",
            loci = listOf(
                ExpandedLocusSeed(
                    "3.14", "Exod 3:14", "VERSE", "heb", "wlc_masoretic",
                    "וַיֹּאמֶר אֱלֹהִים אֶל־מֹשֶׁה אֶהְיֶה אֲשֶׁר אֶהְיֶה וַיֹּאמֶר כֹּה תֹאמַר לִבְנֵי יִשְׂרָאֵל אֶהְיֶה שְׁלָחַנִי אֲלֵיכֶם׃",
                    "And God said unto Moses, I AM THAT I AM: and he said, Thus shalt thou say unto the children of Israel, I AM hath sent me unto you.",
                    "Dixit Deus ad Moysen: Ego sum qui sum. Ait: Sic dices filiis Israel: Qui est, misit me ad vos.",
                ),
                ExpandedLocusSeed(
                    "20.1_17", "Exod 20:1–17", "VERSE", "heb", "wlc_masoretic",
                    "וַיְדַבֵּר אֱלֹהִים אֵת כָּל־הַדְּבָרִים הָאֵלֶּה לֵאמֹר׃ אָנֹכִי יְהוָה אֱלֹהֶיךָ אֲשֶׁר הוֹצֵאתִיךָ מֵאֶרֶץ מִצְרַיִם מִבֵּית עֲבָדִים׃ לֹא יִהְיֶה־לְךָ אֱלֹהִים אֲחֵרִים עַל־פָּנָי׃... כַּבֵּד אֶת־אָבִיךָ וְאֶת־אִמֶּךָ... לֹא תִרְצָח׃ לֹא תִנְאָף׃ לֹא תִגְנֹב׃ לֹא־תַעֲנֶה בְרֵעֲךָ עֵד שָׁקֶר׃",
                    "And God spake all these words, saying, I am Jehovah thy God, who brought thee out of the land of Egypt, out of the house of bondage. Thou shalt have no other gods before me... Honor thy father and thy mother... Thou shalt not kill. Thou shalt not commit adultery. Thou shalt not steal. Thou shalt not bear false witness against thy neighbor.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "bible.deuteronomy",
            domainCode = "SACRED",
            formCode = "SCRIPTURE",
            canonicalTitle = "Book of Deuteronomy (Sefer Devarim — The Shema & Nearness of the Word)",
            author = "Pentateuchal Tradition (Masoretic Hebrew & ASV 1901)",
            origLang = "heb",
            eraYear = -620,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Westminster Leningrad Codex (CC0/PD) + ASV 1901 (Public Domain).",
            loci = listOf(
                ExpandedLocusSeed(
                    "6.4_9", "Deut 6:4–9", "VERSE", "heb", "wlc_masoretic",
                    "שְׁמַע יִשְׂרָאֵל יְהוָה אֱלֹהֵינוּ יְהוָה אֶחָד׃ וְאָהַבְתָּ אֵת יְהוָה אֱלֹהֶיךָ בְּכָל־לְבָבְךָ וּבְכָל־נַפְשְׁךָ וּבְכָל־מְאֹדֶךָ׃",
                    "Hear, O Israel: Jehovah our God is one Jehovah: and thou shalt love Jehovah thy God with all thy heart, and with all thy soul, and with all thy might.",
                ),
                ExpandedLocusSeed(
                    "32.2", "Deut 32:2", "VERSE", "heb", "wlc_masoretic",
                    "יַעֲרֹף כַּמָּטָר לִקְחִי תִּזַּל כַּטַּל אִמְרָתִי כִּשְׂעִירִם עֲלֵי־דֶשֶׁא וְכִרְבִיבִים עֲלֵי־עֵשֶׂב׃",
                    "My doctrine shall drop as the rain; my speech shall distil as the dew, as the small rain upon the tender grass, and as the showers upon the herb.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "bible.job",
            domainCode = "SACRED",
            formCode = "SCRIPTURE",
            canonicalTitle = "Book of Job (Sefer Iyov — Hymn to Wisdom & Foundations of the Cosmos)",
            author = "Ancient Wisdom Poet (Masoretic Hebrew & ASV 1901)",
            origLang = "heb",
            eraYear = -550,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Westminster Leningrad Codex (CC0/PD) + ASV 1901 (Public Domain).",
            loci = listOf(
                ExpandedLocusSeed(
                    "28.12_28", "Job 28:12–28", "VERSE", "heb", "wlc_masoretic",
                    "וְהַחָכְמָה מֵאַיִן תִּמָּצֵא וְאֵי זֶה מְקוֹם בִּינָה׃... בַּעֲשׂוֹתוֹ לַרוּחַ מִשְׁקָל וּמַיִם תִּכֵּן בְּמִדָּה׃... וַיֹּאמֶר לָאָדָם הֵן יִרְאַת אֲדֹנָי הִיא חָכְמָה וְסוּר מֵרָע בִּינָה׃",
                    "But where shall wisdom be found? And where is the place of understanding?... To make a weight for the wind: yea, he meteth out the waters by measure... And unto man he said, Behold, the fear of the Lord, that is wisdom; and to depart from evil is understanding.",
                ),
                ExpandedLocusSeed(
                    "38.4_8", "Job 38:4–8,28", "VERSE", "heb", "wlc_masoretic",
                    "אֵיפֹה הָיִיתָ בְּיָסְדִי־אָרֶץ הַגֵּד אִם־יָדַעְתָּ בִינָה׃ מִי־שָׂם מְמַדֶּיהָ כִּי תֵדָע אוֹ מִי־נָטָה עָלֶיהָ קָּו׃... בְּרָן־יַחַד כּוֹכְבֵי בֹקֶר... הֲיֵשׁ־לַמָּטָר אָב אוֹ מִי־הוֹלִיד אֶגְלֵי־טָל׃",
                    "Where wast thou when I laid the foundations of the earth? Declare, if thou hast understanding. Who determined the measures thereof, if thou knowest? Or who stretched the line upon it?... When the morning stars sang together... Hath the rain a father? Or who hath begotten the drops of dew?",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "bible.ecclesiastes",
            domainCode = "SACRED",
            formCode = "SCRIPTURE",
            canonicalTitle = "Book of Ecclesiastes (Qohelet — Natural Cycles & Appointed Seasons)",
            author = "Qohelet Wisdom Tradition (Masoretic Hebrew & ASV 1901)",
            origLang = "heb",
            eraYear = -350,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Westminster Leningrad Codex (CC0/PD) + ASV 1901 (Public Domain).",
            loci = listOf(
                ExpandedLocusSeed(
                    "1.4_7", "Eccl 1:4–7", "VERSE", "heb", "wlc_masoretic",
                    "דּוֹר הֹלֵךְ וְדוֹר בָּא וְהָאָרֶץ לְעוֹלָם עֹמָדֶת׃... כָּל־הַנְּחָלִים הֹלְכִים אֶל־הַיָּם וְהַיָּם אֵינֶנּוּ מָלֵא אֶל־מְקוֹם שֶׁהַנְּחָלִים הֹלְכִים שָׁם הֵם שָׁבִים לָלָכֶת׃",
                    "One generation goeth, and another generation cometh; buy the earth abideth for ever... All the rivers run into the sea, yet the sea is not full; unto the place whither the rivers go, thither they go again.",
                ),
                ExpandedLocusSeed(
                    "3.1_11", "Eccl 3:1–11", "VERSE", "heb", "wlc_masoretic",
                    "לַכֹּל זְמָן וְעֵת לְכָל־חֵפֶץ תַּחַת הַשָּׁמָיִם׃ עֵת לָלֶדֶת וְעֵת לָמוּת עֵת לָטַעַת וְעֵת לַעֲקוֹר נָטוּעַ׃... אֶת־הַכֹּל עָשָׂה יָפֶה בְעִתּוֹ גַּם אֶת־הָעֹלָם נָתַן בְּלִבָּם׃",
                    "For everything there is a season, and a time for every purpose under heaven: a time to be born, and a time to die; a time to plant, and a time to pluck up that which is planted... He hath made everything beautiful in its time: also he hath set eternity in their heart.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "bible.isaiah",
            domainCode = "SACRED",
            formCode = "SCRIPTURE",
            canonicalTitle = "Book of Isaiah (Sefer Yeshayahu — Cosmic Measure, Peace & Hydrologic Word)",
            author = "Isaiah of Jerusalem (Masoretic Hebrew & ASV 1901)",
            origLang = "heb",
            eraYear = -700,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Westminster Leningrad Codex (CC0/PD) + ASV 1901 (Public Domain).",
            loci = listOf(
                ExpandedLocusSeed(
                    "40.12_26", "Isa 40:12,26", "VERSE", "heb", "wlc_masoretic",
                    "מִי־מָדַד בְּשָׁעֳלוֹ מַיִם וְשָׁמַיִם בַּזֶּרֶת תִּכֵּן וְכָל בַּשָּׁלִשׁ עֲפַר הָאָרֶץ וְשָׁקַל בַּפֶּלֶס הָרִים וּגְבָעוֹת בְּמֹאזְנָיִם׃... שְׂאוּ־מָרוֹם עֵינֵיכֶם וּרְאוּ מִי־בָרָא אֵלֶּה הַמּוֹצִיא בְמִסְפָּר צְבָאָם לְכֻלָּם בְּשֵׁם יִקְרָא׃",
                    "Who hath measured the waters in the hollow of his hand, and meted out heaven with the span, and comprehended the dust of the earth in a measure, and weighed the mountains in scales, and the hills in a balance?... Lift up your eyes on high, and see who hath created these, that bringeth out their host by number; he calleth them all by name.",
                ),
                ExpandedLocusSeed(
                    "55.8_11", "Isa 55:8–11", "VERSE", "heb", "wlc_masoretic",
                    "כִּי כַּאֲשֶׁר יֵרֵד הַגֶּשֶׁם וְהַשֶּׁלֶג מִן־הַשָּׁמַיִם וְשָׁמָּה לֹא יָשׁוּב כִּי אִם־הִרְוָה אֶת־הָאָרֶץ וְהוֹלִידָהּ וְהִצְמִיחָהּ וְנָתַן זֶרַע לַזֹּרֵעַ וְלֶחֶם לָאֹכֵל׃",
                    "For as the rain cometh down and the snow from heaven, and returneth not thither, but watereth the earth, and maketh it bring forth and bud, and giveth seed to the sower and bread to the eater; so shall my word be that goeth forth out of my mouth.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "bible.matthew",
            domainCode = "SACRED",
            formCode = "SCRIPTURE",
            canonicalTitle = "Gospel According to Matthew (Kata Matthaion — Sermon on the Mount & Beatitudes)",
            author = "Evangelist Matthew (Koine Greek, Latin Vulgate & ASV 1901)",
            origLang = "grc",
            eraYear = 80,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Westcott-Hort / Tischendorf Greek NT (PD), Clementine Vulgate (PD), ASV 1901 (PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "5.3_10", "Matt 5:3–10", "VERSE", "grc", "wh_greek_nt",
                    "Μακάριοι οἱ πτωχοὶ τῷ πνεύματι, ὅτι αὐτῶν ἐστιν ἡ βασιλεία τῶν οὐρανῶν. μακάριοι οἱ πενθοῦντες, ὅτι αὐτοὶ παρακληθήσονται. μακάριοι οἱ πραεῖς, ὅτι αὐτοὶ κληρονομήσουσιν τὴν γῆν. μακάριοι οἱ πεινῶντες καὶ διψῶντες τὴν δικαιοσύνην, ὅτι αὐτοὶ χορτασθήσονται. μακάριοι οἱ ἐλεήμονες... μακάριοι οἱ καθαροὶ τῇ καρδίᾳ, ὅτι αὐτοὶ τὸν θεὸν ὄψονται. μακάριοι οἱ εἰρηνοποιοί, ὅτι αὐτοὶ υἱοὶ θεοῦ κληθήσονται.",
                    "Blessed are the poor in spirit: for theirs is the kingdom of heaven. Blessed are they that mourn: for they shall be comforted. Blessed are the meek: for they shall inherit the earth. Blessed are they that hunger and thirst after righteousness: for they shall be filled. Blessed are the merciful... Blessed are the pure in heart: for they shall see God. Blessed are the peacemakers: for they shall be called sons of God.",
                    "Beati pauperes spiritu: quoniam ipsorum est regnum caelorum... Beati mundo corde: quoniam ipsi Deum videbunt. Beati pacifici: quoniam filii Dei vocabuntur.",
                ),
                ExpandedLocusSeed(
                    "5.14_16", "Matt 5:14–16", "VERSE", "grc", "wh_greek_nt",
                    "Ὑμεῖς ἐστε τὸ φῶς τοῦ κόσμου. οὐ δύναται πόλις κρυβῆναι ἐπάνω ὄρους κειμένη· οὐδὲ καίουσιν λύχνον καὶ τιθέασιν αὐτὸν ὑπὸ τὸν μόδιον, ἀλλ’ ἐπὶ τὴν λυχνίαν, καὶ λάμπει πᾶσιν τοῖς ἐν τῇ οἰκίᾳ.",
                    "Ye are the light of the world. A city set on a hill cannot be hid. Neither do men light a lamp, and put it under the bushel, but on the stand; and it shineth unto all that are in the house.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "bible.john",
            domainCode = "SACRED",
            formCode = "SCRIPTURE",
            canonicalTitle = "Gospel According to John (Kata Ioannen — The Logos Prologue & Living Water)",
            author = "Evangelist John (Koine Greek, Latin Vulgate & ASV 1901)",
            origLang = "grc",
            eraYear = 95,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Westcott-Hort Greek NT (1881 PD), Clementine Vulgate (PD), ASV 1901 (PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "1.1_5", "John 1:1–5", "VERSE", "grc", "wh_greek_nt",
                    "Ἐν ἀρχῇ ἦν ὁ λόγος, καὶ ὁ λόγος ἦν πρὸς τὸν θεόν, καὶ θεὸς ἦν ὁ λόγος. οὗτος ἦν ἐν ἀρχῇ πρὸς τὸν θεόν. πάντα δι’ αὐτοῦ ἐγένετο, καὶ χωρὶς αὐτοῦ ἐγένετο οὐδὲ ἕν ὃ γέγονεν. ἐν αὐτῷ ζωὴ ἦν, καὶ ἡ ζωὴ ἦν τὸ φῶς τῶν ἀνθρώπων· καὶ τὸ φῶς ἐν τῇ σκοτίᾳ φαίνει, καὶ ἡ σκοτία αὐτὸ οὐ κατέλαβεν.",
                    "In the beginning was the Word, and the Word was with God, and the Word was God. The same was in the beginning with God. All things were made through him; and without him was not anything made that hath been made. In him was life; and the life was the light of men. And the light shineth in the darkness; and the darkness apprehended it not.",
                    "In principio erat Verbum, et Verbum erat apud Deum, et Deus erat Verbum... Omnia per ipsum facta sunt: et sine ipso factum est nihil, quod factum est. In ipso vita erat, et vita erat lux hominum: et lux in tenebris lucet, et tenebrae eam non comprehenderunt.",
                ),
                ExpandedLocusSeed(
                    "1.14", "John 1:14", "VERSE", "grc", "wh_greek_nt",
                    "Καὶ ὁ λόγος σὰρξ ἐγένετο καὶ ἐσκήνωσεν ἐν ἡμῖν, καὶ ἐθεασάμεθα τὴν δόξαν αὐτοῦ, δόξαν ὡς μονογενοῦς παρὰ πατρός, πλήρης χάριτος καὶ ἀληθείας.",
                    "And the Word became flesh, and dwelt among us (and we beheld his glory, glory as of the only begotten from the Father), full of grace and truth.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "bible.romans_corinthians",
            domainCode = "SACRED",
            formCode = "SCRIPTURE",
            canonicalTitle = "Pauline Epistles — Romans & 1 Corinthians (Invisible Attributes & Hymn of Agape)",
            author = "Paul of Tarsus (Koine Greek & ASV 1901)",
            origLang = "grc",
            eraYear = 56,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Westcott-Hort Greek NT (1881 PD) + ASV 1901 (Public Domain).",
            loci = listOf(
                ExpandedLocusSeed(
                    "rom.1.20", "Rom 1:20", "VERSE", "grc", "wh_greek_nt",
                    "Τὰ γὰρ ἀόρατα αὐτοῦ ἀπὸ κτίσεως κόσμου τοῖς ποιήμασιν νοούμενα καθορᾶται, ἥ τε ἀΐδιος αὐτοῦ δύναμις καὶ θειότης.",
                    "For the invisible things of him since the creation of the world are clearly seen, being perceived through the things that are made, even his everlasting power and divinity.",
                ),
                ExpandedLocusSeed(
                    "1cor.13.1_13", "1 Cor 13:1–2,12–13", "VERSE", "grc", "wh_greek_nt",
                    "Ἐὰν ταῖς γλώσσαις τῶν ἀνθρώπων λαλῶ καὶ τῶν ἀγγέλων, ἀγάπην δὲ μὴ ἔχω, γέγονα χαλκὸς ἠχῶν ἢ κύμβαλον ἀλαλάζον... βλέπομεν γὰρ ἄρτι δι’ ἐσόπτρου ἐν αἰνίγματι, τότε δὲ πρόσωπον πρὸς πρόσωπον... νυνὶ δὲ μένει πίστις, ἐλπίς, ἀγάπη, τὰ τρία ταῦτα· μείζων δὲ τούτων ἡ ἀγάπη.",
                    "If I speak with the tongues of men and of angels, but have not love, I am become sounding brass, or a clanging cymbal... For now we see in a mirror, darkly; but then face to face... But now abideth faith, hope, love, these three; and the greatest of these is love.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "bible.revelation",
            domainCode = "SACRED",
            formCode = "SCRIPTURE",
            canonicalTitle = "Book of Revelation (Apokalypsis Ioannou — Alpha & Omega, River & Tree of Life)",
            author = "John of Patmos (Koine Greek & ASV 1901)",
            origLang = "grc",
            eraYear = 96,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Westcott-Hort Greek NT (1881 PD) + ASV 1901 (Public Domain).",
            loci = listOf(
                ExpandedLocusSeed(
                    "1.8_21.1", "Rev 1:8 & 21:1–6", "VERSE", "grc", "wh_greek_nt",
                    "Ἐγώ εἰμι τὸ Ἄλφα καὶ τὸ Ὦ, λέγει κύριος ὁ θεός, ὁ ὢν καὶ ὁ ἦν καὶ ὁ ἐρχόμενος, ὁ παντοκράτωρ... Καὶ εἶδον οὐρανὸν καινὸν καὶ γῆν καινήν... ἐγὼ τῷ διψῶντι δώσω ἐκ τῆς πηγῆς τοῦ ὕδατος τῆς ζωῆς δωρεάν.",
                    "I am the Alpha and the Omega, saith the Lord God, who is and who was and who is to come, the Almighty... And I saw a new heaven and a new earth... I will give unto him that is athirst of the fountain of the water of life freely.",
                ),
                ExpandedLocusSeed(
                    "22.1_2", "Rev 22:1–2", "VERSE", "grc", "wh_greek_nt",
                    "Καὶ ἔδειξέν μοι ποταμὸν ὕδατος ζωῆς λαμπρὸν ὡς κρύσταλλον... καὶ τοῦ ποταμοῦ ἐντεῦθεν καὶ ἐκεῖθεν ξύλον ζωῆς ποιοῦν καρποὺς δώδεκα... καὶ τὰ φύλλα τοῦ ξύλου εἰς θεραπείαν τῶν ἐθνῶν.",
                    "And he showed me a river of water of life, bright as crystal... and on this side of the river and on that was the tree of life, bearing twelve manner of fruits... and the leaves of the tree were for the healing of the nations.",
                ),
            ),
        ),

        // =====================================================================
        // II. EXPANDED CLASSICAL CHINESE WRITINGS (PHILOSOPHY, OPTICS, MATH & ODES)
        // =====================================================================
        ExpandedWorkSeed(
            workId = "chinese.daodejing",
            domainCode = "SACRED",
            formCode = "TREATISE",
            canonicalTitle = "Daodejing (道德經 — Way, Water Virtue & Spontaneous Nature)",
            author = "Laozi (老子)",
            origLang = "zho",
            eraYear = -450,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Wang Bi Classical Chinese recension (PD) + James Legge Sacred Books of the East Vol. 39 (1891 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "ch.1", "Ch. 1 (道可道)", "CHAPTER", "zho", "wang_bi_classical",
                    "道可道，非常道；名可名，非常名。無名天地之始；有名萬物之母。故常無欲，以觀其妙；常有欲，以觀其徼。此兩者，同出而異名，同謂之玄。玄之又玄，衆妙之門。",
                    "The Dao that can be trodden is not the enduring and unchanging Dao. The name that can be named is not the enduring and unchanging name. Having no name, it is the Originator of heaven and earth; having a name, it is the Mother of all things.",
                ),
                ExpandedLocusSeed(
                    "ch.8_25_42", "Ch. 8, 25 & 42 (上善若水 • 道生一)", "CHAPTER", "zho", "wang_bi_classical",
                    "上善若水。水善利萬物而不爭，處衆人之所惡，故幾於道。… 人法地，地法天，天法道，道法自然。… 道生一，一生二，二生三，三生萬物。萬物負陰而抱陽，沖氣以為和。",
                    "The highest excellence is like that of water. The excellence of water appears in its benefiting all things, and in its occupying, without striving, the low place... Man takes his law from the Earth; the Earth from Heaven; Heaven from the Dao; the law of the Dao is its being what it is. The Dao produced One; One produced Two; Two produced Three; Three produced All things.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "chinese.analects",
            domainCode = "LOGIC",
            formCode = "DIALOGUE",
            canonicalTitle = "Lunyu — The Analects of Confucius (論語 — Learning, Inquiry & River of Time)",
            author = "Kongzi / Confucius (孔子) & Disciples",
            origLang = "zho",
            eraYear = -475,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Thirteen Classics Zheng Xuan / He Yan text (PD) + James Legge Chinese Classics Vol. 1 (1861 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "1.1_2.15", "Analects I.1 & II.15", "CHAPTER", "zho", "shisanjing_classical",
                    "子曰：「學而時習之，不亦說乎？有朋自遠方來，不亦樂乎？人不知而不慍，不亦君子乎？」… 子曰：「學而不思則罔，思而不學則殆。」",
                    "The Master said, Is it not pleasant to learn with a constant perseverance and application? Is it not delightful to have friends coming from distant quarters?... Learning without thought is labor lost; thought without learning is perilous.",
                ),
                ExpandedLocusSeed(
                    "7.22_9.17", "Analects VII.22 & IX.17", "CHAPTER", "zho", "shisanjing_classical",
                    "子曰：「三人行，必有我師焉：擇其善者而從之，其不善者而改之。」… 子在川上曰：「逝者如斯夫！不舍晝夜。」",
                    "The Master said, When I walk along with two others, they may serve me as my teachers: I will select their good qualities and follow them, their bad qualities and avoid them... Standing by a stream, the Master said, It passes on just like this, not ceasing day or night!",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "chinese.yijing",
            domainCode = "FORMAL",
            formCode = "TREATISE",
            canonicalTitle = "Yijing & Xici Zhuan — Book of Changes (周易·繫辭傳 — Yin-Yang Binary & Taiji)",
            author = "Zhou Dynasty Diviners & Classical Commentators",
            origLang = "zho",
            eraYear = -800,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Zhouyi Shisanjing text (PD) + James Legge Sacred Books of the East Vol. 16 (1882 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "qian_kun", "Hexagrams 1 & 2 (乾 • 坤)", "CHAPTER", "zho", "zhouyi_classical",
                    "天行健，君子以自強不息。地勢坤，君子以厚德載物。",
                    "The movement of heaven is full of power; thus the superior person makes himself strong and untiring. The capacity and sustaining power of the earth is vast; thus the superior person supports all things with generous virtue.",
                ),
                ExpandedLocusSeed(
                    "xici.1.5_11", "Xici Shang Ch. 5 & 11 (一陰一陽 • 太極)", "CHAPTER", "zho", "zhouyi_classical",
                    "一陰一陽之謂道，繼之者善也，成之者性也。… 是故，易有太極，是生兩儀，兩儀生四象，四象生八卦。",
                    "The successive movement of the inactive Yin and active Yang constitutes what is called the course of things (Dao)... Therefore in the system of Change there is the Grand Terminus (Taiji), which generates the Two Primary Modes; the Two Modes generate the Four Figures, and the Four Figures generate the Eight Trigrams.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "chinese.zhuangzi",
            domainCode = "SACRED",
            formCode = "DIALOGUE",
            canonicalTitle = "Zhuangzi (莊子 — Free Wandering, Equality of Things & Autumn Floods)",
            author = "Zhuang Zhou (莊周)",
            origLang = "zho",
            eraYear = -300,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Guo Xiang recension (PD) + James Legge Sacred Books of the East Vol. 39–40 (1891 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "xiaoyaoyou", "Ch. 1 (逍遙遊 — Kun & Peng)", "CHAPTER", "zho", "guoxiang_classical",
                    "北冥有魚，其名為鯤。鯤之大，不知其幾千里也。化而為鳥，其名為鵬。鵬之背，不知其幾千里也；怒而飛，其翼若垂天之雲。",
                    "In the Northern Ocean there is a fish, the name of which is Kun, I do not know how many thousand li in size. It changes into a bird with the name of Peng, whose wings are like clouds hanging from the sky when it rouses itself and flies.",
                ),
                ExpandedLocusSeed(
                    "qiwulun_butterfly", "Ch. 2 (齊物論 — Butterfly Dream)", "CHAPTER", "zho", "guoxiang_classical",
                    "昔者莊周夢為胡蝶，栩栩然胡蝶也，自喻適志與！不知周也。俄然覺，則蘧蘧然周也。不知周之夢為胡蝶與，胡蝶之夢為周與？周與胡蝶，則必有分矣。此之謂物化。",
                    "Formerly, I, Zhuang Zhou, dreamt that I was a butterfly, flying about happily, knowing nothing of Zhou. Suddenly I awoke, and there I was, veritably Zhou. I knew not whether Zhou had dreamed he was a butterfly, or a butterfly was now dreaming it was Zhou. Between Zhou and the butterfly there must be a distinction: this is called the Transformation of Things.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "chinese.mengzi",
            domainCode = "LOGIC",
            formCode = "DIALOGUE",
            canonicalTitle = "Mengzi — Book of Mencius (孟子 — Four Moral Sprouts & Hydrologic Nature)",
            author = "Meng Ke / Mencius (孟軻)",
            origLang = "zho",
            eraYear = -320,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Zhao Qi Classical Chinese text (PD) + James Legge Chinese Classics Vol. 2 (1861 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "2a.6", "Mengzi II.A.6 (四端 Four Sprouts)", "CHAPTER", "zho", "zhaoqi_classical",
                    "惻隱之心，仁之端也；羞惡之心，義之端也；辭讓之心，禮之端也；是非之心，智之端也。人之有是四端也，猶其有四體也。",
                    "The feeling of commiseration is the principle of benevolence; the feeling of shame and dislike is the principle of righteousness; the feeling of modesty and complaisance is the principle of propriety; the feeling of approving and disapproving is the principle of knowledge. People have these four sprouts just as they have their four limbs.",
                ),
                ExpandedLocusSeed(
                    "6a.2", "Mengzi VI.A.2 (人性之善猶水之就下)", "CHAPTER", "zho", "zhaoqi_classical",
                    "人性之善也，猶水之就下也。人無有不善，水無有不下。今夫水，搏而躍之，可使過顙；激而行之，可使在山。是豈水之性哉？其勢則然也。",
                    "The tendency of human nature to good is like that of water to flow downwards. There are none who do not have this tendency to good, just as all water flows downwards. Now by striking water and causing it to leap up, you may make it go over your forehead, and by damming and leading it, you may force it up a hill—but are such movements according to the nature of water? It is the external force applied which causes them.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "chinese.mozi_canons",
            domainCode = "NAT_PHIL",
            formCode = "AXIOMATIC",
            canonicalTitle = "Mozi — Mojing Scientific, Geometric & Optical Canons (墨子·經上/經說下)",
            author = "Mo Di (墨翟) & Later Mohist Natural Philosophers",
            origLang = "zho",
            eraYear = -330,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Daozang / Bi Yuan Mohist Canon text (1783 PD) + classical scholarly English gloss.",
            loci = listOf(
                ExpandedLocusSeed(
                    "canon.mechanics_geometry", "Mojing A21, A40, A61 (力 • 同長 • 端)", "AXIOM", "zho", "biyuan_mojing",
                    "經上：力，刑之所以奮也。… 同長，以正相盡也。… 端，體之無序而最前者也。… 圜，一中同長也。",
                    "Mohist Canons on Mechanics & Geometry: Force (li) is that whereby a bodily mass accelerates from rest or increases motion. Equal length is that which coincides exhaustively when laid straight together. A geometric point (duan) is the indivisible unit without thickness that stands at the extreme forefront of a magnitude. A circle (yuan) is that which has equal lengths radiating from one single center.",
                ),
                ExpandedLocusSeed(
                    "canon.pinhole_optics", "Mojing B17 (景光之人煦若射 — Pinhole Camera)", "PROPOSITION", "zho", "biyuan_mojing",
                    "經下：景到，在午有端與景長，說在端。經說下：景，光之人，煦若射。下者之人也高；高者之人也下。足蔽下光，故成景於上；首蔽上光，故成景於下。",
                    "Mohist Optical Canon on Pinhole Inversion: An image is inverted because rays cross at an intersection point (pinhole). Explanation: Light rays shine straight like arrows shot from a bow. Light from the lower part of the person travels straight upward through the aperture; light from the head travels straight downward, forming an inverted optical image on the screen.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "chinese.jiuzhang",
            domainCode = "FORMAL",
            formCode = "TREATISE",
            canonicalTitle = "Jiuzhang Suanshu — Nine Chapters on the Mathematical Art (九章算術 & 劉徽注)",
            author = "Han Dynasty Mathematicians & Liu Hui (劉徽, 263 CE)",
            origLang = "zho",
            eraYear = 263,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Siku Quanshu / Dai Zhen recension (1774 PD) + mathematical English rendering.",
            loci = listOf(
                ExpandedLocusSeed(
                    "ch1.circle_pi", "Ch. 1 Fangtian §32 (圓田術 & 劉徽割圓術)", "PROPOSITION", "zho", "liuhui_classical",
                    "術曰：半周半徑相乘得積步。劉徽注：割之彌細，所失彌少。割之又割，以至於不可割，則與圓周合體而無所失矣。",
                    "Circle Quadrature Rule: Multiply half the circumference by half the diameter to obtain the area of the circle. Liu Hui's Limit Commentary (263 CE): The finer one cuts the inscribed polygon, the smaller the area lost. Cutting again and again until no further cut is possible, the polygon unites with the circumference of the circle and nothing at all is lost.",
                ),
                ExpandedLocusSeed(
                    "ch8_ch9.fangcheng_gougu", "Ch. 8 Fangcheng & Ch. 9 Gougu (方程 • 勾股術)", "PROPOSITION", "zho", "liuhui_classical",
                    "方程術曰：置上禾三秉，中禾二秉，下禾一秉，實三十九斗… 直除之。勾股術曰：勾股各自乘，并，而開方除之，即弦。",
                    "Chapter 8 (Linear Systems / Matrix Elimination): Arrange the coefficients of the bundles in columns and eliminate entries systematically by direct row subtraction. Chapter 9 (Gougu Right-Triangle Theorem): Multiply each of the base (gou) and altitude (gu) by itself, add them together, and extract the square root to obtain the hypotenuse (xian).",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "chinese.sunzi",
            domainCode = "MECH",
            formCode = "TREATISE",
            canonicalTitle = "Sunzi Bingfa — The Art of War (孫子兵法 — Assessment & Fluid Form)",
            author = "Sun Wu (孫武)",
            origLang = "zho",
            eraYear = -500,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Song Dynasty Eleven Commentators text (PD) + Lionel Giles translation (1910 Luzac PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "ch1_ch6", "Ch. 1 & Ch. 6 (始計 • 夫兵形象水)", "CHAPTER", "zho", "songben_shiyijia",
                    "孫子曰：兵者，國之大事，死生之地，存亡之道，不可不察也。故經之以五事，校之以計，而索其情：一曰道，二曰天，三曰地，四曰將，五曰法。… 夫兵形象水，水之形，避高而趨下；兵之形，避實而擊虛。水因地而制流，兵因敵而制勝。",
                    "Sunzi said: The art of war is of vital importance to the State... Therefore measure it in terms of five constant factors: Moral Law, Heaven, Earth, Commander, and Method... Military form is like unto water; for water in its natural course runs away from high places and hastens downwards. Water shapes its course according to the nature of the ground over which it flows.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "chinese.shijing",
            domainCode = "VERSE",
            formCode = "VERSE",
            canonicalTitle = "Shijing — Classic of Poetry / Book of Odes (詩經 — Guanju, Reed Dew & Deer Call)",
            author = "Western Zhou & Spring-Autumn Poets",
            origLang = "zho",
            eraYear = -600,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Mao Shi Shisanjing text (PD) + James Legge Chinese Classics Vol. 4 (1871 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "ode.1_129_161", "Odes 1, 129 & 161 (關雎 • 蒹葭白露 • 鹿鳴)", "VERSE", "zho", "maoshi_classical",
                    "關關雎鳩，在河之洲。… 蒹葭蒼蒼，白露為霜。所謂伊人，在水一方。… 呦呦鹿鳴，食野之苹。我有嘉賓，鼓瑟吹笙。",
                    "Guan-guan go the ospreys, on the islet in the river... Green, green are the reeds, and the white dew is turned into frost; the one of whom I think is across on the other side of the water... With pleased sounds the deer call to one another, eating the wildwood clover of the fields; I haveatus noble guests, let us strike the lute and blow the reed-organ.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "chinese.neijing",
            domainCode = "LIFE",
            formCode = "DIALOGUE",
            canonicalTitle = "Huangdi Neijing Suwen (黃帝內經·素問 — Seasonal Breath & Systemic Balance)",
            author = "Han Medical Compilers",
            origLang = "zho",
            eraYear = -100,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Wang Bing Tang recension (762 CE PD) + pre-1931 scholarly translation.",
            loci = listOf(
                ExpandedLocusSeed(
                    "suwen.1_2", "Suwen Ch. 1 & 2 (法於陰陽 • 四氣調神)", "CHAPTER", "zho", "wangbing_suwen",
                    "上古之人，其知道者，法於陰陽，和於術數，食飲有節，起居有常，不妄作勞，故能形與神俱。… 夫四時陰陽者，萬物之根本也，所以聖人春夏養陽，秋冬養陰，以從其根。",
                    "Those of high antiquity who understood the Way patterned themselves upon Yin and Yang and harmonized with numerical measure; eating and drinking with moderation, rising and resting with regularity, uniting bodily form and vital spirit... Thus the four seasons and Yin-Yang are the root of the myriad living things.",
                ),
            ),
        ),

        // =====================================================================
        // III. SIR ISAAC NEWTON'S WRITINGS IN ORIGINAL LATIN (1669–1726)
        // =====================================================================
        ExpandedWorkSeed(
            workId = "newton.principia_lat",
            domainCode = "MECH",
            formCode = "AXIOMATIC",
            canonicalTitle = "Philosophiæ Naturalis Principia Mathematica (Original Latin — Definitions, Laws, Limits & Gravity)",
            author = "Isaacus Newtonus (Sir Isaac Newton)",
            origLang = "lat",
            eraYear = 1687,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Latin: Londini 1687 / Editio Tertia 1726 (Public Domain); English: Andrew Motte (1729 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "def.1_5", "Definitiones I–V (Quantitas Materiæ, Motus & Vis Centripeta)", "DEFINITION", "lat", "principia_1726_lat",
                    "Definitio I: Quantitas materiæ est mensura ejusdem orta ex illius densitate & magnitudine conjunctim. Definitio II: Quantitas motus est mensura ejusdem orta ex velocitate et quantitate materiæ conjunctim. Definitio III: Materiae vis insita est potentia resistendi, qua corpus unumquodque, quantum in se est, perseverat in statu suo vel quiescendi vel movendi uniformiter in directum. Definitio IV: Vis impressa est actio in corpus exercita, ad mutandum ejus statum vel quiescendi vel movendi uniformiter in directum. Definitio V: Vis centripeta est, qua corpora versus punctum aliquod, tanquam ad centrum, undique trahuntur, impelluntur, vel utcunque tendunt.",
                    "Definition I: The quantity of matter is the measure of the same, arising from its density and bulk conjointly. Definition II: The quantity of motion is the measure of the same, arising from the velocity and quantity of matter conjointly. Definition III: The vis insita, or innate force of matter, is a power of resisting, by which every body, as much as in it lies, continues in its present state, whether it be of rest, or of moving uniformly forwards in a right line. Definition IV: An impressed force is an action exerted upon a body, in order to change its state. Definition V: A centripetal force is that by which bodies are drawn or impelled, or any way tend, towards a point as to a centre.",
                ),
                ExpandedLocusSeed(
                    "scholium.tempus", "Scholium (Tempus & Spatium Absolutum)", "DEFINITION", "lat", "principia_1726_lat",
                    "Tempus absolutum, verum, & mathematicum, in se & natura sua sine relatione ad externum quodvis, æquabiliter fluit, alioque nomine dicitur Duratio: relativum, apparens, & vulgare est sensibilis & externa quævis durationis per motum mensura. Spatium absolutum, natura sua sine relatione ad externum quodvis, semper manet similare & immobile.",
                    "Absolute, true, and mathematical time, of itself, and from its own nature, flows equably without relation to anything external, and by another name is called duration: relative, apparent, and common time, is some sensible and external measure of duration by the means of motion. Absolute space, in its own nature, without relation to anything external, remains always similar and immovable.",
                ),
                ExpandedLocusSeed(
                    "leges.1_3", "Axiomata, sive Leges Motus I–III", "AXIOM", "lat", "principia_1726_lat",
                    "Lex I: Corpus omne perseverare in statu suo quiescendi vel movendi uniformiter in directum, nisi quatenus illud a viribus impressis cogitur statum suum mutare. Lex II: Mutationem motus proportionalem esse vi motrici impressæ, & fieri secundum lineam rectam qua vis illa imprimitur. Lex III: Actioni contrariam semper & æqualem esse reactionem: sive corporum duorum actiones in se mutuo semper esse æquales & in partes contrarias dirigi.",
                    "Law I: Every body perseveres in its state of rest, or of uniform motion in a right line, unless it is compelled to change that state by forces impressed thereon. Law II: The alteration of motion is ever proportional to the motive force impressed; and is made in the direction of the right line in which that force is impressed. Law III: To every action there is always opposed an equal reaction: or the mutual actions of two bodies upon each other are always equal, and directed to contrary parts.",
                ),
                ExpandedLocusSeed(
                    "lib1.lemma1_prop11", "Lib. I Lemma I & Prop. XI (First/Ultimate Ratios & Elliptical Gravity)", "PROPOSITION", "lat", "principia_1726_lat",
                    "Lemma I: Quantitates, ut & quantitatum rationes, quæ ad æqualitatem tempore quovis finito constanter tendunt, & ante finem temporis illius propius ad invicem accedunt quam pro data quavis differentia, fiunt ultimo æquales. Propositio XI, Problema VI: Revolvatur corpus in ellipsi: requiritur lex vis centripetæ tendentis ad umbilicum ellipseos. Invenitur vis reciproce ut quadratum distantiæ a centro umbilici.",
                    "Lemma I: Quantities, and the ratios of quantities, which in any finite time converge continually to equality, and before the end of that time approach nearer to each other than by any given difference, become ultimately equal. Proposition XI, Problem VI: If a body revolves in an ellipse, it is required to find the law of the centripetal force tending to the focus of the ellipse: the centripetal force is reciprocally as the square of the distance from the focus.",
                ),
                ExpandedLocusSeed(
                    "lib3.regulae_scholium", "Lib. III Regulæ Philosophandi & Scholium Generale", "AXIOM", "lat", "principia_1726_lat",
                    "Regula I: Causas rerum naturalium non plures admitti debere, quam quæ & veræ sint & earum phænomenis explicandis sufficiant. Natura enim simplex est & rerum causis superfluis non luxuriat. Scholium Generale: Rationem vero harum gravitatis proprietatum ex phænomenis nondum potui deducere, & hypotheses non fingo. Satis est quod gravitas revera existat, & agat secundum leges a nobis expositas, & ad corporum cælestium & maris nostri motus omnes sufficiat.",
                    "Rule I: We are to admit no more causes of natural things than such as are both true and sufficient to explain their appearances; for Nature is pleased with simplicity, and affects not the pomp of superfluous causes. General Scholium: Hitherto I have not been able to discover the cause of those properties of gravity from phenomena, and I frame no hypotheses (hypotheses non fingo). It is enough that gravity does really exist, and act according to the laws which we have explained, and abundantly serves to account for all the motions of the celestial bodies, and of our sea.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "newton.fluxiones_lat",
            domainCode = "FORMAL",
            formCode = "TREATISE",
            canonicalTitle = "De Analysi per Æquationes Infinitas & Methodus Fluxionum (Original Latin Calculus)",
            author = "Isaacus Newtonus (Sir Isaac Newton)",
            origLang = "lat",
            eraYear = 1671,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Latin: William Jones Analysis per Quantitatum Series, Fluxiones ac Differentias (Londini, 1711 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "de_analysi.regula1", "De Analysi Regula I (Quadrature Integral Power Rule)", "PROPOSITION", "lat", "jones_1711_lat",
                    "Regula I. Quadratura Curvarum Simplicium: Si ax^(m/n) = y; erit (an / (m + n)) x^((m + n)/n) = Area ABD. Res pariter se habet in curvis compositis ex pluribus hujusmodi terminis, quorum summa vel differentia dat totam aream curvilineam.",
                    "Rule I. Quadrature of Simple Curves: If y = a x^(m/n), then the integral area ABD under the curve will be (a n / (m + n)) x^((m + n)/n). The same holds for compound curves formed by the sum or difference of any finite or infinite series of such terms.",
                ),
                ExpandedLocusSeed(
                    "methodus.fluentes_fluxiones", "Methodus Fluxionum (Fluents, Fluxions & Infinitesimal Moments)", "DEFINITION", "lat", "horsley_1779_lat",
                    "Quantitates mathematicas non ut ex partibus quam minimis constantes, sed ut motu continuo descriptas hic considero. Quantitates hasce, quas ut sensim crescentes indefinito tempore considero, imposterum vocabo Fluentes; & velocitates quibus singulæ Fluentes augentur per motum generantem (quas possum appellare velocitates incrementorum) nominabo Fluxiones. Momenta vero quantitatum fluentium sunt additamenta infinite parva quibus illæ per singula temporis infinite parva intervalla o augentur, scilicet x_dot * o & y_dot * o.",
                    "I consider mathematical quantities here not as consisting of smallest static parts, but as described by continuous motion. Those quantities which I consider as gradually and indefinitely increasing I call Fluents; and the velocities by which each Fluent is augmented by its generating motion (rates of change) I call Fluxions. The moments of fluent quantities are the infinitely small increments x_dot * o and y_dot * o accumulated over each infinitely small interval of time o.",
                ),
                ExpandedLocusSeed(
                    "fundamental.inverse", "De Quadratura Curvarum (Fundamental Theorem: Rate vs. Integral)", "PROPOSITION", "lat", "jones_1711_lat",
                    "Data æquatione fluentes quotcunque quantitates involvente, fluxiones invenire; & contra, datis fluxionibus seu mutationum velocitatibus, fluentes per quadraturam seu integrationem restituere: hæc duo problemata reciproca fundamentum totius analyseos constituunt.",
                    "Given an equation involving any number of fluent quantities, to find their fluxions (rates of change); and conversely, given the fluxions or rates of change over time, to recover the fluents by quadrature (integration): these two reciprocal problems constitute the foundation of all analysis.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "newton.arithmetica_lat",
            domainCode = "LOGIC",
            formCode = "TREATISE",
            canonicalTitle = "Arithmetica Universalis: sive de Compositione et Resolutione Arithmetica (Original Latin)",
            author = "Isaacus Newtonus (Sir Isaac Newton)",
            origLang = "lat",
            eraYear = 1707,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Cantabrigiæ Typis Academicis (1707 Public Domain); English: Joseph Raphson (1720 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "computatio_universalis", "Cap. I (Computatio per Species & Newton's Root-Sum Identities)", "PROPOSITION", "lat", "cantab_1707_lat",
                    "Computatio vel fit per numeros, ut in Arithmetica vulgari, vel per species, ut Analistis mos est: utraque iisdem innititur fundamentis & eodem tendit, Arithmetica definite ac particulariter, Algebra indefinite & universaliter; ita ut omnia fere pronuntiata, & præcipue conclusiones, dici mereantur Theoremata. In omni æquatione summa radicum, summa quadratorum radicum, ac summæ potestatum altiorum ex coefficientibus terminorum per legem recurrentem determinantur.",
                    "Computation is performed either by numbers, as in common Arithmetic, or by symbolic species, as is the custom of Analysts: both rest upon the same foundations and aim at the same end—Arithmetic definitely and particularly, Algebra indefinitely and universally, so that almost all its expressions and conclusions deserve to be called Theorems. In every polynomial equation, the sums of powers of the roots are determined recurrently from the coefficients.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "newton.optice_lat",
            domainCode = "NAT_PHIL",
            formCode = "TREATISE",
            canonicalTitle = "Optice: sive de Reflexionibus, Refractionibus, Inflexionibus & Coloribus Lucis (1706 Latin)",
            author = "Isaacus Newtonus (Latin tr. Samuel Clarke supervised by Newton)",
            origLang = "lat",
            eraYear = 1706,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Londini: Impensis Sam. Smith & Benj. Walford (1706 Public Domain).",
            loci = listOf(
                ExpandedLocusSeed(
                    "lib1.prop2_q31", "Optice Lib. I Prop. II & Quæstio XXXI (Refrangibility & Inter-Corpuscular Forces)", "PROPOSITION", "lat", "optice_1706_lat",
                    "Propositio II, Theorema II: Lumen quod a Sole venit, constat ex radiis diversimode refrangibilibus. Quæstio XXXI: Nonne exiguæ corporum particulæ certas habent vires, potentias, sive facultates, quibus per certam distantiam agunt, non modo in radios luminis ad eos reflectendos, refringendos, & inflectendos, sed etiam mutuo in se ipsas ad plurima Naturæ phænomena edenda? Quemadmodum in Mathematica, ita etiam in Physica investigatio rerum difficilium ea methodo, quæ vocatur Analytica, semper antecedere debet eam, quæ appellatur Synthetica.",
                    "Proposition II, Theorem II: The Light of the Sun consists of Rays differently Refrangible. Query XXXI: Have not the small Particles of Bodies certain Powers, Virtues, or Forces, by which they act at a distance, not only upon the Rays of Light for reflecting, refracting, and inflecting them, but also upon one another for producing a great Part of the Phenomena of Nature? As in Mathematics, so in Natural Philosophy, the investigation of difficult things by the Method of Analysis ought ever to precede the Method of Composition.",
                ),
            ),
        ),

        // =====================================================================
        // IV. EXPANDED CLASSICAL GREEK SCHOLARS (ORIGINAL POLYTONIC GREEK + ENGLISH)
        // =====================================================================
        ExpandedWorkSeed(
            workId = "archimedes.floating_circle_sand",
            domainCode = "MECH",
            formCode = "AXIOMATIC",
            canonicalTitle = "On Floating Bodies, Measurement of a Circle & Sand Reckoner (Περὶ ὀχουμένων • Κύκλου μέτρησις • Ψαμμίτης)",
            author = "Archimedes of Syracuse (Ἀρχιμήδης ὁ Συρακόσιος)",
            origLang = "grc",
            eraYear = -240,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Greek: J. L. Heiberg Archimedis Opera Omnia (1880–1881 PD); English: T. L. Heath (1897 Cambridge PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "floating.1.5_7", "On Floating Bodies I.5–7 (Περὶ τῶν ὀχουμένων — Buoyancy Law)", "PROPOSITION", "grc", "heiberg_1881_grc",
                    "Τῶν στερεῶν μεγεθέων τὰ ἰσοβαρῆ τῷ ὑγρῷ ἀφεθέντα ἐς τὸ ὑγρὸν βαπτισθήσεται, ὥστε μηδὲν αὐτῶν ὑπερέχειν τᾶς τοῦ ὑγροῦ ἐπιφανείας, καὶ οὐκ οἰσθήσεται ἐπὶ τὸ κάτω. Τὰ δὲ βαρύτερα τοῦ ὑγροῦ ἀφεθέντα ἐς τὸ ὑγρὸν οἰσθήσεται κάτω, ἔστε κα ἔλθῃ ἐπὶ τὸ κάτω, καὶ ἔσται ἐν τῷ ὑγρῷ κουφότερα τοσούτῳ, ὅσον ἔχει τὸ βάρος τὸ ὑγρὸν τὸ ἴσον ὄγκον ἔχον τῷ στερεῷ μεγέθει.",
                    "Any solid of equal specific weight with a fluid will, if let down into the fluid, sink until none of it projects above the surface, without sinking further. A solid heavier than a fluid will, if placed in it, descend to the bottom, and the solid will, when weighed in the fluid, be lighter than its true weight by the weight of the fluid displaced by an equal volume.",
                ),
                ExpandedLocusSeed(
                    "circle.1_3", "Measurement of a Circle Props. 1 & 3 (Κύκλου μέτρησις — Bounds on π)", "PROPOSITION", "grc", "heiberg_1881_grc",
                    "Πᾶς κύκλος ἴσος ἐστὶ τριγώνῳ ὀρθογωνίῳ, οὗ ἡ μὲν ἐκ τοῦ κέντρου ἴση μιᾷ τῶν περὶ τὴν ὀρθήν, ἡ δὲ περίμετρος τῇ βάσει. Παντὸς κύκλου ἡ περίμετρος τῆς διαμέτρου τριπλασίων ἐστὶ καὶ ἔτι ὑπερέχει ἐλάσσονι μὲν ἢ ἑβδόμῳ μέρει τῆς διαμέτρου, μείζονι δὲ ἢ δέκα ἑβδομηκοστομόνοις.",
                    "Proposition 1: The area of any circle is equal to a right-angled triangle in which one of the sides about the right angle is equal to the radius, and the base to the circumference. Proposition 3: The ratio of the circumference of any circle to its diameter is less than 3 and 1/7, but greater than 3 and 10/71.",
                ),
                ExpandedLocusSeed(
                    "psammites.heliocentric", "The Sand Reckoner §1 (Ψαμμίτης — Aristarchus Heliocentric Cosmos)", "CHAPTER", "grc", "heiberg_1881_grc",
                    "Ἀρίσταρχος δὲ ὁ Σάμιος ὑποθέσιάς τινας ἐξέδωκεν γραψάμενος, ἐκ τῶν ὑποκειμένων συμβαίνει τὸν κόσμον πολλαπλάσιον εἶμεν τοῦ νῦν εἰρημένου. ὑποτίθεται γὰρ τὰ μὲν ἀπλανέα τῶν ἄστρων καὶ τὸν ἅλιον μένειν ἀκίνητον, τὰν δὲ γᾶν περιφέρεσθαι περὶ τὸν ἅλιον κατὰ κύκλου περιφέρειαν, ὅς ἐστιν ἐν μέσῳ τῷ δρόμῳ κείμενος.",
                    "Aristarchus of Samos brought out a treatise consisting of certain hypotheses, wherein it appears as a consequence of the assumptions made that the universe is many times greater than the one just mentioned. His hypotheses are that the fixed stars and the Sun remain unmoved, and that the Earth revolves about the Sun on the circumference of a circle, the Sun lying in the middle of the orbit.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "aristotle.physics_metaphysics",
            domainCode = "NAT_PHIL",
            formCode = "TREATISE",
            canonicalTitle = "Physics & Metaphysics (Φυσικὴ ἀκρόασις & Τὰ μετὰ τὰ φυσικά — Nature, Motion, Time & Being)",
            author = "Aristotle of Stagira (Ἀριστοτέλης)",
            origLang = "grc",
            eraYear = -335,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Greek: Immanuel Bekker Berlin Academy (1831 PD); English: R. P. Hardie & W. D. Ross (Oxford 1908–1930 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "phys.2.1_3.1_4.11", "Physics II.1, III.1 & IV.11 (Nature, Motion & Time)", "DEFINITION", "grc", "bekker_1831_grc",
                    "Ἔστι δ’ ἡ φύσις ἀρχή τις καὶ αἰτία τοῦ κινεῖσθαι καὶ ἠρεμεῖν ἐν ᾧ ὑπάρχει πρώτως καθ’ αὑτὸ καὶ μὴ κατὰ συμβεβηκός. … Ἡ τοῦ δυνάμει ὄντος ἐντελέχεια, ᾗ τοιοῦτον, κίνησίς ἐστιν. … Τοῦτο γάρ ἐστιν ὁ χρόνος, ἀριθμὸς κινήσεως κατὰ τὸ πρότερον καὶ ὕστερον.",
                    "Nature is a principle and inner cause of motion and of rest in that to which it belongs primarily, in virtue of itself and not accidentally... The fulfillment (entelecheia) of what exists potentially, insofar as it exists potentially, is motion... For time is just this: the number of motion in respect of before and after.",
                ),
                ExpandedLocusSeed(
                    "metaph.1.1_4.3", "Metaphysics I.1 & IV.3 (980a21 & 1005b19 — Wonder & Non-Contradiction)", "AXIOM", "grc", "bekker_1831_grc",
                    "Πάντες ἄνθρωποι τοῦ εἰδέναι ὀρέγονται φύσει. σημεῖον δ’ ἡ τῶν αἰσθήσεων ἀγάπησις. … Τὸ γὰρ αὐτὸ ἅμα ὑπάρχειν τε καὶ μὴ ὑπάρχειν ἀδύνατον τῷ αὐτῷ καὶ κατὰ τὸ αὐτό· αὕτη δὴ πασῶν ἐστι βεβαιοτάτη τῶν ἀρχῶν.",
                    "All human beings by nature desire to know. An indication of this is the delight we take in our senses... It is impossible for the same attribute both to belong and not to belong to the same subject at the same time and in the same respect: this is the most certain of all first principles.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "plato.timaeus_republic",
            domainCode = "FORMAL",
            formCode = "DIALOGUE",
            canonicalTitle = "Timaeus & Republic (Τίμαιος & Πολιτεία — Geometric Polyhedra, Divided Line & Cave)",
            author = "Plato of Athens (Πλάτων)",
            origLang = "grc",
            eraYear = -360,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Greek: John Burnet Oxford Classical Texts (1902–1903 PD); English: Benjamin Jowett (1892 3rd ed. PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "timaeus.27d_37d_53c", "Timaeus 27d, 37d & 53c (Being/Becoming, Time & Geometric Solids)", "DIALOGUE", "grc", "burnet_1902_grc",
                    "Τί τὸ ὂν ἀεί, γένεσιν δὲ οὐκ ἔχον, καὶ τί τὸ γιγνόμενον μὲν ἀεί, ὂν δὲ οὐδέποτε; … εἰκὼ δ’ ἐπινοεῖ κινητήν τινα αἰῶνος ποιῆσαι, καὶ διακοσμῶν ἅμα οὐρανὸν ποιεῖ μένοντος αἰῶνος ἐν ἑνὶ κατ’ ἀριθμὸν ἰοῦσαν αἰώνιον εἰκόνα, τοῦτον ὃν δὴ χρόνον ὠνομάκαμεν. … πρῶτον μὲν δὴ πῦρ καὶ γῆ καὶ ὕδωρ καὶ ἀὴρ ὅτι σώματά ἐστι, δῆλον που καὶ παντί· τὸ δὲ τοῦ σώματος εἶδος πᾶν καὶ βάθος ἔχει, τὸ δὲ βάθος αὖ πᾶσα ἀνάγκη τὴν ἐπίπεδον περιειληφέναι φύσιν, ἡ δὲ ὀρθὴ τῆς ἐπιπέδου βάσις ἐκ τριγώνων συνέστηκεν.",
                    "What is that which always is and has no becoming; and what is that which is always becoming and never is?... He resolved to make a moving image of eternity, and while ordering the heavens he made an image moving according to number—that which we have named Time... First then, it is plain to everyone that fire and earth and water and air are solid bodies; every form of body possesses depth, depth is bounded by plane surfaces, and every rectilinear plane surface is composed of triangles.",
                ),
                ExpandedLocusSeed(
                    "republic.509d_514a", "Republic VI.509d & VII.514a (Divided Line & Allegory of the Cave)", "DIALOGUE", "grc", "burnet_1902_grc",
                    "Ὥσπερ τοίνυν γραμμὴν δίχα τετμημένην λαβὼν ἄνισα τμήματα, πάλιν τέμνε ἑκάτερον τὸ τμῆμα ἀνὰ τὸν αὐτὸν λόγον, τό τε τοῦ ὁρωμένου γένους καὶ τὸ τοῦ νοουμένου. … Μετὰ ταῦτα δή, εἶπον, ἀπείκασον τοιούτῳ πάθει τὴν ἡμετέραν φύσιν παιδείας τε πέρι καὶ ἀπαιδευσίας· ἰδὲ γὰρ ἀνθρώπους οἷον ἐν καταγείῳ οἰκήσει σπηλαιώδει, ἀναπεπταμένην πρὸς τὸ φῶς τὴν εἴσοδον ἐχούσῃ μακρὰν παρὰ πᾶν τὸ σπήλαιον.",
                    "Now take a line cut into two unequal segments, one for the visible order and the other for the intelligible, and divide each segment again in the same ratio according to relative clearness and obscurity... Next, compare our nature in respect of education and its lack to an experience such as this: behold human beings living in an underground cave-like dwelling with its entrance open toward the light across the whole width of the cave.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "ptolemy.almagest",
            domainCode = "NAT_PHIL",
            formCode = "TREATISE",
            canonicalTitle = "Almagest — Mathematike Syntaxis (Μαθηματικὴ Σύνταξις — Spherical Heavens & Chord Theorem)",
            author = "Claudius Ptolemy of Alexandria (Κλαύδιος Πτολεμαῖος)",
            origLang = "grc",
            eraYear = 150,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Greek: J. L. Heiberg Claudii Ptolemaei Syntaxis Mathematica (1898 Teubner PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "1.3_10", "Almagest I.3 & I.10 (Spherical Rotation & Cyclic Quadrilateral Chords)", "PROPOSITION", "grc", "heiberg_1898_grc",
                    "Ὅτι μὲν σφαιροειδῶς ὁ οὐρανὸς κινεῖται, ἐκ τῆς τῶν ἀπλανῶν ἀστέρων κυκλοφορίας καταλαμβάνεται. … Ἔστω κύκλος καὶ ἐν αὐτῷ ἐγγεγράφθω τετράπλευρον τυχὸν τὸ ΑΒΓΔ, καὶ ἐπεζεύχθωσαν αἱ ΑΓ καὶ ΒΔ· λέγω, ὅτι τὸ ὑπὸ τῶν ΑΓ καὶ ΒΔ περιεχόμενον ὀρθογώνιον ἴσον ἐστὶ συναμφοτέροις τοῖς ὑπό τε τῶν ΑΒ, ΔΓ καὶ τῶν ΑΔ, ΒΓ.",
                    "That the heavens move spherically is apprehended from the circular revolution of the stars around one and the same pole... Ptolemy's Chord Theorem (I.10): Let ABCD be any cyclic quadrilateral inscribed in a circle, with diagonals AC and BD drawn. I say that the rectangle contained by the diagonals AC and BD is equal to the sum of the rectangles contained by the opposite sides AB·DC and AD·BC.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "hippocrates.aphorisms_oath",
            domainCode = "LIFE",
            formCode = "AXIOMATIC",
            canonicalTitle = "Aphorisms & Oath (Ἀφορισμοί & Ὅρκος — Clinical Observation & Medical Ethics)",
            author = "Hippocrates of Cos (Ἱπποκράτης ὁ Κῷος)",
            origLang = "grc",
            eraYear = -400,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Greek: Émile Littré Oeuvres complètes d'Hippocrate (1839–1861 PD); English: Francis Adams (1849 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "aph.1.1_oath", "Aphorisms I.1 & Hippocratic Oath", "AXIOM", "grc", "littre_1844_grc",
                    "Ὁ βίος βραχύς, ἡ δὲ τέχνη μακρή, ὁ δὲ καιρὸς ὀξύς, ἡ δὲ πεῖρα σφαλερή, ἡ δὲ κρίσις χαλεπή. Δεῖ δὲ οὐ μόνον ἑωυτὸν παρέχειν τὰ δέοντα ποιεῦντα, ἀλλὰ καὶ τὸν νοσέοντα, καὶ τοὺς παρεόντας, καὶ τὰ ἔξωθεν. … Διαιτήμασί τε χρήσομαι ἐπ’ ὠφελείῃ καμνόντων κατὰ δύναμιν καὶ κρίσιν ἐμήν, ἐπὶ δηλήσει δὲ καὶ ἀδικίῃ εἴρξειν.",
                    "Life is short, the art long, opportunity fleeting, experiment perilous, judgment difficult. The physician must not only be prepared to do what is right himself, but also to make the patient, the attendants, and external circumstances cooperate... I will apply clinical regimens for the benefit of the sick according to my ability and judgment, and keep them from harm and injustice.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "apollonius.conics",
            domainCode = "FORMAL",
            formCode = "AXIOMATIC",
            canonicalTitle = "Conics — Konika Book I (Κωνικά — Unified Cone Generation of Parabola, Hyperbola & Ellipse)",
            author = "Apollonius of Perga (Ἀπολλώνιος ὁ Περγαῖος)",
            origLang = "grc",
            eraYear = -200,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Greek: J. L. Heiberg Apollonii Pergaei quae Graece exstant (1891 Teubner PD); English: T. L. Heath (1896 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "1.11_13", "Conics I.11–13 (Παραβολή • Ὑπερβολή • Ἔλλειψις)", "PROPOSITION", "grc", "heiberg_1891_grc",
                    "Ἐὰν κῶνος ἐπιπέδῳ τμηθῇ διὰ τοῦ ἄξονος, τμηθῇ δὲ καὶ ἑτέρῳ ἐπιπέδῳ τέμνοντι τὴν βάσιν τοῦ κώνου… τὸ ἀπὸ τῆς καταγομένης τετράγωνον ἴσον ἐστὶ τῷ ὑπὸ τῆς ὀρθίας καὶ τῆς ἀπολαμβανομένης· καλείσθω δὲ ἡ τοιαύτη τομὴ παραβολή. Ἐὰν δὲ ὑπερβάλλῃ εἴδει ὁμοίῳ, καλείσθω ὑπερβολή· ἐὰν δὲ ἐλλείπῃ, καλείσθω ἔλλειψις.",
                    "If a cone is cut by a plane through its axis and by another plane cutting the base: when the square on the ordinate equals the rectangle applied to the latus rectum (y^2 = p x), let such a section be called a Parabola; when the square exceeds by a figure similar to that contained by the diameter and parameter, let it be called a Hyperbola; and when it falls short, let it be called an Ellipse.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "diophantus.arithmetica",
            domainCode = "LOGIC",
            formCode = "TREATISE",
            canonicalTitle = "Arithmetica (Ἀριθμητικά — Syncopated Symbolic Algebra & Sum of Rational Squares)",
            author = "Diophantus of Alexandria (Διόφαντος ὁ Ἀλεξανδρεύς)",
            origLang = "grc",
            eraYear = 250,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Greek: Paul Tannery Diophanti Alexandrini Opera Omnia (1893 Teubner PD); English: T. L. Heath (1910 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "2.8", "Arithmetica II.8 (Splitting a Given Square into Two Squares)", "PROPOSITION", "grc", "tannery_1893_grc",
                    "Τὸν ἐπιταχθέντα τετράγωνον διαιρῆσαι εἰς δύο τετραγώνους. Ἐπιτετάχθω δὴ τὸν ιςʹ διαιρῆσαι εἰς δύο τετραγώνους. Καὶ τεθείσθω ὁ πρῶτος ἀριθμοῦ τετράγωνος α, ὁ ἄρα ἕτερος ἕξει μονάδας ιςʹ λείψει ἀριθμοῦ τετραγώνου α· δεῖ ἄρα τὰς ιςʹ λείψει δυνάμεως μιᾶς ἴσας εἶναι τετραγώνῳ.",
                    "To divide a given square number into two squares (the celebrated locus beside which Fermat wrote his Last Theorem margin note). Let it be required to divide 16 into two squares: set the first to be x^2, so the second is 16 - x^2; form the square of (m x - 4) to obtain rational solutions such as 256/25 and 144/25 whose sum is 16.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "heraclitus.fragments",
            domainCode = "NAT_PHIL",
            formCode = "AXIOMATIC",
            canonicalTitle = "On Nature — Surviving Cosmic & Logos Fragments (Περὶ φύσεως — Logos, River Flux & Measure)",
            author = "Heraclitus of Ephesus (Ἡράκλειτος ὁ Ἐφέσιος)",
            origLang = "grc",
            eraYear = -500,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Greek: Hermann Diels Fragmente der Vorsokratiker (1903 PD); English: John Burnet Early Greek Philosophy (1920 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "dk.b1_b12_b30_b51", "Fragments DK B1, B12, B30 & B51 (Logos, River & Harmonic Tension)", "AXIOM", "grc", "diels_1903_grc",
                    "Τοῦ δὲ λόγου τοῦδ’ ἐόντος ἀεὶ ἀξύνετοι γίνονται ἄνθρωποι, γινομένων γὰρ πάντων κατὰ τὸν λόγον τόνδε… Ποταμοῖσι τοῖσιν αὐτοῖσιν ἐμβαίνουσιν ἕτερα καὶ ἕτερα ὕδατα ἐπιρρεῖ. … Κόσμον τόνδε, τὸν αὐτὸν ἁπάντων, οὔτε τις θεῶν οὔτε ἀνθρώπων ἐποίησεν, ἀλλ’ ἦν ἀεὶ καὶ ἔστιν καὶ ἔσται πῦρ ἀείζωον, ἁπτόμενον μέτρα καὶ ἀποσβεννύμενον μέτρα. … Παλίντροπος ἁρμονίη ὅκωσπερ τόξου καὶ λύρης.",
                    "Though this Logos holds forever, people prove uncomprehending, even though all things come to pass in accordance with this Logos... Upon those who step into the same rivers, different and ever different waters flow... This world-order, the same for all, neither any god nor man made, but it always was and is and shall be: an ever-living fire, kindling in measures and going out in measures... There is a back-stretched harmony in tension, as of the bow and the lyre.",
                ),
            ),
        ),
        ExpandedWorkSeed (
            workId = "archimedes.floating_bodies",
            domainCode = "math_phys",
            formCode = "TREATISE",
            canonicalTitle = "On Floating Bodies & Hydrostatic Equilibrium (Περὶ τῶν ἐπιπλεόντων σωμάτων I.3–I.7)",
            author = "Archimedes of Syracuse (Ἀρχιμήδης ὁ Συρακόσιος)",
            origLang = "grc",
            eraYear = -250,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Greek: J. L. Heiberg Archimedis Opera Omnia (1910–1915 PD); English: T. L. Heath Works of Archimedes (1897 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "book1.prop5_prop7", "Book I Propositions 5 & 7 (Buoyant Displacement = Weight of Displaced Fluid)", "AXIOM", "grc", "heiberg_grc",
                    "Τὰ ἰσοβαρῆ τῷ ὑγρῷ ἀφεθέντα εἰς τὸ ὑγρὸν καταδύσεται ὥστε μηδὲν ὑπερέχειν ὑπὲρ τὴν ἐπιφάνειαν. Τὰ κουφότερα τοῦ ὑγροῦ ἀφεθέντα εἰς τὸ ὑγρὸν ἐπὶ τοσοῦτον καταδύσεται ὥστε τοσοῦτον ὄγκον τοῦ ὑγροῦ ὅσον ἂν ἔχῃ τὸ βάρος πρὸς ὅλον τὸ μέγεθος. Τὰ βαρύτερα τοῦ ὑγροῦ ἀφεθέντα εἰς τὸ ὑγρὸν οἰσθήσεται κάτω, καὶ ἔσται κουφότερα ἐν τῷ ὑγρῷ τοσούτῳ ὅσον ἐστὶ τὸ βάρος τοῦ ὑγροῦ τοῦ ἔχοντος τὸν αὐτὸν ὄγκον.",
                    "Any solid lighter than a fluid will, if placed in the fluid, be so far immersed that the weight of the solid equals the weight of the fluid displaced. A solid heavier than a fluid will descend to the bottom, and when weighed in the fluid will be lighter than its true weight by the weight of the fluid displaced.",
                ),
            ),
        ),
        ExpandedWorkSeed (
            workId = "maxwell.dynamical_em_field",
            domainCode = "eng_physics",
            formCode = "PAPER",
            canonicalTitle = "A Dynamical Theory of the Electromagnetic Field (Part VI: Electromagnetic Theory of Light)",
            author = "James Clerk Maxwell",
            origLang = "eng",
            eraYear = 1865,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Public Domain: Philosophical Transactions of the Royal Society of London (1865).",
            loci = listOf(
                ExpandedLocusSeed(
                    "part6.transverse_wave", "Part VI §§91–97 (Curl Coupling & Electromagnetic Velocity c = 1/sqrt(mu*eps))", "AXIOM", "eng", "royal_soc_1865",
                    "The agreement of the results seems to show that light and magnetism are affections of the same substance, and that light is an electromagnetic disturbance propagated through the field according to electromagnetic laws: curl E = -dB/dt, curl H = J + dD/dt.",
                    "The agreement of the results seems to show that light and magnetism are affections of the same substance, and that light is an electromagnetic disturbance propagated through the field according to electromagnetic laws: curl E = -dB/dt, curl H = J + dD/dt.",
                ),
            ),
        ),
        ExpandedWorkSeed (
            workId = "boole.laws_of_thought",
            domainCode = "cs_logic",
            formCode = "TREATISE",
            canonicalTitle = "An Investigation of the Laws of Thought (Ch. II–III: Symbolic Binary Algebra)",
            author = "George Boole",
            origLang = "eng",
            eraYear = 1854,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Public Domain: Walton and Maberly, London (1854).",
            loci = listOf(
                ExpandedLocusSeed(
                    "ch2.idempotence", "Chapter II Proposition IV (Idempotent Law x^2 = x & Binary 0/1 Truth)", "AXIOM", "eng", "boole_1854_pd",
                    "If an elective symbol x denote a class of things, its consecutive repetition selects identically the same class, giving the fundamental equation x^2 = x, or x(1 - x) = 0, whose only arithmetical roots are 0 and 1.",
                    "If an elective symbol x denote a class of things, its consecutive repetition selects identically the same class, giving the fundamental equation x^2 = x, or x(1 - x) = 0, whose only arithmetical roots are 0 and 1.",
                ),
            ),
        ),
        ExpandedWorkSeed (
            workId = "hippocrates.aphorisms",
            domainCode = "bio_med",
            formCode = "TREATISE",
            canonicalTitle = "Aphorisms & On Airs, Waters, Places (Ἀφορισμοί I.1 & Περὶ ἀέρων, ὑδάτων, τόπων)",
            author = "Hippocrates of Kos (Ἱπποκράτης ὁ Κῷος)",
            origLang = "grc",
            eraYear = -400,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Greek: Littré Oeuvres complètes d'Hippocrate (1839–1861 PD); English: Francis Adams (1849 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "aph.1_1", "Aphorism I.1 (Art Is Long, Life Is Short & Empiricism of Winds and Waters)", "AXIOM", "grc", "littre_pd_grc",
                    "Ὁ βίος βραχύς, ἡ δὲ τέχνη μακρή, ὁ δὲ καιρὸς ὀξύς, ἡ δὲ πεῖρα σφαλερή, ἡ δὲ κρίσις χαλεπή. Δεῖ δὲ οὐ μόνον ἑωυτὸν παρέχειν τὰ δέοντα ποιεῦντα, ἀλλὰ καὶ τὸν νοσέοντα, καὶ τοὺς παρεόντας, καὶ τὰ ἔξωθεν.",
                    "Life is short, and Art long; the crisis fleeting; experience perilous, and decision difficult. The physician must not only be prepared to do what is right himself, but also make the patient, the attendants, and external environmental conditions cooperate.",
                ),
            ),
        ),

        // =====================================================================
        // V. PLANETARY MOTION, ALGEBRA, OPTICS, ANALYSIS & HEAT DIFFUSION
        // =====================================================================
        ExpandedWorkSeed(
            workId = "kepler.astronomia_nova",
            domainCode = "MECH",
            formCode = "TREATISE",
            canonicalTitle = "Astronomia Nova (New Astronomy — Laws of Planetary Motion, 1609)",
            author = "Johannes Kepler",
            origLang = "lat",
            eraYear = 1609,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Latin: Frisch Opera Omnia / Caspar (PD); English summary paraphrase of Laws I–II (public domain).",
            loci = listOf(
                ExpandedLocusSeed(
                    "law.1_2", "Laws I & II (Elliptical Orbits & Equal Areas in Equal Times)", "AXIOM", "lat", "kepler_1609_lat",
                    "Planetae orbita non est circulus sed figura ovalis, nempe ellipsis, cuius in altero foco Sol residet; et linea a Sole ad planetam ducta aequalibus temporibus aequales areas verrit.",
                    "The orbit of a planet is not a circle but an oval figure, specifically an ellipse, with the Sun situated at one focus; and the line drawn from the Sun to the planet sweeps out equal areas in equal intervals of time.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "alkhwarizmi.aljabr",
            domainCode = "FORMAL",
            formCode = "TREATISE",
            canonicalTitle = "al-Kitāb al-mukhtaṣar fī ḥisāb al-jabr wa-l-muqābala (Compendious Book on Calculation by Restoration and Balancing, 820)",
            author = "Muḥammad ibn Mūsā al-Khwārizmī",
            origLang = "ara",
            eraYear = 820,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Arabic public-domain historical text; English: Frederic Rosen (1831 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "ch1.roots", "Chapter I (Al-Jabr Restoration & Al-Muqābala Balancing)", "PROPOSITION", "ara", "alkhwarizmi_820_ara",
                    "فوجدت الأعداد التي يحتاج إليها في حساب الجبر والمقابلة على ثلاثة ضروب: وهي جذور وأموال وعدد مفرد لا ينسب إلى جذر ولا إلى مال. فإذا قيل مال وعشرة أجذاره يعدل تسعة وثلاثين درهماً، فبابه أن تنصف الأجذار فتكون خمسة، فتضربها في مثلها فتكون خمسة وعشرين، فتزيدها على تسعة وثلاثين فتكون أربعة وستين، فتأخذ جذرها وهو ثمانية، فتنقص منه نصف الأجذار وهو خمسة، فيبقى ثلاثة وهو جذر المال.",
                    "The quantities required in computation by restoration and balancing are of three kinds: roots, squares, and simple numbers. When one square and ten roots equal thirty-nine dirhams, halve the roots (5), multiply by itself (25), add to thirty-nine (64), take its root (8), and subtract half the roots (5), leaving three as the root of the square.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "ibnalhaytham.manazir",
            domainCode = "NAT_PHIL",
            formCode = "TREATISE",
            canonicalTitle = "Kitāb al-Manāẓir (Book of Optics — Intromission, Camera Obscura & Experimental Method, 1021)",
            author = "Ḥasan Ibn al-Haytham (Alhazen)",
            origLang = "ara",
            eraYear = 1021,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Arabic historical optics witness (PD); English summary paraphrase of Book I rectilinear propagation & camera obscura.",
            loci = listOf(
                ExpandedLocusSeed(
                    "bk1.light", "Book I (Rectilinear Propagation & Aperture Imaging)", "AXIOM", "ara", "alhazen_1021_ara",
                    "إن الضوء يمتد في الأجسام الشفافة على خطوط مستقيمة، ولا يتأتى إثبات ذلك إلا بالاعتبار والتجربة. وإذا سقط ضوء الأجسام المضيئة على ثقب ضيق في موضع مظلم، فإن الصورة تتكون مقلوبة على السطح المقابل بحسب استقامة الشعاع.",
                    "Light propagates through transparent media strictly along straight lines, which can only be established by careful observation and controlled experiment (i'tibār). When light from illuminated objects enters a small aperture into a darkened chamber, an inverted image forms on the opposite surface by rectilinear geometry.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "euler.introductio_mechanica",
            domainCode = "FORMAL",
            formCode = "TREATISE",
            canonicalTitle = "Introductio in Analysin Infinitorum (Introduction to the Analysis of the Infinite, 1748)",
            author = "Leonhard Euler",
            origLang = "lat",
            eraYear = 1748,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Latin: Lausanne 1748 public domain; English: John Blanton translation paraphrase (PD concept).",
            loci = listOf(
                ExpandedLocusSeed(
                    "ch8.identity", "Chapter VIII §138 (Exponential-Trigonometric Relation & Euler's Identity)", "AXIOM", "lat", "euler_1748_lat",
                    "Functio quantitatis variabilis est expressio analytica quomodocumque composita ex illa quantitate variabili et numeris seu quantitatibus constantibus. Posito arcu v = pi, formula exp(i*v) = cos(v) + i*sin(v) reddit exp(i*pi) + 1 = 0.",
                    "A function of a variable quantity is an analytic expression composed in any manner from that variable and constant numbers. Setting the circular arc v = π in exp(i·v) = cos(v) + i·sin(v) yields Euler's unity e^(iπ) + 1 = 0 linking analysis, geometry, and algebra.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "fourier.chaleur1822",
            domainCode = "NAT_PHIL",
            formCode = "TREATISE",
            canonicalTitle = "Théorie analytique de la chaleur (The Analytic Theory of Heat, 1822)",
            author = "Joseph Fourier",
            origLang = "fra",
            eraYear = 1822,
            licenseTag = "PD-PRE1931",
            licenseNotes = "French: Firmin Didot (Paris, 1822 PD); English: Alexander Freeman (Cambridge, 1878 PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "disc.1", "Preliminary Discourse (Universal Heat Diffusion & Harmonic Decomposition)", "AXIOM", "fra", "fourier_1822_fra",
                    "L'analyse mathématique est aussi étendue que la nature elle-même; elle définit tous les rapports sensibles, mesure les temps, les espaces, les forces, les températures. Les lois de la propagation de la chaleur sont exprimées par des équations différentielles linéaires dont les solutions se décomposent en séries trigonométriques simples.",
                    "Mathematical analysis is as extensive as nature itself; it defines all perceptible relations and measures times, spaces, forces, and temperatures. The laws governing heat conduction are expressed by linear partial differential equations whose solutions decompose cleanly into superpositions of simple trigonometric harmonics.",
                ),
            ),
        ),
        // =====================================================================
        // VII. ETHICS, PSYCHOLOGY, HISTORY, TALOS, ORAL TRADITIONS, AESOP,
        //      GLASS, CHEMISTRY & BACKYARD NATURALISM (r7 FOUNDATIONS)
        // =====================================================================
        ExpandedWorkSeed(
            workId = "fable.aesop_canon",
            domainCode = "ETHICS",
            formCode = "FABLE",
            canonicalTitle = "Aesop's Fables — Practical Ethics, Signal Trust & Proportionality",
            author = "Aesopic Tradition (Gutenberg #21 / Townsend Trans. PD)",
            origLang = "grc",
            eraYear = -580,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Public Domain classical canon cross-referenced with Gutenberg #21 (Townsend 1867).",
            loci = listOf(
                ExpandedLocusSeed(
                    "crow_pitcher", "The Crow and the Pitcher (Patience & Displacement)", "FABLE", "eng", "aesop_pd",
                    "A thirsty crow found a pitcher with water resting too low for its beak. Dropping small pebbles one by one into the vessel, the crow steadily raised the surface until it could drink in safety.",
                    "Ethical & Physical Synthesis: Incremental patient effort + Archimedean displacement (V_displaced = V_pebble -> h = V / A_cross). Corvids demonstrate multi-step affordance reasoning observable in one's own backyard.",
                ),
                ExpandedLocusSeed(
                    "cry_wolf", "The Boy Who Cried Wolf (Signal Trust & Epistemic Calibration)", "FABLE", "eng", "aesop_pd",
                    "A shepherd boy repeatedly called wolf for amusement. When a wolf truly arrived, the villagers had learned to discount the alarm and did not come.",
                    "Psychological & Engineering Synthesis: High false-alarm rates cause habituation and shift listener thresholds. Honest systems mark uncertainty as UNCERTAIN instead of fabricating confident alarms.",
                ),
                ExpandedLocusSeed(
                    "oak_reed", "The Oak and the Reed (Compliance Over Rigidity)", "FABLE", "eng", "aesop_pd",
                    "The rigid oak mocked the bending reeds until a gale uprooted the oak while the flexible reeds bowed and sprang upright when calm returned.",
                    "Structural & Emotional Synthesis: Controlled compliance and damping survive sudden gusts better than brittle rigidity — in riparian wetlands, mobile robotics, and human resilience.",
                ),
                ExpandedLocusSeed(
                    "wind_sun", "The North Wind and the Sun (Persuasion Over Force)", "FABLE", "eng", "aesop_pd",
                    "The harder the North Wind blew, the tighter the traveler clutched his cloak; gentle steady warmth from the Sun moved him to set it aside freely.",
                    "Ethical Stewardship: Coercion breeds resistance; respectful clarity and warmth invite cooperation.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "oral.talos_and_world_traditions",
            domainCode = "ETHICS",
            formCode = "ORAL",
            canonicalTitle = "Talos & World Oral Traditions (Argonautica, Griot Memory & CARE)",
            author = "World Oral Lineages & Classical Myth (Public Domain)",
            origLang = "grc",
            eraYear = -260,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Public Domain Argonautica tradition; non-proprietary respect notes honoring living oral custodians per CARE Principles.",
            loci = listOf(
                ExpandedLocusSeed(
                    "talos_crete", "Talos, Bronze Guardian of Crete (Argonautica IV)", "MYTH", "eng", "oral_pd",
                    "Forged of bronze by Hephaestus to circle Crete thrice daily, Talos hurled boulders at approaching ships without pausing to discern friend from stranger. His entire vitality hung on a single ankle-pin sealing his ichor.",
                    "Composite Caution: Talos endures as humanity's oldest fable of embodied automation lacking empathy or epistemic restraint. Strength requires clear stop conditions (E-stop), non-assuming perception, and humility.",
                ),
                ExpandedLocusSeed(
                    "griot_memory", "Griot, Bardic & Indigenous Oral Continuity", "TRADITION", "eng", "care_notes",
                    "Across Africa, the Americas, Oceania, Europe, and Asia, skilled oral historians preserved seasonal calendars, watershed lore, genealogy, and ethical law across centuries through rhythmic structure and community verification.",
                    "Attribution Covenant: Oral knowledge is not ownerless raw data. Preserve, Attribute, Ask, Return — distinguish respectful public references from knowledge rightly held inside community protocol.",
                ),
                ExpandedLocusSeed(
                    "interdependence", "Panchatantra & Ecological Reciprocity Tales", "FABLE", "eng", "oral_pd",
                    "Traditional fable cycles teach that cleverness divorced from loyalty or stewardship turns destructive, while small creatures cooperating undo snares stronger than any single one of them.",
                    "Systems Lesson: Resilient communities and multi-node ecosystems thrive on mutual aid, honest signaling, and shared boundaries.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "phil.ethics_fundamentals",
            domainCode = "ETHICS",
            formCode = "TREATISE",
            canonicalTitle = "Foundations of Ethics — Phronesis, Restraint & Non-Assuming Action",
            author = "Aristotle, Epictetus, Marcus Aurelius & Senvia Stewardship Notes",
            origLang = "grc",
            eraYear = -340,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Derived from Public Domain Greek/Roman ethics (Gutenberg #8438) + Senvia non-assuming covenant.",
            loci = listOf(
                ExpandedLocusSeed(
                    "phronesis", "Practical Wisdom (Phronesis) & Proportion", "AXIOM", "eng", "ethics_pd",
                    "Aristotle placed phronesis — discerning the fitting action within real circumstance — between recklessness and paralysis. Rules without context harm; context without conscience drifts.",
                    "Engineering Meaning: Every safety margin and recommendation must weigh real context, uncertainty, and consequences rather than blindly optimizing one metric.",
                ),
                ExpandedLocusSeed(
                    "stoic_control", "Epictetus & Marcus Aurelius — Epistemic Boundaries", "AXIOM", "eng", "ethics_pd",
                    "Distinguish clearly between what lies within verified control and what remains external or uncertain. Act diligently on the former; suspend hasty judgment on the latter.",
                    "Maps directly onto CAB-01 and passive robotics: report UNDETERMINED_ABSTAIN when evidence is incomplete.",
                ),
                ExpandedLocusSeed(
                    "non_assuming", "The Non-Assuming Robotics & AI Covenant", "AXIOM", "eng", "senvia_ethics",
                    "If we are not certain, we cannot make assumptions. Never toggle unmapped hardware pins blindly, never overwrite contradictory direct observations, and never present creative synthesis as verified fact.",
                    "Nocere Ne. Offendere Ne. — Build to assist, verify before asserting, and keep human agency sovereign.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "psych.principles_cognition",
            domainCode = "PSYCH",
            formCode = "TREATISE",
            canonicalTitle = "Foundations of Psychology — Attention, Habit, Affordances & Calibration",
            author = "William James (1890 PD), J.J. Gibson & Epistemic Calibration Studies",
            origLang = "eng",
            eraYear = 1890,
            licenseTag = "PD-PRE1931",
            licenseNotes = "William James Principles of Psychology (PD, Gutenberg #57628) + modern OER-cross-referenced summaries.",
            loci = listOf(
                ExpandedLocusSeed(
                    "james_attention", "Selective Attention & Habit Formation (William James)", "CHAPTER", "eng", "james_1890_pd",
                    "My experience is what I agree to attend to. Repeated actions etch pathways in nervous tissue, turning conscious effort into effortless habit for good or ill.",
                    "Practical Reflection: Quiet interfaces and gentle curiosity cultivate steadier thinking than shrill notification spam.",
                ),
                ExpandedLocusSeed(
                    "affordances", "Ecological Affordances (J.J. Gibson)", "CONCEPT", "eng", "psych_synthesis",
                    "An organism perceives its environment directly in terms of what actions its own body can safely support — a branch affords perching for a wren, not for a deer.",
                    "Robot Link: Before attempting an action, ask 'Who am I, Where am I, and What can my verified body actually do safely?'",
                ),
                ExpandedLocusSeed(
                    "calibration", "Epistemic Calibration & Humility Under Uncertainty", "CONCEPT", "eng", "psych_synthesis",
                    "Human and machine minds systematically overestimate certainty on unfamiliar problems. Checking base rates, seeking independent witnesses, and tracking error feedback restore calibration.",
                    "Cross-referenced with Aesop's Boy Who Cried Wolf and CAB-01 UncertaintyVector5D thresholds.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "hist.story_of_mankind_vanloon",
            domainCode = "HISTORY",
            formCode = "HISTORY",
            canonicalTitle = "The Story of Mankind — Shared Memory, Craft & Conscience",
            author = "Hendrik Willem van Loon (1921 Public Domain)",
            origLang = "eng",
            eraYear = 1921,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Public Domain 1921 edition (Project Gutenberg #754).",
            loci = listOf(
                ExpandedLocusSeed(
                    "tools", "From Flaked Stone to Kiln & Script", "CHAPTER", "eng", "vanloon_1921_pd",
                    "Human history climbs slowly: speech preserves memory, stone and fire reshape shelter, writing bridges generations so each apprentice begins farther ahead than the last.",
                    "Reminds builders that every digital tool rests on millennia of humble unnamed craftspeople.",
                ),
                ExpandedLocusSeed(
                    "greece", "Civic Curiosity & Questioning in Ancient Greece", "CHAPTER", "eng", "vanloon_1921_pd",
                    "Small cities along stony coasts asked not only 'how?' but 'why?' — blending theater, geometry, ethics, and fables into public conversation.",
                    "Cross-referenced with Talos, Aesop, Euclid, and Aristotle.",
                ),
                ExpandedLocusSeed(
                    "print_conscience", "Print Networks & Cross-Checked Knowledge", "CHAPTER", "eng", "vanloon_1921_pd",
                    "When books became reproducible across workshops, errors could be spotted by readers hundreds of miles apart — turning private rumors into inspectable public evidence.",
                    "Mirrors SenviaOS's requirement to cross-reference OpenLibre summaries against primary witnesses.",
                ),
                ExpandedLocusSeed(
                    "shared_future", "Tolerance, Empathy & Planetary Stewardship", "CHAPTER", "eng", "vanloon_1921_pd",
                    "Van Loon closed his history with a simple plea: curiosity without tolerance destroys, while learning joined to kindness lets diverse peoples dwell in peace on a small world.",
                    "Aligns directly with SenviaOS's Generative Intelligence as Stewardship covenant.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "mat.five_thousand_years_glass",
            domainCode = "MATERIALS",
            formCode = "HISTORY",
            canonicalTitle = "Five Millennia of Glass — From Core-Formed Beads to Fiber Optics",
            author = "Rogers & Beard Inspired Lineage + Public Domain Optical/Chemical Sources",
            origLang = "eng",
            eraYear = 1937,
            licenseTag = "SYNTHESIS-PD-REF",
            licenseNotes = "Original historical-technical synthesis honoring 5000 Years of Glass (1937) and cross-referenced with LibreTexts Silicates + Ibn al-Haytham PD optics.",
            loci = listOf(
                ExpandedLocusSeed(
                    "core_forming", "Soda-Lime-Silica Vitrification (~3000 BCE)", "SECTION", "eng", "glass_synthesis",
                    "Silica sand (SiO2) melts near 1700 C; adding natron/plant-ash soda (Na2CO3) lowers flux temperature while lime (CaO) prevents water solubility — creating luminous glazes and core-formed vessels.",
                    "Early kilns united geology, fire control, and color chemistry (cobalt, copper, iron oxides).",
                ),
                ExpandedLocusSeed(
                    "blowpipe", "The Roman Blowpipe & Everyday Daylight", "SECTION", "eng", "glass_synthesis",
                    "Gathering molten glass on a hollow iron tube and inflating it by breath multiplied vessel output dramatically, democratizing storage jars, flasks, and cast architectural window panes.",
                    "Transformed architecture, sanitation, and food preservation across Afro-Eurasia.",
                ),
                ExpandedLocusSeed(
                    "cristallo", "Venetian Cristallo & Clear Chemistry Vessels", "SECTION", "eng", "glass_synthesis",
                    "By purifying quartz pebbles and balancing iron tints with manganese dioxide, Renaissance glassmakers forged water-clear cristallo for spectacles, mirrors, and clear reaction flasks.",
                    "Clarity let chemists watch gases, color changes, and precipitates inside sealed glass.",
                ),
                ExpandedLocusSeed(
                    "lenses", "Microscopes, Telescopes & Transparent Proof", "SECTION", "eng", "glass_synthesis",
                    "Precision-ground convex and concave lenses connected the pond droplet under Hooke's microscope to the moons circling Jupiter — proving small craft reshapes cosmic understanding.",
                    "Cross-referenced with Ibn al-Haytham's Book of Optics and backyard pond-water study.",
                ),
                ExpandedLocusSeed(
                    "borosilicate", "Borosilicate Labware & Achromatic Optics", "SECTION", "eng", "glass_synthesis",
                    "Otto Schott and Ernst Abbe paired crown and flint glasses to tame chromatic aberration and added boron trioxide (B2O3) so boiling flasks survived rapid heating and cooling.",
                    "Foundational to modern chemistry, photography, and astronomical imaging.",
                ),
                ExpandedLocusSeed(
                    "fiber", "Ultra-Pure Silica & Optical Fiber Lightguides", "SECTION", "eng", "glass_synthesis",
                    "Total internal reflection inside purified fused-silica fibers (< 0.2 dB/km attenuation at 1550 nm) now carries humanity's messages beneath oceans as pulses of light.",
                    "Five millennia from fire-spun beads to global photonics.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "chem.short_history_chemistry",
            domainCode = "CHEM",
            formCode = "HISTORY",
            canonicalTitle = "A Short History of Chemistry — Apparatus, Mass Conservation & Periodic Order",
            author = "Historical Lineage (Partington/Asimov Inspired) + Boyle, Lavoisier & Mendeleev PD",
            origLang = "eng",
            eraYear = 1789,
            licenseTag = "SYNTHESIS-PD-REF",
            licenseNotes = "Original historical summary anchored to Boyle (Gutenberg #22914), Lavoisier, Dalton, and Mendeleev public-domain principles.",
            loci = listOf(
                ExpandedLocusSeed(
                    "kiln_salts", "Kilns, Metallurgy & Practical Salts", "SECTION", "eng", "chem_synthesis",
                    "Before atoms had names, smiths, dyers, glassmakers, and potters mastered reduction, fermentation, soap saponification, and salt crystallization through careful craft memory.",
                    "Empirical recipes preserved real stoichiometric ratios long before symbolic formulas.",
                ),
                ExpandedLocusSeed(
                    "alembic", "Glass Alembics & Distillation (Jabir & al-Razi)", "SECTION", "eng", "chem_synthesis",
                    "Systematic heating, condensation, filtration, and sublimation turned alchemical workshops into early quantitative laboratories with reproducible acids, alcohols, and purified salts.",
                    "Glassware and chemistry co-evolved: transparent vessels enabled repeatable observation.",
                ),
                ExpandedLocusSeed(
                    "boyle", "Robert Boyle — The Sceptical Chymist (1661)", "SECTION", "eng", "chem_synthesis",
                    "Boyle challenged inherited dogma with air-pump experiments and insisted elements must be proven by laboratory decomposition rather than assumed from ancient rhetoric.",
                    "Direct ancestor of scientific skepticism and independent cross-referencing.",
                ),
                ExpandedLocusSeed(
                    "lavoisier", "Antoine & Marie-Anne Lavoisier — Conservation of Mass", "SECTION", "eng", "chem_synthesis",
                    "Weighing sealed vessels before and after combustion revealed oxygen combination rather than mystical phlogiston loss: matter changes form while total mass balances (m_in = m_out).",
                    "Same conservation discipline enforced by SenviaOS CAB-01 checks.",
                ),
                ExpandedLocusSeed(
                    "dalton_mendeleev", "Dalton's Ratios & Mendeleev's Honest Gaps", "SECTION", "eng", "chem_synthesis",
                    "Dalton explained constant composition with whole-number atomic weights. Mendeleev arranged elements by periodic behavior and left empty spaces where evidence was missing — later filled by Ga, Sc, and Ge.",
                    "Marking an empty slot as UNKNOWN is stronger science than inventing fake entries.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "eco.in_your_own_backyard",
            domainCode = "ECOLOGY",
            formCode = "FIELD_GUIDE",
            canonicalTitle = "In Your Own Backyard & Field Naturalist Craft",
            author = "Gilbert White (1789 PD), Anna Botsford Comstock (1911 PD) & Ranger Rick Spirit",
            origLang = "eng",
            eraYear = 1911,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Grounded in Public Domain nature-study tradition; honors the joyful curiosity of In Your Own Backyard and Ranger Rick without reproducing copyrighted issues.",
            loci = listOf(
                ExpandedLocusSeed(
                    "close_observation", "Wonders Within Ten Steps of the Door", "FIELD_NOTE", "eng", "backyard_pd",
                    "Like Gilbert White's parish notebook, ten quiet minutes beside a mossy fence post reveal orb-weaver engineering, mason-bee mud cells, ant pheromone trails, and shifting wind scents.",
                    "Naturalism needs curiosity and patience before expensive gear.",
                ),
                ExpandedLocusSeed(
                    "comstock", "Handbook of Nature-Study — Sketch, Ask & Wait", "FIELD_NOTE", "eng", "backyard_pd",
                    "Anna Botsford Comstock encouraged learners to draw a leaf or track before naming it. Drawing forces honest observation of veins, symmetry, and wear — distinguishing what you see from what you guess.",
                    "Connects directly to CAD Sketchpad observation and Sanctuary Grove sketching.",
                ),
                ExpandedLocusSeed(
                    "watershed_talus", "Talus Scree, Puddles & Backyard Watersheds", "FIELD_NOTE", "eng", "backyard_pd",
                    "Every roof downspout, mossy stone, and damp talus pocket is a miniature watershed. Turn a stone gently to discover cool shelter for sowbugs and beetles, then lower it back exactly as found.",
                    "Pairs geological talus microhabitats with gentle leave-no-trace stewardship.",
                ),
                ExpandedLocusSeed(
                    "micro_pond", "A Drop of Pond Water & Night-Sky Stewardship", "FIELD_NOTE", "eng", "backyard_pd",
                    "Through a simple glass lens, a spoonful of ditch water teems with diatoms and daphnia; looking upward after dusk, unshielded outdoor glare hides the Milky Way shared by migrating birds and humans alike.",
                    "Links Five Millennia of Glass directly to backyard ecology and dark-sky care.",
                ),
            ),
        ),
        // =====================================================================
        // V1.8.5: WORLD ATLAS, CARTOGRAPHY, NAVIGATION, COMMS & SIMPLE MACHINES
        // =====================================================================
        ExpandedWorkSeed(
            workId = "cartography.history_of_maps",
            domainCode = "ATLAS",
            formCode = "TREATISE",
            canonicalTitle = "Atlas & History of Cartography (Imago Mundi, Mattang, Eratosthenes, Pei Xiu & Mercator)",
            author = "Babylonian, Polynesian, Greek, Chinese, Andalusian & Flemish Cartographers",
            origLang = "grc",
            eraYear = 1569,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Synthesized historical public-domain overview of world cartographic traditions.",
            loci = listOf(
                ExpandedLocusSeed(
                    "eratosthenes.meridian", "Eratosthenes & Ptolemy Graticule", "SECTION", "grc", "pd_classic_grc",
                    "χάρτης καὶ γεωγραφία — Σκιὰ γνάμονος μεταξὺ Συήνης καὶ Ἀλεξανδρείας ζʹ πέμπτον (7.2°)· τὴν οἰκουμένην ἐν μεσημβρινοῖς καὶ παραλλήλοις γράφειν.",
                    "From the 7.2° midday shadow arc between Syene and Alexandria, Eratosthenes deduced Earth's circumference (~40,000 km), and Ptolemy's graticule placed the inhabited world (oikoumene) upon latitude and longitude circles.",
                ),
                ExpandedLocusSeed(
                    "peixiu.six_principles", "Pei Xiu's Six Cartographic Principles (270 CE)", "SECTION", "zho", "pd_classic_zho",
                    "制圖六體：一曰分率，二曰準望，三曰道里，四曰高下，五曰方邪，六曰迂直。",
                    "Six principles of mapmaking: proportional scale (fenlu), rectilinear grid bearings (zhunwang), road distance, elevation change, oblique angles, and curved-to-straight reduction.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "navigation.global_wayfinding_chronometer",
            domainCode = "ATLAS",
            formCode = "MANUAL",
            canonicalTitle = "Global Navigation & One World Society (Kamal, Compass, Astrolabe, Harrison H4 & GPS)",
            author = "Shen Kuo, Pacific Navigators, John Harrison & Nathaniel Bowditch",
            origLang = "eng",
            eraYear = 1761,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Public-domain synthesis with Shen Kuo (1088), Harrison H4 trials (1761), and Bowditch (PD).",
            loci = listOf(
                ExpandedLocusSeed(
                    "h4.longitude", "Harrison H4 Chronometer & 15° per Hour", "SECTION", "eng", "pd_nav_eng",
                    "Fifteen degrees of longitude correspond to one hour of Earth's rotation (360° / 24 h). Carrying reliable home-port time across ocean swells finally closed the latitude-longitude pair and united maritime trade.",
                    "Reliable horology paired with star altitude sights brought distant shores into a single shared geodetic coordinate system.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "communications.telegraph_to_one_world",
            domainCode = "COMMS",
            formCode = "HISTORY",
            canonicalTitle = "Global Communications Lineage (Relays, Chappe, Telegraph, Radio, Shannon & Fiber)",
            author = "Chappe, Morse, Maxwell, Marconi, Shannon & Optical Fiber Pioneers",
            origLang = "eng",
            eraYear = 1948,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Public historical summary connecting classical postal relays to modern optical packet networks.",
            loci = listOf(
                ExpandedLocusSeed(
                    "far_writing", "Tele-graph ('Far-Writing') to Packet Fiber", "SECTION", "eng", "pd_comms_eng",
                    "From Silk Road relays and Chappe's optical semaphore arms to the 1866 transatlantic cable, Marconi's 1901 wireless arc, Shannon's 1948 bit, and silica optical fibers, naming the medium allowed humanity to speak globally at the speed of light.",
                    "Every leap in communication compressed distance and demanded ethical stewardship of a single interconnected world society.",
                ),
            ),
        ),
        ExpandedWorkSeed(
            workId = "mechanics.simple_machines_to_expressive_systems",
            domainCode = "MECHANICS",
            formCode = "TREATISE",
            canonicalTitle = "From Six Simple Machines to Complex & Expressive Systems (Lexical Prerequisite Lineage)",
            author = "Archimedes, Heron, Su Song, Bi Sheng, Boole, Shannon & Modern Craft",
            origLang = "lat",
            eraYear = 1948,
            licenseTag = "PD-PRE1931",
            licenseNotes = "Traces mochlos/lever through gears, escapements, movable type, transducers, and bits.",
            loci = listOf(
                ExpandedLocusSeed(
                    "six_to_expression", "Lever, Ratio, Transducer & Bit", "SECTION", "lat", "pd_mech_lat",
                    "Vectis, rota, trochlea, planum inclinatum, cuneus et cochlea: his sex machinis simplicibus, additis ratione dentium, transductore electrico, et digito binario ('bit'), ars humana fit musica, pictura et mundus vivus.",
                    "Lever, wheel, pulley, inclined plane, wedge, and screw: with these six simple machines—joined by gear ratios, electrical transducers, and the binary digit ('bit')—human craft grows into music, graphics, and living expressive worlds.",
                ),
            ),
        ),
    )

    val EXPANDED_LEMMAS: List<ExpandedLemmaSeed> = listOf(
        ExpandedLemmaSeed("grc", "μοχλός", "N", "μοχλ-", "lever, lifting bar multiplying mechanical force", "LSJ (PD): μοχλός, ὁ — crowbar or lever pivoting on a fulcrum (Archimedes On the Equilibrium of Planes I).", "LSJ", listOf("μοχλος" to "N-NOM-S", "μοχλον" to "N-ACC-S")),
        ExpandedLemmaSeed("grc", "χάρτης", "N", "χαρτ-", "papyrus sheet, chart, map", "LSJ (PD): χάρτης, ὁ — prepared sheet for writing or charting Earth (origin of 'chart' and 'cartography').", "LSJ", listOf("χαρτης" to "N-NOM-S", "χαρτην" to "N-ACC-S")),
        ExpandedLemmaSeed("grc", "οἰκουμένη", "N", "οικ-", "inhabited world, shared human household", "LSJ (PD): ἡ οἰκουμένη (γῆ) — the whole inhabited Earth (root of 'ecumenical' & one world society).", "LSJ", listOf("οικουμενη" to "N-NOM-S", "οικουμενην" to "N-ACC-S")),
        ExpandedLemmaSeed("grc", "τηλέγραφος", "N", "τηλε-γραφ-", "telegraph, far-writing across distance", "Modern compound from Greek τῆλε (far) + γράφειν (to write), coined with Chappe's 1794 optical semaphore.", "LSJ", listOf("τηλεγραφος" to "N-NOM-S")),
        ExpandedLemmaSeed("zho", "準望", "N", "水+目", "rectilinear bearing / grid orientation (Pei Xiu)", "Jin Dynasty Cartography (270 CE): 準望 (zhǔnwàng) — keeping relative compass bearings true across a map.", "CLASSICAL_ZHO", listOf("準望" to "N+N")),
        ExpandedLemmaSeed("zho", "指南", "N", "手+十", "south-pointing compass needle", "Song Dynasty (Shen Kuo 1088): 指南 (zhǐnán) — magnetic compass needle used for maritime navigation.", "CLASSICAL_ZHO", listOf("指南" to "V+N")),
        ExpandedLemmaSeed("lat", "meridianus", "ADJ", "medi-di-", "meridian, midday great circle of longitude", "Lewis & Short (PD): meridianus, -a, -um — belonging to noon; great circle connecting poles through observer's zenith.", "LEWIS_SHORT", listOf("meridianus" to "ADJ-NOM-MS", "meridiano" to "ADJ-DAT/ABL-MS")),
        ExpandedLemmaSeed("lat", "machina", "N", "μηχαν-", "machine, mechanical contrivance", "Lewis & Short (PD): machina, -ae, f. — crane, press, or engineered device combining simple machines (Vitruvius X).", "LEWIS_SHORT", listOf("machina" to "N-NOM-S", "machinae" to "N-GEN/DAT-S")),
        // Newton's Latin Mechanics, Calculus & Optics Lexicon
        ExpandedLemmaSeed("lat", "quantitas", "N", "quant-", "quantity, magnitude, amount", "Lewis & Short (PD): quantitas, -atis, f. — physical or mathematical magnitude (Newton Principia Def. I–II: quantitas materiae, quantitas motus).", "LEWIS_SHORT", listOf("quantitas" to "N-NOM-S", "quantitatis" to "N-GEN-S", "quantitatem" to "N-ACC-S", "quantitates" to "N-NOM/ACC-P", "quantitatum" to "N-GEN-P")),
        ExpandedLemmaSeed("lat", "materia", "N", "mater-", "matter, physical substance, mass substrate", "Lewis & Short (PD): materia, -ae, f. — matter, physical substance measured by density and volume (Newton Principia Def. I).", "LEWIS_SHORT", listOf("materia" to "N-NOM/ABL-S", "materiae" to "N-GEN/DAT-S", "materiam" to "N-ACC-S")),
        ExpandedLemmaSeed("lat", "motus", "N", "mov-", "motion, momentum, kinematic displacement", "Lewis & Short (PD): motus, -us, m. — motion, quantity of motion / momentum (Newton Lex I–II: mutationem motus).", "LEWIS_SHORT", listOf("motus" to "N-NOM/GEN-S", "motui" to "N-DAT-S", "motum" to "N-ACC-S", "motu" to "N-ABL-S")),
        ExpandedLemmaSeed("lat", "mutatio", "N", "mut-", "alteration, rate of change, variation", "Lewis & Short (PD): mutatio, -onis, f. — change, alteration of momentum (Newton Lex II: mutationem motus proportionalem esse vi motrici).", "LEWIS_SHORT", listOf("mutatio" to "N-NOM-S", "mutationis" to "N-GEN-S", "mutationem" to "N-ACC-S", "mutationum" to "N-GEN-P")),
        ExpandedLemmaSeed("lat", "impressus", "ADJ", "im-prim-", "impressed, externally applied (force)", "Lewis & Short (PD): impressus, -a, -um — exerted or impressed upon a body (Newton Def. IV: vis impressa).", "LEWIS_SHORT", listOf("impressa" to "ADJ-NOM/ABL-FS", "impressae" to "ADJ-GEN/DAT-FS", "impressis" to "ADJ-ABL-P")),
        ExpandedLemmaSeed("lat", "centripetus", "ADJ", "centr-pet-", "centripetal, seeking a center of attraction", "Neo-Latin Coined by Isaac Newton (Principia Def. V, 1687): centripetus, -a, -um — tending toward a center (vis centripeta).", "LEWIS_SHORT", listOf("centripeta" to "ADJ-NOM-FS", "centripetae" to "ADJ-GEN/DAT-FS", "centripetam" to "ADJ-ACC-FS")),
        ExpandedLemmaSeed("lat", "actio", "N", "ag-", "action, physical impulse or agency", "Lewis & Short (PD): actio, -onis, f. — action exerted between bodies (Newton Lex III: actioni contrariam semper et aequalem esse reactionem).", "LEWIS_SHORT", listOf("actio" to "N-NOM-S", "actioni" to "N-DAT-S", "actionem" to "N-ACC-S", "actiones" to "N-NOM/ACC-P")),
        ExpandedLemmaSeed("lat", "reactio", "N", "re-ag-", "reaction, counter-force", "Scientific Latin (Newton Principia Lex III, 1687): reactio, -onis, f. — equal and opposite counter-action.", "LEWIS_SHORT", listOf("reactio" to "N-NOM-S", "reactionem" to "N-ACC-S")),
        ExpandedLemmaSeed("lat", "tempus", "N", "temp-", "time, duration", "Lewis & Short (PD): tempus, -oris, n. — time, mathematical duration (Newton Scholium: tempus absolutum, verum, et mathematicum).", "LEWIS_SHORT", listOf("tempus" to "N-NOM/ACC-S", "temporis" to "N-GEN-S", "tempore" to "N-ABL-S")),
        ExpandedLemmaSeed("lat", "spatium", "N", "spat-", "space, spatial extension, interval", "Lewis & Short (PD): spatium, -ii, n. — three-dimensional space or distance (Newton Scholium: spatium absolutum).", "LEWIS_SHORT", listOf("spatium" to "N-NOM/ACC-S", "spatii" to "N-GEN-S", "spatio" to "N-ABL-S")),
        ExpandedLemmaSeed("lat", "fluxio", "N", "flu-", "fluxion, instantaneous time-derivative / rate of change", "Newtonian Latin Calculus (Methodus Fluxionum, 1671): fluxio, -onis, f. — instantaneous velocity of growth dx/dt of a fluent quantity.", "LEWIS_SHORT", listOf("fluxio" to "N-NOM-S", "fluxiones" to "N-NOM/ACC-P", "fluxionibus" to "N-ABL-P")),
        ExpandedLemmaSeed("lat", "fluens", "N", "flu-", "fluent, time-varying continuous quantity x(t)", "Newtonian Latin Calculus (Methodus Fluxionum): fluens, -entis — continuously flowing variable recovered from its fluxion by quadrature.", "LEWIS_SHORT", listOf("fluens" to "N-NOM-S", "fluentes" to "N-NOM/ACC-P", "fluentium" to "N-GEN-P")),
        ExpandedLemmaSeed("lat", "quadratura", "N", "quadr-", "quadrature, definite integration / area under a curve", "Mathematical Latin (Newton De Quadratura Curvarum): quadratura, -ae, f. — integration of a curve's ordinate over an interval.", "LEWIS_SHORT", listOf("quadratura" to "N-NOM/ABL-S", "quadraturam" to "N-ACC-S")),
        ExpandedLemmaSeed("lat", "gravitas", "N", "grav-", "gravity, universal gravitation, weight", "Lewis & Short (PD): gravitas, -atis, f. — gravitation acting inversely as the square of distance (Newton Scholium Generale).", "LEWIS_SHORT", listOf("gravitas" to "N-NOM-S", "gravitatis" to "N-GEN-S", "gravitatem" to "N-ACC-S")),
        ExpandedLemmaSeed("lat", "ellipsis", "N", "elleip-", "ellipse, conic orbital curve", "Mathematical Latin from Apollonius: ellipsis, -is, f. — planetary elliptical orbit with Sun at one focus (Newton Prop. XI).", "LEWIS_SHORT", listOf("ellipsis" to "N-NOM-S", "ellipseos" to "N-GEN-S", "ellipsi" to "N-ABL-S")),

        // Expanded Classical Greek Scholars & Koine NT Lexicon
        ExpandedLemmaSeed("grc", "λόγος", "N", "λεγ-", "word, reason, ratio, cosmic ordering principle", "LSJ (PD): λόγος, ὁ — rational account, mathematical ratio (Euclid V, Plato Republic 509d), cosmic order (Heraclitus B1), divine Word (John 1:1).", "LSJ", listOf("λογοσ" to "N-NOM-S", "λογος" to "N-NOM-S", "λογου" to "N-GEN-S", "λογω" to "N-DAT-S", "λογον" to "N-ACC-S")),
        ExpandedLemmaSeed("grc", "φύσις", "N", "φυ-", "nature, innate principle of growth and motion", "LSJ (PD): φύσις, -εως, ἡ — nature, inner source of motion and rest (Aristotle Physics II.1; Metaphysics I.1).", "LSJ", listOf("φυσις" to "N-NOM-S", "φυσεως" to "N-GEN-S", "φυσει" to "N-DAT-S", "φυσιν" to "N-ACC-S")),
        ExpandedLemmaSeed("grc", "κίνησις", "N", "κιν-", "motion, change, kinematic process", "LSJ (PD): κίνησις, -εως, ἡ — motion, actualization of potentiality (Aristotle Physics III.1 & IV.11).", "LSJ", listOf("κινησις" to "N-NOM-S", "κινησεως" to "N-GEN-S", "κινησιν" to "N-ACC-S")),
        ExpandedLemmaSeed("grc", "χρόνος", "N", "χρον-", "time, measured duration of motion", "LSJ (PD): χρόνος, ὁ — time as number of motion (Aristotle Physics IV.11; Plato Timaeus 37d).", "LSJ", listOf("χρονος" to "N-NOM-S", "χρονου" to "N-GEN-S", "χρονον" to "N-ACC-S")),
        ExpandedLemmaSeed("grc", "ἐντελέχεια", "N", "εν-τελ-εχ-", "actuality, complete realization of potentiality", "LSJ (PD): ἐντελέχεια, ἡ — Aristotelian technical term for active fulfillment or realization (Physics III.1).", "LSJ", listOf("εντελεχεια" to "N-NOM-S")),
        ExpandedLemmaSeed("grc", "ὑγρός", "ADJ", "υγρ-", "fluid, liquid, hydro-medium", "LSJ (PD): ὑγρόν, τό — liquid or fluid displaced in hydrostatics (Archimedes On Floating Bodies I.5–7).", "LSJ", listOf("υγρου" to "N-GEN-S", "υγρω" to "N-DAT-S", "υγρον" to "N-NOM/ACC-S")),
        ExpandedLemmaSeed("grc", "περίμετρος", "N", "περι-μετρ-", "circumference, perimeter", "LSJ (PD): περίμετρος, ἡ — circumference of a circle bounded between 3+10/71 and 3+1/7 diameters (Archimedes Circle Prop. 3).", "LSJ", listOf("περιμετρος" to "N-NOM-S", "περιμετρου" to "N-GEN-S")),
        ExpandedLemmaSeed("grc", "παραβολή", "N", "παρα-βαλ-", "parabola, exact application of areas", "LSJ (PD): παραβολή, ἡ — conic section named by Apollonius of Perga (Conics I.11).", "LSJ", listOf("παραβολη" to "N-NOM-S", "παραβολης" to "N-GEN-S")),
        ExpandedLemmaSeed("grc", "φῶς", "N", "φα-", "light, illumination, radiance", "LSJ (PD): φῶς, φωτός, τό — physical and spiritual light (John 1:4–5, Matthew 5:14, Plato Republic 514a).", "LSJ", listOf("φως" to "N-NOM/ACC-S", "φωτος" to "N-GEN-S", "φωτι" to "N-DAT-S")),
        ExpandedLemmaSeed("grc", "ἀγάπη", "N", "αγαπ-", "self-giving love, charity, high esteem", "LSJ / Thayer (PD): ἀγάπη, ἡ — love, benevolence (1 Corinthians 13:1–13; Aristotle Metaphysics I.1).", "LSJ", listOf("αγαπη" to "N-NOM-S", "αγαπης" to "N-GEN-S", "αγαπην" to "N-ACC-S")),

        // Expanded Biblical Hebrew Lexicon
        ExpandedLemmaSeed("heb", "אוֹר", "N", "אור", "light, daybreak, illumination", "BDB (PD): אוֹר — light called forth at creation (Genesis 1:3: יְהִי אוֹר וַיְהִי־אוֹר).", "BDB", listOf("אור" to "N-MS")),
        ExpandedLemmaSeed("heb", "רוּחַ", "N", "רוח", "wind, breath, spirit", "BDB (PD): רוּחַ — wind weighed by measure (Job 28:25), breath of life, Spirit hovering over the waters (Genesis 1:2).", "BDB", listOf("רוח" to "N-CS")),
        ExpandedLemmaSeed("heb", "מַיִם", "N", "מים", "waters, rain, flowing streams", "BDB (PD): מַיִם — cosmic and earthly waters measured in the hollow of the hand (Genesis 1:2, Job 28:25, Isaiah 40:12).", "BDB", listOf("מים" to "N-MP", "המים" to "ART+N-MP")),
        ExpandedLemmaSeed("heb", "טַל", "N", "טלל", "dew, night mist, morning condensation", "BDB (PD): טַל — fine morning dew distilling on grass and blossoms (Deuteronomy 32:2, Job 38:28).", "BDB", listOf("טל" to "N-MS")),
        ExpandedLemmaSeed("heb", "חָכְמָה", "N", "חכם", "wisdom, skill, deep understanding", "BDB (PD): חָכְמָה — wisdom ordering nature and human conduct (Job 28:12,28; Proverbs 8).", "BDB", listOf("חכמה" to "N-FS", "והחכמה" to "CONJ+ART+N-FS")),

        // Expanded Classical Chinese Philosophical, Mathematical & Scientific Lexicon
        ExpandedLemmaSeed("zho", "道", "N", "辶+首", "Dao: the Way, natural law, guiding course or method", "Classical Chinese Core Lexicon: 道 (dào) — cosmic ordering Way (Daodejing 1, Yijing Xici I.5 一陰一陽之謂道).", "CLASSICAL_ZHO", listOf("道" to "N-LEMMA", "常道" to "ADJ+N")),
        ExpandedLemmaSeed("zho", "水", "N", "水", "water, fluid stream, river current", "Classical Chinese Core Lexicon: 水 (shuǐ) — water flowing downward and nourishing all things (Daodejing 8, Mengzi VI.A.2, Sunzi 6).", "CLASSICAL_ZHO", listOf("水" to "N-LEMMA", "若水" to "V+N")),
        ExpandedLemmaSeed("zho", "陰陽", "N", "阜", "Yin and Yang: complementary receptive and active polarities", "Classical Chinese Core Lexicon: 陰陽 (yīn-yáng) — complementary dual modes of dynamic change (Yijing Xici I.5, Neijing Suwen 1–2).", "CLASSICAL_ZHO", listOf("陰" to "N-LEMMA", "陽" to "N-LEMMA", "陰陽" to "N+N")),
        ExpandedLemmaSeed("zho", "太極", "N", "大+木", "Taiji: Supreme Polarity / Grand Terminus generating binary modes", "Classical Chinese Core Lexicon: 太極 (tàijí) — foundational unity generating the Two Modes and Eight Trigrams (Yijing Xici I.11).", "CLASSICAL_ZHO", listOf("太極" to "ADJ+N")),
        ExpandedLemmaSeed("zho", "力", "N", "力", "force, mechanical agency causing acceleration", "Mohist Scientific Canon (Mojing A21): 力 (lì) — 力，刑之所以奮也 ('Force is that whereby a bodily mass accelerates').", "CLASSICAL_ZHO", listOf("力" to "N-LEMMA")),
        ExpandedLemmaSeed("zho", "光", "N", "儿", "light, rectilinear optical ray", "Mohist Optical Canon (Mojing B17): 光 (guāng) — light propagating in straight rays like arrows through an aperture.", "CLASSICAL_ZHO", listOf("光" to "N-LEMMA", "景光" to "N+N")),
        ExpandedLemmaSeed("zho", "勾股", "N", "勹+肉", "Gougu: orthogonal base and altitude of a right triangle", "Jiuzhang Suanshu Ch. 9: 勾股 (gōugǔ) — right-triangle legs whose squares sum to the square of the hypotenuse 弦 (xián).", "CLASSICAL_ZHO", listOf("勾股" to "N+N", "弦" to "N-LEMMA")),
        ExpandedLemmaSeed("zho", "露", "N", "雨", "dew, condensed morning droplets on reeds and blossoms", "Shijing Ode 129 (蒹葭): 露 (lù) — 白露為霜 ('the white dew turns into glistening frost').", "CLASSICAL_ZHO", listOf("露" to "N-LEMMA", "白露" to "ADJ+N")),

        // Hydrostatics, Clinical Empiricism & Electromagnetism Lexicon
        ExpandedLemmaSeed("grc", "ὕδωρ", "N", "ὑδ-", "water, liquid fluid", "LSJ (PD): ὕδωρ, ὕδατος, τό — fluid medium whose displaced volume governs Archimedes buoyancy.", "LSJ", listOf("ὕδωρ" to "N-NOM/ACC-S", "ὕδατος" to "N-GEN-S", "ὕδατι" to "N-DAT-S")),
        ExpandedLemmaSeed("grc", "βάρος", "N", "βαρ-", "weight, gravitational load", "LSJ (PD): βάρος, εος, τό — downward force or weight of a body relative to displaced fluid.", "LSJ", listOf("βάρος" to "N-NOM/ACC-S", "βάρους" to "N-GEN-S")),
        ExpandedLemmaSeed("grc", "φύσις", "N", "φυ-", "nature, intrinsic constitutional order", "LSJ (PD): φύσις, εως, ἡ — natural constitution and growth of living organisms and physical systems.", "LSJ", listOf("φύσις" to "N-NOM-S", "φύσεως" to "N-GEN-S", "φύσιν" to "N-ACC-S")),
        ExpandedLemmaSeed("grc", "καιρός", "N", "καιρ-", "critical juncture, exact timing", "LSJ (PD): καιρός, οῦ, ὁ — decisive moment of clinical or physical transition (Hippocrates Aph. I.1).", "LSJ", listOf("καιρός" to "N-NOM-S", "καιροῦ" to "N-GEN-S")),
        ExpandedLemmaSeed("lat", "fluxus", "N", "flu-", "flow, flux through a surface", "Lewis & Short (PD): fluxus, -us, m. — flowing stream or field flux integrated across boundary surface.", "LEWIS_SHORT", listOf("fluxus" to "N-NOM/GEN-S", "fluxum" to "N-ACC-S")),
        ExpandedLemmaSeed("lat", "aether", "N", "aeth-", "ether, wave-propagating medium", "Lewis & Short (PD): aether, -eris, m. — electromagnetic wave substrate (Newton Query 18, Maxwell 1865).", "LEWIS_SHORT", listOf("aether" to "N-NOM-S", "aetheris" to "N-GEN-S")),
        ExpandedLemmaSeed("lat", "campus", "N", "camp-", "field, spatial domain of force", "Lewis & Short (PD): campus, -i, m. — open expanse or vector field distribution across space.", "LEWIS_SHORT", listOf("campus" to "N-NOM-S", "campi" to "N-GEN-S", "campum" to "N-ACC-S")),
        ExpandedLemmaSeed("lat", "equilibrium", "N", "aequi-libr-", "equilibrium, balanced opposing forces", "Scientific Latin (Archimedes/Newton): aequi-librium — vanishing net force and torque (sum F = 0, sum tau = 0).", "LEWIS_SHORT", listOf("equilibrium" to "N-NOM-S", "aequilibrium" to "N-NOM-S")),
    )

    private fun stripDiacriticsLocal(input: String): String =
        GroveLocusRepository.stripDiacritics(input)

    private fun nllbForLang(lang: String): String = when (lang) {
        "grc", "ell" -> "ell_Grek"
        "lat" -> "lat_Latn"
        "heb" -> "heb_Hebr"
        "arc" -> "heb_Hebr"
        "ara" -> "arb_Arab"
        "fra" -> "fra_Latn"
        "zho" -> "zho_Hant"
        "deu" -> "deu_Latn"
        else -> "eng_Latn"
    }

    fun ensureExpandedCorpusSeeded(db: SQLiteDatabase) {
        val curRev = runCatching {
            db.rawQuery("SELECT value FROM grove_meta WHERE key = ?", arrayOf(EXPANSION_META_KEY)).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()

        val currentWorks = runCatching {
            db.rawQuery("SELECT COUNT(*) FROM grove_works", null).use { c ->
                if (c.moveToFirst()) c.getLong(0) else 0L
            }
        }.getOrDefault(0L)

        if (curRev == EXPANSION_META_REV && currentWorks >= (17L + ALL_EXPANDED_WORKS.size)) {
            return
        }

        val nowSec = System.currentTimeMillis() / 1000L
        db.beginTransaction()
        try {
            var nextNodeId = runCatching {
                db.rawQuery("SELECT COALESCE(MAX(node_id), 2000) FROM locus_nodes", null).use { c ->
                    if (c.moveToFirst()) maxOf(2000L, c.getLong(0) + 1L) else 2001L
                }
            }.getOrDefault(2001L)

            for (w in ALL_EXPANDED_WORKS) {
                val wCv = ContentValues()
                wCv.put("work_id", w.workId)
                wCv.put("domain_code", w.domainCode)
                wCv.put("form_code", w.formCode)
                wCv.put("canonical_title", w.canonicalTitle)
                wCv.put("author", w.author)
                wCv.put("orig_lang", w.origLang)
                wCv.put("era_year", w.eraYear)
                wCv.put("license_tag", w.licenseTag)
                wCv.put("license_notes", w.licenseNotes)
                db.insertWithOnConflict("grove_works", null, wCv, SQLiteDatabase.CONFLICT_IGNORE)

                var seq = 1
                for (loc in w.loci) {
                    val fullPath = "${w.workId}.${loc.locusSuffix}"
                    val existingId = db.rawQuery(
                        "SELECT node_id FROM locus_nodes WHERE locus_path = ?",
                        arrayOf(fullPath),
                    ).use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }

                    val nodeId = if (existingId > 0L) {
                        existingId
                    } else {
                        val allocId = nextNodeId++
                        val nCv = ContentValues()
                        nCv.put("node_id", allocId)
                        nCv.put("work_id", w.workId)
                        nCv.putNull("parent_id")
                        nCv.put("locus_path", fullPath)
                        nCv.put("short_ref", loc.shortRef)
                        nCv.put("node_kind", loc.nodeKind)
                        nCv.put("seq_order", seq)
                        nCv.putNull("alpha_prefix")
                        db.insertWithOnConflict("locus_nodes", null, nCv, SQLiteDatabase.CONFLICT_IGNORE)
                        allocId
                    }
                    seq++

                    // Primary original-language witness
                    val pCv = ContentValues()
                    pCv.put("node_id", nodeId)
                    pCv.put("lang_code", loc.primaryLang)
                    pCv.put("nllb_code", nllbForLang(loc.primaryLang))
                    pCv.put("edition_code", loc.primaryEdition)
                    pCv.put("provenance", "PRIMARY")
                    pCv.put("body_text", loc.primaryBody)
                    pCv.put("body_bare", stripDiacriticsLocal(loc.primaryBody))
                    pCv.put("created_utc", nowSec)
                    db.insertWithOnConflict("locus_variants", null, pCv, SQLiteDatabase.CONFLICT_IGNORE)

                    // Aligned public-domain English translation witness
                    val eCv = ContentValues()
                    eCv.put("node_id", nodeId)
                    eCv.put("lang_code", "eng")
                    eCv.put("nllb_code", "eng_Latn")
                    eCv.put("edition_code", "pd_scholarly_eng")
                    eCv.put("provenance", "HUMAN_TRANS")
                    eCv.put("body_text", loc.englishBody)
                    eCv.put("body_bare", stripDiacriticsLocal(loc.englishBody))
                    eCv.put("created_utc", nowSec)
                    db.insertWithOnConflict("locus_variants", null, eCv, SQLiteDatabase.CONFLICT_IGNORE)

                    // Optional Clementine Latin Vulgate witness for key Biblical passages
                    if (!loc.extraLatinVulgate.isNullOrBlank()) {
                        val lCv = ContentValues()
                        lCv.put("node_id", nodeId)
                        lCv.put("lang_code", "lat")
                        lCv.put("nllb_code", "lat_Latn")
                        lCv.put("edition_code", "clementine_vulgate_lat")
                        lCv.put("provenance", "HUMAN_TRANS")
                        lCv.put("body_text", loc.extraLatinVulgate)
                        lCv.put("body_bare", stripDiacriticsLocal(loc.extraLatinVulgate))
                        lCv.put("created_utc", nowSec)
                        db.insertWithOnConflict("locus_variants", null, lCv, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                }
            }

            var nextLemmaId = runCatching {
                db.rawQuery("SELECT COALESCE(MAX(lemma_id), 500) FROM lexicon_lemmas", null).use { c ->
                    if (c.moveToFirst()) maxOf(500L, c.getLong(0) + 1L) else 501L
                }
            }.getOrDefault(501L)

            for (lem in EXPANDED_LEMMAS) {
                val bareLemma = stripDiacriticsLocal(lem.lemma)
                val existingLid = db.rawQuery(
                    "SELECT lemma_id FROM lexicon_lemmas WHERE lang_code = ? AND lemma = ?",
                    arrayOf(lem.langCode, lem.lemma),
                ).use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }

                val lemmaId = if (existingLid > 0L) {
                    existingLid
                } else {
                    val lid = nextLemmaId++
                    val lCv = ContentValues()
                    lCv.put("lemma_id", lid)
                    lCv.put("lang_code", lem.langCode)
                    lCv.put("lemma", lem.lemma)
                    lCv.put("lemma_bare", bareLemma)
                    lCv.put("pos_tag", lem.posTag)
                    lCv.put("root_form", lem.rootForm)
                    lCv.put("short_gloss", lem.shortGloss)
                    lCv.put("full_entry", lem.fullEntry)
                    lCv.put("source_dict", lem.sourceDict)
                    db.insertWithOnConflict("lexicon_lemmas", null, lCv, SQLiteDatabase.CONFLICT_IGNORE)
                    lid
                }

                for ((surf, mCode) in lem.forms) {
                    val fCv = ContentValues()
                    fCv.put("lang_code", lem.langCode)
                    fCv.put("surface_bare", stripDiacriticsLocal(surf))
                    fCv.put("morph_code", mCode)
                    fCv.put("lemma_id", lemmaId)
                    db.insertWithOnConflict("lexicon_forms", null, fCv, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }

            val metaCv = ContentValues()
            metaCv.put("key", EXPANSION_META_KEY)
            metaCv.put("value", EXPANSION_META_REV)
            db.insertWithOnConflict("grove_meta", null, metaCv, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

/**
 * Stage 136 Full Public-Domain Works & Official Standards Download Catalog:
 * Ensures every public-domain or public-information work referenced in the Grove Library
 * provides either the entirety of the work offline or a direct verified official download link
 * (Project Gutenberg, NIST, BIPM, NASA NTRS, CText) with 1-tap download & offline Grove ingest.
 */
object GrovePublicDomainFullWorkCatalog {
    data class PublicWorkDownload(
        val slug: String,
        val title: String,
        val authority: String,
        val license: String,
        val formatExt: String,
        val officialUrl: String,
        val summary: String,
    )

    val WORKS: List<PublicWorkDownload> = listOf(
        PublicWorkDownload("nist_sp330_si_2019", "NIST SP 330 — The International System of Units (SI, 2019)", "NIST / US Dept. of Commerce", "Public Domain", "pdf", "https://nvlpubs.nist.gov/nistpubs/SpecialPublications/NIST.SP.330-2019.pdf", "Complete unabridged US edition of the SI Brochure (all 7 defining constants, 7 base units, 22 derived units)."),
        PublicWorkDownload("nist_sp811_si_guide", "NIST SP 811 — Guide for the Use of the International System of Units", "NIST / US Dept. of Commerce", "Public Domain", "pdf", "https://nvlpubs.nist.gov/nistpubs/Legacy/SP/nistspecialpublication811e2008.pdf", "Complete official NIST SI unit conversion factors & technical writing reference."),
        PublicWorkDownload("bipm_si_brochure_9", "BIPM SI Brochure (9th Edition, Official EN PDF)", "BIPM (Bureau Intl. des Poids et Mesures)", "CC BY 3.0 IGO", "pdf", "https://www.bipm.org/documents/20126/41483022/SI-Brochure-9-EN.pdf", "Complete authoritative international definition of SI units and 2022 prefixes (ronna/quetta/ronto/quecto)."),
        PublicWorkDownload("codata_allascii", "CODATA Fundamental Physical Constants (ASCII Full Table)", "NIST Physics Lab", "Public Domain", "txt", "https://physics.nist.gov/cuu/Constants/Table/allascii.txt", "Full machine-readable table of all 350+ recommended fundamental physical constants."),
        PublicWorkDownload("nasa_us_atm_1976", "U.S. Standard Atmosphere, 1976 (NASA-TM-X-74335)", "NASA / NOAA / USAF", "Public Domain", "pdf", "https://ntrs.nasa.gov/api/citations/19770009539/downloads/19770009539.pdf", "Complete 0–1000 km atmospheric temperature, pressure, density & viscosity tables."),
        PublicWorkDownload("newton_principia_en", "Sir Isaac Newton — Principia Mathematica (Motte/Chittenden UTF-8)", "Project Gutenberg / Public Domain", "Public Domain", "txt", "https://www.gutenberg.org/cache/epub/28233/pg28233.txt", "Unabridged English text of Newton's Mathematical Principles of Natural Philosophy."),
        PublicWorkDownload("euclid_elements_heiberg", "Euclid's Elements (Books I–XIII, Complete Public Domain)", "Project Gutenberg / Public Domain", "Public Domain", "txt", "https://www.gutenberg.org/cache/epub/21076/pg21076.txt", "Complete 13-book geometric treatise by Euclid of Alexandria."),
        PublicWorkDownload("archimedes_works", "The Works of Archimedes (Heath Edition, Complete)", "Internet Archive / Public Domain", "Public Domain", "txt", "https://archive.org/download/worksofarchimede00archuoft/worksofarchimede00archuoft_djvu.txt", "Complete hydrostatic, lever, spiral, and sphere-cylinder proofs of Archimedes."),
        PublicWorkDownload("maxwell_treatise_v1", "James Clerk Maxwell — A Treatise on Electricity and Magnetism (Vol. 1)", "Project Gutenberg / Public Domain", "Public Domain", "txt", "https://www.gutenberg.org/cache/epub/56907/pg56907.txt", "Foundational electromagnetic field theory treatise."),
        PublicWorkDownload("bible_asv_1901", "Holy Bible — American Standard Version (1901, Complete UTF-8)", "Project Gutenberg / Public Domain", "Public Domain", "txt", "https://www.gutenberg.org/cache/epub/10/pg10.txt", "Complete unabridged English public-domain Scripture text (Old & New Testaments)."),
        PublicWorkDownload("shannon_1948", "Claude E. Shannon — A Mathematical Theory of Communication (1948)", "Bell System Tech. J. / Public Ref.", "Public Reference", "pdf", "https://people.math.harvard.edu/~ctm/home/text/others/shannon/entropy/entropy.pdf", "Full classic 1948 paper establishing information entropy and channel capacity."),
        PublicWorkDownload("hippocrates_corpus", "Hippocrates — Aphorisms & Airs, Waters, Places (Adams Trans.)", "Project Gutenberg / Public Domain", "Public Domain", "txt", "https://www.gutenberg.org/cache/epub/3883/pg3883.txt", "Complete classical Greek medical aphorisms and environmental medicine."),
        PublicWorkDownload("aesop_fables_pg21", "Aesop's Fables (Townsend Trans., Complete Gutenberg #21)", "Project Gutenberg / Public Domain", "Public Domain", "txt", "https://www.gutenberg.org/cache/epub/21/pg21.txt", "Full public-domain collection of Aesop's ethical fables."),
        PublicWorkDownload("van_loon_story_of_mankind_pg754", "Hendrik Willem van Loon — The Story of Mankind (1921)", "Project Gutenberg / Public Domain", "Public Domain", "txt", "https://www.gutenberg.org/cache/epub/754/pg754.txt", "Complete 1921 Newbery-winning world history emphasizing empathy and shared craft."),
        PublicWorkDownload("william_james_psychology_pg57628", "William James — The Principles of Psychology, Vol. 1 (1890)", "Project Gutenberg / Public Domain", "Public Domain", "txt", "https://www.gutenberg.org/cache/epub/57628/pg57628.txt", "Foundational public-domain treatise on attention, habit, and cognition."),
        PublicWorkDownload("boyle_sceptical_chymist_pg22914", "Robert Boyle — The Sceptical Chymist (1661)", "Project Gutenberg / Public Domain", "Public Domain", "txt", "https://www.gutenberg.org/cache/epub/22914/pg22914.txt", "Classic founding text of experimental skepticism in chemistry."),
        PublicWorkDownload("aristotle_nicomachean_ethics_pg8438", "Aristotle — The Nicomachean Ethics (Chase/Peters PD)", "Project Gutenberg / Public Domain", "Public Domain", "txt", "https://www.gutenberg.org/cache/epub/8438/pg8438.txt", "Complete treatise on practical wisdom (phronesis), virtue, and civic ethics."),
        PublicWorkDownload("comstock_handbook_nature_study", "Anna Botsford Comstock — Handbook of Nature-Study (1911)", "Internet Archive / Public Domain", "Public Domain", "txt", "https://archive.org/download/handbookofnature00coms/handbookofnature00coms_djvu.txt", "Field-naturalist classic inspiring backyard curiosity and careful sketching."),
        PublicWorkDownload("bowditch_american_practical_navigator", "Nathaniel Bowditch — American Practical Navigator (Pub. 9, PD)", "NGA / U.S. Public Domain", "Public Domain", "pdf", "https://msi.nga.mil/api/publications/download?type=view&key=16693975/SFH00000/Bowditch_Vol_1.pdf", "Authoritative U.S. maritime manual of projections, compass, celestial sights & longitude."),
    )

    fun localFileFor(context: android.content.Context, work: PublicWorkDownload): java.io.File {
        val dir = runCatching {
            java.io.File(com.senvia.workspace.android.AndroidWorkspaceStorage(context).sharedRoot(), "Grove/PublicDomain").apply { mkdirs() }
        }.getOrElse {
            java.io.File(context.filesDir, "Grove/PublicDomain").apply { mkdirs() }
        }
        return java.io.File(dir, "${work.slug}.${work.formatExt}")
    }

    fun downloadFullWorkToLibrary(
        context: android.content.Context,
        work: PublicWorkDownload,
        onComplete: (Boolean, String) -> Unit,
    ) {
        java.util.concurrent.Executors.newSingleThreadExecutor().execute {
            runCatching {
                val out = localFileFor(context, work)
                val conn = (java.net.URL(work.officialUrl).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "SenviaOS-GroveLibrary/1.8.5")
                }
                val code = conn.responseCode
                if (code !in 200..299) error("HTTP $code")
                conn.inputStream.use { inp ->
                    out.outputStream().use { fout -> inp.copyTo(fout) }
                }
                conn.disconnect()
                // Ingest searchable text snippet/record into Grove ACCEPTED_K so full download is indexed!
                if (work.formatExt.equals("txt", ignoreCase = true) && out.length() > 128L) {
                    val sample = out.readText(java.nio.charset.StandardCharsets.UTF_8).take(12000)
                    runCatching {
                        com.senvia.workspace.core.SenviaWorkspaceRoot.get(context).grove.upsertAxiom(
                            idRaw = "pub:${work.slug}",
                            type = GroveObjectType.AXIOM,
                            title = work.title,
                            domain = "library.public_domain",
                            symbolicRepr = "FILE://${out.absolutePath}",
                            bodyText = "Full local download (${out.length()} bytes) from ${work.officialUrl}\n\n$sample",
                        )
                    }
                }
                "Downloaded ${work.title} (${out.length() / 1024L} KB) → ${out.absolutePath}"
            }.onSuccess { msg ->
                android.os.Handler(android.os.Looper.getMainLooper()).post { onComplete(true, msg) }
            }.onFailure { err ->
                android.os.Handler(android.os.Looper.getMainLooper()).post { onComplete(false, "Download failed (${work.slug}): ${err.message}") }
            }
        }
    }
}
