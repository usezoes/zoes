-- How the bot's mascot looks, by the names clients give its antenna and coat; '' is their own default.
ALTER TABLE zoes_bots ADD COLUMN antenna TEXT NOT NULL DEFAULT '';
ALTER TABLE zoes_bots ADD COLUMN color   TEXT NOT NULL DEFAULT '';
