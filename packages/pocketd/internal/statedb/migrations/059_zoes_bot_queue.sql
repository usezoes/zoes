-- Whether what the user writes while the bot works waits for the turn's end.
ALTER TABLE zoes_bots ADD COLUMN queue INTEGER NOT NULL DEFAULT 0;
