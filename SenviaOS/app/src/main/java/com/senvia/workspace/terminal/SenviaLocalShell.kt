package com.senvia.workspace.terminal

import android.content.Context
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.config.SenviaAppVersion
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.log.SenviaActivityLog
import com.senvia.workspace.grove.AnimalGraphLayerView
import com.senvia.workspace.grove.GroveMaterialTexture
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.grove.GroveSpriteSheetId
import com.senvia.workspace.grove.RhpBudgetPreset
import com.senvia.workspace.net.SenviaCliNet
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Zero-Cryptography Local Loopback Shell Server & Client (`127.0.0.1:8022`, `v1.8.5`).
 *
 * Strictly binds `127.0.0.1` loopback with an in-memory per-boot session token,
 * framed binary/UTF-8 channels (`STDOUT`, `CWD`, `SIGINT`, `STDIN`), zero cryptographic
 * handshake overhead, and zero `/dev/ptmx` PTY dependency.
 */
object SenviaLocalShellProtocol {
    const val MAGIC_HEADER = "SENVIA_LOCAL_SHELL_1"
    const val FRAME_STDIN_LINE: Byte = 1
    const val FRAME_SIGINT: Byte = 2
    const val FRAME_CLOSE: Byte = 3
    const val FRAME_STDOUT: Byte = 10
    const val FRAME_CWD: Byte = 11
    const val FRAME_EXIT: Byte = 12
}

object SenviaLocalShellServer {

    const val DEFAULT_PORT = 8022
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile var activePort: Int = DEFAULT_PORT
        private set

    val sessionToken: String = UUID.randomUUID().toString().replace("-", "")

    @Synchronized
    fun ensureStarted(context: Context) {
        if (running.get() && serverSocket?.isClosed == false) return
        val appCtx = context.applicationContext
        val loopback = InetAddress.getByName("127.0.0.1")
        var bound: ServerSocket? = null
        for (p in intArrayOf(8022, 8023, 8024)) {
            try {
                bound = ServerSocket(p, 16, loopback).apply { reuseAddress = true }
                activePort = p
                break
            } catch (_: Throwable) {
            }
        }
        if (bound == null) {
            SenviaActivityLog.emit(SenviaActivityLog.Tag.SSH, "Failed binding local loopback shell on 8022..8024")
            return
        }
        serverSocket = bound
        running.set(true)
        SenviaActivityLog.emit(SenviaActivityLog.Tag.SSH, "Local Loopback Shell listening on 127.0.0.1:$activePort [Zero-Crypto • Zero-PTY]")

        Thread({
            while (running.get() && !bound.isClosed) {
                val sock = try {
                    bound.accept()
                } catch (_: Throwable) {
                    break
                }
                Thread({
                    handleLoopbackSession(appCtx, sock)
                }, "senvia-local-sh-conn").apply { isDaemon = true; start() }
            }
        }, "senvia-local-sh-accept").apply { isDaemon = true; start() }
    }

    private fun handleLoopbackSession(context: Context, sock: Socket) {
        if (sock.inetAddress?.isLoopbackAddress != true) {
            runCatching { sock.close() }
            return
        }
        sock.tcpNoDelay = true
        val txLock = Any()

        try {
            val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
            val dos = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))

            val magic = dis.readUTF()
            val token = dis.readUTF()
            val shellMode = dis.readUTF().ifBlank { "USER" }
            val requestedCwd = dis.readUTF()

            if (magic != SenviaLocalShellProtocol.MAGIC_HEADER || token != sessionToken) {
                SenviaActivityLog.emit(SenviaActivityLog.Tag.SSH, "Rejected unauthenticated local socket connection")
                sock.close()
                return
            }

            fun sendFrame(type: Byte, text: String) {
                val bytes = text.toByteArray(StandardCharsets.UTF_8)
                synchronized(txLock) {
                    runCatching {
                        dos.writeByte(type.toInt())
                        dos.writeInt(bytes.size)
                        dos.write(bytes)
                        dos.flush()
                    }
                }
            }

            val env = buildDefaultSessionEnv(context)
            var cwd = if (requestedCwd.isNotBlank() && File(requestedCwd).isDirectory) {
                File(requestedCwd)
            } else {
                File(env["HOME"] ?: "/").let { if (it.isDirectory) it else File("/") }
            }
            val activeProc = AtomicReference<Process?>(null)

            fun sendPrompt() {
                sendFrame(SenviaLocalShellProtocol.FRAME_CWD, cwd.absolutePath)
                val shortDir = cwd.absolutePath.replace("/storage/emulated/0/Senvia", "~/Senvia")
                val who = when (shellMode) {
                    "ROOT" -> "root@senvia"
                    "LINUX" -> "linux@senvia"
                    else -> "senvia@local"
                }
                val sym = if (shellMode == "ROOT") "#" else "$"
                sendFrame(SenviaLocalShellProtocol.FRAME_STDOUT, "$who:$shortDir $sym ")
            }

            SenviaActivityLog.emit(SenviaActivityLog.Tag.SSH, "Opened local session [$shellMode] cwd=${cwd.absolutePath}")
            sendFrame(
                SenviaLocalShellProtocol.FRAME_STDOUT,
                "SenviaOS ${SenviaAppVersion.bannerTag(context)} Local Shell [127.0.0.1:$activePort • ${SenviaLocaleManager.activeLanguageSpec(context).posixLocale}]\n",
            )
            sendPrompt()

            while (!sock.isClosed) {
                val fType = try {
                    dis.readByte()
                } catch (_: EOFException) {
                    break
                }
                val len = dis.readInt().coerceIn(0, 1_048_576)
                val payload = ByteArray(len)
                if (len > 0) dis.readFully(payload)

                when (fType) {
                    SenviaLocalShellProtocol.FRAME_SIGINT -> {
                        runCatching { activeProc.get()?.destroyForcibly() }
                        sendFrame(SenviaLocalShellProtocol.FRAME_STDOUT, "^C\n")
                        sendPrompt()
                    }
                    SenviaLocalShellProtocol.FRAME_CLOSE -> break
                    SenviaLocalShellProtocol.FRAME_STDIN_LINE -> {
                        val line = String(payload, StandardCharsets.UTF_8)
                        sendFrame(SenviaLocalShellProtocol.FRAME_STDOUT, "$line\n")
                        val trimmed = line.trim()
                        if (trimmed == "exit" || trimmed == "logout") {
                            sendFrame(SenviaLocalShellProtocol.FRAME_EXIT, "0")
                            break
                        }
                        Thread({
                            runCommandLine(
                                context = context,
                                line = line,
                                cwd = cwd,
                                env = env,
                                shellMode = shellMode,
                                onOut = { sendFrame(SenviaLocalShellProtocol.FRAME_STDOUT, it) },
                                onProc = { activeProc.set(it) },
                                onCwdChange = {
                                    cwd = it
                                    sendFrame(SenviaLocalShellProtocol.FRAME_CWD, cwd.absolutePath)
                                },
                            )
                            activeProc.set(null)
                            sendPrompt()
                        }, "senvia-local-job").apply { isDaemon = true; start() }
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            runCatching { sock.close() }
        }
    }

    private fun buildDefaultSessionEnv(context: Context): MutableMap<String, String> {
        val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(context)
        val userRoot = AndroidWorkspaceStorage(context).sharedRoot()
        val homeDir = File(userRoot, "Home").apply { mkdirs() }
        val apkPath = context.applicationInfo.sourceDir ?: ""
        val map = LinkedHashMap<String, String>()
        map["HOME"] = homeDir.absolutePath
        map["TERM"] = "xterm-256color"
        map["COLORTERM"] = "truecolor"
        map["SENVIA_APP_RUNTIME"] = rtRoot.absolutePath
        map["SENVIA_WORKSPACE"] = userRoot.absolutePath
        val posixLocale = SenviaLocaleManager.activeLanguageSpec(context).posixLocale
        val projectsDir = File(userRoot, "Projects").apply { mkdirs() }
        map["SENVIA_APK_PATH"] = apkPath
        map["LANG"] = posixLocale
        map["LC_ALL"] = posixLocale
        map["PYTHONIOENCODING"] = "utf-8"
        map["PYTHONDONTWRITEBYTECODE"] = "1"
        map["PYTHONPATH"] = "${projectsDir.absolutePath}:${rtRoot.absolutePath}/python/lib"
        map["NODE_PATH"] = "${rtRoot.absolutePath}/node_modules"
        map["LUA_PATH"] = "${projectsDir.absolutePath}/?.lua;;"
        map["PATH"] = "${rtRoot.absolutePath}/bin:/system_ext/bin:/data/local/senvia/bin:/data/data/com.termux/files/usr/bin:/system/bin"
        map["LD_LIBRARY_PATH"] = "/data/local/senvia/lib:${rtRoot.absolutePath}/lib:${rtRoot.absolutePath}/python/lib:/data/data/com.termux/files/usr/lib"
        val ca = File(rtRoot, "config/cacert.pem")
        if (ca.isFile) map["CURL_CA_BUNDLE"] = ca.absolutePath
        val wrc = File(rtRoot, "config/wgetrc")
        if (wrc.isFile) map["WGETRC"] = wrc.absolutePath
        return map
    }

    private fun runCommandLine(
        context: Context,
        line: String,
        cwd: File,
        env: MutableMap<String, String>,
        shellMode: String,
        onOut: (String) -> Unit,
        onProc: (Process?) -> Unit,
        onCwdChange: (File) -> Unit,
    ): Int {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return 0

        SenviaActivityLog.emit(SenviaActivityLog.Tag.SSH, "cmd [$shellMode] $trimmed")

        if (trimmed == "clear") {
            onOut("\u001b[2J")
            return 0
        }
        if (trimmed == "pwd") {
            onOut("${cwd.absolutePath}\n")
            return 0
        }
        if (trimmed == "grove" || trimmed.startsWith("grove ")) {
            val parts = tokenizeCommand(trimmed)
            return com.senvia.workspace.grove.GroveTerminalChapter0.executeGroveTerminalCommand(context, parts.drop(1), onOut)
        }
        if (trimmed == "grove-sim" || trimmed.startsWith("grove-sim ")) {
            val parts = tokenizeCommand(trimmed)
            val sub = parts.getOrNull(1)?.lowercase() ?: "status"
            val sim = GroveSimulationHub.simulation
            return when (sub) {
                "status" -> {
                    onOut(GroveSimulationHub.formatCliStatusReport())
                    0
                }
                "step" -> {
                    val count = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(1, 500) ?: 10
                    for (k in 0 until count) sim.stepSimulation()
                    onOut("Advanced Sanctuary Grove & 3D AirThermoSolver by $count step(s).\n")
                    onOut(GroveSimulationHub.formatCliStatusReport())
                    0
                }
                "pulse" -> {
                    val dT = parts.getOrNull(2)?.toFloatOrNull()?.coerceIn(-30f, 60f) ?: 8.5f
                    sim.pulseHearthNow(dT)
                    sim.stepSimulation()
                    onOut("Injected Hearth thermal pulse (${dT} C) -> AvgT=${sim.solver.avgTemperature} C.\n")
                    0
                }
                "regrid" -> {
                    val g = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(8, 48) ?: 24
                    val dx = 36.0f / g.toFloat()
                    val dy = 20.0f / g.toFloat()
                    sim.solver.reallocateGrid(g, g, g, dx, dy, dx, useTrilinear = true)
                    onOut("Reallocated 3D AirThermoSolver to ${g}x${g}x${g} (36.0x20.0x36.0m SI domain, dx=${dx}m, dy=${dy}m).\n")
                    0
                }
                "solar", "fog", "water" -> {
                    val ch = sim.solarTracker.chronometer
                    val fg = sim.fogEngine
                    val pw = sim.pondWaveforms
                    val sb = StringBuilder()
                    sb.appendLine("=== Sanctuary Grove Real-World Solar Ephemeris, Psychrometric Fog & Pond Waveform Audit ===")
                    sb.appendLine(ch.formatTelemetryLine())
                    sb.appendLine(
                        String.format(
                            java.util.Locale.US,
                            "Psychrometric Fog: T_air=%.2fC RH=%.1f%% T_dew=%.2fC (Delta=%.2fC) | Fog=%.1f%% beta=%.4fm^-1 Vis=%.0fm",
                            fg.meanAirTempC, fg.meanRelativeHumidity * 100f, fg.meanDewPointC, fg.dewPointDepressionC,
                            fg.fogDensityNorm * 100f, fg.extinctionPerMeter, fg.meteorologicalVisibilityM,
                        )
                    )
                    sb.appendLine(
                        String.format(
                            java.util.Locale.US,
                            "Pond Waveforms & Shadows: packets=%d E_wave=%.4fJ | shadowCasters=%d",
                            pw.activePacketCount, pw.activeWaveEnergyJ, sim.shadowEngine.lastRenderedShadowCasters,
                        )
                    )
                    for (ag in sim.animalGraphs) {
                        sb.appendLine(
                            String.format(
                                java.util.Locale.US,
                                "  %-14s: Behav=%s Stage=%s Hyd=%.2f Clean=%.2f WaterDepth=%.2fm Splash=%.2f",
                                ag.displayName, ag.activeBehavior.name, ag.activeTaskStage,
                                ag.physiology.hydration, ag.physiology.coatCleanliness,
                                ag.wadingWaterDepthM, ag.waterSplashIntensity,
                            )
                        )
                    }
                    onOut(sb.toString())
                    0
                }
                "physics", "scale" -> {
                    val reg = sim.fieldRegistry
                    val st = sim.steward
                    val sb = StringBuilder()
                    sb.appendLine("=== Sanctuary Grove True-to-Scale SI, Curved CGI Mesh & Newtonian F = m*a Audit ===")
                    sb.appendLine(
                        String.format(
                            java.util.Locale.US,
                            "Gravity: g = (0, -%.5f, 0) m/s^2 | Domain: %.1fm x %.1fm x %.1fm (%dx%dx%d, dx=%.2fm dy=%.2fm) | Scale: %.1f px/m@1x",
                            com.senvia.workspace.grove.GroveFieldRegistry.GRAVITY_MPS2,
                            reg.worldExtentX(), reg.worldExtentY(), reg.worldExtentZ(),
                            reg.sizeX, reg.sizeY, reg.sizeZ, reg.cellSizeX, reg.cellSizeY,
                            com.senvia.workspace.grove.GroveFieldRegistry.PX_PER_METER_UNIT,
                        )
                    )
                    sb.appendLine(
                        String.format(
                            java.util.Locale.US,
                            "Steward: stature=%.2fm eye=%.2fm mass=%.1fkg | F_GRF=%.1fN |v|=%.2fm/s |a|=%.2fm/s^2",
                            st.statureHeightM, st.eyeHeightM, st.massKg, st.groundReactionForceN,
                            kotlin.math.sqrt(st.vx * st.vx + st.vy * st.vy + st.vz * st.vz),
                            kotlin.math.sqrt(st.accelX * st.accelX + st.accelY * st.accelY + st.accelZ * st.accelZ),
                        )
                    )
                    for (ag in sim.animalGraphs) {
                        sb.appendLine(
                            String.format(
                                java.util.Locale.US,
                                "Fauna %-14s: H=%.3fm M=%.2fkg | F_grav=%.1fN F_GRF=%.1fN (FL=%.1f FR=%.1f HL=%.1f HR=%.1f) F_lift=%.1fN | State=%s",
                                ag.displayName, ag.effectiveShoulderHeightM(), ag.totalBodyMassKg(),
                                ag.gravityForceY, ag.totalGroundReactionForceN,
                                ag.limbVerticalGrfN[0], ag.limbVerticalGrfN[1], ag.limbVerticalGrfN[2], ag.limbVerticalGrfN[3],
                                ag.aerodynamicLiftForceN,
                                if (ag.species.hasAerodynamicWings) ag.avianFlightState.code else if (ag.species.speciesId.contains("vulpes")) ag.foxSpatialGaitMode.code else ag.activeTaskStage,
                            )
                        )
                    }
                    onOut(sb.toString())
                    0
                }
                "ledger" -> {
                    onOut("${sim.fieldRegistry.energyLedger.formatCompactLine()}\n")
                    0
                }
                "microclimates" -> {
                    onOut("${sim.ecologySolver.formatMicroclimateSummary()}\n")
                    0
                }
                "animals" -> {
                    onOut(sim.animalSolver.formatAnimalsCliReport(sim.animalGraphs))
                    0
                }
                "rhp" -> {
                    onOut(sim.resolutionHierarchy.formatDetailedCliReport())
                    0
                }
                "budget" -> {
                    val mode = parts.getOrNull(2)?.lowercase() ?: "normal"
                    sim.resolutionHierarchy.budgetPreset = when (mode) {
                        "tight", "low", "constrained" -> RhpBudgetPreset.CONSTRAINED_LOAD
                        "max", "r5", "microscope" -> RhpBudgetPreset.MICROSCOPE_BENCH
                        else -> RhpBudgetPreset.BALANCED_GROVE
                    }
                    sim.stepSimulation()
                    onOut("RHP ComputeBudget -> ${sim.resolutionHierarchy.budgetPreset.label}: ${sim.resolutionHierarchy.formatCompactHudLine()}\n")
                    0
                }
                "season" -> {
                    val nextS = sim.cycleSeason()
                    onOut("Season -> ${nextS.label} (Sun peak=${nextS.peakSolarElevationDeg} deg, Leaves=${sim.microEcology.liveAttachedLeavesCount} live / ${sim.microEcology.totalFallenLeavesCount} fallen)\n")
                    0
                }
                "sky" -> {
                    val nextW = sim.cycleWeatherMode()
                    sim.stepSimulation()
                    onOut("${nextW.label} -> Cloud=${(sim.skyClouds.cloudCoverageFraction * 100f).toInt()}% (LWC=${String.format(java.util.Locale.US, "%.2f", sim.skyClouds.cloudWaterContentKgM2)} kg/m^2, Rain=${String.format(java.util.Locale.US, "%.1f", sim.skyClouds.rainfallRateMmPerHr)} mm/h)\n")
                    0
                }
                "volume", "cycle" -> {
                    onOut(sim.volumetricCycle.formatVolumetricAndCycleReadout() + "\n")
                    0
                }
                "pressure" -> {
                    val pNext = sim.cycleBarometricPressure()
                    onOut("${pNext.label} -> rho_air=${String.format(java.util.Locale.US, "%.3f", sim.volumetricCycle.meanAirDensityKgM3)} kg/m^3, AirMass=${String.format(java.util.Locale.US, "%.1f", sim.volumetricCycle.totalAirMassKg)} kg\n")
                    0
                }
                "dim" -> {
                    val dNext = sim.cycleDimensionalModelMode()
                    onOut("${dNext.label} active\n")
                    0
                }
                "shader", "shaders" -> {
                    val sNext = sim.cycleShaderMode()
                    onOut("${sNext.label} (${sNext.assetFile})\n" + sim.rasterEffects.formatShaderRayRasterReadout(sim.lightRegistry, sim.cleanRayTracer) + "\n")
                    0
                }
                "lights" -> {
                    val lNext = sim.cycleLightRigPreset()
                    onOut("${lNext.label} -> ${sim.lightRegistry.activeEmitterCount} active emitters\n")
                    0
                }
                "raytrace", "rt" -> {
                    val rtNext = sim.cycleRayTraceMirrorMode()
                    onOut("${rtNext.label} -> BVH=${sim.cleanRayTracer.primitiveCount} prims, Rays=${sim.cleanRayTracer.raysTracedLastFrame}/frame\n")
                    0
                }
                "raster" -> {
                    val rNext = sim.cycleRasterEffectMode()
                    onOut("${rNext.label} -> PD-Fold=${sim.rasterEffects.pdEliminatedOpsLastFrame} ops, Spans=${sim.rasterEffects.scanlineSpansBlittedLastFrame}\n")
                    0
                }
                "tone" -> {
                    val tNext = sim.cycleDisplayFidelityProfile()
                    onOut("${tNext.label} (R=${tNext.rGain}, G=${tNext.gGain}, B=${tNext.bGain}, gamma=${tNext.gamma})\n")
                    0
                }
                "camera", "3p" -> {
                    val fNext = sim.cycleThirdPersonFraming()
                    onOut("${fNext.label} -> " + sim.thirdPersonRig.formatCompactCameraStatus() + "\n")
                    0
                }
                "ecology" -> {
                    onOut(sim.microEcology.formatCompactEcologyStatus(sim.solarTracker, sim.skyClouds) + "\n")
                    0
                }
                "grow" -> {
                    val seasons = parts.getOrNull(2)?.toFloatOrNull()?.coerceIn(0.2f, 5.0f) ?: 1.0f
                    sim.advanceTreeGrowthSeason(seasons)
                    onOut("Grew ${sim.treeEntities.size} multi-cohort trees (+${seasons} season, total=${sim.grownSeasonsCount}) -> LOD segs=${sim.fractalGrowthSolver.activeRenderedSegmentCount}/${sim.fractalGrowthSolver.fullDepthTheoreticalSegmentCount}, Ledger: ${sim.fieldRegistry.energyLedger.formatCompactLine()}\n")
                    0
                }
                "textures" -> {
                    val sb = StringBuilder()
                    sb.appendLine("Sanctuary Grove Texture & Active Sprite Pack (5-level RHP MipChain):")
                    for (t in GroveMaterialTexture.values()) {
                        sb.appendLine("  [TEX] ${t.name} -> assets/grove_textures/${t.assetFileName} (tile=${t.isSeamlessTile})")
                    }
                    for (sp in GroveSpriteSheetId.values()) {
                        sb.appendLine("  [SPR] ${sp.name} -> assets/grove_textures/${sp.assetFileName} (${sp.frameCount} frames)")
                    }
                    sb.appendLine("Active World Sprites in Flight: ${sim.activeSprites.worldSprites.size}")
                    onOut(sb.toString())
                    0
                }
                "mip" -> {
                    val arg = parts.getOrNull(2)?.lowercase()
                    sim.resolutionHierarchy.mipFilteringEnabled = when (arg) {
                        "off", "0", "false", "raw" -> false
                        "on", "1", "true", "auto" -> true
                        else -> !sim.resolutionHierarchy.mipFilteringEnabled
                    }
                    sim.stepSimulation()
                    onOut("RHP MipFiltering -> ${if (sim.resolutionHierarchy.mipFilteringEnabled) "TRILINEAR AUTO" else "MIP-OFF FULL-RES (768x1080 comparison)"}\n")
                    0
                }
                "graph" -> {
                    val reqLayer = parts.getOrNull(2)?.uppercase() ?: "ANATOMICAL"
                    val layer = AnimalGraphLayerView.values().firstOrNull { it.name.startsWith(reqLayer) } ?: AnimalGraphLayerView.ANATOMICAL
                    sim.activeGraphLayerView = layer
                    val sb = StringBuilder()
                    for (ag in sim.animalGraphs) {
                        val subEdges = ag.viewLayer(layer)
                        sb.appendLine("${ag.displayName} [${layer.label} View]: ${subEdges.size}/${ag.edges.size} active multigraph edges")
                    }
                    onOut(sb.toString())
                    0
                }
                "strain" -> {
                    val doe = sim.animalGraphs.firstOrNull()
                    if (doe != null) {
                        val mode = parts.getOrNull(2)?.lowercase() ?: "toggle"
                        if (mode == "clear" || mode == "heal" || (mode == "toggle" && doe.impairments.isNotEmpty())) {
                            doe.clearImpairments()
                            onOut("Cleared limb impairment on ${doe.displayName} (normal symmetric gait restored).\n")
                        } else {
                            doe.applyLimbImpairment(7, "Front-Left Fetlock Strain")
                            for (k in 0 until 8) sim.stepSimulation()
                            onOut("Applied Front-Left Fetlock Strain to ${doe.displayName} -> behavior=${doe.activeBehavior.name}, injuryLoad=${doe.physiology.injuryLoad}\n")
                        }
                    }
                    0
                }
                "candle" -> {
                    val arg = parts.getOrNull(2)?.lowercase()
                    sim.sanctuaryCandleLit = when (arg) {
                        "on", "1", "true", "lit" -> true
                        "off", "0", "false" -> false
                        else -> !sim.sanctuaryCandleLit
                    }
                    onOut("Sanctuary Candle Lantern (${sim.sanctuaryCandleWatts}W): ${if (sim.sanctuaryCandleLit) "LIT" else "EXTINGUISHED"}\n")
                    0
                }
                "walk" -> {
                    val tx = parts.getOrNull(2)?.toFloatOrNull() ?: (sim.solver.worldExtentX() * 0.28f)
                    val tz = parts.getOrNull(3)?.toFloatOrNull() ?: (sim.solver.worldExtentZ() * 0.34f)
                    sim.commandStewardWalkTo(tx, tz)
                    for (k in 0 until 15) sim.stepSimulation()
                    onOut("Steward walking toward (${tx}, ${tz}) -> now at (${sim.steward.x}, ${sim.steward.z}), LOD segs=${sim.fractalGrowthSolver.activeRenderedSegmentCount}/${sim.fractalGrowthSolver.fullDepthTheoreticalSegmentCount}\n")
                    0
                }
                "export" -> {
                    val res = sim.exportSnapshot(context)
                    onOut("Exported ${res.cellCount} cells:\n  ${res.temperatureCsvPath}\n  ${res.velocityCsvPath}\n  ${res.humidityCsvPath}\n  ${res.energyLedgerJsonPath}\n  ${res.worldJsonPath}\n")
                    0
                }
                else -> {
                    onOut("Usage: grove-sim [status | ledger | rhp | camera | shader | lights | raytrace | raster | tone | volume | cycle | pressure | dim | season | sky | ecology | grow [seasons] | textures | budget <normal|tight|max> | mip <on|off> | microclimates | animals | graph <layer> | strain [heal] | candle [on|off] | walk <x> <z> | step [N] | pulse [dT] | regrid <16|24|32> | export]\n")
                    1
                }
            }
        }
        if (
            trimmed == "flight-sim" || trimmed.startsWith("flight-sim ") ||
            trimmed == "sims-status" || trimmed.startsWith("sims-status ")
        ) {
            val parts = trimmed.split(Regex("\\s+"))
            val sub = parts.getOrNull(1)?.lowercase().orEmpty()
            val eng = com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.sharedFlightEngine
            com.senvia.workspace.sims.SenviaSimulatorConfig.sync(context)
            when (sub) {
                "climb" -> eng.resetFlightScenario("CLIMB_THROUGH_CLOUDS")
                "above" -> eng.resetFlightScenario("ABOVE_CLOUDS_DAY")
                "night", "stars" -> eng.resetFlightScenario("NIGHT_STARS_ABOVE_CLOUDS")
                "dusk" -> eng.resetFlightScenario("GOLDEN_DUSK_SKIM")
                "step" -> {
                    val n = (parts.getOrNull(2)?.toIntOrNull() ?: 12).coerceIn(1, 240)
                    val lod = com.senvia.workspace.sims.SenviaSimulatorConfig.resolveActiveLodTier(eng.scheduler.emaFrameCpuMs)
                    val pm = com.senvia.workspace.sims.SenviaSimulatorConfig.predictorModeCached
                    for (i in 0 until n) eng.stepFrame(lod, pm)
                }
            }
            onOut(com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.formatCliReport(context))
            return 0
        }
        if (trimmed == "quicknav" || trimmed.startsWith("quicknav ") || trimmed == "stream-status" || trimmed.startsWith("stream-status ")) {
            val parts = trimmed.split(Regex("\\s+"))
            when (parts.first()) {
                "stream-status" -> {
                    val sub = parts.getOrNull(1)?.lowercase()
                    if (sub == "on") com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.setTelemetryStreamEnabled(context, true)
                    else if (sub == "off") com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.setTelemetryStreamEnabled(context, false)
                    onOut(com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.emitAdbTelemetryFrame(context, "shell") + "\n")
                }
                else -> {
                    val cmd = parts.getOrNull(1)
                    if (cmd.isNullOrBlank() || cmd == "map") {
                        onOut(com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.buildSentiaRagSystemMap(context) + "\n")
                    } else {
                        onOut(com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.executeDebugCommand(context, cmd) + "\n")
                    }
                }
            }
            return 0
        }
        if (trimmed == "senvia-core" || trimmed.startsWith("senvia-core ")) {
            val parts = trimmed.split(Regex("\\s+")).drop(1)
            onOut(com.senvia.workspace.core.SenviaIntegratedCorePackages.runCliCommand(context, parts) + "\n")
            return 0
        }
        if (trimmed == "sentia" || trimmed.startsWith("sentia ")) {
            val arg = trimmed.removePrefix("sentia").trim()
            if (arg.isEmpty()) {
                onOut("Usage: sentia </ps|/netstat|/pty ...|/ssh ...|/tiles ...|/home ...|/apps|/open <app>|prompt>\n")
                return 0
            }
            val dec = com.senvia.workspace.webui.SentiaPreDispatchParser.parseAndManageRequest(context, arg, allowSideEffects = true)
            val reply = dec.immediateDeterministicReply
                ?: com.senvia.workspace.webui.SentiaEngineeringToolPipeline.tryHandleDirectSlashCommand(context, arg)
                ?: dec.enrichedSystemNote.ifBlank { "[${dec.routeBadge}] Sentia core offline or LLM required for open-ended prompt. Use /ps, /netstat, /pty, /ssh, /tiles, /home, /apps, /open." }
            onOut(reply + "\n")
            return 0
        }
        if (trimmed == "ps" || trimmed.startsWith("ps ")) {
            val arg = trimmed.removePrefix("ps").trim()
            val inclThreads = arg.contains("-t", true) || arg.contains("threads", true)
            val filt = arg.replace(Regex("-[a-zA-Z]+"), "").replace("threads", "", true).trim()
            onOut(SentiaTerminalPtyAndSshBridge.inspectProcessesPsAll(context, filt, inclThreads) + "\n")
            return 0
        }
        if (trimmed == "netstat" || trimmed.startsWith("netstat ") || trimmed == "ss" || trimmed.startsWith("ss ") || trimmed == "firewall" || trimmed.startsWith("firewall ")) {
            val rest = trimmed.substringAfter(' ', "").trim()
            val toks = rest.split(' ', limit = 2)
            val act = if (rest.isEmpty()) "status" else toks[0].lowercase()
            val known = setOf("status", "posture", "diagnose", "eval", "allow", "deny")
            val (effAct, effParam) = if (act in known) act to toks.getOrElse(1) { "" } else "status" to rest
            onOut(SentiaTerminalPtyAndSshBridge.inspectAndControlFirewallNetstat(context, effAct, effParam) + "\n")
            return 0
        }
        if (trimmed == "pty" || trimmed.startsWith("pty ")) {
            val rest = trimmed.removePrefix("pty").trim()
            val out = when {
                rest.isEmpty() || rest.equals("list", true) -> SentiaTerminalPtyAndSshBridge.ptySessionListSummary()
                rest.startsWith("open", true) -> SentiaTerminalPtyAndSshBridge.ptySessionOpen(context, rest.substringAfter(' ', "/system/bin/sh"))
                rest.startsWith("send ", true) -> {
                    val p = rest.removePrefix("send ").split(' ', limit = 2)
                    SentiaTerminalPtyAndSshBridge.ptySessionSend(p.getOrElse(0) { "" }, p.getOrElse(1) { "" })
                }
                rest.startsWith("read ", true) -> SentiaTerminalPtyAndSshBridge.ptySessionRead(rest.substringAfter(' ').trim())
                rest.startsWith("close ", true) -> SentiaTerminalPtyAndSshBridge.ptySessionClose(rest.substringAfter(' ').trim())
                rest.startsWith("signal ", true) -> {
                    val p = rest.removePrefix("signal ").split(' ', limit = 2)
                    SentiaTerminalPtyAndSshBridge.ptySessionSignal(p.getOrElse(0) { "" }, p.getOrElse(1) { "SIGINT" })
                }
                else -> {
                    val r = SentiaTerminalPtyAndSshBridge.execInNativePty(context, rest, cwdPath = cwd.absolutePath)
                    "[${r.backend} exit=${r.exitCode} ${r.durationMs}ms ${r.safetyNote}]\n${r.output}"
                }
            }
            onOut(out + "\n")
            return 0
        }
        if (trimmed == "ssh" || trimmed.startsWith("ssh ")) {
            val rest = trimmed.removePrefix("ssh").trim()
            val out = when {
                rest.isEmpty() || rest.equals("bookmarks", true) -> {
                    val bms = SentiaTerminalPtyAndSshBridge.listSshBookmarks(context)
                    if (bms.isEmpty()) "No saved SSH bookmarks. Usage: ssh probe <user@host[:port]> | ssh <user@host[:port]> [cmd]"
                    else "Saved SSH bookmarks (no passwords):\n" + bms.joinToString("\n") { "• $it" }
                }
                rest.startsWith("probe ", true) -> SentiaTerminalPtyAndSshBridge.probeSshServer(context, rest.substringAfter(' ').trim())
                else -> {
                    val p = rest.split(' ', limit = 2)
                    SentiaTerminalPtyAndSshBridge.sshExecuteOrBridge(context, p[0], p.getOrElse(1) { "" })
                }
            }
            onOut(out + "\n")
            return 0
        }
        if (trimmed == "tiles" || trimmed.startsWith("tiles ")) {
            val rest = trimmed.removePrefix("tiles").trim()
            val p = rest.split(' ', limit = 2)
            onOut(com.senvia.workspace.shell.SentiaSystemTilesHomeAndAppsController.controlActiveTile(context, p.getOrElse(0) { "list" }.ifBlank { "list" }, p.getOrElse(1) { "" }) + "\n")
            return 0
        }
        if (trimmed == "home-ctl" || trimmed.startsWith("home-ctl ")) {
            val rest = trimmed.removePrefix("home-ctl").trim()
            val p = rest.split(' ', limit = 2)
            onOut(com.senvia.workspace.shell.SentiaSystemTilesHomeAndAppsController.controlHomescreen(context, p.getOrElse(0) { "status" }.ifBlank { "status" }, p.getOrElse(1) { "" }) + "\n")
            return 0
        }
        if (trimmed == "apps" || trimmed.startsWith("apps ")) {
            val q = trimmed.removePrefix("apps").trim()
            val list = com.senvia.workspace.shell.SentiaSystemTilesHomeAndAppsController.discoverAppsAndStudios(context, q)
            onOut(buildString {
                appendLine("Apps & Studios (${list.size}):")
                for (c in list.take(40)) appendLine("  [${c.kind}] ${c.label} -> ${c.routeOrPackage}")
            })
            return 0
        }
        if (trimmed.startsWith("open-app ")) {
            val q = trimmed.removePrefix("open-app ").trim()
            onOut(com.senvia.workspace.shell.SentiaSystemTilesHomeAndAppsController.openAppOrStudio(context, q) + "\n")
            return 0
        }
        if (trimmed == "netdb" || trimmed.startsWith("netdb ")) {
            val rest = trimmed.removePrefix("netdb").trim()
            val parts = rest.split(Regex("\\s+"))
            val sub = parts.getOrNull(0).orEmpty().lowercase().ifBlank { "status" }
            val eng = com.senvia.workspace.firewall.SenviaNetworkSqlAndWhoisEngine
            val out = when (sub) {
                "poll" -> eng.pollNetworkSnapshotOnce(context, runOccasionalDeepInspect = false)
                "inspect" -> eng.pollNetworkSnapshotOnce(context, runOccasionalDeepInspect = true)
                "types", "status" -> eng.queryTypeBreakdownSummary(context)
                "list", "flows" -> {
                    val tf = parts.getOrNull(1).orEmpty()
                    val sort = parts.getOrNull(2).orEmpty().ifBlank { "type" }
                    val flows = eng.queryTrackedFlows(context, tf, sort, 40)
                    if (flows.isEmpty()) "No tracked flows in SQLite yet. Run 'netdb poll'."
                    else flows.joinToString("\n") { "${it.trafficType.badge} ${it.appLabel} ${it.protocol} ${it.remoteIp}:${it.remotePort} [R${it.riskScore}] org='${it.whoisOrg}' | ${it.purpose}" }
                }
                "packets" -> {
                    val pkts = eng.queryRecentPacketInspections(context, 15)
                    if (pkts.isEmpty()) "No occasional packet inspections recorded yet."
                    else pkts.joinToString("\n") { "${it.protocol} ${it.dstEp} (${it.pktLen}B) ${it.flagsOrHint} | ${it.payloadHint}" }
                }
                "whois" -> {
                    val ip = parts.getOrNull(1).orEmpty().ifBlank { "1.1.1.1" }
                    val w = eng.resolveWhois(context, ip, allowNetworkPort43 = true)
                    "WHOIS ${w.ipKey}: org=${w.orgName} asn=${w.asn} cidr=${w.cidr} cc=${w.country} src=${w.source}\n${w.rawExcerpt}"
                }
                "auto" -> {
                    val s = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    eng.setAutoPollIntervalSec(context, s)
                    "SQLite network auto-poll set to ${eng.autoPollIntervalSec(context)}s"
                }
                "prune" -> "Pruned ${eng.pruneDatabase(context)} stale row(s)."
                "export" -> eng.exportSqlLedgerJson(context).toString(2)
                else -> "Usage: netdb [poll|inspect|types|list [type] [type|risk|traffic|recent]|packets|whois <ip>|auto <0|20|60>|prune|export]"
            }
            onOut(out + "\n")
            return 0
        }
        if (trimmed.startsWith("whois ")) {
            val ip = trimmed.removePrefix("whois ").trim()
            val w = com.senvia.workspace.firewall.SenviaNetworkSqlAndWhoisEngine.resolveWhois(context, ip, allowNetworkPort43 = true)
            onOut("WHOIS ${w.ipKey}: org=${w.orgName} asn=${w.asn} cidr=${w.cidr} net=${w.netName} cc=${w.country} src=${w.source}\n${w.rawExcerpt}\n")
            return 0
        }
        if (trimmed == "sim-pause" || trimmed.startsWith("sim-pause ")) {
            val sub = trimmed.removePrefix("sim-pause").trim().lowercase()
            val cfg = com.senvia.workspace.sims.SenviaSimulatorConfig
            when (sub) {
                "on", "1", "true", "pause" -> cfg.setSimulationsPaused(true)
                "off", "0", "false", "resume" -> cfg.setSimulationsPaused(false)
                "toggle" -> cfg.toggleSimulationsPaused()
            }
            onOut("Simulations paused (0 Hz Choreographer halt): ${cfg.simulationsPaused}\n")
            return 0
        }
        if (trimmed == "screen-poll" || trimmed.startsWith("screen-poll ")) {
            val parts = trimmed.removePrefix("screen-poll").trim().split(Regex("\\s+"))
            val sub = parts.getOrNull(0).orEmpty().lowercase().ifBlank { "status" }
            val pol = com.senvia.workspace.vision.SenviaCameraAndScreenshotPoller
            val out = when (sub) {
                "shot", "once", "now" -> pol.pollScreenshotOnce(context)
                "start" -> { val s = parts.getOrNull(1)?.toIntOrNull() ?: 15; pol.setScreenshotPollIntervalSec(context, s); "Screen auto-poll -> ${pol.screenshotPollIntervalSec(context)}s" }
                "stop", "off" -> { pol.setScreenshotPollIntervalSec(context, 0); "Screen auto-poll -> OFF (0 Hz)" }
                else -> "ScreenPoller: ${pol.lastScreenStatus} auto=${pol.screenshotPollIntervalSec(context)}s delta=${pol.lastScreenDeltaPct}%"
            }
            onOut(out + "\n")
            return 0
        }
        if (trimmed == "cam-poll" || trimmed.startsWith("cam-poll ")) {
            val parts = trimmed.removePrefix("cam-poll").trim().split(Regex("\\s+"))
            val sub = parts.getOrNull(0).orEmpty().lowercase().ifBlank { "status" }
            val pol = com.senvia.workspace.vision.SenviaCameraAndScreenshotPoller
            val out = when (sub) {
                "shot", "once", "now" -> pol.pollCameraOnce(context)
                "start" -> { val s = parts.getOrNull(1)?.toIntOrNull() ?: 30; pol.setCameraPollIntervalSec(context, s); "Camera auto-poll -> ${pol.cameraPollIntervalSec(context)}s" }
                "stop", "off" -> { pol.setCameraPollIntervalSec(context, 0); "Camera auto-poll -> OFF (0 Hz)" }
                else -> "CamPoller: ${pol.lastCamStatus} auto=${pol.cameraPollIntervalSec(context)}s perm=${pol.hasCameraPermission(context)}"
            }
            onOut(out + "\n")
            return 0
        }
        if (trimmed == "peace") {
            onOut(com.senvia.workspace.vision.SenviaCameraAndScreenshotPoller.buildInnerPeaceAwarenessReport(context) + "\n")
            return 0
        }
        if (trimmed == "rammap" || trimmed == "treemap" || trimmed == "iostat") {
            onOut(com.senvia.workspace.files.SenviaSquarifiedTreemapEngine.statusJson(context) + "\n")
            return 0
        }
        if (trimmed == "rom-forge") {
            onOut(com.senvia.workspace.core.SenviaCustomRomForge.statusJson() + "\n")
            return 0
        }
        if (trimmed == "cd" || trimmed.startsWith("cd ")) {
            val arg = if (trimmed == "cd") (env["HOME"] ?: "/") else trimmed.removePrefix("cd ").trim().trim('"', '\'')
            val target = when {
                arg == "~" -> File(env["HOME"] ?: "/")
                arg.startsWith("~/") -> File(env["HOME"] ?: "/", arg.removePrefix("~/"))
                arg.startsWith("/") -> File(arg)
                else -> File(cwd, arg)
            }
            val resolved = runCatching { target.canonicalFile }.getOrElse { target }
            return if (resolved.isDirectory) {
                onCwdChange(resolved)
                0
            } else {
                onOut("cd: no such directory: $arg\n")
                1
            }
        }
        if (trimmed.startsWith("export ") && !trimmed.contains(";") && !trimmed.contains("|")) {
            val spec = trimmed.removePrefix("export ").trim()
            val eq = spec.indexOf('=')
            if (eq > 0) {
                env[spec.substring(0, eq).trim()] = spec.substring(eq + 1).trim().trim('"', '\'')
                return 0
            }
        }

        // Direct in-JVM BoringSSL fast path for simple `curl` / `wget` invocations
        val hasShellMeta = trimmed.any { it in charArrayOf('|', ';', '&', '>', '<', '`', '$') }
        if (!hasShellMeta && (trimmed == "curl" || trimmed.startsWith("curl ") || trimmed == "wget" || trimmed.startsWith("wget "))) {
            val tokens = tokenizeCommand(trimmed)
            if (tokens.isNotEmpty()) {
                val streamBridge = object : OutputStream() {
                    private val buf = ByteArrayOutputStream(256)
                    override fun write(b: Int) {
                        buf.write(b)
                        if (b == '\n'.code || buf.size() >= 1024) flush()
                    }
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        buf.write(b, off, len)
                        if (buf.size() >= 1024) flush()
                    }
                    override fun flush() {
                        if (buf.size() > 0) {
                            onOut(buf.toString("UTF-8"))
                            buf.reset()
                        }
                    }
                }
                val rc = SenviaCliNet.executeInProcess(tokens[0], tokens.drop(1), cwd, streamBridge, streamBridge)
                streamBridge.flush()
                return rc
            }
        }

        val rtBin = SenviaRuntimeBootstrap.runtimeBinDir(context).absolutePath
        val prelude = buildString {
            append("senvia-ctl() { /system/bin/sh '").append(rtBin).append("/senvia-ctl' \"$@\"; }; ")
            append("senvia-pack-installer() { /system/bin/sh '").append(rtBin).append("/senvia-pack-installer' \"$@\"; }; ")
            append("senvia-uninstall() { /system/bin/sh '").append(rtBin).append("/senvia-uninstall' \"$@\"; }; ")
            append("senvia-workspace() { /system/bin/sh '").append(rtBin).append("/senvia-workspace' \"$@\"; }; ")
            append("llama-cli() { /system/bin/sh '").append(rtBin).append("/llama-cli' \"$@\"; }; ")
            append("llama-server() { /system/bin/sh '").append(rtBin).append("/llama-server' \"$@\"; }; ")
            append("curl() { /system/bin/sh '").append(rtBin).append("/curl' \"$@\"; }; ")
            append("wget() { /system/bin/sh '").append(rtBin).append("/wget' \"$@\"; }; ")
            append("ollama() { /system/bin/sh '").append(rtBin).append("/ollama' \"$@\"; }; ")
            append("senvia-cc() { /system/bin/sh '").append(rtBin).append("/senvia-cc' \"$@\"; }; ")
            append("senvia-js() { /system/bin/sh '").append(rtBin).append("/senvia-js' \"$@\"; }; ")
            append("senvia-lua() { /system/bin/sh '").append(rtBin).append("/senvia-lua' \"$@\"; }; ")
        }
        val wrappedScript = "${prelude}cd '${cwd.absolutePath.replace("'", "'\\''")}' 2>/dev/null || true; $trimmed"

        return try {
            val pb = when (shellMode) {
                "ROOT" -> ProcessBuilder("su", "-c", wrappedScript)
                else -> {
                val (bestSh, _) = com.senvia.workspace.android.SenviaOpenSourceManager.findBestInteractiveShell(context)
                val exe = if (bestSh.startsWith("/data/user/") || bestSh.startsWith("/data/data/com.senvia.")) "/system/bin/sh" else bestSh
                ProcessBuilder(exe, "-c", wrappedScript)
            }
            }
            if (cwd.isDirectory && !cwd.absolutePath.startsWith("/data/user/") && !cwd.absolutePath.startsWith("/data/data/com.senvia.")) {
                pb.directory(cwd)
            }
            pb.environment().putAll(env)
            pb.redirectErrorStream(true)
            val proc = pb.start()
            onProc(proc)
            runCatching { proc.outputStream.close() }
            val buf = ByteArray(1024)
            val ins = proc.inputStream
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                onOut(String(buf, 0, n, StandardCharsets.UTF_8))
            }
            proc.waitFor()
        } catch (t: Throwable) {
            onOut("shell error: ${t.message}\n")
            127
        }
    }

    private fun tokenizeCommand(cmd: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < cmd.length) {
            val c = cmd[i]
            when {
                c == '\\' && !inSingle && i + 1 < cmd.length -> cur.append(cmd[++i])
                c == '\'' && !inDouble -> inSingle = !inSingle
                c == '"' && !inSingle -> inDouble = !inDouble
                c.isWhitespace() && !inSingle && !inDouble -> {
                    if (cur.isNotEmpty()) { out.add(cur.toString()); cur.clear() }
                }
                else -> cur.append(c)
            }
            i++
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }
}

class SenviaLocalShellClient(
    private val port: Int,
    private val token: String,
    private val shellMode: String,
    private val initialCwd: String,
    private val onStdout: (String) -> Unit,
    private val onCwdChanged: (String) -> Unit,
    private val onDisconnect: (Int) -> Unit,
) {
    private val connected = AtomicBoolean(false)
    @Volatile private var sock: Socket? = null
    @Volatile private var dos: DataOutputStream? = null
    private val txLock = Any()

    fun connectAsync() {
        Thread({
            try {
                val s = Socket()
                s.tcpNoDelay = true
                s.connect(InetSocketAddress("127.0.0.1", port), 4_000)
                sock = s
                val dis = DataInputStream(BufferedInputStream(s.getInputStream()))
                val out = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
                dos = out

                synchronized(txLock) {
                    out.writeUTF(SenviaLocalShellProtocol.MAGIC_HEADER)
                    out.writeUTF(token)
                    out.writeUTF(shellMode)
                    out.writeUTF(initialCwd)
                    out.flush()
                }
                connected.set(true)

                var exitCode = 0
                while (connected.get() && !s.isClosed) {
                    val fType = try {
                        dis.readByte()
                    } catch (_: EOFException) {
                        break
                    }
                    val len = dis.readInt().coerceIn(0, 1_048_576)
                    val buf = ByteArray(len)
                    if (len > 0) dis.readFully(buf)
                    val txt = String(buf, StandardCharsets.UTF_8)
                    when (fType) {
                        SenviaLocalShellProtocol.FRAME_STDOUT -> onStdout(txt)
                        SenviaLocalShellProtocol.FRAME_CWD -> onCwdChanged(txt)
                        SenviaLocalShellProtocol.FRAME_EXIT -> {
                            exitCode = txt.toIntOrNull() ?: 0
                            break
                        }
                    }
                }
                connected.set(false)
                onDisconnect(exitCode)
            } catch (t: Throwable) {
                connected.set(false)
                onStdout("\n[Local shell socket error: ${t.message}]\n")
                onDisconnect(-1)
            } finally {
                runCatching { sock?.close() }
            }
        }, "senvia-local-sh-rx").apply { isDaemon = true; start() }
    }

    fun sendLine(line: String) {
        sendFrame(SenviaLocalShellProtocol.FRAME_STDIN_LINE, line)
    }

    fun sendInterrupt() {
        sendFrame(SenviaLocalShellProtocol.FRAME_SIGINT, "")
    }

    fun close() {
        if (connected.compareAndSet(true, false)) {
            sendFrame(SenviaLocalShellProtocol.FRAME_CLOSE, "")
        }
        runCatching { sock?.close() }
    }

    private fun sendFrame(type: Byte, text: String) {
        val out = dos ?: return
        Thread({
            val bytes = text.toByteArray(StandardCharsets.UTF_8)
            synchronized(txLock) {
                runCatching {
                    out.writeByte(type.toInt())
                    out.writeInt(bytes.size)
                    out.write(bytes)
                    out.flush()
                }
            }
        }, "senvia-local-sh-tx").apply { isDaemon = true; start() }
    }
}
