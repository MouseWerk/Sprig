# Release check: Sprig for Android 3.5.0 (46)

How it was tested:
- **Unit**: automatic test on the Mac's JVM.
- **Emulator**: used by hand (scripted taps, screenshots read) on Android 16 (API 36), release build with R8, unless noted. Test builds of 3.1.0 were signed with the debug key, those since 3.1.1 with the release key.
- **Not tried**: written and compiled, but nobody has seen it run.

**The release candidate itself, 3.5.0** (signed with the release key like 3.4.1, SHA-256 `1169cd4c17767d61b73f7f0def340a32712b56a0052aa851fa178b1cd222a549`, no crash). Installed over the published 3.4.1 with one deck of 124 cards, four of them studied: cards, schedules and stats the same afterwards. Seen in it, in English and light: What's New; a card with a formula, lists, highlighted text and a quote; a picture card with all four kinds of covers; both cards printed as a PDF; two marks drawn in a PDF; sync with the desktop app's code on a Mac, with the same cards, schedules and PDF on both afterwards. The sync code was pasted, not scanned.

**Sprig for Windows and Mac 3.5.0**: its own and the shared unit tests on Windows and on both kinds of Mac. On a Mac with Apple silicon the packaged app also started, imported an Anki deck and quit by itself; its pages were looked at as pictures, in German and dark. On Windows, in builds before the version number changed: the packaged app started, synced with a simulated phone, imported a file handed over by a second start. Not tried: a real phone, the installers, the Mac app by hand. Known: the largest text size is cut off in the settings in German.

**3.4.1** (signed with the release key like 3.4.0, SHA-256 `76c413ad0c92aaf0250c06250f0a87be8875c897f95f517881d467fd2a8a103f`, no crash). Installed over the published 3.4.0 with one deck of 124 cards, four of them studied: cards, schedules and stats the same afterwards. Only the feed changed. Seen in it: a short flick, a long one and one back move exactly one card, a nudge none, 24 quick flicks (0.05 to 0.3 s apart) 24 cards; a card longer than the screen scrolls to its end first; the feed starts over after the last card. Seen only in the debug build before: hiding answers, marking words, shuffling, dark mode. How smooth it feels on a real phone was not tried.

**3.4.0** (signed with the release key like 3.3.0, SHA-256 `79f582dc1b5809343c8b146452dce404b2bfe9e8ed31af35e7e1b613df59bc22`, no crash). Installed over the published 3.3.0 with one deck of 124 cards, four of them studied: cards, schedules and tags the same afterwards. Seen in it, in English and dark: What's New, the search field, making a study plan, the card widget turned and answered while the app was not running, and that answer taken back in the app. Seen only in the debug build before: text found in a PDF, a plan's reading, covers drawn and made into cards, "In the PDF", weak topics, bringing back deleted cards from a backup, the reading mode. Tablets were not looked at for the new functions.

**3.3.0** (signed with the release key like 3.2.0, SHA-256 `2f1a3641d2aee95b0d6c89d7fc4a5990563df9608c631db22d4d94119747e766`, no crash). Seen in it, in English and light: sync with the iOS app in both directions, with a pause and tags changed on Android; switching to the classic plan and back, one card graded with each; pausing and resuming a selection; a backup restored into an emptied app (160 cards, 7 decks, 3 PDFs, 3 recordings, pauses and tags the same; due times lose their milliseconds); Home, Reading Aloud, Tags, a deck, Write, Listen and Feed at text size 1.8. An earlier build of the same day, which differs only in the check of sync codes, was installed over the published 3.2.0: database the same afterwards. The other new functions were seen only in the debug build before.

**3.2.0** (signed with the release key like 3.1.3, SHA-256 `2aba28b83aed95b967b3a5b548e1be59049b7951555ac0cbfd6433944d44959d`, no crash). Installed over the published 3.1.3 with two decks and 22 cards: database and settings the same afterwards. Seen in it, in English: cold start from the icon in light, dark and with Sprig's own dark theme on a light phone (logo without a tile, fades into the app), card swiping, Quiz, Feed, Match, Listen, the update screen. Seen only in the debug build before: the back gesture on film, quick flicks under load, Type, Gaps, Exam, result ring. The updater was tried for real with a build called 3.1.2: found, loaded and installed the published 3.1.3, cards stayed.

**3.1.3** (signed with the release key like 3.1.2, SHA-256 `c2c22cee2f73a6d4104e6cd6293f909221d98ac78ddd9ea248db63186180189c`, no crash). Installed over the published 3.1.2 with one deck and 12 cards: database and list of files the same afterwards. Seen in it, in English and light: a list with a formula on a card, Study Again after the last due card (the same card comes back, a second "knew it" leaves its schedule as it is), percentages, the memory curve of a deck with an exam. Seen only in the debug build before: the same in German, and the curve's axis at large text.

**3.1.2** (signed with the release key like 3.1.1, SHA-256 `1e3a4c2b69b9e3df2af2b45da0308a6efe26c2edecfb8b48f6a4ed0edb5fd850`, no crash). Seen in it, in German and dark: marks drawn, deleted, synced and shared; a protected PDF with a drawing; the sync result.
An earlier build of the same day, which differs only in the headline of that result, was installed over the published 3.1.1 with one PDF and three marks in it: database, settings, PDF and marks the same afterwards. In that build, in English and light: marks from the other device in the reader and the notes list, and the sync in both roles.
All other "Emulator" rows were seen in 3.1.0 to 3.1.3 or their test builds and not again.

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
| Listen, feed | done | Emulator: Listen also at large text (1.8); feed swiped by hand, short, long and quick |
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
| PDF: marks other apps wrote into the file | done: drawn by Sprig; in protected files highlights by the system (Android 15 or newer) | Unit; Emulator in 3.1.1, when the system still drew the highlights. Not tried since |
| PDF: marks from another device | done: shown once, can be edited, deleted and erased; the marked words are read from the page (Android 15 or newer) | Unit; Emulator: deleting and erasing |
| PDF: password | partly: Android 15 or newer | Emulator: wrong and right password with the Unlock button above the open keyboard, also at text size 2.0 |
| PDF: marking text, search, read aloud | partly: Android 15 or newer | Marking: Emulator |
| Sharing a PDF, with or without its marks | done: a clean copy that holds only what was chosen; marks and notes removed earlier are not in its bytes. The library's file isn't touched. Protected and damaged files: without marks as they are, with marks not possible, and the app says so | Unit, also searching unpacked streams; 17 PDFs on the Mac: same pages and text in PDFKit, the same text in Poppler for 16 of them. Emulator: a synced and then deleted note was in the library's file and in neither copy; without marks the copy is the original byte for byte. The message for a readable PDF that can't be cleaned: not tried |
| Full storage | done: one message per incident, changes are kept and written once there is space (they are lost if Sprig is closed before) | Unit; Emulator with its storage really filled: grading, drawing in a PDF, cold start, opening sync; no crash |
| Document scanner | missing; "PDF from Photos" instead | Unit for the file; Emulator: two photos chosen, two pages |
| Audio player, mini player | done | Emulator |
| Background playback, notification controls | done | Emulator: goes on behind the home screen, pause and play by media key, stops at the end. Sound itself can't be heard there |
| Focus session with plant | done | Emulator: 15 minutes with the clock set forward, reward; wilts after leaving, both messages arrive |
| Garden, plant sheet | done | Emulator |
| Statistics | done | Emulator |
| Backup | done | Unit and Emulator, with the marks in PDFs |
| Automatic backup | done: once a day on leaving, into a folder the user picks; the newest three of this device stay, nothing else in the folder is touched; an empty Sprig writes none; a failure is said once and stays in Settings | Unit; Emulator: four days in a row with a folder on the device, a deleted folder. Not tried with a cloud storage |
| Restore | done | Unit and Emulator: back up, delete everything, restore; marks in the PDF the same byte for byte |
| Delete everything | done | Emulator: nothing is left but an empty database, also after a restart; the next sync is a first one (unit) |
| Sync with another device by QR code | done | Unit (shared fixtures). Emulator with the real iOS app in the simulator, by pasted code: both directions, again after changes and deletions on both sides, and after a broken attempt; every record the same afterwards, nothing counted twice. Never between two real devices |
| Marks in PDFs in the sync | done, except in protected and damaged PDFs; the sync screen says so when there are such marks | Unit: both roles, against Android and an imitation of the iOS app 3.1.0; both devices marking, deletions, notes, broken transfer, no room (a locked folder), two more rounds without a transfer. Emulator with a test peer on the Mac: both devices marking, deletions, rounds without a transfer. With the real iOS app (3.1.1 before its release, simulator), 2026-12-23: Android scanning and Android showing the code, both devices marking and deleting in the same PDF each time, two more rounds without a transfer, same checksum on both; the marks on iOS were set in the file, not by hand. The same with iOS 3.1.0 (12) as submitted, built for the simulator: nothing lost; when Android shows the code, its marks go over with a second sync and Android says so |
| Scanning the code with the camera | done | Not tried (needs a phone) |
| Web upload | done | Emulator: page, wrong code, two files, refused type, closed on leaving; no real browser |
| Widget | done | Emulator: added to the home screen, "Study now" opens a round |
| Reminders | done | Emulator: arrives at the set hour with both actions, after setting the clock |
| Taking over the data of Sprig 2.x | Android only | Unit and Emulator (planted files) |
| German and English, light and dark, large text | done | Emulator, main screens |
| Tablet layout | done | Emulator, landscape: rail, two columns on Home; Decks is one centred column; reader opened |
| Sound on cards: record, choose a file, play, from Anki | done | Unit (Anki import, backup). Emulator: microphone refused and allowed, recorded (AAC, mono, 44.1 kHz) and played, file chosen, imported with a small Anki deck, played by itself in a round. Only the emulator's silent microphone; the stop at 60 seconds and calls not tried |
| Paused cards, suggestion to pause | done | Unit. Emulator: in the deck, in a round with undo, in the round's result; the count of misses was set by hand for that |
| New cards a day | done | Unit. Emulator: deck of 124 cards, 20 due, 17 after three |
| Tags | done | Unit. Emulator: from Anki, in the editor, for a selection, by sync and backup, page of a tag with "Review Due", rename, remove |
| Adaptive plan (FSRS-5) and classic | done | Unit (shared numbers). Emulator: grading with both plans, switching there and back |
| Write by hand | done | Emulator: lines, a line from near the edge, undo, clear, compare, grade, light and dark. No real finger or pen |
| Reading aloud: voices, speed, slowly, by itself, languages of a deck | done | Unit (shared texts, choice of the voice). Emulator with Google's voices: voice chosen and used, second tap slower, by itself in a round, language of a deck, system settings opened. Nobody has listened to it; no better voice installed; no other engine |
| iCloud, Siri, Live Activities, rating request | not on Android | |

## Known problems

- **New signing key since 3.1.0** (owner's decision, 2026-12-23): Android refuses it as an update of the older Sprig releases. Back up in the old app, uninstall, install, restore. The key is in `~/.android/sprig/`, outside git; `keystore.properties` points to it. Losing it means users can't update any more.
- **Backups by the system**: Sprig keeps out of Google's cloud backup, as its privacy text promises. Moving to a new phone by cable or Wi-Fi still brings the data along (Android 12 or newer). Neither was tried.
- **Older marks and notes stay in the bytes of a synced PDF**, also after they were deleted, because marks are added at the file's end. No program shows them, but they can be dug out. Accepted for the sync, since both devices belong to the same person; shared copies are free of them.
- If both devices marked the same PDF, the other one runs iOS 3.1.0 and Android shows the code, the marks from Android go over with the second sync. The result says so.
- A shared copy of a PDF that iOS or another program saved after it was marked is written anew; a digital signature in it is then no longer valid.
- Restoring a backup leaves decks that are still there alone, also if cards of them were deleted; the message then says that everything is already on the device.
- With the new key, taking over the 2.x data has no effect for real users, because the update can't be installed over the old app.

## Sync test between the iOS simulator and the Android emulator

1. APK: `~/git/Sprig-Android/app/build/release/Sprig-v3.3.0.apk`
2. Start the only AVD without a window and with little memory; with the simulator running too this takes about 4 GB:
   `/opt/homebrew/share/android-commandlinetools/emulator/emulator -avd DeinLotse_Pixel -no-window -no-audio -no-boot-anim -no-snapshot-save -memory 2048`
3. `adb wait-for-device`, wait until `adb shell getprop sys.boot_completed` says 1, then `adb install -r <APK>` and `adb shell am start -n com.mousewerk.sprig/.MainActivity`
   (adb: `/opt/homebrew/share/android-commandlinetools/platform-tools/adb`).
4. **Let iOS show the code** (Settings > Sync, "Copy Code"; `xcrun simctl pbpaste <UDID>` reads it on the Mac). The emulator reaches the Mac's Wi-Fi address; the Mac doesn't reach the emulator's.
5. `~/git/Sprig-Android/tools/paste_code.sh '<code>'` puts the code into the emulator's clipboard.
6. In Sprig: Settings > Sync with Another Device > Scan Code > Paste Code (answer the camera question with "Don’t allow", then Paste Code; a code is valid only while the other device shows it). Screenshot: `adb exec-out screencap -p > shot.png`.
7. If Android must show the code: `adb forward tcp:18766 tcp:<p of the code>`, then change `h=` to `127.0.0.1` and `p=` to `18766` in the code before pasting it on iOS.
8. Marks: mark the same PDF on both devices, sync, and look at both. Then delete one mark on each side and sync again (twice, if Android showed the code and iOS is 3.1.0). Two more syncs must say that nothing had changed, and the PDF must keep its checksum: `adb root`, then `adb shell "sha256sum /data/data/com.mousewerk.sprig/files/library/*.pdf"`; on iOS `shasum -a 256` on the same file name in the app's data container (`xcrun simctl get_app_container <UDID> <bundle id> data`).
9. Afterwards: `adb emu kill`.
