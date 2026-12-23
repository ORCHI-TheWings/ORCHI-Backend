-- A score has one name, its title.
--
-- The app sends the same text for the title and the song title since it merged the two inputs into
-- one. The titles stay as they are; a song title that differs from the title is lost.

ALTER TABLE score DROP COLUMN song_title;
