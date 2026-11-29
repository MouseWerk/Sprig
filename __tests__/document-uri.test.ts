import { currentDocumentUri } from '@/utils/Storage';

const NOW = 'file:///var/mobile/Containers/Data/Application/NEW-UUID/Documents/';

describe('currentDocumentUri (iOS container moves on update)', () => {
    it('maps a URI from an old container onto the current Documents directory', () => {
        expect(currentDocumentUri('file:///var/mobile/Containers/Data/Application/OLD-UUID/Documents/decks/17.pdf', NOW))
            .toBe(NOW + 'decks/17.pdf');
        expect(currentDocumentUri('file:///var/mobile/Containers/Data/Application/OLD-UUID/Documents/audio/5_talk.mp3', NOW))
            .toBe(NOW + 'audio/5_talk.mp3');
    });
    it('leaves current, non-file and non-Documents URIs alone', () => {
        expect(currentDocumentUri(NOW + 'decks/1.csv', NOW)).toBe(NOW + 'decks/1.csv');
        expect(currentDocumentUri('content://com.android.providers/document/1', NOW)).toBe('content://com.android.providers/document/1');
        expect(currentDocumentUri('file:///data/user/0/com.mousewerk.sprig/files/decks/1.csv', NOW)).toBe('file:///data/user/0/com.mousewerk.sprig/files/decks/1.csv');
        expect(currentDocumentUri('', NOW)).toBe('');
    });
});
