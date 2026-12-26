-- The parts of one score have different names.
--
-- The app shows a part by its name alone, and an upload repeated after a lost response added the
-- same part twice. Existing names first take the form the API now stores: no whitespace around them
-- and 1 to 100 characters. Of the parts that then share a name in a score, the oldest keeps it and
-- each later one gets the first free number, for example "Flute 1st (2)".

UPDATE score_part
SET part_name = regexp_replace(part_name, '^\s+|\s+$', '', 'g')
WHERE part_name ~ '^\s|\s$';

UPDATE score_part
SET part_name = regexp_replace(left(part_name, 100), '\s+$', '')
WHERE length(part_name) > 100;

UPDATE score_part
SET part_name = '파트'
WHERE part_name = '';

DO $$
DECLARE
  duplicate record;
  n         integer;
  suffix    text;
  candidate text;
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
    n := 1;
    LOOP
      n := n + 1;
      suffix := ' (' || n || ')';
      -- A long name is cut so that it still has at most 100 characters with its number.
      candidate := rtrim(left(duplicate.part_name, 100 - length(suffix))) || suffix;
      EXIT WHEN NOT EXISTS (
        SELECT 1
        FROM score_part
        WHERE score_id = duplicate.score_id AND part_name = candidate
      );
    END LOOP;
    UPDATE score_part
    SET part_name = candidate
    WHERE score_part_id = duplicate.score_part_id;
  END LOOP;
END
$$;

ALTER TABLE score_part
  ADD CONSTRAINT uk_score_part_score_name UNIQUE (score_id, part_name);

-- The index of the constraint starts with score_id, so it also finds the parts of a score.
DROP INDEX ix_score_part_score;
