package com.senvia.workspace.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.senvia.workspace.config.SenviaHardwareProfileManager
import com.senvia.workspace.config.SenviaPreferences
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Full-screen touch-transparent theme overlay attached across Workspace pages and OBD/Cockpit views:
 * - Renders After Dusk / After Dark bioluminescent lightning bugs casting warm radial illumination halos
 * - Animates cross-page soaring songbirds and iridescent hummingbirds (figure-8 hovering wing blur)
 * - Overlays active SenviaThemePreset atmospheric accents and Living Canopy corner tendrils
 */
class SenviaAmbientThemeOverlayView(
    context: Context,
    private val isObdHost: Boolean = false,
) : View(context) {

    private data class RoamingSongbird(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var phase: Float,
        var colorBody: Int,
        var colorWing: Int,
    )

    private data class RoamingHummingbird(
        var x: Float,
        var y: Float,
        var targetX: Float,
        var targetY: Float,
        var hoverTimer: Float,
        var facing: Float,
        var gorgetCol: Int,
        var phase: Float,
    )

    private data class LightningBug(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var pulsePhase: Float,
        var pulseFreq: Float,
        var haloRadius: Float,
    )

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val wingPath = Path()
    private val bodyPath = Path()
    private val vinePath = Path()

    private val songbirds = ArrayList<RoamingSongbird>(4)
    private val hummingbirds = ArrayList<RoamingHummingbird>(2)
    private val fireflies = ArrayList<LightningBug>(18)

    private var seeded = false
    private var lastMs = 0L

    init {
        this.isClickable = false
        this.isFocusable = false
        this.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        this.tag = OVERLAY_TAG
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean = false

    private fun seedIfNeeded(w: Float, h: Float) {
        if (seeded || w < 40f || h < 40f) return
        seeded = true
        songbirds.clear()
        val birdCols = intArrayOf(0xFF34D399.toInt(), 0xFF5EEAD4.toInt(), 0xFF60A5FA.toInt(), 0xFFA7F3D0.toInt())
        val wingCols = intArrayOf(0xDD10B981.toInt(), 0xDD2DD4BF.toInt(), 0xDD38BDF8.toInt(), 0xDD34D399.toInt())
        for (i in 0 until 3) {
            val dir = if (i % 2 == 0) 1f else -1f
            songbirds.add(
                RoamingSongbird(
                    x = w * (0.18f + i * 0.31f),
                    y = h * (0.14f + i * 0.24f),
                    vx = dir * (44f + i * 14f),
                    vy = (if (i % 2 == 0) 10f else -12f),
                    phase = i * 2.1f,
                    colorBody = birdCols[i % birdCols.size],
                    colorWing = wingCols[i % wingCols.size],
                )
            )
        }
        hummingbirds.clear()
        hummingbirds.add(
            RoamingHummingbird(
                x = w * 0.82f,
                y = h * 0.22f,
                targetX = w * 0.18f,
                targetY = h * 0.34f,
                hoverTimer = 1.8f,
                facing = -1f,
                gorgetCol = 0xFFE11D48.toInt(),
                phase = 0.4f,
            )
        )
        hummingbirds.add(
            RoamingHummingbird(
                x = w * 0.22f,
                y = h * 0.72f,
                targetX = w * 0.76f,
                targetY = h * 0.56f,
                hoverTimer = 2.4f,
                facing = 1f,
                gorgetCol = 0xFFC026D3.toInt(),
                phase = 2.7f,
            )
        )
        fireflies.clear()
        for (i in 0 until 18) {
            val fx = ((i * 73 + 29) % 100) / 100f * w
            val fy = ((i * 53 + 17) % 100) / 100f * h
            val ang = i * 1.15f
            fireflies.add(
                LightningBug(
                    x = fx,
                    y = fy,
                    vx = cos(ang) * (14f + (i % 4) * 5f),
                    vy = sin(ang) * (11f + (i % 3) * 4f) - 4f,
                    pulsePhase = i * 0.9f,
                    pulseFreq = 1.7f + (i % 5) * 0.38f,
                    haloRadius = 38f + (i % 4) * 14f,
                )
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 40f || h < 40f) return
        seedIfNeeded(w, h)

        val now = SystemClock.uptimeMillis()
        val dt = if (lastMs == 0L) 0.04f else ((now - lastMs).coerceIn(10L, 120L) / 1000f)
        lastMs = now
        val tSec = (now % 3_600_000L) / 1000f
        val d = resources.displayMetrics.density

        val sentiaActive = SenviaPreferences.sentiaCoreActive(context)
        val preset = SenviaPreferences.themePreset(context)
        val isDusk = preset == SenviaThemePreset.AFTER_DUSK
        val natureActive = SenviaPreferences.natureModifierEnabled(context)

        // 1. Subtle theme-tinted corner atmosphere (especially visible on OBD / Cockpit)
        val tintRgb = SenviaUiChrome.PRIMARY_CYAN and 0x00FFFFFF
        val cornerAlpha = if (isObdHost) 0x22 else 0x12
        val cornerR = min(w, h) * 0.42f
        glowPaint.shader = RadialGradient(
            w * 0.06f, h * 0.06f, cornerR,
            intArrayOf((cornerAlpha shl 24) or tintRgb, 0x00000000),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(w * 0.06f, h * 0.06f, cornerR, glowPaint)
        glowPaint.shader = null

        // 1B. POTOS Psychological Adaptive Light wash (Kelvin temperature coupled to heart coherence / state)
        val potosWash = com.senvia.workspace.audio.PotosBiometricEngine.currentAmbientWashArgb(context)
        if ((potosWash ushr 24) > 0) {
            glowPaint.shader = RadialGradient(
                w * 0.5f, h * 0.25f, kotlin.math.max(w, h) * 0.72f,
                intArrayOf(potosWash, 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, glowPaint)
            glowPaint.shader = null
        }

        // 2. Step lightning bugs FIRST in Dusk mode so nearby vines, blossoms & birds receive true proximity illumination & shadow contrast!
        if (isDusk && sentiaActive) {
            advanceLightningBugKinematics(w, h, dt, tSec, d)
        }

        // 3. Corner & edge Living Canopy vines + twilight blossoms (illuminated by nearby fireflies!)
        if (natureActive || isDusk) {
            drawCornerCanopyVines(canvas, w, h, tSec, d, isDusk)
        }

        // 3B. Crisp pinpoint lightning bugs (NO glowing circle halo around bug in empty air!)
        if (isDusk) {
            stepAndDrawLightningBugs(canvas, w, h, dt, tSec, d)
        }

        // 4. Cross-page flying songbirds & iridescent hummingbirds (strictly gated by AI Birds enabled preference & SentiaCore active)
        val birdsAllowed = sentiaActive && SenviaPreferences.aiBirdsEnabled(context) && SenviaPreferences.natureBirdCount(context) > 0
        val showBirds = birdsAllowed && (natureActive || isDusk || preset == SenviaThemePreset.NATURAL_GREENS || isObdHost)
        if (showBirds) {
            stepAndDrawSongbirds(canvas, w, h, dt, tSec, d, isDusk)
            if (natureActive || isDusk || preset == SenviaThemePreset.NATURAL_GREENS) {
                stepAndDrawHummingbirds(canvas, w, h, dt, tSec, d, isDusk)
            }
        }

        // 5. Subtle vintage CRT horizontal scanlines & faint phosphor bezel for Retro Amber/Green themes
        if (preset.isRetroComputerCrt) {
            val prevColor = glowPaint.color
            val prevStyle = glowPaint.style
            val prevStroke = glowPaint.strokeWidth
            glowPaint.shader = null
            glowPaint.style = android.graphics.Paint.Style.STROKE
            glowPaint.strokeWidth = 1.0f
            glowPaint.color = 0x22000000
            val stepY = (4.0f * d).coerceAtLeast(3.0f)
            var sy = 0f
            while (sy < h) {
                canvas.drawLine(0f, sy, w, sy, glowPaint)
                sy += stepY
            }
            glowPaint.strokeWidth = (1.6f * d).coerceAtLeast(1.5f)
            glowPaint.color = (tintRgb or 0x28000000)
            canvas.drawRect(1f, 1f, w - 1f, h - 1f, glowPaint)
            glowPaint.color = prevColor
            glowPaint.style = prevStyle
            glowPaint.strokeWidth = prevStroke
        }

        val hasActiveAnimation = sentiaActive && (isDusk || natureActive || showBirds)
        if (hasActiveAnimation && this.isAttachedToWindow && this.windowVisibility == View.VISIBLE) {
            val frameDelayMs = if (SenviaHardwareProfileManager.effectiveProfile(context).prefer24BitDepth) 48L else 88L
            this.postInvalidateDelayed(frameDelayMs)
        }
    }

    private val proxLightScratch = FloatArray(3) // [0]=intensity 0..1, [1]=dirX_to_firefly, [2]=dirY_to_firefly

    /**
     * Evaluates net proximity illumination & directional shadow-cast vector at object `(ox, oy)`
     * from all nearby active fireflies within their natural illumination range (`haloRadius * 2.1 * d`).
     */
    private fun sampleFireflyProximityAt(ox: Float, oy: Float, tSec: Float, d: Float, out3: FloatArray) {
        var totalI = 0f
        var sumDx = 0f
        var sumDy = 0f
        for (i in 0 until fireflies.size) {
            val f = fireflies[i]
            val range = f.haloRadius * 2.15f * d
            val dx = f.x - ox
            val dy = f.y - oy
            if (abs(dx) > range || abs(dy) > range) continue
            val dist = hypot(dx, dy)
            if (dist >= range) continue
            val pulse = 0.22f + 0.78f * (0.5f + 0.5f * sin(tSec * f.pulseFreq + f.pulsePhase))
            val falloff = (1f - dist / range)
            val contrib = pulse * falloff * falloff
            totalI += contrib
            val invD = 1f / dist.coerceAtLeast(1f)
            sumDx += (dx * invD) * contrib
            sumDy += (dy * invD) * contrib
        }
        out3[0] = totalI.coerceIn(0f, 1.0f)
        val vLen = hypot(sumDx, sumDy)
        if (vLen > 1e-4f) {
            out3[1] = sumDx / vLen
            out3[2] = sumDy / vLen
        } else {
            out3[1] = 0f
            out3[2] = -1f
        }
    }

    private fun advanceLightningBugKinematics(w: Float, h: Float, dt: Float, tSec: Float, d: Float) {
        for (i in 0 until fireflies.size) {
            val f = fireflies[i]
            val wander = sin(tSec * 0.9f + f.pulsePhase * 1.7f)
            f.vx += wander * 12f * dt
            f.vy += cos(tSec * 0.75f + f.pulsePhase) * 10f * dt
            val spd = hypot(f.vx, f.vy).coerceAtLeast(1f)
            val maxSpd = 26f * d
            if (spd > maxSpd) {
                f.vx = (f.vx / spd) * maxSpd
                f.vy = (f.vy / spd) * maxSpd
            }
            f.x += f.vx * dt
            f.y += f.vy * dt
            if (f.x < -24f) f.x = w + 20f
            if (f.x > w + 24f) f.x = -20f
            if (f.y < -24f) f.y = h + 20f
            if (f.y > h + 24f) f.y = -20f
        }
    }

    private fun drawCornerCanopyVines(c: Canvas, w: Float, h: Float, tSec: Float, d: Float, isDusk: Boolean) {
        val sway = sin(tSec * 1.2f) * 5f * d
        val span = min(w, h) * 0.25f

        // Render 4 corner/margin vine garlands with leaves & twilight blossoms that dynamically catch firefly proximity glow & shadow contrast!
        for (corner in 0 until 4) {
            val isRight = (corner == 1 || corner == 3)
            val isBottom = (corner >= 2)
            val xEdge = if (isRight) w else 0f
            val xSign = if (isRight) -1f else 1f
            val yAnchor = if (isBottom) (h - span * 0.66f) else (span * 0.72f)
            val yTip = if (isBottom) h else 0f
            val midSampleX = xEdge + xSign * span * 0.38f
            val midSampleY = (yAnchor + yTip) * 0.5f

            var proxI = 0f
            var lDx = 0f
            var lDy = -1f
            if (isDusk) {
                sampleFireflyProximityAt(midSampleX, midSampleY, tSec, d, proxLightScratch)
                proxI = proxLightScratch[0]
                lDx = proxLightScratch[1]
                lDy = proxLightScratch[2]
            }

            vinePath.reset()
            vinePath.moveTo(xEdge, yAnchor)
            vinePath.cubicTo(
                xEdge + xSign * span * 0.28f,
                yAnchor + (yTip - yAnchor) * 0.38f + sway * xSign,
                xEdge + xSign * span * 0.50f,
                yAnchor + (yTip - yAnchor) * 0.78f - sway * xSign,
                xEdge + xSign * span * 0.78f,
                yTip,
            )

            // 1) Deepened opposite-side shadow contrast when a firefly illuminates this vine
            if (isDusk) {
                val shOffX = -lDx * (1.2f + 1.8f * proxI) * d
                val shOffY = -lDy * (1.2f + 1.8f * proxI) * d
                c.save()
                c.translate(shOffX, shOffY)
                strokePaint.strokeWidth = (2.4f + 0.9f * proxI) * d
                val shAlpha = (85 + (115 * proxI).toInt()).coerceIn(85, 210)
                strokePaint.color = (shAlpha shl 24) or 0x0007120D
                c.drawPath(vinePath, strokePaint)
                c.restore()
            }

            // 2) Core vine bark/stem
            strokePaint.strokeWidth = 2.1f * d
            strokePaint.color = if (isDusk) 0x8838664E.toInt() else 0x8834B86A.toInt()
            c.drawPath(vinePath, strokePaint)

            // 3) Soft golden-chartreuse rim glow strictly ON the vine surface facing the nearby firefly!
            if (isDusk && proxI > 0.03f) {
                c.save()
                c.translate(lDx * 0.75f * d, lDy * 0.75f * d)
                strokePaint.strokeWidth = (1.1f + 0.9f * proxI) * d
                val rimAlpha = (proxI * 195f).toInt().coerceIn(14, 205)
                strokePaint.color = (rimAlpha shl 24) or 0x00E9F59E
                c.drawPath(vinePath, strokePaint)
                c.restore()
            }

            // 4) Individual vine leaves & twilight flowers catching local per-leaf firefly proximity glow & shadow contrast
            for (k in 1..4) {
                val u = k / 5f
                val lx = xEdge + xSign * span * 0.78f * u
                val ly = yAnchor + (yTip - yAnchor) * u + sin(tSec * 1.5f + k + corner) * 2f * d
                var leafI = 0f
                var fDx = 0f
                var fDy = -1f
                if (isDusk) {
                    sampleFireflyProximityAt(lx, ly, tSec, d, proxLightScratch)
                    leafI = proxLightScratch[0]
                    fDx = proxLightScratch[1]
                    fDy = proxLightScratch[2]
                    // Cast leaf/flower contrast shadow away from firefly
                    val sA = (72 + (135 * leafI).toInt()).coerceIn(72, 215)
                    fillPaint.color = (sA shl 24) or 0x0006100B
                    c.drawCircle(lx - fDx * (1.3f + 1.5f * leafI) * d, ly - fDy * (1.3f + 1.5f * leafI) * d, 3.3f * d, fillPaint)
                }
                fillPaint.color = if (isDusk) 0x99498464.toInt() else 0xAA4ADE80.toInt()
                c.drawOval(lx - 3.6f * d, ly - 2.3f * d, lx + 3.6f * d, ly + 2.3f * d, fillPaint)
                if (isDusk && leafI > 0.03f) {
                    val glowA = (leafI * 205f).toInt().coerceIn(16, 210)
                    fillPaint.color = (glowA shl 24) or 0x00D9F99D
                    c.drawOval(
                        lx - 2.6f * d + fDx * 0.9f * d,
                        ly - 1.6f * d + fDy * 0.9f * d,
                        lx + 2.6f * d + fDx * 0.9f * d,
                        ly + 1.6f * d + fDy * 0.9f * d,
                        fillPaint,
                    )
                }
                // Delicate 5-petal blossom at node k == 2
                if (k == 2) {
                    val fxB = lx + xSign * 3.5f * d
                    val fyB = ly + (if (isBottom) -3.5f else 3.5f) * d
                    for (p in 0 until 5) {
                        val pa = p * (2f * PI.toFloat() / 5f) + tSec * 0.2f
                        val pxP = fxB + cos(pa) * 2.8f * d
                        val pyP = fyB + sin(pa) * 2.8f * d
                        val facingDot = if (isDusk) ((cos(pa) * fDx + sin(pa) * fDy).coerceIn(-1f, 1f)) else 0f
                        fillPaint.color = if (isDusk) {
                            if (leafI > 0.04f && facingDot > -0.1f) {
                                val litA = (135 + (leafI * 115f)).toInt().coerceIn(135, 250)
                                (litA shl 24) or 0x00FEF08A
                            } else {
                                0xAA94A3B8.toInt()
                            }
                        } else {
                            0xCCFDE68A.toInt()
                        }
                        c.drawCircle(pxP, pyP, 1.85f * d, fillPaint)
                    }
                    fillPaint.color = if (isDusk && leafI > 0.04f) 0xFFFFFBEB.toInt() else 0xFFEAB308.toInt()
                    c.drawCircle(fxB, fyB, 1.3f * d, fillPaint)
                }
            }
        }
    }

    private fun stepAndDrawLightningBugs(c: Canvas, w: Float, h: Float, dt: Float, tSec: Float, d: Float) {
        @Suppress("UNUSED_PARAMETER")
        val keepBounds = w + h + dt
        for (i in 0 until fireflies.size) {
            val f = fireflies[i]
            val pulse = 0.22f + 0.78f * (0.5f + 0.5f * sin(tSec * f.pulseFreq + f.pulsePhase))
            val hdg = atan2(f.vy, f.vx)
            val ca = cos(hdg)
            val sa = sin(hdg)

            // Crisp miniature lightning-bug silhouette (pronotum + translucent wing pair + pinpoint abdomen lantern — ZERO circle halo!)
            val wingFlutter = sin(tSec * 38f + i * 1.7f) * 0.55f
            fillPaint.color = 0x55CBD5E1
            c.drawCircle(f.x - ca * 0.7f * d - sa * (1.5f + wingFlutter) * d, f.y - sa * 0.7f * d + ca * (1.5f + wingFlutter) * d, 1.1f * d, fillPaint)
            c.drawCircle(f.x - ca * 0.7f * d + sa * (1.5f + wingFlutter) * d, f.y - sa * 0.7f * d - ca * (1.5f + wingFlutter) * d, 1.1f * d, fillPaint)

            // Dark slate thorax/head
            fillPaint.color = 0xDD273038.toInt()
            c.drawCircle(f.x + ca * 1.35f * d, f.y + sa * 1.35f * d, 1.15f * d, fillPaint)

            // Pinpoint bioluminescent abdomen tip (no RadialGradient halo circle around bug!)
            val coreAlpha = (125f + pulse * 130f).toInt().coerceIn(120, 255)
            fillPaint.color = (coreAlpha shl 24) or 0x00ECFCCB
            c.drawCircle(f.x - ca * 0.85f * d, f.y - sa * 0.85f * d, (1.35f + 0.55f * pulse) * d, fillPaint)
        }
    }

    private fun stepAndDrawSongbirds(c: Canvas, w: Float, h: Float, dt: Float, tSec: Float, d: Float, isDusk: Boolean) {
        val count = if (isObdHost) 2 else songbirds.size
        for (i in 0 until count) {
            val b = songbirds[i]
            b.vy += sin(tSec * 1.4f + b.phase) * 14f * dt
            b.vy = b.vy.coerceIn(-28f * d, 28f * d)
            b.x += b.vx * dt
            b.y += b.vy * dt
            if (b.x > w + 42f * d) {
                b.x = -36f * d
                b.y = h * (0.12f + ((i * 29 + (tSec.toInt() * 7)) % 65) / 100f)
            } else if (b.x < -42f * d) {
                b.x = w + 36f * d
                b.y = h * (0.14f + ((i * 37 + (tSec.toInt() * 11)) % 65) / 100f)
            }
            if (b.y < h * 0.08f) b.vy = abs(b.vy)
            if (b.y > h * 0.82f) b.vy = -abs(b.vy)

            val facing = if (b.vx >= 0f) 1f else -1f
            val pitch = (atan2(b.vy, abs(b.vx).coerceAtLeast(1f)) * 180.0 / PI).toFloat().coerceIn(-18f, 18f)
            val flap = sin(tSec * 13.5f + b.phase) * 8.5f * d

            c.save()
            c.translate(b.x, b.y)
            c.scale(facing, 1f)
            c.rotate(pitch)
            // Proximity-only firefly rim highlight & shadow contrast when bird flies near a lightning bug!
            var birdProxI = 0f
            if (isDusk) {
                sampleFireflyProximityAt(b.x, b.y, tSec, d, proxLightScratch)
                birdProxI = proxLightScratch[0]
            }
            // Tail
            bodyPath.reset()
            bodyPath.moveTo(-4.5f * d, 0f)
            bodyPath.lineTo(-10.5f * d, -2.5f * d)
            bodyPath.lineTo(-8.5f * d, 0.2f * d)
            bodyPath.lineTo(-10.5f * d, 2.6f * d)
            bodyPath.close()
            fillPaint.color = b.colorWing
            c.drawPath(bodyPath, fillPaint)
            // Body & head
            fillPaint.color = b.colorBody
            c.drawOval(-5.5f * d, -2.6f * d, 5.2f * d, 2.6f * d, fillPaint)
            c.drawCircle(5.2f * d, -1.5f * d, 2.3f * d, fillPaint)
            // Beak
            fillPaint.color = 0xFFFACC15.toInt()
            c.drawCircle(7.8f * d, -1.4f * d, 0.9f * d, fillPaint)
            // Flapping wing
            wingPath.reset()
            wingPath.moveTo(-1.5f * d, -0.8f * d)
            wingPath.quadTo(-1.0f * d, -4.5f * d - flap * 0.7f, -5.8f * d, -4.8f * d - flap)
            wingPath.quadTo(1.6f * d, -2.2f * d - flap * 0.35f, 3.2f * d, -0.6f * d)
            wingPath.close()
            fillPaint.color = b.colorWing
            c.drawPath(wingPath, fillPaint)
            if (isDusk && birdProxI > 0.05f) {
                strokePaint.strokeWidth = 1.1f * d
                strokePaint.color = (((birdProxI * 185f).toInt().coerceIn(20, 195)) shl 24) or 0x00FEF08A
                c.drawPath(wingPath, strokePaint)
            }
            c.restore()
        }
    }

    private fun stepAndDrawHummingbirds(c: Canvas, w: Float, h: Float, dt: Float, tSec: Float, d: Float, isDusk: Boolean) {
        val count = if (isObdHost) 1 else hummingbirds.size
        for (i in 0 until count) {
            val hb = hummingbirds[i]
            val dx = hb.targetX - hb.x
            val dy = hb.targetY - hb.y
            val dist = hypot(dx, dy)
            if (dist < 14f * d) {
                hb.hoverTimer -= dt
                if (hb.hoverTimer <= 0f) {
                    val slot = ((tSec * 10f).toInt() + i * 3) % 5
                    hb.targetX = w * (0.14f + slot * 0.18f)
                    hb.targetY = h * (0.16f + ((slot * 37 + i * 23) % 58) / 100f)
                    hb.hoverTimer = 2.0f + (slot % 3) * 0.9f
                }
            } else {
                // True-to-life darting flight speed
                val dartSpeed = (165f + (i * 22f)) * d
                val step = min(dist, dartSpeed * dt)
                hb.x += (dx / dist) * step
                hb.y += (dy / dist) * step
                if (abs(dx) > 4f) hb.facing = if (dx >= 0f) 1f else -1f
            }

            val hoverBob = sin(tSec * 9.5f + hb.phase) * 2.2f * d
            val hx = hb.x
            val hy = hb.y + hoverBob

            c.save()
            c.translate(hx, hy)
            c.scale(hb.facing, 1f)
            var humProxI = 0f
            if (isDusk) {
                sampleFireflyProximityAt(hx, hy, tSec, d, proxLightScratch)
                humProxI = proxLightScratch[0]
            }
            // High-frequency figure-8 translucent wing blur
            val blurSweep = sin(tSec * 58f + hb.phase)
            fillPaint.color = 0x66D1FAE5
            c.save()
            c.rotate(-24f + blurSweep * 28f)
            c.drawOval(-2.2f * d, -10.5f * d, 4.0f * d, 0.5f * d, fillPaint)
            c.restore()
            c.save()
            c.rotate(18f - blurSweep * 24f)
            c.drawOval(-3.5f * d, -8.5f * d, 2.5f * d, 0.5f * d, fillPaint)
            c.restore()

            // Forked emerald tail
            bodyPath.reset()
            bodyPath.moveTo(-3.5f * d, 0.8f * d)
            bodyPath.lineTo(-9.5f * d, 3.6f * d)
            bodyPath.lineTo(-7.2f * d, 1.4f * d)
            bodyPath.lineTo(-9.2f * d, -0.4f * d)
            bodyPath.close()
            fillPaint.color = 0xFF047857.toInt()
            c.drawPath(bodyPath, fillPaint)

            // Iridescent emerald body (+ soft warm firefly proximity rim when hovering near a lightning bug)
            fillPaint.color = 0xFF10B981.toInt()
            c.drawOval(-4.2f * d, -2.2f * d, 3.8f * d, 2.4f * d, fillPaint)
            if (isDusk && humProxI > 0.05f) {
                strokePaint.strokeWidth = 1.0f * d
                strokePaint.color = (((humProxI * 190f).toInt().coerceIn(20, 200)) shl 24) or 0x00FEF08A
                c.drawOval(-4.2f * d, -2.2f * d, 3.8f * d, 2.4f * d, strokePaint)
            }
            // Shimmering ruby/amethyst gorget throat
            fillPaint.color = hb.gorgetCol
            c.drawCircle(3.2f * d, 0.3f * d, 1.9f * d, fillPaint)
            // Emerald crown head
            fillPaint.color = 0xFF059669.toInt()
            c.drawCircle(4.4f * d, -1.6f * d, 2.1f * d, fillPaint)
            // Needle-thin nectar beak
            strokePaint.strokeWidth = 1.0f * d
            strokePaint.color = 0xFF1E293B.toInt()
            c.drawLine(6.2f * d, -1.6f * d, 12.2f * d, -1.0f * d, strokePaint)
            // Crisp dark eye
            fillPaint.color = 0xFF020617.toInt()
            c.drawCircle(5.0f * d, -1.9f * d, 0.65f * d, fillPaint)
            c.restore()
        }
    }

    companion object {
        const val OVERLAY_TAG = "senvia_ambient_theme_overlay_v179"

        fun attachToActivity(activity: Activity) {
            val content = activity.window?.decorView?.findViewById<FrameLayout>(android.R.id.content) ?: return
            if (content.findViewWithTag<View>(OVERLAY_TAG) != null) return
            val overlay = SenviaAmbientThemeOverlayView(activity, isObdHost = false)
            content.addView(
                overlay,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            overlay.bringToFront()
        }

        fun attachToContainer(container: ViewGroup, isObdHost: Boolean = true) {
            if (container.findViewWithTag<View>(OVERLAY_TAG) != null) return
            val overlay = SenviaAmbientThemeOverlayView(container.context, isObdHost = isObdHost)
            container.addView(
                overlay,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            overlay.bringToFront()
        }
    }
}
