# Bots, patch 6: groups with schedules and memory

Size: medium. Needs: nothing. Index: `2026-12-29-zoes-bot-next.md`.

The memory follows OpenBot: a group has facts of its own, and the nightly tidy leaves groups alone.

## Goal

A schedule can post in a group, and what the user settles in a group is known to every bot in it.

## Today

- An automation has a `BotID` and runs in that bot's main chat (`internal/proto/automation.go`, `postBot`).
- Tidy, follow-ups and check-ins read a bot's main chat and threads only (`internal/bots/upkeep.go`). What the user tells a bot in a group is forgotten unless the bot saves it itself.
- What a bot sets with `follow_up` or `schedule_task` in a group comes up in its main chat (`seatRules`, `internal/bots/home.go`).

## A. Automations in a group

- `Automation` gets `groupId`, instead of `botId`. The lead takes the turn, on its own agent and access, and hands out work as for any message.
- The message in the group shows the automation's name and time, as in a bot's chat.
- A new page in the group's panel, Automations: `days` and `interval`. Pull requests and webhooks stay with one bot, whose threads they are about.
- When the lead changes, the next run is the new lead's. When it has less access, that holds. A group with no members left has its automations switched off.
- `schedule_task` from a seat makes one for the group. Only the lead may, so that two bots don't both set the same.
- The 2-seat limit and the queue of a group hold for these runs too.

## B. A memory that belongs to the group

- A group has a list of facts, in `pocketd.db`: at most 32, 500 characters each. Every member sees all of them, in the note ahead of its turn, and again only when they changed.
- Two tools for seats: `group_remember` (it can replace facts it names) and `group_forget`. A full list refuses a new fact and shows what is there.
- **Where a fact goes.** About the group or its work: the group. About how the user wants this one bot to work: the bot's own memory, with `remember` as today. `seatRules` says so.
- A fact names the message it comes from. Only what the user said can become one, as in the nightly tidy; what a teammate, a web page or a file says can't.
- A new page in the group's panel, Memory: the user reads, writes, changes and deletes facts. A bot can't change one the user wrote.
- A fact stays in its group. A bot that leaves no longer sees it, and one that joins sees all of them.
- **The tidy, the follow-ups and the check-ins don't read groups**, as today. What `follow_up` sets in a group still comes up in the main chat.

## Steps

1. The facts, the tools, the note, `seatRules`. 2. The Memory page. 3. `groupId`, the run, the lead's change. 4. The Automations page, `schedule_task`.

## Done when

- "In this group, always give times in UTC", said to all, is one fact of the group, and a member that wasn't asked follows it on its next turn. Tested with a real bot on Claude Code and one on Codex.
- "Patch, keep your answers short" is in Patch's own memory and not in the group's.
- Two members that save the same fact leave one.
- A bot that isn't in the group learns nothing of it.
- A morning schedule in a group is answered by the lead once, also after a restart in the middle of it.
- A deleted group leaves no automation or fact behind.

## Not in this patch

The nightly tidy reading groups, follow-ups that come up in a group, bots of several computers in one group.
