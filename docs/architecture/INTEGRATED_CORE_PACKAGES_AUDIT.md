# SenviaOS Integrated Core Packages — Context & Applicability Audit (`v1.8.3`)

**Audit Date:** 2026-12-28
**Target Baseline:** SenviaOS `v1.8.3` (`versionCode = 213`, Android + 4-target Linux)
**Inspected Local Mirror:** `/Users/Admin/Desktop/senviaos_integrated_project_v2.5.0 (2)`
**Cloud Drive / Keep Status:** No local Google Drive mount (`/Users/Admin/Library/CloudStorage/`) or Google Keep Takeout export was found on disk during this audit. The built-in `SenviaKeepAndDrivePackageIngestor` classifies any future user-provided Keep Takeout JSON/HTML/MD/TXT export or Drive folder offline and refuses superseded/foreign payloads via `UNDETERMINED_ABSTAIN`.

> [!NOTE]
> The source mirror's `senvia_config.json` still reported `"version": "1.5.0"`. When integrated into `linux/core_packages/senvia_config.json`, the metadata version was synced to `"1.8.3"` to match the active release baseline.

## 1. Subsystem Applicability Matrix

| Source Component (`v2.5.0` Mirror) | Verdict | Target Location in SenviaOS `v1.8.3` | Notes & Rationale |
| --- | --- | --- | --- |
| `visual_compiler/` (`senvia_compile.py`, `senvia_disasm.py`, `tvmvm.py`, `tvmtestsuite.py`, `*.sasm`, `tvm_vm.cpp` logic) | **Integrated** | [linux/core_packages/visual_compiler](file:///Users/Admin/SenviaOS-v1.7.8/linux/core_packages/visual_compiler), [senvia_tvm_shinbashira.c](file:///Users/Admin/SenviaOS-v1.7.8/linux/src/senvia_tvm_shinbashira.c), [SenviaIntegratedCorePackages.kt](file:///Users/Admin/SenviaOS-v1.7.8/SenviaOS/app/src/main/java/com/senvia/workspace/core/SenviaIntegratedCorePackages.kt) | Clean 3-byte `SNVA` bytecode & Triadic-Vector (`0xA1..0xFF`) sandbox with 256 B memory, page-protection traps, privilege-reduction guard, and 1,000-cycle timeout. |
| `senviaos_kernel_specification.md` & `src/{senvia_core.hpp, senvia_npu_coprocessor.hpp, senvia_execution_dispatcher.hpp}` | **Integrated** | [SHINBASHIRA_KERNEL_SPEC.md](file:///Users/Admin/SenviaOS-v1.7.8/docs/architecture/SHINBASHIRA_KERNEL_SPEC.md), [senvia_tvm_shinbashira.c](file:///Users/Admin/SenviaOS-v1.7.8/linux/src/senvia_tvm_shinbashira.c), [SenviaIntegratedCorePackages.kt](file:///Users/Admin/SenviaOS-v1.7.8/SenviaOS/app/src/main/java/com/senvia/workspace/core/SenviaIntegratedCorePackages.kt) | Shinbashira Kuramoto out-of-phase jitter damper (`>2.5×` reduction), 64-byte aligned 16-slot lock-free SWSR NPU ring, and `BloomEngram` `< 0.40f` pruner ported to pure ISO C11 and Kotlin. |
| `tla_spec/` (`SenviaAllocator.tla`, `.cfg`, `senviaos_code_mapping.md`) | **Integrated** | [docs/architecture/tla_spec](file:///Users/Admin/SenviaOS-v1.7.8/docs/architecture/tla_spec), C11 & Kotlin allocator verifiers | Durable write-ahead journal crash/recovery model enforcing `NoContradiction`, `NoDoubleAlloc`, `NoDoubleFree`, and `DurableInvariant`. |
| `senvia_sfs/` (`senvia_sfs.hpp`, `senvia_sfs_verify.cpp`) | **Integrated (Namespaced)** | C11 & Kotlin `SNV_SFS` engine | Magic `0x534E56AA`, seed `0xA3F1C9B7`, Xorshift64 `liveness_hash`, shorthand classes `0x01..0x05`. Explicitly namespaced as `SNV_SFS` to distinguish it from Linux Mariner SquashFS `.sfs` OS layers. |
| `physical_compute/spectrum_manager.py` & `senvia_config.json` & `etc/registry.map` | **Integrated** | [linux/core_packages/physical_compute/spectrum_manager.py](file:///Users/Admin/SenviaOS-v1.7.8/linux/core_packages/physical_compute/spectrum_manager.py), [senvia_config.json](file:///Users/Admin/SenviaOS-v1.7.8/linux/core_packages/senvia_config.json), [hardware_registry.map](file:///Users/Admin/SenviaOS-v1.7.8/linux/core_packages/hardware_registry.map) | Deterministic `SpectralALU` (`2.45 GHz`, `40 MHz` span, `8×5 MHz` lanes, `20 dB` pilot SNR, seed `0xA3F1C9B7`) verified in both Python and Kotlin. |
| `db/{schema.sql, models-seed.sql}` | **Integrated (Seeded)** | [sat_lineage_schema_v2_5.sql](file:///Users/Admin/SenviaOS-v1.7.8/SenviaOS/app/src/main/assets/grove/seed/sat_lineage_schema_v2_5.sql), [models_seed_v2_5.sql](file:///Users/Admin/SenviaOS-v1.7.8/SenviaOS/app/src/main/assets/grove/seed/models_seed_v2_5.sql) | SAT lineage SQL schema (`authority_state='observed' | 'proposed'`) preserved alongside existing Grove SQL seeds. |
| `grpc_layer/{senvia_rpc.proto, senvia_routing_decision_tree.svg}` | **Integrated (Spec)** | [docs/architecture/proto](file:///Users/Admin/SenviaOS-v1.7.8/docs/architecture/proto) | Interface specification and routing diagram only (no external gRPC runtime bloat added to Android APK). |
| `proto/` & `docs/README_proto.md` | **Integrated** | [linux/proto](file:///Users/Admin/SenviaOS-v1.7.8/linux/proto) | Minimal bare-metal x86 `SenviaOS Proto (v0.0.1)` boot/kernel/glyph-fs reference sources for Linux/QEMU experimentation. |
| `alpheu_vision/resonantnlppro.hpp` | **Ported (Algorithm)** | Kotlin `TrigramKneserNey` in [SenviaIntegratedCorePackages.kt](file:///Users/Admin/SenviaOS-v1.7.8/SenviaOS/app/src/main/java/com/senvia/workspace/core/SenviaIntegratedCorePackages.kt) | Trigram Kneser-Ney smoothing (`D = 0.75`) coherence scorer used for local text/note scoring without C++ STL dependencies. |
| `SenviaShell-v1.7.2..1.7.5*.apk` (10 duplicate APKs, >100 MB each) | **Excluded** | — | Superseded legacy releases; exceed GitHub 100 MB file ceiling and duplicate `prebuilt/SenviaShell-v1.7.8-universal.apk`. |
| `bin/*` (precompiled Mach-O binaries + `senvia_proto.img`) | **Excluded** | — | Host-specific binaries; replaced by reproducible C11 builds via `linux/Makefile` and Android NDK `CMakeLists.txt`. |
| `*.tar.gz` nested archives (`alpheu_vision_*.tar.gz`, etc.) | **Excluded** | — | Nested binary archives violate clean VCS hygiene and duplicate text sources. |
| Unity `MonoBehaviour` scripts (`JitterCollector.cs`, `unity_fluids/*.cs`) | **Excluded** | — | Foreign engine scripts superseded by SenviaOS's native 3D `AirThermoSolver` and OpenGL ES 2.0 render core. |
| `.DS_Store`, `__pycache__`, `*.pyc`, `*.backup.*`, standalone Dec 17 Braille scripts | **Excluded** | — | Ephemeral caches or superseded experiments (live Braille output lives in `linux/src/senvia_quadrivium_grove.c`). |

## 2. Google Keep & Drive Ingestion Policy

1. Users can export Google Keep notes (Google Takeout `.json`, `.html`, `.md`, or `.txt`) into local storage (e.g., `/sdcard/Senvia/Keep/` or `/sdcard/Download/`).
2. `SenviaKeepAndDrivePackageIngestor` classifies each file/note into one of:
   - `APPLICABLE_CORE_MODULE`
   - `KEEP_ARCHITECTURAL_NOTE`
   - `KEEP_STYLUS_OR_GROVE_SCROLL`
   - `SUPERSEDED_LEGACY_BINARY` *(refused)*
   - `NON_APPLICABLE_FOREIGN_ENGINE` *(refused)*
   - `UNDETERMINED_ABSTAIN` *(refused — human review required)*
3. Only `APPLICABLE_CORE_MODULE`, `KEEP_ARCHITECTURAL_NOTE`, and `KEEP_STYLUS_OR_GROVE_SCROLL` records can be ingested into Grove scrolls/notes; superseded binaries, Unity scripts, and ambiguous notes are strictly abstained.

## 3. Verification Checkpoints

- Linux C11 & Python: `make -C linux test && python3 linux/os_builder/verify_os_builder.py`
- Android NDK C11 (`-Wall -Wextra -Werror`) + JVM tests: `./build_senviaos_debug.sh testDebugUnitTest`
- CLI/Shell: `senvia-core status|tvm|shinbashira|tla|sfs|spectrum|scan [dir]`
- Zero-screenshot ADB: `./tools/senvia_adb_ctl.sh core verify`, `./tools/senvia_adb_ctl.sh core keep_scan`, `./tools/senvia_adb_ctl.sh nav core_packages`
- Sentia Tool: `integrated_core_verify_or_ingest`
