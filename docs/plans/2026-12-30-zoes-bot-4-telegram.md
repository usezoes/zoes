# Bots, patch 4: ask the bots from Telegram

Size: large. Needs: the cloud connection of patch 7 (its step 1), so a Zoes Cloud sign-in on the computer. Index: `2026-12-29-zoes-bot-next.md`.

Follows OpenBot: one shared Telegram bot that goes through the cloud, and one bot of the user that takes every chat and asks the others.

## Goal

The user, or people in a group the user linked, mention Zoes in Telegram. The right bot does the work and the answer comes back there.

## Shape

    Telegram --webhook--> Zoes Cloud --connection of patch 7--> pocketd --> Telegram bot of the user --bot_send--> other bots

- **One Zoes bot on Telegram for everybody.** Nobody makes one with BotFather. Its token is only in Zoes Cloud; no computer ever has it.
- pocketd sends its answers through the same connection. The cloud takes only a short list of calls, and only for a chat linked to that computer.
- Works with the desktop closed.
- **The orchestrator.** Connecting the first chat makes an ordinary bot named "Telegram", with the agent, model and access the user picks. It takes every new conversation of every linked chat, answers short requests itself and gives other work to the bot that fits, with `bot_send`. It then posts the answer.
- `ceiling` holds as between any two bots: the orchestrator can't ask one with more access than its own. The dialog says so where access is picked.

## Linking a chat

1. Settings shows **Add to a group** and **Open a direct chat**. Each opens Telegram with a one-use code, good for 15 minutes.
2. The cloud links the chat to the computer that made the code. It keeps the hash of the code, the chat's id, the computer and the account, and no name.
3. A chat answers to one computer. Another account can't take a linked group until it is disconnected.
4. In a chat that isn't linked, a mention gets one line on how to link it, at most once a day.

**Disconnect** makes the bot leave and forgets the link. The orchestrator and its conversations stay until the user deletes it.

## Who may ask

**Anyone in a linked group.** They work with the orchestrator's access on the user's computer. The dialog says this before a group is linked, and names the access. A direct chat is one person: whoever opened the link.

## Conversations

| Where | One conversation is |
|---|---|
| Direct chat | The whole chat |
| Group | A mention and the replies that follow from it |
| Group with topics | A topic. A message there still needs a mention or a reply |

- Each is a session of its own, a third kind of chat a bot coordinates in, beside its main chat and its seats. It isn't the main chat and doesn't show in it.
- The orchestrator's page lists them with a link to Telegram. What is said there can be read in Zoes and not answered from it, apart from approvals.
- The bot gets the earlier messages of the conversation as context. All of it is marked as other people's words, with the author.
- The nightly tidy and the follow-ups don't read these chats. A fact worth keeping is saved with `chat_remember`: at most 32 for a linked chat, 500 characters each, seen by every conversation of that chat. Not from a direct chat.

## What shows in Telegram

- 👀 when a message arrived, then "Working on it…" with **Stop**. The answer takes its place, and a last reaction shows how it ended.
- Text over 4096 characters is split at a paragraph. Tables and diagrams become plain text.
- Files up to 20 MB go both ways. The cloud passes them on and keeps none.
- "stop", as a reply or with a mention, stops the request of the person who sends it.

## Posts a bot sends by itself

Any bot can post to a linked chat when the user, a schedule or a reminder says where:

| Tool | What it does |
|---|---|
| `chat_places` | Lists the linked chats |
| `chat_post` | Posts text and files to one. A known secret is taken out first |
| `chat_history` | Reads the chat back, from what this computer saw. From inside a linked chat it reads only that chat |

Main chats aren't copied to Telegram. A reminder goes there only when it was asked to.

## Approvals

- An approval of an orchestrator's conversation shows there with **Approve** and **Deny**. Only the person who wrote the request can press them. Zoes can always answer. The first answer counts.
- One too long for a message shows its start and only **Deny**.
- An approval or a question of a bot the orchestrator asked shows in Zoes only.
- Secrets, a change of access, a check (patch 1), a skill or a server (patch 3) can't be approved from Telegram.

## What Zoes Cloud and Telegram see

- Telegram sends the cloud **every message of a linked group**, not only mentions: the shared bot has privacy mode off, or replies without a mention would not arrive. The cloud passes them to the computer, and keeps and logs no text.
- pocketd keeps them for 90 days for `chat_history`, and deletes them on Disconnect.
- The settings and the privacy page say both.

## Lost and repeated

- The cloud answers Telegram at once, so that one computer that is off doesn't hold back everyone else's chats. **A message sent while the computer is off is lost.** The settings say so.
- A repeated update is dropped by its id, also after a restart.
- What is to be sent waits in the database and goes out in order, with Telegram's own wait time on a refusal.
- A group that becomes a supergroup gets a new id. The link shows as gone, with **Link again**.

## Steps

1. Cloud: the webhook, the links, the allowed calls, against a fake Telegram. 2. pocketd: linking and the third kind of chat. 3. The orchestrator. 4. Stop, approvals, files. 5. `chat_places`, `chat_post`, `chat_history`, `chat_remember`. 6. The settings.

## Done when

- With the desktop closed: a mention in a group reaches the orchestrator, another bot does the work, and the answer is under the mention once.
- A second person in the group can ask, and can't press the buttons of the first one's approval.
- An orchestrator with "Ask first" can't get a bot with Full access to do anything.
- Another account can't link the same group, use an old code, or make the cloud post to a chat of someone else.
- pocketd killed between any two steps answers nothing twice.
- The token is in no reply, log or message to a computer. A known word in a message isn't in the cloud's log.

## Open for the user

1. **Every message of a linked group passes through Zoes Cloud.** The same yes as patch 7, for more text.
2. Whether approvals can be given in groups from the start, as in OpenBot. Proposed: on in the direct chat, off in groups until turned on.
3. Who owns the Zoes bot on Telegram, and its name.

## Not in this patch

A Telegram bot of the user's own, automations that start on a Telegram message, voice as text, Discord and WhatsApp, Slack (patch 9).
