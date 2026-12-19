<p align="center"><img src="docs/logo.png" width="96" alt="Stardive logo"></p>

# Stardive for Android

Tell your Android phone what to do, and watch it happen. A port of [Stardive](https://github.com/DanielOu1208/stardive) (iOS).

Speech streams to Soniox, the app reads the screen, and a vision model answers with action lines such as
`tap 12`, `type "hello"` or `open "Maps"`, which run as they stream in. A floating pill shows what it heard and
what it is doing, with Stop, and Cancel during the 3-second countdown before anything that sends, posts, pays or deletes.

## What maps to what

| iOS | Android |
|---|---|
| iCTRL runner started from a Mac, paired over USB | `StardiveAccessibility`: an accessibility service you switch on once in Settings. No computer, no pairing |
| Runner element tree + screenshot | Accessibility node tree + `takeScreenshot` |
| Runner taps, `tap_points`, paging | `dispatchGesture` (a keypad's taps go as one multi-stroke gesture) |
| Dynamic Island / Live Activity | Floating pill (accessibility overlay) + foreground-service notification with Stop |
| Keychain | Keys encrypted with an Android Keystore key |
| `AgentLoop`, `ActionLine`, `RiskGate`, `ScreenTrust`, models, Soniox | Same logic in `app/src/main/java/dev/stardive/core` (plain Java, no Android dependency) |

Changes for Android: a `back` action and "go back" local command (Android has a universal Back);
the prompt says Android; Apple Speech fallback is dropped (Soniox is required); the iOS debug server and
test harness are not ported.

## Download

Every push builds `stardive.apk` in GitHub Actions: open the latest run under **Actions** and download the `stardive-apk` artifact. Pushing a tag like `v0.1.0` also attaches it to a GitHub Release. (Debug-signed, so you can sideload it, but each build has its own signing key.)

## Build

No Gradle needed. With a JDK, `aapt`, `dalvik-exchange`, `zipalign`, `apksigner` and an `android.jar` (API 34):

    ANDROID_JAR=/path/to/android.jar ./build.sh     # writes stardive.apk, signed with a debug key
    ./test.sh                                       # 29 tests of the core, plain JVM, JUnit 4

Install: `adb install stardive.apk` (Android 11+, API 30).

## Use

1. Open Stardive, then **Turn on Stardive in Accessibility settings** and enable it. (On Android 13+ a sideloaded app is
   "restricted": open App info → ⋮ → *Allow restricted settings* first.)
2. Pick an AI provider and model (see below), enter its API key and your [Soniox](https://console.soniox.com/) key, then Save. **Test the model** checks the key and model before you rely on them.
3. Tap **Talk**, allow the microphone, leave the app and speak.

## Choosing the model

Any of these, with your own key for that provider: OpenRouter, OpenAI, Anthropic, Google Gemini, DeepSeek, Groq, Mistral,
xAI, or a custom OpenAI-compatible `https://` address. **Choose from the provider's models** lists what your key can use, or
type a name. Add an optional backup model, and turn off **Send screenshots** for text-only models. With OpenRouter and the
model left empty you get the original default (DeepSeek, then GPT as backup). Each provider's key is stored separately,
encrypted with the Android Keystore. What changed after reviewing mobilerun 1.0 is in [docs/MOBILERUN_ANALYSIS.md](docs/MOBILERUN_ANALYSIS.md).

## Privacy and safety

- A model decides the taps. It can do anything you can do by touching the phone, makes mistakes, and text on screen can
  mislead it. The countdown checks control names; it is not a guarantee. Don't leave it unattended.
- Your speech goes to Soniox; what you said, a screenshot and the on-screen text go to the provider you chose. No Stardive server.
  Password fields are never read and are blacked out of screenshots; windows that block screenshots are sent as text only.
  A custom address receives your key, so use only one you trust (https only).
- The accessibility service sees everything on screen; the app only acts during a session you started.

## Known limits

- Tested here: the core logic (20 tests) and that the APK builds, packages and signs. **Not run on a device or emulator**:
  gestures, screenshots, the overlay and the microphone path need a real-phone check.
- The element list is built from Android's accessibility tree, which differs per app; apps that draw their own UI
  (games, some Flutter/Canvas screens) expose little, and the model then relies on the screenshot and `tap_xy`.
- Not every model follows the action format well; vision-capable models do best. Use **Test the model** first.
- Soniox replay after a dropped connection is simpler than the iOS version: the pending utterance is flushed and streaming resumes.
