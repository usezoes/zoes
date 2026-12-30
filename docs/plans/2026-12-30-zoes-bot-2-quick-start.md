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

## B and C. Templates, and importing a folder: dropped

The sheet for a new bot stays its mascot, name and looks. Both made it long, and the first chat already offers things to start with.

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

1. `bots.duplicate`, with tests on what isn't copied. 2. The `/` menu.

## Check first

- An agent only sees a command at the very start of a message, and Zoes puts a note in front of some messages (`note.go`). If that hides the command, such a message goes without the note and the next one carries it.

## Done when

- A copy of a bot with a webhook, two automations and memory has a new address, both automations off, and memory only when ticked.
- The sheet for a new bot asks for a name and looks, and a computer when there is more than one.
- Each command works from the keyboard alone, in a chat, a thread and, where listed, a group.

## Not in this patch

Templates, importing a folder, sharing bots between people, copying to another computer, importing schedules, a bot that makes bots.
