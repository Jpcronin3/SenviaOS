package com.senvia.workspace.hardware

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.audio.SentiaMindSharedBus
import com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate
import com.senvia.workspace.audio.SenviaSystemTts
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Bidirectional Braille & Blind Communications Studio Overlay + Salience Delivery Pipeline.
 * Connects `SenviaBrailleTranslationCore`, `SentiaSalienceAndAdvisementGate`, `SenviaSystemTts`,
 * and `SenviaPeripheralTransportHub` with full TalkBack `contentDescription` support and
 * cutout-safe `status_bar_height` + `WindowInsets` framing.
 */
object SenviaBrailleCommsStudioOverlay {
    private const val OVERLAY_TAG = "SENVIA_BRAILLE_BLIND_STUDIO_OVERLAY"

    @Volatile var activeGradeMode: SenviaBrailleTranslationCore.BrailleGradeMode =
        SenviaBrailleTranslationCore.BrailleGradeMode.UEB_GRADE_2
    @Volatile var activePosture: SentiaSalienceAndAdvisementGate.AdvisementPosture =
        SentiaSalienceAndAdvisementGate.AdvisementPosture.BLIND_EYES_FREE_NAVIGATOR
    @Volatile var useHid0x41Wire: Boolean = true
    @Volatile var activeCellWidth: Int = 40
    @Volatile var activeDisplayText: String = "SenviaOS ready. Tap Perkins dots or Speak."
    @Volatile var activePageIndex: Int = 0
    @Volatile var lastDecisionSummary: String = "No proactive utterance evaluated yet."
    @Volatile var perkinsCells: MutableList<Int> = ArrayList()
    @Volatile private var hardwareChordMask: Int = 0

    private val decisionLog = ArrayList<String>(16)

    fun isOpen(activity: Activity): Boolean =
        activity.window?.decorView?.findViewById<ViewGroup>(android.R.id.content)?.findViewWithTag<View>(OVERLAY_TAG) != null

    fun closeIfOpen(activity: Activity): Boolean {
        val root = activity.window?.decorView?.findViewById<ViewGroup>(android.R.id.content) ?: return false
        val existing = root.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        root.removeView(existing)
        return true
    }

    fun deliverCandidate(
        context: Context,
        candidate: SentiaSalienceAndAdvisementGate.UtteranceCandidate,
        repeatFriction: Int = 0,
        userIdleSec: Float = 8.0f,
    ): SentiaSalienceAndAdvisementGate.AdvisementDecision {
        val u = SentiaMindSharedBus.userState
        val rx = SentiaSalienceAndAdvisementGate.UserReceptivityContext(
            posture = activePosture,
            occupationTag = u.occupation.shortTag,
            deferPrompts = u.shouldDeferNonCriticalPrompts(),
            quietChimes = u.shouldMuteAudibleChimes(),
            userIdleSec = userIdleSec,
            repeatFrictionCount = repeatFriction,
            brailleDisplayActive = true,
        )
        val dec = SentiaSalienceAndAdvisementGate.evaluateWorthSaying(candidate, rx)
        lastDecisionSummary = "${dec.verdict.name} (${dec.rationale})"
        synchronized(decisionLog) {
            if (decisionLog.size >= 8) decisionLog.removeAt(0)
            decisionLog.add("${dec.verdict.name}: ${candidate.topicKey} -> ${dec.braillePayload40.ifBlank { "(suppressed)" }}")
        }
        if (dec.verdict == SentiaSalienceAndAdvisementGate.AdvisementVerdict.SPEAK_AND_BRAILLE_NOW) {
            activeDisplayText = dec.braillePayload40.ifBlank { candidate.spokenText }
            activePageIndex = 0
            pushActiveWindowToTransport(context)
            SenviaSystemTts.speak(context, dec.spokenPayload, urgentFlush = (candidate.tier == SentiaSalienceAndAdvisementGate.UtteranceTier.SAFETY_CRITICAL))
            pulseHapticTick(context, if (candidate.tier == SentiaSalienceAndAdvisementGate.UtteranceTier.SAFETY_CRITICAL) 55L else 18L)
        } else if (dec.verdict == SentiaSalienceAndAdvisementGate.AdvisementVerdict.BRAILLE_SILENT_CELLS_ONLY) {
            activeDisplayText = dec.braillePayload40
            activePageIndex = 0
            pushActiveWindowToTransport(context)
            pulseHapticTick(context, 14L)
        }
        return dec
    }

    private fun pushActiveWindowToTransport(context: Context): SenviaPeripheralTransportHub.LoopbackPacketSnapshot {
        val fullCells = SenviaBrailleTranslationCore.translateToBrailleCells(activeDisplayText, activeGradeMode)
        val pages = SenviaBrailleTranslationCore.BrailleWireProtocol.paginateCells(fullCells, activeCellWidth)
        val safeIdx = activePageIndex.coerceIn(0, pages.lastIndex)
        activePageIndex = safeIdx
        return SenviaPeripheralTransportHub.transmitBrailleWindow(context, pages[safeIdx], useHid0x41 = useHid0x41Wire)
    }

    private fun pulseHapticTick(context: Context, durationMs: Long) {
        runCatching {
            val vib: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vib?.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    fun statusJsonString(context: Context): String {
        val cells = SenviaBrailleTranslationCore.translateToBrailleCells(activeDisplayText, activeGradeMode)
        val uni = SenviaBrailleTranslationCore.cellsToUnicodeString(cells)
        val pkt = SenviaPeripheralTransportHub.lastLoopbackPacket
        return "{" +
            "\"event\":\"braille_status\"," +
            "\"gradeMode\":\"${activeGradeMode.id}\"," +
            "\"posture\":\"${activePosture.id}\"," +
            "\"wireProtocol\":\"${if (useHid0x41Wire) "USB_HID_0x41" else "OPENBRAILLE_BAUM"}\"," +
            "\"cellWidth\":$activeCellWidth," +
            "\"activeText\":\"${esc(activeDisplayText)}\"," +
            "\"unicodeBraille\":\"${esc(uni.take(48))}\"," +
            "\"lastPacket\":\"${esc(pkt.protocol)}:${pkt.byteCount}B\"," +
            "\"lastDecision\":\"${esc(lastDecisionSummary)}\"," +
            "\"transports\":${SenviaPeripheralTransportHub.statusJsonString(context)}" +
            "}"
    }

    private fun esc(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")

    fun open(activity: Activity) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val content = activity.window?.decorView?.findViewById<ViewGroup>(android.R.id.content) ?: return
        closeIfOpen(activity)
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val sidePad = (12f * d).roundToInt()
        val statusRes = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusPx = if (statusRes > 0) activity.resources.getDimensionPixelSize(statusRes) else (32f * d).roundToInt()
        val fallbackTop = maxOf((44f * d).roundToInt(), statusPx + (10f * d).roundToInt())
        val fallbackBot = (20f * d).roundToInt()

        val root = LinearLayout(activity).apply {
            tag = OVERLAY_TAG
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(sidePad, fallbackTop, sidePad, fallbackBot)
            setOnApplyWindowInsetsListener { v, insets ->
                val topI = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top else @Suppress("DEPRECATION") insets.systemWindowInsetTop
                val botI = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).bottom else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
                v.setPadding(sidePad, maxOf(topI + (8f * d).roundToInt(), fallbackTop), sidePad, maxOf(botI + (12f * d).roundToInt(), fallbackBot))
                insets
            }
        }

        val hdr = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hdr.addView(TextView(activity).apply {
            text = "⠿ BRAILLE, HID/PARALLEL & BLIND TTS"
            typeface = tf; textSize = 12.0f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            contentDescription = "Braille, HID, Serial, Parallel, and Blind Text to Speech Communications Studio"
        })
        hdr.addView(Button(activity).apply {
            text = "Close ✕"; typeface = tf; textSize = 10.0f; isAllCaps = false
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            background = SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), SenviaUiChrome.ACCENT_GOLD, 10f * d, 1)
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((10f * d).roundToInt(), (6f * d).roundToInt(), (10f * d).roundToInt(), (6f * d).roundToInt())
            contentDescription = "Close Braille Communications Studio"
            setOnClickListener { closeIfOpen(activity) }
        })
        root.addView(hdr)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = (6f * d).roundToInt() }
        }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body)
        root.addView(scroll)

        fun sectionTitle(txt: String, col: Int) = TextView(activity).apply {
            text = txt; typeface = tf; textSize = 9.8f; setTextColor(col)
            setPadding(0, (8f * d).roundToInt(), 0, (4f * d).roundToInt())
        }

        fun pillBtn(lbl: String, strokeCol: Int, desc: String = lbl, onClick: () -> Unit) = Button(activity).apply {
            text = lbl; typeface = tf; textSize = 9.0f; isAllCaps = false; maxLines = 1
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), strokeCol, 8f * d, 1)
            setPadding((7f * d).roundToInt(), (7f * d).roundToInt(), (7f * d).roundToInt(), (7f * d).roundToInt())
            contentDescription = desc
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins((2f * d).roundToInt(), 0, (2f * d).roundToInt(), 0) }
            setOnClickListener { onClick() }
        }

        // Section 1: 40-Cell Tactile Refreshable Braille Display Bar
        body.addView(sectionTitle("1. REFRESHABLE BRAILLE BAR (${activeCellWidth}-CELL • ${activeGradeMode.label})", SenviaUiChrome.ACCENT_GOLD))
        val metaTv = TextView(activity).apply { typeface = tf; textSize = 9.0f; setTextColor(0xFF99F6E4.toInt()); setPadding(0, 0, 0, (4f * d).roundToInt()) }
        val brailleBarView = object : View(activity) {
            private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * d }
            private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textAlign = Paint.Align.CENTER }
            private val rectTmp = RectF()
            override fun onDraw(canvas: Canvas) {
                val w = width.toFloat(); val h = height.toFloat()
                if (w < 40f || h < 40f) return
                fillP.color = 0xFF07161E.toInt(); rectTmp.set(0f, 0f, w, h)
                canvas.drawRoundRect(rectTmp, 8f * d, 8f * d, fillP)
                strokeP.color = SenviaUiChrome.PRIMARY_CYAN; canvas.drawRoundRect(rectTmp, 8f * d, 8f * d, strokeP)

                val fullCells = SenviaBrailleTranslationCore.translateToBrailleCells(activeDisplayText, activeGradeMode)
                val pages = SenviaBrailleTranslationCore.BrailleWireProtocol.paginateCells(fullCells, activeCellWidth)
                val page = pages[activePageIndex.coerceIn(0, pages.lastIndex)]
                // Draw two rows of 20 cells so 40 tactile cells stay crisp & legible on phone screens!
                val colsPerRow = 20
                val padX = 6f * d; val padY = 6f * d
                val cellW = (w - padX * 2f) / colsPerRow.toFloat()
                val rowH = (h - padY * 2f) / 2f
                val dotR = minOf(cellW, rowH) * 0.11f
                for (idx in 0 until minOf(40, page.size)) {
                    val row = idx / colsPerRow; val col = idx % colsPerRow
                    val cx0 = padX + col * cellW; val cy0 = padY + row * rowH
                    val mask = page[idx] and 0xFF
                    rectTmp.set(cx0 + 1f * d, cy0 + 1f * d, cx0 + cellW - 1f * d, cy0 + rowH - 3f * d)
                    fillP.color = if (mask != 0) 0xFF0E2933.toInt() else 0xFF091B22.toInt()
                    canvas.drawRoundRect(rectTmp, 3f * d, 3f * d, fillP)
                    for (dot in 0 until 8) {
                        val dc = dot / 4; val dr = dot % 4
                        val dx = cx0 + cellW * (0.32f + dc * 0.36f)
                        val dy = cy0 + rowH * (0.16f + dr * 0.15f)
                        val on = (mask and (1 shl dot)) != 0
                        fillP.color = if (on) (if (dot >= 6) 0xFFFDE047.toInt() else 0xFF38BDF8.toInt()) else 0xFF1D3A46.toInt()
                        canvas.drawCircle(dx, dy, if (on) dotR * 1.15f else dotR * 0.65f, fillP)
                    }
                    txtP.textSize = 9.0f * d; txtP.color = SenviaUiChrome.TEXT_ICE
                    canvas.drawText(SenviaBrailleTranslationCore.cellToUnicode(mask).toString(), cx0 + cellW * 0.5f, cy0 + rowH - 5f * d, txtP)
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (118f * d).roundToInt())
        }
        val busTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE; textSize = 8.4f; setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF081A22.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
            setPadding((8f * d).roundToInt(), (7f * d).roundToInt(), (8f * d).roundToInt(), (7f * d).roundToInt())
        }
        val decisionTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE; textSize = 8.4f; setTextColor(0xFFFDE047.toInt())
            background = SenviaUiChrome.roundedPanel(0xFF0A1D24.toInt(), SenviaUiChrome.ACCENT_GOLD, 8f * d, 1)
            setPadding((8f * d).roundToInt(), (7f * d).roundToInt(), (8f * d).roundToInt(), (7f * d).roundToInt())
        }
        val chordTv = TextView(activity).apply { typeface = Typeface.MONOSPACE; textSize = 9.2f; setTextColor(SenviaUiChrome.PRIMARY_CYAN); setPadding(0, (3f * d).roundToInt(), 0, (4f * d).roundToInt()) }

        fun refreshAll() {
            val cells = SenviaBrailleTranslationCore.translateToBrailleCells(activeDisplayText, activeGradeMode)
            val pages = SenviaBrailleTranslationCore.BrailleWireProtocol.paginateCells(cells, activeCellWidth)
            activePageIndex = activePageIndex.coerceIn(0, pages.lastIndex)
            val pkt = pushActiveWindowToTransport(activity)
            val uni = SenviaBrailleTranslationCore.cellsToUnicodeString(pages[activePageIndex]).trimEnd('\u2800')
            metaTv.text = "Print: \"$activeDisplayText\"\nPage ${activePageIndex + 1}/${pages.size} • ${activeGradeMode.id.uppercase(Locale.US)} • ${pkt.protocol} (${pkt.byteCount}B) • ${pkt.hexPreview}"
            brailleBarView.contentDescription = "Braille bar page ${activePageIndex + 1} of ${pages.size}. Text: $activeDisplayText. Unicode Braille: $uni"
            brailleBarView.invalidate()

            val hasOpenTrailingWord = perkinsCells.lastOrNull()?.let { (it and 0xFF) != 0 } == true
            val composed = SenviaBrailleTranslationCore.translateFromBrailleCells(perkinsCells.toIntArray(), activeGradeMode, trailingOpenWord = hasOpenTrailingWord)
            chordTv.text = "Perkins Buffer (${perkinsCells.size} cells): ${SenviaBrailleTranslationCore.cellsToUnicodeString(perkinsCells.toIntArray())}  →  \"$composed\""

            val probes = SenviaPeripheralTransportHub.probeAllTransports(activity)
            busTv.text = probes.joinToString("\n") { "[${it.status.badge}] ${it.family.label}: ${it.detail}" }

            val histLines = synchronized(decisionLog) { decisionLog.takeLast(3).reversed() }
            decisionTv.text = "Posture: ${activePosture.label}\nLast: $lastDecisionSummary" +
                if (histLines.isNotEmpty()) "\n" + histLines.joinToString("\n") else ""
        }

        body.addView(metaTv)
        body.addView(brailleBarView)
        val barBtns = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (5f * d).roundToInt(), 0, 0) }
        barBtns.addView(pillBtn("◀ Pan", SenviaUiChrome.BORDER_TEAL, "Pan Braille display left") { if (activePageIndex > 0) activePageIndex--; refreshAll() })
        barBtns.addView(pillBtn("Pan ▶", SenviaUiChrome.BORDER_TEAL, "Pan Braille display right") { activePageIndex++; refreshAll() })
        barBtns.addView(pillBtn("🔊 Speak", 0xFF34D399.toInt(), "Speak active Braille text aloud") { SenviaSystemTts.speak(activity, activeDisplayText, urgentFlush = true) })
        barBtns.addView(pillBtn("📄 .BRF", SenviaUiChrome.ACCENT_GOLD, "Export IEEE-1284 parallel BRF embosser document") {
            val f = SenviaPeripheralTransportHub.exportParallelBrfFile(activity, "senvia_braille", activeDisplayText)
            Toast.makeText(activity, "Saved .BRF: ${f.name} (${f.length()} B)", Toast.LENGTH_SHORT).show()
        })
        body.addView(barBtns)

        val modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (4f * d).roundToInt(), 0, 0) }
        modeRow.addView(pillBtn("Grade: ${activeGradeMode.id.uppercase(Locale.US)}", SenviaUiChrome.PRIMARY_CYAN, "Cycle Braille translation grade") {
            val vals = SenviaBrailleTranslationCore.BrailleGradeMode.values()
            activeGradeMode = vals[(vals.indexOf(activeGradeMode) + 1) % vals.size]
            activePageIndex = 0; refreshAll()
        })
        modeRow.addView(pillBtn(if (useHid0x41Wire) "Wire: HID 0x41" else "Wire: Baum Serial", 0xFF38BDF8.toInt(), "Toggle wire framing protocol") {
            useHid0x41Wire = !useHid0x41Wire; refreshAll()
        })
        body.addView(modeRow)

        // Section 2: Accessible Perkins 8-Dot Touch Chord Pad (supports multi-dot selection + Send!)
        body.addView(sectionTitle("2. PERKINS 8-DOT CHORD PAD (F D S | J K L • A=Bksp ;=Enter)", 0xFF38BDF8.toInt()))
        body.addView(chordTv)
        val pendingDots = BooleanArray(8)
        val dotBtns = ArrayList<Button>(6)
        val pRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val dotOrder = intArrayOf(2, 1, 0, 3, 4, 5) // Dot 3 2 1 | Dot 4 5 6 (Perkins ergonomic layout!)
        for (dotIdx in dotOrder) {
            val btn = pillBtn("● D${dotIdx + 1}", SenviaUiChrome.BORDER_TEAL, "Toggle Braille dot ${dotIdx + 1}") {}
            btn.setOnClickListener {
                pendingDots[dotIdx] = !pendingDots[dotIdx]
                btn.background = SenviaUiChrome.roundedPanel(if (pendingDots[dotIdx]) 0xFF1A4F5A.toInt() else 0xFF0A2029.toInt(), if (pendingDots[dotIdx]) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, 8f * d, if (pendingDots[dotIdx]) 2 else 1)
                pulseHapticTick(activity, 10L)
            }
            dotBtns.add(btn); pRow.addView(btn)
        }
        body.addView(pRow)

        fun applyPerkinsMask(mask: Int) {
            val res = SenviaBrailleTranslationCore.PerkinsChordEngine.applyChord(perkinsCells, mask, activeGradeMode)
            perkinsCells = res.cells.toMutableList()
            if (res.kind == SenviaBrailleTranslationCore.ChordEventKind.SUBMIT_NEWLINE && res.translatedText.isNotBlank()) {
                activeDisplayText = res.translatedText
                activePageIndex = 0
            }
            SenviaSystemTts.speak(activity, res.ttsEcho, urgentFlush = false)
            refreshAll()
        }

        val actRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (4f * d).roundToInt(), 0, 0) }
        actRow.addView(pillBtn("⌫ D7", 0xFFFB7185.toInt(), "Dot 7 Backspace") { applyPerkinsMask(SenviaBrailleTranslationCore.DOT7) })
        actRow.addView(pillBtn("␣ Space/Send", 0xFF34D399.toInt(), "Send selected Perkins dot chord or space") {
            var mask = 0
            for (i in 0 until 8) if (pendingDots[i]) { mask = mask or (1 shl i); pendingDots[i] = false }
            dotBtns.forEach { it.background = SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1) }
            applyPerkinsMask(mask)
        })
        actRow.addView(pillBtn("⏎ D8 Load", SenviaUiChrome.ACCENT_GOLD, "Load composed Perkins text to Braille bar") { applyPerkinsMask(SenviaBrailleTranslationCore.DOT8) })
        body.addView(actRow)

        // Section 3: Peripheral Bus Scanner (USB Serial / HID / Parallel IEEE-1284 / BT SPP / BLE / Virtual)
        body.addView(sectionTitle("3. PERIPHERAL BUS (USB-SERIAL • HID • PARALLEL • BT/BLE)", 0xFF34D399.toInt()))
        body.addView(busTv)

        // Section 4: "Worth Saying" Salience & Advisement Gate Bench
        body.addView(sectionTitle("4. WORTH SAYING — ADVISEMENT & INTERRUPTION GATE", SenviaUiChrome.ACCENT_GOLD))
        body.addView(decisionTv)
        val pPostureRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (4f * d).roundToInt(), 0, 0) }
        val pBtn = pillBtn("Posture: ${activePosture.id}", SenviaUiChrome.ACCENT_GOLD, "Cycle advisement posture") {}
        pBtn.setOnClickListener {
            val vals = SentiaSalienceAndAdvisementGate.AdvisementPosture.values()
            activePosture = vals[(vals.indexOf(activePosture) + 1) % vals.size]
            pBtn.text = "Posture: ${activePosture.id}"
            refreshAll()
        }
        pPostureRow.addView(pBtn)
        pPostureRow.addView(pillBtn("✓ Helpful", 0xFF34D399.toInt(), "Mark last advice helpful") { SentiaSalienceAndAdvisementGate.recordUserAccepted("pinout_stall"); refreshAll() })
        pPostureRow.addView(pillBtn("✕ Backoff", 0xFFFB7185.toInt(), "Dismiss last topic to apply exponential backoff") { SentiaSalienceAndAdvisementGate.recordUserDismissed("pinout_stall"); refreshAll() })
        body.addView(pPostureRow)

        val simRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (4f * d).roundToInt(), 0, 0) }
        simRow.addView(pillBtn("⚠ Safety", 0xFFEF4444.toInt(), "Evaluate safety-critical alert") {
            deliverCandidate(activity, SentiaSalienceAndAdvisementGate.UtteranceCandidate("battery_crit", SentiaSalienceAndAdvisementGate.UtteranceTier.SAFETY_CRITICAL, "Battery critical. Connect power now.", "Battery critical. Plug in.", 1.0f, 1.0f, 1.0f))
            refreshAll()
        })
        simRow.addView(pillBtn("? Help Offer", 0xFF38BDF8.toInt(), "Evaluate high-confidence repeated-friction advice offer") {
            deliverCandidate(activity, SentiaSalienceAndAdvisementGate.UtteranceCandidate("pinout_stall", SentiaSalienceAndAdvisementGate.UtteranceTier.PROACTIVE_ADVICE_OFFER, "Would you like the ESP32 pinout checklist?", "ESP32 pinout checklist?", 0.88f, 0.90f, 0.72f), repeatFriction = 3)
            refreshAll()
        })
        simRow.addView(pillBtn("∅ Low-Conf", SenviaUiChrome.BORDER_TEAL, "Verify low-confidence heuristic abstains") {
            deliverCandidate(activity, SentiaSalienceAndAdvisementGate.UtteranceCandidate("guess_tip", SentiaSalienceAndAdvisementGate.UtteranceTier.PROACTIVE_ADVICE_OFFER, "Maybe check something.", "Maybe check something.", 0.6f, 0.45f, 0.2f, "HEURISTIC_UNVERIFIED"))
            refreshAll()
        })
        simRow.addView(pillBtn("∅ Trivia", SenviaUiChrome.BORDER_TEAL, "Verify ambient trivia is suppressed") {
            deliverCandidate(activity, SentiaSalienceAndAdvisementGate.UtteranceCandidate("trivia", SentiaSalienceAndAdvisementGate.UtteranceTier.AMBIENT_TRIVIA, "Fun fact: oak leaves.", "Oak leaves.", 0.2f, 0.95f, 0.0f))
            refreshAll()
        })
        body.addView(simRow)

        // Hardware keyboard Perkins chord listener (`F D S | J K L • A / ; • Space`)
        root.setOnKeyListener { _, keyCode, ev ->
            val bit = SenviaPeripheralTransportHub.keyCodeToPerkinsDotBit(keyCode)
            if (ev.action == KeyEvent.ACTION_DOWN) {
                if (bit != 0) { hardwareChordMask = hardwareChordMask or bit; return@setOnKeyListener true }
                if (keyCode == KeyEvent.KEYCODE_SPACE) { applyPerkinsMask(hardwareChordMask); hardwareChordMask = 0; return@setOnKeyListener true }
            } else if (ev.action == KeyEvent.ACTION_UP && bit != 0 && hardwareChordMask != 0) {
                val m = hardwareChordMask; hardwareChordMask = 0; applyPerkinsMask(m); return@setOnKeyListener true
            }
            false
        }

        refreshAll()
        content.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.requestApplyInsets()
        root.requestFocus()
    }
}
