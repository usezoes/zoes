---
name: verify-session-handoff
description: Check with a TLA+ model that a Claude session keeps its id and its whole conversation when pocketd upgrades, restarts or crashes. Use before you finish a change to pocketd's upgrade, handoff.json, Reattach or restore, transcript binding or tailing (bindInit, sessionStart, tail, hooked, tailed), or the timeline sink, and when a chat lost, repeated or stopped showing messages after an upgrade.
---

# Verify the session handoff

**Promise:** after pocketd restarts, each Claude session comes back under its own id and shows every line Claude wrote, once and in order.

**Harm when it breaks:** the user's chat goes blank, repeats itself, or stops updating while Claude keeps working. The store loses the lines too, so another restart doesn't bring them back. [#1150](https://github.com/usezoes/zoes/issues/1150) was one such break.

The bugs here are about order: Claude outlives pocketd (ADR 0008), so its lines, `init`s and hooks land between any two steps of the handoff. TLC, the TLA+ model checker, tries every order within the bounds. Go has no verifier that does this on the code itself, so the model in `model/SessionHandoff.tla` stands for the code, and the coverage table below ties the two together.

`model/covered.txt` holds a hash of each covered file, function and type as the model last described it. CI runs the check in the `go` job on every PR that touches pocketd, and fails until the two agree.

Last compared by hand at commit `2de95dcf4`.

## Does my change touch it?

Yes, if the check prints one of these:

- `CHANGED`: a file, function or type in [Coverage](#coverage) differs from `covered.txt`, or a row in this file was added or removed.
- `UNLISTED`: a function elsewhere in pocketd seems to write a session's conversation, read offset, stored lines or `handoff.json`, and this file doesn't list it. The script finds these by pattern (`session_writes`), so extend the pattern when you add another way to write them.

It can't see a change in a function outside the covered files that a covered one calls. When you change how a session is saved, restored or followed in such a place, add that function to Coverage.

## Run it

```sh
.claude/skills/verify-session-handoff/scripts/check.sh             # every case, about 40 s
.claude/skills/verify-session-handoff/scripts/check.sh noPromptYet # one case, with its steps
.claude/skills/verify-session-handoff/scripts/check.sh --accept    # every case, then record the covered code
```

It needs Java 11 or later. The first run downloads TLC 1.7.4 and checks its SHA-256.

| Exit | Meaning |
|---|---|
| 0 | Every case came out as expected, and the model describes the covered code |
| 1 | A case differs: its line says `UNEXPECTED`, with the steps below it. Covered code may have changed too, so look for `CHANGED` and `UNLISTED` lines |
| 2 | It couldn't run |
| 3 | The cases are as expected, but nobody has compared the code marked `CHANGED` or `UNLISTED` with the model. **This is not a pass**: go to [When covered code changed](#when-covered-code-changed) |

The script doesn't build or test the Go code; do that as well.

There are three kinds of case:

- `promise` must pass. It holds the promise in every order that avoids the known findings.
- Each known finding must fail. The model allows that one trigger, and the code of today breaks.
- Each `mutant-*` must fail. It is the code with one guard broken, and shows that the check can catch that.

The rules are `KeepsItsId`, `NeverWiped`, `ShownOnce`, `FollowsClaude` and `ShowsEverything`, each with its meaning at the end of the model. Read each result with the pstack `/statechart` skill, on the spec and config in the case's folder under the `TLC output` path that the script prints. Without that skill, `check.sh <case>` prints the same steps by action name.

## When covered code changed

For `UNLISTED` code, first add it to [Coverage](#coverage) beside its action, or to [Outside the model](#outside-the-model) with the reason that it can't break the promise.

1. Read each `CHANGED` diff beside the model action in [Coverage](#coverage). Does the action still do what the function does, in the same indivisible steps? A step is indivisible only if the code holds one lock, or runs one transaction, throughout.
2. If the change has no effect on the action, go to step 5.
3. Otherwise change the action to match the code, before you rerun. Don't shape it by what passes.
4. Rerun, and judge each failure of `promise`:
   - Walk its steps through the real code. If one can't happen, the model is wrong: fix the model.
   - If every step can happen, it is a bug in the change. Fix the code, not the rule. Prove it with a test. The one for #1150 shows how to upgrade under a fake Claude; from `packages/pocketd`, it takes about 45 s:
     ```sh
     go test ./e2e -run '^TestAnUpgradedChatWhoseClaudeChangedFolderKeepsItsTimeline$' -count=1
     ```
     For a narrow window, call `Carry` then `expect`, as `internal/daemon/handoff_test.go` does.
   - One bug can fail other cases too, each on whichever rule it reaches first. Settle `promise` before you read those.
5. Once the model describes the code at your commit and the cases come out as expected, run `check.sh --accept` and commit `covered.txt` with the change. Say in the PR what you compared. Never accept only to silence `CHANGED`: the script can't tell whether you compared anything.

**The change makes the code do what a `Mutant` branch does:** it brings that bug back. Run the mutant's case for the steps; you don't need to edit the model.

**You are reviewing someone else's change:** edit the model only in a copy, report the steps, and leave `covered.txt` alone.

**You fixed a known finding:** its case now reports `UNEXPECTED ... got pass` once the model has your fix. Delete its guard from the model, its line from `check.sh` and its row below, so that `promise` covers it from then on. Add a `Mutant` that undoes the fix, and see it fail.

**The promise changed on purpose:** change the rule, and cite the ADR or issue that says so.

## Known findings

Open in the code that `covered.txt` records. All were replayed on the real Go code. "Forced" means that the window is microseconds wide, and the replay put a sleep in it.

| Case | What happens | Replay |
|---|---|---|
| `noPromptYet` | The user opens Claude in a terminal and sends nothing. pocketd restarts. Claude makes its transcript only at the first prompt, so `attach` finds no file to follow, then `handedOver` sets `hooked`, which stops `discover`. Nothing they send from then on shows, until a `/clear`. Chats recover, through `bindInit`. | e2e |
| `clearDuringHandoff` | The user runs `/clear` in a terminal Claude after `Carry` and before the exec, which waits for the dry run. The old pocketd takes the hook, but `handoff.json` names the old conversation. The new one never appears. | e2e, with a slow dry run |
| `restartAgain` | pocketd restarts again while it is still reading the transcript back. `Carry` hands down `tailed`, which is how far the re-read got, not what is shown. The lines after it show twice. | daemon test |
| `failedStart` | The new pocketd reads and deletes `handoff.json`, then fails to start, as when `pocketd.db` won't open. The next start has no read offset, so what Claude wrote in between never shows. | e2e |
| `noConversationYet` | A Claude whose `SessionStart` hook doesn't come, as in an untrusted folder, has had no prompt when pocketd restarts. It comes back as a new session under a new id. | e2e |
| `messageBeatsAttach` | An `init` or a hook is handled between `startAgent` listing the presence and `attach`. `sessionStart` skips to the end of the file instead of to `hint.read`, so what Claude wrote during the restart never shows. | e2e, forced |
| `hookOvertakesInit` | A `/clear` hook lands between `bindInit` reading `hooked` and `sessionStart` taking the lock again. The old `init` then binds the old conversation back, and `hooked` keeps later `init`s out. | daemon test, forced |

One more finding is outside the model, which takes `Carry` as one step. **`/clear` during `Carry` deadlocks pocketd**, so the upgrade or the stop never finishes. `holdTails` holds a tail that has a line to add. Before `Snapshot` reaches that session, `sessionStart` takes `pr.mu` and waits for the tail to stop. `Snapshot` then waits for `pr.mu`, and nothing calls `Release`. A daemon test shows it when it runs the hook between the two calls.

The fake Claude in `e2e/fakeclaude` makes its transcript when it starts, and the real one at the first prompt. An e2e test for `noPromptYet` needs the fake one to wait too.

## Coverage

Paths are under `packages/pocketd`. Any change in these files counts, except to comment lines: `cmd/pocketd/upgrade.go`, `internal/daemon/claude.go`, `internal/daemon/handoff.go`, `internal/daemon/presence.go`, `internal/daemon/restore.go`, `internal/daemon/stream.go`, `internal/handoff/handoff.go`, `internal/orch/sink.go`, `internal/state/writer.go`. The table says which code each model action stands for.

| Model | Code |
|---|---|
| `Carry` | `internal/daemon/handoff.go:Carry`, `internal/daemon/handoff.go:holdTails`, `internal/daemon/handoff.go:carried`, `cmd/pocketd/upgrade.go:run` |
| `Handover` | `cmd/pocketd/orchestrator.go:handover`, `internal/orch/sink.go:Flush`, `internal/handoff/handoff.go:Write`, `internal/handoff/handoff.go:File`, `internal/handoff/handoff.go:Terminal`, `internal/handoff/handoff.go:Agent` |
| `Abort` | `cmd/pocketd/upgrade.go:abort`, `internal/daemon/handoff.go:Release` |
| `Boot`, `FailedStart` | `cmd/pocketd/serve.go:handedDown`, `cmd/pocketd/orchestrator.go:restoring`, `cmd/pocketd/orchestrator.go:lastIn`, `internal/handoff/handoff.go:Read`, `internal/daemon/handoff.go:Reattach`, `internal/daemon/handoff.go:lostEntry`, `internal/daemon/restore.go:expect`, `internal/agent/agent.go:Restore`, `internal/orch/saved.go:Restorable`, `internal/timeline/timeline.go:Load`, `internal/timeline/timeline.go:Continue`, `internal/orch/sink.go:History`, `cmd/pocketd/orchestrator.go:closeAbsent`, `internal/orch/saved.go:CloseAbsent` |
| `StartAgent` | `internal/daemon/presence.go:startAgent`, `internal/daemon/restore.go:adopt` |
| `Attach`, `HandedOver` | `internal/daemon/presence.go:attach`, `internal/daemon/claude.go:attach`, `internal/daemon/handoff.go:handedOver`, `internal/claude/projects.go:InProjects` |
| `TakeInit`, `BindInit` | `internal/daemon/stream.go:streamLine`, `internal/daemon/stream.go:bindInit`, `internal/claude/projects.go:Transcript`, `internal/claude/projects.go:FindTranscript` |
| `StartFromInit`, `StartFromHook` | `internal/daemon/claude.go:sessionStart`, `internal/daemon/daemon.go:Hook`, `internal/agent/agent.go:SetConversation`, `internal/agent/agent.go:ClearTimeline`, `internal/timeline/timeline.go:Clear`, `internal/timeline/timeline.go:StartEpoch` |
| `ResumeFromInit`, `ResumeFromHook` | `internal/daemon/restore.go:resumed`, `internal/daemon/restore.go:finish` |
| `TailLine` | `internal/daemon/claude.go:tailWithin`, `internal/claude/transcript.go:Tail`, `internal/claude/transcript.go:tailFrom`, `internal/agent/agent.go:Record`, `internal/agent/agent.go:record` |
| `SinkWrites` | `internal/orch/sink.go:run`, `internal/orch/sink.go:putSummary`, `internal/orch/sink.go:putItem` |
| `SaveState` | `internal/daemon/restore.go:Snapshot`, `internal/daemon/presence.go:save`, `internal/state/writer.go:save`, `cmd/pocketd/orchestrator.go:saved`, `internal/orch/saved.go:SetRestorable`, `internal/state/state.go:Terminal` |

For `cmd/pocketd/serve.go:serve`, the check compares only its shutdown and the lines that call a handoff step, in order: read `handoff.json` before `pocketd.db` opens, `Reattach` before `Restore` and `Watch`, and on SIGTERM `Freeze`, `Carry`, `handover`, then `handoff.Write`.

## Outside the model

`session_writes` also matches these. A later change in one doesn't fail the check.

| Code | Why it is left out |
|---|---|
| `internal/daemon/codex.go:bind`, `internal/daemon/codex_chat.go:chatCodex`, `internal/daemon/pipe_wire.go:Loaded`, `internal/daemon/pipe_wire.go:Bound`, `internal/daemon/pi_chat.go:attach` | Codex, ACP and Pi sessions |
| `internal/agent/context.go:ChangeProvider` | The user moves the session to another agent |
| `internal/orch/checkpoints.go:CutItems`, `internal/agent/agent.go:CutTimeline`, `internal/rewind/rewind.go:Rewind` | Rewinds |
| `internal/orch/engine.go:apply`, `internal/orch/engine.go:session` | Record a session's parent, archiving and first row, not its conversation or lines |
| `internal/orch/saved.go:Import` | The JSON import |
| `internal/orch/store.go:Prune` | Deletes sessions closed long ago |
| `internal/orch/store.go:Unbot`, `internal/orch/store.go:UnbotSession` | Write only which bot a closed session was for |
| `cmd/pocketd/handoff.go:handoffCheck` | The dry run only reads |
| `internal/claude/transcript.go:MapLine` | Its `hooked` is another field: a Stop hook kept Claude going |

## Scope

**Bounds:** one Claude session, as a chat and as a terminal, with and without its hook; two conversations (one `/clear`) of up to two lines each; one `cd`; up to two restarts, each an upgrade, a stop, a crash or a failed start.

**Assumed:**

- pocketd is back before a hook gives up redialing (`hookRetry`, 3 s), and `Flush` finishes inside its 5 s.
- Each write of the sink to `pocketd.db` succeeds. `Sink.run` drops a batch that fails, but `tailed` has moved past its lines, so a restart then doesn't bring them back.
- A session has one transcript on disk. A stale copy in a folder Claude changes into would be followed instead.
- `/clear` puts Claude back in the folder it started in. Seen in the terminal UI of Claude Code 2.1.358, not checked for a chat.
- A crash comes more than `WriteEvery` (1 s) after the session last changed.
- `Carry` is one step, though it holds no lock across the sessions it reads.
- Nothing kills pocketd between the write of `handoff.json` and the exec, about as long as the new binary's dry run takes.
- After a crash there is no `handoff.json`, and lines written while pocketd was down may be missing. ADR 0008 accepts that, so `KeepsItsId` and `ShowsEverything` don't apply then. The other rules do.

**Left out:** Codex, ACP and Pi sessions; `discover`, which follows a terminal Claude with no hook; sleep and wake; account switches, rewinds and forks; sub-agents' transcripts; status, titles, pins and access; SQL migrations and the JSON import; the holder's screen replay; Windows; what the clients draw. A pass says nothing about these.
