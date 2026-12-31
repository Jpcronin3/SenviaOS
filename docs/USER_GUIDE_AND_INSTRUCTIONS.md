# SenviaOS v1.8.6 — User Guide & Operating Instructions

> **Active Package:** `SenviaOS/` (`versionName = "1.8.6"`, `versionCode = 216`, `minSdk = 28`, `compileSdk = 34..36`, ARM64 NDK C11)
> **Legacy Fallback:** `SenviaShellApp/` (`v1.7.8-universal`, `versionCode = 208`) remains untouched in-tree for rollback safety.

---

## 1. Quick Start — Build, Verify & Install

### Android (`SenviaOS` Debug APK)
```bash
# Run JVM unit tests (DSP speed, LR2 limiter, SF2 pack bake/parse, S³ glome, <100-decl guard, heritage & eco)
./build_senviaos_debug.sh testDebugUnitTest

# Build stripped debug APK & install directly over USB ADB
./build_senviaos_debug.sh assembleDebug --install

# Or install the prebuilt APK manually
./install_any_android_adb.sh
```
The build script automatically locates JDK 17–21 and Gradle 8.9 (`~/.senvia-android-sdk/gradle-8.9/bin/gradle`), emits `prebuilt/SenviaOS-1.8.6-debug.apk`, and verifies SHA-256 integrity.

## 1b. New v1.8.5 Operator Controls
- **Sentia Core Mind Triad State Space & Key/Legend:** Home Panoramic Core Tile expanded to `206dp` with an integrated bottom Key/Legend strip, radial attention-certainty arc ring, larger `16×7` Braille / `26×20` pixel Heart & QRS-T ECG trace. Tap the tile (or open `QuickNav -> World & Guides -> Sentia Triad State Space & Key` / `sentia_mind`) for the `232dp` Deep Inspector with `S_env[6D]`, `S_user[10D]`, `S_sys[6D]` vector banks, `32`-step trajectory sparkline, full Key/Legend cards, and 6 deterministic self-test scenarios. Zero-screenshot CLI: `./tools/senvia_adb_ctl.sh mind {status|scenario <id>}`.
- **Interactive World Atlas & Prerequisite Lexical Timeline:** Open `QuickNav -> World & Guides -> World Atlas & Global Lineage` (`atlas`), Grove Library **`🗺 World Atlas`**, or **`⏳ Timelines`**. Drag to shift meridian (Robinson Map) or rotate **3D Orthographic Globe**, toggle 18 biome/heritage pins, historic navigation routes, and global communication/fiber arcs, tap any pin to **`🧭 Traverse Sanctuary Here`**, and inspect the 16-node Simple-Machines-to-One-World lexical DAG (`associatedWord`, `lexicalWhyNeeded`, `whatWasLearned`, `prerequisiteIds`). Zero-screenshot CLI: `./tools/senvia_adb_ctl.sh atlas {status|lineage [MACHINES|ATLAS_NAV|ONE_WORLD]}`.
- **Sanctuary Grove Compact Bottom Bar:** Shortened dropdown labels to **`🧭 Area ▾`** and **`⚙ Tools ▾`** for zero-ellipsis readability at compact density overrides (`271 dpi`).
- **Live CAB Builds:** Open `QuickNav -> CAD & CAB -> Live Build: Desert Adobe Hut / Salish Longhouse / Giza Pyramid`, tap `▶ Watch Live Build` inside CAB Designer, or trigger via ADB: `--es senvia_cmd "cab_live_build:sonoran_desert_adobe_hut"`.
- **Field Guides & World Heritage:** Open `QuickNav -> World & Guides -> Field Guides & Handbooks (6 Vols)` or place a heritage monument in Sanctuary Grove (`--es senvia_cmd "heritage:giza_pyramid_complex"` / `stonehenge_sarsen_trilithon` / `paleolithic_cave_fresco` / `none`).
- **Foldable & Watch Homescreen Modes:** Switch under `QuickNav -> Sys & Form` or `--es senvia_cmd "form_factor:foldable"` / `watch` / `auto`.
- **33 Human Languages (European, RTL, Asian & African):** Adds `nl-NL`, `pl-PL`, `el-GR` (Greek phonetic fallback), `sv-SE`, `uk-UA` (Ukrainian Cyrillic phonetic fallback), `cs-CZ`, `ro-RO`, `hu-HU`, `nb-NO` (`no`/`nob` alias), and `fi-FI` alongside Hebrew `he-IL`, Yiddish `yi-001`, Korean, Thai, Vietnamese, Filipino, Swahili, Amharic, Yoruba, Zulu & Hausa.
- **12 Connected Biomes (`4×3`), 8 World Heritage Locales & Adapted Fauna:** Adds **African Acacia & Baobab Savanna**, **Khasi Hills Living *Ficus elastica* Root Bridge Forest**, and **Deccan Carved Stone Temple** (`biome:african_savanna`, `biome:india_root_bridge`, `biome:india_carved_temple`), plus **Ellora Kailasa Rock-Cut Temple** & **Meghalaya Double-Decker Living Root Sanctuary** (`heritage:ellora_kailasa_rock_temple`, `heritage:meghalaya_living_root_sanctuary`). Desert fox adapts to **Desert Coyote**; Savanna & India spawn Impala, Jackal, Crowned Crane, Chital Deer, Bengal Fox & Peafowl.
- **Composite Image Modeling (`Img→CAB/CAD`):** Open `QuickNav -> CAD & CAB -> Img→CAB/CAD Modeling`, tap **`🖼 Img→CAB`** inside CAD Studio, call Sentia tool `composite_image_to_cab_cad_workflow`, or run `./tools/senvia_adb_ctl.sh img_model indian_temple_lotus_frieze:planar_frieze`. Supports `planar_frieze`, `cylindrical_column`, and `solid_shell` watertight layouts.
- **Enterable Vernacular & World Heritage Interiors:** All 12 biome structures and 8 World Heritage monuments have solid perimeter walls/pillars, open `+Z` doorways, automatic roof cutaway, and furnished interiors. Test quickly via `--es senvia_cmd "enter_building:outside|inside|wide|pavilion|bridge"`.
- **SentiaCore 0-Hz Eco Pause:** Toggling SentiaCore OFF halts `SenviaTelemetry` `/proc` polling (`0 Hz`), stops idle VDJ clock & Cluster workers, and reduces procedural texture resolution via `AdaptiveEnvironmentGovernor`.
- **Universal Peripherals, Bidirectional Braille, Blind TTS & "Worth Saying" Gate (`braille`):** Open `QuickNav -> Sys & Form -> Braille, HID & Blind TTS`, call Sentia tool `braille_and_advisement_bridge`, or run `./tools/senvia_adb_ctl.sh braille {status|translate|chord|posture|eval}` (and `python3 linux/senvia_braille_hid_pipeline.py --self-test` on Linux):
  - **5 Transport Families (+ Virtual Loopback):** USB Serial/CDC (`FTDI`, `CP210x`, `CH340`, `PL2303`, `Arduino`, `ESP32`, `RP2040`), USB HID Usage Page `0x41` + external keyboards, USB Parallel IEEE-1284 Centronics embossers (`GET_PORT_STATUS`, `.BRF` export with `0x0C` Form Feed), Bluetooth Classic SPP (`00001101-...`), and BLE GATT (`0x1812` HOGP / `6E400001` NUS / `0x180D` HRS), plus `VIRTUAL_40_CELL_LOOPBACK`.
  - **Braille Grades & Perkins Input:** Bidirectional `UEB Grade 1`, `UEB Grade 2` contractions, lossless `8-Dot Computer / .BRF`, and `Intl (He/Ar/El/Cyr)` tables; ergonomic touch Perkins 8-dot chord pad & hardware keyboard `F D S | J K L` (`A`=Dot 7 Backspace, `;`=Dot 8 Submit) with TTS dot/word echo.
  - **"Worth Saying" Advisement Gate:** Evaluates `SAFETY_CRITICAL`/`USER_INVITED` overrides, suppresses `AMBIENT_TRIVIA` and low-confidence (`< 0.72`) guesses, respects occupation/typing interruption cost (`idle < 2.5s`), routes quiet tactile cues to Braille when appropriate (`BRAILLE_SILENT_CELLS_ONLY`), and applies exponential dismissal backoff across `silent`, `minimal`, `blind_nav`, and `socratic` postures.

### Linux / Raspberry Pi / Mac mini / Legacy x86 (`linux/`)
```bash
# Compile native C11 desktop & cluster tools + run unit checks
make -C linux all
python3 linux/senvia_cluster_mesh.py --self-test
python3 linux/os_builder/verify_os_builder.py

# Build all 4 distribution ISOs + downloadable ZIP + SHA256SUMS.txt
./linux/build_linux_distros.sh
```

---

## 2. Home Canopy Shell & SentiaCore 1-Tap Eco Suspend
- **HEX_CORE (Center Hex):** Tap to toggle **SentiaCore ON/OFF**. When OFF, SenviaOS suspends idle `SanctuaryGroveSimulation` stepping, pauses `GlyphstreamBus` (`STANDBY`), unregisters accelerometer/light/pose sensors, halts idle `natureTickRunnable`, and backs off `/proc` polling to 4 s to preserve battery.
- **QuickNav (`🧭`):** Opens canonical routing across all modules (`home`, `grove`, `cad`, `cad_sketch`, `cad_paint`, `cad_masters`, `audio`, `midi_walkthrough`, `flight`, `drive`, `space`, `mech`, `reef`, `cluster`, `nas`, `sentia`, `files`, `guard`, `cfg`).
- **CFG Tab:** Contains display/font/theme settings, `CREDITS` (`credits.7.txt`), and the **Square Donate Card** (`https://square.link/u/v6iReS0g?src=embed`).

---

## 3. Sanctuary Grove 3D Open World (9 Connected Biomes)
- **Navigation & Traversal:**
  - **Tap-to-Walk:** Tap any ground location to spawn an animated cyan-gold ripple target; the steward walks with tangential obstacle avoidance and smooth arrival.
  - **Thumbstick:** Uses camera-relative latched heading so steering stays predictable while turning.
  - **Gateways:** Walk through any of the 4 cardinal overgrowth tunnel arches (`4.6 m × 3.8 m × 2.95 m`) to transition seamlessly across the `3×3` biome grid (including the **Salish Coastal Estuary** south of the Grove).
  - **Boating → Submersible Reef:** Walk onto the Salish pier to board the boat and dive into the Underwater Reef simulation.
- **Brass Lantern & Fuel:**
  - Toggle the lantern **ON/OFF** from the Grove HUD (or via ADB `cmd lantern_on` / `lantern_off`).
  - Lantern state is governed by `StewardLanternLighting.fuelLevel01`: lighting burns fuel continuously; extinguishing halts burn and turns off the warm isotropic radial glow and mist scattering. Refill at the Grove camp lamp station when fuel runs low.
- **Sky & Celestial Projection:**
  - Displays real-time **5,044 ESA Hipparcos stars**, Sun, Moon phase, visible planets, and the **NASA SVS #4851 Milky Way** lifted onto an antiglobular `S³` glome quaternion so sky orientation interpolates smoothly across global biomes.

---

## 4. Simulators Studio
All 5 simulators share `SenviaUnifiedRenderCore` (`SenviaFrustum3D`, `SenviaAtmospherePalette`, real-time J2000 skymap):
- **Flight Simulator:** Dual `L|R THR` throttle quadrant sits immediately left of the right control D-pad. Features wing/pitot **De-Icer** toggle, realistic horizon/cloud ceiling, and above-cloud night stars.
- **Track Car Drive Sim:** Shared real-time horizon skymap and procedural track surface.
- **Orbital ISS Space Sim:** Anchored laterally to the J2000 Milky Way and solar system ephemeris; all 8 ISS Solar Array Wings, Zvezda twin wings, and 3 Lunar Colony arrays run true 2-DOF Sun tracking (`computeSunTrackingSolarWingBasis`).
- **MechWarrior Combat Sim:** Extended ground plane reaching all prop silhouettes inside dense atmospheric fog (no starfield bleed).
- **Underwater Reef & Submersible:** Connected south of the Salish Coastal Estuary with volumetric kelp/fish/wreck rendering.

---

## 5. Wavefront `.OBJ` CAD Studio, Masters & Texture Suite
- **2D→3D Sketchpad & Lathe (`cad_sketch`):** Draw a profile with finger or stylus; RDP/Chaikin curve smoothing converts it into a 360° **Lathe**, **Extrude**, or **Swept Tube** watertight mesh.
- **First-Principles Raster, Vector & Texture Studio (`cad_paint`):** Multi-layer Porter-Duff raster brush/fill layers, De Casteljau Bézier & C¹ Catmull-Rom parametric vector splines, toroidal fBm/Voronoi procedural generators, Sobel `∇h` normal map filter, hardware stylus pressure & palm rejection, UV `map_Kd` PNG export, and `.MTL` material generation.
- **Masters of CAD 6-Stage Guide (`cad_masters`):** Step through Vitruvius/da Vinci proportion, Monge 4-view orthographic blueprint (`TOP/FRONT/RIGHT/ISO`), Bezier airfoil loft, Bauhaus enclosure, watertight manifold checks, and Senvia textured `.OBJ` export.
- **Viewpoints & Grove Bridge:** Switch between Perspective Orbit, Front, Right, Top, and 4-View Blueprint; export props straight into the Sanctuary Grove.
- **ARK-64 Optical Encoding:** Encodes binary payloads as reversible `64 = 4×4×4` triadic RGB color grids (`6 bits/state`, scalable from 3-bit Base-2 up to 24-bit full RGB).

---

## 6. Engine Ear, MIDI Studio & SoundFont2 (`.SF2`) Instrument Packs
### Why `v1.8.2` Fixed Static & Distortion
Earlier builds ran `sin()`/`tanh()`/`exp()`/`Math.pow()` per sample across 18 synth presets, 8 drum voices, and a 16-band spectrum bank inside the Java DSP thread (`93.1%` CPU on Moto G Stylus, causing `+21,561` underrun frames/sec). `v1.8.2` introduces:
- **Fast-LUT DSP** (`FAST_SIN_4096`, `MIDI_HZ_128`, `SEMI_RATIO_49`, rational Padé `fastTanh`, hoisted loop invariants, 4th-sample analyzer bank, `4×` AudioTrack buffer).
- **Zero-Aliasing Drums:** Replaced the `RIMSHOT` envelope-rate sine (`~413 kHz` alias) with continuous phase accumulators and smoothed the `HANDCLAP` burst gate.
- **Idle Auto-Sleep:** After 20 silent blocks, `senvia-midi-dsp` pauses `AudioTrack` and sleeps (`24 ms` polling), dropping idle CPU to `~0%`.
- **Clean Headroom & Limiter:** Default Drive `0%`, Phaser `0%`, Flanger `0%`, Delay `3%`, Reverb `6%`, plus a polarity-aligned **Linkwitz-Riley 2nd-order (LR2)** 3-band limiter (`230 Hz / 2.8 kHz`) and 20 Hz stereo DC blocker.

### Using SoundFont2 (`.SF2`) Instrument Packs
Tap **`📦 Packs`** inside the Engine Ear MIDI Workstation (next to `All 18 Specs...`):
1. **Built-in Fast-LUT Synth (v1.8.5):** Zero-network, ultra-low-latency synthesized voices & drums.
2. **Bake & Activate Offline Studio Pack:** Instant local generation of `senvia_studio_baked.sf2` (zero network required) with looped pads/organ, piano/bass/lead zones, and 8 drum voices.
3. **Download `VintageDreamsWaves-v2.sf2` (315 KB):** Classic synth bank with 136 presets including GM TR-808 & TR-909 drumsets.
4. **Download `TimGM6mb.sf2` (5.7 MB):** Complete 128-instrument General MIDI acoustic bank (MuseScore / pretty-midi mirror).
5. **Local `.sf2` Files:** Copy any SoundFont 2.01 (`.sf2`) file into `Audio/InstrumentPacks/` or `/sdcard/Download/` and pick it from the dialog. *(Note: Vorbis-compressed `.sf3` files are not supported by the pure-Kotlin PCM `.sf2` parser.)*

When an `.sf2` pack is active, both the **MIDI Workstation** and **SenviaAudioPlayer** route `.mid` playback through `EngineEarMidiEngine` so every song uses the loaded SoundFont2 bank.

### Masters of Music 6-Stage Walkthrough
Inside Engine Ear, open the **Masters Walkthrough** to step from Stage 0 (clean slate `-6 dBFS`, `100 BPM`) through Stage 5 (`00_masters_basic_song_etude.mid`, full `I–vi–IV–V` 4-bar cadence with register separation across V1 Bass, V2 Keys, V3 Lead, and Studio Kit).

### VDJ Multi-Codec Audio & Video Mixer (`vdj`)
Both dual decks (Deck A & Deck B) use a 4-tier decoder stack shared with `SenviaAudioPlayer` fallback playback:
- **Tier 1 (`MediaPlayer`) & Tier 2 (`MediaExtractor` + `MediaCodec` + `AudioTrack`):** `MP3`, `MP2`, `OGG`/`OGA` (Vorbis & Opus), `OPUS`, `FLAC`, `M4A`/`AAC`/`ALAC`, `AMR`/`AWB`, `AC3`/`EAC3`, `MP4`/`M4V`, `MKV`, `WEBM`, `MOV`, `3GP`, `TS`/`M2TS`, `OGV`, `WMV`/`ASF`.
- **Tier 3 (Pure-Kotlin Streaming Demuxers):** `RIFF AVI`/`DIVX` (`MJPG`, raw `RGB`/`BGR`/`YUY2`/`UYVY`, `MP4V`/`XVID`/`DIVX`/`H264`/`HEVC`/`VP8`/`VP9` + PCM/float/A-law/μ-law/IMA-ADPCM/MP3/AAC/AC3), `FLV` (AVCC→Annex-B H.264 + AAC/MP3), and extended `WAV` / big-endian `AIFF`/`AIFC` / Sun `AU`.
- **Tier 4 (Pure-C11 Native MPEG-1/2 Decoder in `libsenviapty.so`):** `MPG`/`MPEG`/`M1V`/`M2V`/`M2P`/`VOB` MPEG-1/2 PS & ES video (I/P/B reordering, half-pel MC, float-exact 8×8 IDCT, BT.601 YUV→RGBA8888) and Layer II `MP2` 32-subband PQMF audio.
- **Visuals & ADB Control:** Video renders on GLES3 `samplerExternalOES` or Y-flipped `GL_TEXTURE_2D` software frames; audio decks render spinning DJ vinyl platters with 16-band radial spectrums and embedded cover art. Script decks live with `./tools/senvia_adb_ctl.sh nav vdj` and `cmd vdj_load_a:<path>`, `vdj_load_b:<path>`, `vdj_status`, `vdj_stop`.
- **Linux Desktop Parity (`linux/senvia_vdj_midi_studio.py`):** Serves Range-seekable native audio/video plus `/api/media_list`, `/api/probe`, and optional live `ffmpeg` transcoding for legacy containers on port `:8098`.

---

## 7. Sentia AI, RAG & Heritage Library
- **WebUI (`sentia`):** Persistent chat sessions, unsent draft saving, optional Thinking cards, and Phase 0 provider routing (local llama.cpp / LAN Ollama / optional web providers under Guard trust boundaries).
- **QuickNav RAG Map:** `SenviaQuickNavAndAdbStream.buildSentiaRagSystemMap()` exposes live routes, manuals, lantern fuel, MIDI RMS/peak/underruns, active `.sf2` pack, and cluster node count directly to Sentia.
- **In-App Manuals:** Open Docs to read `MAN(1) SENVIA`, `USER GUIDE (v1.8.6)`, `MAN(1) EAR/MIDI`, `MAN(7) MUSIC MASTERS`, `MAN(7) CAD & DESIGN MASTERS`, `MAN(8) GUARD`, `CREDITS`, and the Heritage Covenant.

---

## 8. Sovereign Compute Cluster Mesh, NetBIOS Discovery & NAS (`:8105`)
```bash
# Start a Linux cluster node with deterministic IP, RFC 1002 NBNS discovery & 16 MB confined NAS
python3 linux/senvia_cluster_mesh.py --node-name macmini-01 --port 8105

# Verify protocol, path confinement & NetBIOS self-test
python3 linux/senvia_cluster_mesh.py --self-test
```
- **Android UI:** Open QuickNav → **`cluster`** or **`nas`** to view peers, configure deterministic cluster subnet/IP assignments, toggle worker participation, and browse the sandboxed NAS share.
- **Cluster Controller CLI:** `./linux/bin/senvia-cluster-ctl` manages start/stop/status on Linux nodes.

---

## 9. Zero-Screenshot ADB Debugging (`tools/senvia_adb_ctl.sh`)
```bash
./tools/senvia_adb_ctl.sh nav audio
./tools/senvia_adb_ctl.sh cmd stream_on
./tools/senvia_adb_ctl.sh cmd midi_play_stage_5
./tools/senvia_adb_ctl.sh cmd pack_download_vintage   # or pack_bake_studio / pack_synth
./tools/senvia_adb_ctl.sh stream                      # live JSON + ASCII EQ + waveform sparklines
./tools/senvia_adb_ctl.sh cmd dump_state
./tools/senvia_adb_ctl.sh cmd midi_stop
```
Key JSON fields on `SENVIA_STREAM`: `midi_underruns`, `midi_pack`, `midi_rms_dbfs`, `midi_peak_dbfs`, `midi_clip_samples`, `midi_mb_low_gr_db`, `eq_ascii`, `wave_ascii`, `grove_lantern_lit`, `grove_fuel_pct`, `cluster_nodes`.

---

## 10. Sub-480p Embedded / Arduino Displays & Cell Phone Robot Epistemics
- **9 Sub-480p Display Profiles:** Below `800×480`, SenviaOS supports `16×2` & `20×4` HD44780 LCDs, `84×48` PCD8544 SPI, `128×32` & `128×64` SSD1306 I²C/SPI OLED (`1,024`-byte vertical-page GDDRAM `.h` export), `160×128` ST7735 QQVGA, `240×240` ST7789 IPS, `320×240` ILI9341 QVGA, and `480×320` ILI9488 HVGA (mirrored in `linux/bin/senvia-display-ctl` and `generate_senvia_xfce_assets.py`).
- **Non-Assuming Self-Discovery (`Who Am I / Where Am I / What Could I Do`):** Open QuickNav → **`robot`**, tap **`🤖 Who/Where/What (Robot)`** inside Sentia's `What?` tab, or run `/whoami` / `cmd whoami_report`. Passive inspection checks device specs, memory, battery, sensor descriptors, and USB MCU VID/PIDs without toggling unmapped pins blindly. Unverified actuation returns **`UNDETERMINED_ABSTAIN`** with explicit `refusedAssumptions`.
- **Safe Arduino Reflex Spine Export:** Generates `senvia_cellbot_reflex_spine.ino` (all actuation pins boot high-Z `INPUT`, `250 ms` deadman timeout, `< 2 ms` bumper/cliff E-stop) and `senvia_oled_128x64_face.h` under `Hardware/CellPhoneRobot/`.

---

## 11. Foundational Library, Predicate Timelines & Composite Contexts
- **New `r7` Foundational Works:** Adds Aesop's Fables, Talos & World Oral Traditions, Foundations of Ethics (*phronesis*, Stoic restraint, non-assuming covenant), Foundations of Psychology (William James, Gibsonian affordances, calibration), Hendrik Willem van Loon's *The Story of Mankind* (1921 PD), *Five Millennia of Glass*, *A Short History of Chemistry*, and *In Your Own Backyard & Field Naturalist Craft* — plus 6 Project Gutenberg / Internet Archive full-work links.
- **Cross-Referenced Predicate Timelines (`⏳ Timelines` tab / QuickNav `timelines`):** Every OpenLibre / LibreTexts OER entry is paired with at least one independent primary public-domain, historical monograph, or field-observation witness (`XREF ✓`).
- **Composite Framing Under Contexts:** Inspect concepts such as **Talos / Talus** (Crete bronze automaton myth ↔ talus scree geology ↔ astragalus ankle joint ↔ safe robotics), **Silica Glass & Lens**, **The Boy Who Cried Wolf**, and **The Crow & the Pitcher** across multiple simultaneous contexts.

---

## 12. CAB-01 ↔ CAD Drawings Pipeline & Sentia Instructable/Creative Backend
- **CAD Studio `🛡 CAB-01` Audit:** Tap `🛡 CAB-01` on the CAD viewpoint strip (or automatically upon building from **Sketch/Lathe** or **Paint/Digitizer**) to check watertightness, open boundary edges, Monge 4-View orthographic mm bounds, CoM stability, 3G handling FoS, `GroveCab01Gate` 7-D SI homogeneity (`m = rho * vol`, `p = f / area`, `p = rho * g * h`), and `UncertaintyVector5D` (elevating `uMeasurement` on raster-digitized contours until physical scale is confirmed). Audits log to `.jan/LEDGER.csv` and `PROVENANCE.md`.
- **Sentia Instructable Tools & Creative Synthesis:** Sentia understands `system_navigate_or_command`, `epistemic_self_discover`, `library_query_predicate_timeline`, `cad_sketch_profile_to_3d`, `cad_audit_active_drawing`, and `creative_compose_expression` (`midi_motif`, `cad_sculpture`, `ascii_fable`, `oled_128x64_face`), plus slash shortcuts `/whoami`, `/timeline <q>`, `/cab01 cad`, and `/create <midi|cad|fable|oled> <theme>`. Creative outputs are always labeled `CREATIVE_SYNTHESIS`.

---

## 13. QuickNav Access, Expanded Zero-Screenshot ADB (Guard, OBD & All Modules)
- **Where to Find QuickNav (`🧭`):**
  - Always visible on **Home Canopy Shell** (`🧭 QuickNav` top-right pill), **Simple Home dock** (`🧭 Nav`), and **WorkspaceNavBar** row 1 (`🧭Nav`) across every Activity.
  - Exposes all 29 canonical routes (including `cab_designer`, `circuit_lab`, `masters`, `abstain_walkthrough`, `obd`, `obd_dtc`, `apps`, `term`, `phone`), live `SENVIA_STREAM` toggle, and a **Dump All Modules JSON** button.
- **Zero-Screenshot ADB Controller (`tools/senvia_adb_ctl.sh`):**
  ```bash
  ./tools/senvia_adb_ctl.sh routes
  ./tools/senvia_adb_ctl.sh all                              # full JSON snapshot + filesDir report
  ./tools/senvia_adb_ctl.sh guard {status|posture|diagnose|eval|rule|connections|integrity}
  ./tools/senvia_adb_ctl.sh obd {status|sim_start|sim_cel|sim_stop|faults_on|faults_off|dtc_scan|dtc_clear|lookup <code>|elm <cmd>|log_start|log_stop}
  ./tools/senvia_adb_ctl.sh abstain {status|propose <boardId>|attest <boardId>}
  ./tools/senvia_adb_ctl.sh cab {status|design <archetype[:explode]>|refine <mode>}
  ./tools/senvia_adb_ctl.sh circuit {status|load <templateId>|solve|export}
  ./tools/senvia_adb_ctl.sh masters {status|pillar <1..7>}
  ```

---

## 14. `UNDETERMINED_ABSTAIN` Orientation, CAB Generative Assemblies, Circuit Lab & Masters Academy
- **Epistemic Abstain Walkthrough & Pinouts (`abstain_walkthrough` / `/abstain`):** 5-step explicit orientation guiding uncertain robot/hardware propositions through **6 common board pinout profiles** (Arduino Uno/Nano 5V, Mega 2560, ESP32 DevKitC 3.3V, RP2040 Pico, Raspberry Pi 40-pin, and Peripheral Bus Reference). Keeps `UNDETERMINED_ABSTAIN` until all 4 bench safety checkboxes are attested, issuing a deterministic **CRC-16** pin-map bundle.
- **CAB Multi-Level Generative Assembly Designer (`cab_designer` / `🏗 CAB Designer` chip / `/cab`):** Automatically selects hierarchy depth **`L0`..`L4`** by mechanical/electronic/optical/tooling complexity and walks 6 phases: *Idea → Napkin Sketch → Materials → Components & Depth → Plan of Manufacture (`Op 10..Op N`, BOM CSV) → Refine & Iterate (`Rev A → Rev B`)* with disjoint selectable sub-meshes in CAD Studio.
- **Circuit Design & Manufacturing Callout Lab (`circuit_lab` / `⚡ Circuit Lab` chip / `/circuit`):** 4 templates (`cellbot_power_and_estop`, `solar_lantern_charge_led`, `engine_ear_preamp_filter`, `obd_can_kline_interface`), piecewise-linear DC **Modified Nodal Analysis (MNA)** solver, **IPC-2221** trace width, ERC/DFM fault checks (plus demo fault injection), numbered gold callouts `①..⑧`, BOM/CPL/Netlist/Markdown/PNG export, and direct 3D PCB handoff into CAD Studio.
- **Masters of Arts and Sciences, Engineering and Design (`masters` / `🏛 Arts & Sci` chip / `/masters`):** 7-pillar unified academy and `MAN(7) ARTS, SCIENCES & ENG` (`docs/man/masters_arts_sciences.7.txt`) linking Vitruvius, Bach, Alhazen, Monge, Maudslay, Kirchhoff, and Aesop/Talos directly to live SenviaOS studios.

---

## 15. 18-Area (`6×3`) Open World, Craft Lineage (Ch. 5–8) & Senvia Stylus Studio (`SSD-001`)
- **18 Connected Biomes & 9 World Heritage Locales:** Walk East past Savanna/India into **Nile Giza Plateau**, **Anatolian Limestone Steppe**, **Aegean Olive Headland**, **Salisbury Chalk Downs**, **Dordogne Karst Valley**, and **Jiangnan Mulberry Paper & Woodblock Scriptorium** — crossing gateways auto-activates each sector's heritage monument and real sky ephemeris.
- **Time & Materials Craft Lineage (Ch. 5–8):** Gather flax → ret → spin → weave linen; collect naturally molted eagle feathers & cut river reeds into quill/qalam pens; pull deckle rag/mulberry paper & grind archival carbon ink to write manuscript folios; carve pearwood relief blocks, lock movable type, and pull printed broadsheets (`Grove/Manuscripts/`, `Grove/Broadsheets/`).
- **Senvia Stylus Studio (`stylus` / `✒ Stylus Studio`):** Pure-Kotlin vector ink workspace (`senvia.stylus.document.v1` `.senvia-ink.json` + `.svg`), active stylus pressure/tilt/palm rejection with touch/mouse fallback, 4 historical paper substrates, 4 Grove curriculum exercises, 2D→3D CAD export, strictly opt-in local Alpheu-Vision inspection, and portable Linux companion `python3 linux/senvia_stylus_studio.py --self-test`. See [`docs/architecture/STYLUS_STUDIO_PLAN.md`](architecture/STYLUS_STUDIO_PLAN.md).
- **Zero-Screenshot ADB Craft & Stylus Commands:** `./tools/senvia_adb_ctl.sh cmd craft_status`, `cmd craft_demo_all`, `cmd stylus_demo`.
- **Integrated Core Packages & Keep/Drive Classifier (`core_packages` / `⚙ Core VM & Keep` / `senvia-core`):** Runs TVM/VISA sandbox, Shinbashira Kuramoto damper, TLA+ `SenviaAllocator` crash/recovery, `SNV_SFS` (`0x534E56AA`, distinct from Linux SquashFS `.sfs`), `SpectralALU` + Trigram Kneser-Ney (`D=0.75`), and offline Google Keep Takeout (`.json`/`.html`/`.md`/`.txt`) classification from `/sdcard/Senvia/Keep/` (refusing superseded binaries, `.zip`/`.7z`/`.rar` archives & `UNDETERMINED_ABSTAIN`). CLI: `senvia-core {status|tvm|shinbashira|tla|sfs|spectrum|scan [dir]|ram {status|bench|mount|unmount|trim}}`; ADB: `./tools/senvia_adb_ctl.sh core {verify|keep_scan}`; Manpage: `MAN(7) SHINBASHIRA & CORE VM`.
- **RAM-Backed Modular `SNV_SFS` Workspace Packs (`ram_sfs` / `⚡ RAM SFS & DB Packs`):** Manages 5 off-heap `DirectByteBuffer` `.snvsfs` packs (`01_grove_db_hotcache`, `02_sanctuary_sector_sim`, `03_simulators_state_ring`, `04_cad_textures_stylus`, `05_audio_dsp_telemetry`) with adaptive SQLite RAM PRAGMAs (`temp_store=MEMORY`, `mmap_size`, `cache_size`), Xorshift64 extent verification, and automatic flush/unmount on Eco Pause or Android memory pressure. ADB: `./tools/senvia_adb_ctl.sh sfs {status|bench|trim}`.
- **Sanctuary Traversal Dropdown (`🧭 Traverse ▾`):** Replaces incremental `activeBiome.next()` cycling with a direct 4-category dropdown covering all 9 Core/Americas biomes, all 9 World Heritage/Old-World sectors, landmark doorways & N/S/E/W gateways, and direct Camera/Season selection. ADB: `./tools/senvia_adb_ctl.sh traverse <BIOME_ID_or_sx:sz>`.

---

## 16. Troubleshooting & Known Limits
- **MIDI crackle after updating:** Verify `pack` / `midi_underruns` via `SENVIA_STREAM`; ensure no background battery-saver app restricts CPU frequency on `senvia-midi-dsp`. Tap **`■ Silence`** or switch to **`Built-in Fast-LUT Synth`**.
- **Linux ISOs vs. Proven Boot:** ISO-9660 images are checked for size & `CD001` signature; hardware/QEMU boot verification is tracked as a priority roadmap item in [`docs/ARCHITECTURE_AND_ROADMAP.md`](ARCHITECTURE_AND_ROADMAP.md).
- **SF2 Download Fails Offline:** Use **Bake & Activate Offline Studio Pack** or copy a `.sf2` file into `/sdcard/Download/`.
