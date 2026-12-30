-- The ways of working the user approved for a bot, those it proposed, and the MCP servers only it has. The values of
-- a server that are secret are not here: see internal/secrets.
CREATE TABLE zoes_bot_skills (
	bot_id     TEXT    NOT NULL REFERENCES zoes_bots (id) ON DELETE CASCADE,
	name       TEXT    NOT NULL,
	use_when   TEXT    NOT NULL,
	body       TEXT    NOT NULL,
	author     TEXT    NOT NULL, -- 'user' or 'bot'
	changed_at INTEGER NOT NULL,
	PRIMARY KEY (bot_id, name)
);
CREATE TABLE zoes_bot_skill_proposals (
	id       TEXT PRIMARY KEY,
	bot_id   TEXT    NOT NULL REFERENCES zoes_bots (id) ON DELETE CASCADE,
	session  TEXT    NOT NULL, -- where the card is
	name     TEXT    NOT NULL,
	use_when TEXT    NOT NULL,
	body     TEXT    NOT NULL,
	source   TEXT    NOT NULL,
	state    TEXT    NOT NULL, -- 'open', 'added', 'declined' or 'replaced'
	at       INTEGER NOT NULL
);
CREATE INDEX zoes_bot_skill_proposals_bot ON zoes_bot_skill_proposals (bot_id, at);
CREATE TABLE zoes_bot_servers (
	bot_id  TEXT    NOT NULL REFERENCES zoes_bots (id) ON DELETE CASCADE,
	name    TEXT    NOT NULL,
	server  TEXT    NOT NULL, -- a proto.BotServer as JSON, without its secrets
	since   INTEGER NOT NULL, -- unix ms; when it got its address or command
	PRIMARY KEY (bot_id, name)
);
ALTER TABLE zoes_bots ADD COLUMN servers_at INTEGER NOT NULL DEFAULT 0; -- unix ms; when its servers last changed
