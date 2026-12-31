# Sprig for Windows and Mac

Decks, studying with the keyboard, a PDF reader, stats and backups, in sync with
the phone apps by QR code. Written in Kotlin with Compose for Desktop.

## Build

You need JDK 17 or newer (a full one, with `jpackage`). No Android SDK.

```bash
cd desktop
./gradlew run                              # start it
./gradlew test                             # its own tests and the shared ones of the Android app
./gradlew packageDistributionForCurrentOS  # .msi on Windows, .dmg on a Mac, in build/compose/binaries
```

On Windows, run `bash gradlew …` in Git Bash. The workflow *Desktop* on GitHub builds both.
The installers aren't signed yet, so Windows and macOS warn when they are opened.

## What is shared

`build.gradle.kts` compiles these files of the Android app, so the rules exist only once:
`domain`, `data` (without `AndroidSql.kt`), `sync`, and `Theme.kt`, `Icons.kt` and `RichText.kt` of `ui`.
They must stay free of Android classes. The version number and the texts come from there too;
the few texts only the desktop has are written in place with `D(english, german)`.

## Sync

The desktop speaks the phones' protocol, version 1, and calls its platform `windows`, `mac` or `linux`.
It shows the QR code and the phone scans it. Between two computers, copy the code on one and
paste it on the other. Nothing leaves the local network, and everything is encrypted with the key in the code.

With several networks the code holds the address of the likeliest one; the menu under it changes that.
`Sprig --sync` opens the sync right away.

## Data

`%LOCALAPPDATA%\Mousewerk\Sprig` on Windows, `~/Library/Application Support/Sprig` on a Mac.
`SPRIG_HOME` names another folder, for trying things out.

## Not here yet

The other study modes (quiz, typing, match, exam …), the Grove and focus timer, reading aloud, and marking in PDFs
are only on the phones. Marks made there show in PDFs once a sync has written them. Recordings open in the computer's own player.
