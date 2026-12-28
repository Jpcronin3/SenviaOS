package com.senvia.workspace.keypad

import kotlin.math.PI
import kotlin.math.E
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/**
 * Full Scientific Calculator Engine for the Main-Page Slide-In Canopy Keypad (`v1.1.0`).
 * Supports:
 * - Angle modes: DEG / RAD
 * - Modifiers: `2nd` (inverse / alternate functions) and `HYP` (hyperbolic trig)
 * - Trig & Hyperbolic (12): sin, cos, tan, asin, acos, atan, sinh, cosh, tanh, asinh, acosh, atanh
 * - Logs, Powers & Roots (11): ln, log10, log2, e^x, 10^x, 2^x, x^y, yroot, sqrt, cbrt, 1/x
 * - Combinatorics & Special (8): x! (exact integer + Lanczos Gamma), nCr, nPr, mod, gcd, abs, floor, ceil
 * - Constants & Memory (9): pi, e, phi, tau, EE, %, Ans, MC, MR, M+, M-
 */
object SenviaScientificCalculator {

    enum class AngleMode(val label: String) {
        DEG("DEG"),
        RAD("RAD"),
    }

    data class SciKeySpec(
        val token: String,
        val label: String,
        val accent: Boolean = false,
        val activeToggle: Boolean = false,
    )

    private const val PHI = 1.618033988749895
    private const val TAU = 2.0 * PI

    @Volatile var angleMode: AngleMode = AngleMode.DEG
        private set
    @Volatile var secondShift: Boolean = false
        private set
    @Volatile var hypActive: Boolean = false
        private set
    @Volatile var expression: String = ""
        private set
    @Volatile var displayResult: String = "0"
        private set
    @Volatile var lastAnswer: Double = 0.0
        private set
    @Volatile var memoryValue: Double = 0.0
        private set
    @Volatile var hasMemory: Boolean = false
        private set
    @Volatile var justEvaluated: Boolean = false
        private set

    fun stateSignature(): String =
        "${angleMode.name}|$secondShift|$hypActive|$expression|$displayResult|$hasMemory"

    fun sciMatrixRows(): Array<Array<SciKeySpec>> {
        val s = secondShift
        val h = hypActive
        val sinLbl = when {
            s && h -> "asinh"
            s -> "asin"
            h -> "sinh"
            else -> "sin"
        }
        val cosLbl = when {
            s && h -> "acosh"
            s -> "acos"
            h -> "cosh"
            else -> "cos"
        }
        val tanLbl = when {
            s && h -> "atanh"
            s -> "atan"
            h -> "tanh"
            else -> "tan"
        }
        return arrayOf(
            arrayOf(
                SciKeySpec("CALC_2ND", "2nd", accent = true, activeToggle = s),
                SciKeySpec("CALC_HYP", "HYP", accent = true, activeToggle = h),
                SciKeySpec("CALC_TRIG_SIN", sinLbl),
                SciKeySpec("CALC_TRIG_COS", cosLbl),
                SciKeySpec("CALC_TRIG_TAN", tanLbl),
                SciKeySpec("CALC_CONST_PI", if (s) "τ" else "π", accent = true),
            ),
            arrayOf(
                SciKeySpec("CALC_LN", if (s) "eˣ" else "ln"),
                SciKeySpec("CALC_LOG", if (s) "10ˣ" else "log"),
                SciKeySpec("CALC_POW", if (s) "ʸ√x" else "xʸ"),
                SciKeySpec("CALC_SQRT", if (s) "∛x" else "√x"),
                SciKeySpec("CALC_SQ", if (s) "x³" else "x²"),
                SciKeySpec("CALC_CONST_E", if (s) "φ" else "e", accent = true),
            ),
            arrayOf(
                SciKeySpec("CALC_LPAREN", if (s) "abs" else "("),
                SciKeySpec("CALC_RPAREN", if (s) "⌊x⌋" else ")"),
                SciKeySpec("CALC_INV", if (s) "2ˣ" else "1/x"),
                SciKeySpec("CALC_FACT", if (s) "⌈x⌉" else "x!"),
                SciKeySpec("CALC_NCR", if (s) "nPr" else "nCr"),
                SciKeySpec("CALC_MOD", if (s) "log₂" else "mod"),
            ),
            arrayOf(
                SciKeySpec("CALC_MC", "MC", accent = hasMemory),
                SciKeySpec("CALC_MR", "MR", accent = hasMemory),
                SciKeySpec("CALC_MPLUS", "M+"),
                SciKeySpec("CALC_MMINUS", "M-"),
                SciKeySpec("CALC_EE", "EE"),
                SciKeySpec("CALC_PCT", "%"),
            ),
        )
    }

    val NUMERIC_PAD_ROWS: Array<Array<Pair<String, String>>> = arrayOf(
        arrayOf("CALC_7" to "7", "CALC_8" to "8", "CALC_9" to "9", "CALC_DIV" to "÷"),
        arrayOf("CALC_4" to "4", "CALC_5" to "5", "CALC_6" to "6", "CALC_MUL" to "×"),
        arrayOf("CALC_1" to "1", "CALC_2" to "2", "CALC_3" to "3", "CALC_SUB" to "−"),
        arrayOf("CALC_NEG" to "±", "CALC_0" to "0", "CALC_DOT" to ".", "CALC_ADD" to "+"),
    )

    fun handleToken(token: String) {
        when (token) {
            "CALC_DEG" -> {
                angleMode = if (angleMode == AngleMode.DEG) AngleMode.RAD else AngleMode.DEG
                refreshLivePreview()
            }
            "CALC_2ND" -> secondShift = !secondShift
            "CALC_HYP" -> hypActive = !hypActive
            "CALC_AC", "CLR" -> {
                expression = ""
                displayResult = "0"
                justEvaluated = false
            }
            "CALC_DEL", "DEL" -> {
                if (justEvaluated) {
                    justEvaluated = false
                }
                if (expression.isNotEmpty()) {
                    val fnSuffixes = listOf(
                        "asinh(", "acosh(", "atanh(",
                        "asin(", "acos(", "atan(",
                        "sinh(", "cosh(", "tanh(",
                        "floor(", "ceil(", "cbrt(", "sqrt(", "log2(",
                        "sin(", "cos(", "tan(", "log(", "abs(",
                        "ln(", "√(", "∛(", " mod ", " C ", " P ", " yroot ", "Ans",
                    )
                    val matched = fnSuffixes.firstOrNull { expression.endsWith(it) }
                    expression = if (matched != null) {
                        expression.dropLast(matched.length)
                    } else {
                        expression.dropLast(1)
                    }
                    refreshLivePreview()
                } else {
                    displayResult = "0"
                }
            }
            "CALC_0", "CALC_1", "CALC_2", "CALC_3", "CALC_4",
            "CALC_5", "CALC_6", "CALC_7", "CALC_8", "CALC_9" -> {
                val dg = token.removePrefix("CALC_")
                if (justEvaluated) {
                    expression = ""
                    justEvaluated = false
                }
                appendSmart(dg, isValueStart = false)
                refreshLivePreview()
            }
            "CALC_DOT" -> {
                if (justEvaluated) {
                    expression = "0"
                    justEvaluated = false
                }
                val tailNum = trailingNumberSlice(expression)
                if (!tailNum.contains('.')) {
                    if (tailNum.isEmpty()) appendSmart("0.", isValueStart = true)
                    else expression += "."
                }
                refreshLivePreview()
            }
            "CALC_ADD" -> appendBinaryOp("+")
            "CALC_SUB" -> appendBinaryOp("-")
            "CALC_MUL" -> appendBinaryOp("×")
            "CALC_DIV" -> appendBinaryOp("÷")
            "CALC_NEG" -> {
                if (justEvaluated && lastAnswer.isFinite()) {
                    lastAnswer = -lastAnswer
                    val fmt = formatNumber(lastAnswer)
                    expression = fmt
                    displayResult = fmt
                } else if (expression.isEmpty()) {
                    expression = "-"
                } else if (expression == "-") {
                    expression = ""
                } else if (expression.endsWith("(-")) {
                    expression = expression.dropLast(2)
                } else {
                    val tail = trailingNumberSlice(expression)
                    if (tail.isNotEmpty()) {
                        val prefix = expression.dropLast(tail.length)
                        expression = if (prefix.endsWith("(-")) {
                            prefix.dropLast(2) + tail
                        } else {
                            "$prefix(-$tail"
                        }
                    } else {
                        expression += "(-"
                    }
                }
                refreshLivePreview()
            }
            "CALC_TRIG_SIN" -> {
                val fn = when {
                    secondShift && hypActive -> "asinh("
                    secondShift -> "asin("
                    hypActive -> "sinh("
                    else -> "sin("
                }
                insertPrefixFunction(fn)
            }
            "CALC_TRIG_COS" -> {
                val fn = when {
                    secondShift && hypActive -> "acosh("
                    secondShift -> "acos("
                    hypActive -> "cosh("
                    else -> "cos("
                }
                insertPrefixFunction(fn)
            }
            "CALC_TRIG_TAN" -> {
                val fn = when {
                    secondShift && hypActive -> "atanh("
                    secondShift -> "atan("
                    hypActive -> "tanh("
                    else -> "tan("
                }
                insertPrefixFunction(fn)
            }
            "CALC_CONST_PI" -> {
                insertConstant(if (secondShift) "τ" else "π")
            }
            "CALC_CONST_E" -> {
                insertConstant(if (secondShift) "φ" else "e")
            }
            "CALC_LN" -> {
                if (secondShift) insertPrefixFunction("exp(") else insertPrefixFunction("ln(")
            }
            "CALC_LOG" -> {
                if (secondShift) {
                    if (justEvaluated) { expression = ""; justEvaluated = false }
                    appendSmart("10^(", isValueStart = true)
                    consumeShiftModifiers()
                    refreshLivePreview()
                } else {
                    insertPrefixFunction("log(")
                }
            }
            "CALC_POW" -> {
                if (secondShift) appendBinaryOp(" yroot ") else appendBinaryOp("^")
                consumeShiftModifiers()
            }
            "CALC_SQRT" -> {
                insertPrefixFunction(if (secondShift) "∛(" else "√(")
            }
            "CALC_SQ" -> {
                applyPostfix(if (secondShift) "^3" else "^2")
                consumeShiftModifiers()
            }
            "CALC_LPAREN" -> {
                if (secondShift) {
                    insertPrefixFunction("abs(")
                } else {
                    if (justEvaluated) { expression = ""; justEvaluated = false }
                    appendSmart("(", isValueStart = true)
                    refreshLivePreview()
                }
            }
            "CALC_RPAREN" -> {
                if (secondShift) {
                    insertPrefixFunction("floor(")
                } else {
                    if (expression.count { it == '(' } > expression.count { it == ')' }) {
                        expression += ")"
                        refreshLivePreview()
                    }
                }
            }
            "CALC_INV" -> {
                if (secondShift) {
                    if (justEvaluated) { expression = ""; justEvaluated = false }
                    appendSmart("2^(", isValueStart = true)
                    consumeShiftModifiers()
                    refreshLivePreview()
                } else {
                    applyPostfix("^(-1)")
                }
            }
            "CALC_FACT" -> {
                if (secondShift) {
                    insertPrefixFunction("ceil(")
                } else {
                    applyPostfix("!")
                }
            }
            "CALC_NCR" -> {
                appendBinaryOp(if (secondShift) " P " else " C ")
                consumeShiftModifiers()
            }
            "CALC_MOD" -> {
                if (secondShift) {
                    insertPrefixFunction("log2(")
                } else {
                    appendBinaryOp(" mod ")
                }
            }
            "CALC_EE" -> {
                if (justEvaluated) {
                    expression = formatNumber(lastAnswer)
                    justEvaluated = false
                }
                val tail = trailingNumberSlice(expression)
                if (tail.isNotEmpty() && !tail.contains('E', ignoreCase = true)) {
                    expression += "E"
                } else if (expression.isEmpty()) {
                    expression = "1E"
                }
                refreshLivePreview()
            }
            "CALC_PCT" -> applyPostfix("%")
            "CALC_ANS" -> insertConstant("Ans")
            "CALC_MC" -> {
                memoryValue = 0.0
                hasMemory = false
            }
            "CALC_MR" -> {
                val memFmt = formatNumber(memoryValue)
                if (justEvaluated) { expression = ""; justEvaluated = false }
                appendSmart(memFmt, isValueStart = true)
                refreshLivePreview()
            }
            "CALC_MPLUS" -> {
                val v = currentNumericValue()
                if (v != null && v.isFinite()) {
                    memoryValue += v
                    hasMemory = abs(memoryValue) > 1e-15
                    displayResult = formatNumber(v)
                }
            }
            "CALC_MMINUS" -> {
                val v = currentNumericValue()
                if (v != null && v.isFinite()) {
                    memoryValue -= v
                    hasMemory = abs(memoryValue) > 1e-15
                    displayResult = formatNumber(v)
                }
            }
            "CALC_EQ" -> {
                if (expression.isBlank()) return
                val balanced = autoCloseParentheses(expression)
                val v = evaluateExpression(balanced, angleMode, lastAnswer)
                if (v != null && v.isFinite()) {
                    lastAnswer = if (abs(v) < 1e-15) 0.0 else v
                    displayResult = formatNumber(lastAnswer)
                    expression = balanced
                    justEvaluated = true
                } else if (v != null && v.isInfinite()) {
                    displayResult = if (v > 0) "Infinity" else "-Infinity"
                    justEvaluated = true
                } else {
                    displayResult = "Math Error"
                    justEvaluated = true
                }
            }
        }
    }

    private fun consumeShiftModifiers() {
        secondShift = false
        hypActive = false
    }

    private fun insertPrefixFunction(fnCall: String) {
        if (justEvaluated) {
            val prev = formatNumber(lastAnswer)
            expression = "$fnCall$prev)"
            justEvaluated = false
        } else {
            appendSmart(fnCall, isValueStart = true)
        }
        consumeShiftModifiers()
        refreshLivePreview()
    }

    private fun insertConstant(sym: String) {
        if (justEvaluated) {
            expression = ""
            justEvaluated = false
        }
        appendSmart(sym, isValueStart = true)
        consumeShiftModifiers()
        refreshLivePreview()
    }

    private fun appendBinaryOp(op: String) {
        if (justEvaluated) {
            expression = formatNumber(lastAnswer)
            justEvaluated = false
        }
        if (expression.isEmpty()) {
            if (op == "-") expression = "-"
            else expression = "Ans$op"
        } else {
            val trimmed = expression.trimEnd()
            val binEndings = listOf(" +", " -", " ×", " ÷", " mod", " C", " P", " yroot", "+", "-", "×", "÷", "^")
            val hit = binEndings.firstOrNull { trimmed.endsWith(it) && !trimmed.endsWith("(-") && !trimmed.endsWith("E-") && !trimmed.endsWith("E+") }
            expression = if (hit != null && op != "-") {
                trimmed.dropLast(hit.length) + op
            } else {
                expression + op
            }
        }
        refreshLivePreview()
    }

    private fun applyPostfix(post: String) {
        if (justEvaluated) {
            expression = formatNumber(lastAnswer)
            justEvaluated = false
        }
        if (expression.isEmpty()) {
            expression = "Ans$post"
        } else {
            expression += post
        }
        refreshLivePreview()
    }

    private fun appendSmart(piece: String, isValueStart: Boolean) {
        if (isValueStart && expression.isNotEmpty()) {
            val last = expression.last()
            val needsImplicitMul = last.isDigit() || last in setOf(')', 'π', 'τ', 'φ', '!', '%') ||
                (last == 'e' && !expression.endsWith("ee")) || expression.endsWith("Ans")
            if (needsImplicitMul) {
                expression += "×"
            }
        } else if (!isValueStart && expression.isNotEmpty()) {
            val last = expression.last()
            if (last in setOf(')', 'π', 'τ', 'φ', '!', '%') || expression.endsWith("Ans") ||
                (last == 'e' && (expression.length == 1 || !expression[expression.length - 2].isLetter()))
            ) {
                expression += "×"
            }
        }
        expression += piece
    }

    private fun trailingNumberSlice(expr: String): String {
        var i = expr.length - 1
        while (i >= 0) {
            val c = expr[i]
            if (c.isDigit() || c == '.' || c == 'E' || ((c == '+' || c == '-') && i > 0 && expr[i - 1] == 'E')) {
                i--
            } else {
                break
            }
        }
        return expr.substring(i + 1)
    }

    private fun autoCloseParentheses(expr: String): String {
        val diff = expr.count { it == '(' } - expr.count { it == ')' }
        return if (diff > 0) expr + ")".repeat(diff) else expr
    }

    private fun currentNumericValue(): Double? {
        if (expression.isBlank()) return lastAnswer
        return evaluateExpression(autoCloseParentheses(expression), angleMode, lastAnswer)
    }

    private fun refreshLivePreview() {
        if (expression.isBlank()) {
            displayResult = "0"
            return
        }
        val v = evaluateExpression(autoCloseParentheses(expression), angleMode, lastAnswer)
        if (v != null && v.isFinite()) {
            displayResult = formatNumber(if (abs(v) < 1e-15) 0.0 else v)
        }
    }

    fun formatNumber(v: Double): String {
        if (!v.isFinite()) return if (v.isNaN()) "Math Error" else v.toString()
        val clean = if (abs(v) < 1e-15) 0.0 else v
        val asLong = clean.roundToLong()
        if (abs(clean) < 1e12 && abs(clean - asLong.toDouble()) < 1e-11) {
            return asLong.toString()
        }
        val formatted = if (abs(clean) >= 1e12 || (abs(clean) > 0.0 && abs(clean) < 1e-6)) {
            "%.8e".format(java.util.Locale.US, clean)
        } else {
            "%.10f".format(java.util.Locale.US, clean).trimEnd('0').trimEnd('.')
        }
        return if (formatted == "-0") "0" else formatted
    }

    // --- Recursive-Descent Scientific Expression Evaluator ---

    private sealed class Tok {
        data class Num(val v: Double) : Tok()
        data class Ident(val name: String) : Tok()
        data class Sym(val s: String) : Tok()
    }

    fun evaluateExpression(
        raw: String,
        mode: AngleMode = angleMode,
        ansVal: Double = lastAnswer,
    ): Double? {
        return try {
            val tokens = tokenize(raw, ansVal)
            if (tokens.isEmpty()) return null
            val parser = Parser(tokens, mode)
            val result = parser.parseAddSub()
            if (parser.pos < tokens.size) null else result
        } catch (_: Throwable) {
            null
        }
    }

    private fun tokenize(raw: String, ansVal: Double): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        val n = raw.length

        fun maybeImplicitMul() {
            val prev = out.lastOrNull() ?: return
            if (prev is Tok.Num || (prev is Tok.Sym && prev.s in setOf(")", "!", "%"))) {
                out.add(Tok.Sym("*"))
            }
        }

        while (i < n) {
            val ch = raw[i]
            when {
                ch.isWhitespace() -> i++
                ch.isDigit() || ch == '.' -> {
                    val start = i
                    while (i < n && (raw[i].isDigit() || raw[i] == '.')) i++
                    if (i < n && (raw[i] == 'E' || raw[i] == 'e')) {
                        val nextCh = raw.getOrNull(i + 1)
                        val nextNext = raw.getOrNull(i + 2)
                        if (nextCh != null && (nextCh.isDigit() || ((nextCh == '+' || nextCh == '-') && nextNext?.isDigit() == true))) {
                            i++
                            if (raw[i] == '+' || raw[i] == '-') i++
                            while (i < n && raw[i].isDigit()) i++
                        }
                    }
                    val v = raw.substring(start, i).toDoubleOrNull() ?: return emptyList()
                    maybeImplicitMul()
                    out.add(Tok.Num(v))
                }
                ch == 'π' -> { maybeImplicitMul(); out.add(Tok.Num(PI)); i++ }
                ch == 'τ' -> { maybeImplicitMul(); out.add(Tok.Num(TAU)); i++ }
                ch == 'φ' -> { maybeImplicitMul(); out.add(Tok.Num(PHI)); i++ }
                ch == '√' -> { maybeImplicitMul(); out.add(Tok.Ident("sqrt")); i++ }
                ch == '∛' -> { maybeImplicitMul(); out.add(Tok.Ident("cbrt")); i++ }
                ch == '×' || ch == '*' -> { out.add(Tok.Sym("*")); i++ }
                ch == '÷' || ch == '/' -> { out.add(Tok.Sym("/")); i++ }
                ch == '−' || ch == '-' -> { out.add(Tok.Sym("-")); i++ }
                ch in setOf('+', '^', '(', ')', '!', '%', ',') -> {
                    if (ch == '(') maybeImplicitMul()
                    out.add(Tok.Sym(ch.toString()))
                    i++
                }
                ch.isLetter() -> {
                    val start = i
                    while (i < n && (raw[i].isLetter() || raw[i].isDigit())) i++
                    when (val word = raw.substring(start, i)) {
                        "Ans" -> { maybeImplicitMul(); out.add(Tok.Num(ansVal)) }
                        "pi", "PI" -> { maybeImplicitMul(); out.add(Tok.Num(PI)) }
                        "e" -> { maybeImplicitMul(); out.add(Tok.Num(E)) }
                        "phi" -> { maybeImplicitMul(); out.add(Tok.Num(PHI)) }
                        "tau" -> { maybeImplicitMul(); out.add(Tok.Num(TAU)) }
                        "mod", "C", "P", "yroot" -> out.add(Tok.Sym(word))
                        else -> { maybeImplicitMul(); out.add(Tok.Ident(word.lowercase())) }
                    }
                }
                else -> return emptyList()
            }
        }
        return out
    }

    private class Parser(private val tokens: List<Tok>, private val mode: AngleMode) {
        var pos: Int = 0

        private fun peek(): Tok? = tokens.getOrNull(pos)

        fun parseAddSub(): Double {
            var left = parseMulDivMod()
            while (true) {
                val t = peek() as? Tok.Sym ?: break
                if (t.s == "+") {
                    pos++; left += parseMulDivMod()
                } else if (t.s == "-") {
                    pos++; left -= parseMulDivMod()
                } else {
                    break
                }
            }
            return left
        }

        private fun parseMulDivMod(): Double {
            var left = parseCombinatorics()
            while (true) {
                val t = peek() as? Tok.Sym ?: break
                when (t.s) {
                    "*" -> { pos++; left *= parseCombinatorics() }
                    "/" -> {
                        pos++
                        val d = parseCombinatorics()
                        if (d == 0.0) return Double.NaN
                        left /= d
                    }
                    "mod" -> {
                        pos++
                        val d = parseCombinatorics()
                        if (d == 0.0) return Double.NaN
                        left %= d
                    }
                    else -> break
                }
            }
            return left
        }

        private fun parseCombinatorics(): Double {
            var left = parseUnary()
            while (true) {
                val t = peek() as? Tok.Sym ?: break
                if (t.s == "C") {
                    pos++
                    val r = parseUnary()
                    left = calcNcr(left, r)
                } else if (t.s == "P") {
                    pos++
                    val r = parseUnary()
                    left = calcNpr(left, r)
                } else {
                    break
                }
            }
            return left
        }

        private fun parseUnary(): Double {
            val t = peek() as? Tok.Sym
            if (t?.s == "-") { pos++; return -parseUnary() }
            if (t?.s == "+") { pos++; return parseUnary() }
            return parsePower()
        }

        private fun parsePower(): Double {
            val base = parsePostfix()
            val t = peek() as? Tok.Sym
            if (t?.s == "^") {
                pos++
                val expVal = parseUnary()
                return base.pow(expVal)
            }
            if (t?.s == "yroot") {
                pos++
                val rootDeg = parseUnary()
                if (rootDeg == 0.0) return Double.NaN
                return if (base < 0.0 && abs(rootDeg % 2.0) == 1.0) {
                    -((-base).pow(1.0 / rootDeg))
                } else {
                    base.pow(1.0 / rootDeg)
                }
            }
            return base
        }

        private fun parsePostfix(): Double {
            var v = parsePrimary()
            while (true) {
                val t = peek() as? Tok.Sym ?: break
                if (t.s == "!") {
                    pos++
                    v = calcFactorialOrGamma(v)
                } else if (t.s == "%") {
                    pos++
                    v *= 0.01
                } else {
                    break
                }
            }
            return v
        }

        private fun parsePrimary(): Double {
            val t = peek() ?: throw IllegalArgumentException("EOF")
            when (t) {
                is Tok.Num -> {
                    pos++
                    return t.v
                }
                is Tok.Sym -> {
                    if (t.s == "(") {
                        pos++
                        val inside = parseAddSub()
                        if ((peek() as? Tok.Sym)?.s == ")") pos++
                        return inside
                    }
                    throw IllegalArgumentException("Unexpected ${t.s}")
                }
                is Tok.Ident -> {
                    pos++
                    val parsedArgs: Pair<Double, Double?> = if ((peek() as? Tok.Sym)?.s == "(") {
                        pos++
                        val firstArg = parseAddSub()
                        val secondArg = if ((peek() as? Tok.Sym)?.s == ",") {
                            pos++
                            parseAddSub()
                        } else {
                            null
                        }
                        if ((peek() as? Tok.Sym)?.s == ")") pos++
                        firstArg to secondArg
                    } else {
                        parseUnary() to null
                    }
                    return evalFunction(t.name, parsedArgs.first, parsedArgs.second)
                }
            }
        }

        private fun toRad(x: Double): Double = if (mode == AngleMode.DEG) Math.toRadians(x) else x
        private fun fromRad(r: Double): Double = if (mode == AngleMode.DEG) Math.toDegrees(r) else r

        private fun evalFunction(fn: String, x: Double, y: Double?): Double =
            when (fn) {
                "sin" -> {
                    if (mode == AngleMode.DEG && abs(x % 180.0) < 1e-12) 0.0 else sin(toRad(x))
                }
                "cos" -> {
                    if (mode == AngleMode.DEG && abs((abs(x) - 90.0) % 180.0) < 1e-12) 0.0 else cos(toRad(x))
                }
                "tan" -> {
                    if (mode == AngleMode.DEG && abs((abs(x) - 90.0) % 180.0) < 1e-12) Double.NaN
                    else if (mode == AngleMode.DEG && abs(x % 180.0) < 1e-12) 0.0
                    else tan(toRad(x))
                }
                "asin" -> if (x in -1.0..1.0) fromRad(asin(x)) else Double.NaN
                "acos" -> if (x in -1.0..1.0) fromRad(acos(x)) else Double.NaN
                "atan" -> fromRad(atan(x))
                "sinh" -> sinh(x)
                "cosh" -> cosh(x)
                "tanh" -> tanh(x)
                "asinh" -> ln(x + sqrt(x * x + 1.0))
                "acosh" -> if (x >= 1.0) ln(x + sqrt(x * x - 1.0)) else Double.NaN
                "atanh" -> if (x > -1.0 && x < 1.0) 0.5 * ln((1.0 + x) / (1.0 - x)) else Double.NaN
                "ln" -> if (x > 0.0) ln(x) else Double.NaN
                "log", "log10" -> if (x > 0.0) log10(x) else Double.NaN
                "log2" -> if (x > 0.0) log2(x) else Double.NaN
                "exp" -> exp(x)
                "sqrt" -> if (x >= 0.0) sqrt(x) else Double.NaN
                "cbrt" -> cbrt(x)
                "abs" -> abs(x)
                "floor" -> floor(x)
                "ceil" -> ceil(x)
                "ncr" -> if (y != null) calcNcr(x, y) else Double.NaN
                "npr" -> if (y != null) calcNpr(x, y) else Double.NaN
                "gcd" -> if (y != null) calcGcd(x, y) else Double.NaN
                else -> Double.NaN
            }
    }

    private fun calcFactorialOrGamma(x: Double): Double {
        if (x < 0.0 && abs(x - x.roundToLong()) < 1e-12) return Double.NaN
        val asInt = x.roundToLong()
        if (abs(x - asInt.toDouble()) < 1e-12) {
            if (asInt < 0L) return Double.NaN
            if (asInt > 170L) return Double.POSITIVE_INFINITY
            var acc = 1.0
            for (k in 2L..asInt) acc *= k.toDouble()
            return acc
        }
        return lanczosGamma(x + 1.0)
    }

    private fun lanczosGamma(zIn: Double): Double {
        val p = doubleArrayOf(
            676.5203681218851, -1259.1392167224028, 771.3234287776531,
            -176.6150291621406, 12.507343278686905, -0.13857109526572012,
            9.984369578019572e-6, 1.5056327351493116e-7,
        )
        if (zIn < 0.5) {
            return PI / (sin(PI * zIn) * lanczosGamma(1.0 - zIn))
        }
        val z = zIn - 1.0
        var a = 0.9999999999998099
        for (i in p.indices) a += p[i] / (z + i + 1.0)
        val t = z + p.size - 0.5
        return sqrt(2.0 * PI) * t.pow(z + 0.5) * exp(-t) * a
    }

    private fun calcNcr(nD: Double, rD: Double): Double {
        val n = nD.roundToLong()
        val r = rD.roundToLong()
        if (abs(nD - n) > 1e-9 || abs(rD - r) > 1e-9 || n < 0 || r < 0 || r > n) return Double.NaN
        val k = minOf(r, n - r)
        var res = 1.0
        for (i in 1..k) {
            res = res * (n - k + i).toDouble() / i.toDouble()
        }
        return res
    }

    private fun calcNpr(nD: Double, rD: Double): Double {
        val n = nD.roundToLong()
        val r = rD.roundToLong()
        if (abs(nD - n) > 1e-9 || abs(rD - r) > 1e-9 || n < 0 || r < 0 || r > n) return Double.NaN
        var res = 1.0
        for (i in 0 until r) res *= (n - i).toDouble()
        return res
    }

    private fun calcGcd(aD: Double, bD: Double): Double {
        var a = abs(aD.roundToLong())
        var b = abs(bD.roundToLong())
        while (b != 0L) {
            val t = a % b
            a = b
            b = t
        }
        return a.toDouble()
    }
}
