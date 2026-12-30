package com.senvia.workspace.audio

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.audio.EngineEarMidiEngine.DrumKitPreset
import com.senvia.workspace.audio.EngineEarMidiEngine.InstrumentPreset
import com.senvia.workspace.audio.EngineEarMidiEngine.SynthChordVoicing
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

data class Sf2SampleZone(
    val bank: Int,
    val program: Int,
    val keyLo: Int,
    val keyHi: Int,
    val velLo: Int,
    val velHi: Int,
    val start: Int,
    val end: Int,
    val loopStart: Int,
    val loopEnd: Int,
    val sampleRate: Int,
    val rootKey: Int,
    val tuneCents: Int,
    val loopMode: Int, // 0=one-shot, 1/3=loop
    val zoneName: String,
)

data class LoadedSf2Bank(
    val packName: String,
    val pcm16: ShortArray,
    val zonesByBankProg: Map<Int, List<Sf2SampleZone>>,
    val presetCount: Int,
    val sampleCount: Int,
) {
    fun lookupZone(bank: Int, program: Int, midiKey: Int): Sf2SampleZone? {
        val exact = zonesByBankProg[(bank shl 8) or (program and 0xFF)]
        if (exact != null) {
            return exact.firstOrNull { midiKey in it.keyLo..it.keyHi } ?: exact.firstOrNull()
        }
        // Fallback within same bank to nearest program number so compact synth SF2s always sound rich
        var bestKey = -1
        var bestDist = Int.MAX_VALUE
        for (k in zonesByBankProg.keys) {
            if ((k ushr 8) != bank) continue
            val dist = kotlin.math.abs((k and 0xFF) - (program and 0xFF))
            if (dist < bestDist) {
                bestDist = dist
                bestKey = k
            }
        }
        val fbList = zonesByBankProg[bestKey] ?: return null
        return fbList.firstOrNull { midiKey in it.keyLo..it.keyHi } ?: fbList.firstOrNull()
    }
}

/**
 * Pure-Kotlin RIFF SoundFont 2.01 (`.sf2`) parser, offline studio pack baker, HTTPS pack
 * downloader (`VintageDreamsWaves-v2.sf2`, `TimGM6mb.sf2`), and real-time linear-interpolating sampler.
 */
object SenviaInstrumentPackManager {
    const val PACK_BUILTIN_SYNTH = "builtin_synth"
    const val URL_VINTAGE_SF2 = "https://raw.githubusercontent.com/FluidSynth/fluidsynth/master/sf2/VintageDreamsWaves-v2.sf2"
    const val URL_TIMGM6MB_SF2 = "https://raw.githubusercontent.com/craffel/pretty-midi/main/pretty_midi/TimGM6mb.sf2"
    const val URL_TIMGM6MB_FALLBACK = "https://sourceforge.net/p/mscore/code/HEAD/tree/trunk/mscore/share/sound/TimGM6mb.sf2?format=raw"
    private val GM_DRUM_NOTES = intArrayOf(36, 38, 42, 46, 39, 37, 45, 56)
    const val PACK_STUDIO_GM_V2 = "senvia_studio_gm_v2.sf2"
    private const val PREFS_PACK = "senvia_instrument_packs_v1"
    private const val KEY_ACTIVE_PACK = "active_pack_name"

    private val ioPool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-sf2-io").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile var activePackName: String = PACK_BUILTIN_SYNTH
        private set
    @Volatile var activeBank: LoadedSf2Bank? = null
        private set
    @Volatile var lastStatusMessage: String = "Using built-in Fast-LUT Synth (v1.8.5)"
        private set

    private val drumSampleZone = arrayOfNulls<Sf2SampleZone>(8)
    private val drumSamplePos = DoubleArray(8)
    private val drumSampleInc = DoubleArray(8)
    private val drumSampleVel = FloatArray(8)
    private val drumSampleActive = BooleanArray(8)

    fun hasActiveSamplePack(): Boolean = activeBank != null

    fun packsDir(context: Context): File = runCatching {
        File(AndroidWorkspaceStorage(context).sharedRoot(), "Audio/InstrumentPacks").apply { mkdirs() }
    }.getOrElse {
        File(context.applicationContext.filesDir, "instrument_packs").apply { mkdirs() }
    }

    fun activateBuiltinSynth(context: Context? = null) {
        activeBank = null
        activePackName = PACK_BUILTIN_SYNTH
        drumSampleActive.fill(false)
        lastStatusMessage = "Active: Built-in Fast-LUT Synth (v1.8.5)"
        context?.getSharedPreferences(PREFS_PACK, Context.MODE_PRIVATE)?.edit()
            ?.putString(KEY_ACTIVE_PACK, PACK_BUILTIN_SYNTH)?.apply()
    }

    fun restoreLastActivePackIfPresent(context: Context) {
        val saved = context.getSharedPreferences(PREFS_PACK, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_PACK, PACK_BUILTIN_SYNTH).orEmpty()
        if (saved.isBlank() || saved == PACK_BUILTIN_SYNTH) return
        if (saved == "senvia_studio_baked.sf2" || saved == PACK_STUDIO_GM_V2) {
            val f = File(packsDir(context), PACK_STUDIO_GM_V2)
            if (f.isFile && f.length() > 256L) {
                loadSf2FileAsync(context, f) { _, _ -> }
            } else {
                ioPool.execute { activateBank(bakeOfflineStudioPack(context), context) }
            }
            return
        }
        val f = discoverLocalSf2Files(context).firstOrNull { it.name == saved } ?: return
        loadSf2FileAsync(context, f) { _, _ -> }
    }

    fun ensureDefaultStudioPackAsync(context: Context) {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_PACK, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_ACTIVE_PACK) || activeBank != null) return
        ioPool.execute {
            if (activeBank != null || prefs.contains(KEY_ACTIVE_PACK)) return@execute
            runCatching {
                val cached = File(packsDir(appCtx), PACK_STUDIO_GM_V2)
                val bank = if (cached.isFile && cached.length() > 256L) {
                    parseSf2Bytes(PACK_STUDIO_GM_V2, cached.readBytes())
                } else {
                    bakeOfflineStudioPack(appCtx)
                }
                activateBank(bank, appCtx)
            }
        }
    }

    fun discoverLocalSf2Files(context: Context): List<File> {
        val dirs = listOf(packsDir(context), File(context.filesDir, "instrument_packs"), File("/sdcard/Download"))
        val out = ArrayList<File>()
        for (d in dirs) {
            if (!d.isDirectory) continue
            d.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".sf2", ignoreCase = true) && f.length() > 256L) out.add(f)
            }
        }
        return out.distinctBy { it.name }.sortedBy { it.name.lowercase(Locale.US) }
    }

    fun activateBank(bank: LoadedSf2Bank, context: Context? = null) {
        drumSampleActive.fill(false)
        activeBank = bank
        activePackName = bank.packName
        lastStatusMessage = "Active pack: ${bank.packName} (${bank.presetCount} presets, ${bank.sampleCount} samples)"
        context?.getSharedPreferences(PREFS_PACK, Context.MODE_PRIVATE)?.edit()
            ?.putString(KEY_ACTIVE_PACK, bank.packName)?.apply()
    }

    internal fun triggerSampledDrumVoice(voiceIdx: Int, vel01: Float, kit: DrumKitPreset) {
        val bank = activeBank ?: return
        if (voiceIdx !in 0..7) return
        val drumProg = when (kit) {
            DrumKitPreset.KIT_808 -> 2
            DrumKitPreset.KIT_909 -> 3
            else -> 0
        }
        val note = GM_DRUM_NOTES[voiceIdx]
        val zone = bank.lookupZone(128, drumProg, note) ?: bank.lookupZone(128, 0, note) ?: return
        drumSampleZone[voiceIdx] = zone
        drumSamplePos[voiceIdx] = zone.start.toDouble()
        val semiDiff = (note - zone.rootKey) + (zone.tuneCents / 100.0)
        drumSampleInc[voiceIdx] = (2.0.pow(semiDiff / 12.0)) * (zone.sampleRate.toDouble() / EngineEarMidiEngine.SAMPLE_RATE.toDouble())
        drumSampleVel[voiceIdx] = vel01.coerceIn(0.2f, 1.0f)
        drumSampleActive[voiceIdx] = true
    }

    internal fun renderSampledDrumsMix(): Float? {
        val bank = activeBank ?: return null
        val pcm = bank.pcm16
        var sum = 0f
        var anyZoneMapped = false
        for (v in 0..7) {
            if (!drumSampleActive[v]) continue
            val z = drumSampleZone[v] ?: continue
            anyZoneMapped = true
            val pos = drumSamplePos[v]
            val idx0 = pos.toInt()
            if (idx0 < z.start || idx0 >= z.end - 1 || idx0 >= pcm.size - 1) {
                drumSampleActive[v] = false
                continue
            }
            val frac = (pos - idx0).toFloat()
            val s = pcm[idx0] + (pcm[idx0 + 1] - pcm[idx0]) * frac
            sum += (s / 32768f) * drumSampleVel[v] * 0.85f
            drumSamplePos[v] = pos + drumSampleInc[v]
        }
        return if (anyZoneMapped) sum else null
    }

    internal fun renderSampledInstrumentVoice(
        st: SynthVoiceDspState,
        inst: InstrumentPreset,
        voicing: SynthChordVoicing,
        midiNote: Int,
        ampEnv: Float,
        declickGain: Float,
        outSampleRate: Int,
    ): Float? {
        val bank = activeBank ?: return null
        val pcm = bank.pcm16
        val note = midiNote.coerceIn(12, 108)
        val z = st.sf2Zone?.takeIf { st.sf2Note == note && st.sf2Prog == inst.gmProgram }
            ?: bank.lookupZone(0, inst.gmProgram, note)?.also { nz ->
                st.sf2Zone = nz
                st.sf2Note = note
                st.sf2Prog = inst.gmProgram
                st.samplePos = nz.start.toDouble()
                val semi = (note - nz.rootKey) + (nz.tuneCents / 100.0)
                st.sampleInc = (2.0.pow(semi / 12.0)) * (nz.sampleRate.toDouble() / outSampleRate.toDouble())
            } ?: return null

        if (ampEnv <= 0.0005f) return 0f
        var pos = st.samplePos
        if ((z.loopMode == 1 || z.loopMode == 3) && z.loopEnd > z.loopStart + 8 && pos >= z.loopEnd) {
            val len = (z.loopEnd - z.loopStart).toDouble()
            pos = z.loopStart + ((pos - z.loopStart) % len)
        }
        val idx0 = pos.toInt()
        val sMain = if (idx0 in z.start until (z.end - 1) && idx0 < pcm.size - 1) {
            val fr = (pos - idx0).toFloat()
            (pcm[idx0] + (pcm[idx0 + 1] - pcm[idx0]) * fr) / 32768f
        } else {
            0f
        }
        st.samplePos = pos + st.sampleInc
        var out = sMain
        if (voicing != SynthChordVoicing.MONO && voicing.intervals.size > 1) {
            val ch = minOf(2, voicing.intervals.size - 1)
            for (c in 0 until ch) {
                val cRatio = 2.0.pow(voicing.intervals[c + 1] / 12.0)
                var cp = z.start + ((pos - z.start) * cRatio)
                if ((z.loopMode == 1 || z.loopMode == 3) && z.loopEnd > z.loopStart + 8 && cp >= z.loopEnd) {
                    cp = z.loopStart + ((cp - z.loopStart) % (z.loopEnd - z.loopStart))
                }
                val ci = cp.toInt()
                if (ci in z.start until (z.end - 1) && ci < pcm.size - 1) {
                    val cFrac = (cp - ci).toFloat()
                    out += ((pcm[ci] + (pcm[ci + 1] - pcm[ci]) * cFrac) / 32768f) * 0.42f
                }
            }
            out *= 0.72f
        }
        return out * ampEnv * declickGain * 0.90f
    }

    // --- Pure-Kotlin SoundFont 2.01 (RIFF sfbk) Parser ---

    private fun readAscii(bytes: ByteArray, off: Int, len: Int): String {
        val end = minOf(bytes.size, off + len)
        var n = off
        while (n < end && bytes[n].toInt() != 0) n++
        return String(bytes, off, n - off, StandardCharsets.ISO_8859_1)
    }

    fun parseSf2Bytes(packName: String, bytes: ByteArray): LoadedSf2Bank {
        require(bytes.size >= 48) { "SF2 too small (${bytes.size} B)" }
        require(readAscii(bytes, 0, 4) == "RIFF" && readAscii(bytes, 8, 4) == "sfbk") { "Invalid RIFF/sfbk header" }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var smplOff = -1; var smplLen = 0
        val chunks = HashMap<String, Pair<Int, Int>>()

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val cid = readAscii(bytes, pos, 4)
            val csz = bb.getInt(pos + 4)
            if (csz < 0 || pos + 8 + csz > bytes.size) break
            if (cid == "LIST" && csz >= 4) {
                var sub = pos + 12
                val end = pos + 8 + csz
                while (sub + 8 <= end) {
                    val sid = readAscii(bytes, sub, 4)
                    val ssz = bb.getInt(sub + 4)
                    if (ssz < 0 || sub + 8 + ssz > end) break
                    if (sid == "smpl") { smplOff = sub + 8; smplLen = ssz }
                    else chunks[sid] = (sub + 8) to ssz
                    sub += 8 + ssz + (ssz and 1)
                }
            }
            pos += 8 + csz + (csz and 1)
        }
        require(smplOff >= 0 && smplLen >= 4) { "Missing sdta/smpl chunk" }
        val nSamples = smplLen / 2
        val pcm16 = ShortArray(nSamples)
        bb.position(smplOff)
        bb.asShortBuffer().get(pcm16)

        val phdr = chunks["phdr"] ?: error("Missing phdr")
        val pbag = chunks["pbag"] ?: error("Missing pbag")
        val pgen = chunks["pgen"] ?: error("Missing pgen")
        val inst = chunks["inst"] ?: error("Missing inst")
        val ibag = chunks["ibag"] ?: error("Missing ibag")
        val igen = chunks["igen"] ?: error("Missing igen")
        val shdr = chunks["shdr"] ?: error("Missing shdr")

        val nPhdr = phdr.second / 38
        val nPbag = pbag.second / 4
        val nPgen = pgen.second / 4
        val nInst = inst.second / 22
        val nIbag = ibag.second / 4
        val nIgen = igen.second / 4
        val nShdr = shdr.second / 46

        fun u16(off: Int): Int = bb.getShort(off).toInt() and 0xFFFF
        fun i16(off: Int): Int = bb.getShort(off).toInt()

        val zonesMap = HashMap<Int, ArrayList<Sf2SampleZone>>()
        for (pIdx in 0 until (nPhdr - 1).coerceAtLeast(0)) {
            val pBase = phdr.first + pIdx * 38
            val pName = readAscii(bytes, pBase, 20)
            val prog = u16(pBase + 20)
            val bank = u16(pBase + 22)
            val pbStart = u16(pBase + 24)
            val pbEnd = u16(pBase + 38 + 24).coerceAtMost(nPbag)
            val list = zonesMap.getOrPut((bank shl 8) or (prog and 0xFF)) { ArrayList() }

            for (pb in pbStart until pbEnd) {
                val pgStart = u16(pbag.first + pb * 4)
                val pgEnd = if (pb + 1 < nPbag) u16(pbag.first + (pb + 1) * 4).coerceAtMost(nPgen) else nPgen
                var pKeyLo = 0; var pKeyHi = 127; var pVelLo = 0; var pVelHi = 127
                var instId = -1
                for (pg in pgStart until pgEnd) {
                    val gOff = pgen.first + pg * 4
                    when (u16(gOff)) {
                        43 -> { pKeyLo = bytes[gOff + 2].toInt() and 0xFF; pKeyHi = bytes[gOff + 3].toInt() and 0xFF }
                        44 -> { pVelLo = bytes[gOff + 2].toInt() and 0xFF; pVelHi = bytes[gOff + 3].toInt() and 0xFF }
                        41 -> instId = u16(gOff + 2)
                    }
                }
                if (instId !in 0 until (nInst - 1)) continue
                val iBase = inst.first + instId * 22
                val ibStart = u16(iBase + 20)
                val ibEnd = u16(iBase + 22 + 20).coerceAtMost(nIbag)
                var gKeyLo = 0; var gKeyHi = 127; var gRoot = -1; var gTune = 0; var gLoop = 0
                for (ib in ibStart until ibEnd) {
                    val igStart = u16(ibag.first + ib * 4)
                    val igEnd = if (ib + 1 < nIbag) u16(ibag.first + (ib + 1) * 4).coerceAtMost(nIgen) else nIgen
                    var kLo = gKeyLo; var kHi = gKeyHi; var rootOvr = gRoot; var coarse = 0; var fine = 0; var loopM = gLoop; var shId = -1
                    for (ig in igStart until igEnd) {
                        val gOff = igen.first + ig * 4
                        when (u16(gOff)) {
                            43 -> { kLo = bytes[gOff + 2].toInt() and 0xFF; kHi = bytes[gOff + 3].toInt() and 0xFF }
                            51 -> coarse = i16(gOff + 2)
                            52 -> fine = i16(gOff + 2)
                            53 -> shId = u16(gOff + 2)
                            54 -> loopM = u16(gOff + 2)
                            58 -> rootOvr = u16(gOff + 2)
                        }
                    }
                    if (shId < 0 && ib == ibStart) {
                        gKeyLo = kLo; gKeyHi = kHi; gRoot = rootOvr; gTune = coarse * 100 + fine; gLoop = loopM
                        continue
                    }
                    if (shId !in 0 until (nShdr - 1)) continue
                    val sOff = shdr.first + shId * 46
                    val sStart = bb.getInt(sOff + 20).coerceIn(0, nSamples - 1)
                    val sEnd = bb.getInt(sOff + 24).coerceIn(sStart, nSamples)
                    val lStart = bb.getInt(sOff + 28).coerceIn(sStart, sEnd)
                    val lEnd = bb.getInt(sOff + 32).coerceIn(lStart, sEnd)
                    val sRate = bb.getInt(sOff + 36).coerceIn(4000, 96000)
                    val origPitch = bytes[sOff + 40].toInt() and 0xFF
                    val pitchCorr = bytes[sOff + 41].toInt()
                    val rootKey = if (rootOvr in 0..127) rootOvr else (if (origPitch in 0..127) origPitch else 60)
                    list.add(
                        Sf2SampleZone(
                            bank = bank, program = prog,
                            keyLo = maxOf(kLo, pKeyLo), keyHi = minOf(kHi, pKeyHi),
                            velLo = pVelLo, velHi = pVelHi,
                            start = sStart, end = sEnd, loopStart = lStart, loopEnd = lEnd,
                            sampleRate = sRate, rootKey = rootKey,
                            tuneCents = gTune + coarse * 100 + fine + pitchCorr,
                            loopMode = loopM, zoneName = pName,
                        ),
                    )
                }
            }
        }
        return LoadedSf2Bank(
            packName = packName,
            pcm16 = pcm16,
            zonesByBankProg = zonesMap,
            presetCount = zonesMap.size,
            sampleCount = (nShdr - 1).coerceAtLeast(0),
        )
    }

    // --- Instant Offline Studio Multi-Sample Pack Baker (writes real SF2 2.01 bytes!) ---

    fun buildOfflineStudioSf2Bytes(): ByteArray {
        val sr = 24000
        val sampleShorts = ArrayList<Short>(sr * 16)
        data class SmplDef(val name: String, val start: Int, val end: Int, val loopStart: Int, val loopEnd: Int, val root: Int, val bank: Int, val prog: Int, val kLo: Int, val kHi: Int, val loopMode: Int)
        val defs = ArrayList<SmplDef>(64)

        fun addDef(name: String, samples: ShortArray, root: Int, bank: Int, prog: Int, kLo: Int, kHi: Int, loopMode: Int, loopStartOff: Int = 0) {
            val st = sampleShorts.size
            for (s in samples) sampleShorts.add(s)
            repeat(46) { sampleShorts.add(0) } // SF2 46-sample zero guard padding
            val en = st + samples.size
            defs.add(SmplDef(name, st, en, st + loopStartOff, en - 1, root, bank, prog, kLo, kHi, loopMode))
        }

        // All 18 unique GM programs across multi-octave key-split zones (C2/C4/C5 or F1/G2 for basses)
        val bassProgs = setOf(17, 33, 36, 38, 39, 87)
        val sustainedProgs = setOf(16, 29, 38, 39, 52, 61, 80, 87, 89)
        val melProgs = listOf(
            0 to "GrandPiano",
            4 to "TineEPiano",
            12 to "Marimba",
            14 to "KoshiChime",
            16 to "DrawbarOrg",
            17 to "FmOrgBass",
            29 to "ElecGuitar",
            33 to "SubBass",
            36 to "SlapHouseB",
            38 to "MoogBass",
            39 to "ReeseBass",
            46 to "KotoHarp",
            52 to "VoxChoir",
            61 to "BrassSect",
            80 to "ChipSquare",
            87 to "Acid303",
            89 to "WarmPad",
            98 to "CrystalBel",
        )
        var rng = 0x13579BDFu
        fun rand(): Double { rng = rng * 1664525u + 1013904223u; return ((rng shr 16).toInt() and 0xFFFF) / 32768.0 - 1.0 }

        for ((prog, nm) in melProgs) {
            val isBass = prog in bassProgs
            val loopM = if (prog in sustainedProgs) 1 else 0
            val zones = if (isBass) {
                listOf(Triple(31, 0, 39), Triple(43, 40, 127))
            } else {
                listOf(Triple(36, 0, 51), Triple(60, 52, 71), Triple(76, 72, 127))
            }
            for ((root, kLo, kHi) in zones) {
                val hz = 440.0 * 2.0.pow((root - 69) / 12.0)
                val durSec = if (loopM == 1) 0.52 else if (isBass) 0.48 else 0.56
                val n = (sr * durSec).toInt()
                val buf = ShortArray(n) { i ->
                    val t = i.toDouble() / sr
                    val env = when {
                        prog == 52 -> minOf(1.0, t / 0.045)
                        prog == 61 -> minOf(1.0, t / 0.025)
                        prog == 89 -> minOf(1.0, t / 0.032)
                        loopM == 1 -> minOf(1.0, t / 0.008)
                        prog == 12 -> minOf(1.0, t / 0.002) * exp(-t * 6.5)
                        prog == 14 || prog == 98 -> minOf(1.0, t / 0.002) * exp(-t * 3.1)
                        isBass -> minOf(1.0, t / 0.004) * exp(-t * 3.0)
                        else -> minOf(1.0, t / 0.003) * exp(-t * 3.6)
                    }
                    val w = when (prog) {
                        0 -> { // Acoustic Grand: stretched harmonics + felt hammer click
                            val hammer = rand() * exp(-t * 140.0) * 0.14
                            sin(2 * PI * hz * t) * 0.58 +
                                sin(2 * PI * hz * 2.001 * t) * 0.27 * exp(-t * 3.6) +
                                sin(2 * PI * hz * 3.004 * t) * 0.15 * exp(-t * 5.8) +
                                sin(2 * PI * hz * 4.009 * t) * 0.09 * exp(-t * 8.5) +
                                sin(2 * PI * hz * 5.016 * t) * 0.05 * exp(-t * 11.5) +
                                sin(2 * PI * hz * 6.025 * t) * 0.03 * exp(-t * 14.0) + hammer
                        }
                        4 -> { // Tine E-Piano / Rhodes: 7.1x & 14x bell tine + warm reed bark
                            val bark = kotlin.math.tanh((sin(2 * PI * hz * t) * 1.15 + sin(4 * PI * hz * t) * 0.35 * exp(-t * 4.0)))
                            val tine = (sin(2 * PI * hz * 7.1 * t) * 0.16 + sin(2 * PI * hz * 14.0 * t) * 0.07) * exp(-t * 14.0)
                            bark * 0.72 + tine
                        }
                        12 -> { // Rosewood Marimba (1 : 3.98 : 9.2)
                            val mallet = rand() * exp(-t * 160.0) * 0.12
                            sin(2 * PI * hz * t) * 0.76 +
                                sin(2 * PI * hz * 3.98 * t) * 0.22 * exp(-t * 14.0) +
                                sin(2 * PI * hz * 9.2 * t) * 0.07 * exp(-t * 28.0) + mallet
                        }
                        14 -> { // Koshi Bamboo Wind Chime (1 : 2.76 : 5.40)
                            sin(2 * PI * hz * t) * 0.56 +
                                sin(2 * PI * hz * 2.76 * t) * 0.28 * exp(-t * 4.8) +
                                sin(2 * PI * hz * 5.40 * t) * 0.16 * exp(-t * 7.5)
                        }
                        16 -> { // 7-Drawbar Tonewheel Organ + gentle rotary chorus
                            val rot = 1.0 + 0.0028 * sin(2 * PI * 5.8 * t)
                            (sin(PI * hz * rot * t) * 0.32 +
                                sin(2 * PI * hz * rot * t) * 0.42 +
                                sin(3 * PI * hz * t) * 0.20 +
                                sin(4 * PI * hz * t) * 0.26 +
                                sin(6 * PI * hz * t) * 0.14 +
                                sin(8 * PI * hz * t) * 0.12 +
                                sin(12 * PI * hz * t) * 0.06) * 0.72
                        }
                        17 -> { // Percussive M1/FM Organ Bass
                            sin(2 * PI * hz * t + sin(4 * PI * hz * t) * 1.45 * exp(-t * 10.0)) * 0.78 +
                                sin(6 * PI * hz * t) * 0.18 * exp(-t * 16.0)
                        }
                        29 -> { // Overdriven Electric Guitar: comb pickup + asymmetric tube drive + vib bloom
                            val vib = 0.004 * minOf(1.0, t / 0.18) * sin(2 * PI * 5.3 * t)
                            val f = hz * (1.0 + vib)
                            val pick = rand() * exp(-t * 120.0) * 0.18
                            val rawStr = sin(2 * PI * f * t) * 0.55 +
                                sin(4 * PI * f * t) * 0.38 +
                                sin(6 * PI * f * t) * 0.25 +
                                sin(8 * PI * f * t) * 0.14 * exp(-t * 3.0) +
                                sin(10 * PI * f * t) * 0.08 * exp(-t * 5.0) + pick
                            kotlin.math.tanh(rawStr * 2.15 + 0.12) * 0.78
                        }
                        33 -> { // Electric Finger Sub Bass
                            sin(2 * PI * hz * t) * 0.78 +
                                sin(4 * PI * hz * t) * 0.22 * exp(-t * 5.5) +
                                sin(6 * PI * hz * t) * 0.06 * exp(-t * 10.0)
                        }
                        36 -> { // Slap House / Funk Bass
                            val thumb = rand() * exp(-t * 110.0) * 0.15
                            kotlin.math.tanh((sin(2 * PI * hz * t) * 0.8 + sin(4 * PI * hz * t) * 0.42 * exp(-t * 7.0) + sin(6 * PI * hz * t) * 0.24 * exp(-t * 9.0)) * 1.45) * 0.82 + thumb
                        }
                        38 -> { // Moog Ladder Bass
                            val saw = sin(2 * PI * hz * t) * 0.62 + sin(4 * PI * hz * t) * 0.31 + sin(6 * PI * hz * t) * 0.20 + sin(8 * PI * hz * t) * 0.12
                            kotlin.math.tanh(saw * 1.35) * 0.78
                        }
                        39 -> { // Detuned Dual-Saw Reese Bass
                            val s1 = sin(2 * PI * hz * 0.994 * t) * 0.48 + sin(4 * PI * hz * 0.994 * t) * 0.24 + sin(6 * PI * hz * 0.994 * t) * 0.14
                            val s2 = sin(2 * PI * hz * 1.006 * t) * 0.48 + sin(4 * PI * hz * 1.006 * t) * 0.24 + sin(6 * PI * hz * 1.006 * t) * 0.14
                            kotlin.math.tanh((s1 + s2) * 1.15) * 0.76
                        }
                        46 -> { // Koto / Orchestral Harp
                            val pluck = rand() * exp(-t * 130.0) * 0.14
                            sin(2 * PI * hz * t) * 0.54 +
                                sin(4 * PI * hz * t) * 0.28 * exp(-t * 4.5) +
                                sin(6 * PI * hz * t) * 0.18 * exp(-t * 7.2) +
                                sin(8 * PI * hz * t) * 0.10 * exp(-t * 10.5) + pluck
                        }
                        52 -> { // Vox Choir Aahs (detuned 3-formant ensemble: 730/1090/2440 Hz)
                            val ens = sin(2 * PI * hz * 0.996 * t) + sin(2 * PI * hz * t) + sin(2 * PI * hz * 1.004 * t)
                            val f1 = sin(2 * PI * 730.0 * t) * 0.14 + sin(2 * PI * 1090.0 * t) * 0.09 + sin(2 * PI * 2440.0 * t) * 0.04
                            (ens * 0.24 + f1 * (0.55 + 0.45 * sin(2 * PI * hz * t))) * 0.85
                        }
                        61 -> { // Brass Section: warm lip-slur attack + bell harmonics (950/2300 Hz)
                            val bloom = 0.5 + 0.5 * minOf(1.0, t / 0.07)
                            val raw = sin(2 * PI * hz * t) * 0.52 +
                                sin(4 * PI * hz * t) * 0.34 * bloom +
                                sin(6 * PI * hz * t) * 0.26 * bloom +
                                sin(8 * PI * hz * t) * 0.16 * bloom +
                                sin(10 * PI * hz * t) * 0.10 * bloom
                            kotlin.math.tanh(raw * 1.25) * 0.80
                        }
                        80 -> { // Chiptune Pulse
                            (if (sin(2 * PI * hz * t) >= 0.0) 0.55 else -0.55) + sin(PI * hz * t) * 0.25
                        }
                        87 -> { // Acid 303 Squelch Bass
                            val bright = 0.45 + 0.55 * exp(-t * 6.5)
                            kotlin.math.tanh((sin(2 * PI * hz * t) * 0.65 + sin(4 * PI * hz * t) * 0.45 * bright + sin(6 * PI * hz * t) * 0.34 * bright + sin(8 * PI * hz * t) * 0.24 * bright) * 1.4) * 0.78
                        }
                        89 -> { // Warm Supersaw Pad
                            (sin(2 * PI * hz * 0.993 * t) * 0.34 +
                                sin(2 * PI * hz * t) * 0.40 +
                                sin(2 * PI * hz * 1.007 * t) * 0.34 +
                                sin(4 * PI * hz * t) * 0.18 +
                                sin(6 * PI * hz * t) * 0.08) * 0.80
                        }
                        else -> { // 98 Crystal FM Bell
                            sin(2 * PI * hz * t + sin(2 * PI * hz * 3.5 * t) * 1.6 * exp(-t * 6.0)) * 0.72 +
                                sin(2 * PI * hz * 2.0 * t) * 0.24 * exp(-t * 4.0)
                        }
                    }
                    (w * env * 24500.0).roundToInt().coerceIn(-32767, 32767).toShort()
                }
                val loopStartOff = if (loopM == 1) (sr * 0.14).toInt() else 0
                addDef("${nm}_$root", buf, root, 0, prog, kLo, kHi, loopM, loopStartOff)
            }
        }

        // GM Bank 128 Studio Drums & Percussion (9 notes: Kick, Snare, CH, OH, Clap, Rim, Tom, Cowbell, Woodblock)
        val drumNotes = listOf(36, 38, 42, 46, 39, 37, 45, 56, 76)
        for (dn in drumNotes) {
            val n = (sr * 0.28).toInt()
            var ph = 0.0
            val buf = ShortArray(n) { i ->
                val t = i.toDouble() / sr
                val v = when (dn) {
                    36 -> { ph += (50.0 + 135.0 * exp(-t * 36.0)) / sr; sin(2 * PI * ph) * exp(-t * 10.0) * 0.94 }
                    38 -> { ph += 188.0 / sr; (sin(2 * PI * ph) * 0.48 * exp(-t * 20.0) + rand() * 0.46 * exp(-t * 15.0)) }
                    42 -> rand() * 0.42 * exp(-t * 58.0)
                    46 -> rand() * 0.42 * exp(-t * 11.5)
                    39 -> rand() * (0.42 + 0.30 * sin(2 * PI * 92.0 * t)) * exp(-t * 18.0)
                    37 -> { ph += 785.0 / sr; sin(2 * PI * ph) * 0.62 * exp(-t * 52.0) }
                    45 -> { ph += (104.0 + 78.0 * exp(-t * 24.0)) / sr; sin(2 * PI * ph) * 0.86 * exp(-t * 10.5) }
                    56 -> { ph += 560.0 / sr; (sin(2 * PI * ph) * 0.56 + sin(2 * PI * ph * 1.49) * 0.38) * exp(-t * 22.0) }
                    else -> { ph += 980.0 / sr; sin(2 * PI * ph) * 0.56 * exp(-t * 34.0) }
                }
                (v * 26000.0).roundToInt().coerceIn(-32767, 32767).toShort()
            }
            addDef("Drum_$dn", buf, dn, 128, 0, dn, dn, 0)
        }

        fun writeChunk(out: ByteArrayOutputStream, id: String, body: ByteArray) {
            out.write(id.toByteArray(StandardCharsets.US_ASCII))
            val l = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(body.size).array()
            out.write(l)
            out.write(body)
            if ((body.size and 1) != 0) out.write(0)
        }
        fun padName(s: String): ByteArray = ByteArray(20).also { arr ->
            val src = s.toByteArray(StandardCharsets.ISO_8859_1)
            System.arraycopy(src, 0, arr, 0, minOf(19, src.size))
        }

        val info = ByteArrayOutputStream().apply {
            write("INFO".toByteArray(StandardCharsets.US_ASCII))
            writeChunk(this, "ifil", ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort(2).putShort(1).array())
            writeChunk(this, "INAM", "Senvia GM Studio v2\u0000".toByteArray(StandardCharsets.US_ASCII))
        }.toByteArray()

        val smplBytes = ByteBuffer.allocate(sampleShorts.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (s in sampleShorts) putShort(s)
        }.array()
        val sdta = ByteArrayOutputStream().apply {
            write("sdta".toByteArray(StandardCharsets.US_ASCII))
            writeChunk(this, "smpl", smplBytes)
        }.toByteArray()

        val defIndexByObj = HashMap<SmplDef, Int>(defs.size * 2).apply {
            for ((idx, df) in defs.withIndex()) put(df, idx)
        }
        val groups = defs.groupBy { (it.bank shl 8) or it.prog }
        val phdrBo = ByteArrayOutputStream(); val pbagBo = ByteArrayOutputStream(); val pgenBo = ByteArrayOutputStream()
        val instBo = ByteArrayOutputStream(); val ibagBo = ByteArrayOutputStream(); val igenBo = ByteArrayOutputStream()
        val shdrBo = ByteArrayOutputStream()
        var pbagIdx = 0; var pgenIdx = 0; var instIdx = 0; var ibagIdx = 0; var igenIdx = 0

        for ((key, list) in groups) {
            val bank = key ushr 8; val prog = key and 0xFF
            phdrBo.write(padName("P_${bank}_$prog"))
            phdrBo.write(ByteBuffer.allocate(18).order(ByteOrder.LITTLE_ENDIAN).putShort(prog.toShort()).putShort(bank.toShort()).putShort(pbagIdx.toShort()).putInt(0).putInt(0).putInt(0).array())
            pbagBo.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort(pgenIdx.toShort()).putShort(0).array()); pbagIdx++
            pgenBo.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort(41).putShort(instIdx.toShort()).array()); pgenIdx++

            instBo.write(padName("I_${bank}_$prog"))
            instBo.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(ibagIdx.toShort()).array()); instIdx++
            for (df in list) {
                val sampleIdx = defIndexByObj[df] ?: 0
                ibagBo.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort(igenIdx.toShort()).putShort(0).array()); ibagIdx++
                igenBo.write(byteArrayOf(43, 0, df.kLo.toByte(), df.kHi.toByte())); igenIdx++
                igenBo.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort(54).putShort(df.loopMode.toShort()).array()); igenIdx++
                igenBo.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort(58).putShort(df.root.toShort()).array()); igenIdx++
                igenBo.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort(53).putShort(sampleIdx.toShort()).array()); igenIdx++
            }
        }
        // Terminal records (EOP, EOI, EOS)
        phdrBo.write(padName("EOP")); phdrBo.write(ByteBuffer.allocate(18).order(ByteOrder.LITTLE_ENDIAN).putShort(0).putShort(0).putShort(pbagIdx.toShort()).putInt(0).putInt(0).putInt(0).array())
        pbagBo.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort(pgenIdx.toShort()).putShort(0).array())
        pgenBo.write(ByteArray(4))
        instBo.write(padName("EOI")); instBo.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(ibagIdx.toShort()).array())
        ibagBo.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort(igenIdx.toShort()).putShort(0).array())
        igenBo.write(ByteArray(4))
        for (df in defs) {
            shdrBo.write(padName(df.name))
            shdrBo.write(ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).putInt(df.start).putInt(df.end).putInt(df.loopStart).putInt(df.loopEnd).putInt(sr).put(df.root.toByte()).put(0).putShort(0).putShort(1).array())
        }
        shdrBo.write(padName("EOS")); shdrBo.write(ByteArray(26))

        val pdta = ByteArrayOutputStream().apply {
            write("pdta".toByteArray(StandardCharsets.US_ASCII))
            writeChunk(this, "phdr", phdrBo.toByteArray())
            writeChunk(this, "pbag", pbagBo.toByteArray())
            writeChunk(this, "pmod", ByteArray(10))
            writeChunk(this, "pgen", pgenBo.toByteArray())
            writeChunk(this, "inst", instBo.toByteArray())
            writeChunk(this, "ibag", ibagBo.toByteArray())
            writeChunk(this, "imod", ByteArray(10))
            writeChunk(this, "igen", igenBo.toByteArray())
            writeChunk(this, "shdr", shdrBo.toByteArray())
        }.toByteArray()

        val body = ByteArrayOutputStream().apply {
            write("sfbk".toByteArray(StandardCharsets.US_ASCII))
            writeChunk(this, "LIST", info)
            writeChunk(this, "LIST", sdta)
            writeChunk(this, "LIST", pdta)
        }.toByteArray()

        return ByteArrayOutputStream().apply { writeChunk(this, "RIFF", body) }.toByteArray()
    }

    fun bakeOfflineStudioPack(context: Context? = null): LoadedSf2Bank {
        val raw = buildOfflineStudioSf2Bytes()
        if (context != null) {
            runCatching {
                File(packsDir(context), PACK_STUDIO_GM_V2).writeBytes(raw)
            }
        }
        return parseSf2Bytes(PACK_STUDIO_GM_V2, raw)
    }

    fun loadSf2FileAsync(context: Context, file: File, onDone: (Boolean, String) -> Unit) {
        ioPool.execute {
            val res = runCatching {
                val bank = parseSf2Bytes(file.name, file.readBytes())
                activateBank(bank, context)
                "Loaded ${bank.packName} (${bank.presetCount} presets, ${bank.sampleCount} samples)"
            }
            mainHandler.post {
                res.onSuccess { onDone(true, it) }.onFailure { onDone(false, "SF2 load failed: ${it.message}") }
            }
        }
    }

    fun downloadSf2PackAsync(
        context: Context,
        fileName: String,
        urls: List<String>,
        onDone: (Boolean, String) -> Unit,
    ) {
        ioPool.execute {
            val dir = packsDir(context)
            val dst = File(dir, fileName)
            val part = File(dir, "$fileName.part")
            var lastErr = "No URLs"
            for (u in urls) {
                val ok = runCatching {
                    val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        connectTimeout = 8000
                        readTimeout = 30000
                        setRequestProperty("User-Agent", "SenviaOS/1.8.5")
                    }
                    if (conn.responseCode !in 200..299) {
                        conn.disconnect()
                        error("HTTP ${conn.responseCode}")
                    }
                    conn.inputStream.use { inp ->
                        FileOutputStream(part).use { out -> inp.copyTo(out) }
                    }
                    conn.disconnect()
                    val head = part.readBytes().take(12).toByteArray()
                    if (head.size < 12 || readAscii(head, 0, 4) != "RIFF" || readAscii(head, 8, 4) != "sfbk") {
                        part.delete()
                        error("Downloaded file is not a valid SF2/RIFF sfbk bank")
                    }
                    if (dst.exists()) dst.delete()
                    part.renameTo(dst)
                    val bank = parseSf2Bytes(dst.name, dst.readBytes())
                    activateBank(bank, context)
                    "Downloaded & activated ${bank.packName} (${dst.length() / 1024} KB, ${bank.presetCount} presets)"
                }
                if (ok.isSuccess) {
                    val msg = ok.getOrThrow()
                    mainHandler.post { onDone(true, msg) }
                    return@execute
                }
                lastErr = ok.exceptionOrNull()?.message ?: "Download error"
            }
            mainHandler.post { onDone(false, "Download failed: $lastErr") }
        }
    }

    fun showInstrumentPacksDialog(context: Context, tf: Typeface, onChanged: () -> Unit) {
        val gmOn = SenviaGmWavetableSequencer.gmWavetableEnabled
        val localFiles = discoverLocalSf2Files(context)
        val labels = ArrayList<String>().apply {
            add(if (gmOn) "🎻 GM Wavetable Sequencer: ON (Tap to switch to Synth/SF2)" else "🎛 GM Wavetable Sequencer: OFF (Tap to enable Native GM)")
            add("⚡ Built-in Fast-LUT Synth (v1.8.5, Zero Latency)")
            add("🎹 Bake & Activate Senvia GM Studio v2 (.sf2, All 18 Multi-Zone Voices)")
            add("⬇ Download VintageDreamsWaves-v2.sf2 (315 KB, Synths + 808/909)")
            add("⬇ Download TimGM6mb.sf2 (5.7 MB, 128 GM Acoustic Instruments)")
            for (f in localFiles) add("📂 Local SF2: ${f.name} (${f.length() / 1024} KB)")
        }
        AlertDialog.Builder(context)
            .setTitle("📦 Instrument Packs & GM Wavetable")
            .setItems(labels.toTypedArray()) { _, which ->
                when (which) {
                    0 -> {
                        val now = SenviaGmWavetableSequencer.toggleGmWavetableMode(context)
                        Toast.makeText(context, if (now) "GM Wavetable Sequencer: ON (Native Multi-Sampled)" else "GM Wavetable: OFF (Live Synth / SF2)", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    1 -> {
                        activateBuiltinSynth(context)
                        Toast.makeText(context, lastStatusMessage, Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    2 -> {
                        ioPool.execute {
                            val bank = bakeOfflineStudioPack(context)
                            activateBank(bank, context)
                            mainHandler.post {
                                Toast.makeText(context, lastStatusMessage, Toast.LENGTH_LONG).show()
                                onChanged()
                            }
                        }
                    }
                    3 -> {
                        Toast.makeText(context, "Downloading VintageDreamsWaves-v2.sf2…", Toast.LENGTH_SHORT).show()
                        downloadSf2PackAsync(context, "VintageDreamsWaves-v2.sf2", listOf(URL_VINTAGE_SF2)) { ok, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            if (ok) onChanged()
                        }
                    }
                    4 -> {
                        Toast.makeText(context, "Downloading TimGM6mb.sf2 (5.7 MB)…", Toast.LENGTH_SHORT).show()
                        downloadSf2PackAsync(context, "TimGM6mb.sf2", listOf(URL_TIMGM6MB_SF2, URL_TIMGM6MB_FALLBACK)) { ok, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            if (ok) onChanged()
                        }
                    }
                    else -> {
                        val file = localFiles[which - 5]
                        loadSf2FileAsync(context, file) { ok, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            if (ok) onChanged()
                        }
                    }
                }
            }
            .setNeutralButton("Status") { _, _ ->
                val gmState = if (SenviaGmWavetableSequencer.isActivelyDrivingAudio()) "ACTIVE" else if (SenviaGmWavetableSequencer.gmWavetableEnabled) "ENABLED (standby)" else "OFF"
                val tv = TextView(context).apply {
                    typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.TEXT_ICE)
                    setPadding(32, 24, 32, 24)
                    text = "GM Wavetable Sequencer: $gmState\nSF2 Keys Pack: $lastStatusMessage\n\nFolder:\n${packsDir(context).absolutePath}\n\nDrop any .sf2 SoundFont2 bank here or in Download/."
                }
                AlertDialog.Builder(context).setTitle("Pack & GM Status").setView(ScrollView(context).apply { addView(tv) }).setPositiveButton("OK", null).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
