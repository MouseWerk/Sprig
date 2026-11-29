import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Notifications from 'expo-notifications';
import { AndroidImportance } from 'expo-notifications';
import { Platform } from 'react-native';
import { TranslationKey } from '../constants/translations';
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
}

async function hasNotificationPermission(): Promise<boolean> {
    if (permissionGranted === true) return true;
    try {
        const { status } = await Notifications.getPermissionsAsync();
        return status === 'granted';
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
        if (status !== 'granted') {
            const req = await Notifications.requestPermissionsAsync();
            status = req.status;
        }
        if (Platform.OS === 'android') {
            await Notifications.setNotificationChannelAsync('default', {
                name: await tNotif('notifChannelName'),
                importance: AndroidImportance.DEFAULT,
            });
        }
        permissionGranted = status === 'granted';
    } catch {
        permissionGranted = false;
    }
    return permissionGranted;
}

// Fire a notification after `seconds` warning that the focus plant wilted.
// Returns the scheduled id so it can be cancelled on a timely return.
export async function scheduleFocusWarning(seconds: number): Promise<string | null> {
    if (Platform.OS === 'web') return null;
    try {
        const granted = await ensureNotificationPermissions();
        if (!granted) return null;
        return await Notifications.scheduleNotificationAsync({
            content: {
                title: await tNotif('notifFocusWiltedTitle'),
                body: await tNotif('notifFocusWiltedBody'),
            },
            trigger: {
                type: Notifications.SchedulableTriggerInputTypes.TIME_INTERVAL,
                seconds: Math.max(1, Math.round(seconds)),
                repeats: false,
            },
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
export async function rearmStreakReminderOnLaunch(): Promise<void> {
    if (Platform.OS === 'web') return;
    try {
        const prefs = await getPrefs();
        if (!prefs.streakReminderEnabled) return;
        const { status } = await Notifications.getPermissionsAsync();
        if (status !== 'granted') return;
        await scheduleStreakReminder();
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

        const id = await Notifications.scheduleNotificationAsync({
            content: {
                title: await tNotif('notifStreakTitle'),
                body: await tNotif('notifStreakBody'),
            },
            trigger: {
                type: Notifications.SchedulableTriggerInputTypes.DATE,
                date: at,
            },
        });
        await AsyncStorage.setItem(STREAK_REMINDER_ID_KEY, id);
        await AsyncStorage.setItem(STREAK_REMINDER_AT_KEY, String(at.getTime()));
    } catch {
        // ignore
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
