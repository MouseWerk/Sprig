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

## Installing

The installers aren't signed yet, so the system warns the first time:

- **Windows**: in the blue window choose *More info*, then *Run anyway*. When the firewall asks, allow
  private networks, or the phone can't reach the computer.
- **Mac**: open Sprig once, close the warning, then choose *Open Anyway* in System Settings under
  Privacy & Security. Take `Mac-AppleSilicon` for M1 and later, else `Mac-Intel`.

A new version installs over the old one; the data stays. Once a day Sprig asks GitHub for the newest
version (Settings turns that off) and offers the download when there is an installer for this computer.

## Releasing

Publish a release of this repository as always, with the tag `v<versionName>` and the APK. The workflow
*Desktop* then tests that tag, builds the three installers and adds them to the release. They end in
`-Windows.msi`, `-Mac-AppleSilicon.dmg` and `-Mac-Intel.dmg`; the update check looks for these endings.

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
`Sprig --sync` opens the sync right away. Different versions of the apps sync too; what the older one doesn't know is left out.

## Keys

| | |
|---|---|
| Space, Enter | turn the card |
| 1, 2, 3 | Again, Hard, Good; in the other modes the number of the answer |
| Ctrl+Z | take back the last card |
| Esc | leave the round |
| Ctrl+1 … Ctrl+5 | Home, Decks, Library, Statistics, Sync |
| Ctrl+F | search |
| Ctrl+, | settings |

On a Mac it is ⌘ instead of Ctrl, also in the menu bar.

## Data

`%LOCALAPPDATA%\Mousewerk\Sprig` on Windows, `~/Library/Application Support/Sprig` on a Mac.
`SPRIG_HOME` names another folder, for trying things out.

## Not here yet

The Grove and focus timer, Listen and Feed, reading aloud, and marking in PDFs are only on the phones. Marks made there show in PDFs once a sync has written them. Recordings open in the computer's own player.
