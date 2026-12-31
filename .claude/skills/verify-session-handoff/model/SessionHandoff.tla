--------------------------- MODULE SessionHandoff ---------------------------
(***************************************************************************)
(* One live Claude session across pocketd restarts. Claude and pocketd are *)
(* separate actors: Claude outlives pocketd in its holder (ADR 0008) and   *)
(* keeps writing its transcript while no pocketd reads it.                 *)
(*                                                                         *)
(* SKILL.md has the table of the code each action stands for, the          *)
(* assumptions and the bounds.                                             *)
(***************************************************************************)
EXTENDS Integers, Sequences, FiniteSets, TLC

CONSTANTS
  MaxLines,     \* transcript lines per conversation
  MaxRestarts,  \* upgrades, stops, crashes and failed starts, in all
  Hooks,        \* whether Claude's SessionStart hook comes: a set of BOOLEANs to try
  Allow,        \* known findings whose trigger may happen: see SKILL.md
  Mutant        \* "none", or the broken variant of the code to check

Convs == 1..2
Folders == {"start", "other"}
NoPath == <<"none", 0>>
NoMsg == [st |-> "none", conv |-> 0, path |-> NoPath]
NoEntry == [conv |-> 0, path |-> NoPath, read |-> 0]
NoFile == [conv |-> -1, path |-> NoPath, read |-> 0]

VARIABLES
  (* Claude *)
  chat,     \* it runs behind `pocketd pipe`; else in its TUI
  hooks,    \* its SessionStart hook comes; not in an untrusted folder
  cwd, conv, home, lines,
  turn,     \* "idle", "started" (init sent), "writing"
  inits,    \* stream inits the pipe relay holds or is sending
  hookq,    \* SessionStart hooks redialing
  (* pocketd, gone with its process *)
  alive,    \* "up" or "down"
  agent,    \* presence: "none", "listed" (startAgent), "attached", "up" (handedOver)
  hint, entry,          \* the saved agent waiting for its provider: hint.saved, hint.read
  aconv, bound, hooked, \* Agent.conversation, presence.transcript, presence.hooked
  pos, shown, tailed,   \* lines its tail read; lines it skips; presence.tailed
  tl,                   \* the timeline clients see
  heard,                \* the sink has queued an item
  stored,               \* Agent.stored: Restore found its history in the store
  si, hi,               \* the init and the hook being handled
  hold,                 \* "no", "carried" (Carry), "flushed" (handover)
  held,                 \* holdTails has this presence's tail
  carry,                \* what Carry described
  (* on disk *)
  db, dbconv,  \* orchestrator.db: items, and the session row's conversation
  imported,    \* sessions.imported: an item was once written
  sf,          \* terminals.json and sessions.saved
  ho,          \* handoff.json
  (* bookkeeping for the properties *)
  restarts, wiped, newid, lossy

claude == <<chat, hooks, cwd, conv, home, lines, turn, inits, hookq>>
tailv == <<pos, shown, tailed>>
mem == <<agent, hint, entry, aconv, bound, hooked, pos, shown, tailed, tl, heard, stored, si, hi, hold, held, carry>>
disk == <<db, dbconv, imported, sf, ho>>
book == <<restarts, wiped, newid, lossy>>
vars == <<claude, alive, mem, disk, book>>

Exists(p) == p # NoPath /\ home[p[2]] = p[1] /\ lines[p[2]] > 0
Written(p) == IF Exists(p) THEN lines[p[2]] ELSE 0
Find(c) == IF lines[c] > 0 THEN <<home[c], c>> ELSE NoPath
Range(s) == {s[i] : i \in 1..Len(s)}
All(c) == [i \in 1..lines[c] |-> <<c, i>>]
Up == alive = "up"
Live == Up /\ agent # "none"

Init ==
  /\ chat \in BOOLEAN /\ hooks \in Hooks
  /\ chat \/ hooks    \* a TUI with no hook is bound by discover, not modeled
  /\ cwd = "start" /\ conv = 1
  /\ home = [c \in Convs |-> IF c = 1 THEN "start" ELSE "none"]
  /\ lines = [c \in Convs |-> 0]
  /\ turn = "idle" /\ inits = <<>>
  /\ hookq = IF hooks THEN <<[conv |-> 1, path |-> <<"start", 1>>]>> ELSE <<>>
  /\ alive = "up" /\ agent = "up" /\ hint = FALSE /\ entry = NoEntry
  /\ aconv = 0 /\ bound = NoPath /\ hooked = FALSE
  /\ pos = 0 /\ shown = 0 /\ tailed = 0 /\ tl = <<>> /\ heard = FALSE /\ stored = FALSE
  /\ si = NoMsg /\ hi = NoMsg /\ hold = "no" /\ held = FALSE /\ carry = NoFile
  /\ db = <<>> /\ dbconv = 0 /\ imported = FALSE /\ sf = NoEntry /\ ho = NoFile
  /\ restarts = 0 /\ wiped = FALSE /\ newid = FALSE /\ lossy = FALSE

-----------------------------------------------------------------------------
(* Claude *)

\* Claude waits for its SessionStart hook before it takes a prompt.
StartTurn ==
  /\ turn = "idle" /\ hookq = <<>> /\ hi.st = "none"
  /\ lines[conv] < MaxLines
  /\ turn' = "started"
  /\ inits' = IF chat THEN Append(inits, [conv |-> conv, cwd |-> cwd]) ELSE inits
  /\ UNCHANGED <<chat, hooks, cwd, conv, home, lines, hookq, alive, mem, disk, book>>

WriteLine ==
  /\ turn # "idle" /\ lines[conv] < MaxLines
  /\ lines' = [lines EXCEPT ![conv] = @ + 1]
  /\ turn' = "writing"
  /\ UNCHANGED <<chat, hooks, cwd, conv, home, inits, hookq, alive, mem, disk, book>>

EndTurn ==
  /\ turn = "writing" /\ turn' = "idle"
  /\ UNCHANGED <<chat, hooks, cwd, conv, home, lines, inits, hookq, alive, mem, disk, book>>

\* The transcript stays in home[conv]; only what init reports moves.
ChangeFolder ==
  /\ turn = "writing" /\ cwd = "start" /\ cwd' = "other"
  /\ UNCHANGED <<chat, hooks, conv, home, lines, turn, inits, hookq, alive, mem, disk, book>>

\* As Claude Code 2.1.358 does: it goes back to the folder it started in.
ClearConversation ==
  /\ turn = "idle" /\ conv = 1 /\ lines[1] > 0 /\ hookq = <<>> /\ hi.st = "none"
  /\ "clearDuringHandoff" \notin Allow => hold = "no"
  /\ conv' = 2 /\ cwd' = "start" /\ home' = [home EXCEPT ![2] = "start"]
  /\ hookq' = IF hooks THEN Append(hookq, [conv |-> 2, path |-> <<"start", 2>>]) ELSE hookq
  /\ UNCHANGED <<chat, hooks, lines, turn, inits, alive, mem, disk, book>>

-----------------------------------------------------------------------------
(* pocketd while it runs *)

\* daemon.tailWithin, one line under pr.tailing.
TailLine ==
  /\ Live /\ ~held /\ Exists(bound) /\ pos < Written(bound)
  /\ pos' = pos + 1 /\ tailed' = pos + 1
  /\ tl' = IF pos + 1 > shown THEN Append(tl, <<bound[2], pos + 1>>) ELSE tl
  /\ heard' = (heard \/ pos + 1 > shown)
  /\ UNCHANGED <<claude, alive, agent, hint, entry, aconv, bound, hooked, shown, stored, si, hi, hold, held, carry, disk, book>>

\* orch.Sink.run: a batch is the whole queue, in the order heard, in one Tx.
SinkWrites ==
  /\ Up /\ (db # tl \/ dbconv # aconv)
  /\ db' = tl /\ dbconv' = aconv /\ imported' = (imported \/ heard)
  /\ UNCHANGED <<claude, alive, mem, sf, ho, book>>

Entry == IF hint THEN [entry EXCEPT !.read = 0] ELSE [conv |-> aconv, path |-> bound, read |-> 0]

\* state.Writer.save and orchestrator.saved. Snapshot keeps a waiting hint's saved entry.
SaveState ==
  /\ Up /\ sf # Entry /\ sf' = Entry
  /\ UNCHANGED <<claude, alive, mem, db, dbconv, imported, ho, book>>

TakeInit ==
  /\ Live /\ si.st = "none" /\ inits # <<>>
  /\ "messageBeatsAttach" \notin Allow => agent = "up"
  /\ "clearDuringHandoff" \notin Allow => hold = "no" \/ Head(inits).conv = aconv
  /\ si' = [st |-> "bind", conv |-> Head(inits).conv, path |-> <<Head(inits).cwd, Head(inits).conv>>]
  /\ inits' = Tail(inits)
  /\ UNCHANGED <<chat, hooks, cwd, conv, home, lines, turn, hookq, alive, agent, hint, entry, aconv, bound, hooked, tailv, tl, heard, stored, hi, hold, held, carry, disk, book>>

\* bindInit picks the path from what it read under pr.mu.
BindInit ==
  /\ Up /\ si.st = "bind"
  /\ LET fixed == IF Exists(si.path) THEN si.path
                  ELSE IF bound[2] = si.conv /\ Exists(bound) THEN bound
                  ELSE IF Find(si.conv) # NoPath THEN Find(si.conv) ELSE si.path
         path == IF Mutant = "issue1150" THEN si.path ELSE fixed
     IN si' = IF hooked THEN [si EXCEPT !.st = "resume"]
              ELSE [si EXCEPT !.st = "start", !.path = path]
  /\ UNCHANGED <<claude, alive, agent, hint, entry, aconv, bound, hooked, tailv, tl, heard, stored, hi, hold, held, carry, disk, book>>

\* A handoff holds the tail with a line in hand, so stopTail waits until Release or the exec.
TailStuck == held /\ Exists(bound) /\ pos < Written(bound)

\* sessionStart, under pr.mu.
SessionStart(m, isHook) ==
  LET moved == m.path # bound
      same == aconv = m.conv
      moving == hint /\ stored
      clears == (moved /\ same /\ ~moving) \/ (aconv # 0 /\ ~same)
  IN
  /\ moved => ~TailStuck
  /\ tl' = IF clears THEN <<>> ELSE tl
  /\ wiped' = (wiped \/ (clears /\ same /\ tl # <<>>))
  /\ aconv' = m.conv
  /\ hooked' = (hooked \/ isHook)
  /\ IF moved
     THEN /\ bound' = m.path /\ pos' = 0
          /\ shown' = IF same /\ moving THEN Written(m.path) ELSE 0
     ELSE UNCHANGED <<bound, pos, shown>>

StartFromInit ==
  /\ Up /\ si.st = "start" /\ SessionStart(si, FALSE)
  /\ si' = [si EXCEPT !.st = "resume"]
  /\ UNCHANGED <<claude, alive, agent, hint, entry, tailed, heard, stored, hi, hold, held, carry, disk, restarts, newid, lossy>>

\* The hook stays in hookq until it is answered: a socket that drops has it redial.
StartFromHook ==
  /\ Live /\ hi.st = "none" /\ hookq # <<>>
  /\ "messageBeatsAttach" \notin Allow => agent = "up"
  /\ "clearDuringHandoff" \notin Allow => hold = "no"
  /\ "hookOvertakesInit" \notin Allow => si.st # "start"
  /\ SessionStart([conv |-> Head(hookq).conv, path |-> Head(hookq).path], TRUE)
  /\ hi' = [st |-> "resume", conv |-> Head(hookq).conv, path |-> Head(hookq).path]
  /\ UNCHANGED <<claude, alive, agent, hint, entry, tailed, heard, stored, si, hold, held, carry, disk, restarts, newid, lossy>>

\* resumed: a hint whose conversation came back settles.
Resumed(m) == hint' = (hint /\ m.conv # entry.conv)

ResumeFromInit ==
  /\ Up /\ si.st = "resume" /\ Resumed(si) /\ si' = NoMsg
  /\ UNCHANGED <<claude, alive, agent, entry, aconv, bound, hooked, tailv, tl, heard, stored, hi, hold, held, carry, disk, book>>

ResumeFromHook ==
  /\ Up /\ hi.st = "resume" /\ Resumed(hi) /\ hi' = NoMsg /\ hookq' = Tail(hookq)
  /\ UNCHANGED <<chat, hooks, cwd, conv, home, lines, turn, inits, alive, agent, entry, aconv, bound, hooked, tailv, tl, heard, stored, si, hold, held, carry, disk, book>>

-----------------------------------------------------------------------------
(* The next pocketd takes the session over *)

\* startAgent, from the poller: the presence is listed, so its pipe and hooks are served.
StartAgent ==
  /\ Up /\ agent = "none" /\ agent' = "listed"
  /\ UNCHANGED <<claude, alive, hint, entry, aconv, bound, hooked, tailv, tl, heard, stored, si, hi, hold, held, carry, disk, book>>

\* claudeKind.attach. InProjects is false for a transcript that isn't on disk.
Attach ==
  /\ Up /\ agent = "listed" /\ agent' = "attached"
  /\ IF hint /\ Exists(entry.path) /\ bound = NoPath
     THEN /\ bound' = entry.path /\ pos' = 0
          /\ shown' = IF ~stored THEN 0
                       ELSE IF entry.read > 0 /\ Mutant # "readIgnored" THEN entry.read ELSE Written(entry.path)
     ELSE UNCHANGED <<bound, pos, shown>>
  /\ UNCHANGED <<claude, alive, hint, entry, aconv, hooked, tailed, tl, heard, stored, si, hi, hold, held, carry, disk, book>>

\* handedOver, deferred by attach; it runs only for a hint attach saw.
HandedOver ==
  /\ Up /\ agent = "attached" /\ agent' = "up"
  /\ hooked' = (hooked \/ (entry # NoEntry /\ (~chat \/ Mutant = "hookedAlways")))
  /\ hint' = FALSE
  /\ UNCHANGED <<claude, alive, entry, aconv, bound, tailv, tl, heard, stored, si, hi, hold, held, carry, disk, book>>

-----------------------------------------------------------------------------
(* Restarts *)

Ready ==
  /\ "restartAgain" \notin Allow => agent = "up" /\ pos >= shown
  /\ "noConversationYet" \notin Allow => aconv # 0
  /\ "noPromptYet" \notin Allow => aconv = 0 \/ pos > 0

\* Daemon.Carry, from upgrader.run or from serve after SIGTERM.
Carry ==
  /\ Up /\ hold = "no" /\ restarts < MaxRestarts
  /\ Ready
  /\ "clearDuringHandoff" \notin Allow => hookq = <<>> /\ hi.st = "none" /\ (si.st = "none" \/ si.conv = aconv)
  /\ hold' = "carried" /\ held' = (agent # "none")
  /\ carry' = [Entry EXCEPT !.read = IF agent = "none" THEN 0 ELSE tailed]
  /\ UNCHANGED <<claude, alive, agent, hint, entry, aconv, bound, hooked, tailv, tl, heard, stored, si, hi, disk, book>>

\* orchestrator.handover: Sink.Flush. An upgrade wrote handoff.json just before it, a stop writes it just after.
Handover ==
  /\ Up /\ hold = "carried" /\ hold' = "flushed"
  /\ IF Mutant = "noFlush" THEN UNCHANGED <<db, dbconv, imported>>
     ELSE db' = tl /\ dbconv' = aconv /\ imported' = (imported \/ heard)
  /\ ho' = carry
  /\ UNCHANGED <<claude, alive, agent, hint, entry, aconv, bound, hooked, tailv, tl, heard, stored, si, hi, held, carry, sf, book>>

\* upgrader.abort: the write, the dry run or the exec failed, so Release lets the tails go on.
Abort ==
  /\ Up /\ hold # "no" /\ hold' = "no" /\ held' = FALSE /\ carry' = NoFile /\ ho' = NoFile
  /\ UNCHANGED <<claude, alive, agent, hint, entry, aconv, bound, hooked, tailv, tl, heard, stored, si, hi, db, dbconv, imported, sf, book>>

Gone ==
  /\ alive' = "down" /\ restarts' = restarts + 1
  /\ agent' = "none" /\ hint' = FALSE /\ entry' = NoEntry /\ aconv' = 0 /\ bound' = NoPath
  /\ hooked' = FALSE /\ pos' = 0 /\ shown' = 0 /\ tailed' = 0 /\ tl' = <<>> /\ heard' = FALSE /\ stored' = FALSE
  /\ si' = NoMsg /\ hi' = NoMsg /\ hold' = "no" /\ held' = FALSE /\ carry' = NoFile

\* Handling an init takes microseconds, so only one that waits on the held tail dies with pocketd.
Idle == si.st = "none" \/ (si.st = "start" /\ si.path # bound /\ TailStuck)

\* syscall.Exec, or the exit after SIGTERM.
Exec ==
  /\ Up /\ hold = "flushed" /\ Idle /\ Gone
  /\ "clearDuringHandoff" \notin Allow => si.st = "none"
  /\ UNCHANGED <<claude, disk, wiped, newid, lossy>>

\* A crash more than WriteEvery after the last change: the state file is current.
Crash ==
  /\ Up /\ hold = "no" /\ restarts < MaxRestarts /\ sf = Entry /\ Ready /\ Idle /\ Gone /\ lossy' = TRUE
  /\ UNCHANGED <<claude, disk, wiped, newid>>

\* serve reads and removes handoff.json first, then exits on an error before Reattach.
FailedStart ==
  /\ "failedStart" \in Allow
  /\ alive = "down" /\ restarts < MaxRestarts /\ ho # NoFile
  /\ ho' = NoFile /\ restarts' = restarts + 1
  /\ UNCHANGED <<claude, alive, mem, db, dbconv, imported, sf, wiped, newid, lossy>>

\* handedDown, Reattach, expect and Registry.Restore, before the poller runs.
Boot ==
  /\ alive = "down" /\ alive' = "up" /\ ho' = NoFile
  /\ LET saved == IF ho # NoFile THEN ho ELSE sf
         lost == [conv |-> dbconv, path |-> Find(dbconv), read |-> 0]    \* lostEntry
         e == IF saved.conv > 0 THEN saved ELSE IF dbconv > 0 THEN lost ELSE NoEntry
     IN /\ entry' = e /\ hint' = (e # NoEntry) /\ aconv' = e.conv
        /\ tl' = IF e = NoEntry THEN <<>> ELSE db
        /\ stored' = (e # NoEntry /\ imported)
        /\ newid' = (newid \/ e = NoEntry)
  /\ UNCHANGED <<claude, agent, bound, hooked, tailv, heard, si, hi, hold, held, carry, db, dbconv, imported, sf, restarts, wiped, lossy>>

-----------------------------------------------------------------------------
Next ==
  \/ StartTurn \/ WriteLine \/ EndTurn \/ ChangeFolder \/ ClearConversation
  \/ TailLine \/ SinkWrites \/ SaveState
  \/ TakeInit \/ BindInit \/ StartFromInit \/ ResumeFromInit
  \/ StartFromHook \/ ResumeFromHook
  \/ StartAgent \/ Attach \/ HandedOver
  \/ Carry \/ Handover \/ Abort \/ Exec \/ Crash \/ FailedStart \/ Boot

Spec == Init /\ [][Next]_vars

-----------------------------------------------------------------------------
(* The promise *)

\* pocketd has nothing left to take in, and Claude is between turns.
Rest ==
  /\ Up /\ agent = "up" /\ hold = "no" /\ turn = "idle"
  /\ inits = <<>> /\ hookq = <<>> /\ si.st = "none" /\ hi.st = "none"
  /\ pos >= Written(bound)

\* The session comes back as itself, not as a new one.
KeepsItsId == ~lossy => ~newid

\* The timeline is never emptied while Claude is on the same conversation.
NeverWiped == ~wiped

\* No line shows twice.
ShownOnce == Len(tl) = Cardinality(Range(tl))

\* pocketd follows the transcript Claude writes.
FollowsClaude == (Rest /\ lines[conv] > 0) => (aconv = conv /\ bound = <<home[conv], conv>>)

\* Every line Claude wrote shows, once and in order. A crash may lose the gap (ADR 0008).
ShowsEverything == (Rest /\ ~lossy /\ lines[conv] > 0) => tl = All(conv)
=============================================================================
