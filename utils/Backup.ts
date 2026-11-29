import AsyncStorage from '@react-native-async-storage/async-storage';
import * as FileSystem from 'expo-file-system/legacy';
import { CARD_IMG_DIR } from './CardImages';
import {
    AudioFile,
    Deck,
    Folder,
    getAudioFiles,
    getDecks,
    getFolders,
    getPdfProgressMap,
    GroveEconomy,
    importAudioRecord,
    importDeckRecord,
    importFolderRecord,
    loadGroveEconomy,
    loadUserStats,
    mergePdfProgress,
    safeAudioFileName,
    saveGroveEconomy,
    saveUserStats,
    serialized,
    UserStats,
} from './Storage';

const BACKUP_VERSION = 2;
const PREF_KEYS = ['sprig_library_sort', 'sprig_focus_mode', 'sprig_onboarded', 'sprig_prefs'];

// Backups written before the "csvtudyapp" -> "sprig" AsyncStorage key rename
// carry these old names; restoring one should still land on the new keys.
const LEGACY_PREF_KEY_MAP: Record<string, string> = {
    csvtudyapp_library_sort: 'sprig_library_sort',
    csvtudyapp_focus_mode: 'sprig_focus_mode',
    csvtudyapp_onboarded: 'sprig_onboarded',
    csvtudyapp_prefs: 'sprig_prefs',
};

interface FileEntry {
    ext: string;
    encoding: 'utf8' | 'base64';
    content: string;
}

interface BackupPayload {
    app: 'Sprig' | 'FlashMaster';
    version: number;
    exportedAt: string;
    data: {
        decks: Deck[];
        folders: Folder[];
        audioFiles: AudioFile[];
        pdfProgress: Record<string, number>;
        stats: UserStats | null;
        prefs: Record<string, string>;
        grove: GroveEconomy | null;
    };
    files: {
        decks: Record<string, FileEntry>;
        audio: Record<string, FileEntry>;
        // Card images, keyed by the file name the card text references them
        // by. Added in version 2 — a version 1 backup restores without them
        // and its image tokens stay broken.
        images?: Record<string, FileEntry>;
    };
}

export interface BackupResult {
    uri: string;
    // Media left out because it was too large to embed (names as shown in
    // the app). The backup is one JSON string held in memory while it is
    // written, so a few long recordings would otherwise run the app out of
    // memory and lose the whole backup.
    skipped: string[];
}

// Per-file and total limits for embedded media (PDFs, audio, card images).
export const MAX_BACKUP_MEDIA_FILE_BYTES = 50 * 1024 * 1024;
export const MAX_BACKUP_MEDIA_TOTAL_BYTES = 300 * 1024 * 1024;

export interface ImportSummary {
    decksAdded: number;
    foldersAdded: number;
    audioAdded: number;
    statsMerged: boolean;
    groveMerged: boolean;
}

// Ids and extensions from a backup end up in file paths; a crafted backup
// must not be able to write outside the decks/audio directories. Real ids
// are numeric strings (generateId) and deck files are .csv or .pdf.
const SAFE_ID_RE = /^[A-Za-z0-9_-]+$/;
const DECK_EXTS = new Set(['csv', 'pdf']);

async function ensureDir(dir: string) {
    const info = await FileSystem.getInfoAsync(dir);
    if (!info.exists) {
        await FileSystem.makeDirectoryAsync(dir, { intermediates: true });
    }
}

// Build a self-contained backup file and return its local URI (in cache).
// File contents are embedded so a restore works even after a reinstall,
// where the document directory path changes.
export async function createBackup(): Promise<BackupResult> {
    const [decks, folders, audioFiles, pdfProgress, stats, grove] = await Promise.all([
        getDecks(),
        getFolders(),
        getAudioFiles(),
        getPdfProgressMap(),
        loadUserStats(),
        loadGroveEconomy(),
    ]);

    const files: BackupPayload['files'] = { decks: {}, audio: {}, images: {} };

    // Media over the limits is left out (and reported) rather than read; a
    // restore simply doesn't find it, like any other missing file.
    const skipped: string[] = [];
    let mediaBytes = 0;
    const admitMedia = async (uri: string, label: string): Promise<boolean> => {
        let size = 0;
        try {
            const info = await FileSystem.getInfoAsync(uri);
            size = info.exists ? info.size ?? 0 : 0;
        } catch {
            // Unknown size: try to include it
        }
        if (size > MAX_BACKUP_MEDIA_FILE_BYTES || mediaBytes + size > MAX_BACKUP_MEDIA_TOTAL_BYTES) {
            skipped.push(label);
            return false;
        }
        mediaBytes += size;
        return true;
    };

    for (const d of decks) {
        try {
            const ext = d.type === 'pdf' ? 'pdf' : 'csv';
            if (d.type === 'pdf') {
                if (!(await admitMedia(d.uri, d.name))) continue;
                files.decks[d.id] = { ext, encoding: 'base64', content: await FileSystem.readAsStringAsync(d.uri, { encoding: 'base64' }) };
            } else {
                files.decks[d.id] = { ext, encoding: 'utf8', content: await FileSystem.readAsStringAsync(d.uri) };
            }
        } catch (e) {
            console.warn('Backup: could not read deck file', d.id, e);
        }
    }

    for (const a of audioFiles) {
        try {
            if (!(await admitMedia(a.uri, a.name))) continue;
            files.audio[a.id] = { ext: '', encoding: 'base64', content: await FileSystem.readAsStringAsync(a.uri, { encoding: 'base64' }) };
        } catch (e) {
            console.warn('Backup: could not read audio file', a.id, e);
        }
    }

    try {
        const imgDir = await FileSystem.getInfoAsync(CARD_IMG_DIR);
        if (imgDir.exists) {
            for (const fileName of await FileSystem.readDirectoryAsync(CARD_IMG_DIR)) {
                try {
                    if (!(await admitMedia(CARD_IMG_DIR + fileName, fileName))) continue;
                    files.images![fileName] = {
                        ext: '',
                        encoding: 'base64',
                        content: await FileSystem.readAsStringAsync(CARD_IMG_DIR + fileName, { encoding: 'base64' }),
                    };
                } catch (e) {
                    console.warn('Backup: could not read card image', fileName, e);
                }
            }
        }
    } catch (e) {
        console.warn('Backup: could not list card images', e);
    }

    const prefs: Record<string, string> = {};
    for (const k of PREF_KEYS) {
        const v = await AsyncStorage.getItem(k);
        if (v != null) prefs[k] = v;
    }

    const payload: BackupPayload = {
        app: 'Sprig',
        version: BACKUP_VERSION,
        exportedAt: new Date().toISOString(),
        data: { decks, folders, audioFiles, pdfProgress, stats, prefs, grove },
        files,
    };

    const stamp = new Date().toISOString().slice(0, 10);
    const uri = `${FileSystem.cacheDirectory}sprig-backup-${stamp}.json`;
    await FileSystem.writeAsStringAsync(uri, JSON.stringify(payload));
    return { uri, skipped };
}

// Merge stats so nothing is ever lost: counters take the max, achievements
// union, per-day reviews take the max, and the latest study date wins. The
// current streak is not a counter: it belongs to its study date, so it comes
// from whichever side studied more recently (a long streak in an old backup
// has long since lapsed and must not be resurrected next to today's date).
export function mergeStats(current: UserStats | null, incoming: UserStats | null): UserStats | null {
    if (!incoming) return current;
    if (!current) return incoming;
    const dailyReviews: Record<string, number> = { ...(current.dailyReviews || {}) };
    for (const [day, n] of Object.entries(incoming.dailyReviews || {})) {
        dailyReviews[day] = Math.max(dailyReviews[day] || 0, n);
    }
    const currentDay = (current.lastStudyDate || '').split('T')[0];
    const incomingDay = (incoming.lastStudyDate || '').split('T')[0];
    const lastStudyDate = (current.lastStudyDate || '') > (incoming.lastStudyDate || '')
        ? current.lastStudyDate : incoming.lastStudyDate;
    const currentStreak = currentDay > incomingDay ? current.currentStreak || 0
        : incomingDay > currentDay ? incoming.currentStreak || 0
            : Math.max(current.currentStreak || 0, incoming.currentStreak || 0);
    return {
        totalCardsReviewed: Math.max(current.totalCardsReviewed || 0, incoming.totalCardsReviewed || 0),
        totalStudyTime: Math.max(current.totalStudyTime || 0, incoming.totalStudyTime || 0),
        lastStudyDate,
        currentStreak,
        longestStreak: Math.max(current.longestStreak || 0, incoming.longestStreak || 0),
        achievements: Array.from(new Set([...(current.achievements || []), ...(incoming.achievements || [])])),
        dailyReviews,
        totalXp: Math.max(current.totalXp || 0, incoming.totalXp || 0),
        streakFreezes: Math.max(current.streakFreezes || 0, incoming.streakFreezes || 0),
        focusSessions: Math.max(current.focusSessions || 0, incoming.focusSessions || 0),
        quizzesCompleted: Math.max(current.quizzesCompleted || 0, incoming.quizzesCompleted || 0),
    };
}

// Merge grove economy the same way as stats: numeric progress takes the max
// so a restore can never take seeds or growth away from the player. Dew is
// the exception: it is a spendable balance, not progress. Taking the max
// would hand back dew already spent in the shop since the backup was made,
// so the device's current balance is kept as is.
// Harvest cooldowns are timestamped, so those genuinely take whichever side
// saw the deck more recently. Species overrides, planters, and last-seen
// stages have no per-entry timestamp to compare, so on a conflict they just
// keep the current device's value (treated as the live, active choice) and
// only fill in from the backup where the current device has none.
export function mergeGrove(current: GroveEconomy | null, incoming: GroveEconomy | null | undefined): GroveEconomy | null {
    if (!incoming) return current;
    if (!current) return incoming;
    const harvests: Record<string, number> = { ...current.harvests };
    for (const [deckId, ts] of Object.entries(incoming.harvests || {})) {
        harvests[deckId] = Math.max(harvests[deckId] || 0, ts);
    }
    return {
        dew: current.dew || 0,
        lastCollectedAt: Math.max(current.lastCollectedAt || 0, incoming.lastCollectedAt || 0),
        burstDate: current.burstDate,
        burstDewToday: current.burstDewToday,
        boostUntil: Math.max(current.boostUntil || 0, incoming.boostUntil || 0),
        seeds: Math.max(current.seeds || 0, incoming.seeds || 0),
        harvests,
        speciesOverrides: { ...(incoming.speciesOverrides || {}), ...current.speciesOverrides },
        lastStages: current.lastStages,
        planters: { ...(incoming.planters || {}), ...current.planters },
        ownedDecorations: Array.from(new Set([...(current.ownedDecorations || []), ...(incoming.ownedDecorations || [])])),
        equippedDecorations: Array.from(new Set([...(current.equippedDecorations || []), ...(incoming.equippedDecorations || [])])),
    };
}

// Restore from a backup file. Decks/folders/audio are merged by id (existing
// items are kept, missing ones are added and their files rewritten to the
// current document directory). Stats are merged so progress is never lost.
export async function importBackup(uri: string): Promise<ImportSummary> {
    const raw = await FileSystem.readAsStringAsync(uri);
    let backup: BackupPayload;
    try {
        backup = JSON.parse(raw);
    } catch {
        throw new Error('This file is not valid JSON');
    }
    if (!backup || (backup.app !== 'Sprig' && backup.app !== 'FlashMaster') || !backup.data) {
        throw new Error('This is not a Sprig backup');
    }

    const summary: ImportSummary = { decksAdded: 0, foldersAdded: 0, audioAdded: 0, statsMerged: false, groveMerged: false };

    // Card images first: decks reference them by file name from their card
    // text, so they have to exist before a restored deck is opened. Names are
    // generated (timestamp_seq.ext) and an existing file with the same name is
    // therefore the same image — never overwrite one.
    const imageEntries = Object.entries(backup.files?.images || {});
    if (imageEntries.length > 0) {
        await ensureDir(CARD_IMG_DIR);
        for (const [fileName, entry] of imageEntries) {
            if (fileName.includes('/') || fileName.includes('\\')) continue; // never escape the store
            const target = CARD_IMG_DIR + fileName;
            try {
                if ((await FileSystem.getInfoAsync(target)).exists) continue;
                await FileSystem.writeAsStringAsync(target, entry.content, { encoding: 'base64' });
            } catch (e) {
                console.warn('Restore: could not write card image', fileName, e);
            }
        }
    }

    // Decks
    const deckIds = new Set((await getDecks()).map(d => d.id));
    const decksDir = `${FileSystem.documentDirectory}decks/`;
    await ensureDir(decksDir);
    for (const d of backup.data.decks || []) {
        if (typeof d.id !== 'string' || !SAFE_ID_RE.test(d.id)) continue;
        if (deckIds.has(d.id)) continue;
        const entry = backup.files?.decks?.[d.id];
        if (!entry) continue; // no embedded file content -> can't restore
        const ext = entry.ext || (d.type === 'pdf' ? 'pdf' : 'csv');
        if (!DECK_EXTS.has(ext)) continue;
        const newUri = `${decksDir}${d.id}.${ext}`;
        try {
            await FileSystem.writeAsStringAsync(newUri, entry.content, entry.encoding === 'base64' ? { encoding: 'base64' } : undefined);
            await importDeckRecord({ ...d, uri: newUri });
            deckIds.add(d.id);
            summary.decksAdded++;
        } catch (e) {
            console.warn('Restore: could not write deck file', d.id, e);
        }
    }

    // Folders
    const folderIds = new Set((await getFolders()).map(f => f.id));
    for (const f of backup.data.folders || []) {
        if (folderIds.has(f.id)) continue;
        await importFolderRecord(f);
        folderIds.add(f.id);
        summary.foldersAdded++;
    }

    // Audio
    const audioIds = new Set((await getAudioFiles()).map(a => a.id));
    const audioDir = `${FileSystem.documentDirectory}audio/`;
    await ensureDir(audioDir);
    for (const a of backup.data.audioFiles || []) {
        if (typeof a.id !== 'string' || !SAFE_ID_RE.test(a.id)) continue;
        if (audioIds.has(a.id)) continue;
        const entry = backup.files?.audio?.[a.id];
        if (!entry) continue;
        const newUri = `${audioDir}${a.id}_${safeAudioFileName(a.name)}`;
        try {
            await FileSystem.writeAsStringAsync(newUri, entry.content, { encoding: 'base64' });
            await importAudioRecord({ ...a, uri: newUri });
            audioIds.add(a.id);
            summary.audioAdded++;
        } catch (e) {
            console.warn('Restore: could not write audio file', a.id, e);
        }
    }

    // PDF progress (imported fills gaps, existing wins)
    await mergePdfProgress(backup.data.pdfProgress || {});

    // Stats and grove economy: merged so a restore never takes progress
    // away. Strict reads (a failed read throws instead of looking like a
    // fresh install) and serialized against reviews writing the same rows.
    await serialized(async () => {
        const merged = mergeStats(await loadUserStats(), backup.data.stats);
        if (merged) {
            await saveUserStats(merged);
            summary.statsMerged = true;
        }
        const mergedGrove = mergeGrove(await loadGroveEconomy(), backup.data.grove);
        if (mergedGrove) {
            await saveGroveEconomy(mergedGrove);
            summary.groveMerged = true;
        }
    });

    // Preferences (only set ones the user hasn't already chosen). Older
    // backups use the pre-rename key names — map those onto the current ones.
    for (const [rawKey, v] of Object.entries(backup.data.prefs || {})) {
        const k = LEGACY_PREF_KEY_MAP[rawKey] || rawKey;
        const existing = await AsyncStorage.getItem(k);
        if (existing == null) await AsyncStorage.setItem(k, v);
    }

    return summary;
}
