import { useCustomTheme } from '@/components/ThemeProvider';
import { useConfirm } from '@/components/ui/ConfirmDialog';
import { useToast } from '@/components/ui/Toast';
import { useLanguage } from '@/contexts/LanguageContext';
import { readableColumn, useAdaptiveLayout } from '@/hooks/use-adaptive-layout';
import { useThemeColor } from '@/hooks/use-theme-color';
import { replayOnboarding } from '@/components/Onboarding';
import { SprigLogo } from '@/components/SprigLogo';
import { createBackup, importBackup } from '@/utils/Backup';
import { cancelAllNotifications, cancelStreakReminder, scheduleStreakReminder } from '@/utils/Notifications';
import { blankAllPinnedWidgets } from '@/utils/PinnedDeck';
import { CARD_TEXT_SCALE_OPTIONS, DAILY_GOAL_OPTIONS, FOCUS_MINUTES_OPTIONS, HomeSectionId, Preferences, REMINDER_HOUR_MAX, REMINDER_HOUR_MIN, STUDY_SESSION_LENGTH_OPTIONS, getPrefsSync, resetPrefsCache, setPref, subscribePrefs } from '@/utils/Preferences';
import { clearCardCache, wipeAllData } from '@/utils/Storage';
import { getWebServerCode, getWebServerLog, getWebServerUrl, isWebServerRunning, isWebServerSupported, startWebServer, stopWebServer } from '@/utils/WebServer';
import { STORE_URLS } from '@/constants/store';
import AsyncStorage from '@react-native-async-storage/async-storage';
import Constants from 'expo-constants';
import * as DocumentPicker from 'expo-document-picker';
import { Stack, useRouter } from 'expo-router';
import * as Sharing from 'expo-sharing';
import { Bell, ChevronDown, ChevronRight, ChevronUp, Clock, Coffee, Database, DownloadCloud, Eye, EyeOff, Github, Globe, Hash, Info, KeyRound, Layers, Leaf, Monitor, Moon, PlayCircle, ScrollText, Sprout, ShieldCheck, Smartphone, Star, Sun, Target, Timer, Trash2, UploadCloud, Vibrate, Wifi } from 'lucide-react-native';
import { DiscordIcon } from '@/components/DiscordIcon';
import { TranslationKey } from '@/constants/translations';
import React, { useEffect, useState } from 'react';
import { Linking, Platform, ScrollView, Share, StyleSheet, Switch, Text, TouchableOpacity, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

const HOME_SECTION_META: Record<HomeSectionId, { icon: typeof Sprout; labelKey: TranslationKey }> = {
  grove: { icon: Sprout, labelKey: 'homeGroveTitle' },
  focus: { icon: Leaf, labelKey: 'homeFocusSession' },
  decks: { icon: Layers, labelKey: 'homeMyDecks' },
};

const CARD_TEXT_SCALE_LABEL_KEYS: Record<number, TranslationKey> = {
  0.85: 'cardTextSizeSmall',
  1: 'cardTextSizeMedium',
  1.15: 'cardTextSizeLarge',
  1.3: 'cardTextSizeXLarge',
};

function SettingItem({ icon: Icon, label, value, onPress, toggle, rightElement, destructive }: any) {
  const cardColor = useThemeColor({}, 'card');
  const textColor = useThemeColor({}, 'text');
  const mutedForeground = useThemeColor({}, 'mutedForeground');
  const accentColor = useThemeColor({}, 'primary');
  const secondaryBg = useThemeColor({}, 'secondary');
  const dangerColor = useThemeColor({}, 'danger');
  return (
    <TouchableOpacity
      style={[styles.item, { backgroundColor: cardColor }]}
      onPress={onPress}
      activeOpacity={onPress ? 0.7 : 1}
      disabled={!onPress}
      accessibilityRole={toggle !== undefined ? 'switch' : onPress ? 'button' : undefined}
      accessibilityState={toggle !== undefined ? { checked: toggle } : undefined}
    >
      <View style={[styles.iconContainer, { backgroundColor: destructive ? dangerColor + '1F' : secondaryBg }]}>
        <Icon size={20} color={destructive ? dangerColor : accentColor} strokeWidth={2.5} />
      </View>
      <Text style={[styles.itemLabel, { color: destructive ? dangerColor : textColor }]}>{label}</Text>
      {value && <Text style={[styles.itemValue, { color: mutedForeground }]}>{value}</Text>}
      {toggle !== undefined && (
        <Switch
          value={toggle}
          onValueChange={onPress}
          trackColor={{ false: mutedForeground, true: accentColor }}
          thumbColor={cardColor}
        />
      )}
      {rightElement}
      {onPress && toggle === undefined && !rightElement && <ChevronRight size={18} color={mutedForeground} />}
    </TouchableOpacity>
  );
}

function SectionHeader({ title }: { title: string }) {
  const mutedForeground = useThemeColor({}, 'mutedForeground');
  return <Text style={[styles.sectionHeader, { color: mutedForeground }]}>{title}</Text>;
}

export default function SettingsScreen() {
  const insets = useSafeAreaInsets();
  const { split: wide } = useAdaptiveLayout();

  // UI Colors
  const backgroundColor = useThemeColor({}, 'background');
  const cardColor = useThemeColor({}, 'card');
  const textColor = useThemeColor({}, 'text');
  const mutedForeground = useThemeColor({}, 'mutedForeground');
  const accentColor = useThemeColor({}, 'primary');
  const secondaryBg = useThemeColor({}, 'secondary');

  const { mode, setThemeMode, theme } = useCustomTheme();
  const { showToast } = useToast();
  const confirm = useConfirm();
  const { t, language, setLanguage } = useLanguage();
  const router = useRouter();
  const [busy, setBusy] = useState(false);
  const [prefs, setPrefs] = useState<Preferences>(getPrefsSync());
  useEffect(() => subscribePrefs(setPrefs), []);

  const [webServerOn, setWebServerOn] = useState(isWebServerRunning());
  const [webServerUrl, setWebServerUrl] = useState<string | null>(null);
  const [webServerLog, setWebServerLog] = useState<string[]>([]);
  // Show the code right away instead of after the first poll: read it when
  // the screen mounts with the server already running, and when it starts
  const [webServerCode, setWebServerCode] = useState<string | null>(() => (webServerOn ? getWebServerCode() : null));
  useEffect(() => {
    if (!webServerOn) return;
    getWebServerUrl().then(setWebServerUrl);
    // Poll the request log (and the code, which changes after repeated
    // wrong guesses) so both stay current right here
    const timer = setInterval(() => {
      if (!isWebServerRunning()) { setWebServerOn(false); setWebServerUrl(null); return; }
      setWebServerLog(getWebServerLog());
      setWebServerCode(getWebServerCode());
    }, 2000);
    return () => clearInterval(timer);
  }, [webServerOn]);

  const toggleWebServer = async () => {
    if (webServerOn) {
      stopWebServer();
      setWebServerOn(false);
      setWebServerUrl(null);
      return;
    }
    if (!isWebServerSupported()) {
      showToast({ message: t('settingsWebUploadNeedsBuild'), type: 'warning' });
      return;
    }
    try {
      const url = await startWebServer((name) => {
        showToast({ message: t('settingsReceived').replace('{name}', name), type: 'success' });
      }, language);
      setWebServerUrl(url);
      setWebServerCode(getWebServerCode());
      setWebServerOn(true);
    } catch (e: any) {
      showToast({
        message: e?.message === 'no-network' ? t('settingsConnectWifiFirst') : t('settingsCouldNotStartServer'),
        type: 'error',
      });
    }
  };

  const isDarkMode = theme === 'dark';

  const moveHomeSection = (id: HomeSectionId, direction: -1 | 1) => {
    const order = [...prefs.homeSectionOrder];
    const idx = order.indexOf(id);
    const swapWith = idx + direction;
    if (idx === -1 || swapWith < 0 || swapWith >= order.length) return;
    [order[idx], order[swapWith]] = [order[swapWith], order[idx]];
    setPref('homeSectionOrder', order);
  };

  const toggleHomeSectionHidden = (id: HomeSectionId) => {
    const hidden = prefs.homeSectionsHidden.includes(id)
      ? prefs.homeSectionsHidden.filter(h => h !== id)
      : [...prefs.homeSectionsHidden, id];
    setPref('homeSectionsHidden', hidden);
  };

  const toggleStreakReminder = async () => {
    const next = !prefs.streakReminderEnabled;
    await setPref('streakReminderEnabled', next);
    // scheduleStreakReminder reads the pref itself: cancels when off,
    // (re)schedules the daily notification when on.
    if (next) await scheduleStreakReminder();
    else await cancelStreakReminder();
  };

  const shiftReminderHour = async (delta: number) => {
    const next = Math.max(REMINDER_HOUR_MIN, Math.min(REMINDER_HOUR_MAX, prefs.reminderHour + delta));
    if (next === prefs.reminderHour) return;
    await setPref('reminderHour', next);
    if (prefs.streakReminderEnabled) await scheduleStreakReminder();
  };

  const toggleTheme = async () => {
    const nextMode = isDarkMode ? 'light' : 'dark';
    await setThemeMode(nextMode);
  };

  const handleClearCache = async () => {
    const ok = await confirm({
      title: t('settingsClearCache'),
      message: t('settingsClearCacheMessage'),
      confirmText: t('settingsClear'),
      destructive: true,
    });
    if (!ok) return;
    await clearCardCache();
    // Also sweep any parsed-card blobs left over from the pre-SQLite era
    const keys = await AsyncStorage.getAllKeys();
    const cacheKeys = keys.filter((k) => k.startsWith('csvtudyapp_cache_'));
    if (cacheKeys.length > 0) await AsyncStorage.multiRemove(cacheKeys);
    showToast({ message: t('settingsCacheCleared'), type: 'success' });
  };

  const handleShare = async () => {
    try {
      const storeUrl = Platform.OS === 'ios' ? STORE_URLS.ios : STORE_URLS.android;
      await Share.share({
        message: `${t('settingsShareMessage')}\n\n${storeUrl}`,
      });
    } catch (error) {
      console.error(error);
    }
  };

  const handlePrivacy = async () => {
    const viewFull = await confirm({
      title: t('settingsPrivacyTitle'),
      message: t('settingsPrivacyMessage'),
      confirmText: t('settingsViewFullPolicy'),
      cancelText: t('close'),
    });
    if (viewFull) {
      await openUrl('https://mousewerk.de/sprig/privacy');
    }
  };

  const openUrl = async (url: string) => {
    try {
      await Linking.openURL(url);
    } catch (e) {
      console.error('Could not open URL:', e);
      showToast({ message: t('couldNotOpenLink'), type: 'error' });
    }
  };

  const handleRate = async () => {
    if (Platform.OS === 'ios') {
      await openUrl(STORE_URLS.iosReview);
      return;
    }
    // Try the Play Store app first, fall back to the web listing
    try {
      await Linking.openURL(STORE_URLS.androidMarket);
    } catch {
      await openUrl(STORE_URLS.android);
    }
  };

  const handleDeleteAll = async () => {
    const first = await confirm({
      title: t('settingsDeleteAllTitle'),
      message: t('settingsDeleteAllMessage'),
      confirmText: t('settingsContinue'),
      destructive: true,
    });
    if (!first) return;
    const second = await confirm({
      title: t('settingsAbsolutelySure'),
      message: t('settingsNoUndo'),
      confirmText: t('settingsDeleteEverything'),
      destructive: true,
    });
    if (!second) return;
    setBusy(true);
    try {
      // Cancel first: clearing AsyncStorage throws away the stored reminder
      // id, and without it nothing could ever stop the daily notification.
      await cancelAllNotifications();
      await blankAllPinnedWidgets();
      await wipeAllData();
      await AsyncStorage.clear();
      resetPrefsCache();
      showToast({ message: t('settingsAllDataDeleted'), type: 'info' });
    } catch (e) {
      console.error('Wipe failed:', e);
      showToast({ message: t('settingsCouldNotDeleteAll'), type: 'error' });
    } finally {
      setBusy(false);
    }
  };

  const handleBackup = async () => {
    if (busy) return;
    setBusy(true);
    try {
      showToast({ message: t('settingsPreparingBackup'), type: 'info' });
      const { uri, skipped } = await createBackup();
      const canShare = await Sharing.isAvailableAsync();
      if (canShare) {
        await Sharing.shareAsync(uri, { mimeType: 'application/json', dialogTitle: t('settingsSaveBackupDialog') });
        if (skipped.length > 0) {
          showToast({ message: t('settingsBackupSkipped').replace('{files}', skipped.join(', ')), type: 'warning' });
        }
      } else {
        showToast({ message: t('settingsSharingUnavailable'), type: 'error' });
      }
    } catch (e) {
      console.error('Backup failed:', e);
      showToast({ message: t('settingsBackupFailed'), type: 'error' });
    } finally {
      setBusy(false);
    }
  };

  const handleRestore = async () => {
    if (busy) return;
    try {
      const res = await DocumentPicker.getDocumentAsync({ type: ['application/json', 'text/plain'], copyToCacheDirectory: true });
      if (res.canceled || !res.assets?.length) return;
      const ok = await confirm({
        title: t('settingsRestoreTitle'),
        message: t('settingsRestoreMessage'),
        confirmText: t('settingsRestore'),
      });
      if (!ok) return;
      setBusy(true);
      const summary = await importBackup(res.assets[0].uri);
      showToast({
        message: t(summary.decksAdded === 1 ? 'settingsRestoredOne' : 'settingsRestoredMany')
          .replace('{decks}', String(summary.decksAdded))
          .replace('{audio}', String(summary.audioAdded)),
        type: 'success',
      });
    } catch (e) {
      console.error('Restore failed:', e);
      showToast({ message: t('settingsRestoreReadFailed'), type: 'error' });
    } finally {
      setBusy(false);
    }
  };

  return (
    <>
      <Stack.Screen options={{ title: t('settings_title') }} />


      <ScrollView
        // The scroll view is the screen's first view so the native large title
        // tracks it and collapses into the bar
        style={[styles.container, { backgroundColor }]}
        // Scrolls under the transparent navigation bar; the large title collapses
        contentInsetAdjustmentBehavior="automatic"
        showsVerticalScrollIndicator={false}
        contentContainerStyle={[wide ? styles.wideContent : readableColumn, {
          paddingHorizontal: 20,
          paddingBottom: insets.bottom + 40,
        }]}
      >
        <View style={styles.brandHeader}>
          <SprigLogo size={56} />
          <Text style={[styles.brandVersion, { color: mutedForeground }]}>
            {t('settingsVersion')} {Constants.expoConfig?.version ?? '1.0.0'}
          </Text>
        </View>

        {/* Wide windows: two columns of settings over the full width */}
        <View style={wide ? styles.cols : undefined}>
        <View style={wide ? styles.col : undefined}>
        <SectionHeader title={t('language').toUpperCase()} />
        <View style={styles.group}>
          <View style={[styles.item, { backgroundColor: cardColor }]}>
            <View style={[styles.iconContainer, { backgroundColor: secondaryBg }]}>
              <Globe size={20} color={accentColor} strokeWidth={2.5} />
            </View>
            <Text style={[styles.itemLabel, { color: textColor }]}>{t('language')}</Text>
            <View style={styles.chipRow}>
              <TouchableOpacity
                style={[styles.prefChip, { backgroundColor: language === 'en' ? accentColor : secondaryBg, minWidth: 44 }]}
                onPress={() => setLanguage('en')}
                accessibilityLabel="English"
                accessibilityRole="radio"
                accessibilityState={{ selected: language === 'en' }}
              >
                <Text style={[styles.prefChipText, { color: language === 'en' ? backgroundColor : mutedForeground }]}>EN</Text>
              </TouchableOpacity>
              <TouchableOpacity
                style={[styles.prefChip, { backgroundColor: language === 'de' ? accentColor : secondaryBg, minWidth: 44 }]}
                onPress={() => setLanguage('de')}
                accessibilityLabel="Deutsch"
                accessibilityRole="radio"
                accessibilityState={{ selected: language === 'de' }}
              >
                <Text style={[styles.prefChipText, { color: language === 'de' ? backgroundColor : mutedForeground }]}>DE</Text>
              </TouchableOpacity>
            </View>
          </View>
        </View>

        <SectionHeader title={t('theme').toUpperCase()} />
        <View style={styles.group}>
          <SettingItem
            icon={isDarkMode ? Moon : Sun}
            label={t('settingsDarkMode')}
            toggle={isDarkMode}
            onPress={toggleTheme}
          />
          <SettingItem
            icon={Monitor}
            label={t('settingsUseSystemTheme')}
            toggle={mode === 'system'}
            onPress={() => setThemeMode(mode === 'system' ? theme || 'light' : 'system')}
          />
        </View>

        <SectionHeader title={t('settingsPreferences')} />
        <View style={styles.group}>
          <View style={[styles.item, { backgroundColor: cardColor }]}>
            <View style={[styles.iconContainer, { backgroundColor: secondaryBg }]}>
              <Target size={20} color={accentColor} strokeWidth={2.5} />
            </View>
            <Text style={[styles.itemLabel, { color: textColor }]}>{t('settingsDailyGoal')}</Text>
            <View style={styles.chipRow}>
              {DAILY_GOAL_OPTIONS.map(n => (
                <TouchableOpacity
                  key={n}
                  style={[styles.prefChip, { backgroundColor: prefs.dailyGoal === n ? accentColor : secondaryBg }]}
                  onPress={() => setPref('dailyGoal', n)}
                  accessibilityLabel={t('a11yDailyGoalOption').replace('{n}', String(n))}
                  accessibilityRole="radio"
                  accessibilityState={{ selected: prefs.dailyGoal === n }}
                >
                  <Text style={[styles.prefChipText, { color: prefs.dailyGoal === n ? backgroundColor : mutedForeground }]}>{n}</Text>
                </TouchableOpacity>
              ))}
            </View>
          </View>
          <View style={[styles.item, { backgroundColor: cardColor }]}>
            <View style={[styles.iconContainer, { backgroundColor: secondaryBg }]}>
              <Timer size={20} color={accentColor} strokeWidth={2.5} />
            </View>
            <Text style={[styles.itemLabel, { color: textColor }]}>{t('settingsFocusLength')}</Text>
            <View style={styles.chipRow}>
              {FOCUS_MINUTES_OPTIONS.map(n => (
                <TouchableOpacity
                  key={n}
                  style={[styles.prefChip, { backgroundColor: prefs.defaultFocusMinutes === n ? accentColor : secondaryBg }]}
                  onPress={() => setPref('defaultFocusMinutes', n)}
                  accessibilityLabel={t('a11yFocusLengthOption').replace('{n}', String(n))}
                  accessibilityRole="radio"
                  accessibilityState={{ selected: prefs.defaultFocusMinutes === n }}
                >
                  <Text style={[styles.prefChipText, { color: prefs.defaultFocusMinutes === n ? backgroundColor : mutedForeground }]}>{n}</Text>
                </TouchableOpacity>
              ))}
            </View>
          </View>
          <View style={[styles.item, { backgroundColor: cardColor }]}>
            <View style={[styles.iconContainer, { backgroundColor: secondaryBg }]}>
              <Hash size={20} color={accentColor} strokeWidth={2.5} />
            </View>
            <Text style={[styles.itemLabel, { color: textColor }]}>{t('settingsSessionLength')}</Text>
            <View style={styles.chipRow}>
              {STUDY_SESSION_LENGTH_OPTIONS.map(n => (
                <TouchableOpacity
                  key={n}
                  style={[styles.prefChip, { backgroundColor: prefs.studySessionLength === n ? accentColor : secondaryBg }]}
                  onPress={() => setPref('studySessionLength', n)}
                  accessibilityLabel={t('a11ySessionLengthOption').replace('{n}', String(n))}
                  accessibilityRole="radio"
                  accessibilityState={{ selected: prefs.studySessionLength === n }}
                >
                  <Text style={[styles.prefChipText, { color: prefs.studySessionLength === n ? backgroundColor : mutedForeground }]}>{n}</Text>
                </TouchableOpacity>
              ))}
            </View>
          </View>
          <SettingItem
            icon={Bell}
            label={t('settingsStreakReminder')}
            toggle={prefs.streakReminderEnabled}
            onPress={toggleStreakReminder}
          />
          {prefs.streakReminderEnabled && (
            <View style={[styles.item, { backgroundColor: cardColor }]}>
              <View style={[styles.iconContainer, { backgroundColor: secondaryBg }]}>
                <Clock size={20} color={accentColor} strokeWidth={2.5} />
              </View>
              <Text style={[styles.itemLabel, { color: textColor }]}>{t('settingsReminderTime')}</Text>
              <View style={styles.chipRow}>
                <TouchableOpacity
                  style={[styles.prefChip, { backgroundColor: secondaryBg }]}
                  onPress={() => shiftReminderHour(-1)}
                  disabled={prefs.reminderHour <= REMINDER_HOUR_MIN}
                  accessibilityLabel={t('a11yReminderEarlier')}
                  accessibilityRole="button"
                >
                  <Text style={[styles.prefChipText, { color: prefs.reminderHour <= REMINDER_HOUR_MIN ? mutedForeground + '66' : mutedForeground }]}>−</Text>
                </TouchableOpacity>
                <View style={[styles.prefChip, { backgroundColor: accentColor, minWidth: 62 }]}>
                  <Text style={[styles.prefChipText, { color: backgroundColor }]}>
                    {String(prefs.reminderHour).padStart(2, '0')}:00
                  </Text>
                </View>
                <TouchableOpacity
                  style={[styles.prefChip, { backgroundColor: secondaryBg }]}
                  onPress={() => shiftReminderHour(1)}
                  disabled={prefs.reminderHour >= REMINDER_HOUR_MAX}
                  accessibilityLabel={t('a11yReminderLater')}
                  accessibilityRole="button"
                >
                  <Text style={[styles.prefChipText, { color: prefs.reminderHour >= REMINDER_HOUR_MAX ? mutedForeground + '66' : mutedForeground }]}>+</Text>
                </TouchableOpacity>
              </View>
            </View>
          )}
          <SettingItem
            icon={Vibrate}
            label={t('settingsHapticFeedback')}
            toggle={prefs.hapticsEnabled}
            onPress={() => setPref('hapticsEnabled', !prefs.hapticsEnabled)}
          />
          <View style={[styles.item, { backgroundColor: cardColor }]}>
            <View style={[styles.iconContainer, { backgroundColor: secondaryBg }]}>
              <Text style={{ color: accentColor, fontSize: 16, fontWeight: '800' }}>Aa</Text>
            </View>
            <Text style={[styles.itemLabel, { color: textColor }]}>{t('settingsCardTextSize')}</Text>
            <View style={styles.chipRow}>
              {CARD_TEXT_SCALE_OPTIONS.map(scale => (
                <TouchableOpacity
                  key={scale}
                  style={[styles.prefChip, { backgroundColor: prefs.cardTextScale === scale ? accentColor : secondaryBg }]}
                  onPress={() => setPref('cardTextScale', scale)}
                  accessibilityLabel={t('a11yCardTextSizeOption').replace('{name}', t(CARD_TEXT_SCALE_LABEL_KEYS[scale]))}
                  accessibilityRole="radio"
                  accessibilityState={{ selected: prefs.cardTextScale === scale }}
                >
                  <Text style={[styles.prefChipText, { color: prefs.cardTextScale === scale ? backgroundColor : mutedForeground }]}>
                    {t(CARD_TEXT_SCALE_LABEL_KEYS[scale])}
                  </Text>
                </TouchableOpacity>
              ))}
            </View>
          </View>
          <SettingItem icon={PlayCircle} label={t('settingsReplayIntro')} onPress={replayOnboarding} />
        </View>

        <SectionHeader title={t('settingsHomeScreen')} />
        <View style={styles.group}>
          {prefs.homeSectionOrder.map((id, idx) => {
            const meta = HOME_SECTION_META[id];
            const Icon = meta.icon;
            const hidden = prefs.homeSectionsHidden.includes(id);
            return (
              <View key={id} style={[styles.item, { backgroundColor: cardColor, opacity: hidden ? 0.5 : 1 }]}>
                <View style={[styles.iconContainer, { backgroundColor: secondaryBg }]}>
                  <Icon size={20} color={accentColor} strokeWidth={2.5} />
                </View>
                <Text style={[styles.itemLabel, { color: textColor }]}>{t(meta.labelKey)}</Text>
                <View style={styles.chipRow}>
                  <TouchableOpacity
                    style={[styles.prefChip, { backgroundColor: secondaryBg }]}
                    onPress={() => moveHomeSection(id, -1)}
                    disabled={idx === 0}
                    accessibilityLabel={t('a11yMoveUp').replace('{name}', t(meta.labelKey))}
                    accessibilityRole="button"
                  >
                    <ChevronUp size={16} color={idx === 0 ? mutedForeground + '66' : mutedForeground} />
                  </TouchableOpacity>
                  <TouchableOpacity
                    style={[styles.prefChip, { backgroundColor: secondaryBg }]}
                    onPress={() => moveHomeSection(id, 1)}
                    disabled={idx === prefs.homeSectionOrder.length - 1}
                    accessibilityLabel={t('a11yMoveDown').replace('{name}', t(meta.labelKey))}
                    accessibilityRole="button"
                  >
                    <ChevronDown size={16} color={idx === prefs.homeSectionOrder.length - 1 ? mutedForeground + '66' : mutedForeground} />
                  </TouchableOpacity>
                  <TouchableOpacity
                    style={[styles.prefChip, { backgroundColor: hidden ? secondaryBg : accentColor }]}
                    onPress={() => toggleHomeSectionHidden(id)}
                    accessibilityLabel={t(hidden ? 'a11yShowOnHome' : 'a11yHideOnHome').replace('{name}', t(meta.labelKey))}
                    accessibilityRole="button"
                  >
                    {hidden ? <EyeOff size={16} color={mutedForeground} /> : <Eye size={16} color={backgroundColor} />}
                  </TouchableOpacity>
                </View>
              </View>
            );
          })}
        </View>

        </View>
        <View style={wide ? styles.col : undefined}>
        <SectionHeader title={t('settingsWebUpload')} />
        <View style={styles.group}>
          <SettingItem
            icon={Wifi}
            label={t('settingsUploadFromComputer')}
            toggle={webServerOn}
            onPress={toggleWebServer}
          />
          {webServerOn && webServerUrl && (
            <View style={[styles.item, { backgroundColor: cardColor }]}>
              <View style={[styles.iconContainer, { backgroundColor: secondaryBg }]}>
                <Monitor size={20} color={accentColor} strokeWidth={2.5} />
              </View>
              <View style={{ flex: 1 }}>
                <Text style={[styles.itemLabel, { color: textColor }]}>{webServerUrl}</Text>
                <Text style={[styles.itemHint, { color: mutedForeground }]}>
                  {t('settingsWebUploadHint')}
                </Text>
              </View>
            </View>
          )}
          {webServerOn && webServerCode && (
            <View style={[styles.item, { backgroundColor: cardColor }]}>
              <View style={[styles.iconContainer, { backgroundColor: secondaryBg }]}>
                <KeyRound size={20} color={accentColor} strokeWidth={2.5} />
              </View>
              <View style={{ flex: 1 }}>
                <Text style={[styles.webServerCode, { color: textColor }]}>{webServerCode}</Text>
                <Text style={[styles.itemHint, { color: mutedForeground }]}>
                  {t('settingsWebUploadCodeHint')}
                </Text>
              </View>
            </View>
          )}
          {webServerOn && webServerLog.length > 0 && (
            <View style={[styles.item, { backgroundColor: cardColor, alignItems: 'flex-start' }]}>
              <View style={{ flex: 1 }}>
                <Text style={[styles.itemHint, { color: mutedForeground, marginBottom: 6 }]}>{t('settingsRecentRequests')}</Text>
                {webServerLog.slice(0, 6).map((line, i) => (
                  <Text key={i} style={[styles.logLine, { color: mutedForeground }]} numberOfLines={1}>
                    {line}
                  </Text>
                ))}
              </View>
            </View>
          )}
        </View>

        <SectionHeader title={t('settingsBackupRestore')} />
        <View style={styles.group}>
          <SettingItem icon={DownloadCloud} label={busy ? t('settingsWorking') : t('settingsBackUpEverything')} onPress={handleBackup} />
          <SettingItem icon={UploadCloud} label={t('settingsRestoreFromBackup')} onPress={handleRestore} />
        </View>

        <SectionHeader title={t('storageData')} />
        <View style={styles.group}>
          <SettingItem icon={Database} label={t('settingsClearCache')} onPress={handleClearCache} />
          <SettingItem icon={ShieldCheck} label={t('settingsPrivacy')} onPress={handlePrivacy} />
          <SettingItem icon={Trash2} label={t('settingsDeleteAllData')} onPress={handleDeleteAll} destructive />
        </View>

        <SectionHeader title={t('settingsCommunity')} />
        <View style={styles.group}>
          {/* App Store Guideline 3.1.1: no external tip/donation links on iOS */}
          {Platform.OS !== 'ios' && (
            <SettingItem icon={Coffee} label={t('settingsSupportDevelopment')} onPress={() => openUrl('https://buymeacoffee.com/mousewerk')} />
          )}
          <SettingItem icon={DiscordIcon} label={t('settingsJoinDiscord')} onPress={() => openUrl('https://discord.gg/TS9BXaJe9f')} />
          <SettingItem icon={Star} label={t('settingsRateSprig')} onPress={handleRate} />
          <SettingItem icon={Github} label={t('settingsGithubRepo')} onPress={() => openUrl('https://github.com/MouseWerk/Sprig')} />
          <SettingItem icon={Smartphone} label={t('settingsShareWithFriends')} onPress={handleShare} />
        </View>

        <SectionHeader title={t('settingsAbout')} />
        <View style={styles.group}>
          <SettingItem icon={ScrollText} label={t('settingsCreditsLicenses')} onPress={() => router.push('/credits')} />
          <SettingItem icon={Info} label={t('settingsVersion')} value={Constants.expoConfig?.version ?? '1.0.0'} />
        </View>

        </View>
        </View>

        <View style={styles.footer}>
          <Text style={[styles.footerText, { color: mutedForeground }]}>
            {t('settingsMadeBy')}
            <Text
              onPress={() => openUrl('https://mousewerk.de')}
              style={{ color: accentColor, textDecorationLine: 'underline' }}
            >
              Mousewerk
            </Text>
          </Text>
          <Text style={[styles.footerVersion, { color: mutedForeground }]}>Sprig © 2026</Text>
          <SprigLogo size={20} />
        </View>
      </ScrollView>
    </>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  wideContent: { width: '100%', maxWidth: 1240, alignSelf: 'center' },
  cols: { flexDirection: 'row', gap: 32, alignItems: 'flex-start' },
  col: { flex: 1 },
  header: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    paddingHorizontal: 24,
    paddingBottom: 20,
  },
  title: {
    fontSize: 32,
    fontWeight: '900',
    letterSpacing: -1,
  },
  brandHeader: {
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
    marginBottom: 28,
  },
  brandVersion: {
    fontSize: 12,
    fontWeight: '600',
  },
  sectionHeader: {
    fontSize: 12,
    fontWeight: '800',
    letterSpacing: 1.2,
    marginBottom: 12,
    marginLeft: 4,
    textTransform: 'uppercase',
  },
  group: {
    borderRadius: 24,
    overflow: 'hidden',
    marginBottom: 28,
  },
  item: {
    flexDirection: 'row',
    alignItems: 'center',
    padding: 16,
    paddingVertical: 14,
  },
  iconContainer: {
    width: 40,
    height: 40,
    borderRadius: 12,
    alignItems: 'center',
    justifyContent: 'center',
    marginRight: 16,
  },
  webServerCode: {
    fontSize: 26,
    fontWeight: '800',
    letterSpacing: 8,
    fontVariant: ['tabular-nums'],
  },
  itemLabel: {
    flex: 1,
    fontSize: 16,
    fontWeight: '600',
  },
  itemValue: {
    fontSize: 14,
    fontWeight: '500',
    marginRight: 8,
  },
  itemHint: {
    fontSize: 12,
    lineHeight: 17,
    marginTop: 3,
  },
  logLine: {
    fontSize: 11,
    lineHeight: 16,
    fontFamily: 'monospace',
  },
  chipRow: {
    flexDirection: 'row',
    gap: 6,
  },
  prefChip: {
    minWidth: 36,
    paddingHorizontal: 8,
    paddingVertical: 7,
    borderRadius: 12,
    alignItems: 'center',
    justifyContent: 'center',
  },
  prefChipText: {
    fontSize: 13,
    fontWeight: '800',
  },
  footer: {
    alignItems: 'center',
    marginTop: 20,
    gap: 4,
  },
  footerText: {
    fontSize: 13,
    fontWeight: '600',
  },
  footerVersion: {
    fontSize: 11,
    fontWeight: '500',
  },
});
