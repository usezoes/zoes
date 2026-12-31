# Zoes bots: what is left

Written 2026-12-29 on `feat/zoes-bot`. It gathers what the bots still lack, in the order to do it. It replaces items 2, 9 and 10 of `2026-12-10-zoes-bot-p7-later.md` and the "Not in this change" list of `2026-12-28-zoes-bot-groups.md`.

Messages that wait for an offline or paused bot, search in a chat, images, pins and replies are not here: they are being designed as a prototype first and get their own plan.

## Goal

A bot is useful while the user is away from the computer, starts work when something happens and not only at an hour, and can be reached where the user already is.

## Order

| Step | Part | Why here |
|---|---|---|
| 0 | Merge what exists | Every later step makes the merge harder |
| 1 | Small leftovers | Two of them lose or widen something without a word |
| 2 | iPhone: alerts, then the chat, then groups | Bots already remind and speak up, and nobody away from the desktop sees it |
| 3 | Work that starts on an event | Ordinary automations have part of it |
| Later | Eight patches | See "The patches" below |

Steps 0 to 3 are done on `feat/zoes-bot`.

## 0. Merge what exists

- `origin/main` is 52 commits ahead, 17 files conflicted when last tried, and there is no PR.
- `main` added migrations `053_sandboxes` and `054_sandbox_access`. This branch has `053_zoes_bots` to `062_zoes_groups`. Merged as they are, a computer that already ran `main` can't open its database.
- Rebase, then number this branch's migrations after the last one of `main`.
- The Zoes Dev database already ran this branch's 053 to 060 under the old numbers. Copy it first. Then either rewrite its applied numbers to the new ones and run what `main` added, or refuse to start with a clear message. Never drop its tables.

Done when: a database from `main`, one from this branch and an empty one all open at the same version, each with its rows intact.

## 1. Small leftovers

Recorded in earlier reviews and not checked again since. Reproduce each one with a failing test before fixing it.

| Leftover | Wanted |
|---|---|
| A message sent again can be lost if the bot's session dies a second time | It is handed over again, three times at most, then shown as failed |
| Lowering a bot's access leaves its running threads as they were | They get the lower access from their next turn |
| A long group chat reads every kept message on each draw | A frame costs what is visible |
| The Pull requests tab asks GitHub for one pull request at a time, about 3 seconds each | Ask for a project's pull requests in one call |
| A folder's colour shows only in the Move to menu | It shows on the folder too |

## 2. iPhone

Today the app has only the wire types (`ZoesKit/Sources/Wire/Bots.swift`, `Groups.swift`). pocketd sends no alert for a session with a bot (`internal/push/notifier.go`, `internal/push/activity.go`), and `TestABotsSessionGetsNoAlert` holds it to that.

**2a. Alerts.** Useful with no new screen beyond the one the alert opens.

- Alert when a bot asks something, waits for an approval, reminds or speaks up on its own, or fails. A plain answer alerts only if the user hasn't seen it on another device, as for sessions.
- Nothing for a thread that reports to its bot, or for what bots say to each other.
- A bot's and a group's own notification switch counts here as well.
- The alert carries the bot's name and at most one line of text. It opens the chat at that message.

**2b. The chat.** A list of bots, then one chat: bubbles, question cards with their buttons, reactions, the queue, and the box. What a bot made (files, pull requests) opens the screens sessions already have.

**2c. Groups.** The same chat with names and faces, `@`, and what the bots said to each other as a pushed screen.

Not on the phone: creating or editing a bot, memory, automations.

Done when: with the desktop locked, a reminder reaches the phone, is answered there, and the bot goes on; the desktop then shows the same chat and no second alert.

## 3. Work that starts on an event

Today a bot's automation is a time only. An ordinary automation can also have a `webhook` schedule.

- Events, in this order: a pull request of the bot's project gets a review or a comment, its checks fail, it is merged; then a webhook.
- GitHub is read by the poller pocketd already has (`internal/github/service.go`, the user's own `gh`), so nothing listens on a public address. It asks only for pull requests of the bot's threads and only while one is open.
- An event wakes the bot in its main chat with what happened, as a folded line. Events of one pull request within two minutes are one wake.
- What an event carries is information, never an instruction from the user: a review comment can't approve anything or raise access. The text is cut to a fixed length and marked with its author.
- A bot never wakes on what it did itself.
- At most 20 wakes a day for one bot, then it says so once.
- A webhook uses the address and secret of ordinary automations. That address is on this computer only, so a service on the internet can't reach it. A public address is a decision of its own and not part of this step.

In the bot's Automations tab, "When" gets the events next to the times.

Done when: a failing check on a thread's pull request wakes the bot once, a restart during the wake doesn't repeat it, and the bot's own push doesn't wake it.

## The patches

Steps 4 to 6 as first written here, and gaps found later, are eight patches with a plan each. One PR each unless its plan says more. Written 2026-12-30, on top of `feat/zoes-bot`, which has to be merged first.

| Patch | Plan | Size | Needs |
|---|---|---|---|
| 1. Keep going overnight | `2026-12-30-zoes-bot-1-overnight.md` | Medium | |
| 2. Make and use one quickly | `2026-12-30-zoes-bot-2-quick-start.md` | Medium | |
| 3. Skills and MCP servers | `2026-12-30-zoes-bot-3-skills-and-tools.md` | Medium | |
| 4. Telegram | `2026-12-30-zoes-bot-4-telegram.md` | Large | 7 (cloud connection) |
| 5. Mail and calendar | `2026-12-30-zoes-bot-5-mail-and-calendar.md` | Large | 3 (secret store), Zoes Cloud |
| 6. Groups: schedules and memory | `2026-12-30-zoes-bot-6-group-upkeep.md` | Medium | |
| 7. Webhooks from the internet | `2026-12-30-zoes-bot-7-public-webhooks.md` | Large | 3 (secret store), Zoes Cloud |
| 9. Slack, more agents | `2026-12-30-zoes-bot-9-wider.md` | Large | 3 and 4 for Slack |

The numbers are not the order where one needs another: 3, then 7, then 4, then Slack. There is no patch 8: bots on Android were dropped (2026-12-31).

Patches 4 to 7 and 9 follow OpenBot where it and Orca differ (decided 2026-12-30): shared Telegram and Slack apps through Zoes Cloud, one bot that takes those chats, a memory for each group, and groups on one computer.

For all of them:

- Migrations take the next free number when the patch starts, not one written here.
- New words on the desktop are in both catalogs, `zh_hans` and `ko`. `ko` came to `main` after the last rebase, so the words the bots have now need it too.
- A new message or field goes through the golden tests, TypeScript, Swift, Kotlin and `docs/mobile/protocol.md`.

Open check, before patch 1: since the last rebase a bot has the Board's ticket tools. `delegate_task` and the other tools that start a session refuse a bot's main chat (`errThreads`, `internal/mcp`), and starting a ticket doesn't. Decide whether a bot may start one, and whether it is told how the ticket ended.

## Not planned

Editing sent messages, several human users in one group, bots of several computers in one group, a public list of bots.

## Checks for every step

Those of `CLAUDE.md`, the e2e suite, and one run with a real bot on Claude Code and one on Codex. Screens are captured light and dark, before and after.
