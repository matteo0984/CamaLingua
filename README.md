<img src="docs/icon.png" width="96" alt="Icon: a chameleon shaped like a speech bubble">

# CamaLingua

A screen translator for Android.

Translates the text on your screen, in any app, and writes the translation in place of the original. It keeps translating while you scroll.

> The app's interface is currently in Italian only.

## Features

- **Live translation while scrolling.** Tap the floating button once to start and again to stop. Existing translations follow the page.
- **On-device engine.** Text recognition and translation run on the phone with ML Kit. Screenshots never leave the device, and it works offline once a language is downloaded (about 30 MB each).
- **Optional Gemini engine.** Handles slang and idioms better, one screen at a time. Needs your own API key.
- **13 target languages:** Italian, English, Spanish, French, German, Portuguese, Romanian, Dutch, Polish, Albanian, Ukrainian, Russian and Turkish.
- **Single-screen mode.** Press and hold the button to translate one screen and copy the text.
- **Volume-key shortcut,** as an alternative to the floating button.

## Requirements

- Android 8.0 or later
- The on-device engine reads text in the Latin alphabet only

## Privacy

- With the on-device engine, screenshots stay on the phone. Internet is used to download language models.
- With Gemini, each translation sends the whole screen to Google. Avoid screens with personal data.
- The API key is stored encrypted on the device.
- The volume-key shortcut uses an accessibility service. It only watches for the key combination and does not read window content.

## Build

You need JDK 17 or later and the Android SDK (API 36).

```
./gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. Run the unit tests with `./gradlew :app:testDebugUnitTest`.

## First use

1. Open the app, choose the target language and wait for its download to finish.
2. Turn on **Pulsante flottante** (floating button) and allow display over other apps.
3. Open any app, tap the button and accept the screen capture request.

## License

[MIT](LICENSE)
