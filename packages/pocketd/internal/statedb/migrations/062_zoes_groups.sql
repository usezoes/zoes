CREATE TABLE zoes_groups (
	id         TEXT PRIMARY KEY,
	name       TEXT NOT NULL, -- '' for its members' names
	purpose    TEXT NOT NULL,
	lead       TEXT NOT NULL,
	notify     INTEGER NOT NULL DEFAULT 1,
	created_at INTEGER NOT NULL
);

-- A bot that was deleted or taken out stays as left, for what it said.
CREATE TABLE zoes_group_members (
	group_id TEXT NOT NULL REFERENCES zoes_groups (id) ON DELETE CASCADE,
	bot_id   TEXT NOT NULL,
	position INTEGER NOT NULL,
	session  TEXT NOT NULL DEFAULT '', -- '' while it has none
	runs     TEXT NOT NULL DEFAULT '', -- the agent, model and access the session was started with, as JSON
	turns    TEXT NOT NULL DEFAULT '', -- as zoes_bots.turns
	gone     TEXT NOT NULL DEFAULT '', -- the name and the face it left with, as JSON
	PRIMARY KEY (group_id, bot_id)
);

CREATE TABLE zoes_group_messages (
	seq      INTEGER PRIMARY KEY AUTOINCREMENT,
	id       TEXT NOT NULL,
	group_id TEXT NOT NULL REFERENCES zoes_groups (id) ON DELETE CASCADE,
	message  TEXT NOT NULL, -- as JSON
	UNIQUE (id, group_id)
);
CREATE INDEX zoes_group_messages_group ON zoes_group_messages (group_id, seq);
-- What the user wrote that is yet to be given to a bot.
CREATE INDEX zoes_group_messages_unrouted ON zoes_group_messages (group_id, seq) WHERE json_extract(message, '$.from') = 'user' AND json_extract(message, '$.to') IS NULL;
CREATE INDEX zoes_group_messages_reacted ON zoes_group_messages (group_id) WHERE json_extract(message, '$.reactions') IS NOT NULL;

-- The group whose seats an exchange is between, or that a thread was started from, '' for main chats.
ALTER TABLE zoes_bot_exchanges ADD COLUMN group_id TEXT NOT NULL DEFAULT '';
ALTER TABLE zoes_bot_threads ADD COLUMN group_id TEXT NOT NULL DEFAULT '';
