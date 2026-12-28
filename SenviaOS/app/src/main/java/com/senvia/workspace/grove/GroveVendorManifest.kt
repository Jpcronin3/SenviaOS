package com.senvia.workspace.grove

import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

data class GroveVendorManifest(
    val rootDir: File,
    val contract: String,
    val databaseFamily: String,
    val groveVersion: String,
    val schemaRevision: Int,
    val minUpgradeableSchemaRevision: Int,
    val minWorkspaceReaderRevision: Int,
    val onNewerLiveDatabase: String,
    val foreignKeysRequired: Boolean,
    val strictTablesRequired: Boolean,
    val allowDestructiveMigration: Boolean,
    val backupPreviousRevision: Boolean,
    val maxRollbackSnapshots: Int,
    val copySeedArtifactsToUserGrove: Boolean,
    val overwriteExistingUserArtifacts: Boolean,
    val schemaFile: File,
    val schemaSha256: String,
    val seedFile: File,
    val seedSha256: String,
    val expectedAgents: Int,
    val expectedObjects: Int,
    val expectedRelations: Int,
    val artifacts: List<VendorArtifactSpec>,
    val migrations: List<VendorMigrationSpec>,
) {
    data class VendorArtifactSpec(
        val groveId: GroveId,
        val sourceFile: File,
        val targetRelativePath: String,
        val mimeType: String,
        val sha256: String,
    )

    data class VendorMigrationSpec(
        val fromRevision: Int,
        val toRevision: Int,
        val sqlFile: File,
        val sha256: String,
        val preservesUserProvenance: Boolean,
    )

    fun verifyAllDigests() {
        verifyFileSha256(schemaFile, schemaSha256, "schema")
        verifyFileSha256(seedFile, seedSha256, "seed")
        for (art in artifacts) verifyFileSha256(art.sourceFile, art.sha256, "artifact:${art.groveId.value}")
        for (mig in migrations) verifyFileSha256(mig.sqlFile, mig.sha256, "migration:${mig.fromRevision}->${mig.toRevision}")
    }

    fun resolveMigrationChain(fromRev: Int, toRev: Int): List<VendorMigrationSpec> {
        if (fromRev == toRev) return emptyList()
        require(fromRev in minUpgradeableSchemaRevision until toRev) {
            "Schema revision $fromRev outside upgradeable range $minUpgradeableSchemaRevision..${toRev - 1}"
        }
        val chain = ArrayList<VendorMigrationSpec>()
        var cursor = fromRev
        while (cursor < toRev) {
            val step = migrations.firstOrNull { it.fromRevision == cursor }
                ?: throw IllegalStateException("Missing migration step from revision $cursor")
            require(step.toRevision > cursor) { "Non-forward migration step from $cursor" }
            if (!allowDestructiveMigration) {
                val sqlUpper = step.sqlFile.readText(Charsets.UTF_8).uppercase()
                require("DROP TABLE" !in sqlUpper && "TRUNCATE" !in sqlUpper) {
                    "Migration ${step.fromRevision}->${step.toRevision} violates allowDestructiveMigration=false"
                }
            }
            chain.add(step)
            cursor = step.toRevision
        }
        require(cursor == toRev) { "Migration chain ended at $cursor instead of $toRev" }
        return chain
    }

    companion object {
        const val CONTRACT_ID = "senvia.grove.vendor/1"
        const val EXPECTED_DB_FAMILY = "senvia-cortex"

        fun loadFromDirectory(dir: File): GroveVendorManifest {
            val manifestFile = File(dir, "manifest.json")
            require(manifestFile.isFile) { "Missing vendor Grove manifest.json" }
            val root = JSONObject(manifestFile.readText(Charsets.UTF_8))
            val contract = root.getString("contract")
            require(contract == CONTRACT_ID) { "Unsupported vendor manifest contract: $contract" }
            val dbFamily = root.getString("databaseFamily")
            require(dbFamily == EXPECTED_DB_FAMILY) { "Incompatible databaseFamily: $dbFamily" }

            val compat = root.getJSONObject("compatibility")
            val sqlPol = root.getJSONObject("sqlPolicy")
            val upgPol = root.getJSONObject("upgradePolicy")
            val bootPol = root.getJSONObject("bootstrapPolicy")
            val schemaObj = root.getJSONObject("schema")
            val seedObj = root.getJSONObject("seed")
            val countsObj = seedObj.getJSONObject("expectedCounts")

            val artifacts = ArrayList<VendorArtifactSpec>()
            val artArr = root.optJSONArray("artifacts")
            if (artArr != null) {
                for (i in 0 until artArr.length()) {
                    val o = artArr.getJSONObject(i)
                    artifacts.add(
                        run {
                            val srcPath = o.getString("sourcePath")
                            val fallbackRel = "Scrolls/" + srcPath.substringAfterLast('/')
                            VendorArtifactSpec(
                                groveId = GroveId(o.getString("groveId")),
                                sourceFile = resolveContainedVendorFile(dir, srcPath),
                                targetRelativePath = o.optString("targetRelativePath", fallbackRel).ifBlank { fallbackRel },
                                mimeType = o.optString("mimeType", "text/markdown"),
                                sha256 = o.getString("sha256"),
                            )
                        }
                    )
                }
            }

            val migrations = ArrayList<VendorMigrationSpec>()
            val migArr = root.optJSONArray("migrations")
            if (migArr != null) {
                for (i in 0 until migArr.length()) {
                    val o = migArr.getJSONObject(i)
                    migrations.add(
                        VendorMigrationSpec(
                            fromRevision = o.getInt("fromRevision"),
                            toRevision = o.getInt("toRevision"),
                            sqlFile = resolveContainedVendorFile(dir, o.getString("path")),
                            sha256 = o.getString("sha256"),
                            preservesUserProvenance = o.optBoolean("preservesUserProvenance", true),
                        )
                    )
                }
            }

            return GroveVendorManifest(
                rootDir = dir,
                contract = contract,
                databaseFamily = dbFamily,
                groveVersion = root.getString("groveVersion"),
                schemaRevision = root.getInt("schemaRevision"),
                minUpgradeableSchemaRevision = compat.getInt("minUpgradeableSchemaRevision"),
                minWorkspaceReaderRevision = compat.getInt("minWorkspaceReaderRevision"),
                onNewerLiveDatabase = compat.optString("onNewerLiveDatabase", "READ_ONLY_SAFE_MODE"),
                foreignKeysRequired = sqlPol.optBoolean("foreignKeysRequired", true),
                strictTablesRequired = sqlPol.optBoolean("strictTablesRequired", true),
                allowDestructiveMigration = sqlPol.optBoolean("allowDestructiveMigration", false),
                backupPreviousRevision = upgPol.optBoolean("backupPreviousRevision", true),
                maxRollbackSnapshots = upgPol.optInt("maxRollbackSnapshots", 2),
                copySeedArtifactsToUserGrove = bootPol.optBoolean("copySeedArtifactsToUserGrove", true),
                overwriteExistingUserArtifacts = bootPol.optBoolean("overwriteExistingUserArtifacts", false),
                schemaFile = resolveContainedVendorFile(dir, schemaObj.getString("path")),
                schemaSha256 = schemaObj.getString("sha256"),
                seedFile = resolveContainedVendorFile(dir, seedObj.getString("path")),
                seedSha256 = seedObj.getString("sha256"),
                expectedAgents = countsObj.getInt("agents"),
                expectedObjects = countsObj.getInt("objects"),
                expectedRelations = countsObj.getInt("relations"),
                artifacts = artifacts,
                migrations = migrations,
            )
        }

        private fun resolveContainedVendorFile(baseDir: File, relPath: String): File {
            val canonBase = baseDir.canonicalFile
            val target = File(canonBase, relPath).canonicalFile
            require(target.path.startsWith(canonBase.path + File.separator) && target.isFile) {
                "Invalid vendor Grove asset path: $relPath"
            }
            return target
        }

        fun sha256Hex(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(16384)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun sha256Text(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        private fun verifyFileSha256(file: File, expected: String, label: String) {
            require(file.isFile) { "Missing vendor file for $label" }
            val actual = sha256Hex(file)
            require(actual.equals(expected, ignoreCase = true)) {
                "SHA-256 mismatch on vendor $label"
            }
        }
    }
}
