# Zoes for Android

The native Kotlin and Compose phone app ([ADR 0009](../../docs/adr/0009-native-android-app.md)). It pairs with a machine, lists its sessions, opens a session's chat, sends prompts, answers asks and starts sessions, and shows a worktree's changes, files and pull request. The terminal and push notifications of the iPhone app are not here yet; [the plan](../../docs/plans/2026-12-28-zoes-android.md) lists what waits.

## Modules

| Module | Holds | Depends on |
|---|---|---|
| `core` | `app.zoes.wire`, the protocol 3 frames, and `app.zoes.client`, the connection, pairing and pairing links | coroutines, kotlinx-serialization, OkHttp, ZXing |
| `domain` | what a session row says, the Home groups, names and times | `core` |
| `chat` | a timeline folded into turns and the rows a chat draws, and what its composer and asks offer | `core`, `domain` |
| `markdown` | markdown parsed into blocks, and code highlighted | commonmark |
| `diff` | a diff's rows, the changed files as a tree, and the commit graph's lanes | `core`, `markdown` |
| `stores` | one machine's state, its open chats, git, files and pull requests, and the app's machines | `core`, `domain`, `chat`, `diff`, `markdown` |
| `app` | every Compose view, the Keystore vault and the activity | all of them |

Only `app` is an Android module. The others are plain JVM, so their tests run without an emulator, and none of them may depend on Compose or `android.*`.

## Build and test

JDK 17 or later and the Android SDK (platform `android-37.2`, build-tools `36.0.0`), with `ANDROID_HOME` set:

```sh
./gradlew test                  # every module's tests, on the JVM
./gradlew :core:test            # one module
./gradlew :app:assembleDebug    # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:installDebug     # onto the running emulator or device
```

`core`'s `GoldenTest` decodes every frame in `packages/pocketd/internal/proto/testdata/golden`, so a wire change that breaks the phone fails here.

The model modules run on the JVM in tests and on Android in the app, and the two differ: Android's regex is ICU's and rejects the JVM's `(?U)` flag, and its `java.*` is a subset by API level: `URLDecoder.decode(String, Charset)` only exists from Android 13. Keep to what both take, and run the app on an emulator after touching a model module.

## Pairing

On the machine, open Zoes → Settings → Phone → Pair a phone. Scan the QR code in the app or with the phone's camera, or paste the pairing link into the app. The debug build installs beside the release one as `app.zoes.android.dev`.

The app talks `ws://` only to a loopback or tailnet address, and `wss://` to anything else. To reach a pocketd on the computer from an emulator, forward its port and pair with a `127.0.0.1` link:

```sh
adb reverse tcp:<port> tcp:<port>
adb shell am start -a android.intent.action.VIEW -d '<pairing link>'
```

## Icons

`scripts/icons.py` writes `app/src/main/res/drawable/ic_*.xml` from the desktop's SVG icons in `packages/desktop/crates/theme/assets/icons`. Add a name to its list and run it again rather than drawing a vector by hand. The git icons are the exception: they are drawn as iOS draws them in `DesktopIcon.swift`.
