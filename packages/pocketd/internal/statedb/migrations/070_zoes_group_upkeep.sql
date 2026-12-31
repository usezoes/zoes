-- What the user settled in a group, for every bot in it.
CREATE TABLE zoes_group_facts (
	seq        INTEGER PRIMARY KEY AUTOINCREMENT,
	group_id   TEXT    NOT NULL REFERENCES zoes_groups (id) ON DELETE CASCADE,
	text       TEXT    NOT NULL,
	author     TEXT    NOT NULL, -- 'user' or a bot's id
	message_id TEXT    NOT NULL DEFAULT '', -- what the user said it in; '' for one they wrote themselves
	at         INTEGER NOT NULL, -- unix ms
	UNIQUE (group_id, text)
);

-- An automation can belong to a group. Its CHECK can't be changed in place, so automations is rebuilt as in 057, with
-- the tables that point at it: dropping automations would empty them.
CREATE TABLE automations_new (
	id              TEXT PRIMARY KEY,
	project_id      TEXT REFERENCES projects(id) ON DELETE CASCADE,
	zoes_bot_id     TEXT REFERENCES zoes_bots(id) ON DELETE CASCADE,
	zoes_group_id   TEXT REFERENCES zoes_groups(id) ON DELETE CASCADE,
	tree            TEXT,
	name            TEXT NOT NULL,
	prompt          TEXT NOT NULL,
	provider        TEXT NOT NULL,
	schedule        TEXT NOT NULL,
	enabled         INTEGER NOT NULL DEFAULT 0,
	next_run_at     INTEGER NOT NULL DEFAULT 0,
	access          TEXT NOT NULL DEFAULT '',
	new_worktree    INTEGER NOT NULL DEFAULT 0,
	base            TEXT NOT NULL DEFAULT '',
	model           TEXT NOT NULL DEFAULT '',
	effort          TEXT NOT NULL DEFAULT '',
	created_by      TEXT NOT NULL DEFAULT '',
	bound           TEXT NOT NULL DEFAULT '',
	webhook         INTEGER NOT NULL DEFAULT 0,
	webhook_secret  TEXT NOT NULL DEFAULT '',
	position        INTEGER NOT NULL,
	webhook_token   TEXT NOT NULL DEFAULT '',
	bot_id          TEXT NOT NULL DEFAULT '',
	created_by_bot  TEXT NOT NULL DEFAULT '',
	enabled_by      TEXT NOT NULL DEFAULT '',
	enabled_at      INTEGER NOT NULL DEFAULT 0,
	time_zone       TEXT NOT NULL DEFAULT '',
	results_to      TEXT NOT NULL DEFAULT '',
	only_when_found INTEGER NOT NULL DEFAULT 0,
	check_command   TEXT NOT NULL DEFAULT '', -- pocketd runs it before a scheduled run of a bot's automation
	check_approved  INTEGER NOT NULL DEFAULT 0, -- the user agreed to it
	check_failing   INTEGER NOT NULL DEFAULT 0, -- it failed last time, and the user was told
	went_on_at      INTEGER NOT NULL DEFAULT 0, -- unix ms; when a run last went on past it
	CHECK ((project_id IS NOT NULL) + (zoes_bot_id IS NOT NULL) + (zoes_group_id IS NOT NULL) = 1)
);
INSERT INTO automations_new (id, project_id, zoes_bot_id, tree, name, prompt, provider, schedule, enabled, next_run_at, access, new_worktree, base, model, effort, created_by, bound, webhook, webhook_secret, position, webhook_token, bot_id, created_by_bot, enabled_by, enabled_at, time_zone, results_to, only_when_found, check_command, check_approved, check_failing, went_on_at)
	SELECT id, project_id, zoes_bot_id, tree, name, prompt, provider, schedule, enabled, next_run_at, access, new_worktree, base, model, effort, created_by, bound, webhook, webhook_secret, position, webhook_token, bot_id, created_by_bot, enabled_by, enabled_at, time_zone, results_to, only_when_found, check_command, check_approved, check_failing, went_on_at
	FROM automations;

CREATE TABLE runs_new (
	id            TEXT PRIMARY KEY,
	automation_id TEXT NOT NULL REFERENCES automations_new(id) ON DELETE CASCADE,
	status        TEXT NOT NULL,
	trigger       TEXT NOT NULL,
	why           TEXT NOT NULL DEFAULT '',
	summary       TEXT NOT NULL DEFAULT '',
	started_at    INTEGER NOT NULL DEFAULT 0,
	finished_at   INTEGER NOT NULL DEFAULT 0,
	agent_id      TEXT NOT NULL DEFAULT '',
	terminal_id   TEXT NOT NULL DEFAULT '',
	access        TEXT NOT NULL DEFAULT '',
	worktree      TEXT NOT NULL DEFAULT '',
	turn_after    INTEGER NOT NULL DEFAULT 0,
	turn_prompt   TEXT NOT NULL DEFAULT '',
	turn_entry    TEXT NOT NULL DEFAULT '',
	position      INTEGER NOT NULL,
	quiet         INTEGER NOT NULL DEFAULT 0
);
INSERT INTO runs_new (id, automation_id, status, trigger, why, summary, started_at, finished_at, agent_id, terminal_id, access, worktree, turn_after, turn_prompt, turn_entry, position, quiet)
	SELECT id, automation_id, status, trigger, why, summary, started_at, finished_at, agent_id, terminal_id, access, worktree, turn_after, turn_prompt, turn_entry, position, quiet
	FROM runs;

CREATE TABLE zoes_bot_events_new (
	automation_id TEXT NOT NULL REFERENCES automations_new (id) ON DELETE CASCADE,
	url           TEXT NOT NULL,
	state         TEXT NOT NULL, -- as JSON
	PRIMARY KEY (automation_id, url)
) WITHOUT ROWID;
INSERT INTO zoes_bot_events_new (automation_id, url, state) SELECT automation_id, url, state FROM zoes_bot_events;

DROP TABLE zoes_bot_events;
DROP TABLE runs;
DROP TABLE automations;
ALTER TABLE automations_new RENAME TO automations;
ALTER TABLE runs_new RENAME TO runs;
ALTER TABLE zoes_bot_events_new RENAME TO zoes_bot_events;
CREATE INDEX automations_project ON automations (project_id);
CREATE INDEX runs_automation ON runs (automation_id);
