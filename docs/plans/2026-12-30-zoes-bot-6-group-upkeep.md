# Bots, patch 6: groups with schedules and memory

Size: medium. Needs: nothing. Index: `2026-12-29-zoes-bot-next.md`.

## Goal

A schedule can post in a group, and what is said in a group counts for the bots in it.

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

## B. The upkeep reads groups

- For each bot, what is read is what it said, what was said to it, and what the user said to all. Not what others were asked.
- Each bot keeps a mark for each group, beside the one of its own chats. A bot that joined later starts at the time it joined. Groups share the limits of characters and chats there are now, and come after the main chat.
- **One fact, one bot.** What the user said to several bots is kept by the lead when it is about the work, and by each bot when it is about how to work. The tidy prompt gets the names of the others and that rule. pocketd drops a new line whose source message another bot of the group already added a line from.
- **Follow-ups** found in a group belong to the bot that was asked, or the lead. They are brought up in the group, at most one bot at a time.
- Check-ins stay in the main chat.

## Steps

1. Marks and reading, with the tidy evals run again: the scores of `tune`, `held` and `fresh` must not drop, and six new nights with groups are added. 2. Follow-ups in the group. 3. `groupId`, the run, the lead's change. 4. The page, `schedule_task`, `seatRules`.

## Done when

- "In this group, always give times in UTC", said to all, is in the memory of each member once after a night. "Release is on the 14th" is in one.
- A morning schedule in a group is answered by the lead once, also after a restart in the middle of it.
- A bot that isn't in the group learns nothing of it.
- A deleted group leaves no automation, mark or follow-up behind.

## Not in this patch

A memory that belongs to the group, bots on several computers (patch 9).
