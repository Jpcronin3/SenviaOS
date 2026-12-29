# POTOS-to-SenviaOS Expanded 18-Domain Implementation & Traceability Registry

> **Version:** SenviaOS `v1.8.5` (`versionCode = 215`)  
> **Companion Spec:** [POTOS_BIOMETRIC_ARCHITECTURE_SPEC.md](file:///Users/Admin/SenviaOS-v1.7.8/docs/POTOS_BIOMETRIC_ARCHITECTURE_SPEC.md)  
> **Automated Regression Guard:** [PotosConceptTraceabilityRegistry.kt](file:///Users/Admin/SenviaOS-v1.7.8/SenviaOS/app/src/main/java/com/senvia/workspace/audio/PotosConceptTraceabilityRegistry.kt) (verified on every `testDebugUnitTest` run)  
> **In-App Manual:** `SenviaOS/app/src/main/assets/docs/man/potos_gap_registry.7.txt`  
> **Epistemic Rule:** Having a `heartBpm` variable or synthetic animation wave in code is **not** equivalent to measuring a validated heartbeat from hardware. Evidence categories denote verified code bindings vs hardware-gated items vs bounded ethical/specification contracts — not subjective completion percentages.

---

## Status Key

- **`CODE_VERIFIED` (`[VERIFIED]`)** — Implemented in source and backed by automated JVM unit tests, Python self-tests, or live `ZL8328FDSP` telemetry.
- **`PARTIAL_HARDWARE_GATED` (`[REQUIRES_HARDWARE_TESTING]`)** — Working software/parser/builder exists; physical peripheral, uncached external PDF, or target ISO boot testing remains pending.
- **`BOUNDED_SPEC_CONTRACT`** — Explicit ethical, governance, or regression-registry contract enforced in code and tests.

---

## 1. Executive Summary of P0–P2 Integration & Verification Pass

1. **Reader Overlay Status-Bar / Cutout UI Fix:** Fixed raw-pixel top padding overlap in [SenviaDocsAndRegistry.kt](file:///Users/Admin/SenviaOS-v1.7.8/SenviaOS/app/src/main/java/com/senvia/workspace/docs/SenviaDocsAndRegistry.kt) (`openDocsOverlay`, `90/99` decls — 0 new decls), [PotosHeritageDocumentReader.kt](file:///Users/Admin/SenviaOS-v1.7.8/SenviaOS/app/src/main/java/com/senvia/workspace/grove/PotosHeritageDocumentReader.kt), and [GroveLocusReaderOverlay.kt](file:///Users/Admin/SenviaOS-v1.7.8/SenviaOS/app/src/main/java/com/senvia/workspace/grove/GroveLocusReaderOverlay.kt) using `status_bar_height` + `WindowInsets.Type.systemBars() or displayCutout()`.
2. **P0.1 — Synthetic System-Health Heart Separated from Biological Heart:** Panel 3 of `SentiaPanoramicSystemHeart` now explicitly differentiates `SYS•SYN` (stepped synthetic telemetry health wave from `sys.state.beatHz * 60`), `SYS•TAP` (3+ tactile pulse taps), and `SYS•BIO` (validated hardware/PPG/BLE sensor `SQI >= 0.65f`).
3. **P0.2 — Persistent Memory Privacy Hardening:** `SentiaUserMemoryAndCareEngine` moved from shared external storage (`Sentia/Memory`) to **app-private internal storage** (`filesDir/sentia_memory/user_memory_v1.json`) with automatic legacy-copy migration/deletion, `30-day` retention TTL, **passive capture OFF by default** (`Passive Capture: OFF/ON` toggle in dialog + `/memory passive on|off`), unconditional rejection of physiological telemetry (`BPM/HRV/RMSSD/ECG/PPG/RR/SpO2/blood pressure`), and RAM-only handling of wellbeing posture cues (`DRIVING`/`SLEEPING`).
4. **P0.3 — Permissions, Two-Phase Boot Truth & Governance Ring:** `PotosHumanCoordinationHub.buildLiveGapAuditJson` now reports live runtime permission booleans (`CAMERA`, `RECORD_AUDIO`, `BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN`, `ACCESS_FINE_LOCATION`), explicit two-phase boot truth (`phase1SurfaceFlingerBootAnim` vs `phase2PostLaunchVisor`), `heartDisplayMode`, and `memoryPrivacy`. Non-biometric governance decisions (consent, style, zeroize) log to the RAM governance ring & `SENVIA_STREAM`.
5. **Linux Parity & Tamper-Evident Ledger:** `linux/senvia_glyphstream_bus.py` gained `verify_ledger_chain()` with deterministic mutation tamper detection; `linux/os_builder/build_senvia_sfs.sh` and `verify_os_builder.py` bumped to `v1.8.5` and now stage `potos_biometric_hub.py`, `senvia_stylus_studio.py`, and `senvia_tvm_shinbashira.c` into both All-In-One and modular `.sfs` packs.

---

## 2. 9-Item P0–P2 Audit Checklist Status

| Priority | Audit Item | Status | Evidence |
| --- | --- | --- | --- |
| **P0** | Separate synthetic ECG from real biometric readings | `[VERIFIED]` | `HeartDisplayMode` (`SYS•SYN` / `SYS•TAP` / `SYS•BIO`) + stepped synth wave + unit test + live Home screenshot |
| **P0** | Audit passive memory capture and sensitive-data consent | `[VERIFIED]` | App-private `filesDir/sentia_memory`, default `passiveConsentEnabled=false`, 30d TTL, biometric regex block, `/memory clear` |
| **P0** | Verify biometric acquisition and platform permissions | `[VERIFIED]` (phone) / `[REQUIRES_HARDWARE_TESTING]` (BLE strap) | Live `potos audit` reports `permissions`, `TYPE_HEART_RATE: false`, `TYPE_LIGHT: true`, Camera2 PPG `SQI>=0.65f`, BLE `0x2A37` parser |
| **P1** | Recover original visor and psychological-light specs | `[REQUIRES_HARDWARE_TESTING]` | Local & cloud check confirmed Oct 25 2025 PDF is not cached offline; drop into `docs/archive/potos/` when available |
| **P1** | Trace Sentia-to-HUD, audio, light and Grove connections | `[VERIFIED]` | 4-spoke `PotosHumanCoordinationHub` wired into Sentia prompt, Glyphstream supplier, TTS rate (`0.90..1.04`), `TYPE_LIGHT`, & audio BPM lock guard |
| **P1** | Test Android, Mac Intel, Raspberry Pi and Linux parity | `[PARTIAL]` / `[REQUIRES_HARDWARE_TESTING]` | Host self-tests + SFS v1.8.5 staging fixed; live ISO boot on RPi/Mac Intel/Mariner/LH Pup pending physical targets |
| **P2** | Audit Alpheu-Vision 3D/4D outputs and calibration | `[PARTIAL]` / `[REQUIRES_HARDWARE_TESTING]` | `SenviaCompositeImageModelingWorkflow` watertight relief (`openBoundaryEdges == 0`) verified; native Linux daemon pending |
| **P2** | Validate heritage, education and provenance requirements | `[VERIFIED]` | `PotosHeritageGovernance` (`UNKNOWN != OPEN`), `GlyphstreamIntegrityEvaluator`, & Linux SHA-256 chain tamper test |
| **P2** | Create permanent concept-to-code regression registry | `[VERIFIED]` | `PotosConceptTraceabilityRegistry.DOMAINS_18` + `verifyRegistryAgainstWorkspace()` inside JUnit |

---

## 3. Permanent 18-Domain Traceability Matrix

| ID | Domain | Pri | Category | Android Source & Symbol | Linux / Tool Parity | Bound Test Method | Boundary / Governance Rule |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **D01** | Biometric authentication | P0 | `CODE_VERIFIED` | `SenviaCustomLockScreen.kt` (`requestDismissKeyguard`) | `linux/senvia_xfce_hud.py` | `potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest` | Delegate unlock strictly to OS Keyguard; zero template storage |
| **D02** | Physiological sensing | P0 | `PARTIAL_HARDWARE_GATED` | `PotosSensorValidationAndPrivacy.kt` (`PotosPpgSignalValidator`) | `linux/potos_biometric_hub.py` | `potosPpgValidatorBleHrsParserAndZeroRetentionPrivacyTest` | `SQI >= 0.65f` & `>= 3` RR required; live BLE strap pending HW |
| **D03** | Sentia user-state engine | P1 | `CODE_VERIFIED` | `SentiaUserStateAndSystemHeart.kt` (`SentiaUserStateModel`) | `linux/senvia_sentia_brain_studio.py` | `potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest` | Heuristics are provisional; manual overrides win immediately |
| **D04** | Personality-informed dialogue | P1 | `BOUNDED_SPEC_CONTRACT` | `PotosHumanCoordinationHub.kt` (`PotosCommunicationStyle`) | `linux/potos_biometric_hub.py` | `potosFourSpokeCoordinationHubAndGapRegistryTest` | Opt-in style preference + classical library; no covert profiling |
| **D05** | Persistent memory | P0 | `CODE_VERIFIED` | `SentiaUserStateAndSystemHeart.kt` (`SentiaUserMemoryAndCareEngine`) | `linux/senvia_sentia_brain_studio.py` | `potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest` | App-private `filesDir`, 30d TTL, passive OFF by default, no biometrics |
| **D06** | Animated system heart | P0 | `CODE_VERIFIED` | `PotosBiometricBootAndVisor.kt` (`HeartDisplayMode`) | `linux/senvia_xfce_hud.py` | `potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest` | Separate `SYS•SYN` synth wave from `SYS•TAP` and `SYS•BIO` |
| **D07** | Biometric boot synchronization | P0 | `PARTIAL_HARDWARE_GATED` | `PotosBiometricBootAndVisor.kt` (`PotosKuramotoHeartEntrainer`) | `tools/generate_bootanimation.py` | `potosKuramotoHeartEntrainmentAndConsentGovernanceTest` | Phase 1 boot anim is synthetic pre-SensorService; Phase 2 visor is opt-in |
| **D08** | Adaptive light and color | P1 | `CODE_VERIFIED` | `SenviaAmbientThemeOverlayView.kt` (`currentAmbientWashArgb`) | `linux/bin/senvia-display-ctl` | `potosKuramotoHeartEntrainmentAndConsentGovernanceTest` | Opt-in `2200..5400K` wash + real `Sensor.TYPE_LIGHT` adaptation |
| **D09** | Full-field visor and HUD | P1 | `PARTIAL_HARDWARE_GATED` | `PotosBiometricBootAndVisor.kt` (`PotosBiometricVisorOverlay`) | `linux/senvia_xfce_hud.py` | `potosPpgValidatorBleHrsParserAndZeroRetentionPrivacyTest` | TalkBack & layout verified; Oct 25 PDF pending local archive copy |
| **D10** | Expressive glyph and ASCII system | P1 | `CODE_VERIFIED` | `PotosBiometricBootAndVisor.kt` (`VISOR_GLYPHS`) | `linux/senvia_sentia_brain_studio.py` | `potosKuramotoHeartEntrainmentAndConsentGovernanceTest` | 6 shimmering glyphs, Braille heart, ASCII state tags |
| **D11** | Grove ecology and physics | P1 | `CODE_VERIFIED` | `SanctuaryGroveSimulation.kt` (`SanctuaryGroveSimulation`) | `linux/src/senvia_quadrivium_grove.c` | `openWorldEighteenAreasCraftLineageAndStylusStudioSsd001Audit` | Deterministic 18-biome world & craft lineage |
| **D12** | Alpheu-Vision reconstruction | P2 | `PARTIAL_HARDWARE_GATED` | `SenviaCompositeImageModelingWorkflow.kt` (`processCompositeImageWorkflow`) | `linux/senvia_stylus_studio.py` | `potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest` | Watertight relief mesh (`openBoundaryEdges == 0`); Linux daemon pending |
| **D13** | Glyphstream provenance | P2 | `CODE_VERIFIED` | `GlyphstreamIntegrity.kt` (`GlyphstreamIntegrityEvaluator`) | `linux/senvia_glyphstream_bus.py` | `potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest` | GS/1 evidence ledger + Linux SHA-256 chain tamper detector |
| **D14** | Heritage and education | P2 | `CODE_VERIFIED` | `PotosHeritageGovernance.kt` (`ConsentState`) | `linux/senvia_sentia_brain_studio.py` | `potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest` | `UNKNOWN != OPEN`, Sacred != Public, immutable `SOURCE` |
| **D15** | Engine Ear adaptive audio | P1 | `CODE_VERIFIED` | `SenviaAudioBeatSyncAndBpmEngine.kt` (`syncMasterBpmToValidatedPotosHeart`) | `linux/potos_biometric_hub.py` | `potosFourSpokeCoordinationHubAndGapRegistryTest` | Heart-to-BPM lock opt-in & gated by `SQI >= 0.65f` |
| **D16** | Biometric privacy and consent | P0 | `CODE_VERIFIED` | `PotosSensorValidationAndPrivacy.kt` (`PotosPrivacyAndRetentionGuard`) | `linux/potos_biometric_hub.py` | `potosPpgValidatorBleHrsParserAndZeroRetentionPrivacyTest` | Zero disk retention (RAM / `/dev/shm`), one-tap zeroize |
| **D17** | Cross-platform parity | P1 | `PARTIAL_HARDWARE_GATED` | `SentiaMindTriadStatespaceAndLegend.kt` (`SentiaTriadStateSpaceEngine`) | `linux/os_builder/build_senvia_sfs.sh` | `sentiaTriadStateSpaceVectorsScenariosAndLegendAudit` | v1.8.5 SFS staging fixed; physical ISO boot tests pending HW |
| **D18** | Unified implementation traceability | P2 | `BOUNDED_SPEC_CONTRACT` | `PotosConceptTraceabilityRegistry.kt` (`verifyRegistryAgainstWorkspace`) | `linux/os_builder/verify_os_builder.py` | `potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest` | Automated JUnit check fails on missing file/symbol/test |

---

## 4. Verification & CLI Hooks

- `./tools/senvia_adb_ctl.sh potos audit` — sensors, runtime permissions, `heartDisplayMode`, two-phase boot truth, `memoryPrivacy`, zero-retention check, & 4-spoke status JSON.
- `./tools/senvia_adb_ctl.sh potos memory_audit` / `memory_clear` / `memory_passive <on|off>`.
- `./tools/senvia_adb_ctl.sh potos zeroize` — wipes volatile PPG/BCG rings, scrubs legacy prefs & sensitive memory items, resets consent to `ABSTAIN_BASELINE_ONLY`.
- `python3 linux/senvia_glyphstream_bus.py --self-test` — verifies chained SHA-256 integrity AND deterministic tamper detection.
- `python3 linux/potos_biometric_hub.py --self-test` & `sh linux/bin/senvia-display-ctl kelvin 2900`.
