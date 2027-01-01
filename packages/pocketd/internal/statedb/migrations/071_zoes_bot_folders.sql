-- The folders the user keeps their bots and groups in, by name.
CREATE TABLE zoes_bot_folders (
	name     TEXT PRIMARY KEY,
	color    TEXT NOT NULL,
	icon     TEXT NOT NULL DEFAULT '', -- an emoji; '' for a folder in its color
	position INTEGER NOT NULL
);
CREATE TABLE zoes_bot_folder_members (
	member TEXT PRIMARY KEY, -- a bot's or a group's id
	folder TEXT NOT NULL REFERENCES zoes_bot_folders (name) ON UPDATE CASCADE ON DELETE CASCADE
);
CREATE INDEX zoes_bot_folder_members_folder ON zoes_bot_folder_members (folder);
