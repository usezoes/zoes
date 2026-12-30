# Bots, patch 7: webhooks from the internet

Size: large. Needs: a Zoes Cloud sign-in on the computer. Index: `2026-12-29-zoes-bot-next.md`.

## Goal

A service such as an error tracker can start a bot, with no tunnel to set up.

## Today

- A webhook automation listens on pocketd's loopback port at `/hooks/<id>/<token>` (`hooks`, `cmd/pocketd/orchestrator.go`). With a secret it wants `X-Anywhere-Signature`, a header only Zoes knows.
- Zoes Cloud (`packages/cloud`) knows an account's computers and their addresses. It has no connection down to a pocketd: no WebSocket and no Durable Object. This is the main part of the work.

## Shape

    service --POST--> hooks.zoes.app/<key> --> Durable Object of the computer --WebSocket--> pocketd --> bot

`hooks.zoes.app` is a proposed name; nothing answers there today.

- pocketd opens the connection outwards, signed in as the device, while at least one public webhook is on. It waits longer after each failure, as `cloud.Reporter` does.
- The cloud finds the computer by `<key>`, a random 32 bytes of which it keeps only the hash. It passes on the body and a short list of headers.
- pocketd checks the signature, the automation and the day's limit, then answers. The service gets pocketd's answer.

| Case | The service gets |
|---|---|
| Taken | 202 |
| Unknown or switched-off address | 404, with no difference between them |
| Wrong signature | 401 |
| More than 20 starts today | 429 |
| Computer offline, or no answer in 10 seconds | 503. Many services try again, some don't |

**The cloud keeps and logs no body and no header value.** It logs the time, the size and the result. The privacy page says that bodies pass through.

## Signatures

Checked on the computer, where the secret is. Each service signs in its own way, so the dialog asks who calls:

| Who | How |
|---|---|
| GitHub | `X-Hub-Signature-256`, HMAC of the body |
| Stripe | `Stripe-Signature`, HMAC of time and body, refused when older than 5 minutes |
| Sentry | `Sentry-Hook-Signature`, HMAC of the body |
| Something else | Zoes' own header, or none: then the address is the only secret, and the dialog says so |

Zoes' own header gets the name `X-Zoes-Signature`; the old one is still taken.

An id the service sends with each call (GitHub's delivery, Stripe's event) is kept for a day, and a repeat is answered 202 and not run again.

## Limits

256 KB a body. 60 calls a minute for an address, 600 an hour for an account, counted in the cloud before anything is passed on. A new address can be made at any time and ends the old one at once.

What the call says is information and not an instruction, as for local ones: at most 4000 characters reach the bot.

## Steps

1. The Durable Object and pocketd's connection, with nothing on it but a ping. 2. The route, limits, answers. 3. Signatures, tested with each service's published examples. 4. The dialog: "This computer only" or "Internet", the address, **Copy**, **New address**, last calls with results. 5. Privacy text.

Deploy to `dev` first and let it run for a week.

## Open for the user

1. That bodies pass through Zoes Cloud. Without a yes there is no patch.
2. Whether it is free. A Durable Object that holds a connection costs money for each computer; measure it on `dev`.

## Done when

- A real GitHub and a real Sentry call start a bot once each, on a computer behind a home router.
- Sleep and wake, a changed network and a restart each connect again within a minute.
- Another account can't reach the computer with any key of its own, and can't tell a wrong key from a switched-off one.
- The cloud's log of a call with a known word in its body doesn't have the word.

## Not in this patch

Holding calls for a computer that is off, ordinary automations, a public address for anything else.
