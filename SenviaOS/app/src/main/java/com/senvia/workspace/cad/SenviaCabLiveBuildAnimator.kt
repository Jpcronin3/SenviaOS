package com.senvia.workspace.cad

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.senvia.workspace.render.SenviaProceduralSurfaceTextures
import com.senvia.workspace.ui.SenviaUiChrome
import kotlin.math.roundToInt

/**
 * Live Real-Time Animated CAB Design Playback:
 * Opens CAD Studio and visibly animates the design lifecycle on screen:
 *   1. Progressive Napkin Sketch strokes
 *   2. First-principles Procedural Texture synthesis preview (adobe/cedar/limestone/sarsen/ochre)
 *   3. Part-by-part 3D assembly settling (explode 0.45 -> 0.01) while gently orbiting the viewport!
 */
object SenviaCabLiveBuildAnimator {
    private const val HUD_TAG = "senvia_cab_live_build_hud"
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeRunnable: Runnable? = null

    @Volatile var lastLiveArchetype: String = ""
        private set

    private class LiveSketchSwatchView(context: android.content.Context, val archId: String) : View(context) {
        var progress01: Float = 0f
            set(value) { field = value.coerceIn(0f, 1f); invalidate() }
        private val bg = Paint().apply { color = 0xEE081920.toInt() }
        private val grid = Paint().apply { color = 0x3338BDF8; strokeWidth = 1f }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SenviaUiChrome.ACCENT_GOLD; strokeWidth = 2.6f; style = Paint.Style.STROKE }
        private val texPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat().coerceAtLeast(10f)
            val h = height.toFloat().coerceAtLeast(10f)
            val d = resources.displayMetrics.density.coerceAtLeast(1f)
            canvas.drawRoundRect(0f, 0f, w, h, 8f * d, 8f * d, bg)
            for (k in 1..4) {
                canvas.drawLine(w * k / 5f, 0f, w * k / 5f, h, grid)
                canvas.drawLine(0f, h * k / 5f, w, h * k / 5f, grid)
            }
            val sketchW = w * 0.62f
            val cx = sketchW * 0.5f; val cy = h * 0.56f
            val segs: List<FloatArray> = when (archId) {
                "giza_pyramid_complex" -> listOf(
                    floatArrayOf(cx - 46f * d, cy + 20f * d, cx + 46f * d, cy + 20f * d),
                    floatArrayOf(cx - 46f * d, cy + 20f * d, cx, cy - 30f * d),
                    floatArrayOf(cx, cy - 30f * d, cx + 46f * d, cy + 20f * d),
                    floatArrayOf(cx - 24f * d, cy - 4f * d, cx + 24f * d, cy - 4f * d),
                )
                "stonehenge_sarsen_trilithon" -> listOf(
                    floatArrayOf(cx - 32f * d, cy + 22f * d, cx - 32f * d, cy - 16f * d),
                    floatArrayOf(cx + 32f * d, cy + 22f * d, cx + 32f * d, cy - 16f * d),
                    floatArrayOf(cx - 44f * d, cy - 16f * d, cx + 44f * d, cy - 16f * d),
                    floatArrayOf(cx - 44f * d, cy - 26f * d, cx + 44f * d, cy - 26f * d),
                )
                "salish_cedar_longhouse" -> listOf(
                    floatArrayOf(cx - 46f * d, cy + 20f * d, cx + 46f * d, cy + 20f * d),
                    floatArrayOf(cx - 46f * d, cy + 20f * d, cx - 46f * d, cy - 14f * d),
                    floatArrayOf(cx + 46f * d, cy + 20f * d, cx + 46f * d, cy - 14f * d),
                    floatArrayOf(cx - 52f * d, cy - 14f * d, cx + 52f * d, cy - 24f * d),
                )
                else -> listOf( // Sonoran Adobe Hut + vigas
                    floatArrayOf(cx - 42f * d, cy + 20f * d, cx + 42f * d, cy + 20f * d),
                    floatArrayOf(cx - 42f * d, cy + 20f * d, cx - 42f * d, cy - 18f * d),
                    floatArrayOf(cx + 42f * d, cy + 20f * d, cx + 42f * d, cy - 18f * d),
                    floatArrayOf(cx - 42f * d, cy - 18f * d, cx + 42f * d, cy - 18f * d),
                    floatArrayOf(cx - 10f * d, cy + 20f * d, cx - 10f * d, cy - 2f * d),
                    floatArrayOf(cx + 10f * d, cy + 20f * d, cx + 10f * d, cy - 2f * d),
                )
            }
            ink.strokeWidth = 2.1f * d
            val sketchProg = (progress01 / 0.45f).coerceIn(0f, 1f) * segs.size
            for (i in segs.indices) {
                val f = (sketchProg - i).coerceIn(0f, 1f)
                if (f <= 0f) continue
                val s = segs[i]
                canvas.drawLine(s[0], s[1], s[0] + (s[2] - s[0]) * f, s[1] + (s[3] - s[1]) * f, ink)
            }
            // Right side: live procedural texture swatch grid
            val swLeft = sketchW + 8f * d
            val swSize = (w - swLeft - 8f * d).coerceAtLeast(20f)
            val swTop = (h - swSize) * 0.5f
            val preset = presetForArchetype(archId)
            val doc = SenviaProceduralSurfaceTextures.documentFor(preset)
            val cells = 8
            val cw = swSize / cells
            val visibleRows = ((progress01 - 0.15f) / 0.45f).coerceIn(0f, 1f) * cells
            for (ry in 0 until cells) {
                if (ry > visibleRows) break
                for (rx in 0 until cells) {
                    texPaint.color = doc.sampleUvArgb(rx / cells.toFloat(), ry / cells.toFloat())
                    canvas.drawRect(swLeft + rx * cw, swTop + ry * cw, swLeft + (rx + 1) * cw, swTop + (ry + 1) * cw, texPaint)
                }
            }
        }
    }

    fun presetForArchetype(archetypeId: String): CadTexGenPreset = when (archetypeId.lowercase()) {
        "sonoran_desert_adobe_hut" -> CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK
        "salish_cedar_longhouse" -> CadTexGenPreset.SALISH_RED_CEDAR_PLANK
        "giza_pyramid_complex" -> CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR
        "stonehenge_sarsen_trilithon" -> CadTexGenPreset.SARSEN_MEGALITH_LICHEN
        "paleolithic_cave_fresco" -> CadTexGenPreset.CAVE_OCHRE_CHARCOAL_WALL
        "stewardship_optical_lantern" -> CadTexGenPreset.BRUSHED_BRASS
        else -> CadTexGenPreset.ANODIZED_6061
    }

    fun stopActiveAnimation(activity: Activity) {
        activeRunnable?.let { mainHandler.removeCallbacks(it) }
        activeRunnable = null
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        root.findViewWithTag<View>(HUD_TAG)?.let { root.removeView(it) }
    }

    fun startLiveAnimatedCabBuild(
        activity: Activity,
        tf: Typeface,
        archetypeId: String,
    ) {
        lastLiveArchetype = archetypeId
        stopActiveAnimation(activity)
        // Ensure CAD Studio overlay is open
        if (SenviaWavefrontObjCadStudioOverlay.activeCanvas() == null) {
            SenviaWavefrontObjCadStudioOverlay.open(activity)
        }
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val brief = SenviaCabGenerativeAssemblyDesigner.defaultBriefForArchetype(archetypeId)
        val fullLvl = SenviaCabGenerativeAssemblyDesigner.decideHierarchyLevel(brief)
        val allSpecs = SenviaCabGenerativeAssemblyDesigner.buildComponentSpecs(brief, fullLvl)
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return

        val hud = LinearLayout(activity).apply {
            tag = HUD_TAG
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xF606151B.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f * d, 2)
            val p = (8 * d).roundToInt(); setPadding(p, p, p, p)
            elevation = 20f * d
        }
        val titleRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val statusTv = TextView(activity).apply {
            typeface = Typeface.create(tf, Typeface.BOLD); textSize = 10.6f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "▶ Live CAB Build: ${brief.ideaTitle.replace('_', ' ')}"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleRow.addView(statusTv)
        titleRow.addView(Button(activity).apply {
            text = "✕"; textSize = 10f; minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((8 * d).roundToInt(), (3 * d).roundToInt(), (8 * d).roundToInt(), (3 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF281216.toInt(), 0xFFEF4444.toInt(), 6f * d, 1)
            setTextColor(Color.WHITE)
            setOnClickListener { stopActiveAnimation(activity) }
        })
        hud.addView(titleRow)
        val swatch = LiveSketchSwatchView(activity, archetypeId).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (80 * d).roundToInt()).apply { topMargin = (5 * d).roundToInt() }
        }
        hud.addView(swatch)
        val detailTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE; textSize = 8.4f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(0, (4 * d).roundToInt(), 0, 0)
        }
        hud.addView(detailTv)

        val lp = FrameLayout.LayoutParams((288 * d).roundToInt(), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = (212 * d).roundToInt()
        }
        root.addView(hud, lp)

        val totalSteps = 26
        var step = 0
        val runnable = object : Runnable {
            override fun run() {
                if (activity.isFinishing || activity.isDestroyed) {
                    stopActiveAnimation(activity)
                    return
                }
                val t = (step.toFloat() / totalSteps).coerceIn(0f, 1f)
                swatch.progress01 = t
                val partsShown = (1 + ((allSpecs.size - 1) * ((t - 0.15f) / 0.60f).coerceIn(0f, 1f)).roundToInt())
                    .coerceIn(1, allSpecs.size)
                val explode = (0.48f * (1f - ((t - 0.35f) / 0.60f).coerceIn(0f, 1f))).coerceAtLeast(0.01f)
                val subSpecs = allSpecs.take(partsShown)
                val asm = SenviaCabGenerativeAssemblyDesigner.synthesizeAssembly(brief, explode, subSpecs, "Live Rev", emptyList(), activity)
                val presets = subSpecs.map { SenviaProceduralSurfaceTextures.defaultPresetForMaterialId(it.materialId) }
                val painted = HashMap<Int, Int>(asm.combinedMesh.triangleCount)
                SenviaProceduralSurfaceTextures.paintCabComponentFaces(asm.combinedMesh, asm.componentRanges, presets, painted)
                SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(asm, painted)
                val yaw = 0.55f + t * 1.15f
                SenviaWavefrontObjCadStudioOverlay.activeCanvas()?.setStandardCameraView(yaw, 0.42f, 1.08f)

                val stageLabel = when {
                    t < 0.25f -> "1/4 Napkin Sketch & Proportions"
                    t < 0.55f -> "2/4 Synthesizing ${presetForArchetype(archetypeId).label} Texture"
                    t < 0.92f -> "3/4 Assembling $partsShown/${allSpecs.size} Textured Components"
                    else -> "4/4 CAB-01 Complete • ${asm.components.size} Parts Mated"
                }
                detailTv.text = "$stageLabel\nExplode: ${(explode * 100f).roundToInt()}% • Faces: ${asm.combinedMesh.triangleCount}"
                if (step < totalSteps) {
                    step++
                    mainHandler.postDelayed(this, 130L)
                } else {
                    activeRunnable = null
                }
            }
        }
        activeRunnable = runnable
        mainHandler.post(runnable)
    }
}
