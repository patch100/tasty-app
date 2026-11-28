# Tasty

Save pictures and links you like, then swipe through them with friends on nearby phones and find out what you have in common.

## Build

The whole toolchain is declared in `mise.toml`: JDK 17, Gradle, and the Android cmdline-tools, with the SDK kept inside the project in `.android-sdk/`.

```bash
mise install          # JDK, Gradle, Android cmdline-tools
mise run setup-sdk    # platform-tools, android-37.1, build-tools (accepts licenses)
mise run build        # ./gradlew assembleDebug
mise run install      # ./gradlew installDebug onto every connected phone
```

Tests: `mise x -- ./gradlew testDebugUnitTest`

### Emulator

```bash
mise run setup-emulator   # emulator + Android 17 Google APIs arm64 image, 'tasty' AVD (~7 GB on disk)
mise run emulator         # boot it (in its own window)
mise run install          # then install as usual
```

The AVD lives in `.android-sdk/avd/`, so deleting `.android-sdk/` removes everything. An emulator can test saving, the library, settings and a **solo** session (host one, pick categories, swipe, summary, history). It can't test a real multi-phone session, because Nearby needs real radios. It also has no Gemini Nano, so descriptions need a cloud API key there.

### Installing on a phone

- **Your own phone:** turn on Developer options, then **Wireless debugging → Pair device with pairing code**. Run `mise x -- adb pair <ip:port>`, then `mise x -- adb connect <ip:port>`, then `mise run install`. A USB cable with USB debugging also works.
- **Friends' phones:** download `tasty-vX.Y.Z.apk` from [Releases](https://github.com/patch100/tasty-app/releases). For automatic updates, add this repo's URL in [Obtainium](https://github.com/ImranR98/Obtainium).

### Releasing

Pushing a version tag builds a signed APK in GitHub Actions ([`release.yml`](.github/workflows/release.yml)), runs the unit tests, and attaches the APK to a GitHub Release:

```bash
git tag v0.2.0 && git push origin v0.2.0
```

The tag sets `versionName`, and `versionCode` is `major×10000 + minor×100 + patch`, so every tag must be higher than the last one.

**Signing.** CI reads the key from the repo secrets `TASTY_KEYSTORE_BASE64`, `TASTY_KEYSTORE_PASSWORD`, `TASTY_KEY_ALIAS` and `TASTY_KEY_PASSWORD`. Locally, `mise run release` reads the gitignored `keystore.properties`. If neither is present, release builds fall back to the debug key.

Keep a backup of the keystore. Android only installs an update when it's signed with the same key as the installed app, so losing the key means everyone has to uninstall and lose their library.

Stack: Kotlin 2.4, AGP 9.5 (built-in Kotlin), compileSdk 37.1, minSdk 26, Jetpack Compose + Material 3, Room, Coil 3, kotlinx.serialization.

## Saving things

| How | What you get |
|---|---|
| **Share a photo** from Photos or any app → *Save to Tasty* | the image (one item per photo for multi-select shares) |
| **Share a page** from Chrome or any app | the URL, plus the page's `og:image` and title fetched automatically |
| **Recents / overview screenshot** → *Share* → *Save to Tasty* | the screenshot **and** the page link (Android 14+ attaches the link when the app supports it, e.g. Chrome) |
| **+** button in the app | photo picker and/or a pasted link |

Every save lets you pick categories, or create one. Images are re-encoded to ≤1600px JPEGs in app-private storage (`filesDir/images`). Metadata is in Room (`tasty.db`).

## Swiping together

1. One phone taps **Swipe together → Host**. The others tap **Join** and pick the host from the list.
2. Everyone picks which of **their own** categories go into the deck. Guests tap **I'm ready**, which sends their cards and images to the host.
3. The host taps **Start swiping**. The host merges everyone's cards (the same link saved by two people becomes one card marked "saved by both"), shuffles them, and sends each phone the images it doesn't have yet.
4. Swipe: **→ Like · ← Nope · ↑ Love · ↓ Meh**. Tapping a card shows its title, link, AI description and who saved it.
5. When everyone is done (or the host taps **Show results now**), each phone gets the summary:
   - **Top matches**: things everyone liked, ranked
   - **Great minds**: links more than one of you had already saved
   - **Category vibes**: group enthusiasm per category
   - **Hot takes**: your biggest disagreements
6. **Save matches to my library** copies the matched cards, images included, into a new "Matches · <date>" category. Every session is also kept under **Past sessions**.

### Taste signals (beyond left/right)

Each card records the **reaction** (four levels), the **dwell time**, and whether you **peeked** at its details. The scorer ([`Scoring.kt`](app/src/main/java/dev/tasty/session/Scoring.kt)) adds a bonus when you linger on or peek at a card you liked, and a penalty for an instant Nope. The group score is `min(person scores) + 0.3 × mean`, so a card everyone likes beats one that a single person loves. Independent saves of the same link get a boost.

## AI descriptions ("vibe")

New saves are described automatically. This can be turned off in Settings.

1. **On-device Gemini Nano** through the ML Kit GenAI Prompt API (`com.google.mlkit:genai-prompt`). It is free and private, but only works on supported phones (recent Pixels and flagships with AICore) and only while the app is in the foreground. If the model can be downloaded, Settings has a button for it.
2. **Cloud fallback (optional):** paste a Gemini API key in Settings. The default model is `gemini-flash-lite-latest` and can be changed. The cloud is only used when Nano isn't available.

All the ML Kit code is in [`NanoDescriber.kt`](app/src/main/java/dev/tasty/ai/NanoDescriber.kt), because that API is still in beta.

## Architecture

```
data/       Room entities + DAO, ImageStore (private files), LinkPreviewer (og:image via jsoup), Settings
share/      ShareActivity (ACTION_SEND / SEND_MULTIPLE), SharedContentParser, shared item editor
session/    Protocol (JSON messages), SessionManager (Nearby Connections), Scoring
ai/         Describer queue → NanoDescriber (on-device) → Gemini API fallback
ui/         Compose screens: library, item detail, session lobby / swipe deck / summary, history, settings
```

**Nearby protocol.** Nearby Connections uses the `P2P_STAR` strategy, so Play services chooses the transport (BLE, Bluetooth, Wi-Fi Direct or hotspot) and no internet is needed. The host is authoritative. Control messages are JSON `BYTES` payloads; anything over about 30 KB is split into chunks. Images are sent as `FILE` payloads, each paired with a `FileHeader` message that maps the payload id to a card id. The pairing works whichever of the two arrives first.

## Troubleshooting

**Settings → Troubleshooting → Share debug report** shares a plain-text report. It covers:
- App and device versions, including Play services
- Bluetooth, Wi-Fi, location, airplane mode, VPN and battery saver state
- Nearby permissions and Gemini Nano status
- The last error, with the Nearby status code
- Recent session events and this app's own log lines

A failed session error also shows a **Debug report** button. Android doesn't let apps read other apps' logs, so the Nearby service's own logs aren't included. For those, use **Developer options → Take bug report**, or `adb logcat`.

## Known limits / next steps

- Session images received from other phones are cached in `cacheDir/session/<id>` and deleted when you leave. The matched ones are copied to `filesDir/history/<id>` first.
- If the host disconnects mid-session, the session ends for everyone.
- There's no foreground service yet, so keep the screen on during a session.
