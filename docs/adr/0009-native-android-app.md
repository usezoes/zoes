# The Android app is native Kotlin and Compose, with the iOS app's split of models and views

Android gets its own native app in `packages/android`, not a shared-code port of the iOS one. The two phones share the wire protocol and the decisions behind each screen, and nothing else: Kotlin Multiplatform would put the iOS app's working Swift models behind a second toolchain to save code that is already written and tested there.

## Layout

- `packages/android` is one Gradle build. `app` is the only Android module: every Compose view, the Keystore vault and the activity.
- `core` (`app.zoes.wire`, `app.zoes.client`), `domain`, `chat`, `markdown`, `diff` and `stores` are plain JVM modules. They never depend on Compose or `android.*`, so their tests run on the JVM with no emulator. This is ADR 0007's rule that model modules never import the UI toolkit.
- The pure decisions (the timeline folded into rows, the Home groups, what a session row says, markdown blocks) are ported from the iOS models with their tests, which were ported from the desktop's model crates. A change to one of them is made in all three.
- One file per component. Tests sit beside each module in `src/test`, JUnit 4, named as sentences. No mocks: connection tests talk to a scripted WebSocket server (`FakeDaemon`, a test fixture of `core`).

## State

`StateFlow` stores with pure reducers, no framework. One `DaemonConnection` per machine decodes frames on its own single thread and emits events; `HostModel` folds them into `HostState` and hands them to the open chats' `ChatStore`. Stores are used from one thread, the main one in the app.

## Wire

No new verbs. The app speaks protocol 3 and sends only the caps it reads, listed in `Caps.phone`. It pairs as `platform: "android"`. A cap is added to the list in the PR that adds the screen that needs it.

The app opens the `zoes://pair` link, and the `anywhere://pair` one pocketd still writes into its QR codes.

## Credentials

Device tokens are sealed with an AES-GCM key that stays in the Android Keystore, in a file under `noBackupFilesDir`, and the app opts out of backup: a restored phone pairs again rather than carrying another phone's token.

Cleartext is allowed in the manifest because a tailnet address is reached over `ws://` inside WireGuard; the client picks `ws://` only for loopback and tailnet hosts, and `wss://` for every other.

## Consequences

- A screen decision now lives in three places (Rust, Swift, Kotlin). The ported tests are what keeps them the same.
- The JVM the tests run on is not Android's runtime. What differs (the regex flavour, and `java.*` methods newer than the app's minimum API level) is not found by the tests, so each PR that touches a model module runs the app on an emulator.
- Push notifications need Firebase and a relay that speaks FCM; `packages/pushrelay` speaks APNs only. Until then the Android app shows what happened only while it is open.
