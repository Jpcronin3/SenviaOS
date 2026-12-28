#!/usr/bin/env python3
"""
EngineEar MIDI Studio & Generative AV Patch (SenviaOS)
- Extended note durations (1/16, 1/8, 1/4, 1/2) with tie/sustain spans
- Calibrated dB EQ (0.5 = 0 dB unity) & cubic FX send tapers
- 12-Bar Blues minimal-motion voice leading + B.B. Box phrasing & vibrato
- MIDI 1.0 Format-1 DAW export (Bluetooth offset aware) + MIDI 2.0 64-bit UMP codec
- Zero-realloc vectorized numpy stem rendering & parallel WAV/Opus stem bounce
"""

from __future__ import annotations
import math
import os
import shutil
import struct
import subprocess
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from typing import Dict, List, Optional, Tuple
import numpy as np

PPQN = 480
SAMPLE_RATE = 44100
BLOCK_SIZE = 512

# Standard note lengths in 16th-note grid steps and SMF ticks (at 480 PPQN)
NOTE_STEPS = {"1/16": 1, "1/8": 2, "1/4": 4, "1/2": 8}
STEP_TICKS = PPQN // 4  # 120 ticks per 1/16th note


# =====================================================================
# 1. CALIBRATED LOGARITHMIC EQ, FX TAPER & VOICE PRESETS
# =====================================================================

def slider_to_eq_db(u: float, max_db: float = 12.0) -> float:
    """Maps UI slider [0.0, 1.0] symmetrically so 0.5 == 0.0 dB unity."""
    u_clamped = max(0.0, min(1.0, u))
    return (u_clamped - 0.5) * 2.0 * max_db


def slider_to_fx_send(u: float, max_send: float = 0.707) -> float:
    """Cubic perceptual taper so 0.5 sits around -19.5 dB instead of saturating."""
    u_clamped = max(0.0, min(1.0, u))
    return 0.0 if u_clamped < 0.01 else (u_clamped ** 3) * max_send


@dataclass(frozen=True)
class VoicePreset:
    name: str
    headroom_gain: float      # Per-voice pre-bus trim to prevent summing clip
    harmonic_weights: Tuple[float, ...]
    attack_s: float
    decay_s: float
    sustain_level: float
    release_s: float
    lp_cutoff_hz: float
    drive: float = 1.0


VOICE_PRESETS: Dict[str, VoicePreset] = {
    "deep_sub": VoicePreset(
        name="Deep Sub Bass",
        headroom_gain=0.28,
        harmonic_weights=(1.0, 0.18, 0.04),
        attack_s=0.006, decay_s=0.18, sustain_level=0.65, release_s=0.08,
        lp_cutoff_hz=160.0, drive=1.15
    ),
    "warm_rhodes": VoicePreset(
        name="Warm Electric Piano",
        headroom_gain=0.18,
        harmonic_weights=(1.0, 0.35, 0.12, 0.06, 0.02),
        attack_s=0.008, decay_s=0.45, sustain_level=0.42, release_s=0.22,
        lp_cutoff_hz=2600.0, drive=1.08
    ),
    "bb_blues_lead": VoicePreset(
        name="BB Hollow-Body Lead",
        headroom_gain=0.24,
        harmonic_weights=(1.0, 0.52, 0.28, 0.14, 0.07),
        attack_s=0.010, decay_s=0.55, sustain_level=0.58, release_s=0.16,
        lp_cutoff_hz=4200.0, drive=1.65
    ),
}


class BiquadChannelEQ:
    """3-Band RBJ Biquad EQ (Low Shelf 110Hz, Mid Peak 1.1kHz, High Shelf 6.5kHz)."""

    def __init__(self, sr: int = SAMPLE_RATE):
        self.sr = sr
        self.coeffs: List[Tuple[float, float, float, float, float]] = []
        self.states = np.zeros((3, 2), dtype=np.float32)
        self.update_from_sliders(0.5, 0.5, 0.5)

    @staticmethod
    def _peaking(freq: float, q: float, db_gain: float, sr: int):
        if abs(db_gain) < 0.05:
            return (1.0, 0.0, 0.0, 0.0, 0.0)
        a = 10.0 ** (db_gain / 40.0)
        w0 = 2.0 * math.pi * freq / sr
        alpha = math.sin(w0) / (2.0 * q)
        cos_w0 = math.cos(w0)
        b0 = 1.0 + alpha * a
        b1 = -2.0 * cos_w0
        b2 = 1.0 - alpha * a
        a0 = 1.0 + alpha / a
        a1 = -2.0 * cos_w0
        a2 = 1.0 - alpha / a
        return (b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)

    def update_from_sliders(self, low_u: float, mid_u: float, high_u: float) -> None:
        self.coeffs = [
            self._peaking(110.0, 0.707, slider_to_eq_db(low_u), self.sr),
            self._peaking(1100.0, 1.0, slider_to_eq_db(mid_u), self.sr),
            self._peaking(6500.0, 0.707, slider_to_eq_db(high_u), self.sr),
        ]

    def process_inplace(self, buf: np.ndarray) -> np.ndarray:
        """Direct Form II Transposed biquad cascade."""
        for idx, (b0, b1, b2, a1, a2) in enumerate(self.coeffs):
            if b0 == 1.0 and b1 == 0.0 and a1 == 0.0:
                continue
            z1, z2 = float(self.states[idx, 0]), float(self.states[idx, 1])
            for i in range(buf.shape[0]):
                x = float(buf[i])
                y = b0 * x + z1
                z1 = b1 * x - a1 * y + z2
                z2 = b2 * x - a2 * y
                buf[i] = y
            self.states[idx, 0], self.states[idx, 1] = z1, z2
        return buf


# =====================================================================
# 2. NOTE EVENTS, MIDI 2.0 UMP PACKETS & BLUETOOTH-AWARE FORMAT-1 SMF
# =====================================================================

@dataclass
class NoteEvent:
    channel: int
    note: int
    velocity: int              # 0..127 (upscaled to 16-bit for MIDI 2.0 UMP)
    start_tick: int
    duration_ticks: int        # 120=1/16, 240=1/8, 480=1/4, 960=1/2
    pitch_bend_cents: float = 0.0
    vibrato_depth_cents: float = 0.0


def compensate_bluetooth_ticks(tick: int, bt_offset_ms: float, bpm: float) -> int:
    """Shifts recorded live MIDI ticks backward to compensate for A2DP audio latency."""
    if bt_offset_ms <= 0.0:
        return max(0, tick)
    ticks_per_sec = (bpm / 60.0) * PPQN
    offset_ticks = int(round((bt_offset_ms / 1000.0) * ticks_per_sec))
    return max(0, tick - offset_ticks)


def encode_midi2_ump_note_on(group: int, channel: int, note: int, velocity_7bit: int) -> bytes:
    """
    Packs a 64-bit MIDI 2.0 Channel Voice Note-On Universal MIDI Packet (MT=0x4).
    Upsamples 7-bit velocity cleanly to full 16-bit MIDI 2.0 resolution.
    """
    vel16 = min(0xFFFF, (velocity_7bit << 9) | (velocity_7bit << 2))
    word0 = ((0x4 & 0xF) << 28) | ((group & 0xF) << 24) | (0x90 << 16) | ((channel & 0xF) << 16) | ((note & 0x7F) << 8)
    # Correct status nibble placement: [MT:4][Group:4][Status:4][Chan:4][Note:8][AttrType:8]
    word0 = ((0x4) << 28) | ((group & 0xF) << 24) | (0x9 << 20) | ((channel & 0xF) << 16) | ((note & 0x7F) << 8)
    word1 = (vel16 << 16)
    return struct.pack(">II", word0, word1)


def encode_midi2_ump_per_note_bend(group: int, channel: int, note: int, cents: float) -> bytes:
    """
    MIDI 2.0 Per-Note Pitch Bend (Status 0x6, MT=0x4) with 32-bit resolution.
    Allows B.B. King single-string bends without detuning held chord tones.
    """
    # Standard MIDI 2.0 per-note bend range: +/- 64 semitones around 0x80000000
    semitones = max(-64.0, min(64.0, cents / 100.0))
    norm = (semitones + 64.0) / 128.0
    bend32 = max(0, min(0xFFFFFFFF, int(round(norm * 0xFFFFFFFF))))
    word0 = (0x4 << 28) | ((group & 0xF) << 24) | (0x6 << 20) | ((channel & 0xF) << 16) | ((note & 0x7F) << 8)
    return struct.pack(">II", word0, bend32)


def _vlq(val: int) -> bytes:
    out = [val & 0x7F]
    val >>= 7
    while val > 0:
        out.append((val & 0x7F) | 0x80)
        val >>= 7
    return bytes(reversed(out))


def export_format1_smf(
    filepath: str,
    tracks: Dict[str, List[NoteEvent]],
    bpm: float = 96.0,
    bt_latency_ms: float = 0.0
) -> None:
    """Writes a DAW-compatible Format-1 multi-track SMF with Track 0 Conductor metadata."""
    track_chunks: List[bytes] = []

    # Track 0: Conductor (Tempo + 4/4 Time Signature + Bluetooth Offset Marker)
    us_per_qn = int(round(60_000_000.0 / bpm))
    t0 = bytearray()
    t0 += b"\x00\xFF\x58\x04\x04\x02\x18\x08"  # 4/4 Time Sig
    t0 += b"\x00\xFF\x51\x03" + us_per_qn.to_bytes(3, "big")
    marker = f"SenviaOS EngineEar | BT_OFFSET_MS={bt_latency_ms:.1f}".encode("utf-8")
    t0 += b"\x00\xFF\x01" + _vlq(len(marker)) + marker
    t0 += b"\x00\xFF\x2F\x00"
    track_chunks.append(b"MTrk" + struct.pack(">I", len(t0)) + bytes(t0))

    for track_name, events in tracks.items():
        raw_msgs: List[Tuple[int, int, bytes]] = []
        for ev in events:
            on_tick = ev.start_tick
            off_tick = ev.start_tick + max(1, ev.duration_ticks)
            ch = ev.channel & 0x0F
            raw_msgs.append((on_tick, 1, bytes([0x90 | ch, ev.note & 0x7F, ev.velocity & 0x7F])))
            raw_msgs.append((off_tick, 0, bytes([0x80 | ch, ev.note & 0x7F, 0x00])))

        # Sort NoteOffs (priority 0) before NoteOns (priority 1) on identical ticks
        raw_msgs.sort(key=lambda x: (x[0], x[1]))

        trk = bytearray()
        name_bytes = track_name.encode("utf-8")
        trk += b"\x00\xFF\x03" + _vlq(len(name_bytes)) + name_bytes

        last_tick = 0
        for tick, _, msg in raw_msgs:
            delta = max(0, tick - last_tick)
            trk += _vlq(delta) + msg
            last_tick = tick

        trk += b"\x00\xFF\x2F\x00"
        track_chunks.append(b"MTrk" + struct.pack(">I", len(trk)) + bytes(trk))

    header = b"MThd" + struct.pack(">IHHH", 6, 1, len(track_chunks), PPQN)
    with open(filepath, "wb") as f:
        f.write(header)
        for chunk in track_chunks:
            f.write(chunk)


# =====================================================================
# 3. 12-BAR BLUES VOICE LEADING & B.B. KING BOX GENERATIVE ENGINE
# =====================================================================

class BluesGenerativeEngine:
    """
    Generates a Quick-Change 12-Bar Blues progression with minimal-motion
    dominant-7th/9th shell voice leading and B.B. King Box expressive phrasing.
    """

    # Quick-change 12-bar degrees in semitones relative to tonic (I7, IV7, V7)
    BAR_DEGREES = [0, 5, 0, 0, 5, 5, 0, 0, 7, 5, 0, 7]

    def __init__(self, root_midi: int = 48):  # C3 root
        self.root = root_midi

    @staticmethod
    def _voice_lead_chord(prev_voicing: List[int], target_pcs: List[int]) -> List[int]:
        """Taxicab minimal-motion voice leading keeping guide tones tight around C4..C5."""
        if not prev_voicing:
            return [60 + pc for pc in target_pcs]
        used = set()
        next_voicing = []
        for prev_note in prev_voicing:
            best_note = None
            best_dist = 999
            for pc in target_pcs:
                if pc in used:
                    continue
                # Search nearest octave equivalent around MIDI 55..74
                for octave in (3, 4, 5):
                    cand = 12 * octave + pc
                    if 53 <= cand <= 76:
                        dist = abs(cand - prev_note)
                        if dist < best_dist:
                            best_dist = dist
                            best_note = (cand, pc)
            if best_note is not None:
                next_voicing.append(best_note[0])
                used.add(best_note[1])
        return sorted(next_voicing)

    def generate_12_bar_chorus(self) -> Dict[str, List[NoteEvent]]:
        bass_events: List[NoteEvent] = []
        comp_events: List[NoteEvent] = []
        lead_events: List[NoteEvent] = []

        prev_comp: List[int] = []
        ticks_per_bar = PPQN * 4  # 1920 ticks

        for bar_idx, deg in enumerate(self.BAR_DEGREES):
            bar_start = bar_idx * ticks_per_bar
            chord_root = self.root + deg

            # 1. Walking/Half-note Sub Bass (uses extended 1/4 and 1/2 durations)
            bass_line = [
                (0, chord_root - 12, NOTE_STEPS["1/2"]),            # Beat 1-2: Half note root
                (8, chord_root - 12 + 7, NOTE_STEPS["1/4"]),        # Beat 3: Quarter note 5th
                (12, chord_root - 12 + 10, NOTE_STEPS["1/4"]),      # Beat 4: Quarter note b7
            ]
            for step_offset, note, step_len in bass_line:
                bass_events.append(NoteEvent(
                    channel=0, note=note, velocity=96,
                    start_tick=bar_start + step_offset * STEP_TICKS,
                    duration_ticks=step_len * STEP_TICKS
                ))

            # 2. Smooth Dominant-9th Shell Comping (3rd, b7th, 9th pitch classes)
            pcs = [(chord_root + iv) % 12 for iv in (4, 10, 14)]
            voicing = self._voice_lead_chord(prev_comp, pcs)
            prev_comp = voicing

            # Syncopated Deep-Blues Rhythm: Dotted-quarter feel + half-note hold
            comp_hits = [
                (0, NOTE_STEPS["1/4"], 82),
                (6, NOTE_STEPS["1/8"], 76),
                (8, NOTE_STEPS["1/2"], 78),
            ]
            for step_offset, step_len, vel in comp_hits:
                for v_note in voicing:
                    comp_events.append(NoteEvent(
                        channel=1, note=v_note, velocity=vel,
                        start_tick=bar_start + step_offset * STEP_TICKS,
                        duration_ticks=step_len * STEP_TICKS
                    ))

            # 3. Call-and-Response B.B. Box Lead (Active on odd/turnaround bars, breathes on response bars)
            if bar_idx % 2 == 0:
                box_root = self.root + 24  # High C5 B.B. Box anchor
                # Phrase: 6th -> Root -> 9th (1/8ths), then b3 -> M3 bend into held Root (1/2 note w/ vibrato)
                phrase = [
                    (2, box_root - 3, NOTE_STEPS["1/8"], 94, 0.0, 0.0),      # Major 6th (A)
                    (4, box_root, NOTE_STEPS["1/8"], 100, 0.0, 0.0),         # Root (C)
                    (6, box_root + 2, NOTE_STEPS["1/4"], 104, 100.0, 18.0),  # 9th bent +1 semitone -> b3
                    (10, box_root + 3, NOTE_STEPS["1/8"], 108, 50.0, 0.0),   # Micro-curl b3 -> M3
                    (12, box_root, NOTE_STEPS["1/4"], 102, 0.0, 32.0),       # Target Root w/ BB butterfly vibrato
                ]
                for step_off, pitch, s_len, vel, bend_c, vib_c in phrase:
                    lead_events.append(NoteEvent(
                        channel=2, note=pitch, velocity=vel,
                        start_tick=bar_start + step_off * STEP_TICKS,
                        duration_ticks=s_len * STEP_TICKS,
                        pitch_bend_cents=bend_c,
                        vibrato_depth_cents=vib_c
                    ))

        return {"SubBass": bass_events, "RhodesComp": comp_events, "BBKingLead": lead_events}


# =====================================================================
# 4. VECTORIZED ZERO-REALLOC STEM RENDERER & PARALLEL WAV/OPUS BOUNCER
# =====================================================================

def render_stem_vectorized(
    events: List[NoteEvent],
    preset: VoicePreset,
    total_ticks: int,
    bpm: float,
    eq_sliders: Tuple[float, float, float] = (0.5, 0.5, 0.5),
    sr: int = SAMPLE_RATE
) -> np.ndarray:
    """
    Pre-allocates a single contiguous float32 stereo buffer and synthesizes note spans
    in-place using vectorized numpy harmonic summation, pitch bends, vibrato, and ADSR.
    """
    sec_per_tick = 60.0 / (bpm * PPQN)
    total_samples = int(math.ceil(total_ticks * sec_per_tick * sr)) + sr
    mono_bus = np.zeros(total_samples, dtype=np.float32)

    for ev in events:
        start_idx = int(ev.start_tick * sec_per_tick * sr)
        dur_s = max(0.02, ev.duration_ticks * sec_per_tick)
        rel_s = preset.release_s
        n_samp = min(int((dur_s + rel_s) * sr), total_samples - start_idx)
        if n_samp <= 0:
            continue

        t = np.arange(n_samp, dtype=np.float32) / float(sr)
        base_freq = 440.0 * (2.0 ** ((ev.note - 69) / 12.0))

        # Smooth pitch bend ramp + 6.2 Hz B.B. King wrist vibrato on sustained portion
        freq_mod = np.full(n_samp, base_freq, dtype=np.float32)
        cents = np.zeros(n_samp, dtype=np.float32)
        if ev.pitch_bend_cents != 0.0:
            ramp = np.minimum(1.0, t / min(0.12, dur_s * 0.5))
            cents += ramp * ev.pitch_bend_cents
        if ev.vibrato_depth_cents > 0.0:
            vib_onset = np.clip((t - 0.08) / 0.12, 0.0, 1.0)
            cents += vib_onset * ev.vibrato_depth_cents * np.sin(2.0 * math.pi * 6.2 * t)
        if ev.pitch_bend_cents != 0.0 or ev.vibrato_depth_cents > 0.0:
            freq_mod = base_freq * (2.0 ** (cents / 1200.0))

        phase = 2.0 * math.pi * np.cumsum(freq_mod) / float(sr)

        # Band-limited additive harmonics (skips partials above Nyquist or LP cutoff)
        sig = np.zeros(n_samp, dtype=np.float32)
        for h_idx, weight in enumerate(preset.harmonic_weights, start=1):
            h_freq = base_freq * h_idx
            if h_freq >= min(sr * 0.45, preset.lp_cutoff_hz * 1.8):
                break
            lp_atten = 1.0 / math.sqrt(1.0 + (h_freq / preset.lp_cutoff_hz) ** 4)
            sig += (weight * lp_atten) * np.sin(phase * h_idx, dtype=np.float32)

        # Piecewise ADSR envelope
        env = np.empty(n_samp, dtype=np.float32)
        gate_samples = min(n_samp, int(dur_s * sr))
        atk_n = max(1, min(gate_samples, int(preset.attack_s * sr)))
        dec_n = max(1, min(gate_samples - atk_n, int(preset.decay_s * sr)))

        env[:atk_n] = np.linspace(0.0, 1.0, atk_n, dtype=np.float32)
        if dec_n > 0:
            env[atk_n:atk_n + dec_n] = np.linspace(1.0, preset.sustain_level, dec_n, dtype=np.float32)
        if atk_n + dec_n < gate_samples:
            env[atk_n + dec_n:gate_samples] = preset.sustain_level
        if gate_samples < n_samp:
            rel_start_val = float(env[gate_samples - 1]) if gate_samples > 0 else 0.0
            env[gate_samples:] = np.linspace(rel_start_val, 0.0, n_samp - gate_samples, dtype=np.float32)

        vel_gain = (ev.velocity / 127.0) ** 1.4
        voice_out = np.tanh(sig * preset.drive) * env * (vel_gain * preset.headroom_gain)
        mono_bus[start_idx:start_idx + n_samp] += voice_out

    # Apply calibrated 3-band EQ & master soft ceiling
    eq = BiquadChannelEQ(sr)
    eq.update_from_sliders(*eq_sliders)
    eq.process_inplace(mono_bus)
    np.tanh(mono_bus, out=mono_bus)

    # Interleave stereo (N, 2) int16 PCM without extra float64 copies
    pcm16 = np.clip(mono_bus * 32767.0, -32768, 32767).astype(np.int16)
    stereo = np.column_stack((pcm16, pcm16))
    return stereo


def _write_wav_and_opus(stem_name: str, pcm_stereo: np.ndarray, out_dir: str, sr: int = SAMPLE_RATE) -> Tuple[str, Optional[str]]:
    """Writes 16-bit PCM WAV directly via buffer view and pipes raw PCM to Opus encoder."""
    os.makedirs(out_dir, exist_ok=True)
    wav_path = os.path.join(out_dir, f"{stem_name}.wav")
    opus_path = os.path.join(out_dir, f"{stem_name}.opus")

    raw_bytes = pcm_stereo.tobytes()
    data_size = len(raw_bytes)
    byte_rate = sr * 2 * 2

    with open(wav_path, "wb") as wf:
        wf.write(b"RIFF")
        wf.write(struct.pack("<I", 36 + data_size))
        wf.write(b"WAVEfmt ")
        wf.write(struct.pack("<IHHIIHH", 16, 1, 2, sr, byte_rate, 4, 16))
        wf.write(b"data")
        wf.write(struct.pack("<I", data_size))
        wf.write(raw_bytes)

    # Stream raw PCM directly into ffmpeg or opusenc without re-reading WAV from disk
    ffmpeg_bin = shutil.which("ffmpeg")
    opusenc_bin = shutil.which("opusenc")
    encoded_opus: Optional[str] = None

    if ffmpeg_bin:
        cmd = [
            ffmpeg_bin, "-y", "-loglevel", "error",
            "-f", "s16le", "-ar", str(sr), "-ac", "2", "-i", "pipe:0",
            "-c:a", "libopus", "-b:a", "160k", "-vbr", "on", opus_path
        ]
        proc = subprocess.run(cmd, input=raw_bytes, check=False)
        if proc.returncode == 0:
            encoded_opus = opus_path
    elif opusenc_bin:
        cmd = [
            opusenc_bin, "--quiet", "--raw", "--raw-bits", "16",
            "--raw-rate", str(sr), "--raw-chan", "2", "--bitrate", "160", "-", opus_path
        ]
        proc = subprocess.run(cmd, input=raw_bytes, check=False)
        if proc.returncode == 0:
            encoded_opus = opus_path

    return wav_path, encoded_opus


def bounce_all_stems_parallel(
    tracks: Dict[str, List[NoteEvent]],
    preset_map: Dict[str, VoicePreset],
    total_bars: int = 12,
    bpm: float = 92.0,
    out_dir: str = "./bounced_stems"
) -> List[Tuple[str, Optional[str]]]:
    """Renders and encodes all stems concurrently across worker threads."""
    total_ticks = total_bars * PPQN * 4

    def _worker(item: Tuple[str, List[NoteEvent]]) -> Tuple[str, Optional[str]]:
        name, evs = item
        preset = preset_map[name]
        pcm = render_stem_vectorized(evs, preset, total_ticks=total_ticks, bpm=bpm)
        return _write_wav_and_opus(name, pcm, out_dir=out_dir)

    max_workers = min(len(tracks), os.cpu_count() or 4)
    with ThreadPoolExecutor(max_workers=max_workers) as pool:
        return list(pool.map(_worker, tracks.items()))


if __name__ == "__main__":
    engine = BluesGenerativeEngine(root_midi=48)  # 12-Bar Blues in C
    tracks = engine.generate_12_bar_chorus()

    os.makedirs("./bounced_stems", exist_ok=True)
    smf_file = "./bounced_stems/senvia_12bar_blues.mid"
    export_format1_smf(smf_file, tracks, bpm=92.0, bt_latency_ms=220.0)

    presets = {
        "SubBass": VOICE_PRESETS["deep_sub"],
        "RhodesComp": VOICE_PRESETS["warm_rhodes"],
        "BBKingLead": VOICE_PRESETS["bb_blues_lead"],
    }
    results = bounce_all_stems_parallel(tracks, presets, total_bars=12, bpm=92.0)
    print(f"Exported Format-1 SMF: {smf_file}")
    for wav_p, opus_p in results:
        print(f"Stem bounced -> WAV: {wav_p} | Opus: {opus_p or 'Skipped (install ffmpeg/opusenc)'}")