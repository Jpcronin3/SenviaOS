package com.senvia.workspace.grove

import kotlin.math.roundToInt
import android.content.Context
import com.senvia.workspace.config.SenviaHardwareProfileManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Environment
import com.senvia.workspace.glyphstream.FeatureSnapshot
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.glyphstream.GlyphstreamDecoder
import com.senvia.workspace.glyphstream.GlyphstreamFeatureSource
import com.senvia.workspace.glyphstream.IntegrityToleranceObservation
import com.senvia.workspace.glyphstream.ScalarObservation
import com.senvia.workspace.glyphstream.SenviaObservation
import com.senvia.workspace.glyphstream.SimulatorCalibrationTruth
import com.senvia.workspace.glyphstream.SpatialRegionObservation
import com.senvia.workspace.glyphstream.UnresolvedFeatureObservation
import com.senvia.workspace.glyphstream.Vector2DObservation
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh


// Extracted from SanctuaryGroveSimulation.kt to stay under 100 declarations per file.

object GroveSoundSynthesizer {
    // Enabled while Sanctuary Sim is foregrounded unless explicitly muted by the Steward; strictly mutes outside Sanctuary!
    @Volatile var enabled: Boolean = false
    @Volatile var userMutedSanctuaryAudio: Boolean = false
    @Volatile private var visibleForegroundPanels: Int = 0

    @Synchronized
    fun onSanctuaryPanelVisibilityChanged(visibleInForeground: Boolean) {
        if (visibleInForeground) {
            visibleForegroundPanels = (visibleForegroundPanels + 1).coerceAtLeast(1)
            if (!userMutedSanctuaryAudio) {
                enabled = true
            }
        } else {
            visibleForegroundPanels = (visibleForegroundPanels - 1).coerceAtLeast(0)
            if (visibleForegroundPanels == 0) {
                // Auto-mute whenever the user closes Sanctuary Sim, switches tabs/apps, or locks the screen!
                enabled = false
                SimProceduralSoundEngine.notifySimDetached(SimProceduralSoundEngine.SimEnvKind.SANCTUARY_NATURE)
            }
        }
    }

    fun isAudibleInForeground(): Boolean = enabled && visibleForegroundPanels > 0

    private val audioExec = Executors.newSingleThreadExecutor { r ->
        val th = Thread(r, "senvia-grove-dodecagram-synth")
        th.isDaemon = true
        th
    }
    @Volatile private var lastToneAtMs: Long = 0L
    @Volatile private var lastAmbientAtMs: Long = 0L

    private val DODECAGRAM_HZ = floatArrayOf(
        261.63f, 277.18f, 293.66f, 311.13f, 329.63f, 349.23f,
        369.99f, 392.00f, 415.30f, 440.00f, 466.16f, 493.88f,
    )

    fun triggerCeremonialDrumbeat(accent: Float = 0.7f) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastToneAtMs < 220L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.SANCTUARY, false, 0)
            return
        }
        lastToneAtMs = now
        audioExec.execute {
            val pcm = synthesizeDrumPcm(accent.coerceIn(0.2f, 1.0f))
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.SANCTUARY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerDodecagramTone(segmentIndex: Int, resonance: Float = 0.8f) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastToneAtMs < 1150L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.SANCTUARY, false, 0)
            return
        }
        lastToneAtMs = now
        val idx = ((segmentIndex % 12) + 12) % 12
        val freq = DODECAGRAM_HZ[idx]
        audioExec.execute {
            val pcm = synthesizeChimePcm(freq, resonance.coerceIn(0.2f, 1.0f))
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.SANCTUARY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerPacificChorusFrogRibbit(pitchMul: Float = 1.0f) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastToneAtMs < 240L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.ECOLOGY, false, 0)
            return
        }
        lastToneAtMs = now
        val pm = pitchMul.coerceIn(0.80f, 1.25f)
        audioExec.execute {
            val pcm = GroveAuthenticFaunaAudioBank.resolvePcm22k(
                GroveSimulationHub.simulation.hostContextRef,
                FaunaVoiceId.PACIFIC_CHORUS_FROG,
                pitchRatio = pm,
                distanceM = 4.5f,
            )
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.ECOLOGY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerWoodlandBirdChirp(variant: Int = 0) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        val ch = if (variant == 1) SoundscapeChannel.FAUNA else SoundscapeChannel.ECOLOGY
        if (now - lastToneAtMs < 2800L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(ch, false, 0)
            return
        }
        lastToneAtMs = now
        audioExec.execute {
            val pcm = GroveAuthenticFaunaAudioBank.resolvePcm22k(
                GroveSimulationHub.simulation.hostContextRef,
                birdVoiceForVariant(variant),
                pitchRatio = 1.0f,
                distanceM = 6.5f,
            )
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(ch, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerAmbientWindAndRainPulse(wind01: Float, rain01: Float) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastAmbientAtMs < 2600L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.WEATHER, false, 0)
            return
        }
        lastAmbientAtMs = now
        val w = wind01.coerceIn(0f, 1f)
        val r = rain01.coerceIn(0f, 1f)
        if (w < 0.22f && r < 0.15f) return
        audioExec.execute {
            val pcm = synthesizeWindAndRainPcm(w, r)
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.WEATHER, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerWindChimes(gust01: Float = 0.55f) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastToneAtMs < 2400L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.SANCTUARY, false, 0)
            return
        }
        lastToneAtMs = now
        val g = gust01.coerceIn(0.2f, 1.0f)
        audioExec.execute {
            val pcm = synthesizeWindChimesPcm(g)
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.SANCTUARY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerKoshiBell(elementIdx: Int = 0) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastToneAtMs < 2800L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.SANCTUARY, false, 0)
            return
        }
        lastToneAtMs = now
        val idx = ((elementIdx % 4) + 4) % 4
        audioExec.execute {
            val pcm = synthesizeKoshiBellPcm(idx)
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.SANCTUARY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerPantherGrowlPurr() {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastToneAtMs < 400L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.FAUNA, false, 0)
            return
        }
        lastToneAtMs = now
        audioExec.execute {
            val pcm = GroveAuthenticFaunaAudioBank.resolvePcm22k(
                GroveSimulationHub.simulation.hostContextRef,
                FaunaVoiceId.PANTHER_PUMA,
                distanceM = 7.0f,
            )
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.FAUNA, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerMonkeyChatter() {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastToneAtMs < 340L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.FAUNA, false, 0)
            return
        }
        lastToneAtMs = now
        audioExec.execute {
            val pcm = GroveAuthenticFaunaAudioBank.resolvePcm22k(
                GroveSimulationHub.simulation.hostContextRef,
                FaunaVoiceId.JUNGLE_MONKEY,
                distanceM = 7.5f,
            )
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.FAUNA, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerParrotSquawk() {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastToneAtMs < 360L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.FAUNA, false, 0)
            return
        }
        lastToneAtMs = now
        audioExec.execute {
            val pcm = GroveAuthenticFaunaAudioBank.resolvePcm22k(
                GroveSimulationHub.simulation.hostContextRef,
                FaunaVoiceId.JUNGLE_PARROT,
                distanceM = 6.0f,
            )
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.FAUNA, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerHummingbirdHumChirp() {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastToneAtMs < 300L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.ECOLOGY, false, 0)
            return
        }
        lastToneAtMs = now
        audioExec.execute {
            val pcm = GroveAuthenticFaunaAudioBank.resolvePcm22k(
                GroveSimulationHub.simulation.hostContextRef,
                FaunaVoiceId.HUMMINGBIRD,
                distanceM = 2.6f,
            )
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.ECOLOGY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    /** Proximity-attenuated 53–68 Hz dipole wing-hum synthesized when a hovering/flying hummingbird nears the Steward. */
    private var lastWingHumMs: Long = 0L

    fun triggerProximityHummingbirdWingHum(distanceM: Float, wingActivity01: Float = 1.0f) {
        if (!enabled) return
        val maxRangeM = 6.2f
        if (distanceM > maxRangeM || wingActivity01 < 0.22f) return
        val now = System.currentTimeMillis()
        if (now - lastWingHumMs < 310L) return
        lastWingHumMs = now
        val prox = (1.0f - (distanceM / maxRangeM)).coerceIn(0.05f, 1.0f)
        val gain01 = (prox * prox * wingActivity01).coerceIn(0.08f, 1.0f)
        audioExec.execute {
            val sr = 22050
            val samples = (sr * 0.36f).toInt()
            val pcm = ShortArray(samples)
            for (i in 0 until samples) {
                val t = i.toFloat() / sr
                val env = sin(Math.PI * (t / 0.36f))
                val beatMod = 0.65 + 0.35 * sin(2.0 * Math.PI * 26.0 * t)
                val f0 = 56.0 + 9.0 * wingActivity01
                val dipole = 0.60 * sin(2.0 * Math.PI * f0 * t) +
                    0.28 * sin(2.0 * Math.PI * (f0 * 2.0) * t) +
                    0.12 * sin(2.0 * Math.PI * (f0 * 3.0) * t)
                pcm[i] = (dipole * beatMod * env * 6200.0 * gain01).toInt().coerceIn(-24000, 24000).toShort()
            }
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.ECOLOGY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    @Volatile private var lastSpatialBiomeAtMs: Long = 0L

    /**
     * Distance-attenuated spatialized Sanctuary biome ambience:
     *  - Warm Pavilion hearth crackle when near a lit hearth
     *  - Flowing creek / pond shoreline murmur when near freshwater
     *  - Salish Seashore surf roll strictly inside the COASTAL_ESTUARY_MEADOW seashore biome!
     */
    fun triggerSpatialBiomeAmbiencePulse(
        hearthProx01: Float,
        waterProx01: Float,
        seashoreProx01: Float,
        wind01: Float,
    ) {
        if (!enabled) return
        val peak = max(max(hearthProx01, waterProx01), max(seashoreProx01, wind01 * 0.5f))
        if (peak < 0.14f) return
        val now = System.currentTimeMillis()
        if (now - lastSpatialBiomeAtMs < 4_200L) return
        lastSpatialBiomeAtMs = now
        audioExec.execute {
            val sr = 22050
            val durSec = 0.85f
            val n = (sr * durSec).toInt()
            val pcm = ShortArray(n)
            var lp = 0f
            var lp2 = 0f
            var rng = (now xor 0x5E17A123L)
            for (i in 0 until n) {
                val t = i.toFloat() / sr
                val env = sin(Math.PI * (t / durSec)).toFloat()
                rng = rng * 6364136223846793005L + 1442695040888963407L
                val white = (((rng ushr 40).toInt() and 0xFFFF) / 32767.5f) - 1.0f
                lp = lp * 0.88f + white * 0.12f
                lp2 = lp2 * 0.96f + lp * 0.04f

                // Hearth crackle: low warm rumble + occasional crisp resin pops
                val pop = if (hearthProx01 > 0.15f && ((rng ushr 12) and 0x1FFL) == 0L) white * 0.65f else 0f
                val hearthSig = (lp2 * 0.45f + pop) * hearthProx01

                // Freshwater creek murmur: gentle band-passed babble
                val creekSig = (lp - lp2) * (0.55f + 0.45f * sin(2.0 * Math.PI * 3.4 * t).toFloat()) * waterProx01

                // Salish Seashore surf swell (strictly gated by coastal biome caller!)
                val swell = 0.5f + 0.5f * sin(2.0 * Math.PI * 0.72 * t).toFloat()
                val surfSig = lp * swell * 0.72f * seashoreProx01

                // Canopy breeze rustle
                val windSig = (lp - lp2 * 0.6f) * 0.32f * wind01

                val mix = (hearthSig + creekSig + surfSig + windSig) * env * 0.48f
                pcm[i] = (mix.coerceIn(-0.85f, 0.85f) * 28000f).toInt().toShort()
            }
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.ECOLOGY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    /**
     * Gentle Arashiyama bamboo chime & airy chasen matcha-whisk murmur for the Kyoto Teahouse.
     */
    @Volatile private var lastSquirrelChatterAtMs: Long = 0L
    @Volatile private var lastWindChimeAtMs: Long = 0L

    /**
     * Gentle distance-attenuated Douglas Squirrel staccato alarm chatter when treed by a fox!
     */
    fun triggerSquirrelChatter(distM: Float) {
        if (!enabled || distM > 13.0f) return
        val now = System.currentTimeMillis()
        if (now - lastSquirrelChatterAtMs < 10_500L) return
        lastSquirrelChatterAtMs = now
        audioExec.execute {
            val pcm = GroveAuthenticFaunaAudioBank.resolvePcm22k(
                GroveSimulationHub.simulation.hostContextRef,
                FaunaVoiceId.DOUGLAS_SQUIRREL,
                distanceM = distM,
            )
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.ECOLOGY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    /**
     * Soft pentatonic bronze/bamboo Kyoto Teahouse wind chime shimmer when Steward strolls near in a breeze.
     */
    fun triggerKyotoWindChime(distM: Float) {
        if (!enabled || distM > 9.5f) return
        val now = System.currentTimeMillis()
        if (now - lastWindChimeAtMs < 24_000L) return
        lastWindChimeAtMs = now
        val atten = (1.0f / (1.0f + distM * 0.18f)).coerceIn(0.10f, 0.44f)
        audioExec.execute {
            val sr = 22050
            val durSec = 0.95f
            val n = (sr * durSec).toInt()
            val pcm = ShortArray(n)
            val freqs = doubleArrayOf(587.33, 659.25, 880.0, 1174.66)
            for (i in 0 until n) {
                val t = i.toDouble() / sr.toDouble()
                var sum = 0.0
                for (k in freqs.indices) {
                    val t0 = k * 0.13
                    if (t > t0) {
                        val dtC = t - t0
                        val env = exp(-dtC * 3.8)
                        sum += (sin(2.0 * PI * freqs[k] * dtC) + 0.25 * sin(2.0 * PI * freqs[k] * 2.71 * dtC)) * env
                    }
                }
                pcm[i] = (sum * atten * 3600.0 * SimProceduralSoundEngine.sanctuaryMasterVolumeScale).toInt().coerceIn(-24000, 24000).toShort()
            }
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.SANCTUARY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerKyotoTeaCeremonySound(isWhiskAndPour: Boolean) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastToneAtMs < 260L) return
        lastToneAtMs = now
        audioExec.execute {
            val sr = 22050
            val durSec = if (isWhiskAndPour) 0.72f else 0.34f
            val samples = (sr * durSec).toInt()
            val pcm = ShortArray(samples)
            val fA = if (isWhiskAndPour) 523.25 else 392.00
            val fB = if (isWhiskAndPour) 659.25 else 523.25
            for (i in 0 until samples) {
                val t = i.toFloat() / sr
                val env = exp(-t * (if (isWhiskAndPour) 3.4 else 7.2)) * sin(min(1.0, t / 0.015) * (Math.PI * 0.5))
                val chime = 0.58 * sin(2.0 * Math.PI * fA * t) + 0.34 * sin(2.0 * Math.PI * fB * t)
                val whisk = if (isWhiskAndPour) {
                    val pseudo = sin(t * 2341.0) * cos(t * 1793.0)
                    0.18 * pseudo * (0.55 + 0.45 * sin(2.0 * Math.PI * 7.5 * t))
                } else 0.0
                pcm[i] = ((chime + whisk) * env * 6800.0 * SimProceduralSoundEngine.sanctuaryMasterVolumeScale).toInt().coerceIn(-24000, 24000).toShort()
            }
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.SANCTUARY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    fun triggerFlockSongbirdChorus(speciesVoiceVariant: Int = 2) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (now - lastToneAtMs < 3400L) {
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.ECOLOGY, false, 0)
            return
        }
        lastToneAtMs = now
        audioExec.execute {
            val pcm = GroveAuthenticFaunaAudioBank.resolvePcm22k(
                GroveSimulationHub.simulation.hostContextRef,
                birdVoiceForVariant(speciesVoiceVariant),
                distanceM = 8.0f,
            )
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.ECOLOGY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    private fun synthesizeWindChimesPcm(gust01: Float): ShortArray {
        val sr = 22050
        val durSec = 2.45f
        val samples = (sr * durSec).toInt()
        val pcm = ShortArray(samples)
        val tubeHz = floatArrayOf(587.33f, 659.25f, 783.99f, 880.00f, 1046.50f, 1174.66f)
        // Breeze-clustered irregular tube strikes with Euler-Bernoulli metallic cylinder partials
        val strikeTimes = FloatArray(5)
        var acc = 0.04f + (Math.random().toFloat() * 0.14f)
        for (k in 0 until 5) {
            strikeTimes[k] = acc
            acc += 0.22f + (Math.random().toFloat() * 0.42f)
        }
        val tubePick = IntArray(5) { (Math.random() * tubeHz.size).toInt().coerceIn(0, tubeHz.size - 1) }
        val tubeGain = FloatArray(5) { 0.48f + Math.random().toFloat() * 0.52f }
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            var mix = 0.0
            for (k in 0 until 5) {
                val dt = t - strikeTimes[k]
                if (dt > 0f) {
                    val f = tubeHz[tubePick[k]].toDouble()
                    val attack = min(1.0f, dt / 0.006f)
                    val env1 = attack * exp(-dt * 1.95f)
                    val env2 = attack * exp(-dt * 4.8f)
                    val env3 = attack * exp(-dt * 9.5f)
                    val shimmer = 0.92 + 0.08 * sin(2.0 * Math.PI * 3.1 * dt + k)
                    mix += (sin(2.0 * Math.PI * f * dt) * env1 +
                        0.16 * sin(2.0 * Math.PI * f * 2.756 * dt) * env2 +
                        0.04 * sin(2.0 * Math.PI * f * 5.404 * dt) * env3) * shimmer * tubeGain[k]
                }
            }
            pcm[i] = (mix * 1800.0 * gust01).toInt().coerceIn(-29000, 29000).toShort()
        }
        return pcm
    }

    private fun synthesizeKoshiBellPcm(elementIdx: Int): ShortArray {
        val sr = 22050
        val durSec = 2.55f
        val samples = (sr * durSec).toInt()
        val pcm = ShortArray(samples)
        // Terra (G-C-E-F), Aqua (A-D-F-G), Aria (A-C-E-B), Ignis (G-B-D-A) harmonic chords played unhurriedly
        val chords = arrayOf(
            floatArrayOf(392.00f, 523.25f, 659.25f, 698.46f),
            floatArrayOf(440.00f, 587.33f, 698.46f, 783.99f),
            floatArrayOf(440.00f, 523.25f, 659.25f, 987.77f),
            floatArrayOf(392.00f, 493.88f, 587.33f, 880.00f),
        )
        val notes = chords[elementIdx % chords.size]
        val offsets = floatArrayOf(0.02f, 0.50f, 1.06f, 1.62f)
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            var mix = 0.0
            for (n in notes.indices) {
                val dt = t - offsets[n]
                if (dt > 0f) {
                    val f = notes[n].toDouble()
                    val attack = min(1.0f, dt / 0.022f)
                    val env = attack * exp(-dt * 1.55f)
                    mix += (sin(2.0 * Math.PI * f * dt) +
                        0.20 * sin(2.0 * Math.PI * f * 2.0 * dt) * exp(-dt * 2.8) +
                        0.06 * sin(2.0 * Math.PI * f * 3.01 * dt) * exp(-dt * 4.6)) * env
                }
            }
            pcm[i] = (mix * 2000.0).toInt().coerceIn(-29000, 29000).toShort()
        }
        return pcm
    }

    private fun synthesizePantherPcm(): ShortArray {
        val sr = 22050
        val samples = (sr * 0.55f).toInt()
        val pcm = ShortArray(samples)
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            val env = sin(Math.PI * (t / 0.55f))
            val growl = sin(2.0 * Math.PI * 82.0 * t + 2.4 * sin(2.0 * Math.PI * 24.0 * t)) +
                0.45 * sin(2.0 * Math.PI * 164.0 * t)
            pcm[i] = (growl * env * 4800.0).toInt().coerceIn(-28000, 28000).toShort()
        }
        return pcm
    }

    private fun synthesizeMonkeyChatterPcm(): ShortArray {
        val sr = 22050
        val samples = (sr * 0.42f).toInt()
        val pcm = ShortArray(samples)
        var lp = 0.0
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            val burst = ((t * 5.0f) % 1.0f)
            val env = if (burst < 0.50f) sin(Math.PI * (burst / 0.50f)) else 0.0
            val freq = 580.0 + 110.0 * sin(2.0 * Math.PI * 6.5 * t)
            val raw = sin(2.0 * Math.PI * freq * t) * env
            lp += 0.25 * (raw - lp)
            pcm[i] = (lp * 2400.0).toInt().coerceIn(-28000, 28000).toShort()
        }
        return pcm
    }

    private fun synthesizeParrotSquawkPcm(): ShortArray {
        val sr = 22050
        val samples = (sr * 0.38f).toInt()
        val pcm = ShortArray(samples)
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            val env = sin(Math.PI * (t / 0.38f))
            val f = 920.0 + 260.0 * sin(Math.PI * (t / 0.38f))
            val sig = sin(2.0 * Math.PI * f * t) + 0.32 * sin(2.0 * Math.PI * f * 1.5 * t)
            pcm[i] = (sig * env * 2600.0).toInt().coerceIn(-28000, 28000).toShort()
        }
        return pcm
    }

    private fun synthesizeHummingbirdPcm(): ShortArray {
        val sr = 22050
        val samples = (sr * 0.36f).toInt()
        val pcm = ShortArray(samples)
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            val env = sin(Math.PI * (t / 0.36f))
            val wingHum = 0.45 * sin(2.0 * Math.PI * 64.0 * t)
            // Soft natural single-pip twitter (no harsh phone-ring FM warble)
            val chirp = if (t > 0.14f && t < 0.24f) 0.32 * sin(2.0 * Math.PI * (1850.0 + 140.0 * sin(7.0 * t)) * t) else 0.0
            pcm[i] = ((wingHum + chirp) * env * 2100.0).toInt().coerceIn(-28000, 28000).toShort()
        }
        return pcm
    }

    private fun synthesizeDesertWindSighPcm(): ShortArray {
        val sr = 22050
        val samples = (sr * 0.90f).toInt()
        val pcm = ShortArray(samples)
        var lp = 0f
        var rng = 0x51A7
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            rng = (rng * 1103515245 + 12345) and 0x7FFFFFFF
            val wn = ((rng and 0xFFFF) / 32768f) - 1f
            lp += 0.032f * (wn - lp)
            val env = sin(Math.PI * (t / 0.90f)).toFloat()
            val canyonTone = sin(2.0 * Math.PI * 195.0 * t).toFloat() * 0.08f
            pcm[i] = ((lp * 0.72f + canyonTone) * env * 5200.0f).toInt().coerceIn(-28000, 28000).toShort()
        }
        return pcm
    }

    fun updateSanctuaryNatureSoundscape(
        biome: GroveBiomeEnvironment,
        windMps: Float,
        rain01: Float,
        sunDirY: Float,
        nearbyWaterDepthM: Float,
        simTimeSec: Float,
    ) {
        if (!isAudibleInForeground()) {
            SimProceduralSoundEngine.notifySimDetached(SimProceduralSoundEngine.SimEnvKind.SANCTUARY_NATURE)
            return
        }
        val biomeStyle01 = when (biome) {
            GroveBiomeEnvironment.PNW_SANCTUARY_FOREST -> 0.10f
            GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER -> 0.24f
            GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW -> 0.42f
            GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> 0.56f
            GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> 0.72f
            GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> 0.84f
            GroveBiomeEnvironment.SONORAN_ARID_DESERT,
            GroveBiomeEnvironment.RED_ROCK_CANYON_MESA -> 0.94f
            GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD -> 0.34f
            GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA -> 0.88f
            GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST -> 0.68f
            GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE -> 0.52f
            GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU -> 0.90f
            GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE -> 0.86f
            GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND -> 0.50f
            GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS -> 0.36f
            GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY -> 0.28f
            GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY -> 0.58f
        }
        val windNorm = (windMps / 12.0f).coerceIn(0.08f, 1.0f)
        val waterNorm = max(rain01, if (biome.hasActiveRiverChannel || nearbyWaterDepthM > 0.04f) 0.58f else 0.18f).coerceIn(0f, 1f)
        val daylightNorm = (sunDirY * 0.5f + 0.5f).coerceIn(0f, 1f)
        SimProceduralSoundEngine.updateSanctuaryNatureTelemetry(windNorm, waterNorm, daylightNorm, biomeStyle01)

        val now = System.currentTimeMillis()
        // Calm natural acoustic spacing (28–42s; extra-quiet 45–60s in Cypress Swamp so no repetitive bird ever nags!)
        val baseGap = if (biome == GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU) 45000L else 28000L
        val naturalGapMs = baseGap + ((simTimeSec.toLong() * 173L) % 14000L)
        if (now - lastAmbientAtMs < naturalGapMs) return
        lastAmbientAtMs = now
        val accentPhase = ((simTimeSec * 0.43f).toInt() and 7)
        audioExec.execute {
            val ctx = GroveSimulationHub.simulation.hostContextRef
            val pcm: ShortArray = when (biome) {
                GroveBiomeEnvironment.SONORAN_ARID_DESERT,
                GroveBiomeEnvironment.RED_ROCK_CANYON_MESA -> when (accentPhase % 3) {
                    0 -> GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, FaunaVoiceId.CANYON_WREN, distanceM = 9f)
                    1 -> GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, FaunaVoiceId.WOLF_COYOTE, distanceM = 16f)
                    else -> synthesizeDesertWindSighPcm()
                }
                GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> if (accentPhase % 2 == 0) {
                    synthesizeWindChimesPcm(0.30f)
                } else {
                    GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, FaunaVoiceId.VARIED_THRUSH, distanceM = 8f)
                }
                GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> when (accentPhase % 4) {
                    0 -> GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, FaunaVoiceId.JUNGLE_PARROT, distanceM = 8f)
                    1 -> GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, FaunaVoiceId.JUNGLE_MONKEY, distanceM = 11f)
                    2 -> GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, FaunaVoiceId.SONGBIRD_TANAGER, distanceM = 7f)
                    else -> GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, FaunaVoiceId.HUMMINGBIRD, distanceM = 3.5f)
                }
                GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> if (accentPhase % 2 == 0) {
                    GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, FaunaVoiceId.PACIFIC_CHORUS_FROG, distanceM = 6f)
                } else {
                    GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, FaunaVoiceId.GREAT_BLUE_HERON, distanceM = 10f)
                }
                GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER -> if (accentPhase % 2 == 0) {
                    GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, FaunaVoiceId.ELK_CERVID, distanceM = 14f)
                } else {
                    GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, FaunaVoiceId.RED_TAILED_HAWK, distanceM = 12f)
                }
                else -> if (sunDirY < 0.05f) {
                    val nightVoice = if (accentPhase % 2 == 0) FaunaVoiceId.BARRED_OWL else FaunaVoiceId.PACIFIC_CHORUS_FROG
                    GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, nightVoice, distanceM = 9f)
                } else {
                    val voicePool = arrayOf(
                        FaunaVoiceId.VARIED_THRUSH,
                        FaunaVoiceId.SONGBIRD_TANAGER,
                        FaunaVoiceId.COMMON_RAVEN,
                        FaunaVoiceId.GREAT_BLUE_HERON,
                        FaunaVoiceId.RED_TAILED_HAWK,
                        FaunaVoiceId.ELK_CERVID,
                        FaunaVoiceId.CANYON_WREN,
                        FaunaVoiceId.COMMON_RAVEN,
                    )
                    GroveAuthenticFaunaAudioBank.resolvePcm22k(ctx, voicePool[accentPhase], distanceM = 9.5f)
                }
            }
            if (isAudibleInForeground()) {
                val shotGain = if (biome == GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU) 0.24f else 0.34f
                SimProceduralSoundEngine.enqueueOneShotPcm(pcm, gain = shotGain)
            }
        }
    }

    private fun synthesizeFrogRibbitPcm(pitchMul: Float): ShortArray {
        val sr = 22050
        val durSec = 0.27f
        val samples = (sr * durSec).toInt()
        val pcm = ShortArray(samples)
        var phase = 0.0
        var sacPhase = 0.0
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            // Two-syllable Pacific Chorus Frog "kreck-ek!" rising FM glottal pulse burst
            val syl1 = if (t < 0.145f) sin((t / 0.145f) * PI).toFloat() else 0f
            val syl2 = if (t >= 0.165f) sin(((t - 0.165f) / 0.105f).coerceIn(0f, 1f) * PI).toFloat() else 0f
            val env = (syl1 * 0.88f + syl2 * 1.0f)
            val rise = if (t < 0.155f) (t / 0.145f) else ((t - 0.165f) / 0.105f)
            val carrierHz = (1760.0 + 680.0 * rise.coerceIn(0f, 1f)) * pitchMul
            val sacFormantHz = 890.0 * pitchMul
            phase += (2.0 * PI * carrierHz) / sr
            sacPhase += (2.0 * PI * sacFormantHz) / sr
            val glottalTrill = 0.52 + 0.48 * sin(2.0 * PI * 86.0 * t)
            val wave = (0.68 * sin(phase) + 0.32 * sin(sacPhase)) * glottalTrill
            val v = (wave * env * 0.36).coerceIn(-0.92, 0.92)
            pcm[i] = (v * Short.MAX_VALUE).toInt().toShort()
        }
        return pcm
    }

    private fun synthesizeBirdChirpPcm(variant: Int): ShortArray {
        val sr = 22050
        val vMod = ((variant % 8) + 8) % 8
        val durSec = when (vMod) {
            2 -> 0.46f // Varied Thrush soft distant woodland flute
            5 -> 0.44f // Canyon Wren gentle descending whistle
            7 -> 0.42f // Red-Tailed Hawk distant soaring cry
            else -> 0.26f
        }
        val samples = (sr * durSec).toInt()
        val pcm = ShortArray(samples)
        var phase = 0.0
        var lp = 0.0
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            val u = (t / durSec).coerceIn(0f, 1f)
            var env = 0f
            var baseHz = 1650.0
            var harm2 = 0.12
            var amMod = 1.0
            when (vMod) {
                0 -> {
                    // Steller's Jay: soft two-pulse woodland call
                    val syl = (t / 0.13f).toInt().coerceIn(0, 1)
                    val lt = ((t - syl * 0.13f) / 0.10f).coerceIn(0f, 1f)
                    env = if ((t - syl * 0.13f) < 0.10f) sin(lt * PI).toFloat() else 0f
                    baseHz = 1280.0 - 160.0 * lt
                    harm2 = 0.22
                    amMod = 0.85 + 0.15 * sin(2.0 * PI * 32.0 * t)
                }
                1 -> {
                    // Common Raven: deep resonant wood-chime "kronk"
                    env = sin(u * PI).toFloat()
                    baseHz = 490.0 - 80.0 * u
                    harm2 = 0.28
                    amMod = 0.78 + 0.22 * sin(2.0 * PI * 28.0 * t)
                }
                2 -> {
                    // Varied Thrush (PNW): soft single-voice distant flute (no jarring dual-tone beat)
                    env = sin(u * PI).toFloat()
                    baseHz = 1720.0 + 45.0 * sin(u * PI)
                    harm2 = 0.08
                }
                3 -> {
                    // Cedar Waxwing: gentle breathy high sigh (no phone-ring 36Hz FM warble)
                    env = sin(u * PI).toFloat()
                    baseHz = 2480.0 - 180.0 * u
                    harm2 = 0.05
                }
                4 -> {
                    // Western Tanager: warm melodic 3-note woodland whistle
                    val noteIdx = (t / 0.088f).toInt().coerceIn(0, 2)
                    val lt = ((t - noteIdx * 0.088f) / 0.088f).coerceIn(0f, 1f)
                    env = sin(lt * PI).toFloat()
                    val notes = doubleArrayOf(1780.0, 2120.0, 1920.0)
                    baseHz = notes[noteIdx] + 95.0 * sin(lt * PI)
                    harm2 = 0.10
                }
                5 -> {
                    // Canyon Wren: gentle 4-note mellow descending woodland whistle (no sharp ringtone arpeggio)
                    val step = (u * 4f).toInt().coerceIn(0, 3)
                    val lt = ((u * 4f) - step).coerceIn(0f, 1f)
                    env = sin(lt * PI).toFloat() * (1f - u * 0.35f)
                    baseHz = 2420.0 - step * 260.0 - lt * 80.0
                    harm2 = 0.06
                }
                6 -> {
                    // Belted Kingfisher: soft pondside 4-pulse woody tap (no dual-tone telephone ring)
                    val pulse = (u * 4f).toInt().coerceIn(0, 3)
                    val lt = ((u * 4f) - pulse).coerceIn(0f, 1f)
                    env = sin(lt * PI).toFloat()
                    baseHz = 1180.0 - pulse * 55.0
                    harm2 = 0.18
                }
                else -> {
                    // Red-Tailed Hawk: distant soaring mellow descending call
                    env = sin(u * PI).toFloat()
                    baseHz = 2320.0 - 760.0 * u * u
                    harm2 = 0.16
                    amMod = 0.88 + 0.12 * sin(2.0 * PI * 24.0 * t)
                }
            }
            phase += (2.0 * PI * baseHz) / sr
            val rawWave = (sin(phase) + harm2 * sin(phase * 2.0)) * amMod
            lp += 0.28 * (rawWave - lp)
            val v = (lp * env * 0.085).coerceIn(-0.45, 0.45)
            pcm[i] = (v * Short.MAX_VALUE).toInt().toShort()
        }
        return pcm
    }

    private fun synthesizeWindAndRainPcm(wind01: Float, rain01: Float): ShortArray {
        val sr = 22050
        val durSec = 0.30f
        val samples = (sr * durSec).toInt()
        val pcm = ShortArray(samples)
        var lfsr = 0x5A3CL
        var lp1 = 0.0
        var lp2 = 0.0
        val dropFreq = 1120.0 + 360.0 * rain01
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            val win = sin((t / durSec) * PI)
            lfsr = (lfsr * 6364136223846793005L + 1442695040888963407L)
            val white = (((lfsr ushr 33) and 0xFFFFL).toDouble() / 32768.0) - 1.0
            // Resonant 2-pole lowpass pine-needle wind whisper
            lp1 += 0.085 * (white - lp1)
            lp2 += 0.065 * (lp1 - lp2)
            val windSig = lp2 * wind01 * 0.32
            val dropEnv = if (rain01 > 0.15f && t in 0.09f..0.16f) exp(-(t - 0.09f) * 52.0f).toDouble() else 0.0
            val dropSig = sin(2.0 * PI * dropFreq * t) * dropEnv * rain01 * 0.22
            val v = ((windSig + dropSig) * win).coerceIn(-0.85, 0.85)
            pcm[i] = (v * Short.MAX_VALUE).toInt().toShort()
        }
        return pcm
    }

    private fun synthesizeDrumPcm(gain: Float): ShortArray {
        val sr = 22050
        val durSec = 1.48f
        val samples = (sr * durSec).toInt()
        val pcm = ShortArray(samples)
        // Ceremonial rhythmic frame-drum cadence: DUM (0.00s) - rim ghost (0.34s) - syncopated pulse (0.51s) - warm answer (0.86s)
        val beatTimes = floatArrayOf(0.00f, 0.34f, 0.51f, 0.86f)
        val beatBaseHz = doubleArrayOf(58.0, 114.0, 74.0, 54.0)
        val beatSweepHz = doubleArrayOf(56.0, 38.0, 44.0, 48.0)
        val beatDecay = floatArrayOf(7.2f, 18.0f, 10.5f, 6.2f)
        val beatAmp = doubleArrayOf(0.95, 0.36, 0.62, 0.78)
        val phases = DoubleArray(4)
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            var sum = 0.0
            for (b in 0 until 4) {
                val dt = t - beatTimes[b]
                if (dt >= 0f) {
                    val attack = min(1.0f, dt / 0.008f)
                    val env = attack * exp(-dt * beatDecay[b])
                    val hz = beatBaseHz[b] + beatSweepHz[b] * exp(-dt * 22.0)
                    phases[b] += (2.0 * PI * hz) / sr
                    val skin = sin(phases[b]) + 0.28 * sin(phases[b] * 1.52)
                    sum += skin * env * beatAmp[b]
                }
            }
            val v = (sum * gain * 0.44).coerceIn(-0.95, 0.95)
            pcm[i] = (v * Short.MAX_VALUE).toInt().toShort()
        }
        return pcm
    }

    private fun synthesizeChimePcm(freqHz: Float, resonance: Float): ShortArray {
        val sr = 22050
        val durSec = 1.92f
        val samples = (sr * durSec).toInt()
        val pcm = ShortArray(samples)
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            val attack = min(1.0f, t / 0.022f)
            val env = attack * exp(-t * 1.85f)
            val w = 2.0 * PI * freqHz * t
            val harmonic = sin(w) + 0.18 * sin(w * 2.0) * exp(-t * 3.4) + 0.05 * sin(w * 3.01) * exp(-t * 5.2)
            val v = (harmonic * env * resonance * 0.13).coerceIn(-0.65, 0.65)
            pcm[i] = (v * Short.MAX_VALUE).toInt().toShort()
        }
        return pcm
    }

    @Volatile private var lastOwlHootAudioAtMs: Long = 0L

    private fun birdVoiceForVariant(variant: Int): FaunaVoiceId = when (((variant % 8) + 8) % 8) {
        1 -> FaunaVoiceId.COMMON_RAVEN
        2 -> FaunaVoiceId.VARIED_THRUSH
        3, 4 -> FaunaVoiceId.SONGBIRD_TANAGER
        5 -> FaunaVoiceId.CANYON_WREN
        6 -> FaunaVoiceId.GREAT_BLUE_HERON
        7 -> FaunaVoiceId.RED_TAILED_HAWK
        else -> FaunaVoiceId.VARIED_THRUSH
    }

    fun triggerCervidOrCanidCall(isCanid: Boolean, distM: Float) {
        if (!enabled || distM > 28.0f) return
        val now = System.currentTimeMillis()
        if (now - lastAmbientAtMs < 16_000L) return
        lastAmbientAtMs = now
        audioExec.execute {
            val voice = if (isCanid) FaunaVoiceId.WOLF_COYOTE else FaunaVoiceId.ELK_CERVID
            val pcm = GroveAuthenticFaunaAudioBank.resolvePcm22k(
                GroveSimulationHub.simulation.hostContextRef,
                voice,
                distanceM = distM.coerceAtLeast(2.0f),
            )
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.FAUNA, true, pcm.size)
            playBuffer(pcm)
        }
    }

    /** Spatial Barred Owl ("Who cooks for you?") or Barn Owl call tied to live tree perch using authentic field recordings. */
    fun triggerBarredOwlHoot(distM: Float, treeX: Float, treeY: Float, treeZ: Float, isBarnOwl: Boolean = false) {
        if (!enabled || distM > 26.0f) return
        val now = System.currentTimeMillis()
        if (now - lastOwlHootAudioAtMs < 22_000L) return
        lastOwlHootAudioAtMs = now
        GroveWalkableStairsAndPerchedOwl.lastOwlCallTreeX = treeX
        GroveWalkableStairsAndPerchedOwl.lastOwlCallTreeY = treeY
        GroveWalkableStairsAndPerchedOwl.lastOwlCallTreeZ = treeZ
        GroveWalkableStairsAndPerchedOwl.lastOwlHootAtMs = now
        audioExec.execute {
            val voice = if (isBarnOwl) FaunaVoiceId.BARN_OWL else FaunaVoiceId.BARRED_OWL
            val pcm = GroveAuthenticFaunaAudioBank.resolvePcm22k(
                GroveSimulationHub.simulation.hostContextRef,
                voice,
                distanceM = distM.coerceAtLeast(1.5f),
            )
            GroveSelfObserverBridge.notifyGlobalAudioAttempt(SoundscapeChannel.ECOLOGY, true, pcm.size)
            playBuffer(pcm)
        }
    }

    private fun synthesizeBarredOwlHootPcm(isBarnOwl: Boolean, atten: Float): ShortArray {
        val sr = 22050
        val durSec = if (isBarnOwl) 0.72f else 2.25f
        val samples = (sr * durSec).toInt()
        val pcm = ShortArray(samples)
        var phase = 0.0
        if (isBarnOwl) {
            var rng = 41923
            for (i in 0 until samples) {
                val t = i.toFloat() / sr
                rng = rng * 1103515245 + 12345
                val n = ((rng shr 16) and 0x7FFF) / 16384.0 - 1.0
                val env = sin((t / durSec) * PI).coerceIn(0.0, 1.0)
                phase += 2.0 * PI * (2450.0 - 420.0 * t) / sr
                val v = (0.45 * sin(phase) + 0.55 * n) * env * atten * 0.28 * SimProceduralSoundEngine.sanctuaryMasterVolumeScale
                pcm[i] = (v.coerceIn(-0.75, 0.75) * Short.MAX_VALUE).toInt().toShort()
            }
            return pcm
        }
        // Classic 8-hoot Barred Owl phrase: "Who-cooks-for-you, who-cooks-for-you-all?"
        val onset = floatArrayOf(0.05f, 0.26f, 0.44f, 0.64f, 1.02f, 1.24f, 1.42f, 1.62f)
        val dur = floatArrayOf(0.16f, 0.14f, 0.14f, 0.24f, 0.16f, 0.14f, 0.14f, 0.44f)
        val f0 = doubleArrayOf(530.0, 560.0, 540.0, 480.0, 520.0, 550.0, 530.0, 465.0)
        for (i in 0 until samples) {
            val t = i.toFloat() / sr
            var env = 0.0
            var hz = 490.0
            for (k in onset.indices) {
                val dt = t - onset[k]
                if (dt in 0f..dur[k]) {
                    val u = dt / dur[k]
                    env = sin(u * PI).coerceIn(0.0, 1.0) * (if (k == 7) (1.0 - 0.35 * u) else 1.0)
                    hz = f0[k] * (if (k == 3 || k == 7) (1.0 - 0.24 * u) else (1.0 - 0.05 * u))
                }
            }
            phase += (2.0 * PI * hz) / sr
            val wave = sin(phase) + 0.14 * sin(phase * 2.0)
            val v = (wave * env * atten * 0.34 * SimProceduralSoundEngine.sanctuaryMasterVolumeScale).coerceIn(-0.80, 0.80)
            pcm[i] = (v * Short.MAX_VALUE).toInt().toShort()
        }
        return pcm
    }

    private fun playBuffer(pcm: ShortArray) {
        if (!isAudibleInForeground() || pcm.isEmpty()) return
        // Enqueue into persistent polyphonic mixer — zero 310ms mid-note cutoffs and zero AudioTrack handle churn!
        SimProceduralSoundEngine.enqueueOneShotPcm(pcm, gain = 0.85f)
    }
}

/**
 * Persistent Zero-Cutout Procedural Soundscape & One-Shot Mixer (`SimProceduralSoundEngine`)
 * shared across all Senvia 3D Simulated Environments:
 *   - `FLIGHT`: Jet turbine N1 compressor whine, turbofan/afterburner roar, aerodynamic wind & cloud rush,
 *               plus Fox-2 missile ignite, IR flare pop, and cannon bursts.
 *   - `DRIVING`: 6-cylinder GT harmonic engine note (`850..7800 RPM`), gear-shift transient, tire scrub squeal,
 *                and off-track/kerb rumble.
 *   - `UNDERSEA`: Deep ocean hydrophone current resonance, water bubble percolation, electric thruster hum,
 *                 active `1320 Hz` Sonar Ping + delayed shipwreck hull echo chime, and Octopus Ink-Jet whoosh.
 *   - `SPACE_ISS` / `SPACE_ASTEROID`: Spacecraft gyro & cabin avionics hum, cold-gas RCS thruster puffs,
 *                 PMA-2 hard-dock capture latch thud, dual-chirp Photon Cannon bolts, and Asteroid shatter boom.
 */
object SimProceduralSoundEngine {
    enum class SimEnvKind {
        NONE,
        FLIGHT,
        DRIVING,
        UNDERSEA,
        SPACE_ISS,
        SPACE_ASTEROID,
        SANCTUARY_NATURE,
    }

    private const val SR = 22050
    private const val BLOCK = 368 // ~16.7 ms low-latency streaming block

    @Volatile var simAudioEnabled: Boolean = true
    @Volatile var gameMasterVolumeScale: Float = 0.42f
    @Volatile var sanctuaryMasterVolumeScale: Float = 0.62f

    @Volatile private var activeEnv: SimEnvKind = SimEnvKind.NONE
    @Volatile private var lastHeartbeatUptimeMs: Long = 0L

    // Smoothed physical telemetry targets (0..1 normalized)
    @Volatile private var tgtPrimary01: Float = 0f   // Throttle / normalized RPM / Sub thrust / RCS / Wind
    @Volatile private var tgtSecondary01: Float = 0f // Airspeed / Lateral slip / Depth current / Water+Rain
    @Volatile private var tgtTertiary01: Float = 0f  // Afterburner / OffTrack / Vent / Docked / Daylight
    @Volatile private var tgtQuaternary01: Float = 0f // Biome acoustic palette signature

    private class OneShotVoice {
        @Volatile var buffer: ShortArray? = null
        var cursor: Int = 0
        var gain: Float = 1.0f
    }

    private val voicePool = Array(10) { OneShotVoice() }
    private var voiceRoundRobin = 0
    private val mixerRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var mixerThread: Thread? = null
    private var lastDrivingGear: Int = 2

    fun toggleSimAudio(): Boolean {
        simAudioEnabled = !simAudioEnabled
        if (!simAudioEnabled) {
            activeEnv = SimEnvKind.NONE
        }
        return simAudioEnabled
    }

    fun soundChipLabel(): String = if (simAudioEnabled) "🔊 Sound: ON" else "🔇 Sound: OFF"

    fun notifySimDetached(env: SimEnvKind) {
        if (activeEnv == env) {
            activeEnv = SimEnvKind.NONE
        }
    }

    fun enqueueOneShotPcm(pcm: ShortArray, gain: Float = 0.85f) {
        if (pcm.isEmpty()) return
        ensureMixerRunning()
        synchronized(voicePool) {
            val slot = voicePool.firstOrNull { it.buffer == null } ?: voicePool[voiceRoundRobin % voicePool.size]
            voiceRoundRobin = (voiceRoundRobin + 1) % voicePool.size
            slot.cursor = 0
            slot.gain = gain.coerceIn(0.05f, 1.4f)
            slot.buffer = pcm
        }
    }

    fun updateFlightTelemetry(throttle01: Float, airspeedMps: Float, cloudOrAoA01: Float) {
        if (!simAudioEnabled) return
        activeEnv = SimEnvKind.FLIGHT
        lastHeartbeatUptimeMs = android.os.SystemClock.uptimeMillis()
        tgtPrimary01 = throttle01.coerceIn(0f, 1f)
        tgtSecondary01 = (airspeedMps / 260f).coerceIn(0f, 1f)
        tgtTertiary01 = cloudOrAoA01.coerceIn(0f, 1f)
        ensureMixerRunning()
    }

    fun updateDrivingTelemetry(rpm: Int, gear: Int, lateralSlip01: Float, curbOrOffTrack01: Float) {
        if (!simAudioEnabled) return
        activeEnv = SimEnvKind.DRIVING
        lastHeartbeatUptimeMs = android.os.SystemClock.uptimeMillis()
        tgtPrimary01 = ((rpm - 800f) / 7000f).coerceIn(0.02f, 1f)
        tgtSecondary01 = lateralSlip01.coerceIn(0f, 1f)
        tgtTertiary01 = curbOrOffTrack01.coerceIn(0f, 1f)
        if (gear != lastDrivingGear) {
            lastDrivingGear = gear
            triggerGearShiftBlip(upShift = gear > lastDrivingGear)
        }
        ensureMixerRunning()
    }

    fun updateUnderseaTelemetry(thrust01: Float, speedMps: Float, depthMeters: Float) {
        if (!simAudioEnabled) return
        activeEnv = SimEnvKind.UNDERSEA
        lastHeartbeatUptimeMs = android.os.SystemClock.uptimeMillis()
        tgtPrimary01 = (abs(thrust01) * 0.7f + (speedMps / 5.5f) * 0.3f).coerceIn(0f, 1f)
        tgtSecondary01 = (abs(depthMeters) / 38f).coerceIn(0.15f, 1f)
        tgtTertiary01 = (speedMps / 4.5f).coerceIn(0f, 1f)
        ensureMixerRunning()
    }

    fun updateSpaceTelemetry(isAsteroidRace: Boolean, rcsPlume01: Float, speedNorm01: Float, boostActive: Boolean) {
        if (!simAudioEnabled) return
        activeEnv = if (isAsteroidRace) SimEnvKind.SPACE_ASTEROID else SimEnvKind.SPACE_ISS
        lastHeartbeatUptimeMs = android.os.SystemClock.uptimeMillis()
        tgtPrimary01 = rcsPlume01.coerceIn(0f, 1f)
        tgtSecondary01 = speedNorm01.coerceIn(0f, 1f)
        tgtTertiary01 = if (boostActive) 1f else 0f
        ensureMixerRunning()
    }

    fun updateSanctuaryNatureTelemetry(wind01: Float, waterRain01: Float, daylight01: Float, biomeStyle01: Float) {
        if (!simAudioEnabled || !GroveSoundSynthesizer.isAudibleInForeground()) {
            if (activeEnv == SimEnvKind.SANCTUARY_NATURE) activeEnv = SimEnvKind.NONE
            return
        }
        activeEnv = SimEnvKind.SANCTUARY_NATURE
        lastHeartbeatUptimeMs = android.os.SystemClock.uptimeMillis()
        tgtPrimary01 = wind01.coerceIn(0f, 1f)
        tgtSecondary01 = waterRain01.coerceIn(0f, 1f)
        tgtTertiary01 = daylight01.coerceIn(0f, 1f)
        tgtQuaternary01 = biomeStyle01.coerceIn(0f, 1f)
        ensureMixerRunning()
    }

    // --- Synthesized One-Shot Physical FX ---

    fun triggerSonarPingAndEcho() {
        if (!simAudioEnabled) return
        val durSec = 1.45f
        val n = (SR * durSec).toInt()
        val pcm = ShortArray(n)
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            // Primary 1320 Hz crystalline sonar ping + 1.02s delayed 1312 Hz hull reflection echo
            val env1 = if (t < 0.006f) (t / 0.006f) else exp(-t * 5.8f)
            val ping1 = sin(2.0 * PI * 1320.0 * t) * 0.78 + sin(2.0 * PI * 2640.0 * t) * 0.22
            var sig = ping1 * env1 * 0.42
            if (t > 0.96f) {
                val te = t - 0.96f
                val env2 = (if (te < 0.010f) (te / 0.010f) else exp(-te * 4.6f))
                val echo = sin(2.0 * PI * 1308.0 * te) * 0.85 + sin(2.0 * PI * 1962.0 * te) * 0.15
                sig += echo * env2 * 0.19
            }
            pcm[i] = (sig.coerceIn(-0.92, 0.92) * 32760.0).toInt().toShort()
        }
        enqueueOneShotPcm(pcm, 0.90f)
    }

    fun triggerInkEscapeWhoosh() {
        if (!simAudioEnabled) return
        val n = (SR * 0.62f).toInt()
        val pcm = ShortArray(n)
        var lp = 0f
        var rng = 0x51A7
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            rng = (rng * 1103515245 + 12345) and 0x7FFFFFFF
            val wn = ((rng and 0xFFFF) / 32768f) - 1f
            val cut = (0.06f + 0.24f * exp(-t * 4.2f)).coerceIn(0.03f, 0.4f)
            lp += cut * (wn - lp)
            val bubble = sin(2.0 * PI * (110.0 + 75.0 * sin(t * 26.0)) * t).toFloat() * 0.28f
            val env = min(1f, t / 0.025f) * exp(-t * 3.8f)
            pcm[i] = (((lp * 0.85f + bubble) * env * 0.55f).coerceIn(-0.9f, 0.9f) * 32760f).toInt().toShort()
        }
        enqueueOneShotPcm(pcm, 0.88f)
    }

    fun triggerFox2MissileLaunch() {
        if (!simAudioEnabled) return
        val n = (SR * 0.78f).toInt()
        val pcm = ShortArray(n)
        var lp = 0f
        var rng = 0x2F91
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            rng = (rng * 1103515245 + 12345) and 0x7FFFFFFF
            val wn = ((rng and 0xFFFF) / 32768f) - 1f
            lp += 0.28f * (wn - lp)
            val seekerTone = if (t < 0.11f) sin(2.0 * PI * 1850.0 * t).toFloat() * 0.35f else 0f
            val motorIgnite = (wn * 0.55f + lp * 0.65f) * min(1f, t / 0.03f) * exp(-t * 2.9f)
            pcm[i] = (((seekerTone + motorIgnite) * 0.52f).coerceIn(-0.92f, 0.92f) * 32760f).toInt().toShort()
        }
        enqueueOneShotPcm(pcm, 0.85f)
    }

    fun triggerIrFlarePop() {
        if (!simAudioEnabled) return
        val n = (SR * 0.28f).toInt()
        val pcm = ShortArray(n)
        var phase = 0.0
        var rng = 0x71C3
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            rng = (rng * 1103515245 + 12345) and 0x7FFFFFFF
            val wn = ((rng and 0xFFFF) / 32768f) - 1f
            val f = 220.0 + 480.0 * exp(-t * 24.0)
            phase += (2.0 * PI * f) / SR
            val pop = (sin(phase).toFloat() * 0.65f + wn * 0.45f) * exp(-t * 14.0f)
            pcm[i] = ((pop * 0.50f).coerceIn(-0.9f, 0.9f) * 32760f).toInt().toShort()
        }
        enqueueOneShotPcm(pcm, 0.80f)
    }

    fun triggerPhotonLaserBolt() {
        if (!simAudioEnabled) return
        val n = (SR * 0.19f).toInt()
        val pcm = ShortArray(n)
        var ph = 0.0
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            val f = 1480.0 * exp(-t * 11.5) + 210.0
            ph += (2.0 * PI * f) / SR
            val env = min(1f, t / 0.004f) * exp(-t * 13.0f)
            val s = (sin(ph) * 0.72 + sin(ph * 2.02) * 0.28).toFloat() * env * 0.36f
            pcm[i] = (s.coerceIn(-0.9f, 0.9f) * 32760f).toInt().toShort()
        }
        enqueueOneShotPcm(pcm, 0.78f)
    }

    const val DEFAULT_EXPLOSION_MAX_RANGE_M: Float = 560.0f

    fun triggerAsteroidExplosionBoom() {
        triggerExplosionBoomAtDistance(0f, DEFAULT_EXPLOSION_MAX_RANGE_M)
    }

    fun triggerExplosionBoomAtDistance(
        distanceMeters: Float,
        maxRangeMeters: Float = DEFAULT_EXPLOSION_MAX_RANGE_M,
    ) {
        if (!simAudioEnabled) return
        val maxRange = maxRangeMeters.coerceAtLeast(1.0f)
        val dist = distanceMeters.coerceAtLeast(0.0f)
        if (dist >= maxRange) return
        val prox = (1.0f - (dist / maxRange)).coerceIn(0.0f, 1.0f)
        val distGain = (0.92f * prox * (0.35f + 0.65f * prox)).coerceIn(0.0f, 0.92f)
        if (distGain < 0.015f) return
        // Atmospheric acoustic low-pass absorption attenuates high crackle faster than sub-bass rumble with range
        val hfCarry = (0.28f + 0.72f * prox).coerceIn(0.28f, 1.0f)
        val n = (SR * 0.86f).toInt()
        val pcm = ShortArray(n)
        var ph = 0.0
        var lp = 0f
        var rng = 0x4A3B
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            rng = (rng * 1103515245 + 12345) and 0x7FFFFFFF
            val wn = ((rng and 0xFFFF) / 32768f) - 1f
            lp += (0.04f + 0.18f * hfCarry * exp(-t * 5.5f)) * (wn - lp)
            val subHz = 46.0 + 115.0 * exp(-t * 9.0)
            ph += (2.0 * PI * subHz) / SR
            val crackle = if ((i % 97) < 12) wn * exp(-t * 4.5f) * (0.28f * hfCarry) else 0f
            val boom = (sin(ph).toFloat() * 0.72f + lp * 0.75f + crackle) * min(1f, t / 0.008f) * exp(-t * 3.4f)
            pcm[i] = ((boom * 0.62f).coerceIn(-0.95f, 0.95f) * 32760f).toInt().toShort()
        }
        enqueueOneShotPcm(pcm, distGain)
    }

    fun triggerHardDockLatchClunk() {
        if (!simAudioEnabled) return
        val n = (SR * 0.48f).toInt()
        val pcm = ShortArray(n)
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            val clunk1 = sin(2.0 * PI * 92.0 * t) * exp(-t * 16.0)
            val latch2 = if (t > 0.12f) sin(2.0 * PI * 168.0 * (t - 0.12f)) * exp(-(t - 0.12f) * 18.0) * 0.75 else 0.0
            val chime3 = if (t > 0.18f) sin(2.0 * PI * 880.0 * (t - 0.18f)) * exp(-(t - 0.18f) * 8.0) * 0.28 else 0.0
            val v = ((clunk1 + latch2 + chime3) * 0.52).coerceIn(-0.92, 0.92)
            pcm[i] = (v * 32760.0).toInt().toShort()
        }
        enqueueOneShotPcm(pcm, 0.88f)
    }

    fun triggerLightningThunderBoom(distanceMeters: Float = 180f) {
        if (!simAudioEnabled || !GroveSoundSynthesizer.isAudibleInForeground()) return
        val dist = distanceMeters.coerceIn(30f, 1200f)
        val prox = (1.0f - (dist / 1400f)).coerceIn(0.28f, 1.0f)
        val n = (SR * 2.15f).toInt()
        val pcm = ShortArray(n)
        var phSub = 0.0
        var lp = 0f
        var lp2 = 0f
        var rng = (0x51A9F3 xor (dist.toInt() * 31))
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            rng = (rng * 1103515245 + 12345) and 0x7FFFFFFF
            val wn = ((rng and 0xFFFF) / 32768f) - 1f
            lp += (0.025f + 0.14f * prox * exp(-t * 3.8f)) * (wn - lp)
            lp2 += 0.012f * (lp - lp2)
            val subHz = 34.0 + 48.0 * exp(-t * 2.4)
            phSub += (2.0 * PI * subHz) / SR
            val crack = if (t < 0.24f) wn * exp(-t * 14f) * (0.42f * prox) else 0f
            val echoRoll = (0.72f + 0.28f * sin(t * 7.8f + sin(t * 2.1f)))
            val env = min(1f, t / 0.025f) * exp(-t * 1.15f)
            val sample = (sin(phSub).toFloat() * 0.38f + lp * 0.56f + lp2 * 0.52f + crack) * echoRoll * env
            pcm[i] = ((sample * 0.56f).coerceIn(-0.92f, 0.92f) * 32760f).toInt().toShort()
        }
        enqueueOneShotPcm(pcm, (0.76f * prox).coerceIn(0.25f, 0.78f))
    }

    private fun triggerGearShiftBlip(upShift: Boolean) {
        val n = (SR * 0.11f).toInt()
        val pcm = ShortArray(n)
        val f0 = if (upShift) 240.0 else 320.0
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            val env = sin(PI * (t / 0.11f).coerceIn(0f, 1f)).toFloat()
            val v = sin(2.0 * PI * f0 * t).toFloat() * env * 0.16f
            pcm[i] = (v * 32760f).toInt().toShort()
        }
        enqueueOneShotPcm(pcm, 0.46f)
    }

    private fun ensureMixerRunning() {
        val cur = mixerThread
        if (mixerRunning.get() && cur != null && cur.isAlive) return
        if (!mixerRunning.compareAndSet(false, true)) return
        mixerThread = Thread({ runPersistentAudioMixer() }, "senvia-sim-soundscape").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 2
            start()
        }
    }

    private fun runPersistentAudioMixer() {
        val oemBlocks = SenviaHardwareProfileManager.recommendedAudioBufferBlocks()
        val minBytes = AudioTrack.getMinBufferSize(
            SR,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(BLOCK * oemBlocks)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SR)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()
        if (track == null) {
            mixerRunning.set(false)
            return
        }

        val blockPcm = ShortArray(BLOCK)
        var masterGain = 0f
        var smP = 0f
        var smS = 0f
        var smT = 0f
        var smQ = 0f
        var ph1 = 0.0
        var ph2 = 0.0
        var ph3 = 0.0
        var noiseLp1 = 0f
        var noiseLp2 = 0f
        var lfsr = 0x6D2Bu
        var idleSilentBlocks = 0

        runCatching { track.play() }
        while (mixerRunning.get()) {
            val nowMs = android.os.SystemClock.uptimeMillis()
            val envNow = if (!simAudioEnabled || (nowMs - lastHeartbeatUptimeMs) > 420L) {
                SimEnvKind.NONE
            } else {
                activeEnv
            }
            val targetMaster = if (envNow == SimEnvKind.NONE) 0f else 1f
            var anyOneShot = false
            synchronized(voicePool) {
                for (v in voicePool) {
                    if (v.buffer != null) {
                        anyOneShot = true
                        break
                    }
                }
            }

            if (envNow == SimEnvKind.NONE && masterGain < 0.001f && !anyOneShot) {
                idleSilentBlocks++
                if (idleSilentBlocks > 180) {
                    // Enter clean zero-CPU standby after ~3 seconds of complete silence; auto-restarts on next frame/sound
                    break
                }
                java.util.Arrays.fill(blockPcm, 0.toShort())
                if (track.write(blockPcm, 0, BLOCK) < 0) break
                continue
            }
            idleSilentBlocks = 0

            for (i in 0 until BLOCK) {
                masterGain += (targetMaster - masterGain) * 0.0045f
                smP += (tgtPrimary01 - smP) * 0.0035f
                smS += (tgtSecondary01 - smS) * 0.0035f
                smT += (tgtTertiary01 - smT) * 0.0035f
                smQ += (tgtQuaternary01 - smQ) * 0.0035f

                val bit = lfsr and 1u
                lfsr = lfsr shr 1
                if (bit != 0u) lfsr = lfsr xor 0xB400u
                val wn = ((lfsr.toInt() and 0xFFFF) / 32768f) - 1f

                var envSample = 0f
                if (masterGain > 0.0008f) {
                    envSample = when (envNow) {
                        SimEnvKind.FLIGHT -> {
                            // N1 turbine compressor whine + low jet roar + aerodynamic airspeed/cloud rush
                            val n1Hz = 250.0 + smP * 780.0
                            ph1 += n1Hz / SR; if (ph1 >= 1.0) ph1 -= 1.0
                            ph2 += (n1Hz * 1.498) / SR; if (ph2 >= 1.0) ph2 -= 1.0
                            val whine = (sin(2.0 * PI * ph1) * 0.055 + sin(2.0 * PI * ph2) * 0.024).toFloat() * (0.35f + 0.65f * smP)
                            noiseLp1 += (0.045f + smP * 0.11f) * (wn - noiseLp1)
                            noiseLp2 += (0.14f + smS * 0.22f) * (wn - noiseLp2)
                            val jetRoar = noiseLp1 * (0.09f + 0.16f * smP + (if (smP > 0.86f) 0.08f else 0f))
                            val aeroWind = (noiseLp2 - noiseLp1) * (0.04f + 0.12f * smS + 0.06f * smT)
                            (whine + jetRoar + aeroWind) * 0.68f
                        }
                        SimEnvKind.DRIVING -> {
                            // 6-cylinder GT Firing Frequency (3 pulses/rev -> 42 Hz idle .. 390 Hz redline) + harmonics + tire scrub
                            val rpmHz = 42.0 + smP * 320.0
                            ph1 += rpmHz / SR; if (ph1 >= 1.0) ph1 -= 1.0
                            ph2 += (rpmHz * 2.0) / SR; if (ph2 >= 1.0) ph2 -= 1.0
                            ph3 += (rpmHz * 0.5) / SR; if (ph3 >= 1.0) ph3 -= 1.0
                            val saw = (ph1 * 2.0 - 1.0).toFloat()
                            val gtNote = (sin(2.0 * PI * ph1).toFloat() * 0.52f +
                                sin(2.0 * PI * ph2).toFloat() * 0.26f +
                                sin(2.0 * PI * ph3).toFloat() * 0.22f +
                                saw * 0.18f)
                            noiseLp1 += (0.08f + smP * 0.18f) * (gtNote - noiseLp1)
                            var carSig = noiseLp1 * (0.13f + 0.12f * smP)
                            if (smS > 0.28f) {
                                // High-G tire scrub squeal
                                val squealHz = 780.0 + smS * 340.0
                                noiseLp2 += 0.24f * (wn - noiseLp2)
                                carSig += (sin(2.0 * PI * ph2 * 5.2).toFloat() * 0.4f + noiseLp2 * 0.6f) * (smS - 0.28f) * 0.14f
                            }
                            if (smT > 0.08f) {
                                // FIA rumble kerb / gravel vibration
                                carSig += sin(2.0 * PI * ph3 * 0.75).toFloat() * smT * 0.11f
                            }
                            carSig * 0.68f
                        }
                        SimEnvKind.UNDERSEA -> {
                            // Deep hydrophone ocean current + electric submersible propeller hum + gentle bubble percolation
                            noiseLp1 += 0.018f * (wn - noiseLp1)
                            val propHz = 58.0 + smP * 92.0
                            ph1 += propHz / SR; if (ph1 >= 1.0) ph1 -= 1.0
                            ph2 += 0.65 / SR; if (ph2 >= 1.0) ph2 -= 1.0
                            val propHum = (sin(2.0 * PI * ph1).toFloat() * 0.7f + sin(4.0 * PI * ph1).toFloat() * 0.3f) * (0.025f + 0.085f * smP)
                            val swell = (0.65f + 0.35f * sin(2.0 * PI * ph2).toFloat())
                            val deepCurrent = noiseLp1 * (0.11f + 0.08f * smS) * swell
                            propHum + deepCurrent
                        }
                        SimEnvKind.SPACE_ISS, SimEnvKind.SPACE_ASTEROID -> {
                            // Pressurized cabin reaction-wheel gyro hum + cold-gas RCS thruster hiss + warp drive thrum
                            val gyroHz = if (envNow == SimEnvKind.SPACE_ASTEROID) (74.0 + smS * 86.0) else 64.0
                            ph1 += gyroHz / SR; if (ph1 >= 1.0) ph1 -= 1.0
                            ph2 += (gyroHz * 1.5) / SR; if (ph2 >= 1.0) ph2 -= 1.0
                            val cabinHum = (sin(2.0 * PI * ph1).toFloat() * 0.035f + sin(2.0 * PI * ph2).toFloat() * 0.018f) *
                                (if (smT > 0.5f) 1.55f else 1.0f)
                            noiseLp1 += 0.34f * (wn - noiseLp1)
                            val rcsHiss = (wn - noiseLp1) * (smP * 0.095f + (if (smT > 0.5f) 0.045f else 0f))
                            cabinHum + rcsHiss
                        }
                        SimEnvKind.SANCTUARY_NATURE -> {
                            // Biome-adaptive organic nature soundscape: canopy breeze, brook/surf swell, desert canyon sigh & dusk crickets
                            ph1 += (0.14 + smQ * 0.08) / SR; if (ph1 >= 1.0) ph1 -= 1.0
                            ph2 += (0.21 + smP * 0.16) / SR; if (ph2 >= 1.0) ph2 -= 1.0
                            val swell = (0.58f + 0.42f * sin(2.0 * PI * ph1).toFloat())
                            val breezeLfo = (0.62f + 0.38f * sin(2.0 * PI * ph2).toFloat())
                            val isDesert = smQ > 0.88f
                            val isCoast = smQ in 0.30f..0.48f
                            val isJungleOrSwamp = smQ in 0.66f..0.87f
                            noiseLp1 += (if (isDesert) 0.024f else 0.055f + smP * 0.05f) * (wn - noiseLp1)
                            noiseLp2 += (0.12f + smS * 0.14f) * (wn - noiseLp2)
                            val canopyWind = noiseLp1 * (0.09f + 0.13f * smP) * breezeLfo
                            val waterBed = if (isCoast) {
                                // Slow ocean surf roll + sand wash
                                noiseLp2 * (0.08f + 0.14f * swell)
                            } else if (isDesert) {
                                // Subtle warm canyon air shimmer without water brook
                                ph3 += 182.0 / SR; if (ph3 >= 1.0) ph3 -= 1.0
                                sin(2.0 * PI * ph3).toFloat() * 0.012f * breezeLfo
                            } else {
                                // Babbling forest stream / rain leaf patter
                                (noiseLp2 - noiseLp1) * (0.04f + 0.13f * smS) * swell
                            }
                            // Gentle occasional twilight insect shimmer (NEVER a continuous shrill swamp bird loop!)
                            val cricketChorus = if (!isDesert && !isJungleOrSwamp && smT < 0.36f) {
                                ph3 += (2450.0 + 180.0 * sin(2.0 * PI * ph2)) / SR
                                if (ph3 >= 1.0) ph3 -= 1.0
                                val gate = if (sin(2.0 * PI * ph1 * 0.35) > 0.72) 1f else 0f
                                val pulse = ((sin(2.0 * PI * ph2 * 6.0).toFloat()).coerceAtLeast(0f)) * gate
                                sin(2.0 * PI * ph3).toFloat() * 0.008f * pulse
                            } else {
                                0f
                            }
                            (canopyWind + waterBed + cricketChorus) * 0.72f
                        }
                        SimEnvKind.NONE -> 0f
                    } * masterGain
                }

                // Mix active polyphonic one-shot buffers (Grove nature sounds + Sim weapon/sonar/explosion FX)
                var shotSum = 0f
                if (anyOneShot) {
                    synchronized(voicePool) {
                        for (v in voicePool) {
                            val buf = v.buffer ?: continue
                            val idx = v.cursor
                            if (idx < buf.size) {
                                // Smooth 64-sample tail de-click fade at end of every buffer
                                val rem = buf.size - idx
                                val tailFade = if (rem < 64) (rem / 64f) else 1f
                                shotSum += (buf[idx] / 32768f) * v.gain * tailFade
                                v.cursor = idx + 1
                            } else {
                                v.buffer = null
                            }
                        }
                    }
                }

                val activeOutGain = if (envNow == SimEnvKind.SANCTUARY_NATURE ||
                    (envNow == SimEnvKind.NONE && GroveSoundSynthesizer.isAudibleInForeground())
                ) {
                    sanctuaryMasterVolumeScale
                } else {
                    gameMasterVolumeScale
                }
                val mix = (envSample + shotSum) * activeOutGain
                // Soft rational limiter preventing any clipping distortion
                val xLim = mix.coerceIn(-2.5f, 2.5f)
                val x2 = xLim * xLim
                val outNorm = (xLim * (27f + x2)) / (27f + 9f * x2)
                blockPcm[i] = (outNorm.coerceIn(-0.96f, 0.96f) * 32760f).toInt().toShort()
            }

            if (track.write(blockPcm, 0, BLOCK) < 0) break
        }
        mixerRunning.set(false)
        runCatching {
            track.stop()
            track.release()
        }
    }
}

/**
 * Sanctuary Grove Coupled 4-Solver Coordinator:
 * Orchestrates the 4 decoupled solvers strictly across the shared GroveFieldRegistry:
 *   PhysicsSolver -> ThermoFluidSolver (AirThermoSolver) -> FractalGrowthSolver -> EcologySolver
 * closing the physical feedback loop:
 *   environment -> growth G(x,t) -> geometry (porous LAD + tap-root uptake) -> environment
 * while auditing EnvironmentalEnergyLedger (E_error = E_in - E_out - dE_stored).
 */
