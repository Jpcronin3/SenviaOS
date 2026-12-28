# SenviaOS Open-Source 3D Models & Comparative Anatomy Attribution

All third-party 3D animal meshes bundled in Sanctuary Grove (`GroveCc0ArticulatedFaunaMeshes`), `SenviaShellApp/app/src/main/assets/cc0_animals/*.obj`, and the Wavefront `.OBJ` CAD Designer (`Senvia/CAD/Animals/*.obj`) are dedicated to the public domain under **CC0 1.0 Universal (Public Domain Dedication)** (`https://creativecommons.org/publicdomain/zero/1.0/`). Comparative osteology (`PURE_SKELETON`) and superficial myology (`EXPOSED_MUSCLES`) proportions are derived from public-domain anatomical plates and CC0 3D museum digitizations cited below.

## 1. Open-Source CC0 1.0 3D Animal Meshes

1. **Cascade Red Fox (`vulpes_vulpes_cascadensis` — `fox_pixelmannen_cc0.obj`, 290 vertices, 576 triangles, including 214-triangle 3D volumetric bushy tail)**
   - **Title**: *Low-Poly Fox* (`fox-and-shiba`)
   - **Author**: **PixelMannen** (2014)
   - **License**: **CC0 1.0 Universal (Public Domain Dedication)** (`https://creativecommons.org/publicdomain/zero/1.0/`)
   - **Canonical Source**: `https://opengameart.org/content/fox-and-shiba`
   - **License Verification Mirrors**:
     - Bevy Engine `CREDITS.md` / Issue #5399: `https://github.com/bevyengine/bevy/issues/5399`
     - Needle / Khronos glTF Sample Assets Legal Metadata (`PixelMannen for Model: CC0 1.0 Universal`): `https://asset-explorer.needle.tools/Fox`
   - **Notes**: Only PixelMannen's original static CC0 1.0 3D mesh and UV color palette are used; 2-bone Linear Blend Skinning (LBS) across the 20-bone `AnimalStructuralGraph` (including 3-segment caudal tail skinning across `caudal_tail_1..3`) is computed natively by SenviaOS.

2. **Columbian Black-Tailed Deer / Sitka Doe & Alder Fawn (`odocoileus_hemionus_columbianus` — `deer_kernelcad_cc0.obj`, 384 vertices, 672 triangles across 24 articulated anatomical sub-meshes)**
   - **Title**: *Deer — free low-poly animal model*
   - **Author / Source**: **kernelCAD Catalog**
   - **License**: **CC0 1.0 Universal** (`https://creativecommons.org/publicdomain/zero/1.0/`)
   - **Source URL**: `https://kernelcad.com/catalog/characters/deer/`

3. **Meadow Cottontail Rabbit (`sylvilagus_floridanus` — `rabbit_kernelcad_cc0.obj`, 230 vertices, 400 triangles across 15 articulated sub-meshes)**
   - **Title**: *Rabbit — free low-poly animal model*
   - **Author / Source**: **kernelCAD Catalog**
   - **License**: **CC0 1.0 Universal** (`https://creativecommons.org/publicdomain/zero/1.0/`)
   - **Source URL**: `https://kernelcad.com/catalog/characters/rabbit/`

4. **Western Pond & Meadow Turtle (`actinemys_marmorata` — `turtle_kernelcad_cc0.obj`, 192 vertices, 332 triangles across 13 articulated sub-meshes)**
   - **Title**: *Tortoise — free low-poly animal model*
   - **Author / Source**: **kernelCAD Catalog**
   - **License**: **CC0 1.0 Universal** (`https://creativecommons.org/publicdomain/zero/1.0/`)
   - **Source URL**: `https://kernelcad.com/catalog/characters/turtle/`

5. **Great Blue Heron & Waterfowl Base (`ardea_herodias` — `duck_kernelcad_cc0.obj`, 160 vertices, 272 triangles, allometrically proportioned for wading stature & slate-blue plumage)**
   - **Title**: *Duck — free low-poly animal model*
   - **Author / Source**: **kernelCAD Catalog**
   - **License**: **CC0 1.0 Universal** (`https://creativecommons.org/publicdomain/zero/1.0/`)
   - **Source URL**: `https://kernelcad.com/catalog/characters/duck/`

6. **Sanctuary Raven & Avian Corvid/Strigiform Base (`corvus_corax` — `owl_kernelcad_cc0.obj`, 278 vertices, 500 triangles, adapted with obsidian-indigo corvid plumage & folded/flapping wing kinematics)**
   - **Title**: *Owl — free low-poly animal model*
   - **Author / Source**: **kernelCAD Catalog**
   - **License**: **CC0 1.0 Universal** (`https://creativecommons.org/publicdomain/zero/1.0/`)
   - **Source URL**: `https://kernelcad.com/catalog/characters/owl/`

7. **Pacific Chorus / Tree Frog (`pseudacris_regilla` — `frog_kernelcad_cc0.obj`, 284 vertices, 496 triangles)**
   - **Title**: *Frog — free low-poly animal model*
   - **Author / Source**: **kernelCAD Catalog**
   - **License**: **CC0 1.0 Universal** (`https://creativecommons.org/publicdomain/zero/1.0/`)
   - **Source URL**: `https://kernelcad.com/catalog/characters/frog/`

## 2. Comparative Vertebrate Osteology & Myology References (Public Domain & CC0 1.0)

1. **Wilhelm Ellenberger, Hermann Baum, and Hermann Dittrich**, *Handbuch der Anatomie der Tiere für Künstler* (*An Atlas of Animal Anatomy for Artists*, Dieterich'sche Verlagsbuchhandlung, Leipzig, 1901–1911; Dover Publications edition with plates from George Stubbs, *The Anatomy of the Horse*, 1766, and Georges Cuvier & Achille Valenciennes, *Anatomie comparée*, 1849 — **Public Domain**):
   - Used to calibrate 1:1 ungulate and canid shoulder-height-to-trunk-wheelbase skeletal dimensions, thoracic ribcage vs. rib-free lumbar arch placement, scapular spine & pelvic ilium/ischium angles, calcaneal hock & olecranon lever proportions, and superficial 3D muscle belly origins/insertions (*trapezius, deltoideus, pectoralis, triceps brachii, latissimus dorsi, longissimus dorsi, gluteus medius, biceps femoris, quadriceps/vastus lateralis, gastrocnemius* & *Achilles/calcaneal tendon*).
2. **Smithsonian Institution Open Access 3D Digitization Program** (`https://3d.si.edu/`, **CC0 1.0 Universal**):
   - Used as reference for 3D vertebrate axial ribcage curvature, sternal carina/manubrium geometry, and bicondylar long-bone epiphyseal proportions.

## 3. Real-Time Celestial Catalog, Constellations & Milky Way Assets

Bundled in `SenviaOS/app/src/main/assets/sky/` (processed by `tools/build_sky_assets.py`):

1. **Star Catalog, Constellation Lines & Star Names (`stars.bin`, `lines.bin`, `names.tsv`)**
   - **Contents**: 5,044 stars to visual magnitude 6.0 (J2000 RA/Dec, magnitude, B-V color index), 743 constellation line segments, and 99 named stars brighter than magnitude 2.6.
   - **Source**: **`d3-celestial`**, Copyright (c) 2015 **Olaf Frohn**, **BSD 3-Clause License** (`https://github.com/ofrohn/d3-celestial`), derived from the **ESA Hipparcos** catalog.

2. **Diffuse Milky Way Map (`milkyway.jpg`, 2048×1024 equirectangular J2000 RGB)**
   - **Source**: **NASA Scientific Visualization Studio (SVS) #4851**, *Deep Star Maps 2020* (Ernie Wright, NASA/GSFC), synthesized from **Gaia DR2**, **Hipparcos**, and **Tycho-2** catalogs.
   - **License**: **Public Domain** (U.S. Government Work / NASA Media Usage Guidelines).
   - **Processing**: Converted from `starmap_2020_4k.exr` via a 5×5 separable minimum filter (removing point-source stars so the catalog draws crisp stars independently), shoulder tone-curve, Gaussian smoothing, and equirectangular J2000 convention `u = 0.5 - RA/360`, `v = (90 - Dec)/180`.
