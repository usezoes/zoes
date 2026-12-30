-- The command pocketd runs before a scheduled run of a bot's automation, and whether the user has agreed to it.
ALTER TABLE automations ADD COLUMN check_command  TEXT    NOT NULL DEFAULT '';
ALTER TABLE automations ADD COLUMN check_approved INTEGER NOT NULL DEFAULT 0;
ALTER TABLE automations ADD COLUMN check_failing  INTEGER NOT NULL DEFAULT 0; -- it failed last time, and the user was told
ALTER TABLE automations ADD COLUMN went_on_at     INTEGER NOT NULL DEFAULT 0; -- unix ms; when a run last went on past it
