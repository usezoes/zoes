---
name: zoes
description: Run and follow coding agent sessions (Claude Code, Codex and the other agents it runs) in Zoes, the user's desktop app for coding agents, with the `zoes` command. Use when the user asks to start a session in Zoes, manage tickets on its Board, change its settings, hand work to another agent there, send a session a prompt, check on sessions, or read what one replied.
---

# zoes

`zoes` acts as the user on this Mac. Every session it starts shows in the Zoes app like one the user opened. Zoes was called Anywhere, and `anywhere` is the same command: if `zoes` is not found, run each command below as `anywhere`.

## Commands

```sh
zoes project list [--json]
zoes session list [--json]
zoes session create [--project <name|path>] [--worktree <name> | --new-worktree [<name>] [--base <branch>]] [--provider <agent>] [--access settings|ask|edits|auto|full] [--prompt <text>]
zoes session prompt <id> <text|->
zoes session wait [--timeout 30m] <id>
zoes session read [--limit 200] [--json] <id>
zoes session close <id>
zoes ticket create [--project <name|path>] [--provider <agent>] [--model <model>] [--effort <level>] [--base <branch>] [--title <text>] [--start] <prompt|->
zoes ticket list [--json]
zoes ticket read [--json] <id>
zoes ticket update [--title <text>] [--provider <agent>] [--model <model>] [--effort <level>] [--base <branch>] [--prompt <text|->] <id>
zoes ticket delete <id>
zoes setting list [--json] [<word>...]
zoes setting get [--json] <key>
zoes setting set <key> <value>
zoes setting reset <key>
```

`<agent>` is `claude` when left out; `zoes` run with no arguments lists the others it can start. `create` prints the session's id. Without `--project` it takes the project holding the current folder. Without a worktree flag it runs in the project's main worktree, the same folder the user works in. `--new-worktree` makes a worktree from the default branch (`main`), or from `--base`; without a name, Zoes names it from the prompt, as the app does. `prompt <id> -` reads the text from stdin.

## Hand over a task

```sh
id=$(zoes session create --new-worktree --prompt "Fix the login redirect")
zoes session wait "$id"
zoes session read "$id"
```

`create --prompt` and `prompt` return once the turn has started, so `wait` right after them waits for that turn.

`wait` prints one word and exits with its code:

| Exit | Word | What to do |
|---|---|---|
| 0 | `done` | `read` the reply |
| 1 | | The command failed; stderr says why. If the connection dropped, run `wait` again |
| 2 | | Fix the command line |
| 3 | `failed` | `read` the reply, tell the user |
| 4 | `needsYou` | The agent is waiting on the user. Tell them, then run `wait` again |
| 5 | `timeout` | The agent is still working. Run `wait` again or tell the user |
| 6 | `closed` | The session is gone |

## Put work on the Board

```sh
zoes ticket create --project api "Fix the login redirect"
zoes ticket create --start --title "Login redirect" - < notes.md
```

A ticket waits in To do until the user starts it. `--start` queues it instead, and it starts in its own worktree when the Board has a free slot. The prompt's first line is the title unless you pass `--title`. Without `--project` it takes the project holding the current folder. `ticket create` prints the ticket's id.

```sh
id=$(zoes ticket create "Fix the login redirect")
zoes ticket read "$id"
zoes ticket update --title "Login redirect" --prompt - "$id" < notes.md
zoes ticket delete "$id"
```

`update` changes only the flags you pass, and only until the ticket starts. `delete` refuses a ticket with a live session.

Use a ticket for work the user will pick up or follow on the Board. Use a session when you need the reply yourself.

Inside a Zoes chat, search `ticket` with `tool_search`. For a batch, list tickets in the requested project and pass each `nextAfter` back as `after` until it disappears. Keep the same `project` or `allProjects` when applying a batch. Use `allProjects` only if asked. Give `numbers` to `zoes_ticket_save` to change priority, agent or labels together, or to `zoes_ticket_set` to move tickets. Report any skips. Use `start` only when asked to run work.

## Change a setting

```sh
zoes setting list terminal font
zoes setting get --json terminal-size
zoes setting set terminal-size 14
zoes setting reset terminal-size
```

`list` prints each setting's key, value and name; words narrow it to the settings that hold all of them. `get --json` shows the default and the values a setting takes. A value out of range is refused, not rounded. The Zoes app on this computer must be open.

Inside a Zoes chat, search `setting` with `tool_search`. A setting marked `userOnly` decides what agents may do, which programs run or what leaves the machine: tell the user the command, and don't look for another way to change it.

## Rules

- Use `--new-worktree` when sessions run side by side, or when the user may be working in the main worktree.
- Leave `--access` out unless the user asks for a level. Pass `full` only when they ask for it by name.
- Leave `--start` out unless the user asks for the work to start.
- Don't delete a ticket unless the user asks.
- Change a setting only when the user asks for it.
- Permission prompts are the user's. Never try to answer one.
- Don't close a session you didn't create unless the user asks.
- If `zoes` says a process inside a Zoes terminal can only read sessions, you are running inside Zoes. Don't retry. If you have Zoes's `tool_search` tool, search `ticket` for the Board, `thread` for sessions or `setting` for settings. Otherwise tell the user.
