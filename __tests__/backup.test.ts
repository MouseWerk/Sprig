import { createBackup, importBackup, mergeGrove, mergeStats } from '@/utils/Backup';
import type { GroveEconomy, UserStats } from '@/utils/Storage';

// In-memory files (content + reported size) and a stubbed library for
// createBackup. jest.mock factories are hoisted; they read the mock* state
// only when called.
const mockFiles = new Map<string, { content: string; size: number }>();
const mockLibrary = { decks: [] as unknown[], audio: [] as unknown[] };
jest.mock('expo-file-system/legacy', () => ({
    documentDirectory: 'file:///docs/',
    cacheDirectory: 'file:///cache/',
    EncodingType: { Base64: 'base64', UTF8: 'utf8' },
    getInfoAsync: async (uri: string) => {
        const f = mockFiles.get(uri);
        return f ? { exists: true, size: f.size } : { exists: false };
    },
    readDirectoryAsync: async () => [],
    makeDirectoryAsync: async () => { },
    readAsStringAsync: async (uri: string) => {
        const f = mockFiles.get(uri);
        if (!f) throw new Error('ENOENT');
        return f.content;
    },
    writeAsStringAsync: async (uri: string, content: string) => { mockFiles.set(uri, { content, size: content.length }); },
}));
jest.mock('@/utils/CardImages', () => ({ CARD_IMG_DIR: 'file:///docs/cardimg/' }));
jest.mock('@/utils/Storage', () => ({
    ...jest.requireActual('@/utils/Storage'),
    getDecks: async () => mockLibrary.decks,
    getFolders: async () => [],
    getAudioFiles: async () => mockLibrary.audio,
    getPdfProgressMap: async () => ({}),
    loadUserStats: async () => null,
    loadGroveEconomy: async () => null,
    importDeckRecord: async () => { },
    importAudioRecord: async () => { },
    importFolderRecord: async () => { },
    mergePdfProgress: async () => { },
}));

const stats = (over: Partial<UserStats>): UserStats => ({
    totalCardsReviewed: 0, totalStudyTime: 0, lastStudyDate: '', currentStreak: 0,
    longestStreak: 0, achievements: [], ...over,
});
const econ = (over: Partial<GroveEconomy> = {}): GroveEconomy => ({
    dew: 0, lastCollectedAt: 0, burstDate: '', burstDewToday: 0,
    boostUntil: 0, seeds: 0, harvests: {}, speciesOverrides: {}, lastStages: {},
    planters: {}, ownedDecorations: [], equippedDecorations: [], ...over,
} as GroveEconomy);

describe('backup merge', () => {
    it('takes the current streak from the side that studied more recently', () => {
        const device = stats({ lastStudyDate: '2026-11-28', currentStreak: 2, longestStreak: 40 });
        const oldBackup = stats({ lastStudyDate: '2026-09-01', currentStreak: 40, longestStreak: 40 });
        expect(mergeStats(device, oldBackup)!.currentStreak).toBe(2);
        expect(mergeStats(oldBackup, device)!.currentStreak).toBe(2);
        expect(mergeStats(device, oldBackup)!.longestStreak).toBe(40);
        expect(mergeStats(device, oldBackup)!.lastStudyDate).toBe('2026-11-28');
    });

    it('keeps the device\'s dew instead of resurrecting spent dew from the backup', () => {
        const merged = mergeGrove(econ({ dew: 30, seeds: 1 }), econ({ dew: 900, seeds: 3 }));
        expect(merged!.dew).toBe(30);
        expect(merged!.seeds).toBe(3);
    });
});

describe('createBackup', () => {
    const MB = 1024 * 1024;
    beforeEach(() => {
        mockFiles.clear();
        mockFiles.set('file:///docs/decks/1.csv', { content: '"q","a"', size: 7 });
        mockFiles.set('file:///docs/decks/2.pdf', { content: 'UERG', size: 2 * MB });
        mockFiles.set('file:///docs/audio/3_lecture.m4a', { content: 'big', size: 80 * MB });
        mockFiles.set('file:///docs/audio/4_short.m4a', { content: 'small', size: 1 * MB });
        mockLibrary.decks = [
            { id: '1', name: 'Words', type: 'csv', uri: 'file:///docs/decks/1.csv' },
            { id: '2', name: 'Script', type: 'pdf', uri: 'file:///docs/decks/2.pdf' },
        ];
        mockLibrary.audio = [
            { id: '3', name: 'Lecture', uri: 'file:///docs/audio/3_lecture.m4a' },
            { id: '4', name: 'Short', uri: 'file:///docs/audio/4_short.m4a' },
        ];
    });

    it('leaves out media over the size limit and reports it', async () => {
        const { uri, skipped } = await createBackup();
        expect(skipped).toEqual(['Lecture']);
        const payload = JSON.parse(mockFiles.get(uri)!.content);
        expect(Object.keys(payload.files.audio)).toEqual(['4']);
        expect(Object.keys(payload.files.decks).sort()).toEqual(['1', '2']);
    });

    it('stops adding media once the total cap is reached', async () => {
        for (let i = 0; i < 8; i++) {
            mockFiles.set(`file:///docs/audio/a${i}.m4a`, { content: 'x', size: 45 * MB });
        }
        mockLibrary.audio = Array.from({ length: 8 }, (_, i) => ({ id: `a${i}`, name: `Track ${i}`, uri: `file:///docs/audio/a${i}.m4a` }));
        const { skipped } = await createBackup();
        // 2 MB PDF + 6 x 45 MB fit under 300 MB; the 7th and 8th do not
        expect(skipped).toEqual(['Track 6', 'Track 7']);
    });
});

describe('importBackup', () => {
    beforeEach(() => {
        mockFiles.clear();
        mockLibrary.decks = [];
        mockLibrary.audio = [];
    });

    it('skips deck and audio entries whose id or extension would escape their directory', async () => {
        const backup = {
            app: 'Sprig', version: 2, exportedAt: '',
            data: {
                decks: [
                    { id: '../../evil', name: 'x', type: 'csv' },
                    { id: '5', name: 'bad ext', type: 'csv' },
                    { id: '17000000000001', name: 'ok', type: 'csv' },
                ],
                folders: [],
                audioFiles: [{ id: '../a', name: 'a' }, { id: '9', name: 'fine' }],
                pdfProgress: {}, stats: null, prefs: {}, grove: null,
            },
            files: {
                decks: {
                    '../../evil': { ext: 'csv', encoding: 'utf8', content: 'pwn' },
                    '5': { ext: 'js/../../x', encoding: 'utf8', content: 'pwn' },
                    '17000000000001': { ext: 'csv', encoding: 'utf8', content: '"q","a"' },
                },
                audio: {
                    '../a': { ext: '', encoding: 'base64', content: 'AA==' },
                    '9': { ext: '', encoding: 'base64', content: 'AA==' },
                },
            },
        };
        mockFiles.set('file:///cache/b.json', { content: JSON.stringify(backup), size: 0 });
        const summary = await importBackup('file:///cache/b.json');
        expect(summary.decksAdded).toBe(1);
        expect(summary.audioAdded).toBe(1);
        const written = [...mockFiles.keys()].filter(k => k !== 'file:///cache/b.json').sort();
        expect(written).toEqual(['file:///docs/audio/9_fine', 'file:///docs/decks/17000000000001.csv']);
    });

    it('restores the rest when a media file was left out of the backup', async () => {
        const backup = {
            app: 'Sprig', version: 2, exportedAt: '',
            data: {
                decks: [{ id: '1', name: 'pdf', type: 'pdf' }, { id: '2', name: 'csv', type: 'csv' }],
                folders: [], audioFiles: [{ id: '3', name: 'long' }],
                pdfProgress: {}, stats: null, prefs: {}, grove: null,
            },
            files: { decks: { '2': { ext: 'csv', encoding: 'utf8', content: '"q","a"' } }, audio: {}, images: {} },
        };
        mockFiles.set('file:///cache/b.json', { content: JSON.stringify(backup), size: 0 });
        const summary = await importBackup('file:///cache/b.json');
        expect(summary).toMatchObject({ decksAdded: 1, audioAdded: 0 });
    });
});
