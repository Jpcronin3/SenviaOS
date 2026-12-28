# SENVIAOS ARCHITECTURE PROPOSAL · SSD-001 — Senvia Stylus Studio

**Status:** Implemented (Android Phase 0–4 Overlay + Portable Linux Companion)  
**Version:** SenviaOS `v1.8.3` (`versionCode = 213`)  
**Distinction Note:** Commercial "Stylus Studio" is an XML/XSLT IDE. **Senvia Stylus Studio** is SenviaOS's own sovereign digital-ink, calligraphy, technical drafting, geometry, woodblock typesetting, and spatial CAD composition workspace.

---

## 1. Phase 0 Source-Level Integration Audit

| Audit Item | Actual Repository State | Architectural Decision |
|---|---|---|
| Active Android root | `SenviaOS/app/src/main/java/com/senvia/workspace/` (241 `.kt` files pre-change) | Frozen `SenviaShellApp/` fallback **never modified** |
| Manifest Activity ceiling | `SenviaOS/app/src/main/AndroidManifest.xml` has exact **11** Activities | Implemented as modular `SenviaStylusStudioOverlay` (0 manifest edits!) |
| Kotlin file declaration ceiling | `everyKotlinSourceFileStaysUnderHundredDeclarations` (`< 100` `class|interface|object|fun` per `.kt`) | Split cleanly across 3 focused files under `stylus/` (each `< 45` declarations) |
| Legacy `verify_kotlin_limit.py` | Targets frozen `SenviaShellApp/` baseline (`179` / max `200`) | Left completely untouched |
| Existing drawing / vision reuse | `SenviaCadSketchAndLatheStudio.kt`, `SenviaCadCab01PipelineBridge.kt`, `AlpheuVisionBridge.kt` | Reused strictly via explicit decoupled adapter interfaces |

---

## 2. Module Boundaries & Portable Core

```text
SenviaOS/app/src/main/java/com/senvia/workspace/stylus/
├── SenviaStylusCoreModelsAndEngine.kt   # 100% pure Kotlin (zero android.* / org.json.*)
├── SenviaStylusAdaptersAndBridges.kt    # Explicit Grove, CAD & consent-gated Alpheu-Vision adapters
└── SenviaStylusStudioOverlay.kt         # Android MotionEvent stylus/touch/mouse canvas & UI

linux/
└── senvia_stylus_studio.py              # Matching senvia.stylus.document.v1 reader/writer, SVG & Tk UI

docs/architecture/
└── STYLUS_STUDIO_PLAN.md                # This SSD-001 specification & Phase 0 audit record
```

### Portable Document Schema (`senvia.stylus.document.v1`)
- Extension: `.senvia-ink.json` (plus lossless SVG 1.1 `.svg` companion export).
- Preserves raw vector samples in **millimeter canvas space**: `[xMm, yMm, pressure01, tiltRad, orientationRad, widthMm, dtMs]`.
- Bijective coordinate transforms: `rawPxToCanvasMm` ↔ `canvasMmToRawPx` ↔ `canvasMmToWorldM` ↔ `worldMToCanvasMm`.
- Substrates: `ark_dark` (Drafting Slate), `flax_rag` (Handmade Flax Rag), `nile_papyrus` (Nile Papyrus), `mulberry_xuan` (Jiangnan Mulberry Xuan).
- Grids: `none`, `iso_5mm`, `iso_30`, `ruled`.
- Tools: `fineliner`, `quill` (32° broad-edge feather nib), `reed_qalam` (38° oblique reed nib), `brush`, `typeset` (woodblock/movable-type stamp), `ruler_line`, `circle`, `dimension`, `eraser`.

---

## 3. Explicit Integration Adapters

1. **`StylusGroveAdapter` (`DefaultStylusGroveAdapter`)**: Reads Chapters 5–8 craft availability (`hasQuillPen`, `hasReedPen`, `handmadePaperSheets`, `inkVials`, `carvedWoodblocks`, `typesetFormeLocked`), provides 4 built-in Grove curriculum exercises, and writes `.senvia-ink.json` + `.svg` into `StylusStudio/` and `Grove/Manuscripts/`.
2. **`StylusCadSpatialAdapter` (`DefaultStylusCadSpatialAdapter`)**: Simplifies vector strokes via Ramer-Douglas-Peucker, converts mm→m, builds watertight 3D `.OBJ` meshes via `SenviaCadSketchAndLatheStudio` (`lathe`/`extrude`/`sweep`), runs CAB-01 audits, and publishes to `SenviaGroveObjStudioBridge`.
3. **`StylusCognitiveVisionAdapter` (`LocalConsentStylusVisionAdapter`)**: **Strictly optional, local-first, consent-gated.** Returns `CONSENT_REQUIRED` until `userConsentGranted = true`; raw `.senvia-ink.json` strokes are never altered or uploaded.

---

## 4. Release Gates Checklist

- [x] **Gate 1 — Audit:** Existing input, drawing, CAD, and Alpheu-Vision subsystems inventoried; frozen `SenviaShellApp/` & `AndroidManifest.xml` untouched.
- [x] **Gate 2 — Package Boundaries & Schema:** Pure-Kotlin `senvia.stylus.document.v1` codec verified with zero Android/org.json imports.
- [x] **Gate 3 — Input Capture & Palm Rejection:** `TOOL_TYPE_STYLUS`, `TOOL_TYPE_ERASER`, pressure, tilt, orientation, coalesced history, active-stylus holdoff palm rejection, and touch/mouse fallbacks.
- [x] **Gate 4 — Compile & Verifier Checks:** Passes `< 100` declarations per `.kt` file and zero brand-name guards.
- [x] **Gate 5 — Round-Trip & Undo/Redo:** Lossless `.senvia-ink.json` encode/decode, deterministic CRC-32 undo/redo stack parity, and SVG 1.1 export tested on host JVM & Linux.
- [x] **Gate 6 — Optional Adapters:** Grove Craft/Curriculum, CAD 2D→3D CAB-01 bridge, and consent-gated Alpheu-Vision wired cleanly via interfaces.
- [x] **Gate 7 — Linux Portability:** `python3 linux/senvia_stylus_studio.py --self-test` verifies schema parity and headless SVG export.
