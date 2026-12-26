-- The parts of one score have different names.
--
-- The app shows a part by its name alone, and an upload repeated after a lost response added the
-- same part twice. Existing names first take the form the API now stores: at most 100 characters
-- and no whitespace around them. Of the parts that then share a name in a score, the oldest keeps
-- it and each later one gets the first free number, for example "Flute 1st (2)".

UPDATE score_part
SET part_name = regexp_replace(left(part_name, 100), '^\s+|\s+$', '', 'g')
WHERE length(part_name) > 100 OR part_name ~ '^\s|\s$';

DO $$
DECLARE
  duplicate record;
  n         integer;
BEGIN
  FOR duplicate IN
    SELECT score_part_id, score_id, part_name
    FROM (
      SELECT score_part_id, score_id, part_name,
             row_number() OVER (PARTITION BY score_id, part_name ORDER BY score_part_id) AS nth
      FROM score_part
    ) AS numbered
    WHERE nth > 1
    ORDER BY score_part_id
  LOOP
    n := 2;
    WHILE EXISTS (
      SELECT 1
      FROM score_part
      WHERE score_id = duplicate.score_id
        AND part_name = duplicate.part_name || ' (' || n || ')'
    ) LOOP
      n := n + 1;
    END LOOP;
    UPDATE score_part
    SET part_name = duplicate.part_name || ' (' || n || ')'
    WHERE score_part_id = duplicate.score_part_id;
  END LOOP;
END
$$;

ALTER TABLE score_part
  ADD CONSTRAINT uk_score_part_score_name UNIQUE (score_id, part_name);

-- The index of the constraint starts with score_id, so it also finds the parts of a score.
DROP INDEX ix_score_part_score;
