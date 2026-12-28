package com.senvia.workspace.grove

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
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
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Full-Screen Interactive Canonical Locus, Parallel Variant, Native Canvas SVG,
 * Axiomatic Dependency Graph & Tap-to-Parse Morphological Lexicon Reader Overlay.
 */
object GroveLocusReaderOverlay {

    const val OVERLAY_TAG = "grove_canonical_locus_reader_overlay"

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "grove-locus-reader-io").apply { isDaemon = true }
    }

    fun closeOverlayIfOpen(activity: Activity): Boolean {
        val content = activity.window?.decorView?.findViewById<FrameLayout>(android.R.id.content) ?: return false
        val existing = content.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        content.removeView(existing)
        return true
    }

    fun openNode(activity: Activity, initialNodeId: Long) {
        val content = activity.window?.decorView?.findViewById<FrameLayout>(android.R.id.content) ?: return
        content.findViewWithTag<View>(OVERLAY_TAG)?.let { content.removeView(it) }

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(activity)
        val sidePad = (12f * d).roundToInt()
        val statusRes = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusPx = if (statusRes > 0) activity.resources.getDimensionPixelSize(statusRes) else (32f * d).roundToInt()
        val fallbackTop = maxOf((44f * d).roundToInt(), statusPx + (10f * d).roundToInt())
        val fallbackBot = (20f * d).roundToInt()

        val overlayRoot = LinearLayout(activity).apply {
            tag = OVERLAY_TAG
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(sidePad, fallbackTop, sidePad, fallbackBot)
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
                    maxOf(sidePad, leftInset + (8f * d).roundToInt()),
                    maxOf(topInset + (8f * d).roundToInt(), fallbackTop),
                    maxOf(sidePad, rightInset + (8f * d).roundToInt()),
                    maxOf(botInset + (12f * d).roundToInt(), fallbackBot),
                )
                insets
            }
        }

        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (8 * d).roundToInt())
        }
        val titleTv = TextView(activity).apply {
            typeface = tf
            textSize = 12.2f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Loading Locus…"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(titleTv)

        fun navPill(lbl: String, strokeCol: Int, onClick: () -> Unit): Button = Button(activity).apply {
            text = lbl
            typeface = tf
            textSize = 10.2f
            isAllCaps = false
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            setPadding((10 * d).roundToInt(), (5 * d).roundToInt(), (10 * d).roundToInt(), (5 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, strokeCol, 10f * d, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = (5 * d).roundToInt()
            }
            setOnClickListener { onClick() }
        }

        topBar.addView(navPill("✕ Close", SenviaUiChrome.BORDER_TEAL) {
            closeOverlayIfOpen(activity)
        })
        overlayRoot.addView(topBar)

        val navRowScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, (8 * d).roundToInt())
        }
        val navRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        navRowScroll.addView(navRow)
        overlayRoot.addView(navRowScroll)

        // Inline Morphological Lexicon Parse Inspector Card (updates instantaneously on word tap)
        val parseInspectorCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = SenviaUiChrome.roundedPanel(0xF00A2228.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f * d, 2)
            setPadding((11 * d).roundToInt(), (8 * d).roundToInt(), (11 * d).roundToInt(), (8 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        overlayRoot.addView(parseInspectorCard)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val bodyCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(bodyCol)
        overlayRoot.addView(scroll)

        content.addView(
            overlayRoot,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        fun renderParseHitsIntoInspector(langCode: String, tappedWord: String, hits: List<GroveLocusRepository.LexiconParseHit>, queryingWeb: Boolean) {
            parseInspectorCard.removeAllViews()
            parseInspectorCard.visibility = View.VISIBLE

            val hdrRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            hdrRow.addView(TextView(activity).apply {
                typeface = tf
                textSize = 11.2f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                val bare = GroveLocusRepository.stripDiacritics(tappedWord)
                text = "LEXICON & OPEN DICTIONARY // \"$tappedWord\" (bare: $bare • $langCode)"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            hdrRow.addView(navPill("🌐 Wiktionary", SenviaUiChrome.PRIMARY_CYAN) {
                Toast.makeText(activity, "Querying Wiktionary / Free Dictionary (CC BY-SA)…", Toast.LENGTH_SHORT).show()
                worker.execute {
                    val webHits = GroveLocusRepository.lookupOpenDictionaryAndCache(activity, tappedWord, langCode)
                    val merged = if (webHits.isNotEmpty()) webHits else hits
                    SenviaSafeUi.runOnUiIfAlive(activity, "GroveLocusReaderOverlay#manualOpenDict") {
                        renderParseHitsIntoInspector(langCode, tappedWord, merged, queryingWeb = false)
                    }
                }
            })
            hdrRow.addView(navPill("Hide", SenviaUiChrome.BORDER_TEAL) {
                parseInspectorCard.visibility = View.GONE
            })
            parseInspectorCard.addView(hdrRow)

            if (hits.isEmpty()) {
                parseInspectorCard.addView(TextView(activity).apply {
                    typeface = tf
                    textSize = 10.6f
                    setTextColor(if (queryingWeb) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.MUTED_SLATE)
                    setPadding(0, (4 * d).roundToInt(), 0, 0)
                    text = if (queryingWeb) {
                        "Querying open-license dictionaries (Wiktionary / Free Dictionary API CC BY-SA 4.0) for \"$tappedWord\"…"
                    } else {
                        "Offline — \"$tappedWord\" is not yet cached in cortex.db. Connect to query Wiktionary / Free Dictionary API (CC BY-SA 4.0) or tap [+ Offline Translate (MT)]."
                    }
                })
            } else {
                for (hit in hits) {
                    val procSuffix = hit.procliticNote?.let { " [$it]" }.orEmpty()
                    parseInspectorCard.addView(TextView(activity).apply {
                        typeface = tf
                        textSize = 11.4f
                        setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                        setPadding(0, (5 * d).roundToInt(), 0, 0)
                        text = "${hit.lemma} (${hit.posTag} • ${hit.morphCode})$procSuffix — ${hit.shortGloss}"
                    })
                    parseInspectorCard.addView(TextView(activity).apply {
                        typeface = tf
                        textSize = 10.5f
                        setTextColor(android.graphics.Color.parseColor("#34D399"))
                        setPadding(0, (2 * d).roundToInt(), 0, (2 * d).roundToInt())
                        text = "🔊 Phonetic: ${hit.phoneticSpelling}"
                    })
                    parseInspectorCard.addView(TextView(activity).apply {
                        typeface = tf
                        textSize = 10.3f
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                        setPadding(0, (1 * d).roundToInt(), 0, (4 * d).roundToInt())
                        val rootPart = hit.rootForm?.let { "Root/Stem: $it • " }.orEmpty()
                        text = "${rootPart}Source: ${hit.sourceDict}\n${hit.fullEntry}"
                    })
                }
            }
        }

        fun showLexiconParseCard(langCode: String, tappedWord: String) {
            worker.execute {
                val localHits = GroveLocusRepository.parseTokenMorphology(activity, langCode, tappedWord)
                if (localHits.isNotEmpty()) {
                    SenviaSafeUi.runOnUiIfAlive(activity, "GroveLocusReaderOverlay#showLexiconParseCardLocal") {
                        renderParseHitsIntoInspector(langCode, tappedWord, localHits, queryingWeb = false)
                    }
                } else {
                    SenviaSafeUi.runOnUiIfAlive(activity, "GroveLocusReaderOverlay#showLexiconParseCardLoading") {
                        renderParseHitsIntoInspector(langCode, tappedWord, emptyList(), queryingWeb = true)
                    }
                    val openHits = GroveLocusRepository.lookupOpenDictionaryAndCache(activity, tappedWord, langCode)
                    SenviaSafeUi.runOnUiIfAlive(activity, "GroveLocusReaderOverlay#showLexiconParseCardOpen") {
                        renderParseHitsIntoInspector(langCode, tappedWord, openHits, queryingWeb = false)
                    }
                }
            }
        }

        fun renderNode(targetNodeId: Long) {
            parseInspectorCard.visibility = View.GONE
            worker.execute {
                val bundle = GroveLocusRepository.loadNodeBundle(activity, targetNodeId)
                SenviaSafeUi.runOnUiIfAlive(activity, "GroveLocusReaderOverlay#renderNode") {
                    if (bundle == null) {
                        Toast.makeText(activity, "Locus not found", Toast.LENGTH_SHORT).show()
                        return@runOnUiIfAlive
                    }
                    titleTv.text = "${bundle.work.canonicalTitle}\n${bundle.node.shortRef} • ${bundle.node.locusPath}"
                    navRow.removeAllViews()
                    bodyCol.removeAllViews()

                    bundle.prevNodeId?.let { pid ->
                        navRow.addView(navPill("← Prev", SenviaUiChrome.PRIMARY_CYAN) { renderNode(pid) })
                    }
                    navRow.addView(navPill("Loci (${bundle.work.nodeCount})", SenviaUiChrome.BORDER_TEAL) {
                        showWorkLocusJumpDialog(activity, bundle.work.workId, bundle.work.canonicalTitle) { pickedId ->
                            renderNode(pickedId)
                        }
                    })
                    bundle.nextNodeId?.let { nid ->
                        navRow.addView(navPill("Next →", SenviaUiChrome.PRIMARY_CYAN) { renderNode(nid) })
                    }
                    navRow.addView(navPill("+ Offline Translate (MT)", SenviaUiChrome.ACCENT_GOLD) {
                        showOfflineTranslateDialog(activity, bundle.node.nodeId) {
                            renderNode(bundle.node.nodeId)
                        }
                    })
                    navRow.addView(navPill("+ User Note", SenviaUiChrome.BORDER_TEAL) {
                        showUserForkNoteDialog(activity, bundle.node.nodeId) {
                            renderNode(bundle.node.nodeId)
                        }
                    })

                    // 1. Metadata & License Provenance Strip
                    val eraStr = bundle.work.eraYear?.let { yr -> if (yr < 0) "${-yr} BCE" else "$yr CE" } ?: ""
                    bodyCol.addView(TextView(activity).apply {
                        typeface = tf
                        textSize = 10.2f
                        setTextColor(SenviaUiChrome.MUTED_SLATE)
                        setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), (6 * d).roundToInt())
                        text = "${bundle.work.author} ($eraStr) • Domain: ${bundle.work.domainCode} • License: ${bundle.work.licenseTag}\n${bundle.work.licenseNotes}"
                    })

                    // 1b. Always-visible Quick Offline Translate & Dictionary Parse Strip
                    val quickTransCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(0xE8081C21.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f * d, 1)
                        setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (10 * d).roundToInt()
                        }
                    }
                    quickTransCard.addView(TextView(activity).apply {
                        typeface = tf
                        textSize = 10.1f
                        setTextColor(SenviaUiChrome.ACCENT_GOLD)
                        text = "OFFLINE TRANSLATE & DICTIONARY // Tap any primary-script word below to parse, or generate [INTERNAL_MT]:"
                    })
                    val qtScroll = HorizontalScrollView(activity).apply {
                        isHorizontalScrollBarEnabled = false
                        setPadding(0, (5 * d).roundToInt(), 0, 0)
                    }
                    val qtRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    for ((tgtIso, tgtNllb) in GroveLocusRepository.NLLB_TARGET_OPTIONS.take(6)) {
                        qtRow.addView(navPill("Translate -> ${tgtIso.uppercase(Locale.US)}", SenviaUiChrome.PRIMARY_CYAN) {
                            Toast.makeText(activity, "Synthesizing offline $tgtNllb translation…", Toast.LENGTH_SHORT).show()
                            worker.execute {
                                val saved = GroveLocusRepository.generateAndCacheOfflineTranslation(
                                    context = activity,
                                    nodeId = bundle.node.nodeId,
                                    targetLangCode = tgtIso,
                                    targetNllbCode = tgtNllb,
                                )
                                SenviaSafeUi.runOnUiIfAlive(activity, "GroveLocusReaderOverlay#quickTranslate") {
                                    if (saved != null) {
                                        Toast.makeText(activity, "Saved [${saved.provenance}] (${tgtIso.uppercase(Locale.US)}) to cortex.db", Toast.LENGTH_SHORT).show()
                                        renderNode(bundle.node.nodeId)
                                    }
                                }
                            }
                        })
                    }
                    qtScroll.addView(qtRow)
                    quickTransCard.addView(qtScroll)
                    bodyCol.addView(quickTransCard)

                    // 2. Vector SVG Figures (if present on this locus, e.g. Euclid I.47, Newton Prism, Einstein Light-Cone)
                    for (fig in bundle.figures) {
                        val figCard = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.PRIMARY_CYAN, 14f * d, 1)
                            setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (10 * d).roundToInt())
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = (10 * d).roundToInt()
                            }
                        }
                        figCard.addView(TextView(activity).apply {
                            typeface = tf
                            textSize = 10.4f
                            setTextColor(SenviaUiChrome.ACCENT_GOLD)
                            setPadding(0, 0, 0, (6 * d).roundToInt())
                            text = "VECTOR FIGURE // ${fig.caption}"
                        })
                        val svgView = GroveSvgCanvasView(activity).apply {
                            setSvgPayload(fig.svgPayload)
                        }
                        figCard.addView(svgView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                        bodyCol.addView(figCard)
                    }

                    // 3. Axiomatic Dependency & Cross-Reference Graph Edges (DEPENDS_ON, CITES_VERSE, PARALLEL_PASSAGE)
                    if (bundle.edges.isNotEmpty()) {
                        val edgeCard = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            background = SenviaUiChrome.roundedPanel(0xDD07181D.toInt(), SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
                            setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = (10 * d).roundToInt()
                            }
                        }
                        edgeCard.addView(TextView(activity).apply {
                            typeface = tf
                            textSize = 10.2f
                            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                            text = "AXIOMATIC DEPENDENCY & CROSS-REFERENCE GRAPH (${bundle.edges.size}) — Tap to Jump"
                        })
                        val edgeScroll = HorizontalScrollView(activity).apply {
                            isHorizontalScrollBarEnabled = false
                            setPadding(0, (5 * d).roundToInt(), 0, 0)
                        }
                        val edgeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                        for (edge in bundle.edges) {
                            val dirArrow = if (edge.isOutgoing) "${edge.edgeType} →" else "← ${edge.edgeType} by"
                            val chipCol = if (edge.isOutgoing) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN
                            edgeRow.addView(navPill("$dirArrow ${edge.peerShortRef}", chipCol) {
                                renderNode(edge.peerNodeId)
                            })
                        }
                        edgeScroll.addView(edgeRow)
                        edgeCard.addView(edgeScroll)
                        bodyCol.addView(edgeCard)
                    }

                    // 4. Parallel Language & Edition Variant Cards (Tap-to-Parse enabled on non-English / Primary texts!)
                    for (variant in bundle.variants) {
                        val isPrimary = variant.provenance == "PRIMARY"
                        val strokeCol = when (variant.provenance) {
                            "PRIMARY" -> SenviaUiChrome.ACCENT_GOLD
                            "HUMAN_TRANS" -> SenviaUiChrome.PRIMARY_CYAN
                            "INTERNAL_MT" -> Color.parseColor("#22C55E")
                            else -> SenviaUiChrome.BORDER_TEAL
                        }
                        val vCard = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, strokeCol, 14f * d, 1)
                            setPadding((12 * d).roundToInt(), (10 * d).roundToInt(), (12 * d).roundToInt(), (12 * d).roundToInt())
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = (10 * d).roundToInt()
                            }
                        }

                        val hdr = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                        }
                        val tapHint = if (isPrimary && variant.langCode in setOf("grc", "heb", "arc", "lat", "deu", "zho")) {
                            " • TAP ANY WORD TO PARSE"
                        } else ""
                        hdr.addView(TextView(activity).apply {
                            typeface = tf
                            textSize = 10.2f
                            setTextColor(strokeCol)
                            text = "[${variant.provenance}] ${variant.langCode.uppercase(Locale.US)} (${variant.nllbCode}) • ${variant.editionCode}$tapHint"
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        hdr.addView(navPill("Copy", SenviaUiChrome.BORDER_TEAL) {
                            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText(bundle.node.shortRef, variant.bodyText))
                            Toast.makeText(activity, "Copied ${bundle.node.shortRef} (${variant.langCode})", Toast.LENGTH_SHORT).show()
                        })
                        vCard.addView(hdr)

                        val isRtl = variant.langCode == "heb" || variant.langCode == "arc" || variant.langCode == "ara"
                        val tappableLexicon = variant.langCode in setOf("grc", "heb", "arc", "lat", "deu", "zho", "eng")
                        val bodyTv = TextView(activity).apply {
                            typeface = tf
                            textSize = if (isRtl || variant.langCode == "grc" || variant.langCode == "zho") 14.4f else 13.0f
                            setLineSpacing(4f * d, 1.14f)
                            setTextColor(SenviaUiChrome.TEXT_ICE)
                            setPadding(0, (8 * d).roundToInt(), 0, 0)
                            if (isRtl) {
                                this.textDirection = View.TEXT_DIRECTION_ANY_RTL
                                gravity = Gravity.RIGHT
                            }
                            if (tappableLexicon) {
                                this.movementMethod = LinkMovementMethod.getInstance()
                                this.highlightColor = 0x4463D5D8
                                text = buildTappableLexiconSpannable(variant.langCode, variant.bodyText) { tok ->
                                    showLexiconParseCard(variant.langCode, tok)
                                }
                            } else {
                                setTextIsSelectable(true)
                                text = variant.bodyText
                            }
                        }
                        vCard.addView(bodyTv)
                        bodyCol.addView(vCard)
                    }

                    scroll.scrollTo(0, 0)
                }
            }
        }

        renderNode(initialNodeId)
    }

    private fun buildTappableLexiconSpannable(
        langCode: String,
        rawText: String,
        onWordTapped: (String) -> Unit,
    ): SpannableStringBuilder {
        val ssb = SpannableStringBuilder(rawText)
        if (langCode == "zho") {
            var i = 0
            while (i < rawText.length) {
                val ch = rawText[i]
                if (ch.isLetter()) {
                    val end = (i + 2).coerceAtMost(rawText.length)
                    val pairCandidate = rawText.substring(i, end)
                    val spanLen = if (pairCandidate.length == 2 && pairCandidate.all { it.isLetter() }) 1 else 1
                    val tok = rawText.substring(i, i + spanLen)
                    val bigram = if (i + 2 <= rawText.length && rawText.substring(i, i + 2).all { it.isLetter() }) {
                        rawText.substring(i, i + 2)
                    } else tok
                    ssb.setSpan(
                        object : ClickableSpan() {
                            override fun onClick(widget: View) {
                                onWordTapped(bigram)
                            }
                            override fun updateDrawState(ds: TextPaint) {
                                ds.isUnderlineText = false
                                ds.color = SenviaUiChrome.TEXT_ICE
                            }
                        },
                        i,
                        i + 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                i++
            }
            return ssb
        }

        var idx = 0
        val n = rawText.length
        while (idx < n) {
            while (idx < n && rawText[idx].isWhitespace()) idx++
            val start = idx
            while (idx < n && !rawText[idx].isWhitespace()) idx++
            val end = idx
            if (end > start) {
                val token = rawText.substring(start, end)
                ssb.setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) {
                            onWordTapped(token)
                        }
                        override fun updateDrawState(ds: TextPaint) {
                            ds.isUnderlineText = false
                            ds.color = SenviaUiChrome.TEXT_ICE
                        }
                    },
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
        return ssb
    }

    private fun showWorkLocusJumpDialog(
        activity: Activity,
        workId: String,
        workTitle: String,
        onPicked: (Long) -> Unit,
    ) {
        worker.execute {
            val nodes = GroveLocusRepository.listWorkReadableNodes(activity, workId, limit = 300)
            SenviaSafeUi.runOnUiIfAlive(activity, "GroveLocusReaderOverlay#showWorkLocusJumpDialog") {
                if (nodes.isEmpty()) return@runOnUiIfAlive
                val labels = nodes.map { nd ->
                    val figBadge = if (nd.hasFigure) " [SVG]" else ""
                    "${nd.shortRef} (${nd.nodeKind})$figBadge"
                }.toTypedArray()
                SenviaSafeUi.showDialogSafely(activity) { b ->
                    b.setTitle("Jump to Locus — $workTitle")
                        .setItems(labels) { _, which ->
                            nodes.getOrNull(which)?.let { onPicked(it.nodeId) }
                        }
                        .setNegativeButton("Cancel", null)
                }
            }
        }
    }

    private fun showOfflineTranslateDialog(
        activity: Activity,
        nodeId: Long,
        onCompleted: () -> Unit,
    ) {
        val opts = GroveLocusRepository.NLLB_TARGET_OPTIONS
        val labels = opts.map { (iso, nllb) ->
            "Translate -> ${iso.uppercase(Locale.US)} ($nllb) [INTERNAL_MT]"
        }.toTypedArray()
        SenviaSafeUi.showDialogSafely(activity) { b ->
            b.setTitle("Offline Translation & Lexicon Bridge")
                .setItems(labels) { _, which ->
                    val (tgtIso, tgtNllb) = opts[which]
                    Toast.makeText(activity, "Synthesizing offline $tgtNllb variant…", Toast.LENGTH_SHORT).show()
                    worker.execute {
                        val saved = GroveLocusRepository.generateAndCacheOfflineTranslation(
                            context = activity,
                            nodeId = nodeId,
                            targetLangCode = tgtIso,
                            targetNllbCode = tgtNllb,
                        )
                        SenviaSafeUi.runOnUiIfAlive(activity, "GroveLocusReaderOverlay#offlineTranslateDone") {
                            if (saved != null) {
                                Toast.makeText(activity, "Cached [${saved.provenance}] (${saved.editionCode}) in cortex.db", Toast.LENGTH_SHORT).show()
                                onCompleted()
                            } else {
                                Toast.makeText(activity, "Translation unavailable for this locus", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
        }
    }

    private fun showUserForkNoteDialog(
        activity: Activity,
        nodeId: Long,
        onSaved: () -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density
        val input = EditText(activity).apply {
            hint = "Enter scholarly note, derivation, or commentary (saved as USER_FORK in cortex.db)…"
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            minLines = 3
            setPadding((12 * d).roundToInt(), (10 * d).roundToInt(), (12 * d).roundToInt(), (10 * d).roundToInt())
        }
        SenviaSafeUi.showDialogSafely(activity) { b ->
            b.setTitle("Add Locus Commentary [USER_FORK]")
                .setView(input)
                .setPositiveButton("Save to cortex.db") { _, _ ->
                    val txt = input.text?.toString().orEmpty().trim()
                    if (txt.isNotEmpty()) {
                        worker.execute {
                            GroveLocusRepository.saveUserForkAnnotation(activity, nodeId, txt)
                            SenviaSafeUi.runOnUiIfAlive(activity, "GroveLocusReaderOverlay#userForkSaved") {
                                onSaved()
                            }
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
        }
    }
}
