package com.senvia.workspace.cad

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.ui.SenviaUiChrome
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class CadMasterStage(
    val stageNum: Int,
    val masterTitle: String,
    val principleSummary: String,
    val recommendedMode: CadRenderMode,
    val recommendedYaw: Float,
    val recommendedPitch: Float,
    val buildMesh: () -> WavefrontObjMesh,
)

/**
 * Interactive 6-stage "Masters of CAD & Industrial Design" walkthrough paired with a
 * live multi-viewpoint explorer bar (Iso NE/SW, Front/Back/Left/Right/Top/Bottom, 4-View,
 * Turntable auto-orbit that yields on touch, and Ortho/Perspective projection toggle).
 */
object SenviaCadMastersAndViewpoints {

    val STAGES: List<CadMasterStage> = listOf(
        CadMasterStage(
            stageNum = 1,
            masterTitle = "1. Vitruvius & da Vinci — Oil Lantern Vessel",
            principleSummary = "Firmitas, Utilitas, Venustas: balanced revolved silhouette with thick wall footing.",
            recommendedMode = CadRenderMode.LIT_PHONG_SOLID,
            recommendedYaw = 0.58f,
            recommendedPitch = 0.34f,
            buildMesh = {
                val prof = listOf(
                    0.00f to -0.78f,
                    0.34f to -0.76f,
                    0.40f to -0.62f,
                    0.50f to -0.26f,
                    0.44f to 0.14f,
                    0.26f to 0.38f,
                    0.24f to 0.58f,
                    0.32f to 0.66f,
                    0.18f to 0.72f,
                    0.00f to 0.76f,
                )
                SenviaCadSketchAndLatheStudio.buildLatheMesh("Master_01_Vitruvius_Vessel", prof, radialSegments = 28)
            },
        ),
        CadMasterStage(
            stageNum = 2,
            masterTitle = "2. Gaspard Monge — Orthographic L-Bracket",
            principleSummary = "Descriptive geometry: verify alignment across TOP, FRONT, RIGHT, and ISO views.",
            recommendedMode = CadRenderMode.FOUR_VIEW_BLUEPRINT,
            recommendedYaw = 0.0f,
            recommendedPitch = 0.0f,
            buildMesh = {
                val lPoly = listOf(
                    -0.68f to -0.65f,
                    0.68f to -0.65f,
                    0.68f to -0.22f,
                    -0.22f to -0.22f,
                    -0.22f to 0.68f,
                    -0.68f to 0.68f,
                )
                SenviaCadSketchAndLatheStudio.buildExtrudedContourMesh("Master_02_Monge_Bracket", lPoly, depthNorm = 0.42f, bevelNorm = 0.035f)
            },
        ),
        CadMasterStage(
            stageNum = 3,
            masterTitle = "3. Pierre Bézier & de Casteljau — Fluid Arch",
            principleSummary = "Control polygons turn hand strokes into smooth C1/C2 curves for hulls and bridges.",
            recommendedMode = CadRenderMode.PI_TESSELLATED_WIRE,
            recommendedYaw = 0.48f,
            recommendedPitch = 0.28f,
            buildMesh = {
                val ctrl = listOf(
                    -0.82f to -0.42f,
                    -0.55f to 0.28f,
                    -0.12f to 0.56f,
                    0.28f to 0.44f,
                    0.64f to 0.06f,
                    0.82f to -0.42f,
                )
                SenviaCadSketchAndLatheStudio.buildSweptTubeMesh("Master_03_Bezier_Arch", ctrl, tubeRadiusNorm = 0.095f, ringSides = 14, smoothIterations = 2)
            },
        ),
        CadMasterStage(
            stageNum = 4,
            masterTitle = "4. Bauhaus & Dieter Rams — Beveled Housing",
            principleSummary = "Less, but better: chamfered enclosure edges invite touch while honoring honest proportions.",
            recommendedMode = CadRenderMode.LIT_PHONG_SOLID,
            recommendedYaw = 0.66f,
            recommendedPitch = 0.36f,
            buildMesh = {
                val pts = ArrayList<Pair<Float, Float>>(20)
                val rx = 0.64f; val ry = 0.40f; val cr = 0.16f
                val corners = listOf(
                    (rx - cr) to (ry - cr) to 0.0,
                    (-rx + cr) to (ry - cr) to (PI * 0.5),
                    (-rx + cr) to (-ry + cr) to PI,
                    (rx - cr) to (-ry + cr) to (PI * 1.5),
                )
                for ((center, baseAng) in corners) {
                    for (k in 0..4) {
                        val a = (baseAng + k * (PI * 0.125)).toFloat()
                        pts.add((center.first + cos(a) * cr) to (center.second + sin(a) * cr))
                    }
                }
                SenviaCadSketchAndLatheStudio.buildExtrudedContourMesh("Master_04_Bauhaus_Enclosure", pts, depthNorm = 0.46f, bevelNorm = 0.055f)
            },
        ),
        CadMasterStage(
            stageNum = 5,
            masterTitle = "5. Catmull-Clark & Hadid — Manifold Torus",
            principleSummary = "Continuous watertight curvature with balanced normals and zero open boundary edges.",
            recommendedMode = CadRenderMode.ISO_128_HIDDEN_LINE,
            recommendedYaw = 0.72f,
            recommendedPitch = 0.52f,
            buildMesh = {
                SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.TORUS)
            },
        ),
        CadMasterStage(
            stageNum = 6,
            masterTitle = "6. Senvia SI Metrology — Brass & Cedar Beacon",
            principleSummary = "Multi-part assembly prepared for mass compilation, painted textures (.MTL), and Grove spawn.",
            recommendedMode = CadRenderMode.LIT_PHONG_SOLID,
            recommendedYaw = 0.54f,
            recommendedPitch = 0.30f,
            buildMesh = {
                val baseProf = listOf(
                    0.00f to -0.68f, 0.42f to -0.68f, 0.38f to -0.44f,
                    0.22f to -0.32f, 0.28f to 0.16f, 0.40f to 0.30f,
                    0.24f to 0.44f, 0.00f to 0.56f,
                )
                val body = SenviaCadSketchAndLatheStudio.buildLatheMesh("Beacon_Base", baseProf, radialSegments = 24, normalize = false)
                val ring = SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.TORUS)
                val (merged, _) = SenviaWavefrontObjIo.mergeMeshes(body, ring, 0f, 0.52f, 0f, 0.30f)
                SenviaWavefrontObjIo.buildMeshFromRaw("Master_06_Senvia_Beacon", merged.verticesXYZ, merged.triIndices, normalize = true)
            },
        ),
    )

    fun showMastersOfCadDialog(
        activity: Activity,
        tf: Typeface,
        onApplyStage: (CadMasterStage, WavefrontObjMesh) -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val scroll = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        scroll.addView(col)

        col.addView(TextView(activity).apply {
            typeface = tf
            textSize = 10.6f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Tap any stage to generate its live 3D study mesh, camera angle, and drafting mode (see MAN(7) CAD & DESIGN MASTERS)."
            setPadding(0, 0, 0, (8 * d).roundToInt())
        })

        var dlg: AlertDialog? = null
        for (stage in STAGES) {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                val cp = (10 * d).roundToInt()
                setPadding(cp, cp, cp, cp)
                background = SenviaUiChrome.roundedPanel(0xFF0A1D24.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (7 * d).roundToInt()
                }
                setOnClickListener {
                    val mesh = stage.buildMesh()
                    onApplyStage(stage, mesh)
                    dlg?.dismiss()
                    Toast.makeText(activity, "Loaded ${stage.masterTitle}", Toast.LENGTH_SHORT).show()
                }
            }
            card.addView(TextView(activity).apply {
                typeface = tf
                textSize = 10.8f
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                text = stage.masterTitle
            })
            card.addView(TextView(activity).apply {
                typeface = tf
                textSize = 9.4f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "${stage.principleSummary}\nView: ${stage.recommendedMode.shortLabel}"
            })
            col.addView(card)
        }

        dlg = AlertDialog.Builder(activity)
            .setTitle("🎓 Masters of CAD — 6-Stage Studio Guide")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .create()
        dlg.show()
    }

    fun buildViewpointExplorerStrip(
        activity: Activity,
        tf: Typeface,
        cadCanvas: WavefrontObjCadCanvasView,
        onOpenMasters: () -> Unit,
        onOpenPaintStudio: () -> Unit,
        onModeUpdated: () -> Unit,
        onOpenCabDesigner: () -> Unit = {
            SenviaCabGenerativeAssemblyDesigner.showDesignerWalkthroughDialog(activity, tf) { asm ->
                SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(asm)
            }
        },
        onOpenCircuitLab: () -> Unit = {
            SenviaCircuitDesignAndCalloutLab.showCircuitLabDialog(activity, tf) { pcbAsm ->
                SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(pcbAsm)
            }
        },
        onOpenAcademy: () -> Unit = {
            com.senvia.workspace.docs.SenviaMastersOfArtsSciencesAcademy.showAcademyDialog(activity, tf)
        },
    ): HorizontalScrollView {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val scroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (2 * d).roundToInt(), 0, (3 * d).roundToInt())
        }
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val handler = Handler(Looper.getMainLooper())
        lateinit var turntableBtn: Button
        lateinit var orthoBtn: Button

        val orbitRunnable = object : Runnable {
            override fun run() {
                if (!cadCanvas.turntableActive || !cadCanvas.isAttachedToWindow) {
                    cadCanvas.turntableActive = false
                    return
                }
                if (System.currentTimeMillis() - cadCanvas.lastUserTouchMs > 1100L) {
                    cadCanvas.yawRad += 0.022f
                    cadCanvas.onRequestGlSync?.invoke()
                    cadCanvas.invalidate()
                }
                handler.postDelayed(this, 33L)
            }
        }

        fun chip(lbl: String, stroke: Int, active: Boolean = false, onClick: () -> Unit): Button = Button(activity).apply {
            text = lbl
            typeface = tf
            textSize = 9.0f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((8 * d).roundToInt(), (5 * d).roundToInt(), (8 * d).roundToInt(), (5 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                if (active) 0xFF194852.toInt() else 0xFF07161C.toInt(),
                if (active) SenviaUiChrome.ACCENT_GOLD else stroke,
                9f * d,
                if (active) 2 else 1,
            )
            setTextColor(if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = (4 * d).roundToInt()
            }
            setOnClickListener { onClick() }
        }

        fun styleChip(btn: Button, stroke: Int, active: Boolean) {
            btn.background = SenviaUiChrome.roundedPanel(
                if (active) 0xFF194852.toInt() else 0xFF07161C.toInt(),
                if (active) SenviaUiChrome.ACCENT_GOLD else stroke,
                9f * d,
                if (active) 2 else 1,
            )
            btn.setTextColor(if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
        }

        fun snapView(yaw: Float, pitch: Float) {
            if (cadCanvas.renderMode == CadRenderMode.FOUR_VIEW_BLUEPRINT) {
                cadCanvas.renderMode = CadRenderMode.LIT_PHONG_SOLID
                onModeUpdated()
            }
            cadCanvas.setStandardCameraView(yaw, pitch, cadCanvas.zoomScale.coerceIn(0.85f, 1.35f))
        }

        row.addView(chip("🎓 Masters", 0xFFFACC15.toInt(), active = true) { onOpenMasters() })
        row.addView(chip("🎨 Paint & Texture", 0xFF34D399.toInt(), active = true) { onOpenPaintStudio() })
        row.addView(chip("🛡 CAB-01", 0xFFF97316.toInt(), active = true) {
            SenviaCadCab01PipelineBridge.showCab01CadAuditDialog(activity, tf, cadCanvas)
        })
        row.addView(chip("🏗 CAB Designer", 0xFF38BDF8.toInt(), active = true) { onOpenCabDesigner() })
        row.addView(chip("🖼 Img→CAB", 0xFF2DD4BF.toInt(), active = true) {
            SenviaCompositeImageModelingWorkflow.showCompositeModelingDialog(activity, tf) { res, bmp ->
                cadCanvas.customAlbedoBitmap = bmp
                SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(res.cabAssembly)
                onModeUpdated()
            }
        })
        row.addView(chip("✒ Stylus", 0xFFFDE047.toInt(), active = true) {
            com.senvia.workspace.stylus.SenviaStylusStudioOverlay.open(activity)
        })
        row.addView(chip("⚡ Circuit Lab", 0xFFFBBF24.toInt(), active = true) { onOpenCircuitLab() })
        row.addView(chip("🏛 Arts & Sci", 0xFFC084FC.toInt(), active = true) { onOpenAcademy() })
        row.addView(chip("Iso NE", SenviaUiChrome.PRIMARY_CYAN) { snapView(0.78f, 0.52f) })
        row.addView(chip("Iso SW", SenviaUiChrome.PRIMARY_CYAN) { snapView(-2.36f, 0.52f) })
        row.addView(chip("Front", SenviaUiChrome.BORDER_TEAL) { snapView(0.0f, 0.0f) })
        row.addView(chip("Back", SenviaUiChrome.BORDER_TEAL) { snapView(PI.toFloat(), 0.0f) })
        row.addView(chip("Left", SenviaUiChrome.BORDER_TEAL) { snapView((-PI * 0.5).toFloat(), 0.0f) })
        row.addView(chip("Right", SenviaUiChrome.BORDER_TEAL) { snapView((PI * 0.5).toFloat(), 0.0f) })
        row.addView(chip("Top", SenviaUiChrome.BORDER_TEAL) { snapView(0.0f, 1.48f) })
        row.addView(chip("Bottom", SenviaUiChrome.BORDER_TEAL) { snapView(0.0f, -1.48f) })
        row.addView(chip("4-View", 0xFF38BDF8.toInt()) {
            cadCanvas.renderMode = CadRenderMode.FOUR_VIEW_BLUEPRINT
            onModeUpdated()
            cadCanvas.invalidate()
        })

        turntableBtn = chip("🔄 Turntable", 0xFF34D399.toInt(), active = cadCanvas.turntableActive) {
            cadCanvas.turntableActive = !cadCanvas.turntableActive
            styleChip(turntableBtn, 0xFF34D399.toInt(), cadCanvas.turntableActive)
            handler.removeCallbacks(orbitRunnable)
            if (cadCanvas.turntableActive) {
                handler.postDelayed(orbitRunnable, 33L)
            }
        }
        row.addView(turntableBtn)

        orthoBtn = chip(
            if (cadCanvas.forceOrthographic3D) "📐 Ortho" else "📐 Persp",
            0xFFA78BFA.toInt(),
            active = cadCanvas.forceOrthographic3D,
        ) {
            cadCanvas.forceOrthographic3D = !cadCanvas.forceOrthographic3D
            orthoBtn.text = if (cadCanvas.forceOrthographic3D) "📐 Ortho" else "📐 Persp"
            styleChip(orthoBtn, 0xFFA78BFA.toInt(), cadCanvas.forceOrthographic3D)
            cadCanvas.onRequestGlSync?.invoke()
            cadCanvas.invalidate()
        }
        row.addView(orthoBtn)

        scroll.addView(row)
        return scroll
    }
}
