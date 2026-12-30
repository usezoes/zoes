# Bots, patch 9: Slack and more agents

Size: large. Two PRs with nothing in common but their place at the end. Index: `2026-12-29-zoes-bot-next.md`. Each gets a plan of its own before code; this is what those plans must settle.

## 9a. Slack

Follows OpenBot, as patch 4 does. Needs: patch 4, whose orchestrator, conversations, queue, buttons and `chat_` tools it uses, and patch 3 for the token.

- **One Zoes app for every workspace.** The user presses **Connect in Slack** and allows it. The app's client secret and signing secret are only in Zoes Cloud. The workspace's token is sealed to the computer and kept there as patch 3 keeps secrets.
- Slack sends events to the cloud, which checks Slack's signature and passes them on over the connection of patch 7. The computer writes to Slack itself.
- One bot named "Slack" takes every new conversation of every connected workspace and asks the bot that fits, as in patch 4.
- **Who may ask: anyone who can post in the workspace**, guests and people of connected workspaces too. They work with the orchestrator's access on the user's computer. The dialog says so and names the access.
- The app joins every public channel, so a mention works with no invitation. A private channel needs one.
- A mention or a direct message starts a conversation in a Slack thread, and replies there need no mention. The bot reads that thread, and more of the channel with `chat_history`. All of it is information.
- Only the person who wrote the request can approve or stop it, in the thread. Zoes can always answer.
- When the computer is off, a message for Zoes gets 503 and Slack tries again twice within about five minutes. Then it is lost. Everything else gets 200, or Slack turns off events for the whole app.
- A workspace answers to one computer. Removing the app in Slack ends the link, also when the computer is off.

To settle: Slack's review of the app, and what it limits until then (OpenBot reads a thread once a minute, 15 messages). Whether approvals in channels are on from the start, as decided for groups in patch 4. Whether joining every public channel is asked first.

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

## Groups stay on one computer

As in OpenBot, a group belongs to one computer and all its bots live there. Another computer of the user can open it and write in it, as it does with that computer's sessions. Bots of several computers in one group are not planned.

## Done when

- 9a: a colleague's mention is answered in its thread once, with no more than the orchestrator's access, and the colleague can't approve what the owner asked for.
- 9a: another account can't connect the same workspace, and no secret of the app reaches a computer.
- 9b: the agent passes the same real-bot journeys, with a restart in the middle.
