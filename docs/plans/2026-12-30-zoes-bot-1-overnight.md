# Bots, patch 1: keep going overnight

Size: medium. Needs: nothing. Index: `2026-12-29-zoes-bot-next.md`.

## Goal

1. A bot at its account's usage limit waits and goes on by itself when the limit resets.
2. A scheduled run that finds nothing new costs no model call.

## Today

- `limitHit` (`internal/daemon/switch.go`) moves a session at its limit to the signed-in account with the most left and sends it `continue`. With switching off, or every account at a limit, it returns and the turn stays failed.
- A thread that failed that way is reported to the main chat as failed (`internal/bots/report.go`). A bot started by events tries again every 30 minutes (`retryEvery`), and each failure can alert the user.
- Every due automation of a bot is a full turn of its main chat (`postBot`, `cmd/pocketd/orchestrator.go`).

## A. Wait for the limit

Covers a bot's sessions: main chat, threads, seats. Ordinary sessions keep today's behaviour, as someone is usually there.

**State.** A table in `pocketd.db`, one row per waiting session: session, bot, `until`, `tries`. `Bot`, `BotThread` and `GroupMember` get `limitedUntil` (unix ms), so every client shows the same.

**Until when**

| Case | Wait until |
|---|---|
| One window is full | Its reset |
| The 5-hour and the weekly window are full | The later one |
| Several accounts, switching on | The earliest account that is free again |
| No reset time is known | 5 hours after the refusal, as `accounts.Hit` counts it |

Then add one to three minutes, different for each session, so they don't all start at once.

**Going on.** Read the usage again. Still limited: wait again. Free: send `continue`, on the other account if that is the free one. A session refused three times in a row within ten minutes of going on stops waiting and shows the failure.

**While it waits**

- What the user writes joins the tray that messages to a paused bot use (`waiting.go`), and is sent after `continue`, in order.
- A due automation keeps one run pending until the wait ends. Later runs of it are skipped as "Still working", as now. `botChatTakes` must not end that run.
- Events stay pending. Tidy, follow-ups and check-ins start after the wait instead of once an hour.
- A waiting thread isn't reported as failed, and a question from another bot stays open.
- Pausing the bot or stopping the session ends the wait.
- A restart of pocketd or of the computer keeps the wait. One that ended meanwhile goes on at once.

**What the user sees.** The last line of the chat: "Usage limit reached. Goes on at 03:00", with **Try now** and **Stop**. A weekly limit shows the day too. The sidebar row shows a clock and the time. One alert when the wait starts, none when it ends. The iPhone shows the same line.

## B. Check before a scheduled run

An automation of a bot can have a `check`: one shell command that pocketd runs before the turn.

| The command | The run |
|---|---|
| ends with 0 and prints nothing | Skipped, "Nothing new". No turn, no line in the chat |
| ends with 0 and prints something | Goes on, with the output added as data, not as instructions |
| fails or takes over 60 seconds | Failed, with the end of its error output. The user is told the first time, then not again until it has worked once |

- It runs in the bot's project, or in its home without one, with the user's shell environment and none of Zoes' tokens. At most 64 KB of output is read. `ZOES_LAST_RUN` holds the time of the last run that went on.
- Only for `days` and `interval`.

**Who may set it.** pocketd runs it with no one to ask, so it goes around the bot's access. The user can set it on the desktop. A bot can pass `check` to `schedule_task`: with Full access it is taken, as for `request_secret`'s command; otherwise the user gets a card with the exact command. A changed command is asked again. When the bot's access is lowered, a check the user never approved stops running, and the Automations tab says so. A phone can't set one.

In the automation dialog: a "Check first" field under the prompt, with one line of help.

## Steps

1. Pin today's behaviour with an e2e test: fake agent at its limit, one account.
2. Table, `limitedUntil`, the wait and its restart. Then threads, seats, exchanges, automations and upkeep, each with a failing test first.
3. The line, the row, the alert, the iPhone.
4. `check`: field, runner, `schedule_task`, approval, dialog.
5. Protocol: golden tests, TypeScript, Swift, Kotlin wire types, `docs/mobile/protocol.md`.

## Check first

- Whether Claude Code's `rate_limit` error also stands for a short overload. If so, only an account whose usage is full waits.
- That `continue` picks up a stopped turn on Codex as it does on Claude Code when the account stays the same.

## Done when

- A bot refused at 23:00 with a reset at 03:00 goes on by itself, also when pocketd restarted at 01:00. Test with a fake clock.
- Two messages written during the wait arrive after it, in order, once each.
- With a second account free, it still switches at once.
- An hourly automation whose check prints nothing makes no agent call in 24 runs.
- A bot without Full access can't get a check to run unapproved.

## Not in this patch

Waiting for ordinary sessions, a spending limit, checks for ordinary automations.
