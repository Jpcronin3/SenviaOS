#!/usr/bin/env python3
"""
SenviaOS v1.7.4 — Deterministic Corpus, SVG Figure, Dependency Graph & Morphological Lexicon Ingestion Pipeline
Target database: cortex.db (grove_locus_schema.sql)

Supported deterministic sources:
  1. Perseus Digital Library TEI-XML & structured JSON (Euclid's Elements Greek Heiberg + Heath 1908 English,
     Homer, Virgil, Aristotle, Thucydides) with automatic [I. Prop. 47] axiomatic DEPENDS_ON graph extraction.
  2. Project Gutenberg UTF-8 scientific & literary treatises (Newton's Opticks 1730, Einstein's 1916/1920
     Relativity strictly stripped of any post-1928 / 1952 Appendix V material, Darwin's 1859 Origin of Species,
     Faraday, Galileo, Boole, Shakespeare's Sonnets) + embedded geometric/physical SVG figures.
  3. Sefaria-Export public-domain JSON & GCS bucket (https://storage.googleapis.com/sefaria-export/json/)
     for Hebrew Bible (Psalms, Proverbs) and Babylonian Talmud (Berakhot 2a.. folio/amud alignment + CITES_VERSE edges).
  4. 1911 Encyclopaedia Britannica JSONL headwords indexed with 2-character alpha_prefix ('AA'..'ZZ') for O(1) drill-down.
  5. Classical & Multilingual Tap-to-Parse Morphological Lexicons (Greek LSJ, Latin Lewis & Short,
     Biblical Hebrew BDB, Babylonian Aramaic Jastrow 1903, Scientific German, Classical Chinese).
"""

import argparse
import json
import re
import sqlite3
import time
import unicodedata
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Sequence, Tuple

GOOGLE_AGENT_UA = (
    "Mozilla/5.0 (compatible; Google-Agent; "
    "+https://developers.google.com/crawling/docs/crawlers-fetchers/google-agent)"
)
SEFARIA_GCS_BASE = "https://storage.googleapis.com/sefaria-export/json/"

TEI_NS = {"tei": "http://www.tei-c.org/ns/1.0"}

NLLB_SCRIPT_MAP: Dict[str, str] = {
    "grc": "ell_Grek",
    "ell": "ell_Grek",
    "heb": "heb_Hebr",
    "arc": "heb_Hebr",
    "lat": "lat_Latn",
    "deu": "deu_Latn",
    "eng": "eng_Latn",
    "fra": "fra_Latn",
    "spa": "spa_Latn",
    "ara": "arb_Arab",
    "zho": "zho_Hant",
    "jpn": "jpn_Jpan",
    "san": "san_Deva",
}

# Explicit post-1928 copyright hygiene filter for Einstein's Relativity (excludes 1952 15th-ed. Appendix V)
EINSTEIN_POST1928_PATTERNS = (
    re.compile(r"(?ms)^\s*(?:APPENDIX\s+V\b|V\.\s*\n+\s*RELATIVITY\s+AND\s+THE\s+PROBLEM\s+OF\s+SPACE\b).*"),
    re.compile(r"(?mi)^.*\b(?:Appendix\s+V|Relativity\s+and\s+the\s+Problem\s+of\s+Space|Fifteenth\s+Edition)\b.*$"),
)

EUCLID_CITATION_RE = re.compile(
    r"\[(?:(?P<book>[IVX]+)[.,]?\s*)?(?P<kind>Prop\.|Def\.|Post\.|C\.N\.)\s*(?P<num>\d+)\]",
    re.IGNORECASE,
)

ROMAN_TO_INT = {
    "I": 1, "II": 2, "III": 3, "IV": 4, "V": 5, "VI": 6, "VII": 7,
    "VIII": 8, "IX": 9, "X": 10, "XI": 11, "XII": 12, "XIII": 13,
}


def strip_diacritics(text: str) -> str:
    """
    Removes Greek polytonic accents/breathings, Hebrew niqqud & cantillation (U+0591..U+05C7),
    Arabic harakat (U+064B..U+065F), and Latin macrons/accents for deterministic bare token matching.
    """
    decomposed = unicodedata.normalize("NFD", text)
    out: List[str] = []
    for ch in decomposed:
        cp = ord(ch)
        if unicodedata.category(ch) == "Mn":
            continue
        if 0x0591 <= cp <= 0x05C7:
            continue
        if 0x064B <= cp <= 0x065F or cp == 0x0670:
            continue
        out.append(ch)
    cleaned = unicodedata.normalize("NFC", "".join(out)).lower()
    # Normalize Greek final sigma so medial/final forms resolve identically
    return cleaned.replace("ς", "σ").strip()


def compute_alpha_prefix(title: str) -> str:
    """Computes a 2-character uppercase ASCII prefix ('AA'..'ZZ', or '00') for O(1) Britannica/headword browsing."""
    bare = strip_diacritics(title).upper()
    letters = [ch for ch in bare if "A" <= ch <= "Z"]
    if len(letters) >= 2:
        return letters[0] + letters[1]
    if len(letters) == 1:
        return letters[0] + "A"
    return "00"


def strip_gutenberg_boilerplate(raw_text: str) -> str:
    txt = raw_text.lstrip("\ufeff").replace("\r\n", "\n").replace("\r", "\n")
    start_m = re.search(
        r"\*\*\*\s*START OF (?:THE|THIS) PROJECT GUTENBERG EBOOK[^\n]*\*\*\*",
        txt,
        re.IGNORECASE,
    )
    if start_m:
        txt = txt[start_m.end():]
    end_m = re.search(
        r"\*\*\*\s*END OF (?:THE|THIS) PROJECT GUTENBERG EBOOK[^\n]*\*\*\*",
        txt,
        re.IGNORECASE,
    )
    if end_m:
        txt = txt[:end_m.start()]
    return re.sub(r"\n{3,}", "\n\n", txt).strip()


def sanitize_einstein_pre1929(text: str) -> str:
    """Strictly strips any post-1928 / 1952 Appendix V additions from Einstein's Relativity."""
    cleaned = text
    for pat in EINSTEIN_POST1928_PATTERNS:
        cleaned = pat.sub("", cleaned)
    return cleaned.strip()


def init_db(db_path: Path, schema_sql_path: Path) -> sqlite3.Connection:
    conn = sqlite3.connect(str(db_path))
    conn.execute("PRAGMA journal_mode = WAL;")
    conn.execute("PRAGMA synchronous = NORMAL;")
    conn.execute("PRAGMA foreign_keys = ON;")
    conn.executescript(schema_sql_path.read_text(encoding="utf-8"))
    return conn


def register_work(
    conn: sqlite3.Connection,
    work_id: str,
    domain: str,
    form: str,
    title: str,
    author: str,
    orig_lang: str,
    era_year: Optional[int],
    license_tag: str,
    license_notes: str,
) -> None:
    conn.execute(
        """
        INSERT INTO grove_works
            (work_id, domain_code, form_code, canonical_title, author, orig_lang, era_year, license_tag, license_notes)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT(work_id) DO UPDATE SET
            domain_code = excluded.domain_code,
            form_code = excluded.form_code,
            canonical_title = excluded.canonical_title,
            author = excluded.author,
            orig_lang = excluded.orig_lang,
            era_year = excluded.era_year,
            license_tag = excluded.license_tag,
            license_notes = excluded.license_notes
        """,
        (work_id, domain, form, title, author, orig_lang, era_year, license_tag, license_notes),
    )


def upsert_node(
    conn: sqlite3.Connection,
    work_id: str,
    parent_id: Optional[int],
    locus_path: str,
    short_ref: str,
    kind: str,
    seq_order: int,
    alpha_prefix: Optional[str] = None,
) -> int:
    conn.execute(
        """
        INSERT INTO locus_nodes (work_id, parent_id, locus_path, short_ref, node_kind, seq_order, alpha_prefix)
        VALUES (?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT(locus_path) DO UPDATE SET
            parent_id = excluded.parent_id,
            short_ref = excluded.short_ref,
            node_kind = excluded.node_kind,
            seq_order = excluded.seq_order,
            alpha_prefix = excluded.alpha_prefix
        """,
        (work_id, parent_id, locus_path, short_ref, kind, seq_order, alpha_prefix),
    )
    row = conn.execute("SELECT node_id FROM locus_nodes WHERE locus_path = ?", (locus_path,)).fetchone()
    if row is None:
        raise RuntimeError(f"Failed to resolve node_id for locus_path={locus_path}")
    return int(row[0])


def upsert_variant(
    conn: sqlite3.Connection,
    node_id: int,
    lang: str,
    nllb: Optional[str],
    edition: str,
    provenance: str,
    text: str,
    created_utc: Optional[int] = None,
) -> int:
    clean = re.sub(r"[ \t]+", " ", text.replace("\r\n", "\n").replace("\r", "\n")).strip()
    if not clean:
        return -1
    nllb_tag = nllb or NLLB_SCRIPT_MAP.get(lang, "eng_Latn")
    ts = int(created_utc if created_utc is not None else time.time())
    stripped = strip_diacritics(clean) if lang in ("grc", "ell", "heb", "arc", "ara") else ""
    body_bare = stripped if stripped and stripped != clean.lower() else ""
    conn.execute(
        """
        INSERT INTO locus_variants (node_id, lang_code, nllb_code, edition_code, provenance, body_text, body_bare, created_utc)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT(node_id, lang_code, edition_code) DO UPDATE SET
            nllb_code = excluded.nllb_code,
            provenance = excluded.provenance,
            body_text = excluded.body_text,
            body_bare = excluded.body_bare
        """,
        (node_id, lang, nllb_tag, edition, provenance, clean, body_bare, ts),
    )
    row = conn.execute(
        "SELECT variant_id FROM locus_variants WHERE node_id = ? AND lang_code = ? AND edition_code = ?",
        (node_id, lang, edition),
    ).fetchone()
    return int(row[0]) if row else -1


def upsert_figure(conn: sqlite3.Connection, node_id: int, caption: str, svg_payload: str) -> None:
    svg_clean = svg_payload.strip()
    if not svg_clean:
        return
    existing = conn.execute(
        "SELECT figure_id FROM locus_figures WHERE node_id = ? AND caption = ?",
        (node_id, caption),
    ).fetchone()
    if existing:
        conn.execute(
            "UPDATE locus_figures SET svg_payload = ? WHERE figure_id = ?",
            (svg_clean, int(existing[0])),
        )
    else:
        conn.execute(
            "INSERT INTO locus_figures (node_id, caption, svg_payload) VALUES (?, ?, ?)",
            (node_id, caption, svg_clean),
        )


def upsert_edge_by_path(
    conn: sqlite3.Connection,
    src_locus_path: str,
    dst_locus_path: str,
    edge_type: str,
) -> bool:
    if src_locus_path == dst_locus_path:
        return False
    src_row = conn.execute("SELECT node_id FROM locus_nodes WHERE locus_path = ?", (src_locus_path,)).fetchone()
    dst_row = conn.execute("SELECT node_id FROM locus_nodes WHERE locus_path = ?", (dst_locus_path,)).fetchone()
    if not src_row or not dst_row:
        return False
    conn.execute(
        """
        INSERT OR IGNORE INTO locus_edges (src_node_id, dst_node_id, edge_type)
        VALUES (?, ?, ?)
        """,
        (int(src_row[0]), int(dst_row[0]), edge_type),
    )
    return True


def upsert_lexicon_lemma(
    conn: sqlite3.Connection,
    lang_code: str,
    lemma: str,
    pos_tag: str,
    root_form: Optional[str],
    short_gloss: str,
    full_entry: str,
    source_dict: str,
    surface_forms: Optional[Sequence[Tuple[str, str]]] = None,
) -> int:
    lemma_bare = strip_diacritics(lemma)
    existing = conn.execute(
        "SELECT lemma_id FROM lexicon_lemmas WHERE lang_code = ? AND lemma = ? AND source_dict = ?",
        (lang_code, lemma, source_dict),
    ).fetchone()
    if existing:
        lemma_id = int(existing[0])
        conn.execute(
            """
            UPDATE lexicon_lemmas
            SET lemma_bare = ?, pos_tag = ?, root_form = ?, short_gloss = ?, full_entry = ?
            WHERE lemma_id = ?
            """,
            (lemma_bare, pos_tag, root_form, short_gloss, full_entry, lemma_id),
        )
    else:
        cur = conn.execute(
            """
            INSERT INTO lexicon_lemmas
                (lang_code, lemma, lemma_bare, pos_tag, root_form, short_gloss, full_entry, source_dict)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (lang_code, lemma, lemma_bare, pos_tag, root_form, short_gloss, full_entry, source_dict),
        )
        lemma_id = int(cur.lastrowid)

    # Always register the headword itself as a parseable bare form
    all_forms: List[Tuple[str, str]] = [(lemma, f"{pos_tag}-LEMMA")]
    if surface_forms:
        all_forms.extend(surface_forms)

    for surf, morph in all_forms:
        sb = strip_diacritics(surf)
        if not sb:
            continue
        exists_form = conn.execute(
            """
            SELECT 1 FROM lexicon_forms
            WHERE lang_code = ? AND surface_bare = ? AND morph_code = ? AND lemma_id = ?
            """,
            (lang_code, sb, morph, lemma_id),
        ).fetchone()
        if not exists_form:
            conn.execute(
                "INSERT INTO lexicon_forms (lang_code, surface_bare, morph_code, lemma_id) VALUES (?, ?, ?, ?)",
                (lang_code, sb, morph, lemma_id),
            )
    return lemma_id


# ---------------------------------------------------------------------------
# 1. Euclid's Elements (Perseus TEI-XML + Heath English + Axiomatic Graph)
# ---------------------------------------------------------------------------
def extract_euclid_dependencies(conn: sqlite3.Connection, src_path: str, current_book: int, body_text: str) -> int:
    linked = 0
    for m in EUCLID_CITATION_RE.finditer(body_text):
        bk_raw = (m.group("book") or "").upper()
        book_num = ROMAN_TO_INT.get(bk_raw, current_book)
        kind_raw = m.group("kind").lower()
        num = int(m.group("num"))
        if kind_raw.startswith("prop"):
            sub = "prop"
        elif kind_raw.startswith("def"):
            sub = "def"
        elif kind_raw.startswith("post"):
            sub = "post"
        else:
            sub = "cn"
        dst_path = f"euclid.elements.{book_num}.{sub}.{num}"
        if upsert_edge_by_path(conn, src_path, dst_path, "DEPENDS_ON"):
            linked += 1
    return linked


def ingest_euclid_perseus(
    conn: sqlite3.Connection,
    grc_xml: Path,
    eng_xml: Path,
    created_utc: Optional[int] = None,
) -> int:
    register_work(
        conn,
        "euclid.elements",
        "FORMAL",
        "AXIOMATIC",
        "Elements (Stoicheia)",
        "Euclid of Alexandria",
        "grc",
        -300,
        "CC-BY-SA-3.0",
        "Greek: J. L. Heiberg (1883-1888 PD); English: Sir Thomas L. Heath (1908 PD) / Perseus Digital Library TEI.",
    )

    def parse_tei_units(xml_path: Path) -> Tuple[List[Tuple[int, str, int, str, str]], Dict[str, Tuple[str, str]]]:
        tree = ET.parse(str(xml_path))
        root = tree.getroot()
        units: List[Tuple[int, str, int, str, str]] = []
        figs: Dict[str, Tuple[str, str]] = {}
        books = root.findall(".//tei:div[@type='textpart'][@subtype='book']", TEI_NS)
        if not books:
            books = root.findall(".//div[@subtype='book']")
        for b_el in books:
            b_num = int(b_el.attrib.get("n", "1"))
            children = b_el.findall("./tei:div[@type='textpart']", TEI_NS) or b_el.findall("./div")
            for c_el in children:
                subtype = c_el.attrib.get("subtype", "prop").lower()
                sub_map = {
                    "definition": "def", "def": "def",
                    "postulate": "post", "post": "post",
                    "common_notion": "cn", "cn": "cn",
                    "proposition": "prop", "prop": "prop",
                }
                sub_code = sub_map.get(subtype, "prop")
                n_raw = c_el.attrib.get("n", "1")
                if not n_raw.isdigit():
                    continue
                item_num = int(n_raw)
                # Extract optional inline SVG figure
                svg_el = c_el.find(".//{http://www.w3.org/2000/svg}svg") or c_el.find(".//svg")
                lpath = f"euclid.elements.{b_num}.{sub_code}.{item_num}"
                if svg_el is not None:
                    cap_el = c_el.find(".//tei:figDesc", TEI_NS) or c_el.find(".//figDesc")
                    cap_txt = "".join(cap_el.itertext()).strip() if cap_el is not None else f"Euclid {b_num}.{item_num}"
                    figs[lpath] = (cap_txt, ET.tostring(svg_el, encoding="unicode"))
                txt_parts = [t.strip() for t in c_el.itertext() if t and t.strip()]
                body = " ".join(txt_parts)
                units.append((b_num, sub_code, item_num, lpath, body))
        return units, figs

    grc_units, grc_figs = parse_tei_units(grc_xml)
    eng_units, eng_figs = parse_tei_units(eng_xml)
    eng_by_path = {lp: body for (_, _, _, lp, body) in eng_units}

    seq = 0
    book_nodes: Dict[int, int] = {}
    pending_dep_texts: List[Tuple[str, int, str]] = []

    with conn:
        for b_num, sub_code, item_num, lpath, grc_body in grc_units:
            if b_num not in book_nodes:
                seq += 1
                book_nodes[b_num] = upsert_node(
                    conn,
                    "euclid.elements",
                    None,
                    f"euclid.elements.{b_num}",
                    f"Book {b_num}",
                    "BOOK",
                    seq,
                )
            seq += 1
            kind_map = {
                "def": ("DEFINITION", f"I.Def.{item_num}" if b_num == 1 else f"{b_num}.Def.{item_num}"),
                "post": ("POSTULATE", f"I.Post.{item_num}" if b_num == 1 else f"{b_num}.Post.{item_num}"),
                "cn": ("AXIOM", f"I.C.N.{item_num}" if b_num == 1 else f"{b_num}.C.N.{item_num}"),
                "prop": ("PROPOSITION", f"I.{item_num}" if b_num == 1 else f"{b_num}.{item_num}"),
            }
            n_kind, s_ref = kind_map.get(sub_code, ("PROPOSITION", f"{b_num}.{item_num}"))
            nid = upsert_node(conn, "euclid.elements", book_nodes[b_num], lpath, s_ref, n_kind, seq)
            upsert_variant(conn, nid, "grc", "ell_Grek", "perseus_heiberg", "PRIMARY", grc_body, created_utc)
            eng_body = eng_by_path.get(lpath, "")
            if eng_body:
                upsert_variant(conn, nid, "eng", "eng_Latn", "perseus_heath1908", "HUMAN_TRANS", eng_body, created_utc)
                pending_dep_texts.append((lpath, b_num, eng_body))
            fig = eng_figs.get(lpath) or grc_figs.get(lpath)
            if fig:
                upsert_figure(conn, nid, fig[0], fig[1])

        for src_lp, b_num, e_txt in pending_dep_texts:
            extract_euclid_dependencies(conn, src_lp, b_num, e_txt)

    return seq


# ---------------------------------------------------------------------------
# 2. Project Gutenberg Scientific & Literary Treatises (Newton, Einstein, etc.)
# ---------------------------------------------------------------------------
def ingest_gutenberg_work(
    conn: sqlite3.Connection,
    txt_path: Path,
    work_id: str,
    domain: str,
    form: str,
    title: str,
    author: str,
    orig_lang: str,
    era_year: int,
    edition_code: str = "gutenberg_pd",
    provenance: str = "PRIMARY",
    lang_code: Optional[str] = None,
    max_sections: int = 64,
    created_utc: Optional[int] = None,
) -> int:
    raw = txt_path.read_text(encoding="utf-8", errors="replace")
    clean = strip_gutenberg_boilerplate(raw)
    if "einstein" in work_id.lower() or "relativity" in title.lower():
        clean = sanitize_einstein_pre1929(clean)

    register_work(
        conn,
        work_id,
        domain,
        form,
        title,
        author,
        orig_lang,
        era_year,
        "PD-PRE1931",
        f"Public-domain pre-1929 critical edition ({edition_code}); post-1928 appendices excluded.",
    )

    heading_re = re.compile(
        r"(?m)^(?:BOOK\s+[IVXLC]+|CHAPTER\s+[IVXLC\d]+|PART\s+[IVXLC\d]+|"
        r"PROPOSITION\s+[IVXLC\d]+\.?|DEFIN\.\s*[IVXLC\d]+\.?|AXIOM\s+[IVXLC\d]+\.?|"
        r"Query\s+\d+\.?|[IVXLC]{1,6}\s*$)"
    )
    matches = list(heading_re.finditer(clean))
    sections: List[Tuple[str, str]] = []
    if len(matches) >= 3:
        for idx, m in enumerate(matches[:max_sections]):
            start = m.start()
            end = matches[idx + 1].start() if idx + 1 < len(matches) else len(clean)
            chunk = clean[start:end].strip()
            if len(chunk) < 45:
                continue
            first_line = chunk.splitlines()[0].strip()[:64]
            sections.append((first_line, chunk))
    else:
        paras = [p.strip() for p in clean.split("\n\n") if len(p.strip()) >= 60]
        for idx, p in enumerate(paras[:max_sections], start=1):
            sections.append((f"Sec. {idx}", p))

    v_lang = lang_code or orig_lang
    seq = 0
    with conn:
        for idx, (sec_hdr, body) in enumerate(sections, start=1):
            seq += 1
            lpath = f"{work_id}.sec.{idx}"
            nid = upsert_node(conn, work_id, None, lpath, sec_hdr, "CHAPTER", seq)
            upsert_variant(conn, nid, v_lang, NLLB_SCRIPT_MAP.get(v_lang, "eng_Latn"), edition_code, provenance, body, created_utc)
    return seq


# ---------------------------------------------------------------------------
# 3. Sefaria-Export Public-Domain Scripture & Babylonian Talmud (GCS / JSON)
# ---------------------------------------------------------------------------
def fetch_sefaria_gcs_json(object_rel_path: str, timeout: int = 35) -> Any:
    encoded = "/".join(urllib.parse.quote(seg) for seg in object_rel_path.lstrip("/").split("/"))
    url = SEFARIA_GCS_BASE + encoded
    req = urllib.request.Request(url, headers={"User-Agent": GOOGLE_AGENT_UA})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def clean_sefaria_inline_html(raw: str) -> str:
    txt = re.sub(r"<[^>]+>", "", raw)
    return re.sub(r"\s+", " ", txt).strip()


def ingest_sefaria_work(
    conn: sqlite3.Connection,
    work_id: str,
    domain: str,
    form: str,
    title: str,
    author: str,
    era_year: int,
    heb_merged: Dict[str, Any],
    eng_merged: Dict[str, Any],
    short_prefix: str,
    heb_edition: str = "sefaria_masoretic",
    eng_edition: str = "sefaria_pd_eng",
    created_utc: Optional[int] = None,
) -> int:
    register_work(
        conn,
        work_id,
        domain,
        form,
        title,
        author,
        "heb",
        era_year,
        "PD-PRE1931",
        "Masoretic Hebrew witness + public-domain English translation (Sefaria-Export PD / ASV).",
    )
    heb_chaps = heb_merged.get("text", [])
    eng_chaps = eng_merged.get("text", [])
    seq = 0
    with conn:
        for c_idx, h_verses in enumerate(heb_chaps):
            if not isinstance(h_verses, list) or not h_verses:
                continue
            chap_num = c_idx + 1
            seq += 1
            chap_nid = upsert_node(
                conn,
                work_id,
                None,
                f"{work_id}.{chap_num}",
                f"{short_prefix} {chap_num}",
                "CHAPTER",
                seq,
            )
            e_verses = eng_chaps[c_idx] if c_idx < len(eng_chaps) and isinstance(eng_chaps[c_idx], list) else []
            for v_idx, h_raw in enumerate(h_verses):
                h_txt = clean_sefaria_inline_html(str(h_raw)) if h_raw else ""
                e_txt = clean_sefaria_inline_html(str(e_verses[v_idx])) if v_idx < len(e_verses) and e_verses[v_idx] else ""
                if not h_txt and not e_txt:
                    continue
                verse_num = v_idx + 1
                seq += 1
                v_path = f"{work_id}.{chap_num}.{verse_num}"
                v_nid = upsert_node(
                    conn,
                    work_id,
                    chap_nid,
                    v_path,
                    f"{short_prefix} {chap_num}:{verse_num}",
                    "VERSE",
                    seq,
                )
                if h_txt:
                    upsert_variant(conn, v_nid, "heb", "heb_Hebr", heb_edition, "PRIMARY", h_txt, created_utc)
                if e_txt:
                    upsert_variant(conn, v_nid, "eng", "eng_Latn", eng_edition, "HUMAN_TRANS", e_txt, created_utc)
    return seq


def ingest_sefaria_talmud(
    conn: sqlite3.Connection,
    tractate_slug: str,
    tractate_title: str,
    arc_merged: Dict[str, Any],
    eng_merged: Dict[str, Any],
    arc_edition: str = "vilna_bavli",
    eng_edition: str = "rodkinson_pd",
    created_utc: Optional[int] = None,
) -> int:
    """
    Maps Sefaria 0-indexed Talmud amud arrays into canonical Vilna folio coordinates:
      index 0 -> 1a (empty), index 1 -> 1b (empty), index 2 -> 2a, index 3 -> 2b, ...
      daf = (amud_idx // 2) + 1, side = 'a' if amud_idx % 2 == 0 else 'b'.
    """
    work_id = f"talmud.{tractate_slug}"
    register_work(
        conn,
        work_id,
        "TALMUD",
        "FOLIO",
        f"Babylonian Talmud — Tractate {tractate_title}",
        "Tannaim & Amoraim (redacted c. 500 CE)",
        "arc",
        500,
        "PD-PRE1931",
        "Vilna Hebrew/Babylonian Aramaic witness + public-domain English translation.",
    )
    arc_pages = arc_merged.get("text", [])
    eng_pages = eng_merged.get("text", [])
    ps_cite_re = re.compile(r"\b(?:Psalms?|Ps\.|Tehillim)\s+(\d+):(\d+)\b", re.IGNORECASE)
    prov_cite_re = re.compile(r"\b(?:Proverbs?|Prov\.)\s+(\d+):(\d+)\b", re.IGNORECASE)

    seq = 0
    pending_cites: List[Tuple[str, str]] = []
    with conn:
        for amud_idx, segs in enumerate(arc_pages):
            if not isinstance(segs, list) or not any(str(x).strip() for x in segs):
                continue
            daf = (amud_idx // 2) + 1
            side = "a" if amud_idx % 2 == 0 else "b"
            folio_ref = f"{daf}{side}"
            seq += 1
            folio_nid = upsert_node(
                conn,
                work_id,
                None,
                f"{work_id}.{folio_ref}",
                f"{tractate_title} {folio_ref}",
                "FOLIO",
                seq,
            )
            e_segs = eng_pages[amud_idx] if amud_idx < len(eng_pages) and isinstance(eng_pages[amud_idx], list) else []
            for s_idx, a_raw in enumerate(segs):
                a_txt = clean_sefaria_inline_html(str(a_raw)) if a_raw else ""
                e_txt = clean_sefaria_inline_html(str(e_segs[s_idx])) if s_idx < len(e_segs) and e_segs[s_idx] else ""
                if not a_txt and not e_txt:
                    continue
                seg_num = s_idx + 1
                seq += 1
                seg_path = f"{work_id}.{folio_ref}.{seg_num}"
                seg_nid = upsert_node(
                    conn,
                    work_id,
                    folio_nid,
                    seg_path,
                    f"{tractate_title} {folio_ref}:{seg_num}",
                    "PARAGRAPH",
                    seq,
                )
                if a_txt:
                    upsert_variant(conn, seg_nid, "arc", "heb_Hebr", arc_edition, "PRIMARY", a_txt, created_utc)
                if e_txt:
                    upsert_variant(conn, seg_nid, "eng", "eng_Latn", eng_edition, "HUMAN_TRANS", e_txt, created_utc)
                    for pm in ps_cite_re.finditer(e_txt):
                        pending_cites.append((seg_path, f"bible.psalms.{pm.group(1)}.{pm.group(2)}"))
                    for prm in prov_cite_re.finditer(e_txt):
                        pending_cites.append((seg_path, f"bible.proverbs.{prm.group(1)}.{prm.group(2)}"))

        for src_lp, dst_lp in pending_cites:
            upsert_edge_by_path(conn, src_lp, dst_lp, "CITES_VERSE")
    return seq


# ---------------------------------------------------------------------------
# 4. 1911 Encyclopaedia Britannica JSONL (2-letter alpha_prefix O(1) index)
# ---------------------------------------------------------------------------
def ingest_eb1911_jsonl(
    conn: sqlite3.Connection,
    jsonl_path: Path,
    created_utc: Optional[int] = None,
) -> int:
    register_work(
        conn,
        "eb1911",
        "ENCYC",
        "ARTICLE",
        "Encyclopædia Britannica (11th Edition, 1911)",
        "Hugh Chisholm (ed.) & Cambridge Scholars",
        "eng",
        1911,
        "PD-PRE1931",
        "1911 Encyclopædia Britannica 11th Edition (public domain worldwide pre-1929).",
    )
    seq = 0
    with conn:
        for raw_line in jsonl_path.read_text(encoding="utf-8").splitlines():
            line = raw_line.strip()
            if not line:
                continue
            item = json.loads(line)
            headword = str(item["headword"]).strip()
            slug = re.sub(r"[^a-z0-9]+", "_", strip_diacritics(headword)).strip("_") or f"art_{seq + 1}"
            body = str(item["body_text"]).strip()
            if not body:
                continue
            seq += 1
            prefix = compute_alpha_prefix(headword)
            lpath = f"eb1911.{prefix.lower()}.{slug}"
            nid = upsert_node(conn, "eb1911", None, lpath, headword, "ARTICLE", seq, alpha_prefix=prefix)
            upsert_variant(conn, nid, "eng", "eng_Latn", "cambridge_1911", "PRIMARY", body, created_utc)
            if "svg_payload" in item and item["svg_payload"]:
                upsert_figure(conn, nid, str(item.get("figure_caption", headword)), str(item["svg_payload"]))
    return seq


# ---------------------------------------------------------------------------
# 5. Structured Multi-Domain Bundle JSON + SQL Seed Exporter
# ---------------------------------------------------------------------------
def ingest_structured_bundle(conn: sqlite3.Connection, bundle: Dict[str, Any]) -> Dict[str, int]:
    """
    Ingests a complete multi-work, multi-language, SVG-illustrated, graph-linked,
    and morphologically indexed JSON bundle into cortex.db in a single transaction.
    """
    created_utc = int(bundle.get("created_utc", 1733616000))
    counts = {"works": 0, "nodes": 0, "variants": 0, "figures": 0, "edges": 0, "lemmas": 0}

    with conn:
        for w in bundle.get("works", []):
            register_work(
                conn,
                w["work_id"],
                w["domain_code"],
                w["form_code"],
                w["canonical_title"],
                w["author"],
                w["orig_lang"],
                w.get("era_year"),
                w["license_tag"],
                w["license_notes"],
            )
            counts["works"] += 1

            path_to_id: Dict[str, int] = {}
            for seq_idx, nd in enumerate(w.get("nodes", []), start=1):
                parent_lp = nd.get("parent_locus_path")
                parent_id = path_to_id.get(parent_lp) if parent_lp else None
                alpha = nd.get("alpha_prefix")
                if alpha is None and w["work_id"] == "eb1911":
                    alpha = compute_alpha_prefix(nd["short_ref"])
                nid = upsert_node(
                    conn,
                    w["work_id"],
                    parent_id,
                    nd["locus_path"],
                    nd["short_ref"],
                    nd["node_kind"],
                    int(nd.get("seq_order", seq_idx)),
                    alpha_prefix=alpha,
                )
                path_to_id[nd["locus_path"]] = nid
                counts["nodes"] += 1

                for var in nd.get("variants", []):
                    vid = upsert_variant(
                        conn,
                        nid,
                        var["lang_code"],
                        var.get("nllb_code"),
                        var["edition_code"],
                        var["provenance"],
                        var["body_text"],
                        created_utc=created_utc,
                    )
                    if vid > 0:
                        counts["variants"] += 1

                for fig in nd.get("figures", []):
                    upsert_figure(conn, nid, fig["caption"], fig["svg_payload"])
                    counts["figures"] += 1

        for ed in bundle.get("edges", []):
            if upsert_edge_by_path(conn, ed["src_locus_path"], ed["dst_locus_path"], ed["edge_type"]):
                counts["edges"] += 1

        # Also auto-extract Euclid [I. Prop. X] / [Def. X] / [Post. X] / [C.N. X] dependency edges
        euc_rows = conn.execute(
            """
            SELECT n.locus_path, v.body_text
            FROM locus_nodes n
            JOIN locus_variants v ON v.node_id = n.node_id
            WHERE n.work_id = 'euclid.elements' AND v.lang_code = 'eng'
            """
        ).fetchall()
        for lp, btxt in euc_rows:
            parts = lp.split(".")
            bk = int(parts[2]) if len(parts) > 2 and parts[2].isdigit() else 1
            counts["edges"] += extract_euclid_dependencies(conn, lp, bk, btxt)

        for lex in bundle.get("lexicon", []):
            forms = [(f[0], f[1]) for f in lex.get("forms", [])]
            upsert_lexicon_lemma(
                conn,
                lex["lang_code"],
                lex["lemma"],
                lex.get("pos_tag", "N"),
                lex.get("root_form"),
                lex["short_gloss"],
                lex["full_entry"],
                lex["source_dict"],
                surface_forms=forms,
            )
            counts["lemmas"] += 1

    return counts


def _sql_quote(val: Any) -> str:
    if val is None:
        return "NULL"
    if isinstance(val, bool):
        return "1" if val else "0"
    if isinstance(val, (int, float)):
        return str(val)
    norm = str(val).replace("\r\n", "\n").replace("\r", "\n")
    parts = [p.replace("'", "''") for p in norm.split("\n")]
    if len(parts) == 1:
        return f"'{parts[0]}'"
    return "(" + " || char(10) || ".join(f"'{p}'" for p in parts) + ")" 


def export_locus_seed_sql(conn: sqlite3.Connection, out_sql_path: Path) -> None:
    """
    Exports deterministic INSERT OR IGNORE statements for all 7 canonical tables
    so cortex.db populates locus_fts automatically via trg_variants_ai on Android boot.
    """
    lines: List[str] = [
        "-- SenviaOS Grove Canonical Locus, Parallel Variants, SVG Figures, Dependency Graph & Morphological Lexicon Seed",
        "-- Generated deterministically by tools/grove_ingest.py",
    ]
    table_specs = [
        ("grove_works", ("work_id", "domain_code", "form_code", "canonical_title", "author", "orig_lang", "era_year", "license_tag", "license_notes"), "work_id"),
        ("locus_nodes", ("node_id", "work_id", "parent_id", "locus_path", "short_ref", "node_kind", "seq_order", "alpha_prefix"), "node_id"),
        ("locus_variants", ("variant_id", "node_id", "lang_code", "nllb_code", "edition_code", "provenance", "body_text", "body_bare", "created_utc"), "variant_id"),
        ("locus_figures", ("figure_id", "node_id", "caption", "svg_payload"), "figure_id"),
        ("locus_edges", ("src_node_id", "dst_node_id", "edge_type"), "src_node_id, dst_node_id, edge_type"),
        ("lexicon_lemmas", ("lemma_id", "lang_code", "lemma", "lemma_bare", "pos_tag", "root_form", "short_gloss", "full_entry", "source_dict"), "lemma_id"),
        ("lexicon_forms", ("lang_code", "surface_bare", "morph_code", "lemma_id"), "lang_code, surface_bare, morph_code, lemma_id"),
    ]
    for tbl, cols, order_by in table_specs:
        col_csv = ", ".join(cols)
        rows = conn.execute(f"SELECT {col_csv} FROM {tbl} ORDER BY {order_by}").fetchall()
        lines.append(f"-- Table: {tbl} ({len(rows)} rows)")
        for r in rows:
            vals_csv = ", ".join(_sql_quote(v) for v in r)
            lines.append(f"INSERT OR IGNORE INTO {tbl} ({col_csv}) VALUES ({vals_csv});")
    out_sql_path.parent.mkdir(parents=True, exist_ok=True)
    out_sql_path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def build_cli() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(description="SenviaOS Grove Canonical Locus & Lexicon Ingestion Pipeline")
    p.add_argument("--db", type=Path, required=True, help="Target SQLite cortex.db path")
    p.add_argument("--schema", type=Path, required=True, help="Path to grove_locus_schema.sql")
    p.add_argument("--bundle-json", type=Path, help="Ingest a structured multi-domain JSON corpus bundle")
    p.add_argument("--euclid-grc-xml", type=Path, help="Perseus Euclid Elements Greek TEI-XML")
    p.add_argument("--euclid-eng-xml", type=Path, help="Perseus Euclid Elements Heath English TEI-XML")
    p.add_argument("--gutenberg-txt", type=Path, help="Project Gutenberg UTF-8 text file")
    p.add_argument("--work-id", type=str, default="custom.work", help="Work ID for single Gutenberg ingestion")
    p.add_argument("--domain", type=str, default="NAT_PHIL", help="Domain code for single Gutenberg ingestion")
    p.add_argument("--title", type=str, default="Untitled Treatise", help="Canonical title for single ingestion")
    p.add_argument("--author", type=str, default="Unknown", help="Author for single ingestion")
    p.add_argument("--orig-lang", type=str, default="eng", help="ISO-639-3 language code")
    p.add_argument("--era-year", type=int, default=1900, help="Publication year (negative for BCE)")
    p.add_argument("--eb1911-jsonl", type=Path, help="1911 Encyclopaedia Britannica JSONL file")
    p.add_argument("--export-sql", type=Path, help="Export deterministic SQL seed file after ingestion")
    return p


def main() -> int:
    args = build_cli().parse_args()
    conn = init_db(args.db, args.schema)
    try:
        if args.bundle_json:
            bundle = json.loads(args.bundle_json.read_text(encoding="utf-8"))
            stats = ingest_structured_bundle(conn, bundle)
            print(f"[grove_ingest] Bundle ingested: {json.dumps(stats)}")
        if args.euclid_grc_xml and args.euclid_eng_xml:
            n = ingest_euclid_perseus(conn, args.euclid_grc_xml, args.euclid_eng_xml)
            print(f"[grove_ingest] Euclid TEI ingested: {n} nodes")
        if args.gutenberg_txt:
            n = ingest_gutenberg_work(
                conn,
                args.gutenberg_txt,
                work_id=args.work_id,
                domain=args.domain,
                form="TREATISE",
                title=args.title,
                author=args.author,
                orig_lang=args.orig_lang,
                era_year=args.era_year,
            )
            print(f"[grove_ingest] Gutenberg work '{args.work_id}' ingested: {n} nodes")
        if args.eb1911_jsonl:
            n = ingest_eb1911_jsonl(conn, args.eb1911_jsonl)
            print(f"[grove_ingest] Britannica 1911 JSONL ingested: {n} articles")
        if args.export_sql:
            export_locus_seed_sql(conn, args.export_sql)
            print(f"[grove_ingest] Exported SQL seed -> {args.export_sql}")
    finally:
        conn.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
