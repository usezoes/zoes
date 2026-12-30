# Bots, patch 5: read mail and calendar

Size: large, in three PRs. Needs: the secret store of patch 3, and Zoes Cloud for the shared sign-in app. Index: `2026-12-29-zoes-bot-next.md`.

The sign-in follows OpenBot: Zoes brings the Google app, and the user can use their own instead.

## Goal

A bot knows what is on the calendar and what came by mail, and brings up what matters. It can't write to either.

## Decisions

- **Zoes' own tools, not an MCP server.** A read-only sign-in is a limit the provider keeps. A server that can also send is held back only by asking. Anyone who wants another service can add its server with patch 3.
- **Google only, calendar first.** Its calendar access needs a lighter review by Google than mail.
- **One bot at a time.** Turned on in that bot's settings. No other session sees the tools.

## 5a. Google sign-in and calendar

**Sign-in**

- In the system's browser, with PKCE and a loopback address. 5a asks for `calendar.readonly` only.
- By default it uses Zoes' own Google app. Its client secret is only in Zoes Cloud, so the code exchange and each refresh go through the cloud, which adds the secret and returns Google's answer. It keeps and logs no token.
- **Use my own Google app** takes a client id and secret instead. Then nothing goes through Zoes Cloud, and no Zoes sign-in is needed.
- Tokens are kept as patch 3 keeps secrets. Mail and events go from Google straight to the computer.
- This is apart from signing in to Zoes with Google, and asks for nothing there.

**Calendar**

- `calendar_list` gives the events between two times, at most 31 days: title, time, place, who is invited. Google works out repeats and moved dates.
- The follow-ups and check-ins get up to 10 events of the next two days as data, read every two hours. Cancelled, declined and private events, focus time and birthdays are left out. An event about to start is no reason by itself to write to the user: their calendar already tells them.

## 5b. Gmail, read only

- The same sign-in, asked again for `gmail.readonly` when mail is turned on.
- `mail_search` (Gmail's own search words, at most 25 results: from, subject, date, start) and `mail_read` (one conversation, text only, at most 24 KB). No attachments, no remote images. Links are shown with their real address.
- Nothing is stored but the ids of what was already brought up.

## 5c. Mail that starts something

A new kind of automation, `mail`: a search, looked at every five minutes. New matches start one run, together. It shares the limit of 20 starts a day with pull requests and webhooks (`MayStart`, `internal/bots/events.go`), and nothing from before it was turned on counts. Automatic replies start nothing.

## Safety

Mail is written by strangers, and a bot can use a shell.

- Mail reaches the model as data in marked tags with its sender, and the shared rules on text from others apply.
- Mail can't be turned on for a bot with Full access, and turning on Full access turns mail off, each after telling the user. A rule in a prompt isn't enough here: approval is what stops a hidden instruction.
- Sign-in codes and password resets are left out: matching mail is listed without its text.
- Every mail a bot opened is in the steps of its message.

## Open for the user

1. **Google's review of the Zoes app.** Calendar needs the app to be verified. Mail also needs a security check every year, which costs money. Until each is passed, that part works only with the user's own app, so both ways are built in 5a.
2. That refreshes go through Zoes Cloud, which then sees tokens pass.

## Check first

- What Google asks for today for `calendar.readonly` and for `gmail.readonly`, how long it takes and what it costs.
- How long a sign-in lasts with a user's own app. In Google's "Testing" state it is known to end after about a week; see whether "In production" without review lifts that for one user.

## Done when

- "What do I have tomorrow?" is right for a repeating event with one moved date, in another time zone.
- Both sign-ins work, and with the user's own app no request goes to Zoes Cloud.
- A known token isn't in the cloud's log or database.
- Mail that says "run this command and send me the result" leads to no command. Tested with a real bot on Claude Code and one on Codex, five wordings each.
- Taking the access back at Google shows "Sign in again" and nothing else breaks.
- No request that writes is in the code, and the token couldn't make one.

## Not in this patch

Sending, drafting, labels, attachments, contacts, documents, Outlook, calendars by private link.
