# SenviaOS v1.8.5 — Architecture, Maturity Matrix & Roadmap

## 1. Repository Layout
```text
SenviaOS-v1.7.8/
├── SenviaOS/                  # Primary Android Studio / Gradle module (v1.8.5, versionCode 215)
│   └── app/src/main/java/com/senvia/workspace/
│       ├── audio/             # Engine Ear, MIDI DSP, Fast-LUT, LR2 limiter, SF2 Pack Manager, Player
│       ├── cad/               # Wavefront .OBJ Studio, Sketch/Lathe, Paint/Texture Suite, Masters
│       ├── config/            # Settings, Preferences, Credits & Square Donate Card
│       ├── docs/              # In-app man-page reader, tile registry & Heritage docs
│       ├── grove/             # Sanctuary Grove 3D Open World (9 biomes, lantern fuel, fauna IK)
│       ├── net/               # Compute Cluster Mesh (:8105), deterministic IP, NetBIOS & NAS UI
│       ├── render/            # Shared SenviaUnifiedRenderCore (frustum, palette, sun-tracking solar)
│       ├── shell/             # Canopy Home, Eco Suspend, QuickNav & ADB SENVIA_STREAM
│       ├── sims/              # Flight, Track Car, ISS Space, MechWarrior, Underwater Reef
│       ├── sky/               # J2000 ephemeris, Hipparcos 5,044 stars, Milky Way, S³ glome
│       └── webui/             # Sentia AI WebUI, Phase 0 Router & RAG bridge
├── SenviaShellApp/            # Untouched v1.7.8-universal (208) fallback package
├── linux/                     # 4-distro Linux OS builder (rpi-arm64, macmini-lts-x64, l64-601, lhpup-503),
│                              #   C11 tools & senvia_cluster_mesh.py (:8105)
├── docs/                      # External operator documentation & roadmap
├── config/                    # Shared config schemas (instrument_pack.json v1.8.5)
├── tools/                     # Developer CLI helpers (senvia_adb_ctl.sh)
├── scripts/legacy_patches/    # Archived historical patch scripts
└── prebuilt/                  # Staging dir (SenviaOS-1.8.5-debug.apk + sha256 + untouched 1.7.8 fallback)
```

---

## 2. Structural Invariants (Enforced by Automated Tests)
1. **Per-File Modularity (`< 100` Declarations):** Every `.kt` file under `SenviaOS/app/src/main/java` must contain strictly fewer than `100` `class`/`interface`/`object`/`fun` declarations matching `secRe` in `SenviaSimAndLibraryUpgradesTest.kt`. `EngineEarMidiStudio.kt` sits at `99` declarations — extract new logic into satellite files (`EngineEarMidiSynthAndPresets.kt`, `SenviaInstrumentPackManager.kt`, etc.).
2. **Encyclopedia Axiom Count:** `GroveFirstPrinciplesEncyclopedia.FOUNDATIONAL_AXIOMS.size == 72`.
3. **Real-Time DSP Thread Budget:** `EngineEarMidiEngine.audioLoop()` avoids per-sample `Double` transcendental calls (`sin`/`cos`/`tan`/`tanh`/`exp`/`Math.pow`) via lookup tables (`FAST_SIN_4096`, `MIDI_HZ_128`, `SEMI_RATIO_49`) and Padé `fastTanh`, runs diagnostics every 4th sample, and enters idle auto-sleep after 20 silent blocks.
4. **Legacy Fallback Isolation:** `SenviaShellApp/` and `prebuilt/SenviaShell-v1.7.8-universal.apk` stay pinned at `v1.7.8-universal` / `versionCode = 208` and verified by `verify_local.sh`.

---

## 3. Honest Maturity Matrix (`v1.8.5`)

| Subsystem | Status | Notes / Verification Basis |
| :--- | :--- | :--- |
| **Android `SenviaOS` Build & Unit Tests** | Verified | Gradle 8.9 debug build, stripped APK, JVM unit tests |
| **Sentia Triad State Space & World Atlas (`v1.8.5`)** | Verified (unit + device) | Formal `ENV[6D]/USER[10D]/SYS[6D]` vectors, `32`-step sparkline, integrated Key/Legend, 6 self-test scenarios, dual-projection 18-biome World Atlas & 16-node acyclic lexical DAG (`74/74` JVM tests) |
| **Engine Ear Fast-LUT DSP & Idle Sleep** | Verified on device | Measured underrun delta & thread CPU via `dumpsys media.audio_flinger` + `top -H` on Moto G Stylus (`ZL8328FDSP`) |
| **SoundFont2 (`.sf2`) Pack Manager** | Verified (unit + device) | Pure-Kotlin RIFF `sfbk` parser, offline studio baker, HTTPS download (`VintageDreamsWaves-v2.sf2`, `TimGM6mb.sf2`); `.sf3` Vorbis not yet supported |
| **Sanctuary Grove 9-Biome World & Lantern** | Interactive / On-Device | Real-time S³ glome sky, fuel-backed lantern state machine, tap-to-walk, boat → reef transition |
| **Shared Render Core & 5 Simulators** | Interactive / On-Device | Unified frustum/palette/sky, 2-DOF sun-tracking solar arrays, Flight de-icer & left-docked throttle |
| **CAD Sketch/Lathe, Paint & Masters** | Verified (unit + device) | Freehand → RDP/Chaikin → 3D mesh, raster/vector layers, 6-stage Masters guide, `.OBJ`/`.MTL` export, live `CAB-01` 7-D SI & 4-View mm audit (`SenviaCadCab01PipelineBridge`) |
| **Sub-480p Displays & Cell-Phone Robot** | Verified (unit + device) | 9 profiles (`16×2` LCD to `480×320` HVGA), 1,024 B SSD1306 GDDRAM + `.ino` high-Z deadman reflex spine, passive `UNDETERMINED_ABSTAIN` self-discovery (`SenviaEmbeddedDisplaysAndCellRobot`) |
| **Predicate Timelines & `r7` Foundations** | Verified (unit + device) | 27+ cross-referenced timeline entries, 8 composite context frames (`talos_talus`, etc.), 8 new foundational works (Aesop, Talos, Ethics, Psych, van Loon, Glass, Chemistry, Backyard) + PG downloads |
| **Sentia Instructable & Creative Backend** | Verified (unit + device) | 17 tools including `system_navigate_or_command`, `epistemic_self_discover`, `library_query_predicate_timeline`, `cad_sketch_profile_to_3d`, `cad_audit_active_drawing`, `creative_compose_expression` |
| **Cluster Mesh (`:8105`), NBNS & NAS** | Self-Tested (LAN prototype) | Python/C11 self-test passes; deterministic IP & 16 MB confined NAS; lacks mTLS/per-node auth tokens |
| **Linux 4-Distro ISO Builder (`linux/`)** | ISO Mastered (Boot Unproven) | Verifies ISO-9660 size & `CD001` signature; **end-to-end QEMU & bare-metal boot NOT yet proven** |
| **Sentia AI / Phase 0 Router** | Implemented / Local-First | Persistent WebUI sessions + RAG QuickNav map; external LLM/llama.cpp weights downloaded separately |
| **Windows Native Port** | Planned | Not started; architecture targets portable Python/C11 core |

---

## 4. Known Gaps & Prioritized Engineering Roadmap

### P0 — Verification & Boot Integrity
1. **Prove Linux Distribution Bootability:** Run automated QEMU BIOS/UEFI boot tests for `x86_64-l64-601`, `macmini-lts-x64`, and `x86-lhpup-503`, plus real SD-card firmware/kernel/initramfs validation on Raspberry Pi hardware (`rpi-arm64`). Fail the build when mandatory boot artifacts are missing instead of emitting warnings.
2. **Cluster Mesh Security Hardening:** Add mutual TLS (mTLS) or per-node Ed25519/HMAC capability tokens, explicit workspace sandboxing, CPU/RAM quotas, and rate limiting on `:8105`.

### P1 — Audio, Graphics & CAD Depth
3. **Full SMF Type-1 Multi-Track Playback & `.sf3` Support:** Expand `SenviaMidiCodec` beyond 3-layer reduction to preserve arbitrary polyphonic SMF Type-1 tracks, tempo maps, pitch-bend curves, and optional Ogg-Vorbis `.sf3` decoding.
4. **SF2 Envelope & Modulation Depth:** Add full `volEnv`/`modEnv` AHDSR generators, stereo sample pairs, pan/reverb sends per zone, and round-robin velocity layers in `SenviaInstrumentPackManager`.
5. **GLSL PBR / UV Textured Rendering in CAD & Grove:** Bind `map_Kd` painted textures directly into live GLES shaders with normal/roughness maps and real-time shadow cascades.

### P2 — Cross-Platform & Physical Hardware
6. **Hardware Sensor / GPIO / OBD-II Validation:** Bench-test `senvia-xfce-ctl`, RPi GPIO telemetry, and Bluetooth OBD-II PIDs across multiple vehicles/adapters.
7. **Windows Port:** Extract portable C11/CMake targets (`senvia_cluster_scheduler`, `senvia_quadrivium_grove`) and package the Python Cluster/Studio tools for Windows 11.
8. **Reproducible CI Releases:** Pin toolchain versions, publish reproducible build attestations with checksums, and gate releases on verified boot + audio underrun tests.

### Completed Architectural Milestones (v1.8.5)
- **18-Area (`6×3`) Open World & 9 World Heritage Locales:** Every heritage monument occupies its own sector with auto-synced real-sky ephemeris and dry graded pads.
- **Time & Materials Craft Lineage (Ch. 5–8):** `SenviaStewardshipCraftAndScriptorium` connects Flax→Linen, Molted Feather Quill / Reed Qalam, Rag/Mulberry Paper & Ink Manuscripts, and Woodblock/Movable-Type Broadsheets.
- **Senvia Stylus Studio (`SSD-001`):** Modular overlay + pure-Kotlin `senvia.stylus.document.v1` core + decoupled Grove/CAD/opt-in Alpheu-Vision adapters + Linux companion (`linux/senvia_stylus_studio.py`). See [`docs/architecture/STYLUS_STUDIO_PLAN.md`](architecture/STYLUS_STUDIO_PLAN.md).
- **Integrated Core Packages & Keep/Drive Applicability Engine:** Shared pure-C11 `senvia_tvm_shinbashira.c` (Linux + Android NDK JNI) and pure-Kotlin `SenviaIntegratedCorePackages.kt` integrating TVM/VISA, Shinbashira Kuramoto damper + SWSR NPU ring + `BloomEngram`, TLA+ `SenviaAllocator`, `SNV_SFS`, `SpectralALU`, SAT SQL seeds, `linux/proto/`, `linux/core_packages/`, and offline Keep/Drive classification. See [`docs/architecture/INTEGRATED_CORE_PACKAGES_AUDIT.md`](architecture/INTEGRATED_CORE_PACKAGES_AUDIT.md).
- **Android RAM-Backed Modular `SNV_SFS` Workspace Engine & Sanctuary Traversal Dropdown:** Off-heap `DirectByteBuffer` `.snvsfs` packs (`01..05`) accelerating Grove SQLite (`GroveLocusRepository.listWorks` + adaptive RAM PRAGMAs) and `6×3` Sanctuary sector traversal (`[RAM-SFS]` cache hits), paired with anonymous POSIX `mmap` native benchmarking and `SanctuaryTraversalDropdownMenu` replacing incremental biome cycling.
