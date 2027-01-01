-- The folder or file with the end files of a release, once Seal has found them.
ALTER TABLE projects ADD COLUMN release_path TEXT;

-- The end file of a released track. It counts before any later export.
ALTER TABLE versions ADD COLUMN released INTEGER NOT NULL DEFAULT 0;
