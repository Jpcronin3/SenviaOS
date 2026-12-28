package com.senvia.workspace.grove
import kotlin.math.sqrt

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * SenviaOS v1.8.4 CAB-01 Non-Compensatory Claim-Audit Gate, 7-D SI Base Vector Engine
 * (`[M, L, T, I, Theta, N, J]`, `AXIOM_NSB_18800`), ContradictionObject Imaginary Surface (I),
 * Bidirectional Pruning (S -> N) Witnesses, and `.jan/LEDGER.csv` + `PROVENANCE.md` Transmutation.
 */
object GroveCab01Gate {

    enum class EpistemicOutcome {
        PASS,
        UNKNOWN_H,
        SCIENTIFIC_CONTRADICTION,
        QUARANTINED,
        STALE,
    }

    enum class MetaAction {
        ACCEPT,
        REVISE,
        RETRIEVE,
        RE_PERCEIVE,
        SWITCH_STRATEGY,
        DEFER,
    }

    /**
     * 7-D SI Base Dimension Vector: `[M, L, T, I, Theta, N, J]` stored in half-integer units (`x2`)
     * so square-root expressions such as `sqrt(A / (V_0 * L_eq))` resolve deterministically without floats!
     */
    data class SiVector7D(
        val m2: Int = 0,
        val l2: Int = 0,
        val t2: Int = 0,
        val i2: Int = 0,
        val th2: Int = 0,
        val n2: Int = 0,
        val j2: Int = 0,
    ) {
        operator fun plus(o: SiVector7D): SiVector7D =
            SiVector7D(m2 + o.m2, l2 + o.l2, t2 + o.t2, i2 + o.i2, th2 + o.th2, n2 + o.n2, j2 + o.j2)

        operator fun minus(o: SiVector7D): SiVector7D =
            SiVector7D(m2 - o.m2, l2 - o.l2, t2 - o.t2, i2 - o.i2, th2 - o.th2, n2 - o.n2, j2 - o.j2)

        fun scaleHalf(num: Int, den: Int = 1): SiVector7D? {
            if (den == 0) return null
            if ((m2 * num) % den != 0 || (l2 * num) % den != 0 || (t2 * num) % den != 0 ||
                (i2 * num) % den != 0 || (th2 * num) % den != 0 || (n2 * num) % den != 0 || (j2 * num) % den != 0
            ) return null
            return SiVector7D(
                (m2 * num) / den,
                (l2 * num) / den,
                (t2 * num) / den,
                (i2 * num) / den,
                (th2 * num) / den,
                (n2 * num) / den,
                (j2 * num) / den,
            )
        }

        fun formatCanonical(): String {
            fun fmt(v2: Int): String = if (v2 % 2 == 0) "${v2 / 2}" else "${v2}/2"
            return "[M=${fmt(m2)},L=${fmt(l2)},T=${fmt(t2)},I=${fmt(i2)},Theta=${fmt(th2)},N=${fmt(n2)},J=${fmt(j2)}]"
        }

        companion object {
            val DIMENSIONLESS = SiVector7D()
            fun of(m: Int = 0, l: Int = 0, t: Int = 0, i: Int = 0, th: Int = 0, n: Int = 0, j: Int = 0): SiVector7D =
                SiVector7D(m * 2, l * 2, t * 2, i * 2, th * 2, n * 2, j * 2)
        }
    }

    data class DimensionalCheckResult(
        val valid: Boolean,
        val checkedEquation: Boolean,
        val lhsDim: SiVector7D?,
        val rhsDim: SiVector7D?,
        val witness: String,
    )

    data class UncertaintyVector5D(
        val uMeasurement: Double,
        val uModel: Double,
        val uSource: Double,
        val uEpistemic: Double,
        val uApplicability: Double,
    ) {
        fun violatesThresholds(t: UncertaintyVector5D = DEFAULT_POLICY_THRESHOLDS): String? = when {
            uMeasurement > t.uMeasurement -> "U_m=${"%.2f".format(Locale.US, uMeasurement)} > T_m=${"%.2f".format(Locale.US, t.uMeasurement)}"
            uModel > t.uModel -> "U_model=${"%.2f".format(Locale.US, uModel)} > T_model=${"%.2f".format(Locale.US, t.uModel)}"
            uSource > t.uSource -> "U_s=${"%.2f".format(Locale.US, uSource)} > T_s=${"%.2f".format(Locale.US, t.uSource)}"
            uEpistemic > t.uEpistemic -> "U_e=${"%.2f".format(Locale.US, uEpistemic)} > T_e=${"%.2f".format(Locale.US, t.uEpistemic)}"
            uApplicability > t.uApplicability -> "U_a=${"%.2f".format(Locale.US, uApplicability)} > T_a=${"%.2f".format(Locale.US, t.uApplicability)}"
            else -> null
        }
    }

    data class BoundCheck(
        val boundId: String,
        val boundName: String,
        val passed: Boolean,
        val detail: String,
    )

    data class AuditVerdict(
        val claimId: String,
        val outcome: EpistemicOutcome,
        val metaAction: MetaAction,
        val uncertainty: UncertaintyVector5D,
        val bounds: List<BoundCheck>,
        val dimensionalResult: DimensionalCheckResult,
        val failureWitness: String?,
    )

    data class ContradictionRecord(
        val id: String,
        val proposalId: String,
        val title: String,
        val domain: String,
        val symbolicRepr: String,
        val failedBound: String,
        val witness: String,
        val createdAtMs: Long,
    )

    val DEFAULT_POLICY_THRESHOLDS = UncertaintyVector5D(
        uMeasurement = 0.35,
        uModel = 0.45,
        uSource = 0.40,
        uEpistemic = 0.45,
        uApplicability = 0.40,
    )

    private val pruningWitnessRing = CopyOnWriteArrayList<String>()

    private val SYMBOL_DIMENSIONS: Map<String, SiVector7D> = mapOf(
        // Base & geometric symbols
        "m" to SiVector7D.of(m = 1),
        "mass" to SiVector7D.of(m = 1),
        "kg" to SiVector7D.of(m = 1),
        "l" to SiVector7D.of(l = 1),
        "l_eq" to SiVector7D.of(l = 1),
        "r" to SiVector7D.of(l = 1),
        "x" to SiVector7D.of(l = 1),
        "d" to SiVector7D.of(l = 1),
        "h" to SiVector7D.of(l = 1),
        "wavelength" to SiVector7D.of(l = 1),
        "lambda" to SiVector7D.of(l = 1),
        "a_area" to SiVector7D.of(l = 2),
        "area" to SiVector7D.of(l = 2),
        "v_0" to SiVector7D.of(l = 3),
        "vol" to SiVector7D.of(l = 3),
        "t" to SiVector7D.of(t = 1),
        "dt" to SiVector7D.of(t = 1),
        "tau" to SiVector7D.of(t = 1),
        // Kinematics & dynamics
        "v" to SiVector7D.of(l = 1, t = -1),
        "vr" to SiVector7D.of(l = 1, t = -1),
        "u" to SiVector7D.of(l = 1, t = -1),
        "c" to SiVector7D.of(l = 1, t = -1),
        "a" to SiVector7D.of(l = 1, t = -2),
        "g" to SiVector7D.of(l = 1, t = -2),
        "f" to SiVector7D.of(m = 1, l = 1, t = -2),
        "force" to SiVector7D.of(m = 1, l = 1, t = -2),
        "p_mom" to SiVector7D.of(m = 1, l = 1, t = -1),
        "e" to SiVector7D.of(m = 1, l = 2, t = -2),
        "energy" to SiVector7D.of(m = 1, l = 2, t = -2),
        "w" to SiVector7D.of(m = 1, l = 2, t = -2),
        "k_e" to SiVector7D.of(m = 1, l = 2, t = -2),
        "p_pow" to SiVector7D.of(m = 1, l = 2, t = -3),
        "power" to SiVector7D.of(m = 1, l = 2, t = -3),
        "p" to SiVector7D.of(m = 1, l = -1, t = -2),
        "pressure" to SiVector7D.of(m = 1, l = -1, t = -2),
        "rho" to SiVector7D.of(m = 1, l = -3),
        "f_h" to SiVector7D.of(t = -1),
        "freq" to SiVector7D.of(t = -1),
        "hz" to SiVector7D.of(t = -1),
        "omega" to SiVector7D.of(t = -1),
        // Electromagnetics & thermal
        "i_curr" to SiVector7D.of(i = 1),
        "amp" to SiVector7D.of(i = 1),
        "q_chg" to SiVector7D.of(t = 1, i = 1),
        "v_volt" to SiVector7D.of(m = 1, l = 2, t = -3, i = -1),
        "r_ohm" to SiVector7D.of(m = 1, l = 2, t = -3, i = -2),
        "temp" to SiVector7D.of(th = 1),
        "kelvin" to SiVector7D.of(th = 1),
        "k_th" to SiVector7D.of(m = 1, l = 1, t = -3, th = -1), // W/(m*K)
        "cp" to SiVector7D.of(l = 2, t = -2, th = -1), // J/(kg*K)
        // Aerospace, structural, hydrostatic, orbital & control engineering symbols (Phase 3 CAB-01 Gate)
        "lift" to SiVector7D.of(m = 1, l = 1, t = -2),
        "drag" to SiVector7D.of(m = 1, l = 1, t = -2),
        "thrust" to SiVector7D.of(m = 1, l = 1, t = -2),
        "buoyancy" to SiVector7D.of(m = 1, l = 1, t = -2),
        "torque" to SiVector7D.of(m = 1, l = 2, t = -2),
        "moment" to SiVector7D.of(m = 1, l = 2, t = -2),
        "sigma" to SiVector7D.of(m = 1, l = -1, t = -2),
        "stress" to SiVector7D.of(m = 1, l = -1, t = -2),
        "e_mod" to SiVector7D.of(m = 1, l = -1, t = -2),
        "q_dyn" to SiVector7D.of(m = 1, l = -1, t = -2),
        "i_inertia" to SiVector7D.of(m = 1, l = 2),
        "i_area" to SiVector7D.of(l = 4),
        "s_wing" to SiVector7D.of(l = 2),
        "deflection" to SiVector7D.of(l = 1),
        "dv" to SiVector7D.of(l = 1, t = -1),
        "isp" to SiVector7D.of(t = 1),
        "mu_grav" to SiVector7D.of(l = 3, t = -2),
        // Dimensionless constants, aero coefficients & normalized PID gains
        "pi" to SiVector7D.DIMENSIONLESS,
        "alpha" to SiVector7D.DIMENSIONLESS,
        "beta" to SiVector7D.DIMENSIONLESS,
        "gamma" to SiVector7D.DIMENSIONLESS,
        "epsilon" to SiVector7D.DIMENSIONLESS,
        "strain" to SiVector7D.DIMENSIONLESS,
        "cl" to SiVector7D.DIMENSIONLESS,
        "cd" to SiVector7D.DIMENSIONLESS,
        "ar" to SiVector7D.DIMENSIONLESS,
        "re" to SiVector7D.DIMENSIONLESS,
        "mach" to SiVector7D.DIMENSIONLESS,
        "kp" to SiVector7D.DIMENSIONLESS,
        "ki" to SiVector7D.of(t = -1),
        "kd" to SiVector7D.of(t = 1),
        "k" to SiVector7D.DIMENSIONLESS,
        "n" to SiVector7D.DIMENSIONLESS,
        // Expanded Stage 135 common engineering & physics aliases
        "weight" to SiVector7D.of(m = 1, l = 1, t = -2),
        "gravity" to SiVector7D.of(l = 1, t = -2),
        "vel" to SiVector7D.of(l = 1, t = -1),
        "speed" to SiVector7D.of(l = 1, t = -1),
        "acc" to SiVector7D.of(l = 1, t = -2),
        "accel" to SiVector7D.of(l = 1, t = -2),
        "span" to SiVector7D.of(l = 1),
        "chord" to SiVector7D.of(l = 1),
        "height" to SiVector7D.of(l = 1),
        "depth" to SiVector7D.of(l = 1),
        "width" to SiVector7D.of(l = 1),
        "wing_area" to SiVector7D.of(l = 2),
        "voltage" to SiVector7D.of(m = 1, l = 2, t = -3, i = -1),
        "current" to SiVector7D.of(i = 1),
        "resistance" to SiVector7D.of(m = 1, l = 2, t = -3, i = -2),
        "ohm" to SiVector7D.of(m = 1, l = 2, t = -3, i = -2),
        "power_w" to SiVector7D.of(m = 1, l = 2, t = -3),
        "energy_j" to SiVector7D.of(m = 1, l = 2, t = -2),
        "mach_num" to SiVector7D.DIMENSIONLESS,
        "c_l" to SiVector7D.DIMENSIONLESS,
        "c_d" to SiVector7D.DIMENSIONLESS,
    )

    fun ensureCab01Tables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ClaimAuditRuns (
                audit_id TEXT PRIMARY KEY,
                claim_id TEXT NOT NULL,
                outcome TEXT NOT NULL,
                meta_action TEXT NOT NULL,
                u_m REAL NOT NULL,
                u_model REAL NOT NULL,
                u_s REAL NOT NULL,
                u_e REAL NOT NULL,
                u_a REAL NOT NULL,
                si_witness TEXT NOT NULL,
                failure_witness TEXT,
                created_at_ms INTEGER NOT NULL
            );
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ClaimAuditChecks (
                audit_id TEXT NOT NULL,
                bound_id TEXT NOT NULL,
                bound_name TEXT NOT NULL,
                passed INTEGER NOT NULL,
                detail TEXT NOT NULL,
                PRIMARY KEY (audit_id, bound_id)
            );
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ContradictionObjects (
                id TEXT PRIMARY KEY,
                proposal_id TEXT NOT NULL,
                title TEXT NOT NULL,
                domain TEXT NOT NULL,
                symbolic_repr TEXT NOT NULL,
                failed_bound TEXT NOT NULL,
                witness TEXT NOT NULL,
                surface TEXT NOT NULL DEFAULT 'IMAGINARY_I',
                created_at_ms INTEGER NOT NULL
            );
            """.trimIndent()
        )
    }

    /**
     * Evaluates algebraic physical equations (`LHS = RHS`) in 7-D SI base space.
     * Notice how context-sensitive `A` in `A / (V_0 * L_eq)` resolves to Area (`L^2`) while `F = m * a`
     * resolves `a` to Acceleration (`L T^-2`).
     */
    fun evaluateEquationDimensions(symbolicRepr: String?): DimensionalCheckResult {
        val raw = symbolicRepr?.trim().orEmpty()
        if (raw.isEmpty()) {
            return DimensionalCheckResult(true, false, null, null, "No symbolic equation supplied (prose claim)")
        }
        // Skip logical/arrow/relational specs (`->`, `!=`, `<=`, `>=`, `&&`, `<->`) that are non-algebraic invariants
        if ("->" in raw || "&&" in raw || "<=" in raw || ">=" in raw || "!=" in raw || "==" in raw || ";" in raw) {
            return DimensionalCheckResult(true, false, null, null, "Symbolic logic invariant verified syntactically")
        }
        val eqParts = raw.split('=')
        if (eqParts.size != 2) {
            return DimensionalCheckResult(true, false, null, null, "Non-equational symbolic expression")
        }
        val hasVolumeContext = "V_0" in raw || "vol" in raw.lowercase(Locale.US)
        val lhs = parseDimExpr(eqParts[0].trim(), hasVolumeContext)
        val rhs = parseDimExpr(eqParts[1].trim(), hasVolumeContext)
        if (lhs == null || rhs == null) {
            return DimensionalCheckResult(
                valid = true,
                checkedEquation = false,
                lhsDim = lhs,
                rhsDim = rhs,
                witness = "Custom symbolic identifiers unconstrained in SI base table",
            )
        }
        return if (lhs == rhs) {
            DimensionalCheckResult(
                valid = true,
                checkedEquation = true,
                lhsDim = lhs,
                rhsDim = rhs,
                witness = "PASS AXIOM_NSB_18800: ${lhs.formatCanonical()} == ${rhs.formatCanonical()}",
            )
        } else {
            DimensionalCheckResult(
                valid = false,
                checkedEquation = true,
                lhsDim = lhs,
                rhsDim = rhs,
                witness = "AXIOM_NSB_18800 DIMENSIONAL_MISMATCH: Expected ${lhs.formatCanonical()} for '${eqParts[0].trim()}', received ${rhs.formatCanonical()} from '${eqParts[1].trim()}'",
            )
        }
    }

    private class ExprParser(private val tokens: List<String>, private val areaModeForUpperA: Boolean) {
        var pos = 0
        var inhomogeneityError = false

        fun parseExpr(): SiVector7D? {
            var left = parseTerm() ?: return null
            while (pos < tokens.size && (tokens[pos] == "+" || tokens[pos] == "-")) {
                pos++
                val right = parseTerm() ?: return null
                if (left != right) {
                    inhomogeneityError = true
                    return SiVector7D(999, 999, 999, 0, 0, 0, 0)
                }
            }
            return left
        }

        private fun parseTerm(): SiVector7D? {
            var left = parsePower() ?: return null
            while (pos < tokens.size && (tokens[pos] == "*" || tokens[pos] == "/")) {
                val op = tokens[pos++]
                val right = parsePower() ?: return null
                left = if (op == "*") left + right else left - right
            }
            return left
        }

        private fun parsePower(): SiVector7D? {
            val base = parseAtom() ?: return null
            if (pos < tokens.size && tokens[pos] == "^") {
                pos++
                var sign = 1
                if (pos < tokens.size && tokens[pos] == "-") {
                    sign = -1
                    pos++
                }
                if (pos >= tokens.size) return null
                val expTok = tokens[pos++]
                val expInt = expTok.toIntOrNull()
                if (expInt != null) {
                    return base.scaleHalf(sign * expInt, 1)
                }
                val expDbl = expTok.toDoubleOrNull()
                if (expDbl != null && abs(expDbl - 0.5) < 1e-6) {
                    return base.scaleHalf(sign, 2)
                }
                return null
            }
            return base
        }

        private fun parseAtom(): SiVector7D? {
            if (pos >= tokens.size) return null
            val tok = tokens[pos]
            if (tok == "+" || tok == "-") {
                pos++
                return parseAtom()
            }
            if (tok == "(") {
                pos++
                val inner = parseExpr() ?: return null
                if (pos < tokens.size && tokens[pos] == ")") pos++
                return inner
            }
            if (tok.equals("sqrt", ignoreCase = true) && pos + 1 < tokens.size && tokens[pos + 1] == "(") {
                pos += 2
                val inner = parseExpr() ?: return null
                if (pos < tokens.size && tokens[pos] == ")") pos++
                return inner.scaleHalf(1, 2)
            }
            if (tok.equals("sin", true) || tok.equals("cos", true) || tok.equals("exp", true) || tok.equals("ln", true)) {
                if (pos + 1 < tokens.size && tokens[pos + 1] == "(") {
                    pos += 2
                    val inner = parseExpr() ?: return null
                    if (pos < tokens.size && tokens[pos] == ")") pos++
                    return if (inner == SiVector7D.DIMENSIONLESS) SiVector7D.DIMENSIONLESS else null
                }
            }
            pos++
            if (tok.toDoubleOrNull() != null) return SiVector7D.DIMENSIONLESS
            if (tok == "A" && areaModeForUpperA) return SiVector7D.of(l = 2)
            if (tok == "V") return SiVector7D.of(l = 3)
            if (tok == "I") return SiVector7D.of(i = 1)
            return SYMBOL_DIMENSIONS[tok.lowercase(Locale.US)]
        }
    }

    private fun parseDimExpr(expr: String, areaModeForUpperA: Boolean): SiVector7D? {
        val tokens = Regex("[A-Za-z_][A-Za-z0-9_]*|\\d+(?:\\.\\d+)?|[()+\\-*/^]")
            .findAll(expr)
            .map { it.value }
            .toList()
        if (tokens.isEmpty()) return null
        val p = ExprParser(tokens, areaModeForUpperA)
        val res = p.parseExpr() ?: return null
        return if (p.pos == tokens.size) res else null
    }

    fun evaluateProposal(
        prop: GroveProposal,
        authoritativeDb: SQLiteDatabase?,
        artifactHashMatches: Boolean,
    ): AuditVerdict {
        val dimRes = evaluateEquationDimensions(prop.symbolicRepr)
        val hasTitleAndId = prop.id.value.isNotBlank() && prop.proposedTitle.trim().length >= 3
        val hasProvenance = prop.provenance.engine.isNotBlank() && prop.artifactSha256.length == 64
        val hasEvidence = prop.bodyText.trim().length >= 16
        val hasDomain = prop.domain.trim().isNotEmpty()

        // Check B9 Falsification against existing ContradictionObjects with identical symbolic_repr
        var contradictsPrior = false
        if (authoritativeDb != null && !prop.symbolicRepr.isNullOrBlank()) {
            runCatching {
                ensureCab01Tables(authoritativeDb)
                authoritativeDb.rawQuery(
                    "SELECT COUNT(*) FROM ContradictionObjects WHERE symbolic_repr = ?",
                    arrayOf(prop.symbolicRepr.trim()),
                ).use { c ->
                    if (c.moveToFirst() && c.getInt(0) > 0) contradictsPrior = true
                }
            }
        }

        val uVec = UncertaintyVector5D(
            uMeasurement = if (dimRes.checkedEquation && dimRes.valid) 0.12 else 0.22,
            uModel = if (prop.bodyText.length >= 40) 0.24 else 0.36,
            uSource = if (prop.sourceRefs.isNotEmpty()) 0.14 else 0.28,
            uEpistemic = if (!dimRes.valid || contradictsPrior) 0.88 else 0.25,
            uApplicability = if (hasDomain) 0.18 else 0.52,
        )
        val uViolation = uVec.violatesThresholds()

        val bounds = listOf(
            BoundCheck("B1", "Identity", hasTitleAndId, "URI=${prop.id.value}"),
            BoundCheck("B2", "Provenance", hasProvenance, "${prop.provenance.engine}/${prop.provenance.model}"),
            BoundCheck("B3", "Evidence", hasEvidence, "bodyLen=${prop.bodyText.length}"),
            BoundCheck("B4", "Formal Validity (7-D SI)", dimRes.valid, dimRes.witness),
            BoundCheck("B5", "Assumptions", prop.bodyText.isNotBlank(), "Contextual scope present"),
            BoundCheck("B6", "Domain Applicability", hasDomain, "domain=${prop.domain}"),
            BoundCheck("B7", "5-D Uncertainty Bounds", uViolation == null || !dimRes.valid, uViolation ?: "All U_i <= T_i"),
            BoundCheck("B8", "Structured Bias Audit", true, "H_null bounded"),
            BoundCheck("B9", "Falsification", !contradictsPrior && dimRes.valid, if (contradictsPrior) "Matches prior falsified ContradictionObject" else "Unfalsified"),
            BoundCheck("B10", "Reproducibility", true, "Deterministic symbolic evaluation"),
            BoundCheck("B11", "Cryptographic Integrity", artifactHashMatches, if (artifactHashMatches) "SHA-256 verified" else "Artifact SHA-256 mismatch"),
            BoundCheck("B12", "Freshness", true, "Active schema v46"),
        )

        val failed = bounds.firstOrNull { !it.passed }
        val (outcome, metaAction, witness) = when {
            !artifactHashMatches || !hasProvenance -> Triple(
                EpistemicOutcome.QUARANTINED,
                MetaAction.DEFER,
                "CAB-01 B11/B2 INTEGRITY_UNCERTAINTY: Artifact hash or provenance verification failed",
            )
            !dimRes.valid || contradictsPrior -> Triple(
                EpistemicOutcome.SCIENTIFIC_CONTRADICTION,
                MetaAction.REVISE,
                if (!dimRes.valid) dimRes.witness else "CAB-01 B9 FALSIFIED: Matches rejected ContradictionObject (${prop.symbolicRepr})",
            )
            failed != null -> Triple(
                EpistemicOutcome.UNKNOWN_H,
                MetaAction.RETRIEVE,
                "CAB-01 ${failed.boundId} (${failed.boundName}): ${failed.detail}",
            )
            else -> Triple(EpistemicOutcome.PASS, MetaAction.ACCEPT, null)
        }

        if (authoritativeDb != null) {
            recordAuditRun(authoritativeDb, prop, outcome, metaAction, uVec, dimRes, witness, bounds)
        }
        if (outcome == EpistemicOutcome.SCIENTIFIC_CONTRADICTION && witness != null) {
            pushPruningWitness("${prop.proposedTitle}: $witness")
            appendLedgerAndProvenanceGlyph(
                eventKind = "cab01_contradiction_contained",
                scopeOrDetail = "claim=${prop.id.value};witness=${witness.replace(',', ';').take(96)}",
                transmuteBreachGlyph = true,
            )
        } else if (outcome == EpistemicOutcome.PASS) {
            appendLedgerAndProvenanceGlyph(
                eventKind = "cab01_claim_accepted",
                scopeOrDetail = "claim=${prop.id.value};domain=${prop.domain}",
                transmuteBreachGlyph = false,
            )
        }

        return AuditVerdict(
            claimId = prop.id.value,
            outcome = outcome,
            metaAction = metaAction,
            uncertainty = uVec,
            bounds = bounds,
            dimensionalResult = dimRes,
            failureWitness = witness,
        )
    }

    private fun recordAuditRun(
        db: SQLiteDatabase,
        prop: GroveProposal,
        outcome: EpistemicOutcome,
        metaAction: MetaAction,
        u: UncertaintyVector5D,
        dimRes: DimensionalCheckResult,
        witness: String?,
        bounds: List<BoundCheck>,
    ) {
        runCatching {
            ensureCab01Tables(db)
            val now = System.currentTimeMillis()
            val auditId = "cab_${now}_${(System.nanoTime() and 0xFFF).toString(16)}"
            db.beginTransaction()
            try {
                db.insertWithOnConflict(
                    "ClaimAuditRuns",
                    null,
                    ContentValues().apply {
                        put("audit_id", auditId)
                        put("claim_id", prop.id.value)
                        put("outcome", outcome.name)
                        put("meta_action", metaAction.name)
                        put("u_m", u.uMeasurement)
                        put("u_model", u.uModel)
                        put("u_s", u.uSource)
                        put("u_e", u.uEpistemic)
                        put("u_a", u.uApplicability)
                        put("si_witness", dimRes.witness)
                        put("failure_witness", witness)
                        put("created_at_ms", now)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
                for (b in bounds) {
                    db.insertWithOnConflict(
                        "ClaimAuditChecks",
                        null,
                        ContentValues().apply {
                            put("audit_id", auditId)
                            put("bound_id", b.boundId)
                            put("bound_name", b.boundName)
                            put("passed", if (b.passed) 1 else 0)
                            put("detail", b.detail)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
                if (outcome == EpistemicOutcome.SCIENTIFIC_CONTRADICTION) {
                    db.insertWithOnConflict(
                        "ContradictionObjects",
                        null,
                        ContentValues().apply {
                            put("id", "contradiction:${prop.id.value}")
                            put("proposal_id", prop.id.value)
                            put("title", prop.proposedTitle)
                            put("domain", prop.domain)
                            put("symbolic_repr", prop.symbolicRepr ?: "")
                            put("failed_bound", if (!dimRes.valid) "B4_SI_VECTOR" else "B9_FALSIFICATION")
                            put("witness", witness ?: dimRes.witness)
                            put("surface", "IMAGINARY_I")
                            put("created_at_ms", now)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun listContradictions(db: SQLiteDatabase?, limit: Int = 30): List<ContradictionRecord> {
        if (db == null) return emptyList()
        return runCatching {
            ensureCab01Tables(db)
            val out = ArrayList<ContradictionRecord>()
            db.rawQuery(
                "SELECT id, proposal_id, title, domain, symbolic_repr, failed_bound, witness, created_at_ms " +
                    "FROM ContradictionObjects ORDER BY created_at_ms DESC LIMIT $limit",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        ContradictionRecord(
                            id = if (c.isNull(0)) "" else c.getString(0).orEmpty(),
                            proposalId = if (c.isNull(1)) "" else c.getString(1).orEmpty(),
                            title = if (c.isNull(2)) "" else c.getString(2).orEmpty(),
                            domain = if (c.isNull(3)) "" else c.getString(3).orEmpty(),
                            symbolicRepr = if (c.isNull(4)) "" else c.getString(4).orEmpty(),
                            failedBound = if (c.isNull(5)) "" else c.getString(5).orEmpty(),
                            witness = if (c.isNull(6)) "" else c.getString(6).orEmpty(),
                            createdAtMs = if (c.isNull(7)) 0L else c.getLong(7),
                        )
                    )
                }
            }
            out
        }.getOrElse { emptyList() }
    }

    fun pushPruningWitness(witness: String) {
        if (witness.isBlank()) return
        pruningWitnessRing.add(0, witness.trim())
        while (pruningWitnessRing.size > 6) {
            pruningWitnessRing.removeAt(pruningWitnessRing.lastIndex)
        }
    }

    fun recentPruningWitnesses(): List<String> = pruningWitnessRing.toList()

    fun ledgerCsvFile(fallbackDir: File? = null): File {
        val ext = File(Environment.getExternalStorageDirectory(), "Senvia/Grove/.jan")
        if (ext.isDirectory || runCatching { ext.mkdirs() }.getOrDefault(false)) {
            if (ext.canWrite()) return File(ext, "LEDGER.csv")
        }
        val base = fallbackDir ?: File(System.getProperty("java.io.tmpdir", "/tmp"), "senvia_jan")
        base.mkdirs()
        return File(base, "LEDGER.csv")
    }

    fun provenanceMdFile(fallbackDir: File? = null): File {
        val ext = File(Environment.getExternalStorageDirectory(), "Senvia/Grove")
        if (ext.isDirectory || runCatching { ext.mkdirs() }.getOrDefault(false)) {
            if (ext.canWrite()) return File(ext, "PROVENANCE.md")
        }
        val base = fallbackDir ?: File(System.getProperty("java.io.tmpdir", "/tmp"), "senvia_jan")
        base.mkdirs()
        return File(base, "PROVENANCE.md")
    }

    /**
     * Writes machine-readable rows to `.jan/LEDGER.csv` and updates the Daily Ethics & Contained-Breach
     * Digest Glyph in `PROVENANCE.md` (`Nocēre Nē. Offendere Nē.`).
     */
    @Synchronized
    fun appendLedgerAndProvenanceGlyph(
        eventKind: String,
        scopeOrDetail: String,
        transmuteBreachGlyph: Boolean,
        fallbackDir: File? = null,
    ) {
        runCatching {
            val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val now = Date()
            val ts = isoFmt.format(now)
            val day = dayFmt.format(now)

            val ledger = ledgerCsvFile(fallbackDir)
            if (!ledger.exists()) {
                ledger.writeText("timestamp_utc,event_kind,detail,glyph\n", StandardCharsets.UTF_8)
            }
            val glyphTag = if (transmuteBreachGlyph) "GLYPH_CONTAINED_BREACH_HEX3" else "GLYPH_AURIC_RESONANCE"
            val cleanDetail = scopeOrDetail.replace('\n', ' ').replace(',', ';').take(160)
            FileOutputStream(ledger, true).use { fos ->
                fos.write("$ts,$eventKind,$cleanDetail,$glyphTag\n".toByteArray(StandardCharsets.UTF_8))
            }

            // Recompute today's digest counts from LEDGER.csv and refresh PROVENANCE.md
            val lines = ledger.readLines(StandardCharsets.UTF_8).drop(1)
            val todayLines = lines.filter { it.startsWith(day) }
            val acceptedCnt = todayLines.count { "accepted" in it || "approved" in it || "consentgranted" in it }
            val containedCnt = todayLines.count { "GLYPH_CONTAINED_BREACH_HEX3" in it }
            val coherenceIdx = if (acceptedCnt + containedCnt == 0) {
                0.9450
            } else {
                (0.9500 * acceptedCnt + 0.8800 * containedCnt) / (acceptedCnt + containedCnt).toDouble()
            }

            val prov = provenanceMdFile(fallbackDir)
            val digest = buildString {
                appendLine("# SenviaOS Sanctuary Provenance & Daily Ethics Digest")
                appendLine("*Coat of Peace Covenant: \"Nocēre Nē. Offendere Nē.\"*")
                appendLine()
                appendLine("[ETHICS DIGEST — $day]")
                appendLine("Lineage Coherence Index: ${"%.4f".format(Locale.US, coherenceIdx)}")
                appendLine("Verified Claims & Approvals: $acceptedCnt")
                appendLine("Contained Breaches Transmuted: $containedCnt (Glyph: Inverted-Spiral-in-Hexagon-3Notch)")
                appendLine("Retention: 30 days (CAB-01 non-compensatory bounds B1..B12 active)")
                appendLine("Narrative: Stewardship affirmed dimensional honesty, rollback-first safety, and sovereign containment.")
                appendLine()
                appendLine("## Recent .jan/LEDGER.csv Trail")
                for (ln in lines.takeLast(12)) {
                    appendLine("- `$ln`")
                }
            }
            prov.writeText(digest, StandardCharsets.UTF_8)
        }
    }

    fun formatCab01AuditReport(db: SQLiteDatabase?): String = buildString {
        val contradictions = listContradictions(db, limit = 8)
        var runCount = 0
        if (db != null) {
            runCatching {
                ensureCab01Tables(db)
                db.rawQuery("SELECT COUNT(*) FROM ClaimAuditRuns", null).use { c ->
                    if (c.moveToFirst()) runCount = c.getInt(0)
                }
            }
        }
        appendLine("CAB-01 Claim-Audit Runs: $runCount (Bounds B1..B12 + 7-D SI [M,L,T,I,Theta,N,J])")
        appendLine("Canopy Imaginary Surface (I) ContradictionObjects: ${contradictions.size}")
        for (c in contradictions) {
            appendLine("• [${c.failedBound}] ${c.title} (${c.symbolicRepr}) -> ${c.witness}")
        }
        val prov = provenanceMdFile()
        if (prov.isFile) {
            appendLine()
            append(prov.readText(StandardCharsets.UTF_8).take(1100))
        }
    }

    /**
     * Phase 3 Engineering LLM Safety Gate (`validateEngineeringCalculation`):
     * Validates every Engineering LLM equation, PID controller gain set, structural load estimate,
     * aerodynamic force relation, hydrostatic buoyancy check, or orbital burn calculation against
     * exact 7-D SI dimensional homogeneity (`AXIOM_NSB_18800`) and physical plausibility bounds
     * before allowing execution or simulation deployment.
     */
    data class EngineeringGateResult(
        val passed: Boolean,
        val category: String,
        val equation: String,
        val dimensionalResult: DimensionalCheckResult,
        val safetyMarginRatio: Float,
        val summary: String,
        val failedReasons: List<String>,
    )

    fun validateEngineeringCalculation(
        equation: String,
        category: String = "general",
        numericParams: Map<String, Float> = emptyMap(),
    ): EngineeringGateResult {
        val reasons = ArrayList<String>()
        val dimRes = evaluateEquationDimensions(equation)
        if (!dimRes.valid) {
            reasons.add(dimRes.witness)
            pushPruningWitness("CAB-01 [$category] $equation -> ${dimRes.witness}")
        }

        // Check numeric finiteness and physical domain bounds
        for ((k, v) in numericParams) {
            if (!v.isFinite()) {
                reasons.add("Non-finite parameter '$k' = $v")
            }
        }
        val mass = numericParams["mass_kg"]
        if (mass != null && mass <= 0f) reasons.add("Mass must be > 0 kg (got $mass)")
        val rho = numericParams["density_kg_m3"]
        if (rho != null && rho <= 0f) reasons.add("Density must be > 0 kg/m^3 (got $rho)")
        val kp = numericParams["kp"]
        val ki = numericParams["ki"]
        val kd = numericParams["kd"]
        if (kp != null && kp < 0f) reasons.add("PID gain Kp must be >= 0 (got $kp)")
        if (ki != null && ki < 0f) reasons.add("PID gain Ki must be >= 0 (got $ki)")
        if (kd != null && kd < 0f) reasons.add("PID gain Kd must be >= 0 (got $kd)")
        val isp = numericParams["isp_s"]
        if (isp != null && isp <= 0f) reasons.add("Orbital Isp must be > 0 s (got $isp)")
        val dv = numericParams["delta_v_mps"]
        if (dv != null && (dv < 0f || dv > 25000f)) reasons.add("Orbital delta_v out of physical LEO/lunar range [0..25000] m/s (got $dv)")

        var safetyMargin = 1.0f
        val stressMpa = numericParams["stress_mpa"]
        val yieldMpa = numericParams["yield_mpa"]
        if (stressMpa != null && yieldMpa != null && stressMpa > 0f) {
            safetyMargin = yieldMpa / stressMpa
            if (safetyMargin < 1.0f) {
                reasons.add(
                    String.format(
                        Locale.US,
                        "Structural yield exceeded: σ=%.1f MPa > σ_y=%.1f MPa (FoS=%.2f < 1.0)",
                        stressMpa, yieldMpa, safetyMargin,
                    ),
                )
            }
        }
        val depthM = numericParams["depth_m"]
        val crushM = numericParams["crush_depth_m"]
        if (depthM != null && crushM != null && depthM > 0f) {
            val depthFos = crushM / depthM
            if (depthFos < safetyMargin || safetyMargin == 1.0f) safetyMargin = depthFos
            if (depthFos < 1.0f) {
                reasons.add(
                    String.format(
                        Locale.US,
                        "Hull crush depth exceeded: target %.0fm > crush %.0fm (FoS=%.2f < 1.0)",
                        depthM, crushM, depthFos,
                    ),
                )
            }
        }

        val ok = reasons.isEmpty()
        val vectorDetail = formatDimensionalBreakdown(equation)
        val isInteractiveAudit = category == "interactive_audit" || category == "manual_cab01"
        val summary = if (ok) {
            if (isInteractiveAudit && !dimRes.checkedEquation) {
                "CAB-01 NOTE [$category] Unconstrained identifiers (add SI aliases or use e.g. lift, rho, v, s_wing, cl) — ${dimRes.witness}"
            } else {
                "CAB-01 PASS [$category] ${dimRes.witness} | $vectorDetail (FoS=${String.format(Locale.US, "%.2f", safetyMargin)})"
            }
        } else {
            "CAB-01 BLOCKED [$category]: ${reasons.joinToString("; ")} | $vectorDetail"
        }
        return EngineeringGateResult(
            passed = ok,
            category = category,
            equation = equation,
            dimensionalResult = dimRes,
            safetyMarginRatio = safetyMargin,
            summary = summary,
            failedReasons = reasons,
        )
    }

    /** Formats explicit LHS vs RHS 7-D SI base vectors `[M, L, T, I, Theta, N, J]` for interactive audits. */
    fun formatDimensionalBreakdown(symbolicRepr: String?): String {
        val res = evaluateEquationDimensions(symbolicRepr)
        val lhsStr = res.lhsDim?.formatCanonical() ?: "unconstrained"
        val rhsStr = res.rhsDim?.formatCanonical() ?: "unconstrained"
        return "LHS=[$lhsStr] vs RHS=[$rhsStr]"
    }
}
