# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

**The repo is `csvtudyapp`; the app is Sprig** (package name `sprig`) — an offline-first
Android flashcard app built on Expo SDK 54 / expo-router. CSV in, spaced-repetition deck
out, with a focus-garden mechanic. No account, no server, everything on device.

That rename is still visible in the code: legacy AsyncStorage keys are prefixed
`csvtudyapp_*` and the SQLite file is `sprig.db`. Read migrated keys through
`utils/StorageMigration.ts::migrateKey`, never `AsyncStorage.getItem` directly, so
values survive the upgrade and the old key is cleaned up once.

## Commands

```bash
npx expo start           # dev server
npm run android          # expo run:android
npm test                 # jest (jest-expo preset, __tests__/**/*.test.ts?(x))
npm run test:watch
npm run lint             # expo lint
npm run test:ui          # maestro test .maestro/flows
```

Single test: `npx jest __tests__/sm2.test.ts` or `npx jest -t "<name>"`.

Builds go through EAS (`eas.json`): `preview` and `production-apk` produce APKs,
`production` an auto-incrementing AAB.

### Releasing

`npm run release:android` (`scripts/android-release.mjs`) talks to the Google Play
Developer API directly — no eas-cli, no Expo login, no dependencies. It signs a JWT
with `play-service-account.json` (gitignored) and runs Google's edit transaction:
insert edit → upload bundle → point track at the versionCode → validate → commit.
Nothing is visible until commit, so a failure just drops the draft edit.

```bash
node scripts/android-release.mjs --track internal --dry-run
node scripts/android-release.mjs --track production --status completed
```

Release notes come from `versionshinweis.txt`. Play refuses a repeated versionCode —
to promote an existing build between tracks use `--version-code N` rather than
re-uploading. `scripts/ios-release.sh` is the iOS counterpart.

## Architecture

**Storage.** One shared SQLite connection (`utils/Database.ts::getDb`) opens the
database, creates the schema and runs a one-time migration of legacy AsyncStorage data
behind a `migrated_from_asyncstorage_v1` flag. WAL mode, foreign keys on. A failed init
clears the cached promise so the next call retries instead of caching the failure
forever. Everything in `utils/Storage.ts` funnels through `getDb()` — go through it
rather than opening a second connection.

**Scheduling** is SM-2 spaced repetition, covered by `__tests__/sm2.test.ts`. Four
study modes — swipe, quiz, type, scroll — each a route under `app/`, all reading the
same schedule.

**WiFi drop** (`utils/WebServer.ts`) is a small HTTP/1.1 server on port 8765 backed by
`react-native-tcp-socket`, serving a page so a laptop on the same network can push PDFs
and audio in. Two constraints shape it: the native module means it does **not** work in
Expo Go (dev or EAS builds only), and uploads are chunked in byte sizes that are
multiples of 3, so each chunk's base64 is padding-free and the pieces concatenate into
one valid string. That avoids binary over the RN bridge and keeps request bodies small
and ASCII. Caps: 4 MB per request, 300 MB per assembled file, 5-minute TTL on partials.
Anyone on the network can reach the port, so the shared-secret check stays.

**Imports.** `utils/CsvParser.ts` (papaparse) for CSV; `utils/AnkiParse.ts` +
`AnkiImport.ts` unpack `.apkg` via `utils/Zip.ts` (pako). `utils/Fuzzy.ts` grades typed
answers.

**Gamification** is split across `utils/Grove.ts` (the plant, spec in
`docs/grove-spec.md`), `Levels.ts`, `Achievements.ts` and `TodayPlan.ts` — all pure
modules with unit tests, kept out of the components.

**Config plugins** in `plugins/` patch the native build: signing
(`withAndroidSigning.js`, `withSigning.js`) and two removals —
`withoutBootCompletedForegroundServices.js` and `withoutPushEntitlement.js` — that strip
manifest entries Expo adds but the app does not use. Changing notifications or
background behaviour means revisiting these.

UI language is English; `contexts/LanguageContext.tsx` handles localisation.
`react-native-tcp-socket` is excluded from `expo-doctor`'s directory check on purpose.
