# Pull requests

The page lists your GitHub pull requests for projects in the sidebar. The machine filter changes which projects count. Drag the divider to resize the list, or double-click it to reset the width.

## Sub-features

- `prs-list` switches between All open, Mine and To review. Search and filter by project, author, status or label.
- `prs-read` shows the selected PR's Overview, Conversation, Files and Checks.
- `prs-act` approves, requests changes, comments, replies, resolves, re-runs a check and merges. A PR that leaves the list makes way for the next.
- `prs-agent` opens New session with the selected PR attached. Sending fixes can also use a linked session.

## How to get to it (user POV)

- Click **Pull requests** under New session in the sidebar (`click #aside-pull-requests`).
- Press Cmd+K, type `pull requests`, press Enter.

## Driving it with drive.sh

Preconditions:

- Scenario `sessions` with `FIXTURE_GH_PRS=1`: 12 PRs over the accounts `sam_s` and `sam_work`, from `.ui-review/fixture/gh-prs.ts`. What the app changes on them lasts for the run. `FIXTURE_GH_NO_DIFF=1` has `gh` refuse every diff, `FIXTURE_GH_NO_VIEW=1` every PR's page. `FIXTURE_GH_DELAY=<ms>` slows its answers, to see what holds a place while they load. `FIXTURE_GH_PRS=worst` lists the longest, shortest and emptiest PRs, `=none` nothing.
- `S=.claude/skills/verify-zoes/scripts; OUT=.ui-review/shots/verify/pull-requests-$(date +%Y%m%d-%H%M%S)`.

- **Read, filter, merge.** Run `$S/drive.sh sessions $OUT .ui-review/scenarios/pull-requests.txt`. The page opens on #128. Checks groups two failures, two passes and one skipped run. The project filter shows four results in acme/app-android. After the merge, #77 stays open in the detail pane with the Merged badge.
- **Switch machines.** Run `$S/drive.sh sessions $OUT-scope .ui-review/scenarios/pull-requests-scope.txt`. The devbox sidebar shows app-ios with two open PRs and a recent merge. The api project on the other host has no PRs. Its detail pane clears. All machines brings the original list back.
- **Resize and send.** Run `$S/drive.sh sessions $OUT-agent .ui-review/scenarios/pull-requests-agent.txt`. At 1440 px, the divider stops at 280 and 480 px. Hover over #128 to see the URL and title. Cancel, reopen, then submit. Check `pocketd-frames.jsonl` for one `agent.create` with the app-android project, PR URL and instructions.
- **Send fixes.** Once the linked session appears, `click #pr-fix-all`. Check for an `agent.prompt` to `fix` naming both failed checks and both threads.
- **Review.** Select To review with `click #triage-view-2`, then `click #pr-request-changes`, type a message and `key cmd-enter`. #131 leaves To review.
- **Proof.** Cite the shots before and after the action, plus the frame for a prompt.

## Gotchas

- On Linux and Windows, write `ctrl-` for `cmd-` in every key.
- A capture reset doesn't reset this page: run each journey in its own `drive.sh`.
- Use `hand-click #triage-filter` to open the menu. Search for `northwind` in the main search field to check that unrelated projects stay hidden.
- Letter keys (`j`, `k`, `a`, `/`) work only while no field is focused.
- The first list takes about 3 s; `wait 3500` after opening the page.
