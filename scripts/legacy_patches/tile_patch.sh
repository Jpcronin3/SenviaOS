#!/usr/bin/env bash
# SenviaOS v1.7.6 - Mounts SentiaSituationalMind 64x32 Pixel-Art / Braille Canvas
# into SenviaShellApp's SenviaHomeActivity COGNITIVE_CORE tile with 0 new .kt files.

set -euo pipefail

PROJECT_ROOT="${1:-/Users/Admin/SenviaOS-v1.7.6}"
SHELL_ROOT="${2:-$PROJECT_ROOT}"

if [[ ! -d "$PROJECT_ROOT" ]]; then
  echo "[ERROR] Project root not found: $PROJECT_ROOT"
  echo "Usage: ./mount_sentia_mind_home_tile_176.sh [/path/to/SenviaOS-v1.7.6] [/optional/path/to/SenviaShellApp]"
  exit 1
fi

count_kt_files() {
  find "$PROJECT_ROOT" -type f -name "*.kt" \
    -not -path "*/build/*" \
    -not -path "*/.gradle/*" \
    -not -path "*/.git/*" \
    -not -path "*/backups/*" | wc -l | tr -d ' '
}

BEFORE_KT=$(count_kt_files)
STUDIO_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiStudio.kt" -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)
HOME_KT=$(find "$SHELL_ROOT" -type f -name "SenviaHomeActivity.kt" -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)

if [[ -z "$STUDIO_KT" ]]; then
  echo "[ERROR] EngineEarMidiStudio.kt not found under $PROJECT_ROOT"
  exit 1
fi

echo "================================================================"
echo " SenviaOS Home Tile Mounter (SentiaMindSharedBus -> COGNITIVE_CORE)"
echo " Studio Target  : $STUDIO_KT"
echo " Home Activity  : ${HOME_KT:-Not in tree (EngineEarMidiStudio bus ready for manual hook)}"
echo " Pre-patch .kt  : $BEFORE_KT / 180"
echo "================================================================"

BACKUP_DIR="$HOME/.senvia_patch_backups/home_mind_bus_$(date +%Y%m%d_%H%M%S)"
mkdir -p "$BACKUP_DIR"
cp -p "$STUDIO_KT" "$BACKUP_DIR/EngineEarMidiStudio.kt.bak"
[[ -n "$HOME_KT" ]] && cp -p "$HOME_KT" "$BACKUP_DIR/SenviaHomeActivity.kt.bak"
echo "[BACKUP] Saved out-of-tree backups -> $BACKUP_DIR"

python3 - "$STUDIO_KT" "${HOME_KT:-NONE}" << 'PYEOF'
import re
import sys
from pathlib import Path

studio_path = Path(sys.argv[1])
home_arg = sys.argv[2]


def strip_block(src: str, tag: str) -> str:
    return re.sub(
        rf"\n?[ \t]*// === BEGIN {re.escape(tag)} ===.*?// === END {re.escape(tag)} ===[ \t]*\n?",
        "\n",
        src,
        flags=re.DOTALL,
    )


def ensure_imports(src: str, required_imports: list[str]) -> str:
    existing = set(re.findall(r"^\s*import\s+([\w\.]+)", src, flags=re.MULTILINE))
    missing = [f"import {imp}" for imp in required_imports if imp not in existing]
    if not missing:
        return src
    pkg_match = re.search(r"^\s*package\s+[\w\.]+\s*$", src, flags=re.MULTILINE)
    block = "\n".join(missing)
    if pkg_match:
        pos = pkg_match.end()
        return src[:pos] + "\n\n" + block + src[pos:]
    return block + "\n" + src


def find_closing_brace(src: str, class_name: str) -> int:
    m = re.search(rf"\b(class|object)\s+{re.escape(class_name)}\b", src)
    if not m:
        return -1
    i, n = m.end(), len(src)
    b0 = -1
    lc = bc = st = False
    sc = ""
    while i < n:
        c, nx = src[i], src[i + 1] if i + 1 < n else ""
        if lc:
            if c == "\n": lc = False
        elif bc:
            if c == "*" and nx == "/": bc = False; i += 1
        elif st:
            if c == "\\": i += 1
            elif c == sc: st = False
        else:
            if c == "/" and nx == "/": lc = True; i += 1
            elif c == "/" and nx == "*": bc = True; i += 1
            elif c in ('"', "'"): st = True; sc = c
            elif c == "{": b0 = i; break
        i += 1
    if b0 < 0:
        return -1
    depth = 0
    i = b0
    while i < n:
        c, nx = src[i], src[i + 1] if i + 1 < n else ""
        if lc:
            if c == "\n": lc = False
        elif bc:
            if c == "*" and nx == "/": bc = False; i += 1
        elif st:
            if c == "\\": i += 1
            elif c == sc: st = False
        else:
            if c == "/" and nx == "/": lc = True; i += 1
            elif c == "/" and nx == "*": bc = True; i += 1
            elif c in ('"', "'"): st = True; sc = c
            elif c == "{": depth += 1
            elif c == "}":
                depth -= 1
                if depth == 0:
                    return i
        i += 1
    return -1


# 1. Patch EngineEarMidiStudio.kt
s_src = studio_path.read_text(encoding="utf-8")
if "class SentiaSituationalMind" not in s_src:
    raise SystemExit("[ERROR] SentiaSituationalMind not found in EngineEarMidiStudio.kt. Run inject_sentia_mind_pixel_tile_176.sh first.")

s_src = strip_block(s_src, "SENVIA_PATCH_176_HOME_MIND_BUS")
s_src = ensure_imports(
    s_src,
    [
        "android.graphics.Bitmap",
        "android.graphics.Canvas",
        "android.graphics.ColorFilter",
        "android.graphics.Paint",
        "android.graphics.PixelFormat",
        "android.graphics.Rect",
        "android.graphics.RectF",
        "android.graphics.Typeface",
        "android.graphics.drawable.Drawable",
        "android.view.View",
        "android.view.ViewGroup",
    ],
)

# Route EngineEarMidiEngine.sentiaMind to SentiaMindSharedBus.mind so Workstation & Home share state
s_src = s_src.replace(
    "val sentiaMind = SentiaSituationalMind()",
    "val sentiaMind: SentiaSituationalMind get() = SentiaMindSharedBus.mind",
)

if "SentiaMindSharedBus.notifyEngineFrameUpdated()" not in s_src and "sentiaMind.updateFromSpectrumAndMatch(" in s_src:
    s_src = s_src.replace(
        "sentiaMind.updateFromSpectrumAndMatch(spectrumBridge.bandNorm, verdict.matchedId, verdict.matchedLabel, verdict.similarity)",
        "sentiaMind.updateFromSpectrumAndMatch(spectrumBridge.bandNorm, verdict.matchedId, verdict.matchedLabel, verdict.similarity)\n        SentiaMindSharedBus.notifyEngineFrameUpdated()",
    )

HOME_BUS_BLOCK = """
// === BEGIN SENVIA_PATCH_176_HOME_MIND_BUS ===
object SentiaMindSharedBus {
    private const val VIEW_TAG = "SENTIA_MIND_CANOPY_TILE"

    val mind = SentiaSituationalMind()

    @Volatile var showBrailleOnHomeTile: Boolean = false
    @Volatile var frameGeneration: Int = 1
        private set
    @Volatile private var lastEnginePushMs: Long = 0L

    private var passiveSpectrum: SystemWideSpectrumBridge? = null
    private var passiveMatcher: ReferenceSoundMatcher? = null
    private var sharedDrawableInstance: Drawable? = null

    @JvmStatic
    fun notifyEngineFrameUpdated() {
        lastEnginePushMs = System.currentTimeMillis()
        frameGeneration++
    }

    @JvmStatic
    fun pushHomeMieVerdict(
        flowMagQ16: Int,
        mieVerdict: String = "",
        screenFlickerScore: Float = 0f,
        ambientLuxNorm: Float = -1f
    ) {
        val upper = mieVerdict.uppercase(Locale.US)
        val adjustedFlowQ16 = when {
            upper.contains("SPEAKER_SPOOF") || upper.contains("STATIC") -> min(flowMagQ16, 512)
            upper.contains("CONFIRMED_MOTION") -> max(flowMagQ16, 8192)
            else -> flowMagQ16
        }
        val adjustedFlicker = if (upper.contains("TV") || upper.contains("SCREEN")) {
            max(screenFlickerScore, 0.72f)
        } else {
            screenFlickerScore
        }
        mind.ingestOpticalFlowQ16(adjustedFlowQ16, adjustedFlicker, ambientLuxNorm)
        frameGeneration++
    }

    @JvmStatic
    fun tickPassiveHomeRefresh(enableSystemVisualizer: Boolean = false) {
        val now = System.currentTimeMillis()
        if (now - lastEnginePushMs < 450L) return

        var bridge = passiveSpectrum
        if (bridge == null) {
            bridge = SystemWideSpectrumBridge(44100)
            passiveSpectrum = bridge
        }
        if (enableSystemVisualizer && !bridge.isSystemSessionZeroActive) {
            bridge.setSystemWideEnabled(true)
        }
        var matcher = passiveMatcher
        if (matcher == null) {
            matcher = ReferenceSoundMatcher(44100)
            passiveMatcher = matcher
        }
        val verdict = matcher.evaluateSpectrum16(bridge.bandNorm)
        mind.updateFromSpectrumAndMatch(bridge.bandNorm, verdict.matchedId, verdict.matchedLabel, verdict.similarity)
        frameGeneration++
    }

    @JvmStatic
    fun pausePassiveHomeCapture() {
        passiveSpectrum?.stopSystemWideCapture()
    }

    @JvmStatic
    fun createCanopyTileDrawable(density: Float = 2.0f): Drawable {
        return object : Drawable() {
            private val dp = density.coerceAtLeast(1f)
            private val tileBitmap = Bitmap.createBitmap(mind.canvasW, mind.canvasH, Bitmap.Config.ARGB_8888)
            private var uploadedGen = -1
            private val srcRect = Rect(0, 0, mind.canvasW, mind.canvasH)
            private val dstRect = RectF()
            private val cardRect = RectF()

            private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = 0xFF0B1017.toInt()
            }
            private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.75f * dp
            }
            private val pixelPaint = Paint().apply {
                isFilterBitmap = false
                isAntiAlias = false
                isDither = false
            }
            private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.MONOSPACE
                textSize = 10.5f * dp
                textAlign = Paint.Align.LEFT
            }

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.width() <= 8 || b.height() <= 8) return

                cardRect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
                canvas.drawRoundRect(cardRect, 8f * dp, 8f * dp, bgPaint)

                val accentCol = when (mind.spoofVerdict) {
                    SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE   -> 0xFF00E676.toInt()
                    SentiaSituationalMind.SpoofVerdict.TV_SCREEN_MEDIA -> 0xFF40C4FF.toInt()
                    SentiaSituationalMind.SpoofVerdict.SPEAKER_SPOOF   -> 0xFFFFAB40.toInt()
                    else                                               -> 0xFF37474F.toInt()
                }
                borderPaint.color = accentCol
                cardRect.inset(dp, dp)
                canvas.drawRoundRect(cardRect, 7f * dp, 7f * dp, borderPaint)

                val pad = 6f * dp
                val headerH = 15f * dp
                val footerH = 16f * dp

                hudTextPaint.textSize = 9.5f * dp
                hudTextPaint.color = 0xFF90A4AE.toInt()
                canvas.drawText("SENTIA MIND", b.left + pad, b.top + pad + 9f * dp, hudTextPaint)

                val mieTag = when (mind.spoofVerdict) {
                    SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE   -> "MIE:LIVE"
                    SentiaSituationalMind.SpoofVerdict.TV_SCREEN_MEDIA -> "MIE:TV/MEDIA"
                    SentiaSituationalMind.SpoofVerdict.SPEAKER_SPOOF   -> "MIE:SPOOF?"
                    else                                               -> "MIE:FIELD"
                }
                hudTextPaint.color = accentCol
                hudTextPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(mieTag, b.right - pad, b.top + pad + 9f * dp, hudTextPaint)
                hudTextPaint.textAlign = Paint.Align.LEFT

                val availW = (b.width() - pad * 2f).coerceAtLeast(32f)
                val availH = (b.height() - headerH - footerH - pad).coerceAtLeast(24f)
                val viewTop = b.top + headerH + 2f * dp

                if (!showBrailleOnHomeTile) {
                    val curGen = frameGeneration
                    if (uploadedGen != curGen) {
                        synchronized(mind) {
                            tileBitmap.setPixels(mind.argbPixels, 0, mind.canvasW, 0, 0, mind.canvasW, mind.canvasH)
                        }
                        uploadedGen = curGen
                    }
                    val scale = min(availW / 64f, availH / 32f)
                    val drawW = 64f * scale
                    val drawH = 32f * scale
                    val dx = b.left + (b.width() - drawW) * 0.5f
                    val dy = viewTop + (availH - drawH) * 0.5f
                    dstRect.set(dx, dy, dx + drawW, dy + drawH)
                    canvas.drawBitmap(tileBitmap, srcRect, dstRect, pixelPaint)
                } else {
                    val lines = mind.exportMindCanvasAsBrailleLines()
                    hudTextPaint.color = 0xFF80D8FF.toInt()
                    hudTextPaint.textAlign = Paint.Align.CENTER
                    val rowH = availH / lines.size.toFloat()
                    hudTextPaint.textSize = (rowH * 0.88f).coerceIn(7f * dp, 12f * dp)
                    for (i in lines.indices) {
                        canvas.drawText(lines[i], b.exactCenterX(), viewTop + (i + 0.84f) * rowH, hudTextPaint)
                    }
                    hudTextPaint.textAlign = Paint.Align.LEFT
                }

                hudTextPaint.textSize = 10f * dp
                hudTextPaint.color = 0xFFE0E6ED.toInt()
                canvas.drawText(mind.thoughtSummary, b.left + pad, b.bottom - 5f * dp, hudTextPaint)
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(colorFilter: ColorFilter?) { pixelPaint.colorFilter = colorFilter }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.OPAQUE
        }
    }

    @JvmStatic
    fun mountIntoHomeContainer(
        cardContainer: ViewGroup,
        heightDp: Int = 116,
        refreshMs: Long = 200L,
        enableSystemAudio: Boolean = false,
        onLongPressLaunchStudio: (() -> Unit)? = null
    ): View {
        val existing = cardContainer.findViewWithTag<View>(VIEW_TAG)
        if (existing != null) return existing

        val ctx = cardContainer.context
        val density = ctx.resources.displayMetrics.density
        val hostView = View(ctx).apply {
            tag = VIEW_TAG
            background = createCanopyTileDrawable(density)
            isClickable = true
            isLongClickable = (onLongPressLaunchStudio != null)
            contentDescription = "Sentia Situational Mind Tile"
        }

        val lp = ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (heightDp * density).toInt()
        ).apply {
            val m = (4f * density).toInt()
            setMargins(m, m, m, m)
        }

        val ticker = object : Runnable {
            override fun run() {
                if (hostView.isAttachedToWindow && hostView.windowVisibility == View.VISIBLE && hostView.isShown) {
                    tickPassiveHomeRefresh(enableSystemAudio)
                    hostView.invalidate()
                    hostView.postDelayed(this, refreshMs.coerceAtLeast(100L))
                }
            }
        }

        hostView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.removeCallbacks(ticker)
                v.post(ticker)
            }
            override fun onViewDetachedFromWindow(v: View) {
                v.removeCallbacks(ticker)
                pausePassiveHomeCapture()
            }
        })

        hostView.setOnClickListener {
            showBrailleOnHomeTile = !showBrailleOnHomeTile
            frameGeneration++
            hostView.invalidate()
        }

        if (onLongPressLaunchStudio != null) {
            hostView.setOnLongClickListener {
                onLongPressLaunchStudio.invoke()
                true
            }
        }

        cardContainer.addView(hostView, lp)
        return hostView
    }

    @JvmStatic
    fun drawIntoCanvasSlot(canvas: Canvas, left: Int, top: Int, right: Int, bottom: Int, density: Float = 2.0f) {
        var d = sharedDrawableInstance
        if (d == null) {
            d = createCanopyTileDrawable(density)
            sharedDrawableInstance = d
        }
        d.setBounds(left, top, right, bottom)
        d.draw(canvas)
    }
}
// === END SENVIA_PATCH_176_HOME_MIND_BUS ===
"""

s_src = s_src.rstrip() + "\n" + HOME_BUS_BLOCK + "\n"
studio_path.write_text(s_src, encoding="utf-8")
print("[PATCH] Added SentiaMindSharedBus + Canopy 0xFF Opaque Drawable to EngineEarMidiStudio.kt")


# 2. Optional In-Place Hook into SenviaHomeActivity.kt (if found)
if home_arg != "NONE":
    h_path = Path(home_arg)
    h_src = strip_block(h_path.read_text(encoding="utf-8"), "SENVIA_PATCH_176_HOME_ACTIVITY_MIND_HOOK")
    h_src = ensure_imports(
        h_src,
        [
            "android.view.View",
            "android.view.ViewGroup",
            "com.senvia.workspace.audio.SentiaMindSharedBus",
        ],
    )
    h_close = find_closing_brace(h_src, "SenviaHomeActivity")
    if h_close >= 0:
        HOME_HOOK = """
    // === BEGIN SENVIA_PATCH_176_HOME_ACTIVITY_MIND_HOOK ===
    /**
     * Call inside SenviaHomeActivity once your pinned COGNITIVE_CORE card ViewGroup is bound:
     *   mountSentiaMindOnCognitiveCoreCard(cognitiveCoreCardViewGroup) { openMidiStudio() }
     */
    fun mountSentiaMindOnCognitiveCoreCard(
        cognitiveCoreCard: ViewGroup,
        enableSystemAudio: Boolean = true,
        onOpenStudio: (() -> Unit)? = null
    ): View {
        return SentiaMindSharedBus.mountIntoHomeContainer(
            cardContainer = cognitiveCoreCard,
            heightDp = 116,
            refreshMs = 200L,
            enableSystemAudio = enableSystemAudio,
            onLongPressLaunchStudio = onOpenStudio
        )
    }

    /** Forwards live WEBCAM_TILE MIE optical-flow & spoof verdicts into Sentia's home canvas. */
    fun forwardWebcamMieToSentiaMind(
        flowMagQ16: Int,
        mieVerdict: String,
        ambientLuxNorm: Float = -1f
    ) {
        SentiaMindSharedBus.pushHomeMieVerdict(
            flowMagQ16 = flowMagQ16,
            mieVerdict = mieVerdict,
            ambientLuxNorm = ambientLuxNorm
        )
    }
    // === END SENVIA_PATCH_176_HOME_ACTIVITY_MIND_HOOK ===
"""
        h_src = h_src[:h_close] + HOME_HOOK + "\n" + h_src[h_close:]
        h_path.write_text(h_src, encoding="utf-8")
        print("[PATCH] Injected mountSentiaMindOnCognitiveCoreCard(...) & forwardWebcamMieToSentiaMind(...) into SenviaHomeActivity.kt")
PYEOF

AFTER_KT=$(count_kt_files)
DELTA_KT=$(( AFTER_KT - BEFORE_KT ))

echo "----------------------------------------------------------------"
echo " Post-patch .kt : $AFTER_KT / 180 (Delta: $DELTA_KT)"
echo "----------------------------------------------------------------"

if (( DELTA_KT != 0 )); then
  echo "[ERROR] Unexpected .kt file delta ($DELTA_KT)!"
  exit 1
fi

if (( AFTER_KT > 180 )); then
  echo "[FAIL] Total .kt count ($AFTER_KT) exceeds 180-file ceiling."
  exit 2
fi

echo "[OK] Home dashboard tile bus mounted cleanly ($AFTER_KT / 180 .kt files)."