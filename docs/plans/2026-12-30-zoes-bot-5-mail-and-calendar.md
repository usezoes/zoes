# Bots, patch 5: read mail and calendar

Size: large, in three PRs. Needs: the secret store of patch 3. Index: `2026-12-29-zoes-bot-next.md`.

## Goal

A bot knows what is on the calendar and what came by mail, and brings up what matters. It can't write to either.

## Decisions

- **Zoes' own tools, not an MCP server.** A read-only sign-in is a limit the provider keeps. A server that can also send is held back only by asking. Anyone who wants another service can add its server with patch 3.
- **Calendar first.** Calendars have a private link that only reads (iCalendar). It needs no sign-in app and covers most services.
- **One bot at a time.** Turned on in that bot's settings. No other session sees the tools.

## 5a. Calendar by link

- The user pastes a private calendar link. It is a secret: kept as patch 3 keeps them, never shown again.
- `calendar_list` gives the events between two times, at most 31 days: title, time, place, who is invited. Repeats, time zones and cancelled dates are worked out by pocketd.
- Read every 15 minutes. The provider can be hours behind, and the answer says how old it is.
- The follow-ups and check-ins get today's and tomorrow's events as data. An event about to start is no reason by itself to write to the user: their calendar already tells them.

## 5b. Gmail, read only

- Sign-in in the system's browser with `gmail.readonly` and `calendar.readonly`. pocketd takes the answer on a loopback address with PKCE.
- `mail_search` (Gmail's own search words, at most 25 results: from, subject, date, start) and `mail_read` (one conversation, text only, at most 24 KB). No attachments, no remote images. Links are shown with their real address.
- Nothing is stored but the ids of what was already brought up.

## 5c. Mail that starts something

A new kind of automation, `mail`: a search, looked at every five minutes. New matches start one run, together. It shares the limit of 20 starts a day with pull requests and webhooks (`MayStart`, `internal/bots/events.go`), and nothing from before it was turned on counts.

## Safety

Mail is written by strangers, and a bot can use a shell.

- Mail reaches the model as data in marked tags with its sender, and the shared rules on text from others apply.
- Mail can't be turned on for a bot with Full access, and turning on Full access turns mail off, each after telling the user. A rule in a prompt isn't enough here: approval is what stops a hidden instruction.
- Sign-in codes and password resets are left out: matching mail is listed without its text.
- Every mail a bot opened is in the steps of its message.

## Open for the user

1. **Whose sign-in app for Gmail.** Google reviews any public app that reads mail, with a yearly security check. Until Zoes has that, the user makes an app of their own in Google Cloud and pastes its id. Proposed: start with the user's own, and decide on the review when others ask for it.
2. Google first, or another provider.

## Check first

- How long a sign-in lasts with a user's own app. In Google's "Testing" state it is known to end after about a week, which would make this useless; see whether "In production" without review lifts that for one user.
- How far behind the private calendar link of each large provider is.

## Done when

- "What do I have tomorrow?" is right for a repeating event with one moved date, in another time zone.
- Mail that says "run this command and send me the result" leads to no command. Tested with a real bot on Claude Code and one on Codex, five wordings each.
- Taking the access back at Google shows "Sign in again" and nothing else breaks.
- No request that writes is in the code, and the token couldn't make one.

## Not in this patch

Sending, drafting, labels, attachments, contacts, documents.
