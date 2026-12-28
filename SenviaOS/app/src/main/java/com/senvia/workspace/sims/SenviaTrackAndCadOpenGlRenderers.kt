package com.senvia.workspace.sims

import android.content.Context
import com.senvia.workspace.config.SenviaHardwareProfileManager
import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import com.senvia.workspace.cad.CadRenderMode
import com.senvia.workspace.cad.CamGcodeArtifact
import com.senvia.workspace.cad.WavefrontObjMesh
import com.senvia.workspace.grove.GrovePiTessellationMath
import com.senvia.workspace.grove.GroveTrackLoopCarSimulation
import com.senvia.workspace.grove.TrackCameraMode
import com.senvia.workspace.grove.TrackCarBodyState
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// =================================================================================================
// 4. TRACK LOOP CIRCUIT CAR RACING SIMULATOR — HARDWARE OPENGL ES 2.0 3D RENDERER
// =================================================================================================

class TrackCarOpenGlSurfaceView(
    context: Context,
    carSim: GroveTrackLoopCarSimulation,
) : GLSurfaceView(context) {

    val glRenderer: TrackCarOpenGlRenderer = TrackCarOpenGlRenderer(carSim, context.applicationContext)

    init {
        this.setEGLContextClientVersion(2)
        this.setEGLConfigChooser(SenviaHardwareProfileManager.createSafeEglConfigChooser(context))
        this.preserveEGLContextOnPause = true
        this.isClickable = false
        this.isFocusable = false
        this.isFocusableInTouchMode = false
        this.setRenderer(glRenderer)
        this.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean = false
}

class TrackCarOpenGlRenderer(
    private val carSim: GroveTrackLoopCarSimulation,
    private val hostContext: Context? = null,
) : GLSurfaceView.Renderer {

    private val batch = SimGlBatchRenderer(
        maxOpaqueVerts = 84000,
        maxTransVerts = 28000,
        maxLineVerts = 14000,
        maxPointVerts = 3200,
    )
    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private var vpW: Int = 1
    private var vpH: Int = 1

    private val gridN = 37
    private val groundYGrid = FloatArray(37 * 37)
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
        val gSim = carSim.groveSim
        val solar = gSim.solarTracker
        val snap = solar.chronometer.skySnapshot ?: run {
            solar.updateFromDiurnalAndSeason(gSim.diurnalPhase, gSim.microEcology.currentSeason)
            solar.chronometer.skySnapshot
                ?: com.senvia.workspace.sky.SenviaSkyEphemeris.snapshot(System.currentTimeMillis(), 48.7519, -122.4787)
        }
        val sunAltDeg = snap.sun.altDeg
        val isDay = sunAltDeg > 0f
        val dayFrac = ((sunAltDeg + 6f) / 24f).coerceIn(0f, 1f)

        val overcast = (carSim.trackCloudCover01 * 0.55f + carSim.trackStormGale01 * 0.35f).coerceIn(0f, 0.85f)
        val flash = carSim.trackLightningFlash01 * 0.35f
        com.senvia.workspace.render.SenviaAtmospherePalette.evaluateSkyColors(0f, sunAltDeg, overcast, skyCols9)
        val skyR = (skyCols9[3] + flash).coerceIn(0.01f, 0.92f)
        val skyG = (skyCols9[4] + flash * 1.05f).coerceIn(0.015f, 0.94f)
        val skyB = (skyCols9[5] + flash * 1.15f).coerceIn(0.025f, 0.98f)

        GLES20.glClearColor(skyR, skyG, skyB, 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (!batch.isReady()) return

        synchronized(carSim.renderSyncLock) {
            val aspect = vpW.toFloat() / vpH.toFloat().coerceAtLeast(1f)
            if (carSim.cameraMode == TrackCameraMode.TOP_MAP) {
                val halfSpan = 126.0f / carSim.cameraZoom.coerceIn(0.55f, 2.6f)
                val halfW = if (aspect >= 1f) halfSpan * aspect else halfSpan
                val halfH = if (aspect >= 1f) halfSpan else (halfSpan / aspect)
                Matrix.orthoM(projMatrix, 0, -halfW, halfW, -halfH, halfH, 1.0f, 360.0f)
                Matrix.setLookAtM(viewMatrix, 0, 0f, 180f, 0f, 0f, 0f, 0f, 0f, 0f, -1f)
                batch.eyeX = 0f; batch.eyeY = 180f; batch.eyeZ = 0f
            } else {
                val baseFov = if (vpW >= vpH) 56.0f else (56.0f / aspect).coerceIn(56.0f, 80.0f)
                Matrix.perspectiveM(projMatrix, 0, baseFov, aspect, 0.85f, 440.0f)
                Matrix.setLookAtM(
                    viewMatrix, 0,
                    carSim.camEyeX, carSim.camEyeY, carSim.camEyeZ,
                    carSim.camEyeX + carSim.camFwdX * 30f,
                    carSim.camEyeY + carSim.camFwdY * 30f,
                    carSim.camEyeZ + carSim.camFwdZ * 30f,
                    carSim.camUpX, carSim.camUpY, carSim.camUpZ,
                )
                batch.eyeX = carSim.camEyeX
                batch.eyeY = carSim.camEyeY
                batch.eyeZ = carSim.camEyeZ
            }
            Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

            // Real-time J2000 sky dome + volumetric clouds behind the circuit & hills
            if (carSim.cameraMode != TrackCameraMode.TOP_MAP) {
                val dens = hostContext?.resources?.displayMetrics?.density ?: 2.5f
                glRealTimeSky.draw(
                    vpMatrix = vpMatrix,
                    eyeX = batch.eyeX,
                    eyeY = batch.eyeY,
                    eyeZ = batch.eyeZ,
                    radiusM = 380.0f,
                    snap = snap,
                    catalog = com.senvia.workspace.sky.SenviaSkyCatalog.peek(),
                    overcast01 = overcast * 0.75f,
                    clarity01 = (1f - 0.65f * carSim.trackPrecipIntensity01).coerceIn(0.15f, 1f),
                    density = dens,
                )
                glCloudDome.updateAndDraw(
                    vpMatrix,
                    batch.eyeX,
                    batch.eyeY,
                    batch.eyeZ,
                    340.0f,
                    carSim.groveSim.skyClouds,
                    carSim.groveSim.solarTracker,
                    carSim.simTimeSec,
                )
                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glDepthMask(true)
                GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
            }

            batch.beginFrame()
            batch.sunDirX = solar.sunDirX
            batch.sunDirY = solar.sunDirY.coerceAtLeast(0.22f)
            batch.sunDirZ = solar.sunDirZ
            batch.ambientBase = ((0.18f + 0.28f * dayFrac) + carSim.trackLightningFlash01 * 0.42f + carSim.trackSnowAccum01 * 0.08f).coerceAtMost(0.95f)
            // Wet tarmac & ice glaze raise specular highlight sheen on circuit surfaces
            batch.specGain = (0.28f + 0.24f * carSim.trackWetness01 + 0.34f * carSim.trackIceAccum01).coerceAtMost(0.82f)
            batch.fogR = skyR; batch.fogG = skyG; batch.fogB = skyB
            batch.fogStart = if (carSim.cameraMode == TrackCameraMode.TOP_MAP) 900f else (85f - 42f * carSim.trackPrecipIntensity01).coerceAtLeast(36f)
            batch.fogSpan = (210f - 85f * carSim.trackPrecipIntensity01).coerceAtLeast(105f)
            batch.maxFog = if (carSim.cameraMode == TrackCameraMode.TOP_MAP) 0f else (0.58f + 0.22f * carSim.trackPrecipIntensity01).coerceAtMost(0.84f)
            batch.simTimeSec = carSim.simTimeSec

            // Tail brake-light or white reverse backup-light asphalt illumination behind rear diffuser
            val ch = cos(carSim.playerCar.headingRad)
            val sh = sin(carSim.playerCar.headingRad)
            val pRev = carSim.playerCar.reverseEngaged || carSim.playerCar.vxLocalFwd < -0.15f
            val pBrk = carSim.playerCar.brake01 > 0.04f && !pRev
            if (pBrk || pRev) {
                batch.setPointLightA(
                    carSim.playerCar.x - ch * 2.55f,
                    carSim.playerCar.y + 0.42f,
                    carSim.playerCar.z - sh * 2.55f,
                    if (pRev) 0.48f else 0.96f,
                    if (pRev) 0.48f else 0.08f,
                    if (pRev) 0.50f else 0.08f,
                    if (pRev) 2.2f else (3.6f * carSim.playerCar.brake01.coerceAtLeast(0.45f)),
                )
            }
            if (!isDay) {
                batch.setPointLightB(
                    carSim.playerCar.x + ch * 11.5f,
                    carSim.playerCar.y + 1.0f,
                    carSim.playerCar.z + sh * 11.5f,
                    1.0f, 0.96f, 0.84f, 22.0f,
                )
            }

            buildDrivingSkyHorizonAndClouds3D(isDay, dayFrac)
            buildTrackTopographyHills3D(isDay)
            buildInfieldLakeAndArchitecturalFountain3D()
            buildBankedAsphaltCircuitCurbsAndGantry3D(isDay)

            // Hero Player, Rival & Peer GT Sports Cars BEFORE dense trackside foliage/boulders
            if (carSim.showRivalCar) {
                buildSculptedGtSportsCar3D(carSim.rivalCar, isPlayer = false)
            }
            for (peer in SenviaMultiplayerNetEngine.activePeersFor("CAR")) {
                val isPvp = (SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE) || (peer.mode == NetMatchMode.COMPETITIVE)
                val peerCar = TrackCarBodyState(
                    peer.peerId,
                    if (isPvp) 0xFFEF4444.toInt() else 0xFF22C55E.toInt(),
                    if (isPvp) 0xFFFACC15.toInt() else 0xFF38BDF8.toInt(),
                ).apply {
                    this.x = peer.x; this.y = peer.y; this.z = peer.z
                    this.headingRad = peer.yaw; this.bodyPitchRad = peer.pitch; this.bodyRollRad = peer.roll
                    this.vxLocalFwd = peer.speed
                    this.brake01 = if (peer.firing) 1.0f else 0.0f
                }
                buildSculptedGtSportsCar3D(peerCar, isPlayer = false)
            }
            if (carSim.cameraMode != TrackCameraMode.HOOD_COCKPIT) {
                buildSculptedGtSportsCar3D(carSim.playerCar, isPlayer = true)
            }
            buildTracksideTreesBushesAndBoulders3D()
            buildSkidmarksSmokeAndSlipstreamRibbons3D()
            buildDrivingWeatherPrecipAndLightning3D()
        }

        batch.flushAll(vpMatrix, lineWidthPx = 2.2f)
    }

    private fun buildDrivingSkyHorizonAndClouds3D(isDay: Boolean, dayFrac: Float) {
        if (carSim.cameraMode == TrackCameraMode.TOP_MAP) return
        // Volumetric Gaussian-FBM fog-based clouds are now rendered by shared SenviaGlSoftwareStyleCloudDomeRenderer
        // for visual consistency across Sanctuary Grove, Track Car, MechWarrior, Flight & Salish Boating!
    }

    private fun sampleDepressedCorridorTerrainY(wx: Float, wz: Float): Float {
        val rawY = carSim.sampleLandscapeGroundY(wx, wz) - 0.08f
        val n = GroveTrackLoopCarSimulation.NUM_SEGMENTS
        val hw = GroveTrackLoopCarSimulation.TRACK_HALF_WIDTH_M
        val cw = GroveTrackLoopCarSimulation.CURB_WIDTH_M
        val corridorHalf = hw + cw + 7.5f
        val corridorSq = corridorHalf * corridorHalf
        var bestIdx = -1
        var bestD2 = corridorSq
        for (i in 0 until n) {
            val dx = wx - carSim.trackX[i]
            val dz = wz - carSim.trackZ[i]
            val d2 = dx * dx + dz * dz
            if (d2 < bestD2) {
                bestD2 = d2
                bestIdx = i
            }
        }
        if (bestIdx < 0) return rawY
        val dist = sqrt(bestD2)
        val b = carSim.bankAngleRad[bestIdx]
        val minBankEdgeY = carSim.trackY[bestIdx] - abs(sin(b)) * (hw + cw)
        val innerClear = hw + cw + 2.4f
        return if (dist <= innerClear) {
            min(rawY, minBankEdgeY - 0.44f)
        } else {
            val u = ((dist - innerClear) / (corridorHalf - innerClear).coerceAtLeast(0.5f)).coerceIn(0f, 1f)
            val smooth = u * u * (3f - 2f * u)
            val depressed = min(rawY, minBankEdgeY - 0.44f)
            depressed + (rawY - depressed) * smooth
        }
    }

    private fun buildTrackTopographyHills3D(isDay: Boolean) {
        val cellM = if (carSim.cameraMode == TrackCameraMode.TOP_MAP) 10.5f else 6.5f
        val focusX = if (carSim.cameraMode == TrackCameraMode.TOP_MAP) 0f else (carSim.camEyeX + carSim.camFwdX * 44f)
        val focusZ = if (carSim.cameraMode == TrackCameraMode.TOP_MAP) 0f else (carSim.camEyeZ + carSim.camFwdZ * 44f)
        val snapX = floor(focusX / cellM) * cellM
        val snapZ = floor(focusZ / cellM) * cellM
        val half = gridN / 2

        for (rz in 0 until gridN) {
            val wz = snapZ + (rz - half) * cellM
            for (cx in 0 until gridN) {
                val wx = snapX + (cx - half) * cellM
                groundYGrid[rz * gridN + cx] = sampleDepressedCorridorTerrainY(wx, wz)
            }
        }

        val nightScale = if (isDay) 1.0f else 0.52f
        for (rz in 0 until gridN - 1) {
            val wz0 = snapZ + (rz - half) * cellM
            val wz1 = wz0 + cellM
            for (cx in 0 until gridN - 1) {
                val wx0 = snapX + (cx - half) * cellM
                val wx1 = wx0 + cellM
                val i00 = rz * gridN + cx
                val y00 = groundYGrid[i00]
                val y10 = groundYGrid[i00 + 1]
                val y01 = groundYGrid[i00 + gridN]
                val y11 = groundYGrid[i00 + gridN + 1]

                val c00 = turfColor(y00, nightScale)
                val c10 = turfColor(y10, nightScale)
                val c11 = turfColor(y11, nightScale)
                val c01 = turfColor(y01, nightScale)
                val mx = 0.5f * (wx0 + wx1)
                val mz = 0.5f * (wz0 + wz1)
                if (hypot(wx0 - carSim.camEyeX, wz0 - carSim.camEyeZ) < 68f) {
                    val ym = sampleDepressedCorridorTerrainY(mx, mz)
                    val cm = turfColor(ym, nightScale)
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
                if (carSim.showPiTessellationWire && ((rz + cx) and 1) == 0) {
                    batch.pushLine(wx0, y00 + 0.05f, wz0, 0x3338F8FF, wx1, y10 + 0.05f, wz0, 0x3338F8FF)
                    batch.pushLine(wx0, y00 + 0.05f, wz0, 0x3338F8FF, wx1, y11 + 0.05f, wz1, 0x3338F8FF)
                }
            }
        }
    }

    private fun turfColor(y: Float, nightScale: Float): Int {
        val e = ((y - 0.1f) / 2.8f).coerceIn(0f, 1f)
        val rG = ((34f + 36f * e) * nightScale).roundToInt().coerceIn(10, 185)
        val gG = ((84f + 28f * (1f - abs(e - 0.4f))) * nightScale).roundToInt().coerceIn(22, 210)
        val bG = ((44f + 26f * e) * nightScale).roundToInt().coerceIn(14, 175)
        val snowB = carSim.trackSnowAccum01.coerceIn(0f, 0.94f)
        val rS = (232f * nightScale).roundToInt().coerceIn(90, 246)
        val gS = (240f * nightScale).roundToInt().coerceIn(98, 250)
        val bS = (248f * nightScale).roundToInt().coerceIn(108, 255)
        return Color.rgb(
            (rG + (rS - rG) * snowB).roundToInt().coerceIn(10, 248),
            (gG + (gS - gG) * snowB).roundToInt().coerceIn(22, 252),
            (bG + (bS - bG) * snowB).roundToInt().coerceIn(14, 255),
        )
    }

    private fun buildInfieldLakeAndArchitecturalFountain3D() {
        val lx = carSim.lakeCenterX
        val lz = carSim.lakeCenterZ
        val ly = carSim.lakeSurfaceY
        val rx = carSim.lakeRadiusX
        val rz = carSim.lakeRadiusZ

        val colDeep = 0xCC126090.toInt()
        val colRim = 0xAA30A2CC.toInt()
        val nRim = 36
        var prevX = lx + rx
        var prevZ = lz
        for (i in 1..nRim) {
            val th = (i.toFloat() / nRim.toFloat()) * 2.0f * PI.toFloat()
            val wave = 1.0f + 0.025f * sin(3f * th + carSim.simTimeSec * 2.2f)
            val curX = lx + cos(th) * rx * wave
            val curZ = lz + sin(th) * rz * wave
            batch.pushTri(false, lx, ly, lz, colDeep, curX, ly, curZ, colRim, prevX, ly, prevZ, colRim)
            prevX = curX; prevZ = curZ
        }

        if (carSim.fountainEnabled) {
            // 3D Octagonal Granite Pedestal + Bronze Upper Chalice
            batch.pushTaperedPrism(true, lx, ly - 0.15f, lz, lx, ly + 0.78f, lz, 1.45f, 1.15f, 8, 0xFF64748B.toInt(), 0xFF94A3B8.toInt(), capEnds = true)
            batch.pushTaperedPrism(true, lx, ly + 0.78f, lz, lx, ly + 1.38f, lz, 0.55f, 0.96f, 8, 0xFFB45309.toInt(), 0xFFD97706.toInt(), capEnds = true)
            // Central Geyser Column + 8 Parabolic Crown Water Jets
            batch.pushTaperedPrism(false, lx, ly + 1.35f, lz, lx, ly + 5.8f, lz, 0.28f, 0.08f, 6, 0xDDE0F2FE.toInt(), 0x66BAE6FD)
            for (j in 0 until 8) {
                val az = j * (PI.toFloat() * 0.25f) + sin(carSim.simTimeSec * 0.6f) * 0.04f
                val cAz = cos(az); val sAz = sin(az)
                var pxJ = lx + cAz * 0.85f
                var pyJ = ly + 1.36f
                var pzJ = lz + sAz * 0.85f
                for (st in 1..7) {
                    val t = (st / 7.0f) * 1.48f
                    val rNow = 0.85f + 3.45f * t
                    val nxJ = lx + cAz * rNow
                    val nyJ = (ly + 1.36f + 6.8f * t - 0.5f * 9.81f * t * t).coerceAtLeast(ly)
                    val nzJ = lz + sAz * rNow
                    batch.pushLine(pxJ, pyJ, pzJ, 0xCCBAE6FD.toInt(), nxJ, nyJ, nzJ, 0xAAF0F9FF.toInt())
                    pxJ = nxJ; pyJ = nyJ; pzJ = nzJ
                }
            }
            for (drop in carSim.fountainDroplets) {
                batch.pushPoint(drop.x, drop.y, drop.z, 0xEEF0F9FF.toInt(), 4.5f)
            }
        }
    }

    private fun buildBankedAsphaltCircuitCurbsAndGantry3D(isDay: Boolean) {
        val n = GroveTrackLoopCarSimulation.NUM_SEGMENTS
        val hw = GroveTrackLoopCarSimulation.TRACK_HALF_WIDTH_M
        val cw = GroveTrackLoopCarSimulation.CURB_WIDTH_M
        val nightScale = if (isDay) 1.0f else 0.56f
        val vergeInnerCol = turfColor(1.05f, nightScale)
        val vergeOuterCol = turfColor(0.55f, nightScale)

        for (i in 0 until n) {
            val nxt = (i + 1) % n
            val b0 = carSim.bankAngleRad[i]
            val b1 = carSim.bankAngleRad[nxt]
            val nx0 = carSim.normX[i]; val nz0 = carSim.normZ[i]
            val nx1 = carSim.normX[nxt]; val nz1 = carSim.normZ[nxt]

            val lx0 = carSim.trackX[i] - nx0 * hw
            val lz0 = carSim.trackZ[i] - nz0 * hw
            val ly0 = carSim.trackY[i] + sin(b0) * hw + 0.06f

            val rx0 = carSim.trackX[i] + nx0 * hw
            val rz0 = carSim.trackZ[i] + nz0 * hw
            val ry0 = carSim.trackY[i] - sin(b0) * hw + 0.06f

            val lx1 = carSim.trackX[nxt] - nx1 * hw
            val lz1 = carSim.trackZ[nxt] - nz1 * hw
            val ly1 = carSim.trackY[nxt] + sin(b1) * hw + 0.06f

            val rx1 = carSim.trackX[nxt] + nx1 * hw
            val rz1 = carSim.trackZ[nxt] + nz1 * hw
            val ry1 = carSim.trackY[nxt] - sin(b1) * hw + 0.06f

            // Upward-normal sunlit tarmac (or packed Motocross terracotta dirt & jump ramps!) modulated by weather
            val baseAsphalt = if (carSim.isOffroadMotocrossTrack) {
                if (carSim.isJumpRampSeg[i]) {
                    if ((i and 1) == 0) 0xFFC07A2E.toInt() else 0xFFA26124.toInt()
                } else {
                    if ((i and 1) == 0) 0xFF835432.toInt() else 0xFF915E38.toInt()
                }
            } else {
                if ((i and 1) == 0) 0xFF424D5D.toInt() else 0xFF4B586A.toInt()
            }
            val wetF = carSim.trackWetness01.coerceIn(0f, 1f)
            val icePatch = (carSim.trackIceAccum01 * (0.76f + 0.28f * sin(i * 0.55f))).coerceIn(0f, 0.96f)
            val snowDust = (carSim.trackSnowAccum01 * 0.34f).coerceIn(0f, 0.36f)
            val rW = (Color.red(baseAsphalt) * (1f - 0.25f * wetF) + 16f * wetF)
            val gW = (Color.green(baseAsphalt) * (1f - 0.16f * wetF) + 34f * wetF)
            val bW = (Color.blue(baseAsphalt) * (1f - 0.05f * wetF) + 56f * wetF)
            val asphalt = Color.rgb(
                (rW + (152f - rW) * icePatch * 0.65f + (220f - rW) * snowDust).roundToInt().coerceIn(16, 246),
                (gW + (206f - gW) * icePatch * 0.68f + (232f - gW) * snowDust).roundToInt().coerceIn(22, 250),
                (bW + (242f - bW) * icePatch * 0.72f + (246f - bW) * snowDust).roundToInt().coerceIn(28, 255),
            )
            batch.pushQuadUpward(
                true,
                lx0, ly0, lz0, asphalt,
                lx1, ly1, lz1, asphalt,
                rx1, ry1, rz1, asphalt,
                rx0, ry0, rz0, asphalt,
            )

            // Crisp 3D painted white edge strips (+0.055m above tarmac to prevent Z-fighting)
            val edgeW = 0.18f
            val whitePaint = 0xFFF1F5F9.toInt()
            batch.pushQuadUpward(
                true,
                lx0, ly0 + 0.055f, lz0, whitePaint,
                lx1, ly1 + 0.055f, lz1, whitePaint,
                lx1 + nx1 * edgeW, ly1 + 0.055f, lz1 + nz1 * edgeW, whitePaint,
                lx0 + nx0 * edgeW, ly0 + 0.055f, lz0 + nz0 * edgeW, whitePaint,
            )
            batch.pushQuadUpward(
                true,
                rx0 - nx0 * edgeW, ry0 + 0.055f, rz0 - nz0 * edgeW, whitePaint,
                rx1 - nx1 * edgeW, ry1 + 0.055f, rz1 - nz1 * edgeW, whitePaint,
                rx1, ry1 + 0.055f, rz1, whitePaint,
                rx0, ry0 + 0.055f, rz0, whitePaint,
            )

            // Dashed 3D golden/cyan racing centerline strip (+0.060m above tarmac)
            if ((i and 1) == 0) {
                val cHalf = 0.09f
                val cy0 = 0.5f * (ly0 + ry0) + 0.060f
                val cy1 = 0.5f * (ly1 + ry1) + 0.060f
                val centerCol = 0xFFFACC15.toInt()
                batch.pushQuadUpward(
                    true,
                    carSim.trackX[i] - nx0 * cHalf, cy0, carSim.trackZ[i] - nz0 * cHalf, centerCol,
                    carSim.trackX[nxt] - nx1 * cHalf, cy1, carSim.trackZ[nxt] - nz1 * cHalf, centerCol,
                    carSim.trackX[nxt] + nx1 * cHalf, cy1, carSim.trackZ[nxt] + nz1 * cHalf, centerCol,
                    carSim.trackX[i] + nx0 * cHalf, cy0, carSim.trackZ[i] + nz0 * cHalf, centerCol,
                )
            }

            // Alternating Red & White 3D Raised FIA Apex Curbs + continuous sloped grass shoulder embankments
            var outLx0 = lx0; var outLz0 = lz0; var outLy0 = ly0 - 0.01f
            var outLx1 = lx1; var outLz1 = lz1; var outLy1 = ly1 - 0.01f
            var outRx0 = rx0; var outRz0 = rz0; var outRy0 = ry0 - 0.01f
            var outRx1 = rx1; var outRz1 = rz1; var outRy1 = ry1 - 0.01f

            if (carSim.hasApexCurb[i]) {
                val curbCol = if ((i and 1) == 0) 0xFFDC2626.toInt() else 0xFFF8FAFC.toInt()
                val clx0 = lx0 - nx0 * cw; val clz0 = lz0 - nz0 * cw
                val clx1 = lx1 - nx1 * cw; val clz1 = lz1 - nz1 * cw
                val crx0 = rx0 + nx0 * cw; val crz0 = rz0 + nz0 * cw
                val crx1 = rx1 + nx1 * cw; val crz1 = rz1 + nz1 * cw
                batch.pushQuadUpward(true, clx0, ly0 + 0.075f, clz0, curbCol, clx1, ly1 + 0.075f, clz1, curbCol, lx1, ly1 + 0.065f, lz1, curbCol, lx0, ly0 + 0.065f, lz0, curbCol)
                batch.pushQuadUpward(true, rx0, ry0 + 0.065f, rz0, curbCol, rx1, ry1 + 0.065f, rz1, curbCol, crx1, ry1 + 0.075f, crz1, curbCol, crx0, ry0 + 0.075f, crz0, curbCol)
                outLx0 = clx0; outLz0 = clz0; outLy0 = ly0 + 0.02f
                outLx1 = clx1; outLz1 = clz1; outLy1 = ly1 + 0.02f
                outRx0 = crx0; outRz0 = crz0; outRy0 = ry0 + 0.02f
                outRx1 = crx1; outRz1 = crz1; outRy1 = ry1 + 0.02f
            }

            // Continuous 3.8m sloped verge embankment skirts sealing road shoulders seamlessly into the depressed terrain mesh
            val skirtW = 3.8f
            val slx0 = outLx0 - nx0 * skirtW; val slz0 = outLz0 - nz0 * skirtW
            val slx1 = outLx1 - nx1 * skirtW; val slz1 = outLz1 - nz1 * skirtW
            val srx0 = outRx0 + nx0 * skirtW; val srz0 = outRz0 + nz0 * skirtW
            val srx1 = outRx1 + nx1 * skirtW; val srz1 = outRz1 + nz1 * skirtW
            val sly0 = min(outLy0 - 0.34f, sampleDepressedCorridorTerrainY(slx0, slz0) + 0.04f)
            val sly1 = min(outLy1 - 0.34f, sampleDepressedCorridorTerrainY(slx1, slz1) + 0.04f)
            val sry0 = min(outRy0 - 0.34f, sampleDepressedCorridorTerrainY(srx0, srz0) + 0.04f)
            val sry1 = min(outRy1 - 0.34f, sampleDepressedCorridorTerrainY(srx1, srz1) + 0.04f)

            batch.pushQuadUpward(
                true,
                slx0, sly0, slz0, vergeOuterCol,
                slx1, sly1, slz1, vergeOuterCol,
                outLx1, outLy1, outLz1, vergeInnerCol,
                outLx0, outLy0, outLz0, vergeInnerCol,
            )
            batch.pushQuadUpward(
                true,
                outRx0, outRy0, outRz0, vergeInnerCol,
                outRx1, outRy1, outRz1, vergeInnerCol,
                srx1, sry1, srz1, vergeOuterCol,
                srx0, sry0, srz0, vergeOuterCol,
            )
        }

        // Start/Finish 3D Overhead Truss Gantry at Segment 0
        val gx = carSim.trackX[0]; val gy = carSim.trackY[0]; val gz = carSim.trackZ[0]
        val nx = carSim.normX[0]; val nz = carSim.normZ[0]
        val tx = carSim.tangX[0]; val tz = carSim.tangZ[0]
        val span = hw + 1.15f
        batch.pushTaperedPrism(true, gx - nx * span, gy, gz - nz * span, gx - nx * span, gy + 5.4f, gz - nz * span, 0.24f, 0.20f, 6, 0xFF94A3B8.toInt(), 0xFFE2E8F0.toInt())
        batch.pushTaperedPrism(true, gx + nx * span, gy, gz + nz * span, gx + nx * span, gy + 5.4f, gz + nz * span, 0.24f, 0.20f, 6, 0xFF94A3B8.toInt(), 0xFFE2E8F0.toInt())
        batch.pushOrientedBox(true, gx, gy + 4.95f, gz, tx, 0f, tz, nx, 0f, nz, 0f, 1f, 0f, 0.45f, span + 0.25f, 0.55f, 0xFF0F172A.toInt(), 0xFF38BDF8.toInt(), 0xFF1E293B.toInt())
    }

    private fun buildTracksideTreesBushesAndBoulders3D() {
        val isAutumn = carSim.groveSim.microEcology.currentSeason.shortCode == "AUT"
        for (i in carSim.trackTrees.indices) {
            val tr = carSim.trackTrees[i]
            val segs = tr.canopySegments
            if (segs.isNotEmpty()) {
                val maxSeg = min(segs.size, 18)
                for (s in 0 until maxSeg) {
                    val sg = segs[s]
                    batch.pushTaperedPrism(true, sg.x0, sg.y0, sg.z0, sg.x1, sg.y1, sg.z1, sg.r0, sg.r1, 5, 0xFF4E3624.toInt(), 0xFF3D2A1C.toInt())
                    if (sg.leafClusterRadius > 0.14f) {
                        val cTop = if (isAutumn) tr.genome.foliageAutumnArgb else tr.genome.foliageSummerArgb
                        batch.pushOctaSphere(true, sg.x1, sg.y1, sg.z1, sg.leafClusterRadius, sg.leafClusterRadius * 0.82f, sg.leafClusterRadius, cTop, sg.tintArgb, 0xFF163824.toInt(), 6)
                    }
                }
            } else {
                // Zero-GC 3D Quadrivium golden-ratio branching tree structure when segments aren't pre-populated
                val gy = carSim.sampleLandscapeGroundY(tr.baseX, tr.baseZ)
                val qTree = com.senvia.workspace.grove.SenviaQuadriviumService.cachedTreeArchetype3D(i)
                val scaleM = 2.6f
                val leafTop = if (isAutumn) tr.genome.foliageAutumnArgb else tr.genome.foliageSummerArgb
                for (edge in qTree.edges) {
                    val nA = qTree.nodes[edge.fromId]
                    val nB = qTree.nodes[edge.toId]
                    val x0 = tr.baseX + nA.x.toFloat() * scaleM
                    val y0 = gy + nA.y.toFloat() * scaleM
                    val z0 = tr.baseZ + nA.z.toFloat() * scaleM
                    val x1 = tr.baseX + nB.x.toFloat() * scaleM
                    val y1 = gy + nB.y.toFloat() * scaleM
                    val z1 = tr.baseZ + nB.z.toFloat() * scaleM
                    batch.pushTaperedPrism(true, x0, y0, z0, x1, y1, z1, (nA.radius.toFloat() * scaleM).coerceAtLeast(0.06f), (nB.radius.toFloat() * scaleM).coerceAtLeast(0.04f), 5, 0xFF4E3624.toInt(), 0xFF3D2A1C.toInt())
                    if (edge.depth >= 3) {
                        val cr = 1.15f
                        batch.pushOctaSphere(true, x1, y1, z1, cr, cr * 0.85f, cr, leafTop, tr.genome.foliageSummerArgb, 0xFF163824.toInt(), 6)
                    }
                }
            }
        }

        for (i in carSim.trackBushes.indices) {
            val b = carSim.trackBushes[i]
            val gy = carSim.sampleLandscapeGroundY(b.x, b.z)
            batch.pushOctaSphere(
                true, b.x, gy + b.heightM * 0.42f, b.z,
                b.crownRadiusM, b.heightM * 0.52f, b.crownRadiusM,
                b.species.sunlitFoliageArgb, b.species.midFoliageArgb, b.species.deepFoliageArgb, 12,
            )
        }

        for (i in carSim.trackBoulders.indices) {
            val rk = carSim.trackBoulders[i]
            val gy = carSim.sampleLandscapeGroundY(rk.x, rk.z)
            batch.pushOctaSphere(
                true, rk.x, gy + rk.radiusY * 0.45f, rk.z,
                rk.radiusX, rk.radiusY, rk.radiusZ,
                0xFF64748B.toInt(), 0xFF475569.toInt(), 0xFF1E293B.toInt(), 12,
            )
        }
    }

    private fun buildSculptedGtSportsCar3D(car: TrackCarBodyState, isPlayer: Boolean) {
        val ch = cos(car.headingRad)
        val sh = sin(car.headingRad)
        val rightHorizX = -sh
        val rightHorizZ = ch
        // Sample exact 3D road/kerb/terrain plane under all 4 wheel footprints so OpenGL tires grip the surface!
        val wb = 1.32f
        val tw = 0.96f
        val sFL = carSim.sampleContinuousDrivingSurfaceY(car.x + ch * wb - rightHorizX * tw, car.z + sh * wb - rightHorizZ * tw)
        val sFR = carSim.sampleContinuousDrivingSurfaceY(car.x + ch * wb + rightHorizX * tw, car.z + sh * wb + rightHorizZ * tw)
        val sRL = carSim.sampleContinuousDrivingSurfaceY(car.x - ch * wb - rightHorizX * tw, car.z - sh * wb - rightHorizZ * tw)
        val sRR = carSim.sampleContinuousDrivingSurfaceY(car.x - ch * wb + rightHorizX * tw, car.z - sh * wb + rightHorizZ * tw)
        val groundRawY = 0.25f * (sFL + sFR + sRL + sRR)
        val groundCenterY = if (car.isAirborne) max(car.y, groundRawY) else (0.55f * car.y + 0.45f * groundRawY)
        val terrainPitch = kotlin.math.atan2(0.5f * (sFL + sFR) - 0.5f * (sRL + sRR), wb * 2.0f)
        val terrainRoll = kotlin.math.atan2(0.5f * (sFR + sRR) - 0.5f * (sFL + sRL), tw * 2.0f)
        // Use suspension/ballistic pitch & roll cleanly when airborne over Motocross stunt jumps
        val effPitch = if (car.isAirborne) car.bodyPitchRad else (terrainPitch * 0.25f + car.bodyPitchRad * 0.75f)
        val effRoll = if (car.isAirborne) car.bodyRollRad else (terrainRoll * 0.25f + car.bodyRollRad * 0.75f)

        val cadCar = if (isPlayer) {
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                com.senvia.workspace.cad.CadSimHotSwapTarget.DRIVING_SIM,
            )
        } else null
        if (cadCar != null) {
            batch.pushCompiledCadAsset(
                asset = cadCar,
                worldX = car.x,
                worldY = groundCenterY + 0.72f,
                worldZ = car.z,
                rightX = rightHorizX, rightY = 0f, rightZ = rightHorizZ,
                upX = 0f, upY = 1f, upZ = 0f,
                fwdX = ch, fwdY = 0f, fwdZ = sh,
                renderScaleOverride = cadCar.scaleMeters.coerceIn(2.2f, 6.4f) * 0.52f,
            )
            return
        }

        when (car.vehicleArchetype) {
            com.senvia.workspace.grove.DrivingVehicleArchetype.OFFROAD_TROPHY_TRUCK -> {
                buildSculptedOffroadTruck3D(car, groundCenterY, effPitch, effRoll, ch, sh, rightHorizX, rightHorizZ)
                return
            }
            com.senvia.workspace.grove.DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE -> {
                buildSculptedMotocrossBike3D(car, groundCenterY, effPitch, effRoll, ch, sh, rightHorizX, rightHorizZ)
                return
            }
            com.senvia.workspace.grove.DrivingVehicleArchetype.GT_SPORTS_CAR -> Unit
        }

        val cp = cos(effPitch); val sp = sin(effPitch)
        val cr = cos(effRoll); val sr = sin(effRoll)

        val fx = ch * cp; val fy = sp; val fz = sh * cp
        // Unified right-handed roll basis (+effRoll drops +lz right side / leans RIGHT; -effRoll leans LEFT)
        val rx = rightHorizX * cr + ch * sp * sr
        val ry = -cp * sr
        val rz = rightHorizZ * cr + sh * sp * sr
        // Strict right-handed unit Up = Right x Forward (pointing +Y when pitch=0, roll=0)
        var ux = ry * fz - rz * fy
        var uy = rz * fx - rx * fz
        var uz = rx * fy - ry * fx
        val uLen = kotlin.math.sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-4f)
        ux /= uLen; uy /= uLen; uz /= uLen

        // Wheel center sits at cy - uy * 0.12f with low-profile tire radius 0.285m -> cy = groundCenterY + 0.405f seats tires flush on asphalt!
        val cx = car.x; val cy = groundCenterY + 0.405f; val cz = car.z
        val bodyMain = car.primaryBodyArgb
        val bodyBright = GrovePiTessellationMath.scaleColorRgb(bodyMain, 1.14f, 255)
        val bodyDark = GrovePiTessellationMath.scaleColorRgb(bodyMain, 0.56f, 255)
        val trimCol = car.accentTrimArgb
        val carbonDark = 0xFF101720.toInt()
        val carbonEdge = 0xFF222D3A.toInt()

        fun carWx(lx: Float, ly: Float, lz: Float) = cx + fx * lx + rx * lz + ux * ly
        fun carWy(lx: Float, ly: Float, lz: Float) = cy + fy * lx + ry * lz + uy * ly
        fun carWz(lx: Float, ly: Float, lz: Float) = cz + fz * lx + rz * lz + uz * ly

        fun carQuadUp(
            x0: Float, y0: Float, z0: Float, c0: Int,
            x1: Float, y1: Float, z1: Float, c1: Int,
            x2: Float, y2: Float, z2: Float, c2: Int,
            x3: Float, y3: Float, z3: Float, c3: Int,
        ) {
            batch.pushQuad(
                true,
                carWx(x0, y0, z0), carWy(x0, y0, z0), carWz(x0, y0, z0), c0,
                carWx(x1, y1, z1), carWy(x1, y1, z1), carWz(x1, y1, z1), c1,
                carWx(x2, y2, z2), carWy(x2, y2, z2), carWz(x2, y2, z2), c2,
                carWx(x3, y3, z3), carWy(x3, y3, z3), carWz(x3, y3, z3), c3,
            )
        }

        // 1. Sculpted Carbon Floorpan, Prominent Aero Front Splitter + Side Dive-Plane Canards
        carQuadUp(2.38f, -0.22f, 0.92f, carbonDark, 2.38f, -0.22f, -0.92f, carbonDark, 1.96f, -0.20f, -0.98f, trimCol, 1.96f, -0.20f, 0.98f, trimCol)
        carQuadUp(1.96f, -0.22f, 0.94f, carbonDark, 1.96f, -0.22f, -0.94f, carbonDark, -2.18f, -0.21f, -0.96f, carbonDark, -2.18f, -0.21f, 0.96f, carbonDark)

        // 2. Sculpted Multi-Section Clamshell Nose, Hood & Stepped Teardrop Cockpit Canopy
        carQuadUp(2.28f, -0.14f, -0.78f, carbonEdge, 2.28f, -0.14f, 0.78f, carbonEdge, 2.24f, 0.08f, 0.78f, bodyDark, 2.24f, 0.08f, -0.78f, bodyDark)
        carQuadUp(2.24f, 0.08f, 0.76f, bodyDark, 2.24f, 0.08f, -0.76f, bodyDark, 1.66f, 0.22f, -0.74f, bodyMain, 1.66f, 0.22f, 0.74f, bodyMain)
        carQuadUp(1.66f, 0.22f, 0.72f, bodyMain, 1.66f, 0.22f, -0.72f, bodyMain, 0.88f, 0.34f, -0.74f, bodyBright, 0.88f, 0.34f, 0.74f, bodyBright)
        carQuadUp(1.52f, 0.235f, 0.26f, carbonDark, 1.52f, 0.235f, -0.26f, carbonDark, 1.06f, 0.325f, -0.30f, carbonEdge, 1.06f, 0.325f, 0.30f, carbonEdge)

        carQuadUp(0.88f, 0.34f, 0.72f, 0xFF0F2434.toInt(), 0.88f, 0.34f, -0.72f, 0xFF0F2434.toInt(), 0.16f, 0.72f, -0.58f, 0xFF38BDF8.toInt(), 0.16f, 0.72f, 0.58f, 0xFF38BDF8.toInt())
        carQuadUp(0.16f, 0.72f, 0.58f, bodyBright, 0.16f, 0.72f, -0.58f, bodyBright, -0.68f, 0.69f, -0.56f, bodyMain, -0.68f, 0.69f, 0.56f, bodyMain)
        // Aligned Aero Canopy Dome seated cleanly inside greenhouse (zero world-axis Z-clip)
        batch.pushOrientedEllipsoid3D(
            true,
            carWx(-0.18f, 0.63f, 0f), carWy(-0.18f, 0.63f, 0f), carWz(-0.18f, 0.63f, 0f),
            fx, fy, fz, rx, ry, rz, ux, uy, uz,
            halfF = 0.80f, halfR = 0.52f, halfU = 0.16f,
            colTop = 0xFF1E3A5F.toInt(), colMid = bodyMain, colBot = 0xFF0F172A.toInt(),
            lonSegs = 14,
        )
        batch.pushOrientedBox(
            true,
            carWx(-0.28f, 0.75f, 0f), carWy(-0.28f, 0.75f, 0f), carWz(-0.28f, 0.75f, 0f),
            fx, fy, fz, rx, ry, rz, ux, uy, uz,
            0.38f, 0.16f, 0.055f,
            bodyMain, trimCol, carbonDark,
        )
        carQuadUp(-0.68f, 0.68f, 0.54f, 0xFF1E293B.toInt(), -0.68f, 0.68f, -0.54f, 0xFF1E293B.toInt(), -1.58f, 0.42f, -0.60f, 0xFF0F172A.toInt(), -1.58f, 0.42f, 0.60f, 0xFF0F172A.toInt())
        for (louver in 0..3) {
            val lvx = -0.82f - louver * 0.18f
            val lvy = 0.66f - louver * 0.062f
            batch.pushOrientedBox(
                true,
                carWx(lvx, lvy, 0f), carWy(lvx, lvy, 0f), carWz(lvx, lvy, 0f),
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                0.045f, 0.42f, 0.022f,
                carbonEdge, trimCol, carbonDark,
            )
        }
        carQuadUp(-1.58f, 0.42f, 0.68f, bodyMain, -1.58f, 0.42f, -0.68f, bodyMain, -2.14f, 0.34f, -0.82f, bodyDark, -2.14f, 0.34f, 0.82f, bodyDark)

        // 3. Flared Front & Rear Fender Haunches, Coke-Bottle Pinched Doors, Flying Buttresses & Aero Side Pods!
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            val windSideCol = 0xFF163244.toInt()
            batch.pushOrientedBox(true, carWx(0.02f, -0.18f, s * 0.94f), carWy(0.02f, -0.18f, s * 0.94f), carWz(0.02f, -0.18f, s * 0.94f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 1.06f, 0.12f, 0.055f, carbonDark, trimCol, carbonDark)
            batch.pushOrientedBox(true, carWx(2.14f, -0.06f, s * 0.96f), carWy(2.14f, -0.06f, s * 0.96f), carWz(2.14f, -0.06f, s * 0.96f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.14f, 0.07f, 0.03f, trimCol, carbonEdge, carbonDark)

            val fenderArch = if (s > 0f) 1f else 0f
            if (s < 0f) {
                carQuadUp(2.20f, 0.12f, -0.74f, bodyMain, 2.20f, 0.12f, -0.96f, bodyDark, 1.32f, 0.36f, -1.03f, bodyBright, 1.32f, 0.32f, -0.72f, bodyMain)
                carQuadUp(1.32f, 0.32f, -0.72f, bodyMain, 1.32f, 0.36f, -1.03f, bodyBright, 0.66f, 0.28f, -0.92f, bodyDark, 0.66f, 0.30f, -0.70f, bodyMain)
                carQuadUp(0.66f, 0.30f, -0.72f, bodyMain, 0.66f, 0.28f, -0.84f, bodyDark, -0.62f, 0.34f, -0.88f, bodyDark, -0.62f, 0.34f, -0.70f, bodyMain)
                carQuadUp(0.66f, 0.28f, -0.84f, bodyDark, 0.66f, -0.14f, -0.88f, bodyDark, -0.62f, -0.14f, -0.92f, carbonEdge, -0.62f, 0.34f, -0.88f, bodyDark)
                carQuadUp(-0.62f, 0.34f, -0.70f, bodyMain, -0.62f, 0.34f, -0.98f, bodyBright, -1.36f, 0.44f, -1.05f, bodyBright, -1.36f, 0.40f, -0.68f, bodyMain)
                carQuadUp(-1.36f, 0.40f, -0.68f, bodyMain, -1.36f, 0.44f, -1.05f, bodyBright, -2.14f, 0.34f, -0.92f, bodyDark, -2.14f, 0.34f, -0.78f, bodyDark)
                carQuadUp(-0.62f, 0.34f, -0.98f, bodyMain, -0.62f, -0.14f, -0.94f, bodyDark, -2.14f, -0.12f, -0.92f, bodyDark, -2.14f, 0.34f, -0.92f, bodyDark)
                carQuadUp(0.84f, 0.34f, -0.72f, windSideCol, 0.16f, 0.70f, -0.58f, 0xFF38BDF8.toInt(), -0.68f, 0.67f, -0.56f, windSideCol, -0.66f, 0.34f, -0.74f, windSideCol)
                carQuadUp(-0.68f, 0.67f, -0.56f, bodyMain, -0.68f, 0.66f, -0.68f, bodyBright, -1.58f, 0.42f, -0.86f, bodyDark, -1.58f, 0.42f, -0.62f, bodyMain)
            } else {
                carQuadUp(2.20f, 0.12f, 0.96f, bodyDark, 2.20f, 0.12f, 0.74f, bodyMain, 1.32f, 0.32f, 0.72f, bodyMain, 1.32f, 0.36f, 1.03f, bodyBright)
                carQuadUp(1.32f, 0.36f, 1.03f, bodyBright, 1.32f, 0.32f, 0.72f, bodyMain, 0.66f, 0.30f, 0.70f, bodyMain, 0.66f, 0.28f, 0.92f, bodyDark)
                carQuadUp(0.66f, 0.28f, 0.84f, bodyDark, 0.66f, 0.30f, 0.72f, bodyMain, -0.62f, 0.34f, 0.70f, bodyMain, -0.62f, 0.34f, 0.88f, bodyDark)
                carQuadUp(0.66f, -0.14f, 0.88f, bodyDark, 0.66f, 0.28f, 0.84f, bodyDark, -0.62f, 0.34f, 0.88f, bodyDark, -0.62f, -0.14f, 0.92f, carbonEdge)
                carQuadUp(-0.62f, 0.34f, 0.98f, bodyBright, -0.62f, 0.34f, 0.70f, bodyMain, -1.36f, 0.40f, 0.68f, bodyMain, -1.36f, 0.44f, 1.05f, bodyBright)
                carQuadUp(-1.36f, 0.44f, 1.05f, bodyBright, -1.36f, 0.40f, 0.68f, bodyMain, -2.14f, 0.34f, 0.78f, bodyDark, -2.14f, 0.34f, 0.92f, bodyDark)
                carQuadUp(-0.62f, -0.14f, 0.94f, bodyDark, -0.62f, 0.34f, 0.98f, bodyMain, -2.14f, 0.34f, 0.92f, bodyDark, -2.14f, -0.12f, 0.92f, bodyDark)
                carQuadUp(0.16f, 0.70f, 0.58f, 0xFF38BDF8.toInt(), 0.84f, 0.34f, 0.72f, windSideCol, -0.66f, 0.34f, 0.74f, windSideCol, -0.68f, 0.67f, 0.56f, windSideCol)
                carQuadUp(-0.68f, 0.66f, 0.68f, bodyBright, -0.68f, 0.67f, 0.56f, bodyMain, -1.58f, 0.42f, 0.62f, bodyMain, -1.58f, 0.42f, 0.86f, bodyDark)
            }
            @Suppress("UNUSED_VARIABLE")
            val keepSide = fenderArch

            batch.pushOrientedBox(
                true,
                carWx(-0.64f, 0.08f, s * 0.90f), carWy(-0.64f, 0.08f, s * 0.90f), carWz(-0.64f, 0.08f, s * 0.90f),
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                0.24f, 0.09f, 0.22f,
                0xFF020617.toInt(), carbonDark, 0xFF020617.toInt(),
            )
            batch.pushOrientedBox(
                true,
                carWx(0.58f, 0.40f, s * 0.96f), carWy(0.58f, 0.40f, s * 0.96f), carWz(0.58f, 0.40f, s * 0.96f),
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                0.12f, 0.13f, 0.06f,
                bodyMain, carbonDark, bodyDark,
            )
        }

        batch.pushOrientedBox(true, carWx(-2.14f, 0.06f, 0f), carWy(-2.14f, 0.06f, 0f), carWz(-2.14f, 0.06f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.10f, 0.86f, 0.22f, carbonDark, carbonEdge, 0xFF020617.toInt())
        for (finIdx in -2..2) {
            val fzOff = finIdx * 0.28f
            batch.pushOrientedBox(
                true,
                carWx(-2.22f, -0.14f, fzOff), carWy(-2.22f, -0.14f, fzOff), carWz(-2.22f, -0.14f, fzOff),
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                0.18f, 0.025f, 0.12f,
                carbonDark, trimCol, carbonDark,
            )
        }

        // 4. Cambered Swan-Neck Carbon GT Rear Wing + Twin Hanging Pylons + Sculpted Endplates
        carQuadUp(-1.82f, 0.72f, 1.04f, carbonEdge, -1.82f, 0.72f, -1.04f, carbonEdge, -2.20f, 0.78f, -1.04f, trimCol, -2.20f, 0.78f, 1.04f, trimCol)
        for (s in intArrayOf(-1, 1)) {
            val ps = s.toFloat()
            batch.pushOrientedBox(
                true,
                carWx(-1.86f, 0.56f, ps * 0.44f), carWy(-1.86f, 0.56f, ps * 0.44f), carWz(-1.86f, 0.56f, ps * 0.44f),
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                0.14f, 0.032f, 0.22f,
                carbonEdge, carbonDark, carbonDark,
            )
            batch.pushOrientedBox(
                true,
                carWx(-2.01f, 0.74f, ps * 1.06f), carWy(-2.01f, 0.74f, ps * 1.06f), carWz(-2.01f, 0.74f, ps * 1.06f),
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                0.34f, 0.025f, 0.18f,
                bodyMain, trimCol, carbonDark,
            )
        }

        // 5. Recessed Carbon Taillight Housing, Constrained Self-Shadowed Brake Lamps, Quad Exhausts & Matrix Headlamps
        batch.pushOrientedBox(
            true,
            carWx(-2.14f, 0.24f, 0f), carWy(-2.14f, 0.24f, 0f), carWz(-2.14f, 0.24f, 0f),
            fx, fy, fz, rx, ry, rz, ux, uy, uz,
            0.055f, 0.90f, 0.068f,
            0xFF0A0D14.toInt(), 0xFF05070B.toInt(), 0xFF1E293B.toInt(),
        )
        val isReversing = car.reverseEngaged || car.vxLocalFwd < -0.15f
        val isBraking = car.brake01 > 0.04f && !isReversing
        val tailCol = if (isBraking) 0xFFFF1414.toInt() else 0xFF7F1218.toInt()
        val tailBevelCol = if (isBraking) 0xFFEF233C.toInt() else 0xFF450D12.toInt()
        val chmslCol = if (isBraking) 0xFFFF2424.toInt() else 0xFF4A0D10.toInt()
        batch.pushOrientedBox(
            true,
            carWx(-1.98f, 0.52f, 0f), carWy(-1.98f, 0.52f, 0f), carWz(-1.98f, 0.52f, 0f),
            fx, fy, fz, rx, ry, rz, ux, uy, uz,
            0.025f, 0.40f, 0.024f,
            chmslCol, tailBevelCol, chmslCol,
        )
        batch.pushOrientedBox(
            true,
            carWx(-2.19f, 0.01f, 0f), carWy(-2.19f, 0.01f, 0f), carWz(-2.19f, 0.01f, 0f),
            fx, fy, fz, rx, ry, rz, ux, uy, uz,
            0.024f, 0.075f, 0.032f,
            chmslCol, tailBevelCol, chmslCol,
        )
        if (isBraking) {
            // Self-illuminated high-mount 3rd brake bar (CHMSL) + vivid rear asphalt brake glow pool
            batch.pushQuad(
                false,
                carWx(-2.015f, 0.545f, -0.38f), carWy(-2.015f, 0.545f, -0.38f), carWz(-2.015f, 0.545f, -0.38f), 0xFFFF4D4D.toInt(),
                carWx(-2.015f, 0.545f, 0.38f), carWy(-2.015f, 0.545f, 0.38f), carWz(-2.015f, 0.545f, 0.38f), 0xFFFF4D4D.toInt(),
                carWx(-2.015f, 0.495f, 0.38f), carWy(-2.015f, 0.495f, 0.38f), carWz(-2.015f, 0.495f, 0.38f), 0xFFFF1A1A.toInt(),
                carWx(-2.015f, 0.495f, -0.38f), carWy(-2.015f, 0.495f, -0.38f), carWz(-2.015f, 0.495f, -0.38f), 0xFFFF1A1A.toInt(),
            )
            batch.pushQuad(
                false,
                carWx(-2.22f, -0.25f, -0.92f), groundCenterY + 0.03f, carWz(-2.22f, -0.25f, -0.92f), 0x7AFF1E1E.toInt(),
                carWx(-4.20f, -0.25f, -1.25f), groundCenterY + 0.03f, carWz(-4.20f, -0.25f, -1.25f), 0x0AEF4444.toInt(),
                carWx(-4.20f, -0.25f, 1.25f), groundCenterY + 0.03f, carWz(-4.20f, -0.25f, 1.25f), 0x0AEF4444.toInt(),
                carWx(-2.22f, -0.25f, 0.92f), groundCenterY + 0.03f, carWz(-2.22f, -0.25f, 0.92f), 0x7AFF1E1E.toInt(),
            )
            batch.pushPoint(carWx(-2.05f, 0.53f, 0f), carWy(-2.05f, 0.53f, 0f), carWz(-2.05f, 0.53f, 0f), 0xFFFF4444.toInt(), 15.0f)
            batch.pushPoint(carWx(-2.24f, 0.01f, 0f), carWy(-2.24f, 0.01f, 0f), carWz(-2.24f, 0.01f, 0f), 0xFFFF2424.toInt(), 12.0f)
        }
        for (s in intArrayOf(-1, 1)) {
            val lampSide = s * 0.62f
            batch.pushOrientedBox(
                true,
                carWx(-2.175f, 0.24f, lampSide), carWy(-2.175f, 0.24f, lampSide), carWz(-2.175f, 0.24f, lampSide),
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                0.034f, 0.24f, 0.052f,
                tailCol, tailBevelCol, tailCol,
            )
            if (isBraking) {
                // Emissive unlit LED brake lens + hot inner filament + layered crimson bloom halos (unmistakable day & night!)
                val zIn = lampSide - 0.23f
                val zOut = lampSide + 0.23f
                batch.pushQuad(
                    false,
                    carWx(-2.212f, 0.295f, zIn), carWy(-2.212f, 0.295f, zIn), carWz(-2.212f, 0.295f, zIn), 0xFFFF1E1E.toInt(),
                    carWx(-2.212f, 0.295f, zOut), carWy(-2.212f, 0.295f, zOut), carWz(-2.212f, 0.295f, zOut), 0xFFFF1E1E.toInt(),
                    carWx(-2.212f, 0.185f, zOut), carWy(-2.212f, 0.185f, zOut), carWz(-2.212f, 0.185f, zOut), 0xFFFF1E1E.toInt(),
                    carWx(-2.212f, 0.185f, zIn), carWy(-2.212f, 0.185f, zIn), carWz(-2.212f, 0.185f, zIn), 0xFFFF1E1E.toInt(),
                )
                batch.pushQuad(
                    false,
                    carWx(-2.222f, 0.262f, zIn + 0.05f), carWy(-2.222f, 0.262f, zIn + 0.05f), carWz(-2.222f, 0.262f, zIn + 0.05f), 0xFFFF9898.toInt(),
                    carWx(-2.222f, 0.262f, zOut - 0.05f), carWy(-2.222f, 0.262f, zOut - 0.05f), carWz(-2.222f, 0.262f, zOut - 0.05f), 0xFFFF9898.toInt(),
                    carWx(-2.222f, 0.218f, zOut - 0.05f), carWy(-2.222f, 0.218f, zOut - 0.05f), carWz(-2.222f, 0.218f, zOut - 0.05f), 0xFFFF9898.toInt(),
                    carWx(-2.222f, 0.218f, zIn + 0.05f), carWy(-2.222f, 0.218f, zIn + 0.05f), carWz(-2.222f, 0.218f, zIn + 0.05f), 0xFFFF9898.toInt(),
                )
                batch.pushPoint(carWx(-2.25f, 0.24f, lampSide), carWy(-2.25f, 0.24f, lampSide), carWz(-2.25f, 0.24f, lampSide), 0x90FF1E1E.toInt(), 24.0f)
                batch.pushPoint(carWx(-2.25f, 0.24f, lampSide), carWy(-2.25f, 0.24f, lampSide), carWz(-2.25f, 0.24f, lampSide), 0xFFFF4D4D.toInt(), 15.0f)
                batch.pushPoint(carWx(-2.25f, 0.24f, lampSide - s * 0.14f), carWy(-2.25f, 0.24f, lampSide - s * 0.14f), carWz(-2.25f, 0.24f, lampSide - s * 0.14f), 0xFFFF3030.toInt(), 13.0f)
            }
            if (isReversing) {
                val revSide = s * 0.34f
                batch.pushOrientedBox(
                    true,
                    carWx(-2.18f, 0.24f, revSide), carWy(-2.18f, 0.24f, revSide), carWz(-2.18f, 0.24f, revSide),
                    fx, fy, fz, rx, ry, rz, ux, uy, uz,
                    0.028f, 0.075f, 0.032f,
                    0xFFF8FAFC.toInt(), 0xFFE2E8F0.toInt(), 0xFFF8FAFC.toInt(),
                )
                batch.pushPoint(carWx(-2.23f, 0.24f, revSide), carWy(-2.23f, 0.24f, revSide), carWz(-2.23f, 0.24f, revSide), 0xF4F8FAFC.toInt(), 10.5f)
            }
            for (tipOff in floatArrayOf(0.42f, 0.56f)) {
                val tz = s * tipOff
                batch.pushTaperedPrism(
                    true,
                    carWx(-2.14f, -0.08f, tz), carWy(-2.14f, -0.08f, tz), carWz(-2.14f, -0.08f, tz),
                    carWx(-2.29f, -0.08f, tz), carWy(-2.29f, -0.08f, tz), carWz(-2.29f, -0.08f, tz),
                    0.068f, 0.065f, 10, 0xFFE2E8F0.toInt(), 0xFF64748B.toInt(), capEnds = true,
                )
            }
            batch.pushOrientedBox(
                true,
                carWx(2.10f, 0.14f, s * 0.66f), carWy(2.10f, 0.14f, s * 0.66f), carWz(2.10f, 0.14f, s * 0.66f),
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                0.14f, 0.16f, 0.04f,
                0xFFFEF9C3.toInt(), 0xFFE0F2FE.toInt(), 0xFF94A3B8.toInt(),
            )
            batch.pushPoint(
                carWx(2.22f, 0.14f, s * 0.66f),
                carWy(2.22f, 0.14f, s * 0.66f),
                carWz(2.22f, 0.14f, s * 0.66f),
                0xEEFEF9C3.toInt(),
                5.5f,
            )
        }

        // 6. 4 Proportional Low-Profile 22-Sided Cylindrical Tires, Outer Alloy Lip, Ventilated Discs, Calipers & 5-Spoke Star Hubs!
        val wheelLong = floatArrayOf(1.32f, 1.32f, -1.32f, -1.32f)
        val wheelSide = floatArrayOf(-0.92f, 0.92f, -0.95f, 0.95f)
        val tireRadiusM = 0.285f
        for (wIdx in 0 until 4) {
            val isFront = wIdx < 2
            val lf = wheelLong[wIdx]
            val ls = wheelSide[wIdx]
            val wx = cx + fx * lf + rx * ls - ux * 0.12f
            val wz = cz + fz * lf + rz * ls - uz * 0.12f
            val contactSurfaceY = carSim.sampleContinuousDrivingSurfaceY(wx, wz)
            val wy = if (car.isAirborne) {
                (cy + fy * lf + ry * ls - uy * 0.16f).coerceAtLeast(contactSurfaceY + tireRadiusM)
            } else {
                max(cy + fy * lf + ry * ls - uy * 0.12f, contactSurfaceY + tireRadiusM)
            }

            val steer = if (isFront) car.steerAngleRad else 0f
            val cs = cos(steer); val ss = sin(steer)
            val axleX = rx * cs - fx * ss
            val axleY = ry * cs - fy * ss
            val axleZ = rz * cs - fz * ss
            val fwdWheelX = fx * cs + rx * ss
            val fwdWheelY = fy * cs + ry * ss
            val fwdWheelZ = fz * cs + rz * ss

            // Crisp flat-tread GT3 cylindrical rubber tire + beveled inner/outer shoulders (no bloated capsule end-bulges)
            batch.pushTaperedPrism(
                true,
                wx - axleX * 0.105f, wy - axleY * 0.105f, wz - axleZ * 0.105f,
                wx + axleX * 0.105f, wy + axleY * 0.105f, wz + axleZ * 0.105f,
                tireRadiusM, tireRadiusM, 22, 0xFF0F172A.toInt(), 0xFF1E293B.toInt(), capEnds = false,
            )
            batch.pushTaperedPrism(
                true,
                wx - axleX * 0.105f, wy - axleY * 0.105f, wz - axleZ * 0.105f,
                wx - axleX * 0.132f, wy - axleY * 0.132f, wz - axleZ * 0.132f,
                tireRadiusM, tireRadiusM * 0.88f, 20, 0xFF1E293B.toInt(), 0xFF0F172A.toInt(), capEnds = true,
            )
            batch.pushTaperedPrism(
                true,
                wx + axleX * 0.105f, wy + axleY * 0.105f, wz + axleZ * 0.105f,
                wx + axleX * 0.132f, wy + axleY * 0.132f, wz + axleZ * 0.132f,
                tireRadiusM, tireRadiusM * 0.88f, 20, 0xFF1E293B.toInt(), 0xFF0F172A.toInt(), capEnds = true,
            )
            val outerSign = if (ls > 0f) 0.138f else -0.138f
            batch.pushTaperedPrism(
                true,
                wx + axleX * (outerSign * 0.72f), wy + axleY * (outerSign * 0.72f), wz + axleZ * (outerSign * 0.72f),
                wx + axleX * (outerSign * 0.98f), wy + axleY * (outerSign * 0.98f), wz + axleZ * (outerSign * 0.98f),
                0.195f, 0.180f, 18, 0xFFCBD5E1.toInt(), 0xFF64748B.toInt(), capEnds = true,
            )
            val calCol = if (car.brake01 > 0.1f) 0xFFB91C1C.toInt() else 0xFF7F1D1D.toInt()
            batch.pushOrientedBox(
                true,
                wx + axleX * (outerSign * 0.65f) - fwdWheelX * 0.09f,
                wy + axleY * (outerSign * 0.65f) - fwdWheelY * 0.09f,
                wz + axleZ * (outerSign * 0.65f) - fwdWheelZ * 0.09f,
                fwdWheelX, fwdWheelY, fwdWheelZ, axleX, axleY, axleZ, ux, uy, uz,
                0.068f, 0.038f, 0.092f,
                calCol, calCol, 0xFF7F1D1D.toInt(),
            )
            for (sp in 0 until 5) {
                val spokeAng = car.wheelSpinPhaseRad + sp * (2.0f * PI.toFloat() / 5.0f)
                val spX = fwdWheelX * cos(spokeAng) * 0.185f + ux * sin(spokeAng) * 0.185f
                val spY = fwdWheelY * cos(spokeAng) * 0.185f + uy * sin(spokeAng) * 0.185f
                val spZ = fwdWheelZ * cos(spokeAng) * 0.185f + uz * sin(spokeAng) * 0.185f
                batch.pushLine(
                    wx + axleX * outerSign, wy + axleY * outerSign, wz + axleZ * outerSign, trimCol,
                    wx + axleX * outerSign + spX, wy + axleY * outerSign + spY, wz + axleZ * outerSign + spZ, 0xFFF8FAFC.toInt(),
                )
            }
        }

        // High-RPM exhaust flame pop on upshift / full throttle
        if (isPlayer && car.throttle01 > 0.85f && car.engineRpm > 5900) {
            batch.pushTaperedPrism(
                false,
                cx - fx * 2.25f, cy - fy * 2.25f - 0.14f, cz - fz * 2.25f,
                cx - fx * 3.05f, cy - fy * 3.05f - 0.14f, cz - fz * 3.05f,
                0.16f, 0.03f, 6, 0xEE38BDF8.toInt(), 0x44F97316,
            )
        }
    }

    /** OpenGL ES 2.0 Sculpted 4x4 Baja Offroad Trophy Truck (Stage 135). */
    private fun buildSculptedOffroadTruck3D(
        car: TrackCarBodyState,
        groundCenterY: Float,
        effPitch: Float,
        effRoll: Float,
        ch: Float,
        sh: Float,
        rightHorizX: Float,
        rightHorizZ: Float,
    ) {
        val cp = cos(effPitch); val sp = sin(effPitch)
        val cr = cos(effRoll); val sr = sin(effRoll)
        val fx = ch * cp; val fy = sp; val fz = sh * cp
        // Unified right-handed roll basis (+effRoll drops +lz right side / leans RIGHT; -effRoll leans LEFT)
        val rx = rightHorizX * cr + ch * sp * sr
        val ry = -cp * sr
        val rz = rightHorizZ * cr + sh * sp * sr
        var ux = ry * fz - rz * fy; var uy = rz * fx - rx * fz; var uz = rx * fy - ry * fx
        val uLen = kotlin.math.sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-4f)
        ux /= uLen; uy /= uLen; uz /= uLen

        val cx = car.x; val cy = groundCenterY + 0.66f; val cz = car.z
        fun wx(lx: Float, ly: Float, lz: Float) = cx + fx * lx + rx * lz + ux * ly
        fun wy(lx: Float, ly: Float, lz: Float) = cy + fy * lx + ry * lz + uy * ly
        fun wz(lx: Float, ly: Float, lz: Float) = cz + fz * lx + rz * lz + uz * ly

        val bodyMain = if (car.primaryBodyArgb == 0xFF0EA5E9.toInt()) 0xFF0284C7.toInt() else 0xFFDC2626.toInt()
        val bodyBright = GrovePiTessellationMath.scaleColorRgb(bodyMain, 1.18f, 255)
        val bodyDark = GrovePiTessellationMath.scaleColorRgb(bodyMain, 0.55f, 255)
        val armor = 0xFF1F2937.toInt()
        val chassisSteel = 0xFF111827.toInt()
        val glass = 0xFF2563EB.toInt()

        // Solid opaque underbody belly pan, twin frame rails, skid plate & solid live axles
        batch.pushOrientedBox(true, wx(0.02f, 0.08f, 0f), wy(0.02f, 0.08f, 0f), wz(0.02f, 0.08f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 2.08f, 0.88f, 0.14f, armor, chassisSteel, chassisSteel)
        batch.pushOrientedBox(true, wx(1.94f, -0.02f, 0f), wy(1.94f, -0.02f, 0f), wz(1.94f, -0.02f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.44f, 0.62f, 0.12f, 0xFF64748B.toInt(), armor, chassisSteel)
        for (axLx in floatArrayOf(1.52f, -1.46f)) {
            batch.pushTaperedPrism(true, wx(axLx, -0.10f, -0.98f), wy(axLx, -0.10f, -0.98f), wz(axLx, -0.10f, -0.98f), wx(axLx, -0.10f, 0.98f), wy(axLx, -0.10f, 0.98f), wz(axLx, -0.10f, 0.98f), 0.085f, 0.085f, 8, chassisSteel, armor, capEnds = true)
            batch.pushOctaSphere(true, wx(axLx, -0.10f, 0f), wy(axLx, -0.10f, 0f), wz(axLx, -0.10f, 0f), 0.22f, 0.22f, 0.22f, armor, chassisSteel, chassisSteel, 8)
        }
        // Skidplate, bullbar, high-clearance body tub & pickup bed
        batch.pushOrientedBox(true, wx(0.05f, 0.36f, 0f), wy(0.05f, 0.36f, 0f), wz(0.05f, 0.36f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 2.22f, 0.98f, 0.28f, bodyMain, bodyBright, bodyDark)
        batch.pushOrientedBox(true, wx(1.52f, 0.56f, 0f), wy(1.52f, 0.56f, 0f), wz(1.52f, 0.56f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.72f, 0.90f, 0.16f, bodyBright, bodyMain, bodyDark)
        batch.pushOrientedBox(true, wx(2.30f, 0.22f, 0f), wy(2.30f, 0.22f, 0f), wz(2.30f, 0.22f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.14f, 0.86f, 0.22f, armor, 0xFF475569.toInt(), armor)
        // Cab greenhouse + roof LED lightbar
        batch.pushOrientedBox(true, wx(-0.08f, 0.94f, 0f), wy(-0.08f, 0.94f, 0f), wz(-0.08f, 0.94f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.78f, 0.84f, 0.34f, bodyMain, glass, armor)
        batch.pushOrientedBox(true, wx(0.36f, 1.32f, 0f), wy(0.36f, 1.32f, 0f), wz(0.36f, 1.32f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.08f, 0.72f, 0.06f, 0xFFFEF08A.toInt(), 0xFFFFFFFF.toInt(), 0xFFCA8A04.toInt())
        // Pickup bed sides + rollbar + bed spare wheel
        for (s in intArrayOf(-1, 1)) {
            batch.pushOrientedBox(true, wx(-1.42f, 0.72f, s * 0.88f), wy(-1.42f, 0.72f, s * 0.88f), wz(-1.42f, 0.72f, s * 0.88f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.78f, 0.12f, 0.24f, bodyBright, bodyMain, bodyDark)
            batch.pushTaperedPrism(true, wx(-0.74f, 1.24f, s * 0.78f), wy(-0.74f, 1.24f, s * 0.78f), wz(-0.74f, 1.24f, s * 0.78f), wx(-1.92f, 0.68f, s * 0.78f), wy(-1.92f, 0.68f, s * 0.78f), wz(-1.92f, 0.68f, s * 0.78f), 0.045f, 0.045f, 8, 0xFFCBD5E1.toInt(), 0xFF475569.toInt(), capEnds = true)
            // Coilover red suspension shock struts at each wheel arch
            for (lx in floatArrayOf(1.52f, -1.46f)) {
                batch.pushTaperedPrism(true, wx(lx, 0.36f, s * 0.78f), wy(lx, 0.36f, s * 0.78f), wz(lx, 0.36f, s * 0.78f), wx(lx, -0.14f, s * 0.94f), wy(lx, -0.14f, s * 0.94f), wz(lx, -0.14f, s * 0.94f), 0.055f, 0.045f, 8, 0xFFEF4444.toInt(), 0xFF991B1B.toInt(), capEnds = true)
            }
        }
        batch.pushTaperedPrism(true, wx(-1.38f, 0.72f, -0.16f), wy(-1.38f, 0.72f, -0.16f), wz(-1.38f, 0.72f, -0.16f), wx(-1.38f, 0.72f, 0.16f), wy(-1.38f, 0.72f, 0.16f), wz(-1.38f, 0.72f, 0.16f), 0.42f, 0.42f, 14, 0xFF14191D.toInt(), 0xFF3E352D.toInt(), capEnds = true)

        // 4 Oversized Knobby Offroad Tires (matching SW 3D+ larger radius!)
        val wheelLong = floatArrayOf(1.52f, 1.52f, -1.46f, -1.46f)
        val wheelSide = floatArrayOf(-1.08f, 1.08f, -1.08f, 1.08f)
        val tireR = 0.54f
        for (wi in 0 until 4) {
            val lf = wheelLong[wi]; val ls = wheelSide[wi]
            val steer = if (wi < 2) car.steerAngleRad else 0f
            val cs = cos(steer); val ss = sin(steer)
            val axX = rx * cs - fx * ss; val axY = ry * cs - fy * ss; val axZ = rz * cs - fz * ss
            val wX = cx + fx * lf + rx * ls - ux * 0.13f
            val wZ = cz + fz * lf + rz * ls - uz * 0.13f
            val surfY = carSim.sampleContinuousDrivingSurfaceY(wX, wZ)
            val wY = if (car.isAirborne) (cy + fy * lf + ry * ls - uy * 0.13f).coerceAtLeast(surfY + tireR) else max(cy + fy * lf + ry * ls - uy * 0.13f, surfY + tireR)
            batch.pushTaperedPrism(true, wX - axX * 0.25f, wY - axY * 0.25f, wZ - axZ * 0.25f, wX + axX * 0.25f, wY + axY * 0.25f, wZ + axZ * 0.25f, tireR, tireR, 18, 0xFF101316.toInt(), 0xFF3E352D.toInt(), capEnds = true)
            val outS = if (ls > 0f) 0.26f else -0.26f
            batch.pushTaperedPrism(true, wX + axX * outS * 0.85f, wY + axY * outS * 0.85f, wZ + axZ * outS * 0.85f, wX + axX * outS, wY + axY * outS, wZ + axZ * outS, 0.27f, 0.25f, 12, 0xFFCBD5E1.toInt(), 0xFF475569.toInt(), capEnds = true)
        }
    }

    /** OpenGL ES 2.0 Sculpted MX-450 Motocross Dirt Bike + Leaning Helmeted Rider (Stage 135). */
    private fun buildSculptedMotocrossBike3D(
        car: TrackCarBodyState,
        groundCenterY: Float,
        effPitch: Float,
        effRoll: Float,
        ch: Float,
        sh: Float,
        rightHorizX: Float,
        rightHorizZ: Float,
    ) {
        val cp = cos(effPitch); val sp = sin(effPitch)
        val cr = cos(effRoll); val sr = sin(effRoll)
        val fx = ch * cp; val fy = sp; val fz = sh * cp
        // Unified right-handed roll basis (+effRoll drops +lz right side / leans RIGHT; -effRoll leans LEFT)
        val rx = rightHorizX * cr + ch * sp * sr
        val ry = -cp * sr
        val rz = rightHorizZ * cr + sh * sp * sr
        var ux = ry * fz - rz * fy; var uy = rz * fx - rx * fz; var uz = rx * fy - ry * fx
        val uLen = kotlin.math.sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-4f)
        ux /= uLen; uy /= uLen; uz /= uLen

        val cx = car.x; val cy = groundCenterY + 0.02f; val cz = car.z
        fun wx(lx: Float, ly: Float, lz: Float) = cx + fx * lx + rx * lz + ux * ly
        fun wy(lx: Float, ly: Float, lz: Float) = cy + fy * lx + ry * lz + uy * ly
        fun wz(lx: Float, ly: Float, lz: Float) = cz + fz * lx + rz * lz + uz * ly

        val fairing = if (car.primaryBodyArgb == 0xFF0EA5E9.toInt()) 0xFF06B6D4.toInt() else 0xFFF97316.toInt()
        val accent = car.accentTrimArgb

        // Bold Inline Rear (19") & Steered Front (21") knobby dirt bike wheels
        val rW = floatArrayOf(-0.78f, 0.82f)
        val rRad = floatArrayOf(0.36f, 0.38f)
        val rHalfW = floatArrayOf(0.13f, 0.11f)
        for (wi in 0..1) {
            val steer = if (wi == 1) car.steerAngleRad else 0f
            val cs = cos(steer); val ss = sin(steer)
            val axX = rx * cs - fx * ss; val axY = ry * cs - fy * ss; val axZ = rz * cs - fz * ss
            val wX = wx(rW[wi], rRad[wi], 0f); val wY = wy(rW[wi], rRad[wi], 0f); val wZ = wz(rW[wi], rRad[wi], 0f)
            batch.pushTaperedPrism(true, wX - axX * rHalfW[wi], wY - axY * rHalfW[wi], wZ - axZ * rHalfW[wi], wX + axX * rHalfW[wi], wY + axY * rHalfW[wi], wZ + axZ * rHalfW[wi], rRad[wi], rRad[wi], 16, 0xFF101316.toInt(), 0xFF3E352D.toInt(), capEnds = true)
            batch.pushTaperedPrism(true, wX - axX * (rHalfW[wi] + 0.015f), wY - axY * (rHalfW[wi] + 0.015f), wZ - axZ * (rHalfW[wi] + 0.015f), wX + axX * (rHalfW[wi] + 0.015f), wY + axY * (rHalfW[wi] + 0.015f), wZ + axZ * (rHalfW[wi] + 0.015f), rRad[wi] * 0.60f, rRad[wi] * 0.60f, 12, 0xFFCBD5E1.toInt(), 0xFF64748B.toInt(), capEnds = true)
        }

        // Frame, swingarm, rear monoshock coil, gold USD forks, triple clamps, shrouds, number plates, fender, exhaust & wide handlebars
        batch.pushTaperedPrism(true, wx(-0.78f, 0.36f, 0f), wy(-0.78f, 0.36f, 0f), wz(-0.78f, 0.36f, 0f), wx(-0.08f, 0.58f, 0f), wy(-0.08f, 0.58f, 0f), wz(-0.08f, 0.58f, 0f), 0.075f, 0.095f, 8, 0xFFCBD5E1.toInt(), 0xFF64748B.toInt(), capEnds = true)
        batch.pushTaperedPrism(true, wx(-0.28f, 0.44f, 0f), wy(-0.28f, 0.44f, 0f), wz(-0.28f, 0.44f, 0f), wx(-0.08f, 0.86f, 0f), wy(-0.08f, 0.86f, 0f), wz(-0.08f, 0.86f, 0f), 0.055f, 0.055f, 8, 0xFFEF4444.toInt(), 0xFF991B1B.toInt(), capEnds = true)
        for (s in intArrayOf(-1, 1)) {
            val zOff = s * 0.12f
            batch.pushTaperedPrism(true, wx(0.48f, 1.04f, zOff), wy(0.48f, 1.04f, zOff), wz(0.48f, 1.04f, zOff), wx(0.82f, 0.38f, zOff), wy(0.82f, 0.38f, zOff), wz(0.82f, 0.38f, zOff), 0.040f, 0.036f, 8, 0xFFEAB308.toInt(), 0xFFCA8A04.toInt(), capEnds = true)
            batch.pushOrientedBox(true, wx(0.26f, 0.88f, s * 0.22f), wy(0.26f, 0.88f, s * 0.22f), wz(0.26f, 0.88f, s * 0.22f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.22f, 0.06f, 0.16f, fairing, 0xFFF8FAFC.toInt(), 0xFF0F172A.toInt())
            batch.pushOrientedBox(true, wx(-0.48f, 0.84f, s * 0.20f), wy(-0.48f, 0.84f, s * 0.20f), wz(-0.48f, 0.84f, s * 0.20f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.28f, 0.05f, 0.13f, 0xFFF8FAFC.toInt(), fairing, 0xFF1E293B.toInt())
            batch.pushOrientedBox(true, wx(0.48f, 1.15f, s * 0.42f), wy(0.48f, 1.15f, s * 0.42f), wz(0.48f, 1.15f, s * 0.42f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.06f, 0.10f, 0.06f, fairing, accent, 0xFF0F172A.toInt())
        }
        batch.pushOrientedBox(true, wx(0.72f, 0.90f, 0f), wy(0.72f, 0.90f, 0f), wz(0.72f, 0.90f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.28f, 0.10f, 0.045f, fairing, 0xFFF8FAFC.toInt(), fairing)
        batch.pushOrientedBox(true, wx(-0.06f, 0.94f, 0f), wy(-0.06f, 0.94f, 0f), wz(-0.06f, 0.94f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.50f, 0.18f, 0.16f, fairing, accent, 0xFF0F172A.toInt())
        batch.pushOrientedBox(true, wx(-0.82f, 1.04f, 0f), wy(-0.82f, 1.04f, 0f), wz(-0.82f, 1.04f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.30f, 0.14f, 0.055f, fairing, fairing, 0xFF1E293B.toInt())
        batch.pushTaperedPrism(true, wx(-0.14f, 0.68f, 0.19f), wy(-0.14f, 0.68f, 0.19f), wz(-0.14f, 0.68f, 0.19f), wx(-0.88f, 0.90f, 0.20f), wy(-0.88f, 0.90f, 0.20f), wz(-0.88f, 0.90f, 0.20f), 0.052f, 0.072f, 8, 0xFF94A3B8.toInt(), 0xFF475569.toInt(), capEnds = true)
        batch.pushTaperedPrism(true, wx(0.44f, 1.14f, -0.48f), wy(0.44f, 1.14f, -0.48f), wz(0.44f, 1.14f, -0.48f), wx(0.44f, 1.14f, 0.48f), wy(0.44f, 1.14f, 0.48f), wz(0.44f, 1.14f, 0.48f), 0.028f, 0.028f, 6, 0xFF1F2937.toInt(), 0xFF475569.toInt(), capEnds = true)

        // Articulated Leaning Helmeted MX Rider
        for (s in intArrayOf(-1, 1)) {
            val zS = s * 0.22f
            batch.pushTaperedPrism(true, wx(-0.08f, 0.48f, zS), wy(-0.08f, 0.48f, zS), wz(-0.08f, 0.48f, zS), wx(0.08f, 0.88f, zS * 0.88f), wy(0.08f, 0.88f, zS * 0.88f), wz(0.08f, 0.88f, zS * 0.88f), 0.068f, 0.080f, 8, 0xFF0F172A.toInt(), 0xFF1E293B.toInt(), capEnds = true)
            batch.pushTaperedPrism(true, wx(0.08f, 0.88f, zS * 0.88f), wy(0.08f, 0.88f, zS * 0.88f), wz(0.08f, 0.88f, zS * 0.88f), wx(-0.22f, 1.06f, zS * 0.65f), wy(-0.22f, 1.06f, zS * 0.65f), wz(-0.22f, 1.06f, zS * 0.65f), 0.080f, 0.088f, 8, 0xFF1E293B.toInt(), 0xFF334155.toInt(), capEnds = true)
            batch.pushTaperedPrism(true, wx(0.04f, 1.56f, zS * 1.05f), wy(0.04f, 1.56f, zS * 1.05f), wz(0.04f, 1.56f, zS * 1.05f), wx(0.44f, 1.14f, s * 0.40f), wy(0.44f, 1.14f, s * 0.40f), wz(0.44f, 1.14f, s * 0.40f), 0.060f, 0.044f, 6, accent, fairing, capEnds = true)
        }
        batch.pushOrientedBox(true, wx(-0.08f, 1.34f, 0f), wy(-0.08f, 1.34f, 0f), wz(-0.08f, 1.34f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.18f, 0.28f, 0.28f, fairing, 0xFFF8FAFC.toInt(), accent)
        batch.pushOrientedEllipsoid3D(true, wx(0.09f, 1.79f, 0f), wy(0.09f, 1.79f, 0f), wz(0.09f, 1.79f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, halfF = 0.18f, halfR = 0.15f, halfU = 0.16f, colTop = 0xFFF8FAFC.toInt(), colMid = fairing, colBot = 0xFF0F172A.toInt(), lonSegs = 10)
    }

    private fun buildSkidmarksSmokeAndSlipstreamRibbons3D() {
        for (k in carSim.skidRing.indices) {
            val sk = carSim.skidRing[k]
            if (!sk.active) continue
            val prev = carSim.skidRing[(k - 1 + carSim.skidRing.size) % carSim.skidRing.size]
            if (!prev.active || abs(sk.ageSec - prev.ageSec) > 0.25f) continue
            val alpha = ((1.0f - sk.ageSec / 9.0f) * 170f).toInt().coerceIn(18, 175)
            val col = Color.argb(alpha, 12, 15, 20)
            batch.pushLine(prev.lx, prev.ly + 0.05f, prev.lz, col, sk.lx, sk.ly + 0.05f, sk.lz, col)
            batch.pushLine(prev.rx, prev.ry + 0.05f, prev.rz, col, sk.rx, sk.ry + 0.05f, sk.rz, col)
        }

        // Volumetric ground-hugging Beer-Lambert tire-vapor, wet rain spray & snow roost plumes
        for (sm in carSim.smokePool) {
            if (!sm.active) continue
            val expFade = exp(-sm.ageSec * 2.35f).coerceIn(0.02f, 1f)
            val coreA = (expFade * (if (sm.kind == 2) 115f else if (sm.kind == 1) 88f else 68f)).toInt().coerceIn(4, 122)
            val veilA = (expFade * (if (sm.kind == 2) 52f else if (sm.kind == 1) 42f else 32f)).toInt().coerceIn(2, 56)
            val cCore = when (sm.kind) {
                1 -> Color.argb(coreA, 184, 224, 248)
                2 -> Color.argb(coreA, 244, 250, 255)
                3 -> Color.argb(coreA, 192, 138, 86)
                else -> Color.argb(coreA, 224, 234, 244)
            }
            val cVeil = when (sm.kind) {
                1 -> Color.argb(veilA, 148, 206, 240)
                2 -> Color.argb(veilA, 220, 238, 252)
                3 -> Color.argb(veilA, 152, 104, 62)
                else -> Color.argb(veilA, 204, 218, 232)
            }
            batch.pushOrientedEllipsoid3D(
                false, sm.x, sm.y + 0.12f, sm.z,
                1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f,
                sm.radiusM * 1.35f, sm.radiusM * 1.35f, sm.radiusM * 0.45f,
                cCore, cCore, cVeil, 8,
            )
            batch.pushOrientedEllipsoid3D(
                false, sm.x, sm.y + 0.16f, sm.z,
                1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f,
                sm.radiusM * 2.25f, sm.radiusM * 2.25f, sm.radiusM * 0.65f,
                cVeil, cVeil, 0x04DCE6F2, 8,
            )
        }
        // Kinetic collision / curb-scrape spark streaks
        for (sp in carSim.sparkPool) {
            if (!sp.active) continue
            val a = ((1f - sp.ageSec / 0.48f) * 240f).toInt().coerceIn(20, 245)
            val tailX = sp.x - sp.vx * 0.045f
            val tailY = sp.y - sp.vy * 0.045f
            val tailZ = sp.z - sp.vz * 0.045f
            batch.pushLine(sp.x, sp.y, sp.z, Color.argb(a, 255, 244, 180), tailX, tailY, tailZ, Color.argb((a * 0.55f).toInt(), 255, 130, 32))
            batch.pushPoint(sp.x, sp.y, sp.z, Color.argb(a, 255, 232, 138), 5.0f)
        }

        // 3D Aerodynamic Slipstream Draft Wake Ribbons when drafting behind Rival Car!
        val draft = carSim.playerSlipstream01
        if (draft > 0.06f && carSim.showRivalCar) {
            val alpha = (draft * 195f).toInt().coerceIn(28, 205)
            val draftCol = Color.argb(alpha, 56, 248, 255)
            val rCh = cos(carSim.rivalCar.headingRad)
            val rSh = sin(carSim.rivalCar.headingRad)
            val pCh = cos(carSim.playerCar.headingRad)
            val pSh = sin(carSim.playerCar.headingRad)
            for (side in intArrayOf(-1, 1)) {
                val s = side * 0.78f
                batch.pushLine(
                    carSim.rivalCar.x - rCh * 2.1f - rSh * s, carSim.rivalCar.y + 0.58f, carSim.rivalCar.z - rSh * 2.1f + rCh * s, draftCol,
                    carSim.playerCar.x + pCh * 1.9f - pSh * s, carSim.playerCar.y + 0.52f, carSim.playerCar.z + pSh * 1.9f + pCh * s, 0x3338F8FF,
                )
            }
        }
    }

    /**
     * Stage 130: True 3D OpenGL ES 2.0 rain streaks, swirling snowflakes & Storm Gale
     * 3D forked lightning bolts surrounding the circuit & driver camera.
     */
    private fun buildDrivingWeatherPrecipAndLightning3D() {
        if (carSim.cameraMode == TrackCameraMode.TOP_MAP) return
        if (carSim.trackBoltAlpha01 > 0.05f) {
            val coreCol = Color.argb((carSim.trackBoltAlpha01 * 255f).toInt().coerceIn(55, 255), 245, 252, 255)
            val haloCol = Color.argb((carSim.trackBoltAlpha01 * 155f).toInt().coerceIn(28, 175), 130, 208, 255)
            for (k in 0 until 8) {
                batch.pushTaperedPrism(
                    false,
                    carSim.trackBoltWorldX[k], carSim.trackBoltWorldY[k], carSim.trackBoltWorldZ[k],
                    carSim.trackBoltWorldX[k + 1], carSim.trackBoltWorldY[k + 1], carSim.trackBoltWorldZ[k + 1],
                    1.35f, 0.95f, 5, haloCol, haloCol,
                )
                batch.pushTaperedPrism(
                    false,
                    carSim.trackBoltWorldX[k], carSim.trackBoltWorldY[k], carSim.trackBoltWorldZ[k],
                    carSim.trackBoltWorldX[k + 1], carSim.trackBoltWorldY[k + 1], carSim.trackBoltWorldZ[k + 1],
                    0.42f, 0.28f, 5, coreCol, coreCol,
                )
            }
        }

        val pInt = carSim.trackPrecipIntensity01
        if (pInt <= 0.05f) return
        val t = carSim.simTimeSec
        val count = (44 + pInt * 124f).roundToInt().coerceIn(36, 168)
        val cx = carSim.camEyeX + carSim.camFwdX * 16f
        val cy = carSim.camEyeY
        val cz = carSim.camEyeZ + carSim.camFwdZ * 16f
        val isSnow = carSim.trackIsSnowing
        val gale = carSim.trackStormGale01
        for (i in 0 until count) {
            val h = (i * 2654435761L) and 0x7FFFFFFFL
            val ox = ((((h and 0x3FF) / 1023f) - 0.5f) * 58f)
            val oz = (((((h ushr 10) and 0x3FF) / 1023f) - 0.5f) * 58f)
            val fall = ((t * (if (isSnow) 0.34f else 1.75f) + i * 0.13f) % 1.0f)
            val oy = (0.65f - fall) * 26f
            val px = cx + ox + (if (isSnow) sin(t * 2.2f + i) * 1.4f + gale * 2.5f else 0f)
            val py = (cy + oy).coerceAtLeast(carSim.playerCar.y - 0.2f)
            val pz = cz + oz
            if (isSnow) {
                batch.pushPoint(px, py, pz, Color.argb(232, 245, 250, 255), (4.4f + 2.4f * pInt))
            } else {
                val rCol = Color.argb((122 + (pInt * 96f).toInt()).coerceIn(90, 222), 184, 232, 255)
                batch.pushLine(px, py, pz, rCol, px - (0.35f + 0.65f * gale), py - 1.65f, pz - 0.28f, rCol)
            }
        }
    }
}

// =================================================================================================
// 5. 3D WAVEFRONT `.OBJ` CAD & CAM G-CODE STUDIO — HARDWARE OPENGL ES 2.0 Z-BUFFERED RENDERER
// =================================================================================================

class CadObjOpenGlSurfaceView(
    context: Context,
) : GLSurfaceView(context) {

    val glRenderer: CadObjOpenGlRenderer = CadObjOpenGlRenderer()

    init {
        this.setEGLContextClientVersion(2)
        this.setEGLConfigChooser(SenviaHardwareProfileManager.createSafeEglConfigChooser(context))
        this.preserveEGLContextOnPause = true
        this.setRenderer(glRenderer)
        this.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        this.holder.addCallback(object : android.view.SurfaceHolder.Callback {
            override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                this@CadObjOpenGlSurfaceView.requestRender()
            }

            override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) {
                this@CadObjOpenGlSurfaceView.requestRender()
            }

            override fun surfaceDestroyed(holder: android.view.SurfaceHolder) = Unit
        })
    }

    fun syncState(
        mesh: WavefrontObjMesh,
        renderMode: CadRenderMode,
        yawRad: Float,
        pitchRad: Float,
        zoomScale: Float,
        sectionCutEnabled: Boolean,
        sectionCutZ: Float,
        camArtifact: CamGcodeArtifact?,
        selectedFaces: Set<Int>,
        selectedVertices: Set<Int> = emptySet(),
        showGizmoAxes: Boolean = false,
        showDimensionBox: Boolean = false,
        faceColorsArgb: IntArray? = null,
    ) {
        glRenderer.activeMesh = mesh
        glRenderer.renderMode = renderMode
        glRenderer.yawRad = yawRad
        glRenderer.pitchRad = pitchRad
        glRenderer.zoomScale = zoomScale
        glRenderer.sectionCutEnabled = sectionCutEnabled
        glRenderer.sectionCutZ = sectionCutZ
        glRenderer.activeCamArtifact = camArtifact
        glRenderer.selectedFacesSnapshot = if (selectedFaces.isEmpty()) emptySet() else HashSet(selectedFaces)
        glRenderer.selectedVerticesSnapshot = if (selectedVertices.isEmpty()) emptySet() else HashSet(selectedVertices)
        glRenderer.showGizmoAxes = showGizmoAxes
        glRenderer.showDimensionBox = showDimensionBox
        glRenderer.faceColorsSnapshot = faceColorsArgb?.copyOf()
    }
}

class CadObjOpenGlRenderer : GLSurfaceView.Renderer {

    private val batch = SimGlBatchRenderer(
        maxOpaqueVerts = 56000,
        maxTransVerts = 12000,
        maxLineVerts = 24000,
        maxPointVerts = 1800,
    )
    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private var vpW: Int = 1
    private var vpH: Int = 1

    @Volatile var activeMesh: WavefrontObjMesh? = null
    @Volatile var renderMode: CadRenderMode = CadRenderMode.LIT_PHONG_SOLID
    @Volatile var yawRad: Float = 0.58f
    @Volatile var pitchRad: Float = 0.36f
    @Volatile var zoomScale: Float = 1.0f
    @Volatile var sectionCutEnabled: Boolean = false
    @Volatile var sectionCutZ: Float = 0.15f
    @Volatile var activeCamArtifact: CamGcodeArtifact? = null
    @Volatile var selectedFacesSnapshot: Set<Int> = emptySet()
    @Volatile var selectedVerticesSnapshot: Set<Int> = emptySet()
    @Volatile var showGizmoAxes: Boolean = false
    @Volatile var showDimensionBox: Boolean = false
    @Volatile var faceColorsSnapshot: IntArray? = null

    private var cachedNormalMesh: WavefrontObjMesh? = null
    private var cachedNormalTriCount: Int = -1
    private var cachedNormalVertSize: Int = -1
    private var smoothCornerNormals: FloatArray = FloatArray(0)

    private fun ensureSmoothCornerNormals(mesh: WavefrontObjMesh): FloatArray {
        val triCount = mesh.triangleCount
        val vertSize = mesh.verticesXYZ.size
        if (cachedNormalMesh === mesh && cachedNormalTriCount == triCount && cachedNormalVertSize == vertSize &&
            smoothCornerNormals.size == triCount * 9
        ) {
            return smoothCornerNormals
        }
        val vertCount = (vertSize / 3).coerceAtLeast(1)
        val tris = mesh.triIndices
        val fNorms = mesh.faceNormalsXYZ
        val head = IntArray(vertCount) { -1 }
        val next = IntArray(triCount * 3)
        val triOf = IntArray(triCount * 3)
        var slot = 0
        for (t in 0 until triCount) {
            for (c in 0 until 3) {
                val vi = tris[t * 3 + c]
                if (vi in 0 until vertCount) {
                    triOf[slot] = t
                    next[slot] = head[vi]
                    head[vi] = slot
                }
                slot++
            }
        }
        val cosCrease = 0.7431448f // cos(42 deg)
        val out = FloatArray(triCount * 9)
        for (t in 0 until triCount) {
            val fnx = fNorms[t * 3]; val fny = fNorms[t * 3 + 1]; val fnz = fNorms[t * 3 + 2]
            for (c in 0 until 3) {
                val vi = tris[t * 3 + c]
                var sx = fnx; var sy = fny; var sz = fnz
                if (vi in 0 until vertCount) {
                    var node = head[vi]
                    while (node != -1) {
                        val ot = triOf[node]
                        if (ot != t) {
                            val onx = fNorms[ot * 3]; val ony = fNorms[ot * 3 + 1]; val onz = fNorms[ot * 3 + 2]
                            if (fnx * onx + fny * ony + fnz * onz >= cosCrease) {
                                sx += onx; sy += ony; sz += onz
                            }
                        }
                        node = next[node]
                    }
                }
                val len = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-5f)
                val o = (t * 3 + c) * 3
                out[o] = sx / len; out[o + 1] = sy / len; out[o + 2] = sz / len
            }
        }
        cachedNormalMesh = mesh
        cachedNormalTriCount = triCount
        cachedNormalVertSize = vertSize
        smoothCornerNormals = out
        return out
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        batch.initGlPrograms()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        vpW = width.coerceAtLeast(1)
        vpH = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, vpW, vpH)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClearColor(0.016f, 0.051f, 0.071f, 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (!batch.isReady()) return
        val mesh = activeMesh ?: return

        val camDist = 3.15f
        val zoom = zoomScale.coerceIn(0.42f, 3.8f)
        val aspect = vpW.toFloat() / vpH.toFloat().coerceAtLeast(1f)
        // Exact perspective focal match to ObjCadCanvasView (`radPx = min(vw, vh) * 0.39f * zoomScale`, `cy = vh * 0.52f`)
        val halfTanMin = 1.0f / (2.0f * 0.39f * zoom * camDist)
        val halfTanY = if (vpW >= vpH) halfTanMin else (halfTanMin / aspect)
        val fovYDeg = (2.0f * atan(halfTanY) * (180.0f / PI.toFloat())).coerceIn(10.0f, 110.0f)

        Matrix.perspectiveM(projMatrix, 0, fovYDeg, aspect, 0.35f, 18.0f)
        // Shift projection Y by -0.04 NDC so vertical optical center sits at 52% from top, matching ObjCadCanvasView!
        projMatrix[9] = -0.04f
        Matrix.setLookAtM(viewMatrix, 0, 0f, 0f, camDist, 0f, 0f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        batch.beginFrame()
        batch.eyeX = 0f; batch.eyeY = 0f; batch.eyeZ = camDist
        batch.sunDirX = 0.44f; batch.sunDirY = 0.62f; batch.sunDirZ = 0.65f
        batch.ambientBase = 0.30f
        batch.specGain = 0.52f
        batch.setPointLightA(2.4f, 1.8f, 2.2f, 1.0f, 0.90f, 0.76f, 8.5f)
        batch.setPointLightB(-2.6f, 0.9f, -1.8f, 0.38f, 0.80f, 1.0f, 9.0f)
        batch.fogR = 0.016f; batch.fogG = 0.051f; batch.fogB = 0.071f
        batch.fogStart = 12.0f; batch.fogSpan = 20.0f; batch.maxFog = 0.0f

        val cyaw = cos(yawRad); val syaw = sin(yawRad)
        val cp = cos(pitchRad); val sp = sin(pitchRad)

        fun rotX(x: Float, z: Float): Float = x * cyaw + z * syaw
        fun rotY(x: Float, y: Float, z: Float): Float {
            val z1 = -x * syaw + z * cyaw
            return y * cp - z1 * sp
        }
        fun rotZ(x: Float, y: Float, z: Float): Float {
            val z1 = -x * syaw + z * cyaw
            return y * sp + z1 * cp
        }

        // Subtle rotated 3D CAD workplane reference grid at Y = -0.95
        val gridY = -0.95f
        for (g in -4..4) {
            val u = g * 0.30f
            val col = if (g == 0) 0x5538F8FF else 0x241E5F70
            batch.pushLine(
                rotX(u, -1.2f), rotY(u, gridY, -1.2f), rotZ(u, gridY, -1.2f), col,
                rotX(u, 1.2f), rotY(u, gridY, 1.2f), rotZ(u, gridY, 1.2f), col,
            )
            batch.pushLine(
                rotX(-1.2f, u), rotY(-1.2f, gridY, u), rotZ(-1.2f, gridY, u), col,
                rotX(1.2f, u), rotY(1.2f, gridY, u), rotZ(1.2f, gridY, u), col,
            )
        }

        val verts = mesh.verticesXYZ
        val tris = mesh.triIndices
        val fNorms = mesh.faceNormalsXYZ
        val selFaces = selectedFacesSnapshot
        val isCamMode = (renderMode == CadRenderMode.CAM_GCODE_TOOLPATH)
        val isWireMode = (renderMode == CadRenderMode.PI_TESSELLATED_WIRE)

        // Build hardware Z-buffered 3D `.OBJ` triangles (translucent ghosted reference mesh when viewing CAM G-code!)
        val useOpaqueMesh = !isCamMode
        val baseFrontCol = when {
            isCamMode -> 0x441F7A8C
            else -> 0xFF1F7A8C.toInt()
        }
        val baseBackCol = 0xFF8C4A27.toInt()
        val selFaceCol = 0xFFEAB308.toInt()

        val cornerNorms = ensureSmoothCornerNormals(mesh)
        for (t in 0 until mesh.triangleCount) {
            val i0 = tris[t * 3]
            val i1 = tris[t * 3 + 1]
            val i2 = tris[t * 3 + 2]

            val x0 = verts[i0 * 3]; val y0 = verts[i0 * 3 + 1]; val z0 = verts[i0 * 3 + 2]
            val x1 = verts[i1 * 3]; val y1 = verts[i1 * 3 + 1]; val z1 = verts[i1 * 3 + 2]
            val x2 = verts[i2 * 3]; val y2 = verts[i2 * 3 + 1]; val z2 = verts[i2 * 3 + 2]

            if (sectionCutEnabled && ((z0 + z1 + z2) / 3.0f) > sectionCutZ) {
                continue
            }

            val rx0 = rotX(x0, z0); val ry0 = rotY(x0, y0, z0); val rz0 = rotZ(x0, y0, z0)
            val rx1 = rotX(x1, z1); val ry1 = rotY(x1, y1, z1); val rz1 = rotZ(x1, y1, z1)
            val rx2 = rotX(x2, z2); val ry2 = rotY(x2, y2, z2); val rz2 = rotZ(x2, y2, z2)

            val nx = fNorms[t * 3]; val ny = fNorms[t * 3 + 1]; val nz = fNorms[t * 3 + 2]
            val rnxF = rotX(nx, nz)
            val rnyF = rotY(nx, ny, nz)
            val rnzF = rotZ(nx, ny, nz)

            // Determine camera-facing orientation so section-cut interior faces render with warm bronze interior normal!
            val vxCam = -((rx0 + rx1 + rx2) / 3.0f)
            val vyCam = -((ry0 + ry1 + ry2) / 3.0f)
            val vzCam = camDist - ((rz0 + rz1 + rz2) / 3.0f)
            val facing = rnxF * vxCam + rnyF * vyCam + rnzF * vzCam
            val isFront = facing >= 0f
            if (!isFront && !sectionCutEnabled && !isCamMode) continue
            val flipSign = if (isFront) 1f else -1f

            val perFaceColors = faceColorsSnapshot
            val matFaceCol = if (perFaceColors != null && t < perFaceColors.size && perFaceColors[t] != 0) {
                if (isCamMode) (perFaceColors[t] and 0x00FFFFFF) or 0x44000000 else (perFaceColors[t] and 0x00FFFFFF) or (0xFF shl 24)
            } else baseFrontCol
            val col = when {
                t in selFaces -> selFaceCol
                isFront -> matFaceCol
                else -> baseBackCol
            }
            val n0o = (t * 3) * 3; val n1o = n0o + 3; val n2o = n0o + 6
            val n0x = cornerNorms[n0o]; val n0y = cornerNorms[n0o + 1]; val n0z = cornerNorms[n0o + 2]
            val n1x = cornerNorms[n1o]; val n1y = cornerNorms[n1o + 1]; val n1z = cornerNorms[n1o + 2]
            val n2x = cornerNorms[n2o]; val n2y = cornerNorms[n2o + 1]; val n2z = cornerNorms[n2o + 2]
            batch.pushLitVert(useOpaqueMesh, rx0, ry0, rz0, flipSign * rotX(n0x, n0z), flipSign * rotY(n0x, n0y, n0z), flipSign * rotZ(n0x, n0y, n0z), col)
            batch.pushLitVert(useOpaqueMesh, rx1, ry1, rz1, flipSign * rotX(n1x, n1z), flipSign * rotY(n1x, n1y, n1z), flipSign * rotZ(n1x, n1y, n1z), col)
            batch.pushLitVert(useOpaqueMesh, rx2, ry2, rz2, flipSign * rotX(n2x, n2z), flipSign * rotY(n2x, n2y, n2z), flipSign * rotZ(n2x, n2y, n2z), col)

            if (isWireMode) {
                val wCol = 0x8838F8FF.toInt()
                batch.pushLine(rx0, ry0, rz0 + 0.003f, wCol, rx1, ry1, rz1 + 0.003f, wCol)
                batch.pushLine(rx1, ry1, rz1 + 0.003f, wCol, rx2, ry2, rz2 + 0.003f, wCol)
                batch.pushLine(rx2, ry2, rz2 + 0.003f, wCol, rx0, ry0, rz0 + 0.003f, wCol)
            }
        }

        // Crisp CAD sharp-crease edge lines on solid Phong assemblies (zero heap allocations)
        if (renderMode == CadRenderMode.LIT_PHONG_SOLID) {
            val edgeCol = 0x88103846.toInt()
            val edges = mesh.edgeVertPairs
            val creases = mesh.edgeIsSharpCrease
            val edgeLim = kotlin.math.min(mesh.edgeCount, creases.size)
            val vLim = verts.size / 3
            for (e in 0 until edgeLim) {
                if (!creases[e]) continue
                val v0 = edges[e * 2]
                val v1 = edges[e * 2 + 1]
                if (v0 !in 0 until vLim || v1 !in 0 until vLim) continue
                val ax = verts[v0 * 3]; val ay = verts[v0 * 3 + 1]; val az = verts[v0 * 3 + 2]
                val bx = verts[v1 * 3]; val by = verts[v1 * 3 + 1]; val bz = verts[v1 * 3 + 2]
                if (sectionCutEnabled && ((az + bz) * 0.5f) > sectionCutZ) continue
                batch.pushLine(
                    rotX(ax, az), rotY(ax, ay, az), rotZ(ax, ay, az) + 0.0025f, edgeCol,
                    rotX(bx, bz), rotY(bx, by, bz), rotZ(bx, by, bz) + 0.0025f, edgeCol,
                )
            }
        }

        // Render 3D RS-274 CAM G-Code / M-Code Toolpath Segments in Hardware Depth Space!
        val camArt = activeCamArtifact
        if (isCamMode && camArt != null) {
            val totalLayers = camArt.layerCount.coerceAtLeast(1)
            for (seg in camArt.toolpathSegments) {
                val sx0 = rotX(seg.x0Norm, seg.z0Norm)
                val sy0 = rotY(seg.x0Norm, seg.y0Norm, seg.z0Norm)
                val sz0 = rotZ(seg.x0Norm, seg.y0Norm, seg.z0Norm)

                val sx1 = rotX(seg.x1Norm, seg.z1Norm)
                val sy1 = rotY(seg.x1Norm, seg.y1Norm, seg.z1Norm)
                val sz1 = rotZ(seg.x1Norm, seg.y1Norm, seg.z1Norm)

                val col = if (seg.isRapidTravel) {
                    0x88F59E0B.toInt() // Amber G00 rapid move
                } else {
                    val lf = (seg.layerIndex.toFloat() / totalLayers.toFloat()).coerceIn(0f, 1f)
                    Color.rgb(
                        (34 + (56 - 34) * lf).toInt(),
                        (197 + (248 - 197) * lf).toInt(),
                        (94 + (255 - 94) * lf).toInt(),
                    )
                }
                batch.pushLine(sx0, sy0, sz0, col, sx1, sy1, sz1, col)
            }
        }

        // 3D Selection Vertex Markers, Transform XYZ Gizmo & Bounding-Box Dimension Callouts
        val selVerts = selectedVerticesSnapshot
        if (selVerts.isNotEmpty()) {
            val vLim = verts.size / 3
            for (vIdx in selVerts) {
                if (vIdx in 0 until vLim) {
                    val vx = verts[vIdx * 3]; val vy = verts[vIdx * 3 + 1]; val vz = verts[vIdx * 3 + 2]
                    batch.pushPoint(rotX(vx, vz), rotY(vx, vy, vz), rotZ(vx, vy, vz) + 0.008f, 0xFF38F8FF.toInt(), 8.5f)
                }
            }
        }
        if (showGizmoAxes && (selVerts.isNotEmpty() || selFaces.isNotEmpty())) {
            val vLim = verts.size / 3
            var sumX = 0f; var sumY = 0f; var sumZ = 0f; var cnt = 0
            if (selVerts.isNotEmpty()) {
                for (vIdx in selVerts) {
                    if (vIdx in 0 until vLim) {
                        sumX += verts[vIdx * 3]; sumY += verts[vIdx * 3 + 1]; sumZ += verts[vIdx * 3 + 2]
                        cnt++
                    }
                }
            } else {
                for (fIdx in selFaces) {
                    if (fIdx in 0 until mesh.triangleCount) {
                        for (k in 0..2) {
                            val vi = tris[fIdx * 3 + k]
                            if (vi in 0 until vLim) {
                                sumX += verts[vi * 3]; sumY += verts[vi * 3 + 1]; sumZ += verts[vi * 3 + 2]
                                cnt++
                            }
                        }
                    }
                }
            }
            if (cnt > 0) {
                val gx = sumX / cnt; val gy = sumY / cnt; val gz = sumZ / cnt
                val ogx = rotX(gx, gz); val ogy = rotY(gx, gy, gz); val ogz = rotZ(gx, gy, gz) + 0.01f
                val axisLen = 0.38f
                batch.pushLine(ogx, ogy, ogz, 0xFFFF4D6D.toInt(), rotX(gx + axisLen, gz), rotY(gx + axisLen, gy, gz), rotZ(gx + axisLen, gy, gz) + 0.01f, 0xFFFF4D6D.toInt())
                batch.pushLine(ogx, ogy, ogz, 0xFF34D399.toInt(), rotX(gx, gz), rotY(gx, gy + axisLen, gz), rotZ(gx, gy + axisLen, gz) + 0.01f, 0xFF34D399.toInt())
                batch.pushLine(ogx, ogy, ogz, 0xFF38BDF8.toInt(), rotX(gx, gz + axisLen), rotY(gx, gy, gz + axisLen), rotZ(gx, gy, gz + axisLen) + 0.01f, 0xFF38BDF8.toInt())
                batch.pushPoint(ogx, ogy, ogz, 0xFFFACC15.toInt(), 9.0f)
            }
        }
        if (showDimensionBox && verts.size >= 3) {
            var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            val vLim = verts.size / 3
            for (v in 0 until vLim) {
                val vx = verts[v * 3]; val vy = verts[v * 3 + 1]; val vz = verts[v * 3 + 2]
                if (vx < minX) minX = vx; if (vx > maxX) maxX = vx
                if (vy < minY) minY = vy; if (vy > maxY) maxY = vy
                if (vz < minZ) minZ = vz; if (vz > maxZ) maxZ = vz
            }
            if (maxX > minX && maxY > minY && maxZ > minZ) {
                val dimCol = 0x55FACC15
                fun boxEdge(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float) {
                    batch.pushLine(rotX(ax, az), rotY(ax, ay, az), rotZ(ax, ay, az), dimCol, rotX(bx, bz), rotY(bx, by, bz), rotZ(bx, by, bz), dimCol)
                }
                boxEdge(minX, minY, minZ, maxX, minY, minZ); boxEdge(maxX, minY, minZ, maxX, minY, maxZ)
                boxEdge(maxX, minY, maxZ, minX, minY, maxZ); boxEdge(minX, minY, maxZ, minX, minY, minZ)
                boxEdge(minX, maxY, minZ, maxX, maxY, minZ); boxEdge(maxX, maxY, minZ, maxX, maxY, maxZ)
                boxEdge(maxX, maxY, maxZ, minX, maxY, maxZ); boxEdge(minX, maxY, maxZ, minX, maxY, minZ)
                boxEdge(minX, minY, minZ, minX, maxY, minZ); boxEdge(maxX, minY, minZ, maxX, maxY, minZ)
                boxEdge(maxX, minY, maxZ, maxX, maxY, maxZ); boxEdge(minX, minY, maxZ, minX, maxY, maxZ)
            }
        }

        batch.flushAll(vpMatrix, lineWidthPx = if (isCamMode) 2.4f else 1.6f)
    }
}
