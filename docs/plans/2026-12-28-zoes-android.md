# Zoes for Android

The first Android app: the part of the iPhone app that needs no new pocketd verb and no Google account. Its shape is [ADR 0009](../adr/0009-native-android-app.md).

## What ships, and what waits

Every screen that ships follows the iPhone one: layout, text, transitions and animations.

| Area | Ships | Waits |
|---|---|---|
| Pairing | Onboarding, in-app QR scanner, pairing link pasted or opened, the confirm step, every refusal's own message | Cloud sign-in |
| Connection | Connect, redial with backoff, redial on foreground, removed device, version too old on either side | |
| Home | Machine switcher, sessions by status or project, search, project filter, change counts, sessions on their way, swipe to close, pull to refresh | All machines at once, worktree list and its rename and delete, automations |
| Chat | Streaming markdown with code and tables, steps, sub-agents and their map, turn details, todos, plans, notices, errors, queue and steer, goal, background work, context meter, links to files and the branch's pull request | Changes of one turn, images in replies, `/btw`, Send now, Edit from here, HTML preview, simulator |
| Composer | Photos and files, `/` commands, `@` files, model, effort, access, expand | Camera, paste an image, MCP mentions |
| Asks | Allow, the ask's own options, Deny with a message, AskUserQuestion | |
| New session | Project or Thread, checkout, new worktree with its branch, agent, model, effort, access, images | Accounts |
| Changes | Stage, discard, commit, amend, push, pull, diffs, history, compare, ask about lines | |
| Files | Tree, go to file, code with find, images, SVG, markdown, ask about lines, share | HTML preview |
| Pull request | Create, checks, reviewers, merge, comments with reply and resolve, send to a session, a project's list | Delete the worktree after merging |
| Settings | Paired machines and their page, forget, pair another, appearance, version | Notifications |
| Elsewhere | | Terminal, push notifications, widgets, tablet layout |

## Done when

Each line is a step of the emulator journey against a pocketd built from the tree, with the fake claude of `packages/pocketd/e2e/fakeclaude`:

1. An unpaired app opens on pairing.
2. Pasted text with no pairing link in it is refused, and says so.
3. A link with a code the machine never made is refused with "This code doesn't match".
4. The machine's own pairing link shows "Pair with <machine>?" and pairs; Home shows the machine connected and no sessions.
5. New session starts a session in a project's checkout with a first message, and opens its chat with the reply.
6. A prompt sent from the chat shows at once and is answered.
7. A command that needs approval shows the ask with the command; Allow once runs it and the reply follows.
8. Deny refuses it, and the ask goes.
9. Home lists the session under Recent.
10. With the machine stopped, Home says it is reconnecting; with it back, the app reconnects by itself.
11. Dark appearance follows the system.
12. Settings lists the machine with its state.
13. A phone removed on the machine is told so and offered to pair again.

And: `./gradlew test :app:assembleDebug` passes with warnings as errors, and CI runs it on every PR that touches `packages/android` or pocketd's golden frames.
