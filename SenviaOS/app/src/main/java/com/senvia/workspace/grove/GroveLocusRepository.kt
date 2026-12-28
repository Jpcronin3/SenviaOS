package com.senvia.workspace.grove

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.core.SenviaWorkspaceRoot
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.Locale

/**
 * Orthogonal Grove Canonical Locus, Parallel Variant, Diacritic-Agnostic FTS5,
 * Vector SVG Figure, Axiomatic Dependency Graph, Interactive Dictionary, and
 * Offline Translation Bridge Repository.
 *
 * Uses GroveService's shared WAL SQLiteDatabase connection (`cortex.db`) directly so
 * zero competing non-WAL connections or lock collisions ever occur on Android, with an
 * automatic asset-backed self-healing seed & FTS5 -> FTS4 compatibility fallback.
 */
object GroveLocusRepository {

    private const val TAG = "GroveLocusRepo"
    private const val LOCUS_SEED_REV_KEY = "locus_library_seed_rev"
    private const val LOCUS_SEED_REV_VAL = "r2_17works_136lemmas_v140"

    @Volatile var lastBootstrapDiagnostic: String? = null
        private set

    @Volatile private var standaloneFallbackDb: SQLiteDatabase? = null

    data class GroveWorkSummary(
        val workId: String,
        val domainCode: String,
        val formCode: String,
        val canonicalTitle: String,
        val author: String,
        val origLang: String,
        val eraYear: Int?,
        val licenseTag: String,
        val licenseNotes: String,
        val nodeCount: Int,
    )

    data class LocusNodeSummary(
        val nodeId: Long,
        val workId: String,
        val parentId: Long?,
        val locusPath: String,
        val shortRef: String,
        val nodeKind: String,
        val seqOrder: Int,
        val alphaPrefix: String?,
        val hasFigure: Boolean,
    )

    data class LocusVariantRecord(
        val variantId: Long,
        val nodeId: Long,
        val langCode: String,
        val nllbCode: String,
        val editionCode: String,
        val provenance: String,
        val bodyText: String,
        val createdUtc: Long,
    )

    data class LocusFigureRecord(
        val figureId: Long,
        val nodeId: Long,
        val caption: String,
        val svgPayload: String,
    )

    data class LocusEdgeLink(
        val peerNodeId: Long,
        val peerWorkId: String,
        val peerLocusPath: String,
        val peerShortRef: String,
        val edgeType: String,
        val isOutgoing: Boolean,
    )

    data class LocusNodeBundle(
        val work: GroveWorkSummary,
        val node: LocusNodeSummary,
        val prevNodeId: Long?,
        val nextNodeId: Long?,
        val variants: List<LocusVariantRecord>,
        val figures: List<LocusFigureRecord>,
        val edges: List<LocusEdgeLink>,
    )

    data class LexiconParseHit(
        val surfaceToken: String,
        val surfaceBare: String,
        val procliticNote: String?,
        val morphCode: String,
        val lemmaId: Long,
        val langCode: String,
        val lemma: String,
        val posTag: String,
        val rootForm: String?,
        val shortGloss: String,
        val fullEntry: String,
        val sourceDict: String,
        val phoneticSpelling: String = GrovePhoneticSpellingEngine.formatPhoneticSpelling(
            langCode = langCode,
            lemma = lemma,
            lemmaBare = stripDiacritics(lemma),
            rootForm = rootForm,
            fullEntry = fullEntry,
        ),
    )

    data class LexiconDictionaryEntry(
        val lemmaId: Long,
        val langCode: String,
        val lemma: String,
        val lemmaBare: String,
        val posTag: String,
        val rootForm: String?,
        val shortGloss: String,
        val fullEntry: String,
        val sourceDict: String,
        val surfaceForms: List<Pair<String, String>>,
        val matchedSurfaceNote: String?,
        val phoneticSpelling: String = GrovePhoneticSpellingEngine.formatPhoneticSpelling(
            langCode = langCode,
            lemma = lemma,
            lemmaBare = lemmaBare,
            rootForm = rootForm,
            fullEntry = fullEntry,
        ),
    )

    data class OfflineTranslationResult(
        val sourceLang: String,
        val sourceNllb: String,
        val targetLang: String,
        val targetNllb: String,
        val engineLabel: String,
        val editionCode: String,
        val translatedText: String,
        val alignedHumanReference: String?,
        val wordByWordParses: List<LexiconParseHit>,
        val savedVariant: LocusVariantRecord?,
    )

    data class LocusFtsHit(
        val nodeId: Long,
        val workId: String,
        val workTitle: String,
        val locusPath: String,
        val shortRef: String,
        val langCode: String,
        val provenance: String,
        val snippetText: String,
    )

    val DOMAIN_LABELS: Map<String, String> = linkedMapOf(
        "FORMAL" to "Formal & Geometry",
        "NAT_PHIL" to "Physics & Optics",
        "MECH" to "Mechanics",
        "LOGIC" to "Logic & Algebra",
        "LIFE" to "Life Sciences",
        "SACRED" to "Scripture & Wisdom",
        "TALMUD" to "Talmud Folios",
        "VERSE" to "World Verse",
        "HIST" to "History",
        "ENCYC" to "Britannica 1911",
    )

    val LEXICON_LANG_LABELS: Map<String, String> = linkedMapOf(
        "grc" to "Ancient Greek (LSJ / Wiktionary)",
        "lat" to "Classical Latin (Lewis & Short)",
        "heb" to "Biblical Hebrew (BDB)",
        "arc" to "Babylonian Aramaic (Jastrow 1903)",
        "deu" to "Scientific German",
        "zho" to "Classical Chinese",
        "eng" to "English & Open Wiktionary (CC BY-SA)",
    )

    val SOURCE_LANG_OPTIONS: List<Pair<String, String>> = listOf(
        "grc" to "ell_Grek",
        "heb" to "heb_Hebr",
        "arc" to "heb_Hebr",
        "lat" to "lat_Latn",
        "deu" to "deu_Latn",
        "fra" to "fra_Latn",
        "ara" to "arb_Arab",
        "zho" to "zho_Hant",
        "eng" to "eng_Latn",
    )

    val NLLB_TARGET_OPTIONS: List<Pair<String, String>> = listOf(
        "eng" to "eng_Latn",
        "fra" to "fra_Latn",
        "spa" to "spa_Latn",
        "deu" to "deu_Latn",
        "ara" to "arb_Arab",
        "zho" to "zho_Hant",
        "grc" to "ell_Grek",
        "heb" to "heb_Hebr",
    )

    fun nllbForIso(langCode: String): String =
        when (langCode.lowercase(Locale.US)) {
            "grc", "ell" -> "ell_Grek"
            "heb", "arc" -> "heb_Hebr"
            "lat" -> "lat_Latn"
            "deu" -> "deu_Latn"
            "fra" -> "fra_Latn"
            "spa" -> "spa_Latn"
            "ara" -> "arb_Arab"
            "zho" -> "zho_Hant"
            else -> "eng_Latn"
        }

    /**
     * Strips Greek polytonic breathings/accents, Hebrew niqqud & cantillation (U+0591..U+05C7),
     * Arabic harakat (U+064B..U+065F), and Latin macrons/accents for bare token matching.
     */
    fun stripDiacritics(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (i in 0 until decomposed.length) {
            val ch = decomposed[i]
            val code = ch.code
            if (ch.category == CharCategory.NON_SPACING_MARK) continue
            if (code in 0x0591..0x05C7) continue
            if (code in 0x064B..0x065F || code == 0x0670) continue
            sb.append(ch)
        }
        return Normalizer.normalize(sb.toString(), Normalizer.Form.NFC)
            .lowercase(Locale.ROOT)
            .replace('ς', 'σ')
            .trim()
    }

    /**
     * Auto-detects script/language of user-typed text for instant Dictionary / Translation lookup.
     */
    fun detectScriptLang(text: String, fallback: String = "grc"): String {
        for (i in 0 until text.length) {
            val cp = text[i].code
            when {
                cp in 0x0370..0x03FF || cp in 0x1F00..0x1FFF -> return "grc"
                cp in 0x0590..0x05FF -> return "heb"
                cp in 0x4E00..0x9FFF -> return "zho"
            }
        }
        val low = text.lowercase(Locale.ROOT)
        if (low.contains("ä") || low.contains("ö") || low.contains("ü") || low.contains("ß") ||
            low.contains("gleichzeitig") || low.contains("bezugsk") || low.contains("gravitation")
        ) {
            return "deu"
        }
        return fallback
    }

    /**
     * Idempotently applies `grove_locus_schema.sql` and `locus_library_seed.sql` into `cortex.db`.
     * Reads from `vendorGroveDir` OR directly from APK `context.assets` as an unbreakable fallback,
     * uses a quote-aware SQL splitter, and cascades FTS5(remove_diacritics 2 -> 1) -> FTS4 cleanly.
     */
    @Synchronized
    fun ensureLocusSchemaAndSeed(
        db: SQLiteDatabase,
        vendorGroveDir: File?,
        context: Context? = null,
    ) {
        try {
            db.execSQL("CREATE TABLE IF NOT EXISTS grove_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);")

            val schemaText = readSqlResource(
                diskFile = vendorGroveDir?.let { File(it, "schema/grove_locus_schema.sql") },
                assetPath = "grove/schema/grove_locus_schema.sql",
                context = context,
            )
            if (!schemaText.isNullOrBlank()) {
                applySchemaWithFtsFallback(db, schemaText)
            } else {
                ensureMinimalSchemaInline(db)
            }

            val currentRev = readMetaValue(db, LOCUS_SEED_REV_KEY)
            val workCount = scalarLong(db, "SELECT COUNT(*) FROM grove_works")
            val lemmaCount = scalarLong(db, "SELECT COUNT(*) FROM lexicon_lemmas")
            if (currentRev != LOCUS_SEED_REV_VAL || workCount < 15L || lemmaCount < 100L) {
                val seedText = readSqlResource(
                    diskFile = vendorGroveDir?.let { File(it, "seed/locus_library_seed.sql") },
                    assetPath = "grove/seed/locus_library_seed.sql",
                    context = context,
                )
                if (!seedText.isNullOrBlank()) {
                    val seedStatements = splitSqlStatements(seedText)
                    db.beginTransaction()
                    try {
                        for (stmt in seedStatements) {
                            if (stmt.isNotBlank()) {
                                db.execSQL(stmt)
                            }
                        }
                        writeMetaValue(db, LOCUS_SEED_REV_KEY, LOCUS_SEED_REV_VAL)
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
            }
            GroveCanonicalLibraryExpansion.ensureExpandedCorpusSeeded(db)
            lastBootstrapDiagnostic = null
        } catch (t: Throwable) {
            lastBootstrapDiagnostic = "${t.javaClass.simpleName}: ${t.message}"
            Log.e(TAG, "ensureLocusSchemaAndSeed error", t)
        }
    }

    private fun readSqlResource(diskFile: File?, assetPath: String, context: Context?): String? {
        if (context != null) {
            val fromAssets = runCatching {
                context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull()
            if (!fromAssets.isNullOrBlank()) return fromAssets
        }
        if (diskFile != null && diskFile.isFile) {
            val fromDisk = runCatching { diskFile.readText(Charsets.UTF_8) }.getOrNull()
            if (!fromDisk.isNullOrBlank()) return fromDisk
        }
        return null
    }

    private fun applySchemaWithFtsFallback(db: SQLiteDatabase, sqlScript: String) {
        val stmts = splitSqlStatements(sqlScript)
        var useFts4Fallback = false
        for (stmt in stmts) {
            val up = stmt.uppercase(Locale.US)
            if (up.startsWith("PRAGMA ")) {
                runCatching { db.rawQuery(stmt, null).close() }
                continue
            }
            if (up.contains("USING FTS5")) {
                val okrd2 = runCatching { db.execSQL(stmt) }.isSuccess
                if (!okrd2) {
                    val stmtRd1 = stmt.replace("remove_diacritics 2", "remove_diacritics 1")
                    val okrd1 = runCatching { db.execSQL(stmtRd1) }.isSuccess
                    if (!okrd1) {
                        useFts4Fallback = true
                        runCatching { db.execSQL("DROP TRIGGER IF EXISTS trg_variants_ai;") }
                        runCatching { db.execSQL("DROP TRIGGER IF EXISTS trg_variants_ad;") }
                        runCatching { db.execSQL("DROP TRIGGER IF EXISTS trg_variants_au;") }
                        db.execSQL(
                            """
                            CREATE VIRTUAL TABLE IF NOT EXISTS locus_fts USING fts4(
                                locus_path,
                                lang_code,
                                body_text,
                                body_bare,
                                tokenize=unicode61
                            );
                            """.trimIndent()
                        )
                    }
                }
                continue
            }
            if (useFts4Fallback && up.startsWith("CREATE TRIGGER") && up.contains("TRG_VARIANTS_")) {
                installFts4Triggers(db)
                continue
            }
            if (up.startsWith("CREATE INDEX") && up.contains(" WHERE ")) {
                val idxOk = runCatching { db.execSQL(stmt) }.isSuccess
                if (!idxOk) {
                    val plainIdx = stmt.substringBefore(" WHERE ") + ";"
                    runCatching { db.execSQL(plainIdx) }
                }
                continue
            }
            db.execSQL(stmt)
        }
    }

    private fun installFts4Triggers(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS trg_variants_ai AFTER INSERT ON locus_variants BEGIN
                INSERT INTO locus_fts(docid, locus_path, lang_code, body_text, body_bare)
                SELECT NEW.variant_id, n.locus_path, NEW.lang_code, NEW.body_text, NEW.body_bare
                FROM locus_nodes n WHERE n.node_id = NEW.node_id;
            END;
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS trg_variants_ad AFTER DELETE ON locus_variants BEGIN
                DELETE FROM locus_fts WHERE docid = OLD.variant_id;
            END;
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS trg_variants_au AFTER UPDATE ON locus_variants BEGIN
                DELETE FROM locus_fts WHERE docid = OLD.variant_id;
                INSERT INTO locus_fts(docid, locus_path, lang_code, body_text, body_bare)
                SELECT NEW.variant_id, n.locus_path, NEW.lang_code, NEW.body_text, NEW.body_bare
                FROM locus_nodes n WHERE n.node_id = NEW.node_id;
            END;
            """.trimIndent()
        )
    }

    private fun ensureMinimalSchemaInline(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS grove_works (
                work_id TEXT PRIMARY KEY, domain_code TEXT NOT NULL, form_code TEXT NOT NULL,
                canonical_title TEXT NOT NULL, author TEXT NOT NULL, orig_lang TEXT NOT NULL,
                era_year INTEGER, license_tag TEXT NOT NULL, license_notes TEXT NOT NULL
            );
            """.trimIndent()
        )
    }

    /**
     * Quote-aware & trigger-aware SQL splitter:
     * Never splits on `--`, `;`, or `\n` inside single-quoted `'...'` SQL string literals,
     * and keeps `CREATE TRIGGER ... BEGIN ... END;` blocks intact as single statements.
     */
    fun splitSqlStatements(sqlScript: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var inSingleQuote = false
        var inTrigger = false
        val len = sqlScript.length
        var i = 0

        while (i < len) {
            val ch = sqlScript[i]
            if (!inSingleQuote && ch == '-' && i + 1 < len && sqlScript[i + 1] == '-') {
                while (i < len && sqlScript[i] != '\n') i++
                continue
            }
            if (ch == '\'') {
                cur.append(ch)
                if (inSingleQuote && i + 1 < len && sqlScript[i + 1] == '\'') {
                    cur.append('\'')
                    i += 2
                    continue
                }
                inSingleQuote = !inSingleQuote
                i++
                continue
            }
            cur.append(ch)
            if (!inSingleQuote && ch == ';') {
                val candidate = cur.toString().trim()
                val up = candidate.uppercase(Locale.US)
                if (!inTrigger && up.startsWith("CREATE TRIGGER")) {
                    inTrigger = true
                }
                if (inTrigger) {
                    val compact = up.replace(Regex("\\s+"), " ")
                    if (compact.endsWith(" END;")) {
                        out.add(candidate)
                        cur.clear()
                        inTrigger = false
                    }
                } else {
                    if (candidate.isNotEmpty() && candidate != ";") {
                        out.add(candidate)
                    }
                    cur.clear()
                }
            }
            i++
        }
        val rem = cur.toString().trim()
        if (rem.isNotEmpty() && rem != ";") {
            out.add(rem)
        }
        return out
    }

    /**
     * Obtains the shared WAL `cortex.db` handle from `GroveService.authoritativeDb()`
     * (NEVER closing the shared connection!), self-seeding on demand if `grove_works` is empty,
     * and falling back to an asset-seeded `locus_library.db` if `cortex.db` is unavailable.
     */
    private fun obtainReadyDb(context: Context): SQLiteDatabase? {
        val appCtx = context.applicationContext ?: context
        val sharedDb = runCatching {
            SenviaWorkspaceRoot.get(appCtx).grove.authoritativeDb()
        }.getOrNull()

        val activeDb: SQLiteDatabase = sharedDb?.takeIf { it.isOpen } ?: obtainStandaloneFallbackDb(appCtx) ?: return null

        val worksCount = scalarLong(activeDb, "SELECT COUNT(*) FROM grove_works")
        val lemmasCount = scalarLong(activeDb, "SELECT COUNT(*) FROM lexicon_lemmas")
        if (worksCount == 0L || lemmasCount < 60L) {
            ensureLocusSchemaAndSeed(
                db = activeDb,
                vendorGroveDir = SenviaRuntimeBootstrap.bundledVendorGroveDir(appCtx),
                context = appCtx,
            )
        }
        GroveOpenDictionaryBridge.ensureExpandedCoreLexiconSeeded(activeDb)
        GroveFirstPrinciplesEncyclopedia.ensureExpandedEncyclopediaSeeded(activeDb)
        return activeDb
    }

    @Synchronized
    private fun obtainStandaloneFallbackDb(appCtx: Context): SQLiteDatabase? {
        standaloneFallbackDb?.takeIf { it.isOpen }?.let { return it }
        return runCatching {
            val dir = File(appCtx.filesDir, "grove").apply { mkdirs() }
            val f = File(dir, "locus_library_standalone.db")
            val db = SQLiteDatabase.openOrCreateDatabase(f, null)
            runCatching { db.enableWriteAheadLogging() }
            runCatching { db.rawQuery("PRAGMA busy_timeout = 5000;", null).use { it.moveToFirst() } }
            runCatching { db.setForeignKeyConstraintsEnabled(true) }
            ensureLocusSchemaAndSeed(db, SenviaRuntimeBootstrap.bundledVendorGroveDir(appCtx), appCtx)
            standaloneFallbackDb = db
            db
        }.getOrNull()
    }

    fun libraryTotals(context: Context): Triple<Int, Int, Int> =
        runCatching { obtainReadyDb(context)?.let { db ->
            val w = scalarLong(db, "SELECT COUNT(*) FROM grove_works").toInt()
            val n = scalarLong(db, "SELECT COUNT(*) FROM locus_nodes WHERE EXISTS(SELECT 1 FROM locus_variants v WHERE v.node_id = locus_nodes.node_id)").toInt()
            val l = scalarLong(db, "SELECT COUNT(*) FROM lexicon_lemmas").toInt()
            Triple(w, n, l)
        } }.getOrNull() ?: Triple(0, 0, 0)

    fun lexiconCountsByLang(context: Context): Map<String, Int> =
        runCatching { obtainReadyDb(context)?.let { db ->
            val out = LinkedHashMap<String, Int>()
            db.rawQuery(
                "SELECT lang_code, COUNT(*) FROM lexicon_lemmas GROUP BY lang_code ORDER BY COUNT(*) DESC",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    out[c.getString(0)] = c.getInt(1)
                }
            }
            out
        } }.getOrNull() ?: emptyMap()

    fun invalidateRamHotCache() {
        com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine
            .getMounted(com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.ModularSfsPackId.GROVE_DB_HOTCACHE)
            ?.clearAll()
    }

    fun listWorks(context: Context, domainFilter: String? = null): List<GroveWorkSummary> {
        val ramKey = "works_v1:${domainFilter ?: "ALL"}"
        val sfsPack = runCatching {
            com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.mountPack(
                com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.ModularSfsPackId.GROVE_DB_HOTCACHE,
                com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.persistDir(context),
            )
        }.getOrNull()
        val cachedBytes = sfsPack?.getEntry(ramKey)
        if (cachedBytes != null) {
            val decoded = runCatching { decodeWorksTsv(String(cachedBytes, Charsets.UTF_8)) }.getOrNull()
            if (decoded != null && decoded.isNotEmpty()) return decoded
        }
        val fresh = runCatching { obtainReadyDb(context)?.let { conn ->
            val sql = buildString {
                append(
                    """
                    SELECT w.work_id, w.domain_code, w.form_code, w.canonical_title, w.author,
                           w.orig_lang, w.era_year, w.license_tag, w.license_notes,
                           (SELECT COUNT(*) FROM locus_nodes n WHERE n.work_id = w.work_id AND EXISTS (SELECT 1 FROM locus_variants v WHERE v.node_id = n.node_id)) AS cnt
                    FROM grove_works w
                    """.trimIndent()
                )
                if (!domainFilter.isNullOrBlank()) {
                    append(" WHERE w.domain_code = ?")
                }
                append(" ORDER BY w.domain_code ASC, COALESCE(w.era_year, 0) ASC, w.canonical_title ASC")
            }
            val args = if (!domainFilter.isNullOrBlank()) arrayOf(domainFilter) else null
            val list = ArrayList<GroveWorkSummary>()
            conn.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    list.add(
                        GroveWorkSummary(
                            workId = safeCol(c, 0),
                            domainCode = safeCol(c, 1),
                            formCode = safeCol(c, 2),
                            canonicalTitle = safeCol(c, 3),
                            author = safeCol(c, 4),
                            origLang = safeCol(c, 5),
                            eraYear = if (c.isNull(6)) null else c.getInt(6),
                            licenseTag = safeCol(c, 7),
                            licenseNotes = safeCol(c, 8),
                            nodeCount = if (c.isNull(9)) 0 else c.getInt(9),
                        )
                    )
                }
            }
            list
        } }.getOrNull() ?: emptyList()
        if (fresh.isNotEmpty()) {
            runCatching { sfsPack?.putEntry(ramKey, encodeWorksTsv(fresh).toByteArray(Charsets.UTF_8), 0x04) }
        }
        return fresh
    }

    private fun encodeWorksTsv(rows: List<GroveWorkSummary>): String = buildString {
        for (w in rows) {
            fun esc(s: String) = s.replace("\t", " ").replace("\n", " ").replace("\r", " ")
            append(esc(w.workId)).append('\t')
                .append(esc(w.domainCode)).append('\t')
                .append(esc(w.formCode)).append('\t')
                .append(esc(w.canonicalTitle)).append('\t')
                .append(esc(w.author)).append('\t')
                .append(esc(w.origLang)).append('\t')
                .append(w.eraYear?.toString() ?: "").append('\t')
                .append(esc(w.licenseTag)).append('\t')
                .append(esc(w.licenseNotes)).append('\t')
                .append(w.nodeCount).append('\n')
        }
    }

    private fun decodeWorksTsv(tsv: String): List<GroveWorkSummary> =
        tsv.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 10) return@mapNotNull null
            GroveWorkSummary(
                workId = p[0], domainCode = p[1], formCode = p[2],
                canonicalTitle = p[3], author = p[4], origLang = p[5],
                eraYear = p[6].toIntOrNull(), licenseTag = p[7],
                licenseNotes = p[8], nodeCount = p[9].toIntOrNull() ?: 0,
            )
        }.toList()

    fun listAlphaPrefixes(context: Context, workId: String): List<Pair<String, Int>> =
        runCatching { obtainReadyDb(context)?.let { conn ->
            val out = ArrayList<Pair<String, Int>>()
            conn.rawQuery(
                """
                SELECT alpha_prefix, COUNT(*)
                FROM locus_nodes
                WHERE work_id = ? AND alpha_prefix IS NOT NULL
                  AND EXISTS(SELECT 1 FROM locus_variants v WHERE v.node_id = locus_nodes.node_id)
                GROUP BY alpha_prefix
                ORDER BY alpha_prefix ASC
                """.trimIndent(),
                arrayOf(workId),
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(c.getString(0) to c.getInt(1))
                }
            }
            out
        } }.getOrNull() ?: emptyList()

    fun listWorkReadableNodes(
        context: Context,
        workId: String,
        alphaPrefix: String? = null,
        limit: Int = 300,
    ): List<LocusNodeSummary> =
        runCatching { obtainReadyDb(context)?.let { conn ->
            val args = ArrayList<String>()
            args.add(workId)
            val prefixClause = if (!alphaPrefix.isNullOrBlank()) {
                args.add(alphaPrefix)
                " AND n.alpha_prefix = ?"
            } else ""
            val out = ArrayList<LocusNodeSummary>()
            conn.rawQuery(
                """
                SELECT n.node_id, n.work_id, n.parent_id, n.locus_path, n.short_ref,
                       n.node_kind, n.seq_order, n.alpha_prefix,
                       EXISTS(SELECT 1 FROM locus_figures f WHERE f.node_id = n.node_id) AS has_fig
                FROM locus_nodes n
                WHERE n.work_id = ?$prefixClause
                  AND EXISTS(SELECT 1 FROM locus_variants v WHERE v.node_id = n.node_id)
                ORDER BY n.seq_order ASC
                LIMIT $limit
                """.trimIndent(),
                args.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        LocusNodeSummary(
                            nodeId = c.getLong(0),
                            workId = c.getString(1),
                            parentId = if (c.isNull(2)) null else c.getLong(2),
                            locusPath = c.getString(3),
                            shortRef = c.getString(4),
                            nodeKind = c.getString(5),
                            seqOrder = c.getInt(6),
                            alphaPrefix = if (c.isNull(7)) null else c.getString(7),
                            hasFigure = c.getInt(8) != 0,
                        )
                    )
                }
            }
            out
        } }.getOrNull() ?: emptyList()

    fun extractChapterGroupLabel(shortRef: String): String {
        val trimmed = shortRef.trim()
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx > 0) {
            return trimmed.substring(0, colonIdx).trim()
        }
        val dotIdx = trimmed.lastIndexOf('.')
        if (dotIdx > 0 && trimmed.length > 6) {
            return trimmed.substring(0, dotIdx).trim()
        }
        val spIdx = trimmed.indexOf(' ')
        return if (spIdx > 0) trimmed.substring(0, spIdx).trim() else trimmed
    }

    fun listWorkReadableNodesWithPreview(
        context: Context,
        workId: String,
        alphaPrefix: String? = null,
        limit: Int = 340,
    ): List<Pair<LocusNodeSummary, String>> =
        runCatching { obtainReadyDb(context)?.let { conn ->
            val nodes = listWorkReadableNodes(context, workId, alphaPrefix, limit)
            val out = ArrayList<Pair<LocusNodeSummary, String>>(nodes.size)
            for (nd in nodes) {
                var preview = ""
                conn.rawQuery(
                    "SELECT body_text, provenance FROM locus_variants WHERE node_id = ? ORDER BY CASE provenance WHEN 'HUMAN_TRANS' THEN 0 WHEN 'PRIMARY' THEN 1 ELSE 2 END ASC LIMIT 1",
                    arrayOf(nd.nodeId.toString()),
                ).use { vc ->
                    if (vc.moveToFirst()) {
                        preview = vc.getString(0).replace('\n', ' ').trim().take(160)
                    }
                }
                out.add(nd to preview)
            }
            out
        } }.getOrNull() ?: emptyList()

    fun loadNodeBundle(context: Context, nodeId: Long): LocusNodeBundle? =
        runCatching { obtainReadyDb(context)?.let { conn ->
            val resolvedId = conn.rawQuery(
                "SELECT CASE WHEN EXISTS(SELECT 1 FROM locus_variants v WHERE v.node_id = n.node_id) THEN n.node_id " +
                    "ELSE COALESCE((SELECT c.node_id FROM locus_nodes c WHERE c.work_id = n.work_id AND c.seq_order >= n.seq_order " +
                    "AND EXISTS(SELECT 1 FROM locus_variants vc WHERE vc.node_id = c.node_id) ORDER BY c.seq_order ASC LIMIT 1), n.node_id) END " +
                    "FROM locus_nodes n WHERE n.node_id = ?",
                arrayOf(nodeId.toString()),
            ).use { rc -> if (rc.moveToFirst()) rc.getLong(0) else nodeId }

            val node = conn.rawQuery(
                """
                SELECT n.node_id, n.work_id, n.parent_id, n.locus_path, n.short_ref,
                       n.node_kind, n.seq_order, n.alpha_prefix,
                       EXISTS(SELECT 1 FROM locus_figures f WHERE f.node_id = n.node_id)
                FROM locus_nodes n
                WHERE n.node_id = ?
                """.trimIndent(),
                arrayOf(resolvedId.toString()),
            ).use { c ->
                if (!c.moveToFirst()) return@use null
                LocusNodeSummary(
                    nodeId = c.getLong(0),
                    workId = c.getString(1),
                    parentId = if (c.isNull(2)) null else c.getLong(2),
                    locusPath = c.getString(3),
                    shortRef = c.getString(4),
                    nodeKind = c.getString(5),
                    seqOrder = c.getInt(6),
                    alphaPrefix = if (c.isNull(7)) null else c.getString(7),
                    hasFigure = c.getInt(8) != 0,
                )
            } ?: return@let null

            val work = conn.rawQuery(
                """
                SELECT w.work_id, w.domain_code, w.form_code, w.canonical_title, w.author,
                       w.orig_lang, w.era_year, w.license_tag, w.license_notes,
                       (SELECT COUNT(*) FROM locus_nodes nx WHERE nx.work_id = w.work_id AND EXISTS(SELECT 1 FROM locus_variants vx WHERE vx.node_id = nx.node_id))
                FROM grove_works w WHERE w.work_id = ?
                """.trimIndent(),
                arrayOf(node.workId),
            ).use { c ->
                if (!c.moveToFirst()) return@use null
                GroveWorkSummary(
                    workId = safeCol(c, 0),
                    domainCode = safeCol(c, 1),
                    formCode = safeCol(c, 2),
                    canonicalTitle = safeCol(c, 3),
                    author = safeCol(c, 4),
                    origLang = safeCol(c, 5),
                    eraYear = if (c.isNull(6)) null else c.getInt(6),
                    licenseTag = safeCol(c, 7),
                    licenseNotes = safeCol(c, 8),
                    nodeCount = if (c.isNull(9)) 0 else c.getInt(9),
                )
            } ?: return@let null

            val prevId = conn.rawQuery(
                """
                SELECT n.node_id FROM locus_nodes n
                WHERE n.work_id = ? AND n.seq_order < ?
                  AND EXISTS(SELECT 1 FROM locus_variants v WHERE v.node_id = n.node_id)
                ORDER BY n.seq_order DESC LIMIT 1
                """.trimIndent(),
                arrayOf(node.workId, node.seqOrder.toString()),
            ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }

            val nextId = conn.rawQuery(
                """
                SELECT n.node_id FROM locus_nodes n
                WHERE n.work_id = ? AND n.seq_order > ?
                  AND EXISTS(SELECT 1 FROM locus_variants v WHERE v.node_id = n.node_id)
                ORDER BY n.seq_order ASC LIMIT 1
                """.trimIndent(),
                arrayOf(node.workId, node.seqOrder.toString()),
            ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }

            val variants = ArrayList<LocusVariantRecord>()
            conn.rawQuery(
                """
                SELECT variant_id, node_id, lang_code, nllb_code, edition_code, provenance, body_text, created_utc
                FROM locus_variants
                WHERE node_id = ?
                ORDER BY CASE provenance
                    WHEN 'PRIMARY' THEN 0
                    WHEN 'HUMAN_TRANS' THEN 1
                    WHEN 'INTERNAL_MT' THEN 2
                    ELSE 3 END ASC, variant_id ASC
                """.trimIndent(),
                arrayOf(node.nodeId.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    variants.add(
                        LocusVariantRecord(
                            variantId = c.getLong(0),
                            nodeId = c.getLong(1),
                            langCode = safeCol(c, 2),
                            nllbCode = safeCol(c, 3),
                            editionCode = safeCol(c, 4),
                            provenance = safeCol(c, 5),
                            bodyText = safeCol(c, 6),
                            createdUtc = if (c.isNull(7)) 0L else c.getLong(7),
                        )
                    )
                }
            }

            val figures = ArrayList<LocusFigureRecord>()
            conn.rawQuery(
                "SELECT figure_id, node_id, caption, svg_payload FROM locus_figures WHERE node_id = ? ORDER BY figure_id ASC",
                arrayOf(nodeId.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    figures.add(LocusFigureRecord(c.getLong(0), c.getLong(1), safeCol(c, 2), safeCol(c, 3)))
                }
            }

            val edges = ArrayList<LocusEdgeLink>()
            conn.rawQuery(
                """
                SELECT dst.node_id, dst.work_id, dst.locus_path, dst.short_ref, e.edge_type
                FROM locus_edges e
                JOIN locus_nodes dst ON dst.node_id = e.dst_node_id
                WHERE e.src_node_id = ?
                ORDER BY dst.seq_order ASC
                """.trimIndent(),
                arrayOf(nodeId.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    edges.add(LocusEdgeLink(c.getLong(0), safeCol(c, 1), safeCol(c, 2), safeCol(c, 3), safeCol(c, 4), isOutgoing = true))
                }
            }
            conn.rawQuery(
                """
                SELECT src.node_id, src.work_id, src.locus_path, src.short_ref, e.edge_type
                FROM locus_edges e
                JOIN locus_nodes src ON src.node_id = e.src_node_id
                WHERE e.dst_node_id = ?
                ORDER BY src.seq_order ASC
                """.trimIndent(),
                arrayOf(nodeId.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    edges.add(LocusEdgeLink(c.getLong(0), safeCol(c, 1), safeCol(c, 2), safeCol(c, 3), safeCol(c, 4), isOutgoing = false))
                }
            }

            LocusNodeBundle(
                work = work,
                node = node,
                prevNodeId = prevId,
                nextNodeId = nextId,
                variants = variants,
                figures = figures,
                edges = edges,
            )
        } }.getOrNull()

    private fun safeCol(c: android.database.Cursor, idx: Int, fallback: String = ""): String =
        if (c.isNull(idx)) fallback else (c.getString(idx) ?: fallback)

    private fun escapeSqlLike(raw: String): String =
        raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    /**
     * Diacritic- & niqqud-agnostic FTS4 search across all 1,200+ parallel variants.
     * Uses valid SQLite FTS4 prefix syntax (`tok*` without invalid quoted-prefix `"tok"*`,
     * strips reserved boolean operators `AND`/`OR`/`NOT`/`NEAR`, and falls back cleanly to
     * single-token FTS4 + escaped `LIKE`).
     */
    fun searchLocusFts(context: Context, rawQuery: String, domainFilter: String? = null, limit: Int = 45): List<LocusFtsHit> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching { obtainReadyDb(context)?.let { conn ->
            val ftsReserved = setOf("and", "or", "not", "near")
            val tokens = trimmed.split(Regex("\\s+"))
                .map { tok -> tok.replace(Regex("[\"'*():^\\-\\[\\]{}+/\\\\;,.?!@#\$%&~`=|<>]"), "").trim() }
                .filter { it.isNotEmpty() && it.lowercase(Locale.ROOT) !in ftsReserved }
                .distinct()
                .take(8)
            val out = ArrayList<LocusFtsHit>()
            val seenKeys = HashSet<String>()

            fun runFtsExpr(expr: String): Boolean {
                if (expr.isBlank()) return false
                return runCatching {
                    val args = if (!domainFilter.isNullOrBlank()) arrayOf(expr, domainFilter) else arrayOf(expr)
                    val domSql = if (!domainFilter.isNullOrBlank()) " AND w.domain_code = ?" else ""
                    conn.rawQuery(
                        """
                        SELECT n.node_id, w.work_id, w.canonical_title, n.locus_path, n.short_ref,
                               v.lang_code, v.provenance, v.body_text
                        FROM locus_fts f
                        JOIN locus_variants v ON v.variant_id = f.docid
                        JOIN locus_nodes n ON n.node_id = v.node_id
                        JOIN grove_works w ON w.work_id = n.work_id
                        WHERE locus_fts MATCH ?$domSql
                        LIMIT $limit
                        """.trimIndent(),
                        args,
                    ).use { c ->
                        while (c.moveToNext()) {
                            val nId = c.getLong(0)
                            val lang = safeCol(c, 5)
                            val key = "$nId:$lang"
                            if (seenKeys.add(key)) {
                                out.add(
                                    LocusFtsHit(
                                        nodeId = nId,
                                        workId = safeCol(c, 1),
                                        workTitle = safeCol(c, 2),
                                        locusPath = safeCol(c, 3),
                                        shortRef = safeCol(c, 4),
                                        langCode = lang,
                                        provenance = safeCol(c, 6),
                                        snippetText = extractSnippet(safeCol(c, 7), tokens.firstOrNull() ?: trimmed),
                                    )
                                )
                            }
                        }
                    }
                }.isSuccess
            }

            if (tokens.isNotEmpty()) {
                // 1. Standard FTS4 implicit-AND prefix query (valid on every Android SQLite FTS4 build)
                val ftsAndExpr = tokens.joinToString(" ") { tok ->
                    val bare = stripDiacritics(tok).replace(Regex("[^\\p{L}\\p{N}]"), "")
                    val stem = bare.ifEmpty { tok }
                    "$stem*"
                }
                val ranFts = runFtsExpr(ftsAndExpr)
                // 2. If multi-word AND yields 0 hits, try OR across tokens, then individual tokens
                if (out.isEmpty() && tokens.size > 1) {
                    val ftsOrExpr = tokens.joinToString(" OR ") { tok ->
                        val bare = stripDiacritics(tok).replace(Regex("[^\\p{L}\\p{N}]"), "")
                        "${bare.ifEmpty { tok }}*"
                    }
                    runFtsExpr(ftsOrExpr)
                    if (out.isEmpty()) {
                        for (tok in tokens.take(4)) {
                            if (out.size >= limit) break
                            val bare = stripDiacritics(tok).replace(Regex("[^\\p{L}\\p{N}]"), "")
                            runFtsExpr("${bare.ifEmpty { tok }}*")
                        }
                    }
                } else if (!ranFts && out.isEmpty()) {
                    for (tok in tokens.take(4)) {
                        if (out.size >= limit) break
                        val bare = stripDiacritics(tok).replace(Regex("[^\\p{L}\\p{N}]"), "")
                        runFtsExpr("${bare.ifEmpty { tok }}*")
                    }
                }
            }

            if (out.isEmpty()) {
                val bareNeedle = stripDiacritics(trimmed)
                val likePat = "%${escapeSqlLike(trimmed)}%"
                val barePat = "%${escapeSqlLike(bareNeedle)}%"
                val domSql = if (!domainFilter.isNullOrBlank()) " AND w.domain_code = ?" else ""
                val argsList = ArrayList<String>().apply {
                    add(likePat); add(barePat); add(likePat)
                    if (!domainFilter.isNullOrBlank()) add(domainFilter)
                }
                conn.rawQuery(
                    """
                    SELECT n.node_id, w.work_id, w.canonical_title, n.locus_path, n.short_ref,
                           v.lang_code, v.provenance, v.body_text
                    FROM locus_variants v
                    JOIN locus_nodes n ON n.node_id = v.node_id
                    JOIN grove_works w ON w.work_id = n.work_id
                    WHERE (v.body_text LIKE ? ESCAPE '\' OR v.body_bare LIKE ? ESCAPE '\' OR n.short_ref LIKE ? ESCAPE '\')$domSql
                    LIMIT $limit
                    """.trimIndent(),
                    argsList.toTypedArray(),
                ).use { c ->
                    while (c.moveToNext()) {
                        val nId = c.getLong(0)
                        val lang = safeCol(c, 5)
                        if (seenKeys.add("$nId:$lang")) {
                            out.add(
                                LocusFtsHit(
                                    nodeId = nId,
                                    workId = safeCol(c, 1),
                                    workTitle = safeCol(c, 2),
                                    locusPath = safeCol(c, 3),
                                    shortRef = safeCol(c, 4),
                                    langCode = lang,
                                    provenance = safeCol(c, 6),
                                    snippetText = extractSnippet(safeCol(c, 7), trimmed),
                                )
                            )
                        }
                    }
                }
            }
            out.take(limit)
        } }.getOrNull() ?: emptyList()
    }

    /**
     * Full Classical & Multilingual Dictionary Search & Browse (`lexicon_lemmas` + `lexicon_forms`).
     * Searches inflected surface forms (including Hebrew/Aramaic proclitics and Latin -que),
     * vocalized/bare headwords, Semitic/IE roots, and English definitions!
     */
    fun searchDictionary(
        context: Context,
        rawQuery: String = "",
        langFilter: String? = null,
        limit: Int = 80,
    ): List<LexiconDictionaryEntry> =
        runCatching { obtainReadyDb(context)?.let { conn ->
            val trimmed = rawQuery.trim()
            val bare = stripDiacritics(trimmed)
            val matchedLemmaNotes = LinkedHashMap<Long, String?>()

            if (trimmed.isNotEmpty() && bare.isNotEmpty()) {
                // 1. Exact & proclitic-decomposed morphological form match across requested language(s)
                val langsToProbe = if (!langFilter.isNullOrBlank()) {
                    listOf(langFilter)
                } else {
                    listOf("grc", "heb", "arc", "lat", "deu", "zho", "eng")
                }
                for (lc in langsToProbe) {
                    val morphHits = parseTokenMorphologyOnConn(conn, lc, trimmed)
                    for (mh in morphHits) {
                        val note = buildString {
                            append("Matched inflected form \"${mh.surfaceToken}\" -> ${mh.morphCode}")
                            if (!mh.procliticNote.isNullOrBlank()) append(" (${mh.procliticNote})")
                        }
                        matchedLemmaNotes.putIfAbsent(mh.lemmaId, note)
                    }
                }

                // 2. Parameterized prefix / substring match on lemma, lemma_bare, root_form, short_gloss, full_entry, and surface_bare
                val pat = "%${escapeSqlLike(trimmed)}%"
                val barePat = "%${escapeSqlLike(bare)}%"
                val langSql = if (!langFilter.isNullOrBlank()) " AND l.lang_code = ?" else ""
                val args = ArrayList<String>().apply {
                    add(barePat); add(pat); add(pat); add(pat); add(pat); add(barePat)
                    if (!langFilter.isNullOrBlank()) add(langFilter)
                    add(bare)
                }
                conn.rawQuery(
                    """
                    SELECT DISTINCT l.lemma_id
                    FROM lexicon_lemmas l
                    LEFT JOIN lexicon_forms f ON f.lemma_id = l.lemma_id
                    WHERE (l.lemma_bare LIKE ? ESCAPE '\' OR l.lemma LIKE ? ESCAPE '\' OR COALESCE(l.root_form, '') LIKE ? ESCAPE '\'
                           OR l.short_gloss LIKE ? ESCAPE '\' OR l.full_entry LIKE ? ESCAPE '\' OR f.surface_bare LIKE ? ESCAPE '\')$langSql
                    ORDER BY CASE WHEN l.lemma_bare = ? THEN 0 ELSE 1 END ASC, l.lemma_id ASC
                    LIMIT $limit
                    """.trimIndent(),
                    args.toTypedArray(),
                ).use { c ->
                    while (c.moveToNext()) {
                        matchedLemmaNotes.putIfAbsent(c.getLong(0), null)
                    }
                }
            } else {
                val langSql = if (!langFilter.isNullOrBlank()) " WHERE lang_code = ?" else ""
                val args = if (!langFilter.isNullOrBlank()) arrayOf(langFilter) else null
                conn.rawQuery(
                    "SELECT lemma_id FROM lexicon_lemmas$langSql ORDER BY lang_code ASC, lemma_bare ASC LIMIT $limit",
                    args,
                ).use { c ->
                    while (c.moveToNext()) {
                        matchedLemmaNotes[c.getLong(0)] = null
                    }
                }
            }

            if (matchedLemmaNotes.isEmpty()) return@let emptyList()

            val entries = ArrayList<LexiconDictionaryEntry>()
            for ((lid, morphNote) in matchedLemmaNotes) {
                if (entries.size >= limit) break
                val forms = ArrayList<Pair<String, String>>()
                conn.rawQuery(
                    "SELECT surface_bare, morph_code FROM lexicon_forms WHERE lemma_id = ? ORDER BY morph_code ASC",
                    arrayOf(lid.toString()),
                ).use { fc ->
                    while (fc.moveToNext()) {
                        forms.add(safeCol(fc, 0) to safeCol(fc, 1))
                    }
                }
                conn.rawQuery(
                    """
                    SELECT lemma_id, lang_code, lemma, lemma_bare, COALESCE(pos_tag, 'N'),
                           root_form, short_gloss, full_entry, source_dict
                    FROM lexicon_lemmas WHERE lemma_id = ?
                    """.trimIndent(),
                    arrayOf(lid.toString()),
                ).use { lc ->
                    if (lc.moveToFirst()) {
                        entries.add(
                            LexiconDictionaryEntry(
                                lemmaId = lc.getLong(0),
                                langCode = safeCol(lc, 1),
                                lemma = safeCol(lc, 2),
                                lemmaBare = safeCol(lc, 3),
                                posTag = safeCol(lc, 4, "N"),
                                rootForm = if (lc.isNull(5)) null else lc.getString(5),
                                shortGloss = safeCol(lc, 6),
                                fullEntry = safeCol(lc, 7),
                                sourceDict = safeCol(lc, 8),
                                surfaceForms = forms,
                                matchedSurfaceNote = morphNote,
                            )
                        )
                    }
                }
            }
            entries
        } }.getOrNull() ?: emptyList()

    /**
     * Offline Tap-to-Parse Morphological Analyzer (`lexicon_forms` -> `lexicon_lemmas`).
     * Supports direct inflected forms, Semitic proclitics (ב, כ, ל, מ, ה, ו, ש), and Hebrew <-> Aramaic cross-lookup.
     */
    fun parseTokenMorphology(context: Context, langCode: String, rawToken: String): List<LexiconParseHit> =
        runCatching { obtainReadyDb(context)?.let { conn ->
            val primary = parseTokenMorphologyOnConn(conn, langCode, rawToken)
            if (primary.isNotEmpty()) {
                primary
            } else if (langCode == "arc") {
                parseTokenMorphologyOnConn(conn, "heb", rawToken)
            } else if (langCode == "heb") {
                parseTokenMorphologyOnConn(conn, "arc", rawToken)
            } else {
                emptyList()
            }
        } }.getOrNull() ?: emptyList()

    private fun parseTokenMorphologyOnConn(
        conn: SQLiteDatabase,
        langCode: String,
        rawToken: String,
    ): List<LexiconParseHit> {
        val cleaned = rawToken.trim { ch ->
            !ch.isLetterOrDigit() && ch.category != CharCategory.NON_SPACING_MARK
        }.replace("־", "")
        if (cleaned.isEmpty()) return emptyList()
        val bare = stripDiacritics(cleaned)
        if (bare.isEmpty()) return emptyList()

        val results = ArrayList<LexiconParseHit>()
        val seenLemmaMorph = HashSet<String>()

        fun queryCandidate(candBare: String, procliticDesc: String?) {
            conn.rawQuery(
                """
                SELECT f.morph_code, l.lemma_id, l.lang_code, l.lemma, COALESCE(l.pos_tag, 'N'),
                       l.root_form, l.short_gloss, l.full_entry, l.source_dict
                FROM lexicon_forms f
                JOIN lexicon_lemmas l ON l.lemma_id = f.lemma_id
                WHERE f.lang_code = ? AND f.surface_bare = ?
                ORDER BY l.lemma_id ASC
                """.trimIndent(),
                arrayOf(langCode, candBare),
            ).use { c ->
                while (c.moveToNext()) {
                    val lid = c.getLong(1)
                    val mCode = safeCol(c, 0)
                    val key = "$lid:$mCode"
                    if (seenLemmaMorph.add(key)) {
                        results.add(
                            LexiconParseHit(
                                surfaceToken = cleaned,
                                surfaceBare = bare,
                                procliticNote = procliticDesc,
                                morphCode = mCode,
                                lemmaId = lid,
                                langCode = safeCol(c, 2),
                                lemma = safeCol(c, 3),
                                posTag = safeCol(c, 4, "N"),
                                rootForm = if (c.isNull(5)) null else c.getString(5),
                                shortGloss = safeCol(c, 6),
                                fullEntry = safeCol(c, 7),
                                sourceDict = safeCol(c, 8),
                            )
                        )
                    }
                }
            }
        }

        queryCandidate(bare, null)

        if (results.isEmpty() && (langCode == "heb" || langCode == "arc") && bare.length >= 3) {
            val proclitics = listOf(
                "וה" to "Conj. וְ + Art. הַ",
                "וב" to "Conj. וְ + Prep. בְּ",
                "ול" to "Conj. וְ + Prep. לְ",
                "ומ" to "Conj. וְ + Prep. מִן",
                "וכ" to "Conj. וְ + Prep. כְּ",
                "ה" to "Def. Art. הַ",
                "ו" to "Conj. וְ ('and')",
                "ב" to "Prep. בְּ ('in/by')",
                "ל" to "Prep. לְ ('to/for')",
                "כ" to "Prep. כְּ ('as/like')",
                "מ" to "Prep. מִן ('from')",
                "ש" to "Rel. שֶׁ ('that/which')",
            )
            for ((pfx, desc) in proclitics) {
                if (bare.startsWith(pfx) && bare.length - pfx.length >= 2) {
                    queryCandidate(bare.substring(pfx.length), desc)
                    if (results.isNotEmpty()) break
                }
            }
        }

        if (results.isEmpty() && (langCode == "grc" || langCode == "ell")) {
            val elidedMap = mapOf(
                "δ" to ("δε" to "Elided δ' -> δέ"),
                "απ" to ("απο" to "Elided ἀπ' -> ἀπό"),
                "αφ" to ("απο" to "Aspirated ἀφ' -> ἀπό"),
                "υπ" to ("υπο" to "Elided ὑπ' -> ὑπό"),
                "κατ" to ("κατα" to "Elided κατ' -> κατά"),
                "επ" to ("επι" to "Elided ἐπ' -> ἐπί"),
                "μετ" to ("μετα" to "Elided μετ' -> μετά"),
            )
            elidedMap[bare]?.let { (fullForm, note) ->
                queryCandidate(fullForm, note)
            }
        }

        if (results.isEmpty() && langCode == "lat" && bare.length >= 5) {
            for ((enc, desc) in listOf("que" to "Enclitic -que ('and')", "ve" to "Enclitic -ve ('or')", "ne" to "Interrog. -ne")) {
                if (bare.endsWith(enc) && bare.length - enc.length >= 2) {
                    queryCandidate(bare.removeSuffix(enc), desc)
                    if (results.isNotEmpty()) break
                }
            }
        }

        if (results.isEmpty()) {
            results.addAll(GroveOpenDictionaryBridge.analyzeInflectedStemOffline(conn, langCode, cleaned, bare))
        }

        return results
    }

    fun probeOfflineEngineStatus(context: Context): String {
        val nllbBin = File(SenviaRuntimeBootstrap.runtimeBinDir(context), "senvia-nllb-translate")
        val hasNllb = nllbBin.isFile && nllbBin.canExecute()
        val hasSentia = runCatching {
            val conn = (URL("http://127.0.0.1:8081/health").openConnection() as HttpURLConnection).apply {
                connectTimeout = 350
                readTimeout = 350
            }
            val ok = conn.responseCode in 200..299
            conn.disconnect()
            ok
        }.getOrDefault(false)

        val (_, _, totalLemmas) = libraryTotals(context)
        return buildString {
            if (hasNllb) append("CTranslate2 NLLB-200 READY • ")
            if (hasSentia) append("Sentia Local LLM (:8081) ONLINE • ")
            append("Morphological Lexicon ($totalLemmas Lemmas) + Open-License Wiktionary/FreeDict Bridge (CC BY-SA) ACTIVE")
        }
    }

    /**
     * Unified Offline Translation & Word-by-Word Morphological Gloss Bridge for BOTH
     * arbitrary user-entered passages (in Grove's Translate Studio) AND Canonical Library loci!
     */
    fun lookupOpenDictionaryAndCache(
        context: Context,
        rawWord: String,
        preferredLangCode: String? = null,
    ): List<LexiconParseHit> {
        val db = obtainReadyDb(context)
        val openHits = GroveOpenDictionaryBridge.lookupAndCacheOpenDictionary(context, db, rawWord, preferredLangCode)
        val bare = stripDiacritics(rawWord)
        return openHits.map { h ->
            LexiconParseHit(
                surfaceToken = rawWord.trim(),
                surfaceBare = bare,
                procliticNote = "Cached from Open Dictionary",
                morphCode = "OPEN-LEX",
                lemmaId = h.cachedLemmaId ?: -1L,
                langCode = h.langCode,
                lemma = h.headword,
                posTag = h.posTag,
                rootForm = h.phonetic,
                shortGloss = h.shortGloss,
                fullEntry = h.fullDefinition,
                sourceDict = h.licenseSource,
            )
        }
    }

    fun translatePassageOffline(
        context: Context,
        sourceText: String,
        sourceLangCode: String?,
        targetLangCode: String,
        targetNllbCode: String,
        attachToNodeId: Long? = null,
        allowOpenDictionaryWebFallback: Boolean = false,
    ): OfflineTranslationResult {
        val cleanSrc = sourceText.trim()
        val resolvedSrcLang = sourceLangCode?.takeIf { it.isNotBlank() && it != "auto" }
            ?: detectScriptLang(cleanSrc, fallback = "grc")
        val resolvedSrcNllb = nllbForIso(resolvedSrcLang)

        val bundle = attachToNodeId?.let { loadNodeBundle(context, it) }
        val humanRef = bundle?.variants?.firstOrNull { it.provenance == "HUMAN_TRANS" && it.langCode == targetLangCode }?.bodyText
            ?: bundle?.variants?.firstOrNull { it.provenance == "HUMAN_TRANS" }?.bodyText

        // Build word-by-word morphological parse table across all tokens
        val wordParses = ArrayList<LexiconParseHit>()
        if (resolvedSrcLang == "zho") {
            var idx = 0
            while (idx < cleanSrc.length && wordParses.size < 40) {
                if (cleanSrc[idx].isLetter()) {
                    val bigram = if (idx + 2 <= cleanSrc.length) cleanSrc.substring(idx, idx + 2) else cleanSrc.substring(idx, idx + 1)
                    val hit = parseTokenMorphology(context, "zho", bigram).firstOrNull()
                        ?: parseTokenMorphology(context, "zho", cleanSrc.substring(idx, idx + 1)).firstOrNull()
                    if (hit != null) wordParses.add(hit)
                }
                idx++
            }
        } else {
            val rawTokens = cleanSrc.split(Regex("\\s+")).take(64)
            var openLookupsUsed = 0
            for (tok in rawTokens) {
                var hit = parseTokenMorphology(context, resolvedSrcLang, tok).firstOrNull()
                if (hit == null && allowOpenDictionaryWebFallback && openLookupsUsed < 6 && tok.length >= 2) {
                    openLookupsUsed++
                    hit = lookupOpenDictionaryAndCache(context, tok, resolvedSrcLang).firstOrNull()
                }
                if (hit != null) wordParses.add(hit)
            }
        }

        val nllbBin = File(SenviaRuntimeBootstrap.runtimeBinDir(context), "senvia-nllb-translate")
        var engineLabel = "Offline Morphological Lexicon & Parallel Corpus Bridge"
        var edition = "ct2_nllb600m_int8_lexbridge"
        var translated = ""

        if (nllbBin.isFile && nllbBin.canExecute() && cleanSrc.isNotEmpty()) {
            runCatching {
                val proc = ProcessBuilder(
                    nllbBin.absolutePath,
                    "--src", resolvedSrcNllb,
                    "--tgt", targetNllbCode,
                    "--text", cleanSrc,
                ).redirectErrorStream(true).start()
                val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
                if (proc.waitFor() == 0 && out.isNotEmpty()) {
                    translated = out
                    edition = "ct2_nllb600m_int8"
                    engineLabel = "CTranslate2 NLLB-200 (ct2_nllb600m_int8)"
                }
            }
        }

        if (translated.isEmpty() && cleanSrc.isNotEmpty()) {
            runCatching {
                val prompt = "Translate faithfully from $resolvedSrcLang ($resolvedSrcNllb) into $targetLangCode ($targetNllbCode):\n$cleanSrc\nTranslation:"
                val payload = JSONObject()
                    .put("prompt", prompt)
                    .put("n_predict", 320)
                    .put("temperature", 0.15)
                    .toString()
                val conn = (URL("http://127.0.0.1:8081/completion").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 1400
                    readTimeout = 5500
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode == 200) {
                    val resp = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val content = JSONObject(resp).optString("content", "").trim()
                    if (content.isNotEmpty()) {
                        translated = content
                        edition = "sentia_local_mt"
                        engineLabel = "Sentia Local LLM (127.0.0.1:8081)"
                    }
                }
                conn.disconnect()
            }
        }

        if (translated.isEmpty()) {
            val tokens = if (resolvedSrcLang == "zho") {
                cleanSrc.map { it.toString() }
            } else {
                cleanSrc.split(Regex("\\s+")).filter { it.isNotBlank() }
            }
            val interlinear = tokens.take(56).map { tok ->
                val hit = parseTokenMorphology(context, resolvedSrcLang, tok).firstOrNull()
                if (hit != null) {
                    "${hit.surfaceToken} -> \"${hit.shortGloss}\" (${hit.lemma}, ${hit.morphCode})"
                } else {
                    tok
                }
            }

            // Also probe parallel corpus FTS5 if user pasted a phrase matching a seeded canonical locus!
            val parallelHit = if (humanRef == null && cleanSrc.length >= 4) {
                val fts = searchLocusFts(context, cleanSrc.split(Regex("\\s+")).take(3).joinToString(" "), limit = 3)
                fts.firstOrNull()?.let { fh ->
                    loadNodeBundle(context, fh.nodeId)?.variants
                        ?.firstOrNull { it.langCode == targetLangCode || it.provenance == "HUMAN_TRANS" }
                        ?.let { v -> "${fh.workTitle} (${fh.shortRef}, ${v.editionCode}): ${v.bodyText}" }
                }
            } else null

            translated = buildString {
                if (!humanRef.isNullOrBlank() && targetLangCode == "eng") {
                    append(humanRef)
                    append("\n\n[Interlinear Morphological Analysis ($resolvedSrcNllb -> $targetNllbCode)]:\n")
                    append(interlinear.joinToString(" • "))
                } else {
                    append("[Interlinear Morphological Gloss ($resolvedSrcNllb -> $targetNllbCode)]:\n")
                    append(interlinear.joinToString(" • "))
                    if (!humanRef.isNullOrBlank()) {
                        append("\n\n[Aligned Canonical Edition]:\n")
                        append(humanRef)
                    } else if (!parallelHit.isNullOrBlank()) {
                        append("\n\n[Closest Parallel Corpus Witness]:\n")
                        append(parallelHit)
                    }
                }
            }
        }

        val saved = if (attachToNodeId != null && translated.isNotBlank()) {
            saveVariant(
                context = context,
                nodeId = attachToNodeId,
                langCode = targetLangCode,
                nllbCode = targetNllbCode,
                editionCode = edition,
                provenance = "INTERNAL_MT",
                bodyText = translated,
            )
        } else null

        return OfflineTranslationResult(
            sourceLang = resolvedSrcLang,
            sourceNllb = resolvedSrcNllb,
            targetLang = targetLangCode,
            targetNllb = targetNllbCode,
            engineLabel = engineLabel,
            editionCode = edition,
            translatedText = translated,
            alignedHumanReference = humanRef,
            wordByWordParses = wordParses,
            savedVariant = saved,
        )
    }

    fun generateAndCacheOfflineTranslation(
        context: Context,
        nodeId: Long,
        targetLangCode: String,
        targetNllbCode: String,
    ): LocusVariantRecord? {
        val bundle = loadNodeBundle(context, nodeId) ?: return null
        val srcVar = bundle.variants.firstOrNull { it.provenance == "PRIMARY" }
            ?: bundle.variants.firstOrNull()
            ?: return null
        return translatePassageOffline(
            context = context,
            sourceText = srcVar.bodyText,
            sourceLangCode = srcVar.langCode,
            targetLangCode = targetLangCode,
            targetNllbCode = targetNllbCode,
            attachToNodeId = nodeId,
        ).savedVariant
    }

    fun saveUserForkAnnotation(context: Context, nodeId: Long, noteText: String): LocusVariantRecord? {
        val clean = noteText.trim()
        if (clean.isEmpty()) return null
        return saveVariant(
            context = context,
            nodeId = nodeId,
            langCode = "eng",
            nllbCode = "eng_Latn",
            editionCode = "user_scholarly_fork",
            provenance = "USER_FORK",
            bodyText = clean,
        )
    }

    private fun saveVariant(
        context: Context,
        nodeId: Long,
        langCode: String,
        nllbCode: String,
        editionCode: String,
        provenance: String,
        bodyText: String,
    ): LocusVariantRecord? =
        runCatching { obtainReadyDb(context)?.let { conn ->
            val nowSec = System.currentTimeMillis() / 1000L
            val bare = if (langCode in setOf("grc", "ell", "heb", "arc", "ara")) stripDiacritics(bodyText) else ""
            val cv = ContentValues().apply {
                put("node_id", nodeId)
                put("lang_code", langCode)
                put("nllb_code", nllbCode)
                put("edition_code", editionCode)
                put("provenance", provenance)
                put("body_text", bodyText)
                put("body_bare", bare)
                put("created_utc", nowSec)
            }
            conn.insertWithOnConflict("locus_variants", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            invalidateRamHotCache()
            conn.rawQuery(
                """
                SELECT variant_id, node_id, lang_code, nllb_code, edition_code, provenance, body_text, created_utc
                FROM locus_variants WHERE node_id = ? AND lang_code = ? AND edition_code = ?
                """.trimIndent(),
                arrayOf(nodeId.toString(), langCode, editionCode),
            ).use { c ->
                if (c.moveToFirst()) {
                    LocusVariantRecord(
                        c.getLong(0), c.getLong(1), c.getString(2), c.getString(3),
                        c.getString(4), c.getString(5), c.getString(6), c.getLong(7),
                    )
                } else null
            }
        } }.getOrNull()

    private fun extractSnippet(body: String, needle: String): String {
        val idx = body.indexOf(needle, ignoreCase = true)
        if (idx < 0) return body.take(180)
        val start = (idx - 55).coerceAtLeast(0)
        val end = (idx + needle.length + 115).coerceAtMost(body.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < body.length) "…" else ""
        return prefix + body.substring(start, end).trim() + suffix
    }

    private fun scalarLong(db: SQLiteDatabase, sql: String): Long =
        runCatching {
            db.rawQuery(sql, null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        }.getOrDefault(0L)

    private fun readMetaValue(db: SQLiteDatabase, key: String): String? =
        runCatching {
            db.rawQuery("SELECT value FROM grove_meta WHERE key = ?", arrayOf(key)).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()

    private fun writeMetaValue(db: SQLiteDatabase, key: String, value: String) {
        runCatching {
            val cv = ContentValues().apply {
                put("key", key)
                put("value", value)
            }
            db.insertWithOnConflict("grove_meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }
}
