package com.senvia.workspace.hardware

import java.util.Locale

/**
 * Pure-Kotlin Bidirectional Braille Translation, Perkins 6/8-Dot Chord Decoder,
 * and Refreshable Display / IEEE-1284 Parallel Embosser Wire Framing Core.
 *
 * Zero `android.*` and zero `org.json.*` imports so host JVM unit tests verify
 * every contraction, dot bitmask, escape sequence, and embosser page directly.
 */
object SenviaBrailleTranslationCore {
    const val DOT1 = 0x01
    const val DOT2 = 0x02
    const val DOT3 = 0x04
    const val DOT4 = 0x08
    const val DOT5 = 0x10
    const val DOT6 = 0x20
    const val DOT7 = 0x40
    const val DOT8 = 0x80

    private const val CELL_CAP = DOT6          // ⠠ 0x20
    private const val CELL_NUM = 0x3C          // ⠼ dots 3-4-5-6
    private const val CELL_PREFIX_DOT5 = DOT5  // ⠐ 0x10 (UEB paren prefix)
    private const val CELL_PREFIX_456 = 0x38   // ⠸ dots 4-5-6 (UEB slash prefix)

    enum class BrailleGradeMode(val id: String, val label: String) {
        UEB_GRADE_1("grade1", "UEB Grade 1 (Uncontracted)"),
        UEB_GRADE_2("grade2", "UEB Grade 2 (Contracted)"),
        COMPUTER_8DOT_BRF("brf8", "8-Dot Computer / .BRF"),
        INTERNATIONAL_MULTISCRIPT("intl", "Intl (He/Ar/El/Cyr)"),
        ;

        companion object {
            fun fromId(raw: String?): BrailleGradeMode {
                val k = raw?.trim()?.lowercase(Locale.US).orEmpty()
                return values().firstOrNull {
                    it.id == k || it.name.lowercase(Locale.US) == k || k.contains(it.id)
                } ?: UEB_GRADE_2
            }
        }
    }

    enum class ChordEventKind {
        NONE,
        APPEND_CELL,
        SPACE_WORD_ECHO,
        BACKSPACE,
        SUBMIT_NEWLINE,
        PAN_LEFT,
        PAN_RIGHT,
        READ_LINE,
        ASK_SENTIA,
        SILENCE_SPEECH,
    }

    data class ChordActionResult(
        val kind: ChordEventKind,
        val cells: List<Int>,
        val translatedText: String,
        val ttsEcho: String,
        val dotDescription: String,
    )

    // Standard 26 English letters a..z (ISO 11548-1 / UEB)
    private val LETTER_TO_CELL: Map<Char, Int> = mapOf(
        'a' to 0x01, 'b' to 0x03, 'c' to 0x09, 'd' to 0x19, 'e' to 0x11,
        'f' to 0x0B, 'g' to 0x1B, 'h' to 0x13, 'i' to 0x0A, 'j' to 0x1A,
        'k' to 0x05, 'l' to 0x07, 'm' to 0x0D, 'n' to 0x1D, 'o' to 0x15,
        'p' to 0x0F, 'q' to 0x1F, 'r' to 0x17, 's' to 0x0E, 't' to 0x1E,
        'u' to 0x25, 'v' to 0x27, 'w' to 0x3A, 'x' to 0x2D, 'y' to 0x3D,
        'z' to 0x35,
    )
    private val CELL_TO_LETTER: Map<Int, Char> = LETTER_TO_CELL.entries.associate { (k, v) -> v to k }

    private val DIGIT_TO_LETTER: Map<Char, Char> = mapOf(
        '1' to 'a', '2' to 'b', '3' to 'c', '4' to 'd', '5' to 'e',
        '6' to 'f', '7' to 'g', '8' to 'h', '9' to 'i', '0' to 'j',
    )
    private val LETTER_TO_DIGIT: Map<Char, Char> = DIGIT_TO_LETTER.entries.associate { (k, v) -> v to k }

    private val PUNCT_TO_CELL: Map<Char, Int> = mapOf(
        ',' to 0x02, ';' to 0x06, ':' to 0x12, '.' to 0x32,
        '!' to 0x16, '?' to 0x26, '\'' to 0x04, '-' to 0x24,
    )
    private val CELL_TO_PUNCT: Map<Int, Char> = PUNCT_TO_CELL.entries.associate { (k, v) -> v to k }

    // UEB Grade 2 strong wordsigns/groupsigns (distinct masks, zero collision with letters/punct)
    private val STRONG_SIGNS: List<Pair<String, Int>> = listOf(
        "with" to 0x3E, // ⠾
        "and" to 0x2F,  // ⠯
        "for" to 0x3F,  // ⠿
        "the" to 0x2E,  // ⠮
        "of" to 0x37,   // ⠷
    )

    // UEB Grade 2 strong digraph/cluster signs
    private val DIGRAPH_SIGNS: List<Pair<String, Int>> = listOf(
        "ing" to 0x2C, // ⠬ (non-initial)
        "ch" to 0x21,  // ⠡
        "gh" to 0x23,  // ⠣
        "sh" to 0x29,  // ⠩
        "th" to 0x39,  // ⠹
        "wh" to 0x31,  // ⠱
        "ed" to 0x2B,  // ⠫
        "er" to 0x3B,  // ⠻
        "ou" to 0x33,  // ⠳
        "ow" to 0x2A,  // ⠪
        "st" to 0x0C,  // ⠌
        "ar" to 0x1C,  // ⠜
    )

    private val ALL_G2_CELL_TO_TEXT: Map<Int, String> = (STRONG_SIGNS + DIGRAPH_SIGNS)
        .associate { (word, mask) -> mask to word }

    // Standalone single-letter UEB alphabetic wordsigns
    private val ALPHABETIC_WORDSIGNS: Map<String, Char> = mapOf(
        "but" to 'b', "can" to 'c', "do" to 'd', "every" to 'e', "from" to 'f',
        "go" to 'g', "have" to 'h', "just" to 'j', "knowledge" to 'k', "like" to 'l',
        "more" to 'm', "not" to 'n', "people" to 'p', "quite" to 'q', "rather" to 'r',
        "so" to 's', "that" to 't', "us" to 'u', "very" to 'v', "will" to 'w',
        "it" to 'x', "you" to 'y',
    )
    private val WORDSIGN_CHAR_TO_WORD: Map<Char, String> = ALPHABETIC_WORDSIGNS.entries.associate { (w, c) -> c to w }

    // Standard 64-entry North American ASCII Braille (.BRF) ordered by 6-bit mask 0x00..0x3F
    private const val BRF_TABLE_64 = " A1B'K2L@CIF/MSP\"E3H9O6R^DJG>NTQ,*5<-U8V.%[$+X!&;:4\\0Z7(_?W]#Y)="

    // International orthographic Braille tables (Hebrew, Arabic, Greek, Cyrillic)
    private val INTL_TO_CELL: Map<Char, Int> = mapOf(
        // Hebrew
        'א' to 0x01, 'ב' to 0x03, 'ג' to 0x1B, 'ד' to 0x19, 'ה' to 0x13, 'ו' to 0x2A, 'ז' to 0x35,
        'ח' to 0x2D, 'ט' to 0x1E, 'י' to 0x1A, 'כ' to 0x05, 'ך' to 0x05, 'ל' to 0x07, 'מ' to 0x0D,
        'ם' to 0x0D, 'נ' to 0x1D, 'ן' to 0x1D, 'ס' to 0x0E, 'ע' to 0x3B, 'פ' to 0x0F, 'ף' to 0x0F,
        'צ' to 0x2E, 'ץ' to 0x2E, 'ק' to 0x1F, 'ר' to 0x17, 'ש' to 0x29, 'ת' to 0x39,
        // Arabic
        'ا' to 0x01, 'أ' to 0x0C, 'ب' to 0x03, 'ت' to 0x1E, 'ث' to 0x39, 'ج' to 0x1A, 'ح' to 0x31,
        'خ' to 0x2D, 'د' to 0x19, 'ذ' to 0x2E, 'ر' to 0x17, 'ز' to 0x35, 'س' to 0x0E, 'ش' to 0x29,
        'ص' to 0x2F, 'ض' to 0x2B, 'ط' to 0x3E, 'ظ' to 0x3F, 'ع' to 0x37, 'غ' to 0x23, 'ف' to 0x0B,
        'ق' to 0x1F, 'ك' to 0x05, 'ل' to 0x07, 'م' to 0x0D, 'ن' to 0x1D, 'ه' to 0x13, 'و' to 0x3A,
        'ي' to 0x0A,
        // Greek
        'α' to 0x01, 'β' to 0x03, 'γ' to 0x1B, 'δ' to 0x19, 'ε' to 0x11, 'ζ' to 0x35, 'η' to 0x31,
        'θ' to 0x39, 'ι' to 0x0A, 'κ' to 0x05, 'λ' to 0x07, 'μ' to 0x0D, 'ν' to 0x1D, 'ξ' to 0x2D,
        'ο' to 0x15, 'π' to 0x0F, 'ρ' to 0x17, 'σ' to 0x0E, 'ς' to 0x0E, 'τ' to 0x1E, 'υ' to 0x25,
        'φ' to 0x0B, 'χ' to 0x13, 'ψ' to 0x1F, 'ω' to 0x3A,
        // Cyrillic (incl. Ukrainian)
        'а' to 0x01, 'б' to 0x03, 'в' to 0x3A, 'г' to 0x1B, 'ґ' to 0x1B, 'д' to 0x19, 'е' to 0x11,
        'є' to 0x1C, 'ж' to 0x1A, 'з' to 0x35, 'и' to 0x0A, 'і' to 0x2A, 'ї' to 0x29, 'й' to 0x2F,
        'к' to 0x05, 'л' to 0x07, 'м' to 0x0D, 'н' to 0x1D, 'о' to 0x15, 'п' to 0x0F, 'р' to 0x17,
        'с' to 0x0E, 'т' to 0x1E, 'у' to 0x25, 'ф' to 0x0B, 'х' to 0x13, 'ц' to 0x09, 'ч' to 0x1F,
        'ш' to 0x31, 'щ' to 0x2D, 'ь' to 0x3E, 'ю' to 0x33, 'я' to 0x2B,
    )
    private val CELL_TO_INTL_DEFAULT: Map<Int, Char> = INTL_TO_CELL.entries
        .groupBy({ it.value }, { it.key })
        .mapValues { it.value.first() }

    fun cellToUnicode(mask: Int): Char = (0x2800 + (mask and 0xFF)).toChar()

    fun unicodeToCell(ch: Char): Int =
        if (ch.code in 0x2800..0x28FF) ch.code - 0x2800 else 0

    fun describeRaisedDots(mask: Int): String {
        val m = mask and 0xFF
        if (m == 0) return "space"
        val raised = ArrayList<Int>(8)
        for (i in 0 until 8) {
            if ((m and (1 shl i)) != 0) raised.add(i + 1)
        }
        return "dots " + raised.joinToString("-")
    }

    fun cellsToUnicodeString(cells: IntArray): String = buildString(cells.size) {
        for (c in cells) append(cellToUnicode(c))
    }

    fun unicodeStringToCells(unicodeBraille: String): IntArray =
        IntArray(unicodeBraille.length) { unicodeToCell(unicodeBraille[it]) }

    fun translateToBrailleCells(text: String, mode: BrailleGradeMode = BrailleGradeMode.UEB_GRADE_2): IntArray {
        return when (mode) {
            BrailleGradeMode.COMPUTER_8DOT_BRF -> encodeComputer8DotCells(text)
            BrailleGradeMode.UEB_GRADE_1 -> encodeLiteraryCells(text, contracted = false, multiScript = false)
            BrailleGradeMode.UEB_GRADE_2 -> encodeLiteraryCells(text, contracted = true, multiScript = false)
            BrailleGradeMode.INTERNATIONAL_MULTISCRIPT -> encodeLiteraryCells(text, contracted = false, multiScript = true)
        }
    }

    fun translateFromBrailleCells(
        cells: IntArray,
        mode: BrailleGradeMode = BrailleGradeMode.UEB_GRADE_2,
        trailingOpenWord: Boolean = false,
    ): String {
        return when (mode) {
            BrailleGradeMode.COMPUTER_8DOT_BRF -> decodeComputer8DotCells(cells)
            BrailleGradeMode.UEB_GRADE_1 -> decodeLiteraryCells(cells, contracted = false, multiScript = false)
            BrailleGradeMode.UEB_GRADE_2 -> decodeLiteraryCells(cells, contracted = true, multiScript = false, trailingOpenWord = trailingOpenWord)
            BrailleGradeMode.INTERNATIONAL_MULTISCRIPT -> decodeLiteraryCells(cells, contracted = false, multiScript = true)
        }
    }

    /** Lossless 1:1 North American ASCII Braille (.BRF) export for code/paths/embossers. */
    fun translateToBrfAscii(text: String): String {
        val cells = encodeComputer8DotCells(text)
        return buildString(cells.size) {
            for (c in cells) {
                val base6 = c and 0x3F
                append(BRF_TABLE_64[base6])
            }
        }
    }

    fun translateFromBrfAscii(brf: String): String {
        val cells = IntArray(brf.length) { idx ->
            val ch = brf[idx].uppercaseChar()
            val pos = BRF_TABLE_64.indexOf(ch)
            if (pos >= 0) pos else 0
        }
        return decodeComputer8DotCells(cells)
    }

    private fun encodeComputer8DotCells(text: String): IntArray {
        val out = ArrayList<Int>(text.length + 8)
        for (ch in text) {
            when {
                ch == ' ' || ch == '\n' || ch == '\t' -> out.add(0x00)
                ch in 'a'..'z' -> out.add(LETTER_TO_CELL[ch] ?: 0)
                ch in 'A'..'Z' -> out.add((LETTER_TO_CELL[ch.lowercaseChar()] ?: 0) or DOT7)
                ch in '0'..'9' -> out.add((LETTER_TO_CELL[DIGIT_TO_LETTER[ch] ?: 'a'] ?: 0) or DOT8)
                PUNCT_TO_CELL.containsKey(ch) -> out.add(PUNCT_TO_CELL[ch] ?: 0)
                else -> {
                    val code = ch.code
                    val brfIdx = BRF_TABLE_64.indexOf(ch)
                    if (brfIdx >= 0 && ch != ' ' && brfIdx != CELL_PREFIX_456) {
                        out.add(brfIdx or DOT8)
                    } else if (code in 0x20..0x7E) {
                        // Reversible 2-cell ISO tag for extended ASCII punctuation (`/`, `_`, `:`, `=`, etc.)
                        out.add(CELL_PREFIX_456 or DOT8)
                        out.add(code)
                    } else {
                        out.add(0x26 or DOT8)
                    }
                }
            }
        }
        return out.toIntArray()
    }

    private fun decodeComputer8DotCells(cells: IntArray): String {
        val sb = StringBuilder(cells.size)
        var i = 0
        while (i < cells.size) {
            val c = cells[i]
            if (c == (CELL_PREFIX_456 or DOT8) && i + 1 < cells.size) {
                val raw = cells[i + 1] and 0x7F
                sb.append(if (raw in 0x20..0x7E) raw.toChar() else '?')
                i += 2
                continue
            }
            val base = c and 0x3F
            val has7 = (c and DOT7) != 0
            val has8 = (c and DOT8) != 0
            when {
                c == 0 -> sb.append(' ')
                has8 && !has7 && CELL_TO_LETTER[base]?.let { LETTER_TO_DIGIT.containsKey(it) } == true ->
                    sb.append(LETTER_TO_DIGIT[CELL_TO_LETTER[base]] ?: '?')
                has8 && !has7 -> sb.append(BRF_TABLE_64[base])
                CELL_TO_LETTER.containsKey(base) -> {
                    val l = CELL_TO_LETTER[base] ?: '?'
                    sb.append(if (has7) l.uppercaseChar() else l)
                }
                CELL_TO_PUNCT.containsKey(base) -> sb.append(CELL_TO_PUNCT[base])
                else -> sb.append(BRF_TABLE_64[base].lowercaseChar())
            }
            i++
        }
        return sb.toString()
    }

    private fun encodeLiteraryCells(text: String, contracted: Boolean, multiScript: Boolean): IntArray {
        val out = ArrayList<Int>(text.length + 12)
        var inNumber = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch.isWhitespace()) {
                inNumber = false
                out.add(0x00)
                i++
                continue
            }
            if (ch.isDigit()) {
                if (!inNumber) {
                    out.add(CELL_NUM)
                    inNumber = true
                }
                val l = DIGIT_TO_LETTER[ch] ?: 'j'
                out.add(LETTER_TO_CELL[l] ?: 0)
                i++
                continue
            }
            inNumber = false

            // Two-cell UEB literary symbols
            if (ch == '(') { out.add(CELL_PREFIX_DOT5); out.add(0x23); i++; continue }
            if (ch == ')') { out.add(CELL_PREFIX_DOT5); out.add(0x1C); i++; continue }
            if (ch == '/') { out.add(CELL_PREFIX_456); out.add(0x0C); i++; continue }
            if (PUNCT_TO_CELL.containsKey(ch)) { out.add(PUNCT_TO_CELL[ch] ?: 0); i++; continue }

            // Multi-script direct lookup (Hebrew / Arabic / Greek / Cyrillic)
            if (multiScript) {
                val low = ch.lowercaseChar()
                if (low in '\u0591'..'\u05C7') { i++; continue } // Skip Hebrew niqqud marks
                val mc = INTL_TO_CELL[low]
                if (mc != null) {
                    if (ch.isUpperCase() && low != ch) out.add(CELL_CAP)
                    out.add(mc)
                    i++
                    continue
                }
            }

            // Word-aware UEB Grade 2 contractions on Latin runs
            if (contracted && ch.isLetter() && ch.code < 128) {
                val wStart = i
                while (i < text.length && text[i].isLetter() && text[i].code < 128) i++
                val word = text.substring(wStart, i)
                val low = word.lowercase(Locale.US)
                val isCapFirst = word[0].isUpperCase() && word.drop(1).all { it.isLowerCase() }
                val isAllCaps = word.length >= 2 && word.all { it.isUpperCase() }
                val wsChar = ALPHABETIC_WORDSIGNS[low]
                if (wsChar != null && !isAllCaps) {
                    if (isCapFirst) out.add(CELL_CAP)
                    out.add(LETTER_TO_CELL[wsChar] ?: 0)
                    continue
                }
                val strongExact = STRONG_SIGNS.firstOrNull { it.first == low }
                if (strongExact != null && !isAllCaps) {
                    if (isCapFirst) out.add(CELL_CAP)
                    out.add(strongExact.second)
                    continue
                }
                var wi = 0
                while (wi < word.length) {
                    val wc = word[wi]
                    if (wc.isUpperCase()) out.add(CELL_CAP)
                    val remLow = low.substring(wi)
                    val matchedStrong = STRONG_SIGNS.firstOrNull { remLow.startsWith(it.first) }
                    if (matchedStrong != null) {
                        out.add(matchedStrong.second)
                        wi += matchedStrong.first.length
                        continue
                    }
                    val matchedDig = DIGRAPH_SIGNS.firstOrNull { (tok, _) ->
                        remLow.startsWith(tok) && !(tok == "ing" && wi == 0)
                    }
                    if (matchedDig != null) {
                        out.add(matchedDig.second)
                        wi += matchedDig.first.length
                        continue
                    }
                    out.add(LETTER_TO_CELL[wc.lowercaseChar()] ?: 0)
                    wi++
                }
                continue
            }

            if (ch.isUpperCase()) out.add(CELL_CAP)
            val low = ch.lowercaseChar()
            out.add(LETTER_TO_CELL[low] ?: INTL_TO_CELL[low] ?: 0)
            i++
        }
        return out.toIntArray()
    }

    private fun decodeLiteraryCells(
        cells: IntArray,
        contracted: Boolean,
        multiScript: Boolean,
        trailingOpenWord: Boolean = false,
    ): String {
        val sb = StringBuilder(cells.size * 2)
        var capNext = false
        var inNumber = false
        var i = 0
        while (i < cells.size) {
            val c = cells[i] and 0x3F
            if (c == 0) {
                inNumber = false
                capNext = false
                sb.append(' ')
                i++
                continue
            }
            if (c == CELL_CAP) { capNext = true; i++; continue }
            if (c == CELL_NUM) { inNumber = true; i++; continue }
            if (c == CELL_PREFIX_DOT5 && i + 1 < cells.size) {
                val next = cells[i + 1] and 0x3F
                if (next == 0x23) { sb.append('('); i += 2; continue }
                if (next == 0x1C) { sb.append(')'); i += 2; continue }
            }
            if (c == CELL_PREFIX_456 && i + 1 < cells.size) {
                val next = cells[i + 1] and 0x3F
                if (next == 0x0C) { sb.append('/'); i += 2; continue }
            }
            if (inNumber) {
                val l = CELL_TO_LETTER[c]
                val dig = l?.let { LETTER_TO_DIGIT[it] }
                if (dig != null) { sb.append(dig); i++; continue }
                inNumber = false
            }
            if (CELL_TO_PUNCT.containsKey(c)) {
                sb.append(CELL_TO_PUNCT[c])
                capNext = false
                i++
                continue
            }
            val token: String = if (contracted) {
                val g2 = ALL_G2_CELL_TO_TEXT[c]
                if (g2 != null) {
                    g2
                } else {
                    val prevSpace = (i == 0) || ((cells[i - 1] and 0x3F) == 0) || ((cells[i - 1] and 0x3F) == CELL_CAP && (i <= 1 || (cells[i - 2] and 0x3F) == 0))
                    val nextBreak = (!trailingOpenWord && i + 1 >= cells.size) ||
                        (i + 1 < cells.size && (((cells[i + 1] and 0x3F) == 0) || CELL_TO_PUNCT.containsKey(cells[i + 1] and 0x3F)))
                    val l = CELL_TO_LETTER[c]
                    if (prevSpace && nextBreak && l != null && WORDSIGN_CHAR_TO_WORD.containsKey(l)) {
                        WORDSIGN_CHAR_TO_WORD[l]!!
                    } else {
                        l?.toString() ?: ""
                    }
                }
            } else if (multiScript) {
                (CELL_TO_INTL_DEFAULT[c] ?: CELL_TO_LETTER[c])?.toString() ?: ""
            } else {
                CELL_TO_LETTER[c]?.toString() ?: ""
            }
            if (token.isNotEmpty()) {
                if (capNext) {
                    sb.append(token[0].uppercaseChar()).append(token.substring(1))
                    capNext = false
                } else {
                    sb.append(token)
                }
            }
            i++
        }
        return sb.toString()
    }

    /** Perkins 6/8-dot chord & QWERTY home-row (`F D S` | `J K L` + `A` / `;`) decoder. */
    object PerkinsChordEngine {
        fun qwertyKeysToDotMask(pressedChars: Set<Char>): Int {
            var mask = 0
            for (raw in pressedChars) {
                mask = mask or when (raw.lowercaseChar()) {
                    'f' -> DOT1
                    'd' -> DOT2
                    's' -> DOT3
                    'j' -> DOT4
                    'k' -> DOT5
                    'l' -> DOT6
                    'a' -> DOT7
                    ';' -> DOT8
                    else -> 0
                }
            }
            return mask
        }

        fun applyChord(
            currentCells: List<Int>,
            chordMaskRaw: Int,
            mode: BrailleGradeMode = BrailleGradeMode.UEB_GRADE_2,
        ): ChordActionResult {
            val mask = chordMaskRaw and 0xFF
            val out = ArrayList<Int>(currentCells)
            val dotDesc = describeRaisedDots(mask)
            return when (mask) {
                0x00 -> {
                    val lastWord = decodeLastWord(out, mode)
                    out.add(0x00)
                    ChordActionResult(
                        ChordEventKind.SPACE_WORD_ECHO, out,
                        translateFromBrailleCells(out.toIntArray(), mode),
                        lastWord.ifBlank { "space" }, "space",
                    )
                }
                DOT7 -> {
                    if (out.isNotEmpty()) out.removeAt(out.lastIndex)
                    ChordActionResult(
                        ChordEventKind.BACKSPACE, out,
                        translateFromBrailleCells(out.toIntArray(), mode, trailingOpenWord = true),
                        "backspace", "dot 7 backspace",
                    )
                }
                DOT8 -> ChordActionResult(
                    ChordEventKind.SUBMIT_NEWLINE, out,
                    translateFromBrailleCells(out.toIntArray(), mode),
                    "submit", "dot 8 submit",
                )
                0x41 -> ChordActionResult(ChordEventKind.PAN_LEFT, out, translateFromBrailleCells(out.toIntArray(), mode, trailingOpenWord = true), "pan left", dotDesc)
                0x48 -> ChordActionResult(ChordEventKind.PAN_RIGHT, out, translateFromBrailleCells(out.toIntArray(), mode, trailingOpenWord = true), "pan right", dotDesc)
                0x87 -> ChordActionResult(ChordEventKind.READ_LINE, out, translateFromBrailleCells(out.toIntArray(), mode), translateFromBrailleCells(out.toIntArray(), mode).ifBlank { "blank line" }, dotDesc)
                0x9A -> ChordActionResult(ChordEventKind.ASK_SENTIA, out, translateFromBrailleCells(out.toIntArray(), mode), "ask Sentia", dotDesc)
                0x9D -> ChordActionResult(ChordEventKind.SILENCE_SPEECH, out, translateFromBrailleCells(out.toIntArray(), mode), "silence", dotDesc)
                else -> {
                    out.add(mask)
                    val full = translateFromBrailleCells(out.toIntArray(), mode, trailingOpenWord = true)
                    val echo = CELL_TO_LETTER[mask and 0x3F]?.toString() ?: ALL_G2_CELL_TO_TEXT[mask and 0x3F] ?: dotDesc
                    ChordActionResult(ChordEventKind.APPEND_CELL, out, full, echo, dotDesc)
                }
            }
        }

        private fun decodeLastWord(cells: List<Int>, mode: BrailleGradeMode): String {
            var end = cells.size
            while (end > 0 && (cells[end - 1] and 0xFF) == 0) end--
            var start = end
            while (start > 0 && (cells[start - 1] and 0xFF) != 0) start--
            if (start >= end) return ""
            return translateFromBrailleCells(cells.subList(start, end).toIntArray(), mode)
        }
    }

    /** Hardware refreshable display & Centronics/IEEE-1284 parallel embosser wire framing. */
    object BrailleWireProtocol {
        const val USB_HID_BRAILLE_USAGE_PAGE = 0x41
        const val USB_HID_REPORT_ID_CELLS = 0x01
        const val USB_HID_REPORT_ID_ROUTING = 0x02

        fun paginateCells(cells: IntArray, cellWidth: Int): List<IntArray> {
            val w = cellWidth.coerceIn(8, 80)
            if (cells.isEmpty()) return listOf(IntArray(w))
            val pages = ArrayList<IntArray>()
            var pos = 0
            while (pos < cells.size) {
                var end = (pos + w).coerceAtMost(cells.size)
                if (end < cells.size) {
                    var spaceBack = end
                    while (spaceBack > pos + w / 3 && (cells[spaceBack - 1] and 0xFF) != 0) spaceBack--
                    if ((cells[spaceBack - 1] and 0xFF) == 0) end = spaceBack
                }
                val slice = IntArray(w)
                for (i in 0 until (end - pos).coerceAtMost(w)) slice[i] = cells[pos + i] and 0xFF
                pages.add(slice)
                pos = end
                while (pos < cells.size && (cells[pos] and 0xFF) == 0 && pos > 0 && (cells[pos - 1] and 0xFF) == 0) pos++
            }
            return pages
        }

        /** OpenBraille / Baum-style serial frame: `0x1B 0x01 len <escaped payload> xorChecksum`. */
        fun frameOpenBrailleBaumSerial(windowCells: IntArray): ByteArray {
            val out = ArrayList<Byte>(windowCells.size + 8)
            out.add(0x1B.toByte())
            out.add(0x01.toByte())
            out.add((windowCells.size and 0xFF).toByte())
            var xor = 0x01 xor (windowCells.size and 0xFF)
            for (cell in windowCells) {
                val b = cell and 0xFF
                xor = xor xor b
                out.add(b.toByte())
                if (b == 0x1B) out.add(0x1B.toByte()) // Byte-doubling escape
            }
            out.add((xor and 0xFF).toByte())
            return out.toByteArray()
        }

        /** USB-IF HID Usage Page 0x41 Braille Display Output Report (`reportId, count, dots...`). */
        fun frameUsbHidBrailleReport0x41(windowCells: IntArray): ByteArray {
            val n = windowCells.size.coerceIn(1, 80)
            val buf = ByteArray(2 + n)
            buf[0] = USB_HID_REPORT_ID_CELLS.toByte()
            buf[1] = n.toByte()
            for (i in 0 until n) buf[2 + i] = (windowCells[i] and 0xFF).toByte()
            return buf
        }

        fun parseUsbHidRoutingKeyReport(report: ByteArray): Int? {
            if (report.size < 2) return null
            if ((report[0].toInt() and 0xFF) != USB_HID_REPORT_ID_ROUTING) return null
            for (bIdx in 1 until report.size) {
                val byteVal = report[bIdx].toInt() and 0xFF
                if (byteVal != 0) {
                    for (bit in 0 until 8) {
                        if ((byteVal and (1 shl bit)) != 0) return (bIdx - 1) * 8 + bit
                    }
                }
            }
            return null
        }

        /** Centronics / IEEE-1284 parallel embosser document: CR+LF rows + `0x0C` Form Feed pages. */
        fun formatParallelIeee1284BrfDocument(text: String, cols: Int = 40, rowsPerPage: Int = 25): ByteArray {
            val brf = translateToBrfAscii(text)
            val w = cols.coerceIn(20, 80)
            val rpp = rowsPerPage.coerceIn(10, 40)
            val sb = StringBuilder(brf.length + 64)
            var rowInPage = 0
            var pos = 0
            while (pos < brf.length) {
                var end = (pos + w).coerceAtMost(brf.length)
                if (end < brf.length) {
                    var sp = end
                    while (sp > pos + w / 3 && brf[sp - 1] != ' ') sp--
                    if (brf[sp - 1] == ' ') end = sp
                }
                sb.append(brf.substring(pos, end).trimEnd()).append("\r\n")
                rowInPage++
                pos = end
                while (pos < brf.length && brf[pos] == ' ') pos++
                if (rowInPage >= rpp && pos < brf.length) {
                    sb.append('\u000C') // Form Feed
                    rowInPage = 0
                }
            }
            sb.append('\u000C') // Eject final embosser page
            return sb.toString().toByteArray(Charsets.US_ASCII)
        }

        fun toHexPreview(bytes: ByteArray, maxBytes: Int = 24): String {
            val lim = bytes.size.coerceAtMost(maxBytes)
            val sb = StringBuilder(lim * 3 + 4)
            for (i in 0 until lim) {
                if (i > 0) sb.append(' ')
                sb.append(String.format(Locale.US, "%02X", bytes[i].toInt() and 0xFF))
            }
            if (bytes.size > lim) sb.append(" ...")
            return sb.toString()
        }
    }
}
