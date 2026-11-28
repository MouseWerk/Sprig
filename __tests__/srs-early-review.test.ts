import { nextSrsState, updateCardSRS, type SRSCardData } from '@/utils/Storage';

// In-memory srs table for updateCardSRS (the path typing mode grades through).
const mockSrs = new Map<string, { interval: number; repetition: number; ease_factor: number; next_review: string }>();
const mockDb = {
    async getFirstAsync(sql: string, ...params: unknown[]) {
        if (/FROM srs WHERE deck_id = \? AND card_index = \?/.test(sql)) {
            return mockSrs.get(`${params[0]}:${params[1]}`) ?? null;
        }
        throw new Error(`unexpected query: ${sql}`);
    },
    async runAsync(sql: string, ...params: unknown[]) {
        if (/INTO srs/.test(sql)) {
            const [deckId, idx, interval, repetition, ease_factor, next_review] = params as [string, number, number, number, number, string];
            mockSrs.set(`${deckId}:${idx}`, { interval, repetition, ease_factor, next_review });
            return { changes: 1 };
        }
        throw new Error(`unexpected statement: ${sql}`);
    },
};
jest.mock('@/utils/Database', () => ({ getDb: async () => mockDb }));

beforeEach(() => mockSrs.clear());

describe('early review does not inflate SM-2 intervals', () => {
    it('keeps the schedule when a not-yet-due card is graded Good again (Study Again)', () => {
        const first = nextSrsState(4, undefined);
        expect(first.interval).toBe(1);
        const again = nextSrsState(4, first);
        expect(again).toEqual(first);
        expect(nextSrsState(5, again)).toEqual(first);
    });

    it('still applies a lapse on a not-due card', () => {
        const mature: SRSCardData = { interval: 30, repetition: 5, easeFactor: 2.5, nextReview: new Date(Date.now() + 10 * 86_400_000).toISOString() };
        const lapsed = nextSrsState(0, mature);
        expect(lapsed.interval).toBe(1);
        expect(lapsed.repetition).toBe(0);
    });

    it('advances a card that is due as before', () => {
        const due: SRSCardData = { interval: 1, repetition: 1, easeFactor: 2.5, nextReview: new Date(Date.now() - 86_400_000).toISOString() };
        expect(nextSrsState(4, due).interval).toBe(6);
    });

    it('updateCardSRS: Good, Good, Good in one evening stays at one day', async () => {
        await updateCardSRS('d1', 0, 4);
        await updateCardSRS('d1', 0, 4);
        await updateCardSRS('d1', 0, 4);
        expect(mockSrs.get('d1:0')).toMatchObject({ interval: 1, repetition: 1 });
    });
});
