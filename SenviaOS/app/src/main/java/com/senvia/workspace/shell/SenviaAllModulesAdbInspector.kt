package com.senvia.workspace.shell

import android.content.Context
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.audio.EngineEarMidiEngine
import com.senvia.workspace.audio.SenviaAudioPlayer
import com.senvia.workspace.audio.SenviaInstrumentPackManager
import com.senvia.workspace.audio.latestAudioUnderrunCount
import com.senvia.workspace.audio.latestMbLowGrDb
import com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner
import com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab
import com.senvia.workspace.cad.SenviaGroveObjStudioBridge
import com.senvia.workspace.docs.SenviaMastersOfArtsSciencesAcademy
import com.senvia.workspace.firewall.GuardLogRepository
import com.senvia.workspace.firewall.SenviaGuardEnforcementEvidenceV3
import com.senvia.workspace.firewall.SenviaGuardEngine
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.grove.SanctuaryStewardshipQuestEngine
import com.senvia.workspace.grove.StewardLanternLighting
import com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough
import com.senvia.workspace.net.SenviaClusterMeshEngine
import com.senvia.workspace.obd.ObdDtcCatalog
import com.senvia.workspace.obd.SenviaObdEngine
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import com.senvia.workspace.webui.SenviaPhase0Router
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Zero-screenshot structured JSON inspector and command dispatcher covering EVERY SenviaOS module
 * over `SENVIA_STREAM` (`adb logcat -s SENVIA_STREAM:I`), with deep Guard Firewall & OBD-II parity.
 */
object SenviaAllModulesAdbInspector {

    fun guardStatusJson(context: Context): JSONObject {
        SenviaGuardEngine.ensureLoaded(context)
        val pending = SenviaGuardEngine.listPendingAlerts(context)
        val conns = runCatching { SenviaGuardEngine.scanLiveAndRetainedConnections(context) }.getOrDefault(emptyList())
        val ev = SenviaGuardEnforcementEvidenceV3.snapshot()
        return JSONObject()
            .put("module", "guard")
            .put("posture", SenviaGuardEngine.activePosture.id)
            .put("postureBadge", SenviaGuardEngine.activePosture.badge)
            .put("rememberedRuleCount", SenviaGuardEngine.rememberedRuleCount(context))
            .put("pendingAlertCount", pending.size)
            .put("pendingAlerts", JSONArray().apply {
                for (a in pending.take(12)) {
                    put(JSONObject()
                        .put("key", a.key)
                        .put("pkg", a.packageName)
                        .put("app", a.shortAppName)
                        .put("proto", a.protocol)
                        .put("port", a.port)
                        .put("dest", a.destination)
                        .put("reason", a.reason))
                }
            })
            .put("connectionCount", conns.size)
            .put("activeConnections", conns.count { it.status == "LIVE_ACTIVE" })
            .put("restrictedConnections", conns.count { it.status == "RESTRICTED" })
            .put("evidenceCount", ev.size)
            .put("recentEvidence", JSONArray().apply {
                for (r in ev.take(8)) {
                    put(JSONObject().put("rule", r.ruleKey).put("state", r.state.name).put("detail", r.detail))
                }
            })
            .put("logTail", GuardLogRepository.readTail(context, 12))
    }

    fun obdStatusJson(): JSONObject {
        val s = SenviaObdEngine.snapshot
        return JSONObject()
            .put("module", "obd")
            .put("connectionState", s.connectionState)
            .put("telemetryLive", SenviaObdEngine.isTelemetryLive())
            .put("transport", s.transportKind)
            .put("adapter", s.adapterName)
            .put("protocol", s.protocolName)
            .put("vin", s.vin)
            .put("rpm", s.rpm)
            .put("speedKmh", s.speedKmh)
            .put("coolantC", s.coolantC)
            .put("intakeAirC", s.intakeAirC)
            .put("oilTempC", s.oilTempC)
            .put("throttlePct", s.throttlePct.toDouble())
            .put("engineLoadPct", s.engineLoadPct.toDouble())
            .put("mapKpa", s.mapKpa)
            .put("baroKpa", s.baroKpa)
            .put("mafGps", s.mafGramsPerSec.toDouble())
            .put("stftPct", s.shortFuelTrimPct.toDouble())
            .put("ltftPct", s.longFuelTrimPct.toDouble())
            .put("timingDeg", s.timingAdvanceDeg.toDouble())
            .put("voltage", s.moduleVoltage.toDouble())
            .put("fuelPct", s.fuelLevelPct.toDouble())
            .put("gear", s.estimatedGear)
            .put("mil", s.milIlluminated)
            .put("storedDtcCount", s.storedDtcCount)
            .put("dtcs", JSONArray().apply {
                for (d in s.dtcs) {
                    put(JSONObject()
                        .put("code", d.code)
                        .put("status", d.statusKind)
                        .put("severity", d.severity)
                        .put("subsystem", d.subsystem)
                        .put("title", d.title))
                }
            })
            .put("readiness", JSONArray().apply {
                for ((k, v) in s.readinessMonitors) put(JSONObject().put("monitor", k).put("state", v))
            })
            .put("loggingActive", s.loggingActive)
            .put("loggedRows", s.loggedRows)
            .put("statusNote", s.statusNote)
    }

    fun groveStatusJson(): JSONObject {
        val sim = GroveSimulationHub.simulation
        return JSONObject()
            .put("module", "grove")
            .put("hasBrassLantern", SanctuaryStewardshipQuestEngine.hasBrassLantern)
            .put("lanternEnabled", StewardLanternLighting.lanternEnabled)
            .put("lanternFuelPct", (StewardLanternLighting.fuelLevel01 * 100f).roundToInt())
            .put("sanctuaryCandleLit", sim.sanctuaryCandleLit)
    }

    fun simsStatusJson(): JSONObject {
        val fl = SenviaSimulatorsStudioOverlay.sharedFlightEngine
        val dr = SenviaSimulatorsStudioOverlay.sharedTrackCarEngine
        val sp = SenviaSimulatorsStudioOverlay.sharedSpaceEngine
        val mk = SenviaSimulatorsStudioOverlay.sharedMechEngine
        val rf = SenviaSimulatorsStudioOverlay.sharedUnderwaterEngine
        return JSONObject()
            .put("module", "sims")
            .put("flight", JSONObject()
                .put("altM", fl.posY.toDouble())
                .put("airspeedMps", fl.airspeedMps.toDouble())
                .put("deIceOn", fl.wingDeIceEnabled)
                .put("wingIce01", fl.wingIceAccum01.toDouble()))
            .put("drive", JSONObject()
                .put("speedMps", dr.playerCar.vxLocalFwd.toDouble())
                .put("rpm", dr.playerCar.engineRpm)
                .put("lap", dr.playerCar.lapCount))
            .put("space", JSONObject()
                .put("mode", sp.simMode.name)
                .put("continent", sp.subOrbitalContinentLabel)
                .put("posX", sp.posX.toDouble())
                .put("posY", sp.posY.toDouble())
                .put("posZ", sp.posZ.toDouble()))
            .put("mech", JSONObject()
                .put("hp", mk.hp.toDouble())
                .put("maxHp", mk.maxHp.toDouble())
                .put("heat01", mk.heat01.toDouble())
                .put("overheated", mk.overheated)
                .put("kills", mk.killsTotal))
            .put("reef", JSONObject()
                .put("depthM", rf.depthMeters.toDouble())
                .put("speedKnots", rf.speedKnots.toDouble()))
    }

    fun cabStatusJson(): JSONObject {
        val asm = SenviaCabGenerativeAssemblyDesigner.lastAssembly
        return JSONObject()
            .put("module", "cab")
            .put("hasAssembly", asm != null)
            .put("archetypeCount", SenviaCabGenerativeAssemblyDesigner.ARCHETYPE_OPTIONS.size)
            .apply {
                if (asm != null) {
                    put("title", asm.brief.ideaTitle)
                    put("revision", asm.revisionTag)
                    put("level", asm.hierarchyLevel.code)
                    put("levelTitle", asm.hierarchyLevel.title)
                    put("parts", asm.components.size)
                    put("explode01", asm.explode01.toDouble())
                    put("massKg", asm.estimatedTotalMassKg.toDouble())
                    put("vertices", asm.combinedMesh.vertexCount)
                    put("triangles", asm.combinedMesh.triangleCount)
                    put("cab01Passed", asm.cab01Audit.cab01Passed)
                    put("warnings", JSONArray(asm.compatibilityWarnings))
                }
            }
    }

    fun circuitStatusJson(): JSONObject {
        val design = SenviaCircuitDesignAndCalloutLab.activeDesign
        val rep = SenviaCircuitDesignAndCalloutLab.lastSolveReport
            ?: SenviaCircuitDesignAndCalloutLab.solveCircuitAndAuditErc(design)
        return JSONObject()
            .put("module", "circuit")
            .put("boardId", design.id)
            .put("title", design.title)
            .put("sizeMm", "${design.widthMm}x${design.heightMm}")
            .put("parts", design.components.size)
            .put("totalRailMa", rep.totalRailCurrentMa.toDouble())
            .put("traceWidthMm", rep.ipc2221TraceWidthMm.toDouble())
            .put("ercPassed", rep.ercPassed)
            .put("ercViolationCount", rep.ercViolations.size)
            .put("ercViolations", JSONArray(rep.ercViolations))
            .put("calloutCount", rep.callouts.size)
            .put("nodeVoltages", JSONObject().apply { rep.nodeVoltages.forEach { (k, v) -> put(k, v.toDouble()) } })
    }

    fun abstainStatusJson(): JSONObject = JSONObject()
        .put("module", "abstain_walkthrough")
        .put("domainCount", SenviaEpistemicAbstainWalkthrough.AbstainDomain.values().size)
        .put("boardProfileCount", SenviaEpistemicAbstainWalkthrough.BOARD_PROFILES.size)
        .put("boards", JSONArray().apply {
            for (b in SenviaEpistemicAbstainWalkthrough.BOARD_PROFILES) {
                put(JSONObject()
                    .put("id", b.id)
                    .put("boardName", b.title)
                    .put("logicVolt", b.logicVolts.toDouble())
                    .put("pins", b.assignments.size))
            }
        })

    fun mastersStatusJson(): JSONObject = JSONObject()
        .put("module", "masters_arts_sciences")
        .put("pillarCount", SenviaMastersOfArtsSciencesAcademy.PILLARS.size)
        .put("pillars", JSONArray().apply {
            for (p in SenviaMastersOfArtsSciencesAcademy.PILLARS) {
                put(JSONObject()
                    .put("num", p.pillarNum)
                    .put("badge", p.disciplineBadge)
                    .put("title", p.title)
                    .put("route", p.targetRoute)
                    .put("cmd", p.targetCmd))
            }
        })

    fun buildAllModulesReport(context: Context): JSONObject {
        val ps = SenviaAudioPlayer.state
        val diag = EngineEarMidiEngine.latestBusDiagnostics
        val compiled = SenviaGroveObjStudioBridge.lastCompiledAsset
        val filesRoot = runCatching { AndroidWorkspaceStorage(context).sharedRoot() }.getOrNull()
        val report = JSONObject()
            .put("ts", System.currentTimeMillis())
            .put("route", SenviaQuickNavAndAdbStream.lastRoute)
            .put("guard", guardStatusJson(context))
            .put("obd", obdStatusJson())
            .put("grove", groveStatusJson())
            .put("sims", simsStatusJson())
            .put("cad", JSONObject()
                .put("module", "cad")
                .put("hasLastCompiled", compiled != null)
                .put("lastTitle", compiled?.title.orEmpty())
                .put("lastMaterial", compiled?.material?.id.orEmpty()))
            .put("cab", cabStatusJson())
            .put("circuit", circuitStatusJson())
            .put("abstain", abstainStatusJson())
            .put("masters", mastersStatusJson())
            .put("audio", JSONObject()
                .put("module", "audio")
                .put("playerPlaying", ps.playing)
                .put("playerTrack", ps.trackTitle)
                .put("midiSeqPlaying", EngineEarMidiEngine.seqPlaying)
                .put("midiPack", SenviaInstrumentPackManager.activePackName)
                .put("midiPeakDbfs", diag.peakDbfs.toDouble())
                .put("midiUnderruns", latestAudioUnderrunCount)
                .put("mbLowGrDb", latestMbLowGrDb.toDouble()))
            .put("cluster", JSONObject()
                .put("module", "cluster")
                .put("nodeCount", SenviaClusterMeshEngine.activeRoster().size)
                .put("workerRunning", SenviaClusterMeshEngine.workerRunning)
                .put("summary", SenviaClusterMeshEngine.lastStatusSummary))
            .put("files", JSONObject()
                .put("module", "files")
                .put("sharedRoot", filesRoot?.absolutePath.orEmpty())
                .put("sharedRootEntries", runCatching { filesRoot?.list()?.size ?: 0 }.getOrDefault(0)))
            .put("sentia", JSONObject()
                .put("module", "sentia")
                .put("offloadReady", runCatching { SenviaPhase0Router.isAnyOffloadReady(context) }.getOrDefault(false))
                .put("offloadSummary", runCatching { SenviaPhase0Router.activeOffloadSummary(context) }.getOrDefault("local")))
        runCatching {
            File(context.applicationContext.filesDir, "senvia_all_modules_report.json")
                .writeText(report.toString(2), StandardCharsets.UTF_8)
        }
        return report
    }

    /**
     * Handles extended zero-screenshot module commands. Returns null when [cmdRaw] is not handled here.
     */
    fun tryExecuteModuleCommand(context: Context, cmdRaw: String): String? {
        val raw = cmdRaw.trim()
        val low = raw.lowercase(Locale.US)
        return when {
            // ── Guard Firewall ──
            low == "guard_status" -> guardStatusJson(context).toString()
            low.startsWith("guard_posture:") -> {
                val id = raw.substringAfter(':').trim().lowercase(Locale.US)
                val target = SenviaGuardEngine.GuardSecurityPosture.values().firstOrNull {
                    it.id.equals(id, true) || it.name.equals(id, true)
                } ?: return JSONObject().put("ok", false).put("error", "Unknown posture '$id'").toString()
                SenviaGuardEngine.activePosture = target
                GuardLogRepository.append(context, "ADB", "Posture switched to ${target.id}")
                JSONObject().put("ok", true).put("posture", target.id).put("badge", target.badge).toString()
            }
            low.startsWith("guard_diagnose:") -> {
                val ep = raw.substringAfter(':').trim()
                val diag = SenviaGuardEngine.diagnoseEndpointAndPortRule(context, ep)
                JSONObject().put("ok", true).put("endpoint", ep).put("diagnosis", diag).toString()
            }
            low.startsWith("guard_eval:") -> {
                val parts = raw.removePrefix("guard_eval:").split(':', limit = 4)
                val pkg = parts.getOrNull(0).orEmpty().ifBlank { "com.senvia.workspace" }
                val proto = parts.getOrNull(1).orEmpty().ifBlank { "TCP" }
                val port = parts.getOrNull(2)?.toIntOrNull() ?: 443
                val ep = parts.getOrNull(3).orEmpty().ifBlank { "127.0.0.1:$port" }
                val res = SenviaGuardEngine.evaluatePolicyV3(context, pkg, proto, port, ep, isSystemPackage = false)
                JSONObject()
                    .put("ok", true)
                    .put("pkg", pkg)
                    .put("proto", proto)
                    .put("port", port)
                    .put("endpoint", ep)
                    .put("decision", res.decision.name)
                    .put("reason", res.reason)
                    .toString()
            }
            low.startsWith("guard_rule:") -> {
                val parts = raw.removePrefix("guard_rule:").split(':', limit = 4)
                if (parts.size < 4) return JSONObject().put("ok", false).put("error", "Use guard_rule:<allow|deny>:<pkg>:<proto>:<port>").toString()
                val approve = parts[0].equals("allow", true) || parts[0].equals("true", true)
                val pkg = parts[1].trim()
                val proto = parts[2].trim().uppercase(Locale.US)
                val port = parts[3].trim().toIntOrNull() ?: return JSONObject().put("ok", false).put("error", "Invalid port").toString()
                val key = SenviaGuardEngine.setExplicitCanonicalPortRule(context, pkg, proto, port, approve)
                JSONObject().put("ok", true).put("ruleKey", key).put("allow", approve).toString()
            }
            low == "guard_connections" -> {
                val conns = SenviaGuardEngine.scanLiveAndRetainedConnections(context)
                JSONObject().put("ok", true).put("count", conns.size).put("connections", JSONArray().apply {
                    for (c in conns.take(25)) {
                        put(JSONObject()
                            .put("pkg", c.packageName)
                            .put("app", c.appLabel)
                            .put("proto", c.protocol)
                            .put("local", c.localEndpoint)
                            .put("remote", c.remoteEndpoint)
                            .put("port", c.remotePort)
                            .put("socketState", c.socketState)
                            .put("status", c.status))
                    }
                }).toString()
            }
            low == "guard_integrity_scan" -> {
                val latch = CountDownLatch(1)
                var outSummary = "timeout"
                SenviaGuardEngine.runGuardIntegrityScanAsync(context) { res ->
                    outSummary = res.summary
                    latch.countDown()
                }
                latch.await(5, TimeUnit.SECONDS)
                JSONObject().put("ok", outSummary != "timeout").put("summary", outSummary).toString()
            }

            // ── OBD-II Diagnostics ──
            low == "obd_status" -> obdStatusJson().toString()
            low == "obd_sim_start" -> {
                SenviaObdEngine.startBenchSimulator(context, injectSampleCelFaults = false)
                obdStatusJson().put("ok", true).toString()
            }
            low == "obd_sim_cel" -> {
                SenviaObdEngine.startBenchSimulator(context, injectSampleCelFaults = true)
                obdStatusJson().put("ok", true).toString()
            }
            low == "obd_sim_stop" || low == "obd_disconnect" -> {
                SenviaObdEngine.disconnect()
                obdStatusJson().put("ok", true).toString()
            }
            low == "obd_faults_on" -> {
                SenviaObdEngine.setSimulatorFaults(true)
                obdStatusJson().put("ok", true).toString()
            }
            low == "obd_faults_off" -> {
                SenviaObdEngine.setSimulatorFaults(false)
                obdStatusJson().put("ok", true).toString()
            }
            low == "obd_dtc_scan" -> {
                val latch = CountDownLatch(1)
                var found: List<ObdDtcCatalog.DtcEntry> = SenviaObdEngine.snapshot.dtcs
                SenviaObdEngine.requestDtcScanAsync { list -> found = list; latch.countDown() }
                latch.await(3, TimeUnit.SECONDS)
                JSONObject().put("ok", true).put("count", found.size).put("dtcs", JSONArray().apply {
                    for (d in found) put(JSONObject().put("code", d.code).put("severity", d.severity).put("title", d.title))
                }).toString()
            }
            low == "obd_dtc_clear" -> {
                val latch = CountDownLatch(1)
                var msg = "clear_requested"
                SenviaObdEngine.requestClearDtcsMode04Async { r -> msg = r; latch.countDown() }
                latch.await(3, TimeUnit.SECONDS)
                JSONObject().put("ok", true).put("mode04", msg).put("storedDtcCount", SenviaObdEngine.snapshot.storedDtcCount).toString()
            }
            low.startsWith("obd_dtc_lookup:") -> {
                val code = raw.substringAfter(':').trim().uppercase(Locale.US)
                val e = ObdDtcCatalog.lookupDtc(code)
                JSONObject()
                    .put("ok", true)
                    .put("code", e.code)
                    .put("severity", e.severity)
                    .put("subsystem", e.subsystem)
                    .put("title", e.title)
                    .put("likelyCauses", e.likelyCauses)
                    .put("recommendedCheck", e.recommendedCheck)
                    .toString()
            }
            low.startsWith("obd_elm:") -> {
                val elmCmd = raw.substringAfter(':').trim()
                val latch = CountDownLatch(1)
                var resp = "pending"
                SenviaObdEngine.sendManualCommandAsync(elmCmd) { r -> resp = r; latch.countDown() }
                latch.await(3, TimeUnit.SECONDS)
                JSONObject().put("ok", true).put("elmCmd", elmCmd).put("response", resp).toString()
            }
            low == "obd_log_start" -> {
                val f = SenviaObdEngine.startCsvTripLog(context)
                JSONObject().put("ok", f != null).put("csvPath", f?.absolutePath.orEmpty()).toString()
            }
            low == "obd_log_stop" -> {
                val f = SenviaObdEngine.stopCsvTripLog()
                JSONObject().put("ok", true).put("csvPath", f?.absolutePath.orEmpty()).toString()
            }

            // ── Remaining Modules ──
            low == "grove_status" -> groveStatusJson().toString()
            low == "sims_status" -> simsStatusJson().toString()
            low == "cad_status" -> buildAllModulesReport(context).getJSONObject("cad").toString()
            low == "cab_status" -> cabStatusJson().toString()
            low.startsWith("cab_design:") -> {
                val parts = raw.substringAfter(':').split(':')
                val arch = parts.getOrNull(0).orEmpty().ifBlank { "cell_phone_robot_rover" }
                val explode = parts.getOrNull(1)?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.08f
                val brief = SenviaCabGenerativeAssemblyDesigner.defaultBriefForArchetype(arch)
                val asm = SenviaCabGenerativeAssemblyDesigner.synthesizeAssembly(brief, explode01 = explode, context = context)
                com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(asm)
                cabStatusJson().put("ok", true).put("rationale", asm.levelRationale).toString()
            }
            low.startsWith("cab_refine:") -> {
                val mode = raw.substringAfter(':').trim().ifBlank { "lightweight" }
                val base = SenviaCabGenerativeAssemblyDesigner.lastAssembly
                    ?: SenviaCabGenerativeAssemblyDesigner.synthesizeAssembly(
                        SenviaCabGenerativeAssemblyDesigner.defaultBriefForArchetype("cell_phone_robot_rover"),
                        context = context,
                    )
                val refined = SenviaCabGenerativeAssemblyDesigner.refineAssembly(base, mode, context = context)
                com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(refined)
                cabStatusJson().put("ok", true).put("revisions", refined.revisionLog.size).toString()
            }
            low == "circuit_status" -> circuitStatusJson().toString()
            low.startsWith("circuit_load:") -> {
                val tpl = raw.substringAfter(':').trim().ifBlank { "cellbot_power_and_estop" }
                val design = SenviaCircuitDesignAndCalloutLab.loadTemplate(tpl)
                SenviaCircuitDesignAndCalloutLab.solveCircuitAndAuditErc(design)
                circuitStatusJson().put("ok", true).toString()
            }
            low == "circuit_solve" -> {
                SenviaCircuitDesignAndCalloutLab.solveCircuitAndAuditErc(SenviaCircuitDesignAndCalloutLab.activeDesign)
                circuitStatusJson().put("ok", true).toString()
            }
            low == "circuit_export" -> {
                val dir = SenviaCircuitDesignAndCalloutLab.exportManufacturingCalloutPackage(context, SenviaCircuitDesignAndCalloutLab.activeDesign)
                JSONObject().put("ok", true).put("exportDir", dir.absolutePath).toString()
            }
            low == "circuit_to_cad" || low.startsWith("circuit_to_cad:") -> {
                val tpl = if (low.contains(':')) raw.substringAfter(':').trim() else ""
                val design = if (tpl.isNotEmpty()) SenviaCircuitDesignAndCalloutLab.loadTemplate(tpl) else SenviaCircuitDesignAndCalloutLab.activeDesign
                SenviaCircuitDesignAndCalloutLab.solveCircuitAndAuditErc(design)
                val pcbAsm = SenviaCircuitDesignAndCalloutLab.build3dPcbAssembly(design)
                val applied = com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(pcbAsm)
                JSONObject()
                    .put("ok", true)
                    .put("boardId", design.id)
                    .put("parts", pcbAsm.components.size)
                    .put("appliedToCad", applied)
                    .toString()
            }
            low == "abstain_status" -> abstainStatusJson().toString()
            low.startsWith("abstain_propose:") -> {
                val boardId = raw.substringAfter(':').trim().ifBlank { "esp32_devkitc_3v3" }
                val bp = SenviaEpistemicAbstainWalkthrough.findBoardProfile(boardId)
                val bundle = SenviaEpistemicAbstainWalkthrough.buildProposition(
                    boardId = bp.id,
                    driverTopology = SenviaEpistemicAbstainWalkthrough.DRIVER_TOPOLOGIES.first(),
                    checks = listOf(false, false, false, false),
                )
                JSONObject()
                    .put("ok", true)
                    .put("boardId", bp.id)
                    .put("stage", bundle.stage.badge)
                    .put("crc16", bundle.verifiedPinMapCrc16)
                    .put("pins", bp.assignments.size)
                    .put("summary", bundle.formatMarkdownSummary())
                    .toString()
            }
            low.startsWith("abstain_attest:") -> {
                val boardId = raw.substringAfter(':').trim().ifBlank { "esp32_devkitc_3v3" }
                val bp = SenviaEpistemicAbstainWalkthrough.findBoardProfile(boardId)
                val bundle = SenviaEpistemicAbstainWalkthrough.buildProposition(
                    boardId = bp.id,
                    driverTopology = SenviaEpistemicAbstainWalkthrough.DRIVER_TOPOLOGIES.first(),
                    checks = listOf(true, true, true, true),
                )
                JSONObject()
                    .put("ok", true)
                    .put("boardId", bp.id)
                    .put("stage", bundle.stage.badge)
                    .put("crc16", bundle.verifiedPinMapCrc16)
                    .put("pins", bp.assignments.size)
                    .toString()
            }
            low == "masters_status" -> mastersStatusJson().toString()
            low.startsWith("masters_pillar:") -> {
                val num = raw.substringAfter(':').trim().toIntOrNull()?.coerceIn(1, 7) ?: 1
                val p = SenviaMastersOfArtsSciencesAcademy.PILLARS.first { it.pillarNum == num }
                JSONObject()
                    .put("ok", true)
                    .put("num", p.pillarNum)
                    .put("badge", p.disciplineBadge)
                    .put("title", p.title)
                    .put("lineage", p.mastersLineage)
                    .put("principle", p.corePrinciple)
                    .put("capstone", p.capstoneExercise)
                    .put("route", p.targetRoute)
                    .put("cmd", p.targetCmd)
                    .toString()
            }
            low == "audio_status" -> buildAllModulesReport(context).getJSONObject("audio").toString()
            low == "cluster_status" -> buildAllModulesReport(context).getJSONObject("cluster").toString()
            low == "files_status" -> buildAllModulesReport(context).getJSONObject("files").toString()
            low == "sentia_status" -> buildAllModulesReport(context).getJSONObject("sentia").toString()
            low == "all_modules_status" -> buildAllModulesReport(context).toString()
            else -> null
        }
    }
}
