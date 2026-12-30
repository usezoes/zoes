# Bots, patch 8: Android

Size: large, in three PRs. Needs: nothing. Index: `2026-12-29-zoes-bot-next.md`.

## Goal

Bots, threads and groups on Android as on the iPhone.

## Today

- The Android app (`packages/android`) has sessions, chat, git and files. It has nothing for bots: no wire types and no capability in `Caps.kt`.
- pocketd already serves bots to a paired phone. The protocol is in `docs/mobile/protocol.md`.
- The iPhone's part to follow is about 4,500 lines: `Wire/Bots.swift` and `Groups.swift`, `Stores/BotsStore.swift`, `ChatModel/Bot*.swift`, `FeatureChat/Bots/`.
- **Android has no push at all, also not for sessions.** `packages/pushrelay` speaks to Apple only. So alerts are a part of their own, 8c.

## 8a. Bots and threads

- Wire types, checked against the same golden files as Go and Swift. Then the capability, only once every reply can be read.
- `BotsStore` in `stores`, and the row logic in `chat` as free functions, with the iPhone's test cases by name.
- Screens: the list with folders, the chat, question cards, reactions, pictures, the tray, threads.
- A picture of a bot's face: the shapes and colours of `BotFigures.swift`, with its licence note.

## 8b. Groups

Names and faces, `@`, reply to one bot, what bots said to each other as a screen of its own.

## 8c. Alerts

- Google's push service (FCM) needs a Firebase project, its key in the relay, and Google Play services on the phone. The relay gets a second way out; the handle says which phone it is.
- As for the iPhone, the relay must see only sealed text. The app opens it with the key from pairing.
- Sessions get their alerts with this too. It isn't only for bots, so review it as such.
- On a phone without Google Play services, Settings says that alerts can't come.

## Rules

Not on the phone, as on the iPhone: making or editing a bot, memory, automations, skills, servers.
Follow `docs/adr/0009-native-android-app.md`. Where the two platforms differ, Android's own ways win: back gesture, notification channels, share sheet.

## Open for the user

A Firebase project and who owns it, before 8c starts.

## Done when

- The golden tests pass for every bots and groups message.
- The journeys the iPhone was tested with pass on an emulator and on one real phone: read, write, answer a question, react, a picture, a thread, a group.
- An older pocketd without bots shows no Bots entry, and nothing else changes.
- 8c: with the app closed, a reminder arrives, opens the chat at that message, and can't be read by the relay.
- A chat of 1,000 messages scrolls without dropped frames on a mid-range phone.
