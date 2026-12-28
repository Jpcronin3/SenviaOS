package com.senvia.workspace.grove

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Full-Screen Chapter-Paginated & Live-Searchable Heritage Document Reader.
 *
 * Designed for unabridged multi-hundred-kilobyte to multi-megabyte primary witnesses
 * (e.g., 50-chapter Hebrew/English Genesis, 21-chapter Greek/English John, 114-Surah Arabic/English
 * Qur'an, Rigveda & Upanishads, 423-verse Pali Dhammapada, Kojiki, K'iche' Popol Wuj, 81-chapter
 * Dao De Jing, Japji Sahib, Pyramid/Coffin/Book of the Dead, Ptahhotep, Acaranga Sutra, Gathas,
 * 20-book Lunyu, Gilgamesh, Heraclitus, Cicero, Maori Whakatauki/Maramataka, and 27 Nahuatl Songs).
 *
 * Enforces POTOS Covenant epistemic separation at read time via three view modes:
 *   - `BILINGUAL`: Complete chapter witness (`[SOURCE]` + `[DERIVED]` / `[INTERPRETATION]`)
 *   - `SOURCE_ONLY`: Original-language / primary script witness only (`[SOURCE]`)
 *   - `DERIVED_ONLY`: Public-domain translation & scholarly apparatus only (`[DERIVED]`)
 */
object PotosHeritageDocumentReader {

    const val OVERLAY_TAG = "potos_full_document_reader_overlay"
    private const val MAX_CACHED_DOCS = 6
    private const val MAX_IN_DOC_HITS = 400

    private val readerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "potos-doc-reader-io").apply { isDaemon = true }
    }

    private val parsedCache = ConcurrentHashMap<String, ParsedHeritageDocument>()

    enum class LayerViewMode(val label: String) {
        BILINGUAL("All [Source + Translation]"),
        SOURCE_ONLY("Original Script [SOURCE]"),
        DERIVED_ONLY("Translation [DERIVED]"),
    }

    data class DocumentSection(
        val index: Int,
        val title: String,
        val fullBody: String,
        val sourceOnlyBody: String,
        val derivedOnlyBody: String,
    ) {
        fun bodyForMode(mode: LayerViewMode): String = when (mode) {
            LayerViewMode.BILINGUAL -> fullBody
            LayerViewMode.SOURCE_ONLY -> sourceOnlyBody
            LayerViewMode.DERIVED_ONLY -> derivedOnlyBody
        }
    }

    data class ParsedHeritageDocument(
        val artifactId: String,
        val headerBlock: String,
        val totalBytes: Int,
        val totalLines: Int,
        val sections: List<DocumentSection>,
    )

    data class InDocSearchHit(
        val sectionIndex: Int,
        val sectionTitle: String,
        val occurrenceInSection: Int,
        val snippet: String,
    )

    data class CorpusSearchMatch(
        val artifactId: String,
        val sectionIndex: Int,
        val sectionTitle: String,
        val totalMatchesInDoc: Int,
        val snippet: String,
    )

    fun isOverlayOpen(activity: Activity): Boolean {
        val root = activity.findViewById<FrameLayout>(android.R.id.content) ?: return false
        return root.findViewWithTag<View>(OVERLAY_TAG) != null
    }

    fun closeOverlayIfOpen(activity: Activity): Boolean {
        val root = activity.findViewById<FrameLayout>(android.R.id.content) ?: return false
        val existing = root.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        root.removeView(existing)
        return true
    }

    fun getCachedOrParse(
        context: Context,
        record: PotosHeritageGovernance.HeritageArtifactRecord,
    ): ParsedHeritageDocument? {
        if (!PotosHeritageGovernance.hasBundledSourceDossier(record)) return null
        val cached = parsedCache[record.artifactId]
        if (cached != null) return cached
        val raw = PotosHeritageGovernance.readBundledSourceText(context, record) ?: return null
        val parsed = parseFullDocument(record.artifactId, raw)
        if (parsedCache.size >= MAX_CACHED_DOCS) {
            val firstKey = parsedCache.keys().asSequence().firstOrNull()
            if (firstKey != null) parsedCache.remove(firstKey)
        }
        parsedCache[record.artifactId] = parsed
        return parsed
    }

    fun parseFullDocument(artifactId: String, rawText: String): ParsedHeritageDocument {
        val totalBytes = rawText.toByteArray(StandardCharsets.UTF_8).size
        val lines = rawText.split('\n')
        val headerLines = ArrayList<String>()
        val rawSections = ArrayList<Pair<String, MutableList<String>>>()

        for (rawLn in lines) {
            val ln = rawLn.trimEnd('\r')
            if (ln.startsWith("## ")) {
                val secTitle = ln.removePrefix("## ").trim().ifBlank { "Section ${rawSections.size + 1}" }
                rawSections.add(secTitle to ArrayList())
            } else if (rawSections.isEmpty()) {
                headerLines.add(ln)
            } else {
                rawSections.last().second.add(ln)
            }
        }

        if (rawSections.isEmpty()) {
            val fallbackBody = rawText.trim()
            return ParsedHeritageDocument(
                artifactId = artifactId,
                headerBlock = "",
                totalBytes = totalBytes,
                totalLines = lines.size,
                sections = listOf(
                    DocumentSection(
                        index = 0,
                        title = "Complete Witness",
                        fullBody = fallbackBody,
                        sourceOnlyBody = fallbackBody,
                        derivedOnlyBody = fallbackBody,
                    )
                ),
            )
        }

        val builtSections = ArrayList<DocumentSection>(rawSections.size)
        for ((idx, pair) in rawSections.withIndex()) {
            val secTitle = pair.first
            val bodyLines = pair.second
            val headingLine = "## $secTitle"

            val fullSb = StringBuilder(headingLine.length + bodyLines.size * 48)
            if (idx == 0 && headerLines.isNotEmpty()) {
                fullSb.append(headerLines.joinToString("\n").trim()).append("\n\n")
            }
            fullSb.append(headingLine).append('\n')
            for (bl in bodyLines) {
                fullSb.append(bl).append('\n')
            }
            val fullStr = fullSb.toString().trim()

            val srcLines = ArrayList<String>()
            val derLines = ArrayList<String>()
            var activeSubLayer = when {
                secTitle.startsWith("[SOURCE]") -> 1
                secTitle.startsWith("[DERIVED]") -> 2
                else -> 0
            }

            for (bl in bodyLines) {
                val trimmed = bl.trim()
                when {
                    trimmed.startsWith("### [SOURCE]") -> {
                        activeSubLayer = 1
                        srcLines.add(bl)
                    }
                    trimmed.startsWith("### [DERIVED]") -> {
                        activeSubLayer = 2
                        derLines.add(bl)
                    }
                    trimmed.startsWith("### [INTERPRETATION]") -> {
                        activeSubLayer = 3
                        srcLines.add(bl)
                        derLines.add(bl)
                    }
                    trimmed.startsWith("[SOURCE]") -> {
                        srcLines.add(bl)
                    }
                    trimmed.startsWith("[DERIVED]") -> {
                        derLines.add(bl)
                    }
                    activeSubLayer == 1 -> {
                        srcLines.add(bl)
                    }
                    activeSubLayer == 2 -> {
                        derLines.add(bl)
                    }
                    else -> {
                        srcLines.add(bl)
                        derLines.add(bl)
                    }
                }
            }

            val hasNonBlankSrc = srcLines.any { it.isNotBlank() }
            val hasNonBlankDer = derLines.any { it.isNotBlank() }
            val srcStr = if (hasNonBlankSrc) {
                "$headingLine\n" + srcLines.joinToString("\n").trim()
            } else {
                "$headingLine\n[No separate original-script lines in this section — switch to All or Translation view to read derived apparatus.]\n\n" +
                    derLines.take(12).joinToString("\n").trim()
            }
            val derStr = if (hasNonBlankDer) {
                "$headingLine\n" + derLines.joinToString("\n").trim()
            } else {
                "$headingLine\n[Primary-language witness section — switch to All or Original Script view to read original witness.]\n\n" +
                    srcLines.take(12).joinToString("\n").trim()
            }

            builtSections.add(
                DocumentSection(
                    index = idx,
                    title = secTitle,
                    fullBody = fullStr,
                    sourceOnlyBody = srcStr.trim(),
                    derivedOnlyBody = derStr.trim(),
                )
            )
        }

        return ParsedHeritageDocument(
            artifactId = artifactId,
            headerBlock = headerLines.joinToString("\n").trim(),
            totalBytes = totalBytes,
            totalLines = lines.size,
            sections = builtSections,
        )
    }

    /**
     * Streams across all permitted bundled full documents off the UI thread so cross-library
     * full-text search finds matches inside any chapter/verse across 8+ MB of texts cleanly.
     */
    fun searchAcrossPermittedCorpus(
        context: Context,
        rawQuery: String,
    ): Map<String, CorpusSearchMatch> {
        val needle = rawQuery.trim()
        if (needle.length < 2) return emptyMap()
        val needleLower = needle.lowercase(Locale.ROOT)
        val appCtx = context.applicationContext
        val records = PotosHeritageGovernance.loadRegistry(appCtx)
        val results = LinkedHashMap<String, CorpusSearchMatch>()

        for (rec in records) {
            if (!PotosHeritageGovernance.hasBundledSourceDossier(rec)) continue
            val assetRel = rec.bundledSourceAssetPath.trim()
            if (assetRel.isEmpty()) continue

            runCatching {
                appCtx.assets.open(assetRel).use { rawStream ->
                    BufferedReader(InputStreamReader(rawStream, StandardCharsets.UTF_8), 32 * 1024).use { reader ->
                        var currentSecIdx = -1
                        var currentSecTitle = "Opening"
                        var firstHitSecIdx = 0
                        var firstHitSecTitle = "Opening"
                        var firstSnippet = ""
                        var hitCount = 0

                        var line = reader.readLine()
                        while (line != null) {
                            if (line.startsWith("## ")) {
                                currentSecIdx++
                                currentSecTitle = line.removePrefix("## ").trim().ifBlank { "Section ${currentSecIdx + 1}" }
                            }
                            val lineLower = line.lowercase(Locale.ROOT)
                            var searchPos = lineLower.indexOf(needleLower)
                            while (searchPos >= 0) {
                                hitCount++
                                if (hitCount == 1) {
                                    firstHitSecIdx = if (currentSecIdx >= 0) currentSecIdx else 0
                                    firstHitSecTitle = currentSecTitle
                                    firstSnippet = extractSnippet(line, searchPos, needle.length)
                                }
                                searchPos = lineLower.indexOf(needleLower, searchPos + needleLower.length.coerceAtLeast(1))
                            }
                            line = reader.readLine()
                        }

                        if (hitCount > 0) {
                            results[rec.artifactId] = CorpusSearchMatch(
                                artifactId = rec.artifactId,
                                sectionIndex = firstHitSecIdx,
                                sectionTitle = firstHitSecTitle,
                                totalMatchesInDoc = hitCount,
                                snippet = firstSnippet,
                            )
                        }
                    }
                }
            }
        }
        return results
    }

    fun searchInsideParsedDocument(
        doc: ParsedHeritageDocument,
        mode: LayerViewMode,
        rawQuery: String,
    ): List<InDocSearchHit> {
        val needle = rawQuery.trim()
        if (needle.isEmpty()) return emptyList()
        val needleLower = needle.lowercase(Locale.ROOT)
        val step = needleLower.length.coerceAtLeast(1)
        val hits = ArrayList<InDocSearchHit>()

        for (sec in doc.sections) {
            val body = sec.bodyForMode(mode)
            val bodyLower = body.lowercase(Locale.ROOT)
            var occ = 0
            var idx = bodyLower.indexOf(needleLower)
            while (idx >= 0) {
                hits.add(
                    InDocSearchHit(
                        sectionIndex = sec.index,
                        sectionTitle = sec.title,
                        occurrenceInSection = occ,
                        snippet = extractSnippet(body, idx, needle.length),
                    )
                )
                if (hits.size >= MAX_IN_DOC_HITS) return hits
                occ++
                idx = bodyLower.indexOf(needleLower, idx + step)
            }
        }
        return hits
    }

    private fun extractSnippet(source: String, matchStart: Int, matchLen: Int): String {
        val start = (matchStart - 48).coerceAtLeast(0)
        val end = (matchStart + matchLen + 68).coerceAtMost(source.length)
        val rawSlice = source.substring(start, end).replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < source.length) "…" else ""
        return "$prefix$rawSlice$suffix"
    }

    fun open(
        activity: Activity,
        record: PotosHeritageGovernance.HeritageArtifactRecord,
        initialQuery: String = "",
        initialSectionIndex: Int = 0,
        onOpenInFiles: ((PotosHeritageGovernance.HeritageArtifactRecord) -> Unit)? = null,
    ) {
        if (!PotosHeritageGovernance.hasBundledSourceDossier(record)) {
            Toast.makeText(
                activity,
                "Content not mirrored under ${record.consentStatus.name} protocol.",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        val contentRoot = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
        closeOverlayIfOpen(activity)

        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val sidePad = (12f * d).toInt()
        val statusRes = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusPx = if (statusRes > 0) activity.resources.getDimensionPixelSize(statusRes) else (32f * d).toInt()
        val fallbackTop = maxOf((44f * d).toInt(), statusPx + (10f * d).toInt())
        val fallbackBot = (20f * d).toInt()

        val overlay = LinearLayout(activity).apply {
            tag = OVERLAY_TAG
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            isClickable = true
            isFocusable = true
            setPadding(sidePad, fallbackTop, sidePad, fallbackBot)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            setOnApplyWindowInsetsListener { v, insets ->
                val topInset: Int
                val botInset: Int
                val leftInset: Int
                val rightInset: Int
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val sys = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                    topInset = sys.top; botInset = sys.bottom; leftInset = sys.left; rightInset = sys.right
                } else {
                    @Suppress("DEPRECATION")
                    topInset = insets.systemWindowInsetTop
                    @Suppress("DEPRECATION")
                    botInset = insets.systemWindowInsetBottom
                    @Suppress("DEPRECATION")
                    leftInset = insets.systemWindowInsetLeft
                    @Suppress("DEPRECATION")
                    rightInset = insets.systemWindowInsetRight
                }
                v.setPadding(
                    maxOf(sidePad, leftInset + (8f * d).toInt()),
                    maxOf(topInset + (8f * d).toInt(), fallbackTop),
                    maxOf(sidePad, rightInset + (8f * d).toInt()),
                    maxOf(botInset + (12f * d).toInt(), fallbackBot),
                )
                insets
            }
        }

        // 1. Top Title & Utility Bar
        val topCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.ACCENT_GOLD, 16f, 2)
            setPadding(16, 12, 16, 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, 0, 0, 8) }
        }

        val titleTv = TextView(activity).apply {
            typeface = tf
            textSize = 13.0f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            maxLines = 2
            text = record.preferredCommunityName.ifBlank { record.title }
        }
        val metaTv = TextView(activity).apply {
            typeface = tf
            textSize = 10.4f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, 3, 0, 6)
            text = "Loading unabridged full document • ${record.originalLanguage} (${record.originalScript}) • ${record.consentStatus.name}"
        }
        topCard.addView(titleTv)
        topCard.addView(metaTv)

        // Mutable reader state owned strictly by UI thread callbacks
        val docHolder = arrayOfNulls<ParsedHeritageDocument>(1)
        var activeSectionIdx = initialSectionIndex.coerceAtLeast(0)
        var activeMode = LayerViewMode.BILINGUAL
        var fontSp = 12.6f
        var activeSearchQuery = initialQuery.trim()
        var currentHits: List<InDocSearchHit> = emptyList()
        var activeHitCursor = -1

        // Forward references initialized immediately
        val bodyScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply { setMargins(0, 4, 0, 6) }
            background = SenviaUiChrome.roundedPanel(0xFF07161A.toInt(), SenviaUiChrome.BORDER_TEAL, 16f, 1)
            setPadding(18, 14, 18, 18)
        }

        val bodyTv = TextView(activity).apply {
            typeface = tf
            textSize = fontSp
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setLineSpacing(4f, 1.18f)
            setTextIsSelectable(true)
            text = "Loading unabridged textual witness from offline POTOS archive…"
        }
        bodyScroll.addView(bodyTv)

        val chapterLabelTv = TextView(activity).apply {
            typeface = tf
            textSize = 11.2f
            gravity = Gravity.CENTER
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(12, 8, 12, 8)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = "Section — / —"
        }

        val searchCountTv = TextView(activity).apply {
            typeface = tf
            textSize = 10.5f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(8, 0, 8, 0)
            text = "0 hits"
        }

        val modeBilingualBtn = readerPill(activity, tf, LayerViewMode.BILINGUAL.label, SenviaUiChrome.ACCENT_GOLD)
        val modeSourceBtn = readerPill(activity, tf, LayerViewMode.SOURCE_ONLY.label, SenviaUiChrome.BORDER_TEAL)
        val modeDerivedBtn = readerPill(activity, tf, LayerViewMode.DERIVED_ONLY.label, SenviaUiChrome.BORDER_TEAL)

        fun updateModePillStyles() {
            modeBilingualBtn.background = SenviaUiChrome.roundedPanel(
                if (activeMode == LayerViewMode.BILINGUAL) 0xFF193C44.toInt() else 0xFF0A1D22.toInt(),
                if (activeMode == LayerViewMode.BILINGUAL) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                13f,
                if (activeMode == LayerViewMode.BILINGUAL) 2 else 1,
            )
            modeSourceBtn.background = SenviaUiChrome.roundedPanel(
                if (activeMode == LayerViewMode.SOURCE_ONLY) 0xFF193C44.toInt() else 0xFF0A1D22.toInt(),
                if (activeMode == LayerViewMode.SOURCE_ONLY) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                13f,
                if (activeMode == LayerViewMode.SOURCE_ONLY) 2 else 1,
            )
            modeDerivedBtn.background = SenviaUiChrome.roundedPanel(
                if (activeMode == LayerViewMode.DERIVED_ONLY) 0xFF193C44.toInt() else 0xFF0A1D22.toInt(),
                if (activeMode == LayerViewMode.DERIVED_ONLY) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                13f,
                if (activeMode == LayerViewMode.DERIVED_ONLY) 2 else 1,
            )
        }

        fun renderCurrentSection(scrollToActiveHit: Boolean = false) {
            val doc = docHolder[0] ?: return
            if (doc.sections.isEmpty()) return
            activeSectionIdx = activeSectionIdx.coerceIn(0, doc.sections.size - 1)
            val sec = doc.sections[activeSectionIdx]
            val rawSectionText = sec.bodyForMode(activeMode)

            bodyTv.textSize = fontSp
            val dirMode = if (record.isRtlScript && activeMode == LayerViewMode.SOURCE_ONLY) {
                View.TEXT_DIRECTION_RTL
            } else {
                View.TEXT_DIRECTION_FIRST_STRONG_LTR
            }
            bodyTv.setTextDirection(dirMode)

            chapterLabelTv.text = "[${activeSectionIdx + 1}/${doc.sections.size}] ${sec.title}"
            updateModePillStyles()

            val needle = activeSearchQuery.trim()
            if (needle.isEmpty()) {
                bodyTv.text = rawSectionText
                searchCountTv.text = "${doc.sections.size} ch"
                if (!scrollToActiveHit) {
                    bodyScroll.scrollTo(0, 0)
                }
                return
            }

            val spannable = SpannableStringBuilder(rawSectionText)
            val lowerBody = rawSectionText.lowercase(Locale.ROOT)
            val lowerNeedle = needle.lowercase(Locale.ROOT)
            val step = lowerNeedle.length.coerceAtLeast(1)
            val activeHit = currentHits.getOrNull(activeHitCursor)
            val targetOcc = if (activeHit != null && activeHit.sectionIndex == activeSectionIdx) {
                activeHit.occurrenceInSection
            } else {
                -1
            }

            var occ = 0
            var focusCharOffset = -1
            var pos = lowerBody.indexOf(lowerNeedle)
            while (pos >= 0) {
                val endPos = (pos + needle.length).coerceAtMost(spannable.length)
                val isFocused = (occ == targetOcc) || (targetOcc < 0 && occ == 0)
                val bgColor = if (isFocused) 0xAA63D5D8.toInt() else 0x66D9C598
                spannable.setSpan(BackgroundColorSpan(bgColor), pos, endPos, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                spannable.setSpan(
                    ForegroundColorSpan(0xFFFFFFFF.toInt()),
                    pos,
                    endPos,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                if (isFocused && focusCharOffset < 0) {
                    focusCharOffset = pos
                }
                occ++
                pos = lowerBody.indexOf(lowerNeedle, pos + step)
            }
            bodyTv.text = spannable

            if (currentHits.isEmpty()) {
                searchCountTv.text = "0 hits"
            } else {
                val shownIdx = if (activeHitCursor >= 0) activeHitCursor + 1 else 1
                searchCountTv.text = "$shownIdx/${currentHits.size}"
            }

            if (scrollToActiveHit && focusCharOffset >= 0) {
                val targetChar = focusCharOffset
                bodyTv.post {
                    val layout = bodyTv.layout ?: return@post
                    val lineNum = layout.getLineForOffset(targetChar.coerceAtMost(spannable.length))
                    val lineTop = (layout.getLineTop(lineNum) - 64).coerceAtLeast(0)
                    bodyScroll.smoothScrollTo(0, lineTop)
                }
            } else if (!scrollToActiveHit) {
                bodyScroll.scrollTo(0, 0)
            }
        }

        fun showTableOfContentsDialog() {
            val doc = docHolder[0] ?: return
            val labels = Array(doc.sections.size) { i ->
                val marker = if (i == activeSectionIdx) "▶ " else "   "
                "$marker[${i + 1}/${doc.sections.size}] ${doc.sections[i].title}"
            }
            SenviaSafeUi.showDialogSafely(activity) { b ->
                b.setTitle("Table of Contents (${doc.sections.size} Sections)")
                    .setItems(labels) { _, which ->
                        activeSectionIdx = which
                        renderCurrentSection(scrollToActiveHit = false)
                    }
                    .setNegativeButton("Close", null)
            }
        }

        fun showSearchHitsPickerDialog() {
            if (currentHits.isEmpty()) {
                Toast.makeText(activity, "No matches in current view mode.", Toast.LENGTH_SHORT).show()
                return
            }
            val labels = Array(currentHits.size) { i ->
                val h = currentHits[i]
                "[${i + 1}] ${h.sectionTitle}\n${h.snippet}"
            }
            SenviaSafeUi.showDialogSafely(activity) { b ->
                b.setTitle("Matches for \"$activeSearchQuery\" (${currentHits.size})")
                    .setItems(labels) { _, which ->
                        activeHitCursor = which
                        activeSectionIdx = currentHits[which].sectionIndex
                        renderCurrentSection(scrollToActiveHit = true)
                    }
                    .setNegativeButton("Close", null)
            }
        }

        fun runInDocumentSearch(queryText: String, jumpToFirst: Boolean) {
            val doc = docHolder[0] ?: return
            activeSearchQuery = queryText.trim()
            if (activeSearchQuery.isEmpty()) {
                currentHits = emptyList()
                activeHitCursor = -1
                renderCurrentSection(scrollToActiveHit = false)
                return
            }
            currentHits = searchInsideParsedDocument(doc, activeMode, activeSearchQuery)
            if (currentHits.isEmpty()) {
                activeHitCursor = -1
                renderCurrentSection(scrollToActiveHit = false)
                Toast.makeText(activity, "No matches found for \"$activeSearchQuery\"", Toast.LENGTH_SHORT).show()
            } else {
                if (jumpToFirst) {
                    val inCurrent = currentHits.indexOfFirst { it.sectionIndex == activeSectionIdx }
                    activeHitCursor = if (inCurrent >= 0) inCurrent else 0
                    activeSectionIdx = currentHits[activeHitCursor].sectionIndex
                } else {
                    activeHitCursor = activeHitCursor.coerceIn(0, currentHits.size - 1)
                }
                renderCurrentSection(scrollToActiveHit = true)
            }
        }

        // Top utility button strip
        val utilScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val utilRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }

        val tocBtn = readerPill(activity, tf, "TOC (Chapters)", SenviaUiChrome.ACCENT_GOLD) {
            showTableOfContentsDialog()
        }
        val copySecBtn = readerPill(activity, tf, "Copy Chapter", SenviaUiChrome.PRIMARY_CYAN) {
            val doc = docHolder[0] ?: return@readerPill
            val sec = doc.sections.getOrNull(activeSectionIdx) ?: return@readerPill
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("potos_heritage_chapter", sec.bodyForMode(activeMode)))
            Toast.makeText(activity, "Copied \"${sec.title}\" to clipboard", Toast.LENGTH_SHORT).show()
        }
        val filesBtn = readerPill(activity, tf, "Open in Files", SenviaUiChrome.PRIMARY_CYAN) {
            onOpenInFiles?.invoke(record)
        }
        val fontDecBtn = readerPill(activity, tf, "A-", SenviaUiChrome.BORDER_TEAL) {
            fontSp = (fontSp - 1.2f).coerceAtLeast(9.8f)
            renderCurrentSection(scrollToActiveHit = false)
        }
        val fontIncBtn = readerPill(activity, tf, "A+", SenviaUiChrome.BORDER_TEAL) {
            fontSp = (fontSp + 1.2f).coerceAtMost(22.0f)
            renderCurrentSection(scrollToActiveHit = false)
        }
        val closeBtn = readerPill(activity, tf, "✕ Close", Color.parseColor("#E35368")) {
            closeOverlayIfOpen(activity)
        }

        utilRow.addView(tocBtn)
        utilRow.addView(copySecBtn)
        if (onOpenInFiles != null) {
            utilRow.addView(filesBtn)
        }
        utilRow.addView(fontDecBtn)
        utilRow.addView(fontIncBtn)
        utilRow.addView(closeBtn)
        utilScroll.addView(utilRow)
        topCard.addView(utilScroll)

        // 2. Epistemic Layer Filter Strip
        val modeScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 6, 0, 2)
        }
        val modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        modeBilingualBtn.setOnClickListener {
            activeMode = LayerViewMode.BILINGUAL
            if (activeSearchQuery.isNotEmpty()) runInDocumentSearch(activeSearchQuery, jumpToFirst = false)
            else renderCurrentSection(scrollToActiveHit = false)
        }
        modeSourceBtn.setOnClickListener {
            activeMode = LayerViewMode.SOURCE_ONLY
            if (activeSearchQuery.isNotEmpty()) runInDocumentSearch(activeSearchQuery, jumpToFirst = false)
            else renderCurrentSection(scrollToActiveHit = false)
        }
        modeDerivedBtn.setOnClickListener {
            activeMode = LayerViewMode.DERIVED_ONLY
            if (activeSearchQuery.isNotEmpty()) runInDocumentSearch(activeSearchQuery, jumpToFirst = false)
            else renderCurrentSection(scrollToActiveHit = false)
        }
        modeRow.addView(modeBilingualBtn)
        modeRow.addView(modeSourceBtn)
        modeRow.addView(modeDerivedBtn)
        modeScroll.addView(modeRow)
        topCard.addView(modeScroll)
        overlay.addView(topCard)

        // 3. Live Full-Document Search Bar
        val searchBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF0B1F24.toInt(), SenviaUiChrome.PRIMARY_CYAN, 14f, 1)
            setPadding(12, 6, 12, 6)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, 0, 0, 4) }
        }

        val searchInput = EditText(activity).apply {
            typeface = tf
            textSize = 11.8f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            hint = "Search full document (any script or translation)…"
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setBackgroundColor(Color.TRANSPARENT)
            setText(activeSearchQuery)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnEditorActionListener { _, actionId, event ->
                val isEnter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || isEnter) {
                    runInDocumentSearch(text?.toString().orEmpty(), jumpToFirst = true)
                    true
                } else {
                    false
                }
            }
        }

        val findBtn = readerPill(activity, tf, "Find", SenviaUiChrome.PRIMARY_CYAN) {
            runInDocumentSearch(searchInput.text?.toString().orEmpty(), jumpToFirst = true)
        }
        val prevHitBtn = readerPill(activity, tf, "▲", SenviaUiChrome.BORDER_TEAL) {
            if (currentHits.isEmpty()) {
                runInDocumentSearch(searchInput.text?.toString().orEmpty(), jumpToFirst = true)
            } else {
                activeHitCursor = if (activeHitCursor <= 0) currentHits.size - 1 else activeHitCursor - 1
                activeSectionIdx = currentHits[activeHitCursor].sectionIndex
                renderCurrentSection(scrollToActiveHit = true)
            }
        }
        val nextHitBtn = readerPill(activity, tf, "▼", SenviaUiChrome.BORDER_TEAL) {
            if (currentHits.isEmpty()) {
                runInDocumentSearch(searchInput.text?.toString().orEmpty(), jumpToFirst = true)
            } else {
                activeHitCursor = (activeHitCursor + 1) % currentHits.size
                activeSectionIdx = currentHits[activeHitCursor].sectionIndex
                renderCurrentSection(scrollToActiveHit = true)
            }
        }
        searchCountTv.setOnClickListener { showSearchHitsPickerDialog() }

        searchBar.addView(searchInput)
        searchBar.addView(searchCountTv)
        searchBar.addView(findBtn)
        searchBar.addView(prevHitBtn)
        searchBar.addView(nextHitBtn)
        overlay.addView(searchBar)

        // 4. Scrollable Chapter Body
        overlay.addView(bodyScroll)

        // 5. Bottom Chapter Pagination Bar
        val bottomNav = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 14f, 1)
            setPadding(12, 8, 12, 8)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val prevChBtn = readerPill(activity, tf, "◄ Prev", SenviaUiChrome.PRIMARY_CYAN) {
            val doc = docHolder[0] ?: return@readerPill
            if (activeSectionIdx > 0) {
                activeSectionIdx--
                renderCurrentSection(scrollToActiveHit = false)
            } else {
                Toast.makeText(activity, "At first section of ${doc.sections.size}", Toast.LENGTH_SHORT).show()
            }
        }
        chapterLabelTv.setOnClickListener { showTableOfContentsDialog() }
        val nextChBtn = readerPill(activity, tf, "Next ►", SenviaUiChrome.PRIMARY_CYAN) {
            val doc = docHolder[0] ?: return@readerPill
            if (activeSectionIdx + 1 < doc.sections.size) {
                activeSectionIdx++
                renderCurrentSection(scrollToActiveHit = false)
            } else {
                Toast.makeText(activity, "At final section (${doc.sections.size}/${doc.sections.size})", Toast.LENGTH_SHORT).show()
            }
        }
        bottomNav.addView(prevChBtn)
        bottomNav.addView(chapterLabelTv)
        bottomNav.addView(nextChBtn)
        overlay.addView(bottomNav)

        contentRoot.addView(overlay)

        // Parse off UI thread so multi-megabyte documents open instantaneously without frame drops
        val appCtx = activity.applicationContext
        readerExecutor.execute {
            val parsed = getCachedOrParse(appCtx, record)
            SenviaSafeUi.runOnUiIfAlive(activity, "PotosHeritageDocumentReader#loaded") {
                if (parsed == null) {
                    bodyTv.text = "Unable to load bundled full document (${record.bundledSourceAssetPath})."
                    return@runOnUiIfAlive
                }
                docHolder[0] = parsed
                val kb = (parsed.totalBytes + 1023) / 1024
                metaTv.text = "${parsed.sections.size} sections • ${kb} KB (${parsed.totalLines} lines) • ${record.originalLanguage} (${record.originalScript}) • ${record.consentStatus.name}"
                tocBtn.text = "TOC (${parsed.sections.size})"
                activeSectionIdx = initialSectionIndex.coerceIn(0, (parsed.sections.size - 1).coerceAtLeast(0))
                if (activeSearchQuery.isNotEmpty()) {
                    runInDocumentSearch(activeSearchQuery, jumpToFirst = true)
                } else {
                    renderCurrentSection(scrollToActiveHit = false)
                }
            }
        }
    }

    private fun readerPill(
        context: Context,
        tf: Typeface,
        label: String,
        strokeColor: Int,
        onClick: (() -> Unit)? = null,
    ): TextView = TextView(context).apply {
        typeface = tf
        textSize = 10.8f
        text = label
        setTextColor(SenviaUiChrome.TEXT_ICE)
        background = SenviaUiChrome.roundedPanel(0xFF0A1D22.toInt(), strokeColor, 13f, 1)
        setPadding(18, 9, 18, 9)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { setMargins(0, 0, 8, 0) }
        if (onClick != null) {
            setOnClickListener { onClick() }
        }
    }
}
