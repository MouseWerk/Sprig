import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Notifications from 'expo-notifications';
import { AndroidImportance, IosAuthorizationStatus } from 'expo-notifications';
import { Platform } from 'react-native';
import { Language, TranslationKey } from '../constants/translations';
import { getAppLanguage, translate } from './AppLanguage';
import { getPrefs } from './Preferences';
import { getUserStats, localDateKey, subscribeStatsSaved, type UserStats } from './Storage';
import { migrateKey } from './StorageMigration';

// All calls are wrapped so a missing permission, an unsupported platform
// (web / Expo Go limitations), or any native error can never crash a study
// session — notifications are a nice-to-have, not load-bearing.

const STREAK_REMINDER_ID_KEY = 'sprig_streak_reminder_id';
// When the pending one-shot reminder fires (epoch ms), to skip re-arming an
// unchanged reminder after every review.
const STREAK_REMINDER_AT_KEY = 'sprig_streak_reminder_at';
const LEGACY_STREAK_REMINDER_ID_KEY = 'csvtudyapp_streak_reminder_id';
let handlerConfigured = false;
let permissionGranted: boolean | null = null;

// Categories carry the action buttons (long-press a notification on iOS,
// expand it on Android). Threads group Sprig's notifications by topic in
// Notification Center; Android channels do the same job there.
export const STUDY_REMINDER_CATEGORY = 'sprig-study-reminder';
export const ACTION_STUDY_NOW = 'study-now';
export const ACTION_SNOOZE = 'snooze';
export const REMINDER_THREAD = 'sprig-reminders';
export const FOCUS_THREAD = 'sprig-focus';
const REMINDER_CHANNEL = 'default';
const FOCUS_CHANNEL = 'focus';
export const SNOOZE_MINUTES = 60;
// Opens today's plan straight into a study session (see app/study.tsx).
export const STUDY_NOW_URL = '/study?today=1';

// Scheduled notifications fire outside any component tree, so there's no
// LanguageProvider to pull `t()` from. getAppLanguage applies the same rule
// as the app: the saved choice, else the device language — a German phone
// whose user never touched the setting used to get English notifications.
async function tNotif(key: TranslationKey): Promise<string> {
    return translate(await getAppLanguage(), key);
}

function configureHandler() {
    if (handlerConfigured) return;
    handlerConfigured = true;
    try {
        Notifications.setNotificationHandler({
            handleNotification: async () => ({
                shouldShowBanner: true,
                shouldShowList: true,
                shouldPlaySound: true,
                shouldSetBadge: false,
            }),
        });
    } catch {
        // ignore
    }
    registerNotificationCategories().catch(() => { });
}

// Button titles are localised, so the categories are (re)registered with the
// app's language on launch and whenever the user switches it.
export async function registerNotificationCategories(language?: Language): Promise<void> {
    if (Platform.OS === 'web') return;
    try {
        const lang = language ?? await getAppLanguage();
        await Notifications.setNotificationCategoryAsync(STUDY_REMINDER_CATEGORY, [
            {
                identifier: ACTION_STUDY_NOW,
                buttonTitle: translate(lang, 'notifActionStudyNow'),
                options: { opensAppToForeground: true },
            },
            {
                identifier: ACTION_SNOOZE,
                buttonTitle: translate(lang, 'notifActionSnooze'),
                // Handled without bringing the app forward.
                options: { opensAppToForeground: false },
            },
        ]);
    } catch {
        // ignore — the reminder still works without its buttons
    }
}

// Android: a notification aimed at a channel that doesn't exist is dropped,
// so every scheduling path makes sure both exist first (creating a channel
// needs no permission and is idempotent).
let channelsReady: Promise<void> | null = null;
function ensureAndroidChannels(): Promise<void> {
    if (Platform.OS !== 'android') return Promise.resolve();
    channelsReady ??= (async () => {
        await Notifications.setNotificationChannelAsync(REMINDER_CHANNEL, {
            name: await tNotif('notifChannelName'),
            importance: AndroidImportance.DEFAULT,
        });
        await Notifications.setNotificationChannelAsync(FOCUS_CHANNEL, {
            name: await tNotif('notifChannelFocusName'),
            importance: AndroidImportance.HIGH,
        });
    })().catch(() => { channelsReady = null; });
    return channelsReady;
}

// What iOS calls provisional: delivered quietly to Notification Center, with
// Keep / Turn Off buttons, without ever having shown the permission dialog.
// expo-notifications reports it as 'undetermined', so look at the iOS detail.
function isProvisional(perm: Notifications.NotificationPermissionsStatus): boolean {
    return Platform.OS === 'ios' && perm.ios?.status === IosAuthorizationStatus.PROVISIONAL;
}

// Allowed to schedule at all: a full grant or a provisional one.
async function hasNotificationPermission(): Promise<boolean> {
    if (permissionGranted === true) return true;
    try {
        const perm = await Notifications.getPermissionsAsync();
        return perm.status === 'granted' || isProvisional(perm);
    } catch {
        return false;
    }
}

// iOS only, never shows a dialog: when the user hasn't been asked yet, ask
// for provisional delivery so the daily reminder can arrive quietly and let
// them decide from the notification itself. The full dialog stays with the
// moments that need banners (a focus session) or that the user chose
// (finishing a session, turning the reminder on).
export async function requestProvisionalNotifications(): Promise<boolean> {
    if (Platform.OS !== 'ios') return false;
    try {
        const perm = await Notifications.getPermissionsAsync();
        if (perm.status === 'granted' || isProvisional(perm)) return true;
        if (perm.ios?.status !== IosAuthorizationStatus.NOT_DETERMINED) return false;
        configureHandler();
        const req = await Notifications.requestPermissionsAsync({
            ios: { allowAlert: true, allowSound: true, allowBadge: false, allowProvisional: true },
        });
        return req.status === 'granted' || isProvisional(req);
    } catch {
        return false;
    }
}

export async function ensureNotificationPermissions(): Promise<boolean> {
    if (Platform.OS === 'web') return false;
    // Only a grant is cached. Caching a denial too would mean a user who says
    // no, then turns notifications on in the system settings, gets nothing
    // until the app is restarted — and re-asking after a denial never shows a
    // second system prompt anyway.
    if (permissionGranted === true) return true;
    try {
        configureHandler();
        const current = await Notifications.getPermissionsAsync();
        let status = current.status;
        // Provisional counts as not yet asked: this is the contextual moment
        // to show the real dialog. No badge — Sprig never sets one.
        if (status !== 'granted') {
            const req = await Notifications.requestPermissionsAsync({
                ios: { allowAlert: true, allowSound: true, allowBadge: false },
            });
            status = req.status;
        }
        await ensureAndroidChannels();
        permissionGranted = status === 'granted';
    } catch {
        permissionGranted = false;
    }
    return permissionGranted;
}

function inSeconds(seconds: number, channelId: string): Notifications.TimeIntervalTriggerInput {
    return {
        type: Notifications.SchedulableTriggerInputTypes.TIME_INTERVAL,
        seconds: Math.max(1, Math.round(seconds)),
        repeats: false,
        channelId,
    };
}

// Fire a notification after `seconds` warning that the focus plant wilted.
// Returns the scheduled id so it can be cancelled on a timely return.
// Time-sensitive: it is about a running session that just ended, so it may
// break through a Focus mode — the one Sprig notification that justifies it.
export async function scheduleFocusWarning(seconds: number): Promise<string | null> {
    if (Platform.OS === 'web') return null;
    try {
        if (!(await hasNotificationPermission())) return null;
        await ensureAndroidChannels();
        return await Notifications.scheduleNotificationAsync({
            content: {
                title: await tNotif('notifFocusWiltedTitle'),
                body: await tNotif('notifFocusWiltedBody'),
                threadIdentifier: FOCUS_THREAD,
                interruptionLevel: 'timeSensitive',
                data: { kind: 'focus-wilted' },
            },
            trigger: inSeconds(seconds, FOCUS_CHANNEL),
        });
    } catch {
        return null;
    }
}

// The end of a focus break, for when the user put the phone down meanwhile.
// Plain 'active': a break running out is no reason to break through a Focus.
export async function scheduleBreakOver(seconds: number): Promise<string | null> {
    if (Platform.OS === 'web') return null;
    try {
        if (!(await hasNotificationPermission())) return null;
        await ensureAndroidChannels();
        return await Notifications.scheduleNotificationAsync({
            content: {
                title: await tNotif('notifBreakOverTitle'),
                body: await tNotif('notifBreakOverBody'),
                threadIdentifier: FOCUS_THREAD,
                interruptionLevel: 'active',
                data: { kind: 'break-over' },
            },
            trigger: inSeconds(seconds, FOCUS_CHANNEL),
        });
    } catch {
        return null;
    }
}

// Drops every notification this app has scheduled with the OS and forgets the
// cached permission. Needed by the full data wipe: that clears AsyncStorage,
// including the stored reminder id, so afterwards nothing could ever cancel
// the daily reminder again and it would keep firing forever.
export async function cancelAllNotifications(): Promise<void> {
    permissionGranted = null;
    if (Platform.OS === 'web') return;
    try {
        await Notifications.cancelAllScheduledNotificationsAsync();
    } catch {
        // ignore
    }
}

export async function cancelNotification(id: string | null): Promise<void> {
    if (!id) return;
    try {
        await Notifications.cancelScheduledNotificationAsync(id);
    } catch {
        // ignore
    }
}

// Cancel any pending streak reminder (used when the user disables it)
export async function cancelStreakReminder(): Promise<void> {
    try {
        const prevId = await migrateKey(LEGACY_STREAK_REMINDER_ID_KEY, STREAK_REMINDER_ID_KEY);
        if (prevId) {
            await cancelNotification(prevId);
            await AsyncStorage.removeItem(STREAK_REMINDER_ID_KEY);
        }
        await AsyncStorage.removeItem(STREAK_REMINDER_AT_KEY);
    } catch {
        // ignore
    }
}

// The next time the study reminder should fire: the reminder hour today if
// that is still ahead and nothing has been studied today, else tomorrow.
export function nextStreakReminderDate(
    reminderHour: number,
    dailyReviews: UserStats['dailyReviews'],
    now: Date = new Date()
): Date {
    const hour = Math.max(0, Math.min(23, Math.round(reminderHour)));
    const at = new Date(now.getFullYear(), now.getMonth(), now.getDate(), hour, 0, 0, 0);
    const studiedToday = (dailyReviews?.[localDateKey(now)] ?? 0) > 0;
    if (studiedToday || at.getTime() <= now.getTime()) at.setDate(at.getDate() + 1);
    return at;
}

// On Android the app deliberately drops expo-notifications' BOOT_COMPLETED
// receiver (see plugins/withoutBootCompletedForegroundServices.js), so a
// reboot silently clears the daily reminder's alarm. Re-arm it on every app
// launch instead — but only when notifications are already granted, so this
// never surfaces the system permission prompt on its own; that stays with
// the moments that already ask (finishing a session, toggling the setting).
//
// The reminder is a one-shot (see scheduleStreakReminder), so it needs the
// same re-arm on iOS too once it has fired.
//
// On iOS a user who was never asked gets provisional (quiet) delivery here,
// which shows no dialog either.
export async function rearmStreakReminderOnLaunch(): Promise<void> {
    if (Platform.OS === 'web') return;
    try {
        configureHandler();
        const prefs = await getPrefs();
        if (!prefs.streakReminderEnabled) return;
        if (!(await hasNotificationPermission()) && !(await requestProvisionalNotifications())) return;
        await armStreakReminder({ prompt: false });
    } catch {
        // ignore — nice-to-have
    }
}

// Keep the "study reminder" in sync with the preferences and today's
// progress: one notification at the user's chosen hour on the next day that
// hasn't been studied yet, replacing any previously scheduled one. A
// repeating DAILY trigger used to fire even after a full session that day.
// No-op (and clears any pending one) when the preference is off.
// Idempotent — safe to call after every study session or settings change;
// it is also re-armed whenever stats are saved (see below) and on launch.
// `prompt: false` only (re)schedules when permission was already granted — used
// mid-session so the system dialog never interrupts a card. The first ask happens
// at the end of a session or when the user turns the reminder on in Settings.
export async function scheduleStreakReminder({ prompt = true }: { prompt?: boolean } = {}): Promise<void> {
    await armStreakReminder({ prompt });
}

async function armStreakReminder({ prompt, stats, onlyIfChanged = false }: { prompt: boolean; stats?: UserStats; onlyIfChanged?: boolean }): Promise<void> {
    if (Platform.OS === 'web') return;
    try {
        const prefs = await getPrefs();
        if (!prefs.streakReminderEnabled) {
            if (!onlyIfChanged) await cancelStreakReminder();
            return;
        }
        const granted = prompt ? await ensureNotificationPermissions() : await hasNotificationPermission();
        if (!granted) return;

        const { dailyReviews } = stats ?? await getUserStats();
        const at = nextStreakReminderDate(prefs.reminderHour, dailyReviews);

        const prevId = await migrateKey(LEGACY_STREAK_REMINDER_ID_KEY, STREAK_REMINDER_ID_KEY);
        if (onlyIfChanged && prevId && (await AsyncStorage.getItem(STREAK_REMINDER_AT_KEY)) === String(at.getTime())) {
            return;
        }
        if (prevId) {
            await cancelNotification(prevId);
        }

        await scheduleReminderAt(at);
    } catch {
        // ignore
    }
}

async function scheduleReminderAt(at: Date): Promise<void> {
    await ensureAndroidChannels();
    const id = await Notifications.scheduleNotificationAsync({
        content: {
            title: await tNotif('notifStreakTitle'),
            body: await tNotif('notifStreakBody'),
            categoryIdentifier: STUDY_REMINDER_CATEGORY,
            threadIdentifier: REMINDER_THREAD,
            interruptionLevel: 'active',
            data: { kind: 'streak-reminder', url: STUDY_NOW_URL },
        },
        trigger: {
            type: Notifications.SchedulableTriggerInputTypes.DATE,
            date: at,
            channelId: REMINDER_CHANNEL,
        },
    });
    await AsyncStorage.setItem(STREAK_REMINDER_ID_KEY, id);
    await AsyncStorage.setItem(STREAK_REMINDER_AT_KEY, String(at.getTime()));
}

// "Remind me in an hour": the same reminder, SNOOZE_MINUTES from now. It
// replaces the stored one; the next stats save or launch moves it back to
// the regular hour once the user has studied.
export async function snoozeStreakReminder(now: Date = new Date()): Promise<void> {
    if (Platform.OS === 'web') return;
    try {
        const prevId = await migrateKey(LEGACY_STREAK_REMINDER_ID_KEY, STREAK_REMINDER_ID_KEY);
        if (prevId) await cancelNotification(prevId);
        await scheduleReminderAt(new Date(now.getTime() + SNOOZE_MINUTES * 60_000));
    } catch {
        // ignore
    }
}

export type NotificationRoute = { kind: 'navigate'; url: string } | { kind: 'snooze' } | { kind: 'none' };

// Pure: what a tap or an action button on one of Sprig's notifications does.
// Tapping the focus notifications only needs to bring the app back, where
// the focus screen is still open.
export function routeForNotificationResponse(actionIdentifier: string, data: Record<string, unknown> | undefined): NotificationRoute {
    if (actionIdentifier === ACTION_SNOOZE) return { kind: 'snooze' };
    if (actionIdentifier === Notifications.DEFAULT_ACTION_IDENTIFIER || actionIdentifier === ACTION_STUDY_NOW) {
        const url = typeof data?.url === 'string' ? data.url : null;
        if (url && url.startsWith('/')) return { kind: 'navigate', url };
    }
    return { kind: 'none' };
}

const handledResponses = new Set<string>();

// Wires up notification taps and action buttons; call once from the root
// layout. `navigate` is the router's push. Also replays the response that
// cold-started the app, which fires before any listener exists.
export function listenForNotificationResponses(navigate: (url: string) => void): () => void {
    if (Platform.OS === 'web') return () => { };
    const handle = (response: Notifications.NotificationResponse | null) => {
        if (!response) return;
        const key = `${response.notification.request.identifier}:${response.actionIdentifier}`;
        if (handledResponses.has(key)) return;
        handledResponses.add(key);
        const route = routeForNotificationResponse(response.actionIdentifier, response.notification.request.content.data);
        if (route.kind === 'snooze') {
            snoozeStreakReminder().catch(() => { });
            Notifications.dismissNotificationAsync(response.notification.request.identifier).catch(() => { });
        } else if (route.kind === 'navigate') {
            navigate(route.url);
        }
        try { Notifications.clearLastNotificationResponse(); } catch { /* ignore */ }
    };
    try {
        configureHandler();
        const sub = Notifications.addNotificationResponseReceivedListener(handle);
        handle(Notifications.getLastNotificationResponse());
        return () => sub.remove();
    } catch {
        return () => { };
    }
}

// Every saved stats record (a review, an undo, a restore) may change whether
// today counts as studied: move the reminder accordingly. Never prompts, and
// leaves an unchanged reminder alone so a session's swipes don't each
// reschedule it.
let rearmChain: Promise<void> = Promise.resolve();
subscribeStatsSaved(stats => {
    rearmChain = rearmChain.then(() => armStreakReminder({ prompt: false, stats, onlyIfChanged: true }));
});
