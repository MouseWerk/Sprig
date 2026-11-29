import { Buffer } from 'buffer';
import { importApkg } from '@/utils/AnkiImport';
import { buildZip } from '@/utils/Zip';

// The .apkg under test lives in memory; reads honour position/length the way
// the ranged importer asks for them.
let mockApkg: Buffer = Buffer.alloc(0);
jest.mock('expo-file-system/legacy', () => ({
    documentDirectory: 'file:///docs/',
    EncodingType: { Base64: 'base64', UTF8: 'utf8' },
    getInfoAsync: async () => ({ exists: true, size: mockApkg.length }),
    readAsStringAsync: async (_uri: string, opts: { position?: number; length?: number }) => {
        const start = opts?.position ?? 0;
        const end = opts?.length !== undefined ? start + opts.length : mockApkg.length;
        return mockApkg.subarray(start, end).toString('base64');
    },
    makeDirectoryAsync: async () => { },
    writeAsStringAsync: async () => { },
}));
const mockOpenDatabase = jest.fn();
jest.mock('expo-sqlite', () => ({
    openDatabaseAsync: (...args: unknown[]) => mockOpenDatabase(...args),
    deleteDatabaseAsync: async () => { },
}));

const bytes = (s: string) => new Uint8Array(Buffer.from(s));

describe('importApkg', () => {
    it('rejects a modern export (anki21b + dummy anki2) as new-format instead of importing the dummy note', async () => {
        mockApkg = buildZip([
            { name: 'collection.anki2', data: bytes('dummy legacy collection: please update Anki') },
            { name: 'collection.anki21b', data: bytes('zstd data') },
            { name: 'media', data: bytes('zstd media') },
        ]);
        await expect(importApkg('file:///x.apkg', 'Deck', 'book', null)).rejects.toThrow('new-format');
        expect(mockOpenDatabase).not.toHaveBeenCalled();
    });
});
