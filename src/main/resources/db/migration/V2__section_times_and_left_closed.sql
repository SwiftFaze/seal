-- Where a section starts, in seconds. Null until it is set, or when no export has the section yet.
ALTER TABLE track_sections ADD COLUMN starts_at REAL;

-- When a closed track that was saved again was left closed: only a later save is worth asking about.
ALTER TABLE tracks ADD COLUMN left_closed_at TEXT;
