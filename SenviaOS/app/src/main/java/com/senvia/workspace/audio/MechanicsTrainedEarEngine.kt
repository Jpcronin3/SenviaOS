package com.senvia.workspace.audio

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.os.Environment
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

object MechanicsTrainedEarEngine {
    const val MECHANIC_PROFILE_SCHEMA_VERSION = 1

    enum class MachineDomain(val code: Int, val shortLabel: String, val description: String) {
        IC_ENGINE(0, "IC Engine / Clutch", "4-stroke or 2-stroke engines, manual/auto transmissions, belts & starters"),
        AC_INDUCTION_MOTOR(1, "AC Motor (60/50Hz)", "Single/3-phase AC induction motors, bench grinders, blowers, Shop tools"),
        BLDC_VFD_BRUSHED(2, "BLDC / VFD / Brushed", "BLDC hub/spindle motors, VFD drives, brushed power tools & steppers"),
        GEN_COMPRESSOR(3, "Generator / Compressor", "Engine/electric generators, air compressors, well/coolant pumps & HVAC"),
        BIO_CANINE(4, "Dog / Canine", "Canine barks (140-460 Hz bursts), sub-harmonic growls, whines & alert howls"),
        BIO_FELINE(5, "Cat / Feline", "Feline arched meows (350-900 Hz), 22-32 Hz laryngeal purr AM & defensive hiss"),
        BIO_AVIAN(6, "Bird / Avian", "Songbird syringeal FM chirps (1.3-4.2 kHz), rapid trills & corvid harmonic caws"),
        BIO_HUMAN_SPEECH(7, "Human Speech", "Human vocal pitch F0 (85-310 Hz), F1/F2 vowel formants & prosodic cadence"),
        ENV_NATURAL_WEATHER(8, "Wind / Rain / Water", "Wind shear LF turbulence, raindrop micro-impulses & stream flow");

        companion object {
            fun fromCode(code: Int): MachineDomain = values().firstOrNull { it.code == code } ?: IC_ENGINE
        }
    }

    data class MachineProfile(
        val id: String,
        val name: String,
        val domain: MachineDomain,
        val nativeSlot: Int,
        val notes: String = "",
    )

    data class ExpertDiagnosticCue(
        val motifCode: Int,
        val motifTitle: String,
        val groveRefId: String,
        val whatTrainedEarHears: String,
        val whatItCouldBe: String,
        val quickVerificationCheck: String,
    )

    data class ArchetypeMemoryEntry(
        val profileId: String,
        val archetypeIdHex: String,
        val motifCode: Int,
        val label: String,
        val firstHeardMs: Long,
        val lastHeardMs: Long,
        val prevHeardMs: Long,
        val timesHeard: Int,
        val baseCentroidHz: Int,
        val baseDropHz: Int,
        val baseSlipMs: Int,
        val baseHfWhinePermille: Int,
        val lastConfirmStatus: Int,
        val lastSimilarityPermille: Int,
        val lastWhatChanged: String,
        val expertCueSummary: String,
        val groveRefId: String,
    )

    data class LiveSequenceObservation(
        val profileId: String = "veh_engine_clutch",
        val profileName: String = "Vehicle / Clutch",
        val domain: MachineDomain = MachineDomain.IC_ENGINE,
        val stateToken: Int,
        val stateTokenName: String,
        val motifCode: Int,
        val motifTitle: String,
        val phraseRibbon: String,
        val confirmStatus: Int,
        val confirmBadge: String,
        val retainAction: Int,
        val archetypeIdHex: String,
        val similarityPermille: Int,
        val timesHeard: Int,
        val howLongAgoText: String,
        val whatChangedText: String,
        val expertCue: ExpertDiagnosticCue,
    )

    fun buildObservationFromSnapshot(
        context: Context,
        snap: EngineEarBridge.EarSnapshot,
        profile: MachineProfile = activeProfile(context),
    ): LiveSequenceObservation =
        LiveSequenceObservation(
            profileId = profile.id,
            profileName = profile.name,
            domain = profile.domain,
            stateToken = 1,
            stateTokenName = snap.mechanicStateTokenName,
            motifCode = snap.mechanicMotifCode,
            motifTitle = snap.mechanicMotifTitle,
            phraseRibbon = snap.mechanicPhraseRibbon,
            confirmStatus = snap.mechanicConfirmStatus,
            confirmBadge = snap.mechanicConfirmBadge,
            retainAction = 0,
            archetypeIdHex = snap.mechanicArchetypeHex,
            similarityPermille = 900,
            timesHeard = snap.mechanicTimesHeard,
            howLongAgoText = snap.mechanicHowLongAgo,
            whatChangedText = snap.mechanicWhatChanged,
            expertCue = lookupExpertCue(profile.domain, snap.mechanicMotifCode, 1, 0, 0, 0),
        )

    private val profiles = ArrayList<MachineProfile>()
    private val ledgerByProfileAndArch = LinkedHashMap<String, ArchetypeMemoryEntry>()
    @Volatile private var activeProfileId: String = "veh_engine_clutch"
    @Volatile private var loaded = false

    private val DEFAULT_PROFILES = listOf(
        MachineProfile("veh_engine_clutch", "Vehicle / Clutch", MachineDomain.IC_ENGINE, 0, "4-stroke powertrain, clutch & accessories"),
        MachineProfile("ac_motor_60hz", "AC Motor (60Hz)", MachineDomain.AC_INDUCTION_MOTOR, 1, "Single/3-phase induction motor, fan or grinder"),
        MachineProfile("bldc_vfd_tool", "BLDC / Brushed Tool", MachineDomain.BLDC_VFD_BRUSHED, 2, "BLDC hub/spindle, VFD inverter or brushed drill/saw"),
        MachineProfile("gen_compressor", "Generator / Comp", MachineDomain.GEN_COMPRESSOR, 3, "Generator governor, air compressor or pump"),
        MachineProfile("small_engine_2_4t", "Small Engine 2T/4T", MachineDomain.IC_ENGINE, 4, "Mower, chainsaw, outboard or utility engine"),
        MachineProfile("bio_dog_canine", "🐕 Dog / Canine", MachineDomain.BIO_CANINE, 5, "Bark plosives, sub-harmonic growl AM & high-harmonicity whine/howl"),
        MachineProfile("bio_cat_feline", "🐈 Cat / Feline", MachineDomain.BIO_FELINE, 6, "Arched F1/F2 meow contour, 25 Hz purr rumble & broadband hiss"),
        MachineProfile("bio_bird_avian", "🐦 Bird / Avian", MachineDomain.BIO_AVIAN, 7, "High-F0 syringeal FM chirps, oscillatory trills & corvid calls"),
        MachineProfile("bio_human_voice", "🗣 Human Speech", MachineDomain.BIO_HUMAN_SPEECH, 8, "Glottal F0 (85-310 Hz) + syllabic F1/F2 formant transitions"),
        MachineProfile("env_wind_rain", "🌧 Wind & Rain", MachineDomain.ENV_NATURAL_WEATHER, 9, "Atmospheric wind shear continuum & stochastic raindrop patter"),
    )

    fun tokenName(tok: Int): String = when (tok) {
        1 -> "CARRIER_HUM"
        2 -> "RPM_CLIMB"
        3 -> "UNCOUPLE_DROP"
        4 -> "FRICTION_SLIP"
        5 -> "TORQUE_REENGAGE"
        6 -> "IMPULSE_PULSE"
        7 -> "HF_WHINE"
        else -> "SILENCE"
    }

    fun confirmStatusBadge(code: Int): String = when (code) {
        1 -> "200ms CONFIRMED • FAMILIAR (0 KB WAV)"
        2 -> "200ms CONFIRMED • DRIFTED (1.6s CLIP KEPT)"
        3 -> "NEW SIGNATURE • ENROLLED (8s CLIP KEPT)"
        else -> "LISTENING FOR 200ms PATTERN..."
    }

    fun lookupExpertCue(
        domain: MachineDomain = MachineDomain.IC_ENGINE,
        motifCode: Int,
        stateToken: Int,
        hfWhinePerm: Int,
        deltaSlipMs: Int,
        deltaHfPerm: Int,
    ): ExpertDiagnosticCue = when (motifCode) {
        1 -> {
            val driftHint = when {
                deltaHfPerm >= 85 || hfWhinePerm >= 380 ->
                    "High-frequency whine rose during disengage — could be clutch release (throwout) bearing, pilot bearing, or coupler idler wear."
                deltaSlipMs >= 90 ->
                    "Friction bite/slip lasted ${deltaSlipMs} ms longer than this machine's baseline — could be clutch disc glazing, belt/coupler slip, or hydraulic drag."
                else ->
                    "Clean RPM climb -> uncouple drop -> friction bite -> re-engagement cycle matching this machine's baseline."
            }
            ExpertDiagnosticCue(
                motifCode = 1,
                motifTitle = "CLUTCH / COUPLER SHIFT (RPM -> DROP -> BITE)",
                groveRefId = "axiom:mech-093",
                whatTrainedEarHears = "Harmonic climb uncoupling cleanly on release, dropping in RPM, then bridging through brief friction slip back into locked drive.",
                whatItCouldBe = driftHint,
                quickVerificationCheck = "Hold clutch/coupler disengaged at idle: whine present only while disengaged points to release/pilot bearing; growing bite slip under load points to disc/belt wear.",
            )
        }
        2 -> ExpertDiagnosticCue(
            motifCode = 2,
            motifTitle = "LOAD KNOCK VANISHES ON UNLOAD",
            groveRefId = "axiom:mech-094",
            whatTrainedEarHears = "Rhythmic mechanical knock under load that disappears as soon as torque uncouples.",
            whatItCouldBe = "Could be load-sensitive rod/main bearing clearance, wrist-pin play, spark detonation on an engine, or loose rotor keyway/coupler backlash on a motor.",
            quickVerificationCheck = "Compare impulse rate to 1x shaft speed vs 0.5x cam speed and verify whether sound vanishes immediately on unload.",
        )
        3 -> ExpertDiagnosticCue(
            motifCode = 3,
            motifTitle = "UNLOAD / COAST BEARING WHINE",
            groveRefId = if (domain == MachineDomain.BLDC_VFD_BRUSHED) "axiom:elec-102" else "axiom:mech-093",
            whatTrainedEarHears = "1.5–4.5 kHz narrowband whine persisting during disengage or rotor coast-down.",
            whatItCouldBe = if (domain == MachineDomain.AC_INDUCTION_MOTOR || domain == MachineDomain.BLDC_VFD_BRUSHED) {
                "Because whine persists while coasting unpowered, it is mechanical rather than electromagnetic — could be dry ball-bearing grease or VFD shaft-current EDM raceway fluting."
            } else {
                "Sounds consistent with a dry clutch release (throwout) bearing, pilot bearing, or idler pulley bearing."
            },
            quickVerificationCheck = "Cut power or press clutch: noise that coasts down smoothly with shaft RPM is always mechanical (bearing/fan), never stator hum.",
        )
        4 -> ExpertDiagnosticCue(
            motifCode = 4,
            motifTitle = "CONTACTOR / SOLENOID CLICK-TO-START",
            groveRefId = "axiom:mech-096",
            whatTrainedEarHears = "Relay/contactor or starter solenoid pull-in click followed by delayed or sagging spin-up.",
            whatItCouldBe = "Could be high battery/supply internal resistance sag, pitted contactor/solenoid contacts, or tight pump/compressor head pressure on startup.",
            quickVerificationCheck = "Measure supply voltage dip during start pull-in and inspect terminal lugs / contactor contacts for voltage drop.",
        )
        5 -> ExpertDiagnosticCue(
            motifCode = 5,
            motifTitle = "LOAD-STEP RPM / FREQUENCY SAG & RECOVERY",
            groveRefId = if (domain == MachineDomain.GEN_COMPRESSOR) "axiom:elec-104" else "axiom:mech-097",
            whatTrainedEarHears = "Steady carrier dipping downward under sudden mechanical or electrical kW load then recovering.",
            whatItCouldBe = if (domain == MachineDomain.GEN_COMPRESSOR) {
                "Generator governor droop or compressor head-load step — if followed by rhythmic 0.5–2 Hz surging, suspect lean idle/main jet hunting or AVR overload."
            } else {
                "Alternator high-amp load step, AC clutch engagement, or motor line-voltage sag under heavy cut/load."
            },
            quickVerificationCheck = "Time how quickly pitch returns to steady baseline after switching a known load on and off.",
        )
        6 -> ExpertDiagnosticCue(
            motifCode = 6,
            motifTitle = "SPIN-UP BELT CHIRP / HARMONIC WHINE",
            groveRefId = "axiom:mech-095",
            whatTrainedEarHears = "High-frequency chirp or whistle spiking as shaft RPM accelerates.",
            whatItCouldBe = "Could be drive-belt rib misalignment/glazing, dry motor end-bell bearing, or turbo/cooling fan blade whistle.",
            quickVerificationCheck = "Inspect pulley alignment and belt tension; musical pitch locked strictly to RPM points to gear/alternator/bearing rather than belt slip.",
        )
        7 -> ExpertDiagnosticCue(
            motifCode = 7,
            motifTitle = "AC MOTOR 120/100Hz LOCKED-ROTOR STALL BUZZ",
            groveRefId = "axiom:elec-101",
            whatTrainedEarHears = "Loud, flat 2*f_line (120 Hz / 100 Hz) electromagnetic buzz out of silence with zero upward RPM spin-up.",
            whatItCouldBe = "Classic failed motor start capacitor, stuck centrifugal start switch, dropped phase (single-phasing on 3-phase), or mechanically jammed shaft/pump impeller.",
            quickVerificationCheck = "SHUT POWER OFF IMMEDIATELY to protect windings; with power locked out, spin shaft by hand — if free, test start capacitor uF & ESR.",
        )
        8 -> ExpertDiagnosticCue(
            motifCode = 8,
            motifTitle = "MOTOR POWER-CUT TEST (2f HUM vs COAST)",
            groveRefId = "axiom:elec-101",
            whatTrainedEarHears = "Transition at power shutoff separating instant electromagnetic silence from gradual mechanical coast-down.",
            whatItCouldBe = "If noise vanished the instant power cut, source is electromagnetic (stator lamination buzz, VFD carrier, or contactor hum); if it coasted down, source is bearings, fan rub, or rotor balance.",
            quickVerificationCheck = "Repeat a 2-second spin + power-off cut while watching whether the offending tone drops in < 50 ms (electrical) or glides down in Hz (mechanical).",
        )
        9 -> ExpertDiagnosticCue(
            motifCode = 9,
            motifTitle = "AC INDUCTION SLIP-FREQUENCY POLE BEAT",
            groveRefId = "axiom:elec-101",
            whatTrainedEarHears = "Rhythmic slow 'wah-wah' loudness pulsing (2 * slip * f_line) modulating a steady AC motor hum under load.",
            whatItCouldBe = "Classic electric-motor technician cue for a cracked squirrel-cage rotor bar, high-resistance end-ring joint, or uneven belt/pump cyclic load.",
            quickVerificationCheck = "Listen unloaded vs loaded: rotor-bar slip beat disappears at no-load (slip ~ 0) and beats faster as shaft torque load increases!",
        )
        10 -> ExpertDiagnosticCue(
            motifCode = 10,
            motifTitle = "BRUSH ARCING CRACKLE / BLDC PHASE COGGING",
            groveRefId = "axiom:elec-103",
            whatTrainedEarHears = "High-crest broadband 2–7 kHz frying crackle or erratic low-RPM cogging ticks on an electric motor.",
            whatItCouldBe = "On brushed universal/DC tools: worn carbon brushes, weak springs, or dirty/raised commutator bar; on BLDC/VFD motors: loose phase wire, dropped MOSFET leg, or Hall sensor fault.",
            quickVerificationCheck = "For brushed tools, inspect brush length & commutator copper film through vent slots; for BLDC/VFD, check all 3 phase resistances phase-to-phase.",
        )
        else -> when {
            domain == MachineDomain.BIO_CANINE -> ExpertDiagnosticCue(
                motifCode,
                "CANINE VOCAL CORTEX (BARK / GROWL / WHINE)",
                "axiom:bio-canine-acoustics",
                "Tracks plosive 140-460 Hz bark bursts, 65-160 Hz sub-harmonic growl roughness, and sustained 400-1100 Hz harmonic whines.",
                "Short high-crest barks signal territorial alert; sustained low growl AM reflects defensive tension; high F0 whine indicates solicitation or stress.",
                "Compare F0 Hz, crest factor, and inter-bark cadence in the Bio-Spectral Cortex readout.",
            )
            domain == MachineDomain.BIO_FELINE -> ExpertDiagnosticCue(
                motifCode,
                "FELINE VOCAL CORTEX (MEOW / 26Hz PURR / HISS)",
                "axiom:bio-feline-acoustics",
                "Separates arched 350-900 Hz meow formants from rhythmic 22-32 Hz laryngeal purr modulation and >2.6 kHz aperiodic hiss.",
                "Rising-then-falling F0 meow solicits attention; steady ~26 Hz AM envelope confirms true feline purr; flat HF turbulence indicates defensive hiss.",
                "Watch Purr/Growl AM % (22-32 Hz envelope) and Harmonicity % on the Spectral Reasoning banner.",
            )
            domain == MachineDomain.BIO_AVIAN -> ExpertDiagnosticCue(
                motifCode,
                "AVIAN SYRINGEAL FM CORTEX (CHIRP / TRILL / CALL)",
                "axiom:bio-avian-acoustics",
                "Resolves dual-syrinx 1.3-4.2 kHz tonal sweeps, rapid dF0/dt FM slopes (>1.8 kHz/s), oscillatory trills, and raspy corvid stacks.",
                "Steep positive FM chirps mark contact calls; rapid multi-cycle FM trills mark territorial song; 500-900 Hz harmonic stacks match corvid caws.",
                "Inspect F0 (>1.3 kHz) and FM Slope (Hz/s) in the Spectral Reasoning readout.",
            )
            domain == MachineDomain.BIO_HUMAN_SPEECH -> ExpertDiagnosticCue(
                motifCode,
                "HUMAN GLOTTAL F0 & FORMANT PROSODY",
                "axiom:bio-speech-formants",
                "Tracks glottal fundamental F0 (85-310 Hz) coupled to syllabic F1/F2 vocal-tract resonances (300-2800 Hz).",
                "Harmonicity >40% with moderate FM prosodic inflection distinguishes live speech from steady mechanical hum or broadband noise.",
                "Check F0 pitch contour and MF formant energy ratio.",
            )
            domain == MachineDomain.ENV_NATURAL_WEATHER -> ExpertDiagnosticCue(
                motifCode,
                "ATMOSPHERIC WIND SHEAR & RAIN PATTER",
                "axiom:env-weather-acoustics",
                "Differentiates 1/f low-frequency wind turbulence from stochastic broadband MF/HF raindrop micro-impulses.",
                "LF dominance (>55%) with low harmonicity indicates wind shear; elevated HF flatness + micro-crests indicates rain patter.",
                "Compare LF/MF/HF % balance against flatness and crest factor.",
            )
            domain == MachineDomain.AC_INDUCTION_MOTOR || domain == MachineDomain.BLDC_VFD_BRUSHED -> ExpertDiagnosticCue(
                0,
                "STEADY MOTOR CARRIER (${domain.shortLabel})",
                if (domain == MachineDomain.AC_INDUCTION_MOTOR) "axiom:elec-101" else "axiom:elec-102",
                "Steady electromagnetic + shaft rotational baseline for this electric motor.",
                "Healthy steady run — ~200 ms confirmation verifies no new bearing whine, brush crackle, or slip-beat modulation.",
                "Test startup spin-up, load application, and power-off coast-down to benchmark both electrical and bearing health.",
            )
            else -> ExpertDiagnosticCue(
                0,
                "STEADY MACHINE CARRIER (${domain.shortLabel})",
                "axiom:mech-100",
                "Steady harmonic envelope within normal baseline tolerances for this machine.",
                "Normal operating baseline — Engine Ear confirms familiar signatures in ~200 ms and releases steady audio without filling storage.",
                "Trigger a rev, shift, startup, or load step to compare transition timing against this machine's stored archetypes.",
            )
        }
    }

    fun profilesFile(context: Context): File {
        val hasShared = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        val dir = File(Environment.getExternalStorageDirectory(), "Senvia/Config")
        if (hasShared && (dir.isDirectory || runCatching { dir.mkdirs() }.getOrDefault(false))) {
            if (dir.canWrite()) return File(dir, "mechanic_ear_profiles.json")
        }
        return File(context.applicationContext.filesDir, "mechanic_ear_profiles.json")
    }

    fun ledgerFile(context: Context): File {
        val hasShared = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        val dir = File(Environment.getExternalStorageDirectory(), "Senvia/Config")
        if (hasShared && (dir.isDirectory || runCatching { dir.mkdirs() }.getOrDefault(false))) {
            if (dir.canWrite()) return File(dir, "mechanic_ear_episodic_ledger.json")
        }
        return File(context.applicationContext.filesDir, "mechanic_ear_episodic_ledger.json")
    }

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        profiles.clear()
        val pf = profilesFile(context)
        if (pf.isFile) {
            runCatching {
                val root = JSONObject(pf.readText(StandardCharsets.UTF_8))
                activeProfileId = root.optString("activeProfileId", "veh_engine_clutch")
                val arr = root.optJSONArray("profiles") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    profiles.add(
                        MachineProfile(
                            id = o.getString("id"),
                            name = o.getString("name"),
                            domain = MachineDomain.fromCode(o.optInt("domainCode", 0)),
                            nativeSlot = o.optInt("nativeSlot", i % 24),
                            notes = o.optString("notes", ""),
                        )
                    )
                }
            }
        }
        if (profiles.isEmpty()) {
            profiles.addAll(DEFAULT_PROFILES)
            activeProfileId = DEFAULT_PROFILES.first().id
            saveProfiles(context)
        }

        val lf = ledgerFile(context)
        if (lf.isFile) {
            runCatching {
                val arr = JSONArray(lf.readText(StandardCharsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val pid = o.optString("profileId", "veh_engine_clutch")
                    val id = o.optString("archetypeIdHex", "")
                    if (id.isNotEmpty()) {
                        ledgerByProfileAndArch["$pid|$id"] = ArchetypeMemoryEntry(
                            profileId = pid,
                            archetypeIdHex = id,
                            motifCode = o.optInt("motifCode", 0),
                            label = o.optString("label", id),
                            firstHeardMs = o.optLong("firstHeardMs", 0L),
                            lastHeardMs = o.optLong("lastHeardMs", 0L),
                            prevHeardMs = o.optLong("prevHeardMs", 0L),
                            timesHeard = o.optInt("timesHeard", 1),
                            baseCentroidHz = o.optInt("baseCentroidHz", 0),
                            baseDropHz = o.optInt("baseDropHz", 0),
                            baseSlipMs = o.optInt("baseSlipMs", 0),
                            baseHfWhinePermille = o.optInt("baseHfWhinePermille", 0),
                            lastConfirmStatus = o.optInt("lastConfirmStatus", 1),
                            lastSimilarityPermille = o.optInt("lastSimilarityPermille", 950),
                            lastWhatChanged = o.optString("lastWhatChanged", "Baseline enrolled"),
                            expertCueSummary = o.optString("expertCueSummary", ""),
                            groveRefId = o.optString("groveRefId", "axiom:mech-100"),
                        )
                    }
                }
            }
        }
        val cur = activeProfile(context)
        EngineEarBridge.syncNativeProfileSlot(cur.nativeSlot, cur.domain.code)
    }

    @Synchronized
    private fun saveProfiles(context: Context) {
        runCatching {
            val arr = JSONArray()
            for (p in profiles) {
                arr.put(
                    JSONObject().apply {
                        put("id", p.id)
                        put("name", p.name)
                        put("domainCode", p.domain.code)
                        put("nativeSlot", p.nativeSlot)
                        put("notes", p.notes)
                    }
                )
            }
            val root = JSONObject().apply {
                put("schemaVersion", MECHANIC_PROFILE_SCHEMA_VERSION)
                put("activeProfileId", activeProfileId)
                put("profiles", arr)
            }
            val f = profilesFile(context)
            f.parentFile?.mkdirs()
            f.writeText(root.toString(2) + "\n", StandardCharsets.UTF_8)
        }
    }

    @Synchronized
    private fun saveLedger(context: Context) {
        runCatching {
            val arr = JSONArray()
            for (e in ledgerByProfileAndArch.values) {
                arr.put(
                    JSONObject().apply {
                        put("profileId", e.profileId)
                        put("archetypeIdHex", e.archetypeIdHex)
                        put("motifCode", e.motifCode)
                        put("label", e.label)
                        put("firstHeardMs", e.firstHeardMs)
                        put("lastHeardMs", e.lastHeardMs)
                        put("prevHeardMs", e.prevHeardMs)
                        put("timesHeard", e.timesHeard)
                        put("baseCentroidHz", e.baseCentroidHz)
                        put("baseDropHz", e.baseDropHz)
                        put("baseSlipMs", e.baseSlipMs)
                        put("baseHfWhinePermille", e.baseHfWhinePermille)
                        put("lastConfirmStatus", e.lastConfirmStatus)
                        put("lastSimilarityPermille", e.lastSimilarityPermille)
                        put("lastWhatChanged", e.lastWhatChanged)
                        put("expertCueSummary", e.expertCueSummary)
                        put("groveRefId", e.groveRefId)
                    }
                )
            }
            val f = ledgerFile(context)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(arr.toString(2) + "\n", StandardCharsets.UTF_8)
            tmp.renameTo(f)
        }
    }

    @Synchronized
    fun listProfiles(context: Context): List<MachineProfile> {
        ensureLoaded(context)
        return ArrayList(profiles)
    }

    @Synchronized
    fun activeProfile(context: Context): MachineProfile {
        ensureLoaded(context)
        return profiles.firstOrNull { it.id == activeProfileId } ?: profiles.first()
    }

    @Synchronized
    fun selectProfile(context: Context, profileId: String): MachineProfile {
        ensureLoaded(context)
        val found = profiles.firstOrNull { it.id == profileId } ?: profiles.first()
        activeProfileId = found.id
        saveProfiles(context)
        EngineEarBridge.syncNativeProfileSlot(found.nativeSlot, found.domain.code)
        return found
    }

    @Synchronized
    fun addCustomProfile(context: Context, name: String, domain: MachineDomain, notes: String = ""): MachineProfile {
        ensureLoaded(context)
        val usedSlots = profiles.map { it.nativeSlot }.toSet()
        val freeSlot = (0 until 24).firstOrNull { it !in usedSlots } ?: (profiles.size % 24)
        val cleanId = "mach_" + name.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "unit" } + "_" + (System.currentTimeMillis() % 10000L)
        val created = MachineProfile(
            id = cleanId,
            name = name.trim().ifEmpty { "Custom Machine" },
            domain = domain,
            nativeSlot = freeSlot,
            notes = notes.trim(),
        )
        profiles.add(created)
        activeProfileId = created.id
        saveProfiles(context)
        EngineEarBridge.clearNativeProfileSlot(freeSlot)
        EngineEarBridge.syncNativeProfileSlot(created.nativeSlot, created.domain.code)
        return created
    }

    fun showAddMachineProfileDialog(activity: Activity, onSelected: (MachineProfile) -> Unit) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 12)
        }
        form.addView(TextView(activity).apply {
            typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Machine / Motor Name (each machine keeps its own isolated 200ms baseline & drift history):"
        })
        val nameEt = EditText(activity).apply {
            typeface = tf; textSize = 12f
            hint = "e.g. 1998 Tacoma, Baldor 1.5HP Grinder, E-Bike Hub Motor, Honda EU2200i"
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
        }
        form.addView(nameEt)

        var chosenDomain = MachineDomain.IC_ENGINE
        val domLabel = TextView(activity).apply {
            typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(0, 12, 0, 6)
            text = "Selected Type: ${chosenDomain.shortLabel} — ${chosenDomain.description}"
        }
        form.addView(domLabel)

        for (dom in MachineDomain.values()) {
            form.addView(android.widget.Button(activity).apply {
                text = "${dom.shortLabel}  (${dom.description.take(44)}...)"
                typeface = tf; textSize = 10f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; setPadding(14, 9, 14, 9)
                background = SenviaUiChrome.roundedPanel(0xFF0B1F24.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
                setTextColor(SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = 5 }
                setOnClickListener {
                    chosenDomain = dom
                    domLabel.text = "Selected Type: ${chosenDomain.shortLabel} — ${chosenDomain.description}"
                }
            })
        }

        AlertDialog.Builder(activity)
            .setTitle("Add Named Machine / Motor Profile")
            .setView(form)
            .setPositiveButton("Create & Select") { _, _ ->
                val nm = nameEt.text?.toString()?.trim().orEmpty().ifEmpty { chosenDomain.shortLabel }
                val prof = addCustomProfile(activity, nm, chosenDomain)
                Toast.makeText(activity, "Active machine: ${prof.name} [${prof.domain.shortLabel}]", Toast.LENGTH_SHORT).show()
                onSelected(prof)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun formatElapsedAgo(prevMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (prevMs <= 0L) return "First time heard on this machine"
        val diffSec = ((nowMs - prevMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 3L -> "Just now (${diffSec}s ago)"
            diffSec < 60L -> "${diffSec}s ago"
            diffSec < 3600L -> "${diffSec / 60L}m ${diffSec % 60L}s ago"
            diffSec < 86400L -> "${diffSec / 3600L}h ${(diffSec % 3600L) / 60L}m ago"
            else -> "${diffSec / 86400L}d ${(diffSec % 86400L) / 3600L}h ago"
        }
    }

    @Synchronized
    fun recordNativeMechanicFrame(
        context: Context,
        mech14: IntArray,
        phraseRibbon: String,
    ): LiveSequenceObservation {
        ensureLoaded(context)
        val prof = activeProfile(context)
        val stateTok = mech14.getOrElse(0) { 0 }
        val motif = mech14.getOrElse(1) { 0 }
        val confirmSt = mech14.getOrElse(2) { 0 }
        val retainAct = mech14.getOrElse(3) { 0 }
        val archNum = mech14.getOrElse(4) { 0 }
        val simPerm = mech14.getOrElse(5) { 0 }
        val nativeCount = mech14.getOrElse(6) { 0 }
        val dropHz = mech14.getOrElse(8) { 0 }
        val slipMs = mech14.getOrElse(9) { 0 }
        val hfPerm = mech14.getOrElse(10) { 0 }
        val dSlipMs = mech14.getOrElse(11) { 0 }
        val dHfPerm = mech14.getOrElse(12) { 0 }
        val dFcHz = mech14.getOrElse(13) { 0 }

        val cue = lookupExpertCue(prof.domain, motif, stateTok, hfPerm, dSlipMs, dHfPerm)
        val archHex = if (archNum > 0) "0x%04X".format(Locale.US, archNum) else "WARMUP"
        val now = System.currentTimeMillis()

        if (archNum <= 0 || confirmSt == 0) {
            return LiveSequenceObservation(
                profileId = prof.id,
                profileName = prof.name,
                domain = prof.domain,
                stateToken = stateTok,
                stateTokenName = tokenName(stateTok),
                motifCode = motif,
                motifTitle = cue.motifTitle,
                phraseRibbon = phraseRibbon,
                confirmStatus = 0,
                confirmBadge = confirmStatusBadge(0),
                retainAction = 0,
                archetypeIdHex = archHex,
                similarityPermille = simPerm,
                timesHeard = 0,
                howLongAgoText = "Listening on ${prof.name}...",
                whatChangedText = "Gathering 3-frame (~200 ms) spectral window",
                expertCue = cue,
            )
        }

        val mapKey = "${prof.id}|$archHex"
        val prev = ledgerByProfileAndArch[mapKey]
        val prevHeardTimestamp = if (prev != null && now - prev.lastHeardMs >= 900L) prev.lastHeardMs else (prev?.prevHeardMs ?: 0L)
        val totalHeard = if (prev == null) 1 else if (now - prev.lastHeardMs >= 900L) prev.timesHeard + 1 else maxOf(prev.timesHeard, nativeCount)

        val whatChanged = when (confirmSt) {
            3 -> "NEW baseline enrolled for '${prof.name}' ($archHex): ${cue.motifTitle} (metric=${slipMs}, HF=${hfPerm / 10}%)."
            2 -> buildString {
                append("CHANGED on '${prof.name}' ($archHex, match ${simPerm / 10}%): ")
                val parts = ArrayList<String>()
                if (abs(dSlipMs) >= 40) parts.add("timing/mod ${"%+d".format(dSlipMs)}")
                if (abs(dHfPerm) >= 50) parts.add("HF whine/arc ${"%+d".format(dHfPerm / 10)}%")
                if (abs(dFcHz) >= 20) parts.add("carrier pitch ${"%+d".format(dFcHz)} Hz")
                if (parts.isEmpty()) parts.add("spectral contour shifted ${100 - simPerm / 10}%")
                append(parts.joinToString(", "))
            }
            else -> "UNCHANGED on '${prof.name}' (${simPerm / 10}% match to $archHex) — confirmed in ~200 ms, audio released."
        }

        val howLongAgo = if (prev == null) "First time heard on ${prof.name}" else formatElapsedAgo(prevHeardTimestamp, now)

        val updated = ArchetypeMemoryEntry(
            profileId = prof.id,
            archetypeIdHex = archHex,
            motifCode = motif,
            label = cue.motifTitle,
            firstHeardMs = prev?.firstHeardMs ?: now,
            lastHeardMs = now,
            prevHeardMs = prevHeardTimestamp,
            timesHeard = totalHeard,
            baseCentroidHz = prev?.baseCentroidHz ?: (200 + dFcHz),
            baseDropHz = if (dropHz != 0) dropHz else (prev?.baseDropHz ?: 0),
            baseSlipMs = if (prev == null) slipMs else prev.baseSlipMs,
            baseHfWhinePermille = if (prev == null) hfPerm else prev.baseHfWhinePermille,
            lastConfirmStatus = confirmSt,
            lastSimilarityPermille = simPerm,
            lastWhatChanged = whatChanged,
            expertCueSummary = cue.whatItCouldBe,
            groveRefId = cue.groveRefId,
        )
        val shouldPersist = prev == null || confirmSt >= 2 || (now - prev.lastHeardMs >= 4000L)
        ledgerByProfileAndArch[mapKey] = updated
        if (shouldPersist) saveLedger(context)

        return LiveSequenceObservation(
            profileId = prof.id,
            profileName = prof.name,
            domain = prof.domain,
            stateToken = stateTok,
            stateTokenName = tokenName(stateTok),
            motifCode = motif,
            motifTitle = cue.motifTitle,
            phraseRibbon = phraseRibbon,
            confirmStatus = confirmSt,
            confirmBadge = confirmStatusBadge(confirmSt),
            retainAction = retainAct,
            archetypeIdHex = archHex,
            similarityPermille = simPerm,
            timesHeard = totalHeard,
            howLongAgoText = howLongAgo,
            whatChangedText = whatChanged,
            expertCue = cue,
        )
    }

    @Synchronized
    fun listEpisodicHistory(context: Context, onlyActiveProfile: Boolean = true): List<ArchetypeMemoryEntry> {
        ensureLoaded(context)
        val pid = activeProfileId
        return ledgerByProfileAndArch.values
            .filter { !onlyActiveProfile || it.profileId == pid }
            .sortedByDescending { it.lastHeardMs }
    }

    @Synchronized
    fun clearEpisodicHistory(context: Context, onlyActiveProfile: Boolean = true) {
        ensureLoaded(context)
        if (onlyActiveProfile) {
            val prof = activeProfile(context)
            val keys = ledgerByProfileAndArch.keys.filter { it.startsWith("${prof.id}|") }
            for (k in keys) ledgerByProfileAndArch.remove(k)
            EngineEarBridge.clearNativeProfileSlot(prof.nativeSlot)
            saveLedger(context)
        } else {
            ledgerByProfileAndArch.clear()
            runCatching { ledgerFile(context).delete() }
        }
    }

    fun formatEpisodicLedgerReport(context: Context): String {
        val prof = activeProfile(context)
        val items = listEpisodicHistory(context, onlyActiveProfile = true)
        if (items.isEmpty()) {
            return "Machine Profile: ${prof.name} [${prof.domain.shortLabel}]\n\nNo signatures learned for '${prof.name}' yet.\nTap 'Listen (Live Mic)' or one of the Test buttons to enroll this machine's baseline."
        }
        val df = SimpleDateFormat("MM/dd HH:mm:ss", Locale.US)
        val now = System.currentTimeMillis()
        return buildString {
            appendLine("Active Machine: ${prof.name} [${prof.domain.shortLabel}]")
            appendLine()
            for ((idx, e) in items.withIndex()) {
                val ago = if (e.prevHeardMs > 0L) formatElapsedAgo(e.prevHeardMs, now) else formatElapsedAgo(e.lastHeardMs, now)
                appendLine("${idx + 1}. [${e.archetypeIdHex}] ${e.label} (${e.timesHeard}x)")
                appendLine("   First: ${df.format(Date(e.firstHeardMs))}  •  Prior: $ago")
                appendLine("   Status: ${e.lastWhatChanged}")
                appendLine("   Diagnostic Cue (${e.groveRefId}): ${e.expertCueSummary}")
                if (idx < items.lastIndex) appendLine()
            }
        }
    }

    fun buildSentiaMechanicConsultPrompt(context: Context, obs: LiveSequenceObservation): String {
        val groveNote = runCatching {
            val hits = SenviaWorkspaceRoot.get(context).grove.search(
                com.senvia.workspace.grove.GroveQuery(text = "${obs.expertCue.groveRefId} ${obs.domain.shortLabel} motor bearing clutch", limit = 3)
            )
            hits.joinToString(" | ") { "${it.id.value}: ${it.title}" }
        }.getOrDefault(obs.expertCue.groveRefId)

        return buildString {
            appendLine("[TRAINED-EAR DIAGNOSTIC CONSULT — ${obs.profileName.uppercase(Locale.US)} (${obs.domain.shortLabel})]")
            appendLine("Sequence Phrase: ${obs.phraseRibbon.ifBlank { obs.stateTokenName }}")
            appendLine("Recognized Motif: ${obs.motifTitle} (${obs.archetypeIdHex}, ${obs.confirmBadge})")
            appendLine("Recency & Count: Heard ${obs.timesHeard}x on '${obs.profileName}' • Prior occurrence: ${obs.howLongAgoText}")
            appendLine("What Changed: ${obs.whatChangedText}")
            appendLine("Trained-Ear Heuristic (${obs.expertCue.groveRefId}): ${obs.expertCue.whatItCouldBe}")
            appendLine("Quick Physical Check: ${obs.expertCue.quickVerificationCheck}")
            appendLine("Grove References: $groveNote")
            append("Explain like a seasoned mechanic / electric-motor technician what this acoustic transition could indicate on '${obs.profileName}', what changed vs baseline, and the safest two-minute check to confirm it.")
        }
    }
}
