package com.senvia.workspace.grove

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.senvia.workspace.obd.SenviaObdEngine
import com.senvia.workspace.sims.NetMatchMode
import com.senvia.workspace.sims.PredictiveCalculationScheduler
import com.senvia.workspace.sims.SenviaMultiplayerNetEngine
import com.senvia.workspace.sims.SenviaSimulatorConfig
import com.senvia.workspace.sims.SimConfigListener
import com.senvia.workspace.sims.SimLodPreset
import com.senvia.workspace.sims.SimPredictorMode
import com.senvia.workspace.ui.SenviaResponsiveMetrics
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt


// Extracted from GrovePiTessellationAndTrackCarSim.kt to stay under 100 declarations per file.

class GroveTrackLoopCarSimView(
    context: Context,
    val carSim: GroveTrackLoopCarSimulation,
    private val tf: Typeface,
) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = tf
        textSize = 10.5f * resources.displayMetrics.scaledDensity
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = tf
        textSize = 9.0f * resources.displayMetrics.scaledDensity
    }

    private val p0 = FloatArray(4)
    private val p1 = FloatArray(4)
    private val p2 = FloatArray(4)
    private val p3 = FloatArray(4)
    private val carVertsScreen = FloatArray(24 * 4)
    private val wheelRimA = FloatArray(24)
    private val wheelRimB = FloatArray(24)
    private val wheelDepthA = FloatArray(12)
    private val wheelDepthB = FloatArray(12)
    private val polyPath = Path()
    private val hudRect = RectF()
    private val steerPadRect = RectF()
    private val brakeBtnRect = RectF()
    private val throttleBtnRect = RectF()
    private val wispPath = Path()
    private val cleanBtnRect = RectF()
    private val trackSkyRenderer = com.senvia.workspace.sky.SenviaSkyCanvasRenderer()
    private val trackSkyCam = com.senvia.workspace.sky.SkyCameraBasis()
    private val trackSkyParams = com.senvia.workspace.sky.SkyDrawParams()

    var onUserChangedControls: GroveSimpleCallback? = null

    private var wheelPointerId: Int = -1
    private var gasBrakePointerId: Int = -1
    private var draggingNodePointerId: Int = -1
    private var orbitPointerId: Int = -1
    private var lastOrbitX: Float = 0f
    private var lastOrbitY: Float = 0f
    private val wheelRect = RectF()
    private val gasBrakeRect = RectF()
    private val swapHandsBtnRect = RectF()
    private val trackEditorHudBtnRect = RectF()
    private var savedCamBeforeHudEditor: TrackCameraMode = TrackCameraMode.CHASE_3D

    private val depthSlots = Array(256) { TrackDepthSlot() }
    private val segProjLx = FloatArray(GroveTrackLoopCarSimulation.NUM_SEGMENTS)
    private val segProjLy = FloatArray(GroveTrackLoopCarSimulation.NUM_SEGMENTS)
    private val segProjRx = FloatArray(GroveTrackLoopCarSimulation.NUM_SEGMENTS)
    private val segProjRy = FloatArray(GroveTrackLoopCarSimulation.NUM_SEGMENTS)
    private val segProjCx = FloatArray(GroveTrackLoopCarSimulation.NUM_SEGMENTS)
    private val segProjCy = FloatArray(GroveTrackLoopCarSimulation.NUM_SEGMENTS)
    private val segProjScale = FloatArray(GroveTrackLoopCarSimulation.NUM_SEGMENTS)
    private val segProjDepth = FloatArray(GroveTrackLoopCarSimulation.NUM_SEGMENTS)
    private val segProjValid = BooleanArray(GroveTrackLoopCarSimulation.NUM_SEGMENTS)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        SenviaSimulatorConfig.applySoftwareCanvasAa(canvas)
        val frameStartNs = System.nanoTime()
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 12f || h <= 12f) return

        val fs = com.senvia.workspace.config.SenviaPreferences.fontScale(context)
        val liveTf = com.senvia.workspace.config.SenviaPreferences.activeTypeface(context)
        hudPaint.typeface = liveTf
        smallPaint.typeface = liveTf
        hudPaint.textSize = 10.5f * resources.displayMetrics.scaledDensity * fs
        smallPaint.textSize = 9.0f * resources.displayMetrics.scaledDensity * fs
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val gSim = carSim.groveSim
        if (!openGlOverlayOnlyMode) {
            synchronized(carSim.renderSyncLock) {
                carSim.updateCameraRig(0.016f)
            }
        }

        val groveCamEquiv = if (carSim.cameraMode == TrackCameraMode.TOP_MAP) {
            GroveCameraMode.TOP_DOWN_ORTHO
        } else {
            GroveCameraMode.THIRD_PERSON
        }
        val pitchApprox = (-asinSafe(carSim.camFwdY)).coerceIn(-0.4f, 1.1f)
        val horizonY = if (carSim.cameraMode == TrackCameraMode.TOP_MAP) {
            -1.0f
        } else {
            (h * 0.50f + carSim.camFwdY * min(w, h) * 0.92f).coerceIn(h * 0.14f, h * 0.72f)
        }

        val projectorEarly: GroveProjector = { wx, wy, wz, outArr ->
            carSim.projectTrackWorld(wx, wy, wz, w, h, d, outArr)
        }
        if (openGlOverlayOnlyMode) {
            if (carSim.trackEditorActive) {
                drawInteractiveTrackEditorNodes(canvas, w, h, d, projectorEarly)
            }
            if (carSim.playerSlipstream01 > 0.08f && !carSim.cleanViewMode) {
                hudPaint.textSize = 10.2f * d
                hudPaint.color = 0xFF38F8FF.toInt()
                canvas.drawText(
                    "⚡ SLIPSTREAM DRAFT +${(carSim.playerSlipstream01 * 34f).roundToInt()}% • APEX ${carSim.recommendedApexKmh} KM/H",
                    w * 0.5f - 115f * d,
                    24f * d,
                    hudPaint,
                )
            }
            drawHudAndTouchControls(canvas, w, h, d)
            carSim.scheduler.endRenderedFrame(frameStartNs)
            return
        }

        // 1) Shared Sanctuary Grove Rayleigh/Mie Sky Dome + Meadow Ground Horizon!
        GroveBotanicalAndTopographyArtist.drawAtmosphericSkyAndGroundHorizon(
            canvas = canvas,
            w = w,
            h = h,
            cameraMode = groveCamEquiv,
            cameraPitchRad = pitchApprox,
            solar = gSim.solarTracker,
            sky = gSim.skyClouds,
            vol = gSim.volumetricCycle,
            fillPaint = fillPaint,
            linePaint = linePaint,
            d = d,
            explicitHorizonY = horizonY,
        )

        // 2) Shared Sanctuary Grove Bellingham Astronomical Sun Disk & Drifting Cloud Deck!
        val viewAz = atan2(carSim.camFwdZ, carSim.camFwdX)
        if (carSim.cameraMode != TrackCameraMode.TOP_MAP && horizonY > 0f) {
            val cat = com.senvia.workspace.sky.SenviaSkyCatalog.peek()
                ?: run { com.senvia.workspace.sky.SenviaSkyCatalog.preload(context); null }
            val snap = gSim.solarTracker.chronometer.skySnapshot
                ?: com.senvia.workspace.sky.SenviaSkyEphemeris.snapshot(System.currentTimeMillis(), 48.7519, -122.4787)
            if (cat != null) {
                val focal = min(w, h) * 0.92f * carSim.cameraZoom.coerceIn(0.6f, 2.6f)
                trackSkyCam.set(
                    carSim.camFwdX, carSim.camFwdY, carSim.camFwdZ,
                    carSim.camRightX, carSim.camRightY, carSim.camRightZ,
                    carSim.camUpX, carSim.camUpY, carSim.camUpZ,
                    focal, w * 0.5f, h * 0.5f,
                )
                trackSkyParams.fullSphereVacuum = false
                trackSkyParams.overcast01 = (carSim.trackCloudCover01 * 0.55f + carSim.trackStormGale01 * 0.35f).coerceIn(0f, 0.85f)
                trackSkyParams.clarity01 = (1f - 0.65f * carSim.trackPrecipIntensity01).coerceIn(0.15f, 1f)
                trackSkyParams.cleanView = carSim.cleanViewMode
                trackSkyParams.simTimeSec = carSim.simTimeSec
                trackSkyParams.density = d
                canvas.save()
                canvas.clipRect(0f, 0f, w, horizonY + 14f * d)
                trackSkyRenderer.draw(canvas, w, h, trackSkyCam, snap, cat, trackSkyParams)
                canvas.restore()
            }
        }
        GroveEcologyViewportRenderer.drawSkySunAndRelativeClouds(
            canvas = canvas,
            w = w,
            h = h,
            solar = gSim.solarTracker,
            sky = gSim.skyClouds,
            cameraMode = groveCamEquiv,
            stewardHeadingRad = viewAz,
            d = d,
            fillPaint = fillPaint,
            linePaint = linePaint,
            orbitViewAzRad = viewAz,
            simTimeSec = carSim.simTimeSec,
            horizonScreenY = horizonY,
            cleanViewMode = carSim.cleanViewMode,
        )

        val projector: GroveProjector = { wx, wy, wz, outArr ->
            carSim.projectTrackWorld(wx, wy, wz, w, h, d, outArr)
        }

        // 2B) Fast 60-FPS 3D Track-Matched Topography Mesh (world-snapped single-batch 3D hills & banked track shoulders!)
        if (carSim.fastTerrainMode && carSim.cameraMode != TrackCameraMode.TOP_MAP && horizonY > 0f) {
            drawFastDefinedMeadowBands(canvas, w, h, horizonY)
            drawTrackMatchedTopographyMesh3D(canvas, w, h, d, gSim.solarTracker, gSim.fogEngine, projector)
        } else {
            GroveCornerLockedGroundAndParticulates.drawDrivingWorldTexturedTerrain(
                canvas = canvas,
                camX = carSim.camEyeX,
                camZ = carSim.camEyeZ,
                sunDirX = gSim.solarTracker.sunDirX,
                sunDirY = gSim.solarTracker.sunDirY,
                sunDirZ = gSim.solarTracker.sunDirZ,
                lakeCx = carSim.lakeCenterX,
                lakeCz = carSim.lakeCenterZ,
                lakeRx = carSim.lakeRadiusX,
                lakeRz = carSim.lakeRadiusZ,
                d = d,
                projector = projector,
                fillPaint = fillPaint,
                linePaint = linePaint,
            )
        }

        // 3) Infield Reflecting Lake
        drawInfieldReflectingLakeWithWaveforms(canvas, d, projector)
        if (!carSim.fastTerrainMode) {
            GroveCornerLockedGroundAndParticulates.drawDrivingLakeParticulateWater(
                canvas = canvas,
                lakeCx = carSim.lakeCenterX,
                lakeSurfaceY = carSim.lakeSurfaceY,
                lakeCz = carSim.lakeCenterZ,
                lakeRx = carSim.lakeRadiusX,
                lakeRz = carSim.lakeRadiusZ,
                fountainEnabled = carSim.fountainEnabled,
                simTimeSec = carSim.simTimeSec,
                d = d,
                projector = projector,
                fillPaint = fillPaint,
            )
            drawTracksideCloverPatches(canvas, d, projector)
        }

        // 5 & 6) UNIFIED BACK-TO-FRONT Z-SORTED TRACK SLICES + ROADSIDE TREES, BUSHES, BOULDERS, RIVAL & GANTRY!
        //        Because closer road segments draw AFTER distant off-track trees, zero trees or bushes EVER show through the track!
        projectTrackStationsForFrame(projector)
        drawUnifiedDepthSortedTrackSceneryAndCars(canvas, w, h, d, projector)

        // 6B) Crisp High-Definition Layered Vector Driver's Vehicle Overlay (only for GT Sports Car when no CAD hot-swap asset overrides!)
        val shouldUse2dGtOverlay = carSim.useDriverVehicleOverlay &&
            carSim.playerCar.vehicleArchetype == DrivingVehicleArchetype.GT_SPORTS_CAR &&
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                com.senvia.workspace.cad.CadSimHotSwapTarget.DRIVING_SIM,
            ) == null
        if (shouldUse2dGtOverlay && carSim.cameraMode == TrackCameraMode.CHASE_3D && !carSim.trackEditorActive) {
            drawHighDefDriverVehicleOverlay(canvas, w, h, d)
        }

        // 7) Tire-Smoke Particles & Cinematic Headlight/Brake-Light/Lake-Glint/Speed-Line FX + Spatial 3D Raindrops + Psychrometric Fog Veil!
        drawSmokeParticles(canvas, d, projector)
        drawCinematicDrivingLightingAndSpeedFx(canvas, w, h, d, horizonY, projector)
        GroveEcologyViewportRenderer.drawSpatialRaindrops3D(
            canvas = canvas,
            sky = gSim.skyClouds,
            projectFn = projector,
            projA = p0,
            projB = p1,
            d = d,
            fillPaint = fillPaint,
            linePaint = linePaint,
        )
        drawDrivingWeatherPrecipAndLightningOverlay(canvas, w, h, d, projector)
        if (carSim.cameraMode != TrackCameraMode.TOP_MAP && horizonY > 0f) {
            gSim.fogEngine.renderAtmosphericFogVeilAndValleyMist(
                canvas = canvas,
                w = w,
                h = h,
                reg = gSim.fieldRegistry,
                cameraMode = GroveCameraMode.THIRD_PERSON,
                horizonY = horizonY,
                d = d,
                projectFn = projector,
                fillPaint = fillPaint,
            )
        }

        // 7B) Interactive 16-Node C^2 B-Spline Track Editor Blueprint Handles (when Track Editor is active!)
        if (carSim.trackEditorActive) {
            drawInteractiveTrackEditorNodes(canvas, w, h, d, projector)
        }

        // 8) Interactive Rotary Steering Wheel + Vertical Up/Down Gas-Brake + Telemetry HUD
        drawHudAndTouchControls(canvas, w, h, d)
        carSim.scheduler.endRenderedFrame(frameStartNs)
    }

    var openGlOverlayOnlyMode: Boolean = false

    private fun asinSafe(v: Float): Float {
        val c = v.coerceIn(-0.999f, 0.999f)
        return atan2(c, sqrt(1.0f - c * c))
    }

    private fun drawInfieldReflectingLakeWithWaveforms(canvas: Canvas, d: Float, projector: GroveProjector) {
        val gSim = carSim.groveSim
        val nRim = 24
        projector(carSim.lakeCenterX, carSim.lakeSurfaceY, carSim.lakeCenterZ, p0)
        if (p0[3] <= 0f) return
        val cx = p0[0]; val cy = p0[1]

        GrovePiTessellationMath.beginTriangleBatch()
        val colDeep = Color.argb(176, 18, 96, 144)
        val colRim = Color.argb(138, 48, 162, 204)
        var prevX = 0f; var prevY = 0f; var hasPrev = false
        var firstX = 0f; var firstY = 0f
        for (i in 0..nRim) {
            val th = (i % nRim) * (GrovePiTessellationMath.TWO_PI_F / nRim.toFloat())
            val waveR = 1.0f + 0.03f * sin(3.0f * th + carSim.simTimeSec * 2.2f)
            val wx = carSim.lakeCenterX + cos(th) * carSim.lakeRadiusX * waveR
            val wz = carSim.lakeCenterZ + sin(th) * carSim.lakeRadiusZ * waveR
            projector(wx, carSim.lakeSurfaceY, wz, p1)
            if (p1[3] <= 0f) {
                hasPrev = false
                continue
            }
            if (i == 0) {
                firstX = p1[0]; firstY = p1[1]
            }
            if (hasPrev) {
                GrovePiTessellationMath.pushTriangle(cx, cy, colDeep, prevX, prevY, colRim, p1[0], p1[1], colRim)
            }
            prevX = p1[0]; prevY = p1[1]
            hasPrev = true
        }
        if (hasPrev && firstX != 0f) {
            GrovePiTessellationMath.pushTriangle(cx, cy, colDeep, prevX, prevY, colRim, firstX, firstY, colRim)
        }
        GrovePiTessellationMath.flushTriangleBatch(
            canvas, fillPaint, carSim.showPiTessellationWire, 0x337DD3FC, 0.7f * d, linePaint
        )

        // Semi-transparent travelling pi-wave crests across the lake surface (mirrors GrovePondWaveformEngine!)
        linePaint.style = Paint.Style.STROKE
        for (ring in 0..2) {
            val phase = ((carSim.simTimeSec * 0.36f + ring * 0.33f) % 1.0f)
            val rFrac = 0.22f + phase * 0.72f
            val alpha = ((1.0f - phase) * 115f).toInt().coerceIn(16, 115)
            linePaint.color = Color.argb(alpha, 186, 240, 255)
            linePaint.strokeWidth = (1.3f - 0.3f * ring) * d
            polyPath.reset()
            var started = false
            for (i in 0..nRim) {
                val th = (i % nRim) * (GrovePiTessellationMath.TWO_PI_F / nRim.toFloat())
                val wx = carSim.lakeCenterX + cos(th) * carSim.lakeRadiusX * rFrac
                val wz = carSim.lakeCenterZ + sin(th) * carSim.lakeRadiusZ * rFrac
                val wy = carSim.lakeSurfaceY + 0.02f * sin(4.0f * th - carSim.simTimeSec * 3.4f)
                projector(wx, wy, wz, p1)
                if (p1[3] > 0f) {
                    if (!started) {
                        polyPath.moveTo(p1[0], p1[1]); started = true
                    } else {
                        polyPath.lineTo(p1[0], p1[1])
                    }
                }
            }
            if (started) canvas.drawPath(polyPath, linePaint)
        }
        // Concentric Fountain Splash Wave Rings + 3D Architectural Multi-Tier Lake Fountain (`⛲`)!
        if (carSim.fountainEnabled) {
            drawInfieldLakeFountain3D(canvas, d, projector)
        }
        @Suppress("UNUSED_VARIABLE")
        val keepSolarRef = gSim.solarTracker.sunAboveHorizon
    }

    /**
     * Renders the 3D Multi-Tier Architectural Stone & Bronze Lake Fountain (`⛲`) inside the Reflecting Lake:
     *   - Triangulated octagonal basal granite pedestal + upper chalice bowl (`Canvas.VertexMode.TRIANGLES`)
     *   - Radiating concentric fountain wave ripples on the water surface
     *   - Central 6.4 m vertical geyser plume + 8 Newtonian parabolic arching crown water jets (`pi/4` symmetry)
     *   - 36 animated wind-advected ballistic fountain spray droplets & glistening whitewater foam collar!
     */
    private fun drawInfieldLakeFountain3D(canvas: Canvas, d: Float, projector: GroveProjector) {
        val fx = carSim.lakeCenterX
        val fz = carSim.lakeCenterZ
        val fy = carSim.lakeSurfaceY

        projector(fx, fy, fz, p0)
        if (p0[3] <= 0f) return
        val baseSc = p0[2].coerceIn(0.05f, 4.0f)

        // 1) Concentric fountain impact rings around the 8 parabolic jet landing circle (`r ~ 5.8 m`)
        linePaint.style = Paint.Style.STROKE
        for (rIdx in 0..2) {
            val ph = ((carSim.simTimeSec * 0.72f + rIdx * 0.33f) % 1.0f)
            val radM = 1.4f + ph * 6.8f
            val alpha = ((1.0f - ph) * 142f).toInt().coerceIn(14, 145)
            linePaint.color = Color.argb(alpha, 210, 248, 255)
            linePaint.strokeWidth = max(0.8f, (1.6f - 0.35f * rIdx) * d)
            polyPath.reset()
            var started = false
            for (k in 0..16) {
                val th = (k % 16) * (GrovePiTessellationMath.TWO_PI_F / 16.0f)
                projector(fx + cos(th) * radM, fy + 0.03f, fz + sin(th) * radM, p1)
                if (p1[3] > 0f) {
                    if (!started) {
                        polyPath.moveTo(p1[0], p1[1]); started = true
                    } else {
                        polyPath.lineTo(p1[0], p1[1])
                    }
                }
            }
            if (started) canvas.drawPath(polyPath, linePaint)
        }

        // 2) Triangulated Octagonal Stone Basin Pedestal & Upper Bronze Chalice (`VertexMode.TRIANGLES`)
        GrovePiTessellationMath.beginTriangleBatch()
        val nOct = 8
        for (i in 0 until nOct) {
            val th0 = i * (GrovePiTessellationMath.TWO_PI_F / nOct.toFloat())
            val th1 = ((i + 1) % nOct) * (GrovePiTessellationMath.TWO_PI_F / nOct.toFloat())
            val shade = 0.72f + 0.28f * cos(th0 - 0.7f)
            val stoneCol = GrovePiTessellationMath.scaleColorRgb(0xFF7A8B98.toInt(), shade, 245)
            val bronzeCol = GrovePiTessellationMath.scaleColorRgb(0xFFC8A46B.toInt(), shade, 250)

            // Lower pedestal tier (radius 1.45 m -> 1.15 m, height 0 -> 0.78 m)
            projector(fx + cos(th0) * 1.45f, fy, fz + sin(th0) * 1.45f, p0)
            projector(fx + cos(th1) * 1.45f, fy, fz + sin(th1) * 1.45f, p1)
            projector(fx + cos(th1) * 1.15f, fy + 0.78f, fz + sin(th1) * 1.15f, p2)
            projector(fx + cos(th0) * 1.15f, fy + 0.78f, fz + sin(th0) * 1.15f, p3)
            if (p0[3] > 0f && p1[3] > 0f && p2[3] > 0f && p3[3] > 0f) {
                GrovePiTessellationMath.pushTriangulatedQuad(
                    p0[0], p0[1], stoneCol, p1[0], p1[1], stoneCol,
                    p2[0], p2[1], stoneCol, p3[0], p3[1], stoneCol,
                )
            }
            // Upper chalice tier (radius 0.55 m -> 0.96 m, height 0.78 -> 1.38 m)
            projector(fx + cos(th0) * 0.55f, fy + 0.78f, fz + sin(th0) * 0.55f, p0)
            projector(fx + cos(th1) * 0.55f, fy + 0.78f, fz + sin(th1) * 0.55f, p1)
            projector(fx + cos(th1) * 0.96f, fy + 1.38f, fz + sin(th1) * 0.96f, p2)
            projector(fx + cos(th0) * 0.96f, fy + 1.38f, fz + sin(th0) * 0.96f, p3)
            if (p0[3] > 0f && p1[3] > 0f && p2[3] > 0f && p3[3] > 0f) {
                GrovePiTessellationMath.pushTriangulatedQuad(
                    p0[0], p0[1], bronzeCol, p1[0], p1[1], bronzeCol,
                    p2[0], p2[1], bronzeCol, p3[0], p3[1], bronzeCol,
                )
            }
        }
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, carSim.showPiTessellationWire, 0x4438F8FF, 0.7f * d, linePaint)

        // 3) 8 Parabolic Arching Crown Water Jets (`y(t) = y0 + vy0*t - 0.5*g*t^2`) + Central Geyser Column!
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        for (j in 0 until 8) {
            val az = j * (GrovePiTessellationMath.TWO_PI_F / 8.0f) + sin(carSim.simTimeSec * 0.6f) * 0.04f
            val cAz = cos(az); val sAz = sin(az)
            val vr = 3.55f
            val vy0 = 6.95f
            val tFlight = 1.54f
            polyPath.reset()
            var started = false
            for (st in 0..8) {
                val t = (st / 8.0f) * tFlight
                val rNow = 0.85f + vr * t
                val yNow = (fy + 1.25f + vy0 * t - 0.5f * GroveTrackLoopCarSimulation.GRAVITY_SI * t * t).coerceAtLeast(fy)
                projector(fx + cAz * rNow, yNow, fz + sAz * rNow, p1)
                if (p1[3] > 0f) {
                    if (!started) {
                        polyPath.moveTo(p1[0], p1[1]); started = true
                    } else {
                        polyPath.lineTo(p1[0], p1[1])
                    }
                }
            }
            if (started) {
                linePaint.color = 0xAABAE6FD.toInt()
                linePaint.strokeWidth = max(1.0f, 2.2f * d * baseSc.coerceAtMost(1.8f))
                canvas.drawPath(polyPath, linePaint)
            }
        }

        // Tall central vertical geyser plume (`6.4 m` crest pulsing organically with pi harmonics)
        val geyserTopY = fy + 5.8f + 0.65f * sin(carSim.simTimeSec * 4.2f)
        projector(fx, fy + 1.35f, fz, p0)
        projector(fx, geyserTopY, fz, p1)
        if (p0[3] > 0f && p1[3] > 0f) {
            linePaint.color = 0x997DD3FC.toInt()
            linePaint.strokeWidth = max(2.2f, 5.4f * d * baseSc.coerceAtMost(1.9f))
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            linePaint.color = 0xEEFFFFFF.toInt()
            linePaint.strokeWidth = max(1.2f, 2.6f * d * baseSc.coerceAtMost(1.9f))
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        }
        linePaint.strokeCap = Paint.Cap.BUTT

        // 4) 36 Live Ballistic Fountain Spray Droplets glistening in the sunlight!
        fillPaint.shader = null
        for (drop in carSim.fountainDroplets) {
            projector(drop.x, drop.y, drop.z, p2)
            if (p2[3] > 0f) {
                val rDrop = max(1.1f, 2.1f * d * p2[2].coerceIn(0.25f, 1.8f))
                fillPaint.color = 0xDDF0F9FF.toInt()
                canvas.drawCircle(p2[0], p2[1], rDrop, fillPaint)
            }
        }
    }

    private fun drawTracksideCloverPatches(canvas: Canvas, d: Float, projector: GroveProjector) {
        fillPaint.shader = null
        val maxClover = (carSim.trackClover.size * carSim.activeLodCached.sceneryDensityScale).roundToInt().coerceIn(4, carSim.trackClover.size)
        for (cIdx in 0 until maxClover) {
            val cp = carSim.trackClover[cIdx]
            val gy = carSim.sampleLandscapeGroundY(cp.x, cp.z) + 0.03f
            projector(cp.x, gy, cp.z, p0)
            if (p0[3] <= 0f || p0[3] > 65f) continue
            val sc = p0[2].coerceIn(0.05f, 3.0f)
            val rPx = (cp.radiusM * 32f * d * sc).coerceIn(1.5f * d, 26f * d)
            if (rPx < 2.0f * d) continue
            fillPaint.color = 0xAA3A8E42.toInt()
            canvas.drawOval(p0[0] - rPx, p0[1] - rPx * 0.45f, p0[0] + rPx, p0[1] + rPx * 0.45f, fillPaint)
            fillPaint.color = if (cp.pinkBlossomVariety) 0xEEF4A6C8.toInt() else 0xEEFAF6E8.toInt()
            for (f in 0 until min(5, cp.flowerCount)) {
                val ang = cp.seedAngleRad + f * GrovePiTessellationMath.GOLDEN_ANGLE_PI_F
                val fx = p0[0] + cos(ang) * rPx * 0.58f
                val fy = p0[1] + sin(ang) * rPx * 0.25f
                canvas.drawCircle(fx, fy, max(1.0f, 1.8f * d * sc), fillPaint)
            }
        }
    }

    private fun drawTriangulatedCircuitLoop(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        projector: GroveProjector,
    ) {
        val gSim = carSim.groveSim
        val sunY = gSim.solarTracker.sunDirY.coerceIn(0.05f, 1.0f)
        val n = GroveTrackLoopCarSimulation.NUM_SEGMENTS
        val hw = GroveTrackLoopCarSimulation.TRACK_HALF_WIDTH_M
        val cw = GroveTrackLoopCarSimulation.CURB_WIDTH_M

        GrovePiTessellationMath.beginTriangleBatch()
        for (i in 0 until n) {
            val next = (i + 1) % n
            val b0 = carSim.bankAngleRad[i]
            val b1 = carSim.bankAngleRad[next]

            val lx0 = carSim.trackX[i] - carSim.normX[i] * hw
            val lz0 = carSim.trackZ[i] - carSim.normZ[i] * hw
            val ly0 = carSim.trackY[i] + sin(b0) * hw

            val rx0 = carSim.trackX[i] + carSim.normX[i] * hw
            val rz0 = carSim.trackZ[i] + carSim.normZ[i] * hw
            val ry0 = carSim.trackY[i] - sin(b0) * hw

            val lx1 = carSim.trackX[next] - carSim.normX[next] * hw
            val lz1 = carSim.trackZ[next] - carSim.normZ[next] * hw
            val ly1 = carSim.trackY[next] + sin(b1) * hw

            val rx1 = carSim.trackX[next] + carSim.normX[next] * hw
            val rz1 = carSim.trackZ[next] + carSim.normZ[next] * hw
            val ry1 = carSim.trackY[next] - sin(b1) * hw

            projector(lx0, ly0, lz0, p0)
            projector(rx0, ry0, rz0, p1)
            projector(rx1, ry1, rz1, p2)
            projector(lx1, ly1, lz1, p3)
            if (p0[3] <= 0f || p1[3] <= 0f || p2[3] <= 0f || p3[3] <= 0f) continue
            if (max(max(p0[0], p1[0]), max(p2[0], p3[0])) < -120f ||
                min(min(p0[0], p1[0]), min(p2[0], p3[0])) > w + 120f ||
                max(max(p0[1], p1[1]), max(p2[1], p3[1])) < -120f ||
                min(min(p0[1], p1[1]), min(p2[1], p3[1])) > h + 120f
            ) continue

            val avgDepth = 0.25f * (p0[3] + p1[3] + p2[3] + p3[3])
            val cloudSunTrans = gSim.skyClouds.sampleCloudShadowTransmittanceAtWorld(
                carSim.trackX[i],
                carSim.trackY[i],
                carSim.trackZ[i],
                gSim.solarTracker.sunDirX,
                gSim.solarTracker.sunDirY,
                gSim.solarTracker.sunDirZ,
            )
            val slopeShade = ((0.72f + 0.28f * sunY + (carSim.trackY[next] - carSim.trackY[i]) * 0.16f) * (0.45f + 0.55f * cloudSunTrans)).coerceIn(0.38f, 1.12f)
            val baseAsphalt = if ((i and 1) == 0) 0xFF232C33.toInt() else 0xFF273138.toInt()
            val litAsphalt = GrovePiTessellationMath.scaleColorRgb(baseAsphalt, slopeShade, 255)
            val foggedAsphalt = if (carSim.cameraMode == TrackCameraMode.TOP_MAP) litAsphalt else gSim.fogEngine.blendColorWithAerialFog(litAsphalt, avgDepth * 0.35f)

            GrovePiTessellationMath.pushTriangulatedQuad(
                p0[0], p0[1], foggedAsphalt,
                p1[0], p1[1], foggedAsphalt,
                p2[0], p2[1], foggedAsphalt,
                p3[0], p3[1], foggedAsphalt,
            )

            // FIA Alternating Crimson & Pearl-White Triangulated Apex Curbs on high-curvature corners!
            if (carSim.hasApexCurb[i]) {
                val curbCol = if ((i and 1) == 0) 0xFFDC2626.toInt() else 0xFFF1F5F9.toInt()
                val curbSide = if (carSim.curvatureInvM[i] >= 0f) -1.0f else 1.0f
                val inOff = hw * curbSide
                val outOff = (hw + cw) * curbSide
                projector(carSim.trackX[i] + carSim.normX[i] * inOff, carSim.trackY[i] - sin(b0) * inOff + 0.02f, carSim.trackZ[i] + carSim.normZ[i] * inOff, p0)
                projector(carSim.trackX[i] + carSim.normX[i] * outOff, carSim.trackY[i] - sin(b0) * outOff + 0.03f, carSim.trackZ[i] + carSim.normZ[i] * outOff, p1)
                projector(carSim.trackX[next] + carSim.normX[next] * outOff, carSim.trackY[next] - sin(b1) * outOff + 0.03f, carSim.trackZ[next] + carSim.normZ[next] * outOff, p2)
                projector(carSim.trackX[next] + carSim.normX[next] * inOff, carSim.trackY[next] - sin(b1) * inOff + 0.02f, carSim.trackZ[next] + carSim.normZ[next] * inOff, p3)
                if (p0[3] > 0f && p1[3] > 0f && p2[3] > 0f && p3[3] > 0f) {
                    GrovePiTessellationMath.pushTriangulatedQuad(
                        p0[0], p0[1], curbCol,
                        p1[0], p1[1], curbCol,
                        p2[0], p2[1], curbCol,
                        p3[0], p3[1], curbCol,
                    )
                }
            }
        }
        GrovePiTessellationMath.flushTriangleBatch(
            canvas,
            fillPaint,
            carSim.showPiTessellationWire,
            0x4438F8FF,
            0.75f * d,
            linePaint,
        )

        // Crisp white edge lines, dashed golden-cyan apex centerline, checkered Start/Finish stripe & rubber skidmarks
        linePaint.style = Paint.Style.STROKE
        for (i in 0 until n) {
            val next = (i + 1) % n
            if ((i and 1) == 0) {
                projector(carSim.trackX[i], carSim.trackY[i] + 0.02f, carSim.trackZ[i], p0)
                projector(carSim.trackX[next], carSim.trackY[next] + 0.02f, carSim.trackZ[next], p1)
                if (p0[3] > 0f && p1[3] > 0f) {
                    linePaint.color = 0x9938BDF8.toInt()
                    linePaint.strokeWidth = max(0.8f, 1.6f * d * min(1.5f, p0[2]))
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                }
            }
        }

        // Start/Finish checkered line at segment 0
        val sfLx = carSim.trackX[0] - carSim.normX[0] * hw
        val sfLz = carSim.trackZ[0] - carSim.normZ[0] * hw
        val sfRx = carSim.trackX[0] + carSim.normX[0] * hw
        val sfRz = carSim.trackZ[0] + carSim.normZ[0] * hw
        projector(sfLx, carSim.trackY[0] + 0.03f, sfLz, p0)
        projector(sfRx, carSim.trackY[0] + 0.03f, sfRz, p1)
        if (p0[3] > 0f && p1[3] > 0f) {
            linePaint.color = 0xFFF8FAFC.toInt()
            linePaint.strokeWidth = max(1.8f, 3.6f * d * min(1.8f, p0[2]))
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        }

        // Rubber tire skidmarks on asphalt
        for (k in carSim.skidRing.indices) {
            val sk = carSim.skidRing[k]
            if (!sk.active) continue
            val prev = carSim.skidRing[(k - 1 + carSim.skidRing.size) % carSim.skidRing.size]
            if (!prev.active || abs(sk.ageSec - prev.ageSec) > 0.25f) continue
            val alpha = ((1.0f - sk.ageSec / 9.0f) * 140f).toInt().coerceIn(12, 140)
            linePaint.color = Color.argb(alpha, 12, 15, 18)
            linePaint.strokeWidth = 1.6f * d
            projector(prev.lx, prev.ly, prev.lz, p0)
            projector(sk.lx, sk.ly, sk.lz, p1)
            if (p0[3] > 0f && p1[3] > 0f && abs(p0[0] - p1[0]) < 120f * d) {
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            }
            projector(prev.rx, prev.ry, prev.rz, p0)
            projector(sk.rx, sk.ry, sk.rz, p1)
            if (p0[3] > 0f && p1[3] > 0f && abs(p0[0] - p1[0]) < 120f * d) {
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            }
        }
    }

    private fun depthOfWorld(wx: Float, wy: Float, wz: Float): Float {
        if (carSim.cameraMode == TrackCameraMode.TOP_MAP) return 40.0f - wy
        return (wx - carSim.camEyeX) * carSim.camFwdX +
            (wy - carSim.camEyeY) * carSim.camFwdY +
            (wz - carSim.camEyeZ) * carSim.camFwdZ
    }

    private fun pushSlot(count: Int, kind: Int, idx: Int, depthM: Float): Int {
        if (depthM <= 0.5f || count >= depthSlots.size) return count
        val s = depthSlots[count]
        s.kind = kind
        s.index = idx
        s.depthM = depthM
        return count + 1
    }

    private val topoGridCols = 15
    private val topoGridRows = 13
    private val topoVertX = FloatArray(15 * 13)
    private val topoVertY = FloatArray(15 * 13)
    private val topoVertD = FloatArray(15 * 13)
    private val topoVertCol = IntArray(15 * 13)
    private val topoVertOk = BooleanArray(15 * 13)

    /**
     * World-snapped, zero-GC 3D Track-Matched Ground Topography Mesh (`Canvas.VertexMode.TRIANGLES`):
     * Evaluates `carSim.sampleLandscapeGroundY(wx, wz)` on a world-locked 11 m grid centered ahead of the camera
     * so hillsides, crests, valleys, and banked road embankments rise and dip seamlessly with the circuit at 60 FPS!
     */
    private fun drawTrackMatchedTopographyMesh3D(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        solar: SolarTraversalTracker,
        fog: GrovePsychrometricFogEngine,
        projector: GroveProjector,
    ) {
        val cellM = 11.0f
        val centerWx = carSim.camEyeX + carSim.camFwdX * 52.0f
        val centerWz = carSim.camEyeZ + carSim.camFwdZ * 52.0f
        val snapX = kotlin.math.floor(centerWx / cellM) * cellM
        val snapZ = kotlin.math.floor(centerWz / cellM) * cellM
        val halfCols = topoGridCols / 2
        val halfRows = topoGridRows / 2
        val sunX = solar.sunDirX
        val sunY = solar.sunDirY.coerceAtLeast(0.18f)
        val sunZ = solar.sunDirZ

        for (rz in 0 until topoGridRows) {
            val wz = snapZ + (rz - halfRows) * cellM
            for (cx in 0 until topoGridCols) {
                val idx = rz * topoGridCols + cx
                val wx = snapX + (cx - halfCols) * cellM
                val wy = carSim.sampleLandscapeGroundY(wx, wz)
                projector(wx, wy, wz, p0)
                if (p0[3] <= 0.6f || p0[3] > 175f) {
                    topoVertOk[idx] = false
                    continue
                }
                topoVertOk[idx] = true
                topoVertX[idx] = p0[0]
                topoVertY[idx] = p0[1]
                topoVertD[idx] = p0[3]

                // Finite-difference 3D surface normal for crisp sun-lit hillsides & shaded valley hollows
                val wyR = carSim.sampleLandscapeGroundY(wx + 2.8f, wz)
                val wyF = carSim.sampleLandscapeGroundY(wx, wz + 2.8f)
                val dhx = (wyR - wy) / 2.8f
                val dhz = (wyF - wy) / 2.8f
                val invN = 1.0f / sqrt(dhx * dhx + 1.0f + dhz * dhz)
                val nx = -dhx * invN
                val ny = invN
                val nz = -dhz * invN
                val ndotl = (nx * sunX + ny * sunY + nz * sunZ).coerceIn(0.16f, 1.0f)
                val elevNorm = ((wy - 0.15f) / 2.6f).coerceIn(0f, 1f)
                // Lush emerald valley turf -> warm olive-moss mid-slope -> slate-heather highland crest
                val baseR = (28f + 34f * elevNorm).roundToInt()
                val baseG = (66f + 26f * (1f - abs(elevNorm - 0.45f))).roundToInt()
                val baseB = (38f + 24f * elevNorm).roundToInt()
                val snowBlend = carSim.trackSnowAccum01.coerceIn(0f, 0.94f)
                val litScale = (0.52f + 0.64f * ndotl).coerceIn(0.38f, 1.22f)
                val rGrass = (baseR * litScale).roundToInt().coerceIn(12, 165)
                val gGrass = (baseG * litScale).roundToInt().coerceIn(28, 195)
                val bGrass = (baseB * litScale).roundToInt().coerceIn(18, 160)
                val rSnow = (224f * (0.68f + 0.32f * ndotl)).roundToInt().coerceIn(130, 246)
                val gSnow = (234f * (0.68f + 0.32f * ndotl)).roundToInt().coerceIn(142, 250)
                val bSnow = (246f * (0.68f + 0.32f * ndotl)).roundToInt().coerceIn(155, 255)
                val rawCol = Color.rgb(
                    (rGrass + (rSnow - rGrass) * snowBlend).roundToInt().coerceIn(12, 250),
                    (gGrass + (gSnow - gGrass) * snowBlend).roundToInt().coerceIn(28, 252),
                    (bGrass + (bSnow - bGrass) * snowBlend).roundToInt().coerceIn(18, 255),
                )
                topoVertCol[idx] = fog.blendColorWithAerialFog(rawCol, p0[3] * 0.42f)
            }
        }

        GrovePiTessellationMath.beginTriangleBatch()
        for (rz in 0 until topoGridRows - 1) {
            for (cx in 0 until topoGridCols - 1) {
                val i00 = rz * topoGridCols + cx
                val i10 = i00 + 1
                val i01 = i00 + topoGridCols
                val i11 = i01 + 1
                if (!topoVertOk[i00] || !topoVertOk[i10] || !topoVertOk[i11] || !topoVertOk[i01]) continue
                val x0 = topoVertX[i00]; val x1 = topoVertX[i10]; val x2 = topoVertX[i11]; val x3 = topoVertX[i01]
                if (max(max(x0, x1), max(x2, x3)) < -120f || min(min(x0, x1), min(x2, x3)) > w + 120f) continue
                val y0 = topoVertY[i00]; val y1 = topoVertY[i10]; val y2 = topoVertY[i11]; val y3 = topoVertY[i01]
                if (max(max(y0, y1), max(y2, y3)) < -120f || min(min(y0, y1), min(y2, y3)) > h + 120f) continue
                val avgD = 0.25f * (topoVertD[i00] + topoVertD[i10] + topoVertD[i11] + topoVertD[i01])
                if (avgD < 62f) {
                    GrovePiTessellationMath.pushCentroidTessellatedQuad(
                        x0, y0, topoVertCol[i00],
                        x1, y1, topoVertCol[i10],
                        x2, y2, topoVertCol[i11],
                        x3, y3, topoVertCol[i01],
                    )
                } else {
                    GrovePiTessellationMath.pushAlternatingTriQuad(
                        x0, y0, topoVertCol[i00],
                        x1, y1, topoVertCol[i10],
                        x2, y2, topoVertCol[i11],
                        x3, y3, topoVertCol[i01],
                        rz + cx,
                    )
                }
            }
        }
        GrovePiTessellationMath.flushTriangleBatch(
            canvas = canvas,
            fillPaint = fillPaint,
            drawWireEdges = carSim.showPiTessellationWire,
            wireColor = 0x2E38F8FF,
            wireWidthPx = 0.65f * d,
            linePaint = linePaint,
        )
    }

    private fun drawFastDefinedMeadowBands(canvas: Canvas, w: Float, h: Float, horizonY: Float) {
        fillPaint.shader = null
        val span = (h - horizonY).coerceAtLeast(1f)
        val snowB = carSim.trackSnowAccum01.coerceIn(0f, 0.92f)
        val bands = 7
        for (b in 0 until bands) {
            val y0 = horizonY + span * (b.toFloat() / bands)
            val y1 = horizonY + span * ((b + 1).toFloat() / bands) + 1f
            val t = b.toFloat() / (bands - 1).coerceAtLeast(1)
            val rG = (34 - (t * 14f).roundToInt()).coerceIn(14, 52)
            val gG = (66 - (t * 18f).roundToInt()).coerceIn(36, 86)
            val bG = (46 - (t * 16f).roundToInt()).coerceIn(22, 62)
            val r = (rG + (214 - rG) * snowB).roundToInt().coerceIn(14, 240)
            val g = (gG + (226 - gG) * snowB).roundToInt().coerceIn(36, 246)
            val bl = (bG + (240 - bG) * snowB).roundToInt().coerceIn(22, 252)
            fillPaint.color = Color.rgb(r, g, bl)
            canvas.drawRect(0f, y0, w, y1, fillPaint)
        }
    }

    private val camTmpA = FloatArray(3)
    private val camTmpB = FloatArray(3)
    private val roadClipInX = FloatArray(8)
    private val roadClipInY = FloatArray(8)
    private val roadClipInZ = FloatArray(8)
    private val roadClipOutX = FloatArray(8)
    private val roadClipOutY = FloatArray(8)
    private val roadClipOutZ = FloatArray(8)
    private val segMaxDepth = FloatArray(GroveTrackLoopCarSimulation.NUM_SEGMENTS)

    /**
     * Clips a 3D world-space quad against the camera near plane (`z_near = 0.30m`) into `polyPath`
     * so track segments right beneath the car—or beside the car when driving off-track—never vanish!
     */
    private fun buildClippedWorldQuadPath(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        w: Float, h: Float, d: Float,
        projector: GroveProjector,
    ): Boolean {
        if (carSim.cameraMode == TrackCameraMode.TOP_MAP) {
            projector(x0, y0, z0, p0)
            projector(x1, y1, z1, p1)
            projector(x2, y2, z2, p2)
            projector(x3, y3, z3, p3)
            polyPath.reset()
            polyPath.moveTo(p0[0], p0[1])
            polyPath.lineTo(p1[0], p1[1])
            polyPath.lineTo(p2[0], p2[1])
            polyPath.lineTo(p3[0], p3[1])
            polyPath.close()
            return true
        }
        carSim.worldToCameraSpace(x0, y0, z0, camTmpA)
        roadClipInX[0] = camTmpA[0]; roadClipInY[0] = camTmpA[1]; roadClipInZ[0] = camTmpA[2]
        carSim.worldToCameraSpace(x1, y1, z1, camTmpA)
        roadClipInX[1] = camTmpA[0]; roadClipInY[1] = camTmpA[1]; roadClipInZ[1] = camTmpA[2]
        carSim.worldToCameraSpace(x2, y2, z2, camTmpA)
        roadClipInX[2] = camTmpA[0]; roadClipInY[2] = camTmpA[1]; roadClipInZ[2] = camTmpA[2]
        carSim.worldToCameraSpace(x3, y3, z3, camTmpA)
        roadClipInX[3] = camTmpA[0]; roadClipInY[3] = camTmpA[1]; roadClipInZ[3] = camTmpA[2]

        val zNear = 0.30f
        if (roadClipInZ[0] < zNear && roadClipInZ[1] < zNear && roadClipInZ[2] < zNear && roadClipInZ[3] < zNear) {
            return false
        }
        var outCount = 0
        for (idx in 0 until 4) {
            val nxt = (idx + 1) and 3
            val ax = roadClipInX[idx]; val ay = roadClipInY[idx]; val az = roadClipInZ[idx]
            val bx = roadClipInX[nxt]; val by = roadClipInY[nxt]; val bz = roadClipInZ[nxt]
            val aIn = az >= zNear
            val bIn = bz >= zNear
            if (aIn && bIn) {
                roadClipOutX[outCount] = bx; roadClipOutY[outCount] = by; roadClipOutZ[outCount] = bz
                outCount++
            } else if (aIn && !bIn) {
                val t = ((az - zNear) / (az - bz).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
                roadClipOutX[outCount] = ax + (bx - ax) * t
                roadClipOutY[outCount] = ay + (by - ay) * t
                roadClipOutZ[outCount] = zNear
                outCount++
            } else if (!aIn && bIn) {
                val t = ((zNear - az) / (bz - az).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
                roadClipOutX[outCount] = ax + (bx - ax) * t
                roadClipOutY[outCount] = ay + (by - ay) * t
                roadClipOutZ[outCount] = zNear
                outCount++
                roadClipOutX[outCount] = bx; roadClipOutY[outCount] = by; roadClipOutZ[outCount] = bz
                outCount++
            }
        }
        if (outCount < 3) return false
        val focal = carSim.cameraFocalPx(w, h)
        var minSx = 1e9f; var maxSx = -1e9f
        var minSy = 1e9f; var maxSy = -1e9f
        polyPath.reset()
        for (k in 0 until outCount) {
            val invZ = focal / roadClipOutZ[k].coerceAtLeast(zNear)
            val sx = (w * 0.5f + roadClipOutX[k] * invZ).coerceIn(-w * 3.0f, w * 4.0f)
            val sy = (h * 0.50f - roadClipOutY[k] * invZ).coerceIn(-h * 3.0f, h * 4.0f)
            if (sx < minSx) minSx = sx
            if (sx > maxSx) maxSx = sx
            if (sy < minSy) minSy = sy
            if (sy > maxSy) maxSy = sy
            if (k == 0) polyPath.moveTo(sx, sy) else polyPath.lineTo(sx, sy)
        }
        polyPath.close()
        val margin = 160f * d
        return !(maxSx < -margin || minSx > w + margin || maxSy < -margin || minSy > h + margin)
    }

    private fun drawClippedWorldLine3D(
        canvas: Canvas,
        axW: Float, ayW: Float, azW: Float,
        bxW: Float, byW: Float, bzW: Float,
        w: Float, h: Float,
        projector: GroveProjector,
    ) {
        if (carSim.cameraMode == TrackCameraMode.TOP_MAP) {
            projector(axW, ayW, azW, p0)
            projector(bxW, byW, bzW, p1)
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            return
        }
        carSim.worldToCameraSpace(axW, ayW, azW, camTmpA)
        carSim.worldToCameraSpace(bxW, byW, bzW, camTmpB)
        val zNear = 0.30f
        var x0 = camTmpA[0]; var y0 = camTmpA[1]; var z0 = camTmpA[2]
        var x1 = camTmpB[0]; var y1 = camTmpB[1]; var z1 = camTmpB[2]
        if (z0 < zNear && z1 < zNear) return
        if (z0 < zNear) {
            val t = ((zNear - z0) / (z1 - z0).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
            x0 += (x1 - x0) * t
            y0 += (y1 - y0) * t
            z0 = zNear
        } else if (z1 < zNear) {
            val t = ((zNear - z1) / (z0 - z1).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
            x1 += (x0 - x1) * t
            y1 += (y0 - y1) * t
            z1 = zNear
        }
        val focal = carSim.cameraFocalPx(w, h)
        val sx0 = (w * 0.5f + (x0 / z0) * focal).coerceIn(-w * 3.0f, w * 4.0f)
        val sy0 = (h * 0.50f - (y0 / z0) * focal).coerceIn(-h * 3.0f, h * 4.0f)
        val sx1 = (w * 0.5f + (x1 / z1) * focal).coerceIn(-w * 3.0f, w * 4.0f)
        val sy1 = (h * 0.50f - (y1 / z1) * focal).coerceIn(-h * 3.0f, h * 4.0f)
        canvas.drawLine(sx0, sy0, sx1, sy1, linePaint)
    }

    private fun projectTrackStationsForFrame(projector: GroveProjector) {
        val n = GroveTrackLoopCarSimulation.NUM_SEGMENTS
        val hw = GroveTrackLoopCarSimulation.TRACK_HALF_WIDTH_M
        val isTop = carSim.cameraMode == TrackCameraMode.TOP_MAP
        for (i in 0 until n) {
            val b0 = carSim.bankAngleRad[i]
            val lx = carSim.trackX[i] - carSim.normX[i] * hw
            val lz = carSim.trackZ[i] - carSim.normZ[i] * hw
            val ly = carSim.trackY[i] + sin(b0) * hw
            val rx = carSim.trackX[i] + carSim.normX[i] * hw
            val rz = carSim.trackZ[i] + carSim.normZ[i] * hw
            val ry = carSim.trackY[i] - sin(b0) * hw
            if (isTop) {
                projector(lx, ly, lz, p0)
                projector(rx, ry, rz, p1)
                projector(carSim.trackX[i], carSim.trackY[i] + 0.025f, carSim.trackZ[i], p2)
                segProjValid[i] = true
                segProjLx[i] = p0[0]; segProjLy[i] = p0[1]
                segProjRx[i] = p1[0]; segProjRy[i] = p1[1]
                segProjCx[i] = p2[0]; segProjCy[i] = p2[1]
                segProjScale[i] = p2[2]
                segProjDepth[i] = 1.0f
                segMaxDepth[i] = 1.0f
            } else {
                carSim.worldToCameraSpace(lx, ly, lz, camTmpA)
                val dL = camTmpA[2]
                carSim.worldToCameraSpace(rx, ry, rz, camTmpB)
                val dR = camTmpB[2]
                carSim.worldToCameraSpace(carSim.trackX[i], carSim.trackY[i] + 0.025f, carSim.trackZ[i], camTmpA)
                val dC = camTmpA[2]
                segMaxDepth[i] = max(max(dL, dR), dC)
                segProjDepth[i] = 0.5f * (dL + dR)
                segProjValid[i] = (dL > 0.30f || dR > 0.30f || dC > 0.30f)
                projector(carSim.trackX[i], carSim.trackY[i] + 0.025f, carSim.trackZ[i], p2)
                segProjScale[i] = if (p2[3] > 0.35f) p2[2] else 1.2f
            }
        }
    }

    private fun drawSingleDefinedTrackSegment(
        canvas: Canvas,
        i: Int,
        w: Float,
        h: Float,
        d: Float,
        sunY: Float,
        projector: GroveProjector,
    ) {
        val n = GroveTrackLoopCarSimulation.NUM_SEGMENTS
        val next = (i + 1) % n
        if (max(segMaxDepth[i], segMaxDepth[next]) <= 0.30f) return

        val hw = GroveTrackLoopCarSimulation.TRACK_HALF_WIDTH_M
        val shW = hw * 1.13f
        val b0 = carSim.bankAngleRad[i]
        val b1 = carSim.bankAngleRad[next]
        val sb0 = sin(b0)
        val sb1 = sin(b1)

        val lx0 = carSim.trackX[i] - carSim.normX[i] * hw
        val ly0 = carSim.trackY[i] + sb0 * hw
        val lz0 = carSim.trackZ[i] - carSim.normZ[i] * hw
        val rx0 = carSim.trackX[i] + carSim.normX[i] * hw
        val ry0 = carSim.trackY[i] - sb0 * hw
        val rz0 = carSim.trackZ[i] + carSim.normZ[i] * hw

        val lx1 = carSim.trackX[next] - carSim.normX[next] * hw
        val ly1 = carSim.trackY[next] + sb1 * hw
        val lz1 = carSim.trackZ[next] - carSim.normZ[next] * hw
        val rx1 = carSim.trackX[next] + carSim.normX[next] * hw
        val ry1 = carSim.trackY[next] - sb1 * hw
        val rz1 = carSim.trackZ[next] + carSim.normZ[next] * hw

        val avgDepth = (0.5f * (segProjDepth[i].coerceAtLeast(0.35f) + segProjDepth[next].coerceAtLeast(0.35f)))
        val slope = (carSim.trackY[next] - carSim.trackY[i]) * 0.22f
        val shade = (0.76f + 0.24f * sunY + slope + carSim.trackLightningFlash01 * 0.30f).coerceIn(0.45f, 1.28f)
        val baseAsphalt = if (carSim.isOffroadMotocrossTrack) {
            if (carSim.isJumpRampSeg[i]) {
                if ((i and 1) == 0) 0xFFB8742A.toInt() else 0xFF9A5B22.toInt()
            } else {
                if ((i and 1) == 0) 0xFF7B4E2D.toInt() else 0xFF8A5934.toInt()
            }
        } else {
            if ((i and 1) == 0) 0xFF1F2830.toInt() else 0xFF25303A.toInt()
        }
        val dryRoad = GrovePiTessellationMath.scaleColorRgb(baseAsphalt, shade, 255)
        // Stage 130: Wet asphalt darkening + glossy blue-slate reflection + black-ice crystal glaze patches!
        val wetF = carSim.trackWetness01.coerceIn(0f, 1f)
        val icePatch = (carSim.trackIceAccum01 * (0.76f + 0.28f * sin(i * 0.55f))).coerceIn(0f, 0.96f)
        val snowDust = (carSim.trackSnowAccum01 * 0.35f).coerceIn(0f, 0.38f)
        val rDry = Color.red(dryRoad)
        val gDry = Color.green(dryRoad)
        val bDry = Color.blue(dryRoad)
        val rWet = (rDry * (1f - 0.22f * wetF) + 18f * wetF).coerceIn(10f, 235f)
        val gWet = (gDry * (1f - 0.14f * wetF) + 34f * wetF).coerceIn(14f, 240f)
        val bWet = (bDry * (1f - 0.04f * wetF) + 52f * wetF).coerceIn(20f, 248f)
        val rRoad = (rWet + (142f - rWet) * icePatch * 0.65f + (215f - rWet) * snowDust).roundToInt().coerceIn(12, 244)
        val gRoad = (gWet + (196f - gWet) * icePatch * 0.68f + (226f - gWet) * snowDust).roundToInt().coerceIn(16, 248)
        val bRoad = (bWet + (232f - bWet) * icePatch * 0.72f + (242f - bWet) * snowDust).roundToInt().coerceIn(22, 255)
        val roadCol = Color.rgb(rRoad, gRoad, bRoad)

        // 1. Near-plane-clipped grass-to-snow outer road shoulder skirt
        fillPaint.shader = null
        val shSnow = carSim.trackSnowAccum01.coerceIn(0f, 0.94f)
        val shBaseR = if ((i and 1) == 0) 42 else 49
        val shBaseG = if ((i and 1) == 0) 59 else 68
        val shBaseB = if ((i and 1) == 0) 44 else 52
        fillPaint.color = Color.rgb(
            (shBaseR + (222 - shBaseR) * shSnow).roundToInt().coerceIn(24, 246),
            (shBaseG + (232 - shBaseG) * shSnow).roundToInt().coerceIn(36, 250),
            (shBaseB + (244 - shBaseB) * shSnow).roundToInt().coerceIn(28, 255),
        )
        if (buildClippedWorldQuadPath(
                carSim.trackX[i] - carSim.normX[i] * shW, carSim.trackY[i] + sb0 * shW - 0.02f, carSim.trackZ[i] - carSim.normZ[i] * shW,
                carSim.trackX[i] + carSim.normX[i] * shW, carSim.trackY[i] - sb0 * shW - 0.02f, carSim.trackZ[i] + carSim.normZ[i] * shW,
                carSim.trackX[next] + carSim.normX[next] * shW, carSim.trackY[next] - sb1 * shW - 0.02f, carSim.trackZ[next] + carSim.normZ[next] * shW,
                carSim.trackX[next] - carSim.normX[next] * shW, carSim.trackY[next] + sb1 * shW - 0.02f, carSim.trackZ[next] - carSim.normZ[next] * shW,
                w, h, d, projector,
            )
        ) {
            canvas.drawPath(polyPath, fillPaint)
        }

        // 2. Near-plane-clipped opaque asphalt quad (stays solid directly under & beside vehicle!)
        if (!buildClippedWorldQuadPath(lx0, ly0, lz0, rx0, ry0, rz0, rx1, ry1, rz1, lx1, ly1, lz1, w, h, d, projector)) {
            return
        }
        fillPaint.color = roadCol
        canvas.drawPath(polyPath, fillPaint)

        if (carSim.showPiTessellationWire) {
            linePaint.color = 0x5538F8FF
            linePaint.strokeWidth = 0.8f * d
            canvas.drawPath(polyPath, linePaint)
        }

        // 3. FIA Crimson & Pearl-White Rumble Kerbs on corners (near-plane clipped!)
        if (carSim.hasApexCurb[i]) {
            val cw = GroveTrackLoopCarSimulation.CURB_WIDTH_M
            val curbCol = if ((i and 1) == 0) 0xFFEF4444.toInt() else 0xFFF8FAFC.toInt()
            val curbSide = if (carSim.curvatureInvM[i] >= 0f) -1.0f else 1.0f
            val inOff = hw * curbSide
            val outOff = (hw + cw) * curbSide
            if (buildClippedWorldQuadPath(
                    carSim.trackX[i] + carSim.normX[i] * inOff, carSim.trackY[i] - sb0 * inOff + 0.02f, carSim.trackZ[i] + carSim.normZ[i] * inOff,
                    carSim.trackX[i] + carSim.normX[i] * outOff, carSim.trackY[i] - sb0 * outOff + 0.03f, carSim.trackZ[i] + carSim.normZ[i] * outOff,
                    carSim.trackX[next] + carSim.normX[next] * outOff, carSim.trackY[next] - sb1 * outOff + 0.03f, carSim.trackZ[next] + carSim.normZ[next] * outOff,
                    carSim.trackX[next] + carSim.normX[next] * inOff, carSim.trackY[next] - sb1 * inOff + 0.02f, carSim.trackZ[next] + carSim.normZ[next] * inOff,
                    w, h, d, projector,
                )
            ) {
                fillPaint.color = curbCol
                canvas.drawPath(polyPath, fillPaint)
            }
        }

        // 4. Near-plane-clipped white outer boundary lines & dashed cyan-gold center racing line
        if (avgDepth < 145f) {
            val sc = segProjScale[i].coerceIn(0.15f, 2.2f)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = 0xCCD8E8F0.toInt()
            linePaint.strokeWidth = (1.35f * d * sc).coerceIn(0.75f * d, 3.2f * d)
            drawClippedWorldLine3D(canvas, lx0, ly0 + 0.02f, lz0, lx1, ly1 + 0.02f, lz1, w, h, projector)
            drawClippedWorldLine3D(canvas, rx0, ry0 + 0.02f, rz0, rx1, ry1 + 0.02f, rz1, w, h, projector)

            if ((i and 1) == 0) {
                linePaint.color = 0xCC38BDF8.toInt()
                linePaint.strokeWidth = (1.5f * d * sc).coerceIn(0.8f * d, 3.4f * d)
                drawClippedWorldLine3D(
                    canvas,
                    carSim.trackX[i], carSim.trackY[i] + 0.03f, carSim.trackZ[i],
                    carSim.trackX[next], carSim.trackY[next] + 0.03f, carSim.trackZ[next],
                    w, h, projector,
                )
            }
            if (i == 0) {
                linePaint.color = 0xFFFACC15.toInt()
                linePaint.strokeWidth = (3.4f * d * sc).coerceIn(1.8f * d, 6.0f * d)
                drawClippedWorldLine3D(canvas, lx0, ly0 + 0.03f, lz0, rx0, ry0 + 0.03f, rz0, w, h, projector)
            }
        }
    }

    /**
     * Fast, sharp 3D vector conifer/broadleaf trackside tree (~10 primitives vs 350+ recursive bitmap boughs)
     * for 60 FPS driving clarity!
     */
    private fun drawFastDefinedTracksideTree(
        canvas: Canvas,
        te: TreeEntity,
        sunX: Float,
        sunY: Float,
        sunZ: Float,
        d: Float,
        projector: GroveProjector,
    ) {
        val rootSeg = te.canopySegments.firstOrNull()
        val wx = rootSeg?.x0 ?: te.baseX
        val wz = rootSeg?.z0 ?: te.baseZ
        val wy = carSim.sampleLandscapeGroundY(wx, wz)
        val treeH = (4.8f + 2.6f * te.maturityScale)
        projector(wx, wy, wz, p0)
        projector(wx, wy + treeH, wz, p1)
        if (p0[3] <= 0.6f || p0[3] > 165f || p1[3] <= 0.6f) return

        val baseX = p0[0]; val baseY = p0[1]
        val topX = p1[0]; val topY = p1[1]
        val hPx = abs(baseY - topY).coerceIn(6f * d, 220f * d)
        val sc = p0[2].coerceIn(0.05f, 3.0f)

        // Ground shadow
        val shX = wx - (sunX / sunY) * 2.1f
        val shZ = wz - (sunZ / sunY) * 2.1f
        projector(shX, wy + 0.02f, shZ, p2)
        if (p2[3] > 0f) {
            val sr = (1.65f * te.maturityScale * 30f * d * sc).coerceIn(3f * d, 58f * d)
            fillPaint.shader = null
            fillPaint.color = 0x38050E12
            canvas.drawOval(p2[0] - sr, p2[1] - sr * 0.36f, p2[0] + sr, p2[1] + sr * 0.36f, fillPaint)
        }

        // Tapered bark trunk
        val trunkW = (hPx * 0.065f).coerceIn(1.4f * d, 11f * d)
        fillPaint.color = 0xFF4A3525.toInt()
        polyPath.reset()
        polyPath.moveTo(baseX - trunkW, baseY)
        polyPath.lineTo(baseX + trunkW, baseY)
        polyPath.lineTo(topX + trunkW * 0.35f, baseY - hPx * 0.48f)
        polyPath.lineTo(topX - trunkW * 0.35f, baseY - hPx * 0.48f)
        polyPath.close()
        canvas.drawPath(polyPath, fillPaint)

        val baseLeafCol = te.genome.foliageSummerArgb
        // Zero-GC cached Shunya-Eka-Phi-Pi Quadrivium deterministic branching (`phi = 0.618`, O(1) per frame!)
        val quadSnap = SenviaQuadriviumService.cachedTreeArchetype2D((wx.toInt() * 31337) xor (wz.toInt() * 7919))
        val limbScale = hPx * 0.34f
        if (!te.genome.isDeciduous) {
            // Golden-ratio phi-proportioned 4-tier Pacific Northwest conifer crown with sunlit edge
            var phiWidth = 0.34f
            for (tier in 0 until 4) {
                val frac = tier / 4f
                val tierBotY = baseY - hPx * (0.22f + frac * 0.54f)
                val tierTopY = baseY - hPx * (0.50f + frac * 0.50f)
                val halfW = hPx * phiWidth
                val cx = baseX + (topX - baseX) * (0.28f + frac * 0.64f)
                fillPaint.color = GrovePiTessellationMath.scaleColorRgb(baseLeafCol, 0.64f + tier * 0.12f, 255)
                polyPath.reset()
                polyPath.moveTo(cx, tierTopY)
                polyPath.lineTo(cx + halfW, tierBotY)
                polyPath.lineTo(cx - halfW, tierBotY)
                polyPath.close()
                canvas.drawPath(polyPath, fillPaint)
                phiWidth *= 0.78f
            }
        } else {
            // True 3D Quadrivium helical woody boughs rotated by camera heading + depth-shaded phi foliage clusters
            val camYaw = carSim.playerCar.headingRad
            val cYaw = cos(camYaw)
            val sYaw = sin(camYaw)
            linePaint.strokeCap = Paint.Cap.ROUND
            for (edge in quadSnap.edges) {
                val nA = quadSnap.nodes[edge.fromId]
                val nB = quadSnap.nodes[edge.toId]
                val ax3 = (nA.x.toFloat() * cYaw + nA.z.toFloat() * sYaw)
                val az3 = (-nA.x.toFloat() * sYaw + nA.z.toFloat() * cYaw)
                val bx3 = (nB.x.toFloat() * cYaw + nB.z.toFloat() * sYaw)
                val bz3 = (-nB.x.toFloat() * sYaw + nB.z.toFloat() * cYaw)
                val ax = baseX + ax3 * limbScale
                val ay = baseY - nA.y.toFloat() * limbScale - az3 * limbScale * 0.14f
                val bx = baseX + bx3 * limbScale
                val by = baseY - nB.y.toFloat() * limbScale - bz3 * limbScale * 0.14f
                val depthShade = (0.76f + 0.24f * bz3.coerceIn(-1f, 1f)).coerceIn(0.55f, 1.12f)
                linePaint.color = GrovePiTessellationMath.scaleColorRgb(0xFF4A3525.toInt(), depthShade, 255)
                linePaint.strokeWidth = max(1.0f * d, trunkW * (0.68f - edge.depth * 0.12f))
                canvas.drawLine(ax, ay, bx, by, linePaint)
                if (edge.depth >= 3) {
                    val cr = (hPx * (0.14f - (edge.depth - 3) * 0.03f)).coerceAtLeast(2.5f * d)
                    fillPaint.color = GrovePiTessellationMath.scaleColorRgb(baseLeafCol, (0.68f + (edge.depth - 2) * 0.11f) * depthShade, 255)
                    canvas.drawCircle(bx, by, cr, fillPaint)
                }
            }
        }
    }

    private fun drawUnifiedDepthSortedTrackSceneryAndCars(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        projector: GroveProjector,
    ) {
        val gSim = carSim.groveSim
        var count = 0
        val n = GroveTrackLoopCarSimulation.NUM_SEGMENTS

        // 1. Push every track quad with any part in front of camera near plane (kind = 10)
        for (i in 0 until n) {
            val next = (i + 1) % n
            if (max(segMaxDepth[i], segMaxDepth[next]) > 0.30f) {
                // Keep near-camera road segments slightly farther in painter order than the car chassis (depth ~5..8m) so car sits cleanly atop road!
                val dA = segProjDepth[i].coerceAtLeast(0.32f)
                val dB = segProjDepth[next].coerceAtLeast(0.32f)
                val avgD = max(0.5f * (dA + dB), 0.35f) + 1.15f
                count = pushSlot(count, 10, i, avgD)
            }
        }
        // 2. Push off-track boulders, bushes, trees, rival car, player car (when in 3D mesh mode) & gantry
        for (i in carSim.trackBoulders.indices) {
            val rk = carSim.trackBoulders[i]
            val dep = depthOfWorld(rk.x, carSim.sampleLandscapeGroundY(rk.x, rk.z) + rk.radiusY, rk.z)
            if (dep in 0.8f..155f) count = pushSlot(count, 0, i, dep)
        }
        for (i in carSim.trackBushes.indices) {
            val b = carSim.trackBushes[i]
            val dep = depthOfWorld(b.x, carSim.sampleLandscapeGroundY(b.x, b.z) + 0.5f, b.z)
            if (dep in 0.8f..145f) count = pushSlot(count, 1, i, dep)
        }
        for (i in carSim.trackTrees.indices) {
            val te = carSim.trackTrees[i]
            val rootSeg = te.canopySegments.firstOrNull()
            val tx = rootSeg?.x0 ?: te.baseX
            val tz = rootSeg?.z0 ?: te.baseZ
            val dep = depthOfWorld(tx, carSim.sampleLandscapeGroundY(tx, tz) + 1.5f, tz)
            if (dep in 0.8f..165f) count = pushSlot(count, 2, i, dep)
        }
        if (carSim.showRivalCar) {
            count = pushSlot(count, 3, 0, depthOfWorld(carSim.rivalCar.x, carSim.rivalCar.y + 0.6f, carSim.rivalCar.z) - 0.8f)
        }
        val shouldUse2dGtOverlay = carSim.useDriverVehicleOverlay &&
            carSim.playerCar.vehicleArchetype == DrivingVehicleArchetype.GT_SPORTS_CAR &&
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                com.senvia.workspace.cad.CadSimHotSwapTarget.DRIVING_SIM,
            ) == null
        if (carSim.cameraMode != TrackCameraMode.HOOD_COCKPIT && !(shouldUse2dGtOverlay && carSim.cameraMode == TrackCameraMode.CHASE_3D)) {
            count = pushSlot(count, 4, 0, depthOfWorld(carSim.playerCar.x, carSim.playerCar.y + 0.6f, carSim.playerCar.z) - 0.8f)
        }
        count = pushSlot(count, 5, 0, depthOfWorld(carSim.trackX[0], carSim.trackY[0] + 2.5f, carSim.trackZ[0]) - 0.5f)

        // Unified Back-to-Front Painter's Insertion Sort (farther depthM drawn FIRST!)
        for (i in 1 until count) {
            val key = depthSlots[i]
            val kd = key.depthM
            var j = i - 1
            while (j >= 0 && depthSlots[j].depthM < kd) {
                depthSlots[j + 1] = depthSlots[j]
                j -= 1
            }
            depthSlots[j + 1] = key
        }

        val sunX = gSim.solarTracker.sunDirX
        val sunY = gSim.solarTracker.sunDirY.coerceAtLeast(0.22f)
        val sunZ = gSim.solarTracker.sunDirZ

        // PASS 1: Draw ALL road/track segments & tire skidmark overlays strictly BENEATH elevated 3D vehicles & props!
        var roadCount = 0
        for (k in 0 until count) {
            if (depthSlots[k].kind == 10) {
                roadCount++
                drawSingleDefinedTrackSegment(canvas, depthSlots[k].index, w, h, d, sunY, projector)
            }
        }
        linePaint.style = Paint.Style.STROKE
        for (k in carSim.skidRing.indices) {
            val sk = carSim.skidRing[k]
            if (!sk.active) continue
            val prev = carSim.skidRing[(k - 1 + carSim.skidRing.size) % carSim.skidRing.size]
            if (!prev.active || abs(sk.ageSec - prev.ageSec) > 0.25f) continue
            val alpha = ((1.0f - sk.ageSec / 9.0f) * 140f).toInt().coerceIn(12, 140)
            linePaint.color = Color.argb(alpha, 12, 15, 18)
            linePaint.strokeWidth = 1.6f * d
            projector(prev.lx, prev.ly, prev.lz, p0)
            projector(sk.lx, sk.ly, sk.lz, p1)
            if (p0[3] > 0f && p1[3] > 0f && abs(p0[0] - p1[0]) < 120f * d) {
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            }
            projector(prev.rx, prev.ry, prev.rz, p0)
            projector(sk.rx, sk.ry, sk.rz, p1)
            if (p0[3] > 0f && p1[3] > 0f && abs(p0[0] - p1[0]) < 120f * d) {
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            }
        }
        // PASS 2: Draw ALL elevated 3D vehicles (Jeep/Truck, GT Car, MX Bike), trees, boulders & gantry ON TOP of track!
        for (k in 0 until count) {
            val sl = depthSlots[k]
            if (sl.kind == 10) continue
            when (sl.kind) {
                0 -> {
                    val rk = carSim.trackBoulders[sl.index]
                    val gy = carSim.sampleLandscapeGroundY(rk.x, rk.z)
                    projector(rk.x, gy + rk.radiusY * 0.45f, rk.z, p0)
                    if (p0[3] > 0f) {
                        val sc = p0[2].coerceIn(0.05f, 12.0f)
                        // Exact 1:1 perspective meters-to-pixels (`32f * d * sc == focal / depth`) so close-up boulders match collision silhouette!
                        val rxPx = (rk.radiusX * 32f * d * sc).coerceIn(2.0f * d, 260f * d)
                        val ryPx = (rk.radiusY * 32f * d * sc).coerceIn(1.6f * d, 210f * d)
                        val rHash = GroveTextureVariance.hash2D(rk.id * 31, sl.index, 0x8B23)
                        GrovePiTessellationMath.drawTriangulatedGeodesicBoulder18(
                            canvas, p0[0], p0[1], rxPx, ryPx,
                            sunX, sunY, sunZ, rHash, 255, d,
                            carSim.showPiTessellationWire,
                            fillPaint, linePaint,
                        )
                    }
                }
                1 -> {
                    val bush = carSim.trackBushes[sl.index]
                    val gy = carSim.sampleLandscapeGroundY(bush.x, bush.z)
                    projector(bush.x, gy + bush.heightM * 0.38f, bush.z, p0)
                    if (p0[3] > 0f) {
                        val sc = p0[2].coerceIn(0.05f, 3.5f)
                        val rPx = (bush.crownRadiusM * 30f * d * sc).coerceIn(2.2f * d, 42f * d)
                        fillPaint.shader = null
                        fillPaint.color = bush.species.deepFoliageArgb
                        canvas.drawCircle(p0[0] - rPx * 0.35f, p0[1], rPx * 0.62f, fillPaint)
                        fillPaint.color = bush.species.midFoliageArgb
                        canvas.drawCircle(p0[0] + rPx * 0.35f, p0[1] + rPx * 0.05f, rPx * 0.58f, fillPaint)
                        fillPaint.color = bush.species.sunlitFoliageArgb
                        canvas.drawCircle(p0[0], p0[1] - rPx * 0.22f, rPx * 0.56f, fillPaint)
                    }
                }
                2 -> drawFastDefinedTracksideTree(canvas, carSim.trackTrees[sl.index], sunX, sunY, sunZ, d, projector)
                3 -> drawTriangulated3DSportsCar(canvas, carSim.rivalCar, sunX, sunY, sunZ, d, projector)
                4 -> drawTriangulated3DSportsCar(canvas, carSim.playerCar, sunX, sunY, sunZ, d, projector)
                5 -> drawStartFinishGantry(canvas, d, projector)
            }
        }
        for (peer in SenviaMultiplayerNetEngine.activePeersFor("CAR")) {
            val isPvp = (SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE) || (peer.mode == NetMatchMode.COMPETITIVE)
            val peerCar = TrackCarBodyState(
                peer.peerId,
                if (isPvp) 0xFFEF4444.toInt() else 0xFF22C55E.toInt(),
                if (isPvp) 0xFFFACC15.toInt() else 0xFF38BDF8.toInt(),
            ).apply {
                x = peer.x; y = peer.y; z = peer.z
                headingRad = peer.yaw; bodyPitchRad = peer.pitch; bodyRollRad = peer.roll
                vxLocalFwd = peer.speed
            }
            drawTriangulated3DSportsCar(canvas, peerCar, sunX, sunY, sunZ, d, projector)
        }
    }

    /**
     * High-Definition Sculpted Vector Overlay for the Driver's Vehicle (`Senvia GT-π`):
     * Eliminates 3D polygon scan-line artifacts while reacting dynamically to steering angle,
     * lateral-G body roll, throttle squat / brake dive, brake-light blaze, and high-RPM exhaust flame!
     */
    private fun drawHighDefDriverVehicleOverlay(canvas: Canvas, w: Float, h: Float, d: Float) {
        val car = carSim.playerCar
        val maxSteer = GrovePiTessellationMath.PI_F / 3.70f
        val steerNorm = (car.steerAngleRad / maxSteer).coerceIn(-1f, 1f)
        val nearSeg = ((car.trackParamS / GrovePiTessellationMath.TWO_PI_F) * GroveTrackLoopCarSimulation.NUM_SEGMENTS)
            .toInt()
            .coerceIn(0, GroveTrackLoopCarSimulation.NUM_SEGMENTS - 1)
        val bankDeg = carSim.bankAngleRad[nearSeg] * (180.0f / GrovePiTessellationMath.PI_F)
        val rollDir = if (SenviaSimulatorConfig.carRollIntoTurnCached) 1.0f else -1.0f
        val rollDeg = (rollDir * (car.lateralGs * 4.2f + steerNorm * 3.4f) + bankDeg * 0.38f).coerceIn(-10.5f, 10.5f)
        val pitchShiftPx = ((car.brake01 - car.throttle01 * 0.65f) * 5.5f * d).coerceIn(-6f * d, 7f * d)
        val speedVib = if (abs(car.vxLocalFwd) > 3f) sin(carSim.simTimeSec * 44f) * 0.55f * d else 0f

        val baseScale = (min(w, h) / 390f).coerceIn(0.75f, 1.48f) * d
        val cx = w * 0.50f + steerNorm * 11f * baseScale
        val cy = h * (if (w > h) 0.73f else 0.66f) + pitchShiftPx + speedVib

        // Grounded ambient occlusion contact shadow
        fillPaint.shader = null
        fillPaint.color = 0x8804090D.toInt()
        canvas.drawOval(cx - 76f * baseScale, cy + 16f * baseScale, cx + 76f * baseScale, cy + 44f * baseScale, fillPaint)

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(rollDeg)

        // 1. Wide rear performance tires + steering-peeking front tire shoulders
        fillPaint.color = 0xFF11161B.toInt()
        val frontPeek = steerNorm * 7.5f * baseScale
        hudRect.set(-64f * baseScale + frontPeek, -10f * baseScale, -48f * baseScale + frontPeek, 16f * baseScale)
        canvas.drawRoundRect(hudRect, 4f * baseScale, 4f * baseScale, fillPaint)
        hudRect.set(48f * baseScale + frontPeek, -10f * baseScale, 64f * baseScale + frontPeek, 16f * baseScale)
        canvas.drawRoundRect(hudRect, 4f * baseScale, 4f * baseScale, fillPaint)

        fillPaint.color = 0xFF0C1014.toInt()
        hudRect.set(-68f * baseScale, 4f * baseScale, -44f * baseScale, 34f * baseScale)
        canvas.drawRoundRect(hudRect, 5f * baseScale, 5f * baseScale, fillPaint)
        hudRect.set(44f * baseScale, 4f * baseScale, 68f * baseScale, 34f * baseScale)
        canvas.drawRoundRect(hudRect, 5f * baseScale, 5f * baseScale, fillPaint)

        // Tire tread grooves
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 1.1f * baseScale
        linePaint.color = 0x55293542
        for (tr in -1..1) {
            val lx = (-56f + tr * 4.5f) * baseScale
            val rx = (56f + tr * 4.5f) * baseScale
            canvas.drawLine(lx, 8f * baseScale, lx, 31f * baseScale, linePaint)
            canvas.drawLine(rx, 8f * baseScale, rx, 31f * baseScale, linePaint)
        }

        // 2. Sculpted lower widebody fenders & aerodynamic side mirrors
        fillPaint.color = 0xFF0284C7.toInt() // Deep Sapphire GT Blue
        polyPath.reset()
        polyPath.moveTo(-66f * baseScale, 16f * baseScale)
        polyPath.lineTo(-56f * baseScale, -12f * baseScale)
        polyPath.lineTo(-36f * baseScale, -26f * baseScale)
        polyPath.lineTo(36f * baseScale, -26f * baseScale)
        polyPath.lineTo(56f * baseScale, -12f * baseScale)
        polyPath.lineTo(66f * baseScale, 16f * baseScale)
        polyPath.lineTo(60f * baseScale, 28f * baseScale)
        polyPath.lineTo(-60f * baseScale, 28f * baseScale)
        polyPath.close()
        canvas.drawPath(polyPath, fillPaint)

        // Aerodynamic wing mirrors
        fillPaint.color = 0xFF0369A1.toInt()
        hudRect.set(-56f * baseScale, -23f * baseScale, -44f * baseScale, -17f * baseScale)
        canvas.drawRoundRect(hudRect, 3f * baseScale, 3f * baseScale, fillPaint)
        hudRect.set(44f * baseScale, -23f * baseScale, 56f * baseScale, -17f * baseScale)
        canvas.drawRoundRect(hudRect, 3f * baseScale, 3f * baseScale, fillPaint)

        // 3. Upper fastback greenhouse, metallic cyan roof & louvered tinted rear glass
        fillPaint.color = 0xFF38BDF8.toInt()
        polyPath.reset()
        polyPath.moveTo(-48f * baseScale, -8f * baseScale)
        polyPath.lineTo(-29f * baseScale, -36f * baseScale)
        polyPath.lineTo(29f * baseScale, -36f * baseScale)
        polyPath.lineTo(48f * baseScale, -8f * baseScale)
        polyPath.close()
        canvas.drawPath(polyPath, fillPaint)

        // Tinted rear glass + subtle horizontal louvers + specular sky highlight
        fillPaint.color = 0xFF0B1926.toInt()
        polyPath.reset()
        polyPath.moveTo(-36f * baseScale, -10f * baseScale)
        polyPath.lineTo(-23f * baseScale, -32f * baseScale)
        polyPath.lineTo(23f * baseScale, -32f * baseScale)
        polyPath.lineTo(36f * baseScale, -10f * baseScale)
        polyPath.close()
        canvas.drawPath(polyPath, fillPaint)

        linePaint.strokeWidth = 1.2f * baseScale
        linePaint.color = 0x6638F8FF
        for (lv in 0..3) {
            val ly = (-28f + lv * 5.2f) * baseScale
            val hwL = (23f + lv * 3.2f) * baseScale
            canvas.drawLine(-hwL, ly, hwL, ly, linePaint)
        }
        // Diagonal glass reflection streak
        linePaint.strokeWidth = 2.4f * baseScale
        linePaint.color = 0x44BAE6FD
        canvas.drawLine(-16f * baseScale, -30f * baseScale, -4f * baseScale, -12f * baseScale, linePaint)

        // 4. Active carbon-fiber rear deck spoiler wing
        fillPaint.color = 0xFF0F172A.toInt()
        hudRect.set(-58f * baseScale, -9f * baseScale, 58f * baseScale, -3.5f * baseScale)
        canvas.drawRoundRect(hudRect, 2.5f * baseScale, 2.5f * baseScale, fillPaint)
        linePaint.strokeWidth = 1.1f * baseScale
        linePaint.color = 0xAA38F8FF.toInt()
        canvas.drawLine(-55f * baseScale, -8.5f * baseScale, 55f * baseScale, -8.5f * baseScale, linePaint)

        // 5. Carbon-fiber rear fascia, 4-strake underbody diffuser & twin titanium exhausts
        fillPaint.color = 0xFF111827.toInt()
        hudRect.set(-56f * baseScale, 2f * baseScale, 56f * baseScale, 26f * baseScale)
        canvas.drawRoundRect(hudRect, 5f * baseScale, 5f * baseScale, fillPaint)

        linePaint.strokeWidth = 1.8f * baseScale
        linePaint.color = 0xFF334155.toInt()
        for (df in intArrayOf(-20, -7, 7, 20)) {
            canvas.drawLine(df * baseScale, 13f * baseScale, df * baseScale, 26f * baseScale, linePaint)
        }

        // Twin exhaust tips + high-RPM throttle/shift flame glow
        val flameOn = car.engineRpm > 5200f && car.throttle01 > 0.55f
        for (exSign in intArrayOf(-1, 1)) {
            val ex = exSign * 33f * baseScale
            val ey = 21f * baseScale
            fillPaint.color = 0xFF94A3B8.toInt()
            canvas.drawCircle(ex, ey, 4.4f * baseScale, fillPaint)
            fillPaint.color = if (flameOn) 0xFFFB923C.toInt() else 0xFF1E293B.toInt()
            canvas.drawCircle(ex, ey, 2.8f * baseScale, fillPaint)
            if (flameOn) {
                fillPaint.color = 0xCCFef08A.toInt()
                canvas.drawCircle(ex, ey + 1.2f * baseScale, 1.8f * baseScale, fillPaint)
            }
        }

        // 6. Recessed Carbon Taillight Housing & Vivid LED Brake Lamps + CHMSL + F1 Diffuser Beacon
        val braking = car.brake01 > 0.04f
        fillPaint.color = 0xFF070A10.toInt()
        hudRect.set(-56f * baseScale, 1.0f * baseScale, 56f * baseScale, 10.2f * baseScale)
        canvas.drawRoundRect(hudRect, 3.2f * baseScale, 3.2f * baseScale, fillPaint)
        linePaint.strokeWidth = 1.0f * baseScale
        linePaint.color = 0xFF1E293B.toInt()
        canvas.drawRoundRect(hudRect, 3.2f * baseScale, 3.2f * baseScale, linePaint)
        if (braking) {
            // Vivid outer crimson LED bloom halos + high-mount 3rd brake bar (CHMSL)
            fillPaint.color = 0x58FF1A1A
            canvas.drawCircle(-33.5f * baseScale, 5.6f * baseScale, 20f * baseScale, fillPaint)
            canvas.drawCircle(33.5f * baseScale, 5.6f * baseScale, 20f * baseScale, fillPaint)
            fillPaint.color = 0x88FF2626.toInt()
            hudRect.set(-54f * baseScale, 1.4f * baseScale, -13f * baseScale, 9.8f * baseScale)
            canvas.drawRoundRect(hudRect, 3.4f * baseScale, 3.4f * baseScale, fillPaint)
            hudRect.set(13f * baseScale, 1.4f * baseScale, 54f * baseScale, 9.8f * baseScale)
            canvas.drawRoundRect(hudRect, 3.4f * baseScale, 3.4f * baseScale, fillPaint)
            // Center CHMSL 3rd brake strip above deck
            fillPaint.color = 0xFFFF2424.toInt()
            hudRect.set(-20f * baseScale, -16.2f * baseScale, 20f * baseScale, -13.0f * baseScale)
            canvas.drawRoundRect(hudRect, 1.8f * baseScale, 1.8f * baseScale, fillPaint)
            fillPaint.color = 0xFFFFB4B4.toInt()
            hudRect.set(-16f * baseScale, -15.3f * baseScale, 16f * baseScale, -13.9f * baseScale)
            canvas.drawRoundRect(hudRect, 1.0f * baseScale, 1.0f * baseScale, fillPaint)
        }
        fillPaint.color = if (braking) 0xFFFF1E1E.toInt() else 0xFF5C0F14.toInt()
        hudRect.set(-51f * baseScale, 3.0f * baseScale, -16f * baseScale, 8.2f * baseScale)
        canvas.drawRoundRect(hudRect, 2.0f * baseScale, 2.0f * baseScale, fillPaint)
        hudRect.set(16f * baseScale, 3.0f * baseScale, 51f * baseScale, 8.2f * baseScale)
        canvas.drawRoundRect(hudRect, 2.0f * baseScale, 2.0f * baseScale, fillPaint)
        if (braking) {
            fillPaint.color = 0xFFFFA8A8.toInt()
            hudRect.set(-47f * baseScale, 4.4f * baseScale, -20f * baseScale, 6.8f * baseScale)
            canvas.drawRoundRect(hudRect, 1.2f * baseScale, 1.2f * baseScale, fillPaint)
            hudRect.set(20f * baseScale, 4.4f * baseScale, 47f * baseScale, 6.8f * baseScale)
            canvas.drawRoundRect(hudRect, 1.2f * baseScale, 1.2f * baseScale, fillPaint)
        }
        fillPaint.color = if (braking) 0xFFFF2A2A.toInt() else 0xFF3F0D12.toInt()
        canvas.drawRect(-14f * baseScale, 4.6f * baseScale, 14f * baseScale, 6.4f * baseScale, fillPaint)
        if (braking || ((carSim.simTimeSec * 6f).toInt() and 1) == 0) {
            fillPaint.color = if (braking) 0xFFFF2424.toInt() else 0x88991B1B.toInt()
            hudRect.set(-3.4f * baseScale, 16.8f * baseScale, 3.4f * baseScale, 21.8f * baseScale)
            canvas.drawRoundRect(hudRect, 1.6f * baseScale, 1.6f * baseScale, fillPaint)
        }

        // Crisp body panel contour outline
        linePaint.strokeWidth = 1.2f * baseScale
        linePaint.color = 0xAA7DD3FC.toInt()
        canvas.drawLine(-54f * baseScale, -10f * baseScale, -35f * baseScale, -25f * baseScale, linePaint)
        canvas.drawLine(54f * baseScale, -10f * baseScale, 35f * baseScale, -25f * baseScale, linePaint)

        canvas.restore()
    }

    private fun drawDepthSortedSceneryAndCars(canvas: Canvas, d: Float, projector: GroveProjector) {
        val gSim = carSim.groveSim
        var count = 0

        for (i in carSim.trackBoulders.indices) {
            val rk = carSim.trackBoulders[i]
            val gy = carSim.sampleLandscapeGroundY(rk.x, rk.z)
            count = pushSlot(count, 0, i, depthOfWorld(rk.x, gy + rk.radiusY, rk.z))
        }
        for (i in carSim.trackBushes.indices) {
            val b = carSim.trackBushes[i]
            val gy = carSim.sampleLandscapeGroundY(b.x, b.z)
            count = pushSlot(count, 1, i, depthOfWorld(b.x, gy + 0.5f, b.z))
        }
        for (i in carSim.trackTrees.indices) {
            val te = carSim.trackTrees[i]
            val rootSeg = te.canopySegments.firstOrNull()
            val tx = rootSeg?.x0 ?: te.baseX
            val ty = (rootSeg?.y0 ?: 0.5f) + 1.5f
            val tz = rootSeg?.z0 ?: te.baseZ
            count = pushSlot(count, 2, i, depthOfWorld(tx, ty, tz))
        }
        if (carSim.showRivalCar) {
            count = pushSlot(count, 3, 0, depthOfWorld(carSim.rivalCar.x, carSim.rivalCar.y + 0.6f, carSim.rivalCar.z))
        }
        val shouldUse2dGtOverlay = carSim.useDriverVehicleOverlay &&
            carSim.playerCar.vehicleArchetype == DrivingVehicleArchetype.GT_SPORTS_CAR &&
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                com.senvia.workspace.cad.CadSimHotSwapTarget.DRIVING_SIM,
            ) == null
        if (carSim.cameraMode != TrackCameraMode.HOOD_COCKPIT && !(shouldUse2dGtOverlay && carSim.cameraMode == TrackCameraMode.CHASE_3D)) {
            count = pushSlot(count, 4, 0, depthOfWorld(carSim.playerCar.x, carSim.playerCar.y + 0.6f, carSim.playerCar.z))
        }
        count = pushSlot(count, 5, 0, depthOfWorld(carSim.trackX[0], carSim.trackY[0] + 2.5f, carSim.trackZ[0]))

        // Back-to-front Painter's insertion sort
        for (i in 1 until count) {
            val key = depthSlots[i]
            val kd = key.depthM
            var j = i - 1
            while (j >= 0 && depthSlots[j].depthM < kd) {
                depthSlots[j + 1] = depthSlots[j]
                j -= 1
            }
            depthSlots[j + 1] = key
        }

        val sunX = gSim.solarTracker.sunDirX
        val sunY = gSim.solarTracker.sunDirY.coerceAtLeast(0.22f)
        val sunZ = gSim.solarTracker.sunDirZ

        for (k in 0 until count) {
            val sl = depthSlots[k]
            when (sl.kind) {
                0 -> {
                    val rk = carSim.trackBoulders[sl.index]
                    val gy = carSim.sampleLandscapeGroundY(rk.x, rk.z)
                    projector(rk.x, gy + rk.radiusY * 0.45f, rk.z, p0)
                    if (p0[3] > 0f) {
                        val sc = p0[2].coerceIn(0.05f, 12.0f)
                        val rxPx = (rk.radiusX * 32f * d * sc).coerceIn(2.0f * d, 260f * d)
                        val ryPx = (rk.radiusY * 32f * d * sc).coerceIn(1.6f * d, 210f * d)
                        // Sun-projected directional boulder ground shadow
                        val shX = rk.x - (sunX / sunY) * rk.radiusY * 0.7f
                        val shZ = rk.z - (sunZ / sunY) * rk.radiusY * 0.7f
                        projector(shX, gy + 0.02f, shZ, p1)
                        if (p1[3] > 0f) {
                            fillPaint.shader = null
                            fillPaint.color = 0x44061014
                            canvas.drawOval(p1[0] - rxPx * 1.15f, p1[1] - ryPx * 0.38f, p1[0] + rxPx * 1.15f, p1[1] + ryPx * 0.38f, fillPaint)
                        }
                        val rHash = GroveTextureVariance.hash2D(rk.id * 31, sl.index, 0x8B23)
                        GrovePiTessellationMath.drawTriangulatedGeodesicBoulder18(
                            canvas, p0[0], p0[1], rxPx, ryPx,
                            sunX, sunY, sunZ, rHash, 255, d,
                            carSim.showPiTessellationWire || rxPx > 9f * d,
                            fillPaint, linePaint,
                        )
                    }
                }
                1 -> {
                    val bush = carSim.trackBushes[sl.index]
                    val gy = carSim.sampleLandscapeGroundY(bush.x, bush.z)
                    projector(bush.x, gy + bush.heightM * 0.38f, bush.z, p0)
                    if (p0[3] > 0f) {
                        val sc = p0[2].coerceIn(0.05f, 4.0f)
                        val rPx = (bush.crownRadiusM * 32f * d * sc).coerceIn(2.2f * d, 48f * d)
                        fillPaint.shader = null
                        fillPaint.color = 0x3D051012
                        canvas.drawOval(p0[0] - rPx, p0[1] + rPx * 0.2f, p0[0] + rPx * 1.1f, p0[1] + rPx * 0.62f, fillPaint)
                        for (lobe in 0..4) {
                            val ang = bush.seedPhase + lobe * GrovePiTessellationMath.GOLDEN_ANGLE_PI_F
                            val lx = p0[0] + cos(ang) * rPx * 0.42f
                            val ly = p0[1] - sin(ang) * rPx * 0.24f
                            fillPaint.color = when {
                                lobe == 0 -> bush.species.deepFoliageArgb
                                lobe < 3 -> bush.species.midFoliageArgb
                                else -> bush.species.sunlitFoliageArgb
                            }
                            canvas.drawCircle(lx, ly, rPx * (0.64f - lobe * 0.05f), fillPaint)
                        }
                    }
                }
                2 -> {
                    val te = carSim.trackTrees[sl.index]
                    val rootSeg = te.canopySegments.firstOrNull()
                    if (rootSeg != null) {
                        // Sun-projected tree canopy ground shadow!
                        val shX = rootSeg.x0 - (sunX / sunY) * 2.4f
                        val shZ = rootSeg.z0 - (sunZ / sunY) * 2.4f
                        projector(shX, rootSeg.y0 + 0.03f, shZ, p0)
                        if (p0[3] > 0f) {
                            val sr = (1.85f * te.maturityScale * 32f * d * p0[2].coerceIn(0.04f, 3.2f)).coerceIn(4f * d, 72f * d)
                            fillPaint.shader = null
                            fillPaint.color = 0x3A061214
                            canvas.drawOval(p0[0] - sr, p0[1] - sr * 0.42f, p0[0] + sr, p0[1] + sr * 0.42f, fillPaint)
                        }
                    }
                    GroveBotanicalAndTopographyArtist.drawSplitAndSlipBotanicalTree(
                        canvas = canvas,
                        te = te,
                        solar = gSim.solarTracker,
                        season = gSim.microEcology.currentSeason,
                        dimMode = GroveDimensionalModelMode.DIM_3D_VOLUMETRIC,
                        cameraMode = if (carSim.cameraMode == TrackCameraMode.TOP_MAP) GroveCameraMode.TOP_DOWN_ORTHO else GroveCameraMode.THIRD_PERSON,
                        cameraZoom = carSim.cameraZoom,
                        texMip = if (sl.depthM < 32f) 0 else 1,
                        mipEnabled = gSim.resolutionHierarchy.mipFilteringEnabled,
                        projectFn = projector,
                        p0 = p0,
                        p1 = p1,
                        d = d,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                }
                3 -> drawTriangulated3DSportsCar(canvas, carSim.rivalCar, sunX, sunY, sunZ, d, projector)
                4 -> drawTriangulated3DSportsCar(canvas, carSim.playerCar, sunX, sunY, sunZ, d, projector)
                5 -> drawStartFinishGantry(canvas, d, projector)
            }
        }
    }

    private fun drawStartFinishGantry(canvas: Canvas, d: Float, projector: GroveProjector) {
        val hw = GroveTrackLoopCarSimulation.TRACK_HALF_WIDTH_M + 0.7f
        val base0Y = carSim.trackY[0]
        val lx = carSim.trackX[0] - carSim.normX[0] * hw
        val lz = carSim.trackZ[0] - carSim.normZ[0] * hw
        val rx = carSim.trackX[0] + carSim.normX[0] * hw
        val rz = carSim.trackZ[0] + carSim.normZ[0] * hw

        projector(lx, base0Y, lz, p0)
        projector(lx, base0Y + 4.2f, lz, p1)
        projector(rx, base0Y + 4.2f, rz, p2)
        projector(rx, base0Y, rz, p3)
        if (p0[3] <= 0f || p1[3] <= 0f || p2[3] <= 0f || p3[3] <= 0f) return

        val sc = p0[2].coerceIn(0.08f, 3.0f)
        linePaint.style = Paint.Style.STROKE
        linePaint.color = 0xFF94A3B8.toInt()
        linePaint.strokeWidth = max(1.6f, 3.2f * d * sc)
        canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        canvas.drawLine(p3[0], p3[1], p2[0], p2[1], linePaint)

        // Banner arch across top
        projector(lx, base0Y + 3.45f, lz, p0)
        projector(rx, base0Y + 3.45f, rz, p3)
        if (p0[3] > 0f && p3[3] > 0f) {
            GrovePiTessellationMath.beginTriangleBatch()
            GrovePiTessellationMath.pushTriangulatedQuad(
                p1[0], p1[1], 0xEE0B2730.toInt(),
                p2[0], p2[1], 0xEE0B2730.toInt(),
                p3[0], p3[1], 0xEE144452.toInt(),
                p0[0], p0[1], 0xEE144452.toInt(),
            )
            GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, true, SenviaUiChrome.PRIMARY_CYAN, 1.0f * d, linePaint)
        }
    }

    /**
     * Renders a full 3D Triangulated Sports Car (`Canvas.VertexMode.TRIANGLES`) with sun-projected
     * ground shadow, 3D aerodynamic wedge hood, cabin greenhouse canopy, rear deck, GT rear wing,
     * LED headlights, active crimson brake lights, and 4 rotating & steering 3D pi-cylindrical wheels!
     */
    private fun drawTriangulated3DSportsCar(
        canvas: Canvas,
        car: TrackCarBodyState,
        sunX: Float,
        sunY: Float,
        sunZ: Float,
        d: Float,
        projector: GroveProjector,
    ) {
        val ch = cos(car.headingRad)
        val sh = sin(car.headingRad)
        val rxAxis = -sh
        val rzAxis = ch

        val cadCar = if (car === carSim.playerCar) {
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                com.senvia.workspace.cad.CadSimHotSwapTarget.DRIVING_SIM,
            )
        } else null
        if (cadCar != null) {
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.drawCompiledAssetIn3DFrame(
                canvas = canvas,
                asset = cadCar,
                worldX = car.x,
                worldY = car.y + 0.72f,
                worldZ = car.z,
                rightX = rxAxis, rightY = 0f, rightZ = rzAxis,
                upX = 0f, upY = 1f, upZ = 0f,
                fwdX = ch, fwdY = 0f, fwdZ = sh,
                renderScaleOverride = cadCar.scaleMeters.coerceIn(2.2f, 6.4f) * 0.52f,
                lightDirX = sunX, lightDirY = sunY, lightDirZ = sunZ,
                fillPaint = fillPaint,
                linePaint = linePaint,
            ) { wx, wy, wz, out ->
                projector(wx, wy, wz, out)
                out[3] > 0.25f
            }
            return
        }
        when (car.vehicleArchetype) {
            DrivingVehicleArchetype.OFFROAD_TROPHY_TRUCK -> {
                drawTriangulated3DOffroadTruck(canvas, car, sunX, sunY, sunZ, d, projector)
                return
            }
            DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE -> {
                drawTriangulated3DMotocrossBike(canvas, car, sunX, sunY, sunZ, d, projector)
                return
            }
            DrivingVehicleArchetype.GT_SPORTS_CAR -> Unit
        }
        val cr = cos(car.bodyRollRad)
        val sr = sin(car.bodyRollRad)
        val cp = cos(car.bodyPitchRad)
        val sp = sin(car.bodyPitchRad)

        fun carLocalToWorld(lx: Float, ly: Float, lz: Float, outXYZ: FloatArray) {
            // lx = forward, ly = up, lz = right
            val yRolled = ly * cr - lz * sr
            val zRolled = ly * sr + lz * cr
            val xPitched = lx * cp + yRolled * sp
            val yPitched = -lx * sp + yRolled * cp
            outXYZ[0] = car.x + ch * xPitched + rxAxis * zRolled
            outXYZ[1] = car.y + yPitched
            outXYZ[2] = car.z + sh * xPitched + rzAxis * zRolled
        }

        // 1) Sun-projected 3D directional ground shadow polygon (uses sun vector like GroveShadowProjectionEngine!)
        val wTmp = FloatArray(3)
        val shOffX = -(sunX / sunY.coerceAtLeast(0.28f)) * 0.42f
        val shOffZ = -(sunZ / sunY.coerceAtLeast(0.28f)) * 0.42f
        carLocalToWorld(2.22f, 0.04f, -0.96f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p0)
        carLocalToWorld(2.22f, 0.04f, 0.96f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p1)
        carLocalToWorld(-2.22f, 0.04f, 0.98f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p2)
        carLocalToWorld(-2.22f, 0.04f, -0.98f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p3)
        if (p0[3] > 0f && p1[3] > 0f && p2[3] > 0f && p3[3] > 0f) {
            GrovePiTessellationMath.beginTriangleBatch()
            val shCol = 0x70040B0E
            GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], shCol, p1[0], p1[1], shCol, p2[0], p2[1], shCol, p3[0], p3[1], shCol)
            GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
        }

        // 2) 4 Rotating & Front-Steering 3D pi-Cylindrical Wheels!
        val wheelCoords = arrayOf(
            floatArrayOf(1.34f, 0.33f, -0.88f, 1f),  // Front-Left (steers)
            floatArrayOf(1.34f, 0.33f, 0.88f, 1f),   // Front-Right (steers)
            floatArrayOf(-1.30f, 0.34f, -0.90f, 0f), // Rear-Left
            floatArrayOf(-1.30f, 0.34f, 0.90f, 0f),  // Rear-Right
        )
        // Sort wheels farthest-first so near-side wheels draw cleanly
        val wheelOrder = intArrayOf(0, 1, 2, 3)
        val wheelDepths = FloatArray(4)
        for (wi in 0..3) {
            carLocalToWorld(wheelCoords[wi][0], wheelCoords[wi][1], wheelCoords[wi][2], wTmp)
            wheelDepths[wi] = depthOfWorld(wTmp[0], wTmp[1], wTmp[2])
        }
        for (a in 0..2) {
            for (b in a + 1..3) {
                if (wheelDepths[wheelOrder[b]] > wheelDepths[wheelOrder[a]]) {
                    val tmp = wheelOrder[a]; wheelOrder[a] = wheelOrder[b]; wheelOrder[b] = tmp
                }
            }
        }
        // Draw far-side 2 wheels BEFORE chassis body, and near-side 2 wheels AFTER chassis body!
        for (slot in 0..1) {
            val wi = wheelOrder[slot]
            draw3DPiCylindricalWheel(canvas, car, wheelCoords[wi][0], wheelCoords[wi][1], wheelCoords[wi][2], wheelCoords[wi][3] > 0.5f, d, projector)
        }

        // 3) Project 20 Sculpted GT Hypercar Vertices -> Flared Fenders, Coke-Bottle Waist & Teardrop Greenhouse!
        val localVerts = arrayOf(
            floatArrayOf(2.30f, 0.25f, -0.84f),  // 0: Front splitter nose L
            floatArrayOf(2.30f, 0.25f, 0.84f),   // 1: Front splitter nose R
            floatArrayOf(2.14f, 0.50f, -0.92f),  // 2: Flared nose hood crown L
            floatArrayOf(2.14f, 0.50f, 0.92f),   // 3: Flared nose hood crown R
            floatArrayOf(0.86f, 0.72f, -0.86f),  // 4: Pinched cowl / A-pillar L
            floatArrayOf(0.86f, 0.72f, 0.86f),   // 5: Pinched cowl / A-pillar R
            floatArrayOf(0.14f, 1.12f, -0.60f),  // 6: Crowned teardrop roof front L
            floatArrayOf(0.14f, 1.12f, 0.60f),   // 7: Crowned teardrop roof front R
            floatArrayOf(-0.76f, 1.09f, -0.58f), // 8: Roof rear L
            floatArrayOf(-0.76f, 1.09f, 0.58f),  // 9: Roof rear R
            floatArrayOf(-1.58f, 0.86f, -0.96f), // 10: Muscular rear haunch crest L
            floatArrayOf(-1.58f, 0.86f, 0.96f),  // 11: Muscular rear haunch crest R
            floatArrayOf(-2.22f, 0.78f, -0.88f), // 12: Kammback tail upper L
            floatArrayOf(-2.22f, 0.78f, 0.88f),  // 13: Kammback tail upper R
            floatArrayOf(-2.24f, 0.28f, -0.88f), // 14: Venturi diffuser corner L
            floatArrayOf(-2.24f, 0.28f, 0.88f),  // 15: Venturi diffuser corner R
            floatArrayOf(0.82f, 0.22f, -0.84f),  // 16: Coke-bottle rocker waist front L
            floatArrayOf(0.82f, 0.22f, 0.84f),   // 17: Coke-bottle rocker waist front R
            floatArrayOf(-1.56f, 0.25f, -0.98f), // 18: Flared rear sill L
            floatArrayOf(-1.56f, 0.25f, 0.98f),  // 19: Flared rear sill R
        )

        for (vi in localVerts.indices) {
            carLocalToWorld(localVerts[vi][0], localVerts[vi][1], localVerts[vi][2], wTmp)
            projector(wTmp[0], wTmp[1], wTmp[2], p0)
            if (p0[3] <= 0f) return
            carVertsScreen[vi * 4] = p0[0]
            carVertsScreen[vi * 4 + 1] = p0[1]
            carVertsScreen[vi * 4 + 2] = p0[2]
            carVertsScreen[vi * 4 + 3] = p0[3]
        }

        val topLit = GrovePiTessellationMath.scaleColorRgb(car.primaryBodyArgb, (0.72f + 0.44f * sunY), 255)
        val hoodLit = GrovePiTessellationMath.scaleColorRgb(car.primaryBodyArgb, (0.64f + 0.38f * sunY), 255)
        val leftSideDot = (rxAxis * (-1f) * sunX + rzAxis * (-1f) * sunZ).coerceIn(-0.4f, 1.0f)
        val rightSideDot = (-leftSideDot).coerceIn(-0.4f, 1.0f)
        val sideLeftCol = GrovePiTessellationMath.scaleColorRgb(car.primaryBodyArgb, 0.48f + 0.46f * leftSideDot.coerceAtLeast(0f), 255)
        val sideRightCol = GrovePiTessellationMath.scaleColorRgb(car.primaryBodyArgb, 0.48f + 0.46f * rightSideDot.coerceAtLeast(0f), 255)
        val glassCol = 0xEE0F2330.toInt()
        val glassSunCol = 0xEE2B5B75.toInt()
        val tailPanelCol = 0xFF10171E.toInt()

        val camRelX = (carSim.camEyeX - car.x) * ch + (carSim.camEyeZ - car.z) * sh
        val camRelLat = (carSim.camEyeX - car.x) * rxAxis + (carSim.camEyeZ - car.z) * rzAxis

        fun pushCarQuad(i0: Int, i1: Int, i2: Int, i3: Int, cA: Int, cB: Int) {
            GrovePiTessellationMath.pushTriangulatedQuad(
                carVertsScreen[i0 * 4], carVertsScreen[i0 * 4 + 1], cA,
                carVertsScreen[i1 * 4], carVertsScreen[i1 * 4 + 1], cA,
                carVertsScreen[i2 * 4], carVertsScreen[i2 * 4 + 1], cB,
                carVertsScreen[i3 * 4], carVertsScreen[i3 * 4 + 1], cB,
            )
        }

        GrovePiTessellationMath.beginTriangleBatch()
        if (camRelLat >= 0f) {
            pushCarQuad(0, 2, 4, 16, sideLeftCol, sideLeftCol)
            pushCarQuad(16, 4, 10, 18, sideLeftCol, sideLeftCol)
            pushCarQuad(4, 6, 8, 10, glassCol, glassSunCol)
            pushCarQuad(18, 10, 12, 14, sideLeftCol, tailPanelCol)
        } else {
            pushCarQuad(1, 3, 5, 17, sideRightCol, sideRightCol)
            pushCarQuad(17, 5, 11, 19, sideRightCol, sideRightCol)
            pushCarQuad(5, 7, 9, 11, glassCol, glassSunCol)
            pushCarQuad(19, 11, 13, 15, sideRightCol, tailPanelCol)
        }
        if (camRelX >= 0f) {
            pushCarQuad(12, 13, 15, 14, tailPanelCol, 0xFF0A0F14.toInt())
        } else {
            pushCarQuad(0, 1, 3, 2, 0xFF16222A.toInt(), hoodLit)
        }
        pushCarQuad(2, 3, 5, 4, hoodLit, topLit)
        pushCarQuad(4, 5, 7, 6, glassCol, glassSunCol)
        pushCarQuad(6, 7, 9, 8, topLit, topLit)
        pushCarQuad(8, 9, 11, 10, glassSunCol, glassCol)
        pushCarQuad(10, 11, 13, 12, hoodLit, topLit)
        if (camRelLat >= 0f) {
            pushCarQuad(1, 3, 5, 17, sideRightCol, sideRightCol)
            pushCarQuad(17, 5, 11, 19, sideRightCol, sideRightCol)
            pushCarQuad(5, 7, 9, 11, glassCol, glassSunCol)
            pushCarQuad(19, 11, 13, 15, sideRightCol, tailPanelCol)
        } else {
            pushCarQuad(0, 2, 4, 16, sideLeftCol, sideLeftCol)
            pushCarQuad(16, 4, 10, 18, sideLeftCol, sideLeftCol)
            pushCarQuad(4, 6, 8, 10, glassCol, glassSunCol)
            pushCarQuad(18, 10, 12, 14, sideLeftCol, tailPanelCol)
        }
        if (camRelX >= 0f) {
            pushCarQuad(0, 1, 3, 2, 0xFF16222A.toInt(), hoodLit)
        } else {
            pushCarQuad(12, 13, 15, 14, tailPanelCol, 0xFF0A0F14.toInt())
        }
        GrovePiTessellationMath.flushTriangleBatch(
            canvas,
            fillPaint,
            true,
            if (carSim.showPiTessellationWire) car.accentTrimArgb else Color.argb(80, 14, 28, 36),
            (if (carSim.showPiTessellationWire) 1.05f else 0.72f) * d,
            linePaint,
        )

        // Near-side 2 rotating/steering 3D pi-cylindrical wheels!
        for (slot in 2..3) {
            val wi = wheelOrder[slot]
            draw3DPiCylindricalWheel(canvas, car, wheelCoords[wi][0], wheelCoords[wi][1], wheelCoords[wi][2], wheelCoords[wi][3] > 0.5f, d, projector)
        }

        // Sculpted Carbon Aero Splitter + Dive Canards, NACA Hood Duct, GT Swan-Neck Wing + Endplates & Brake Calipers!
        GrovePiTessellationMath.beginTriangleBatch()
        // 1) Extended Front Carbon Aero Splitter Chin Lip + Twin Side Dive-Plane Canards
        carLocalToWorld(2.42f, 0.19f, -0.96f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
        carLocalToWorld(2.42f, 0.19f, 0.96f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
        carLocalToWorld(2.06f, 0.21f, 0.98f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p2)
        carLocalToWorld(2.06f, 0.21f, -0.98f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p3)
        if (p0[3] > 0f && p1[3] > 0f && p2[3] > 0f && p3[3] > 0f) {
            GrovePiTessellationMath.pushTriangulatedQuad(
                p0[0], p0[1], 0xFF0E141B.toInt(),
                p1[0], p1[1], 0xFF0E141B.toInt(),
                p2[0], p2[1], car.accentTrimArgb,
                p3[0], p3[1], car.accentTrimArgb,
            )
        }
        // Central Sunken Hood NACA Extractor Vent
        carLocalToWorld(1.74f, 0.56f, -0.28f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
        carLocalToWorld(1.74f, 0.56f, 0.28f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
        carLocalToWorld(1.22f, 0.66f, 0.34f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p2)
        carLocalToWorld(1.22f, 0.66f, -0.34f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p3)
        if (p0[3] > 0f && p1[3] > 0f && p2[3] > 0f && p3[3] > 0f) {
            GrovePiTessellationMath.pushTriangulatedQuad(
                p0[0], p0[1], 0xFF090D12.toInt(),
                p1[0], p1[1], 0xFF090D12.toInt(),
                p2[0], p2[1], 0xFF1E293B.toInt(),
                p3[0], p3[1], 0xFF1E293B.toInt(),
            )
        }
        // 2) Cambered Carbon GT Rear Wing + Wingtip Aero Endplates
        carLocalToWorld(-2.14f, 1.12f, -1.00f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
        carLocalToWorld(-2.14f, 1.12f, 1.00f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
        carLocalToWorld(-1.82f, 1.04f, 1.00f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p2)
        carLocalToWorld(-1.82f, 1.04f, -1.00f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p3)
        if (p0[3] > 0f && p1[3] > 0f && p2[3] > 0f && p3[3] > 0f) {
            GrovePiTessellationMath.pushTriangulatedQuad(
                p0[0], p0[1], 0xFF111820.toInt(),
                p1[0], p1[1], 0xFF111820.toInt(),
                p2[0], p2[1], car.accentTrimArgb,
                p3[0], p3[1], car.accentTrimArgb,
            )
        }
        for (epSign in floatArrayOf(-1f, 1f)) {
            val epZ = epSign * 1.01f
            carLocalToWorld(-1.76f, 0.94f, epZ, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
            carLocalToWorld(-2.18f, 0.94f, epZ, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
            carLocalToWorld(-2.18f, 1.18f, epZ, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p2)
            carLocalToWorld(-1.76f, 1.14f, epZ, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p3)
            if (p0[3] > 0f && p1[3] > 0f && p2[3] > 0f && p3[3] > 0f) {
                GrovePiTessellationMath.pushTriangulatedQuad(
                    p0[0], p0[1], car.primaryBodyArgb,
                    p1[0], p1[1], 0xFF0F172A.toInt(),
                    p2[0], p2[1], car.accentTrimArgb,
                    p3[0], p3[1], car.primaryBodyArgb,
                )
            }
        }
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        // Crisp A-Pillars, C-Pillars, Swan-Neck Wing Uprights, Side-Pod Scoop Ribs & Aero Mirrors!
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        linePaint.color = 0xDD0F1820.toInt()
        linePaint.strokeWidth = max(1.1f, 1.55f * d)
        for ((vA, vB) in arrayOf(4 to 6, 5 to 7, 8 to 10, 9 to 11)) {
            if (carVertsScreen[vA * 4 + 3] > 0f && carVertsScreen[vB * 4 + 3] > 0f) {
                canvas.drawLine(carVertsScreen[vA * 4], carVertsScreen[vA * 4 + 1], carVertsScreen[vB * 4], carVertsScreen[vB * 4 + 1], linePaint)
            }
        }
        for (pylonZ in floatArrayOf(-0.44f, 0.44f)) {
            carLocalToWorld(-1.90f, 0.78f, pylonZ, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
            carLocalToWorld(-1.98f, 1.09f, pylonZ, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
            if (p0[3] > 0f && p1[3] > 0f) {
                linePaint.color = 0xEE18222B.toInt()
                linePaint.strokeWidth = max(1.0f, 1.6f * d)
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            }
        }
        for (mirSign in floatArrayOf(-1f, 1f)) {
            carLocalToWorld(0.68f, 0.78f, mirSign * 0.86f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
            carLocalToWorld(0.62f, 0.84f, mirSign * 1.04f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
            if (p0[3] > 0f && p1[3] > 0f) {
                linePaint.color = car.primaryBodyArgb
                linePaint.strokeWidth = max(1.2f, 2.3f * d)
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            }
            // Flared wheel-arch shadow accent lines & glowing brake calipers
            carLocalToWorld(1.34f, 0.38f, mirSign * 0.94f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
            if (p0[3] > 0.3f) {
                fillPaint.color = if (car.brake01 > 0.1f) 0xFFFF1744.toInt() else 0xFFDC2626.toInt()
                canvas.drawCircle(p0[0], p0[1], (1.8f * d).coerceAtLeast(2.2f), fillPaint)
            }
        }

        if (camRelX <= 1.2f) {
            val braking = car.brake01 > 0.04f
            val tailLx = carVertsScreen[12 * 4]; val tailLy = carVertsScreen[12 * 4 + 1]
            val tailRx = carVertsScreen[13 * 4]; val tailRxY = carVertsScreen[13 * 4 + 1]
            // Dark recessed carbon housing backing + vivid LED brake lenses & bloom
            linePaint.color = 0xFF0A0D14.toInt()
            linePaint.strokeWidth = 4.2f * d
            canvas.drawLine(tailLx, tailLy + 1.5f * d, tailRx, tailRxY + 1.5f * d, linePaint)
            val bLx = tailLx * 0.90f + tailRx * 0.10f; val bLy = tailLy * 0.90f + tailRxY * 0.10f
            val bL2x = tailLx * 0.62f + tailRx * 0.38f; val bL2y = tailLy * 0.62f + tailRxY * 0.38f
            val bRx = tailLx * 0.10f + tailRx * 0.90f; val bRy = tailLy * 0.10f + tailRxY * 0.90f
            val bR2x = tailLx * 0.38f + tailRx * 0.62f; val bR2y = tailLy * 0.38f + tailRxY * 0.62f
            if (braking) {
                linePaint.color = 0x66FF1E1E
                linePaint.strokeWidth = 8.5f * d
                canvas.drawLine(bLx, bLy + 1.5f * d, bL2x, bL2y + 1.5f * d, linePaint)
                canvas.drawLine(bR2x, bR2y + 1.5f * d, bRx, bRy + 1.5f * d, linePaint)
            }
            linePaint.color = if (braking) 0xFFFF1E1E.toInt() else 0xFF5C0F14.toInt()
            linePaint.strokeWidth = (if (braking) 3.6f else 1.8f) * d
            canvas.drawLine(bLx, bLy + 1.5f * d, bL2x, bL2y + 1.5f * d, linePaint)
            canvas.drawLine(bR2x, bR2y + 1.5f * d, bRx, bRy + 1.5f * d, linePaint)
            if (braking) {
                linePaint.color = 0xFFFFB2B2.toInt()
                linePaint.strokeWidth = 1.6f * d
                canvas.drawLine(bLx, bLy + 1.5f * d, bL2x, bL2y + 1.5f * d, linePaint)
                canvas.drawLine(bR2x, bR2y + 1.5f * d, bRx, bRy + 1.5f * d, linePaint)
            }

            linePaint.color = 0xFF0A0F14.toInt()
            linePaint.strokeWidth = 1.8f * d
            for (dfZ in floatArrayOf(-0.62f, -0.31f, 0.0f, 0.31f, 0.62f)) {
                carLocalToWorld(-2.24f, 0.16f, dfZ, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
                carLocalToWorld(-2.26f, 0.34f, dfZ, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
                if (p0[3] > 0.3f && p1[3] > 0.3f) {
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                }
            }

            // Quad Titanium Rear Exhaust Pipes
            fillPaint.shader = null
            for (exZ in floatArrayOf(-0.54f, -0.38f, 0.38f, 0.54f)) {
                carLocalToWorld(-2.24f, 0.30f, exZ, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
                if (p0[3] > 0.3f) {
                    val er = (0.048f * 32f * d * p0[2].coerceIn(0.2f, 3.0f)).coerceIn(1.2f * d, 4.8f * d)
                    fillPaint.color = 0xFFCBD5E1.toInt()
                    canvas.drawCircle(p0[0], p0[1], er, fillPaint)
                    fillPaint.color = if (car.throttle01 > 0.85f && car.engineRpm > 5400) 0xFFFF9800.toInt() else 0xFF141A1F.toInt()
                    canvas.drawCircle(p0[0], p0[1], er * 0.58f, fillPaint)
                }
            }
        }
        carLocalToWorld(-0.36f, 1.19f, -0.14f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
        carLocalToWorld(-0.36f, 1.19f, 0.14f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
        if (p0[3] > 0.3f && p1[3] > 0.3f) {
            linePaint.color = car.accentTrimArgb
            linePaint.strokeWidth = 2.6f * d
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        }
        if (camRelX >= -1.0f) {
            linePaint.style = Paint.Style.STROKE
            linePaint.color = 0xFFE0F7FA.toInt()
            linePaint.strokeWidth = 2.6f * d
            val fLx = carVertsScreen[2 * 4]; val fLy = carVertsScreen[2 * 4 + 1]
            val fRx = carVertsScreen[3 * 4]; val fRy = carVertsScreen[3 * 4 + 1]
            canvas.drawLine(fLx, fLy, 0.72f * fLx + 0.28f * fRx, 0.72f * fLy + 0.28f * fRy, linePaint)
            canvas.drawLine(fRx, fRy, 0.72f * fRx + 0.28f * fLx, 0.72f * fRy + 0.28f * fLy, linePaint)
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    /**
     * Renders a true Roll/Pitch/Kingpin-Coupled 12-Gon 3D Wheel with Depth-Sorted Tire Tread Quads,
     * Opaque Rubber Sidewall, Ventilated Brake Rotor + Crimson Caliper, and 5-Spoke Forged Alloy Star!
     */
    /** Software 3D+ Lifted 4x4 Baja Offroad Trophy Truck (Stage 135). */
    private fun drawTriangulated3DOffroadTruck(
        canvas: Canvas,
        car: TrackCarBodyState,
        sunX: Float,
        sunY: Float,
        sunZ: Float,
        d: Float,
        projector: GroveProjector,
    ) {
        val ch = cos(car.headingRad); val sh = sin(car.headingRad)
        val rxAxis = -sh; val rzAxis = ch
        val cr = cos(car.bodyRollRad); val sr = sin(car.bodyRollRad)
        val cp = cos(car.bodyPitchRad); val sp = sin(car.bodyPitchRad)
        val wTmp = FloatArray(3)

        fun toW(lx: Float, ly: Float, lz: Float, outXYZ: FloatArray) {
            val yR = ly * cr - lz * sr
            val zR = ly * sr + lz * cr
            val xP = lx * cp + yR * sp
            val yP = -lx * sp + yR * cp
            outXYZ[0] = car.x + ch * xP + rxAxis * zR
            outXYZ[1] = car.y + yP
            outXYZ[2] = car.z + sh * xP + rzAxis * zR
        }

        fun drawBoxFace(lx0: Float, ly0: Float, lz0: Float, lx1: Float, ly1: Float, lz1: Float, lx2: Float, ly2: Float, lz2: Float, lx3: Float, ly3: Float, lz3: Float, col: Int) {
            toW(lx0, ly0, lz0, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
            toW(lx1, ly1, lz1, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
            toW(lx2, ly2, lz2, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p2)
            toW(lx3, ly3, lz3, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p3)
            if (p0[3] > 0.2f && p1[3] > 0.2f && p2[3] > 0.2f && p3[3] > 0.2f) {
                GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], col, p1[0], p1[1], col, p2[0], p2[1], col, p3[0], p3[1], col)
            }
        }

        // Ground shadow
        val shOffX = -(sunX / sunY.coerceAtLeast(0.28f)) * 0.56f
        val shOffZ = -(sunZ / sunY.coerceAtLeast(0.28f)) * 0.56f
        toW(2.45f, 0.04f, -1.16f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p0)
        toW(2.45f, 0.04f, 1.16f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p1)
        toW(-2.35f, 0.04f, 1.16f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p2)
        toW(-2.35f, 0.04f, -1.16f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p3)
        if (p0[3] > 0f && p1[3] > 0f && p2[3] > 0f && p3[3] > 0f) {
            GrovePiTessellationMath.beginTriangleBatch()
            val shCol = 0x76040B0E
            GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], shCol, p1[0], p1[1], shCol, p2[0], p2[1], shCol, p3[0], p3[1], shCol)
            GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
        }

        // Enlarged 4x4 knobby offroad mud tires (`rad = 0.58m, halfWidth = 0.28m`) split around solid Jeep body/underbody depth!
        val wheels = arrayOf(
            floatArrayOf(1.52f, 0.58f, -1.08f, 1f),
            floatArrayOf(1.52f, 0.58f, 1.08f, 1f),
            floatArrayOf(-1.46f, 0.58f, -1.08f, 0f),
            floatArrayOf(-1.46f, 0.58f, 1.08f, 0f),
        )
        toW(0f, 0.85f, 0f, wTmp)
        val carCenterDepth = depthOfWorld(wTmp[0], wTmp[1], wTmp[2])
        val ord = intArrayOf(0, 1, 2, 3)
        val wDep = FloatArray(4) { wi -> toW(wheels[wi][0], wheels[wi][1], wheels[wi][2], wTmp); depthOfWorld(wTmp[0], wTmp[1], wTmp[2]) }
        for (a in 0..2) for (b in a + 1..3) if (wDep[ord[b]] > wDep[ord[a]]) { val t = ord[a]; ord[a] = ord[b]; ord[b] = t }
        for (wi in ord) {
            if (wDep[wi] > carCenterDepth) {
                draw3DPiCylindricalWheel(canvas, car, wheels[wi][0], wheels[wi][1], wheels[wi][2], wheels[wi][3] > 0.5f, d, projector, radOverrideM = 0.58f, halfWidthOverrideM = 0.28f, isKnobbyOffroad = true)
            }
        }

        val bodyMain = if (car.primaryBodyArgb == 0xFF0EA5E9.toInt()) 0xFF0284C7.toInt() else 0xFFDC2626.toInt()
        val bodyDark = GrovePiTessellationMath.scaleColorRgb(bodyMain, 0.58f, 255)
        val bodyHi = GrovePiTessellationMath.scaleColorRgb(bodyMain, 1.18f, 255)
        val armor = 0xFF1F2937.toInt()
        val chassisSteel = 0xFF111827.toInt()
        val skidAlloy = 0xFF64748B.toInt()
        val glass = 0xFF1E3A5F.toInt()

        GrovePiTessellationMath.beginTriangleBatch()
        // SOLID OPAQUE 3D UNDERBODY & DRIVETRAIN (zero see-through chassis from underneath or low rear angles!)
        // Full steel belly pan / cabin & bed floor underside (both faces)
        drawBoxFace(-2.12f, 0.68f, -0.96f, 2.12f, 0.68f, -0.96f, 2.12f, 0.68f, 0.96f, -2.12f, 0.68f, 0.96f, chassisSteel)
        drawBoxFace(-2.12f, 0.66f, 0.96f, 2.12f, 0.66f, 0.96f, 2.12f, 0.66f, -0.96f, -2.12f, 0.66f, -0.96f, chassisSteel)
        // Twin longitudinal ladder-frame rails (`z = -0.58 / +0.58`)
        for (railS in floatArrayOf(-0.58f, 0.58f)) {
            drawBoxFace(-2.06f, 0.54f, railS - 0.08f, 2.08f, 0.54f, railS - 0.08f, 2.08f, 0.68f, railS - 0.08f, -2.06f, 0.68f, railS - 0.08f, armor)
            drawBoxFace(2.08f, 0.54f, railS + 0.08f, -2.06f, 0.54f, railS + 0.08f, -2.06f, 0.68f, railS + 0.08f, 2.08f, 0.68f, railS + 0.08f, armor)
            drawBoxFace(-2.06f, 0.54f, railS - 0.08f, -2.06f, 0.54f, railS + 0.08f, 2.08f, 0.54f, railS + 0.08f, 2.08f, 0.54f, railS - 0.08f, chassisSteel)
        }
        // Angled front alloy skid plate & rear lower bash plate
        drawBoxFace(2.38f, 0.66f, -0.66f, 2.38f, 0.66f, 0.66f, 1.48f, 0.50f, 0.66f, 1.48f, 0.50f, -0.66f, skidAlloy)
        drawBoxFace(-2.14f, 0.72f, 0.78f, -2.14f, 0.72f, -0.78f, -1.52f, 0.52f, -0.78f, -1.52f, 0.52f, 0.78f, armor)
        // Front & rear solid live axles + central differential pumpkins + inner wheel-well liners
        for (axX in floatArrayOf(1.52f, -1.46f)) {
            drawBoxFace(axX - 0.09f, 0.50f, -0.96f, axX + 0.09f, 0.50f, -0.96f, axX + 0.09f, 0.62f, -0.96f, axX - 0.09f, 0.62f, -0.96f, armor)
            drawBoxFace(axX + 0.09f, 0.50f, 0.96f, axX - 0.09f, 0.50f, 0.96f, axX - 0.09f, 0.62f, 0.96f, axX + 0.09f, 0.62f, 0.96f, armor)
            drawBoxFace(axX - 0.09f, 0.50f, -0.96f, axX - 0.09f, 0.50f, 0.96f, axX + 0.09f, 0.50f, 0.96f, axX + 0.09f, 0.50f, -0.96f, chassisSteel)
            drawBoxFace(axX - 0.22f, 0.44f, -0.22f, axX + 0.22f, 0.44f, -0.22f, axX + 0.22f, 0.68f, 0.22f, axX - 0.22f, 0.68f, 0.22f, armor)
            drawBoxFace(axX - 0.48f, 0.68f, -0.96f, axX + 0.48f, 0.68f, -0.96f, axX + 0.48f, 1.12f, -0.82f, axX - 0.48f, 1.12f, -0.82f, chassisSteel)
            drawBoxFace(axX + 0.48f, 0.68f, 0.96f, axX - 0.48f, 0.68f, 0.96f, axX - 0.48f, 1.12f, 0.82f, axX + 0.48f, 1.12f, 0.82f, chassisSteel)
        }
        // Jeep Upper Bodywork (raised slightly to clear 0.58m oversized tires)
        drawBoxFace(2.38f, 0.58f, -0.80f, 2.38f, 0.58f, 0.80f, 2.02f, 0.94f, 0.86f, 2.02f, 0.94f, -0.86f, armor)
        drawBoxFace(2.16f, 1.24f, -0.96f, 2.16f, 1.24f, 0.96f, 0.86f, 1.34f, 0.98f, 0.86f, 1.34f, -0.98f, bodyHi)
        drawBoxFace(2.16f, 0.72f, -1.04f, 2.16f, 1.24f, -0.98f, -2.14f, 1.28f, -1.00f, -2.14f, 0.74f, -1.04f, bodyDark)
        drawBoxFace(2.16f, 1.24f, 0.98f, 2.16f, 0.72f, 1.04f, -2.14f, 0.74f, 1.04f, -2.14f, 1.28f, 1.00f, bodyMain)
        drawBoxFace(0.86f, 1.34f, -0.88f, 0.86f, 1.34f, 0.88f, 0.28f, 1.98f, 0.82f, 0.28f, 1.98f, -0.82f, glass)
        drawBoxFace(0.28f, 1.98f, -0.82f, 0.28f, 1.98f, 0.82f, -0.68f, 1.98f, 0.82f, -0.68f, 1.98f, -0.82f, bodyHi)
        drawBoxFace(0.82f, 1.34f, -0.92f, 0.28f, 1.98f, -0.82f, -0.68f, 1.98f, -0.82f, -0.68f, 1.34f, -0.92f, glass)
        drawBoxFace(0.28f, 1.98f, 0.82f, 0.82f, 1.34f, 0.92f, -0.68f, 1.34f, 0.92f, -0.68f, 1.98f, 0.82f, glass)
        drawBoxFace(-0.68f, 1.02f, -0.84f, -0.68f, 1.02f, 0.84f, -2.08f, 1.02f, 0.84f, -2.08f, 1.02f, -0.84f, chassisSteel)
        drawBoxFace(-2.14f, 1.28f, -1.00f, -2.14f, 1.28f, 1.00f, -2.14f, 0.74f, 1.00f, -2.14f, 0.74f, -1.00f, bodyDark)
        drawBoxFace(2.16f, 1.24f, -0.92f, 2.16f, 0.76f, -0.92f, 2.16f, 0.76f, 0.92f, 2.16f, 1.24f, 0.92f, armor)
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        // Draw near-side oversized knobby tires cleanly in front of chassis underbody
        for (wi in ord) {
            if (wDep[wi] <= carCenterDepth) {
                draw3DPiCylindricalWheel(canvas, car, wheels[wi][0], wheels[wi][1], wheels[wi][2], wheels[wi][3] > 0.5f, d, projector, radOverrideM = 0.58f, halfWidthOverrideM = 0.28f, isKnobbyOffroad = true)
            }
        }

        linePaint.style = Paint.Style.STROKE
        linePaint.color = 0xFFCBD5E1.toInt()
        linePaint.strokeWidth = (2.6f * d).coerceAtLeast(2.0f)
        for (s in floatArrayOf(-0.78f, 0.78f)) {
            toW(-0.66f, 1.86f, s, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
            toW(-1.86f, 1.18f, s, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
            if (p0[3] > 0.2f && p1[3] > 0.2f) canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        }
        toW(0.28f, 1.94f, -0.64f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
        toW(0.28f, 1.94f, 0.64f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
        if (p0[3] > 0.2f && p1[3] > 0.2f) {
            linePaint.color = 0xFFFEF08A.toInt()
            linePaint.strokeWidth = (3.4f * d).coerceAtLeast(2.4f)
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        }
        toW(-1.42f, 1.14f, 0f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
        if (p0[3] > 0.2f) {
            fillPaint.color = 0xFF151A1E.toInt()
            val srPx = (0.34f * 38f * d * p0[2].coerceIn(0.2f, 2.8f)).coerceIn(4f * d, 20f * d)
            canvas.drawCircle(p0[0], p0[1], srPx, fillPaint)
            fillPaint.color = 0xFF64748B.toInt()
            canvas.drawCircle(p0[0], p0[1], srPx * 0.45f, fillPaint)
        }
    }

    /** Software 3D+ MX-450 Motocross Dirt Bike + Leaning Helmeted Rider (Stage 135). */
    private fun drawTriangulated3DMotocrossBike(
        canvas: Canvas,
        car: TrackCarBodyState,
        sunX: Float,
        sunY: Float,
        sunZ: Float,
        d: Float,
        projector: GroveProjector,
    ) {
        val ch = cos(car.headingRad); val sh = sin(car.headingRad)
        val rxAxis = -sh; val rzAxis = ch
        val cr = cos(car.bodyRollRad); val sr = sin(car.bodyRollRad)
        val cp = cos(car.bodyPitchRad); val sp = sin(car.bodyPitchRad)
        val wTmp = FloatArray(3)

        fun toW(lx: Float, ly: Float, lz: Float, outXYZ: FloatArray) {
            val yR = ly * cr - lz * sr
            val zR = ly * sr + lz * cr
            val xP = lx * cp + yR * sp
            val yP = -lx * sp + yR * cp
            outXYZ[0] = car.x + ch * xP + rxAxis * zR
            outXYZ[1] = car.y + yP
            outXYZ[2] = car.z + sh * xP + rzAxis * zR
        }

        val shOffX = -(sunX / sunY.coerceAtLeast(0.28f)) * 0.44f
        val shOffZ = -(sunZ / sunY.coerceAtLeast(0.28f)) * 0.44f
        toW(1.12f, 0.04f, -0.34f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p0)
        toW(1.12f, 0.04f, 0.34f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p1)
        toW(-1.12f, 0.04f, 0.34f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p2)
        toW(-1.12f, 0.04f, -0.34f, wTmp); projector(wTmp[0] + shOffX, car.y + 0.03f, wTmp[2] + shOffZ, p3)
        if (p0[3] > 0f && p1[3] > 0f && p2[3] > 0f && p3[3] > 0f) {
            GrovePiTessellationMath.beginTriangleBatch()
            GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], 0x70040B0E, p1[0], p1[1], 0x70040B0E, p2[0], p2[1], 0x70040B0E, p3[0], p3[1], 0x70040B0E)
            GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
        }

        draw3DPiCylindricalWheel(canvas, car, -0.78f, 0.36f, 0f, false, d, projector, radOverrideM = 0.36f, halfWidthOverrideM = 0.13f, isKnobbyOffroad = true)
        draw3DPiCylindricalWheel(canvas, car, 0.82f, 0.38f, 0f, true, d, projector, radOverrideM = 0.38f, halfWidthOverrideM = 0.11f, isKnobbyOffroad = true)

        val fairingCol = if (car.primaryBodyArgb == 0xFF0EA5E9.toInt()) 0xFF06B6D4.toInt() else 0xFFF97316.toInt()
        val accentCol = car.accentTrimArgb

        fun seg(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, col: Int, widthDp: Float) {
            toW(x0, y0, z0, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
            toW(x1, y1, z1, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
            if (p0[3] > 0.2f && p1[3] > 0.2f) {
                linePaint.style = Paint.Style.STROKE
                linePaint.strokeCap = Paint.Cap.ROUND
                linePaint.color = col
                linePaint.strokeWidth = (widthDp * d).coerceAtLeast(2.2f)
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            }
        }
        fun quad(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float, x3: Float, y3: Float, z3: Float, col: Int) {
            toW(x0, y0, z0, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
            toW(x1, y1, z1, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p1)
            toW(x2, y2, z2, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p2)
            toW(x3, y3, z3, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p3)
            if (p0[3] > 0.2f && p1[3] > 0.2f && p2[3] > 0.2f && p3[3] > 0.2f) {
                GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], col, p1[0], p1[1], col, p2[0], p2[1], col, p3[0], p3[1], col)
            }
        }

        // Solid 3D fairing body, rear fender, twin side number plates & radiator shrouds (unmistakable in CHASE_3D!)
        GrovePiTessellationMath.beginTriangleBatch()
        quad(-0.58f, 0.96f, -0.18f, -0.58f, 0.96f, 0.18f, -1.12f, 1.08f, 0.10f, -1.12f, 1.08f, -0.10f, fairingCol)
        quad(0.42f, 1.04f, -0.22f, 0.42f, 1.04f, 0.22f, -0.60f, 0.96f, 0.18f, -0.60f, 0.96f, -0.18f, 0xFF0F172A.toInt())
        for (s in floatArrayOf(-1f, 1f)) {
            quad(-0.18f, 0.98f, s * 0.22f, -0.82f, 0.92f, s * 0.18f, -0.80f, 0.68f, s * 0.18f, -0.18f, 0.72f, s * 0.20f, 0xFFF8FAFC.toInt())
            quad(0.48f, 1.04f, s * 0.24f, 0.04f, 0.98f, s * 0.21f, 0.06f, 0.66f, s * 0.18f, 0.44f, 0.72f, s * 0.20f, fairingCol)
        }
        // Rider solid jersey backplate/torso facing Chase camera
        quad(-0.24f, 1.04f, -0.28f, -0.24f, 1.04f, 0.28f, 0.06f, 1.60f, 0.25f, 0.06f, 1.60f, -0.25f, fairingCol)
        quad(-0.26f, 1.06f, -0.22f, -0.26f, 1.06f, 0.22f, -0.02f, 1.56f, 0.20f, -0.02f, 1.56f, -0.20f, accentCol)
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        // Frame, swingarm, gold USD forks, high fenders, dual exhaust & wide handlebars
        seg(-0.78f, 0.36f, 0f, -0.10f, 0.56f, 0f, 0xFFCBD5E1.toInt(), 4.4f)
        seg(-0.10f, 0.56f, 0f, 0.44f, 1.00f, 0f, 0xFFE2E8F0.toInt(), 5.0f)
        for (s in floatArrayOf(-0.12f, 0.12f)) {
            seg(0.48f, 1.04f, s, 0.82f, 0.38f, s, 0xFFEAB308.toInt(), 3.8f)
        }
        seg(0.50f, 0.94f, 0f, 1.02f, 0.88f, 0f, fairingCol, 5.4f)
        seg(-0.14f, 0.68f, 0.18f, -0.88f, 0.90f, 0.20f, 0xFF94A3B8.toInt(), 4.2f)
        seg(-0.14f, 0.68f, -0.18f, -0.88f, 0.90f, -0.20f, 0xFF94A3B8.toInt(), 3.6f)
        seg(0.44f, 1.14f, -0.48f, 0.44f, 1.14f, 0.48f, 0xFF1F2937.toInt(), 3.6f)
        seg(0.44f, 1.14f, -0.48f, 0.44f, 1.18f, -0.34f, fairingCol, 4.4f)
        seg(0.44f, 1.14f, 0.48f, 0.44f, 1.18f, 0.34f, fairingCol, 4.4f)

        for (s in floatArrayOf(-0.22f, 0.22f)) {
            seg(-0.08f, 0.48f, s, 0.08f, 0.88f, s * 0.9f, 0xFF0F172A.toInt(), 5.4f)
            seg(0.08f, 0.88f, s * 0.9f, -0.22f, 1.04f, s * 0.65f, 0xFF1E293B.toInt(), 5.6f)
            seg(0.04f, 1.56f, s * 1.15f, 0.44f, 1.14f, s * 1.95f, accentCol, 4.4f)
        }
        toW(0.09f, 1.78f, 0f, wTmp); projector(wTmp[0], wTmp[1], wTmp[2], p0)
        if (p0[3] > 0.2f) {
            val hRad = (0.17f * 38f * d * p0[2].coerceIn(0.2f, 3.0f)).coerceIn(4.5f * d, 19f * d)
            fillPaint.shader = null
            fillPaint.color = 0xFFF8FAFC.toInt()
            canvas.drawCircle(p0[0], p0[1], hRad, fillPaint)
            fillPaint.color = fairingCol
            canvas.drawArc(p0[0] - hRad, p0[1] - hRad, p0[0] + hRad, p0[1] + hRad, 195f, 150f, false, linePaint.apply { color = fairingCol; strokeWidth = (2.6f * d).coerceAtLeast(2f) })
            fillPaint.color = 0xFF0F172A.toInt()
            canvas.drawCircle(p0[0] + hRad * 0.26f, p0[1] - hRad * 0.06f, hRad * 0.42f, fillPaint)
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    private fun draw3DPiCylindricalWheel(
        canvas: Canvas,
        car: TrackCarBodyState,
        lxCenter: Float,
        lyCenter: Float,
        lzCenter: Float,
        isFrontSteered: Boolean,
        d: Float,
        projector: GroveProjector,
        radOverrideM: Float = 0.335f,
        halfWidthOverrideM: Float = 0.148f,
        isKnobbyOffroad: Boolean = false,
    ) {
        val ch = cos(car.headingRad)
        val sh = sin(car.headingRad)
        val rxAxis = -sh
        val rzAxis = ch
        val cr = cos(car.bodyRollRad)
        val sr = sin(car.bodyRollRad)
        val cp = cos(car.bodyPitchRad)
        val sp = sin(car.bodyPitchRad)
        // Note: positive steerAngleRad turns car heading smoothly; steer wheel in car-local frame!
        val steer = if (isFrontSteered) car.steerAngleRad else 0f
        val cs = cos(steer)
        val ss = sin(steer)

        fun wheelPointToWorld(dFwd: Float, dUp: Float, dLat: Float, out3: FloatArray) {
            // 1) Kingpin steering yaw around car-local vertical axis
            val lx = lxCenter + dFwd * cs - dLat * ss
            val ly = lyCenter + dUp
            val lz = lzCenter + dFwd * ss + dLat * cs
            // 2) Full chassis suspension roll & pitch + world heading transform (matches carLocalToWorld 100%!)
            val yRolled = ly * cr - lz * sr
            val zRolled = ly * sr + lz * cr
            val xPitched = lx * cp + yRolled * sp
            val yPitched = -lx * sp + yRolled * cp
            out3[0] = car.x + ch * xPitched + rxAxis * zRolled
            out3[1] = car.y + yPitched
            out3[2] = car.z + sh * xPitched + rzAxis * zRolled
        }

        val radM = radOverrideM
        val halfTireW = halfWidthOverrideM
        val nSides = 12 // Smooth 12-gon pi/6 cylindrical wheel tessellation
        val wPt = FloatArray(3)

        for (k in 0 until nSides) {
            // Negative spin sign so top of tire rotates FORWARD (+dFwd) when car moves forward!
            val th = -car.wheelSpinPhaseRad + k * (GrovePiTessellationMath.TWO_PI_F / nSides.toFloat())
            val rimOffFwd = cos(th) * radM
            val rimOffUp = sin(th) * radM

            wheelPointToWorld(rimOffFwd, rimOffUp, -halfTireW, wPt)
            projector(wPt[0], wPt[1], wPt[2], p0)
            wheelPointToWorld(rimOffFwd, rimOffUp, halfTireW, wPt)
            projector(wPt[0], wPt[1], wPt[2], p1)
            if (p0[3] <= 0.15f || p1[3] <= 0.15f) return

            wheelRimA[k * 2] = p0[0]; wheelRimA[k * 2 + 1] = p0[1]; wheelDepthA[k] = p0[3]
            wheelRimB[k * 2] = p1[0]; wheelRimB[k * 2 + 1] = p1[1]; wheelDepthB[k] = p1[3]
        }

        wheelPointToWorld(0f, 0f, -halfTireW, wPt); projector(wPt[0], wPt[1], wPt[2], p2) // Hub A (-lz)
        wheelPointToWorld(0f, 0f, halfTireW, wPt); projector(wPt[0], wPt[1], wPt[2], p3)  // Hub B (+lz)
        if (p2[3] <= 0.15f || p3[3] <= 0.15f) return

        val hubMeanDepth = 0.5f * (p2[3] + p3[3])
        // Determine which lateral wheel face (`B = +halfTireW` vs `A = -halfTireW`) is closer to the camera!
        val faceBCloser = p3[3] < p2[3]

        // 1) Draw ONLY the visible (front-half / camera-facing) tire tread quads so back treads NEVER flip inside-out!
        GrovePiTessellationMath.beginTriangleBatch()
        for (k in 0 until nSides) {
            val kn = (k + 1) % nSides
            val qDepth = 0.25f * (wheelDepthA[k] + wheelDepthB[k] + wheelDepthB[kn] + wheelDepthA[kn])
            // Cull back-side cylinder quads behind the axle mid-plane unless seen edge-on from front/rear
            if (qDepth > hubMeanDepth + radM * 0.28f) continue
            val treadCol = if (isKnobbyOffroad) {
                if ((k and 1) == 0) 0xFF101316.toInt() else 0xFF3E352D.toInt()
            } else {
                if ((k and 1) == 0) 0xFF151A1E.toInt() else 0xFF232B32.toInt()
            }
            GrovePiTessellationMath.pushTriangulatedQuad(
                wheelRimA[k * 2], wheelRimA[k * 2 + 1], treadCol,
                wheelRimB[k * 2], wheelRimB[k * 2 + 1], treadCol,
                wheelRimB[kn * 2], wheelRimB[kn * 2 + 1], treadCol,
                wheelRimA[kn * 2], wheelRimA[kn * 2 + 1], treadCol,
            )
        }

        // 2) Solid Opaque Rubber Sidewall & Dark Alloy Wheel Barrel on the camera-facing side!
        val rimArr = if (faceBCloser) wheelRimB else wheelRimA
        val hubX = if (faceBCloser) p3[0] else p2[0]
        val hubY = if (faceBCloser) p3[1] else p2[1]
        val isOuterWheelFace = (faceBCloser && lzCenter > 0f) || (!faceBCloser && lzCenter < 0f) || lzCenter == 0f
        val sidewallCol = 0xFF14191D.toInt()
        val barrelCol = if (isOuterWheelFace) 0xFF2C3740.toInt() else 0xFF1B2228.toInt()

        for (k in 0 until nSides) {
            val kn = (k + 1) % nSides
            val rx0 = rimArr[k * 2]; val ry0 = rimArr[k * 2 + 1]
            val rx1 = rimArr[kn * 2]; val ry1 = rimArr[kn * 2 + 1]
            // Outer rubber tire sidewall ring (1.0 -> 0.66 radius) + inner wheel barrel (0.66 -> hub)
            val ix0 = hubX + (rx0 - hubX) * 0.66f
            val iy0 = hubY + (ry0 - hubY) * 0.66f
            val ix1 = hubX + (rx1 - hubX) * 0.66f
            val iy1 = hubY + (ry1 - hubY) * 0.66f
            GrovePiTessellationMath.pushTriangulatedQuad(rx0, ry0, sidewallCol, rx1, ry1, sidewallCol, ix1, iy1, sidewallCol, ix0, iy0, sidewallCol)
            GrovePiTessellationMath.pushTriangle(hubX, hubY, barrelCol, ix0, iy0, barrelCol, ix1, iy1, barrelCol)
        }
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        // 3) Outer Forged 5-Spoke Alloy Rim + Steel Brake Rotor & Crimson Brake Caliper!
        if (isOuterWheelFace) {
            var avgRimR = 0f
            for (k in 0 until nSides) {
                avgRimR += hypot(rimArr[k * 2] - hubX, rimArr[k * 2 + 1] - hubY)
            }
            avgRimR = (avgRimR / nSides.toFloat()) * 0.65f
            if (avgRimR >= 2.2f * d) {
                // Ventilated steel brake disc & red caliper inside alloy spokes
                fillPaint.shader = null
                fillPaint.color = if (car.brake01 > 0.35f) 0xFF8D5B4C.toInt() else 0xFF546E7A.toInt()
                canvas.drawCircle(hubX, hubY, avgRimR * 0.64f, fillPaint)
                fillPaint.color = 0xFFE53935.toInt()
                canvas.drawCircle(hubX - avgRimR * 0.36f, hubY - avgRimR * 0.18f, max(1.2f, avgRimR * 0.24f), fillPaint)

                // Alloy lip ring + rotating spokes (8 wire spokes for MX bike, 5 alloy spokes for car/truck)
                linePaint.style = Paint.Style.STROKE
                linePaint.color = 0xFFCFD8DC.toInt()
                linePaint.strokeWidth = max(0.85f, (if (isKnobbyOffroad) 1.05f else 1.35f) * d)
                val sideLat = if (faceBCloser) halfTireW else -halfTireW
                val spokeCount = if (isKnobbyOffroad && halfWidthOverrideM < 0.1f) 8 else 5
                for (spIdx in 0 until spokeCount) {
                    val spAng = -car.wheelSpinPhaseRad + spIdx * (GrovePiTessellationMath.TWO_PI_F / spokeCount.toFloat())
                    wheelPointToWorld(cos(spAng) * radM * 0.65f, sin(spAng) * radM * 0.65f, sideLat, wPt)
                    projector(wPt[0], wPt[1], wPt[2], p0)
                    if (p0[3] > 0.15f) {
                        canvas.drawLine(hubX, hubY, p0[0], p0[1], linePaint)
                    }
                }
                fillPaint.color = car.accentTrimArgb
                canvas.drawCircle(hubX, hubY, max(1.3f, avgRimR * 0.20f), fillPaint)
            }
        }
    }

    private fun drawSmokeParticles(canvas: Canvas, d: Float, projector: GroveProjector) {
        fillPaint.shader = null
        // Volumetric low-lying Beer-Lambert tire-vapor, wet rain spray & snow roost plumes
        for (sm in carSim.smokePool) {
            if (!sm.active) continue
            projector(sm.x, sm.y, sm.z, p0)
            if (p0[3] <= 0f) continue
            val life = exp(-sm.ageSec * 2.4f).coerceIn(0.04f, 1f)
            val rPx = (sm.radiusM * 38f * d * p0[2].coerceIn(0.05f, 3.0f)).coerceIn(3f * d, 38f * d)
            val coreA = (life * (if (sm.kind == 2) 110f else if (sm.kind == 1) 86f else 68f)).toInt().coerceIn(4, 118)
            val cInner = when (sm.kind) {
                1 -> Color.argb(coreA, 184, 224, 248) // Wet rain water roost mist
                2 -> Color.argb(coreA, 244, 250, 255) // Powder snow / ice crystal spray
                3 -> Color.argb(coreA, 192, 138, 86)  // Motocross offroad dirt dust roost
                else -> Color.argb(coreA, 224, 234, 242)
            }
            val cMid = when (sm.kind) {
                1 -> Color.argb((coreA * 0.45f).toInt(), 150, 206, 240)
                2 -> Color.argb((coreA * 0.52f).toInt(), 220, 238, 252)
                3 -> Color.argb((coreA * 0.48f).toInt(), 156, 108, 64)
                else -> Color.argb((coreA * 0.45f).toInt(), 204, 218, 228)
            }
            fillPaint.shader = android.graphics.RadialGradient(
                p0[0], p0[1], rPx,
                intArrayOf(cInner, cMid, 0x00DCE6EE),
                floatArrayOf(0f, 0.55f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(p0[0], p0[1], rPx, fillPaint)
            fillPaint.shader = null
        }
        // Kinetic collision / curb-scrape spark particles
        linePaint.style = Paint.Style.STROKE
        for (sp in carSim.sparkPool) {
            if (!sp.active) continue
            projector(sp.x, sp.y, sp.z, p0)
            projector(sp.x - sp.vx * 0.035f, sp.y - sp.vy * 0.035f, sp.z - sp.vz * 0.035f, p1)
            if (p0[3] > 0.2f && p1[3] > 0.2f) {
                val a = ((1f - sp.ageSec / 0.48f) * 240f).toInt().coerceIn(20, 245)
                linePaint.color = Color.argb(a, 255, 210, 96)
                linePaint.strokeWidth = 1.8f * d
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                fillPaint.color = Color.argb(a, 255, 248, 210)
                canvas.drawCircle(p0[0], p0[1], 1.6f * d, fillPaint)
            }
        }
    }

    private fun drawCinematicDrivingLightingAndSpeedFx(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        horizonY: Float,
        projector: GroveProjector,
    ) {
        val car = carSim.playerCar
        val solar = carSim.groveSim.solarTracker
        val ch = cos(car.headingRad)
        val sh = sin(car.headingRad)
        val rx = -sh
        val rz = ch

        // 1. Infield Lake Specular Sun Sparkle Glints
        if (solar.sunAboveHorizon && carSim.cameraMode != TrackCameraMode.TOP_MAP) {
            fillPaint.shader = null
            for (k in 0 until 12) {
                val th = k * 0.5236f + carSim.simTimeSec * 0.14f
                val radFrac = 0.25f + 0.58f * ((k * 37 % 10) / 9.0f)
                val gx = carSim.lakeCenterX + cos(th) * carSim.lakeRadiusX * radFrac
                val gz = carSim.lakeCenterZ + sin(th) * carSim.lakeRadiusZ * radFrac
                projector(gx, carSim.lakeSurfaceY + 0.03f, gz, p0)
                if (p0[3] > 1.2f && p0[0] in 4f..(w - 4f) && p0[1] in 4f..(h - 4f)) {
                    val shimmer = sin(carSim.simTimeSec * 4.6f + k * 1.8f)
                    if (shimmer > 0.45f) {
                        val a = (((shimmer - 0.45f) / 0.55f) * 185f).toInt().coerceIn(16, 195)
                        val r = (1.5f * d * (p0[2] / 120f).coerceIn(0.6f, 1.8f))
                        fillPaint.color = Color.argb(a, 255, 248, 212)
                        canvas.drawCircle(p0[0], p0[1], r, fillPaint)
                    }
                }
            }
        }

        // 4. Peripheral High-Speed Radial Motion Streaks (> 105 km/h)
        // (Note: ground-level headlight beams & brake-light asphalt glow are strictly beneath vehicle bodies — skip drawing them post-car!)
        val spdKmh = hypot(car.vxLocalFwd, car.vyLocalLat) * 3.6f
        if (spdKmh > 105f && carSim.cameraMode != TrackCameraMode.TOP_MAP) {
            val spdFrac = ((spdKmh - 105f) / 115f).coerceIn(0f, 1f)
            val cx = w * 0.5f
            val cy = if (horizonY > 0f) horizonY else h * 0.42f
            val maxR = max(w, h) * 0.65f
            val t = carSim.simTimeSec * (3.6f + spdFrac * 4.2f)
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeCap = Paint.Cap.ROUND
            for (k in 0 until 18) {
                val ang = (k / 18.0f) * GrovePiTessellationMath.TWO_PI_F + 0.09f
                val flow = (t + k * 0.19f) % 1.0f
                val r0 = maxR * (0.50f + 0.34f * flow)
                val r1 = r0 + (20f + 36f * spdFrac) * d
                val alpha = (sin(flow * PI.toFloat()) * spdFrac * 98f).toInt().coerceIn(8, 112)
                linePaint.strokeWidth = (1.1f + spdFrac * 0.9f) * d
                linePaint.color = Color.argb(alpha, 214, 244, 255)
                canvas.drawLine(cx + cos(ang) * r0, cy + sin(ang) * r0, cx + cos(ang) * r1, cy + sin(ang) * r1, linePaint)
            }
            linePaint.strokeCap = Paint.Cap.BUTT
        }
    }

    /**
     * Stage 130: Renders Driving Sim slanted rain streaks, swirling snowflakes, Storm Gale
     * 3D forked lightning bolts & ambient storm flash in Software 3D+ viewport.
     */
    private fun drawDrivingWeatherPrecipAndLightningOverlay(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        projector: GroveProjector,
    ) {
        if (carSim.cameraMode == TrackCameraMode.TOP_MAP) return
        val flash = carSim.trackLightningFlash01
        if (flash > 0.03f) {
            fillPaint.shader = null
            fillPaint.color = Color.argb((flash * 74f).roundToInt().coerceIn(6, 82), 210, 236, 255)
            canvas.drawRect(0f, 0f, w, h, fillPaint)
        }
        val boltA = carSim.trackBoltAlpha01
        if (boltA > 0.05f) {
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeCap = Paint.Cap.ROUND
            for (k in 0 until 8) {
                projector(carSim.trackBoltWorldX[k], carSim.trackBoltWorldY[k], carSim.trackBoltWorldZ[k], p0)
                projector(carSim.trackBoltWorldX[k + 1], carSim.trackBoltWorldY[k + 1], carSim.trackBoltWorldZ[k + 1], p1)
                if (p0[3] > 0.5f && p1[3] > 0.5f) {
                    linePaint.color = Color.argb((boltA * 140f).roundToInt().coerceIn(22, 165), 125, 208, 255)
                    linePaint.strokeWidth = 5.2f * d
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                    linePaint.color = Color.argb((boltA * 255f).roundToInt().coerceIn(60, 255), 245, 252, 255)
                    linePaint.strokeWidth = 1.9f * d
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                }
            }
            linePaint.strokeCap = Paint.Cap.BUTT
        }

        val pInt = carSim.trackPrecipIntensity01
        if (pInt <= 0.05f) return
        val t = carSim.simTimeSec
        val count = (28 + pInt * 95f).roundToInt().coerceIn(24, 124)
        val spd = abs(carSim.playerCar.vxLocalFwd)
        if (carSim.trackIsSnowing) {
            fillPaint.shader = null
            for (i in 0 until count) {
                val seed = (i * 2654435761L) and 0x7FFFFFFFL
                val uX = (seed and 0x3FF) / 1023.0f
                val uY = ((seed ushr 10) and 0x3FF) / 1023.0f
                val fall = ((uY + t * (0.24f + 0.18f * pInt + spd * 0.004f)) % 1.0f)
                val drift = ((uX + sin(t * 1.9f + i * 0.67f) * 0.045f + carSim.trackStormGale01 * t * 0.14f) % 1.0f + 1.0f) % 1.0f
                val sx = drift * w
                val sy = fall * h
                val r = (1.5f + ((seed ushr 20) and 3) * 0.65f) * d
                val a = (155 + (pInt * 88f).roundToInt()).coerceIn(110, 245)
                fillPaint.color = Color.argb(a, 242, 248, 255)
                canvas.drawCircle(sx, sy, r, fillPaint)
            }
        } else {
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeWidth = (1.0f + 0.45f * pInt) * d
            val alpha = (92 + (pInt * 115f).roundToInt()).coerceIn(72, 215)
            linePaint.color = Color.argb(alpha, 184, 232, 255)
            val slantX = (-6f - 14f * carSim.trackStormGale01 - (carSim.playerCar.steerAngleRad * 12f)) * d
            val lenY = (14f + 18f * pInt + spd * 0.25f) * d
            for (i in 0 until count) {
                val seed = (i * 2246822519L) and 0x7FFFFFFFL
                val uX = (seed and 0x3FF) / 1023.0f
                val uY = ((seed ushr 10) and 0x3FF) / 1023.0f
                val sx = ((uX + t * (0.14f + 0.22f * carSim.trackStormGale01)) % 1.0f) * w
                val sy = ((uY + t * (1.55f + 0.55f * pInt)) % 1.0f) * h
                canvas.drawLine(sx, sy, sx + slantX, sy + lenY, linePaint)
            }
        }
    }

    private fun drawHudAndTouchControls(canvas: Canvas, w: Float, h: Float, d: Float) {
        val fsHud = com.senvia.workspace.config.SenviaPreferences.fontScale(context)
        val pillH = 29f * d
        val btnW = max(w * 0.25f, 108f * d)
        smallPaint.textSize = 10.6f * d * fsHud
        cleanBtnRect.set(w - btnW - 10f * d, 8f * d, w - 10f * d, 8f * d + pillH)
        fillPaint.shader = null
        fillPaint.color = if (carSim.cleanViewMode) 0xDD1A4D55.toInt() else 0xCC091B22.toInt()
        canvas.drawRoundRect(cleanBtnRect, 8f * d, 8f * d, fillPaint)
        linePaint.style = Paint.Style.STROKE
        linePaint.color = if (carSim.cleanViewMode) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN
        linePaint.strokeWidth = 1.25f * d
        canvas.drawRoundRect(cleanBtnRect, 8f * d, 8f * d, linePaint)
        smallPaint.color = if (carSim.cleanViewMode) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE
        canvas.drawText(
            if (carSim.cleanViewMode) "✦ Labels OFF" else "✦ Labels ON",
            cleanBtnRect.left + 8f * d,
            cleanBtnRect.centerY() + 3.8f * d * fsHud,
            smallPaint,
        )

        // Always-On Telemetry HUD Banner (stays visible even in Clean View, strictly non-overlapping with right controls!)
        run {
            val car = carSim.playerCar
            val imp = SenviaObdEngine.useImperialCached
            val spdVal = if (imp) (car.vxLocalFwd * 2.23694f).roundToInt() else (car.vxLocalFwd * 3.6f).roundToInt()
            val spdUnit = if (imp) "MPH" else "KM/H"
            val bestStr = if (car.bestLapSec > 0.5f) String.format(Locale.US, "BEST %.1fs", car.bestLapSec) else "OUT-LAP"

            hudRect.set(10f * d, 8f * d, min(w - btnW - 20f * d, 344f * d), 64f * d)
            fillPaint.color = 0xC806151A.toInt()
            canvas.drawRoundRect(hudRect, 10f * d, 10f * d, fillPaint)
            linePaint.color = when {
                carSim.trackIceAccum01 >= 0.35f -> 0xFF7DD3FC.toInt()
                carSim.trackHydroplaningFactor01 >= 0.25f -> 0xFFF59E0B.toInt()
                else -> SenviaUiChrome.BORDER_TEAL
            }
            linePaint.strokeWidth = 1.15f * d
            canvas.drawRoundRect(hudRect, 10f * d, 10f * d, linePaint)

            hudPaint.color = SenviaUiChrome.ACCENT_GOLD
            val gearBadge = if (car.reverseEngaged || car.vxLocalFwd < -0.25f) "R" else "G${car.gearIndex}"
            val line1 = String.format(
                Locale.US,
                "%d %s • %d RPM • %s • LAP %d (%.1fs • %s)",
                abs(spdVal), spdUnit, car.engineRpm, gearBadge, car.lapCount, car.currentLapSec, bestStr,
            )
            com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, line1, hudRect.left + 9f * d, hudRect.top + 17f * d, hudPaint, hudRect.width() - 18f * d)

            smallPaint.color = SenviaUiChrome.PRIMARY_CYAN
            val drvTag = if (carSim.driveModeAutoAi) "🤖 APEX AI" else "🕹 MANUAL"
            val line2 = String.format(
                Locale.US,
                "%s • %.2fG • %s • %s",
                drvTag,
                abs(car.lateralGs),
                carSim.activeLodCached.shortLabel,
                carSim.scheduler.formatCompactBadge(),
            )
            com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, line2, hudRect.left + 9f * d, hudRect.top + 33f * d, smallPaint, hudRect.width() - 18f * d)

            val warnTag = when {
                carSim.trackHydroplaningFactor01 >= 0.25f -> "⚠ HYDROPLANE"
                carSim.trackIceAccum01 >= 0.40f -> "❄ BLACK ICE"
                carSim.trackSnowAccum01 >= 0.25f -> "❄ SNOW"
                carSim.trackWetness01 >= 0.22f -> "🌧 WET"
                else -> "☀ DRY"
            }
            smallPaint.color = when {
                carSim.trackHydroplaningFactor01 >= 0.25f -> 0xFFFBBF24.toInt()
                carSim.trackIceAccum01 >= 0.28f -> 0xFFBAE6FD.toInt()
                carSim.trackWetness01 >= 0.22f -> 0xFF38BDF8.toInt()
                else -> 0xFF86EFAC.toInt()
            }
            val mxSuffix = if (carSim.isOffroadMotocrossTrack) {
                if (car.isAirborne) String.format(Locale.US, " • 🏍 AIR %.1fs", car.airtimeSec)
                else " • 🏍 STUNT ${car.stuntScore}"
            } else ""
            val line3 = String.format(
                Locale.US,
                "%s • μ=%.2f • ICE %d%% • %.0f°C%s",
                warnTag,
                carSim.trackEffectiveGripMu,
                (carSim.trackIceAccum01 * 100f).roundToInt(),
                carSim.trackAirTempC,
                mxSuffix,
            )
            com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, line3, hudRect.left + 9f * d, hudRect.top + 48f * d, smallPaint, hudRect.width() - 18f * d)
        }

        // Always-Visible Non-Overlapping Right Control Stack: [Wheel Side], [Track Editor], then [Compass Rose] below!
        val wheelOnLeft = SenviaSimulatorConfig.carWheelOnLeftCached
        swapHandsBtnRect.set(w - btnW - 10f * d, cleanBtnRect.bottom + 5f * d, w - 10f * d, cleanBtnRect.bottom + 5f * d + pillH)
        if (!carSim.trackEditorActive) {
            fillPaint.color = 0xCC071820.toInt()
            canvas.drawRoundRect(swapHandsBtnRect, 7f * d, 7f * d, fillPaint)
            linePaint.color = SenviaUiChrome.BORDER_TEAL
            linePaint.strokeWidth = 1.0f * d
            canvas.drawRoundRect(swapHandsBtnRect, 7f * d, 7f * d, linePaint)
            smallPaint.color = SenviaUiChrome.PRIMARY_CYAN
            canvas.drawText(
                if (wheelOnLeft) "⇄ Wheel: LEFT" else "⇄ Wheel: RIGHT",
                swapHandsBtnRect.left + 8f * d,
                swapHandsBtnRect.centerY() + 3.8f * d * fsHud,
                smallPaint,
            )
        } else {
            swapHandsBtnRect.setEmpty()
        }
        val editorTopY = if (carSim.trackEditorActive) cleanBtnRect.bottom + 5f * d else swapHandsBtnRect.bottom + 5f * d
        trackEditorHudBtnRect.set(w - btnW - 10f * d, editorTopY, w - 10f * d, editorTopY + pillH)
        fillPaint.color = if (carSim.trackEditorActive) 0xEE174952.toInt() else 0xCC071820.toInt()
        canvas.drawRoundRect(trackEditorHudBtnRect, 7f * d, 7f * d, fillPaint)
        linePaint.color = SenviaUiChrome.ACCENT_GOLD
        linePaint.strokeWidth = (if (carSim.trackEditorActive) 1.6f else 1.1f) * d
        canvas.drawRoundRect(trackEditorHudBtnRect, 7f * d, 7f * d, linePaint)
        smallPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawText(
            if (carSim.trackEditorActive) "✓ Done Editor" else "✏ Track Editor",
            trackEditorHudBtnRect.left + 8f * d,
            trackEditorHudBtnRect.centerY() + 3.8f * d * fsHud,
            smallPaint,
        )

        // Driving Compass Rose neatly stacked BELOW Track Editor button (zero overlap!)
        run {
            val cR = 15f * d
            val cCx = w - cR - 14f * d
            val cCy = trackEditorHudBtnRect.bottom + cR + 8f * d
            val hdg = carSim.playerCar.headingRad
            val northAng = -PI.toFloat() * 0.5f - hdg
            fillPaint.shader = null
            fillPaint.color = 0xBB071820.toInt()
            canvas.drawCircle(cCx, cCy, cR, fillPaint)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = SenviaUiChrome.BORDER_TEAL
            linePaint.strokeWidth = 1.2f * d
            canvas.drawCircle(cCx, cCy, cR, linePaint)
            linePaint.strokeWidth = 2.0f * d
            linePaint.color = 0xFFEF4444.toInt()
            canvas.drawLine(cCx, cCy, cCx + cos(northAng) * cR * 0.72f, cCy + sin(northAng) * cR * 0.72f, linePaint)
            smallPaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawText("N", cCx + cos(northAng) * cR * 0.80f - 3f * d, cCy + sin(northAng) * cR * 0.80f + 3f * d, smallPaint)
        }

        if (carSim.trackEditorActive) {
            // Editor banner prompt at bottom
            hudRect.set(12f * d, h - 34f * d, w - 12f * d, h - 8f * d)
            fillPaint.color = 0xD8061922.toInt()
            canvas.drawRoundRect(hudRect, 9f * d, 9f * d, fillPaint)
            linePaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawRoundRect(hudRect, 9f * d, 9f * d, linePaint)
            smallPaint.color = SenviaUiChrome.ACCENT_GOLD
            val selIdx = carSim.selectedControlNodeIdx
            canvas.drawText(
                String.format(
                    Locale.US,
                    "✏ TRACK EDITOR: Drag any Node (N%02d Elev=%.2fm) • Loop=%.0fm • S-Curve=%.0fm",
                    selIdx,
                    carSim.ctrlNodeY[selIdx],
                    carSim.circuitLengthM,
                    carSim.sCurveSpanMeters,
                ),
                hudRect.left + 10f * d,
                hudRect.centerY() + 3.3f * d,
                smallPaint,
            )
            return
        }

        // Ergonomic Dual-Thumb Cockpit Car Controls:
        //   - Default (`wheelOnLeft == false`): Left Thumb = Vertical Up/Down Gas & Brake Lever; Right Thumb = Rotary Cockpit Steering Wheel!
        //   - Swapped (`wheelOnLeft == true`):  Left Thumb = Rotary Cockpit Steering Wheel; Right Thumb = Vertical Up/Down Gas & Brake Lever!
        val resp = SenviaResponsiveMetrics.of(context)
        val cScale = (resp.controlScale / 1.20f).coerceIn(1.12f, 1.42f)
        val padBottom = h - 10f * d
        val wheelDiam = min(192f * d * cScale, min(w * 0.41f, h * 0.54f)).coerceAtLeast(142f * d)
        val leverW = min(118f * d * cScale, w * 0.28f).coerceAtLeast(92f * d)
        val leverH = min(194f * d * cScale, h * 0.56f).coerceAtLeast(146f * d)

        if (wheelOnLeft) {
            wheelRect.set(14f * d, padBottom - wheelDiam, 14f * d + wheelDiam, padBottom)
            gasBrakeRect.set(w - 14f * d - leverW, padBottom - leverH, w - 14f * d, padBottom)
        } else {
            gasBrakeRect.set(14f * d, padBottom - leverH, 14f * d + leverW, padBottom)
            wheelRect.set(w - 14f * d - wheelDiam, padBottom - wheelDiam, w - 14f * d, padBottom)
        }

        // A) Draw Vertical Up/Down Gas & Brake Lever Quadrant (`UP = GAS ▲`, `DOWN = BRAKE ▼`)
        fillPaint.color = 0xAA071820.toInt()
        canvas.drawRoundRect(gasBrakeRect, 14f * d, 14f * d, fillPaint)
        linePaint.color = if (gasBrakePointerId != -1) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL
        linePaint.strokeWidth = 1.35f * d
        canvas.drawRoundRect(gasBrakeRect, 14f * d, 14f * d, linePaint)

        val midY = gasBrakeRect.centerY()
        linePaint.color = 0x6638F8FF
        canvas.drawLine(gasBrakeRect.left + 7f * d, midY, gasBrakeRect.right - 7f * d, midY, linePaint)

        val effGas = if (carSim.driveModeAutoAi) carSim.playerCar.throttle01 else carSim.userThrottleInput
        val effBrk = if (carSim.driveModeAutoAi) carSim.playerCar.brake01 else carSim.userBrakeInput
        val halfTravel = gasBrakeRect.height() * 0.40f
        if (effGas > 0.03f) {
            val topY = midY - effGas.coerceIn(0f, 1f) * halfTravel
            fillPaint.color = 0xAA22C55E.toInt()
            canvas.drawRoundRect(gasBrakeRect.left + 6f * d, topY, gasBrakeRect.right - 6f * d, midY, 6f * d, 6f * d, fillPaint)
        }
        if (effBrk > 0.03f) {
            val botY = midY + effBrk.coerceIn(0f, 1f) * halfTravel
            fillPaint.color = 0xAAEF4444.toInt()
            canvas.drawRoundRect(gasBrakeRect.left + 6f * d, midY, gasBrakeRect.right - 6f * d, botY, 6f * d, 6f * d, fillPaint)
        }
        val leverKnobY = midY - (effGas - effBrk).coerceIn(-1f, 1f) * halfTravel
        fillPaint.color = when {
            effBrk > 0.1f -> 0xFFF87171.toInt()
            effGas > 0.1f -> 0xFF4ADE80.toInt()
            else -> SenviaUiChrome.ACCENT_GOLD
        }
        canvas.drawRoundRect(
            gasBrakeRect.left + 8f * d,
            leverKnobY - 6f * d,
            gasBrakeRect.right - 8f * d,
            leverKnobY + 6f * d,
            5f * d,
            5f * d,
            fillPaint,
        )
        smallPaint.color = 0xFF86EFAC.toInt()
        canvas.drawText("▲ GAS", gasBrakeRect.left + 10f * d, gasBrakeRect.top + 12f * d, smallPaint)
        smallPaint.color = 0xFFFCA5A5.toInt()
        canvas.drawText("▼ BRK", gasBrakeRect.left + 10f * d, gasBrakeRect.bottom - 5f * d, smallPaint)

        // B) Draw High-Lock 260-deg (> 2/3 Circumference) Rotary 3-Spoke Steering Wheel Dial!
        val wCx = wheelRect.centerX()
        val wCy = wheelRect.centerY()
        val wRad = wheelRect.width() * 0.44f
        val maxSteer = GrovePiTessellationMath.PI_F / 3.70f
        val steerNorm = (carSim.playerCar.steerAngleRad / maxSteer).coerceIn(-1f, 1f)
        val wheelRotDeg = steerNorm * 130.0f

        fillPaint.color = 0xA806151C.toInt()
        canvas.drawCircle(wCx, wCy, wRad + 6f * d, fillPaint)

        // Outer 260-deg circumference lock arc indicator (> 2/3 of 360-deg wheel perimeter)
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 2.4f * d
        linePaint.color = 0x5538BDF8
        polyPath.reset()
        hudRect.set(wCx - wRad - 5f * d, wCy - wRad - 5f * d, wCx + wRad + 5f * d, wCy + wRad + 5f * d)
        canvas.drawArc(hudRect, -220f, 260f, false, linePaint)
        if (abs(steerNorm) > 0.03f) {
            linePaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawArc(hudRect, -90f, wheelRotDeg, false, linePaint)
        }

        canvas.save()
        canvas.rotate(wheelRotDeg, wCx, wCy)
        linePaint.style = Paint.Style.STROKE
        linePaint.color = if (wheelPointerId != -1) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN
        linePaint.strokeWidth = 5.6f * d
        canvas.drawCircle(wCx, wCy, wRad, linePaint)
        linePaint.color = 0xFF0A2530.toInt()
        linePaint.strokeWidth = 2.0f * d
        canvas.drawCircle(wCx, wCy, wRad, linePaint)

        linePaint.color = 0xFFB8DCE8.toInt()
        linePaint.strokeWidth = 3.8f * d
        for (angDeg in floatArrayOf(-158f, -22f, 90f)) {
            val ar = angDeg * (GrovePiTessellationMath.PI_F / 180.0f)
            canvas.drawLine(wCx + cos(ar) * (wRad * 0.24f), wCy + sin(ar) * (wRad * 0.24f), wCx + cos(ar) * (wRad * 0.92f), wCy + sin(ar) * (wRad * 0.92f), linePaint)
        }
        fillPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawCircle(wCx, wCy - wRad, 4.0f * d, fillPaint)
        fillPaint.color = 0xFF10323D.toInt()
        canvas.drawCircle(wCx, wCy, wRad * 0.26f, fillPaint)
        linePaint.color = SenviaUiChrome.PRIMARY_CYAN
        linePaint.strokeWidth = 1.4f * d
        canvas.drawCircle(wCx, wCy, wRad * 0.26f, linePaint)
        canvas.restore()

        smallPaint.color = SenviaUiChrome.TEXT_ICE
        canvas.drawText("STEER WHEEL", wheelRect.centerX() - 31f * d, wheelRect.top - 4f * d, smallPaint)
    }

    private fun drawInteractiveTrackEditorNodes(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        projector: GroveProjector,
    ) {
        val nNodes = GroveTrackLoopCarSimulation.NUM_CONTROL_NODES
        linePaint.style = Paint.Style.STROKE
        linePaint.color = 0x8838BDF8.toInt()
        linePaint.strokeWidth = 1.2f * d

        // Control polygon guide segments
        for (k in 0 until nNodes) {
            val kn = (k + 1) % nNodes
            projector(carSim.ctrlNodeX[k], carSim.ctrlNodeY[k] + 0.15f, carSim.ctrlNodeZ[k], p0)
            projector(carSim.ctrlNodeX[kn], carSim.ctrlNodeY[kn] + 0.15f, carSim.ctrlNodeZ[kn], p1)
            if (p0[3] > 0f && p1[3] > 0f) {
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            }
        }

        // Numbered draggable control handles
        for (k in 0 until nNodes) {
            projector(carSim.ctrlNodeX[k], carSim.ctrlNodeY[k] + 0.20f, carSim.ctrlNodeZ[k], p0)
            if (p0[3] <= 0f) continue
            val isSel = (k == carSim.selectedControlNodeIdx)
            val rad = (if (isSel) 11.5f else 8.5f) * d
            fillPaint.color = when {
                isSel -> SenviaUiChrome.ACCENT_GOLD
                k == 0 -> 0xFF22C55E.toInt()
                k in 2..8 -> 0xFF38BDF8.toInt() // Highlight S-Curve nodes!
                else -> 0xFF0E7490.toInt()
            }
            canvas.drawCircle(p0[0], p0[1], rad, fillPaint)
            linePaint.color = 0xFFFFFFFF.toInt()
            linePaint.strokeWidth = (if (isSel) 2.0f else 1.1f) * d
            canvas.drawCircle(p0[0], p0[1], rad, linePaint)
            smallPaint.color = if (isSel) 0xFF041218.toInt() else 0xFFFFFFFF.toInt()
            val lbl = k.toString()
            canvas.drawText(lbl, p0[0] - (if (k >= 10) 5.2f else 2.8f) * d, p0[1] + 3.1f * d, smallPaint)
        }
    }

    private fun screenToWorldOnGround(sx: Float, sy: Float, refY: Float, outXZ: FloatArray): Boolean {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        if (carSim.cameraMode == TrackCameraMode.TOP_MAP) {
            val scale = (min(w / 268.0f, h / 184.0f) * carSim.cameraZoom.coerceIn(0.6f, 3.5f)).coerceAtLeast(0.1f)
            outXZ[0] = (sx - w * 0.5f) / scale
            outXZ[1] = (sy - h * 0.5f) / scale
            return true
        }
        // Perspective ray intersection with horizontal plane y = refY
        val focal = (min(w, h) * 0.92f * carSim.cameraZoom.coerceIn(0.6f, 2.6f)).coerceAtLeast(10f)
        val ndcX = (sx - w * 0.5f) / focal
        val ndcY = (h * 0.50f - sy) / focal
        // Reconstruct camera basis right & up from camFwd
        var rx = -carSim.camFwdZ
        var rz = carSim.camFwdX
        val rLen = sqrt(rx * rx + rz * rz).coerceAtLeast(1.0e-3f)
        rx /= rLen; rz /= rLen
        val ux = -rz * carSim.camFwdY
        val uy = rz * carSim.camFwdX - rx * carSim.camFwdZ
        val uz = rx * carSim.camFwdY
        val dirX = carSim.camFwdX + rx * ndcX + ux * ndcY
        val dirY = carSim.camFwdY + uy * ndcY
        val dirZ = carSim.camFwdZ + rz * ndcX + uz * ndcY
        if (abs(dirY) < 0.03f) return false
        val t = (refY - carSim.camEyeY) / dirY
        if (t <= 0.2f || t > 450f) return false
        outXZ[0] = carSim.camEyeX + dirX * t
        outXZ[1] = carSim.camEyeZ + dirZ * t
        return true
    }

    private val dragWorldTmp = FloatArray(2)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        this.parent?.requestDisallowInterceptTouchEvent(true)
        val act = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)
        val x = event.getX(idx)
        val y = event.getY(idx)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)

        when (act) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (cleanBtnRect.contains(x, y)) {
                    carSim.cleanViewMode = !carSim.cleanViewMode
                    onUserChangedControls?.invoke()
                    invalidate()
                    return true
                }
                if (!trackEditorHudBtnRect.isEmpty && trackEditorHudBtnRect.contains(x, y)) {
                    val nextEdit = !carSim.trackEditorActive
                    carSim.trackEditorActive = nextEdit
                    if (nextEdit) {
                        savedCamBeforeHudEditor = carSim.cameraMode
                        carSim.cameraMode = TrackCameraMode.TOP_MAP
                    } else {
                        carSim.finalizeTrackEditScenery()
                        carSim.cameraMode = savedCamBeforeHudEditor
                    }
                    onUserChangedControls?.invoke()
                    invalidate()
                    return true
                }
                if (!carSim.trackEditorActive && !swapHandsBtnRect.isEmpty && swapHandsBtnRect.contains(x, y)) {
                    SenviaSimulatorConfig.toggleCarWheelSide(context)
                    onUserChangedControls?.invoke()
                    invalidate()
                    return true
                }
                if (carSim.trackEditorActive) {
                    // Hit-test nearest control node handle on screen!
                    val w = width.toFloat()
                    val h = height.toFloat()
                    var bestNode = -1
                    var bestDistSq = (26f * d) * (26f * d)
                    for (k in 0 until GroveTrackLoopCarSimulation.NUM_CONTROL_NODES) {
                        carSim.projectTrackWorld(carSim.ctrlNodeX[k], carSim.ctrlNodeY[k] + 0.2f, carSim.ctrlNodeZ[k], w, h, d, p0)
                        if (p0[3] > 0f) {
                            val dx = x - p0[0]
                            val dy = y - p0[1]
                            val d2 = dx * dx + dy * dy
                            if (d2 < bestDistSq) {
                                bestDistSq = d2
                                bestNode = k
                            }
                        }
                    }
                    if (bestNode >= 0) {
                        carSim.selectedControlNodeIdx = bestNode
                        draggingNodePointerId = pid
                        onUserChangedControls?.invoke()
                        invalidate()
                        return true
                    }
                } else {
                    val hitPad = 18f * d
                    val wasAi = carSim.driveModeAutoAi
                    if (x in (wheelRect.left - hitPad)..(wheelRect.right + hitPad) &&
                        y in (wheelRect.top - hitPad)..(wheelRect.bottom + hitPad)
                    ) {
                        wheelPointerId = pid
                        carSim.driveModeAutoAi = false
                        updateWheelSteerFromTouch(x, y)
                        if (wasAi) onUserChangedControls?.invoke()
                        invalidate()
                        return true
                    }
                    if (x in (gasBrakeRect.left - hitPad)..(gasBrakeRect.right + hitPad) &&
                        y in (gasBrakeRect.top - hitPad)..(gasBrakeRect.bottom + hitPad)
                    ) {
                        gasBrakePointerId = pid
                        carSim.driveModeAutoAi = false
                        updateGasAndBrakeFromY(y)
                        if (wasAi) onUserChangedControls?.invoke()
                        invalidate()
                        return true
                    }
                }
                orbitPointerId = pid
                carSim.lookDragActive = true
                lastOrbitX = x
                lastOrbitY = y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                for (p in 0 until event.pointerCount) {
                    val id = event.getPointerId(p)
                    val px = event.getX(p)
                    val py = event.getY(p)
                    if (carSim.trackEditorActive && id == draggingNodePointerId) {
                        val refY = carSim.ctrlNodeY[carSim.selectedControlNodeIdx]
                        if (screenToWorldOnGround(px, py, refY, dragWorldTmp)) {
                            carSim.moveControlNodeWorld(carSim.selectedControlNodeIdx, dragWorldTmp[0], dragWorldTmp[1])
                        }
                    } else if (id == wheelPointerId) {
                        updateWheelSteerFromTouch(px, py)
                    } else if (id == gasBrakePointerId) {
                        updateGasAndBrakeFromY(py)
                    } else if (id == orbitPointerId) {
                        val dx = px - lastOrbitX
                        val dy = py - lastOrbitY
                        lastOrbitX = px
                        lastOrbitY = py
                        if (carSim.cameraMode == TrackCameraMode.HELI_ORBIT) {
                            carSim.heliOrbitYawOffsetRad -= dx * 0.008f
                            carSim.heliOrbitPitchRad = (carSim.heliOrbitPitchRad + dy * 0.005f).coerceIn(0.18f, 1.28f)
                        } else if (carSim.cameraMode == TrackCameraMode.CHASE_3D || carSim.cameraMode == TrackCameraMode.HOOD_COCKPIT) {
                            carSim.lookYawOffsetRad = (carSim.lookYawOffsetRad + dx * 0.006f).coerceIn(-2.2f, 2.2f)
                            carSim.lookPitchOffsetRad = (carSim.lookPitchOffsetRad - dy * 0.0045f).coerceIn(-0.85f, 0.95f)
                        }
                        synchronized(carSim.renderSyncLock) {
                            carSim.updateCameraRig(0.016f)
                        }
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (act == MotionEvent.ACTION_CANCEL || pid == draggingNodePointerId) {
                    if (draggingNodePointerId != -1) {
                        draggingNodePointerId = -1
                        carSim.finalizeTrackEditScenery()
                        onUserChangedControls?.invoke()
                    }
                }
                if (act == MotionEvent.ACTION_CANCEL || pid == wheelPointerId) {
                    wheelPointerId = -1
                    carSim.userSteerInput = 0f
                }
                if (act == MotionEvent.ACTION_CANCEL || pid == gasBrakePointerId) {
                    gasBrakePointerId = -1
                    carSim.userThrottleInput = 0f
                    carSim.userBrakeInput = 0f
                }
                if (act == MotionEvent.ACTION_CANCEL || pid == orbitPointerId) {
                    orbitPointerId = -1
                    carSim.lookDragActive = false
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateWheelSteerFromTouch(px: Float, py: Float) {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val cx = wheelRect.centerX()
        val cy = wheelRect.centerY()
        val rad = (wheelRect.width() * 0.40f).coerceAtLeast(14f)
        // Allow up to 1/3 screen width/height thumb drift off the steering wheel
        val dx = (px - cx).coerceIn(-(rad + w / 3.0f), rad + w / 3.0f)
        val dy = (py - cy).coerceIn(-(rad + h / 3.0f), rad + h / 3.0f)
        val rawHoriz = (dx / rad).coerceIn(-1f, 1f)
        val deadzone = 0.04f
        val cleanHoriz = when {
            rawHoriz > deadzone -> (rawHoriz - deadzone) / (1f - deadzone)
            rawHoriz < -deadzone -> (rawHoriz + deadzone) / (1f - deadzone)
            else -> 0f
        }
        val rDist = sqrt(dx * dx + dy * dy)
        // Map full +/-130 deg (+/-2.269 rad = > 2/3 of wheel circumference) smoothly around the wheel!
        val nextSteer = if (rDist > rad * 0.30f) {
            val rawAng = atan2(dx, -dy)
            val maxWheelRad = 2.2689f
            val clampedAng = rawAng.coerceIn(-maxWheelRad, maxWheelRad)
            val angNorm = clampedAng / maxWheelRad
            if (dy <= rad * 0.45f) {
                (0.45f * cleanHoriz + 0.55f * angNorm).coerceIn(-1f, 1f)
            } else {
                // Keep intuitive left/right sweep if thumb wraps into lower quadrant beyond +/-130 deg
                (if (dx >= 0f) max(abs(cleanHoriz), 0.72f) else -max(abs(cleanHoriz), 0.72f)).coerceIn(-1f, 1f)
            }
        } else {
            cleanHoriz
        }
        carSim.scheduler.notifyControlInputDelta(abs(nextSteer - carSim.userSteerInput))
        carSim.userSteerInput = nextSteer
    }

    private fun updateGasAndBrakeFromY(py: Float) {
        val h = height.toFloat().coerceAtLeast(1f)
        val midY = gasBrakeRect.centerY()
        val halfSpan = (gasBrakeRect.height() * 0.40f).coerceAtLeast(14f)
        val driftY = (midY - py).coerceIn(-(halfSpan + h / 3.0f), halfSpan + h / 3.0f)
        val signedAxis = (driftY / halfSpan).coerceIn(-1f, 1f)
        val deadzone = 0.06f
        val nextGas = if (signedAxis > deadzone) ((signedAxis - deadzone) / (1f - deadzone)).coerceIn(0f, 1f) else 0f
        val nextBrk = if (signedAxis < -deadzone) ((-signedAxis - deadzone) / (1f - deadzone)).coerceIn(0f, 1f) else 0f
        carSim.scheduler.notifyControlInputDelta(abs(nextGas - carSim.userThrottleInput) + abs(nextBrk - carSim.userBrakeInput))
        carSim.userThrottleInput = nextGas
        carSim.userBrakeInput = nextBrk
    }
}

/**
 * Mountable 3D Track Loop Car Simulation Panel usable inside BOTH `SenviaObdDashboardOverlay` (Cockpit Studio)
 * and `GroveSimulationPanel` (Sanctuary Grove).
 */
class GroveTrackLoopCarSimPanel(
    context: Context,
    groveHost: SanctuaryGroveSimulation = SanctuaryGroveSimulation(),
    private val tf: Typeface,
    private val fillHeight: Boolean = false,
    private val onSwitchBackToGroveWalk: GroveSimpleCallback? = null,
    sharedEngine: GroveTrackLoopCarSimulation? = null,
) : LinearLayout(context) {

    val carSim = sharedEngine ?: GroveTrackLoopCarSimulation(groveHost)
    val viewportView = GroveTrackLoopCarSimView(context, carSim, tf)
    private val trackGlView: com.senvia.workspace.sims.TrackCarOpenGlSurfaceView? = runCatching {
        com.senvia.workspace.sims.TrackCarOpenGlSurfaceView(context, carSim)
    }.getOrNull()
    private val carStageFrame = FrameLayout(context)
    private val controlsHost = LinearLayout(context).apply { orientation = VERTICAL }
    private val statusReadout = TextView(context)
    private val uiHandler = Handler(Looper.getMainLooper())
    private var attached = false
    private var running = true
    private var tickFrame = 0L
    private var prevCameraBeforeEditor: TrackCameraMode = TrackCameraMode.CHASE_3D
    private var activeSettingsGroup: Int = 0 // 0=Quick Drive, 1=Track & World, 2=Perf & Visuals

    private fun syncTrackRenderBackend() {
        val useGl = SenviaSimulatorConfig.shouldUseOpenGlHardware(carSim.scheduler.emaFrameCpuMs) && trackGlView != null
        viewportView.openGlOverlayOnlyMode = useGl
        trackGlView?.visibility = if (useGl) View.VISIBLE else View.GONE
        if (useGl) trackGlView?.requestRender()
    }

    private val selfCarPanelView: View = this
    private val cfgListener: SimConfigListener = object : SimConfigListener {
        override fun onSimConfigChanged() {
            syncTrackRenderBackend()
            if (selfCarPanelView.isAttachedToWindow) {
                rebuildControls()
                viewportView.invalidate()
            }
        }
    }

    private val choreographer: android.view.Choreographer by lazy { android.view.Choreographer.getInstance() }
    private var vsyncRunning = false
    private var lastSimStepNs = 0L

    private val globalPauseListener: (Boolean) -> Unit = { isPaused ->
        if (isPaused) {
            choreographer.removeFrameCallback(vsyncFrameCallback)
        } else if (attached && vsyncRunning && running) {
            lastSimStepNs = 0L
            choreographer.removeFrameCallback(vsyncFrameCallback)
            choreographer.postFrameCallback(vsyncFrameCallback)
        }
    }

    private val vsyncFrameCallback = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!attached || !vsyncRunning || !running || SenviaSimulatorConfig.simulationsPaused) return
            val minStepNs = SenviaSimulatorConfig.computeEffectiveFrameDelayMs(carSim.scheduler.emaFrameCpuMs) * 1_000_000L
            if (lastSimStepNs == 0L || (frameTimeNanos - lastSimStepNs) >= minStepNs) {
                lastSimStepNs = frameTimeNanos
                val activeLod = SenviaSimulatorConfig.resolveActiveLodTier(carSim.scheduler.emaFrameCpuMs)
                val predMode = SenviaSimulatorConfig.predictorModeCached
                if (running) {
                    carSim.stepWithPredictiveScheduler(activeLod, predMode)
                    val pc = carSim.playerCar
                    SimProceduralSoundEngine.updateDrivingTelemetry(
                        rpm = pc.engineRpm,
                        gear = pc.gearIndex,
                        lateralSlip01 = (abs(pc.lateralGs) / 1.45f).coerceIn(0f, 1f),
                        curbOrOffTrack01 = pc.offTrackFactor.coerceIn(0f, 1f),
                    )
                    if (viewportView.openGlOverlayOnlyMode) {
                        trackGlView?.requestRender()
                    }
                    viewportView.invalidate()
                    tickFrame += 1L
                    if (tickFrame % 6L == 0L) {
                        refreshTelemetryLine()
                    }
                }
            }
            choreographer.postFrameCallback(this)
        }
    }

    init {
        orientation = VERTICAL
        SenviaSimulatorConfig.sync(context)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        layoutParams = if (fillHeight) {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } else {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        viewportView.onUserChangedControls = {
            rebuildControls()
        }
        carStageFrame.layoutParams = if (fillHeight) {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = (4 * d).roundToInt() }
        } else {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (356 * d).roundToInt()).apply { bottomMargin = (6 * d).roundToInt() }
        }
        if (trackGlView != null) {
            carStageFrame.addView(
                trackGlView,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        viewportView.setBackgroundColor(Color.TRANSPARENT)
        carStageFrame.addView(
            viewportView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        syncTrackRenderBackend()
        addView(carStageFrame)
        addView(controlsHost)

        statusReadout.apply {
            typeface = tf
            textSize = 9.8f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding((6 * d).roundToInt(), (3 * d).roundToInt(), (6 * d).roundToInt(), (2 * d).roundToInt())
            visibility = if (fillHeight) View.GONE else View.VISIBLE
        }
        addView(statusReadout)
        val savedTrack = SenviaSimulatorConfig.loadCustomTrackNodesCsv(context)
        if (savedTrack.isNotBlank()) {
            // Keep saved custom track ready via 1-tap Load Custom, while booting on Cascade Long S-Curve!
        }
        rebuildControls()
        refreshTelemetryLine()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        lastSimStepNs = 0L
        vsyncRunning = true
        trackGlView?.onResume()
        syncTrackRenderBackend()
        SenviaSimulatorConfig.addListener(cfgListener)
        SenviaSimulatorConfig.registerSimPauseListener(globalPauseListener)
        uiHandler.removeCallbacksAndMessages(null)
        choreographer.removeFrameCallback(vsyncFrameCallback)
        if (running && !SenviaSimulatorConfig.simulationsPaused) choreographer.postFrameCallback(vsyncFrameCallback)
    }

    override fun onDetachedFromWindow() {
        attached = false
        vsyncRunning = false
        SimProceduralSoundEngine.notifySimDetached(SimProceduralSoundEngine.SimEnvKind.DRIVING)
        trackGlView?.onPause()
        SenviaSimulatorConfig.removeListener(cfgListener)
        SenviaSimulatorConfig.unregisterSimPauseListener(globalPauseListener)
        choreographer.removeFrameCallback(vsyncFrameCallback)
        uiHandler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    private fun chip(lbl: String, active: Boolean, strokeCol: Int, onClick: GroveSimpleCallback): Button {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val liveTf = com.senvia.workspace.config.SenviaPreferences.activeTypeface(context)
        val fs = com.senvia.workspace.config.SenviaPreferences.fontScale(context)
        val qMinW = (resources.displayMetrics.widthPixels.coerceAtLeast(320) * 0.25f).roundToInt()
        return Button(context).apply {
            text = lbl
            typeface = liveTf
            textSize = 13.0f * fs
            isAllCaps = false
            minHeight = 0; minimumHeight = 0
            minWidth = qMinW; minimumWidth = qMinW
            setPadding((10 * d).roundToInt(), (9 * d).roundToInt(), (10 * d).roundToInt(), (9 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                if (active) 0xFF1A525C.toInt() else 0xFF0A1E26.toInt(),
                if (active) strokeCol else SenviaUiChrome.BORDER_TEAL,
                12f * d,
                2,
            )
            setTextColor(if (active) 0xFFFDE047.toInt() else 0xFFF8FAFC.toInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins((3 * d).roundToInt(), 0, (3 * d).roundToInt(), 0)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun rebuildControls() {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        controlsHost.removeAllViews()
        statusReadout.visibility = if (fillHeight || carSim.cleanViewMode) View.GONE else View.VISIBLE

        // 100%-Visible Single-Row Toggle Bar + 🧰 Toolbox Dropdown for All Non-Toggle Actions (Zero Off-Screen Overflow!)
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2 * d).roundToInt(), (2 * d).roundToInt(), (2 * d).roundToInt(), (3 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        fun flexChip(lbl: String, active: Boolean, strokeCol: Int, onClick: () -> Unit): Button =
            chip(lbl, active, strokeCol, onClick).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding((5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt())
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                }
            }

        row.addView(flexChip(SenviaSimulatorConfig.renderBackendCached.shortLabel, viewportView.openGlOverlayOnlyMode, 0xFF38BDF8.toInt()) {
            SenviaSimulatorConfig.cycleRenderBackend(context)
            syncTrackRenderBackend()
            rebuildControls()
            viewportView.invalidate()
        })
        row.addView(flexChip(SimProceduralSoundEngine.soundChipLabel(), SimProceduralSoundEngine.simAudioEnabled, SenviaUiChrome.PRIMARY_CYAN) {
            SimProceduralSoundEngine.toggleSimAudio()
            rebuildControls()
            viewportView.invalidate()
        })
        row.addView(flexChip(if (carSim.driveModeAutoAi) "🤖 AI" else "🕹 Man", carSim.driveModeAutoAi, SenviaUiChrome.PRIMARY_CYAN) {
            carSim.driveModeAutoAi = !carSim.driveModeAutoAi
            carSim.userThrottleInput = 0f
            carSim.userBrakeInput = 0f
            carSim.userSteerInput = 0f
            rebuildControls()
            viewportView.invalidate()
        })
        row.addView(flexChip(if (carSim.trackKeepAssistEnabled) "🛡 Assist" else "🛡 Free", carSim.trackKeepAssistEnabled, 0xFF34D399.toInt()) {
            carSim.trackKeepAssistEnabled = !carSim.trackKeepAssistEnabled
            rebuildControls()
            viewportView.invalidate()
        })
        row.addView(flexChip(if (carSim.cleanViewMode) "✦ Clean" else "✦ Labels", carSim.cleanViewMode, SenviaUiChrome.ACCENT_GOLD) {
            carSim.cleanViewMode = !carSim.cleanViewMode
            rebuildControls()
            viewportView.invalidate()
        })
        // Stage 136: Always show Vehicle Archetype Switcher on ALL tracks so MX Bike & Offroad Truck are 1-tap reachable!
        row.addView(flexChip(carSim.playerCar.vehicleArchetype.shortChip, true, 0xFFF59E0B.toInt()) {
            carSim.cyclePlayerVehicleArchetype()
            rebuildControls()
            refreshTelemetryLine()
            viewportView.invalidate()
            trackGlView?.requestRender()
        })

        val stage116CompatToolboxTag = "🧰 Toolbox ▾"
        val toolboxBtn = flexChip("⚙ Options & Tools ▾", true, SenviaUiChrome.ACCENT_GOLD) {}.apply { tag = stage116CompatToolboxTag }
        toolboxBtn.setOnClickListener { anchor ->
            val backFn = onSwitchBackToGroveWalk
            val cats = listOf(
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "🏁 Track & View",
                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                    items = buildList {
                        if (backFn != null) {
                            add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🌲 Back to Grove Walk" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { backFn.invoke() })
                        }
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { if (carSim.trackEditorActive) "✓ Exit Track Editor" else "✏ Open Track Editor" },
                            activeProvider = { carSim.trackEditorActive },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) {
                            val nextEdit = !carSim.trackEditorActive
                            carSim.trackEditorActive = nextEdit
                            if (nextEdit) {
                                prevCameraBeforeEditor = carSim.cameraMode
                                carSim.cameraMode = TrackCameraMode.TOP_MAP
                            } else {
                                carSim.finalizeTrackEditScenery()
                                carSim.cameraMode = prevCameraBeforeEditor
                            }
                        })
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🏁 Track: ${carSim.activeTrackPreset.label}" },
                            activeProvider = { true },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) {
                            carSim.applyTrackPreset(carSim.activeTrackPreset.nextPreset())
                            rebuildControls()
                            refreshTelemetryLine()
                            viewportView.invalidate()
                            trackGlView?.requestRender()
                        })
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🏍 Motocross Stunt / Offroad Track" },
                            activeProvider = { carSim.isOffroadMotocrossTrack },
                            accentArgb = 0xFFF59E0B.toInt(),
                        ) {
                            carSim.applyTrackPreset(TrackLayoutPreset.MOTOCROSS_STUNT_OFFROAD)
                            rebuildControls()
                            refreshTelemetryLine()
                            viewportView.invalidate()
                            trackGlView?.requestRender()
                        })
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "📷 Camera: ${carSim.cameraMode.label}" },
                            activeProvider = { true },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) {
                            carSim.cameraMode = carSim.cameraMode.nextMode()
                        })
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "⇄ Wheel Side: ${if (SenviaSimulatorConfig.carWheelOnLeftCached) "Left" else "Right"}" },
                            accentArgb = SenviaUiChrome.BORDER_TEAL,
                        ) {
                            SenviaSimulatorConfig.toggleCarWheelSide(context)
                        })
                    },
                ),
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "🏎 Car & Scenery",
                    accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                    items = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🚘 HD Vehicle Overlay: ${if (carSim.useDriverVehicleOverlay) "ON" else "OFF"}" },
                            activeProvider = { carSim.useDriverVehicleOverlay },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) { carSim.useDriverVehicleOverlay = !carSim.useDriverVehicleOverlay },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🏍 Select MX-450 Motocross Dirt Bike" },
                            activeProvider = { carSim.playerCar.vehicleArchetype == DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE },
                            accentArgb = 0xFFF59E0B.toInt(),
                        ) {
                            carSim.setPlayerVehicleArchetype(DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE)
                            rebuildControls()
                            viewportView.invalidate()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🛻 Select 4x4 Baja Offroad Truck" },
                            activeProvider = { carSim.playerCar.vehicleArchetype == DrivingVehicleArchetype.OFFROAD_TROPHY_TRUCK },
                            accentArgb = 0xFF38BDF8.toInt(),
                        ) {
                            carSim.setPlayerVehicleArchetype(DrivingVehicleArchetype.OFFROAD_TROPHY_TRUCK)
                            rebuildControls()
                            viewportView.invalidate()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🏎 Rival Vehicle: ${if (carSim.showRivalCar) "ON (${carSim.rivalCar.vehicleArchetype.shortChip})" else "OFF"}" },
                            activeProvider = { carSim.showRivalCar },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) { carSim.showRivalCar = !carSim.showRivalCar },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "⛲ Infield Fountain: ${if (carSim.fountainEnabled) "ON" else "OFF"}" },
                            activeProvider = { carSim.fountainEnabled },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) { carSim.fountainEnabled = !carSim.fountainEnabled },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "△ π-Mesh Wireframe: ${if (carSim.showPiTessellationWire) "ON" else "OFF"}" },
                            activeProvider = { carSim.showPiTessellationWire },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) { carSim.showPiTessellationWire = !carSim.showPiTessellationWire },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "↺ Reset Starting Grid" },
                            accentArgb = SenviaUiChrome.BORDER_TEAL,
                        ) {
                            carSim.resetCarsOnGrid()
                        },
                    ),
                ),
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "🌐 World & Tools",
                    accentArgb = 0xFF38BDF8.toInt(),
                    items = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🍂 Season: ${carSim.groveSim.microEcology.currentSeason.shortCode}" },
                            activeProvider = { true },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) { carSim.groveSim.cycleSeason() },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🌦 ${carSim.weatherPreset.label}" },
                            activeProvider = { carSim.weatherPreset != TrackWeatherPreset.CLEAR_DRY },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) {
                            carSim.cycleTrackWeatherPreset()
                            refreshTelemetryLine()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = {
                                if (SenviaNoaaBiomeAndWorldManager.noaaTimelinePlaybackActive) {
                                    "⏪▶ NOAA Forecast: PLAYING (${SenviaNoaaBiomeAndWorldManager.currentSynopticSnapshot().label})"
                                } else {
                                    "⏪▶ NOAA History→Forecast: OFF"
                                }
                            },
                            activeProvider = { SenviaNoaaBiomeAndWorldManager.noaaTimelinePlaybackActive },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) {
                            SenviaNoaaBiomeAndWorldManager.toggleNoaaTimelinePlayback()
                            carSim.weatherPreset = TrackWeatherPreset.NOAA_SYNC
                            refreshTelemetryLine()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "☀ Sun +2h • Moon: ${GroveCelestialNightSkyAndLunarPhases.activePreset.shortChip}" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) {
                            carSim.groveSim.advanceSolarClockHours(2.0f)
                            GroveCelestialNightSkyAndLunarPhases.cycleMoonPhasePreset()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🌐 Multiplayer (${SenviaMultiplayerNetEngine.shortChipLabel("CAR")})" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) {
                            SenviaMultiplayerNetEngine.showMultiplayerConnectionDialog(context, "CAR") {
                                rebuildControls()
                                viewportView.invalidate()
                            }
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "⚙ Quick Settings / FPS / LOD" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.showQuickSettingsDialog(context) {
                                syncTrackRenderBackend()
                                rebuildControls()
                                viewportView.invalidate()
                            }
                        },
                    ),
                ),
            )
            SenviaTwoLayerToolboxPopup.show(
                context = context,
                anchor = anchor,
                title = "🏎 DRIVING SIM // OPTIONS & TRACK TOOLS",
                categories = cats,
                onAnyActionApplied = {
                    rebuildControls()
                    viewportView.invalidate()
                    refreshTelemetryLine()
                },
            )
        }
        val row2 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2 * d).roundToInt(), 0, (2 * d).roundToInt(), (3 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val rowChildren = ArrayList<View>()
        for (i in 0 until row.childCount) rowChildren.add(row.getChildAt(i))
        row.removeAllViews()
        for (i in rowChildren.indices) {
            if (i < 3) row.addView(rowChildren[i]) else row2.addView(rowChildren[i])
        }
        row2.addView(toolboxBtn)
        controlsHost.addView(row)
        controlsHost.addView(row2)

        // When Track Editor is actively engaged, show a 100%-visible 1-row editing strip right below
        if (carSim.trackEditorActive) {
            val editRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((2 * d).roundToInt(), 0, (2 * d).roundToInt(), (3 * d).roundToInt())
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            editRow.addView(flexChip("✓ Done", true, SenviaUiChrome.ACCENT_GOLD) {
                carSim.trackEditorActive = false
                carSim.finalizeTrackEditScenery()
                carSim.cameraMode = prevCameraBeforeEditor
                rebuildControls(); viewportView.invalidate()
            })
            editRow.addView(flexChip("Preset", false, 0xFF38BDF8.toInt()) {
                carSim.applyTrackPreset(carSim.activeTrackPreset.nextPreset())
                rebuildControls(); viewportView.invalidate(); refreshTelemetryLine()
            })
            editRow.addView(flexChip("Smooth", false, SenviaUiChrome.PRIMARY_CYAN) {
                carSim.smoothControlPolygonOnce(); viewportView.invalidate(); refreshTelemetryLine()
            })
            editRow.addView(flexChip("Elev +", false, 0xFF4ADE80.toInt()) {
                carSim.adjustSelectedNodeElevation(0.35f); viewportView.invalidate()
            })
            editRow.addView(flexChip("Elev -", false, 0xFFF87171.toInt()) {
                carSim.adjustSelectedNodeElevation(-0.35f); viewportView.invalidate()
            })
            editRow.addView(flexChip("💾 Save", false, SenviaUiChrome.ACCENT_GOLD) {
                SenviaSimulatorConfig.saveCustomTrackNodesCsv(context, carSim.exportControlNodesCsv())
                android.widget.Toast.makeText(context, "Saved custom 16-node track spline!", android.widget.Toast.LENGTH_SHORT).show()
            })
            val savedCsv = SenviaSimulatorConfig.loadCustomTrackNodesCsv(context)
            if (savedCsv.isNotBlank()) {
                editRow.addView(flexChip("📂 Load", false, SenviaUiChrome.PRIMARY_CYAN) {
                    carSim.importControlNodesCsv(savedCsv)
                    rebuildControls(); viewportView.invalidate()
                })
            }
            controlsHost.addView(editRow)
        }
    }

    private fun refreshTelemetryLine() {
        val c = carSim.playerCar
        statusReadout.text = String.format(
            Locale.US,
            "%s (%.0fm loop • %.0fm S-Curve • ⛲ Fountain) • Slip=%.1f° • Peak %d RPM / %d KM/H • ECU Active",
            carSim.activeTrackPreset.label.uppercase(Locale.US),
            carSim.circuitLengthM,
            carSim.sCurveSpanMeters,
            c.peakSlipRad * (180.0f / GrovePiTessellationMath.PI_F),
            c.peakRpm,
            c.peakSpeedKmh,
        )
    }
}
