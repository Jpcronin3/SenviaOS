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


## 4. Authentic Sanctuary Grove Wildlife Audio Recordings

Bundled in `SenviaOS/app/src/main/assets/grove_audio/` (22,050 Hz mono Ogg Vorbis, fetched & processed by `tools/fetch_grove_authentic_audio_and_guides.py`).

1. **`grove_audio/barred_owl.ogg`** (2.6 s, 9.2 KB) — *File:Barred Owl, Yellowstone National Park.oga* by National Park Service — **Public domain** (`https://commons.wikimedia.org/wiki/File:Barred_Owl,_Yellowstone_National_Park.oga`)
2. **`grove_audio/barn_owl.ogg`** (1.8 s, 11.3 KB) — *File:Barn Owl (Tyto alba) (W TYTO ALBA R1 C16).ogg* by Wikimedia Commons contributor — **CC BY 4.0** (`https://commons.wikimedia.org/wiki/File:Barn_Owl_(Tyto_alba)_(W_TYTO_ALBA_R1_C16).ogg`)
3. **`grove_audio/pacific_chorus_frog.ogg`** (1.7 s, 11.3 KB) — *File:Pseudacris triseriata chorus.wav* by Dawn VanDeman — **CC0** (`https://commons.wikimedia.org/wiki/File:Pseudacris_triseriata_chorus.wav`)
4. **`grove_audio/common_raven.ogg`** (1.7 s, 11.6 KB) — *File:Common Raven (Corvus corax) (W1CDR0001449 BD6).ogg* by Wikimedia Commons contributor — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Common_Raven_(Corvus_corax)_(W1CDR0001449_BD6).ogg`)
5. **`grove_audio/varied_thrush.ogg`** (2.2 s, 13.6 KB) — *File:Catharus ustulatus - Swainson's Thrush XC142624.ogg* by Jonathon Jongsma — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:Catharus_ustulatus_-_Swainson%27s_Thrush_XC142624.ogg`)
6. **`grove_audio/canyon_wren.ogg`** (2.2 s, 14.2 KB) — *File:Troglodytes hiemalis - Winter Wren XC139381.ogg* by Jonathon Jongsma — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:Troglodytes_hiemalis_-_Winter_Wren_XC139381.ogg`)
7. **`grove_audio/songbird_tanager.ogg`** (2.0 s, 13.4 KB) — *File:Setophaga petechia - Mangrove Warbler XC243087.mp3* by Niels Krabbe — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Setophaga_petechia_-_Mangrove_Warbler_XC243087.mp3`)
8. **`grove_audio/great_blue_heron.ogg`** (1.8 s, 11.6 KB) — *File:Ardea cinerea - Grey Heron XC432231.mp3* by Joost van Bruggen — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Ardea_cinerea_-_Grey_Heron_XC432231.mp3`)
9. **`grove_audio/douglas_squirrel.ogg`** (1.8 s, 8.8 KB) — *File:2006, Murmeldjur BHW 2006.ogg* by Holger.Ellgaard 07:58, 30 May 2008 (UTC) — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:2006,_Murmeldjur_BHW_2006.ogg`)
10. **`grove_audio/wolf_coyote.ogg`** (2.5 s, 8.7 KB) — *File:11wolf.wav* by Data Clock — **CC BY 4.0** (`https://commons.wikimedia.org/wiki/File:11wolf.wav`)
11. **`grove_audio/jungle_monkey.ogg`** (2.1 s, 10.9 KB) — *File:Enduring-voice-recognition-in-bonobos-srep22046-s3.oga* by Keenan S, Mathevon N, Stevens J, Guéry J, Zuberbühler K, Levréro F — **CC BY 4.0** (`https://commons.wikimedia.org/wiki/File:Enduring-voice-recognition-in-bonobos-srep22046-s3.oga`)
12. **`grove_audio/jungle_parrot.ogg`** (1.9 s, 12.8 KB) — *File:Amazona farinosa - Mealy Amazon XC250466.mp3* by Niels Krabbe — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Amazona_farinosa_-_Mealy_Amazon_XC250466.mp3`)
13. **`grove_audio/hummingbird.ogg`** (1.6 s, 10.6 KB) — *File:Calypte anna - Anna's Hummingbird - XC109651.ogg* by Jonathon Jongsma — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:Calypte_anna_-_Anna%27s_Hummingbird_-_XC109651.ogg`)
14. **`grove_audio/red_tailed_hawk.ogg`** (0.81 s, 5.0 KB) — *File:Buteo buteo warning the fledglings 7643.ogg* by T.Voekler — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:Buteo_buteo_warning_the_fledglings_7643.ogg`)
15. **`grove_audio/panther_puma.ogg`** (2.2 s, 11.4 KB) — *File:Acoustic-Structure-and-Contextual-Use-of-Calls-by-Captive-Male-and-Female-Cheetahs-(Acinonyx-pone.0158546.s001.oga* by Smirnova D, Volodin I, Demina T, Volodina E — **CC BY 4.0** (`https://commons.wikimedia.org/wiki/File:Acoustic-Structure-and-Contextual-Use-of-Calls-by-Captive-Male-and-Female-Cheetahs-(Acinonyx-pone.0158546.s001.oga`)
16. **`grove_audio/elk_cervid.ogg`** (2.4 s, 10.6 KB) — *File:American Elk Bugling.ogg* by Jim Pisarowicz — **Public domain** (`https://commons.wikimedia.org/wiki/File:American_Elk_Bugling.ogg`)

## 5. Field Guides & Handbooks Photographic Plates

Bundled in `SenviaOS/app/src/main/assets/field_guides/` (420×252 progressive JPEG, fetched/cropped by `tools/fetch_grove_authentic_audio_and_guides.py`).

1. **`field_guides/fauna_pnw_forest.jpg`** (34.6 KB) — Senvia Field Archive • Cascadia Winter Raptor in Alder Canopy (Nov 2026) — *IMG_20261122_150625814_HDR.jpg* by John / Senvia Field Archive (Nov–Dec 2026) — **Project Owner Original Photograph** (`local://cam_thumbs/IMG_20261122_150625814_HDR.jpg`)
2. **`field_guides/fauna_coastal_estuary.jpg`** (27.6 KB) — Senvia Field Archive • Salish Black-Tailed Doe & Fawn (Dec 2026) — *IMG_20261205_111703545_HDR_AE.jpg* by John / Senvia Field Archive (Nov–Dec 2026) — **Project Owner Original Photograph** (`local://cam_thumbs/IMG_20261205_111703545_HDR_AE.jpg`)
3. **`field_guides/magnus_mist.jpg`** (15.8 KB) — Senvia Field Archive • Cascadia Crepuscular Rays & Winter Horizon (Dec 2026) — *IMG_20261225_160724584_HDR_AE.jpg* by John / Senvia Field Archive (Nov–Dec 2026) — **Project Owner Original Photograph** (`local://cam_thumbs/IMG_20261225_160724584_HDR_AE.jpg`)
4. **`field_guides/thuja_plicata.jpg`** (32.9 KB) — Western Red Cedar (Thuja plicata) — *File:Thuja plicata Vancouver.jpg* by abdallahh from Montréal, Canada — **CC BY 2.0** (`https://commons.wikimedia.org/wiki/File:Thuja_plicata_Vancouver.jpg`)
5. **`field_guides/pseudotsuga_menziesii.jpg`** (27.2 KB) — Douglas-Fir (Pseudotsuga menziesii) — *File:Pseudotsuga menziesii 4584.JPG* by Walter Siegmund (talk) — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:Pseudotsuga_menziesii_4584.JPG`)
6. **`field_guides/carnegiea_gigantea.jpg`** (25.4 KB) — Sonoran Saguaro (Carnegiea gigantea) — *File:Carnegiea gigantea in Saguaro National Park near Tucson, Arizona during November (58).jpg* by WClarke — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:Carnegiea_gigantea_in_Saguaro_National_Park_near_Tucson,_Arizona_during_November_(58).jpg`)
7. **`field_guides/phyllostachys_edulis.jpg`** (34.6 KB) — Moso Bamboo Grove, Arashiyama — *File:Bamboo forest.jpg* by Kamakura — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:Bamboo_forest.jpg`)
8. **`field_guides/adobe_masonry.jpg`** (22.0 KB) — Sun-Dried Adobe Mudbrick Masonry — *File:Adobe wall (detail) 1.jpg* by Climent Sostres — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Adobe_wall_(detail)_1.jpg`)
9. **`field_guides/salish_plankhouse.jpg`** (36.4 KB) — Coast Salish Cedar Plankhouse — *File:Yurok-Plank-house2.jpg* by Taken by Scott D. Sullivan This image has been released for use worldwide under the licensing specified below. If you require different licensing (e.g., for com — **CC BY 3.0** (`https://commons.wikimedia.org/wiki/File:Yurok-Plank-house2.jpg`)
10. **`field_guides/dry_stone_batter.jpg`** (37.4 KB) — Traditional Dry-Stone Battered Wall — *File:Dry stone fences in the Yorkshire Dales, England.jpg* by Peter K Burian — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Dry_stone_fences_in_the_Yorkshire_Dales,_England.jpg`)
11. **`field_guides/paleolithic_cave_fresco.jpg`** (39.7 KB) — Paleolithic Mineral Ochre Cave Art — *File:Lascaux painting.jpg* by EU — **Public domain** (`https://commons.wikimedia.org/wiki/File:Lascaux_painting.jpg`)
12. **`field_guides/stonehenge_sarsen_trilithon.jpg`** (20.8 KB) — Stonehenge Sarsen Circle & Trilithons — *File:Stonehenge2007 07 30.jpg* by garethwiscombe — **CC BY 2.0** (`https://commons.wikimedia.org/wiki/File:Stonehenge2007_07_30.jpg`)
13. **`field_guides/giza_pyramid_complex.jpg`** (18.9 KB) — Great Pyramids at Giza Plateau — *File:Pyramids of the Giza Necropolis.jpg* by KennyOMG — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Pyramids_of_the_Giza_Necropolis.jpg`)
14. **`field_guides/gobekli_tepe_enclosure.jpg`** (33.7 KB) — Göbekli Tepe Monolithic T-Pillars — *File:Göbekli Tepe, Urfa.jpg* by Teomancimit — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:G%C3%B6bekli_Tepe,_Urfa.jpg`)
15. **`field_guides/maya_solstice_pyramid.jpg`** (23.9 KB) — Maya Solstice Pyramid (Chichén Itzá) — *File:Chichen Itza 3.jpg* by Daniel Schwen — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Chichen_Itza_3.jpg`)
16. **`field_guides/classical_doric_sanctuary.jpg`** (29.7 KB) — Classical Doric Sanctuary (Parthenon) — *File:The Parthenon in Athens.jpg* by Steve Swayne — **CC BY 2.0** (`https://commons.wikimedia.org/wiki/File:The_Parthenon_in_Athens.jpg`)
17. **`field_guides/ellora_kailasa_rock_temple.jpg`** (30.6 KB) — Ellora Kailasa Rock-Cut Basalt Temple — *File:Kailash temple (Ellora cave no 15) at Verul.png* by Wikimedia Commons contributor — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Kailash_temple_(Ellora_cave_no_15)_at_Verul.png`)
18. **`field_guides/meghalaya_living_root_sanctuary.jpg`** (38.6 KB) — Khasi Living Root Bridge, Meghalaya — *File:Living root bridges, Nongriat village, Meghalaya2.jpg* by Arshiya Urveeja Bose — **CC BY 2.0** (`https://commons.wikimedia.org/wiki/File:Living_root_bridges,_Nongriat_village,_Meghalaya2.jpg`)
19. **`field_guides/jiangnan_woodblock_scriptorium.jpg`** (36.8 KB) — Huizhou Timber & Print Courtyard — *File:Jingangjing.jpg* by The colophon, at the inner end, reads: Reverently [caused to be] made for universal free distribution by Wang Jie on behalf of his two parents on the 13th of th — **Public domain** (`https://commons.wikimedia.org/wiki/File:Jingangjing.jpg`)
20. **`field_guides/fauna_sonoran_desert.jpg`** (23.6 KB) — Sonoran Coyote (Canis latrans) — *File:2009-Coyote-Yosemite.jpg* by Yathin S Krishnappa — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:2009-Coyote-Yosemite.jpg`)
21. **`field_guides/fauna_red_rock_mesa.jpg`** (32.1 KB) — Desert Bighorn Sheep (Ovis canadensis) — *File:Desert Bighorn Barna Cropped.jpg* by Photo by Andrew Barna Original upload and crop by Adodge — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:Desert_Bighorn_Barna_Cropped.jpg`)
22. **`field_guides/fauna_alpine_river.jpg`** (36.6 KB) — Cascade Mountain Goat (Oreamnos americanus) — *File:Mountain Goat, Enchantments Basin.jpg* by Adam Schneider — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Mountain_Goat,_Enchantments_Basin.jpg`)
23. **`field_guides/fauna_patagonia_fjord.jpg`** (24.1 KB) — Patagonian Guanaco (Lama guanicoe) — *File:Guanaco (Lama guanicoe) Leona Amarga.jpg* by Charles J. Sharp — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Guanaco_(Lama_guanicoe)_Leona_Amarga.jpg`)
24. **`field_guides/fauna_kyoto_bamboo.jpg`** (21.8 KB) — Japanese Macaque (Macaca fuscata) — *File:Japanese Snow Monkey (Macaque) Mother Grooms Her Young.jpg* by Rocktendo &amp; Adam Gman — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Japanese_Snow_Monkey_(Macaque)_Mother_Grooms_Her_Young.jpg`)
25. **`field_guides/fauna_cypress_swamp.jpg`** (27.4 KB) — Bayou Roseate Spoonbill (Platalea ajaja) — *File:Roseate Spoonbill - Myakka River State Park.jpg* by User:Mwanner — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:Roseate_Spoonbill_-_Myakka_River_State_Park.jpg`)
26. **`field_guides/fauna_tropical_jungle.jpg`** (37.1 KB) — Mesoamerican Jaguar (Panthera onca) — *File:Standing jaguar.jpg* by USFWS — **Public domain** (`https://commons.wikimedia.org/wiki/File:Standing_jaguar.jpg`)
27. **`field_guides/fauna_african_savanna.jpg`** (27.8 KB) — Savanna Impala (Aepyceros melampus) — *File:Common impala (Aepyceros melampus melampus) male Serengeti.jpg* by Charles J. Sharp — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Common_impala_(Aepyceros_melampus_melampus)_male_Serengeti.jpg`)
28. **`field_guides/fauna_india_root_bridge.jpg`** (22.2 KB) — Indian Chital Deer (Axis axis) — *File:066 Chital in Ranthambore National Park Photo by Giles Laurent.jpg* by Giles Laurent — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:066_Chital_in_Ranthambore_National_Park_Photo_by_Giles_Laurent.jpg`)
29. **`field_guides/fauna_india_carved_temple.jpg`** (25.2 KB) — Indian Peafowl (Pavo cristatus) — *File:Peacock on tree (52077240794).jpg* by Kandukuru Nagarjun from Bangalore, India — **CC BY 2.0** (`https://commons.wikimedia.org/wiki/File:Peacock_on_tree_(52077240794).jpg`)
30. **`field_guides/fauna_nile_giza_plateau.jpg`** (41.5 KB) — Grey Crowned Crane (Balearica regulorum) — *File:Grey crowned crane (Balearica regulorum gibbericeps).jpg* by Charles J. Sharp — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Grey_crowned_crane_(Balearica_regulorum_gibbericeps).jpg`)
31. **`field_guides/fauna_anatolian_steppe.jpg`** (20.5 KB) — Desert Fox (Vulpes macrotis) — *File:Vulpes macrotis mutica sitting.jpg* by B. Peterson — **Public domain** (`https://commons.wikimedia.org/wiki/File:Vulpes_macrotis_mutica_sitting.jpg`)
32. **`field_guides/fauna_aegean_headland.jpg`** (19.7 KB) — Red Fox (Vulpes vulpes) — *File:Portrait of a red fox in Rautas fjällurskog (4×3).jpg* by ClaudiaTen — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Portrait_of_a_red_fox_in_Rautas_fj%C3%A4llurskog_(4%C3%973).jpg`)
33. **`field_guides/fauna_salisbury_downs.jpg`** (24.4 KB) — Downland Cervid (Cervus elaphus) — *File:Cervus elaphus Luc Viatour 6.jpg* by Lviatour — **CC BY-SA 3.0** (`https://commons.wikimedia.org/wiki/File:Cervus_elaphus_Luc_Viatour_6.jpg`)
34. **`field_guides/fauna_dordogne_karst.jpg`** (46.4 KB) — Karst Valley Deer (Capreolus capreolus) — *File:Roe deer (Capreolus capreolus) young male Cumnor.jpg* by Charles J. Sharp — **CC BY-SA 4.0** (`https://commons.wikimedia.org/wiki/File:Roe_deer_(Capreolus_capreolus)_young_male_Cumnor.jpg`)
35. **`field_guides/fauna_jiangnan_mulberry.jpg`** (16.4 KB) — Jiangnan Riparian Bird — *File:Alcedo atthis -England-8 (cropped).jpg* by Tony Wood — **CC BY 2.0** (`https://commons.wikimedia.org/wiki/File:Alcedo_atthis_-England-8_(cropped).jpg`)
36. **`field_guides/s3_celestial.jpg`** (21.1 KB) — Milky Way Night Sky Over Earth — *File:ESO-VLT-Laser-phot-33a-07.jpg* by ESO/Y. Beletsky — **CC BY 4.0** (`https://commons.wikimedia.org/wiki/File:ESO-VLT-Laser-phot-33a-07.jpg`)
37. **`field_guides/predicate_field_notes.jpg`** (22.9 KB) — Botanical Field Notes & Specimen Plate — *File:Table of Natural History, Cyclopaedia, Volume 2.jpg* by Wikimedia Commons contributor — **Public domain** (`https://commons.wikimedia.org/wiki/File:Table_of_Natural_History,_Cyclopaedia,_Volume_2.jpg`)
