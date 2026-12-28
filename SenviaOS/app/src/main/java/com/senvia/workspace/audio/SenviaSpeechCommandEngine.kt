package com.senvia.workspace.audio

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.config.SenviaSystemUpdateOverlay
import com.senvia.workspace.crypto.SenviaArk64CryptoStudioOverlay
import com.senvia.workspace.grove.GroveBiomeEnvironment
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.grove.SenviaGroveActivity
import com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
import com.senvia.workspace.grove.StewardLanternLighting
import com.senvia.workspace.hardware.SenviaHardwareCatalogOverlay
import com.senvia.workspace.hardware.SenviaLimitStopSupervisor
import com.senvia.workspace.hardware.SenviaRpiControlEngine
import com.senvia.workspace.hardware.SenviaRpiHardwareControlOverlay
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import com.senvia.workspace.keypad.SenviaKeypadActivity
import com.senvia.workspace.ui.SenviaDialerAndRolesConciergeOverlay
import com.senvia.workspace.ui.SenviaNavigation
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.webui.SenviaWebUiActivity
import java.util.Locale
import kotlin.math.roundToInt

/**
 * On-Device Speech Recognition & 18-Intent Semantic Command Inference Cortex
 * (`SenviaSpeechCommandEngine` + `SenviaSpeechCommandOverlay`).
 */
object SenviaSpeechCommandEngine {

    enum class CommandIntent(val domainTag: String, val title: String) {
        OPEN_FLIGHT_SIM("SIMS", "Launch 3D Flight & Dogfight Simulator"),
        OPEN_DRIVING_SIM("SIMS", "Launch 3D Track Car Simulator"),
        OPEN_SANCTUARY_GROVE("SIMS", "Launch 3D Sanctuary Grove World"),
        OPEN_SPACE_ISS_SIM("SIMS", "Launch Orbital ISS Space Simulator"),
        OPEN_UNDERWATER_REEF_SIM("SIMS", "Launch Underwater Reef & Shipwreck Simulator"),
        SWITCH_BIOME_AND_NOAA("WORLD", "Switch Sanctuary Biome & Sync Live NOAA Weather"),
        EXPORT_SAVED_WORLD("WORLD", "Export Multi-Sector Grove World (.json + .obj)"),
        TOGGLE_STEWARD_LANTERN("WORLD", "Toggle Steward Brass Lantern Illumination"),
        OPEN_GROVE_LIBRARY("GROVE", "Open Grove Knowledge Library & First-Principles Axioms"),
        OPEN_OBJ_CAD_STUDIO("CAD", "Open 3D Wavefront .OBJ & Hidden-Line CAD Studio"),
        OPEN_ARK64_VAULT("CRYPTO", "Open ARK-64 Cryptographic Image Vault"),
        SELECT_EAR_BIO_PROFILE("AUDIO", "Switch Engine Ear Bio-Acoustic Profile"),
        CHECK_SYSTEM_UPDATE("SYSTEM", "Run Systemwide Version Check & Update Studio"),
        RPI_SET_SERVO_ANGLE("RPI_HW", "Command Raspberry Pi Servo Angle"),
        RPI_SET_MOTOR_SPEED("RPI_HW", "Command Raspberry Pi H-Bridge / ESC Motor Duty"),
        RPI_CONFIGURE_PID("RPI_HW", "Tune Raspberry Pi Closed-Loop PID Gains / Setpoint"),
        RPI_EMERGENCY_STOP("RPI_HW", "Trigger or Clear Raspberry Pi Emergency Stop"),
        OPEN_HARDWARE_LIMITS_AND_CATALOG("RPI_HW", "Audit Hardware Limit Stops & Behavioral Component Catalog"),
        OPEN_PHONE_DIALER_AND_ROLES("PHONE", "Open Phone Dialer, Guided Intro & Preferred Home/Phone Roles"),
        OPEN_OBD_COCKPIT("VEHICLE", "Open OBD-II Telemetry Cockpit"),
        SENTIA_AI_FALLBACK("AI", "Route Utterance to Sentia Local LLM Console"),
    }

    data class InferredCommand(
        val rawUtterance: String,
        val intent: CommandIntent,
        val confidence01: Float,
        val extractedChannel: Int,
        val extractedValue: Float,
        val secondaryParam: String,
        val explanation: String,
    )

    private val numberRegex = Regex("([+-]?\\d+(?:\\.\\d+)?)")
    val commandHistory = ArrayList<String>(24)

    fun inferCommand(utterance: String): InferredCommand {
        val clean = utterance.trim()
        val low = clean.lowercase(Locale.US)
        val nums = numberRegex.findAll(low).mapNotNull { it.groupValues[1].toFloatOrNull() }.toList()

        fun hasAny(vararg tokens: String): Boolean = tokens.any { low.contains(it) }

        return when {
            hasAny("limit stop", "endstop", "component catalog", "infer component", "hardware catalog") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.OPEN_HARDWARE_LIMITS_AND_CATALOG,
                    confidence01 = 0.96f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Audit Hardware Interface Limit Stops & Behavioral System Component Catalog",
                )
            }

            hasAny("e-stop", "estop", "emergency stop", "halt motor", "kill motor") -> {
                val clear = hasAny("clear", "arm", "resume", "release")
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.RPI_EMERGENCY_STOP,
                    confidence01 = 0.99f,
                    extractedChannel = 0,
                    extractedValue = if (clear) 0f else 1f,
                    secondaryParam = if (clear) "CLEAR" else "LATCH",
                    explanation = if (clear) "Re-arm RPi PWM actuators" else "Latch RPi hardware E-STOP",
                )
            }

            hasAny("servo") -> {
                val ch = if (nums.size >= 2) nums[0].roundToInt().coerceIn(0, 7) else 0
                val deg = (if (nums.size >= 2) nums[1] else nums.firstOrNull() ?: 90f).coerceIn(0f, 180f)
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.RPI_SET_SERVO_ANGLE,
                    confidence01 = 0.95f,
                    extractedChannel = ch,
                    extractedValue = deg,
                    secondaryParam = "${SenviaRpiControlEngine.angleToPulseUs(deg)}us",
                    explanation = String.format(Locale.US, "Set Servo S%d -> %.1f° (%d µs)", ch, deg, SenviaRpiControlEngine.angleToPulseUs(deg)),
                )
            }

            hasAny("pid", "setpoint", "kp", "ki", "kd") -> {
                val param = when {
                    low.contains("kp") || low.contains("proportional") -> "KP"
                    low.contains("ki") || low.contains("integral") -> "KI"
                    low.contains("kd") || low.contains("derivative") -> "KD"
                    else -> "SETPOINT"
                }
                val axis = if (low.contains("axis") && nums.size >= 2) nums[0].roundToInt().coerceIn(0, 3) else 0
                val v = if (low.contains("axis") && nums.size >= 2) nums[1] else (nums.firstOrNull() ?: 90f)
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.RPI_CONFIGURE_PID,
                    confidence01 = 0.94f,
                    extractedChannel = axis,
                    extractedValue = v,
                    secondaryParam = param,
                    explanation = String.format(Locale.US, "PID Axis %d %s -> %.2f", axis, param, v),
                )
            }

            hasAny("motor", "pwm", "rpm", "raspberry pi", "rpi") -> {
                val ch = if (nums.size >= 2) nums[0].roundToInt().coerceIn(0, 3) else 0
                val rawPct = if (nums.size >= 2) nums[1] else (nums.firstOrNull() ?: 50f)
                val signedPct = if (hasAny("reverse", "back") && rawPct > 0f) -rawPct else rawPct
                val pct = signedPct.coerceIn(-100f, 100f)
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.RPI_SET_MOTOR_SPEED,
                    confidence01 = 0.92f,
                    extractedChannel = ch,
                    extractedValue = pct,
                    secondaryParam = if (nums.isEmpty()) "OPEN_STUDIO" else "SET_DUTY",
                    explanation = if (nums.isEmpty()) {
                        "Open Raspberry Pi PID / Servo / Motor Studio"
                    } else {
                        String.format(Locale.US, "Set Motor M%d -> %+.1f%% PWM", ch, pct)
                    },
                )
            }

            hasAny("update", "version check", "upgrade", "ota", "version") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.CHECK_SYSTEM_UPDATE,
                    confidence01 = 0.95f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Open Systemwide Version Audit & APK/Magisk Updater",
                )
            }

            hasAny("export world", "save world", "world export") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.EXPORT_SAVED_WORLD,
                    confidence01 = 0.94f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Save active sector & export Grove World bundle (.json + .obj)",
                )
            }

            hasAny("noaa", "weather", "desert", "sonoran", "mountain", "alpine", "river", "coastal", "estuary", "biome") -> {
                val targetBiome = when {
                    hasAny("red rock", "sedona", "canyon", "mesa") -> GroveBiomeEnvironment.RED_ROCK_CANYON_MESA
                    hasAny("kyoto", "bamboo", "arashiyama", "japan") -> GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE
                    hasAny("patagonia", "fjord", "glacier", "torres") -> GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD
                    hasAny("desert", "sonoran", "arid") -> GroveBiomeEnvironment.SONORAN_ARID_DESERT
                    hasAny("mountain", "alpine", "river", "gorge") -> GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER
                    hasAny("coastal", "estuary", "salish") -> GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW
                    else -> GroveBiomeEnvironment.PNW_SANCTUARY_FOREST
                }
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.SWITCH_BIOME_AND_NOAA,
                    confidence01 = 0.93f,
                    extractedChannel = targetBiome.ordinal,
                    extractedValue = 0f,
                    secondaryParam = targetBiome.id,
                    explanation = "Activate ${targetBiome.title} & sync NOAA station ${targetBiome.noaaStationId}",
                )
            }

            hasAny("lantern", "torch", "light steward", "illuminate") -> {
                val turnOff = hasAny("off", "extinguish", "darken")
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.TOGGLE_STEWARD_LANTERN,
                    confidence01 = 0.94f,
                    extractedChannel = 0,
                    extractedValue = if (turnOff) 0f else 1f,
                    secondaryParam = if (turnOff) "OFF" else "ON",
                    explanation = "Set Steward brass lantern illumination ${if (turnOff) "OFF" else "ON"}",
                )
            }

            hasAny("flight", "dogfight", "f-35", "f35", "f-117", "f117", "jet") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.OPEN_FLIGHT_SIM,
                    confidence01 = 0.96f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Open 3D Flight & Dogfight Simulator",
                )
            }

            hasAny("driving", "track car", "car sim", "race track") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.OPEN_DRIVING_SIM,
                    confidence01 = 0.95f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Open 3D Track Car Simulator",
                )
            }

            hasAny("iss", "orbital", "space sim", "space station") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.OPEN_SPACE_ISS_SIM,
                    confidence01 = 0.95f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Open Orbital ISS Space Simulator",
                )
            }

            hasAny("underwater", "shipwreck", "reef", "submarine", "dive") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.OPEN_UNDERWATER_REEF_SIM,
                    confidence01 = 0.95f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Open Underwater Reef & Shipwreck Simulator",
                )
            }

            hasAny("sanctuary", "steward", "pond", "anaconda") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.OPEN_SANCTUARY_GROVE,
                    confidence01 = 0.91f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Open 3D Sanctuary Grove Simulator",
                )
            }

            hasAny("obj", "cad", "hidden line", "teacup", "wireframe") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.OPEN_OBJ_CAD_STUDIO,
                    confidence01 = 0.95f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Open 3D Wavefront .OBJ & ISO Hidden-Line CAD Studio",
                )
            }

            hasAny("ark-64", "ark64", "sticker", "scan camera", "crypto", "vault", "reed-solomon", "encryption") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.OPEN_ARK64_VAULT,
                    confidence01 = 0.95f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Open Sovereign ARK-64 Cryptographic Image Vault",
                )
            }

            hasAny("dog", "canine", "bark", "cat", "feline", "meow", "purr", "bird song", "avian", "bio profile") -> {
                val profId = when {
                    hasAny("cat", "feline", "meow", "purr") -> "bio_cat_feline"
                    hasAny("bird", "avian", "chirp") -> "bio_bird_avian"
                    else -> "bio_dog_canine"
                }
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.SELECT_EAR_BIO_PROFILE,
                    confidence01 = 0.92f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = profId,
                    explanation = "Activate Engine Ear Bio-Acoustic Profile ($profId)",
                )
            }

            hasAny("preferred home", "default home", "preferred phone", "default phone", "default dialer", "dialer intro", "phone settings", "home settings", "dial ", "phone dialer") -> {
                val digits = clean.filter { it.isDigit() || it == '+' }
                val modeTag = if (digits.length >= 3 && hasAny("dial ", "call ")) "DIAL:$digits" else "ROLES"
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.OPEN_PHONE_DIALER_AND_ROLES,
                    confidence01 = 0.95f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = modeTag,
                    explanation = if (modeTag.startsWith("DIAL:")) "Open Phone Dialer pre-filled with $digits" else "Open Dialer Introduction & Preferred Home/Phone App Roles",
                )
            }

            hasAny("obd", "check engine", "dtc", "tachometer", "telemetry") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.OPEN_OBD_COCKPIT,
                    confidence01 = 0.93f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Open Bluetooth OBD-II Cockpit & DTC Scanner",
                )
            }

            hasAny("library", "axiom", "encyclopedia", "euclid", "locus") -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.OPEN_GROVE_LIBRARY,
                    confidence01 = 0.91f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = "",
                    explanation = "Open Grove Library & First-Principles Axiom Encyclopedia",
                )
            }

            else -> {
                InferredCommand(
                    rawUtterance = clean,
                    intent = CommandIntent.SENTIA_AI_FALLBACK,
                    confidence01 = 0.76f,
                    extractedChannel = 0,
                    extractedValue = 0f,
                    secondaryParam = clean,
                    explanation = "Forward natural-language query to Sentia AI Console",
                )
            }
        }
    }

    fun executeInferredCommand(activity: Activity, cmd: InferredCommand): String {
        val logEntry = "[${cmd.intent.domainTag}] \"${cmd.rawUtterance}\" -> ${cmd.explanation} (${(cmd.confidence01 * 100f).roundToInt()}%)"
        commandHistory.add(0, logEntry)
        while (commandHistory.size > 20) {
            commandHistory.removeAt(commandHistory.lastIndex)
        }

        return when (cmd.intent) {
            CommandIntent.OPEN_FLIGHT_SIM -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_FLIGHT)
                "Opened 3D Flight & Dogfight Simulator"
            }

            CommandIntent.OPEN_DRIVING_SIM -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_TRACK_CAR)
                "Opened 3D Track Car Simulator"
            }

            CommandIntent.OPEN_SANCTUARY_GROVE -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_SANCTUARY)
                "Opened 3D Sanctuary Grove Simulator"
            }

            CommandIntent.OPEN_SPACE_ISS_SIM -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_SPACE_ISS)
                "Opened Orbital ISS Space Simulator"
            }

            CommandIntent.OPEN_UNDERWATER_REEF_SIM -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_UNDERWATER)
                "Opened Underwater Reef & Shipwreck Simulator"
            }

            CommandIntent.SWITCH_BIOME_AND_NOAA -> {
                val sim = GroveSimulationHub.simulation
                val biome = GroveBiomeEnvironment.fromId(cmd.secondaryParam)
                SenviaNoaaBiomeAndWorldManager.activeBiome = biome
                SenviaNoaaBiomeAndWorldManager.applyProceduralSectorToSimulation(
                    sim,
                    SenviaNoaaBiomeAndWorldManager.sectorX,
                    SenviaNoaaBiomeAndWorldManager.sectorZ,
                )
                SenviaNoaaBiomeAndWorldManager.syncLiveNoaaWeatherAsync(activity, sim, biome) { summary ->
                    Toast.makeText(activity, summary, Toast.LENGTH_SHORT).show()
                }
                "Switched Sanctuary to ${biome.title} & triggered NOAA ${biome.noaaStationId} weather sync"
            }

            CommandIntent.EXPORT_SAVED_WORLD -> {
                val sim = GroveSimulationHub.simulation
                val (jsonFile, objFile) = SenviaNoaaBiomeAndWorldManager.exportSavedWorldBundle(activity, sim)
                "Exported Grove World -> ${jsonFile.name} + ${objFile.name}"
            }

            CommandIntent.TOGGLE_STEWARD_LANTERN -> {
                val sim = GroveSimulationHub.simulation
                sim.steward.lanternLit = cmd.extractedValue >= 0.5f
                StewardLanternLighting.lanternEnabled = sim.steward.lanternLit
                "Steward brass lantern is now ${if (sim.steward.lanternLit) "LIT" else "EXTINGUISHED"}"
            }

            CommandIntent.OPEN_GROVE_LIBRARY -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                SenviaNavigation.switchToTab(activity, SenviaGroveActivity::class.java)
                "Switched to Grove Knowledge Library & Physics Axioms"
            }

            CommandIntent.OPEN_OBJ_CAD_STUDIO -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                SenviaWavefrontObjCadStudioOverlay.open(activity, null)
                "Opened 3D Wavefront .OBJ & Hidden-Line CAD Studio"
            }

            CommandIntent.OPEN_ARK64_VAULT -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                SenviaArk64CryptoStudioOverlay.open(activity)
                "Opened Sovereign ARK-64 Cryptographic Image Vault"
            }

            CommandIntent.SELECT_EAR_BIO_PROFILE -> {
                val prof = MechanicsTrainedEarEngine.selectProfile(activity, cmd.secondaryParam)
                val mode = when (cmd.secondaryParam) {
                    "bio_cat_feline" -> 1
                    "bio_bird_avian" -> 3
                    else -> 0
                }
                EngineEarBridge.simulateBioAcousticProfile(activity, bioMode = mode)
                "Activated ${prof.name} profile in Engine Ear Cortex"
            }

            CommandIntent.CHECK_SYSTEM_UPDATE -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                SenviaSystemUpdateOverlay.open(activity)
                "Opened Systemwide Version Check & Update Studio"
            }

            CommandIntent.RPI_SET_SERVO_ANGLE -> {
                SenviaRpiControlEngine.setServoAngle(cmd.extractedChannel, cmd.extractedValue)
                cmd.explanation
            }

            CommandIntent.RPI_SET_MOTOR_SPEED -> {
                if (cmd.secondaryParam == "OPEN_STUDIO") {
                    SenviaSpeechCommandOverlay.closeIfOpen(activity)
                    SenviaRpiHardwareControlOverlay.open(activity)
                    "Opened Raspberry Pi PID, Servo & Motor Studio"
                } else {
                    SenviaRpiControlEngine.setMotorSpeedPct(cmd.extractedChannel, cmd.extractedValue)
                    cmd.explanation
                }
            }

            CommandIntent.RPI_CONFIGURE_PID -> {
                when (cmd.secondaryParam) {
                    "KP" -> SenviaRpiControlEngine.configurePidAxis(cmd.extractedChannel, kp = cmd.extractedValue)
                    "KI" -> SenviaRpiControlEngine.configurePidAxis(cmd.extractedChannel, ki = cmd.extractedValue)
                    "KD" -> SenviaRpiControlEngine.configurePidAxis(cmd.extractedChannel, kd = cmd.extractedValue)
                    else -> SenviaRpiControlEngine.configurePidAxis(cmd.extractedChannel, setpoint = cmd.extractedValue)
                }
                cmd.explanation
            }

            CommandIntent.OPEN_HARDWARE_LIMITS_AND_CATALOG -> {
                val msg = SenviaLimitStopSupervisor.runAllInterfacesSelfCheck()
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                SenviaHardwareCatalogOverlay.open(activity)
                msg
            }

            CommandIntent.RPI_EMERGENCY_STOP -> {
                if (cmd.secondaryParam == "CLEAR") {
                    SenviaRpiControlEngine.clearEmergencyStop()
                } else {
                    SenviaRpiControlEngine.triggerEmergencyStop()
                }
                SenviaRpiControlEngine.lastBridgeStatus
            }

            CommandIntent.OPEN_PHONE_DIALER_AND_ROLES -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                if (cmd.secondaryParam.startsWith("DIAL:")) {
                    val num = cmd.secondaryParam.removePrefix("DIAL:")
                    SenviaNavigation.switchToTab(activity, SenviaKeypadActivity::class.java) { intent ->
                        intent.putExtra(SenviaKeypadActivity.EXTRA_INITIAL_PHONE, num)
                    }
                    "Opened Phone Dialer for $num"
                } else {
                    SenviaDialerAndRolesConciergeOverlay.open(activity)
                    "Opened Phone Dialer Introduction & Preferred Home/Phone Roles"
                }
            }

            CommandIntent.OPEN_OBD_COCKPIT -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                SenviaObdDashboardOverlay.open(activity, SenviaObdDashboardOverlay.TAB_COCKPIT)
                "Opened OBD-II Telemetry Cockpit"
            }

            CommandIntent.SENTIA_AI_FALLBACK -> {
                SenviaSpeechCommandOverlay.closeIfOpen(activity)
                activity.startActivity(
                    Intent(activity, SenviaWebUiActivity::class.java).apply {
                        putExtra(SenviaWebUiActivity.EXTRA_SOUND_PROMPT, cmd.rawUtterance)
                    },
                )
                "Routed query to Sentia AI Console"
            }
        }
    }
}

/**
 * Full-screen On-Device Speech Recognition & Command Inference Studio Overlay (`SenviaSpeechCommandOverlay`).
 */
object SenviaSpeechCommandOverlay {
    const val OVERLAY_TAG = "senvia_speech_command_overlay"

    fun isOpen(activity: Activity): Boolean {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        return content.findViewWithTag<View>(OVERLAY_TAG) != null
    }

    fun closeIfOpen(activity: Activity): Boolean {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        val existing = content.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        content.removeView(existing)
        return true
    }

    fun open(activity: Activity) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        closeIfOpen(activity)

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(activity)
        var recognizer: SpeechRecognizer? = null
        var isListening = false
        var backCb: OnBackInvokedCallback? = null

        fun stopRecognizerCleanly() {
            isListening = false
            runCatching { recognizer?.stopListening() }
            runCatching { recognizer?.destroy() }
            recognizer = null
        }

        fun dismissOverlay() {
            stopRecognizerCleanly()
            if (Build.VERSION.SDK_INT >= 33 && backCb != null) {
                runCatching { activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCb!!) }
                backCb = null
            }
            closeIfOpen(activity)
        }

        val root = object : LinearLayout(activity) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismissOverlay()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }

            override fun onDetachedFromWindow() {
                stopRecognizerCleanly()
                super.onDetachedFromWindow()
            }
        }.apply {
            tag = OVERLAY_TAG
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            val pad = (12 * d).roundToInt()
            setPadding(pad, (28 * d).roundToInt(), pad, pad)
            this.setOnApplyWindowInsetsListener { v, insets ->
                val topInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetTop
                }
                val botInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.systemBars()).bottom
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetBottom
                }
                v.setPadding(pad, topInset + (8 * d).roundToInt(), pad, botInset + (8 * d).roundToInt())
                insets
            }
        }

        fun pill(label: String, stroke: Int, onClick: () -> Unit): Button = Button(activity).apply {
            text = label
            typeface = tf
            textSize = 10.5f
            isAllCaps = false
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            setPadding((12 * d).roundToInt(), (8 * d).roundToInt(), (12 * d).roundToInt(), (8 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, stroke, 14f, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { rightMargin = (6 * d).roundToInt() }
            setOnClickListener { onClick() }
        }

        val hdr = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hdr.addView(
            TextView(activity).apply {
                typeface = tf
                textSize = 12f
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "🎤 SPEECH RECOGNITION & COMMAND INFERENCE CORTEX"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        hdr.addView(pill("✕ Close", Color.parseColor("#EF4444")) { dismissOverlay() })
        root.addView(hdr)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = (8 * d).roundToInt()
            }
        }
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_BOTTOM, SenviaUiChrome.PRIMARY_CYAN, 16f, 1)
            val p = (12 * d).roundToInt()
            setPadding(p, p, p, p)
        }

        val stateTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10.5f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = "Ready — tap 🎙 Start Voice Capture (Offline ASR preferred) or enter a natural-language command below."
        }
        card.addView(stateTv)

        val utteranceInput = EditText(activity).apply {
            typeface = tf
            textSize = 11.5f
            hint = "e.g. \"Set servo 0 to 135 degrees\", \"Switch to mountain river biome\", \"Check system update\""
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 12f, 1)
            val p = (10 * d).roundToInt()
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (8 * d).roundToInt() }
        }
        card.addView(utteranceInput)

        val previewTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, (8 * d).roundToInt(), 0, (4 * d).roundToInt())
            text = "Inference Preview: awaiting utterance…"
        }
        card.addView(previewTv)

        val historyTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 9.8f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 14f, 1)
            val p = (10 * d).roundToInt()
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (10 * d).roundToInt() }
        }

        fun refreshHistoryText() {
            historyTv.text = if (SenviaSpeechCommandEngine.commandHistory.isEmpty()) {
                "Command Inference Log (18 intents active across Sims, NOAA Biomes, World Export, CAD, ARK-64, Engine Ear, Updater & RPi PID/Servo/Motor)."
            } else {
                SenviaSpeechCommandEngine.commandHistory.joinToString("\n")
            }
        }
        refreshHistoryText()

        fun runUtterance(raw: String, autoExecute: Boolean) {
            if (raw.isBlank()) return
            val inferred = SenviaSpeechCommandEngine.inferCommand(raw)
            previewTv.text = String.format(
                Locale.US,
                "Intent: %s [%s] (%.0f%%)\nAction: %s",
                inferred.intent.name,
                inferred.intent.domainTag,
                inferred.confidence01 * 100f,
                inferred.explanation,
            )
            if (autoExecute) {
                val outcome = SenviaSpeechCommandEngine.executeInferredCommand(activity, inferred)
                stateTv.text = "Executed: $outcome"
                refreshHistoryText()
                Toast.makeText(activity, outcome, Toast.LENGTH_SHORT).show()
            }
        }

        val micBtn = Button(activity).apply {
            text = "🎙 Start Live Speech Recognition"
            typeface = tf
            textSize = 11f
            isAllCaps = false
            setPadding((14 * d).roundToInt(), (10 * d).roundToInt(), (14 * d).roundToInt(), (10 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF133840.toInt(), SenviaUiChrome.PRIMARY_CYAN, 15f, 2)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (6 * d).roundToInt() }
        }

        micBtn.setOnClickListener {
            if (isListening) {
                stopRecognizerCleanly()
                micBtn.text = "🎙 Start Live Speech Recognition"
                stateTv.text = "Voice capture stopped."
                return@setOnClickListener
            }
            if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 5199)
                stateTv.text = "Requested RECORD_AUDIO permission — tap Start again once granted."
                return@setOnClickListener
            }
            if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
                stateTv.text = "On-device SpeechRecognizer service unavailable on this ROM — type or tap preset commands below."
                return@setOnClickListener
            }
            stopRecognizerCleanly()
            val sr = SpeechRecognizer.createSpeechRecognizer(activity)
            recognizer = sr
            sr.setRecognitionListener(
                object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        stateTv.text = "● Listening (on-device ASR active)…"
                    }

                    override fun onBeginningOfSpeech() {
                        stateTv.text = "● Capturing speech waveform…"
                    }

                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() {
                        isListening = false
                        micBtn.text = "🎙 Start Live Speech Recognition"
                    }

                    override fun onError(error: Int) {
                        isListening = false
                        micBtn.text = "🎙 Start Live Speech Recognition"
                        stateTv.text = "ASR status code $error — ready for retry or typed command."
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val part = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        if (part.isNotBlank()) {
                            utteranceInput.setText(part)
                            runUtterance(part, autoExecute = false)
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        isListening = false
                        micBtn.text = "🎙 Start Live Speech Recognition"
                        val top = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        if (top.isNotBlank()) {
                            utteranceInput.setText(top)
                            runUtterance(top, autoExecute = true)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                },
            )
            val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            isListening = true
            micBtn.text = "■ Stop Listening"
            sr.startListening(recIntent)
        }
        card.addView(micBtn)

        val execRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (8 * d).roundToInt(), 0, 0)
        }
        execRow.addView(
            pill("⚡ Infer & Execute", SenviaUiChrome.ACCENT_GOLD) {
                runUtterance(utteranceInput.text?.toString().orEmpty(), autoExecute = true)
            },
        )
        execRow.addView(
            pill("🔎 Dry-Run Inference", SenviaUiChrome.PRIMARY_CYAN) {
                runUtterance(utteranceInput.text?.toString().orEmpty(), autoExecute = false)
            },
        )
        card.addView(execRow)

        val sampleScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (10 * d).roundToInt(), 0, 0)
        }
        val sampleRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val sampleCommands = listOf(
            "Set servo 0 to 135 degrees",
            "Set PID axis 0 setpoint 120",
            "Set motor 1 speed 65",
            "Switch to mountain river biome",
            "Switch to Sonoran desert biome",
            "Light steward lantern",
            "Export world bundle",
            "Check system update",
            "Open flight dogfight simulator",
            "Activate dog bio profile",
        )
        for (sc in sampleCommands) {
            sampleRow.addView(
                pill(sc, SenviaUiChrome.BORDER_TEAL) {
                    utteranceInput.setText(sc)
                    runUtterance(sc, autoExecute = true)
                },
            )
        }
        sampleScroll.addView(sampleRow)
        card.addView(sampleScroll)

        col.addView(card)
        col.addView(historyTv)
        scroll.addView(col)
        root.addView(scroll)

        content.addView(
            root,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        root.requestFocus()

        if (Build.VERSION.SDK_INT >= 33) {
            val cb = OnBackInvokedCallback { dismissOverlay() }
            backCb = cb
            runCatching {
                activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    cb,
                )
            }
        }
    }
}
