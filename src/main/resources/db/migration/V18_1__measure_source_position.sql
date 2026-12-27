-- Where a measure sits in the original score: file, page and pixel area.
--
-- The recognition worker sends the value and it is stored as received. Measures recognized before
-- this column existed keep NULL, because a score is never recognized again.

ALTER TABLE measure
  ADD COLUMN source_position jsonb;
