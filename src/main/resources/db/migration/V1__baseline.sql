-- Times are the computer's local time as ISO text: Seal runs on one machine, for one person.
CREATE TABLE settings (
    key   TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE projects (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    name          TEXT NOT NULL,
    kind          TEXT NOT NULL CHECK (kind IN ('EP', 'SINGLE')),
    alias         TEXT,
    started_on    TEXT NOT NULL,
    deadline      TEXT NOT NULL,
    order_done    INTEGER NOT NULL DEFAULT 0,
    artwork_done  INTEGER NOT NULL DEFAULT 0,
    cover_item_id INTEGER REFERENCES board_items (id) ON DELETE SET NULL,
    parked        INTEGER NOT NULL DEFAULT 0,
    released_at   TEXT
);

CREATE TABLE tracks (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    name          TEXT NOT NULL,
    alias         TEXT,
    project_id    INTEGER REFERENCES projects (id) ON DELETE SET NULL,
    position      INTEGER NOT NULL DEFAULT 0,
    focused_at    TEXT,
    locked_at     TEXT,
    last_saved_at TEXT,
    created_at    TEXT NOT NULL
);

-- An Ableton project folder. Merging two tracks points both folders at one of them.
CREATE TABLE track_folders (
    path     TEXT PRIMARY KEY,
    name     TEXT NOT NULL,
    track_id INTEGER NOT NULL REFERENCES tracks (id) ON DELETE CASCADE
);

CREATE TABLE track_stages (
    track_id INTEGER NOT NULL REFERENCES tracks (id) ON DELETE CASCADE,
    stage    TEXT NOT NULL,
    PRIMARY KEY (track_id, stage)
);

CREATE TABLE track_sections (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    track_id INTEGER NOT NULL REFERENCES tracks (id) ON DELETE CASCADE,
    name     TEXT NOT NULL,
    position INTEGER NOT NULL,
    done     INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE saves (
    track_id INTEGER NOT NULL REFERENCES tracks (id) ON DELETE CASCADE,
    saved_at TEXT NOT NULL,
    PRIMARY KEY (track_id, saved_at)
);

CREATE TABLE versions (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    track_id    INTEGER REFERENCES tracks (id) ON DELETE SET NULL,
    file_name   TEXT NOT NULL,
    source_path TEXT NOT NULL,
    size        INTEGER NOT NULL,
    exported_at TEXT NOT NULL,
    stored_path TEXT NOT NULL,
    seconds     REAL NOT NULL,
    peaks       TEXT NOT NULL,
    dismissed   INTEGER NOT NULL DEFAULT 0,
    UNIQUE (source_path, size, exported_at)
);
CREATE INDEX versions_by_track ON versions (track_id, exported_at);

CREATE TABLE notes (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    track_id   INTEGER NOT NULL REFERENCES tracks (id) ON DELETE CASCADE,
    version_id INTEGER REFERENCES versions (id) ON DELETE SET NULL,
    kind       TEXT NOT NULL CHECK (kind IN ('NOTE', 'TODO', 'FIX', 'AFTER_RELEASE')),
    at_seconds REAL,
    body       TEXT NOT NULL,
    created_at TEXT NOT NULL,
    done_at    TEXT
);
CREATE INDEX notes_by_track ON notes (track_id, kind);

CREATE TABLE track_events (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    track_id INTEGER NOT NULL REFERENCES tracks (id) ON DELETE CASCADE,
    kind     TEXT NOT NULL CHECK (kind IN ('LOCKED', 'UNLOCKED', 'REOPENED')),
    at       TEXT NOT NULL,
    reason   TEXT
);

CREATE TABLE progress_log (
    project_id INTEGER NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    day        TEXT NOT NULL,
    percent    INTEGER NOT NULL,
    PRIMARY KEY (project_id, day)
);

CREATE TABLE commitments (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    track_id   INTEGER REFERENCES tracks (id) ON DELETE SET NULL,
    body       TEXT NOT NULL,
    created_at TEXT NOT NULL,
    due_on     TEXT NOT NULL,
    outcome    TEXT CHECK (outcome IN ('DONE', 'PARTLY', 'NO'))
);

CREATE TABLE nudges (
    day     TEXT PRIMARY KEY,
    subject TEXT NOT NULL,
    message TEXT NOT NULL
);

CREATE TABLE board_items (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    kind        TEXT NOT NULL CHECK (kind IN ('IMAGE', 'AUDIO', 'LINK')),
    title       TEXT NOT NULL,
    url         TEXT,
    stored_path TEXT,
    media_type  TEXT,
    cover       INTEGER NOT NULL DEFAULT 0,
    track_id    INTEGER REFERENCES tracks (id) ON DELETE SET NULL,
    project_id  INTEGER REFERENCES projects (id) ON DELETE SET NULL,
    created_at  TEXT NOT NULL
);
