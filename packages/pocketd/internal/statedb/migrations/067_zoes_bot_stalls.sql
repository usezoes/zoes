-- A bot's session whose turn its account's usage limit ended, until it goes on.
CREATE TABLE zoes_bot_stalls (
	session TEXT PRIMARY KEY,
	bot_id  TEXT NOT NULL REFERENCES zoes_bots (id) ON DELETE CASCADE,
	until   INTEGER NOT NULL, -- unix ms, 0 for at once
	stall   TEXT NOT NULL -- as JSON
);
