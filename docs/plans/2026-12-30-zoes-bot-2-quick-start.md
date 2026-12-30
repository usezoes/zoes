# Bots, patch 2: make and use one quickly

Size: medium. Needs: nothing. Index: `2026-12-29-zoes-bot-next.md`.

## Goal

A useful bot in under a minute, and its common actions without leaving the keyboard.

## Today

- `Bots.Create` (`internal/bots/bots.go`) takes a name, purpose, project, agent, access and looks. The dialog is `bots/create.rs`.
- A bot's folder has `SOUL.md`, `MEMORY.md` and `memory/*.md`. Where each memory line comes from is in the database.
- The session chat has a `/` menu (`chat/composer/suggest.rs`), for `Prompt::Chat` and `Prompt::Launch` only. The bots' box has none.

## A. Duplicate

"Duplicate…" in the bot's menu opens the create dialog filled in.

| Copied | Not copied |
|---|---|
| Soul, project, agent, model, effort, access, settings, looks in another colour | Chat, threads, groups, follow-ups, pull requests it follows |
| Automations, all switched off, webhooks with a new address and no secret | Webhook addresses and secrets |
| Memory lines and notes, only when "Copy its memory" is ticked (off) | What the nightly tidy did, and its Undo |

Same computer only. One request, `bots.duplicate`, with the new id chosen by the client, so a retry makes no second bot.

## B. Templates

Four that ship with Zoes: pull request reviewer, bug triage, release notes, daily digest. Each is a file in `internal/bots/templates/` with a name, one line, a soul and automations that start switched off. pocketd serves them, so every client lists the same. The create dialog shows them above the empty form; picking one fills it in and everything stays editable. Titles and lines are translated; the soul is English, and the bot answers in the user's language anyway.

A template never sets access. It uses the dialog's default.

## C. Import a folder

"From a folder…" in the create dialog reads a bot kept as plain files.

- Soul: `SOUL.md`, else `AGENTS.md`. Memory: `MEMORY.md`, one line per bullet. Notes: `memory/*.md`.
- Nothing else is read: no scripts, skills, schedules, keys or chats. Links that lead out of the folder are skipped. At most 1 MB in all.
- The user sees the soul, the number of memory lines and every file left out before anything is made. Lines beyond the memory's limit go to a note, and the dialog says how many.
- Lines that look like a key or a password are left out and named.
- Imported lines are marked as the user's, so the nightly tidy doesn't change them.

Desktop only, on the computer the folder is on.

## D. Commands in the box

`/` at the start of the draft opens the menu the session chat has.

| Command | Does |
|---|---|
| `/thread <title>` | New thread |
| `/stop` | Stops the turn |
| `/compact` | `agent.compact` |
| `/pause`, `/resume` | Pauses the bot, resumes it |
| `/find` | The ⌘F search |
| `/remember <text>` | Adds a memory line |
| Skills the bot's agent lists | Sent as a message |

- Add `Prompt::Bot(chat)` to `suggest.rs` rather than a second menu.
- In a group, only `/stop` and `/find`.
- No `/clear`: a bot's chat is a lasting one.

## Steps

1. `bots.duplicate`, with tests on what isn't copied. 2. Templates. 3. The folder reader as a free function over a folder, then the dialog. 4. The `/` menu.

## Check first

- The file names in C against two real folders the user wants to bring over, before the reader is written. Read what is there and correct the list.
- An agent only sees a command at the very start of a message, and Zoes puts a note in front of some messages (`note.go`). If that hides the command, such a message goes without the note and the next one carries it.

## Done when

- A copy of a bot with a webhook, two automations and memory has a new address, both automations off, and memory only when ticked.
- A folder with a link to `~/.ssh` and a `.env` imports neither and says so.
- A template bot answers its first message without another setting.
- Each command works from the keyboard alone, in a chat, a thread and, where listed, a group.

## Not in this patch

Sharing bots between people, copying to another computer, importing schedules, a bot that makes bots.
