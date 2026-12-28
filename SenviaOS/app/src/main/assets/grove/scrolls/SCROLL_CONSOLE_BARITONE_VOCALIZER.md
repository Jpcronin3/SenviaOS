# SCROLL: Male Console Baritone Formant Vocalizer (`COMP_105` / `COMP_106`)

## 1. Acoustic Architecture
SenviaOS `v1.8.4` synthesizes speech offline in deterministic C11 at `48 kHz` using a co-articulated **Adult Male Baritone Cascade-Parallel Vocalizer**:
- **Glottal Source (`LF` Model)**: Asymmetric Liljencrants-Fant glottal derivative waveform (`Oq = 0.53`) centered at `102 Hz` (`78..135 Hz` adjustable) with composed declarative prosody (`+3.5%` polite initial onset, `+5.2%` stressed-syllable prominence, and crisp `-9.5%` clause-final baritone fall) and zero warbly sine vibrato.
- **17.6 cm Male Vocal Tract**: Cascaded 5-formant resonators (`F1 -> F2 -> F3 -> F4 -> F5`) paired with a `118 Hz` sub-glottal chest pole, `255 Hz` nasal murmur pole, `3060 Hz` diction ring, and parallel locus-shaped plosive bursts (`p, t, k, b, d, g`) and sibilants (`s, z, sh, zh, ch, jh, th, dh, f, v`).
- **Console Studio Housing Filter**: Tight `130 Hz` high-pass, `2.05 kHz` mid-forward presence resonator, `1.58 ms` (`76 samples @ 48 kHz`) early-reflection bezel comb, and smooth soft-clipper.

## 2. 3-Column Console Voice Modulator
`senvia_tts_compute_modulator_bars_raw` decomposes live 48 kHz speech frames (`1024` samples) into three symmetric center-outward LED bar columns rendered by `ConsoleVoiceModulatorView`:
1. **Left Column**: Low-mid chest resonance (`90..480 Hz`).
2. **Center Column**: Full-band primary vocal envelope.
3. **Right Column**: High-mid consonant diction and sibilance (`1.2..4.8 kHz`).
