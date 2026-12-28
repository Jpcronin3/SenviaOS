# POTOS Biometric Architecture Specification & SenviaOS Lineage Audit

> **Status:** Active Architectural Specification (`v1.8.4`, `versionCode = 214`)  
> **Lineage:** POTOS (October 2025 – March 2026) → SenviaOS (`com.senvia.workspace`)  
> **Primary Governance:** Local-first consent, epistemic honesty (`UNKNOWN != OPEN`), zero fabricated sensor data (`UNDETERMINED_ABSTAIN`).

---

## 1. Historical Lineage & Recovered Design Timeline

| Date | Origin Milestone | Architectural Intent |
| --- | --- | --- |
| **Oct 25, 2025** | Boot Heartbeat & *Deployment of Full-Field Invocation Visor* | The heart in the boot sequence must **pulse and synchronize** with the user as biometrics initialize, accompanied by **shimmering component glyphs** and continuous state-machine animation across a full-field visor HUD. |
| **Oct 30, 2025** | Biometrics, Custom GUIs & Light | Revisited biometric state integration, sovereign custom graphical interfaces, and the **psychological integration of adaptive light** (chromatic temperature & calm/focus luminance coupling). |
| **Dec 6, 2025** | Biometrics + HUD as OS Architecture | Explicitly framed biometrics and HUD feedback as a core operating-system loop rather than a one-shot lock-screen authentication gate. |
| **Mar 7, 2026** | Psychology, Personality & Ancient Literature | Grounded the human-facing layer in personality theory, interpersonal psychology, and foundational ancient literature / oral traditions. |

---

## 2. Cloud / Local Artifact Availability Audit (Honest Provenance)

The following storage paths were inspected locally on the development workstation and connected target:
- `/Users/Admin/Library/CloudStorage` (empty)
- `/Volumes` (`Macintosh HD`, `SENVIA_BOOT`, `Time Machine 1 (new)` — no OneDrive or Google Drive volumes mounted)
- `/Users/Admin/Documents`, `/Users/Admin/Downloads`, `/Users/Admin/Desktop`, `/Users/Admin/SenviaOS-Local`, `/Users/Admin/senvia`
- Connected Android device `ZL8328FDSP` (checked when attached; no cached `POTOS` / `Visor` PDF present under `/sdcard/Download` or `/sdcard/Documents`)

**Result:**
- Microsoft OneDrive and Google Drive are **not mounted locally**, and **`Deployment of Full-Field Invocation Visor.pdf` (created Oct 25, 2025)** is **not cached offline** in any accessible local directory. No unauthorized credential bypass or cloud scraping was attempted.
- **How to ingest later:** Drop the PDF or exported notes into `docs/archive/potos/` or `/sdcard/Senvia/Grove/Heritage/Sources/` to index them into the local Grove reader and FTS4 corpus without breaking offline sovereignty.
- **What *was* recovered inside the repository:**
  - `PotosHeritageGovernance.kt`, `PotosHeritageCatalog.kt`, `PotosHeritageDocumentReader.kt`, and `assets/docs/man/potos_heritage_covenant.7.txt` (8-state consent model where `UNKNOWN != OPEN`, separated `SOURCE` / `DERIVED` / `COMPARATIVE_INTERPRETATION` epistemic layers).
  - `SentiaUserStateAndSystemHeart.kt` (implicit algebraic heart `(x^2 + y^2 - 1)^3 - x^2*y^3 <= 0`, `pulse = max(0, sin(phase))^6`, ECG sweep, 15-state `SentiaUserStateModel`).
  - `SentiaMindTriadStatespaceAndLegend.kt` (`ENV × USER × SYS` triad state space and legend).
  - `SenviaAmbientThemeOverlayView.kt` (After Dusk firefly proximity lighting & atmospheric theme overlays).
  - `tools/generate_bootanimation.py` (AOSP 24 FPS multi-resolution `bootanimation.zip` generator).
  - `GroveCanonicalLibraryExpansion.kt` and `GrovePredicateTimelinesAndFoundations.kt` (ethics, interpersonal psychology, temperament, and ancient literature foundations).

---

## 3. Five-Layer POTOS → SenviaOS Signal & Response Pipeline

```text
[1. Human Physiological Input (Opt-In, Consent-Gated)]
    Hardware HR / Heart-Beat Sensor | Accel Micro-BCG | Tactile Pulse Tap | Honest Resting Cadence
                                      │
                                      ▼
[2. POTOS / SenviaOS Interpretation Layer]
    Consent Mode (UNKNOWN != OPEN) · Band-Pass Filtering · Kuramoto Phase Entrainment
    Coherence Estimation · Occupation / Context Framing (SentiaUserStateModel)
                                      │
             ┌────────────────────────┼────────────────────────┐
             ▼                        ▼                        ▼
      [3. HUD Layer]          [4. Light Layer]          [5. Sound Layer]
 Full-Field Invocation Visor  Psychological Adaptive     Harmonic Systole Chime
 Pulsing Synchronized Heart   Illumination & Kelvin      & Prosody Adaptation
 Shimmering Component Glyphs  Ambient Canopy Wash        (Engine Ear / TTS)
```

---

## 4. Three-Column Engineering Audit Matrix

| Subsystem | Originally Designed in POTOS (Oct 2025 – Mar 2026) | Previously Implemented in SenviaOS (≤ v1.8.4 audio) | Newly Implemented Now / Remaining Hardware Hooks |
| --- | --- | --- | --- |
| **Physiological Input** | Continuous biometric sensors & user-state signals | Accelerometer variance & touch cadence in `SentiaUserStateModel`; no cardiac/pulse entrainment input | **Added:** `PotosSignalSource` supporting `HARDWARE_HEART_SENSOR` (`Sensor.TYPE_HEART_RATE` opt-in), `ACCEL_MICRO_BCG` (stationary micro-vibration estimator), `TACTILE_PULSE_TAP` (3+ tap BPM lock), and honestly labeled `RESTING_COHERENCE_CADENCE` (`64 BPM` baseline when abstaining). *Remaining:* Camera finger-PPG red-channel analyzer & BLE chest-strap/wearable GATT adapter. |
| **Consent & Epistemic Layer** | Consent, personalization, state estimation without false certainty | `PotosHeritageGovernance` 8-state consent (`UNKNOWN != OPEN`); `UNDETERMINED_ABSTAIN` hardware walkthrough | **Added:** `PotosConsentMode` (`CONSENTED_LOCAL_SENSORS`, `TACTILE_CADENCE_ONLY`, `ABSTAIN_BASELINE_ONLY`) persisted locally in `senvia_potos_prefs`. Never fabricates live BPM when no sensor is active. |
| **Heartbeat-Synchronized Boot** | Heart in boot sequence pulses and synchronizes with user as biometrics initialize | Static hexagonal cognitive core ignition in `tools/generate_bootanimation.py`; uncoupled `SentiaPanoramicSystemHeart` on Home | **Added:** `PotosKuramotoHeartEntrainer` (`dθ_sys/dt = ω_sys + K·sin(θ_user - θ_sys)` with dicrotic double-beat), 5-stage `PotosBootStage` state machine, cold-boot 3.6s non-blocking visor ceremony (`PotosBiometricVisorOverlay.maybeRunColdBootCeremony`), Home System Heart coupling, and upgraded `tools/generate_bootanimation.py` heart + entrainment rings. |
| **Shimmering Component Glyphs & Visor HUD** | Shimmering component glyphs, continuous state-machine animation, Full-Field Invocation Visor | Static pill labels (`GROVE`, `SENTIA`, `EAR`, `GUARD`, `OBD-II`) in boot animation | **Added:** Full-screen interactive `PotosBiometricVisorOverlay` with dual phase rings, dual ECG/entrainment trace, and 6 phase-locked shimmering component glyphs (`CORE`, `SENTIA`, `EAR`, `GROVE`, `GUARD`, `VISOR`) plus continuous wave shimmer in `generate_bootanimation.py`. *Remaining:* Ingest original Oct 25 PDF once mounted locally to cross-check exact visor reticle geometry. |
| **Psychological Integration of Light** | Adaptive illumination responding to human physiological/psychological state | Theme presets (`After Dusk`, `Natural Greens`, CRT) and firefly proximity glow in `SenviaAmbientThemeOverlayView` | **Added:** `PotosPsychologicalLightProfile` mapping `(BPM, coherence, occupation, night)` to Kelvin profiles (`2200K CIRCADIAN DUSK`, `2900K CALM GROUNDING`, `4200K HARMONIC COHERENCE`, `5400K COGNITIVE CLARITY`) rendered as a subtle toggleable radial wash in `SenviaAmbientThemeOverlayView`. |
| **Harmonic Audio Response** | Sound feedback harmonized with user state | Engine Ear DSP, Formant speech, Google TTS multi-language voices | **Added:** Optional systole-locked soft harmonic chime (`ToneGenerator` guarded against silent/sleep/focus states) + contextual **Senvia / Sentia** phoneme lexicon in `SenviaSystemTts`. *Remaining:* Full Engine Ear low-latency sine-bell pad coupling during prolonged breath-pacing sessions. |
| **Psychology, Personality & Ancient Literature** | Personality theory, interpersonal psychology, ancient literature & oral traditions | `GroveCanonicalLibraryExpansion`, `GrovePredicateTimelinesAndFoundations`, `PotosHeritageCatalog` (27+ records) | Already present and linked from Grove Library (`LIBRARY`) and Docs (`POTOS_BIOMETRICS(7)`). |

---

## 5. Five-Stage Boot & Invocation Visor State Machine

1. **`SEED_IGNITION` (`0.00..0.18`)** — Abyssal visor reticle opens; dormant system heart seed ignites at `72 BPM`.
2. **`BIOMETRIC_ACQUISITION` (`0.18..0.42`)** — Reads `PotosConsentMode`, probes consented local sources (`TYPE_HEART_RATE`, micro-BCG, or tactile tap buffer), or honestly falls back to `RESTING_COHERENCE_CADENCE`.
3. **`HEARTBEAT_PHASE_SYNC` (`0.42..0.72`)** — Kuramoto oscillator pulls `θ_sys` and `systemBpm` into 1:1 phase lock with `θ_user` and `targetUserBpm`; dual ECG/PPG entrainment wave converges.
4. **`SHIMMERING_GLYPH_INVOCATION` (`0.72..0.92`)** — Six visor component glyphs illuminate along a travelling phase-locked shimmer wave (`0.5 + 0.5 * sin(3 * θ_sys - idx * π / 3)`).
5. **`VISOR_COHERENT_LOCK` (`0.92..1.00`)** — HUD, Psychological Light Kelvin wash, and optional Harmonic Sound chime enter continuous coherent lock.

---

## 6. Controls & CLI / ADB Hooks

- **In-App:** Tap **Config → Language & Voice / Canopy → POTOS Biometric Visor**, or open via **QuickNav → `potos_visor`**.
- **Gap Registry & Cross-Platform Matrix:** See [POTOS_TO_SENVIAOS_GAP_REGISTRY.md](file:///Users/Admin/SenviaOS-v1.7.8/docs/POTOS_TO_SENVIAOS_GAP_REGISTRY.md) and in-app manual `POTOS GAP REGISTRY` (`docs/man/potos_gap_registry.7.txt`) for the full verified `[VERIFIED]` / `[PARTIAL]` / `[MISSING]` / `[REQUIRES_HARDWARE_TESTING]` audit, zero-retention privacy guard (`PotosPrivacyAndRetentionGuard`), Camera2 Finger-PPG & BLE `0x2A37` parser (`PotosSensorValidationAndPrivacy.kt`), 4-spoke `PotosHumanCoordinationHub.kt`, and Linux parity (`linux/potos_biometric_hub.py`).
- **ADB Zero-Screenshot & Timelapse:**
  - `./tools/senvia_adb_ctl.sh potos status`
  - `./tools/senvia_adb_ctl.sh potos audit`
  - `./tools/senvia_adb_ctl.sh potos zeroize`
  - `./tools/senvia_adb_ctl.sh potos boot`
  - `./tools/senvia_adb_ctl.sh potos visor`
  - `./tools/senvia_adb_ctl.sh potos tap_bpm 62`
  - `./tools/senvia_adb_ctl.sh potos consent abstain_baseline_only`
  - `./tools/senvia_adb_ctl.sh potos style calm_low_stimulation`
  - `./tools/senvia_adb_ctl.sh timelapse 6 220 /tmp/potos_tl potos_visor`
