-- A bot's mascot is a shape of its own now, not one body under some antenna.
ALTER TABLE zoes_bots RENAME COLUMN antenna TO shape;
