-- Kind of a group: a personal practice room or an ensemble.
--
-- The kind is fixed at creation. Groups that already exist become ENSEMBLE through the column
-- default. Only the top group of a tree may be PERSONAL.

ALTER TABLE part_group
  ADD COLUMN kind varchar(32) NOT NULL DEFAULT 'ENSEMBLE',
  ADD CONSTRAINT ck_part_group_kind CHECK (kind IN ('PERSONAL', 'ENSEMBLE')),
  ADD CONSTRAINT ck_part_group_personal_root CHECK (kind = 'ENSEMBLE' OR parent_group_id IS NULL);
