# SenviaOS Visual Heritage & Developmental History Archive

> **Scope:** Sanctuary Grove, SenviaOS Home & Instrument Bezel, Alpheu-vision, Sentia, and the Glyph/Dodecagram lineage.  
> **Release baseline:** `v1.8.6` (`versionCode = 216`).

---

## 1. Attribution Rules (Explicit Epistemic Classification)

Every visual motif, mechanic, and document entry uses one of four classifications:

| Classification | Required Evidence |
|---|---|
| **John originated** | Direct statement by John or an earlier attributable design record |
| **Copilot suggested** | An identifiable assistant proposal preceding John's adoption |
| **Collaboratively developed** | A traceable exchange showing how the idea changed through discussion |
| **Origin unresolved** | No reliable record yet establishing who first introduced it |

---

## 2. Six Historical Layers Preserved

1. **Original conversation** — exact wording, questions, corrections, and dates
2. **Conceptual development** — how an idea evolved across dialogue
3. **Original artwork** — unmodified reference plates and approximate creation dates
4. **Architectural translation** — how a concept became a schema or specification
5. **Implementation** — what exists today in `SenviaOS/`
6. **Remaining intent** — details still awaiting future craft or original-asset recovery

---

## 3. Chapter 0 — The Actual Terminal Departure

| Layer | Record |
|---|---|
| **John originated** | Real person & actual location remain the **Origin**. Solitude matters before cooperative play. *"Within the grove they might find themselves."* Start at the **actual SenviaOS terminal** (`user@senvia:~$ grove`), not inside a preset forest scene. |
| **Copilot suggested** | Non-coercive opening transcript (`Destination: Unspecified`, `No path has been chosen`), `look` / `whereami` / `enter` verbs, starting on unfamiliar ground rather than at the Sanctuary Hearth. |
| **Implementation (`v1.8.6`)** | [GroveTerminalChapter0.kt](../SenviaOS/app/src/main/java/com/senvia/workspace/grove/GroveTerminalChapter0.kt) wired into [SenviaLocalShell.kt](../SenviaOS/app/src/main/java/com/senvia/workspace/terminal/SenviaLocalShell.kt) (`grove`, `grove look`, `grove whereami`, `grove enter`, `grove library [open]`). |
| **Remaining intent** | Interactive stdin `Enter? [y/N]` prompt flow inside `SenviaTerminalActivity`; gradual dawn-lighting reveal on first entry. |

---

## 4. Google Photos Visual Catalog (Oct 18 – Dec 31, 2025, Moto G Stylus `ZL8328FDSP`)

*Read-only inspection of the cloud-synced timeline on `ZL8328FDSP`. Original photos remain untouched on Google Photos.*

| Date (2025) | Artwork / Subject | Classification | Current Implementation (`v1.8.6`) | Remaining Intent |
|---|---|---|---|---|
| **Oct 20** | Black-and-gold `{12/5}` Dodecagram medallion with double gold rings & 12 animal totems | Origin unresolved | Pavilion floor `{12/5}` + `{12/4}` medallion beneath the Hearth (`GroveOriginAndDodecagramSanctuary.kt`) in both Software 3D+ and OpenGL ES 2.0 | Engraved 12 animal totem reliefs around the outer bronze ring |
| **Oct 20** | Ceremonial Sprite Pantheon & Fractal Tree Ritual Invocation | Collaboratively developed | 5 undulating Lumina Wisps (`Solara`, `Sylva`, `Liri`, `Lyra`, `Vesper`) + fractal trees | Individual glyph-scroll cards linked to wisp rituals |
| **Oct 21–23** | Quadrivium Origin Seal (`SHUNYA 0 \| EKA 1 \| PHI φ \| PI π`) & Spiral Invocation (`r = a·e^(bθ)`) | John originated (Quadrivium recovered Dec 24) / Collaboratively developed | `SenviaHomeInstrumentBezel.kt` diagonals, Origin orb motes, golden ground spiral | Animated spiral trace upon first entering the Origin glade |
| **Oct 24–25** | `Velmira — The Nature of Things` Sanctuary map placing **`ORIGIN`** in NW glade | Origin unresolved | `originWorldXZ` in open NW mossy glade (auto-avoids water, tree trunks, boulders, plinth) | Full walkable cartographic parchment overlay in-world |
| **Oct 25** | Bioluminescent cyan Origin orb + winding moss-rune trail + concentric ripples | Collaboratively developed | 24-node terrain-hugging cyan rune trail with travelling pulse wave, concentric ground ripples, pearlescent orb in SW & GL | Volumetric fog scatter tinting nearby fern fronds cyan |
| **Oct 25** | Floating 3D cyan Dodecagram resonance lattice (12 virtues) | John originated (explicitly requested true 3D Dodecagram) / Collaboratively developed | Upgraded to a true 3D Golden-Ratio Icosahedral-Dodecagrammatic Star Polyhedron (`12` vertices on `S²`, `30` outer edges + `30` internal golden star chords) in SW & GL | Per-vertex floating subtle virtue runes on tap in Clean View |
| **Oct 25** | Barn Owl acoustic triangulation (`TONE -> DETECTED`) | John originated (Dec 13: *"frogs croak and birds chirp"*) | Authentic Ogg Vorbis `barn_owl.ogg` & `barred_owl.ogg` calls triggered from perches & Origin pulse | Directional visual acoustic ring toward calling perch |
| **Oct 30** | Droplet crown & damped surface-tension ripples (`./droplet_simulation`) | Collaboratively developed | `drawDropletCrownImpactSw`: 3-ring damped wave packet `A(r,t)` + 6-bead splash crown; bundled plate `droplet_crown_acoustics.jpg` | Full height-field pond surface-wave coupling in GL |
| **Dec 7–9** | Bellingham winter twilight & forest floor sprouts | John originated (real-world connection) | Real-time S³ celestial ephemeris sky dome, winter snow/mist & flora | Micro-sprout seasonal germination animation |

---

## 5. OneDrive Early Document Index (Referenced by John — Pending Direct Ingestion)

1. `Senvia OS — Concept Specification Document.docx` (July 2026) — Sentia architecture & original Spectrum design language
2. `senvia-os-concept-pitch-deck-document-2026-07-29` — original visual presentation framing
3. `senvia-lineage-map-2026-07-08` — lineage connecting early designs to OS branches
4. `Core_Design_Principles_SenviaOS_AlpheuVision_Grove.docx` — shared principles linking SenviaOS, Alpheu-vision & Grove
5. `grove_textures/` & `grove_shaders/` — early texture & shader directories

---

## 6. Phone Local Media Survey (`ZL8328FDSP`, Read-Only)

- `/sdcard/Pictures/` (`147M`): `1794511337085.jpg`, `1795445134734.jpg`, `1795445916663.jpg`, `1796223923792.jpg`, `copilot_image_1795038282647..1796949027660.png`, two GIFs (`1795447347525.gif`, `1795447496173.gif`)
- `/sdcard/Pictures/Screenshots/` (`81` files, `104M`)
- `/sdcard/DCIM/Camera/` (`24` files, `1.0G`)

> **Preservation Policy:** Original files remain unmodified. No original image has been overwritten or silently reinterpreted.
