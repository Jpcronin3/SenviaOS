PRAGMA journal_mode=WAL;
CREATE TABLE IF NOT EXISTS cortex_entries (comp_id TEXT PRIMARY KEY, title TEXT NOT NULL, updated_v TEXT NOT NULL);
INSERT OR REPLACE INTO cortex_entries (comp_id, title, updated_v) VALUES
  ('COMP_091', 'Media & CIDR/H.264 Guard', '1.2.9'),
  ('COMP_092', 'Engine Ear Q15.16 Optical Flow Spoof Arbitration', '1.2.9');
