# Bots, patch 4: write to a bot from Telegram

Size: medium to large. Needs: the secret store of patch 3. Index: `2026-12-29-zoes-bot-next.md`.

## Goal

The user writes to a bot, gets its reminders and answers its questions in Telegram, with nothing but the computer running.

## Shape

- One Telegram bot for each Zoes bot. The user makes it with BotFather and pastes the token once. A private chat with it is the Zoes bot's main chat, seen from elsewhere: one conversation, one memory.
- pocketd asks Telegram for new messages with long polling. No public address and no Zoes server is involved, and it works with the desktop closed.
- What goes through Telegram can be read by Telegram. The settings say so before it is turned on.

## Who may write

1. Settings shows a link with a one-time code, good for ten minutes and five tries.
2. The first account that opens it with the right code is the owner. pocketd keeps its numeric id, never the user name, which can change hands.
3. Everyone else gets no answer, and their text is neither stored nor shown to the bot. Settings shows how many tries there were.
4. Private chats only. Added to a group, it leaves.

"Disconnect" forgets the owner and the token.

## What goes across

| From | To | What |
|---|---|---|
| Telegram | Zoes | Text, replies to a message, photos (at most 10 MB each). Shown in the Zoes chat with a small "Telegram" mark |
| Zoes | Telegram | What the bot says in its main chat, its questions, approvals, reminders and failures |
| Zoes | Telegram, not sent | Steps, notes from Zoes, threads, groups, what bots say to each other |

- An answer to something written on the desktop isn't sent to Telegram unless the user hasn't seen it there after the wait that phone alerts have (`internal/push`).
- Text over 4096 characters is split at a paragraph. Tables and diagrams become plain text with "Open in Zoes".
- Voice, files and stickers get one line: they can't be read yet.
- `/stop` and `/pause` work. Other commands are plain text.

## Approvals

- A question or an approval has buttons. A button carries the request's id only, and pocketd takes the first answer from any device, then edits the message to show what was chosen.
- An approval shows the whole command. One that doesn't fit in a message can only be answered in Zoes.
- Typing "ok" approves nothing.
- Secrets, a change of access, a check (patch 1), a skill or a server (patch 3) can't be approved from Telegram.
- Approvals can be turned off apart from the rest.

## Never lost, never twice

- An update is written to the database before Telegram is told it was taken, by its update id. A repeated one is ignored.
- What is to be sent waits in the database and goes out in order, with Telegram's own wait time on a refusal.
- Telegram keeps updates for a day. A computer that was off longer misses the older ones, and nothing can show which.
- A token used by two computers makes Telegram refuse one. That bot shows "Connected on another computer" and stops asking.
- The token is part of Telegram's web address, so addresses are never logged, also not in errors.

## Steps

1. `internal/telegram`: the client, against a fake server. 2. Pairing. 3. In: text, replies, photos. 4. Out. 5. Buttons. 6. The settings on the desktop.

## Done when

- With the desktop closed: write from Telegram, the bot works, asks, is answered with a button, and finishes. The desktop then shows the same chat.
- A second Telegram account gets silence, also with the bot's name and an old code.
- pocketd killed between any two steps loses and repeats nothing. Test by killing it at each.
- A search for the token in the log, the database and the client messages finds nothing.

## Open for the user

Whether approvals are on from the start. Proposed: off until turned on once, as whoever holds the unlocked phone can then approve.

## Not in this patch

Threads and groups in Telegram, other people writing to a bot, Slack (patch 9).
