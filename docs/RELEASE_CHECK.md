# Release check: Sprig for Android 3.1.0 (38)

How it was tested:
- **Unit**: automatic test on the Mac's JVM.
- **Emulator**: used by hand (scripted taps, screenshots read) on Android 16 (API 36), signed release build with R8, unless noted.
- **Not tried**: written and compiled, but nobody has seen it run.

No physical phone or tablet was used. No other Android version than 16 was run; minimum is Android 8 (API 26).

| iOS feature | Android | Tested |
|---|---|---|
| Onboarding | done | Emulator: first page and Skip only |
| Home: today's plan, level, streak, goal, garden | done | Emulator |
| Home: arrange cards | done | Not tried |
| Decks: list, folders, sort | done | Emulator: list; moving and sorting not tried |
| Search in every deck's cards | done | Unit; screen not tried |
| Remove duplicate cards | done | Unit; screen not tried |
| Card editor | done | Emulator: opening and delete dialog; saving not tried |
| Cards from a picture (cover parts) | done | Unit; the editor screen not tried |
| Picture cards while studying: covered, then framed on the back | done | Unit and Emulator (own and Anki masks) |
| Study by swiping, undo | done | Emulator; undo not tried |
| Long cards open at the top, both sides | done | Emulator |
| Quiz, type, gaps, exam, match, listen, feed | done | Emulator: each opened, one answer in quiz, type and gaps; no full round |
| Import CSV | done | Unit and Emulator |
| Import TSV | done | Unit and Emulator (web upload) |
| Import .sprig, .apkg, .colpkg | done | Unit only |
| Several files at once | done | Emulator: file picker with PDF and CSV |
| Files shared from other apps | done | Not tried |
| Drag and drop of files | missing | |
| Print or export cards, notebook | done | Not tried |
| PDF reader: scrolling, resume, chapter pages left | done | Emulator |
| PDF: highlights, notes, pen; kept when the app is killed right after | done | Emulator |
| PDF: contents, thumbnails, notes list, cards from marks, way back | done | Unit and Emulator |
| PDF: bookmarks, search, read aloud, one page at a time, two pages, card from an area | done | Not tried |
| PDF: password | partly: Android 15 or newer | Not tried |
| PDF: marking text, search, read aloud | partly: Android 15 or newer | Marking: Emulator |
| Marks written into the PDF file | missing: they stay in Sprig on this device, are not synced and not in the file | |
| Document scanner | missing; "PDF from Photos" instead | Unit for the file; screen not tried |
| Audio player, mini player | done | Emulator |
| Background playback, lock screen, sounds | done | Not tried |
| Focus session with plant | done | Emulator: start screen only |
| Garden, plant sheet | done | Emulator |
| Statistics | done | Emulator |
| Backup | done | Unit; Emulator up to the share sheet |
| Restore | done | Unit and Emulator |
| Delete everything | done | Not tried |
| Sync with another device by QR code | done | Unit (shared fixtures) and Emulator: full sync with a test program that shows no iOS app; never tried against a real iPhone |
| Scanning the code with the camera | done | Not tried |
| Web upload | done | Emulator: page, wrong code, two files, refused type, closed on leaving; no real browser |
| Widget | done | Not tried |
| Reminders | done | Not tried |
| Taking over the data of Sprig 2.x | Android only | Unit |
| German and English, light and dark, large text | done | Emulator, main screens |
| Tablet layout | done | Emulator at 800 dp; two panes not seen |
| iCloud, Siri, Live Activities, rating request | not on Android | |

## Known problems

- **The APK is signed with this Mac's debug key.** Android refuses it as an update of the released Sprig 2.x, which has another key. To update without losing data it must be signed with the key of the old release (`keystore.properties`). Otherwise: back up in the old app, uninstall, install, restore.
- Without that key, taking over the 2.x data has no effect for real users, because the update can't be installed.

## Sync test between the iOS simulator and the Android emulator

1. APK: `~/git/Sprig-Android/app/build/release/Sprig-v3.1.0.apk`
2. Start the only AVD without a window and with little memory; with the simulator running too this takes about 4 GB:
   `/opt/homebrew/share/android-commandlinetools/emulator/emulator -avd DeinLotse_Pixel -no-window -no-audio -no-boot-anim -no-snapshot-save -memory 2048`
3. `adb wait-for-device`, wait until `adb shell getprop sys.boot_completed` says 1, then `adb install -r <APK>` and `adb shell am start -n com.mousewerk.sprig/.MainActivity`
   (adb: `/opt/homebrew/share/android-commandlinetools/platform-tools/adb`).
4. **Let iOS show the code** (Settings > Sync, "Copy Code"; `xcrun simctl pbpaste <UDID>` reads it on the Mac). The emulator reaches the Mac's Wi-Fi address; the Mac doesn't reach the emulator's.
5. `~/git/Sprig-Android/tools/paste_code.sh '<code>'` puts the code into the emulator's clipboard.
6. In Sprig: Settings > Sync with Another Device > Scan Code > Paste Code (answer the camera question with "Don’t allow", then Paste Code; a code is valid only while the other device shows it). Screenshot: `adb exec-out screencap -p > shot.png`.
7. If Android must show the code: `adb forward tcp:18766 tcp:<p of the code>`, then change `h=` to `127.0.0.1` and `p=` to `18766` in the code before pasting it on iOS.
8. Afterwards: `adb emu kill`.
