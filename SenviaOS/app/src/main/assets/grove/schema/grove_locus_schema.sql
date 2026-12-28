-- SenviaOS Grove Canonical Locus, Parallel Variants, FTS5, Vector SVG, Dependency Graph & Morphological Lexicon Schema
-- Target database: cortex.db (Orthogonal to GroveObjects / CAB-01 tables)
PRAGMA foreign_keys = ON;

-- 1. Canonical Works (Orthogonal Domain + Literary Form + Provenance/License)
CREATE TABLE IF NOT EXISTS grove_works (
    work_id         TEXT PRIMARY KEY,           -- e.g. 'euclid.elements', 'newton.opticks', 'bible.psalms', 'talmud.berakhot', 'eb1911'
    domain_code     TEXT NOT NULL,              -- FORMAL | NAT_PHIL | MECH | LOGIC | LANG | SACRED | TALMUD | VERSE | HIST | LIFE | ENCYC
    form_code       TEXT NOT NULL,              -- TREATISE | AXIOMATIC | DIALOGUE | SCRIPTURE | FOLIO | VERSE | ARTICLE
    canonical_title TEXT NOT NULL,
    author          TEXT NOT NULL,
    orig_lang       TEXT NOT NULL,              -- ISO-639-3: grc, heb, arc, lat, deu, eng, zho, san
    era_year        INTEGER,                    -- Negative for BCE (e.g. -300 for Euclid)
    license_tag     TEXT NOT NULL,              -- PD-PRE1931 | CC0 | CC-BY-SA-3.0
    license_notes   TEXT NOT NULL
);

-- 2. Structural Locus Tree (Universal Coordinates Across All Languages & Editions)
CREATE TABLE IF NOT EXISTS locus_nodes (
    node_id         INTEGER PRIMARY KEY,
    work_id         TEXT NOT NULL REFERENCES grove_works(work_id) ON DELETE CASCADE,
    parent_id       INTEGER REFERENCES locus_nodes(node_id) ON DELETE CASCADE,
    locus_path      TEXT NOT NULL UNIQUE,       -- e.g. 'euclid.elements.1.prop.47', 'bible.psalms.23.1', 'talmud.berakhot.2a.1'
    short_ref       TEXT NOT NULL,              -- e.g. 'I.47', 'Ps 23:1', 'Berakhot 2a:1', 'Opticks Bk.I Prop.II'
    node_kind       TEXT NOT NULL,              -- BOOK | CHAPTER | FOLIO | PROPOSITION | DEFINITION | POSTULATE | AXIOM | QUERY | VERSE | STANZA | PARAGRAPH | ARTICLE
    seq_order       INTEGER NOT NULL,           -- Strict reading order within work
    alpha_prefix    TEXT                        -- 2-char uppercase prefix ('AC'..'WA') for O(1) Britannica / lexicon headword browsing
);
CREATE INDEX IF NOT EXISTS idx_locus_work_seq ON locus_nodes(work_id, seq_order);
CREATE INDEX IF NOT EXISTS idx_locus_prefix   ON locus_nodes(work_id, alpha_prefix) WHERE alpha_prefix IS NOT NULL;

-- 3. Parallel Language & Edition Variants (Primary Witness + Human Translation + Internal MT + User Notes)
CREATE TABLE IF NOT EXISTS locus_variants (
    variant_id      INTEGER PRIMARY KEY,
    node_id         INTEGER NOT NULL REFERENCES locus_nodes(node_id) ON DELETE CASCADE,
    lang_code       TEXT NOT NULL,              -- ISO-639-3: grc, heb, arc, lat, deu, eng, fra, spa, ara, zho
    nllb_code       TEXT NOT NULL,              -- NLLB-200 script tag: ell_Grek, heb_Hebr, lat_Latn, deu_Latn, eng_Latn
    edition_code    TEXT NOT NULL,              -- e.g. 'perseus_heiberg', 'perseus_heath1908', 'wlc_masoretic', 'asv1901', 'ct2_nllb600m_int8'
    provenance      TEXT NOT NULL CHECK (provenance IN ('PRIMARY', 'HUMAN_TRANS', 'INTERNAL_MT', 'USER_FORK')),
    body_text       TEXT NOT NULL,
    body_bare       TEXT NOT NULL DEFAULT '',   -- Niqqud/polytonic-stripped mirror ONLY for non-Latin scripts ('' for ASCII)
    created_utc     INTEGER NOT NULL,
    UNIQUE(node_id, lang_code, edition_code)
);
CREATE INDEX IF NOT EXISTS idx_variants_node_lang ON locus_variants(node_id, lang_code);

-- 4. Diacritic- & Niqqud-Agnostic Full-Text Search (External-Content FTS5 -> Zero Text Duplication)
-- Matches both vocalized and unvocalized Hebrew/Aramaic, polytonic and bare Greek, and accented European scripts
CREATE VIRTUAL TABLE IF NOT EXISTS locus_fts USING fts5(
    locus_path UNINDEXED,
    lang_code  UNINDEXED,
    body_text,
    body_bare,
    content='locus_variants',
    content_rowid='variant_id',
    tokenize='unicode61 remove_diacritics 2'
);

CREATE TRIGGER IF NOT EXISTS trg_variants_ai AFTER INSERT ON locus_variants BEGIN
    INSERT INTO locus_fts(rowid, locus_path, lang_code, body_text, body_bare)
    SELECT NEW.variant_id, n.locus_path, NEW.lang_code, NEW.body_text, NEW.body_bare
    FROM locus_nodes n WHERE n.node_id = NEW.node_id;
END;

CREATE TRIGGER IF NOT EXISTS trg_variants_ad AFTER DELETE ON locus_variants BEGIN
    INSERT INTO locus_fts(locus_fts, rowid, locus_path, lang_code, body_text, body_bare)
    VALUES ('delete', OLD.variant_id, '', OLD.lang_code, OLD.body_text, OLD.body_bare);
END;

CREATE TRIGGER IF NOT EXISTS trg_variants_au AFTER UPDATE ON locus_variants BEGIN
    INSERT INTO locus_fts(locus_fts, rowid, locus_path, lang_code, body_text, body_bare)
    VALUES ('delete', OLD.variant_id, '', OLD.lang_code, OLD.body_text, OLD.body_bare);
    INSERT INTO locus_fts(rowid, locus_path, lang_code, body_text, body_bare)
    SELECT NEW.variant_id, n.locus_path, NEW.lang_code, NEW.body_text, NEW.body_bare
    FROM locus_nodes n WHERE n.node_id = NEW.node_id;
END;

-- 5. Vector Diagrams & Mathematical Figures (Euclid Constructions, Newton Ray Optics, Einstein Frames, Darwin Tree)
CREATE TABLE IF NOT EXISTS locus_figures (
    figure_id       INTEGER PRIMARY KEY,
    node_id         INTEGER NOT NULL REFERENCES locus_nodes(node_id) ON DELETE CASCADE,
    caption         TEXT NOT NULL,
    svg_payload     TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_figures_node ON locus_figures(node_id);

-- 6. Cross-Reference & Axiomatic Dependency Graph (e.g. Euclid Prop I.47 -> I.46, I.41, I.14, I.4; Talmud -> Scripture)
CREATE TABLE IF NOT EXISTS locus_edges (
    src_node_id     INTEGER NOT NULL REFERENCES locus_nodes(node_id) ON DELETE CASCADE,
    dst_node_id     INTEGER NOT NULL REFERENCES locus_nodes(node_id) ON DELETE CASCADE,
    edge_type       TEXT NOT NULL,              -- DEPENDS_ON | CITES_VERSE | PARALLEL_PASSAGE | COMMENTARY_ON
    PRIMARY KEY (src_node_id, dst_node_id, edge_type)
);
CREATE INDEX IF NOT EXISTS idx_edges_dst ON locus_edges(dst_node_id);

-- 7. Classical & Multilingual Tap-to-Parse Lexicon (Greek LSJ, Latin Lewis & Short, Hebrew BDB, Aramaic Jastrow 1903, German)
CREATE TABLE IF NOT EXISTS lexicon_lemmas (
    lemma_id        INTEGER PRIMARY KEY,
    lang_code       TEXT NOT NULL,              -- grc | lat | heb | arc | deu | zho
    lemma           TEXT NOT NULL,              -- Canonical dictionary headword with diacritics/niqqud
    lemma_bare      TEXT NOT NULL,              -- Stripped form for direct keyboard/tap lookup
    pos_tag         TEXT,                       -- N, V, ADJ, PART, PREP, CONJ, PRON
    root_form       TEXT,                       -- Triliteral Semitic root or Indo-European stem
    short_gloss     TEXT NOT NULL,              -- Concise 1-line gloss
    full_entry      TEXT NOT NULL,              -- Structured sense & corpus citations
    source_dict     TEXT NOT NULL               -- LSJ | LEWIS_SHORT | BDB | JASTROW_1903 | SCI_DEU | CLASSICAL_ZHO
);
CREATE INDEX IF NOT EXISTS idx_lemma_lang_bare ON lexicon_lemmas(lang_code, lemma_bare);

CREATE TABLE IF NOT EXISTS lexicon_forms (
    lang_code       TEXT NOT NULL,
    surface_bare    TEXT NOT NULL,              -- Diacritic/niqqud-stripped inflected token in text
    morph_code      TEXT NOT NULL,              -- e.g. 'V-3SAAI', 'N-GSF', 'Qal-Perf-3ms', 'Peal-Part-mp'
    lemma_id        INTEGER NOT NULL REFERENCES lexicon_lemmas(lemma_id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_lex_surface ON lexicon_forms(lang_code, surface_bare);
