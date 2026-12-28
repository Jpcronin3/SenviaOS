-- SenviaOS Grove Schema Revision 46 (`senvia-cortex`, Universal Android fts4 + B-Tree Index)
CREATE TABLE IF NOT EXISTS grove_meta (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS Sources (
    id TEXT PRIMARY KEY,
    org TEXT NOT NULL,
    dataset TEXT NOT NULL,
    version TEXT NOT NULL,
    sha256 TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS GroveObjects (
    row_id INTEGER PRIMARY KEY,
    id TEXT NOT NULL UNIQUE,
    object_type TEXT NOT NULL CHECK (object_type IN ('AXIOM','AMBIENCE','ENVIRONMENT','CONCEPT','DOCUMENT','SCROLL','GLYPH','PROTOCOL','CURRICULUM','ARTIFACT')),
    title TEXT NOT NULL,
    domain TEXT NOT NULL,
    symbolic_repr TEXT,
    body_text TEXT NOT NULL,
    artifact_rel_path TEXT,
    artifact_mime TEXT,
    integrity_state TEXT NOT NULL CHECK (integrity_state IN ('ACCEPTED_K','SUPERSEDED')),
    provenance_kind TEXT NOT NULL CHECK (provenance_kind IN ('VENDOR_SEED','USER_CREATED','IMPORTED','GENERATED')),
    provenance_ref TEXT NOT NULL,
    derived_from TEXT,
    source_id TEXT REFERENCES Sources(id),
    created_at_ms INTEGER NOT NULL,
    updated_at_ms INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_grove_objects_state_updated
    ON GroveObjects(integrity_state, updated_at_ms DESC);

CREATE INDEX IF NOT EXISTS idx_grove_objects_domain
    ON GroveObjects(domain);

CREATE VIRTUAL TABLE IF NOT EXISTS grove_search USING fts4(
    grove_id,
    title,
    domain,
    body_text
);

CREATE TRIGGER IF NOT EXISTS go_ai AFTER INSERT ON GroveObjects BEGIN
    INSERT INTO grove_search(docid, grove_id, title, domain, body_text)
    VALUES (new.row_id, new.id, new.title, new.domain, new.body_text);
END;

CREATE TRIGGER IF NOT EXISTS go_ad AFTER DELETE ON GroveObjects BEGIN
    DELETE FROM grove_search WHERE docid = old.row_id;
END;

CREATE TRIGGER IF NOT EXISTS go_au AFTER UPDATE ON GroveObjects BEGIN
    DELETE FROM grove_search WHERE docid = old.row_id;
    INSERT INTO grove_search(docid, grove_id, title, domain, body_text)
    VALUES (new.row_id, new.id, new.title, new.domain, new.body_text);
END;

CREATE TABLE IF NOT EXISTS Agents (
    id INTEGER PRIMARY KEY,
    key TEXT NOT NULL UNIQUE,
    role TEXT NOT NULL,
    guardian_alias TEXT,
    cluster TEXT NOT NULL,
    octacortex_domain TEXT NOT NULL,
    cyan_ceiling INTEGER NOT NULL CHECK (cyan_ceiling <= 128),
    epistemic_calibration REAL NOT NULL,
    operational_authority REAL NOT NULL
);

CREATE TABLE IF NOT EXISTS GroveRelations (
    src_id TEXT NOT NULL,
    dst_id TEXT NOT NULL,
    rel_type TEXT NOT NULL,
    weight REAL NOT NULL DEFAULT 1.0,
    PRIMARY KEY (src_id, dst_id, rel_type)
);

CREATE TABLE IF NOT EXISTS ClaimAuditRuns (
    audit_id TEXT PRIMARY KEY,
    claim_id TEXT NOT NULL,
    outcome TEXT NOT NULL,
    meta_action TEXT NOT NULL,
    u_m REAL NOT NULL,
    u_model REAL NOT NULL,
    u_s REAL NOT NULL,
    u_e REAL NOT NULL,
    u_a REAL NOT NULL,
    si_witness TEXT NOT NULL,
    failure_witness TEXT,
    created_at_ms INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS ClaimAuditChecks (
    audit_id TEXT NOT NULL,
    bound_id TEXT NOT NULL,
    bound_name TEXT NOT NULL,
    passed INTEGER NOT NULL,
    detail TEXT NOT NULL,
    PRIMARY KEY (audit_id, bound_id)
);

CREATE TABLE IF NOT EXISTS ContradictionObjects (
    id TEXT PRIMARY KEY,
    proposal_id TEXT NOT NULL,
    title TEXT NOT NULL,
    domain TEXT NOT NULL,
    symbolic_repr TEXT NOT NULL,
    failed_bound TEXT NOT NULL,
    witness TEXT NOT NULL,
    surface TEXT NOT NULL DEFAULT 'IMAGINARY_I',
    created_at_ms INTEGER NOT NULL
);
