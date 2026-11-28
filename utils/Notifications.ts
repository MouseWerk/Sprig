import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Notifications from 'expo-notifications';
import { AndroidImportance } from 'expo-notifications';
import { Platform } from 'react-native';
import { TranslationKey } from '../constants/translations';
import { getAppLanguage, translate } from './AppLanguage';
import { getPrefs } from './Preferences';
import { migrateKey } from './StorageMigration';

// All calls are wrapped so a missing permission, an unsupported platform
// (web / Expo Go limitations), or any native error can never crash a study
// session — notifications are a nice-to-have, not load-bearing.

const STREAK_REMINDER_ID_KEY = 'sprig_streak_reminder_id';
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
    } catch {
        // ignore
    }
}

// On Android the app deliberately drops expo-notifications' BOOT_COMPLETED
// receiver (see plugins/withoutBootCompletedForegroundServices.js), so a
// reboot silently clears the daily reminder's alarm. Re-arm it on every app
// launch instead — but only when notifications are already granted, so this
// never surfaces the system permission prompt on its own; that stays with
// the moments that already ask (finishing a session, toggling the setting).
export async function rearmStreakReminderOnLaunch(): Promise<void> {
    if (Platform.OS !== 'android') return;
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

// Keep the daily "study reminder" in sync with the preferences: a repeating
// notification at the user's chosen hour, replacing any previously scheduled
// one. No-op (and clears any pending one) when the preference is off.
// Idempotent — safe to call after every study session or settings change.
// `prompt: false` only (re)schedules when permission was already granted — used
// mid-session so the system dialog never interrupts a card. The first ask happens
// at the end of a session or when the user turns the reminder on in Settings.
export async function scheduleStreakReminder({ prompt = true }: { prompt?: boolean } = {}): Promise<void> {
    if (Platform.OS === 'web') return;
    try {
        const prefs = await getPrefs();
        if (!prefs.streakReminderEnabled) {
            await cancelStreakReminder();
            return;
        }
        const granted = prompt ? await ensureNotificationPermissions() : await hasNotificationPermission();
        if (!granted) return;

        const prevId = await migrateKey(LEGACY_STREAK_REMINDER_ID_KEY, STREAK_REMINDER_ID_KEY);
        if (prevId) {
            await cancelNotification(prevId);
        }

        const id = await Notifications.scheduleNotificationAsync({
            content: {
                title: await tNotif('notifStreakTitle'),
                body: await tNotif('notifStreakBody'),
            },
            trigger: {
                type: Notifications.SchedulableTriggerInputTypes.DAILY,
                hour: Math.max(0, Math.min(23, Math.round(prefs.reminderHour))),
                minute: 0,
            },
        });
        await AsyncStorage.setItem(STREAK_REMINDER_ID_KEY, id);
    } catch {
        // ignore
    }
}
