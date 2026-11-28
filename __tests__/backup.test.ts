import { mergeGrove, mergeStats } from '@/utils/Backup';
import type { GroveEconomy, UserStats } from '@/utils/Storage';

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
