import * as Notifications from 'expo-notifications';
import {
    ACTION_SNOOZE, ACTION_STUDY_NOW, FOCUS_THREAD, REMINDER_THREAD, STUDY_NOW_URL, STUDY_REMINDER_CATEGORY,
    listenForNotificationResponses, registerNotificationCategories, requestProvisionalNotifications,
    routeForNotificationResponse, scheduleBreakOver, scheduleFocusWarning, scheduleStreakReminder,
} from '@/utils/Notifications';

jest.mock('@/utils/Database', () => ({ getDb: async () => ({ getFirstAsync: async () => null, runAsync: async () => ({}), getAllAsync: async () => [] }) }));
jest.mock('@/utils/Preferences', () => ({
    getPrefs: async () => ({ streakReminderEnabled: true, reminderHour: 19 }),
}));
const mockPermission: { status: string; ios?: { status: number } } = { status: 'granted' };
let mockResponseListener: ((r: unknown) => void) | null = null;
jest.mock('expo-notifications', () => ({
    AndroidImportance: { DEFAULT: 3, HIGH: 4 },
    IosAuthorizationStatus: { NOT_DETERMINED: 0, DENIED: 1, AUTHORIZED: 2, PROVISIONAL: 3, EPHEMERAL: 4 },
    DEFAULT_ACTION_IDENTIFIER: 'expo.modules.notifications.actions.DEFAULT',
    SchedulableTriggerInputTypes: { DATE: 'date', DAILY: 'daily', TIME_INTERVAL: 'timeInterval' },
    setNotificationHandler: jest.fn(),
    setNotificationCategoryAsync: jest.fn(async () => null),
    getPermissionsAsync: jest.fn(async () => mockPermission),
    requestPermissionsAsync: jest.fn(async () => ({ status: 'undetermined', ios: { status: 3 } })),
    setNotificationChannelAsync: jest.fn(),
    scheduleNotificationAsync: jest.fn(async () => 'id-1'),
    cancelScheduledNotificationAsync: jest.fn(),
    dismissNotificationAsync: jest.fn(async () => undefined),
    addNotificationResponseReceivedListener: jest.fn((fn: (r: unknown) => void) => { mockResponseListener = fn; return { remove: jest.fn() }; }),
    getLastNotificationResponse: jest.fn(() => null),
    clearLastNotificationResponse: jest.fn(),
}));

const scheduled = () => (Notifications.scheduleNotificationAsync as jest.Mock).mock.calls;
const flush = () => new Promise(r => setTimeout(r, 0));

beforeEach(() => {
    jest.clearAllMocks();
    mockPermission.status = 'granted';
    delete mockPermission.ios;
});

describe('categories', () => {
    it('registers Study now (foreground) and Snooze (background) with localised titles', async () => {
        await registerNotificationCategories('de');
        const [id, actions] = (Notifications.setNotificationCategoryAsync as jest.Mock).mock.calls[0];
        expect(id).toBe(STUDY_REMINDER_CATEGORY);
        expect(actions).toEqual([
            expect.objectContaining({ identifier: ACTION_STUDY_NOW, buttonTitle: 'Jetzt lernen', options: { opensAppToForeground: true } }),
            expect.objectContaining({ identifier: ACTION_SNOOZE, buttonTitle: 'In einer Stunde erinnern', options: { opensAppToForeground: false } }),
        ]);
    });
});

describe('scheduled content', () => {
    it('gives the study reminder its category, thread and a study-now link', async () => {
        await scheduleStreakReminder();
        const content = scheduled()[0][0].content;
        expect(content.categoryIdentifier).toBe(STUDY_REMINDER_CATEGORY);
        expect(content.threadIdentifier).toBe(REMINDER_THREAD);
        expect(content.interruptionLevel).toBe('active');
        expect(content.data.url).toBe(STUDY_NOW_URL);
    });

    it('marks only the wilt warning time-sensitive', async () => {
        await scheduleFocusWarning(10);
        await scheduleBreakOver(300);
        const [wilt, breakOver] = scheduled().map(c => c[0]);
        expect(wilt.content.interruptionLevel).toBe('timeSensitive');
        expect(wilt.content.threadIdentifier).toBe(FOCUS_THREAD);
        expect(wilt.trigger.seconds).toBe(10);
        expect(breakOver.content.interruptionLevel).toBe('active');
        expect(breakOver.trigger.seconds).toBe(300);
    });

    it('never prompts from the background warning', async () => {
        mockPermission.status = 'undetermined';
        await scheduleFocusWarning(10);
        expect(Notifications.requestPermissionsAsync).not.toHaveBeenCalled();
    });
});

describe('provisional permission', () => {
    it('asks quietly when the user was never asked', async () => {
        mockPermission.status = 'undetermined';
        mockPermission.ios = { status: 0 };
        expect(await requestProvisionalNotifications()).toBe(true);
        expect(Notifications.requestPermissionsAsync).toHaveBeenCalledWith({
            ios: expect.objectContaining({ allowProvisional: true }),
        });
    });

    it('does not ask again after a denial', async () => {
        mockPermission.status = 'denied';
        mockPermission.ios = { status: 1 };
        expect(await requestProvisionalNotifications()).toBe(false);
        expect(Notifications.requestPermissionsAsync).not.toHaveBeenCalled();
    });

    it('lets a provisional grant schedule the reminder without a dialog', async () => {
        mockPermission.status = 'undetermined';
        mockPermission.ios = { status: 3 };
        await scheduleStreakReminder({ prompt: false });
        expect(scheduled()).toHaveLength(1);
        expect(Notifications.requestPermissionsAsync).not.toHaveBeenCalled();
    });
});

describe('responses', () => {
    const DEFAULT = 'expo.modules.notifications.actions.DEFAULT';

    it('routes taps and Study now to the link, Snooze to snoozing', () => {
        expect(routeForNotificationResponse(DEFAULT, { url: STUDY_NOW_URL })).toEqual({ kind: 'navigate', url: STUDY_NOW_URL });
        expect(routeForNotificationResponse(ACTION_STUDY_NOW, { url: STUDY_NOW_URL })).toEqual({ kind: 'navigate', url: STUDY_NOW_URL });
        expect(routeForNotificationResponse(ACTION_SNOOZE, { url: STUDY_NOW_URL })).toEqual({ kind: 'snooze' });
        expect(routeForNotificationResponse(DEFAULT, { kind: 'focus-wilted' })).toEqual({ kind: 'none' });
        expect(routeForNotificationResponse(DEFAULT, { url: 'https://example.com' })).toEqual({ kind: 'none' });
    });

    it('snoozes the reminder by an hour and handles each response once', async () => {
        const navigate = jest.fn();
        listenForNotificationResponses(navigate);
        const response = {
            actionIdentifier: ACTION_SNOOZE,
            notification: { request: { identifier: 'n-1', content: { data: { url: STUDY_NOW_URL } } } },
        };
        const before = Date.now();
        mockResponseListener!(response);
        mockResponseListener!(response);
        for (let i = 0; i < 5; i++) await flush();
        expect(scheduled()).toHaveLength(1);
        const at: Date = scheduled()[0][0].trigger.date;
        expect(at.getTime() - before).toBeGreaterThanOrEqual(59 * 60_000);
        expect(Notifications.dismissNotificationAsync).toHaveBeenCalledWith('n-1');
        expect(navigate).not.toHaveBeenCalled();
    });
});
