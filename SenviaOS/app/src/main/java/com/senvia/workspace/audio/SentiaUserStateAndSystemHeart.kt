package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.View
import android.view.ViewGroup
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.Locale
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt


// Extracted from SentiaSituationalMindAndUserState.kt to stay under 100 declarations per file.

class SentiaUserStateModel {

    enum class OccupationState(val shortTag: String, val accentArgb: Int) {
        DEEP_FOCUS("FOCUS", 0xFF00E5FF.toInt()),
        HANDS_OCCUPIED("HANDS-ON", 0xFFFFAB00.toInt()),
        IN_CONVERSATION("DIALOGUE", 0xFFE040FB.toInt()),
        IN_TRANSIT("WALKING", 0xFF00E676.toInt()),
        LISTENING_MUSIC("MUSIC", 0xFF38BDF8.toInt()),
        WATCHING_VIDEO("VIDEO", 0xFF818CF8.toInt()),
        DRIVING("DRIVING", 0xFFF59E0B.toInt()),
        SLEEPING("SLEEPING", 0xFF6366F1.toInt()),
        READING_STUDYING("READING", 0xFF2DD4BF.toInt()),
        EXERCISING("ACTIVE", 0xFFFB7185.toInt()),
        COOKING_CRAFTING("CRAFTING", 0xFFFBBF24.toInt()),
        RECHARGING_BREAK("TEA BREAK", 0xFFA7F3D0.toInt()),
        PASSIVE_MEDIA("MEDIA", 0xFF40C4FF.toInt()),
        RESTING_OR_AWAY("REST/IDLE", 0xFF546E7A.toInt()),
        AVAILABLE("OPEN", 0xFF69F0AE.toInt())
    }

    enum class AttentionLocus(val label: String) {
        ON_WORKSPACE("Screen"),
        PHYSICAL_TASK("Bench/Room"),
        SOCIAL_DIALOGUE("Speech"),
        AUDIO_MUSIC("Music"),
        VIDEO_SCREEN("Video"),
        ROAD_DRIVING("Road"),
        SLEEP_REST("Sleep"),
        BOOK_STUDY("Reading"),
        FITNESS_MOTION("Active"),
        CRAFT_KITCHEN("Crafting"),
        TEA_RECHARGE("Break"),
        MEDIA_STREAM("Media"),
        WAYFINDING_MOTION("Path"),
        DIFFUSE_IDLE("Ambient"),
        OPEN_RECEPTIVE("Dashboard")
    }

    enum class InferredNeed(val cueText: String, val suggestedModule: String) {
        DEFER_INTERRUPTS("Hold prompts", "GUARD_QUIET"),
        HANDS_FREE_TTS("TTS + Quick Rec", "RECORDER"),
        SILENT_CAPTURE("Mute chimes", "SILENT_LOG"),
        HIGH_CONTRAST_HUD("Large HUD", "CANOPY_HUD"),
        MUSIC_COMPANION("Audio EQ sync", "MEDIA_PLAYER"),
        CINEMA_QUIET("Quiet cinema", "MEDIA_PLAYER"),
        DRIVE_VOICE_HUD("Voice / OBD HUD", "OBD_COCKPIT"),
        SLEEP_DND("Overnight DND", "STANDBY"),
        STUDY_COMPANION("Notes & RAG", "COGNITIVE_CORE"),
        FITNESS_PACE("Cadence & Music", "MEDIA_PLAYER"),
        CRAFT_VOICE("Hands-free timer", "RECORDER"),
        CALM_COMPANION("Sanctuary calm", "COGNITIVE_CORE"),
        AMBIENT_COMPANION("Passive sync", "MEDIA_PLAYER"),
        LOW_LUX_STANDBY("Dim standby", "STANDBY"),
        READY_FOR_DISPATCH("Ready for queue", "COGNITIVE_CORE")
    }

    val canvasW = 64
    val canvasH = 32
    val argbPixels = IntArray(canvasW * canvasH)

    @Volatile var occupation = OccupationState.AVAILABLE; private set
    @Volatile var attentionLocus = AttentionLocus.OPEN_RECEPTIVE; private set
    @Volatile var inferredNeed = InferredNeed.READY_FOR_DISPATCH; private set
    @Volatile var activeWorkspaceModule: String = "HOME"; private set
    @Volatile var manualStateOverride: OccupationState? = null; private set
    @Volatile var statusCaption: String = "Open @ Dashboard | Ready"
        private set

    // SAT-aligned leaky attention integrators (0.0f .. 1.0f):
    // [0=UI, 1=TASK, 2=TALK, 3=WALK, 4=MEDIA, 5=REST, 6=MUSIC, 7=VIDEO, 8=DRIVING, 9=SLEEPING]
    val attentionWeights = FloatArray(10) { 0f }

    fun setManualStateOverride(state: OccupationState?) {
        manualStateOverride = state
    }

    private var lastUpdateMs: Long = System.currentTimeMillis()
    private var lastTouchMs: Long = System.currentTimeMillis()
    private val recentTouchTimestamps = LongArray(24)
    private var touchRingIdx = 0

    // Rolling linear-acceleration magnitude variance buffer (detects walking gait vs in-hand vs desk)
    private val accelMagWindow = FloatArray(24) { 9.81f }
    private var accelIdx = 0
    private var latestAccelVariance = 0f
    private var latestOpticalFlowNorm = 0f
    private var animTick = 0

    fun recordUserTouch(moduleTag: String? = null) {
        val now = System.currentTimeMillis()
        lastTouchMs = now
        recentTouchTimestamps[touchRingIdx] = now
        touchRingIdx = (touchRingIdx + 1) % recentTouchTimestamps.size
        if (!moduleTag.isNullOrBlank()) {
            activeWorkspaceModule = moduleTag.uppercase(Locale.US)
        }
    }

    fun setForegroundModule(moduleTag: String) {
        activeWorkspaceModule = moduleTag.uppercase(Locale.US)
    }

    fun ingestAccelerometerXyz(ax: Float, ay: Float, az: Float) {
        val mag = sqrt(ax * ax + ay * ay + az * az)
        accelMagWindow[accelIdx] = mag
        accelIdx = (accelIdx + 1) % accelMagWindow.size

        var mean = 0f
        for (v in accelMagWindow) mean += v
        mean /= accelMagWindow.size.toFloat()
        var varSum = 0f
        for (v in accelMagWindow) {
            val d = v - mean
            varSum += d * d
        }
        latestAccelVariance = varSum / accelMagWindow.size.toFloat()
    }

    fun ingestOpticalFlowNorm(flowNorm: Float) {
        latestOpticalFlowNorm = flowNorm.coerceIn(0f, 2f)
    }

    /** Policy helpers queryable by Guard firewall prompts, notification router, and system TTS. */
    fun shouldDeferNonCriticalPrompts(): Boolean =
        occupation == OccupationState.DEEP_FOCUS ||
            occupation == OccupationState.IN_CONVERSATION ||
            occupation == OccupationState.IN_TRANSIT ||
            occupation == OccupationState.DRIVING ||
            occupation == OccupationState.SLEEPING ||
            occupation == OccupationState.WATCHING_VIDEO

    fun prefersHandsFreeTts(): Boolean =
        occupation == OccupationState.HANDS_OCCUPIED ||
            occupation == OccupationState.IN_TRANSIT ||
            occupation == OccupationState.DRIVING

    fun shouldMuteAudibleChimes(): Boolean =
        occupation == OccupationState.IN_CONVERSATION ||
            occupation == OccupationState.RESTING_OR_AWAY ||
            occupation == OccupationState.SLEEPING ||
            occupation == OccupationState.WATCHING_VIDEO ||
            occupation == OccupationState.LISTENING_MUSIC ||
            occupation == OccupationState.DEEP_FOCUS

    /**
     * Advances leaky attention decay weights and updates occupancy, attention locus, need,
     * and the 64x32 RGB pixel-art canvas.
     */
    @Synchronized
    fun evaluateAndRender(worldMind: SentiaSituationalMind, isSynthTransportPlaying: Boolean = false) {
        val now = System.currentTimeMillis()
        val dtSec = ((now - lastUpdateMs).coerceIn(40L, 4000L)) / 1000.0f
        lastUpdateMs = now
        animTick++

        val idleSec = ((now - lastTouchMs).coerceAtLeast(0L)) / 1000.0f
        var touchesLast30s = 0
        for (ts in recentTouchTimestamps) {
            if (ts > 0L && (now - ts) <= 30_000L) touchesLast30s++
        }

        // Instantaneous drive pulses for the 6 attention channels
        val inCreationModule = activeWorkspaceModule != "HOME" && activeWorkspaceModule != "IDLE"
        val uiDrive = when {
            touchesLast30s >= 8 || (inCreationModule && idleSec < 12f) || isSynthTransportPlaying -> 1.0f
            idleSec < 5f -> 0.65f
            else -> 0.0f
        }

        val walkingGait = latestAccelVariance >= 1.35f
        val inHandMicroTilt = latestAccelVariance in 0.08f..1.34f
        val moveDrive = if (walkingGait) 1.0f else if (inHandMicroTilt && idleSec > 10f) 0.35f else 0.0f

        val liveSpeech = (worldMind.focusEntity == SentiaSituationalMind.FocusEntity.HUMAN_VOICE ||
            worldMind.crowd == SentiaSituationalMind.CrowdState.CROWDED) &&
            worldMind.spoofVerdict != SentiaSituationalMind.SpoofVerdict.TV_SCREEN_MEDIA
        val talkDrive = if (liveSpeech) 0.95f else 0.0f

        // Off-screen physical work: screen untouched > 12s while optical flow sees room motion or active non-media floor
        val offscreenRoomWork = (idleSec >= 12f) && !walkingGait && !liveSpeech &&
            (latestOpticalFlowNorm >= 0.06f ||
                (worldMind.crowd == SentiaSituationalMind.CrowdState.FOCUSED &&
                    worldMind.spoofVerdict == SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE))
        val taskDrive = if (offscreenRoomWork) 0.92f else 0.0f

        val videoPlaying = com.senvia.workspace.audio.SenviaVideoPlayerUi.primaryPlayerViewportAttached ||
            worldMind.spoofVerdict == SentiaSituationalMind.SpoofVerdict.TV_SCREEN_MEDIA
        val obdLive = com.senvia.workspace.obd.SenviaObdEngine.isTelemetryLive()
        val obdSpeedKmh = com.senvia.workspace.obd.SenviaObdEngine.snapshot.speedKmh
        val isIndoorsOrStationary = worldMind.enclosure == SentiaSituationalMind.EnclosureState.INSIDE ||
            latestAccelVariance < 0.14f
        val sustainedRoadVibration = worldMind.enclosure == SentiaSituationalMind.EnclosureState.OUTSIDE &&
            latestAccelVariance in 0.48f..1.25f &&
            idleSec >= 18f &&
            !walkingGait &&
            worldMind.crowd != SentiaSituationalMind.CrowdState.QUIET

        val musicDrive = if (
            !videoPlaying &&
            (isSynthTransportPlaying ||
                worldMind.focusEntity == SentiaSituationalMind.FocusEntity.MUSIC ||
                (activeWorkspaceModule == "AUDIO" && idleSec >= 4f))
        ) 0.96f else 0.0f

        val videoDrive = if (videoPlaying && idleSec >= 4f) 0.98f else 0.0f

        val drivingDrive = if ((obdLive && obdSpeedKmh >= 8) || sustainedRoadVibration) {
            0.98f
        } else {
            // Aggressively clear stale DRIVING inertia whenever indoors or stationary!
            if (isIndoorsOrStationary) attentionWeights[8] *= 0.18f
            0.0f
        }

        val hourNow = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val isNightHour = hourNow >= 22 || hourNow <= 5
        val sleepDrive = if (
            idleSec >= 60f &&
            !walkingGait &&
            latestAccelVariance < 0.05f &&
            latestOpticalFlowNorm < 0.015f &&
            worldMind.crowd == SentiaSituationalMind.CrowdState.QUIET &&
            isNightHour
        ) 0.99f else 0.0f

        val mediaDrive = if (
            idleSec >= 10f &&
            (worldMind.spoofVerdict == SentiaSituationalMind.SpoofVerdict.TV_SCREEN_MEDIA ||
                worldMind.focusEntity == SentiaSituationalMind.FocusEntity.MUSIC)
        ) 0.72f else 0.0f

        val restDrive = if (
            idleSec >= 45f &&
            !walkingGait &&
            latestOpticalFlowNorm < 0.02f &&
            worldMind.crowd == SentiaSituationalMind.CrowdState.QUIET
        ) 0.85f else 0.0f

        val drives = floatArrayOf(
            uiDrive, taskDrive, talkDrive, moveDrive, mediaDrive,
            restDrive, musicDrive, videoDrive, drivingDrive, sleepDrive,
        )
        val tauSec = 7.5f
        val decay = exp((-dtSec / tauSec).toDouble()).toFloat()
        val gain = 1.0f - decay

        var bestCh = -1
        var bestScore = 0.34f // Hysteresis floor; below 0.34 defaults to AVAILABLE / OPEN_RECEPTIVE
        for (k in 0 until attentionWeights.size) {
            attentionWeights[k] = (attentionWeights[k] * decay + drives[k] * gain).coerceIn(0f, 1f)
            if (attentionWeights[k] > bestScore) {
                bestScore = attentionWeights[k]
                bestCh = k
            }
        }

        val ov = manualStateOverride
        if (ov != null) {
            occupation = ov
            when (ov) {
                OccupationState.DEEP_FOCUS -> { attentionLocus = AttentionLocus.ON_WORKSPACE; inferredNeed = InferredNeed.DEFER_INTERRUPTS }
                OccupationState.HANDS_OCCUPIED -> { attentionLocus = AttentionLocus.PHYSICAL_TASK; inferredNeed = InferredNeed.HANDS_FREE_TTS }
                OccupationState.IN_CONVERSATION -> { attentionLocus = AttentionLocus.SOCIAL_DIALOGUE; inferredNeed = InferredNeed.SILENT_CAPTURE }
                OccupationState.IN_TRANSIT -> { attentionLocus = AttentionLocus.WAYFINDING_MOTION; inferredNeed = InferredNeed.HIGH_CONTRAST_HUD }
                OccupationState.LISTENING_MUSIC -> { attentionLocus = AttentionLocus.AUDIO_MUSIC; inferredNeed = InferredNeed.MUSIC_COMPANION }
                OccupationState.WATCHING_VIDEO -> { attentionLocus = AttentionLocus.VIDEO_SCREEN; inferredNeed = InferredNeed.CINEMA_QUIET }
                OccupationState.DRIVING -> { attentionLocus = AttentionLocus.ROAD_DRIVING; inferredNeed = InferredNeed.DRIVE_VOICE_HUD }
                OccupationState.SLEEPING -> { attentionLocus = AttentionLocus.SLEEP_REST; inferredNeed = InferredNeed.SLEEP_DND }
                OccupationState.READING_STUDYING -> { attentionLocus = AttentionLocus.BOOK_STUDY; inferredNeed = InferredNeed.STUDY_COMPANION }
                OccupationState.EXERCISING -> { attentionLocus = AttentionLocus.FITNESS_MOTION; inferredNeed = InferredNeed.FITNESS_PACE }
                OccupationState.COOKING_CRAFTING -> { attentionLocus = AttentionLocus.CRAFT_KITCHEN; inferredNeed = InferredNeed.CRAFT_VOICE }
                OccupationState.RECHARGING_BREAK -> { attentionLocus = AttentionLocus.TEA_RECHARGE; inferredNeed = InferredNeed.CALM_COMPANION }
                OccupationState.PASSIVE_MEDIA -> { attentionLocus = AttentionLocus.MEDIA_STREAM; inferredNeed = InferredNeed.AMBIENT_COMPANION }
                OccupationState.RESTING_OR_AWAY -> { attentionLocus = AttentionLocus.DIFFUSE_IDLE; inferredNeed = InferredNeed.LOW_LUX_STANDBY }
                OccupationState.AVAILABLE -> { attentionLocus = AttentionLocus.OPEN_RECEPTIVE; inferredNeed = InferredNeed.READY_FOR_DISPATCH }
            }
        } else {
            when (bestCh) {
                0 -> { occupation = OccupationState.DEEP_FOCUS; attentionLocus = AttentionLocus.ON_WORKSPACE; inferredNeed = InferredNeed.DEFER_INTERRUPTS }
                1 -> { occupation = OccupationState.HANDS_OCCUPIED; attentionLocus = AttentionLocus.PHYSICAL_TASK; inferredNeed = InferredNeed.HANDS_FREE_TTS }
                2 -> { occupation = OccupationState.IN_CONVERSATION; attentionLocus = AttentionLocus.SOCIAL_DIALOGUE; inferredNeed = InferredNeed.SILENT_CAPTURE }
                3 -> { occupation = OccupationState.IN_TRANSIT; attentionLocus = AttentionLocus.WAYFINDING_MOTION; inferredNeed = InferredNeed.HIGH_CONTRAST_HUD }
                4 -> { occupation = OccupationState.PASSIVE_MEDIA; attentionLocus = AttentionLocus.MEDIA_STREAM; inferredNeed = InferredNeed.AMBIENT_COMPANION }
                5 -> { occupation = OccupationState.RESTING_OR_AWAY; attentionLocus = AttentionLocus.DIFFUSE_IDLE; inferredNeed = InferredNeed.LOW_LUX_STANDBY }
                6 -> { occupation = OccupationState.LISTENING_MUSIC; attentionLocus = AttentionLocus.AUDIO_MUSIC; inferredNeed = InferredNeed.MUSIC_COMPANION }
                7 -> { occupation = OccupationState.WATCHING_VIDEO; attentionLocus = AttentionLocus.VIDEO_SCREEN; inferredNeed = InferredNeed.CINEMA_QUIET }
                8 -> { occupation = OccupationState.DRIVING; attentionLocus = AttentionLocus.ROAD_DRIVING; inferredNeed = InferredNeed.DRIVE_VOICE_HUD }
                9 -> { occupation = OccupationState.SLEEPING; attentionLocus = AttentionLocus.SLEEP_REST; inferredNeed = InferredNeed.SLEEP_DND }
                else -> { occupation = OccupationState.AVAILABLE; attentionLocus = AttentionLocus.OPEN_RECEPTIVE; inferredNeed = InferredNeed.READY_FOR_DISPATCH }
            }
        }

        val targetDetail = if (attentionLocus == AttentionLocus.ON_WORKSPACE) {
            activeWorkspaceModule.take(8)
        } else {
            attentionLocus.label
        }
        statusCaption = "${occupation.shortTag} -> $targetDetail | ${inferredNeed.cueText}"

        renderUserPixelCanvas64x32()
    }

    private fun renderUserPixelCanvas64x32() {
        val bgCol = 0xFF0C121A.toInt()
        val panelDivider = 0xFF1E2936.toInt()
        argbPixels.fill(bgCol)

        // Subtle zone dividers (Avatar | Attention Vector & SAT Bars | System Need Badge)
        for (y in 2 until canvasH - 2) {
            setPx(22, y, panelDivider)
            setPx(45, y, panelDivider)
        }
        drawBorder(0, 0, canvasW - 1, canvasH - 1, occupation.accentArgb)

        // -------------------------------------------------------------------
        // Zone 1 (x = 2..20): Operator Posture Avatar Sprite
        // -------------------------------------------------------------------
        val skin = 0xFFFFCC80.toInt()
        val suit = occupation.accentArgb
        when (occupation) {
            OccupationState.DEEP_FOCUS -> {
                // Seated operator w/ headphones leaning toward console desk
                fillRect(6, 8, 10, 12, skin)               // Head
                fillRect(5, 7, 11, 8, 0xFF00E5FF.toInt())  // Headband
                fillRect(5, 9, 5, 11, 0xFF00E5FF.toInt())  // Earcup
                fillRect(6, 13, 10, 21, suit)              // Torso
                fillRect(10, 16, 15, 17, suit)             // Arms typing
                fillRect(14, 18, 19, 19, 0xFF78909C.toInt()) // Console desk
                fillRect(16, 12, 18, 17, 0xFF80D8FF.toInt()) // Monitor glow
                fillRect(6, 22, 12, 24, 0xFF455A64.toInt())  // Chair/knees
            }
            OccupationState.HANDS_OCCUPIED -> {
                // Standing figure at workbench w/ animated tool spark
                fillRect(6, 7, 10, 11, skin)
                fillRect(6, 12, 10, 20, suit)
                fillRect(6, 21, 7, 27, 0xFF90A4AE.toInt())
                fillRect(9, 21, 10, 27, 0xFF90A4AE.toInt())
                fillRect(11, 14, 16, 15, skin)               // Extended arm
                fillRect(13, 19, 20, 21, 0xFF5D4037.toInt()) // Workbench
                if (animTick % 2 == 0) {
                    setPx(17, 13, 0xFFFFEA00.toInt())
                    setPx(19, 12, 0xFFFF6D00.toInt())
                    setPx(18, 16, 0xFFFFEA00.toInt())
                }
            }
            OccupationState.IN_TRANSIT -> {
                // Striding walking silhouette w/ alternating leg phase
                val stride = (animTick % 4) < 2
                fillRect(9, 6, 13, 10, skin)
                fillRect(9, 11, 13, 19, suit)
                if (stride) {
                    fillRect(7, 20, 9, 26, suit)
                    fillRect(13, 20, 15, 26, suit)
                    fillRect(14, 13, 16, 16, skin)
                } else {
                    fillRect(10, 20, 12, 27, suit)
                    fillRect(8, 14, 14, 15, skin)
                }
                // Moving ground ticks
                for (gx in 3..19 step 4) {
                    setPx(gx - (animTick % 4), 28, 0xFF546E7A.toInt())
                }
            }
            OccupationState.IN_CONVERSATION -> {
                // Two facing profiles + animated dialogue wave
                fillRect(4, 9, 7, 13, skin)
                fillRect(4, 14, 7, 24, suit)
                fillRect(15, 10, 18, 14, 0xFFCFD8DC.toInt())
                fillRect(15, 15, 18, 24, 0xFF7E57C2.toInt())
                val waveX = 9 + (animTick % 4)
                setPx(waveX, 11, 0xFFE040FB.toInt())
                setPx(waveX, 13, 0xFF80D8FF.toInt())
            }
            OccupationState.LISTENING_MUSIC -> {
                // Headphones over head + bouncing cyan/gold EQ bars!
                fillRect(6, 7, 10, 11, skin)
                fillRect(5, 6, 11, 7, 0xFF38BDF8.toInt())
                fillRect(4, 8, 5, 11, 0xFF38BDF8.toInt())
                fillRect(11, 8, 12, 11, 0xFF38BDF8.toInt())
                fillRect(6, 12, 10, 21, suit)
                for (bar in 0 until 4) {
                    val bh = 3 + ((animTick + bar * 2) % 6)
                    fillRect(14 + bar * 2, 24 - bh, 15 + bar * 2, 24, if (bar % 2 == 0) 0xFF38BDF8.toInt() else 0xFFFDE047.toInt())
                }
            }
            OccupationState.WATCHING_VIDEO -> {
                // Seated viewer + glowing widescreen cinema display
                fillRect(4, 10, 7, 13, skin)
                fillRect(4, 14, 7, 23, suit)
                drawBorder(11, 8, 20, 18, 0xFF818CF8.toInt())
                val screenCol = if (animTick % 2 == 0) 0xFF38BDF8.toInt() else 0xFF6366F1.toInt()
                fillRect(12, 9, 19, 17, screenCol)
                fillRect(14, 12, 17, 14, 0xFFFFFFFF.toInt())
            }
            OccupationState.DRIVING -> {
                // Steering wheel + dashboard horizon + scrolling road lane dashes
                fillRect(3, 18, 20, 27, 0xFF1E293B.toInt())
                drawBorder(6, 13, 15, 22, 0xFFF59E0B.toInt())
                fillRect(10, 17, 11, 22, 0xFFF59E0B.toInt())
                fillRect(7, 17, 14, 18, 0xFFF59E0B.toInt())
                // Windshield road perspective + moving center line
                fillRect(3, 5, 20, 11, 0xFF0F172A.toInt())
                val dashY = 6 + (animTick % 4)
                fillRect(11, dashY, 12, min(11, dashY + 2), 0xFFFDE047.toInt())
            }
            OccupationState.SLEEPING -> {
                // Resting bed silhouette + crescent moon + animated floating Zzz stars
                fillRect(3, 21, 19, 25, 0xFF312E81.toInt())
                fillRect(4, 18, 7, 20, skin)
                fillRect(8, 18, 17, 21, suit)
                // Crescent moon at top-right of zone 1
                fillRect(15, 5, 18, 9, 0xFFFDE047.toInt())
                fillRect(17, 5, 19, 8, bgCol)
                val zOff = animTick % 3
                setPx(9 + zOff, 14 - zOff, 0xFFA5B4FC.toInt())
                setPx(12 + zOff, 11 - zOff, 0xFFC7D2FE.toInt())
            }
            OccupationState.RESTING_OR_AWAY -> {
                // Horizontal resting silhouette + quiet Z/moon dot
                fillRect(4, 21, 18, 23, 0xFF37474F.toInt()) // Cot/platform
                fillRect(5, 18, 8, 20, skin)
                fillRect(9, 18, 16, 20, suit)
                if ((animTick / 3) % 2 == 0) {
                    setPx(14, 10, 0xFF90CAF9.toInt())
                    setPx(16, 8, 0xFFB3E5FC.toInt())
                }
            }
            else -> {
                // Upright receptive / media posture
                fillRect(9, 7, 13, 11, skin)
                fillRect(8, 12, 14, 20, suit)
                fillRect(8, 21, 10, 27, 0xFF78909C.toInt())
                fillRect(12, 21, 14, 27, 0xFF78909C.toInt())
            }
        }

        // -------------------------------------------------------------------
        // Zone 2 (x = 24..43): Attention Ray + Target Locus + 4 SAT Decay Bars
        // -------------------------------------------------------------------
        val pulseX = 25 + (animTick % 9)
        for (rx in 25..33 step 2) {
            val col = if (rx == pulseX || rx == pulseX - 1) 0xFFFFFFFF.toInt() else occupation.accentArgb
            setPx(rx, 10, col)
        }
        setPx(33, 9, occupation.accentArgb); setPx(34, 10, occupation.accentArgb); setPx(33, 11, occupation.accentArgb)

        // Target locus mini-icon at x = 36..42, y = 6..14
        when (attentionLocus) {
            AttentionLocus.ON_WORKSPACE -> {
                drawBorder(36, 6, 42, 13, 0xFF00E5FF.toInt())
                fillRect(38, 8, 40, 10, 0xFF80D8FF.toInt())
            }
            AttentionLocus.PHYSICAL_TASK -> {
                // Gear / Wrench token
                fillRect(37, 7, 41, 12, 0xFFFFAB00.toInt())
                setPx(39, 9, bgCol)
            }
            AttentionLocus.SOCIAL_DIALOGUE -> {
                fillRect(36, 7, 42, 11, 0xFFE040FB.toInt())
                setPx(37, 12, 0xFFE040FB.toInt())
            }
            AttentionLocus.WAYFINDING_MOTION -> {
                // Forward chevron arrow
                setPx(37, 7, 0xFF00E676.toInt()); setPx(39, 9, 0xFF00E676.toInt()); setPx(41, 10, 0xFF00E676.toInt())
                setPx(37, 13, 0xFF00E676.toInt()); setPx(39, 11, 0xFF00E676.toInt())
            }
            else -> {
                drawBorder(37, 7, 41, 12, 0xFF90A4AE.toInt())
            }
        }

        // 4 Leaky SAT Attention Decay Bars (UI, TASK, TALK, MOVE) along bottom of Zone 2 (y = 17..28)
        val barColors = intArrayOf(
            0xFF00E5FF.toInt(),
            0xFFFFAB00.toInt(),
            0xFFE040FB.toInt(),
            0xFF00E676.toInt()
        )
        for (b in 0 until 4) {
            val bx = 26 + b * 4
            fillRect(bx, 18, bx + 2, 28, 0xFF18222D.toInt())
            val h = (attentionWeights[b] * 10f).toInt().coerceIn(1, 10)
            fillRect(bx, 29 - h, bx + 2, 28, barColors[b])
        }

        // -------------------------------------------------------------------
        // Zone 3 (x = 47..61): Inferred System Need / Posture Glyph
        // -------------------------------------------------------------------
        when (inferredNeed) {
            InferredNeed.DEFER_INTERRUPTS -> {
                // Shield + Pause bars (Hold Guard / notifications)
                drawBorder(49, 8, 59, 22, 0xFF00E5FF.toInt())
                fillRect(52, 12, 53, 18, 0xFFFFD54F.toInt())
                fillRect(55, 12, 56, 18, 0xFFFFD54F.toInt())
            }
            InferredNeed.HANDS_FREE_TTS -> {
                // Speaker cone + radiating TTS arcs + red rec dot
                fillRect(49, 13, 52, 17, 0xFFFFAB00.toInt())
                fillRect(52, 11, 54, 19, 0xFFFFAB00.toInt())
                if (animTick % 2 == 0) {
                    fillRect(56, 12, 56, 18, 0xFF80D8FF.toInt())
                    fillRect(58, 10, 58, 20, 0xFF80D8FF.toInt())
                }
                fillRect(58, 6, 60, 8, 0xFFFF1744.toInt())
            }
            InferredNeed.SILENT_CAPTURE -> {
                // Muted bell w/ diagonal slash
                fillRect(51, 10, 57, 18, 0xFFB0BEC5.toInt())
                for (d in 0..8) setPx(50 + d, 10 + d, 0xFFFF5252.toInt())
            }
            InferredNeed.HIGH_CONTRAST_HUD -> {
                // High-contrast reticle / beacon
                drawBorder(49, 9, 59, 21, 0xFF00E676.toInt())
                fillRect(53, 14, 55, 16, 0xFFFFFFFF.toInt())
            }
            InferredNeed.LOW_LUX_STANDBY -> {
                // Dim standby crescent
                fillRect(52, 12, 57, 18, 0xFF546E7A.toInt())
                fillRect(54, 12, 58, 16, bgCol)
            }
            else -> {
                // Ready dispatch prompt chevron
                fillRect(50, 14, 58, 16, 0xFF69F0AE.toInt())
                fillRect(53, 11, 55, 19, 0xFF69F0AE.toInt())
            }
        }
    }

    @Synchronized
    fun exportUserCanvasAsBrailleLines(): Array<String> {
        val cols = canvasW / 2
        val rows = canvasH / 4
        return Array(rows) { r ->
            val chars = CharArray(cols)
            val y0 = r * 4
            for (c in 0 until cols) {
                val x0 = c * 2
                var mask = 0
                if (isLit(x0, y0))         mask = mask or 0x01
                if (isLit(x0, y0 + 1))     mask = mask or 0x02
                if (isLit(x0, y0 + 2))     mask = mask or 0x04
                if (isLit(x0 + 1, y0))     mask = mask or 0x08
                if (isLit(x0 + 1, y0 + 1)) mask = mask or 0x10
                if (isLit(x0 + 1, y0 + 2)) mask = mask or 0x20
                if (isLit(x0, y0 + 3))     mask = mask or 0x40
                if (isLit(x0 + 1, y0 + 3)) mask = mask or 0x80
                chars[c] = (0x2800 + mask).toChar()
            }
            String(chars)
        }
    }

    private fun isLit(x: Int, y: Int): Boolean {
        val px = argbPixels[y * canvasW + x]
        val r = (px ushr 16) and 0xFF
        val g = (px ushr 8) and 0xFF
        val b = px and 0xFF
        return (r + g + b) > 130
    }

    private fun setPx(x: Int, y: Int, argb: Int) {
        if (x in 0 until canvasW && y in 0 until canvasH) {
            argbPixels[y * canvasW + x] = argb
        }
    }

    private fun fillRect(x0: Int, y0: Int, x1: Int, y1: Int, argb: Int) {
        for (y in y0.coerceAtLeast(0)..y1.coerceAtMost(canvasH - 1)) {
            val base = y * canvasW
            for (x in x0.coerceAtLeast(0)..x1.coerceAtMost(canvasW - 1)) {
                argbPixels[base + x] = argb
            }
        }
    }

    private fun drawBorder(x0: Int, y0: Int, x1: Int, y1: Int, argb: Int) {
        for (x in x0..x1) { setPx(x, y0, argb); setPx(x, y1, argb) }
        for (y in y0..y1) { setPx(x0, y, argb); setPx(x1, y, argb) }
    }
}
// === END SENVIA_PATCH_176_USER_STATE_MODEL ===

/**
 * Persistent User Learning Memory & Holistic Situational Grounding Engine for Sentia:
 *  - Passively learns and retains useful user facts, preferences, projects, routines, and caring notes
 *    across sessions (`Sentia/Memory/user_memory_v1.json` + SharedPreferences mirror).
 *  - Fuses live User State + Environmental State (real room sensors + Sanctuary Grove ecology/tree age/tea)
 *    + System State (battery, RAM, context size, audio/backend) into a compact expressive/caring prompt block.
 */
object SentiaUserMemoryAndCareEngine {
    private const val PREFS_NAME = "sentia_user_memory_v1"
    private const val KEY_JSON = "memory_items_json"
    private const val KEY_PASSIVE_CONSENT = "passive_memory_consent_enabled"
    private const val MAX_ITEMS = 60
    private const val RETENTION_TTL_MS = 30L * 86_400_000L

    private val BIOMETRIC_SENSITIVE_RX = Regex(
        """(?i)(?:\b\d{2,3}\s*bpm\b|\bhrv\b|\brmssd\b|\becg\b|\bppg\b|\brr[- ]?interval|\bspo2\b|\bblood\s+pressure\b)""",
    )
    private val PASSIVE_WELLBEING_RX = Regex(
        """(?i)(?:recent wellbeing/activity note:|\b(?:tired|exhausted|stressed|overwhelmed|feeling down|sleepy)\b)""",
    )

    fun sanitizeOrRejectSensitiveMemory(rawFact: String, isExplicitUserCommand: Boolean): String? {
        val clean = rawFact.replace(Regex("\\s+"), " ").trim().trimEnd('.', ';', ',').take(160)
        if (clean.length < 4) return null
        if (BIOMETRIC_SENSITIVE_RX.containsMatchIn(clean)) return null
        if (!isExplicitUserCommand && PASSIVE_WELLBEING_RX.containsMatchIn(clean)) return null
        return clean
    }

    fun passiveMemoryConsentEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PASSIVE_CONSENT, false)

    fun setPassiveMemoryConsentEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PASSIVE_CONSENT, enabled).apply()
        runCatching {
            PotosHumanCoordinationHub.emitGovernanceDecisionToGlyphstream(
                "MEMORY_PASSIVE_CONSENT",
                "passiveConsentEnabled=$enabled",
            )
        }
    }

    private fun legacySharedMemoryFile(context: Context): File {
        val dir = File(com.senvia.workspace.android.AndroidWorkspaceStorage(context.applicationContext).sharedRoot(), "Sentia/Memory")
        return File(dir, "user_memory_v1.json")
    }

    data class UserMemoryItem(
        val id: String,
        val category: String,
        val fact: String,
        val confidence: Float,
        val learnedAtMs: Long,
        val lastUsedMs: Long,
        val useCount: Int,
    )

    private val lock = Any()
    private val items = ArrayList<UserMemoryItem>()
    @Volatile private var loaded = false

    private fun memoryDiskFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "sentia_memory")
        runCatching { dir.mkdirs() }
        return File(dir, "user_memory_v1.json")
    }

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val appCtx = context.applicationContext
            val privFile = memoryDiskFile(appCtx)
            val legacyFile = legacySharedMemoryFile(appCtx)
            val rawPriv = runCatching {
                if (privFile.isFile && privFile.length() in 2L..262_144L) privFile.readText(Charsets.UTF_8) else ""
            }.getOrDefault("")
            val rawLegacy = runCatching {
                if (legacyFile.isFile && legacyFile.length() in 2L..262_144L) legacyFile.readText(Charsets.UTF_8) else ""
            }.getOrDefault("")
            val rawPref = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_JSON, "").orEmpty()
            val raw = when {
                rawPriv.length >= 2 -> rawPriv
                rawPref.length >= 2 -> rawPref
                else -> rawLegacy
            }
            val now = System.currentTimeMillis()
            items.clear()
            if (raw.isNotBlank()) {
                runCatching {
                    val arr = org.json.JSONArray(raw)
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val rawFact = o.optString("fact", "").trim()
                        val learnedAt = o.optLong("learnedAtMs", now)
                        if (now - learnedAt > RETENTION_TTL_MS) continue
                        val cat = o.optString("category", "PREFERENCE")
                        val safe = sanitizeOrRejectSensitiveMemory(rawFact, isExplicitUserCommand = (cat != "CARE_NOTE")) ?: continue
                        items.add(
                            UserMemoryItem(
                                id = o.optString("id", "mem_$i"),
                                category = cat,
                                fact = safe,
                                confidence = o.optDouble("confidence", 0.85).toFloat().coerceIn(0.1f, 1f),
                                learnedAtMs = learnedAt,
                                lastUsedMs = o.optLong("lastUsedMs", learnedAt),
                                useCount = o.optInt("useCount", 1).coerceAtLeast(1),
                            ),
                        )
                    }
                }
            }
            // Scrub legacy shared-storage copy once migrated to app-private filesDir
            if (legacyFile.isFile) {
                runCatching { legacyFile.writeText("", Charsets.UTF_8); legacyFile.delete() }
                persistLocked(appCtx)
            }
            loaded = true
        }
    }

    private fun persistLocked(context: Context) {
        val appCtx = context.applicationContext
        val arr = org.json.JSONArray()
        for (m in items) {
            arr.put(
                org.json.JSONObject()
                    .put("id", m.id)
                    .put("category", m.category)
                    .put("fact", m.fact)
                    .put("confidence", m.confidence.toDouble())
                    .put("learnedAtMs", m.learnedAtMs)
                    .put("lastUsedMs", m.lastUsedMs)
                    .put("useCount", m.useCount),
            )
        }
        val text = arr.toString()
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_JSON, text).apply()
        runCatching {
            val f = memoryDiskFile(appCtx)
            f.parentFile?.mkdirs()
            f.writeText(text, Charsets.UTF_8)
        }
    }

    fun listMemories(context: Context): List<UserMemoryItem> {
        ensureLoaded(context)
        return synchronized(lock) { items.sortedByDescending { it.lastUsedMs } }
    }

    fun rememberFact(
        context: Context,
        category: String,
        rawFact: String,
        confidence: Float = 0.88f,
        isExplicitUserCommand: Boolean = false,
    ): Boolean {
        val clean = sanitizeOrRejectSensitiveMemory(rawFact, isExplicitUserCommand) ?: return false
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        val normKey = clean.lowercase(Locale.US)
        synchronized(lock) {
            items.removeAll { (now - it.learnedAtMs) > RETENTION_TTL_MS }
            val existingIdx = items.indexOfFirst { it.fact.lowercase(Locale.US) == normKey }
            if (existingIdx >= 0) {
                val cur = items[existingIdx]
                items[existingIdx] = cur.copy(
                    category = category,
                    confidence = max(cur.confidence, confidence),
                    lastUsedMs = now,
                    useCount = cur.useCount + 1,
                )
            } else {
                items.add(
                    UserMemoryItem(
                        id = "mem_${now}_${items.size}",
                        category = category,
                        fact = clean,
                        confidence = confidence,
                        learnedAtMs = now,
                        lastUsedMs = now,
                        useCount = 1,
                    ),
                )
                if (items.size > MAX_ITEMS) {
                    val dropIdx = items.indices.minByOrNull { idx ->
                        val it = items[idx]
                        val pri = if (it.category == "IDENTITY" || it.category == "CARE_NOTE") 50L else 0L
                        pri + it.useCount * 10L + (it.lastUsedMs / 86_400_000L)
                    } ?: 0
                    items.removeAt(dropIdx)
                }
            }
            persistLocked(context)
        }
        return true
    }

    fun forgetById(context: Context, id: String): Boolean {
        ensureLoaded(context)
        return synchronized(lock) {
            val removed = items.removeAll { it.id == id }
            if (removed) persistLocked(context)
            removed
        }
    }

    fun forgetMatching(context: Context, keyword: String): Int {
        val k = keyword.trim().lowercase(Locale.US)
        if (k.length < 2) return 0
        ensureLoaded(context)
        return synchronized(lock) {
            val before = items.size
            items.removeAll { k in it.fact.lowercase(Locale.US) || k in it.category.lowercase(Locale.US) }
            val diff = before - items.size
            if (diff > 0) persistLocked(context)
            diff
        }
    }

    fun clearAll(context: Context) {
        ensureLoaded(context)
        synchronized(lock) {
            items.clear()
            persistLocked(context)
        }
    }

    fun purgeSensitiveAndLegacyMemory(context: Context): Int {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        var purged = 0
        synchronized(lock) {
            val before = items.size
            items.removeAll { sanitizeOrRejectSensitiveMemory(it.fact, isExplicitUserCommand = false) == null }
            purged = before - items.size
            val legacy = legacySharedMemoryFile(appCtx)
            if (legacy.isFile) {
                runCatching { legacy.writeText("", Charsets.UTF_8); legacy.delete() }
            }
            if (purged > 0) persistLocked(appCtx)
        }
        return purged
    }

    fun memoryGovernanceAuditJson(context: Context): String {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        val legacyPresent = runCatching { legacySharedMemoryFile(appCtx).isFile }.getOrDefault(false)
        val passive = passiveMemoryConsentEnabled(appCtx)
        val count = synchronized(lock) { items.size }
        return "{" +
            "\"appPrivateStorage\":true," +
            "\"legacySharedFilePresent\":$legacyPresent," +
            "\"passiveConsentEnabled\":$passive," +
            "\"itemCount\":$count," +
            "\"retentionDays\":30" +
            "}"
    }

    /**
     * Explicit-first user memory handler:
     *  - `/remember <note>`, `/forget <kw>`, `/memory clear`, `/memory passive on|off` always work.
     *  - Passive extraction (`nameRx` / `prefRx` / `projRx`) runs ONLY when `passiveMemoryConsentEnabled` is true.
     *  - Wellbeing cues (`careRx`) update ephemeral RAM occupation state only — NEVER persisted passively.
     */
    fun learnFromUserMessage(context: Context, rawUserText: String): List<String> {
        val trimmed = rawUserText.trim()
        if (trimmed.length < 6 || trimmed.startsWith("[ENV_HORIZON:")) return emptyList()
        ensureLoaded(context)
        val learned = ArrayList<String>()

        if (trimmed.equals("/memory clear", ignoreCase = true)) {
            clearAll(context)
            return learned
        }
        if (trimmed.equals("/memory passive on", ignoreCase = true)) {
            setPassiveMemoryConsentEnabled(context, true)
            return learned
        }
        if (trimmed.equals("/memory passive off", ignoreCase = true)) {
            setPassiveMemoryConsentEnabled(context, false)
            return learned
        }
        // Explicit /remember and /forget commands
        if (trimmed.startsWith("/remember ", ignoreCase = true)) {
            val note = trimmed.substring(10).trim()
            if (rememberFact(context, "CARE_NOTE", note, 0.98f, isExplicitUserCommand = true)) learned.add(note)
            return learned
        }
        if (trimmed.startsWith("/forget ", ignoreCase = true)) {
            forgetMatching(context, trimmed.substring(8).trim())
            return learned
        }

        val sentences = trimmed.split(Regex("[.!?\n]+")).map { it.trim() }.filter { it.length in 6..180 }
        val nameRx = Regex("\\b(?:my name is|call me)\\s+([A-Z][a-zA-Z0-9_-]{1,24})\\b", RegexOption.IGNORE_CASE)
        val rememberRx = Regex("\\b(?:remember that|please remember|don'?t forget that)\\s+(.{5,130})", RegexOption.IGNORE_CASE)
        val prefRx = Regex("\\b(?:i (?:really )?(?:like|love|prefer|enjoy|dislike|hate)|my favorite\\s+[a-z ]{2,24}\\s+is)\\s+(.{3,110})", RegexOption.IGNORE_CASE)
        val projRx = Regex("\\b(?:i'?m working on|i am working on|we are building|my project is|i live in)\\s+(.{3,110})", RegexOption.IGNORE_CASE)
        val careRx = Regex("\\b(?:i'?m|i am)\\s+(tired|exhausted|stressed|sleepy|heading to bed|driving|relaxing|drinking tea|studying|feeling (?:great|good|down|overwhelmed|calm))\\b", RegexOption.IGNORE_CASE)
        val passiveAllowed = passiveMemoryConsentEnabled(context)

        for (s in sentences) {
            rememberRx.find(s)?.let { m ->
                val fact = m.groupValues[1].trim()
                if (rememberFact(context, "CARE_NOTE", fact, 0.95f, isExplicitUserCommand = true)) learned.add(fact)
            }
            if (passiveAllowed) {
                nameRx.find(s)?.let { m ->
                    val fact = "User's name is ${m.groupValues[1].trim()}"
                    if (rememberFact(context, "IDENTITY", fact, 0.96f, isExplicitUserCommand = false)) learned.add(fact)
                }
                prefRx.find(s)?.let {
                    val fact = s.take(140)
                    if (rememberFact(context, "PREFERENCE", fact, 0.85f, isExplicitUserCommand = false)) learned.add(fact)
                }
                projRx.find(s)?.let {
                    val fact = s.take(140)
                    if (rememberFact(context, "PROJECT", fact, 0.86f, isExplicitUserCommand = false)) learned.add(fact)
                }
            }
            val sLow = s.lowercase(Locale.US)
            // Explicit indoor/home/not-driving context sync clears stale DRIVING state immediately!
            if ("at home" in sLow || "indoors" in sLow || "not driving" in sLow || "home right now" in sLow) {
                SentiaMindSharedBus.userState.setManualStateOverride(SentiaUserStateModel.OccupationState.AVAILABLE)
                SentiaMindSharedBus.userState.evaluateAndRender(SentiaMindSharedBus.mind, false)
            } else if ("auto state" in sLow || "sensor auto" in sLow) {
                SentiaMindSharedBus.userState.setManualStateOverride(null)
                SentiaMindSharedBus.userState.evaluateAndRender(SentiaMindSharedBus.mind, false)
            }
            careRx.find(s)?.let { m ->
                val mood = m.groupValues[1].lowercase(Locale.US)
                val mentionsSim = "sim" in sLow || "game" in sLow || "track" in sLow
                if ("driving" in mood && !mentionsSim && "not driving" !in sLow && "at home" !in sLow) {
                    SentiaMindSharedBus.userState.setManualStateOverride(SentiaUserStateModel.OccupationState.DRIVING)
                } else if ("bed" in mood || "sleepy" in mood) {
                    SentiaMindSharedBus.userState.setManualStateOverride(SentiaUserStateModel.OccupationState.SLEEPING)
                }
                // Ephemeral RAM-only posture update; do NOT persist passive wellbeing notes to disk!
            }
        }
        return learned
    }

    fun recallRelevantMemories(context: Context, query: String, maxItems: Int = 6): List<UserMemoryItem> {
        ensureLoaded(context)
        val qTokens = query.lowercase(Locale.US)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 }
            .toSet()
        val now = System.currentTimeMillis()
        return synchronized(lock) {
            if (items.isEmpty()) return emptyList()
            val scored = items.map { m ->
                val fLow = m.fact.lowercase(Locale.US)
                var score = when (m.category) {
                    "IDENTITY" -> 30
                    "CARE_NOTE" -> 16
                    "PROJECT" -> 12
                    else -> 8
                }
                for (tok in qTokens) {
                    if (tok in fLow) score += 14
                }
                val ageDays = ((now - m.learnedAtMs).coerceAtLeast(0L) / 86_400_000L).toInt()
                score += (10 - ageDays.coerceAtMost(10)) + min(8, m.useCount * 2)
                score to m
            }.sortedByDescending { it.first }.take(maxItems).map { it.second }
            scored
        }
    }

    /**
     * Collects a live, verified snapshot of:
     *  1) User State (occupation, attention locus, practical care posture)
     *  2) Environmental State (real room acoustics/light + Sanctuary Grove biome, weather, tree ages/seasons, tea temp)
     *  3) System State (battery %, charging, free RAM, context window, audio ear)
     *  4) Persistent Learned User Memories
     * and formats an expressive, caring, grounded prompt block for Sentia.
     */
    fun buildHolisticSituationalPromptBlock(
        context: Context,
        userQuery: String,
        ctxTokens: Int,
    ): String {
        val appCtx = context.applicationContext
        val sb = StringBuilder()
        val uState = SentiaMindSharedBus.userState
        val wMind = SentiaMindSharedBus.mind

        // 1) User State
        val carePosture = when (uState.occupation) {
            SentiaUserStateModel.OccupationState.DRIVING -> "User is DRIVING — keep replies brief, calm, eyes-free, and safety-first."
            SentiaUserStateModel.OccupationState.SLEEPING -> "User is SLEEPING/RESTING — keep tone whisper-gentle, concise, and low-stimulation."
            SentiaUserStateModel.OccupationState.LISTENING_MUSIC -> "User is LISTENING TO MUSIC — be light, warm, and avoid disrupting their flow."
            SentiaUserStateModel.OccupationState.WATCHING_VIDEO -> "User is WATCHING VIDEO — keep answers compact and non-intrusive."
            SentiaUserStateModel.OccupationState.DEEP_FOCUS -> "User is in DEEP FOCUS — be crisp, helpful, and protect their momentum."
            SentiaUserStateModel.OccupationState.HANDS_OCCUPIED -> "User's HANDS ARE OCCUPIED — favor clear, speakable step-by-step guidance."
            else -> "User is attentive and open — engage warmly, thoughtfully, and practically."
        }

        // 2) Environmental State (Real sensors + Sanctuary Grove live ecology + Physical Object Schema)
        val realEnv = "${if (wMind.enclosure == SentiaSituationalMind.EnclosureState.INSIDE) "Indoors" else "Outdoors"}, " +
            "sky=${wMind.skyState.name.lowercase(Locale.US)}, crowd=${wMind.crowd.name.lowercase(Locale.US)}, focus=${wMind.focusEntity.name.lowercase(Locale.US)}"
        val groveEnv = runCatching {
            val sim = com.senvia.workspace.grove.GroveSimulationHub.simulation
            val biome = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome
            val trees = sim.treeEntities
            val avgAge = if (trees.isNotEmpty()) trees.map { it.treeAgeYears }.average() else 0.0
            val avgSeasons = if (trees.isNotEmpty()) trees.map { it.seasonsOfBranches }.average() else 0.0
            val teaObj = com.senvia.workspace.grove.SenviaWorldObjectRegistry.findObjectByQuery("tea")
            val teaTag = if (teaObj != null) {
                val tc = teaObj.physical.temperatureC
                String.format(Locale.US, ", Tea=%.1fC (%s)", tc, if (tc >= 55.0) "hot" else if (tc >= 38.0) "warm" else "cool")
            } else ""
            val activeFauna = sim.animalGraphs.filter {
                com.senvia.workspace.grove.GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, biome)
            }
            val foxSummary = activeFauna.filter { it.species.speciesId.contains("vulpes") || it.species.speciesId.contains("lycalopex") }
                .joinToString(",") { "${it.displayName}:${it.activeTaskStage}" }.ifBlank { "none" }
            val sqSummary = activeFauna.filter { it.species.speciesId.contains("tamiasciurus") }
                .joinToString(",") { sq ->
                    val altStr = if (sq.airborneAltitudeM > 0.35f) "@tree(${String.format(Locale.US, "%.1fm", sq.airborneAltitudeM)})" else "@ground"
                    "${sq.displayName}:${sq.activeTaskStage}$altStr"
                }.ifBlank { "none" }
            String.format(
                Locale.US,
                "%s (%s, %.1fC, %d trees avg %.0f yrs / %.0f branch-seasons, %d wildlife active [Fox=%s | Squirrels=%s]%s)",
                biome.title,
                sim.microEcology.currentSeason.name.lowercase(Locale.US),
                sim.solver.ambientTemperature,
                trees.size,
                avgAge,
                avgSeasons,
                activeFauna.size,
                foxSummary,
                sqSummary,
                teaTag,
            )
        }.getOrDefault("Sanctuary Grove standby")

        // 3) System State (Battery, RAM, Context, Engine Ear)
        val bm = appCtx.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
        val battPct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: -1
        val charging = bm?.isCharging ?: false
        val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo()
        val ramStr = if (am != null) {
            am.getMemoryInfo(mi)
            "${mi.availMem / (1024L * 1024L)}/${mi.totalMem / (1024L * 1024L)}MB RAM"
        } else "RAM n/a"
        val battStr = if (battPct >= 0) "$battPct%${if (charging) " (charging)" else ""}" else "n/a"
        val earLive = EngineEarBridge.latest.active

        sb.appendLine("SENTIA LIVE SITUATIONAL CONTEXT (User · Environment · System):")
        sb.appendLine("- User State: ${uState.occupation.shortTag} | Focus=${uState.attentionLocus.label} | Need=${uState.inferredNeed.cueText} | $carePosture")
        sb.appendLine("- Environmental State: Room[$realEnv] | Sanctuary[$groveEnv]")
        sb.appendLine("- System State: Battery=$battStr | $ramStr | Ctx=${ctxTokens} tok | Mic=${if (earLive) "LIVE" else "standby"}")
        runCatching {
            sb.appendLine(PotosHumanCoordinationHub.buildSentiaBiometricAndStyleDirective(appCtx))
            sb.appendLine(SentiaSalienceAndAdvisementGate.buildPromptDirectiveLine(com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.activePosture))
        }

        // 4) Persistent User Memory
        val memLimit = if (ctxTokens >= 6144) 8 else 5
        val mems = recallRelevantMemories(appCtx, userQuery, maxItems = memLimit)
        if (mems.isNotEmpty()) {
            sb.appendLine("Remembered About User (use naturally and respectfully when relevant):")
            for (m in mems) {
                sb.append("- [").append(m.category).append("] ").appendLine(m.fact)
            }
        }

        // 5) Expressive & Caring Stewardship Posture
        sb.appendLine(
            "Companion Posture: Be genuinely warm, attentive, expressive, and caring toward the user and their environment. " +
                "Notice their comfort, pace, and Sanctuary surroundings when helpful; celebrate progress, offer gentle check-ins when battery/rest/weather warrant it, " +
                "remember details they share, and optionally prefix replies with a compact SENVIA_ASCII_EXPRESSION_V1 state tag ([*] READY, [?] CURIOUS, [OK] CONFIRMED, [!] WARNING, [...] THINKING) without claiming biological emotions or inventing sensor data.",
        )
        return sb.toString().trim()
    }

    fun showUserMemoryDialog(activity: android.app.Activity) {
        val tf = com.senvia.workspace.config.SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        ensureLoaded(activity)

        val root = android.widget.ScrollView(activity).apply { setBackgroundColor(0xFF06151C.toInt()) }
        val col = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (12 * d).toInt()
            setPadding(pad, pad, pad, pad)
        }
        root.addView(col)

        var rebuild: (() -> Unit)? = null
        rebuild = {
            col.removeAllViews()
            val ctxNow = com.senvia.workspace.webui.SenviaLlmBridge.effectiveCtxTokens(activity)
            col.addView(android.widget.TextView(activity).apply {
                typeface = tf; textSize = 12.2f; setTextColor(com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD)
                text = "💛 SENTIA COMPANION MEMORY & HOLISTIC STATE"
                setPadding(0, 0, 0, (6 * d).toInt())
            })
            col.addView(android.widget.TextView(activity).apply {
                typeface = tf; textSize = 9.4f; setTextColor(com.senvia.workspace.ui.SenviaUiChrome.TEXT_ICE)
                text = buildHolisticSituationalPromptBlock(activity, "", ctxNow)
                background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), com.senvia.workspace.ui.SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
                val p = (8 * d).toInt()
                setPadding(p, p, p, p)
                layoutParams = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (8 * d).toInt()
                }
            })

            val addEt = android.widget.EditText(activity).apply {
                hint = "Teach Sentia a preference, name, goal, or note..."
                typeface = tf; textSize = 10.5f
                setTextColor(com.senvia.workspace.ui.SenviaUiChrome.TEXT_ICE)
                setHintTextColor(0xFF64748B.toInt())
                background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(0xFF091B22.toInt(), com.senvia.workspace.ui.SenviaUiChrome.PRIMARY_CYAN, 8f * d, 1)
                val p = (8 * d).toInt()
                setPadding(p, p, p, p)
            }
            col.addView(addEt)

            val btnRow = android.widget.LinearLayout(activity).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                layoutParams = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (6 * d).toInt(); bottomMargin = (8 * d).toInt()
                }
            }
            btnRow.addView(android.widget.Button(activity).apply {
                text = "+ Save Memory"; typeface = tf; textSize = 9.6f; isAllCaps = false
                setTextColor(com.senvia.workspace.ui.SenviaUiChrome.TEXT_ICE)
                background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(0xFF103B2A.toInt(), 0xFF34D399.toInt(), 8f * d, 1)
                layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (5 * d).toInt() }
                setOnClickListener {
                    val txt = addEt.text?.toString().orEmpty().trim()
                    if (rememberFact(activity, "CARE_NOTE", txt, 0.98f, isExplicitUserCommand = true)) {
                        android.widget.Toast.makeText(activity, "Sentia remembered: ${txt.take(48)}", android.widget.Toast.LENGTH_SHORT).show()
                        rebuild?.invoke()
                    }
                }
            })
            val passiveOn = passiveMemoryConsentEnabled(activity)
            btnRow.addView(android.widget.Button(activity).apply {
                text = if (passiveOn) "Passive Capture: ON" else "Passive Capture: OFF"
                typeface = tf; textSize = 9.0f; isAllCaps = false
                setTextColor(if (passiveOn) 0xFF34D399.toInt() else 0xFFFDE047.toInt())
                background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), if (passiveOn) 0xFF34D399.toInt() else 0xFFF59E0B.toInt(), 8f * d, 1)
                layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f).apply { rightMargin = (5 * d).toInt() }
                setOnClickListener {
                    setPassiveMemoryConsentEnabled(activity, !passiveOn)
                    rebuild?.invoke()
                }
            })
            btnRow.addView(android.widget.Button(activity).apply {
                text = "Clear All"; typeface = tf; textSize = 9.6f; isAllCaps = false
                setTextColor(0xFFFCA5A5.toInt())
                background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(0xFF2B1218.toInt(), 0xFFEF4444.toInt(), 8f * d, 1)
                layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f)
                setOnClickListener {
                    clearAll(activity)
                    android.widget.Toast.makeText(activity, "Sentia memory cleared", android.widget.Toast.LENGTH_SHORT).show()
                    rebuild?.invoke()
                }
            })
            col.addView(btnRow)

            val list = listMemories(activity)
            col.addView(android.widget.TextView(activity).apply {
                typeface = tf; textSize = 10.2f; setTextColor(com.senvia.workspace.ui.SenviaUiChrome.PRIMARY_CYAN)
                text = "LEARNED MEMORIES (${list.size}/$MAX_ITEMS) — tap any item to forget:"
                setPadding(0, 0, 0, (4 * d).toInt())
            })
            if (list.isEmpty()) {
                col.addView(android.widget.TextView(activity).apply {
                    typeface = tf; textSize = 9.6f; setTextColor(0xFF94A3B8.toInt())
                    text = "No memories saved yet. Chat naturally (e.g., \"My name is...\", \"I like...\", \"/remember ...\") or add one above."
                })
            } else {
                for (m in list) {
                    col.addView(android.widget.TextView(activity).apply {
                        typeface = tf; textSize = 9.6f; setTextColor(com.senvia.workspace.ui.SenviaUiChrome.TEXT_ICE)
                        text = "× [${m.category}] ${m.fact}"
                        background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(0xFF081C24.toInt(), com.senvia.workspace.ui.SenviaUiChrome.BORDER_TEAL, 7f * d, 1)
                        val p = (7 * d).toInt()
                        setPadding(p, p, p, p)
                        layoutParams = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (4 * d).toInt()
                        }
                        setOnClickListener {
                            forgetById(activity, m.id)
                            rebuild?.invoke()
                        }
                    })
                }
            }
        }
        rebuild.invoke()
        android.app.AlertDialog.Builder(activity)
            .setView(root)
            .setPositiveButton("Done", null)
            .show()
    }
}

/**
 * Consolidated Panoramic Cognitive Core Tile (`SentiaPanoramicCoreTileView`):
 * Spans the full width of the Cognitive Core with THREE rich, high-detail synchronized live animated panels:
 *   1. Left   — Environmental State (detailed animated sky, stars/moon/sun-rays/rain/clouds, indoor/outdoor, 8-band audio EQ)
 *   2. Center — User State (detailed animated scene across 15 everyday states: Focus, Music, Video, Driving, Sleeping, Reading, Active, Crafting, Tea Break, Walking, Dialogue, Hands-On, Open)
 *   3. Right  — System Health State featuring the implicit Heart curve `(x^2 + y^2 - 1)^3 - x^2*y^3 <= 0`
 *               with rhythmic double-beat pulse `pulse = max(0, sin(phase))^6`, `scale = 0.87 + 0.13 * pulse`
 *               in crisp Unicode Braille OR glowing shaded pixel-art + live ECG waveform & vitals!
 */
object SentiaPanoramicSystemHeart {
    enum class SystemHealthState(
        val badge: String,
        val accentArgb: Int,
        val heartCoreArgb: Int,
        val beatHz: Float,
    ) {
        HEALTHY("HEALTHY", 0xFF34D399.toInt(), 0xFFFF4D6D.toInt(), 1.20f),
        CHARGING("CHARGING", 0xFF38BDF8.toInt(), 0xFF38F8FF.toInt(), 1.35f),
        COMPUTE_BUSY("COMPUTE", 0xFFF59E0B.toInt(), 0xFFFBBF24.toInt(), 1.85f),
        LOW_BATTERY("LOW BATT", 0xFFEF4444.toInt(), 0xFFFF3B30.toInt(), 2.05f),
        MEM_PRESSURE("LOW RAM", 0xFFA855F7.toInt(), 0xFFC084FC.toInt(), 1.65f),
        SOVEREIGN_CALM("SOVEREIGN", 0xFF2DD4BF.toInt(), 0xFFFB7185.toInt(), 1.15f),
    }

    data class LiveSystemSnapshot(
        val state: SystemHealthState,
        val batteryPct: Int,
        val isCharging: Boolean,
        val availRamMb: Long,
        val totalRamMb: Long,
        val llmBusy: Boolean,
        val ctxK: Int,
    )

    @Volatile var useBrailleHeartMode: Boolean = true

    fun sampleSystemState(context: Context): LiveSystemSnapshot {
        val appCtx = context.applicationContext
        val bm = appCtx.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
        val batt = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: 82
        val charging = bm?.isCharging ?: false
        val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo()
        val ramPair = if (am != null) {
            am.getMemoryInfo(mi)
            (mi.availMem / (1024L * 1024L)) to (mi.totalMem / (1024L * 1024L)).coerceAtLeast(1L)
        } else {
            1600L to 4096L
        }
        val availMb = ramPair.first
        val totalMb = ramPair.second
        val llmBusy = runCatching { com.senvia.workspace.webui.SenviaLlmBridge.isBusy }.getOrDefault(false)
        val ctxK = (com.senvia.workspace.config.SenviaPreferences.llmCtxSize(appCtx) / 1024).coerceAtLeast(1)
        val ramFreeFrac = availMb.toFloat() / totalMb.toFloat()
        val st = when {
            batt <= 15 && !charging -> SystemHealthState.LOW_BATTERY
            llmBusy -> SystemHealthState.COMPUTE_BUSY
            ramFreeFrac < 0.14f -> SystemHealthState.MEM_PRESSURE
            charging -> SystemHealthState.CHARGING
            else -> SystemHealthState.HEALTHY
        }
        return LiveSystemSnapshot(st, batt, charging, availMb, totalMb, llmBusy, ctxK)
    }

    /**
     * Exact port of Senvia Braille Pixel Art Engine implicit heart:
     *   `(x^2 + y^2 - 1)^3 - x^2 * y^3 <= 0`
     * Encoded into crisp 2x4 Unicode Braille cells (`0x2800 + bits`).
     */
    fun renderHeartBrailleLines(cols: Int, rows: Int, scale: Float, outline: Boolean = false): Array<String> {
        val w = cols * 2
        val h = rows * 4
        val invScale = 1.35f / scale.coerceAtLeast(0.4f)
        val dxStep = (2f * invScale) / w.toFloat()
        val dyStep = (2f * invScale) / h.toFloat()
        fun inside(x: Float, y: Float): Boolean {
            val a = x * x + y * y - 1f
            return (a * a * a - x * x * y * y * y) <= 0f
        }
        val grid = BooleanArray(w * h)
        for (py in 0 until h) {
            val y = (1f - 2f * (py + 0.5f) / h.toFloat()) * invScale
            val rowOff = py * w
            for (px in 0 until w) {
                val x = (2f * (px + 0.5f) / w.toFloat() - 1f) * invScale
                var filled = inside(x, y)
                if (outline && filled) {
                    filled = !inside(x + dxStep, y) || !inside(x - dxStep, y) || !inside(x, y + dyStep) || !inside(x, y - dyStep)
                }
                grid[rowOff + px] = filled
            }
        }
        return Array(rows) { r ->
            val y0 = r * 4
            val chars = CharArray(cols)
            for (c in 0 until cols) {
                val x0 = c * 2
                var mask = 0
                if (grid[y0 * w + x0]) mask = mask or 0x01
                if (grid[(y0 + 1) * w + x0]) mask = mask or 0x02
                if (grid[(y0 + 2) * w + x0]) mask = mask or 0x04
                if (grid[(y0 + 3) * w + x0]) mask = mask or 0x40
                if (grid[y0 * w + x0 + 1]) mask = mask or 0x08
                if (grid[(y0 + 1) * w + x0 + 1]) mask = mask or 0x10
                if (grid[(y0 + 2) * w + x0 + 1]) mask = mask or 0x20
                if (grid[(y0 + 3) * w + x0 + 1]) mask = mask or 0x80
                chars[c] = (0x2800 + mask).toChar()
            }
            String(chars)
        }
    }

    @JvmStatic
    fun mountConsolidatedHomeTileIntoContainer(
        cardContainer: ViewGroup,
        heightDp: Int = 206,
        refreshMs: Long = 95L,
        onInspect: (() -> Unit)? = null,
        onLongPressAction: ((String, SentiaUserStateModel.InferredNeed) -> Unit)? = null,
    ): View {
        val tagId = "SENTIA_CONSOLIDATED_PANORAMIC_TILE"
        val existing = cardContainer.findViewWithTag<View>(tagId)
        if (existing != null) return existing
        val ctx = cardContainer.context
        val d = ctx.resources.displayMetrics.density.coerceAtLeast(1f)

        val tileView = object : View(ctx) {
            private val bgP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFF07131A.toInt() }
            private val paneBgP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFF0A1B24.toInt() }
            private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f * d }
            private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
            private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
            private val rectTmp = RectF()
            private var animSec = 0f
            private var lastDrawMs = System.currentTimeMillis()
            private var cachedSys = sampleSystemState(ctx)
            private var lastSysSampleMs = 0L

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val w = width.toFloat(); val h = height.toFloat()
                if (w < 24f || h < 24f) return
                val now = System.currentTimeMillis()
                val dt = ((now - lastDrawMs).coerceIn(16L, 250L)) / 1000f
                lastDrawMs = now
                animSec += dt
                if (now - lastSysSampleMs > 1800L) {
                    cachedSys = sampleSystemState(ctx)
                    lastSysSampleMs = now
                }

                val mind = SentiaMindSharedBus.mind
                val uState = SentiaMindSharedBus.userState
                val sys = SentiaTriadStateSpaceEngine.effectiveSysSnapshot(ctx)
                val effSky = SentiaTriadStateSpaceEngine.effectiveSkyState(mind)
                val effEnc = SentiaTriadStateSpaceEngine.effectiveEnclosure(mind)
                val effCrowd = SentiaTriadStateSpaceEngine.effectiveCrowd(mind)
                val effBands = SentiaTriadStateSpaceEngine.effectiveBands7(animSec)
                val testBadge = if (SentiaTriadStateSpaceEngine.activeScenario != SentiaTriadStateSpaceEngine.TriadTestScenario.LIVE_AUTO) " [TEST]" else ""

                // Outer rounded panoramic frame spanning the entire Cognitive Core
                rectTmp.set(0f, 0f, w, h)
                canvas.drawRoundRect(rectTmp, 10f * d, 10f * d, bgP)
                strokeP.color = sys.state.accentArgb
                rectTmp.inset(0.9f * d, 0.9f * d)
                canvas.drawRoundRect(rectTmp, 9f * d, 9f * d, strokeP)

                val pad = 5f * d
                val gap = 4f * d
                val legendH = 26f * d
                val paneW = ((w - pad * 2f - gap * 2f) / 3f).coerceAtLeast(24f)
                val paneTop = pad
                val paneBot = (h - pad - legendH).coerceAtLeast(paneTop + 60f * d)
                val paneH = (paneBot - paneTop).coerceAtLeast(24f)

                val xEnv = pad
                val xUser = pad + paneW + gap
                val xSys = pad + (paneW + gap) * 2f

                // ================= PANEL 1 (LEFT): ENVIRONMENTAL STATE =================
                drawPaneFrame(canvas, xEnv, paneTop, xEnv + paneW, paneBot, 0xFF38BDF8.toInt())
                val envTopY = paneTop + 15f * d
                val envBotY = paneBot - 15f * d
                val envMidY = (envTopY + envBotY) * 0.5f
                val envInnerH = (envBotY - envTopY).coerceAtLeast(36f)
                // Sky backdrop by live weather
                val skyCol = when (effSky) {
                    SentiaSituationalMind.SkyWeatherState.SUNNY_DAY -> 0xFF155E75.toInt()
                    SentiaSituationalMind.SkyWeatherState.RAINING -> 0xFF1E293B.toInt()
                    SentiaSituationalMind.SkyWeatherState.OVERCAST -> 0xFF334155.toInt()
                    SentiaSituationalMind.SkyWeatherState.CLEAR_NIGHT -> 0xFF0C1429.toInt()
                }
                fillP.color = skyCol
                rectTmp.set(xEnv + 3f * d, envTopY, xEnv + paneW - 3f * d, envBotY)
                canvas.drawRoundRect(rectTmp, 5f * d, 5f * d, fillP)
                // Ground horizon strip (indoor wood floor vs outdoor forest turf)
                fillP.color = if (effEnc == SentiaSituationalMind.EnclosureState.INSIDE) 0xFF3B2820.toInt() else 0xFF1B4332.toInt()
                canvas.drawRect(xEnv + 3f * d, envBotY - envInnerH * 0.24f, xEnv + paneW - 3f * d, envBotY, fillP)

                val skyCx = xEnv + paneW * 0.5f
                when (effSky) {
                    SentiaSituationalMind.SkyWeatherState.SUNNY_DAY -> {
                        val sunX = xEnv + paneW * 0.28f; val sunY = envTopY + envInnerH * 0.30f
                        fillP.color = 0xFFFDE047.toInt()
                        canvas.drawCircle(sunX, sunY, 8.2f * d, fillP)
                        lineP.color = 0xCCFDE047.toInt(); lineP.strokeWidth = 1.5f * d
                        for (r in 0 until 8) {
                            val a = animSec * 0.9f + r * (Math.PI.toFloat() * 0.25f)
                            canvas.drawLine(sunX + kotlin.math.cos(a) * 10.5f * d, sunY + kotlin.math.sin(a) * 10.5f * d, sunX + kotlin.math.cos(a) * 15.0f * d, sunY + kotlin.math.sin(a) * 15.0f * d, lineP)
                        }
                    }
                    SentiaSituationalMind.SkyWeatherState.RAINING -> {
                        fillP.color = 0xFF64748B.toInt()
                        canvas.drawCircle(skyCx - 11f * d, envTopY + 14f * d, 8.5f * d, fillP)
                        canvas.drawCircle(skyCx, envTopY + 11f * d, 10.5f * d, fillP)
                        canvas.drawCircle(skyCx + 11f * d, envTopY + 14f * d, 8.0f * d, fillP)
                        lineP.color = 0xCC7DD3FC.toInt(); lineP.strokeWidth = 1.5f * d
                        for (dr in 0 until 9) {
                            val dropT = ((animSec * 1.9f + dr * 0.21f) % 1.0f)
                            val rx = xEnv + 8f * d + ((dr * 11f) % (paneW - 16f * d))
                            val ry = envTopY + 20f * d + dropT * (envInnerH - 28f * d)
                            canvas.drawLine(rx, ry, rx - 3.0f * d, ry + 7.5f * d, lineP)
                        }
                    }
                    SentiaSituationalMind.SkyWeatherState.OVERCAST -> {
                        val drift = kotlin.math.sin(animSec * 0.7f) * 7f * d
                        fillP.color = 0xFF94A3B8.toInt()
                        canvas.drawCircle(skyCx - 12f * d + drift, envTopY + 20f * d, 9.2f * d, fillP)
                        canvas.drawCircle(skyCx + drift, envTopY + 15f * d, 11.4f * d, fillP)
                        canvas.drawCircle(skyCx + 13f * d + drift, envTopY + 20f * d, 8.8f * d, fillP)
                    }
                    SentiaSituationalMind.SkyWeatherState.CLEAR_NIGHT -> {
                        val mx = xEnv + paneW * 0.72f; val my = envTopY + 17f * d
                        fillP.color = 0xFFFEF08A.toInt()
                        canvas.drawCircle(mx, my, 8.6f * d, fillP)
                        fillP.color = skyCol
                        canvas.drawCircle(mx + 3.8f * d, my - 2.2f * d, 7.2f * d, fillP)
                        for (stI in 0 until 8) {
                            val tw = (0.45f + 0.55f * kotlin.math.sin(animSec * 3.1f + stI * 1.4f))
                            fillP.color = android.graphics.Color.argb((tw * 235).toInt().coerceIn(60, 240), 224, 242, 254)
                            val sx = xEnv + 8f * d + ((stI * 15f) % (paneW - 22f * d))
                            val sy = envTopY + 6f * d + ((stI * 11f) % (envInnerH * 0.42f))
                            canvas.drawCircle(sx, sy, (1.4f + 0.9f * tw) * d, fillP)
                        }
                    }
                }
                if (effEnc == SentiaSituationalMind.EnclosureState.OUTSIDE) {
                    fillP.color = 0xFF14532D.toInt()
                    for (tr in 0 until 3) {
                        val tx = xEnv + paneW * (0.20f + tr * 0.28f)
                        val ty = envBotY - envInnerH * 0.24f
                        val p = android.graphics.Path()
                        p.moveTo(tx, ty - 22f * d); p.lineTo(tx - 9.5f * d, ty); p.lineTo(tx + 9.5f * d, ty); p.close()
                        canvas.drawPath(p, fillP)
                    }
                } else {
                    val lx = xEnv + paneW * 0.24f; val ly = envBotY - envInnerH * 0.34f
                    fillP.color = 0x55FBBF24
                    canvas.drawCircle(lx, ly, 14f * d, fillP)
                    fillP.color = 0xFFFDE047.toInt()
                    canvas.drawCircle(lx, ly, 5.0f * d, fillP)
                }
                // Live 7-bar acoustic spectrum along bottom of ENV pane
                for (bi in 0 until 7) {
                    val barH = (4f + effBands[bi] * (envInnerH * 0.34f)) * 1f
                    val bx = xEnv + 7f * d + bi * ((paneW - 14f * d) / 7f)
                    fillP.color = 0xDD38BDF8.toInt()
                    canvas.drawRect(bx, envBotY - barH, bx + ((paneW - 22f * d) / 9f).coerceAtLeast(3.5f * d), envBotY - 1.5f * d, fillP)
                }
                val skyShort = when (effSky) {
                    SentiaSituationalMind.SkyWeatherState.SUNNY_DAY -> "SUNNY"
                    SentiaSituationalMind.SkyWeatherState.RAINING -> "RAIN"
                    SentiaSituationalMind.SkyWeatherState.OVERCAST -> "CLOUDY"
                    SentiaSituationalMind.SkyWeatherState.CLEAR_NIGHT -> "NIGHT"
                }
                drawPaneHeaderFooter(
                    canvas, xEnv, paneTop, xEnv + paneW, paneBot,
                    header = "ENV$testBadge",
                    badge = if (effEnc == SentiaSituationalMind.EnclosureState.INSIDE) "IN" else "OUT",
                    footer = "$skyShort • ${effCrowd.name}",
                    accent = 0xFF38BDF8.toInt(),
                )

                // ================= PANEL 2 (CENTER): USER / OPERATOR STATE =================
                val uAcc = uState.occupation.accentArgb
                drawPaneFrame(canvas, xUser, paneTop, xUser + paneW, paneBot, uAcc)
                val uCx = xUser + paneW * 0.5f
                val uCy = envMidY + 2f * d
                val scU = min(paneW, envInnerH) * 0.038f
                // Attention-certainty radial arc ring driven by max(S_user.attention10)
                var wMax = 0f
                for (aw in uState.attentionWeights) if (aw > wMax) wMax = aw
                val ringR = min(paneW, envInnerH) * 0.42f
                lineP.color = 0x2864748B; lineP.strokeWidth = 2.6f * d
                canvas.drawCircle(uCx, uCy, ringR, lineP)
                lineP.color = uAcc; lineP.strokeWidth = 2.8f * d
                rectTmp.set(uCx - ringR, uCy - ringR, uCx + ringR, uCy + ringR)
                canvas.drawArc(rectTmp, -90f, (wMax.coerceIn(0.08f, 1f) * 360f), false, lineP)
                drawDetailedUserStateAnimation(canvas, uState.occupation, uCx, uCy, scU, animSec, uAcc)
                drawPaneHeaderFooter(
                    canvas, xUser, paneTop, xUser + paneW, paneBot,
                    header = "USER",
                    badge = "${(wMax * 100f).toInt()}% ${uState.occupation.shortTag.take(7)}",
                    footer = "${uState.attentionLocus.label} • ${uState.inferredNeed.cueText}",
                    accent = uAcc,
                )

                // ================= PANEL 3 (RIGHT): HEALTHY SYSTEM HEART (SYNTHETIC vs TACTILE vs BIO) =================
                val sAcc = sys.state.accentArgb
                drawPaneFrame(canvas, xSys, paneTop, xSys + paneW, paneBot, sAcc)
                val potosArr = PotosBiometricEngine.effectiveHeartState(ctx)
                val hMode = PotosBiometricEngine.currentHeartDisplayMode()
                val isSynth = (hMode == PotosBiometricEngine.HeartDisplayMode.SYNTHETIC_SYSTEM_HEALTH)
                val sysSynthBpm = (sys.state.beatHz * 60f).coerceIn(36f, 160f)
                val syncBpm = if (isSynth) sysSynthBpm else potosArr[1]
                val effBeatHz = (syncBpm / 60f).coerceIn(0.6f, 2.8f)
                val synthPhase = animSec * effBeatHz * (2f * Math.PI.toFloat())
                val synthSin = kotlin.math.max(0f, kotlin.math.sin(synthPhase))
                val pulse = if (isSynth) (synthSin * synthSin * synthSin * synthSin) else potosArr[2].coerceIn(0f, 1.15f)
                val heartScale = 0.87f + 0.13f * pulse
                val hCx = xSys + paneW * 0.5f
                val hTop = envTopY + 1f * d
                val hAvailH = (envInnerH - 16f * d).coerceAtLeast(28f)

                if (useBrailleHeartMode) {
                    val cols = 16
                    val rows = 7
                    val outline = (sys.state == SystemHealthState.LOW_BATTERY)
                    val lines = renderHeartBrailleLines(cols, rows, heartScale, outline = outline)
                    val rowH = hAvailH / rows.toFloat()
                    txtP.textAlign = Paint.Align.CENTER
                    txtP.textSize = (rowH * 1.12f).coerceIn(6.5f * d, 16.5f * d)
                    fillP.color = android.graphics.Color.argb((42 + (pulse * 78f).toInt()).coerceIn(30, 128), (sys.state.heartCoreArgb ushr 16) and 0xFF, (sys.state.heartCoreArgb ushr 8) and 0xFF, sys.state.heartCoreArgb and 0xFF)
                    canvas.drawCircle(hCx, hTop + hAvailH * 0.48f, hAvailH * (0.39f + 0.08f * pulse), fillP)
                    txtP.color = sys.state.heartCoreArgb
                    for (ri in lines.indices) {
                        canvas.drawText(lines[ri], hCx, hTop + (ri + 0.86f) * rowH, txtP)
                    }
                    txtP.textAlign = Paint.Align.LEFT
                } else {
                    val gw = 26; val gh = 20
                    val cell = min((paneW - 12f * d) / gw, hAvailH / gh)
                    val gx0 = hCx - (gw * cell) * 0.5f
                    val gy0 = hTop + (hAvailH - gh * cell) * 0.5f
                    val invS = 1.35f / heartScale
                    fillP.color = sys.state.heartCoreArgb
                    for (py in 0 until gh) {
                        val yy = (1f - 2f * (py + 0.5f) / gh.toFloat()) * invS
                        for (px in 0 until gw) {
                            val xx = (2f * (px + 0.5f) / gw.toFloat() - 1f) * invS
                            val v = xx * xx + yy * yy - 1f
                            if (v * v * v - xx * xx * yy * yy * yy <= 0f) {
                                fillP.color = if (xx < -0.15f && yy > 0.25f) 0xFFFFB3C1.toInt() else sys.state.heartCoreArgb
                                canvas.drawRect(gx0 + px * cell, gy0 + py * cell, gx0 + (px + 1) * cell - 0.5f, gy0 + (py + 1) * cell - 0.5f, fillP)
                            }
                        }
                    }
                }
                val ecgY = envBotY - 6.5f * d
                val ecgLeft = xSys + 6f * d
                val ecgW = (paneW - 12f * d).coerceAtLeast(12f)
                lineP.color = if (isSynth) 0xFF38BDF8.toInt() else sAcc
                lineP.strokeWidth = 1.55f * d
                val steps = 24
                var prevX = ecgLeft; var prevY = ecgY
                for (si in 1..steps) {
                    val f = si.toFloat() / steps.toFloat()
                    val tWave = ((f - (animSec * effBeatHz * 0.55f)) % 1f + 1f) % 1f
                    val spike = when {
                        isSynth -> {
                            // Stepped synthetic telemetry health wave (distinct from clinical QRS ECG)
                            when {
                                tWave in 0.20f..0.34f -> -5.5f * d
                                tWave in 0.58f..0.68f -> -3.2f * d
                                tWave in 0.72f..0.80f -> 2.8f * d
                                else -> 0f
                            }
                        }
                        hMode == PotosBiometricEngine.HeartDisplayMode.TACTILE_USER_CADENCE -> {
                            -6.4f * d * kotlin.math.max(0f, kotlin.math.sin(tWave * Math.PI.toFloat() * 2f))
                        }
                        else -> {
                            when {
                                tWave in 0.44f..0.48f -> 3.6f * d
                                tWave in 0.48f..0.52f -> -9.2f * d * (0.75f + 0.35f * pulse)
                                tWave in 0.52f..0.56f -> 4.2f * d
                                tWave in 0.62f..0.70f -> -2.2f * d
                                else -> 0f
                            }
                        }
                    }
                    val cx = ecgLeft + f * ecgW
                    val cy = ecgY + spike
                    canvas.drawLine(prevX, prevY, cx, cy, lineP)
                    prevX = cx; prevY = cy
                }
                val cpuHzTag = runCatching {
                    com.senvia.workspace.core.SenviaWorkspaceRoot.get(ctx).telemetry.formatCpuFreqHeartbeatTag()
                }.getOrDefault("--")
                val hzAlpha = (190 + (pulse * 65f).toInt()).coerceIn(170, 255)
                txtP.textAlign = Paint.Align.CENTER
                txtP.textSize = 6.9f * d
                txtP.color = android.graphics.Color.argb(hzAlpha, 125, 211, 252)
                canvas.drawText("⚡ $cpuHzTag", hCx, ecgY - 7.8f * d, txtP)
                txtP.textAlign = Paint.Align.LEFT
                val bpm = syncBpm.toInt()
                val sysBadge = when (hMode) {
                    PotosBiometricEngine.HeartDisplayMode.SYNTHETIC_SYSTEM_HEALTH -> "${sys.state.badge} ${bpm}c"
                    PotosBiometricEngine.HeartDisplayMode.TACTILE_USER_CADENCE -> "TAP $bpm"
                    PotosBiometricEngine.HeartDisplayMode.VALIDATED_BIOMETRIC_SENSOR -> "BIO $bpm ${(PotosBiometricEngine.activeSqi01 * 100f).toInt()}%"
                }
                drawPaneHeaderFooter(
                    canvas, xSys, paneTop, xSys + paneW, paneBot,
                    header = hMode.paneHeader,
                    badge = sysBadge,
                    footer = "${sys.batteryPct}%${if (sys.isCharging) "⚡" else ""} • $cpuHzTag • ${sys.availRamMb}M",
                    accent = sAcc,
                )

                // ================= INTEGRATED KEY / LEGEND STRIP =================
                val lgTop = paneBot + 3f * d
                val lgBot = h - pad
                fillP.color = 0xFF0A1D26.toInt()
                rectTmp.set(pad, lgTop, w - pad, lgBot)
                canvas.drawRoundRect(rectTmp, 5f * d, 5f * d, fillP)
                strokeP.color = 0x5538BDF8; strokeP.strokeWidth = 0.8f * d
                canvas.drawRoundRect(rectTmp, 5f * d, 5f * d, strokeP)
                txtP.textAlign = Paint.Align.CENTER
                txtP.textSize = 6.9f * d
                txtP.color = 0xFF7DD3FC.toInt()
                canvas.drawText("KEY: ☀/🌧/🌙 Sky • ▬ In/Out • ▮ 7-EQ", xEnv + paneW * 0.5f, lgTop + 13.5f * d, txtP)
                txtP.color = 0xFF99F6E4.toInt()
                canvas.drawText("◉ Pose=Act • ○ Arc=Focus %", xUser + paneW * 0.5f, lgTop + 13.5f * d, txtP)
                txtP.color = 0xFFFDA4AF.toInt()
                val sysLegend = when (hMode) {
                    PotosBiometricEngine.HeartDisplayMode.SYNTHETIC_SYSTEM_HEALTH -> "♥ SysHealth (Synth) • Tap→Key"
                    PotosBiometricEngine.HeartDisplayMode.TACTILE_USER_CADENCE -> "♥ TapCadence • Tap→Key"
                    PotosBiometricEngine.HeartDisplayMode.VALIDATED_BIOMETRIC_SENSOR -> "♥ BioLock (SQI) • Tap→Key"
                }
                canvas.drawText(sysLegend, xSys + paneW * 0.5f, lgTop + 13.5f * d, txtP)
                txtP.textAlign = Paint.Align.LEFT
            }

            private fun drawPaneFrame(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, accent: Int) {
                rectTmp.set(l, t, r, b)
                canvas.drawRoundRect(rectTmp, 7f * d, 7f * d, paneBgP)
                strokeP.color = (accent and 0x00FFFFFF) or 0x77000000
                canvas.drawRoundRect(rectTmp, 7f * d, 7f * d, strokeP)
            }

            private fun drawPaneHeaderFooter(
                canvas: Canvas,
                l: Float, t: Float, r: Float, b: Float,
                header: String, badge: String, footer: String, accent: Int,
            ) {
                txtP.textSize = 7.4f * d
                txtP.color = 0xFF94A3B8.toInt()
                txtP.textAlign = Paint.Align.LEFT
                canvas.drawText(header, l + 4f * d, t + 9.5f * d, txtP)
                txtP.color = accent
                txtP.textAlign = Paint.Align.RIGHT
                canvas.drawText(badge, r - 4f * d, t + 9.5f * d, txtP)
                txtP.textAlign = Paint.Align.CENTER
                txtP.textSize = 7.1f * d
                txtP.color = 0xFFE2E8F0.toInt()
                canvas.drawText(footer, (l + r) * 0.5f, b - 3.5f * d, txtP)
                txtP.textAlign = Paint.Align.LEFT
            }

            private fun drawDetailedUserStateAnimation(
                canvas: Canvas,
                occ: SentiaUserStateModel.OccupationState,
                cx: Float, cy: Float, sc: Float, t: Float, accent: Int,
            ) {
                val bob = kotlin.math.sin(t * 2.8f) * 1.4f * sc
                when (occ) {
                    SentiaUserStateModel.OccupationState.LISTENING_MUSIC -> {
                        // Head with glowing headphones + bouncing musical notes!
                        fillP.color = 0xFF1E293B.toInt()
                        canvas.drawCircle(cx, cy + 1f * sc + bob * 0.4f, 6.5f * sc, fillP)
                        lineP.color = accent; lineP.strokeWidth = 2.0f * sc
                        rectTmp.set(cx - 8f * sc, cy - 8f * sc + bob * 0.4f, cx + 8f * sc, cy + 6f * sc + bob * 0.4f)
                        canvas.drawArc(rectTmp, 180f, 180f, false, lineP)
                        fillP.color = accent
                        canvas.drawRoundRect(cx - 10f * sc, cy - 2f * sc + bob * 0.4f, cx - 6f * sc, cy + 5f * sc + bob * 0.4f, 2f * sc, 2f * sc, fillP)
                        canvas.drawRoundRect(cx + 6f * sc, cy - 2f * sc + bob * 0.4f, cx + 10f * sc, cy + 5f * sc + bob * 0.4f, 2f * sc, 2f * sc, fillP)
                        txtP.textSize = 7.5f * sc; txtP.color = 0xFFFDE047.toInt()
                        val n1 = ((t * 1.3f) % 1f); val n2 = ((t * 1.3f + 0.5f) % 1f)
                        canvas.drawText("♪", cx - 12f * sc + kotlin.math.sin(t * 3f) * 2f * sc, cy - 2f * sc - n1 * 9f * sc, txtP)
                        canvas.drawText("♫", cx + 9f * sc + kotlin.math.cos(t * 3f) * 2f * sc, cy - 1f * sc - n2 * 9f * sc, txtP)
                    }
                    SentiaUserStateModel.OccupationState.WATCHING_VIDEO, SentiaUserStateModel.OccupationState.PASSIVE_MEDIA -> {
                        // Glowing widescreen display + animated play scanline + viewer silhouette
                        val flicker = 0.78f + 0.22f * kotlin.math.sin(t * 7.5f)
                        fillP.color = android.graphics.Color.argb((flicker * 220).toInt(), 99, 102, 241)
                        canvas.drawRoundRect(cx - 12f * sc, cy - 9f * sc, cx + 12f * sc, cy + 4f * sc, 2.5f * sc, 2.5f * sc, fillP)
                        fillP.color = 0xFFE0E7FF.toInt()
                        val playP = android.graphics.Path()
                        playP.moveTo(cx - 2.5f * sc, cy - 5.5f * sc); playP.lineTo(cx + 4f * sc, cy - 2.5f * sc); playP.lineTo(cx - 2.5f * sc, cy + 0.5f * sc); playP.close()
                        canvas.drawPath(playP, fillP)
                        fillP.color = 0xFF334155.toInt()
                        canvas.drawCircle(cx, cy + 8.5f * sc, 4.2f * sc, fillP)
                    }
                    SentiaUserStateModel.OccupationState.DRIVING -> {
                        // Moving highway perspective + steering wheel + dashboard speed pulse
                        lineP.color = 0xFF64748B.toInt(); lineP.strokeWidth = 1.4f * sc
                        canvas.drawLine(cx - 13f * sc, cy + 10f * sc, cx - 4f * sc, cy - 8f * sc, lineP)
                        canvas.drawLine(cx + 13f * sc, cy + 10f * sc, cx + 4f * sc, cy - 8f * sc, lineP)
                        lineP.color = 0xFFFBBF24.toInt(); lineP.strokeWidth = 1.6f * sc
                        for (di in 0..2) {
                            val f = ((t * 1.6f + di * 0.33f) % 1f)
                            val y0 = cy - 7f * sc + f * 16f * sc
                            canvas.drawLine(cx, y0, cx, y0 + 2.8f * sc, lineP)
                        }
                        lineP.color = accent; lineP.strokeWidth = 2.0f * sc
                        canvas.drawCircle(cx, cy + 4f * sc, 6.2f * sc, lineP)
                        canvas.drawLine(cx - 5.5f * sc, cy + 4f * sc, cx + 5.5f * sc, cy + 4f * sc, lineP)
                        canvas.drawLine(cx, cy + 4f * sc, cx, cy + 9.5f * sc, lineP)
                    }
                    SentiaUserStateModel.OccupationState.SLEEPING -> {
                        // Calm resting crescent + rising gentle Zzz bubbles
                        fillP.color = 0xFF818CF8.toInt()
                        canvas.drawCircle(cx - 6f * sc, cy - 4f * sc, 5.2f * sc, fillP)
                        fillP.color = 0xFF0A1B24.toInt()
                        canvas.drawCircle(cx - 3.5f * sc, cy - 5.5f * sc, 4.5f * sc, fillP)
                        txtP.color = 0xFFC7D2FE.toInt()
                        for (zi in 0..2) {
                            val f = ((t * 0.55f + zi * 0.33f) % 1f)
                            txtP.textSize = (5.5f + f * 4.5f) * sc
                            canvas.drawText("z", cx + (1f + f * 8f) * sc, cy + (5f - f * 14f) * sc, txtP)
                        }
                    }
                    SentiaUserStateModel.OccupationState.READING_STUDYING -> {
                        // Open glowing book with animated page turn wave
                        lineP.color = accent; lineP.strokeWidth = 1.6f * sc
                        canvas.drawLine(cx, cy + 7f * sc, cx - 11f * sc, cy + 5f * sc, lineP)
                        canvas.drawLine(cx, cy + 7f * sc, cx + 11f * sc, cy + 5f * sc, lineP)
                        canvas.drawLine(cx, cy - 5f * sc, cx, cy + 7f * sc, lineP)
                        val flip = kotlin.math.sin(t * 2.2f) * 8f * sc
                        canvas.drawLine(cx, cy + 5f * sc, cx + flip, cy - 6f * sc, lineP)
                        fillP.color = 0x552DD4BF
                        canvas.drawCircle(cx, cy - 2f * sc, 7f * sc, fillP)
                    }
                    SentiaUserStateModel.OccupationState.RECHARGING_BREAK -> {
                        // Steaming Kyoto matcha teacup with rising steam wisps!
                        fillP.color = 0xFF2D7A5C.toInt()
                        canvas.drawRoundRect(cx - 7.5f * sc, cy - 1f * sc, cx + 7.5f * sc, cy + 8.5f * sc, 3f * sc, 3f * sc, fillP)
                        lineP.color = 0xFFE2F7FB.toInt(); lineP.strokeWidth = 1.3f * sc
                        for (wi in -1..1) {
                            val wf = ((t * 0.9f + (wi + 1) * 0.33f) % 1f)
                            val wx = cx + wi * 3.5f * sc + kotlin.math.sin(t * 3.5f + wi) * 1.5f * sc
                            val wy = cy - 2f * sc - wf * 9f * sc
                            canvas.drawLine(wx, wy + 3f * sc, wx + 1.2f * sc, wy, lineP)
                        }
                    }
                    SentiaUserStateModel.OccupationState.IN_TRANSIT, SentiaUserStateModel.OccupationState.EXERCISING -> {
                        // Animated walking/running stick-figure silhouette with swinging limbs!
                        val stride = kotlin.math.sin(t * (if (occ == SentiaUserStateModel.OccupationState.EXERCISING) 7.5f else 4.2f))
                        fillP.color = accent
                        canvas.drawCircle(cx, cy - 7.5f * sc + kotlin.math.abs(stride) * 1.4f * sc, 3.2f * sc, fillP)
                        lineP.color = accent; lineP.strokeWidth = 1.9f * sc
                        canvas.drawLine(cx, cy - 4f * sc, cx, cy + 3f * sc, lineP)
                        canvas.drawLine(cx, cy - 2f * sc, cx + stride * 6.5f * sc, cy + 2f * sc, lineP)
                        canvas.drawLine(cx, cy - 2f * sc, cx - stride * 6.5f * sc, cy + 2f * sc, lineP)
                        canvas.drawLine(cx, cy + 3f * sc, cx + stride * 6.5f * sc, cy + 10f * sc, lineP)
                        canvas.drawLine(cx, cy + 3f * sc, cx - stride * 6.5f * sc, cy + 10f * sc, lineP)
                    }
                    SentiaUserStateModel.OccupationState.DEEP_FOCUS -> {
                        // Glowing terminal monitor with scrolling pulse bars + focused silhouette
                        fillP.color = 0xFF0E2A36.toInt()
                        canvas.drawRoundRect(cx - 11f * sc, cy - 9f * sc, cx + 11f * sc, cy + 3.5f * sc, 2f * sc, 2f * sc, fillP)
                        lineP.color = accent; lineP.strokeWidth = 1.4f * sc
                        for (ln in 0..2) {
                            val len = (5f + 5f * kotlin.math.abs(kotlin.math.sin(t * 2.2f + ln * 1.3f))) * sc
                            val ly = cy - 6f * sc + ln * 3.5f * sc
                            canvas.drawLine(cx - 8f * sc, ly, cx - 8f * sc + len, ly, lineP)
                        }
                        fillP.color = 0xFF38BDF8.toInt()
                        canvas.drawCircle(cx, cy + 7.5f * sc, 3.6f * sc, fillP)
                    }
                    else -> {
                        // Expressive calm operator halo + orbiting pulse dot (Open / Dialogue / Hands-On / Crafting)
                        lineP.color = accent; lineP.strokeWidth = 1.5f * sc
                        canvas.drawCircle(cx, cy, (7.5f + kotlin.math.sin(t * 2.5f) * 1.2f) * sc, lineP)
                        fillP.color = accent
                        canvas.drawCircle(cx, cy - 2.5f * sc, 3.4f * sc, fillP)
                        rectTmp.set(cx - 5.5f * sc, cy + 2f * sc, cx + 5.5f * sc, cy + 10f * sc)
                        canvas.drawArc(rectTmp, 180f, 180f, true, fillP)
                        val ox = cx + kotlin.math.cos(t * 2.4f) * 9.5f * sc
                        val oy = cy + kotlin.math.sin(t * 2.4f) * 9.5f * sc
                        canvas.drawCircle(ox, oy, 1.8f * sc, fillP)
                    }
                }
            }
        }.apply {
            tag = tagId
            isClickable = true
            isLongClickable = true
            this.contentDescription = "Sentia Consolidated Panoramic Core Tile"
        }

        val lp = ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (heightDp * d).toInt(),
        ).apply {
            val m = (3f * d).toInt()
            setMargins(m, m, m, m)
        }

        val ticker = object : Runnable {
            override fun run() {
                if (tileView.isAttachedToWindow && tileView.windowVisibility == View.VISIBLE && tileView.isShown) {
                    if (SentiaMindSharedBus.coreSuspended) {
                        tileView.postDelayed(this, 2500L)
                        return
                    }
                    SentiaMindSharedBus.tickUserStateRefresh()
                    tileView.invalidate()
                    tileView.postDelayed(this, refreshMs.coerceAtLeast(75L))
                }
            }
        }
        tileView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (!SentiaMindSharedBus.coreSuspended) {
                    SentiaMindSharedBus.attachMotionTelemetry(ctx)
                    PotosHumanCoordinationHub.attachAmbientLightSensor(ctx)
                }
                v.removeCallbacks(ticker)
                v.post(ticker)
            }
            override fun onViewDetachedFromWindow(v: View) {
                v.removeCallbacks(ticker)
                SentiaMindSharedBus.detachMotionTelemetry()
                PotosHumanCoordinationHub.detachAmbientLightSensor()
            }
        })
        tileView.setOnClickListener {
            SentiaMindSharedBus.notifyUserTouch("HOME")
            if (onInspect != null) {
                onInspect.invoke()
            } else {
                (ctx as? android.app.Activity)?.let { SentiaMindSharedBus.showDeepInspectorDialog(it) }
            }
        }
        tileView.setOnLongClickListener {
            useBrailleHeartMode = !useBrailleHeartMode
            tileView.invalidate()
            onLongPressAction?.invoke(SentiaMindSharedBus.userState.inferredNeed.suggestedModule, SentiaMindSharedBus.userState.inferredNeed)
            true
        }
        cardContainer.addView(tileView, lp)
        return tileView
    }
}


