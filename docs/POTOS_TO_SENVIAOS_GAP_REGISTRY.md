# POTOS-to-SenviaOS Implementation Gap Registry

> **Version:** SenviaOS `v1.8.4` (`versionCode = 214`)  
> **Companion Spec:** [POTOS_BIOMETRIC_ARCHITECTURE_SPEC.md](file:///Users/Admin/SenviaOS-v1.7.8/docs/POTOS_BIOMETRIC_ARCHITECTURE_SPEC.md)  
> **In-App Manual:** `SenviaOS/app/src/main/assets/docs/man/potos_gap_registry.7.txt`  
> **Epistemic Rule:** Having a `heartBpm` variable in code is **not** equivalent to measuring a validated heartbeat from hardware. Every signal in SenviaOS carries explicit provenance (`MEASURED_VALIDATED`, `MEASURED_LOW_SQI_ABSTAIN`, `USER_TACTILE_OR_DECLARED`, or `SIMULATED_OR_PREDEFINED`).

---

## Status Key

- **`[VERIFIED]`** — Implemented in repository source and verified via unit tests, host self-tests, or live target inspection.
- **`[PARTIAL]`** — Working implementation exists in source with documented remaining wiring, hardware sensor, or platform-parity gaps.
- **`[MISSING]`** — Not yet implemented in source.
- **`[REQUIRES_HARDWARE_TESTING]`** — Parser, protocol, or target builder exists in source, but end-to-end validation requires physical hardware/peripherals not attached during this audit (e.g., BLE HRS strap, Raspberry Pi ARM64, Mac Intel LTS, Lighthouse 64 Mariner, Lighthouse Pup 5.03).

---

## 1. Executive Finding

Before this audit pass, SenviaOS had several POTOS-descended pieces in place (`PotosBiometricBootAndVisor.kt`, `SentiaUserStateAndSystemHeart.kt`, `SentiaMindTriadStatespaceAndLegend.kt`, `SenviaCustomLockScreen.kt`, and `linux/senvia_xfce_hud.py`), but four critical gaps separated concept from closed-loop reality:

1. **Disconnected Triad State Space:** `SentiaMindTriadStatespaceAndLegend.kt` derived `heartBpm` from `sys.state.beatHz` enum constants (`72/81/111/123 BPM`) and `envLux` from `SkyWeatherState` constants (`0.80/0.45/0.30/0.14`) instead of `PotosBiometricEngine` and `Sensor.TYPE_LIGHT`. **Status now:** `[VERIFIED]` wired with `heartProvenance` and `luxProvenance` emitted in JSON snapshots.
2. **No Signal-Quality Validation or RAM-Only Zero-Retention Enforcement:** `PotosBiometricBootAndVisor.kt` previously wrote `potos_manual_target_bpm` to `SharedPreferences("senvia_potos_prefs")` and lacked PPG/BLE SQI gating. **Status now:** `[VERIFIED]` legacy key scrubbed & removed, `PotosPpgSignalValidator` (Camera2 finger-PPG, `SQI >= 0.65f`, `>= 3` RR intervals, zero disk writes), `PotosBleHrsParser` (GATT `0x180D` / `0x2A37`), and `PotosPrivacyAndRetentionGuard.zeroizeAllBiometricState`. Note: BLE radio GATT scan/connect loop itself remains `[REQUIRES_HARDWARE_TESTING]` with a physical chest strap/watch.
3. **Unwired 4-Spoke Human Coordination Hub:** Sentia prompts, `GlyphstreamBus.explorerAmbientSensorSupplier`, `SenviaSystemTts`, `SenviaMasterBeatClock`, and `Sensor.TYPE_LIGHT` were uncoupled. **Status now:** `[VERIFIED]` wired through `PotosHumanCoordinationHub.kt` with opt-in `PotosCommunicationStyle` and `SQI >= 0.65f` audio BPM lock guard.
4. **Linux Cross-Platform Parity:** `linux/senvia_xfce_hud.py` used a hardcoded `±0.06` 2-frame toggle (`phase[0] % 2`), `linux/senvia_sentia_brain_studio.py` omitted POTOS provenance/style, and `linux/bin/senvia-display-ctl` lacked Kelvin gamma tinting. **Status now:** `[VERIFIED]` (host self-tests) via `linux/potos_biometric_hub.py`, upgraded `senvia_xfce_hud.py`, `senvia_sentia_brain_studio.py`, and `senvia-display-ctl kelvin <2200..6500>`. Bootable/live Linux display tests remain `[REQUIRES_HARDWARE_TESTING]`.

---

## 2. End-to-End Biometric Signal & Provenance Trace

### Android (`com.senvia.workspace` — Tested Hardware: Moto G Stylus 2025 `ZL8328FDSP`)

| Sensor / Input | Hardware Presence on `ZL8328FDSP` | Acquisition Path | Validation & Provenance | Retention Policy |
| --- | --- | --- | --- | --- |
| `Sensor.TYPE_HEART_RATE` (21) | **ABSENT** (verified via `dumpsys sensorservice`) | `PotosBiometricEngine.sensorListener` (opt-in `CONSENTED_LOCAL_SENSORS`) | `MEASURED_VALIDATED` (`38..185 BPM`, 15s freshness) | Volatile RAM only |
| Camera2 Rear Finger-PPG + Torch | **PRESENT** (rear lens + flash) | `PotosPpgSignalValidator.startOptInFingerPpgSession` (`176x144` `YUV_420_888`, center `64x64` crop, 25s auto-stop) | Red-dominance check + band-pass `0.75..2.80 Hz` + `>= 3` RR intervals + `SQI >= 0.65f`; rejects noisy frames as `MEASURED_LOW_SQI_ABSTAIN` | Volatile RAM ring (`128` samples), `image.close()` immediately, zero disk writes |
| BLE Heart Rate (`0x180D` / `0x2A37`) | **BLE Radio Present** (no strap paired) | `PotosBleHrsParser.parseBleHrmPacket` (`UINT8/16`, contact bits, energy skip, `1/1024s` RR → RMSSD HRV) | `MEASURED_VALIDATED` if contact OK & `30..220 BPM`, else `MEASURED_LOW_SQI_ABSTAIN` (`[REQUIRES_HARDWARE_TESTING]` for live GATT loop) | Volatile RAM only |
| `Sensor.TYPE_LINEAR_ACCELERATION` (10) | **PRESENT** (`QTI Linear Accel`) | `PotosBiometricEngine.sensorListener` micro-BCG estimator (`0.015..0.22 m/s²`) | Honestly capped at `MEASURED_LOW_SQI_ABSTAIN` (`SQI=0.42`, informational only) | Volatile RAM ring (`48` floats) |
| Tactile Pulse Tap (`3+` taps) | **PRESENT** (touchscreen) | `PotosKuramotoHeartEntrainer.recordTactilePulseTap` | `USER_TACTILE_OR_DECLARED` (`SQI=0.72`) | Volatile RAM only (`potos_manual_target_bpm` removed!) |
| `Sensor.TYPE_LIGHT` (5) | **PRESENT** (`stk_stk3bfx`) | `PotosHumanCoordinationHub.lightListener` | Log-normalized `ln(1+lux)/ln(2001)` (`MEASURED_VALIDATED` when `<30s` fresh, else `SIMULATED_OR_PREDEFINED`) | Volatile RAM only |
| `Sensor.TYPE_PROXIMITY` (8), `TYPE_PRESSURE` (6) | **PRESENT** (`stk_stk3bfx`, `bosch_bmp5`) | Probed in `PotosHumanCoordinationHub.buildLiveGapAuditJson` | Capability audit verified | Not persisted |
| Biometric Lock Unlock | **PRESENT** (Android Keyguard) | `SenviaCustomLockScreen.kt` → `KeyguardManager.requestDismissKeyguard()` | Delegated strictly to Android OS biometric/PIN subsystem (`[VERIFIED]`) | OS-managed keystore |

### Linux (`linux/`)

| Input / Interface | Discovery Path | Current Status |
| --- | --- | --- |
| IIO Ambient Light / IMU | `/sys/bus/iio/devices/iio:device*` | `[PARTIAL]` Discovery wired in `linux/potos_biometric_hub.py`; sysfs polling calibration `[REQUIRES_HARDWARE_TESTING]` |
| Backlight Control | `/sys/class/backlight/*` | `[PARTIAL]` Discovered; Kelvin tint via `senvia-display-ctl kelvin <K>` (`xrandr --gamma`) |
| Arduino / Serial PPG Sensor | `/dev/ttyACM*`, `/dev/ttyUSB*` | `[PARTIAL]` RR-interval SQI validator (`validate_hr_samples`) ready; live serial reader `[REQUIRES_HARDWARE_TESTING]` |
| HID / BLE Wearables (`0x180D`) | `/dev/hidraw*` / BlueZ | `[REQUIRES_HARDWARE_TESTING]` |
| Ephemeral Storage | `/dev/shm/senvia_potos_ephemeral.json` | `[VERIFIED]` Strictly tmpfs RAM-only with overwrite-before-unlink `--zeroize` |

---

## 3. Oct 25, 2025 Invocation Visor & Boot-Sync Spec Comparison

- **Cloud Artifact Honesty:** `Deployment of Full-Field Invocation Visor.pdf` (Oct 25, 2025) is **not cached locally** (`/Users/Admin/Library/CloudStorage` is empty; no OneDrive/Google Drive volumes mounted). Exact reticle line-weights and glyph labels from that PDF therefore remain `[REQUIRES_HARDWARE_TESTING]` / awaiting local copy drop into `docs/archive/potos/`.
- **Implemented & Verified Elements:**
  - `[VERIFIED]` Pulsing algebraic Braille heart synchronized via Kuramoto oscillator (`PotosKuramotoHeartEntrainer`, `K = 2.4`, dicrotic double-beat).
  - `[VERIFIED]` 5-stage boot state machine (`SEED_IGNITION` → `BIOMETRIC_ACQUISITION` → `HEARTBEAT_PHASE_SYNC` → `SHIMMERING_GLYPH_INVOCATION` → `VISOR_COHERENT_LOCK`).
  - `[VERIFIED]` 6 shimmering component glyphs (`CORE`, `SENTIA`, `EAR`, `GROVE`, `GUARD`, `VISOR`) in both `PotosBiometricVisorOverlay` and `tools/generate_bootanimation.py` (84 frames, AOSP 24 FPS).
  - `[VERIFIED]` Live `PROVENANCE / SQI / HRV` banner, `[📷 Finger PPG]`, `[🧹 Zeroize]`, and dynamic TalkBack `contentDescription`.
  - `[VERIFIED]` Live `v184_potos_boot_timelapse_sheet.png` capture confirming motion (`Δ=62.0%` handoff).

---

## 4. `MEASURED_DATA` vs `SIMULATED_DATA` vs `PREDEFINED_MODE` Audit Table

| Variable / Subsystem | Source When Unconfigured / Abstaining | Classification | Source When Consented Hardware Active | Classification |
| --- | --- | --- | --- | --- |
| `SystemStateSpaceVector.heartBpm` | `sys.state.beatHz * 60` (`72/81/111/123 BPM`) or `64 BPM` resting cadence | `PREDEFINED_MODE` / `SIMULATED_OR_PREDEFINED` | `PotosBiometricEngine` (HR sensor / PPG `SQI>=0.65` / BLE `0x2A37`) | `MEASURED_DATA` (`MEASURED_VALIDATED`) |
| `SystemStateSpaceVector.pulseAmplitude01` | `sin(animPhase * 2π)^6` | `SIMULATED_DATA` | `PotosKuramotoHeartEntrainer.systolePulse01` | `MEASURED_DATA` (phase-coupled) |
| `EnvStateSpaceVector.lux01` | `SkyWeatherState` map (`0.80/0.45/0.30/0.14`) | `PREDEFINED_MODE` (`SIMULATED_OR_PREDEFINED`) | `Sensor.TYPE_LIGHT` (`stk_stk3bfx`) log-norm | `MEASURED_DATA` (`MEASURED_VALIDATED`) |
| `EnvStateSpaceVector.acousticRms01` | `EngineEarBridge.latest.rmsPermille / 1000` (mic standby = `0`) | `MEASURED_DATA` (when mic active) / `0` standby | Live `AudioRecord` PCM RMS | `MEASURED_DATA` |
| `EnvStateSpaceVector.opticalFlow01` | `EngineEarOpticalConfirm.latestResult.flowMagQ16` | `MEASURED_DATA` (when camera active) / `0` standby | Sobel/DoG optical flow | `MEASURED_DATA` |
| `EnvStateSpaceVector.humidity01` | `SenviaNoaaBiomeAndWorldManager.noaaHumidity01` | `PREDEFINED_MODE` (biome climatology / NOAA) | Live external sensor/feed when enabled | `MEASURED_DATA` |
| `UserStateSpaceVector.attention10` | Touch/module/audio/motion fusion (`SentiaUserStateModel`) | `PREDEFINED_MODE` (heuristic state fusion) | Explicit user override or tactile focus | `USER_TACTILE_OR_DECLARED` |
| `PotosPsychologicalLightProfile` | `2200K/2900K/3600K/4200K/5400K` table | `PREDEFINED_MODE` (rule-mapped from clock/occ/BPM/lux) | Incorporates real `Sensor.TYPE_LIGHT` (`<20 lux -> 2600K`) | `MEASURED_DATA` → rule output |
| `TriadTestScenario` presets | 6 deterministic injector presets | `SIMULATED_DATA` | N/A (`live_auto` exits preset mode) | — |

---

## 5. Cross-Platform Feature Matrix (9 Domains × 5 Platforms)

| Domain | Android (`com.senvia.workspace`) | Raspberry Pi ARM64 (`rpi-arm64`) | Mac Intel LTS (`macmini-lts-x64`) | Lighthouse 64 Mariner (`x86_64-l64-601`) | Lighthouse Pup 5.03 (`x86-lhpup-503`) |
| --- | --- | --- | --- | --- | --- |
| **1. Biometrics & Privacy (`SQI`, Zero-Retention)** | `[VERIFIED]` PPG validator + BLE `0x2A37` parser + zeroize guard; `[REQUIRES_HARDWARE_TESTING]` physical BLE strap | `[PARTIAL]` `linux/potos_biometric_hub.py` + `/dev/shm` RAM-only; `[REQUIRES_HARDWARE_TESTING]` GPIO/serial PPG | `[PARTIAL]` `potos_biometric_hub.py` stdlib ready; `[REQUIRES_HARDWARE_TESTING]` live boot & sensors | `[PARTIAL]` `potos_biometric_hub.py` Python3; `[REQUIRES_HARDWARE_TESTING]` live ISO boot | `[PARTIAL]` Pure stdlib Python; `[REQUIRES_HARDWARE_TESTING]` 32-bit kernel & Python compat |
| **2. Heartbeat Boot & Invocation Visor HUD** | `[VERIFIED]` 5-stage Visor + Kuramoto + `bootanimation.zip` + live timelapse | `[PARTIAL]` `senvia_xfce_hud.py` Kuramoto Braille Heart (`--self-test` OK); `[REQUIRES_HARDWARE_TESTING]` X11/DSI | `[PARTIAL]` `senvia_xfce_hud.py` ready; `[REQUIRES_HARDWARE_TESTING]` EFI XFCE session | `[PARTIAL]` `senvia_xfce_hud.py` ready; `[REQUIRES_HARDWARE_TESTING]` X11 boot | `[PARTIAL]` CLI Braille fallback works; `[REQUIRES_HARDWARE_TESTING]` Tk/X11 |
| **3. Adaptive Light (Kelvin / Psychological)** | `[VERIFIED]` `PotosPsychologicalLightProfile` + real `TYPE_LIGHT` wash | `[PARTIAL]` `senvia-display-ctl kelvin <K>` (`xrandr --gamma`); `[REQUIRES_HARDWARE_TESTING]` HDMI/DSI panel | `[PARTIAL]` `senvia-display-ctl kelvin <K>` ready; `[REQUIRES_HARDWARE_TESTING]` Intel GPU gamma | `[PARTIAL]` `senvia-display-ctl kelvin <K>` ready; `[REQUIRES_HARDWARE_TESTING]` Xorg driver | `[PARTIAL]` POSIX `awk` gamma fallback; `[REQUIRES_HARDWARE_TESTING]` legacy Xvesa/Xorg |
| **4. 4-Spoke Coordination (Sentia/Glyphstream/Audio/Light)** | `[VERIFIED]` `PotosHumanCoordinationHub` wired into all 4 spokes + ADB audit | `[PARTIAL]` `senvia_sentia_brain_studio.py` directive + `senvia_glyphstream_bus.py`; `[REQUIRES_HARDWARE_TESTING]` TTS | `[PARTIAL]` Brain Studio `:8099` + Glyphstream parity; `[REQUIRES_HARDWARE_TESTING]` audio HW | `[PARTIAL]` Brain Studio `:8099` + Glyphstream parity; `[REQUIRES_HARDWARE_TESTING]` audio HW | `[MISSING]` Audio BPM-sync & full Tk HUD unverified on i686 |
| **5. Sanctuary Grove 3D & 18-Biome Atlas** | `[VERIFIED]` OpenGL/SW 3D, 18 biomes, heritage grading, traversal dropdown, atlas | `[PARTIAL]` `senvia_quadrivium_grove.c` + `senvia_grove_3d_studio.py`; `[REQUIRES_HARDWARE_TESTING]` GLES on Pi | `[PARTIAL]` Python/C Grove desktop builds; `[REQUIRES_HARDWARE_TESTING]` Mesa GL | `[PARTIAL]` C/Python Grove parity; `[REQUIRES_HARDWARE_TESTING]` Mariner SFS overlay | `[MISSING]` 3D GLES acceleration absent; Braille terminal renderer only |
| **6. Alpheu-Vision (OCR / Sobel / Flow)** | `[VERIFIED]` `AlpheuVisionBridge.kt` Sobel/DoG/optical-flow + Tesseract OCR | `[MISSING]` Native Linux Alpheu-Vision daemon not yet ported | `[MISSING]` Native Linux Alpheu-Vision daemon not yet ported | `[MISSING]` Native Linux Alpheu-Vision daemon not yet ported | `[MISSING]` Out of scope on low-RAM i686 |
| **7. Personality, Ethics & Psychology Library** | `[VERIFIED]` William James, ethics, Aesop, Talos, `PotosHeritageCatalog`, 79 works | `[PARTIAL]` Core scrolls & `senvia_sentia_brain_studio.py` artifact pinning | `[PARTIAL]` Core scrolls & Brain Studio parity | `[PARTIAL]` Core scrolls & Brain Studio parity | `[PARTIAL]` Plain-text man/scroll corpus readable via CLI |
| **8. Accessibility (TalkBack, Braille, RTL, 33 Langs)** | `[VERIFIED]` TalkBack `contentDescription` (Visor/Observatory), 33 langs, Hebrew/Arabic RTL, Braille heart | `[VERIFIED]` Braille Unicode heart/grove rendering + high-contrast dark theme; `[MISSING]` screen-reader bridge | `[PARTIAL]` Braille rendering + HiDPI scaling (`senvia-display-ctl`) | `[PARTIAL]` Braille rendering + HiDPI scaling | `[PARTIAL]` High-contrast ASCII/Braille console mode |
| **9. Educational Architecture (Masters, CAD/CAB, Field Guides)** | `[VERIFIED]` 7-pillar Academy, 6 Field Guides, Stylus SSD-001, CAD/CAB, Circuit Lab | `[PARTIAL]` Python Stylus (`senvia_stylus_studio.py`), VDJ/MIDI studio, man pages | `[PARTIAL]` Python Stylus & VDJ/MIDI studio | `[PARTIAL]` Python Stylus & VDJ/MIDI studio | `[PARTIAL]` CLI man pages & text curricula |
| **ISO/Image Bootability Verification** | `[VERIFIED]` APK signed & live-installed on `ZL8328FDSP` (`v1.8.4`, `214`) | `[REQUIRES_HARDWARE_TESTING]` SD-card firmware/kernel/initramfs boot test pending | `[REQUIRES_HARDWARE_TESTING]` EFI boot image test pending | `[REQUIRES_HARDWARE_TESTING]` BIOS/EFI boot test pending | `[REQUIRES_HARDWARE_TESTING]` ISOLINUX/gzip SFS i686 boot test pending |

---

## 6. Verification & CLI Hooks

- **Android (live ADB):**
  - `./tools/senvia_adb_ctl.sh potos audit` — real hardware sensor inventory, zero-retention privacy check, provenance & 4-spoke status JSON.
  - `./tools/senvia_adb_ctl.sh potos zeroize` — wipes volatile RAM rings/buffers, stops PPG, scrubs legacy prefs, resets consent to `ABSTAIN_BASELINE_ONLY`.
  - `./tools/senvia_adb_ctl.sh potos ppg_start` / `ppg_stop` — opt-in Camera2 finger-PPG session (25s auto-stop).
  - `./tools/senvia_adb_ctl.sh potos style <neutral_balanced|concise_analytical|warm_encouraging|socratic_educational|calm_low_stimulation>`
  - `./tools/senvia_adb_ctl.sh potos audio_sync <on|off>`
  - `./tools/senvia_adb_ctl.sh mind status` — inspect `S_env`, `S_user`, `S_sys`, `luxProvenance`, and `heartProvenance`.
- **Linux (host/target):**
  - `python3 linux/potos_biometric_hub.py --self-test`
  - `python3 linux/potos_biometric_hub.py --audit-json`
  - `python3 linux/potos_biometric_hub.py --zeroize`
  - `sh linux/bin/senvia-display-ctl kelvin 2900`
