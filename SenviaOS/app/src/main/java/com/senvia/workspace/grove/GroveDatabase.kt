package com.senvia.workspace.grove

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.io.File

internal class GroveDatabase(val privateGroveDir: File) {
    val cortexFile = File(privateGroveDir, "cortex.db")
    val proposalsFile = File(privateGroveDir, "proposals.db")
    val journalDir = File(privateGroveDir, "journal")

    @Volatile private var cortexDb: SQLiteDatabase? = null
    @Volatile private var proposalsDb: SQLiteDatabase? = null

    private fun configureConnection(db: SQLiteDatabase, enableWal: Boolean = true) {
        if (enableWal) {
            runCatching { db.enableWriteAheadLogging() }
            runCatching {
                com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.applyAdaptiveSqlRamPragmas(
                    db,
                    lowRamEco = !com.senvia.workspace.config.SenviaPreferences.sentiaCoreActiveCached,
                )
            }
        }
        runCatching { db.rawQuery("PRAGMA busy_timeout = 5000;", null).use { it.moveToFirst() } }
        runCatching { db.setForeignKeyConstraintsEnabled(true) }
    }

    @Synchronized
    fun ensureProposalsStore(): SQLiteDatabase {
        proposalsDb?.let { if (it.isOpen) return it }
        privateGroveDir.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(proposalsFile, null)
        configureConnection(db, enableWal = true)
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS GroveProposals (
                id TEXT PRIMARY KEY,
                proposed_type TEXT NOT NULL,
                proposed_title TEXT NOT NULL,
                domain TEXT NOT NULL,
                symbolic_repr TEXT,
                body_text TEXT NOT NULL,
                artifact_rel_path TEXT,
                artifact_sha256 TEXT NOT NULL,
                target_artifact_rel_path TEXT,
                source_refs_json TEXT NOT NULL,
                engine TEXT NOT NULL,
                model TEXT NOT NULL,
                status TEXT NOT NULL CHECK (status IN ('PROPOSED','ACCEPTED','REJECTED','SUPERSEDED')),
                rejection_reason TEXT,
                promoted_object_id TEXT,
                created_at_ms INTEGER NOT NULL,
                decided_at_ms INTEGER
            );
            """.trimIndent()
        )
        proposalsDb = db
        return db
    }

    @Synchronized
    fun openAuthoritative(): SQLiteDatabase? {
        cortexDb?.takeIf { it.isOpen }?.let { return it }
        if (!cortexFile.isFile) return null
        return runCatching {
            val reopened = SQLiteDatabase.openDatabase(cortexFile.path, null, SQLiteDatabase.OPEN_READWRITE)
            configureConnection(reopened, enableWal = true)
            cortexDb = reopened
            reopened
        }.getOrNull()
    }

    fun closeAll() {
        runCatching { cortexDb?.close() }
        runCatching { proposalsDb?.close() }
        cortexDb = null
        proposalsDb = null
    }

    fun bootstrapOrMigrate(
        manifest: GroveVendorManifest,
        onStateChanged: (GroveState, String?) -> Unit,
    ): GroveState {
        privateGroveDir.mkdirs()
        journalDir.mkdirs()
        ensureProposalsStore()

        if (!cortexFile.exists()) {
            // Clear any stale v0.8.0 PRAGMA bootstrap note if cortex.db was never promoted
            File(journalDir, "quarantine.last.txt").delete()
            onStateChanged(GroveState.INITIALIZING, "Bootstrapping cortex.db from vendor seed ${manifest.groveVersion}")
            return runFirstBootSeed(manifest, onStateChanged)
        }

        val inspection = inspectLiveDatabase(cortexFile, manifest)
        if (!inspection.healthy) {
            quarantineCorruptDatabase(inspection.reason ?: "Integrity check failed")
            onStateChanged(GroveState.INITIALIZING, "Archived stale DB to journal/; reseeding clean cortex.db")
            return runFirstBootSeed(manifest, onStateChanged)
        }

        val liveRev = inspection.schemaRevision
        if (liveRev > manifest.schemaRevision) {
            onStateChanged(
                GroveState.SAFE_MODE,
                "Live schema v$liveRev exceeds vendor v${manifest.schemaRevision}; safe mode active",
            )
            return GroveState.SAFE_MODE
        }

        if (liveRev < manifest.minUpgradeableSchemaRevision) {
            quarantineCorruptDatabase("Archived legacy schema revision v$liveRev for clean reseed")
            File(journalDir, "quarantine.last.txt").delete()
            onStateChanged(GroveState.INITIALIZING, "Archived legacy schema v$liveRev to journal/; reseeding v${manifest.schemaRevision}")
            return runFirstBootSeed(manifest, onStateChanged)
        }

        if (liveRev < manifest.schemaRevision) {
            onStateChanged(GroveState.MIGRATING, "Migrating cortex.db v$liveRev -> v${manifest.schemaRevision}")
            return runTransactionalUpgrade(manifest, liveRev, onStateChanged)
        }

        val db = SQLiteDatabase.openDatabase(cortexFile.path, null, SQLiteDatabase.OPEN_READWRITE)
        configureConnection(db, enableWal = true)

        val liveSeedVer = readMeta(db, "vendor_seed_version")
        if (liveSeedVer != manifest.groveVersion) {
            db.beginTransaction()
            try {
                executeSqlScript(db, manifest.seedFile.readText(Charsets.UTF_8))
                writeMeta(db, "vendor_seed_version", manifest.groveVersion)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        GroveCab01Gate.ensureCab01Tables(db)
        runCatching { GroveLocusRepository.ensureLocusSchemaAndSeed(db, manifest.rootDir) }
        cortexDb = db
        onStateChanged(GroveState.READY, null)
        return GroveState.READY
    }

    private fun runFirstBootSeed(
        manifest: GroveVendorManifest,
        onStateChanged: (GroveState, String?) -> Unit,
    ): GroveState {
        val nonce = System.nanoTime()
        val tmpDbFile = File(privateGroveDir, "cortex.db.tmp.$nonce")
        return try {
            manifest.verifyAllDigests()
            val tmpDb = SQLiteDatabase.openOrCreateDatabase(tmpDbFile, null)
            try {
                configureConnection(tmpDb, enableWal = false)
                tmpDb.beginTransaction()
                try {
                    executeSqlScript(tmpDb, manifest.schemaFile.readText(Charsets.UTF_8))
                    executeSqlScript(tmpDb, manifest.seedFile.readText(Charsets.UTF_8))
                    val now = System.currentTimeMillis().toString()
                    writeMeta(tmpDb, "database_family", manifest.databaseFamily)
                    writeMeta(tmpDb, "schema_revision", manifest.schemaRevision.toString())
                    writeMeta(tmpDb, "vendor_seed_version", manifest.groveVersion)
                    writeMeta(tmpDb, "initialized_at_ms", now)
                    writeMeta(tmpDb, "last_integrity_ok", "1")
                    tmpDb.setTransactionSuccessful()
                } finally {
                    tmpDb.endTransaction()
                }
                verifyQuickCheckAndFk(tmpDb)
                verifyExpectedSeedCounts(tmpDb, manifest)
            } finally {
                tmpDb.close()
            }

            deleteWalSidecars(cortexFile)
            check(tmpDbFile.renameTo(cortexFile)) { "Atomic promotion to cortex.db failed" }

            val live = SQLiteDatabase.openDatabase(cortexFile.path, null, SQLiteDatabase.OPEN_READWRITE)
            configureConnection(live, enableWal = true)
            GroveCab01Gate.ensureCab01Tables(live)
            runCatching { GroveLocusRepository.ensureLocusSchemaAndSeed(live, manifest.rootDir) }
            cortexDb = live
            onStateChanged(GroveState.READY, null)
            GroveState.READY
        } catch (t: Throwable) {
            tmpDbFile.delete()
            deleteWalSidecars(tmpDbFile)
            onStateChanged(GroveState.QUARANTINED, "Bootstrap failed: ${t.message}")
            GroveState.QUARANTINED
        }
    }

    private fun runTransactionalUpgrade(
        manifest: GroveVendorManifest,
        liveRev: Int,
        onStateChanged: (GroveState, String?) -> Unit,
    ): GroveState {
        val nonce = System.nanoTime()
        val migDbFile = File(privateGroveDir, "cortex.db.mig.$nonce")
        return try {
            manifest.verifyAllDigests()
            val chain = manifest.resolveMigrationChain(liveRev, manifest.schemaRevision)

            val srcDb = SQLiteDatabase.openDatabase(cortexFile.path, null, SQLiteDatabase.OPEN_READONLY)
            try {
                srcDb.execSQL("VACUUM INTO '${migDbFile.absolutePath.replace("'", "''")}';")
            } finally {
                srcDb.close()
            }

            val candDb = SQLiteDatabase.openDatabase(migDbFile.path, null, SQLiteDatabase.OPEN_READWRITE)
            try {
                configureConnection(candDb, enableWal = false)
                candDb.beginTransaction()
                try {
                    for (step in chain) executeSqlScript(candDb, step.sqlFile.readText(Charsets.UTF_8))
                    executeSqlScript(candDb, manifest.seedFile.readText(Charsets.UTF_8))
                    writeMeta(candDb, "schema_revision", manifest.schemaRevision.toString())
                    writeMeta(candDb, "vendor_seed_version", manifest.groveVersion)
                    writeMeta(candDb, "last_migrated_at_ms", System.currentTimeMillis().toString())
                    candDb.setTransactionSuccessful()
                } finally {
                    candDb.endTransaction()
                }
                verifyFullIntegrityAndFk(candDb)
                val postRev = readMeta(candDb, "schema_revision")?.toIntOrNull()
                require(postRev == manifest.schemaRevision) { "Post-migration schema_revision=$postRev" }
            } finally {
                candDb.close()
            }

            if (manifest.backupPreviousRevision) {
                val bak = File(journalDir, "cortex.v$liveRev.$nonce.bak")
                cortexFile.copyTo(bak, overwrite = true)
                pruneOldBackups(manifest.maxRollbackSnapshots)
            }

            deleteWalSidecars(cortexFile)
            check(migDbFile.renameTo(cortexFile)) { "Atomic promotion of migrated cortex.db failed" }

            val live = SQLiteDatabase.openDatabase(cortexFile.path, null, SQLiteDatabase.OPEN_READWRITE)
            configureConnection(live, enableWal = true)
            GroveCab01Gate.ensureCab01Tables(live)
            runCatching { GroveLocusRepository.ensureLocusSchemaAndSeed(live, manifest.rootDir) }
            cortexDb = live
            onStateChanged(GroveState.READY, null)
            GroveState.READY
        } catch (t: Throwable) {
            migDbFile.delete()
            deleteWalSidecars(migDbFile)
            quarantineCorruptDatabase("Migration v$liveRev->v${manifest.schemaRevision} fallback reseed: ${t.message}")
            File(journalDir, "quarantine.last.txt").delete()
            runFirstBootSeed(manifest, onStateChanged)
        }
    }

    private data class InspectionResult(val healthy: Boolean, val schemaRevision: Int = -1, val reason: String? = null)

    private fun inspectLiveDatabase(dbFile: File, manifest: GroveVendorManifest): InspectionResult {
        return try {
            val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
            try {
                verifyQuickCheckAndFk(db)
                val family = readMeta(db, "database_family")
                if (family != manifest.databaseFamily) return InspectionResult(false, reason = "Unexpected database_family '$family'")
                val rev = readMeta(db, "schema_revision")?.toIntOrNull()
                    ?: return InspectionResult(false, reason = "Missing grove_meta.schema_revision")
                InspectionResult(true, schemaRevision = rev)
            } finally {
                db.close()
            }
        } catch (t: Throwable) {
            InspectionResult(false, reason = t.message ?: "Unreadable cortex.db")
        }
    }

    private fun quarantineCorruptDatabase(reason: String) {
        closeAll()
        if (cortexFile.exists()) {
            cortexFile.renameTo(File(journalDir, "cortex.quarantine.${System.currentTimeMillis()}.db"))
        }
        deleteWalSidecars(cortexFile)
        File(journalDir, "quarantine.last.txt").writeText(reason, Charsets.UTF_8)
    }

    private fun verifyQuickCheckAndFk(db: SQLiteDatabase) {
        db.rawQuery("PRAGMA quick_check;", null).use { c ->
            require(c.moveToFirst() && c.getString(0).equals("ok", ignoreCase = true)) { "PRAGMA quick_check failed" }
        }
        db.rawQuery("PRAGMA foreign_key_check;", null).use { c ->
            require(!c.moveToFirst()) { "PRAGMA foreign_key_check reported violations" }
        }
    }

    private fun verifyFullIntegrityAndFk(db: SQLiteDatabase) {
        db.rawQuery("PRAGMA integrity_check;", null).use { c ->
            require(c.moveToFirst() && c.getString(0).equals("ok", ignoreCase = true)) { "PRAGMA integrity_check failed" }
        }
        db.rawQuery("PRAGMA foreign_key_check;", null).use { c ->
            require(!c.moveToFirst()) { "PRAGMA foreign_key_check reported violations" }
        }
    }

    private fun verifyExpectedSeedCounts(db: SQLiteDatabase, manifest: GroveVendorManifest) {
        val agents = scalarLong(db, "SELECT COUNT(*) FROM Agents")
        val objects = scalarLong(db, "SELECT COUNT(*) FROM GroveObjects")
        val rels = scalarLong(db, "SELECT COUNT(*) FROM GroveRelations")
        require(agents == manifest.expectedAgents.toLong()) { "Agent count $agents != ${manifest.expectedAgents}" }
        require(objects == manifest.expectedObjects.toLong()) { "Object count $objects != ${manifest.expectedObjects}" }
        require(rels == manifest.expectedRelations.toLong()) { "Relation count $rels != ${manifest.expectedRelations}" }
    }

    private fun scalarLong(db: SQLiteDatabase, sql: String): Long =
        db.rawQuery(sql, null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    private fun readMeta(db: SQLiteDatabase, key: String): String? =
        db.rawQuery("SELECT value FROM grove_meta WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }

    private fun writeMeta(db: SQLiteDatabase, key: String, value: String) {
        val cv = ContentValues().apply { put("key", key); put("value", value) }
        db.insertWithOnConflict("grove_meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun executeSqlScript(db: SQLiteDatabase, sqlScript: String) {
        val statements = ArrayList<String>()
        val cur = StringBuilder()
        var inTrigger = false
        for (rawLine in sqlScript.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("--")) continue
            cur.append(rawLine).append('\n')
            val upper = line.uppercase()
            if (upper.startsWith("CREATE TRIGGER")) inTrigger = true
            if (inTrigger) {
                if (upper == "END;" || upper.endsWith(" END;")) {
                    statements.add(cur.toString().trim()); cur.clear(); inTrigger = false
                }
            } else if (line.endsWith(";")) {
                statements.add(cur.toString().trim()); cur.clear()
            }
        }
        if (cur.isNotBlank()) statements.add(cur.toString().trim())
        for (stmt in statements) {
            if (stmt.isEmpty()) continue
            val up = stmt.uppercase()
            if (up.startsWith("PRAGMA ")) {
                db.rawQuery(stmt, null).close()
            } else if (up.contains("VIRTUAL TABLE") || up.contains("GROVE_SEARCH")) {
                runCatching { db.execSQL(stmt) }
            } else {
                db.execSQL(stmt)
            }
        }
    }

    private fun deleteWalSidecars(base: File) {
        File(base.parentFile, "${base.name}-wal").delete()
        File(base.parentFile, "${base.name}-shm").delete()
    }

    private fun pruneOldBackups(keep: Int) {
        val baks = (journalDir.listFiles() ?: return)
            .filter { it.name.startsWith("cortex.v") && it.name.endsWith(".bak") }
            .sortedByDescending { it.lastModified() }
        for (old in baks.drop(keep.coerceAtLeast(0))) old.delete()
    }
}
