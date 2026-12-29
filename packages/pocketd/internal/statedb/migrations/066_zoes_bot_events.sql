-- What a bot's automation that starts on events has seen of a pull request, and what it wasn't started on yet.
CREATE TABLE zoes_bot_events (
	automation_id TEXT NOT NULL REFERENCES automations (id) ON DELETE CASCADE,
	url           TEXT NOT NULL,
	state         TEXT NOT NULL, -- as JSON
	PRIMARY KEY (automation_id, url)
) WITHOUT ROWID;

ALTER TABLE zoes_bot_upkeep ADD COLUMN event_day TEXT    NOT NULL DEFAULT ''; -- the day events counts
ALTER TABLE zoes_bot_upkeep ADD COLUMN events    INTEGER NOT NULL DEFAULT 0;
ALTER TABLE zoes_bot_upkeep ADD COLUMN full_day  TEXT    NOT NULL DEFAULT ''; -- the last day it said there were too many
