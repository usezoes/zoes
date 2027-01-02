# Bots, patch 10: a backup model at the usage limit

Size: medium, one PR. Needs: backup models for sessions (#1127, `2026-12-30-keep-working-at-a-limit.md`). Index: `2026-12-29-zoes-bot-next.md`. Done 2027-01-02.

## Goal

A bot whose agent is out of usage goes on with a backup model, on another agent or the same one, and comes back after the limit resets.

## Before

- At a limit, a session moves to another signed-in account of the same agent, when one has room.
- With no such account, an ordinary session goes on with a backup model from Settings › Accounts. A bot's session only waited: `internal/bots/stall.go` holds its turn, and the code for backups never saw one.
- `botHandoff` (`internal/orchhost/bots.go`) took a bot back to the agent it was set to with the user's next message, so a bot on a backup would have bounced off its limit.

## Design

**One list for sessions and bots.** A bot uses the backup models of its agent on its machine: up to eight, in order, each an agent, a model and an effort. A bot has no list of its own. The list is empty until the user fills it, and so a bot waits as before until then.

**What the user chose and what runs are kept apart.** `Bot.provider`, `model` and `effort` stay what the user chose. `state.Left`, saved with the session, is the only record that it is on a backup for now, and what it goes back to. `botHandoff` leaves a session alone while `Left` names the bot's own agent.

**Going over.** `goOn` only decides whether to wait or to wake the bot. The move is made where the turn starts, in `Daemon.Route`, for the main chat, a thread and a seat in a group alike.

| | The session |
|---|---|
| Another account of the same agent has room | Moves there; no backup is used |
| A backup has room | Moves to the first that has, and is told to see what is done and go on from there |
| The backups are at their limits too | Waits for whichever resets first |
| A backup is on an agent that can't run a bot, as Pi | Skips it: there the bot would have no soul, memory or rules |
| No backup could take it | Waits for its own reset. No backup is tried again before that, unless the user presses **Try now** |

**Coming back.** The first turn after the reset starts on the bot's own agent, whoever started it. Never in the middle of a turn.

**The user's pick wins.** Picking another agent in the bot's settings while it is on a backup ends the return. Picking a model or an effort changes what it returns to.

**What the user sees.** A line in the chat when it moves and when it is back, on the desktop and the iPhone: a message of the kind `moved`. An older app shows nothing for it. A bot that waits with no backup model to go to has **Add a backup model** beside **Stop** and **Try now**, which opens Settings › Accounts.

## Done when

- With Claude Code at its limit and Codex free, a stopped turn goes on with Codex, in a main chat, a thread and a group.
- The first turn after the reset runs on Claude Code again and knows what was said meanwhile.
- The bot's settings show the same agent and model the whole time.
- With a second Claude account free, that one is used and Codex isn't.
- With both at their limits there is one wait and no going back and forth.
- A restart of pocketd during the handoff neither loses the turn nor runs it twice.
- Without a backup, every existing limit test passes unchanged.

## Not in this patch

A list for each bot, going over because of an outage or a lost sign-in, and going over before the limit is reached.
