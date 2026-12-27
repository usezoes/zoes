-- What a bot does on its own: tidy its memory, bring up follow-ups, check in during the day.
ALTER TABLE zoes_bots ADD COLUMN tidy       TEXT    NOT NULL DEFAULT 'night'; -- night | week | off
ALTER TABLE zoes_bots ADD COLUMN follow_ups INTEGER NOT NULL DEFAULT 1;
ALTER TABLE zoes_bots ADD COLUMN check_in   INTEGER NOT NULL DEFAULT 0;

-- Times are unix ms, and the marks are the seq of the last message read, 0 for none yet.
CREATE TABLE zoes_bot_upkeep (
	bot_id     TEXT PRIMARY KEY REFERENCES zoes_bots (id) ON DELETE CASCADE,
	tidied_at  INTEGER NOT NULL DEFAULT 0,
	tidy_mark  INTEGER NOT NULL DEFAULT 0,
	reviewed_at INTEGER NOT NULL DEFAULT 0,
	review_mark INTEGER NOT NULL DEFAULT 0,
	review_day TEXT    NOT NULL DEFAULT '', -- the day reviews counts
	reviews    INTEGER NOT NULL DEFAULT 0,
	nudged_at  INTEGER NOT NULL DEFAULT 0,
	ignored    INTEGER NOT NULL DEFAULT 0, -- nudges in a row the user didn't answer
	checked_at INTEGER NOT NULL DEFAULT 0,
	found      TEXT    NOT NULL DEFAULT '[]' -- what the last check-ins told, as JSON
);
-- A bot there already is tidied from the next night on, not at the moment of the update.
INSERT INTO zoes_bot_upkeep (bot_id, tidied_at) SELECT id, CAST(strftime('%s', 'now') AS INTEGER) * 1000 FROM zoes_bots;

-- A tidy that changed the memory.
CREATE TABLE zoes_bot_tidies (
	id         TEXT PRIMARY KEY,
	bot_id     TEXT NOT NULL REFERENCES zoes_bots (id) ON DELETE CASCADE,
	changes    TEXT NOT NULL, -- as JSON
	undone     INTEGER NOT NULL DEFAULT 0,
	created_at INTEGER NOT NULL
);
CREATE INDEX zoes_bot_tidies_bot ON zoes_bot_tidies (bot_id, created_at);

CREATE TABLE zoes_bot_followups (
	id         TEXT PRIMARY KEY,
	bot_id     TEXT NOT NULL REFERENCES zoes_bots (id) ON DELETE CASCADE,
	item       TEXT NOT NULL, -- as JSON
	told_at    INTEGER NOT NULL DEFAULT 0,
	touched_at INTEGER NOT NULL,
	created_at INTEGER NOT NULL
);
CREATE INDEX zoes_bot_followups_bot ON zoes_bot_followups (bot_id, created_at);

-- What was said last, in any chat of a bot: asked every few seconds.
CREATE INDEX zoes_bot_messages_bot ON zoes_bot_messages (bot_id, seq);
-- A question is answered after what was said since.
CREATE INDEX zoes_bot_messages_answered ON zoes_bot_messages (bot_id, json_extract(message, '$.answer.at')) WHERE json_extract(message, '$.answer.at') IS NOT NULL;
