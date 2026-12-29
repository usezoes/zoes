-- What the user wrote to a paused bot, or to a group of paused ones, until that is given it.
CREATE TABLE zoes_waiting (
	seq       INTEGER PRIMARY KEY AUTOINCREMENT,
	id        TEXT NOT NULL UNIQUE,
	bot_id    TEXT REFERENCES zoes_bots (id) ON DELETE CASCADE,
	thread_id TEXT NOT NULL DEFAULT '',
	group_id  TEXT REFERENCES zoes_groups (id) ON DELETE CASCADE,
	message   TEXT NOT NULL -- as JSON
);

CREATE INDEX zoes_bot_messages_pinned ON zoes_bot_messages (bot_id) WHERE json_extract(message, '$.pinnedAt') IS NOT NULL;
CREATE INDEX zoes_group_messages_pinned ON zoes_group_messages (group_id) WHERE json_extract(message, '$.pinnedAt') IS NOT NULL;
