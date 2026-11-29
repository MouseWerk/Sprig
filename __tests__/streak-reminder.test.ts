import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Notifications from 'expo-notifications';
import { nextStreakReminderDate, scheduleStreakReminder } from '@/utils/Notifications';
import { localDateKey, updateUserStats } from '@/utils/Storage';

// kv-only stand-in for the database (stats and grove rows).
const mockKv = new Map<string, string>();
const mockDb = {
    async getFirstAsync(sql: string, ...params: unknown[]) {
        if (/FROM kv WHERE key = \?/.test(sql)) {
            const value = mockKv.get(String(params[0]));
            return value === undefined ? null : { value };
        }
        throw new Error(`unexpected query: ${sql}`);
    },
    async runAsync(sql: string, ...params: unknown[]) {
        if (/INSERT OR REPLACE INTO kv/.test(sql)) {
            mockKv.set(String(params[0]), String(params[1]));
            return { changes: 1 };
        }
        throw new Error(`unexpected statement: ${sql}`);
    },
    async getAllAsync() { return []; },
};
jest.mock('@/utils/Database', () => ({ getDb: async () => mockDb }));
jest.mock('@/utils/Preferences', () => ({
    getPrefs: async () => ({ streakReminderEnabled: true, reminderHour: 19 }),
}));
const mockPermission = { status: 'granted' };
jest.mock('expo-notifications', () => ({
    AndroidImportance: { DEFAULT: 3 },
    SchedulableTriggerInputTypes: { DATE: 'date', DAILY: 'daily', TIME_INTERVAL: 'timeInterval' },
    setNotificationHandler: jest.fn(),
    getPermissionsAsync: jest.fn(async () => mockPermission),
    requestPermissionsAsync: jest.fn(async () => ({ status: 'denied' })),
    setNotificationChannelAsync: jest.fn(),
    scheduleNotificationAsync: jest.fn(async () => 'id-1'),
    cancelScheduledNotificationAsync: jest.fn(),
}));

const flush = () => new Promise(r => setTimeout(r, 0));
const scheduled = () => (Notifications.scheduleNotificationAsync as jest.Mock).mock.calls;

beforeEach(async () => {
    await AsyncStorage.clear();
    mockKv.clear();
    mockPermission.status = 'granted';
    jest.clearAllMocks();
});

describe('nextStreakReminderDate', () => {
    const at = (y: number, m: number, d: number, h: number) => new Date(y, m, d, h, 0, 0, 0);

    it('fires today when nothing has been studied yet and the hour is ahead', () => {
        expect(nextStreakReminderDate(19, {}, at(2026, 10, 28, 10))).toEqual(at(2026, 10, 28, 19));
    });

    it('skips today once a card was reviewed today', () => {
        const now = at(2026, 10, 28, 10);
        expect(nextStreakReminderDate(19, { [localDateKey(now)]: 3 }, now)).toEqual(at(2026, 10, 29, 19));
    });

    it('moves to tomorrow once the hour has passed', () => {
        expect(nextStreakReminderDate(19, {}, at(2026, 10, 28, 20))).toEqual(at(2026, 10, 29, 19));
    });
});

describe('scheduleStreakReminder', () => {
    // First: the module caches a granted permission once it has seen one
    it('never asks for permission with prompt: false', async () => {
        mockPermission.status = 'undetermined';
        await scheduleStreakReminder({ prompt: false });
        expect(Notifications.requestPermissionsAsync).not.toHaveBeenCalled();
        expect(scheduled()).toHaveLength(0);
    });

    it('schedules a one-shot date trigger, not a repeating daily one', async () => {
        await scheduleStreakReminder();
        expect(scheduled()).toHaveLength(1);
        expect(scheduled()[0][0].trigger.type).toBe('date');
    });

    it('moves the reminder past today after a review, and only once per day', async () => {
        await updateUserStats(1, 10, 4);
        await flush(); await flush(); await flush();
        expect(scheduled()).toHaveLength(1);
        const date: Date = scheduled()[0][0].trigger.date;
        expect(localDateKey(date) > localDateKey()).toBe(true);

        await updateUserStats(1, 10, 4);
        await flush(); await flush(); await flush();
        expect(scheduled()).toHaveLength(1);
        expect(Notifications.requestPermissionsAsync).not.toHaveBeenCalled();
    });
});
