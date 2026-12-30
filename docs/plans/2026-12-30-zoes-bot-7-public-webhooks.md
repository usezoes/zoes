# Bots, patch 7: webhooks from the internet

Size: large. Needs: a Zoes Cloud sign-in on the computer, and the secret store of patch 3. Patches 4 and 9a use its connection, so it comes before them. Index: `2026-12-29-zoes-bot-next.md`.

The signatures and answers follow OpenBot: a format of our own, the Standard Webhooks format, and an address with a secret for services that can't sign.

## Goal

A service such as an error tracker can start a bot, with no tunnel to set up.

## Today

- A webhook automation listens on pocketd's loopback port at `/hooks/<id>/<token>` (`hooks`, `cmd/pocketd/orchestrator.go`). With a secret it wants `X-Anywhere-Signature`, a header only Zoes knows.
- Zoes Cloud (`packages/cloud`) knows an account's computers and their addresses. It has no connection down to a pocketd: no WebSocket and no Durable Object. This is the main part of the work.

## Shape

    service --POST--> hooks.zoes.app/<route> --> Durable Object of the computer --WebSocket--> pocketd --> bot

`hooks.zoes.app` is a proposed name; nothing answers there today.

- pocketd opens the connection outwards, signed in as the device, while something needs it: a public webhook here, a linked chat in patches 4 and 9a. It waits longer after each failure, as `cloud.Reporter` does.
- `<route>` is a random id. It finds the computer and is no secret: a call also has to be signed, or carry the secret.
- pocketd makes the secret and checks every call. The cloud never has a signing secret. It passes on the exact body and a short list of headers.
- pocketd checks the signature, the automation and the day's limit, then answers. The service gets pocketd's answer.

## Signatures

| Format | How | For |
|---|---|---|
| Zoes | `X-Zoes-Timestamp`, `X-Zoes-Delivery-Id`, and `X-Zoes-Signature`: `sha256=` and the HMAC of `<timestamp>.<id>.<body>` | Scripts and the user's own services |
| Standard Webhooks | `webhook-id`, `webhook-timestamp`, `webhook-signature`, also with the `svix-` prefix | Svix, Clerk, Resend, Composio |
| Notion | `X-Notion-Signature`, after a check that is open for five minutes | Notion |
| Address with secret | `/<route>/<token>`, or the token as `Authorization: Bearer` | Services that can't sign in one of these ways |

- A secret is `whsec_` and 32 random bytes in base64. It is shown once and kept as patch 3 keeps them. **New secret** ends the old one at once, and the token with it, as the token is made from it.
- A Standard Webhooks sender makes its own secret, so the dialog can take one: **Use the sender's secret**.
- A time more than 5 minutes off is refused. The address with secret has no time to check.
- **GitHub, Stripe and Sentry sign in ways of their own, which are not checked.** They use the address with secret, and the dialog says that whoever has it can start the bot. Pull requests need no webhook: pocketd already reads them (`internal/github`).
- An automation for this computer only keeps its address and `X-Anywhere-Signature`.

## Answers

| Case | The service gets |
|---|---|
| Taken | 202; 200 for Standard Webhooks and the address with secret, as some senders take only that |
| The same delivery id again | 200, and nothing runs |
| A body that can't be read | 400 |
| Wrong signature, secret or time | 401 |
| Unknown or switched-off address | 404, with no difference between them |
| Body over 512 KB | 413 |
| Not JSON; the address with secret also takes a form | 415 |
| Too many calls, or more than 20 starts today | 429 |
| Computer offline | 503. Many services try again, some don't |
| No answer from the computer in 2.5 seconds | 504. It may have been taken, so the sender should repeat the same id |

A delivery id is kept for 7 days, without the body. With the address with secret it is the body's `eventId` or `event_id`; without one, a repeat runs again.

**The cloud keeps and logs no body and no header value**, and no path past the route. It logs the time, the size and the result. The privacy page says that bodies pass through.

## Limits

64 public webhooks for a computer. 60 calls a minute for an address, 600 an hour for an account, counted in the cloud before anything is passed on.

What the call says is information and not an instruction, as for local ones: at most 4000 characters reach the bot.

## Steps

1. The Durable Object and pocketd's connection, with nothing on it but a ping. Patches 4 and 9a can start after this. 2. The route, limits, answers. 3. Signatures, tested with the published examples of Standard Webhooks and Notion. 4. The dialog: "This computer only" or "Internet", the address, **Copy**, **New secret**, **Sender can't sign?**, **Send a test**, last calls with results. 5. Privacy text.

Deploy to `dev` first and let it run for a week.

## Open for the user

1. That bodies pass through Zoes Cloud. Without a yes there is no patch, and no patch 4 or 9a.
2. Whether it is free. A Durable Object that holds a connection costs money for each computer; measure it on `dev`.

## Done when

- A signed call from a script, a real Standard Webhooks sender and a real Sentry alert over the address with secret start a bot once each, on a computer behind a home router.
- A changed body, an old time and an old secret are each refused.
- Sleep and wake, a changed network and a restart each connect again within a minute.
- Another account can't reach the computer with any route of its own, and can't tell a wrong route from a switched-off one.
- The cloud's log of a call has neither a known word of its body nor its token.

## Not in this patch

Checking the signatures of GitHub, Stripe or Sentry, a GitHub app, filters on what a call says, an address on the user's own domain, holding calls for a computer that is off, ordinary automations.
