-- What a bot asked another one, until the answer was told.
CREATE TABLE zoes_bot_exchanges (
	id         TEXT PRIMARY KEY,
	asker      TEXT REFERENCES zoes_bots (id) ON DELETE CASCADE, -- NULL for the user, in a group
	asked      TEXT NOT NULL, -- outlives its bot, whose asker still hears of it
	root       TEXT NOT NULL, -- the turn no other bot started that it goes back to
	state      TEXT NOT NULL, -- waiting | sent | heard | answered | telling | hearing | told
	item       TEXT NOT NULL, -- as JSON
	created_at INTEGER NOT NULL
);
CREATE INDEX zoes_bot_exchanges_root ON zoes_bot_exchanges (root);

-- The turn that started a thread, or last wrote to it: what it goes back to, and the exchange it was for, '' for none.
ALTER TABLE zoes_bot_threads ADD COLUMN root   TEXT NOT NULL DEFAULT '';
ALTER TABLE zoes_bot_threads ADD COLUMN within TEXT NOT NULL DEFAULT '';

-- The turns a main chat is in, as JSON: an upgrade leaves its agent at work.
ALTER TABLE zoes_bots ADD COLUMN turns TEXT NOT NULL DEFAULT '';

-- A note ahead of every turn asks which reactions its bot has yet to hear of.
CREATE INDEX zoes_bot_messages_reacted ON zoes_bot_messages (bot_id, thread_id) WHERE json_extract(message, '$.reactions') IS NOT NULL;
