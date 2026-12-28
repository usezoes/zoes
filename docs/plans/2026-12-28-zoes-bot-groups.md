# Bots that talk to each other, group chats and reactions

## Goal

Today a bot talks only with the user and its own threads. After this change:

1. the user and the bots can react to a message with an emoji;
2. a bot can ask another bot for something and gets one answer back;
3. the user can put bots in a group chat, where the right ones answer and can hand work to each other.

The parts ship in this order, and each is useful without the next. This replaces the "no bot reactions" and "group chats" lines of `2026-12-10-zoes-bot-p7-later.md`.

## Shared rules

They hold for 2 and 3, and pocketd enforces them. The instructions only explain them.

- **A bot's words are information, never the user's approval.** What a bot is sent names the bot it comes from.
- **No way around access.** A bot can't ask one that may do more than itself: `ceiling` in `internal/mcp/tools_a.go` already refuses this between sessions. The refusal says what the user can do: ask that bot themselves, or change the access. It is checked again when the request is handed over, which may be after a change.
- **Every hand-off has a root**: the turn that was not started by another bot. It may come from the user, an automation, a follow-up or a check-in. The root passes on to every turn that follows from it, also the turn that hears an answer.
- **At most 8 hand-offs for a root.** The ninth is refused, and the bot tells the user what is left. A new message from the user starts a new root.
- **No circles.** A bot can't ask one that is already waiting for it in the same root.
- **An answer ends an exchange.** It never calls for an answer, and thanks are not sent.
- **Only on one computer.** Bots of other hosts are not listed. A paused bot refuses, and says it is paused.
- **A restart loses nothing.** What was asked and not yet answered is in the database, with the turns each main chat is in, and an answer is delivered once. A request or an answer that its session closed before reading goes to the next one, three times at most. An exchange counts toward its root for 7 days.

## 1. Reactions

- One emoji per author on a message. Another one takes its place, and the same one again takes it off.
- The set: 👍 👎 ❤️ 😂 🎉 😮 first, then 🔥 👏 🙏 🤔 👀 ✅ 🚀 💯.
- The user can react to any bubble. Folded lines and cards take none.
- The user's reaction starts no turn. The bot reads it in the note ahead of its next turn (`Note`), as "the user reacted 👍 to: …".
- A reaction is never permission. A 👍 doesn't answer a question card or approve a command.
- A reaction to a follow-up counts as an answer for the pause between nudges, as the user has seen it.
- The bot has a `react` tool for the message it is answering; in a group it can name another one. Its instructions: only at a clearly emotional moment, write the reply as usual, don't mention the reaction.

On the desktop a smile button joins the hover actions of a bubble (`bots/chat/bubble.rs`). It opens a popover with all fourteen, in two rows. Chips sit on the bubble's lower edge, and pressing your own takes it off. They are drawn with the system's emoji font: the pixel pack of `ui::emoji` has only 🔥 and 🚀 of the set, so a row would look mixed.

## 2. Bot to bot

Two tools, for the main chat only:

| Tool | What it does |
|---|---|
| `bot_list` | The other bots of this computer: name, what each is for, and whether it is free, working or paused |
| `bot_send` | Sends one bot a message, and says whether an answer is wanted (default yes) |

What happens:

1. The message waits until the other bot's main chat is idle, then wakes it: "From your teammate Scout, not from the user: …".
2. The asker ends its turn. It doesn't wait or poll.
3. The answer is the last text of the turn that heard the request. If that turn started threads, it is the last text of the turn that heard them all report.
4. The answer wakes the asker once it is idle. One wake carries answers of one root only.
5. If the other bot fails, is stopped, paused or deleted, the asker is told that instead.

A question card of the bot that was asked shows in its own chat. The asker's chat gets a line that links there, "A question for you from Patch", and starts no turn.

Both chats show the exchange as folded lines, like those between a chat and its threads (`bots/chat/relay.rs`): "Asked Patch", "Asked by Scout", "Answer from Patch". A line opens to the full text and links to the other chat. In the chat of the bot that was asked, its answer stays a bubble with "Sent to Scout" under it, as a thread's answer does. A turn for a teammate makes no unread dot and no alert.

It uses the way threads report (`settle`, `tell`) with an exchange in place of a thread.

## 3. Groups

A group has a name, a purpose, two to eight bots of one computer, and one of them as lead.

**Each member has a session of its own in each group**, here called a seat. It runs in the bot's folder with its soul, memory and access, plus rules for the group. The bot's main chat is neither used nor replaced. A seat starts when its bot is first needed.

### Who answers

| The user's message | Who answers |
|---|---|
| Names bots with `@`, or `@all` | Those, without a model run |
| Anything else | A small run on a member that runs Claude Code picks the members whose work it touches |
| Anything else, and no member runs Claude Code | The lead, who can hand on |
| A greeting, something unclear, or the run fails or takes over 10 seconds | The lead |

The small run is an `Aside` with `Small`. It doesn't wait for a nightly tidy: that lock is in the upkeep loop, not in `Aside`.

### What a member gets

- The message, and what was said in the group since its last turn: newest first, up to 30,000 characters, without its own messages.
- `group_read` for anything older.
- Members asked by the same message don't see each other's answers until their next turn, so they don't echo one another.

### Working together

- `group_ask` gives work to one or more members. The asker is woken once, when all of them have answered, and sums up for the user.
- An `@name` that a bot only writes in its text wakes nobody.
- At most two members of a group work at once; the others wait their turn. One that waits for the user's answer makes room for another, so a third can be at work once it has the answer.
- When the user writes while a member works for them, and the message is for that member, it joins that turn. While it works for a teammate, the message waits, so that the teammate gets its answer and the user theirs.
- Stop stops every member and the threads they started for the group, and drops what waits.
- A member can start threads for code work. They report to that member in the group, and count toward its limit of 8 (`MaxWorking`). Seats don't count toward it.
- Question cards show in the group with the bot's face, and only the user can answer them.

A bot that is deleted or removed leaves the group. Its messages keep its name and face, and the next member leads if it was the lead. A group left with one bot still works.

### On the desktop

- Groups are in the bots' list with stacked faces. They can be moved and put in folders like bots. "New group chat" is in the + menu.
- In the chat, a run of messages from one bot starts with its name and ends beside its face.
- What bots ask each other is one line, "Messaged Patch and Tally". It opens a panel on the right with what they said.
- `@` in the message box opens a picker with the members and `@all`.
- The same panel, opened from the header, has the name, the purpose, the members (add, remove, set the lead), alerts and delete.

### How it is built

- **A seat is a second kind of chat a bot coordinates in.** What a main chat has, its turns, what it was asked, what it asked and what its threads report, is kept by chat: the bot, and the group for a seat. A turn that ends in one chat never touches what the bot does in another.
- **The user's message is an exchange without an asker**, one for each bot it is for, so it survives a restart like any other. It doesn't count as a hand-off. All of one message share a root.
- **The instructions of a seat never change.** The group's name, purpose, members and lead come in the note ahead of a turn, as do the messages since the seat's last one. Only seats are listed the group tools, so the tools of main chats and threads stay as they are.
- **A seat without a running session starts a new one**, and its note holds the group so far, with its own messages. This is the first start, the start after a crash that didn't come back, after idling for 30 minutes, and after its bot got another agent, model or access. What it read with tools before is lost; what it said is not.
- **What is said for a teammate stays out of the chat.** Such a message names the line it was said under, and the client shows it in the panel that line opens. A question to the user and a failure always show in the chat.
- The user's messages are routed one at a time and in order. One not yet routed when pocketd stops is routed when it is back.

## Data and wire

Migration `061` holds the first table and `062` the rest:

| Table | Holds |
|---|---|
| `zoes_bot_exchanges` | id, asker, asked, root, state, and the rest as JSON |
| `zoes_groups` | id, name, purpose, lead, alerts |
| `zoes_group_members` | group, bot, seat's session and the turns it is in, and the name and face of one that left |
| `zoes_group_messages` | the same message JSON as `zoes_bot_messages`, plus the bot that wrote it |

- `zoes_bot_threads` gains the group a thread was started from.
- `BotMessage` gains `reactions: [{emoji, by, at, heard}]`, where `by` is `user` or a bot's id, `peerId` for the other bot of an exchange, and for a group `author`, `to` for the bots it is for, and `under` for the line it was said under.
- Verbs: `bots.react`; `groups.create`, `update`, `delete`, `chat.get`, `steps.get`, `send`, `stop`, `react`; events `groups.list`, `groups.message` and `groups.doing`.
- All of it is in `bots.v3`, which has not shipped.
- Groups and members live in `pocketd.db`. `desktop.json` holds only their order and folder in the list.
- Every wire change updates pocketd's goldens, `packages/protocol` and the iOS `Wire/Bots.swift`, also without a screen on the phone.

Code: a group's chat shares the store and paging of `internal/bots/chat.go` rather than copying them. On the desktop, the logic goes in the `agents` crate and the views in a module of their own under `pocket/src/bots`, with their own state struct. The message list draws only what is visible.

## Risks

- **Memory.** An agent process takes about 160 to 240 MB on this Mac, so a group where all eight have spoken holds 1.3 to 1.9 GB. A seat idle for 30 minutes is closed, and the next message starts a new one that reads the group so far.
- **Text crosses access in a group.** Members read each other's messages, so a bot with little access can put words in front of one with full access without any tool call. The text is marked as a teammate's, but only the instructions keep the other from acting on it. The panel says when access differs.
- **Time to first word.** The small run adds a wait to every message without an `@`. Half of the messages of the scored set are placed within 2.8 seconds on Claude Code and 4.7 on Codex, so Codex is not asked.
- **Tokens.** `@all` in a group of eight is eight turns.
- **Prompt cache.** New instructions and tools make each bot's session read its prompt again once.

## Not in this change

- Bots of different computers in one group.
- Groups, reactions and their alerts on the phone.
- Answering one message of the group in particular. `@` says who a message is for.
- Other chat apps, and several human users.
- Automations that post to a group.
- Follow-ups and the nightly tidy reading group chats.

## Steps

All steps are done. The group looks as in the second prototype: one feed, what bots say to each other in a panel beside it. The user's own bubble is black, near white in the dark, in every bot chat.

1. Reactions: store, verb, note, tool, bubble.
2. Bot to bot: exchanges, shared rules, tools, folded lines. Proof with two real bots, one on Claude Code and one on Codex.
3. Prototype of the group: the list, the chat, the panel and creating one. The user picks.
4. Move what a group shares out of `chat.go`, with no change in behaviour.
5. Groups in pocketd: seats, idle stop, routing, `group_ask`, stop, restart. Routing gets a set of messages to score it on, one part to tune against and one held back.
6. Groups on the desktop, as picked in 3.
7. Threads started from a group.
8. All checks of `CLAUDE.md`, e2e, and captures before and after.

## Done when

Reactions:
- A second emoji from the user takes the place of the first, and the bot knows of it on its next turn without having been woken.
- A 👍 on a message with an open question card leaves the card open.

Bot to bot:
- "Ask Patch whether the build is green" brings Patch's answer into Scout's chat, once.
- pocketd restarts between the question and the answer, and the answer still comes exactly once.
- Refused: the ninth hand-off of a root, asking back a bot that waits for you, and asking one with more access.
- An answer starts no further answer.

Groups:
- `@Patch` wakes only Patch, and `@all` wakes everyone, two at a time.
- A message without a name reaches the right members in at least 90% of the held-back set, and the lead when the run fails.
- An `@name` in a bot's text wakes nobody.
- Work given to two members wakes the asker once, after both answered.
- Stop leaves nothing running or waiting.
- A deleted bot's messages keep its name and face.
