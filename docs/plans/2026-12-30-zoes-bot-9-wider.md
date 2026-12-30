# Bots, patch 9: Slack, more agents, groups across computers

Size: large. Three PRs with nothing in common but their place at the end. Index: `2026-12-29-zoes-bot-next.md`. Each gets a plan of its own before code; this is what those plans must settle.

## 9a. Slack

Needs: patch 4, whose store, queue and buttons it uses.

- Socket Mode, so pocketd connects outwards and needs no public address. One Slack app for each bot, made from a text the settings give to paste. Two tokens, kept as patch 3 keeps them.
- **Who may ask.** Only the owner, by member id, in a direct message or by mention in a channel. Anyone else gets no answer, as in patch 4. A bot acts with the owner's rights on the owner's computer, so a colleague who can ask can use that computer.
- In a channel, an answer goes to a Slack thread, and the bot reads that thread and nothing else of the channel. What others wrote in it is information.
- Approvals only in the direct message with the owner.

To settle: whether named colleagues may ask later, and at what access. Proposed: not without a lower access that holds for that message alone, which Zoes doesn't have today.

## 9b. More agents

Today `adapters` in `internal/bots/home.go` has Claude Code and Codex. An agent is added only when all of these are shown by running it, not read in its documentation:

| Needed | Why |
|---|---|
| Takes instructions outside the conversation | Else the rules are lost when it shortens the chat |
| Resumes a conversation after a restart | A bot has one lasting chat |
| Takes an HTTP MCP server and waits minutes for a tool | `remember`, `ask_user`, threads |
| Asks before it acts, in a way Zoes can answer | Access |
| Has a run aside without tools | Tidy and follow-ups (`AsideArgv`, `internal/launch/aside.go`) |

Then the tidy evals and the real-bot tests must score as Codex does. An agent without a run aside can be offered with tidy and follow-ups off, and the dialog says so.

To settle: which first. Try the ones the user has installed and note which rows fail before choosing.

## 9c. Groups across computers

Today a group's bots are all on one computer.

- **One computer owns the group:** its messages, order, lead and limits. Others are reached over the link that hosts have (`internal/hostlink`).
- A bot's seat runs where the bot lives, with that computer's access and account. The owner sends it a turn and gets the answer; it can't raise its access or approve for it.
- Access is compared on the computer of the bot that is asked, by its own record of the one asking.
- Offline: the bot shows as away and its turn goes to the lead, with a line that says so. A turn under way when the link drops isn't given to another, as both would then do it. It is settled when the link is back, or given up after a day.
- Each message has an id made by the owner, so a repeat over the link counts once.
- What a group says is then on every computer with a member. The dialog says so when the first bot of another computer is added.

To settle: what happens to a group when its computer goes for good. Proposed: another computer can take a copy to read, and not go on with it.

## Done when

- 9a: a colleague's mention starts nothing on the computer; the owner's does, and the answer is in the Slack thread.
- 9b: the agent passes the same real-bot journeys, with a restart in the middle.
- 9c: two computers, the link cut at each step of a turn: no message lost, none twice, no work done by two bots.
