-- The polish list and the ideas for after a release are gone: what was on them stays with its track.
UPDATE notes SET kind = 'TODO' WHERE kind = 'FIX';
UPDATE notes SET kind = 'NOTE' WHERE kind = 'AFTER_RELEASE';
