package com.senvia.workspace.grove

import android.content.Context
import android.os.Environment
import com.senvia.workspace.core.SenviaWorkspaceRoot
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * POTOS Cultural Heritage Preservation Governance & Ethics Engine.
 *
 * Constitutional Principle: Preserve. Attribute. Ask. Return.
 *
 * Enforces preservation ethics BEFORE the corpus:
 *   1. Separated Epistemic Layers (`SOURCE`, `DERIVED`, `SENVIA_INTERPRETATION`, `COMPARATIVE_INTERPRETATION`)
 *      — AI/Senvia interpretation can NEVER overwrite or silently mutate a `SOURCE` witness.
 *   2. Consent Independent from Copyright — tracks both Legal Rights and Cultural Authority,
 *      aligned with CARE Principles (GIDA), UNESCO ICH FPIC safeguarding, and Local Contexts TK/BC Labels.
 *   3. Explicit 8-State Consent Vocabulary (`OPEN`, `PERMISSION_GRANTED`, `COMMUNITY_PROTOCOL`,
 *      `RESTRICTED`, `REFERENCE_ONLY`, `CONSULTATION_REQUIRED`, `UNKNOWN`, `WITHDRAWN`)
 *      — Constitutional rule: `UNKNOWN` must NEVER mean `OPEN`.
 *   4. Sacred != Public — preserves existence, community, custodian, and permitted public description
 *      with `content = NOT STORED` whenever community consent or sacred protocol forbids mirroring.
 *   5. Right of Correction — living community corrections override colonial/museum mislabeling while
 *      retaining audit history (`historicalCatalogLabel` -> `preferredCommunityName` + `correctionHistory`).
 *   6. Right of Withdrawal (`VISIBLE -> RESTRICTED -> REFERENCE_ONLY` / `WITHDRAWN`) without deleting provenance.
 *   7. Non-Overwriting Immutable Witness Lineage (`witness_v1` -> `witness_v2` linked via SHA-256).
 */
object PotosHeritageGovernance {

    const val HERITAGE_REGISTRY_SCHEMA_VERSION = 1
    const val CONSTITUTIONAL_MOTTO = "Preserve. Attribute. Ask. Return."
    const val CONTENT_NOT_STORED_SENTINEL = "NOT STORED"

    const val URL_CARE_PRINCIPLES = "https://www.gida-global.org/careprinciples"
    const val URL_CARE_RDA_PDF = "https://www.rd-alliance.org/wp-content/uploads/2024/03/CARE20Principles20for20Indigenous20Data20Governance_OnePagers_FINAL20Sept2006202019.pdf"
    const val URL_UNESCO_ETHICS = "https://ich.unesco.org/en/ethical-principles-00866"
    const val URL_UNESCO_BACKGROUND = "https://ich.unesco.org/en/background-of-the-ethical-principles-00867"
    const val URL_LOCAL_CONTEXTS = "https://localcontexts.org/"
    const val URL_LOCAL_CONTEXTS_TK = "https://localcontexts.org/labels/traditional-knowledge-labels/"

    enum class LineageTier(val label: String) {
        FOUNDATIONAL("Foundational / Recovered Lineage"),
        EXPANDED("Additional Heritage Lineage"),
        NAVIGATION_UMBRELLA("Navigation Umbrella Only (Non-Monolithic)"),
        COMPARATIVE_STUDY("Comparative Epistemic Study (Non-Source)"),
    }

    enum class EpistemicLayer(val label: String) {
        SOURCE("SOURCE (Original Witness & Provenance)"),
        DERIVED("DERIVED (Translation / Transliteration / Scholarly Annotation)"),
        SENVIA_INTERPRETATION("SENVIA INTERPRETATION (Teaching Aid / Semantic Index)"),
        COMPARATIVE_INTERPRETATION("COMPARATIVE INTERPRETATION (AI Humility Protocol)"),
    }

    enum class ConsentState(val summary: String) {
        OPEN("Authorized for the specified public use"),
        PERMISSION_GRANTED("Specific cultural authority has granted the recorded use"),
        COMMUNITY_PROTOCOL("Use is governed by identified community rules"),
        RESTRICTED("Preservation permitted; specific forms of access or reuse are restricted"),
        REFERENCE_ONLY("Metadata and source location preserved; content is NOT mirrored"),
        CONSULTATION_REQUIRED("Do not redistribute or derive until proper cultural authority is consulted"),
        UNKNOWN("Rights or cultural authority not yet established (NEVER treated as OPEN)"),
        WITHDRAWN("Content access withdrawn at request of cultural authority; provenance retained"),
    }

    enum class VisibilityState {
        VISIBLE,
        RESTRICTED,
        REFERENCE_ONLY,
    }

    data class CommunityCorrectionEntry(
        val timestampIso: String,
        val communityOrReviewer: String,
        val challengeType: String,
        val priorValue: String,
        val correctedValue: String,
        val note: String,
    )

    data class HeritageContextAnswers(
        val whatIsThis: String,
        val whoCreatedOrTransmitted: String,
        val communityOrTradition: String,
        val languageAndScript: String,
        val whenAndWhereOrigin: String,
        val currentWitnessHolder: String,
        val editionOrTranscription: String,
        val translatorAttribution: String,
        val translatorChangesNote: String,
        val legalUsageRights: String,
        val culturalProtocols: String,
        val protocolClarificationAuthority: String,
        val communityReviewStatus: String,
        val senviaAdditions: String,
        val remainingUncertainties: String,
    )

    data class HeritageArtifactRecord(
        val artifactId: String,
        val witnessVersion: String,
        val previousWitnessId: String?,
        val previousWitnessSha256: String?,
        val lineageTier: LineageTier,
        val umbrellaCategory: String,
        val isNavigationUmbrellaOnly: Boolean,
        val traditionOrPeople: String,
        val title: String,
        val historicalCatalogLabel: String,
        val preferredCommunityName: String,
        val epistemicLayer: EpistemicLayer,
        // Original-language priority fields (Article VIII)
        val originalLanguage: String,
        val originalScript: String,
        val isRtlScript: Boolean,
        val originalWitnessText: String,
        val transliterationOrOrthography: String,
        val translationWitnessText: String,
        // Legal Rights vs. Cultural Authority (Articles III, IV, V)
        val legalStatus: String,
        val license: String,
        val culturalAuthority: String,
        val community: String,
        val consentStatus: ConsentState,
        val visibilityState: VisibilityState,
        val accessProtocol: String,
        val redistributionPolicy: String,
        val commercialUsePolicy: String,
        val aiTrainingPolicy: String,
        val aiTranslationPolicy: String,
        val aiDerivationPolicy: String,
        val sacredRestriction: String,
        val seasonalRestriction: String,
        val communityContact: String,
        val provenanceVerified: Boolean,
        val notStoredReason: String,
        // Right of Correction & Withdrawal (Articles VI, VII)
        val communityCorrectionStatus: String,
        val correctionHistory: List<CommunityCorrectionEntry>,
        val withdrawalNote: String,
        // Context, Technical Integrity & Reciprocal Benefit (Articles XII, XIII, XIV)
        val contextAnswers: HeritageContextAnswers,
        val sourceUri: String,
        val acquisitionDate: String,
        val editionIdentifier: String,
        val mimeType: String,
        val sha256: String,
        val byteLength: Long,
        val reciprocalCommunityBenefits: List<String>,
        val bundledSourceAssetPath: String = "",
    )

    data class GovernanceMutationResult(
        val ok: Boolean,
        val message: String,
        val updatedRecord: HeritageArtifactRecord? = null,
    )

    /**
     * Constitutional Gate (Articles IV & V):
     * - `UNKNOWN` NEVER means `OPEN`.
     * - `REFERENCE_ONLY`, `CONSULTATION_REQUIRED`, and `WITHDRAWN` NEVER expose mirrored content.
     * - Unconsented sacred restrictions (`sacredRestriction` != "none") NEVER expose mirrored content.
     */
    fun canExposeContent(record: HeritageArtifactRecord): Boolean {
        if (record.isNavigationUmbrellaOnly) return false
        if (record.visibilityState == VisibilityState.REFERENCE_ONLY) return false
        return when (record.consentStatus) {
            ConsentState.UNKNOWN,
            ConsentState.REFERENCE_ONLY,
            ConsentState.CONSULTATION_REQUIRED,
            ConsentState.WITHDRAWN,
            -> false
            ConsentState.OPEN,
            ConsentState.PERMISSION_GRANTED,
            ConsentState.COMMUNITY_PROTOCOL,
            ConsentState.RESTRICTED,
            -> {
                val sacredLow = record.sacredRestriction.trim().lowercase(Locale.US)
                val blocksPublicStorage = "secret" in sacredLow || "not stored" in sacredLow || "ceremonial_restricted" in sacredLow
                !blocksPublicStorage || record.consentStatus == ConsentState.PERMISSION_GRANTED
            }
        }
    }

    fun allowsAiTraining(record: HeritageArtifactRecord): Boolean {
        if (!canExposeContent(record)) return false
        if (record.consentStatus == ConsentState.UNKNOWN || record.consentStatus == ConsentState.RESTRICTED) return false
        return record.aiTrainingPolicy.equals("permitted", ignoreCase = true)
    }

    fun allowsRedistribution(record: HeritageArtifactRecord): Boolean {
        if (!canExposeContent(record)) return false
        return (record.consentStatus == ConsentState.OPEN || record.consentStatus == ConsentState.PERMISSION_GRANTED) &&
            !record.redistributionPolicy.startsWith("prohibited", ignoreCase = true)
    }

    fun computeWitnessSha256(originalText: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = originalText.toByteArray(StandardCharsets.UTF_8)
        return md.digest(bytes).joinToString("") { "%02x".format(Locale.US, it) }
    }

    private fun registryInternalFile(context: Context): File =
        File(context.applicationContext.filesDir, "potos_heritage_registry.json")

    fun userHeritageExportDir(): File =
        File(Environment.getExternalStorageDirectory(), "Senvia/Grove/Heritage")

    fun userHeritageSourcesDir(): File =
        File(userHeritageExportDir(), "Sources")

    fun internalHeritageSourcesDir(context: Context): File =
        File(File(context.applicationContext.filesDir, "heritage"), "sources")

    fun hasBundledSourceDossier(record: HeritageArtifactRecord): Boolean =
        record.bundledSourceAssetPath.isNotBlank() && canExposeContent(record)

    fun readBundledSourceText(context: Context, record: HeritageArtifactRecord): String? {
        if (!canExposeContent(record)) return null
        val assetRel = record.bundledSourceAssetPath.trim()
        if (assetRel.isEmpty()) return null
        return runCatching {
            context.applicationContext.assets.open(assetRel)
                .bufferedReader(StandardCharsets.UTF_8)
                .use { it.readText() }
        }.getOrNull()
    }

    fun stageSingleSourceToFile(context: Context, record: HeritageArtifactRecord): File? {
        val body = readBundledSourceText(context, record) ?: return null
        val leaf = record.bundledSourceAssetPath.substringAfterLast('/').trim()
        if (leaf.isEmpty()) return null
        val intDir = internalHeritageSourcesDir(context).apply { mkdirs() }
        val intFile = File(intDir, leaf)
        runCatching { intFile.writeText(body, StandardCharsets.UTF_8) }
        val extFile = runCatching {
            val extDir = userHeritageSourcesDir()
            if (extDir.isDirectory || extDir.mkdirs()) {
                if (extDir.canWrite()) {
                    val f = File(extDir, leaf)
                    f.writeText(body, StandardCharsets.UTF_8)
                    f
                } else null
            } else null
        }.getOrNull()
        return extFile ?: intFile.takeIf { it.isFile }
    }

    fun stagePermittedSourcesToWorkspace(context: Context): Int {
        val records = loadRegistry(context)
        val intDir = internalHeritageSourcesDir(context).apply { mkdirs() }
        val extDir = userHeritageSourcesDir()
        val extWritable = runCatching { (extDir.isDirectory || extDir.mkdirs()) && extDir.canWrite() }.getOrDefault(false)
        var stagedCount = 0
        for (r in records) {
            val leaf = r.bundledSourceAssetPath.substringAfterLast('/').trim()
            if (leaf.isEmpty()) continue
            if (hasBundledSourceDossier(r)) {
                val body = readBundledSourceText(context, r) ?: continue
                val okInt = runCatching { File(intDir, leaf).writeText(body, StandardCharsets.UTF_8); true }.getOrDefault(false)
                if (extWritable) {
                    runCatching { File(extDir, leaf).writeText(body, StandardCharsets.UTF_8) }
                }
                if (okInt) stagedCount++
            } else {
                runCatching { File(intDir, leaf).delete() }
                if (extWritable) runCatching { File(extDir, leaf).delete() }
            }
        }
        return stagedCount
    }

    @Synchronized
    fun loadRegistry(context: Context): List<HeritageArtifactRecord> {
        val file = registryInternalFile(context)
        if (!file.isFile || file.length() < 16L) {
            val seeded = PotosHeritageCatalog.buildDefaultRecords()
            persistRegistryLocked(context, seeded)
            return seeded
        }
        val parsed = runCatching {
            val root = JSONObject(file.readText(StandardCharsets.UTF_8))
            val arr = root.optJSONArray("records") ?: JSONArray()
            val list = ArrayList<HeritageArtifactRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(deserializeRecord(obj))
            }
            list
        }.getOrNull()

        if (parsed.isNullOrEmpty()) {
            val fallback = PotosHeritageCatalog.buildDefaultRecords()
            return fallback
        }
        // Merge any newly added catalog records without overwriting existing community corrections or withdrawals!
        val byId = LinkedHashMap<String, HeritageArtifactRecord>()
        for (r in parsed) byId[r.artifactId] = r
        var addedNew = false
        for (def in PotosHeritageCatalog.buildDefaultRecords()) {
            val prev = byId[def.artifactId]
            if (prev == null) {
                byId[def.artifactId] = def
                addedNew = true
            } else if (prev.bundledSourceAssetPath.isBlank() && def.bundledSourceAssetPath.isNotBlank() && canExposeContent(prev)) {
                byId[def.artifactId] = prev.copy(bundledSourceAssetPath = def.bundledSourceAssetPath)
                addedNew = true
            }
        }
        val merged = byId.values.toList()
        if (addedNew) {
            persistRegistryLocked(context, merged)
        }
        return merged
    }

    @Synchronized
    private fun persistRegistryLocked(context: Context, records: List<HeritageArtifactRecord>): Boolean {
        return runCatching {
            val file = registryInternalFile(context)
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, ".potos_heritage_registry.json.tmp")
            val arr = JSONArray()
            for (r in records) arr.put(serializeRecord(r))
            val root = JSONObject()
                .put("schema_version", HERITAGE_REGISTRY_SCHEMA_VERSION)
                .put("constitutional_principle", CONSTITUTIONAL_MOTTO)
                .put("updated_at_iso", nowIso())
                .put("records", arr)
            tmp.writeText(root.toString(2), StandardCharsets.UTF_8)
            check(tmp.length() > 16L) { "Empty heritage registry temp write" }
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(2), StandardCharsets.UTF_8)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Article II Gate: Senvia/AI interpretation or derived annotation may NEVER overwrite a `SOURCE` witness.
     * Instead, upstream witness revisions must use `appendNewWitnessVersion` (`witness_v1` -> `witness_v2`),
     * and comparative hypotheses must live in separate `COMPARATIVE_INTERPRETATION` records.
     */
    @Synchronized
    fun appendNewWitnessVersion(
        context: Context,
        sourceArtifactId: String,
        proposedLayer: EpistemicLayer,
        newOriginalWitnessText: String,
        newEditionIdentifier: String,
        provenanceNote: String,
    ): GovernanceMutationResult {
        val current = loadRegistry(context).toMutableList()
        val base = current.firstOrNull { it.artifactId == sourceArtifactId }
            ?: return GovernanceMutationResult(false, "Unknown heritage record: $sourceArtifactId")

        if (base.epistemicLayer == EpistemicLayer.SOURCE && proposedLayer != EpistemicLayer.SOURCE) {
            return GovernanceMutationResult(
                ok = false,
                message = "Constitutional violation blocked (Article II): ${proposedLayer.name} cannot overwrite or version a SOURCE witness (${base.artifactId}). Create a separate DERIVED or COMPARATIVE_INTERPRETATION record instead.",
            )
        }
        if (!canExposeContent(base)) {
            return GovernanceMutationResult(
                ok = false,
                message = "Consent gate blocked witness storage (${base.consentStatus.name}): establish community permission first.",
            )
        }

        val cleanBody = newOriginalWitnessText.trim()
        if (cleanBody.isEmpty()) {
            return GovernanceMutationResult(false, "New witness text cannot be empty.")
        }

        val stem = base.artifactId.substringBefore("#witness_v")
        val existingVersions = current.count { it.artifactId == stem || it.artifactId.startsWith("$stem#witness_v") }
        val nextVerNum = existingVersions + 1
        val nextVerTag = "witness_v$nextVerNum"
        val nextId = "$stem#$nextVerTag"
        val nextBytes = cleanBody.toByteArray(StandardCharsets.UTF_8)
        val nextSha = computeWitnessSha256(cleanBody)

        val appended = base.copy(
            artifactId = nextId,
            witnessVersion = nextVerTag,
            previousWitnessId = base.artifactId,
            previousWitnessSha256 = base.sha256,
            originalWitnessText = cleanBody,
            editionIdentifier = newEditionIdentifier.ifBlank { "${base.editionIdentifier} ($nextVerTag)" },
            acquisitionDate = nowIso().substringBefore('T'),
            sha256 = nextSha,
            byteLength = nextBytes.size.toLong(),
            contextAnswers = base.contextAnswers.copy(
                editionOrTranscription = "${newEditionIdentifier.ifBlank { nextVerTag }} — $provenanceNote",
            ),
        )
        current.add(appended)
        if (!persistRegistryLocked(context, current)) {
            return GovernanceMutationResult(false, "Failed writing heritage registry atomically.")
        }
        return GovernanceMutationResult(
            ok = true,
            message = "Appended immutable $nextVerTag ($nextId) linked to ${base.witnessVersion} [${base.sha256.take(12)}...] without overwriting prior witness.",
            updatedRecord = appended,
        )
    }

    /**
     * Article VI: Right of Correction — living community or custodian challenge updates preferred
     * community attribution while retaining the audit trail of what was corrected.
     */
    @Synchronized
    fun recordCommunityCorrection(
        context: Context,
        artifactId: String,
        communityOrReviewer: String,
        challengeType: String,
        newPreferredCommunityName: String,
        note: String,
    ): GovernanceMutationResult {
        val current = loadRegistry(context).toMutableList()
        val idx = current.indexOfFirst { it.artifactId == artifactId }
        if (idx < 0) return GovernanceMutationResult(false, "Unknown heritage record: $artifactId")
        val orig = current[idx]
        val reviewer = communityOrReviewer.trim().ifBlank { orig.community }
        val updatedPrefName = newPreferredCommunityName.trim().ifBlank { orig.preferredCommunityName }
        val entry = CommunityCorrectionEntry(
            timestampIso = nowIso(),
            communityOrReviewer = reviewer,
            challengeType = challengeType.trim().ifBlank { "attribution_or_naming" },
            priorValue = orig.preferredCommunityName,
            correctedValue = updatedPrefName,
            note = note.trim(),
        )
        val updated = orig.copy(
            preferredCommunityName = updatedPrefName,
            communityCorrectionStatus = "community_corrected",
            correctionHistory = orig.correctionHistory + entry,
            contextAnswers = orig.contextAnswers.copy(
                communityReviewStatus = "Corrected by $reviewer (${entry.timestampIso.substringBefore('T')}): ${entry.note}",
            ),
        )
        current[idx] = updated
        if (!persistRegistryLocked(context, current)) {
            return GovernanceMutationResult(false, "Failed persisting community correction.")
        }
        return GovernanceMutationResult(
            ok = true,
            message = "Recorded community correction on ${orig.artifactId} -> '$updatedPrefName' (historical catalog label retained in audit log).",
            updatedRecord = updated,
        )
    }

    /**
     * Article VII: Right of Withdrawal & Changing Protocols (`VISIBLE -> RESTRICTED -> REFERENCE_ONLY` / `WITHDRAWN`).
     * Scrubs mirrored content when transitioning to `REFERENCE_ONLY` or `WITHDRAWN` without deleting provenance!
     */
    @Synchronized
    fun transitionProtocolOrWithdraw(
        context: Context,
        artifactId: String,
        newConsent: ConsentState,
        newVisibility: VisibilityState,
        authorityName: String,
        reason: String,
    ): GovernanceMutationResult {
        val current = loadRegistry(context).toMutableList()
        val idx = current.indexOfFirst { it.artifactId == artifactId }
        if (idx < 0) return GovernanceMutationResult(false, "Unknown heritage record: $artifactId")
        val orig = current[idx]
        val authClean = authorityName.trim().ifBlank { orig.culturalAuthority }
        val reasonClean = reason.trim().ifBlank { "Protocol updated by cultural authority" }
        val stamp = nowIso()

        val withdrawContent = newVisibility == VisibilityState.REFERENCE_ONLY ||
            newConsent == ConsentState.WITHDRAWN ||
            newConsent == ConsentState.REFERENCE_ONLY ||
            newConsent == ConsentState.CONSULTATION_REQUIRED ||
            newConsent == ConsentState.UNKNOWN

        val updated = orig.copy(
            consentStatus = newConsent,
            visibilityState = if (withdrawContent) VisibilityState.REFERENCE_ONLY else newVisibility,
            originalWitnessText = if (withdrawContent) CONTENT_NOT_STORED_SENTINEL else orig.originalWitnessText,
            transliterationOrOrthography = if (withdrawContent) CONTENT_NOT_STORED_SENTINEL else orig.transliterationOrOrthography,
            translationWitnessText = if (withdrawContent) CONTENT_NOT_STORED_SENTINEL else orig.translationWitnessText,
            notStoredReason = if (withdrawContent) "$reasonClean (requested by $authClean on $stamp)" else orig.notStoredReason,
            withdrawalNote = "Item retained in registry. Protocol=${newConsent.name}/${if (withdrawContent) "REFERENCE_ONLY" else newVisibility.name} by $authClean ($stamp): $reasonClean",
        )
        current[idx] = updated
        if (!persistRegistryLocked(context, current)) {
            return GovernanceMutationResult(false, "Failed persisting protocol/withdrawal update.")
        }
        // If mirrored on external workspace disk, replace with reference-only provenance stub immediately
        if (withdrawContent) {
            runCatching {
                val mirrorFile = File(userHeritageExportDir(), "${safeFileSlug(orig.artifactId)}.md")
                if (mirrorFile.isFile) {
                    mirrorFile.writeText(renderFormattedWitnessCard(updated), StandardCharsets.UTF_8)
                }
                val srcLeaf = orig.bundledSourceAssetPath.substringAfterLast('/').trim()
                if (srcLeaf.isNotEmpty()) {
                    File(userHeritageSourcesDir(), srcLeaf).delete()
                    File(internalHeritageSourcesDir(context), srcLeaf).delete()
                }
            }
        }
        return GovernanceMutationResult(
            ok = true,
            message = updated.withdrawalNote,
            updatedRecord = updated,
        )
    }

    /**
     * Formats an artifact for display or export strictly honoring:
     *   - Original-Language Priority (`original witness -> orthography/transliteration -> translation witness`)
     *   - Epistemic Layer labeling (`SOURCE`, `DERIVED`, `COMPARATIVE_INTERPRETATION`)
     *   - Consent & Sacred Non-Storage (`CONTENT = NOT STORED` when `canExposeContent == false`)
     *   - 15-Question Context & Technical Integrity
     */
    fun renderFormattedWitnessCard(record: HeritageArtifactRecord): String = buildString {
        appendLine("# ${record.preferredCommunityName.ifBlank { record.title }}")
        if (record.historicalCatalogLabel.isNotBlank() && record.historicalCatalogLabel != record.preferredCommunityName) {
            appendLine("Historical Catalog Label (retained for audit, superseded): ${record.historicalCatalogLabel}")
        }
        appendLine("Constitutional Covenant: $CONSTITUTIONAL_MOTTO")
        appendLine("Artifact ID: ${record.artifactId} (${record.witnessVersion})")
        if (!record.previousWitnessId.isNullOrBlank()) {
            appendLine("Previous Witness: ${record.previousWitnessId} [SHA-256: ${record.previousWitnessSha256.orEmpty().take(16)}...]")
        }
        appendLine("Lineage Tier: ${record.lineageTier.label} • Umbrella: ${record.umbrellaCategory}")
        if (record.isNavigationUmbrellaOnly) {
            appendLine("NAVIGATION UMBRELLA NOTICE: '${record.umbrellaCategory}' is a navigation umbrella ONLY, never a single religion or synthetic pan-tradition scripture. Browse individual peoples, languages, and community collections beneath it.")
        }
        appendLine("Tradition / People: ${record.traditionOrPeople}")
        appendLine("Epistemic Layer: ${record.epistemicLayer.label}")
        appendLine("Consent State: ${record.consentStatus.name} — ${record.consentStatus.summary}")
        appendLine("Visibility: ${record.visibilityState.name} • Legal: ${record.legalStatus} (${record.license})")
        appendLine("Cultural Authority: ${record.culturalAuthority} (${record.community})")
        appendLine("Sacred / Seasonal Protocol: ${record.sacredRestriction} | ${record.seasonalRestriction}")
        appendLine("Reuse Gates: Redistribute=${allowsRedistribution(record)} • AI-Train=${allowsAiTraining(record)} • AI-Translate=${record.aiTranslationPolicy} • AI-Derive=${record.aiDerivationPolicy}")
        if (record.withdrawalNote.isNotBlank()) {
            appendLine("Protocol / Withdrawal Log: ${record.withdrawalNote}")
        }
        appendLine()

        if (record.isNavigationUmbrellaOnly) {
            appendLine("## Navigation Umbrella Scope")
            appendLine(record.contextAnswers.whatIsThis)
            appendLine("Custodial Principle: Specific nations, peoples, languages, and communities beneath this umbrella retain independent provenance and consent authority.")
        } else if (canExposeContent(record)) {
            if (record.epistemicLayer == EpistemicLayer.COMPARATIVE_INTERPRETATION) {
                appendLine("## [COMPARATIVE INTERPRETATION — AI HUMILITY PROTOCOL]")
                appendLine("Notice: visual similarity != semantic identity | phonetic similarity != common origin | shared motif != historical contact | AI reconstruction != historical witness.")
                appendLine()
                appendLine(record.originalWitnessText)
            } else {
                appendLine("## 1. Original-Language Source Witness (${record.originalLanguage} • ${record.originalScript}${if (record.isRtlScript) " • RTL" else ""})")
                appendLine(record.originalWitnessText)
                appendLine()
                if (record.transliterationOrOrthography.isNotBlank() && record.transliterationOrOrthography != CONTENT_NOT_STORED_SENTINEL) {
                    appendLine("## 2. Transcription / Community-Approved Orthography [DERIVED]")
                    appendLine(record.transliterationOrOrthography)
                    appendLine()
                }
                if (record.translationWitnessText.isNotBlank() && record.translationWitnessText != CONTENT_NOT_STORED_SENTINEL) {
                    appendLine("## 3. Translation Witness [DERIVED — Interpretive Witness, Not Replacement for Original]")
                    appendLine(record.translationWitnessText)
                    appendLine("(Translator: ${record.contextAnswers.translatorAttribution})")
                    appendLine()
                }
            }
        } else {
            appendLine("## Content Status: NOT STORED (Ethical Reference-Only / Community-Protocol Preservation)")
            appendLine("content = NOT STORED")
            appendLine("reason = ${record.notStoredReason.ifBlank { record.consentStatus.summary }}")
            appendLine("Permitted Public Description: ${record.contextAnswers.whatIsThis}")
            appendLine()
        }

        appendLine("## Context & Provenance (15 Archival Questions)")
        val c = record.contextAnswers
        appendLine("- WHAT: ${c.whatIsThis}")
        appendLine("- WHO CREATED/TRANSMITTED: ${c.whoCreatedOrTransmitted}")
        appendLine("- COMMUNITY / TRADITION: ${c.communityOrTradition}")
        appendLine("- LANGUAGE & SCRIPT: ${c.languageAndScript}")
        appendLine("- ORIGIN (WHEN / WHERE): ${c.whenAndWhereOrigin}")
        appendLine("- CURRENT WITNESS HOLDER: ${c.currentWitnessHolder}")
        appendLine("- EDITION / TRANSCRIPTION: ${c.editionOrTranscription}")
        appendLine("- TRANSLATOR & CHANGES: ${c.translatorAttribution} (${c.translatorChangesNote})")
        appendLine("- LEGAL RIGHTS: ${c.legalUsageRights}")
        appendLine("- CULTURAL PROTOCOLS: ${c.culturalProtocols}")
        appendLine("- PROTOCOL AUTHORITY: ${c.protocolClarificationAuthority}")
        appendLine("- COMMUNITY REVIEW: ${c.communityReviewStatus}")
        appendLine("- SENVIA ADDITIONS: ${c.senviaAdditions}")
        appendLine("- UNCERTAINTIES: ${c.remainingUncertainties}")
        appendLine()
        appendLine("## Technical Integrity & Reciprocal Community Benefit")
        appendLine("- Edition ID: ${record.editionIdentifier} • MIME: ${record.mimeType}")
        appendLine("- Witness SHA-256: ${record.sha256} (${record.byteLength} UTF-8 bytes)")
        appendLine("- Source URI: ${record.sourceUri} • Acquired: ${record.acquisitionDate}")
        appendLine("- Bundled Source Dossier: " + if (hasBundledSourceDossier(record)) "assets/${record.bundledSourceAssetPath} (offline UTF-8 witness ready)" else "NONE (content = NOT STORED)")
        appendLine("- Reciprocal Return (CARE): ${record.reciprocalCommunityBenefits.joinToString("; ")}")
        if (record.correctionHistory.isNotEmpty()) {
            appendLine()
            appendLine("## Community Correction History")
            for (ch in record.correctionHistory) {
                appendLine("- [${ch.timestampIso}] ${ch.communityOrReviewer} (${ch.challengeType}): '${ch.priorValue}' -> '${ch.correctedValue}' — ${ch.note}")
            }
        }
    }.trim()

    /**
     * Syncs the POTOS Heritage Library into Grove `ACCEPTED_K` (`domain = "potos.heritage.*"`)
     * AND materializes permitted witness / reference cards in `Senvia/Grove/Heritage/` without
     * ever storing restricted/unconsented sacred text!
     */
    fun syncHeritageLibraryToGrove(context: Context): Int {
        val records = loadRegistry(context)
        val grove = SenviaWorkspaceRoot.get(context).grove
        val outDir = userHeritageExportDir()
        runCatching { outDir.mkdirs() }

        stagePermittedSourcesToWorkspace(context)
        var count = 0
        for (r in records) {
            val cardFormatted = renderFormattedWitnessCard(r)
            val fullSource = readBundledSourceText(context, r)
            val parsedDoc = if (!fullSource.isNullOrBlank()) {
                PotosHeritageDocumentReader.parseFullDocument(r.artifactId, fullSource)
            } else {
                null
            }
            val tocSummary = if (parsedDoc != null) {
                buildString {
                    appendLine()
                    appendLine("## Unabridged Bundled Full Document (${r.bundledSourceAssetPath})")
                    appendLine("Total Size: ${parsedDoc.totalBytes} UTF-8 bytes (${parsedDoc.totalLines} lines, ${parsedDoc.sections.size} sections)")
                    for (sec in parsedDoc.sections.take(40)) {
                        appendLine("- [${sec.index + 1}/${parsedDoc.sections.size}] ${sec.title}")
                    }
                    if (parsedDoc.sections.size > 40) {
                        appendLine("- ... (${parsedDoc.sections.size - 40} additional sections indexed in Grove ACCEPTED_K & Sources/${r.bundledSourceAssetPath.substringAfterLast('/')})")
                    }
                }
            } else {
                ""
            }
            val overviewBody = cardFormatted + tocSummary
            val objType = when {
                r.epistemicLayer == EpistemicLayer.COMPARATIVE_INTERPRETATION -> GroveObjectType.CONCEPT
                r.isNavigationUmbrellaOnly -> GroveObjectType.PROTOCOL
                else -> GroveObjectType.SCROLL
            }
            val domainSlug = r.umbrellaCategory.lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .ifBlank { "general" }
            val symbolicTag = "${r.epistemicLayer.name} | Consent=${r.consentStatus.name} | Lang=${r.originalLanguage}"
            val baseId = r.artifactId.replace('#', '_')
            val baseTitle = r.preferredCommunityName.ifBlank { r.title }
            runCatching {
                grove.upsertAxiom(
                    idRaw = baseId,
                    type = objType,
                    title = "$baseTitle [${r.consentStatus.name}]",
                    domain = "potos.heritage.$domainSlug",
                    symbolicRepr = symbolicTag,
                    bodyText = overviewBody,
                )
                count++
            }
            if (parsedDoc != null) {
                for (sec in parsedDoc.sections) {
                    val secId = "%s__ch_%03d".format(Locale.US, baseId, sec.index + 1)
                    val secText = if (sec.fullBody.length > 28_000) sec.fullBody.take(28_000) else sec.fullBody
                    runCatching {
                        grove.upsertAxiom(
                            idRaw = secId,
                            type = objType,
                            title = "$baseTitle — ${sec.title}",
                            domain = "potos.heritage.$domainSlug.chapters",
                            symbolicRepr = "$symbolicTag | Section=${sec.index + 1}/${parsedDoc.sections.size}",
                            bodyText = secText,
                        )
                    }
                }
            }
            runCatching {
                if (outDir.isDirectory && outDir.canWrite()) {
                    File(outDir, "${safeFileSlug(r.artifactId)}.md").writeText(overviewBody + "\n", StandardCharsets.UTF_8)
                }
            }
        }
        return count
    }

    fun constitutionalSentiaDirective(): String =
        "POTOS Cultural Heritage Covenant ($CONSTITUTIONAL_MOTTO): " +
            "Separate SOURCE witnesses from DERIVED translations and COMPARATIVE_INTERPRETATION. " +
            "AI Humility Protocol: visual similarity != semantic identity, phonetic similarity != common origin, " +
            "shared motif != historical contact, shared moral teaching != same theology, AI reconstruction != historical witness " +
            "(label Maya <-> Egyptian or other cross-cultural glyph hypotheses explicitly as COMPARATIVE INTERPRETATION). " +
            "Prioritize original language/orthography before translation, treat UNKNOWN consent as NOT OPEN, and never fabricate or expose restricted sacred content marked REFERENCE_ONLY or WITHDRAWN."

    private fun safeFileSlug(id: String): String =
        id.lowercase(Locale.US).replace(Regex("[^a-z0-9._-]+"), "_").trim('_')

    private fun nowIso(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date())

    private fun serializeRecord(r: HeritageArtifactRecord): JSONObject {
        val corrArr = JSONArray()
        for (c in r.correctionHistory) {
            corrArr.put(
                JSONObject()
                    .put("timestamp_iso", c.timestampIso)
                    .put("reviewer", c.communityOrReviewer)
                    .put("challenge_type", c.challengeType)
                    .put("prior_value", c.priorValue)
                    .put("corrected_value", c.correctedValue)
                    .put("note", c.note)
            )
        }
        val benArr = JSONArray()
        for (b in r.reciprocalCommunityBenefits) benArr.put(b)
        val ctx = r.contextAnswers
        val ctxObj = JSONObject()
            .put("what_is_this", ctx.whatIsThis)
            .put("who_created_or_transmitted", ctx.whoCreatedOrTransmitted)
            .put("community_or_tradition", ctx.communityOrTradition)
            .put("language_and_script", ctx.languageAndScript)
            .put("when_and_where_origin", ctx.whenAndWhereOrigin)
            .put("current_witness_holder", ctx.currentWitnessHolder)
            .put("edition_or_transcription", ctx.editionOrTranscription)
            .put("translator_attribution", ctx.translatorAttribution)
            .put("translator_changes_note", ctx.translatorChangesNote)
            .put("legal_usage_rights", ctx.legalUsageRights)
            .put("cultural_protocols", ctx.culturalProtocols)
            .put("protocol_clarification_authority", ctx.protocolClarificationAuthority)
            .put("community_review_status", ctx.communityReviewStatus)
            .put("senvia_additions", ctx.senviaAdditions)
            .put("remaining_uncertainties", ctx.remainingUncertainties)

        return JSONObject()
            .put("artifact_id", r.artifactId)
            .put("witness_version", r.witnessVersion)
            .put("previous_witness_id", r.previousWitnessId ?: "")
            .put("previous_witness_sha256", r.previousWitnessSha256 ?: "")
            .put("lineage_tier", r.lineageTier.name)
            .put("umbrella_category", r.umbrellaCategory)
            .put("is_navigation_umbrella_only", r.isNavigationUmbrellaOnly)
            .put("tradition_or_people", r.traditionOrPeople)
            .put("title", r.title)
            .put("historical_catalog_label", r.historicalCatalogLabel)
            .put("preferred_community_name", r.preferredCommunityName)
            .put("epistemic_layer", r.epistemicLayer.name)
            .put("original_language", r.originalLanguage)
            .put("original_script", r.originalScript)
            .put("is_rtl_script", r.isRtlScript)
            .put("original_witness_text", r.originalWitnessText)
            .put("transliteration_or_orthography", r.transliterationOrOrthography)
            .put("translation_witness_text", r.translationWitnessText)
            .put("legal_status", r.legalStatus)
            .put("license", r.license)
            .put("cultural_authority", r.culturalAuthority)
            .put("community", r.community)
            .put("consent_status", r.consentStatus.name)
            .put("visibility_state", r.visibilityState.name)
            .put("access_protocol", r.accessProtocol)
            .put("redistribution", r.redistributionPolicy)
            .put("commercial_use", r.commercialUsePolicy)
            .put("ai_training", r.aiTrainingPolicy)
            .put("ai_translation", r.aiTranslationPolicy)
            .put("ai_derivation", r.aiDerivationPolicy)
            .put("sacred_restriction", r.sacredRestriction)
            .put("seasonal_restriction", r.seasonalRestriction)
            .put("community_contact", r.communityContact)
            .put("provenance_verified", r.provenanceVerified)
            .put("not_stored_reason", r.notStoredReason)
            .put("community_correction_status", r.communityCorrectionStatus)
            .put("correction_history", corrArr)
            .put("withdrawal_note", r.withdrawalNote)
            .put("context_answers", ctxObj)
            .put("source_uri", r.sourceUri)
            .put("acquisition_date", r.acquisitionDate)
            .put("edition_identifier", r.editionIdentifier)
            .put("mime_type", r.mimeType)
            .put("sha256", r.sha256)
            .put("byte_length", r.byteLength)
            .put("reciprocal_community_benefits", benArr)
            .put("bundled_source_asset_path", r.bundledSourceAssetPath)
    }

    private fun deserializeRecord(o: JSONObject): HeritageArtifactRecord {
        val corrList = ArrayList<CommunityCorrectionEntry>()
        val corrArr = o.optJSONArray("correction_history")
        if (corrArr != null) {
            for (i in 0 until corrArr.length()) {
                val c = corrArr.optJSONObject(i) ?: continue
                corrList.add(
                    CommunityCorrectionEntry(
                        timestampIso = c.optString("timestamp_iso", ""),
                        communityOrReviewer = c.optString("reviewer", ""),
                        challengeType = c.optString("challenge_type", ""),
                        priorValue = c.optString("prior_value", ""),
                        correctedValue = c.optString("corrected_value", ""),
                        note = c.optString("note", ""),
                    )
                )
            }
        }
        val benList = ArrayList<String>()
        val benArr = o.optJSONArray("reciprocal_community_benefits")
        if (benArr != null) {
            for (i in 0 until benArr.length()) {
                val s = benArr.optString(i, "").trim()
                if (s.isNotEmpty()) benList.add(s)
            }
        }
        val ctx = o.optJSONObject("context_answers") ?: JSONObject()
        val tier = runCatching { LineageTier.valueOf(o.optString("lineage_tier", "EXPANDED")) }.getOrDefault(LineageTier.EXPANDED)
        val layer = runCatching { EpistemicLayer.valueOf(o.optString("epistemic_layer", "SOURCE")) }.getOrDefault(EpistemicLayer.SOURCE)
        val consent = runCatching { ConsentState.valueOf(o.optString("consent_status", "UNKNOWN")) }.getOrDefault(ConsentState.UNKNOWN)
        val vis = runCatching { VisibilityState.valueOf(o.optString("visibility_state", "REFERENCE_ONLY")) }.getOrDefault(VisibilityState.REFERENCE_ONLY)

        return HeritageArtifactRecord(
            artifactId = o.getString("artifact_id"),
            witnessVersion = o.optString("witness_version", "witness_v1"),
            previousWitnessId = o.optString("previous_witness_id", "").takeIf { it.isNotBlank() },
            previousWitnessSha256 = o.optString("previous_witness_sha256", "").takeIf { it.isNotBlank() },
            lineageTier = tier,
            umbrellaCategory = o.optString("umbrella_category", ""),
            isNavigationUmbrellaOnly = o.optBoolean("is_navigation_umbrella_only", false),
            traditionOrPeople = o.optString("tradition_or_people", ""),
            title = o.optString("title", ""),
            historicalCatalogLabel = o.optString("historical_catalog_label", ""),
            preferredCommunityName = o.optString("preferred_community_name", ""),
            epistemicLayer = layer,
            originalLanguage = o.optString("original_language", ""),
            originalScript = o.optString("original_script", ""),
            isRtlScript = o.optBoolean("is_rtl_script", false),
            originalWitnessText = o.optString("original_witness_text", CONTENT_NOT_STORED_SENTINEL),
            transliterationOrOrthography = o.optString("transliteration_or_orthography", ""),
            translationWitnessText = o.optString("translation_witness_text", ""),
            legalStatus = o.optString("legal_status", "unknown"),
            license = o.optString("license", "unknown"),
            culturalAuthority = o.optString("cultural_authority", ""),
            community = o.optString("community", ""),
            consentStatus = consent,
            visibilityState = vis,
            accessProtocol = o.optString("access_protocol", ""),
            redistributionPolicy = o.optString("redistribution", "restricted"),
            commercialUsePolicy = o.optString("commercial_use", "prohibited"),
            aiTrainingPolicy = o.optString("ai_training", "prohibited"),
            aiTranslationPolicy = o.optString("ai_translation", "labeled_derived_only"),
            aiDerivationPolicy = o.optString("ai_derivation", "restricted"),
            sacredRestriction = o.optString("sacred_restriction", "none"),
            seasonalRestriction = o.optString("seasonal_restriction", "none"),
            communityContact = o.optString("community_contact", ""),
            provenanceVerified = o.optBoolean("provenance_verified", false),
            notStoredReason = o.optString("not_stored_reason", ""),
            communityCorrectionStatus = o.optString("community_correction_status", "unreviewed"),
            correctionHistory = corrList,
            withdrawalNote = o.optString("withdrawal_note", ""),
            contextAnswers = HeritageContextAnswers(
                whatIsThis = ctx.optString("what_is_this", ""),
                whoCreatedOrTransmitted = ctx.optString("who_created_or_transmitted", ""),
                communityOrTradition = ctx.optString("community_or_tradition", ""),
                languageAndScript = ctx.optString("language_and_script", ""),
                whenAndWhereOrigin = ctx.optString("when_and_where_origin", ""),
                currentWitnessHolder = ctx.optString("current_witness_holder", ""),
                editionOrTranscription = ctx.optString("edition_or_transcription", ""),
                translatorAttribution = ctx.optString("translator_attribution", ""),
                translatorChangesNote = ctx.optString("translator_changes_note", ""),
                legalUsageRights = ctx.optString("legal_usage_rights", ""),
                culturalProtocols = ctx.optString("cultural_protocols", ""),
                protocolClarificationAuthority = ctx.optString("protocol_clarification_authority", ""),
                communityReviewStatus = ctx.optString("community_review_status", "unreviewed"),
                senviaAdditions = ctx.optString("senvia_additions", ""),
                remainingUncertainties = ctx.optString("remaining_uncertainties", ""),
            ),
            sourceUri = o.optString("source_uri", ""),
            acquisitionDate = o.optString("acquisition_date", "2026-12-07"),
            editionIdentifier = o.optString("edition_identifier", "witness_v1"),
            mimeType = o.optString("mime_type", "text/plain; charset=utf-8"),
            sha256 = o.optString("sha256", ""),
            byteLength = o.optLong("byte_length", 0L),
            reciprocalCommunityBenefits = benList,
            bundledSourceAssetPath = o.optString("bundled_source_asset_path", ""),
        )
    }
}
