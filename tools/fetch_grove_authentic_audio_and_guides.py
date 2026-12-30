#!/usr/bin/env python3
"""
Fetch & prepare authentic Public-Domain / CC0 / CC-BY wildlife audio recordings
(22,050 Hz mono Ogg Vorbis) and real Field Guide photographic plates (420x252 JPEG)
for SenviaOS Sanctuary Grove and Field Guides & Handbooks.

Records full license, author, and source URL metadata to
`tools/fetched_assets_manifest.json` so `ASSETS_ATTRIBUTION.md` stays exact.
"""

from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import tempfile
import urllib.parse
import urllib.request
from pathlib import Path

from PIL import Image, ImageOps

REPO_ROOT = Path(__file__).resolve().parent.parent
AUDIO_OUT = REPO_ROOT / "SenviaOS/app/src/main/assets/grove_audio"
GUIDES_OUT = REPO_ROOT / "SenviaOS/app/src/main/assets/field_guides"
MANIFEST_OUT = REPO_ROOT / "tools/fetched_assets_manifest.json"
CAM_THUMBS = Path(
    "/Users/Admin/.gemini/antigravity-cli/brain/70895fad-1b2c-418f-9f7c-573e3b1dd3e3/scratch/phone_pics/cam_thumbs"
)

UA = "SenviaOS-FieldArchive/1.8.5 (https://github.com/senviaos; educational open-source OS)"
ALLOWED_LICENSE_RE = re.compile(
    r"(public\s*domain|pd[- ]|cc0|cc[- ]by|government|nps|usfws|no restrictions)",
    re.I,
)

# ---------------------------------------------------------------------------
# HTTP & MediaWiki helpers (never uses cirrussearch)
# ---------------------------------------------------------------------------


def http_get(url: str, timeout: int = 12) -> bytes:
    res = subprocess.run(
        ["/opt/local/bin/curl", "-sSL", "--fail", "-m", str(timeout), "-A", UA, url],
        capture_output=True,
        check=False,
    )
    if res.returncode != 0 or not res.stdout:
        raise RuntimeError(f"curl failed ({res.returncode}) for {url}")
    return res.stdout


def http_get_json(url: str, timeout: int = 8) -> dict:
    return json.loads(http_get(url, timeout=timeout).decode("utf-8", errors="replace"))


def strip_html(s: str) -> str:
    return re.sub(r"\s+", " ", re.sub(r"<[^>]+>", "", s or "")).strip()


def commons_category_files(category_title: str, limit: int = 12) -> list[str]:
    q = urllib.parse.urlencode(
        {
            "action": "query",
            "list": "categorymembers",
            "cmtitle": f"Category:{category_title}",
            "cmtype": "file",
            "cmlimit": str(limit),
            "format": "json",
        }
    )
    data = http_get_json(f"https://commons.wikimedia.org/w/api.php?{q}")
    members = data.get("query", {}).get("categorymembers", [])
    return [m["title"] for m in members if "title" in m]


def commons_file_info(file_title: str) -> dict | None:
    q = urllib.parse.urlencode(
        {
            "action": "query",
            "titles": file_title,
            "prop": "imageinfo",
            "iiprop": "url|size|mime|extmetadata",
            "iiurlwidth": "640",
            "format": "json",
        }
    )
    data = http_get_json(f"https://commons.wikimedia.org/w/api.php?{q}")
    pages = data.get("query", {}).get("pages", {})
    for pg in pages.values():
        infos = pg.get("imageinfo")
        if infos:
            ii = infos[0]
            meta = ii.get("extmetadata", {})
            lic = strip_html(meta.get("LicenseShortName", {}).get("value", ""))
            usage = strip_html(meta.get("UsageTerms", {}).get("value", ""))
            artist = strip_html(meta.get("Artist", {}).get("value", "")) or "Wikimedia Commons contributor"
            return {
                "title": pg.get("title", file_title),
                "url": ii.get("url", ""),
                "thumburl": ii.get("thumburl", "") or ii.get("url", ""),
                "descriptionurl": ii.get("descriptionurl", ""),
                "mime": ii.get("mime", ""),
                "size": ii.get("size", 0),
                "license": lic or usage or "Unknown",
                "artist": artist[:160],
            }
    return None


def wiki_summary_image(article: str) -> dict | None:
    enc = urllib.parse.quote(article.replace(" ", "_"), safe="")
    try:
        data = http_get_json(f"https://en.wikipedia.org/api/rest_v1/page/summary/{enc}")
    except Exception:
        return None
    thumb = data.get("thumbnail", {}) or data.get("originalimage", {})
    src = thumb.get("source", "")
    if not src:
        return None
    # Extract File: name to query license metadata when possible
    m = re.search(r"/([^/]+\.(?:jpg|jpeg|png|JPG|JPEG|PNG))(?:/|$|\?)", src)
    info = None
    if m:
        fname = urllib.parse.unquote(m.group(1))
        if re.match(r"^\d+px-", fname):
            m2 = re.search(r"/([^/]+)/(?:\d+px-[^/]+)$", src.split("?")[0])
            if m2:
                fname = urllib.parse.unquote(m2.group(1))
        try:
            info = commons_file_info(f"File:{fname}")
        except Exception:
            info = None
    if info and info.get("license") and ALLOWED_LICENSE_RE.search(info["license"]):
        return {
            "title": info["title"],
            "download_url": src,
            "descriptionurl": info["descriptionurl"] or data.get("content_urls", {}).get("desktop", {}).get("page", ""),
            "license": info["license"],
            "artist": info["artist"],
        }
    return None


# ---------------------------------------------------------------------------
# Audio Fetching & Processing (22,050 Hz mono Ogg Vorbis)
# ---------------------------------------------------------------------------

AUDIO_TARGETS: list[tuple[str, list[str], float, float]] = [
    # (out_stem, commons_categories_or_direct_files, max_dur_s, min_dur_s)
    (
        "barred_owl",
        ["File:Barred Owl, Yellowstone National Park.oga", "Audio_files_of_Strix_varia"],
        2.6,
        0.9,
    ),
    (
        "barn_owl",
        ["Audio_files_of_Tyto_alba", "Sounds_of_Tyto_alba"],
        1.8,
        0.6,
    ),
    (
        "pacific_chorus_frog",
        ["Audio_files_of_Pseudacris_regilla", "Audio_files_of_Pseudacris", "Audio_files_of_Hyla_regilla", "Audio_files_of_frogs"],
        1.7,
        0.5,
    ),
    (
        "common_raven",
        ["Audio_files_of_Corvus_corax"],
        1.7,
        0.6,
    ),
    (
        "varied_thrush",
        ["Audio_files_of_Ixoreus_naevius", "Audio_files_of_Catharus_ustulatus", "Audio_files_of_Turdus_migratorius"],
        2.2,
        0.8,
    ),
    (
        "canyon_wren",
        ["Audio_files_of_Catherpes_mexicanus", "Audio_files_of_Troglodytes_pacificus", "Audio_files_of_Troglodytes_hiemalis"],
        2.2,
        0.7,
    ),
    (
        "songbird_tanager",
        ["Audio_files_of_Piranga_ludoviciana", "Audio_files_of_Piranga_olivacea", "Audio_files_of_Setophaga_petechia"],
        2.0,
        0.7,
    ),
    (
        "red_tailed_hawk",
        ["Audio_files_of_Buteo_jamaicensis"],
        2.0,
        0.7,
    ),
    (
        "great_blue_heron",
        ["Audio_files_of_Ardea_herodias", "Audio_files_of_Ardea_cinerea"],
        1.8,
        0.6,
    ),
    (
        "douglas_squirrel",
        ["Audio_files_of_Tamiasciurus_hudsonicus", "Audio_files_of_Tamiasciurus_douglasii", "Audio_files_of_Sciuridae"],
        1.8,
        0.5,
    ),
    (
        "elk_cervid",
        ["Audio_files_of_Cervus_canadensis", "Audio_files_of_Cervus_elaphus", "Audio_files_of_Odocoileus_hemionus"],
        2.4,
        0.8,
    ),
    (
        "wolf_coyote",
        ["Audio_files_of_Canis_latrans", "Audio_files_of_Canis_lupus", "Audio_files_of_Vulpes_vulpes"],
        2.5,
        0.9,
    ),
    (
        "panther_puma",
        ["Audio_files_of_Puma_concolor", "Audio_files_of_Panthera_onca", "Audio_files_of_Panthera_pardus"],
        2.2,
        0.7,
    ),
    (
        "jungle_monkey",
        ["Audio_files_of_Alouatta", "Audio_files_of_Cebus", "Audio_files_of_Macaca_fuscata", "Audio_files_of_Primates"],
        2.1,
        0.7,
    ),
    (
        "jungle_parrot",
        ["Audio_files_of_Ara_(genus)", "Audio_files_of_Amazona", "Audio_files_of_Psittacidae"],
        1.9,
        0.6,
    ),
    (
        "hummingbird",
        ["Audio_files_of_Calypte_anna", "Audio_files_of_Selasphorus_rufus", "Audio_files_of_Trochilidae"],
        1.6,
        0.4,
    ),
]


def probe_duration_and_peak_window(in_path: Path, max_dur: float) -> tuple[float, float]:
    """Decode to mono 8kHz s16le via ffmpeg and locate highest-energy vocalization window."""
    cmd = [
        "/opt/local/bin/ffmpeg",
        "-v",
        "error",
        "-i",
        str(in_path),
        "-t",
        "20",
        "-ac",
        "1",
        "-ar",
        "8000",
        "-f",
        "s16le",
        "-",
    ]
    res = subprocess.run(cmd, capture_output=True, check=False)
    raw = res.stdout
    if len(raw) < 1600:
        return 0.0, max_dur
    import struct

    samples = struct.unpack(f"<{len(raw) // 2}h", raw[: (len(raw) // 2) * 2])
    total_dur = len(samples) / 8000.0
    if total_dur <= max_dur + 0.15:
        return 0.0, min(total_dur, max_dur)
    win = int(max_dur * 8000)
    step = 800  # 0.1s steps
    # Prefix sum of squared energy for O(N) window search
    sq = [0.0]
    acc = 0.0
    for s in samples:
        v = float(s)
        acc += v * v
        sq.append(acc)
    best_i = 0
    best_e = -1.0
    for i in range(0, max(1, len(samples) - win), step):
        e = sq[i + win] - sq[i]
        if e > best_e:
            best_e = e
            best_i = i
    start_s = max(0.0, (best_i / 8000.0) - 0.08)
    return start_s, max_dur


def convert_audio_to_ogg(in_path: Path, out_ogg: Path, max_dur: float) -> tuple[bool, float, int]:
    start_s, dur_s = probe_duration_and_peak_window(in_path, max_dur)
    fade_out_st = max(0.1, dur_s - 0.06)
    af = (
        f"highpass=f=85,"
        f"volume=1.0,"
        f"loudnorm=I=-16:TP=-3.0:LRA=11,"
        f"afade=t=in:st=0:d=0.025,"
        f"afade=t=out:st={fade_out_st:.3f}:d=0.055"
    )
    cmd = [
        "/opt/local/bin/ffmpeg",
        "-y",
        "-v",
        "error",
        "-ss",
        f"{start_s:.3f}",
        "-t",
        f"{dur_s:.3f}",
        "-i",
        str(in_path),
        "-ac",
        "1",
        "-ar",
        "22050",
        "-af",
        af,
        "-c:a",
        "libvorbis",
        "-q:a",
        "2",
        str(out_ogg),
    ]
    r = subprocess.run(cmd, capture_output=True, check=False)
    if r.returncode != 0 or not out_ogg.is_file() or out_ogg.stat().st_size < 1500:
        # Fallback without loudnorm if clip is ultra-short
        cmd2 = [
            "/opt/local/bin/ffmpeg",
            "-y",
            "-v",
            "error",
            "-ss",
            f"{start_s:.3f}",
            "-t",
            f"{dur_s:.3f}",
            "-i",
            str(in_path),
            "-ac",
            "1",
            "-ar",
            "22050",
            "-af",
            f"highpass=f=85,afade=t=in:st=0:d=0.025,afade=t=out:st={fade_out_st:.3f}:d=0.055",
            "-c:a",
            "libvorbis",
            "-q:a",
            "2",
            str(out_ogg),
        ]
        r2 = subprocess.run(cmd2, capture_output=True, check=False)
        if r2.returncode != 0 or not out_ogg.is_file() or out_ogg.stat().st_size < 1500:
            return False, 0.0, 0
    return True, dur_s, out_ogg.stat().st_size


def fetch_audio_assets() -> list[dict]:
    AUDIO_OUT.mkdir(parents=True, exist_ok=True)
    records = []
    with tempfile.TemporaryDirectory() as td:
        tmp = Path(td)
        for stem, sources, max_dur, _min_dur in AUDIO_TARGETS:
            out_ogg = AUDIO_OUT / f"{stem}.ogg"
            ok = False
            chosen_meta = None
            candidates: list[str] = []
            for src in sources:
                if src.startswith("File:"):
                    candidates.append(src)
                else:
                    try:
                        members = commons_category_files(src, limit=12)
                        # Prefer ogg/oga/wav/mp3
                        audio_m = [
                            m
                            for m in members
                            if re.search(r"\.(ogg|oga|wav|mp3|flac)$", m, re.I)
                        ]
                        candidates.extend(audio_m[:8])
                    except Exception:
                        continue
            for ft in candidates:
                try:
                    info = commons_file_info(ft)
                except Exception:
                    continue
                if not info or not info.get("url"):
                    continue
                if not ALLOWED_LICENSE_RE.search(info["license"]):
                    continue
                if info["size"] > 10_000_000:
                    continue
                ext = Path(urllib.parse.urlparse(info["url"]).path).suffix or ".ogg"
                dl_path = tmp / f"{stem}{ext}"
                try:
                    raw = http_get(info["url"], timeout=12)
                    if len(raw) < 2000:
                        continue
                    dl_path.write_bytes(raw)
                except Exception:
                    continue
                conv_ok, dur_s, sz = convert_audio_to_ogg(dl_path, out_ogg, max_dur)
                if conv_ok:
                    ok = True
                    chosen_meta = {
                        "asset": f"grove_audio/{stem}.ogg",
                        "source_title": info["title"],
                        "artist": info["artist"],
                        "license": info["license"],
                        "source_url": info["descriptionurl"] or info["url"],
                        "bytes": sz,
                        "duration_s": round(dur_s, 2),
                    }
                    print(f"[AUDIO OK] {stem}.ogg  {sz/1024:5.1f} KB  {dur_s:.2f}s  [{info['license']}]  {info['title']}")
                    break
            if not ok:
                print(f"[AUDIO MISS] {stem}.ogg (no licensed candidate converted)")
            elif chosen_meta:
                records.append(chosen_meta)
    return records


# ---------------------------------------------------------------------------
# Field Guide Photographic Plates (420x252 JPEG, quality 82)
# ---------------------------------------------------------------------------

LOCAL_USER_PHOTOS: list[tuple[str, str, tuple[float, float, float, float], str]] = [
    # (out_stem, filename_in_cam_thumbs, crop_norm (x0,y0,x1,y1), caption)
    (
        "fauna_pnw_forest",
        "IMG_20261122_150625814_HDR.jpg",
        (0.14, 0.22, 0.86, 0.65),
        "Senvia Field Archive • Cascadia Winter Raptor in Alder Canopy (Nov 2026)",
    ),
    (
        "fauna_coastal_estuary",
        "IMG_20261205_111703545_HDR_AE.jpg",
        (0.50, 0.26, 0.90, 0.45),
        "Senvia Field Archive • Salish Black-Tailed Doe & Fawn (Dec 2026)",
    ),
    (
        "magnus_mist",
        "IMG_20261225_160724584_HDR_AE.jpg",
        (0.02, 0.22, 0.98, 0.54),
        "Senvia Field Archive • Cascadia Crepuscular Rays & Winter Horizon (Dec 2026)",
    ),
]

WIKI_PHOTO_TARGETS: list[tuple[str, list[str], str]] = [
    # Flora (4)
    ("thuja_plicata", ["Thuja plicata"], "Western Red Cedar (Thuja plicata)"),
    ("pseudotsuga_menziesii", ["Douglas fir", "Pseudotsuga menziesii"], "Douglas-Fir (Pseudotsuga menziesii)"),
    ("carnegiea_gigantea", ["Saguaro", "Carnegiea gigantea"], "Sonoran Saguaro (Carnegiea gigantea)"),
    ("phyllostachys_edulis", ["Phyllostachys edulis", "Arashiyama"], "Moso Bamboo Grove, Arashiyama"),
    # Earthen & Timber Craft (3)
    ("adobe_masonry", ["Adobe", "Taos Pueblo"], "Sun-Dried Adobe Mudbrick Masonry"),
    ("salish_plankhouse", ["Plank house", "Coast Salish"], "Coast Salish Cedar Plankhouse"),
    ("dry_stone_batter", ["Dry stone"], "Traditional Dry-Stone Battered Wall"),
    # World Heritage (9)
    ("paleolithic_cave_fresco", ["Lascaux", "Chauvet Cave"], "Paleolithic Mineral Ochre Cave Art"),
    ("stonehenge_sarsen_trilithon", ["Stonehenge"], "Stonehenge Sarsen Circle & Trilithons"),
    ("giza_pyramid_complex", ["Giza pyramid complex", "Great Pyramid of Giza"], "Great Pyramids at Giza Plateau"),
    ("gobekli_tepe_enclosure", ["Göbekli Tepe", "Gobekli Tepe"], "Göbekli Tepe Monolithic T-Pillars"),
    ("maya_solstice_pyramid", ["El Castillo, Chichen Itza", "Chichen Itza"], "Maya Solstice Pyramid (Chichén Itzá)"),
    ("classical_doric_sanctuary", ["Parthenon"], "Classical Doric Sanctuary (Parthenon)"),
    ("ellora_kailasa_rock_temple", ["Kailasa temple, Ellora", "Ellora Caves"], "Ellora Kailasa Rock-Cut Basalt Temple"),
    ("meghalaya_living_root_sanctuary", ["Living root bridge"], "Khasi Living Root Bridge, Meghalaya"),
    ("jiangnan_woodblock_scriptorium", ["Huizhou architecture", "Woodblock printing"], "Huizhou Timber & Print Courtyard"),
    # Remaining 16 Biome Fauna plates (pnw_forest & coastal_estuary use user's real PNW camera photos!)
    ("fauna_sonoran_desert", ["Coyote", "Gambel's quail"], "Sonoran Coyote (Canis latrans)"),
    ("fauna_red_rock_mesa", ["Desert bighorn sheep", "Bighorn sheep"], "Desert Bighorn Sheep (Ovis canadensis)"),
    ("fauna_alpine_river", ["Mountain goat"], "Cascade Mountain Goat (Oreamnos americanus)"),
    ("fauna_patagonia_fjord", ["Guanaco", "Andean condor"], "Patagonian Guanaco (Lama guanicoe)"),
    ("fauna_kyoto_bamboo", ["Japanese macaque", "Sika deer"], "Japanese Macaque (Macaca fuscata)"),
    ("fauna_cypress_swamp", ["Roseate spoonbill", "American alligator"], "Bayou Roseate Spoonbill (Platalea ajaja)"),
    ("fauna_tropical_jungle", ["Jaguar", "Keel-billed toucan"], "Mesoamerican Jaguar (Panthera onca)"),
    ("fauna_african_savanna", ["Impala"], "Savanna Impala (Aepyceros melampus)"),
    ("fauna_india_root_bridge", ["Chital", "Axis axis"], "Indian Chital Deer (Axis axis)"),
    ("fauna_india_carved_temple", ["Indian peafowl"], "Indian Peafowl (Pavo cristatus)"),
    ("fauna_nile_giza_plateau", ["Grey crowned crane"], "Grey Crowned Crane (Balearica regulorum)"),
    ("fauna_anatolian_steppe", ["Kit fox", "Black-backed jackal"], "Desert Fox (Vulpes macrotis)"),
    ("fauna_aegean_headland", ["Red fox"], "Red Fox (Vulpes vulpes)"),
    ("fauna_salisbury_downs", ["European red deer", "Red deer"], "Downland Cervid (Cervus elaphus)"),
    ("fauna_dordogne_karst", ["Roe deer", "Dordogne"], "Karst Valley Deer (Capreolus capreolus)"),
    ("fauna_jiangnan_mulberry", ["Common kingfisher", "Indian peafowl"], "Jiangnan Riparian Bird"),
    # Celestial & Stewardship (2)
    ("s3_celestial", ["Milky Way", "Star trail"], "Milky Way Night Sky Over Earth"),
    ("predicate_field_notes", ["Natural history", "Botanical illustration"], "Botanical Field Notes & Specimen Plate"),
]

TARGET_W, TARGET_H = 420, 252


def save_cover_jpeg(im: Image.Image, out_path: Path, quality: int = 82) -> int:
    im = ImageOps.exif_transpose(im).convert("RGB")
    framed = ImageOps.fit(im, (TARGET_W, TARGET_H), method=Image.Resampling.LANCZOS, centering=(0.5, 0.45))
    framed.save(out_path, format="JPEG", quality=quality, optimize=True, progressive=True)
    return out_path.stat().st_size


def fetch_guide_images() -> list[dict]:
    GUIDES_OUT.mkdir(parents=True, exist_ok=True)
    records = []

    # 1) User's own Nov–Dec PNW camera photographs (tight-cropped cleanly!)
    for stem, fname, (x0, y0, x1, y1), caption in LOCAL_USER_PHOTOS:
        src = CAM_THUMBS / fname
        out = GUIDES_OUT / f"{stem}.jpg"
        if not src.is_file():
            print(f"[IMG MISS] local {src}")
            continue
        with Image.open(src) as im:
            im = ImageOps.exif_transpose(im).convert("RGB")
            w, h = im.size
            crop = im.crop((int(w * x0), int(h * y0), int(w * x1), int(h * y1)))
            sz = save_cover_jpeg(crop, out, quality=84)
        records.append(
            {
                "asset": f"field_guides/{stem}.jpg",
                "source_title": fname,
                "artist": "John / Senvia Field Archive (Nov–Dec 2026)",
                "license": "Project Owner Original Photograph",
                "source_url": f"local://cam_thumbs/{fname}",
                "caption": caption,
                "bytes": sz,
            }
        )
        print(f"[IMG LOCAL] {stem}.jpg  {sz/1024:5.1f} KB  ({fname})")

    # 2) Verified Wikimedia / Wikipedia photographs
    for stem, articles, caption in WIKI_PHOTO_TARGETS:
        out = GUIDES_OUT / f"{stem}.jpg"
        meta = None
        for art in articles:
            info = wiki_summary_image(art)
            if not info:
                continue
            try:
                raw = http_get(info["download_url"], timeout=10)
                if len(raw) < 2500:
                    continue
                import io

                with Image.open(io.BytesIO(raw)) as im:
                    sz = save_cover_jpeg(im, out, quality=82)
                meta = {
                    "asset": f"field_guides/{stem}.jpg",
                    "source_title": info["title"],
                    "artist": info["artist"],
                    "license": info["license"],
                    "source_url": info["descriptionurl"],
                    "caption": caption,
                    "bytes": sz,
                }
                print(f"[IMG OK] {stem}.jpg  {sz/1024:5.1f} KB  [{info['license']}]  {info['title']}")
                break
            except Exception:
                continue
        if meta:
            records.append(meta)
        else:
            print(f"[IMG MISS] {stem}.jpg (tried {articles})")
    return records


def main() -> None:
    audio_recs = fetch_audio_assets()
    img_recs = fetch_guide_images()
    total_audio_kb = sum(r["bytes"] for r in audio_recs) / 1024.0
    total_img_kb = sum(r["bytes"] for r in img_recs) / 1024.0
    MANIFEST_OUT.write_text(
        json.dumps(
            {
                "audio_count": len(audio_recs),
                "audio_total_kb": round(total_audio_kb, 1),
                "image_count": len(img_recs),
                "image_total_kb": round(total_img_kb, 1),
                "audio": audio_recs,
                "images": img_recs,
            },
            indent=2,
        )
    )
    print(
        f"\nSUMMARY: audio={len(audio_recs)}/{len(AUDIO_TARGETS)} ({total_audio_kb:.1f} KB), "
        f"images={len(img_recs)}/{len(LOCAL_USER_PHOTOS)+len(WIKI_PHOTO_TARGETS)} ({total_img_kb:.1f} KB)"
    )


if __name__ == "__main__":
    main()
