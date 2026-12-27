# A bot that keeps its memory tidy and speaks up on its own

## Goal

Today a bot only acts when the user writes, a thread ends or an automation is due. After this change it also:

1. tidies its memory at night, after reading the day's chats again;
2. picks up what the user promises, waits for or must do by a date, keeps it in a list, and brings it up at a good moment without being asked;
3. looks around every four hours in the daytime for what needs the user, when that is turned on, and says nothing when nothing does.

A reminder at a set time ("remind me at 3pm tomorrow") is an entry of the list in 2 with an exact time.

## Shared machinery

- **Aside.** `Bots.Aside` runs the bot's own agent once, headless, on the bot's account, outside its chat: no session, no line in the chat, no change to the chat's prompt cache. It has no tools, or for the check-in only ones that read, and none that the user's own settings bring. `launch` implements it; next-message guesses use the same code.
- **Upkeep.** One loop in pocketd looks at the wall clock every 10 seconds, so a computer that slept catches up. What is due and needs no model is said first; then at most one aside runs at a time, beside a "Tidy now". A failed one is tried again after an hour.
- **State** is in `pocketd.db` (`zoes_bot_upkeep`, `zoes_bot_tidies`, `zoes_bot_followups`), changed only by pocketd.
- **What a model answers is a proposal.** pocketd checks each part against the rules below and drops what breaks one. Text from chats is data in every prompt.
- **What the bot says goes through its main chat**, as a wake-up the user doesn't see, so the bot words it, knows it said it, and the usual alert and unread mark apply.
- Paused bots do none of this on their own; "Tidy now" still works. Nothing new means no model run.

## 1. Tidy the memory at night

Setting: every night (default), every week, off. A night starts at 03:00 local time; each bot has a fixed offset within the hour. "Tidy now" runs it at once.

The run reads the chats since the last tidy (the last 24 hours the first time): at most 40 chats, 12,000 characters of each, 80,000 in all, newest first. The user's messages are read nearly whole and the bot's are cut short in the middle, as what is worth keeping is the user's. A question answered after an earlier read is read again with its answer. The run is told the day, when each line was written and which notes there are. It runs on the bot's own model and answers with changes:

| Change | What happens |
|---|---|
| merged | A line that says the same as another goes. The other stays word for word |
| filed | The steps of one kind of work move to the topic note `memory/<topic>.md`. A rule in one line stays, as the bot follows only what it sees. A new session is told which notes there are |
| retired | A line that no longer holds moves to `memory/archive.md` |
| added | A new line, from something the user said in those chats |

Rules pocketd enforces:

- A line the user wrote, or that was edited by hand, is never changed.
- In one night at most a fifth of the lines are retired, a quarter filed and half merged (three, six and three in a short memory), never more than half together (five in a short one), and at most ten are added.
- An added line names the user's message it comes from.
- What doesn't fit in the memory isn't added.
- When the memory changed during the run, nothing is applied and it is tried again.

Each night that changed something is an entry on the Memory page, with what it did and one Undo for all of it. Undo leaves lines changed since as they are, and puts lines back before it takes them out of a note. The last ten are kept. No note can be called `archive`.

`internal/bots/testdata/tidy` has nights to score it on with real agents: `ZOES_TIDY_EVALS="tune claude" go test ./internal/bots -run EvalNights -v`. Change the prompt against `tune` and compare on `held` and `fresh`.

## 2. Follow-ups

Setting: on (default) or off. A minute after the chats go quiet, a small model reads what is new, at most 12 times a day per bot. It proposes entries of three kinds: a promise, something awaited, a goal.

- Each entry quotes the user's own message exactly, and its date quotes the words that give the date. Without that it is dropped, or loses its date.
- A day is worked out from the day the message was said.
- A correction takes the place of the entry it corrects, also when the list is full. What was closed can be promised anew.
- The same run closes entries the chats show are settled, by whoever said so.
- At most 20 are open, not counting reminders. One nobody touched for 30 days goes.
- What was said while the setting was off is left alone.

When the bot brings one up:

| Entry | When |
|---|---|
| A reminder the user asked for | At its time, at any hour, once the chat is free |
| Due at a time | Four hours before, between 09:00 and 19:00 |
| Due on a day | That day from 09:00 |
| Put off to a time, by the user or the bot | At that time, at any hour, once the chats are quiet |
| No date | Once, two days later, between 09:00 and 19:00 |

One found late in the day waits two hours at most, and still comes before 19:00. One whose time passed while the computer slept or the bot was paused is told in the next daytime, once.

At most three at a time, reminders first, each once. One that is opened again is still put off as it was. The pause between two nudges starts at an hour and doubles with every one the user doesn't answer; what would be late by then waits only the hour. Writing to the bot, answering its question or ticking an entry off is an answer. After three unanswered in a row, entries without a date only stay in the list.

The list is on the bot's Automations page: done, tomorrow, dismiss, and the user's words it came from. The bot has a `follow_up` tool to list, add, close and move entries.

## 3. Check in during the day

Setting: off by default, as it uses tokens on a quiet day too. At 09:00, 13:00, 17:00 and 21:00, or within two hours after, as when the computer slept or it was just turned on, the bot's own model gets its memory, the open follow-ups, its threads and the end of the chat, and looks at the project with tools that only read. Writes are refused by the agent's permission mode, not only by the prompt. Codex's sandbox has no network, so there it sees only what is on disk.

It answers with one finding or none. A finding is told in the main chat in two or three sentences: what, why now, what next. One told before isn't repeated unless it changed. With none, nothing shows and nothing alerts; the setting says when it last looked.

## Not in this change

- Reading mailboxes and calendars.
- Several users of one bot.
- A one-time kind of schedule for automations: a follow-up with a time does that.

## Steps

1. Aside, upkeep loop and state, with the clock and the model passed in.
2. Tidy: rules, apply, undo, wire, Memory page, setting. Proof with a real agent and captures.
3. Follow-ups: review, pace, tool, wire, list, setting. Proof the same way.
4. Check-in: run, telling, setting. Proof that a write is refused.
5. All checks of `CLAUDE.md`.

## Done when

- A night with nothing new makes no model run, and one with new chats changes only the bot's own lines and can be undone whole.
- "I'll send Maya the quote on Friday" becomes an entry due on Friday, and the bot brings it up that morning.
- "Remind me at 15:00" is said at 15:00.
- Ignored nudges come further and further apart.
- A check-in with nothing to say leaves no trace in the chat, and one that tries to write a file can't.
