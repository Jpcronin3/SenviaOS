-- Forward migration: Schema Revision 45 -> 46 (Non-destructive, portable)
CREATE TABLE IF NOT EXISTS grove_meta (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);
UPDATE grove_meta SET value = '46' WHERE key = 'schema_revision';
