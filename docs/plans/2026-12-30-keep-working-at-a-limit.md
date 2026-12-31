# A session keeps working when its account runs low

Today a session moves to another account only after its limit has stopped a turn, and it stops there when no account is left. After this, it moves before the limit, falls back to another model when every account is used up, and returns to its own model when it can.

Status: built with #1127, as one pull request.

## Today

- `Daemon.limitHit` moves a session whose turn hit the limit to `Store.Best`, the account of the same agent with the most left, resumes the conversation and sends "continue". On unless turned off.
- After #1127, Claude Code's usage isn't read at that moment, and only the default account is read on a timer. So `Best` can choose from old or missing readings.
- The user can change a session's model or agent mid-chat (`agent.settings`, `agent.handoff`). Nothing does so at a limit.

## 1. Read before choosing

When a session has to move, read the usage of the accounts it could move to, then pick.

- Claude Code reads go through `RefreshClaude`, so the 4 minute interval and the wait after a failure still hold, and they need usage access. One runs at a time.
- The whole step takes at most `LimitRefresh` (10 s). Then it picks from what is known.

## 2. Move before the limit

A session leaves its account between turns once the 5-hour limit is 85% used or the weekly one 95%.

- It moves only to an account below both marks. With none, it stays and uses what is left, and moves at the limit as today.
- An account the user picked for the session by hand is left only at the limit.
- An idle session doesn't move. The check runs when a turn ends with a message queued, or when a message arrives.
- A long turn can still hit the limit; `limitHit` stays for that.
- New sessions use the same marks in `Store.Pick`, unless the launch names an account.
- It follows the existing switch, still on by default. Its text changes from "at a limit" to "near a limit".

The first turn on another account can't use the old one's prompt cache, so it costs more on a long chat. That is why a session moves once and doesn't balance between accounts.

## 3. Backup models

An ordered list of up to 8 models per agent and machine, each with an optional effort. Empty unless the user fills it, so nothing changes until then.

- **Order**: another account with the same model first, then the first backup that is ready. A backup is ready when its agent is signed in and neither its account nor the model is at a limit.
- **Same account**: another model helps only when the limit was that model's own. When the 5-hour or the shared weekly limit is full, skip backups on that account.
- **Same agent**: change the model as `agent.settings` does, and continue.
- **Another agent**: hand over as `agent.handoff` does, with its context and redaction. This sends the conversation to another company, so the settings page says so where such a model is added.
- Access never widens. A backup agent that can't run at the session's access gets a narrower one, or is skipped.
- The chat shows one line: which model it left, why, and when the limit resets.
- With no backup ready, the limit's own error stands, as today.

## 4. Return to its own model

The session remembers the model, effort and agent it left. It returns between turns, when a message is waiting, after one of:

- the reset time the provider gave has passed, and no newer reading shows a full limit;
- a new reading shows the limit below 100%.

With neither known, it tries after 10 minutes, then 20, 40, up to 4 hours. A failed or missing reading proves nothing.

Picking a model by hand cancels the return. The return survives a pocketd restart. The chat shows one line when it happens. Accounts don't return: a session stays on the one it moved to.

## Where it goes

- `accounts/pick.go`: the marks, beside `Limited` and `Best`, over plain data.
- `daemon/switch.go`: when to check, and the reads of step 1.
- A new file in `daemon` for backups and the return. The decision is a function over the readings, the list and the time.
- The list is stored by pocketd and changed by messages to it. What a session left is saved with the session.
- `settings/accounts.rs`: the switch's text and the list. New texts in Simplified Chinese and Korean.

## To settle first

- Whether 85% and 95% can be changed. Proposed: no, until someone asks.
- Whether the first version of step 3 offers other agents, or only models of the same agent. Proposed: both. Models of the same agent often share the full limit.
- Which limit was hit. Step 3 needs to tell a model's own limit from the shared one; check what each agent reports before building.

## Not here

- Spreading sessions evenly over the accounts.
- Moving after errors that aren't a limit, such as an outage.
- Setting backups per project or per session.

## Done when

- At a limit, an account whose old reading looked free but whose new one is full isn't picked.
- At 84% a session stays, at 85% its next message runs on another account. The same at 94% and 95% for the week.
- With every account past the marks, nothing moves until a real limit. Two accounts near the marks don't pass a session back and forth.
- With no backup list, a session at its last limit behaves as today.
- With every account used up, the next message runs on the first ready backup and the chat says so.
- After the reset, the next message runs on the session's own model, also when pocketd restarted in between.
- A model picked by hand while on a backup stays.
- More sessions at a limit don't add usage reads beyond the intervals.
