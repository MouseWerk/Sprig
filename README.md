<div align="center">

<img src="docs/assets/icon.png" alt="Sprig logo" width="104" height="104">

# Sprig for Android

**Turn your notes into flashcards.**

A calm study app that works offline. Import your cards, study them with spaced
repetition, and grow a plant while you focus.

**[Download the latest version](https://github.com/MouseWerk/Sprig/releases/latest)** · Android 8 or newer, Windows, Mac

<br>

<img src="docs/screenshots/01-home.jpg" alt="Home screen with the cards due today" width="30%">&nbsp;&nbsp;
<img src="docs/screenshots/03-card.jpg" alt="Studying a card" width="30%">&nbsp;&nbsp;
<img src="docs/screenshots/06-stats-dark.jpg" alt="Statistics in dark mode" width="30%">

</div>

## Features

- **Many ways to study:** swipe, quiz, type, fill gaps, match, listen, scroll a feed or take an exam, scheduled by spaced repetition
- **Import:** CSV, TSV, `.sprig` decks and Anki packages (`.apkg`, `.colpkg`)
- **PDF reader:** highlights, notes and pen, and cards made from what you marked
- **Focus garden:** a plant grows while you study and wilts if you leave, with ambient sounds
- **Device sync:** scan a QR code and two devices exchange decks and files over your own Wi-Fi
- **Private by design:** no account, no server, no tracking

The app is available in English and German.

## Build it yourself

You need JDK 17 or newer and the Android SDK (platform 37.2). Android Studio brings both.

```bash
./gradlew testDebugUnitTest   # tests
./gradlew assembleDebug       # app/build/outputs/apk/debug
```

The app is written in Kotlin with Jetpack Compose. `domain` holds the learning
logic without Android, `data` the storage, `ui` the screens.

Release builds are signed with a key that is not in this repository. Without it,
`assembleRelease` signs with your own debug key, and such a build can't be
installed over the published app.

What was tested for each release, and what wasn't, is in
[docs/RELEASE_CHECK.md](docs/RELEASE_CHECK.md).

## Windows and Mac

There is a desktop app too: your decks on a large screen, studied with the keyboard, with quiz,
typing, gaps, matching and practice exams. It shows a QR code, the phone scans it, and both have
the same decks over your own Wi-Fi. How to build it is in [desktop/README.md](desktop/README.md).
From 3.5.0 on, each release has the installers beside the APK.

## Bugs and ideas

Please [open an issue](https://github.com/MouseWerk/Sprig/issues) or write to info@mousewerk.de.

## Earlier versions

Up to version 2.x Sprig was built with Expo and React Native. That code is still
in the history of this repository, last at commit `9141330`.

## License

The source code is under the [GNU General Public License, version 3](LICENSE).

Not covered by it:

- The name "Sprig" and the logo are © Mousewerk. Please give your own version another name and logo.
- The ambient sounds in `app/src/main/res/raw` come from [Moodist](https://github.com/remvze/moodist) and keep their own terms (Pixabay Content License or CC0).

Support Sprig: [Buy me a coffee](https://buymeacoffee.com/mousewerk) · [Website](https://mousewerk.github.io/Sprig/) · [Privacy policy](https://mousewerk.de/sprig/privacy)
