import { commitIncomingImport } from '@/utils/IncomingFile';
import { createEmptyDeck, deleteDeck, importCsvToDeck } from '@/utils/Storage';

jest.mock('expo-file-system/legacy', () => ({
    cacheDirectory: 'file:///cache/',
    deleteAsync: async () => { },
}));
jest.mock('@/utils/AnkiImport', () => ({ importApkg: jest.fn() }));
jest.mock('@/utils/SprigDeck', () => ({ importSprigDeck: jest.fn(), looksLikeZipBase64Head: () => false }));
jest.mock('@/utils/Storage', () => ({
    createEmptyDeck: jest.fn(async () => ({ id: '42' })),
    deleteDeck: jest.fn(async () => { }),
    importCsvToDeck: jest.fn(),
    saveAudioFile: jest.fn(),
    saveDeck: jest.fn(),
    getCachedData: jest.fn(async () => null),
}));

describe('commitIncomingImport (CSV)', () => {
    it('deletes the freshly created empty deck when the import throws', async () => {
        (importCsvToDeck as jest.Mock).mockRejectedValueOnce(new Error('unreadable'));
        await expect(commitIncomingImport(
            { kind: 'csv', tmpUri: 'file:///cache/incoming_1', suggestedName: 'x', sourceUrl: 'file:///x.csv' },
            'Deck', null,
        )).rejects.toThrow('unreadable');
        expect(createEmptyDeck).toHaveBeenCalled();
        expect(deleteDeck).toHaveBeenCalledWith('42');
    });
});
