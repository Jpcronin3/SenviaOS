package com.senvia.workspace.sims

import android.content.Context
import com.senvia.workspace.config.SenviaHardwareProfileManager
import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt


// Extracted from SenviaUniversalSimOpenGlEngine.kt to stay under 100 declarations per file.

class UnderwaterReefOpenGlSurfaceView(
    context: Context,
    engine: UnderwaterReefShipwreckEngine,
) : GLSurfaceView(context) {

    val glRenderer: UnderwaterReefOpenGlRenderer = UnderwaterReefOpenGlRenderer(engine, context.applicationContext)

    init {
        this.isClickable = false
        this.isFocusable = false
        this.isFocusableInTouchMode = false
        this.setEGLContextClientVersion(2)
        this.setEGLConfigChooser(SenviaHardwareProfileManager.createSafeEglConfigChooser(context))
        this.preserveEGLContextOnPause = true
        this.setRenderer(glRenderer)
        this.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean = false
}

class UnderwaterReefOpenGlRenderer(
    private val engine: UnderwaterReefShipwreckEngine,
    private val hostContext: Context? = null,
) : GLSurfaceView.Renderer {

    private val batch = SimGlBatchRenderer(
        maxOpaqueVerts = 110000,
        maxTransVerts = 36000,
        maxLineVerts = 16000,
        maxPointVerts = 4800,
    )
    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val oceanSample = FloatArray(5)
    private val basisTmp9 = FloatArray(9)
    private var vpW: Int = 1
    private var vpH: Int = 1

    private var camX = 0f; private var camY = -18f; private var camZ = -10f
    private var cFx = 0f; private var cFy = 0f; private var cFz = 1f
    private var cUx = 0f; private var cUy = 1f; private var cUz = 0f

    private val reefGridN = 31
    private val floorGrid = FloatArray(31 * 31)
    private val glCloudDome = com.senvia.workspace.grove.SenviaGlSoftwareStyleCloudDomeRenderer()
    private val glRealTimeSky = com.senvia.workspace.render.SenviaRealTimeGlSkyRenderer()
    private val skyCols9 = FloatArray(9)

    init {
        hostContext?.let { com.senvia.workspace.sky.SenviaSkyCatalog.preload(it) }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        batch.initGlPrograms()
        glCloudDome.initGl()
        glRealTimeSky.initGl()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        vpW = width.coerceAtLeast(1)
        vpH = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, vpW, vpH)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!batch.isReady()) return
        synchronized(engine.renderSyncLock) {
            if (engine.surfaceBoatingMode) {
                renderSalishBoatingFrameGl()
                return
            }
            setupCamera()
            val solarLight = exp(-engine.depthMeters * 0.068f).coerceIn(0.014f, 1.0f)
            val nightMul = if (engine.nightBiolumMode) 0.24f else 1.0f
            val lightFloor = if (engine.floodlightsOn) (0.22f + 0.78f * solarLight) else solarLight
            val bgR = 0.018f * solarLight * nightMul
            val bgG = (0.015f + 0.34f * solarLight) * nightMul * (if (engine.floodlightsOn) 1.0f else 0.72f)
            val bgB = (0.028f + 0.52f * solarLight) * (if (engine.nightBiolumMode) 0.38f else 1.0f) * (if (engine.floodlightsOn) 1.0f else 0.78f)

            GLES20.glClearColor(bgR, bgG, bgB, 1.0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

            val aspect = vpW.toFloat() / vpH.toFloat().coerceAtLeast(1f)
            // Exact match to Underwater Reef SW/HUD focal = min(w, h) * 0.84f -> 2 * atan(0.5 / 0.84) = 61.5 deg!
            val fovY = if (vpW >= vpH) 61.5f else (61.5f / aspect).coerceIn(61.5f, 84.0f)
            Matrix.perspectiveM(projMatrix, 0, fovY, aspect, 0.35f, 210.0f)
            // Align OpenGL horizontal camera handedness with UnderwaterReefShipwreckEngine (+X = East/Right when facing +Z)
            // so pushing yaw stick RIGHT always turns RIGHT identically in both Software 3D+ and OpenGL ES 2.0!
            projMatrix[0] = -projMatrix[0]
            Matrix.setLookAtM(
                viewMatrix, 0,
                camX, camY, camZ,
                camX + cFx * 25f, camY + cFy * 25f, camZ + cFz * 25f,
                cUx, cUy, cUz,
            )
            Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

            batch.beginFrame()
            batch.eyeX = camX; batch.eyeY = camY; batch.eyeZ = camZ
            batch.sunDirX = 0.18f; batch.sunDirY = 0.96f; batch.sunDirZ = -0.20f
            batch.ambientBase = if (engine.nightBiolumMode) {
                (0.04f + (if (engine.floodlightsOn) 0.10f else 0.0f) + engine.surfaceStormLightning01 * 0.18f).coerceAtMost(0.45f)
            } else {
                (0.025f + 0.34f * lightFloor * (0.65f + 0.35f * engine.cloudCausticFactor01) + engine.surfaceStormLightning01 * 0.25f).coerceIn(0.025f, 0.52f)
            }
            batch.specGain = if (engine.floodlightsOn || solarLight > 0.25f) 0.22f else 0.05f
            val inkImmersion = engine.computeInkBlackFogImmersionAt(camX, camY, camZ)
            val effFogR = bgR * (1f - inkImmersion) + 0.015f * inkImmersion
            val effFogG = bgG * (1f - inkImmersion) + 0.018f * inkImmersion
            val effFogB = bgB * (1f - inkImmersion) + 0.028f * inkImmersion
            if (inkImmersion > 0.02f) {
                GLES20.glClearColor(effFogR, effFogG, effFogB, 1.0f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            }
            batch.fogR = effFogR; batch.fogG = effFogG; batch.fogB = effFogB
            batch.fogStart = ((if (engine.floodlightsOn) 7.2f else 3.8f + 3.4f * solarLight) * (1f - 0.72f * inkImmersion)).coerceAtLeast(1.2f)
            batch.fogSpan = ((if (engine.floodlightsOn) 46.0f else 18.0f + 28.0f * solarLight) * (1f - 0.78f * inkImmersion)).coerceAtLeast(6.5f)
            batch.maxFog = (0.94f + 0.05f * inkImmersion).coerceAtMost(0.99f)
            batch.causticGain = if (engine.nightBiolumMode) 0.02f else (0.16f * solarLight * engine.cloudCausticFactor01 * (1f - inkImmersion))
            batch.simTimeSec = engine.simTimeSec

            if (engine.floodlightsOn) {
                val beamX = engine.posX + engine.fwdX * 9.5f
                val beamY = engine.posY + engine.fwdY * 9.5f
                val beamZ = engine.posZ + engine.fwdZ * 9.5f
                batch.setPointLightA(beamX - engine.rightX * 2.2f, beamY, beamZ - engine.rightZ * 2.2f, 0.95f, 0.96f, 0.82f, 24.0f)
                batch.setPointLightB(beamX + engine.rightX * 2.2f, beamY, beamZ + engine.rightZ * 2.2f, 0.80f, 0.95f, 1.0f, 24.0f)
            }

            // Hero submersible, wreck & marine fauna BEFORE seafloor & dense kelp
            buildSubmersibleAndBathymetricSonarWave()
            buildSunkenShipwreckSalishStar()
            buildMarineFaunaOctopusAndInkCloud()
            buildDolphinsSealsBenthicAndPeerSubs3D()
            buildAbyssalTrenchFaunaAndBlackSmokers()
            buildCoralCanyonSeafloorAndKelp()
            if (engine.showOceanStreamlines) {
                buildOceanNavierStokesStreamlines()
            }
        }

        batch.flushAll(vpMatrix, lineWidthPx = 2.2f)
    }

    private fun setupCamera() {
        var bFx: Float; var bFy: Float; var bFz: Float
        var bRx: Float; var bRy: Float; var bRz: Float
        var bUx: Float; var bUy: Float; var bUz: Float
        when (engine.cameraMode) {
            SubCameraMode.SUB_DOME_VIEW -> {
                bFx = engine.fwdX; bFy = engine.fwdY; bFz = engine.fwdZ
                bRx = engine.rightX; bRy = engine.rightY; bRz = engine.rightZ
                bUx = engine.upX; bUy = engine.upY; bUz = engine.upZ
                engine.applyFreeLookRotation(bFx, bFy, bFz, bRx, bRy, bRz, bUx, bUy, bUz, basisTmp9)
                cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
                cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
                camX = engine.posX; camY = engine.posY; camZ = engine.posZ
            }
            SubCameraMode.CHASE_SUBMERSIBLE -> {
                bFx = engine.fwdX; bFy = engine.fwdY; bFz = engine.fwdZ
                bRx = engine.rightX; bRy = engine.rightY; bRz = engine.rightZ
                bUx = engine.upX; bUy = engine.upY; bUz = engine.upZ
                engine.applyFreeLookRotation(bFx, bFy, bFz, bRx, bRy, bRz, bUx, bUy, bUz, basisTmp9)
                cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
                cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
                val chaseDist = 9.5f
                camX = engine.posX - cFx * chaseDist + cUx * 2.2f
                camY = (engine.posY - cFy * chaseDist + cUy * 2.2f).coerceIn(engine.seafloorAt(engine.posX, engine.posZ) + 0.85f, -0.35f)
                camZ = engine.posZ - cFz * chaseDist + cUz * 2.2f
            }
            SubCameraMode.WRECK_SURVEY -> {
                camX = -26f; camY = -19f; camZ = 18f
                val dx = 0f - camX; val dy = -31f - camY; val dz = 41f - camZ
                val fl = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-4f)
                bFx = dx / fl; bFy = dy / fl; bFz = dz / fl
                var rx = bFz; var rz = -bFx
                val rl = hypot(rx, rz).coerceAtLeast(1e-4f)
                rx /= rl; rz /= rl
                bRx = rx; bRy = 0f; bRz = rz
                bUx = -bRz * bFy
                bUy = bRz * bFx - bRx * bFz
                bUz = bRx * bFy
                engine.applyFreeLookRotation(bFx, bFy, bFz, bRx, bRy, bRz, bUx, bUy, bUz, basisTmp9)
                cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
                cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
            }
        }
    }

    /**
     * Multi-part 3D seafloor reef assemblies (eliminating generic single-octaSphere purple diamonds):
     * 0 = Branching Staghorn Coral antlers (`Acropora cervicornis`),
     * 1 = Fluted Cluster Tube Sponges (`Aplysina archeri`) with open osculum rims,
     * 2 = Terraced Table Acropora & Ribbed Brain-Coral Colony on limestone shelf,
     * 3 = Swaying Gorgonian Sea-Fan Lattice (`Gorgonia ventalina`),
     * 4 = Weathered Basalt Reef Outcrop with Waving Sea Anemone Tentacle Crown.
     */
    private fun buildArticulatedSeafloorReef3D(cx: Float, baseY: Float, cz: Float, hash: Int) {
        val biolum = engine.nightBiolumMode
        val kind = hash % 5
        val growth = engine.reefGrowthMaturity
        val scale = (0.72f + ((hash ushr 8) % 5) * 0.16f) * growth
        val sway = sin(engine.simTimeSec * 1.55f + (hash % 19) * 0.4f)
        // Natural limestone / basalt reef holdfast plinth (never floating)
        batch.pushTaperedPrism(
            true,
            cx, baseY - 0.12f, cz,
            cx, baseY + 0.24f * scale, cz,
            0.68f * scale, 0.48f * scale, 7,
            0xFF2B3D46.toInt(), 0xFF3E565E.toInt(), capEnds = true,
        )
        when (kind) {
            0 -> {
                // 1) Zero-GC 3D Quadrivium Branching Staghorn Coral Antler Colony (`Acropora cervicornis`)
                val trunkCol = if (biolum) 0xFF06B6D4.toInt() else 0xFFE07A5F.toInt()
                val branchCol = if (biolum) 0xFF22D3EE.toInt() else 0xFFF29E74.toInt()
                val tipCol = if (biolum) 0xFFA5F3FC.toInt() else 0xFFFFF3D6.toInt()
                val qCoral3D = com.senvia.workspace.grove.SenviaQuadriviumService.cachedCoralArchetype3D(hash)
                val unitScale = (1.15f * scale * growth).coerceIn(0.45f, 2.8f)
                for (edge in qCoral3D.edges) {
                    val nA = qCoral3D.nodes[edge.fromId]
                    val nB = qCoral3D.nodes[edge.toId]
                    val x0 = cx + nA.x.toFloat() * unitScale
                    val y0 = baseY + 0.16f * scale + nA.y.toFloat() * unitScale
                    val z0 = cz + nA.z.toFloat() * unitScale
                    val x1 = cx + nB.x.toFloat() * unitScale
                    val y1 = baseY + 0.16f * scale + nB.y.toFloat() * unitScale
                    val z1 = cz + nB.z.toFloat() * unitScale
                    val r0 = (nA.radius.toFloat() * unitScale * 1.35f).coerceIn(0.03f, 0.22f)
                    val r1 = (nB.radius.toFloat() * unitScale * 1.15f).coerceIn(0.02f, 0.16f)
                    val c0 = if (edge.depth <= 1) trunkCol else branchCol
                    val c1 = if (edge.depth >= 3) tipCol else branchCol
                    batch.pushTaperedPrism(true, x0, y0, z0, x1, y1, z1, r0, r1, 5, c0, c1, capEnds = true)
                }
            }
            1 -> {
                // 2) Clustered Fluted Tube Sponges (golden-amber / crimson tubes with dark inner osculum rings)
                val baseSponge = if (biolum) 0xFF0D9488.toInt() else if ((hash and 1) == 0) 0xFFD97706.toInt() else 0xFFDC2626.toInt()
                val topSponge = if (biolum) 0xFF5EEAD4.toInt() else if ((hash and 1) == 0) 0xFFFBBF24.toInt() else 0xFFFB7185.toInt()
                val tubes = 5
                for (tIdx in 0 until tubes) {
                    val ang = tIdx * 1.2566f + (hash % 7) * 0.3f
                    val off = if (tIdx == 0) 0.04f else (0.28f + (tIdx % 2) * 0.14f) * scale
                    val bx0 = cx + cos(ang) * off
                    val bz0 = cz + sin(ang) * off
                    val tx0 = bx0 + cos(ang) * (0.14f * scale) + sway * 0.04f
                    val tz0 = bz0 + sin(ang) * (0.14f * scale)
                    val th = (0.85f + (tIdx % 3) * 0.42f) * scale
                    val rBot = (0.15f + (tIdx % 2) * 0.03f) * scale
                    val rTop = (0.21f + (tIdx % 2) * 0.04f) * scale
                    batch.pushTaperedPrism(true, bx0, baseY + 0.14f * scale, bz0, tx0, baseY + 0.14f * scale + th, tz0, rBot, rTop, 8, baseSponge, topSponge, capEnds = false)
                    batch.pushRing3D(true, tx0, baseY + 0.15f * scale + th, tz0, 0f, 1f, 0f, rTop * 0.78f, rTop * 0.24f, 10, 0xFF0F172A.toInt())
                }
            }
            2 -> {
                // 3) Terraced Table Acropora Canopy Plates & Ribbed Brain-Coral Colony
                val stemCol = 0xFF475569.toInt()
                val plateBase = if (biolum) 0xFF10B981.toInt() else 0xFF2A9D8F.toInt()
                val plateRim = if (biolum) 0xFF6EE7B7.toInt() else 0xFFE9C46A.toInt()
                for (tier in 0 until 3) {
                    val ty = baseY + (0.34f + tier * 0.36f) * scale
                    val ox = cx + (tier - 1) * 0.32f * scale
                    val oz = cz + ((tier % 2) * 0.28f - 0.14f) * scale
                    val rad = (0.88f - tier * 0.16f) * scale
                    batch.pushTaperedPrism(true, ox, baseY + 0.12f * scale, oz, ox, ty, oz, 0.18f * scale, 0.24f * scale, 6, stemCol, plateBase, capEnds = false)
                    batch.pushTaperedPrism(true, ox, ty, oz, ox, ty + 0.11f * scale, oz, rad * 0.72f, rad, 10, plateBase, plateRim, capEnds = true)
                    batch.pushRing3D(true, ox, ty + 0.12f * scale, oz, 0f, 1f, 0f, rad * 0.62f, 0.05f * scale, 10, plateRim)
                }
            }
            3 -> {
                // 4) Swaying Gorgonian Sea-Fan Lattice (radiating fan ribs + delicate cross-veins)
                val fanCol = if (biolum) 0xFF38BDF8.toInt() else 0xFFE76F51.toInt()
                val veinCol = if (biolum) 0xFFBAE6FD.toInt() else 0xFFF4A261.toInt()
                val yaw = ((hash ushr 3) % 12) * 0.52f
                val dirX = cos(yaw); val dirZ = sin(yaw)
                val flex = sway * 0.18f * scale
                val rootY = baseY + 0.22f * scale
                for (rib in -3..3) {
                    val spread = rib * 0.26f
                    val span = (1.35f - abs(rib) * 0.12f) * scale
                    val tipX = cx + dirX * (sin(spread) * span) - dirZ * flex
                    val tipY = rootY + cos(spread) * span
                    val tipZ = cz + dirZ * (sin(spread) * span) + dirX * flex
                    batch.pushTaperedPrism(true, cx, rootY, cz, tipX, tipY, tipZ, 0.065f * scale, 0.024f * scale, 5, fanCol, veinCol, capEnds = true)
                    if (rib < 3) {
                        val spN = (rib + 1) * 0.26f
                        val spanN = (1.35f - abs(rib + 1) * 0.12f) * scale
                        val midFrac = 0.62f
                        val ax = cx + (tipX - cx) * midFrac
                        val ay = rootY + (tipY - rootY) * midFrac
                        val az = cz + (tipZ - cz) * midFrac
                        val bx = cx + (dirX * (sin(spN) * spanN) - dirZ * flex) * midFrac
                        val by = rootY + (cos(spN) * spanN) * midFrac
                        val bz = cz + (dirZ * (sin(spN) * spanN) + dirX * flex) * midFrac
                        batch.pushLine(ax, ay, az, veinCol, bx, by, bz, veinCol)
                    }
                }
            }
            else -> {
                // 5) Weathered Basalt Reef Boulders + Waving Sea Anemone Tentacle Crown
                batch.pushTaperedPrism(true, cx - 0.35f * scale, baseY - 0.08f, cz + 0.18f * scale, cx - 0.22f * scale, baseY + 0.68f * scale, cz + 0.12f * scale, 0.56f * scale, 0.30f * scale, 6, 0xFF1E293B.toInt(), 0xFF475569.toInt(), capEnds = true)
                batch.pushTaperedPrism(true, cx + 0.32f * scale, baseY - 0.08f, cz - 0.20f * scale, cx + 0.25f * scale, baseY + 0.52f * scale, cz - 0.15f * scale, 0.48f * scale, 0.26f * scale, 6, 0xFF334155.toInt(), 0xFF64748B.toInt(), capEnds = true)
                val anemY = baseY + 0.68f * scale
                val anemX = cx - 0.22f * scale
                val anemZ = cz + 0.12f * scale
                val colBody = if (biolum) 0xFF0EA5E9.toInt() else 0xFFBE123C.toInt()
                val colTip = if (biolum) 0xFF67E8F9.toInt() else 0xFFFDA4AF.toInt()
                batch.pushTaperedPrism(true, anemX, anemY - 0.06f, anemZ, anemX, anemY + 0.22f * scale, anemZ, 0.22f * scale, 0.28f * scale, 8, colBody, colBody, capEnds = true)
                for (ten in 0 until 8) {
                    val ta = ten * (PI.toFloat() * 0.25f)
                    val wave = sin(engine.simTimeSec * 2.4f + ten * 0.8f) * 0.10f * scale
                    val tx = anemX + cos(ta) * (0.36f * scale) + wave
                    val tz = anemZ + sin(ta) * (0.36f * scale) + wave
                    val ty = anemY + 0.50f * scale
                    batch.pushTaperedPrism(true, anemX + cos(ta) * 0.16f * scale, anemY + 0.20f * scale, anemZ + sin(ta) * 0.16f * scale, tx, ty, tz, 0.045f * scale, 0.018f * scale, 4, colBody, colTip, capEnds = true)
                }
            }
        }
    }

    private fun buildMultiBladeKelpColumn3D(wx: Float, baseY: Float, wz: Float, hash: Int) {
        val hKelp = 6.8f + (hash % 6) * 1.35f
        val segs = 4
        var px = wx; var py = baseY; var pz = wz
        val phaseBase = (hash % 23) * 0.37f
        for (s in 0 until segs) {
            val u1 = (s + 1).toFloat() / segs.toFloat()
            val sway = sin(engine.simTimeSec * 1.45f + phaseBase + s * 0.55f) * (0.38f + 0.85f * u1)
            val nx = wx + sway
            val ny = baseY + hKelp * u1
            val nz = wz + sway * 0.52f
            val r0 = (0.16f * (1f - s * 0.16f)).coerceAtLeast(0.05f)
            val r1 = (0.16f * (1f - (s + 1) * 0.16f)).coerceAtLeast(0.04f)
            batch.pushTaperedPrism(true, px, py, pz, nx, ny, nz, r0, r1, 5, 0xFF14532D.toInt(), 0xFF22C55E.toInt(), capEnds = false)
            // Lateral Macrocystis kelp leaf blades alternating along the stipe
            val side = if ((s and 1) == 0) 1f else -1f
            val bx = nx + side * (0.72f + 0.18f * sin(engine.simTimeSec * 2.1f + s))
            val bz = nz + 0.32f * side
            batch.pushQuad(
                true,
                nx, ny - 0.12f, nz, 0xFF15803D.toInt(),
                bx, ny - 0.34f, bz, 0xFF4ADE80.toInt(),
                bx * 0.6f + nx * 0.4f, ny + 0.10f, bz * 0.6f + nz * 0.4f, 0xFF22C55E.toInt(),
                nx, ny + 0.16f, nz, 0xFF166534.toInt(),
            )
            px = nx; py = ny; pz = nz
        }
    }

    private fun buildCoralCanyonSeafloorAndKelp() {
        val cellM = 4.5f
        val snapX = floor((camX + cFx * 24f) / cellM) * cellM
        val snapZ = floor((camZ + cFz * 24f) / cellM) * cellM
        val half = reefGridN / 2

        for (rz in 0 until reefGridN) {
            val wz = snapZ + (rz - half) * cellM
            for (cx in 0 until reefGridN) {
                val wx = snapX + (cx - half) * cellM
                floorGrid[rz * reefGridN + cx] = engine.seafloorAt(wx, wz)
            }
        }

        for (rz in 0 until reefGridN - 1) {
            val wz0 = snapZ + (rz - half) * cellM
            val wz1 = wz0 + cellM
            for (cx in 0 until reefGridN - 1) {
                val wx0 = snapX + (cx - half) * cellM
                val wx1 = wx0 + cellM
                val i00 = rz * reefGridN + cx
                val y00 = floorGrid[i00]
                val y10 = floorGrid[i00 + 1]
                val y01 = floorGrid[i00 + reefGridN]
                val y11 = floorGrid[i00 + reefGridN + 1]

                val c00 = seafloorColor(y00)
                val c10 = seafloorColor(y10)
                val c11 = seafloorColor(y11)
                val c01 = seafloorColor(y01)

                val mx = 0.5f * (wx0 + wx1)
                val mz = 0.5f * (wz0 + wz1)
                if (hypot(mx - camX, mz - camZ) < 48f) {
                    val ym = engine.seafloorAt(mx, mz)
                    val cm = seafloorColor(ym)
                    batch.pushTessellatedCell4TriUpward(
                        true,
                        wx0, y00, wz0, c00,
                        wx0, y01, wz1, c01,
                        wx1, y11, wz1, c11,
                        wx1, y10, wz0, c10,
                        mx, ym, mz, cm,
                    )
                } else {
                    batch.pushAlternatingQuadUpward(
                        true,
                        wx0, y00, wz0, c00,
                        wx0, y01, wz1, c01,
                        wx1, y11, wz1, c11,
                        wx1, y10, wz0, c10,
                        rz + cx,
                    )
                }

                // Articulated 3D Coral Reefs, Tube Sponges, Gorgonian Sea Fans, Anemone Outcrops & Leafed Giant Kelp
                val h = ((wx0.toInt() * 73856093) xor (wz0.toInt() * 19349663)) and 0x7FFFFFFF
                val jx = wx0 + (((h and 15) / 15.0f) - 0.5f) * (cellM * 0.55f)
                val jz = wz0 + ((((h ushr 4) and 15) / 15.0f) - 0.5f) * (cellM * 0.55f)
                val jy = engine.seafloorAt(jx, jz)
                if (jy > -31.5f && (h % 6) == 0 && abs(jx) > 3.6f) {
                    buildArticulatedSeafloorReef3D(jx, jy, jz, h)
                } else if (jy in -30.5f..-16.5f && (h % 9) == 0) {
                    buildMultiBladeKelpColumn3D(jx, jy, jz, h)
                }
            }
        }

        // Hydrothermal Reef Vent Chimney & Rising Shimmer Plume at (-15.5, seafloor, 30.0)
        val vx = -15.5f; val vz = 30.0f
        val vy = engine.seafloorAt(vx, vz)
        batch.pushTaperedPrism(true, vx, vy, vz, vx, vy + 2.6f, vz, 1.35f, 0.55f, 7, 0xFF334155.toInt(), 0xFFB45309.toInt(), capEnds = true)
        for (p in 0 until 7) {
            val ph = ((engine.simTimeSec * 0.65f + p * 0.14f) % 1.0f)
            val py = vy + 2.6f + ph * 8.5f
            val pr = 0.42f + ph * 1.45f
            val pa = ((1f - ph) * 125f).toInt().coerceIn(14, 130)
            batch.pushOctaSphere(false, vx + sin(ph * 5f) * 0.4f, py, vz + cos(ph * 4f) * 0.4f, pr, pr * 0.7f, pr, Color.argb(pa, 148, 226, 213), Color.argb(pa, 94, 234, 212), Color.argb(pa / 2, 45, 212, 191), 6)
        }

        // Subdivided 6x6 Wave-Tessellated Overhead Ocean Surface Shimmer Mesh at Y = 0
        val surfSpan = 170f
        val surfStep = surfSpan / 6f
        val sxBase = camX - surfSpan * 0.5f
        val szBase = camZ - surfSpan * 0.5f
        val tSurf = engine.simTimeSec
        for (szIdx in 0 until 6) {
            val za = szBase + szIdx * surfStep
            val zb = za + surfStep
            for (sxIdx in 0 until 6) {
                val xa = sxBase + sxIdx * surfStep
                val xb = xa + surfStep
                val xm = 0.5f * (xa + xb)
                val zm = 0.5f * (za + zb)
                val w00 = sin(tSurf * 1.4f + xa * 0.08f + za * 0.06f) * 0.35f
                val w10 = sin(tSurf * 1.4f + xb * 0.08f + za * 0.06f) * 0.35f
                val w11 = sin(tSurf * 1.4f + xb * 0.08f + zb * 0.06f) * 0.35f
                val w01 = sin(tSurf * 1.4f + xa * 0.08f + zb * 0.06f) * 0.35f
                val wm = sin(tSurf * 1.4f + xm * 0.08f + zm * 0.06f) * 0.35f
                batch.pushTessellatedCell4TriUpward(
                    false,
                    xa, w00, za, 0x337DD3FC,
                    xb, w10, za, 0x337DD3FC,
                    xb, w11, zb, 0x33BAE6FD,
                    xa, w01, zb, 0x33BAE6FD,
                    xm, wm, zm, 0x3893E4FD,
                )
            }
        }
    }

    private fun seafloorColor(y: Float): Int = when {
        y > -12.0f -> 0xFF34A88F.toInt() // Shallow sunlit kelp lagoon
        y > -24.0f -> 0xFF2B8A7E.toInt() // Sunlit coral reef shelf
        y > -46.0f -> 0xFF216869.toInt() // Mid canyon wall
        else -> 0xFF1F2B38.toInt()       // Deep basalt abyssal hydrothermal trench
    }

    private fun buildAbyssalTrenchFaunaAndBlackSmokers() {
        val t = engine.simTimeSec
        // Deep Abyssal Black-Smoker Chimneys, Volumetric Mineral Plumes & Crimson Tube Worms (depth < -42 m)
        for (v in 0 until 4) {
            val vx = 34f + (v % 2) * 24f
            val vz = 78f + (v / 2) * 26f
            val vy = engine.seafloorAt(vx, vz)
            if (vy < -40f) {
                batch.pushRoundedCapsule3D(true, vx, vy, vz, vx, vy + 4.8f, vz, 1.85f, 0.62f, 10, 0xFF1E293B.toInt(), 0xFFB45309.toInt())
                batch.pushTaperedPrism(true, vx + 1.4f, vy, vz + 0.8f, vx + 1.7f, vy + 2.2f, vz + 0.9f, 0.14f, 0.18f, 6, 0xFFCBD5E1.toInt(), 0xFFEF4444.toInt(), capEnds = true)
                for (pl in 0 until 6) {
                    val ph = ((t * 0.45f + pl * 0.165f + v * 0.19f) % 1.0f)
                    val mA = ((1.0f - ph) * 95f).toInt().coerceIn(8, 98)
                    val mR = 0.65f + ph * 2.15f
                    batch.pushOctaSphere(
                        false,
                        vx + sin(t * 1.1f + pl + v) * 0.75f,
                        vy + 4.9f + ph * 11.5f,
                        vz + cos(t * 0.9f + pl) * 0.65f,
                        mR, mR * 0.75f, mR,
                        Color.argb(mA, 28, 36, 46), Color.argb(mA / 2, 18, 28, 36), Color.argb(mA / 4, 10, 16, 22),
                        8,
                    )
                }
            }
        }
        // Bioluminescent Jellyfish Blooms + Deep-Sea Anglerfish + Abyssal Giant Squid (live player-aware coordinates!)
        for (j in 0 until 6) {
            val jx = engine.jellyX[j]
            val jz = engine.jellyZ[j]
            val jy = engine.jellyY[j]
            val pulse = 1.0f + 0.18f * sin(t * 3.2f + j * 1.1f)
            batch.pushOctaSphere(false, jx, jy, jz, 0.72f * pulse, 0.52f / pulse, 0.72f * pulse, 0xAA38F8FF.toInt(), 0x88E879F9.toInt(), 0x446366F1, 10)
        }
        for (a in 0 until 3) {
            val ax = engine.anglerX[a]
            val az = engine.anglerZ[a]
            val ay = engine.anglerY[a]
            val aFx = sin(engine.anglerHeading[a]); val aFz = cos(engine.anglerHeading[a])
            batch.pushOctaSphere(true, ax, ay, az, 0.95f, 0.78f, 1.15f, 0xFF1E1B2E.toInt(), 0xFF14182B.toInt(), 0xFF0F172A.toInt(), 10)
            val lureR = 0.16f + 0.10f * engine.anglerLurePulse01[a]
            batch.pushOctaSphere(true, ax + aFx * 1.25f, ay + 0.92f, az + aFz * 1.25f, lureR, lureR, lureR, 0xFF67E8F9.toInt(), 0xFF22D3EE.toInt(), 0xFFFDE047.toInt(), 8)
        }
        val sx = engine.squidX
        val sz = engine.squidZ
        val sy = engine.squidY
        val sFx = sin(engine.squidHeading); val sFz = cos(engine.squidHeading)
        batch.pushRoundedCapsule3D(true, sx - sFx * 2.6f, sy, sz - sFz * 2.6f, sx + sFx * 2.2f, sy, sz + sFz * 2.2f, 0.24f, 0.88f, 10, 0xFF9F1239.toInt(), 0xFFE11D48.toInt())
    }

    private fun buildSunkenShipwreckSalishStar() {
        val wx = UnderwaterReefShipwreckEngine.WRECK_X
        val wz = UnderwaterReefShipwreckEngine.WRECK_Z
        val keelY = engine.shipwreckRestingKeelY() + 0.15f
        val listRad = 0.21f // Starboard resting list on sandy canyon floor
        val rx = cos(listRad); val ry = sin(listRad)
        val ux = -sin(listRad); val uy = cos(listRad)

        val rustHull = 0xFF6B3E2E.toInt()
        val patinaHull = 0xFF2C5E5B.toInt()
        val deckTimber = 0xFF5C4738.toInt()

        // Raked Bow Section (Z = 22..32 m) + Bowsprit & Draped Anchor Chain
        batch.pushTaperedPrism(true, wx, keelY + 4.4f, 21.5f, wx, keelY + 3.0f, 32.0f, 0.45f, 4.6f, 6, patinaHull, rustHull, capEnds = true)
        batch.pushTaperedPrism(true, wx + ux * 3.6f, keelY + 4.2f, 23.0f, wx + ux * 6.2f, keelY + 6.4f, 17.5f, 0.24f, 0.08f, 6, deckTimber, patinaHull)
        batch.pushLine(wx - rx * 1.4f, keelY + 3.2f, 22.8f, 0xFF475569.toInt(), wx - 2.6f, engine.seafloorAt(wx - 2.6f, 19.5f) + 0.1f, 19.5f, 0xFF334155.toInt())
        // Midships Open Cargo Hold + Exposed Steel Framing Ribs + Cargo Winch Drum (Z = 32..50 m)
        batch.pushOrientedBox(true, wx, keelY + 1.4f, 41.0f, 0f, 0f, 1f, rx, ry, 0f, ux, uy, 0f, 9.5f, 4.6f, 1.3f, deckTimber, rustHull, patinaHull)
        batch.pushTaperedPrism(true, wx - rx * 1.1f + ux * 2.4f, keelY + 2.0f, 46.5f, wx + rx * 1.1f + ux * 2.4f, keelY + 2.0f, 46.5f, 0.65f, 0.65f, 8, rustHull, 0xFF94A3B8.toInt(), capEnds = true)
        for (rib in 0..6) {
            val rzPos = 33.0f + rib * 2.6f
            batch.pushTaperedPrism(true, wx - rx * 4.5f, keelY + 1.2f - ry * 4.5f, rzPos, wx - rx * 4.2f + ux * 3.2f, keelY + 1.2f - ry * 4.2f + uy * 3.2f, rzPos, 0.22f, 0.16f, 4, rustHull, patinaHull)
            batch.pushTaperedPrism(true, wx + rx * 4.5f, keelY + 1.2f + ry * 4.5f, rzPos, wx + rx * 4.2f + ux * 3.2f, keelY + 1.2f + ry * 4.2f + uy * 3.2f, rzPos, 0.22f, 0.16f, 4, rustHull, patinaHull)
        }
        // Encrusted Coral Polyps along deck bulwarks
        for (cp in 0..3) {
            val czP = 30.0f + cp * 7.5f
            batch.pushOctaSphere(true, wx + rx * 4.3f + ux * 3.1f, keelY + 4.0f, czP, 0.55f, 0.45f, 0.55f, 0xFFFB7185.toInt(), 0xFF2DD4BF.toInt(), patinaHull, 6)
        }
        // Timber Wheelhouse Bridge Superstructure + Overhang Roof + Smokestack Funnel (Z = 31..39 m)
        batch.pushOrientedBox(true, wx + ux * 4.2f, keelY + 1.6f + uy * 4.2f, 34.5f, 0f, 0f, 1f, rx, ry, 0f, ux, uy, 0f, 3.1f, 2.9f, 1.8f, 0xFF785A46.toInt(), patinaHull, deckTimber)
        batch.pushOrientedBox(true, wx + ux * 6.0f, keelY + 1.6f + uy * 6.0f, 34.5f, 0f, 0f, 1f, rx, ry, 0f, ux, uy, 0f, 3.4f, 3.1f, 0.16f, deckTimber, 0xFF3E3228.toInt(), patinaHull)
        batch.pushTaperedPrism(true, wx + ux * 4.8f, keelY + 2.2f + uy * 4.8f, 39.2f, wx + ux * 10.6f, keelY + 2.2f + uy * 10.6f, 39.8f, 1.15f, 1.02f, 10, rustHull, 0xFF334155.toInt(), capEnds = true)
        // Fore & Aft Steel Masts + Crosstree Yardarms + Diagonal Shroud Rigging Cables
        val fMastTopX = wx + ux * 12.5f; val fMastTopY = keelY + 3.2f + uy * 12.5f
        val aMastTopX = wx + ux * 10.5f; val aMastTopY = keelY + 3.0f + uy * 10.5f
        batch.pushTaperedPrism(true, wx, keelY + 3.2f, 28.5f, fMastTopX, fMastTopY, 28.5f, 0.34f, 0.14f, 6, rustHull, patinaHull)
        batch.pushTaperedPrism(true, fMastTopX - rx * 3.8f, fMastTopY - ry * 3.8f - 2.4f, 28.5f, fMastTopX + rx * 3.8f, fMastTopY + ry * 3.8f - 2.4f, 28.5f, 0.16f, 0.16f, 4, patinaHull, rustHull)
        batch.pushLine(fMastTopX, fMastTopY, 28.5f, 0x8894A3B8.toInt(), wx, keelY + 5.0f, 22.0f, 0x66475569)
        batch.pushLine(fMastTopX, fMastTopY, 28.5f, 0x8894A3B8.toInt(), aMastTopX, aMastTopY, 49.0f, 0x66475569)
        batch.pushTaperedPrism(true, wx, keelY + 3.0f, 49.0f, aMastTopX, aMastTopY, 49.0f, 0.32f, 0.14f, 6, rustHull, patinaHull)
        // Stern Fantail, Rudder Post & Twin 4-Blade Bronze Propellers (Z = 50..60.8 m)
        batch.pushTaperedPrism(true, wx, keelY + 2.6f, 50.0f, wx, keelY + 2.2f, 60.5f, 4.4f, 1.3f, 6, rustHull, patinaHull, capEnds = true)
        batch.pushOrientedBox(true, wx, keelY + 1.4f, 61.1f, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 0.85f, 0.18f, 1.45f, rustHull, patinaHull, rustHull)
        for (pxSide in floatArrayOf(-1.35f, 1.35f)) {
            batch.pushRing3D(true, wx + pxSide, keelY + 1.3f, 60.6f, 0f, 0f, 1f, 0.95f, 0.22f, 12, 0xFFD97706.toInt())
            batch.pushOctaSphere(true, wx + pxSide, keelY + 1.3f, 60.6f, 0.28f, 0.28f, 0.35f, 0xFFFACC15.toInt(), 0xFFD97706.toInt(), rustHull, 6)
        }
    }

    private fun buildSubmersibleAndBathymetricSonarWave() {
        if (engine.cameraMode != SubCameraMode.SUB_DOME_VIEW) {
            val px = engine.posX; val py = engine.posY; val pz = engine.posZ
            val fx = engine.fwdX; val fy = engine.fwdY; val fz = engine.fwdZ
            val rx = engine.rightX; val ry = engine.rightY; val rz = engine.rightZ
            val ux = engine.upX; val uy = engine.upY; val uz = engine.upZ

            val cadRov = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                com.senvia.workspace.cad.CadSimHotSwapTarget.UNDERSEA_REEF,
            )
            if (cadRov != null) {
                batch.pushCompiledCadAsset(
                    asset = cadRov,
                    worldX = px, worldY = py, worldZ = pz,
                    rightX = rx, rightY = ry, rightZ = rz,
                    upX = ux, upY = uy, upZ = uz,
                    fwdX = fx, fwdY = fy, fwdZ = fz,
                    renderScaleOverride = cadRov.scaleMeters.coerceIn(1.6f, 6.5f) * 0.52f,
                )
            } else {
                // Dim submersible hull, sail, dome, skids & manipulators realistically in deep abyss when lights are off!
                val cYellow = engine.shadeSubmersibleColor(0xFFFACC15.toInt())
                val cAmber = engine.shadeSubmersibleColor(0xFFEAB308.toInt())
                val cSlate = engine.shadeSubmersibleColor(0xFF475569.toInt())
                val cDarkSlate = engine.shadeSubmersibleColor(0xFF334155.toInt())
                val cAbyss = engine.shadeSubmersibleColor(0xFF1E293B.toInt())
                val cDeep = engine.shadeSubmersibleColor(0xFF0F172A.toInt())
                val cSteel = engine.shadeSubmersibleColor(0xFFCBD5E1.toInt())
                val cSilver = engine.shadeSubmersibleColor(0xFF94A3B8.toInt())
                val cGlassA = engine.shadeSubmersibleColor(0x88BAE6FD.toInt())
                val cGlassB = engine.shadeSubmersibleColor(0x6638BDF8)
                val cGlassC = engine.shadeSubmersibleColor(0x550284C7)
                val cConsole = engine.shadeSubmersibleColor(0xFF38BDF8.toInt())
                // Yellow Triton aft composite pressure hull + tapered hydrodynamic tail cone + dorsal sail
                batch.pushOrientedEllipsoid3D(true, px - fx * 0.2f, py - fy * 0.2f, pz - fz * 0.2f, fx, fy, fz, rx, ry, rz, ux, uy, uz, 1.65f, 1.32f, 1.12f, cYellow, cAmber, cDarkSlate, 16)
                batch.pushTaperedPrism(true, px - fx * 1.1f, py - fy * 1.1f, pz - fz * 1.1f, px - fx * 2.55f, py - fy * 2.55f, pz - fz * 2.55f, 1.10f, 0.38f, 14, cAmber, cSlate, capEnds = true)
                // Dorsal conning tower + acoustic mast
                batch.pushOrientedBox(true, px - fx * 0.35f + ux * 1.25f, py - fy * 0.35f + uy * 1.25f, pz - fz * 0.35f + uz * 1.25f, fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.65f, 0.28f, 0.42f, cYellow, cDarkSlate, cAbyss)
                batch.pushTaperedPrism(true, px - fx * 0.2f + ux * 1.65f, py - fy * 0.2f + uy * 1.65f, pz - fz * 0.2f + uz * 1.65f, px - fx * 0.2f + ux * 2.35f, py - fy * 0.2f + uy * 2.35f, pz - fz * 0.2f + uz * 2.35f, 0.08f, 0.05f, 8, cSteel, cConsole, capEnds = true)
                // Clear Acrylic Pressure Sphere Dome + Titanium Equatorial Flange Ring + Interior Console
                batch.pushOrientedEllipsoid3D(false, px + fx * 1.1f, py + fy * 1.1f, pz + fz * 1.1f, fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.98f, 0.98f, 0.92f, cGlassA, cGlassB, cGlassC, 16)
                batch.pushRing3D(true, px + fx * 0.92f, py + fy * 0.92f, pz + fz * 0.92f, fx, fy, fz, 1.02f, 0.12f, 18, cSlate)
                batch.pushOrientedEllipsoid3D(true, px + fx * 0.95f, py + fy * 0.95f - 0.15f, pz + fz * 0.95f, fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.38f, 0.42f, 0.34f, cConsole, cAbyss, cDeep, 10)

                // Twin Ducted Thruster Shrouds + Bottom Landing Skids + Articulated Dual Manipulator Arms
                for (side in intArrayOf(-1, 1)) {
                    val s = side * 1.45f
                    batch.pushTaperedPrism(
                        true,
                        px + rx * s + fx * 0.8f, py - 0.55f, pz + rz * s + fz * 0.8f,
                        px + rx * s - fx * 1.3f, py - 0.55f, pz + rz * s - fz * 1.3f,
                        0.26f, 0.26f, 6, cSilver, cSlate, capEnds = true,
                    )
                    batch.pushRing3D(true, px + rx * s - fx * 1.32f, py - 0.55f, pz + rz * s - fz * 1.32f, fx, fy, fz, 0.42f, 0.08f, 10, cAbyss)
                    // Bottom tubular titanium landing skid
                    val sk = side * 0.85f
                    batch.pushTaperedPrism(
                        true,
                        px + rx * sk + fx * 1.55f - ux * 1.15f, py + ry * sk + fy * 1.55f - uy * 1.15f, pz + rz * sk + fz * 1.55f - uz * 1.15f,
                        px + rx * sk - fx * 1.65f - ux * 1.15f, py + ry * sk - fy * 1.65f - uy * 1.15f, pz + rz * sk - fz * 1.65f - uz * 1.15f,
                        0.09f, 0.09f, 6, cSlate, cSilver, capEnds = true,
                    )
                    // Front hydraulic manipulator arm (shoulder -> wrist)
                    val shX = px + fx * 0.95f + rx * (side * 0.92f) - ux * 0.68f
                    val shY = py + fy * 0.95f + ry * (side * 0.92f) - uy * 0.68f
                    val shZ = pz + fz * 0.95f + rz * (side * 0.92f) - uz * 0.68f
                    val wrX = px + fx * 2.25f + rx * (side * 0.62f) - ux * 0.88f
                    val wrY = py + fy * 2.25f + ry * (side * 0.62f) - uy * 0.88f
                    val wrZ = pz + fz * 2.25f + rz * (side * 0.62f) - uz * 0.88f
                    batch.pushTaperedPrism(true, shX, shY, shZ, wrX, wrY, wrZ, 0.09f, 0.06f, 5, cSteel, cYellow, capEnds = true)
                }
            }
            if (engine.floodlightsOn) {
                for (side in intArrayOf(-1, 1)) {
                    val lx = px + fx * 1.4f + rx * (side * 0.85f)
                    val ly = py + fy * 1.4f - 0.2f
                    val lz = pz + fz * 1.4f + rz * (side * 0.85f)
                    batch.pushTaperedPrism(
                        false,
                        lx, ly, lz,
                        lx + fx * 13.5f, ly + fy * 13.5f - 1.2f, lz + fz * 13.5f,
                        0.25f, 3.2f, 8, 0x44FEF9C3, 0x0538BDF8,
                    )
                }
            }
        }

        // Active 3D Expanding Bathymetric Sonar Wavefront + Physical Object-Reflected Return Echo Rings!
        if (engine.sonarPingAgeSec < UnderwaterReefShipwreckEngine.SONAR_ACTIVE_WINDOW_SEC) {
            val rOut = engine.sonarPingAgeSec * UnderwaterReefShipwreckEngine.SONAR_WAVE_SPEED_MPS
            if (rOut <= UnderwaterReefShipwreckEngine.SONAR_MAX_RANGE_M) {
                val frac = (rOut / UnderwaterReefShipwreckEngine.SONAR_MAX_RANGE_M).coerceIn(0f, 1f)
                val alpha = ((1.0f - frac) * 215f).toInt().coerceIn(20, 215)
                val sCol = Color.argb(alpha, 56, 248, 255)
                batch.pushRing3D(
                    opaque = false,
                    cx = engine.sonarOriginX,
                    cy = (engine.sonarOriginY - 2.2f).coerceAtLeast(engine.seafloorAt(engine.sonarOriginX, engine.sonarOriginZ) + 0.8f),
                    cz = engine.sonarOriginZ,
                    nx = 0f, ny = 1f, nz = 0f,
                    radius = rOut.coerceAtLeast(1.5f),
                    tubeHalfWidth = 0.62f,
                    segs = 32,
                    col = sCol,
                )
            }

            // Physical 3D Reflected Return Waves bouncing off Shipwreck, Coral Arch, Vent & Marine Fauna back toward Submersible!
            for (refl in engine.currentSonarReflectors()) {
                val dx = refl.worldX - engine.sonarOriginX
                val dy = refl.worldY - engine.sonarOriginY
                val dz = refl.worldZ - engine.sonarOriginZ
                val dHit = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.5f)
                if (dHit > UnderwaterReefShipwreckEngine.SONAR_MAX_RANGE_M || rOut < dHit) continue
                val rEcho = rOut - dHit
                val maxEcho = dHit + 14f
                if (rEcho > maxEcho) continue

                val fade = (1f - rEcho / maxEcho).coerceIn(0f, 1f) * refl.reflectivity01
                val eAlpha = (fade * 225f).toInt().coerceIn(22, 225)
                val echoCol = Color.argb(eAlpha, 52, 211, 153)
                val beaconCol = Color.argb(eAlpha, 250, 204, 21)

                // Vector pointing from the struck reflector back toward the submersible
                val bDx = engine.posX - refl.worldX
                val bDy = engine.posY - refl.worldY
                val bDz = engine.posZ - refl.worldZ
                val bLen = sqrt(bDx * bDx + bDy * bDy + bDz * bDz).coerceAtLeast(0.5f)
                val ux = bDx / bLen
                val uy = bDy / bLen
                val uz = bDz / bLen

                // 1) 3D wavefront ring oriented perpendicular to return path, traveling from object back to submersible!
                val travelDist = rEcho.coerceAtMost(bLen)
                val waveCx = refl.worldX + ux * travelDist
                val waveCy = refl.worldY + uy * travelDist
                val waveCz = refl.worldZ + uz * travelDist
                val waveRad = (refl.targetRadiusM * 0.65f + rEcho * 0.28f).coerceIn(0.8f, 9.5f)
                batch.pushRing3D(
                    opaque = false,
                    cx = waveCx,
                    cy = waveCy,
                    cz = waveCz,
                    nx = ux, ny = uy, nz = uz,
                    radius = waveRad,
                    tubeHalfWidth = 0.44f,
                    segs = 22,
                    col = echoCol,
                )
                // 2) Glowing golden acoustic reflection halo around the struck underwater structure/animal
                batch.pushRing3D(
                    opaque = false,
                    cx = refl.worldX,
                    cy = refl.worldY,
                    cz = refl.worldZ,
                    nx = 0f, ny = 1f, nz = 0f,
                    radius = refl.targetRadiusM,
                    tubeHalfWidth = 0.30f,
                    segs = 18,
                    col = beaconCol,
                )
            }
        }
    }

    private fun buildMarineFaunaOctopusAndInkCloud() {
        // 1. 3D Sculpted Undulating Manta Ray Mesh (cephalic lobes, diamond pectoral wings, gill slits, whip tail)
        val mx = engine.mantaX; val my = engine.mantaY; val mz = engine.mantaZ
        val mSin = sin(engine.mantaHeading); val mCos = cos(engine.mantaHeading)
        val mFx = mSin; val mFz = mCos
        val mRx = mCos; val mRz = -mSin
        val flap = sin(engine.simTimeSec * 2.7f) * 1.05f
        val dorsalCol = 0xFF1E293B.toInt()
        val ventralCol = 0xFFE2E8F0.toInt()

        batch.pushTaperedPrism(true, mx + mFx * 1.9f, my, mz + mFz * 1.9f, mx - mFx * 1.8f, my, mz - mFz * 1.8f, 0.55f, 0.25f, 6, dorsalCol, ventralCol)
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            val midSpan = 1.9f; val tipSpan = 3.6f
            val midY = my + flap * 0.35f
            val tipY = my + flap
            batch.pushQuad(
                true,
                mx + mFx * 1.4f, my, mz + mFz * 1.4f, dorsalCol,
                mx + mFx * 0.4f + mRx * s * midSpan, midY, mz + mFz * 0.4f + mRz * s * midSpan, dorsalCol,
                mx - mFx * 0.9f + mRx * s * midSpan * 0.8f, midY - 0.1f, mz - mFz * 0.9f + mRz * s * midSpan * 0.8f, ventralCol,
                mx - mFx * 1.5f, my, mz - mFz * 1.5f, ventralCol,
            )
            batch.pushTri(
                true,
                mx + mFx * 0.4f + mRx * s * midSpan, midY, mz + mFz * 0.4f + mRz * s * midSpan, dorsalCol,
                mx - mFx * 0.3f + mRx * s * tipSpan, tipY, mz - mFz * 0.3f + mRz * s * tipSpan, 0xFF38BDF8.toInt(),
                mx - mFx * 0.9f + mRx * s * midSpan * 0.8f, midY - 0.1f, mz - mFz * 0.9f + mRz * s * midSpan * 0.8f, ventralCol,
            )
            // Cephalic horn fin
            batch.pushTaperedPrism(true, mx + mFx * 1.6f + mRx * s * 0.45f, my, mz + mFz * 1.6f + mRz * s * 0.45f, mx + mFx * 2.45f + mRx * s * 0.38f, my - 0.1f, mz + mFz * 2.45f + mRz * s * 0.38f, 0.18f, 0.05f, 4, dorsalCol, ventralCol)
        }
        batch.pushLine(mx - mFx * 1.8f, my, mz - mFz * 1.8f, dorsalCol, mx - mFx * 4.4f, my - 0.2f, mz - mFz * 4.4f, dorsalCol)

        // 2. 3D Green Sea Turtle (Carapace scute plates + beaked head with eyes + all 4 articulated flippers + tail!)
        val tx = engine.turtleX; val ty = engine.turtleY; val tz = engine.turtleZ
        val tFx = sin(engine.turtleHeading); val tFz = cos(engine.turtleHeading)
        val tRx = cos(engine.turtleHeading); val tRz = -sin(engine.turtleHeading)
        batch.pushOctaSphere(true, tx, ty, tz, 0.85f, 0.38f, 1.05f, 0xFF3F6212.toInt(), 0xFF65A30D.toInt(), 0xFFFEF08A.toInt(), 10)
        // Sculpted vertebral & costal carapace scute domes
        for (scI in -1..1) {
            batch.pushOctaSphere(true, tx + tFx * (scI * 0.42f), ty + 0.33f - abs(scI) * 0.05f, tz + tFz * (scI * 0.42f), 0.30f, 0.10f, 0.28f, 0xFF4D7C0F.toInt(), 0xFF365314.toInt(), 0xFF365314.toInt(), 6)
        }
        // Head + beak + eyes + short tail
        batch.pushOctaSphere(true, tx + tFx * 1.15f, ty + 0.08f, tz + tFz * 1.15f, 0.25f, 0.22f, 0.30f, 0xFF4D7C0F.toInt(), 0xFF4D7C0F.toInt(), 0xFFD9F99D.toInt(), 7)
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            batch.pushOctaSphere(true, tx + tFx * 1.24f + tRx * s * 0.15f, ty + 0.14f, tz + tFz * 1.24f + tRz * s * 0.15f, 0.045f, 0.045f, 0.045f, 0xFF0F172A.toInt(), 0xFF0F172A.toInt(), 0xFF0F172A.toInt(), 4)
        }
        batch.pushTaperedPrism(true, tx - tFx * 0.92f, ty - 0.04f, tz - tFz * 0.92f, tx - tFx * 1.26f, ty - 0.07f, tz - tFz * 1.26f, 0.09f, 0.03f, 5, 0xFF3F6212.toInt(), 0xFF365314.toInt(), capEnds = true)
        val tFlap = sin(engine.simTimeSec * 3.4f) * 0.45f
        val tHindFlap = sin(engine.simTimeSec * 3.4f - 1.15f) * 0.22f
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            // Sweeping Fore-Flippers (Pair 1)
            batch.pushTri(
                true,
                tx + tFx * 0.55f + tRx * s * 0.65f, ty, tz + tFz * 0.55f + tRz * s * 0.65f, 0xFF4D7C0F.toInt(),
                tx + tFx * 0.25f + tRx * s * 1.78f, ty + tFlap, tz + tFz * 0.25f + tRz * s * 1.78f, 0xFF65A30D.toInt(),
                tx - tFx * 0.15f + tRx * s * 0.70f, ty - 0.06f, tz - tFz * 0.15f + tRz * s * 0.70f, 0xFFA3E635.toInt(),
            )
            // Hind Steering Paddle Flippers (Pair 2 -> 4 Fins Total!)
            batch.pushTri(
                true,
                tx - tFx * 0.52f + tRx * s * 0.50f, ty - 0.04f, tz - tFz * 0.52f + tRz * s * 0.50f, 0xFF4D7C0F.toInt(),
                tx - tFx * 0.98f + tRx * s * 0.96f, ty - 0.08f + tHindFlap, tz - tFz * 0.98f + tRz * s * 0.96f, 0xFF65A30D.toInt(),
                tx - tFx * 1.12f + tRx * s * 0.36f, ty - 0.06f, tz - tFz * 1.12f + tRz * s * 0.36f, 0xFF3F6212.toInt(),
            )
        }

        // 2B. OpenGL ES 2.0 Blacktip Reef Shark with UPRIGHT 1st & 2nd dorsal fins, gill slits, pelvic fins & heterocercal tail!
        val sx = engine.sharkX; val sy = engine.sharkY; val sz = engine.sharkZ
        val sFx = sin(engine.sharkHeading); val sFz = cos(engine.sharkHeading)
        val sRx = cos(engine.sharkHeading); val sRz = -sin(engine.sharkHeading)
        val sWag = sin(engine.simTimeSec * 4.4f) * 0.42f
        val shGrey = 0xFF546E7A.toInt(); val shBelly = 0xFFD8E4EA.toInt(); val shTip = 0xFF0F172A.toInt()
        batch.pushTaperedPrism(true, sx - sFx * 1.0f, sy, sz - sFz * 1.0f, sx + sFx * 2.1f, sy, sz + sFz * 2.1f, 0.36f, 0.08f, 10, shGrey, shBelly, capEnds = true)
        batch.pushTaperedPrism(true, sx - sFx * 2.2f + sRx * sWag, sy, sz - sFz * 2.2f + sRz * sWag, sx - sFx * 1.0f, sy, sz - sFz * 1.0f, 0.14f, 0.36f, 10, shGrey, shBelly, capEnds = true)
        // Upright vertical 1st & 2nd dorsal fins (+Y!)
        batch.pushTri(true, sx + sFx * 0.25f, sy + 0.30f, sz + sFz * 0.25f, shGrey, sx + sFx * 0.02f, sy + 1.24f, sz + sFz * 0.02f, shTip, sx - sFx * 0.44f, sy + 0.26f, sz - sFz * 0.44f, shGrey)
        batch.pushTri(true, sx - sFx * 1.25f + sRx * sWag * 0.45f, sy + 0.20f, sz - sFz * 1.25f + sRz * sWag * 0.45f, shGrey, sx - sFx * 1.48f + sRx * sWag * 0.65f, sy + 0.56f, sz - sFz * 1.48f + sRz * sWag * 0.65f, shTip, sx - sFx * 1.66f + sRx * sWag * 0.65f, sy + 0.16f, sz - sFz * 1.66f + sRz * sWag * 0.65f, shGrey)
        // Upright vertical heterocercal caudal fin (+Y upper lobe, -Y lower lobe)
        batch.pushTri(true, sx - sFx * 2.15f + sRx * sWag, sy + 0.08f, sz - sFz * 2.15f + sRz * sWag, shGrey, sx - sFx * 3.18f + sRx * sWag * 1.45f, sy + 0.98f, sz - sFz * 3.18f + sRz * sWag * 1.45f, shTip, sx - sFx * 2.42f + sRx * sWag, sy - 0.04f, sz - sFz * 2.42f + sRz * sWag, shGrey)
        batch.pushTri(true, sx - sFx * 2.15f + sRx * sWag, sy - 0.04f, sz - sFz * 2.15f + sRz * sWag, shGrey, sx - sFx * 2.86f + sRx * sWag * 1.25f, sy - 0.56f, sz - sFz * 2.86f + sRz * sWag * 1.25f, shBelly, sx - sFx * 2.42f + sRx * sWag, sy + 0.04f, sz - sFz * 2.42f + sRz * sWag, shGrey)
        // Angled lateral pectoral fins, pelvic fins, eyes & gill slits
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            batch.pushTri(true, sx + sFx * 0.65f + sRx * s * 0.24f, sy - 0.14f, sz + sFz * 0.65f + sRz * s * 0.24f, shGrey, sx + sFx * 0.12f + sRx * s * 1.18f, sy - 0.34f, sz + sFz * 0.12f + sRz * s * 1.18f, shTip, sx - sFx * 0.14f + sRx * s * 0.26f, sy - 0.16f, sz - sFz * 0.14f + sRz * s * 0.26f, shBelly)
            batch.pushTri(true, sx - sFx * 0.72f + sRx * s * 0.18f, sy - 0.18f, sz - sFz * 0.72f + sRz * s * 0.18f, shGrey, sx - sFx * 1.05f + sRx * s * 0.52f, sy - 0.32f, sz - sFz * 1.05f + sRz * s * 0.52f, shTip, sx - sFx * 1.18f + sRx * s * 0.16f, sy - 0.14f, sz - sFz * 1.18f + sRz * s * 0.16f, shBelly)
            batch.pushOctaSphere(true, sx + sFx * 1.48f + sRx * s * 0.18f, sy + 0.06f, sz + sFz * 1.48f + sRz * s * 0.18f, 0.045f, 0.045f, 0.045f, shTip, shTip, shTip, 4)
            for (g in 0 until 4) {
                val gOff = 0.84f + g * 0.11f
                batch.pushLine(sx + sFx * gOff + sRx * s * 0.27f, sy + 0.06f, sz + sFz * gOff + sRz * s * 0.27f, shTip, sx + sFx * gOff + sRx * s * 0.27f, sy - 0.12f, sz + sFz * gOff + sRz * s * 0.27f, shTip)
            }
        }

        // 3. Articulate 8-Arm x 8-Segment (72-Joint) Giant Pacific Octopus (Enteroctopus dofleini)
        val ox = engine.octoX; val oy = engine.octoY; val oz = engine.octoZ
        val oFx = sin(engine.octoHeadingRad); val oFz = cos(engine.octoHeadingRad)
        val contract = engine.octoMantleContract01
        val mantleCrimson = 0xFFB91C1C.toInt()
        val mantleCoral = 0xFFEA580C.toInt()
        val suckerIvory = 0xFFFDE68A.toInt()

        // Pulsing bulbous muscular mantle + head & golden eyes
        val mLen = 1.15f + 0.32f * contract
        val mRad = 0.72f - 0.14f * contract
        batch.pushOctaSphere(
            true,
            ox - oFx * 0.75f, oy + 0.48f, oz - oFz * 0.75f,
            mRad, mRad * 0.92f, mLen,
            mantleCrimson, mantleCoral, 0xFF7F1D1D.toInt(), 8,
        )
        batch.pushOctaSphere(true, ox, oy + 0.18f, oz, 0.52f, 0.42f, 0.52f, mantleCrimson, mantleCoral, suckerIvory, 8)

        // 8 Articulated 9-node kinematic arms + inter-brachial umbrella web + ventral suction cups
        for (arm in 0 until 8) {
            val base = arm * 9
            val nextArmBase = ((arm + 1) and 7) * 9
            // Contractile inter-brachial umbrella webbing between joint 0..2 of adjacent arms
            batch.pushTri(
                true,
                engine.octoJointX[base], engine.octoJointY[base], engine.octoJointZ[base], mantleCrimson,
                engine.octoJointX[base + 2], engine.octoJointY[base + 2], engine.octoJointZ[base + 2], mantleCoral,
                engine.octoJointX[nextArmBase + 2], engine.octoJointY[nextArmBase + 2], engine.octoJointZ[nextArmBase + 2], mantleCoral,
            )
            for (seg in 0 until 8) {
                val j0 = base + seg
                val j1 = j0 + 1
                val r0 = (0.21f * (1.0f - seg / 9.2f)).coerceAtLeast(0.03f)
                val r1 = (0.21f * (1.0f - (seg + 1) / 9.2f)).coerceAtLeast(0.02f)
                batch.pushTaperedPrism(
                    true,
                    engine.octoJointX[j0], engine.octoJointY[j0], engine.octoJointZ[j0],
                    engine.octoJointX[j1], engine.octoJointY[j1], engine.octoJointZ[j1],
                    r0, r1, 5, mantleCrimson, if (seg >= 5) mantleCoral else mantleCrimson,
                )
                if (seg in 1..6) {
                    batch.pushPoint(
                        engine.octoJointX[j0],
                        engine.octoJointY[j0] - r0 * 0.85f,
                        engine.octoJointZ[j0],
                        suckerIvory,
                        3.6f,
                    )
                }
            }
        }

        // 4. Concentric Volumetric Black-Fog Octopus Ink Cloud (dense black core + diffusing outer black-fog veil!)
        for (k in 0 until engine.inkBillowCount) {
            if (!engine.inkActive[k]) continue
            val lifeFrac = (engine.inkAgeSec[k] / engine.inkMaxLifeSec[k].coerceAtLeast(0.5f)).coerceIn(0f, 1f)
            val coreAlpha = ((1.0f - lifeFrac * lifeFrac) * 238f).toInt().coerceIn(18, 242)
            val veilAlpha = (coreAlpha * 0.44f).toInt().coerceIn(10, 132)
            val rad = engine.inkRadiusM[k]
            val inkCore = Color.argb(coreAlpha, 5, 6, 10)
            val inkVeil = Color.argb(veilAlpha, 8, 10, 15)
            batch.pushOctaSphere(
                opaque = false,
                cx = engine.inkX[k], cy = engine.inkY[k], cz = engine.inkZ[k],
                rx = rad * 0.78f, ry = rad * 0.68f, rz = rad * 0.78f,
                colTop = inkCore, colMid = inkCore, colBot = inkCore,
                lonSegs = 8,
            )
            batch.pushOctaSphere(
                opaque = false,
                cx = engine.inkX[k], cy = engine.inkY[k], cz = engine.inkZ[k],
                rx = rad * 1.28f, ry = rad * 1.08f, rz = rad * 1.28f,
                colTop = inkVeil, colMid = inkVeil, colBot = inkVeil,
                lonSegs = 8,
            )
        }

        // 5. 3D Articulated Carangiform Boids Schooling Reef Fish (3D snout, mid-body, flexing peduncle, forked tail & dorsal fin!)
        for (i in 0 until UnderwaterReefShipwreckEngine.FISH_COUNT) {
            val fx = engine.fishX[i]; val fy = engine.fishY[i]; val fz = engine.fishZ[i]
            val hdg = engine.fishHeading[i]
            val pitch = engine.fishPitch[i]
            val cp = cos(pitch); val spP = sin(pitch)
            val fwdX = sin(hdg) * cp; val fwdY = spP; val fwdZ = cos(hdg) * cp
            val latX = cos(hdg); val latZ = -sin(hdg)
            val phase = engine.fishTailPhase[i]
            val pedFlex = sin(phase - 0.85f) * 0.13f
            val tailFlex = sin(phase - 1.55f) * 0.22f

            val fCol = when (engine.fishSpecies[i] % 3) {
                0 -> 0xFFFACC15.toInt()
                1 -> 0xFF38BDF8.toInt()
                else -> 0xFFFB7185.toInt()
            }
            val bellyCol = 0xFFF1F5F9.toInt()
            val snoutX = fx + fwdX * 0.42f; val snoutY = fy + fwdY * 0.42f; val snoutZ = fz + fwdZ * 0.42f
            val midX = fx + fwdX * 0.04f; val midY = fy + fwdY * 0.04f; val midZ = fz + fwdZ * 0.04f
            val pedX = fx - fwdX * 0.28f + latX * pedFlex
            val pedY = fy - fwdY * 0.28f
            val pedZ = fz - fwdZ * 0.28f + latZ * pedFlex

            batch.pushTaperedPrism(true, snoutX, snoutY, snoutZ, midX, midY, midZ, 0.035f, 0.15f, 6, fCol, bellyCol)
            batch.pushTaperedPrism(true, midX, midY, midZ, pedX, pedY, pedZ, 0.15f, 0.055f, 6, fCol, bellyCol)
            // Forked oscillating caudal fin + dorsal fin
            val tailTopX = fx - fwdX * 0.52f + latX * tailFlex
            val tailTopZ = fz - fwdZ * 0.52f + latZ * tailFlex
            val tailNotchX = fx - fwdX * 0.44f + latX * tailFlex * 0.85f
            val tailNotchZ = fz - fwdZ * 0.44f + latZ * tailFlex * 0.85f
            batch.pushTri(true, pedX, pedY, pedZ, fCol, tailTopX, fy - fwdY * 0.52f + 0.18f, tailTopZ, fCol, tailNotchX, fy - fwdY * 0.44f, tailNotchZ, bellyCol)
            batch.pushTri(true, pedX, pedY, pedZ, fCol, tailNotchX, fy - fwdY * 0.44f, tailNotchZ, bellyCol, tailTopX, fy - fwdY * 0.52f - 0.18f, tailTopZ, fCol)
            batch.pushTri(true, midX, midY + 0.13f, midZ, fCol, fx - fwdX * 0.12f, fy + 0.26f, fz - fwdZ * 0.12f, fCol, pedX, pedY + 0.04f, pedZ, bellyCol)
        }

        // 6. Articulated 3D Humpback Whale (`Megaptera novaeangliae`) & Continuous Sea Otters (`Enhydra lutris`) + Water Surface (`wy = 0.0f`)
        buildArticulatedHumpbackWhale3D()
        buildOverheadWaterSurfaceAndSeaOttersGl()

        for (b in 0 until UnderwaterReefShipwreckEngine.BUBBLE_COUNT) {
            batch.pushPoint(engine.bubX[b], engine.bubY[b], engine.bubZ[b], 0xCCBAE6FD.toInt(), 5.4f)
        }
    }

    private fun buildArticulatedHumpbackWhale3D() {
        val wx = engine.whaleX
        val wz = engine.whaleZ
        val wy = engine.whaleY
        val hdg = engine.whaleHeading
        val fwdX = sin(hdg); val fwdZ = cos(hdg)
        val latX = cos(hdg); val latZ = -sin(hdg)
        val flukePhase = engine.simTimeSec * 1.75f

        val whaleTop = 0xFF1E293B.toInt()
        val whaleSide = 0xFF334155.toInt()
        val bellyCream = 0xFFD8E3EE.toInt()

        val spineS = floatArrayOf(5.8f, 4.4f, 2.8f, 1.0f, -0.8f, -2.6f, -4.2f, -5.5f, -6.7f)
        val spineR = floatArrayOf(0.45f, 1.05f, 1.48f, 1.56f, 1.38f, 1.05f, 0.72f, 0.44f, 0.28f)
        val stX = FloatArray(9); val stY = FloatArray(9); val stZ = FloatArray(9)
        for (i in 0 until 9) {
            val uAft = (5.8f - spineS[i]) / 12.5f
            val waveY = sin(flukePhase - uAft * 2.5f) * (0.12f + 0.85f * uAft * uAft)
            stX[i] = wx + fwdX * spineS[i]
            stY[i] = wy + waveY
            stZ[i] = wz + fwdZ * spineS[i]
        }
        for (i in 0 until 8) {
            batch.pushTaperedPrism(
                true,
                stX[i], stY[i], stZ[i],
                stX[i + 1], stY[i + 1], stZ[i + 1],
                spineR[i], spineR[i + 1], 10,
                whaleTop, whaleSide, capEnds = (i == 0 || i == 7),
            )
            if (i in 1..4) {
                // Pleated ventral throat baleen belly shield
                batch.pushTaperedPrism(
                    true,
                    stX[i], stY[i] - spineR[i] * 0.46f, stZ[i],
                    stX[i + 1], stY[i + 1] - spineR[i + 1] * 0.46f, stZ[i + 1],
                    spineR[i] * 0.62f, spineR[i + 1] * 0.62f, 8,
                    bellyCream, bellyCream, capEnds = true,
                )
            }
        }
        // Rostrum sensory tubercles along head crown + twin dark eyes
        for (tb in 0..3) {
            val rf = 4.9f - tb * 0.65f
            batch.pushOctaSphere(true, wx + fwdX * rf, wy + 0.75f + tb * 0.16f, wz + fwdZ * rf, 0.16f, 0.12f, 0.16f, whaleSide, whaleTop, whaleTop, 6)
        }
        // Dorsal hump & curved dorsal fin
        batch.pushTri(
            true,
            wx - fwdX * 1.1f, wy + 1.15f, wz - fwdZ * 1.1f, whaleTop,
            wx - fwdX * 2.2f, wy + 2.15f, wz - fwdZ * 2.2f, whaleSide,
            wx - fwdX * 2.7f, wy + 1.00f, wz - fwdZ * 2.7f, whaleTop,
        )
        // Massive scalloped white-edged pectoral flippers
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            val finSwing = cos(flukePhase - 0.5f) * 0.48f
            val shX = wx + fwdX * 2.1f + latX * (s * 1.15f)
            val shY = wy - 0.35f
            val shZ = wz + fwdZ * 2.1f + latZ * (s * 1.15f)
            val elX = wx + fwdX * 0.4f + latX * (s * 2.85f)
            val elY = wy - 0.95f + finSwing * 0.45f
            val elZ = wz + fwdZ * 0.4f + latZ * (s * 2.85f)
            val tipX = wx - fwdX * 1.85f + latX * (s * 4.45f)
            val tipY = wy - 1.35f + finSwing
            val tipZ = wz - fwdZ * 1.85f + latZ * (s * 4.45f)
            batch.pushTaperedPrism(true, shX, shY, shZ, elX, elY, elZ, 0.42f, 0.28f, 6, bellyCream, whaleSide, capEnds = true)
            batch.pushTaperedPrism(true, elX, elY, elZ, tipX, tipY, tipZ, 0.28f, 0.08f, 6, bellyCream, bellyCream, capEnds = true)
        }
        // Notched horizontal caudal tail flukes undulating at peduncle
        val tx0 = stX[8]; val ty0 = stY[8]; val tz0 = stZ[8]
        val tTipBackX = tx0 - fwdX * 1.55f; val tTipBackZ = tz0 - fwdZ * 1.55f
        val notchX = tx0 - fwdX * 0.85f; val notchZ = tz0 - fwdZ * 0.85f
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            val fX = tTipBackX + latX * (s * 2.95f)
            val fZ = tTipBackZ + latZ * (s * 2.95f)
            batch.pushTri(true, tx0, ty0, tz0, whaleTop, fX, ty0 + 0.15f, fZ, whaleSide, notchX, ty0, notchZ, whaleTop)
            batch.pushTri(true, tx0, ty0, tz0, bellyCream, notchX, ty0 - 0.06f, notchZ, bellyCream, fX, ty0 - 0.12f, fZ, whaleSide)
        }
        // Whale song harmonic ring & blowhole stream
        val songR = 4.0f + ((engine.simTimeSec * 4.2f) % 10.0f)
        batch.pushRing3D(false, stX[0], stY[0], stZ[0], fwdX, 0.1f, fwdZ, songR, 0.12f, 20, 0x55FDE047)
    }

    private fun buildOverheadWaterSurfaceAndSeaOttersGl() {
        // 1. Shimmering 3D Overhead Water Surface Mesh at `wy = 0.0f` with Snell's Window sky refraction
        val cell = 5.0f
        val halfG = 6
        val snapX = kotlin.math.floor(camX / cell) * cell
        val snapZ = kotlin.math.floor(camZ / cell) * cell
        val t = engine.simTimeSec
        for (gz in -halfG until halfG) {
            val z0 = snapZ + gz * cell
            val z1 = z0 + cell
            for (gx in -halfG until halfG) {
                val x0 = snapX + gx * cell
                val x1 = x0 + cell
                val mx = 0.5f * (x0 + x1)
                val mz = 0.5f * (z0 + z1)
                val horizDist = hypot(mx - camX, mz - camZ)
                val vertDist = (0.0f - camY).coerceAtLeast(0.6f)
                val snellFrac = (1.0f - (horizDist / (vertDist * 1.35f + 2.5f))).coerceIn(0f, 1f)
                val w00 = 0.14f * sin(x0 * 0.42f + t * 2.1f) * cos(z0 * 0.38f - t * 1.6f)
                val w10 = 0.14f * sin(x1 * 0.42f + t * 2.1f) * cos(z0 * 0.38f - t * 1.6f)
                val w11 = 0.14f * sin(x1 * 0.42f + t * 2.1f) * cos(z1 * 0.38f - t * 1.6f)
                val w01 = 0.14f * sin(x0 * 0.42f + t * 2.1f) * cos(z1 * 0.38f - t * 1.6f)
                val surfCol = if (engine.nightBiolumMode) {
                    Color.argb(136, 36, 94, 138)
                } else {
                    Color.argb(
                        (88 + (92 * snellFrac).toInt()).coerceIn(72, 184),
                        (66 + (132 * snellFrac).toInt()).coerceIn(42, 224),
                        (168 + (74 * snellFrac).toInt()).coerceIn(120, 250),
                        (208 + (44 * snellFrac).toInt()).coerceIn(160, 255),
                    )
                }
                batch.pushQuadExplicitNormal(
                    false, 0f, -1f, 0f,
                    x0, w00, z0, surfCol,
                    x1, w10, z0, surfCol,
                    x1, w11, z1, surfCol,
                    x0, w01, z1, surfCol,
                )
            }
        }

        // Surface splash rings where diving Sea Otters break `wy = 0.0f`
        for (o in 0 until engine.otterCount) {
            val age = engine.otterSplashAgeSec[o]
            if (age < 3.6f) {
                val frac = (age / 3.6f).coerceIn(0f, 1f)
                val rad = 0.45f + frac * 3.4f
                val alpha = ((1f - frac) * 185f).toInt().coerceIn(16, 190)
                batch.pushRing3D(false, engine.otterSplashX[o], 0.02f, engine.otterSplashZ[o], 0f, 1f, 0f, rad, 0.06f, 18, Color.argb(alpha, 212, 248, 255))
            }
        }

        // 2. Articulated 3D Diving Sea Otters (`Enhydra lutris`) with dexterous forearms, 4-digit hands/paws, ears, nose & whiskers!
        for (o in 0 until engine.otterCount) {
            if (!engine.otterActive[o]) continue
            val ox = engine.otterX[o]; val oy = engine.otterY[o]; val oz = engine.otterZ[o]
            val hdg = engine.otterHeading[o]
            val pitch = engine.otterPitch[o]
            val cp = cos(pitch); val sp = sin(pitch)
            val fx = sin(hdg) * cp; val fy = sp; val fz = cos(hdg) * cp
            val rx = cos(hdg); val rz = -sin(hdg)
            val ux = -sin(hdg) * sp; val uy = cp; val uz = -cos(hdg) * sp
            val phase = engine.otterSpinePhase[o]
            val hasUrchin = engine.otterHasUrchin[o]

            val furDark = 0xFF4A3020.toInt()
            val furMid = 0xFF6B4630.toInt()
            val bellyTan = 0xFF9C7B5C.toInt()
            val headCream = 0xFFD6C3A5.toInt()
            val flipperCol = 0xFF2E1D12.toInt()
            val pawPadCol = 0xFF20130C.toInt()
            val noseCol = 0xFF140E0A.toInt()
            val whiskerCol = 0xFFF1E8DC.toInt()

            val segOff = floatArrayOf(0.56f, 0.20f, -0.22f, -0.62f, -1.08f)
            val segRad = floatArrayOf(0.18f, 0.23f, 0.21f, 0.14f, 0.052f)
            for (s in 0 until 4) {
                val w0 = sin(phase - s * 0.75f) * 0.085f
                val w1 = sin(phase - (s + 1) * 0.75f) * 0.085f
                batch.pushTaperedPrism(
                    true,
                    ox + fx * segOff[s] + ux * w0, oy + fy * segOff[s] + uy * w0, oz + fz * segOff[s] + uz * w0,
                    ox + fx * segOff[s + 1] + ux * w1, oy + fy * segOff[s + 1] + uy * w1, oz + fz * segOff[s + 1] + uz * w1,
                    segRad[s], segRad[s + 1], 8, if (s == 0) headCream else furMid, if (s <= 1) bellyTan else furDark, capEnds = true,
                )
            }
            // Grizzled head + rounded muzzle + dark diamond nose + rounded ears + eyes + whiskers
            val hx = ox + fx * 0.69f; val hy = oy + fy * 0.69f; val hz = oz + fz * 0.69f
            batch.pushOctaSphere(true, hx, hy, hz, 0.19f, 0.17f, 0.20f, headCream, headCream, furMid, 8)
            batch.pushOctaSphere(true, hx + fx * 0.16f, hy + fy * 0.16f - uy * 0.01f, hz + fz * 0.16f, 0.10f, 0.08f, 0.10f, headCream, bellyTan, furMid, 6)
            batch.pushOctaSphere(true, hx + fx * 0.24f, hy + fy * 0.24f + uy * 0.02f, hz + fz * 0.24f, 0.045f, 0.038f, 0.042f, noseCol, noseCol, noseCol, 5)
            for (side in intArrayOf(-1, 1)) {
                val sf = side.toFloat()
                // Rounded ear
                batch.pushOctaSphere(
                    true,
                    hx - fx * 0.06f + rx * sf * 0.16f + ux * 0.12f,
                    hy - fy * 0.06f + uy * 0.12f,
                    hz - fz * 0.06f + rz * sf * 0.16f + uz * 0.12f,
                    0.052f, 0.055f, 0.042f, furDark, furMid, furDark, 5,
                )
                // Glossy dark eye
                batch.pushOctaSphere(
                    true,
                    hx + fx * 0.11f + rx * sf * 0.11f + ux * 0.06f,
                    hy + fy * 0.11f + uy * 0.06f,
                    hz + fz * 0.11f + rz * sf * 0.11f + uz * 0.06f,
                    0.032f, 0.032f, 0.032f, noseCol, noseCol, noseCol, 4,
                )
                // Pale vibrissae whiskers (3 per cheek)
                for (wk in -1..1) {
                    val mx0 = hx + fx * 0.19f + rx * sf * 0.07f + ux * (wk * 0.02f)
                    val my0 = hy + fy * 0.19f + uy * (wk * 0.02f)
                    val mz0 = hz + fz * 0.19f + rz * sf * 0.07f + uz * (wk * 0.02f)
                    batch.pushLine(
                        mx0, my0, mz0, whiskerCol,
                        mx0 + rx * sf * 0.18f - fx * 0.03f, my0 + uy * (wk * 0.04f), mz0 + rz * sf * 0.18f - fz * 0.03f, whiskerCol,
                    )
                }

                // Articulated Forearm + Dexterous Front Hand/Paw (palm + 4 splayed finger digits!)
                val reachWave = if (hasUrchin) 0f else sin(phase * 1.15f + sf * 0.9f) * 0.06f
                val shX = ox + fx * 0.42f + rx * sf * 0.17f - ux * 0.06f
                val shY = oy + fy * 0.42f - uy * 0.06f
                val shZ = oz + fz * 0.42f + rz * sf * 0.17f - uz * 0.06f
                val elX = ox + fx * 0.34f + rx * sf * 0.25f - ux * 0.15f
                val elY = oy + fy * 0.34f - uy * 0.15f
                val elZ = oz + fz * 0.34f + rz * sf * 0.25f - uz * 0.15f
                val pawLat = if (hasUrchin) 0.105f else 0.145f
                val pawFwd = if (hasUrchin) 0.36f else (0.44f + reachWave)
                val pawDn = if (hasUrchin) 0.21f else (0.19f + abs(reachWave) * 0.5f)
                val wrX = ox + fx * pawFwd + rx * sf * pawLat - ux * pawDn
                val wrY = oy + fy * pawFwd - uy * pawDn
                val wrZ = oz + fz * pawFwd + rz * sf * pawLat - uz * pawDn

                batch.pushTaperedPrism(true, shX, shY, shZ, elX, elY, elZ, 0.062f, 0.052f, 6, furMid, furDark, capEnds = true)
                batch.pushTaperedPrism(true, elX, elY, elZ, wrX, wrY, wrZ, 0.050f, 0.042f, 6, furMid, flipperCol, capEnds = true)
                // Broad rounded hand/paw palm pad
                val palmX = wrX - rx * sf * 0.030f + fx * 0.036f
                val palmY = wrY + fy * 0.036f - uy * 0.014f
                val palmZ = wrZ - rz * sf * 0.030f + fz * 0.036f
                batch.pushOctaSphere(true, palmX, palmY, palmZ, 0.055f, 0.034f, 0.062f, pawPadCol, flipperCol, pawPadCol, 6)
                // 4 articulated splayed finger digits per hand!
                for (dig in 0..3) {
                    val fan = (dig - 1.5f) * 0.025f
                    val dTipX = palmX - rx * sf * 0.048f + fx * (0.052f + fan)
                    val dTipY = palmY + fy * 0.052f - uy * 0.015f + uy * (fan * 0.4f)
                    val dTipZ = palmZ - rz * sf * 0.048f + fz * (0.052f + fan)
                    batch.pushTaperedPrism(true, palmX, palmY, palmZ, dTipX, dTipY, dTipZ, 0.016f, 0.009f, 4, pawPadCol, flipperCol, capEnds = true)
                }

                // Broad Webbed Hind Flippers (dual toe fan)
                val kick = sin(phase + sf * 0.7f) * 0.16f
                val bx = ox - fx * 0.56f + rx * sf * 0.14f
                val by = oy - fy * 0.56f
                val bz = oz - fz * 0.56f + rz * sf * 0.14f
                batch.pushTri(
                    true,
                    bx, by, bz, flipperCol,
                    bx - fx * 0.30f + rx * sf * 0.27f, by + uy * kick, bz - fz * 0.30f + rz * sf * 0.27f, pawPadCol,
                    bx - fx * 0.38f + rx * sf * 0.15f, by + uy * kick * 1.1f, bz - fz * 0.38f + rz * sf * 0.15f, flipperCol,
                )
                batch.pushTri(
                    true,
                    bx, by, bz, flipperCol,
                    bx - fx * 0.38f + rx * sf * 0.15f, by + uy * kick * 1.1f, bz - fz * 0.38f + rz * sf * 0.15f, flipperCol,
                    bx - fx * 0.34f + rx * sf * 0.04f, by + uy * kick, bz - fz * 0.34f + rz * sf * 0.04f, pawPadCol,
                )
            }
            if (hasUrchin) {
                batch.pushOctaSphere(
                    true,
                    ox + fx * 0.36f - ux * 0.21f, oy + fy * 0.36f - uy * 0.21f, oz + fz * 0.36f - uz * 0.21f,
                    0.11f, 0.09f, 0.11f, 0xFFA855F7.toInt(), 0xFF7E22CE.toInt(), 0xFF581C87.toInt(), 7,
                )
            }
        }
    }

    private fun buildDolphinsSealsBenthicAndPeerSubs3D() {
        val t = engine.simTimeSec

        // 1. Live Player-Aware 3D Bottlenose Dolphin Pod (melon dome, pectoral flippers, eyes, falcate dorsal & tail flukes)
        for (di in 0 until 2) {
            val dx = engine.dolphinX[di]
            val dy = engine.dolphinY[di]
            val dz = engine.dolphinZ[di]
            val hdg = engine.dolphinHeading[di]
            val fx = sin(hdg); val fz = cos(hdg)
            val rx = cos(hdg); val rz = -sin(hdg)
            val flukeY = sin(t * 6.5f + di) * 0.24f
            val bodyCol = 0xFF64748B.toInt()
            val dorsalCol = 0xFF475569.toInt()
            val bellyCol = 0xFFE2E8F0.toInt()
            batch.pushTaperedPrism(true, dx + fx * 1.15f, dy, dz + fz * 1.15f, dx + fx * 0.35f, dy, dz + fz * 0.35f, 0.16f, 0.39f, 9, bodyCol, bellyCol, capEnds = true)
            batch.pushTaperedPrism(true, dx + fx * 0.35f, dy, dz + fz * 0.35f, dx - fx * 1.05f, dy + flukeY * 0.4f, dz - fz * 1.05f, 0.39f, 0.11f, 9, bodyCol, bellyCol, capEnds = true)
            // Rounded melon forehead + rostrum beak + falcate dorsal fin + swept pectoral flippers + eyes + tail flukes
            batch.pushOctaSphere(true, dx + fx * 1.02f, dy + 0.08f, dz + fz * 1.02f, 0.20f, 0.19f, 0.24f, bodyCol, bodyCol, bellyCol, 7)
            batch.pushTaperedPrism(true, dx + fx * 1.15f, dy - 0.04f, dz + fz * 1.15f, dx + fx * 1.72f, dy - 0.05f, dz + fz * 1.72f, 0.11f, 0.04f, 6, bodyCol, bellyCol, capEnds = true)
            batch.pushTri(true, dx + fx * 0.15f, dy + 0.32f, dz + fz * 0.15f, dorsalCol, dx - fx * 0.25f, dy + 0.80f, dz - fz * 0.25f, dorsalCol, dx - fx * 0.40f, dy + 0.30f, dz - fz * 0.40f, dorsalCol)
            for (side in intArrayOf(-1, 1)) {
                val sf = side.toFloat()
                // Swept pectoral flippers
                batch.pushTri(
                    true,
                    dx + fx * 0.48f + rx * sf * 0.26f, dy - 0.12f, dz + fz * 0.48f + rz * sf * 0.26f, dorsalCol,
                    dx + fx * 0.04f + rx * sf * 0.78f, dy - 0.36f, dz + fz * 0.04f + rz * sf * 0.78f, dorsalCol,
                    dx + fx * 0.12f + rx * sf * 0.28f, dy - 0.18f, dz + fz * 0.12f + rz * sf * 0.28f, bellyCol,
                )
                // Dark eyes
                batch.pushOctaSphere(true, dx + fx * 1.08f + rx * sf * 0.16f, dy + 0.04f, dz + fz * 1.08f + rz * sf * 0.16f, 0.036f, 0.036f, 0.036f, 0xFF0F172A.toInt(), 0xFF0F172A.toInt(), 0xFF0F172A.toInt(), 4)
            }
            batch.pushTri(true, dx - fx * 1.05f, dy + flukeY * 0.4f, dz - fz * 1.05f, dorsalCol, dx - fx * 1.50f + rx * 0.48f, dy + flukeY, dz - fz * 1.50f + rz * 0.48f, dorsalCol, dx - fx * 1.50f - rx * 0.48f, dy + flukeY, dz - fz * 1.50f - rz * 0.48f, dorsalCol)
        }

        // 2. Live Player-Aware 3D Harbor Seals (articulated fore-flippers, snout, eyes, whiskers & sweeping hind flippers)
        for (si in 0 until 2) {
            val sx = engine.sealX[si]
            val sy = engine.sealY[si]
            val sz = engine.sealZ[si]
            val hdg = engine.sealHeading[si]
            val fx = sin(hdg); val fz = cos(hdg)
            val rx = cos(hdg); val rz = -sin(hdg)
            val kick = sin(t * 5.2f + si * 1.7f) * 0.18f
            val sealCol = 0xFF78716C.toInt()
            val sealLight = 0xFFA8A29E.toInt()
            val sealDark = 0xFF57534E.toInt()
            batch.pushTaperedPrism(true, sx + fx * 0.72f, sy + 0.06f, sz + fz * 0.72f, sx - fx * 0.85f, sy, sz - fz * 0.85f, 0.29f, 0.12f, 9, sealCol, sealLight, capEnds = true)
            batch.pushOctaSphere(true, sx + fx * 0.85f, sy + 0.14f, sz + fz * 0.85f, 0.21f, 0.19f, 0.24f, sealCol, sealCol, sealDark, 7)
            // Snout muzzle + dark nose
            batch.pushOctaSphere(true, sx + fx * 1.04f, sy + 0.11f, sz + fz * 1.04f, 0.11f, 0.09f, 0.12f, sealLight, sealCol, sealDark, 5)
            batch.pushOctaSphere(true, sx + fx * 1.14f, sy + 0.13f, sz + fz * 1.14f, 0.045f, 0.036f, 0.04f, 0xFF1C1917.toInt(), 0xFF1C1917.toInt(), 0xFF1C1917.toInt(), 4)
            for (side in intArrayOf(-1, 1)) {
                val s = side.toFloat()
                // Articulated fore-flippers (Pair 1)
                val foreWave = sin(t * 3.8f + si + s) * 0.08f
                batch.pushTri(
                    true,
                    sx + fx * 0.40f + rx * s * 0.24f, sy - 0.04f, sz + fz * 0.40f + rz * s * 0.24f, sealDark,
                    sx + fx * 0.12f + rx * s * 0.62f, sy - 0.20f + foreWave, sz + fz * 0.12f + rz * s * 0.62f, sealDark,
                    sx + fx * 0.08f + rx * s * 0.24f, sy - 0.12f, sz + fz * 0.08f + rz * s * 0.24f, sealCol,
                )
                // Dark eyes + whiskers
                batch.pushOctaSphere(true, sx + fx * 0.94f + rx * s * 0.13f, sy + 0.19f, sz + fz * 0.94f + rz * s * 0.13f, 0.042f, 0.042f, 0.042f, 0xFF0F172A.toInt(), 0xFF0F172A.toInt(), 0xFF0F172A.toInt(), 4)
                batch.pushLine(sx + fx * 1.06f + rx * s * 0.08f, sy + 0.11f, sz + fz * 1.06f + rz * s * 0.08f, 0xFFE7E5E4.toInt(), sx + fx * 1.04f + rx * s * 0.26f, sy + 0.14f, sz + fz * 1.04f + rz * s * 0.26f, 0xFFE7E5E4.toInt())
                batch.pushLine(sx + fx * 1.06f + rx * s * 0.08f, sy + 0.09f, sz + fz * 1.06f + rz * s * 0.08f, 0xFFE7E5E4.toInt(), sx + fx * 1.02f + rx * s * 0.25f, sy + 0.06f, sz + fz * 1.02f + rz * s * 0.25f, 0xFFE7E5E4.toInt())
                // Sweeping hind flippers (Pair 2)
                batch.pushTri(true, sx - fx * 0.82f, sy, sz - fz * 0.82f, sealDark, sx - fx * 1.26f + rx * s * 0.28f, sy + kick * s, sz - fz * 1.26f + rz * s * 0.28f, sealDark, sx - fx * 1.15f + rx * s * 0.05f, sy, sz - fz * 1.15f + rz * s * 0.05f, sealCol)
            }
        }

        // 3. Benthic Seafloor Life: 3D Reef Crabs, Spiny Lobsters & Giant Clams (`Tridacna gigas`)
        for (bi in 0 until 6) {
            // Reef Crab
            val crabX = -18f + bi * 7.2f + sin(t * 0.9f + bi * 1.4f) * 2.1f
            val crabZ = 18f + (bi and 1) * 14f + cos(t * 0.5f + bi) * 1.4f
            val crabY = engine.seafloorAt(crabX, crabZ) + 0.18f
            batch.pushOctaSphere(true, crabX, crabY, crabZ, 0.28f, 0.14f, 0.22f, 0xFFEA580C.toInt(), 0xFFC2410C.toInt(), 0xFF7C2D12.toInt(), 6)
            for (leg in -2..2) {
                if (leg == 0) continue
                val lx = leg * 0.14f
                batch.pushLine(crabX + lx, crabY, crabZ, 0xFFEA580C.toInt(), crabX + lx * 2.2f, crabY - 0.12f, crabZ + 0.26f * (if (leg > 0) 1f else -1f), 0xFF9A3412.toInt())
            }
            // Spiny Lobster (4)
            if (bi < 4) {
                val lobX = -22f + bi * 12.5f
                val lobZ = 24f + bi * 7.5f
                val lobY = engine.seafloorAt(lobX, lobZ) + 0.22f
                batch.pushTaperedPrism(true, lobX - 0.35f, lobY, lobZ, lobX + 0.48f, lobY, lobZ + 0.15f, 0.16f, 0.08f, 6, 0xFFB91C1C.toInt(), 0xFFF59E0B.toInt(), capEnds = true)
                batch.pushLine(lobX - 0.35f, lobY + 0.08f, lobZ, 0xFFFBBF24.toInt(), lobX - 0.92f, lobY + 0.32f, lobZ + 0.22f, 0xFFF59E0B.toInt())
                batch.pushLine(lobX - 0.35f, lobY + 0.08f, lobZ, 0xFFFBBF24.toInt(), lobX - 0.92f, lobY + 0.32f, lobZ - 0.22f, 0xFFF59E0B.toInt())
            }
            // Giant Clam (`Tridacna gigas`, 5)
            if (bi < 5) {
                val clamX = -15f + bi * 10.5f
                val clamZ = 21f + (bi % 3) * 8f
                val clamY = engine.seafloorAt(clamX, clamZ) + 0.24f
                val subNear = hypot(engine.posX - clamX, engine.posZ - clamZ) < 9.5f
                batch.pushOctaSphere(true, clamX, clamY, clamZ, 0.56f, 0.22f, 0.38f, 0xFFD6D3D1.toInt(), 0xFFA8A29E.toInt(), 0xFF78716C.toInt(), 8)
                if (!subNear) {
                    val mantle = if ((bi and 1) == 0) 0xFF0EA5E9.toInt() else 0xFF10B981.toInt()
                    batch.pushOctaSphere(true, clamX, clamY + 0.14f, clamZ, 0.44f, 0.10f, 0.22f, mantle, 0xFF7DD3FC.toInt(), mantle, 6)
                }
            }
        }

        // 4. Multiplayer Networked Peer Submersibles ("SEA")
        for (peer in SenviaMultiplayerNetEngine.activePeersFor("SEA")) {
            val fx = sin(peer.yaw) * cos(peer.pitch)
            val fy = sin(peer.pitch)
            val fz = cos(peer.yaw) * cos(peer.pitch)
            batch.pushTaperedPrism(true, peer.x - fx * 2.15f, peer.y - fy * 2.15f, peer.z - fz * 2.15f, peer.x + fx * 0.45f, peer.y + fy * 0.45f, peer.z + fz * 0.45f, 0.42f, 1.15f, 10, 0xFF0F766E.toInt(), 0xFF2DD4BF.toInt(), capEnds = true)
            batch.pushOctaSphere(false, peer.x + fx * 0.95f, peer.y + fy * 0.95f, peer.z + fz * 0.95f, 0.94f, 0.90f, 0.94f, 0xAA67E8F9.toInt(), 0xAA0891B2.toInt(), 0xAA0E7490.toInt(), 10)
            if (peer.firing) {
                batch.pushRing3D(false, peer.x, peer.y, peer.z, 0f, 1f, 0f, 3.2f, 0.10f, 18, 0x9938F8FF.toInt())
            }
        }
    }

    private fun buildOceanNavierStokesStreamlines() {
        for (gx in -2..2) {
            for (gz in -2..2) {
                val sx = camX + cFx * 14f + gx * 6.5f
                val sy = (camY + ((gx + gz) % 2) * 2.5f).coerceIn(-31f, -2f)
                val sz = camZ + cFz * 14f + gz * 6.5f
                engine.fluidSolver.sampleOceanFluidAt(sx, sy, sz, engine.simTimeSec, oceanSample)
                val ex = sx + oceanSample[0] * 3.8f
                val ey = sy + oceanSample[1] * 3.8f
                val ez = sz + oceanSample[2] * 3.8f
                batch.pushLine(sx, sy, sz, 0x772DD4BF, ex, ey, ez, 0xCC38F8FF.toInt())
            }
        }
    }

    private fun renderSalishBoatingFrameGl() {
        val t = engine.simTimeSec
        val sharedGrove = com.senvia.workspace.grove.GroveSimulationHub.simulation
        val solar = sharedGrove.solarTracker
        val overcast01 = sharedGrove.skyClouds.effectivePrecipitationOvercast01()
        val snap = solar.chronometer.skySnapshot
            ?: com.senvia.workspace.sky.SenviaSkyEphemeris.snapshot(System.currentTimeMillis(), 48.1492, -123.1226)
        val sunAltDeg = snap.sun.altDeg
        val dayFrac = ((sunAltDeg + 6.0f) / 24.0f).coerceIn(0.0f, 1.0f)
        com.senvia.workspace.render.SenviaAtmospherePalette.evaluateSkyColors(0.0f, sunAltDeg, overcast01, skyCols9)
        GLES20.glClearColor(skyCols9[3], skyCols9[4], skyCols9[5], 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        val fx = sin(engine.boatYawRad); val fz = cos(engine.boatYawRad)
        val rx = cos(engine.boatYawRad); val rz = -sin(engine.boatYawRad)
        val eyeX = engine.boatX - fx * 16.5f
        val eyeY = engine.boatHeaveY + 4.8f
        val eyeZ = engine.boatZ - fz * 16.5f
        val tgtX = engine.boatX + fx * 14.0f
        val tgtY = engine.boatHeaveY + 3.1f
        val tgtZ = engine.boatZ + fz * 14.0f

        val aspect = vpW.toFloat() / vpH.toFloat().coerceAtLeast(1f)
        Matrix.perspectiveM(projMatrix, 0, if (vpW >= vpH) 58f else 72f, aspect, 0.4f, 320f)
        // Match UnderwaterReefShipwreckEngine handedness (+X = East/Right when facing +Z)
        projMatrix[0] = -projMatrix[0]
        Matrix.setLookAtM(viewMatrix, 0, eyeX, eyeY, eyeZ, tgtX, tgtY, tgtZ, 0f, 1f, 0f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        // Real-time astronomical sky (stars, Milky Way, Moon, Sun) locked to Salish Coastal Estuary coordinates
        val dens = hostContext?.resources?.displayMetrics?.density ?: 2.5f
        glRealTimeSky.draw(
            vpMatrix = vpMatrix,
            eyeX = eyeX,
            eyeY = eyeY,
            eyeZ = eyeZ,
            radiusM = 260.0f,
            snap = snap,
            catalog = com.senvia.workspace.sky.SenviaSkyCatalog.peek(),
            overcast01 = if (sharedGrove.skyClouds.isPrecipitating) overcast01 else overcast01 * 0.35f,
            clarity01 = 1.0f,
            density = dens,
        )
        // Shared volumetric fog-based cloud dome layered above sky dome before opaque ocean/hull pass
        glCloudDome.updateAndDraw(
            vpMatrix,
            eyeX,
            eyeY,
            eyeZ,
            240.0f,
            sharedGrove.skyClouds,
            solar,
            t,
        )
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)

        batch.beginFrame()
        batch.eyeX = eyeX; batch.eyeY = eyeY; batch.eyeZ = eyeZ
        batch.sunDirX = solar.sunDirX; batch.sunDirY = solar.sunDirY.coerceAtLeast(0.08f); batch.sunDirZ = solar.sunDirZ
        batch.ambientBase = 0.14f + 0.36f * dayFrac
        batch.specGain = 0.28f + 0.22f * dayFrac
        batch.fogR = skyCols9[3]; batch.fogG = skyCols9[4]; batch.fogB = skyCols9[5]
        batch.fogStart = 45f; batch.fogSpan = 210f; batch.maxFog = 0.88f
        batch.causticGain = 0f; batch.simTimeSec = t

        val bx = engine.boatX; val by = engine.boatHeaveY + 0.45f; val bz = engine.boatZ
        val buoyY = engine.salishWaveHeight(engine.DIVE_BUOY_X, engine.DIVE_BUOY_Z, t)
        if (sunAltDeg < 0f) {
            batch.setPointLightA(engine.DIVE_BUOY_X, buoyY + 3.6f, engine.DIVE_BUOY_Z, 1.0f, 0.85f, 0.35f, 28f)
            batch.setPointLightB(bx, by + 1.4f, bz, 0.55f, 0.88f, 1.0f, 16f)
        }

        // 1) Dynamic 3D Gerstner Salish Sea wave mesh with whitecap foam crests scaled to ambient sky light!
        val seaScale = 0.32f + 0.68f * dayFrac
        val crestCol = Color.rgb((241 * seaScale).toInt().coerceIn(28, 248), (245 * seaScale).toInt().coerceIn(38, 250), (249 * seaScale).toInt().coerceIn(58, 255))
        val midSeaCol = Color.rgb((14 * seaScale).toInt().coerceIn(6, 40), (165 * seaScale).toInt().coerceIn(26, 185), (233 * seaScale).toInt().coerceIn(48, 240))
        val deepSeaCol = Color.rgb((8 * seaScale).toInt().coerceIn(4, 24), (76 * seaScale).toInt().coerceIn(14, 90), (97 * seaScale).toInt().coerceIn(26, 118))
        val nHalf = 14
        val step = 6.2f
        val snapX = (engine.boatX / step).toInt() * step
        val snapZ = (engine.boatZ / step).toInt() * step
        for (iz in -nHalf until nHalf) {
            val z0 = snapZ + iz * step
            val z1 = z0 + step
            for (ix in -nHalf until nHalf) {
                val x0 = snapX + ix * step
                val x1 = x0 + step
                val y00 = engine.salishWaveHeight(x0, z0, t)
                val y10 = engine.salishWaveHeight(x1, z0, t)
                val y11 = engine.salishWaveHeight(x1, z1, t)
                val y01 = engine.salishWaveHeight(x0, z1, t)
                fun waveCol(wx: Float, wz: Float, wy: Float): Int {
                    val foam = engine.salishWaveCrestFoam01(wx, wz, t)
                    return if (foam > 0.32f) crestCol else if (wy > 0.22f) midSeaCol else deepSeaCol
                }
                batch.pushQuad(
                    true,
                    x0, y00, z0, waveCol(x0, z0, y00),
                    x1, y10, z0, waveCol(x1, z0, y10),
                    x1, y11, z1, waveCol(x1, z1, y11),
                    x0, y01, z1, waveCol(x0, z1, y01),
                )
            }
        }

        // 2) Offshore SS Salish Star dive buoy (`18, 78`)
        batch.pushTaperedPrism(true, engine.DIVE_BUOY_X, buoyY - 0.5f, engine.DIVE_BUOY_Z, engine.DIVE_BUOY_X, buoyY + 3.2f, engine.DIVE_BUOY_Z, 1.35f, 0.35f, 10, 0xFFDC2626.toInt(), 0xFFFACC15.toInt(), capEnds = true)
        batch.pushOctaSphere(false, engine.DIVE_BUOY_X, buoyY + 3.5f, engine.DIVE_BUOY_Z, 0.45f, 0.45f, 0.45f, 0xFFFACC15.toInt(), 0xFFFEF08A.toInt(), 0xFFF59E0B.toInt(), 8)

        // 3) Inshore Sanctuary Salish Shore coastline, coastal evergreens & timber dock (`0, -88`)
        val sx = engine.SHORE_DOCK_X; val sz = engine.SHORE_DOCK_Z
        batch.pushOrientedBox(true, sx, 0.6f, sz - 14f, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 12f, 52f, 1.4f, 0xFF9C8463.toInt(), 0xFF4B7F52.toInt(), 0xFF3A5A40.toInt())
        batch.pushOrientedBox(true, sx, 1.15f, sz + 2.5f, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 10.5f, 3.2f, 0.25f, 0xFF8C6239.toInt(), 0xFF6B4423.toInt(), 0xFF5C3A21.toInt())
        for (px in floatArrayOf(-2.4f, 2.4f)) {
            for (pz in floatArrayOf(-4f, 2f, 9f)) {
                batch.pushTaperedPrism(true, sx + px, -2f, sz + pz, sx + px, 2.1f, sz + pz, 0.30f, 0.28f, 6, 0xFF4A321E.toInt(), 0xFF6B4423.toInt(), capEnds = true)
            }
        }
        for (tx in floatArrayOf(-26f, -14f, -6f, 8f, 19f, 30f)) {
            batch.pushTaperedPrism(true, sx + tx, 1.8f, sz - 16f, sx + tx, 15.5f, sz - 16f, 4.2f, 0.4f, 7, 0xFF1F5E3B.toInt(), 0xFF2D6A4F.toInt(), capEnds = true)
        }

        // 4) Dynamic V-hull RV Salish Skipper boat riding waves with pitch/roll/heave, mast, nav lights & stern wake!
        val pSin = sin(engine.boatPitchRad); val rSin = sin(engine.boatRollRad)
        val ux = -rx * rSin - fx * pSin; val uy = 1.0f; val uz = -rz * rSin - fz * pSin
        val uL = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-4f)
        val nUx = ux / uL; val nUy = uy / uL; val nUz = uz / uL
        batch.pushOrientedBox(true, bx, by + 0.25f, bz, fx, pSin, fz, rx, rSin, rz, nUx, nUy, nUz, 3.3f, 1.75f, 0.55f, 0xFFF8FAFC.toInt(), 0xFF0F766E.toInt(), 0xFF1E293B.toInt())
        batch.pushTaperedPrism(true, bx + fx * 2.2f, by + 0.35f, bz + fz * 2.2f, bx + fx * 4.6f, by + 0.65f + pSin * 2.0f, bz + fz * 4.6f, 1.65f, 0.16f, 6, 0xFFF8FAFC.toInt(), 0xFF0F766E.toInt(), capEnds = true)
        batch.pushOrientedBox(true, bx + fx * 0.4f + nUx * 1.15f, by + nUy * 1.15f, bz + fz * 0.4f + nUz * 1.15f, fx, pSin, fz, rx, rSin, rz, nUx, nUy, nUz, 1.55f, 1.15f, 0.85f, 0xFF1E3A5F.toInt(), 0xFF38BDF8.toInt(), 0xFF0F172A.toInt())
        val mastBaseX = bx + fx * 0.2f + nUx * 1.95f
        val mastBaseY = by + nUy * 1.95f
        val mastBaseZ = bz + fz * 0.2f + nUz * 1.95f
        val mastTopX = mastBaseX + nUx * 2.15f
        val mastTopY = mastBaseY + nUy * 2.15f
        val mastTopZ = mastBaseZ + nUz * 2.15f
        batch.pushTaperedPrism(true, mastBaseX, mastBaseY, mastBaseZ, mastTopX, mastTopY, mastTopZ, 0.11f, 0.06f, 6, 0xFFE2E8F0.toInt(), 0xFF94A3B8.toInt(), capEnds = true)
        batch.pushOctaSphere(false, bx + fx * 0.9f - rx * 1.25f + nUx * 1.55f, by + nUy * 1.55f, bz + fz * 0.9f - rz * 1.25f + nUz * 1.55f, 0.18f, 0.18f, 0.18f, 0xFFEF4444.toInt(), 0xFFFCA5A5.toInt(), 0xFF991B1B.toInt(), 6)
        batch.pushOctaSphere(false, bx + fx * 0.9f + rx * 1.25f + nUx * 1.55f, by + nUy * 1.55f, bz + fz * 0.9f + rz * 1.25f + nUz * 1.55f, 0.18f, 0.18f, 0.18f, 0xFF22C55E.toInt(), 0xFF86EFAC.toInt(), 0xFF166534.toInt(), 6)
        batch.pushOctaSphere(false, mastTopX, mastTopY + 0.12f, mastTopZ, 0.20f, 0.20f, 0.20f, 0xFFFFFBEB.toInt(), 0xFFFEF08A.toInt(), 0xFFFDE047.toInt(), 6)
        if (abs(engine.boatSpeedMps) > 0.6f) {
            for (side in intArrayOf(-1, 1)) {
                batch.pushLine(
                    bx - fx * 3.0f + rx * side * 1.1f, by, bz - fz * 3.0f + rz * side * 1.1f, 0xEEECFEFF.toInt(),
                    bx - fx * 18.0f + rx * side * 6.0f, engine.salishWaveHeight(bx - fx * 18f, bz - fz * 18f, t) + 0.25f, bz - fz * 18.0f + rz * side * 6.0f, 0x44E0F2FE,
                )
            }
        }
        batch.flushAll(vpMatrix, lineWidthPx = 2.2f)
    }
}
