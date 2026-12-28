package com.senvia.workspace.grove

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.senvia.workspace.core.SenviaPath
import com.senvia.workspace.core.WorkspaceIndex
import com.senvia.workspace.core.WorkspaceLocation
import com.senvia.workspace.core.WorkspacePaths
import java.io.File
import java.nio.charset.StandardCharsets
import org.json.JSONArray

interface GroveService {
    fun status(): GroveStatus
    fun authoritativeDb(): SQLiteDatabase?
    fun repairOrReseed(): GroveStatus
    fun get(id: GroveId): GroveObject?
    fun search(query: GroveQuery): List<GroveObject>
    fun related(id: GroveId): List<GroveRelation>
    fun forkForUserEdit(id: GroveId, newTitle: String, newBodyText: String): GroveObject

    fun upsertAxiom(
        idRaw: String?,
        type: GroveObjectType,
        title: String,
        domain: String,
        symbolicRepr: String?,
        bodyText: String,
    ): GroveObject
    fun deleteObject(id: GroveId): Boolean
    fun buildEngineeringPhysicsPack(): Int
    fun exportAxiomsJson(): SenviaPath
    fun importAxiomsJson(): Int

    fun proposeGenerated(proposal: GeneratedProposal): GroveProposalId
    fun proposal(id: GroveProposalId): GroveProposal?
    fun listPendingProposals(): List<GroveProposal>
    fun acceptProposal(id: GroveProposalId): GroveId
    fun rejectProposal(id: GroveProposalId, reason: String? = null)
    fun listContradictions(): List<GroveCab01Gate.ContradictionRecord>
    fun formatCab01Report(): String

    fun export(id: GroveId, destination: SenviaPath)
}

internal class LocalGroveService(
    private val paths: WorkspacePaths,
    private val index: WorkspaceIndex,
    private val dbEngine: GroveDatabase,
    private val fallbackSeedDir: File? = null,
) : GroveService {

    @Volatile private var currentState: GroveState = GroveState.INITIALIZING
    @Volatile private var diagnosticMessage: String? = null

    @Synchronized
    fun initialize() {
        val candidates = resolveCandidateSeedDirs(fallbackSeedDir)
        if (candidates.isEmpty()) {
            dbEngine.ensureProposalsStore()
            currentState = GroveState.SAFE_MODE
            diagnosticMessage = "No Vendor Grove seed directory found"
            return
        }

        var lastError: String? = null
        for (seedDir in candidates) {
            try {
                val manifest = GroveVendorManifest.loadFromDirectory(seedDir)
                val state = dbEngine.bootstrapOrMigrate(manifest) { st, msg ->
                    currentState = st
                    diagnosticMessage = msg
                }
                if (state == GroveState.READY) {
                    if (manifest.copySeedArtifactsToUserGrove) {
                        runCatching { materializeMissingVendorArtifacts(manifest) }
                    }
                    return
                }
                lastError = diagnosticMessage
            } catch (t: Throwable) {
                lastError = t.message
            }
        }
        currentState = GroveState.QUARANTINED
        diagnosticMessage = lastError ?: "All vendor seed candidates failed"
    }

    @Synchronized
    override fun repairOrReseed(): GroveStatus {
        dbEngine.closeAll()
        GroveLocusRepository.invalidateRamHotCache()
        if (dbEngine.cortexFile.exists()) {
            dbEngine.journalDir.mkdirs()
            dbEngine.cortexFile.renameTo(
                File(dbEngine.journalDir, "cortex.manual_reseed.${System.currentTimeMillis()}.db")
            )
            File(dbEngine.privateGroveDir, "cortex.db-wal").delete()
            File(dbEngine.privateGroveDir, "cortex.db-shm").delete()
        }
        val seedDir = fallbackSeedDir?.takeIf { File(it, "manifest.json").isFile }
            ?: resolveCandidateSeedDirs(fallbackSeedDir).firstOrNull()
        if (seedDir != null) {
            runCatching {
                val manifest = GroveVendorManifest.loadFromDirectory(seedDir)
                dbEngine.bootstrapOrMigrate(manifest) { st, msg ->
                    currentState = st
                    diagnosticMessage = msg
                }
                if (currentState == GroveState.READY) {
                    runCatching { materializeMissingVendorArtifacts(manifest) }
                }
            }.onFailure { err ->
                currentState = GroveState.QUARANTINED
                diagnosticMessage = err.message
            }
        }
        return status()
    }

    override fun authoritativeDb(): SQLiteDatabase? = ensureReadyAuthoritativeDb()

    override fun status(): GroveStatus {
        val count = if (currentState == GroveState.READY) {
            dbEngine.openAuthoritative()?.let { db ->
                db.rawQuery(
                    "SELECT COUNT(*) FROM GroveObjects WHERE integrity_state = 'ACCEPTED_K'",
                    null,
                ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
            }
        } else null
        return GroveStatus(currentState, count, diagnostic = diagnosticMessage)
    }

    override fun get(id: GroveId): GroveObject? {
        val db = ensureReadyAuthoritativeDb() ?: return null
        return db.rawQuery(
            """
            SELECT id, object_type, title, domain, symbolic_repr, body_text,
                   artifact_rel_path, artifact_mime, integrity_state,
                   provenance_kind, provenance_ref, derived_from, created_at_ms, updated_at_ms
            FROM GroveObjects WHERE id = ? AND integrity_state = 'ACCEPTED_K'
            """.trimIndent(),
            arrayOf(id.value),
        ).use { c -> if (c.moveToFirst()) mapGroveObject(c) else null }
    }

    override fun search(query: GroveQuery): List<GroveObject> {
        val db = ensureReadyAuthoritativeDb() ?: return emptyList()
        val trimmed = query.text.trim()
        val limit = query.limit.coerceIn(1, 500)
        val out = ArrayList<GroveObject>()

        if (trimmed.isEmpty()) {
            val sql = "SELECT id, object_type, title, domain, symbolic_repr, body_text, " +
                "artifact_rel_path, artifact_mime, integrity_state, " +
                "provenance_kind, provenance_ref, derived_from, created_at_ms, updated_at_ms " +
                "FROM GroveObjects WHERE integrity_state = 'ACCEPTED_K' " +
                (if (query.typeFilter != null) "AND object_type = ? " else "") +
                "ORDER BY updated_at_ms DESC LIMIT $limit"
            val args = if (query.typeFilter != null) arrayOf(query.typeFilter.name) else emptyArray()
            db.rawQuery(sql, args).use { c -> while (c.moveToNext()) out.add(mapGroveObject(c)) }
            return out
        }

        val keywords = GroveKnowledgeIngestor.tokenizeQueryKeywords(trimmed)
        val ftsReserved = setOf("and", "or", "not", "near")
        val ftsTokens = keywords
            .map { it.replace(Regex("[^a-z0-9]"), "") }
            .filter { it.length >= 2 && it !in ftsReserved }
            .distinct()
            .take(8)
        val candidateById = LinkedHashMap<String, GroveObject>()

        fun collectFtsMatch(matchExpr: String) {
            if (matchExpr.isBlank()) return
            runCatching {
                val ftsSql = "SELECT g.id, g.object_type, g.title, g.domain, g.symbolic_repr, g.body_text, " +
                    "g.artifact_rel_path, g.artifact_mime, g.integrity_state, " +
                    "g.provenance_kind, g.provenance_ref, g.derived_from, g.created_at_ms, g.updated_at_ms " +
                    "FROM GroveObjects g JOIN grove_search f ON g.row_id = f.docid " +
                    "WHERE g.integrity_state = 'ACCEPTED_K' AND grove_search MATCH ? " +
                    (if (query.typeFilter != null) "AND g.object_type = ? " else "") +
                    "ORDER BY g.updated_at_ms DESC LIMIT $limit"
                val args = if (query.typeFilter != null) arrayOf(matchExpr, query.typeFilter.name) else arrayOf(matchExpr)
                db.rawQuery(ftsSql, args).use { c ->
                    while (c.moveToNext()) {
                        val obj = mapGroveObject(c)
                        candidateById.putIfAbsent(obj.id.value, obj)
                    }
                }
            }
        }

        // 1. Unified FTS4 OR query first (with reserved operators stripped), plus per-token FTS4 union fallback!
        if (ftsTokens.isNotEmpty()) {
            collectFtsMatch(ftsTokens.joinToString(" OR ") { "$it*" })
            if (candidateById.isEmpty()) {
                for (tok in ftsTokens) collectFtsMatch("$tok*")
            }
        }

        // 2. Fallback / supplement via escaped multi-keyword LIKE when symbolic operators (`:`, `=`, `_`) weren't indexed by FTS
        if (candidateById.isEmpty()) {
            val probeTerms = if (keywords.isNotEmpty()) keywords.take(5) else listOf(trimmed)
            for (term in probeTerms) {
                val esc = escapeSqlLike(term)
                val pat = "%$esc%"
                val likeSql = "SELECT id, object_type, title, domain, symbolic_repr, body_text, " +
                    "artifact_rel_path, artifact_mime, integrity_state, " +
                    "provenance_kind, provenance_ref, derived_from, created_at_ms, updated_at_ms " +
                    "FROM GroveObjects WHERE integrity_state = 'ACCEPTED_K' " +
                    "AND (id LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' OR domain LIKE ? ESCAPE '\\' " +
                    "OR body_text LIKE ? ESCAPE '\\' OR COALESCE(symbolic_repr,'') LIKE ? ESCAPE '\\') " +
                    (if (query.typeFilter != null) "AND object_type = ? " else "") +
                    "LIMIT $limit"
                val args = ArrayList<String>().apply {
                    add(pat); add(pat); add(pat); add(pat); add(pat)
                    if (query.typeFilter != null) add(query.typeFilter.name)
                }
                runCatching {
                    db.rawQuery(likeSql, args.toTypedArray()).use { c ->
                        while (c.moveToNext()) {
                            val obj = mapGroveObject(c)
                            candidateById.putIfAbsent(obj.id.value, obj)
                        }
                    }
                }
            }
        }

        // 3. Rank all matched candidates across ID, title, domain, symbolic invariant & body
        val rankTokens = if (keywords.isNotEmpty()) keywords else listOf(trimmed.lowercase())
        val ranked = candidateById.values.sortedWith(
            compareByDescending<GroveObject> { obj ->
                val idL = obj.id.value.lowercase()
                val tL = obj.title.lowercase()
                val dL = obj.domain.lowercase()
                val sL = obj.symbolicRepr?.lowercase().orEmpty()
                val bL = obj.bodyText.lowercase()
                var sc = 0
                for (rk in rankTokens) {
                    if (rk == idL || idL.endsWith(":$rk")) sc += 20
                    else if (rk in idL) sc += 10
                    if (rk in tL) sc += 12
                    if (rk in dL) sc += 7
                    if (sL.isNotEmpty() && rk in sL) sc += 6
                    if (rk in bL) sc += 3
                }
                sc
            }.thenByDescending { it.updatedAtMs }
        )
        out.addAll(ranked.take(limit))
        return out
    }

    override fun related(id: GroveId): List<GroveRelation> {
        val db = ensureReadyAuthoritativeDb() ?: return emptyList()
        val out = ArrayList<GroveRelation>()
        db.rawQuery(
            "SELECT src_id, dst_id, rel_type, weight FROM GroveRelations WHERE src_id = ? OR dst_id = ?",
            arrayOf(id.value, id.value),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(GroveRelation(GroveId(c.getString(0)), GroveId(c.getString(1)), c.getString(2), c.getDouble(3)))
            }
        }
        return out
    }

    @Synchronized
    override fun forkForUserEdit(id: GroveId, newTitle: String, newBodyText: String): GroveObject {
        val db = requireNotNull(ensureReadyAuthoritativeDb()) { "Grove is in $currentState" }
        val orig = get(id) ?: throw NoSuchElementException("Unknown GroveObject: ${id.value}")
        val forkedId = orig.id.forkedForUser()
        val now = System.currentTimeMillis()
        val prov = GroveProvenance.UserCreated(createdAtMs = now, derivedFrom = orig.id)
        val artRel = "Artifacts/${forkedId.value.replace(':', '_')}.md"
        val artPath = SenviaPath.create(WorkspaceLocation.GROVE, artRel)

        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("id", forkedId.value)
                put("object_type", orig.type.name)
                put("title", newTitle.trim())
                put("domain", orig.domain)
                put("symbolic_repr", orig.symbolicRepr)
                put("body_text", newBodyText)
                put("artifact_rel_path", artRel)
                put("artifact_mime", "text/markdown")
                put("integrity_state", IntegrityState.ACCEPTED_K.name)
                put("provenance_kind", prov.kindWire)
                put("provenance_ref", prov.refWire)
                put("derived_from", orig.id.value)
                put("created_at_ms", now)
                put("updated_at_ms", now)
            }
            db.insertWithOnConflict("GroveObjects", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        writeGroveArtifactWithFallback(artPath, "# $newTitle\n\n$newBodyText\n")
        GroveLocusRepository.invalidateRamHotCache()
        return requireNotNull(get(forkedId))
    }


    @Synchronized
    override fun upsertAxiom(
        idRaw: String?,
        type: GroveObjectType,
        title: String,
        domain: String,
        symbolicRepr: String?,
        bodyText: String,
    ): GroveObject {
        val db = requireNotNull(ensureReadyAuthoritativeDb()) { "Grove is in $currentState" }
        val cleanTitle = title.trim()
        val cleanDomain = domain.trim().ifEmpty { "eng.general" }
        val cleanBody = bodyText.trim()
        require(cleanTitle.isNotEmpty()) { "Title cannot be empty" }
        require(cleanBody.isNotEmpty()) { "Axiom body cannot be empty" }

        val now = System.currentTimeMillis()
        val cleanIdStr = if (!idRaw.isNullOrBlank()) {
            val s = idRaw.trim().lowercase().replace(Regex("[^a-z0-9:._-]"), "-")
            if (':' in s) s else "${type.name.lowercase()}:$s"
        } else {
            "${type.name.lowercase()}:usr-${now.toString(36)}"
        }
        val gid = GroveId(cleanIdStr)
        val existing = get(gid)
        val createdMs = existing?.createdAtMs ?: now
        val prov = GroveProvenance.UserCreated(createdAtMs = createdMs, derivedFrom = existing?.derivedFrom)
        val artRel = "Axioms/${gid.value.replace(':', '_')}.md"
        val artPath = SenviaPath.create(WorkspaceLocation.GROVE, artRel)

        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("id", gid.value)
                put("object_type", type.name)
                put("title", cleanTitle)
                put("domain", cleanDomain)
                put("symbolic_repr", symbolicRepr?.trim()?.takeIf { it.isNotEmpty() })
                put("body_text", cleanBody)
                put("artifact_rel_path", artRel)
                put("artifact_mime", "text/markdown")
                put("integrity_state", IntegrityState.ACCEPTED_K.name)
                put("provenance_kind", prov.kindWire)
                put("provenance_ref", prov.refWire)
                put("created_at_ms", createdMs)
                put("updated_at_ms", now)
            }
            if (existing != null) {
                db.update("GroveObjects", cv, "id = ?", arrayOf(gid.value))
            } else {
                db.insertWithOnConflict("GroveObjects", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        val md = buildString {
            append("# ").append(cleanTitle).append("\n\n")
            append("- **ID:** `").append(gid.value).append("`\n")
            append("- **Type:** `").append(type.name).append("`\n")
            append("- **Domain:** `").append(cleanDomain).append("`\n")
            if (!symbolicRepr.isNullOrBlank()) {
                append("- **Symbolic Invariant:** `").append(symbolicRepr.trim()).append("`\n")
            }
            append("\n").append(cleanBody).append("\n")
        }
        writeGroveArtifactWithFallback(artPath, md)
        GroveLocusRepository.invalidateRamHotCache()
        return requireNotNull(get(gid))
    }

    @Synchronized
    override fun deleteObject(id: GroveId): Boolean {
        val db = requireNotNull(ensureReadyAuthoritativeDb()) { "Grove is in $currentState" }
        val existing = get(id)
        var rows = 0
        db.beginTransaction()
        try {
            db.delete("GroveRelations", "src_id = ? OR dst_id = ?", arrayOf(id.value, id.value))
            rows = db.delete("GroveObjects", "id = ?", arrayOf(id.value))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        existing?.artifact?.let { sPath ->
            runCatching { paths.androidFile(sPath).delete() }
            runCatching { File(dbEngine.privateGroveDir, "mirror/${sPath.relativePath}").delete() }
        }
        GroveLocusRepository.invalidateRamHotCache()
        return rows > 0
    }

    @Synchronized
    override fun buildEngineeringPhysicsPack(): Int {
        var count = 0
        for (spec in GroveAxiomCatalog.CORE_PACK) {
            upsertAxiom(spec.id, GroveObjectType.AXIOM, spec.title, spec.domain, spec.symbolicRepr, spec.bodyText)
            count++
        }
        return count
    }

    @Synchronized
    override fun exportAxiomsJson(): SenviaPath {
        val all = search(GroveQuery(text = "", limit = 500))
        val arr = JSONArray()
        for (o in all) {
            arr.put(
                org.json.JSONObject().apply {
                    put("id", o.id.value)
                    put("type", o.type.name)
                    put("title", o.title)
                    put("domain", o.domain)
                    put("symbolicRepr", o.symbolicRepr ?: "")
                    put("bodyText", o.bodyText)
                }
            )
        }
        val outPath = SenviaPath.create(WorkspaceLocation.GROVE, "Exports/senvia_axioms_v1.json")
        writeGroveArtifactWithFallback(outPath, arr.toString(2) + "\n")
        return outPath
    }

    @Synchronized
    override fun importAxiomsJson(): Int {
        val inPath = SenviaPath.create(WorkspaceLocation.GROVE, "Exports/senvia_axioms_v1.json")
        val sharedFile = runCatching { paths.androidFile(inPath) }.getOrNull()
        val mirrorFile = File(dbEngine.privateGroveDir, "mirror/${inPath.relativePath}")
        val src = when {
            sharedFile != null && sharedFile.isFile -> sharedFile
            mirrorFile.isFile -> mirrorFile
            else -> return 0
        }
        val arr = JSONArray(src.readText(StandardCharsets.UTF_8))
        var imported = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tName = o.optString("type", "AXIOM")
            val gType = runCatching { GroveObjectType.valueOf(tName) }.getOrDefault(GroveObjectType.AXIOM)
            val title = o.optString("title", "").trim()
            val body = o.optString("bodyText", "").trim()
            if (title.isNotEmpty() && body.isNotEmpty()) {
                upsertAxiom(
                    idRaw = o.optString("id", "").takeIf { it.isNotBlank() },
                    type = gType,
                    title = title,
                    domain = o.optString("domain", "eng.general"),
                    symbolicRepr = o.optString("symbolicRepr", "").takeIf { it.isNotBlank() },
                    bodyText = body,
                )
                imported++
            }
        }
        return imported
    }

    @Synchronized
    override fun proposeGenerated(proposal: GeneratedProposal): GroveProposalId {
        require(proposal.proposedTitle.isNotBlank()) { "Proposal title must be non-empty" }
        require(proposal.bodyText.isNotBlank()) { "Proposal body must be non-empty" }

        val pdb = dbEngine.ensureProposalsStore()
        val now = System.currentTimeMillis()
        val propId = GroveProposalId("p-${now}-${(System.nanoTime() and 0xFFFF).toString(16)}")
        val artPath = SenviaPath.create(WorkspaceLocation.GROVE, "Archive/Proposals/${propId.value}.md")

        val mdContent = buildString {
            append("# Proposal: ").append(proposal.proposedTitle.trim()).append("\n\n")
            append("- **Proposal ID:** `").append(propId.value).append("`\n")
            append("- **Status:** `PROPOSED` (awaiting user/service acceptance)\n")
            append("- **Proposed Type:** `").append(proposal.proposedType.name).append("`\n")
            append("- **Domain:** `").append(proposal.domain).append("`\n")
            append("- **Generator:** `").append(proposal.engine).append("` / `").append(proposal.model).append("`\n")
            if (proposal.sourceRefs.isNotEmpty()) {
                append("- **Citations:** ").append(proposal.sourceRefs.joinToString(", ") { "`${it.value}`" }).append("\n")
            }
            append("\n---\n\n")
            append(proposal.bodyText).append("\n")
        }
        writeGroveArtifactWithFallback(artPath, mdContent)
        val artSha = GroveVendorManifest.sha256Text(mdContent)

        val cv = ContentValues().apply {
            put("id", propId.value)
            put("proposed_type", proposal.proposedType.name)
            put("proposed_title", proposal.proposedTitle.trim())
            put("domain", proposal.domain.trim())
            put("symbolic_repr", proposal.symbolicRepr)
            put("body_text", proposal.bodyText)
            put("artifact_rel_path", artPath.relativePath)
            put("artifact_sha256", artSha)
            put("target_artifact_rel_path", proposal.targetArtifactRelativePath)
            put("source_refs_json", JSONArray(proposal.sourceRefs.map { it.value }).toString())
            put("engine", proposal.engine)
            put("model", proposal.model)
            put("status", GroveProposalStatus.PROPOSED.name)
            put("created_at_ms", now)
        }
        pdb.insertOrThrow("GroveProposals", null, cv)
        return propId
    }

    override fun proposal(id: GroveProposalId): GroveProposal? {
        val pdb = dbEngine.ensureProposalsStore()
        return pdb.rawQuery(
            """
            SELECT id, proposed_type, proposed_title, domain, symbolic_repr, body_text,
                   artifact_rel_path, artifact_sha256, target_artifact_rel_path,
                   source_refs_json, engine, model, status, rejection_reason,
                   promoted_object_id, created_at_ms, decided_at_ms
            FROM GroveProposals WHERE id = ?
            """.trimIndent(),
            arrayOf(id.value),
        ).use { c -> if (c.moveToFirst()) mapProposal(c) else null }
    }

    override fun listPendingProposals(): List<GroveProposal> = runCatching {
        val pdb = dbEngine.ensureProposalsStore()
        val out = ArrayList<GroveProposal>()
        pdb.rawQuery(
            """
            SELECT id, proposed_type, proposed_title, domain, symbolic_repr, body_text,
                   artifact_rel_path, artifact_sha256, target_artifact_rel_path,
                   source_refs_json, engine, model, status, rejection_reason,
                   promoted_object_id, created_at_ms, decided_at_ms
            FROM GroveProposals WHERE status = 'PROPOSED' ORDER BY created_at_ms DESC
            """.trimIndent(),
            null,
        ).use { c -> while (c.moveToNext()) out.add(mapProposal(c)) }
        out
    }.getOrElse { emptyList() }

    @Synchronized
    override fun acceptProposal(id: GroveProposalId): GroveId {
        if (currentState == GroveState.QUARANTINED) {
            repairOrReseed()
        }
        val db = requireNotNull(ensureReadyAuthoritativeDb()) {
            "Grove is in $currentState (${diagnosticMessage ?: "tap Repair"})"
        }
        val pdb = dbEngine.ensureProposalsStore()
        val prop = proposal(id) ?: throw NoSuchElementException("Unknown proposal: ${id.value}")
        require(prop.status == GroveProposalStatus.PROPOSED) { "Expected PROPOSED, got ${prop.status}" }

        var hashOk = true
        prop.artifact?.let { sPath ->
            val sharedFile = runCatching { paths.androidFile(sPath) }.getOrNull()
            val mirrorFile = File(dbEngine.privateGroveDir, "mirror/${sPath.relativePath}")
            val activeFile = when {
                sharedFile != null && sharedFile.isFile -> sharedFile
                mirrorFile.isFile -> mirrorFile
                else -> null
            }
            if (activeFile != null) {
                val actualHash = GroveVendorManifest.sha256Hex(activeFile)
                hashOk = actualHash.equals(prop.artifactSha256, ignoreCase = true)
            }
        }

        // Constitutional CAB-01 & 7-D SI Base Vector Verification Gate (B: (N, C, E) -> (K, R, U))
        val verdict = GroveCab01Gate.evaluateProposal(prop, db, hashOk)
        if (verdict.outcome != GroveCab01Gate.EpistemicOutcome.PASS) {
            if (verdict.outcome == GroveCab01Gate.EpistemicOutcome.SCIENTIFIC_CONTRADICTION) {
                val rcv = ContentValues().apply {
                    put("status", GroveProposalStatus.REJECTED.name)
                    put("rejection_reason", verdict.failureWitness ?: "CAB-01 contradiction")
                    put("decided_at_ms", System.currentTimeMillis())
                }
                pdb.update("GroveProposals", rcv, "id = ? AND status = 'PROPOSED'", arrayOf(id.value))
            }
            throw IllegalArgumentException(verdict.failureWitness ?: "CAB-01 gate rejected claim (${verdict.outcome})")
        }

        val now = System.currentTimeMillis()
        val promotedId = GroveId("${prop.proposedType.name.lowercase()}:${prop.id.value}")
        val prov = GroveProvenance.Generated(prop.provenance.engine, prop.provenance.model, prop.createdAtMs, prop.id.value)
        val finalRel = prop.targetArtifactRelativePath ?: "Artifacts/${promotedId.value.replace(':', '_')}.md"
        val finalPath = SenviaPath.create(WorkspaceLocation.GROVE, finalRel)

        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("id", promotedId.value)
                put("object_type", prop.proposedType.name)
                put("title", prop.proposedTitle)
                put("domain", prop.domain)
                put("symbolic_repr", prop.symbolicRepr)
                put("body_text", prop.bodyText)
                put("artifact_rel_path", finalPath.relativePath)
                put("artifact_mime", "text/markdown")
                put("integrity_state", IntegrityState.ACCEPTED_K.name)
                put("provenance_kind", prov.kindWire)
                put("provenance_ref", prov.refWire)
                put("created_at_ms", prop.createdAtMs)
                put("updated_at_ms", now)
            }
            db.insertOrThrow("GroveObjects", null, cv)

            for (cited in prop.sourceRefs) {
                val rcv = ContentValues().apply {
                    put("src_id", promotedId.value); put("dst_id", cited.value); put("rel_type", "CITES"); put("weight", 1.0)
                }
                db.insertWithOnConflict("GroveRelations", null, rcv, SQLiteDatabase.CONFLICT_IGNORE)
            }

            val pcv = ContentValues().apply {
                put("status", GroveProposalStatus.ACCEPTED.name)
                put("promoted_object_id", promotedId.value)
                put("decided_at_ms", now)
            }
            check(pdb.update("GroveProposals", pcv, "id = ? AND status = 'PROPOSED'", arrayOf(id.value)) == 1)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        val canonicalMd = "# ${prop.proposedTitle}\n\n- **Grove ID:** `${promotedId.value}`\n- **Integrity:** `ACCEPTED_K`\n- **Provenance:** `GENERATED` (`${prov.refWire}`)\n\n${prop.bodyText}\n"
        writeGroveArtifactWithFallback(finalPath, canonicalMd)
        GroveLocusRepository.invalidateRamHotCache()
        return promotedId
    }

    @Synchronized
    override fun rejectProposal(id: GroveProposalId, reason: String?) {
        val pdb = dbEngine.ensureProposalsStore()
        val cv = ContentValues().apply {
            put("status", GroveProposalStatus.REJECTED.name)
            put("rejection_reason", reason ?: "Rejected by steward")
            put("decided_at_ms", System.currentTimeMillis())
        }
        pdb.update("GroveProposals", cv, "id = ? AND status = 'PROPOSED'", arrayOf(id.value))
    }

    override fun listContradictions(): List<GroveCab01Gate.ContradictionRecord> =
        GroveCab01Gate.listContradictions(ensureReadyAuthoritativeDb())

    override fun formatCab01Report(): String =
        GroveCab01Gate.formatCab01AuditReport(ensureReadyAuthoritativeDb())

    override fun export(id: GroveId, destination: SenviaPath) {
        val obj = get(id) ?: throw NoSuchElementException("Unknown GroveObject: ${id.value}")
        val payload = "# ${obj.title}\n\n- **Grove ID:** `${obj.id.value}`\n- **Integrity:** `${obj.integrity.name}`\n- **Provenance:** `${obj.provenance.kindWire}`\n\n${obj.bodyText}\n"
        writeGroveArtifactWithFallback(destination, payload)
    }

    private fun writeGroveArtifactWithFallback(sPath: SenviaPath, text: String) {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        runCatching {
            val mirror = File(dbEngine.privateGroveDir, "mirror/${sPath.relativePath}")
            mirror.parentFile?.mkdirs()
            mirror.writeBytes(bytes)
        }
        runCatching { index.writeAtomic(sPath, bytes) }
    }

    private fun ensureReadyAuthoritativeDb(): SQLiteDatabase? {
        if (currentState == GroveState.QUARANTINED) {
            repairOrReseed()
        }
        return if (currentState == GroveState.READY) dbEngine.openAuthoritative() else null
    }

    private fun materializeMissingVendorArtifacts(manifest: GroveVendorManifest) {
        for (art in manifest.artifacts) {
            val destPath = SenviaPath.create(WorkspaceLocation.GROVE, art.targetRelativePath)
            val destFile = paths.androidFile(destPath)
            if (!destFile.exists() || manifest.overwriteExistingUserArtifacts) {
                index.writeAtomic(destPath, art.sourceFile.readBytes())
            }
        }
    }

    private fun escapeSqlLike(raw: String): String =
        raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun cursorStr(c: android.database.Cursor, col: Int, fallback: String = ""): String =
        if (c.isNull(col)) fallback else (c.getString(col) ?: fallback)

    private fun mapGroveObject(c: android.database.Cursor): GroveObject {
        val id = GroveId(cursorStr(c, 0, "doc:unknown"))
        val created = if (c.isNull(12)) 0L else c.getLong(12)
        val derived = if (c.isNull(11)) null else c.getString(11)
        val artRel = if (c.isNull(6)) null else c.getString(6)
        val objType = runCatching { GroveObjectType.valueOf(cursorStr(c, 1, "DOCUMENT")) }.getOrDefault(GroveObjectType.DOCUMENT)
        val integrity = runCatching { IntegrityState.valueOf(cursorStr(c, 8, "ACCEPTED_K")) }.getOrDefault(IntegrityState.ACCEPTED_K)
        return GroveObject(
            id = id,
            type = objType,
            title = cursorStr(c, 2, id.value),
            domain = cursorStr(c, 3, "kb.general"),
            symbolicRepr = if (c.isNull(4)) null else c.getString(4),
            bodyText = cursorStr(c, 5, ""),
            artifact = artRel?.takeIf { it.isNotBlank() }?.let { SenviaPath.create(WorkspaceLocation.GROVE, it) },
            artifactMime = if (c.isNull(7)) null else c.getString(7),
            integrity = integrity,
            provenance = GroveProvenance.fromStorage(cursorStr(c, 9, "VENDOR_SEED"), cursorStr(c, 10, ""), created, derived),
            derivedFrom = derived?.takeIf { it.isNotBlank() }?.let { GroveId(it) },
            createdAtMs = created,
            updatedAtMs = if (c.isNull(13)) created else c.getLong(13),
        )
    }

    private fun mapProposal(c: android.database.Cursor): GroveProposal {
        val created = if (c.isNull(15)) 0L else c.getLong(15)
        val eng = cursorStr(c, 10, "sentia")
        val mdl = cursorStr(c, 11, "local-gguf")
        val propId = GroveProposalId(cursorStr(c, 0, "prop:unknown"))
        val artRel = if (c.isNull(6)) null else c.getString(6)
        val refsArr = runCatching { JSONArray(if (c.isNull(9)) "[]" else c.getString(9)) }.getOrElse { JSONArray() }
        val refs = (0 until refsArr.length()).mapNotNull { idx ->
            if (refsArr.isNull(idx)) null else refsArr.optString(idx, "").takeIf { it.isNotBlank() && !it.equals("null", true) }?.let { GroveId(it) }
        }
        val propType = runCatching { GroveObjectType.valueOf(cursorStr(c, 1, "AXIOM")) }.getOrDefault(GroveObjectType.AXIOM)
        val propStatus = runCatching { GroveProposalStatus.valueOf(cursorStr(c, 12, "PROPOSED")) }.getOrDefault(GroveProposalStatus.PROPOSED)
        return GroveProposal(
            id = propId,
            proposedType = propType,
            proposedTitle = cursorStr(c, 2, "Untitled Proposal"),
            domain = cursorStr(c, 3, "eng.sentia"),
            symbolicRepr = if (c.isNull(4)) null else c.getString(4),
            bodyText = cursorStr(c, 5, ""),
            artifact = artRel?.takeIf { it.isNotBlank() }?.let { SenviaPath.create(WorkspaceLocation.GROVE, it) },
            artifactSha256 = cursorStr(c, 7, ""),
            targetArtifactRelativePath = if (c.isNull(8)) null else c.getString(8),
            sourceRefs = refs,
            provenance = GroveProvenance.Generated(eng, mdl, created, propId.value),
            status = propStatus,
            rejectionReason = if (c.isNull(13)) null else c.getString(13),
            promotedObjectId = (if (c.isNull(14)) null else c.getString(14))?.takeIf { it.isNotBlank() }?.let { GroveId(it) },
            createdAtMs = created,
            decidedAtMs = if (c.isNull(16)) null else c.getLong(16),
        )
    }

    companion object {
        fun resolveCandidateSeedDirs(fallbackDir: File? = null): List<File> {
            val raw = buildList {
                if (fallbackDir != null) add(fallbackDir)
                add(File("/product/etc/senvia/grove"))
                add(File("/system/product/etc/senvia/grove"))
                add(File("/data/local/senvia/grove"))
            }
            return raw.filter { File(it, "manifest.json").isFile }
        }
    }
}
