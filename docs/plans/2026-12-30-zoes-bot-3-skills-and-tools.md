# Bots, patch 3: skills and MCP servers of its own

Size: medium. Needs: nothing. Skills show in the `/` menu once patch 2 is in. Index: `2026-12-29-zoes-bot-next.md`.

## Goal

A bot can be given a way of working and tools that no other session gets.

## Today

- A bot's sessions have whatever the user's own Claude Code or Codex settings bring, as every session does.
- `ClaudeFlags` writes `state/mcp/<terminal>.json` (0600) with Zoes' server, and `CodexConfig` gives Codex the same (`internal/orchhost/orchhost.go`). Neither adds anything for one bot.
- The main chat and seats run in the bot's home. Threads run in a worktree.
- pocketd keeps no secrets for the user: `request_secret` holds a value on the desktop for one use.

## A. Skills

A skill is a name, one line on when to use it, and a text.

**Where they live.** The text and its approval are in `pocketd.db`. pocketd writes approved ones to a folder outside the bot's home, `state/bot-skills/<bot>/<name>.md`, each time a session starts. A bot has a shell in its home, so a skill kept there could approve itself.

**How the bot sees them.** As the topics of its notes: the note from Zoes lists name, line and path, and the bot reads the file when the work fits. This works the same on every agent and in threads. Claude Code gets the folder with `--add-dir`. The text is read from the database before a session starts, so an edit made to the file doesn't last.

**Who writes them.** The user, in a Skills tab. The bot, with a new tool `skill` (`propose`, `list`): the user gets a card with the whole text, or the changes to the last version, and **Add** or **Not now**. Until then the bot isn't told of it as a skill. A proposal that follows text from a web page, a file or another person says so in the bot's words; the card is where the user judges it.

Limits: 20 for each bot, 16 KB each. A bot can't propose more than three a day.

## B. MCP servers

- A server is a name and either a web address with headers, or a command with arguments and environment. Set in the Skills tab, now "Skills and tools", on the desktop only. No bot and no phone can add one: a command runs on the computer.
- Added to that bot's sessions beside Zoes' own server, through the two functions above. The names `zoes` and `zoes-direct` are refused.
- Its tools ask first like any other: only `mcp__zoes__*` is allowed unasked. The user can allow one tool for good from the card.
- **Test** connects and lists its tools.
- A change counts from the next session start. The tab says which sessions still run without it, with **Restart when idle**.

**Secrets.** Header and environment values marked secret go to the macOS Keychain, or a 0600 file where there is none, under the bot's id. The database holds only their names. They never go to a client again, into a log, or on a command line. Deleting the bot deletes them. Patches 5, 7 and 9 use the same store.

## Steps

1. The secret store. 2. MCP servers for Claude Code, then Codex. 3. Skills by the user. 4. Proposals. 5. The tab, and the skills in the `/` menu.

## Check first

- That pocketd can write to and read from the Keychain with no window open and after a restart, without a prompt.
- That a server added to a running Codex chat's config is taken when the chat is resumed.
- That both agents open a listed skill by themselves when the work fits: five tasks each. If they don't, hand the folder over as the agent's own skills.

## Done when

- Two bots on one computer: only the one with the server lists its tools, in its main chat, a thread and a group.
- A skill the bot wrote to any file, or edited after approval, doesn't reach its next session.
- `ps`, the log, the database and every message to a client hold no secret. A test looks for a known value in all four.

## Not in this patch

A public list of skills, sharing them between bots, sign-in flows for MCP servers that need a browser.
