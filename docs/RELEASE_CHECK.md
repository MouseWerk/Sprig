# Release check: Sprig for Android 3.1.1 (39)

How it was tested:
- **Unit**: automatic test on the Mac's JVM.
- **Emulator**: used by hand (scripted taps, screenshots read) on Android 16 (API 36), release build with R8, unless noted. Test builds of 3.1.0 were signed with the debug key, those of 3.1.1 with the release key.
- **Not tried**: written and compiled, but nobody has seen it run.

**The release candidate itself** (built at commit a6d9bc2, signed with the release key like 3.1.0, SHA-256 `aa0db2adb524d2411758915f70eb39d2cb4a116867eee2777ff08d425c6ef54c`, no crash):
installed as an update over the published 3.1.0 with data in it (6 decks, 159 cards, 2 folders, 3 PDFs, 2 audio files, two cards just graded): every table, file and setting the same afterwards;
a .sprig dragged from the Files app in split screen and imported; German and dark: "Not Saved" in a study round and a start with full storage, reader menu, share sheet of a PDF with its marks.
Rows about 3.1.1's other changes were seen in earlier builds of the same day, the remaining "Emulator" rows in 3.1.0 or its test builds.

No physical phone or tablet was used. No other Android version than 16 was run; minimum is Android 8 (API 26).

| iOS feature | Android | Tested |
|---|---|---|
| Onboarding | done | Emulator: all six pages to the end |
| Home: today's plan, level, streak, goal, garden | done | Emulator |
| Home: arrange cards | done | Emulator: order changed and kept; two sections hidden, still hidden after a restart |
| Decks: list, folders, sort, delete with undo | done | Emulator |
| Search in every deck's cards | done | Unit and Emulator |
| Cards from notes | done | Unit and Emulator |
| What's New after an update | done | Unit and Emulator |
| Remove duplicate cards | done | Unit and Emulator |
| Card editor | done | Emulator: card added and saved, delete dialog |
| Cards from a picture (cover parts) | done | Unit and Emulator: two parts covered, two cards made |
| Picture cards while studying: covered, then framed on the back | done | Unit and Emulator (own and Anki masks) |
| Study by swiping, undo | done | Emulator: full round with undo; the undone grade isn't counted; a grade is saved even when the app is killed while the card still flies |
| Long cards open at the top, both sides | done | Emulator |
| Quiz, type, gaps, exam, match | done | Emulator: a full round each to the result, with a planned mistake in all but the exam |
| Listen, feed | done | Emulator: Listen also at large text (1.8); feed opened only |
| Import CSV | done | Unit and Emulator |
| Import TSV | done | Unit and Emulator (web upload) |
| Import .sprig, .apkg, .colpkg | done | Unit and Emulator: .sprig, an old and a new .apkg through the file picker, pictures there. .colpkg unit only |
| Several files at once | done | Emulator: file picker with PDF and CSV |
| Files shared from other apps | done | Emulator: a CSV shared from the Files app; a PDF by "Open with" |
| Drag and drop of files | done | Emulator, tablet size in split screen: a .sprig dragged from the Files app, hint, import sheet, deck there. Dropped text becomes cards like shared text: not tried |
| Print or export cards, notebook | done | Emulator: cards as PDF, looked at the file; not sent to a printer |
| PDF reader: scrolling, resume, chapter pages left | done | Emulator |
| PDF: highlights, notes, pen; kept when the app is killed right after | done | Emulator |
| PDF: contents, thumbnails, notes list, cards from marks, way back | done | Unit and Emulator |
| PDF: bookmarks, search, read aloud, one page at a time, card from an area | done | Emulator; the voice itself can't be heard there |
| PDF: two pages side by side | done | Emulator, landscape at tablet size: cover alone, then pages 2 and 3 |
| PDF: marks other apps wrote into the file | highlights: Android 15 or newer drawn by the system, older ones by Sprig; pen lines: drawn by Sprig | Unit; Emulator: highlight, marker and pen of a marked copy (Android 16). Older versions not tried |
| PDF: password | partly: Android 15 or newer | Emulator: wrong and right password with the Unlock button above the open keyboard, also at text size 2.0 |
| PDF: marking text, search, read aloud | partly: Android 15 or newer | Marking: Emulator |
| Sharing a PDF with its marks | done: as a copy with ordinary annotations, text and sharpness unchanged. Not for protected or damaged files; those say so. Marks are still not synced | Unit; Emulator: marker and pen shared from the reader; the copies opened in two other PDF programs on the Mac (PDFKit, Poppler), same text, marks in place, notes kept |
| Full storage | done: one message per incident, changes are kept and written once there is space (they are lost if Sprig is closed before) | Unit; Emulator with its storage really filled: grading, drawing in a PDF, cold start, opening sync; no crash |
| Document scanner | missing; "PDF from Photos" instead | Unit for the file; Emulator: two photos chosen, two pages |
| Audio player, mini player | done | Emulator |
| Background playback, notification controls | done | Emulator: goes on behind the home screen, pause and play by media key, stops at the end. Sound itself can't be heard there |
| Focus session with plant | done | Emulator: 15 minutes with the clock set forward, reward; wilts after leaving, both messages arrive |
| Garden, plant sheet | done | Emulator |
| Statistics | done | Emulator |
| Backup | done | Unit and Emulator, with the marks in PDFs |
| Restore | done | Unit and Emulator: back up, delete everything, restore; marks in the PDF the same byte for byte |
| Delete everything | done | Emulator: nothing is left but an empty database, also after a restart; the next sync is a first one (unit) |
| Sync with another device by QR code | done | Unit (shared fixtures). Emulator with the real iOS app in the simulator, by pasted code: both directions, again after changes and deletions on both sides, and after a broken attempt; every record the same afterwards, nothing counted twice. Never between two real devices |
| Scanning the code with the camera | done | Not tried (needs a phone) |
| Web upload | done | Emulator: page, wrong code, two files, refused type, closed on leaving; no real browser |
| Widget | done | Emulator: added to the home screen, "Study now" opens a round |
| Reminders | done | Emulator: arrives at the set hour with both actions, after setting the clock |
| Taking over the data of Sprig 2.x | Android only | Unit and Emulator (planted files) |
| German and English, light and dark, large text | done | Emulator, main screens |
| Tablet layout | done | Emulator, landscape: rail, two columns on Home; Decks is one centred column; reader opened |
| iCloud, Siri, Live Activities, rating request | not on Android | |

## Known problems

- **New signing key since 3.1.0** (owner's decision, 2026-12-23): Android refuses it as an update of the older Sprig releases. Back up in the old app, uninstall, install, restore. The key is in `~/.android/sprig/`, outside git; `keystore.properties` points to it. Losing it means users can't update any more.
- **Backups by the system**: Sprig keeps out of Google's cloud backup, as its privacy text promises. Moving to a new phone by cable or Wi-Fi still brings the data along (Android 12 or newer). Neither was tried.
- With the new key, taking over the 2.x data has no effect for real users, because the update can't be installed over the old app.

## Coming with 3.1.2 (40)

Written, not built and not tried yet; the rows above still describe 3.1.1.

- Marks in PDFs go along with the sync: they are added to the PDF at its end. **Older marks and notes stay in the bytes of the synced file**, also after they were deleted; no program shows them, but they can be dug out. Accepted for the sync, since both devices belong to the same person.
- A shared PDF is a clean copy without such leftovers. Where that can't be done, the file is shared as before and the app says that removed marks may still be in it. Protected and damaged files are shared unchanged, without a word about marks.

## Sync test between the iOS simulator and the Android emulator

1. APK: `~/git/Sprig-Android/app/build/release/Sprig-v3.1.1.apk`
2. Start the only AVD without a window and with little memory; with the simulator running too this takes about 4 GB:
   `/opt/homebrew/share/android-commandlinetools/emulator/emulator -avd DeinLotse_Pixel -no-window -no-audio -no-boot-anim -no-snapshot-save -memory 2048`
3. `adb wait-for-device`, wait until `adb shell getprop sys.boot_completed` says 1, then `adb install -r <APK>` and `adb shell am start -n com.mousewerk.sprig/.MainActivity`
   (adb: `/opt/homebrew/share/android-commandlinetools/platform-tools/adb`).
4. **Let iOS show the code** (Settings > Sync, "Copy Code"; `xcrun simctl pbpaste <UDID>` reads it on the Mac). The emulator reaches the Mac's Wi-Fi address; the Mac doesn't reach the emulator's.
5. `~/git/Sprig-Android/tools/paste_code.sh '<code>'` puts the code into the emulator's clipboard.
6. In Sprig: Settings > Sync with Another Device > Scan Code > Paste Code (answer the camera question with "Don’t allow", then Paste Code; a code is valid only while the other device shows it). Screenshot: `adb exec-out screencap -p > shot.png`.
7. If Android must show the code: `adb forward tcp:18766 tcp:<p of the code>`, then change `h=` to `127.0.0.1` and `p=` to `18766` in the code before pasting it on iOS.
8. Afterwards: `adb emu kill`.
