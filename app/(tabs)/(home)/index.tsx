import { GroveStrip } from '@/components/GroveStrip';
import { ReviewHeatmap } from '@/components/ReviewHeatmap';
import { LevelCard } from '@/components/LevelCard';
import { SprigLogo } from '@/components/SprigLogo';
import { useLanguage } from '@/contexts/LanguageContext';
import { readableColumn, useAdaptiveLayout } from '@/hooks/use-adaptive-layout';
import { useThemeColor } from '@/hooks/use-theme-color';
import { buildGrovePlants, GrovePlant, pendingDew } from '@/utils/Grove';
import { getPrefsSync, subscribePrefs } from '@/utils/Preferences';
import { refreshAllPinnedWidgets } from '@/utils/PinnedDeck';
import { Deck, getDecks, getGroveEconomy, getUserStats, liveStreak, UserStats } from '@/utils/Storage';
import { buildTodayPlan, startTodaySession, TodayPlan } from '@/utils/TodayPlan';
import { Stack, useFocusEffect, useRouter } from 'expo-router';
import { CalendarCheck, ChevronRight, Layers, Leaf, Play, Settings } from 'lucide-react-native';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Platform, ScrollView, StyleSheet, Text, TouchableOpacity, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { Button } from '../../../components/ui/Button';

function greetingKey(): 'greetingLateNight' | 'greetingMorning' | 'greetingAfternoon' | 'greetingEvening' {
  const h = new Date().getHours();
  if (h < 5) return 'greetingLateNight';
  if (h < 12) return 'greetingMorning';
  if (h < 18) return 'greetingAfternoon';
  return 'greetingEvening';
}

export default function HomeScreen() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { split: wide } = useAdaptiveLayout();
  const { t } = useLanguage();

  const backgroundColor = useThemeColor({}, 'background');
  const textColor = useThemeColor({}, 'text');
  const mutedForeground = useThemeColor({}, 'mutedForeground');
  const secondaryBg = useThemeColor({}, 'secondary');
  const accentColor = useThemeColor({}, 'primary');
  const primaryForeground = useThemeColor({}, 'primaryForeground');

  const [decks, setDecks] = useState<Deck[]>([]);
  const [plants, setPlants] = useState<GrovePlant[]>([]);
  const [stats, setStats] = useState<UserStats | null>(null);
  const [todayPlan, setTodayPlan] = useState<TodayPlan | null>(null);
  const [dewReady, setDewReady] = useState(0);
  const [sectionOrder, setSectionOrder] = useState(getPrefsSync().homeSectionOrder);
  const [sectionsHidden, setSectionsHidden] = useState(getPrefsSync().homeSectionsHidden);
  useEffect(() => subscribePrefs(prefs => {
    setSectionOrder(prefs.homeSectionOrder);
    setSectionsHidden(prefs.homeSectionsHidden);
  }), []);

  const startingTodayRef = useRef(false);

  useFocusEffect(
    useCallback(() => {
      // Refocusing means we're back from wherever "Today" navigated to (or
      // the user never left) — safe to allow starting it again.
      startingTodayRef.current = false;
      Promise.all([getDecks(), getUserStats(), getGroveEconomy()])
        .then(([savedDecks, savedStats, econ]) => {
          const csvDecks = savedDecks.filter(d => d.type === 'csv');
          const grovePlants = buildGrovePlants(csvDecks, econ.speciesOverrides, econ.planters);
          setDecks(csvDecks);
          setPlants(grovePlants);
          setStats(savedStats);
          setDewReady(pendingDew(grovePlants, econ, liveStreak(savedStats)));
        })
        .catch(() => { });
      buildTodayPlan().then(setTodayPlan).catch(() => setTodayPlan(null));
      refreshAllPinnedWidgets().catch(() => { });
    }, [])
  );

  const handleStartToday = () => {
    if (!todayPlan || todayPlan.totalCards === 0) return;
    if (startingTodayRef.current) return;
    const first = startTodaySession(todayPlan);
    if (!first) return;
    startingTodayRef.current = true;
    router.push({
      pathname: '/swipe',
      params: {
        id: first.deckId,
        uri: first.uri,
        name: first.deckName,
        mode: 'all',
        cards: first.cardIndices.join(','),
        today: '1',
      },
    });
  };

  const displayStreak = stats ? liveStreak(stats) : 0;

  const totalDue = plants.reduce((sum, p) => sum + p.dueCards, 0);

  // A section of the home screen, in the order the user picked in Settings
  const renderSection = (id: (typeof sectionOrder)[number]) => {
        if (id === 'grove') {
          return plants.length === 0 ? null : (
            <View key="grove" style={[styles.groveCard, { backgroundColor: secondaryBg }]}>
              <TouchableOpacity
                style={styles.groveHeader}
                onPress={() => router.push('/grove')}
                activeOpacity={0.8}
                accessibilityLabel={t('a11yOpenGrove')}
                accessibilityRole="button"
              >
                <View style={{ flex: 1 }}>
                  <Text style={[styles.rowTitle, { color: textColor }]}>{t('homeGroveTitle')}</Text>
                  <Text style={[styles.rowSub, { color: mutedForeground }]}>
                    {plants.length} {plants.length === 1 ? t('homePlant') : t('homePlants')}
                    {dewReady > 0 ? t('homeDewToCollect').replace('{n}', String(dewReady)) : ''}
                    {totalDue > 0 ? t('homeCardsToWater').replace('{n}', String(totalDue)) : t('homeAllWatered')}
                  </Text>
                </View>
                <ChevronRight size={20} color={mutedForeground} />
              </TouchableOpacity>
              <GroveStrip plants={plants} large={wide} onPressPlant={() => router.push('/grove')} />
            </View>
          );
        }

        if (id === 'focus') {
          return (
            <TouchableOpacity
              key="focus"
              style={[styles.rowCard, { backgroundColor: accentColor }]}
              onPress={() => router.push('/focus')}
              activeOpacity={0.9}
              accessibilityLabel={t('a11yStartFocusSession')}
              accessibilityRole="button"
            >
              <View style={[styles.rowIcon, { backgroundColor: primaryForeground }]}>
                <Leaf size={22} color={accentColor} strokeWidth={2.5} />
              </View>
              <View style={{ flex: 1 }}>
                <Text style={[styles.rowTitle, { color: primaryForeground }]}>{t('homeFocusSession')}</Text>
                <Text style={[styles.rowSub, { color: primaryForeground }]}>{t('homeFocusSub')}</Text>
              </View>
              <ChevronRight size={20} color={primaryForeground} />
            </TouchableOpacity>
          );
        }

        // id === 'decks'
        return (
          <View key="decks">
            <TouchableOpacity
              style={[styles.rowCard, { backgroundColor: secondaryBg }]}
              onPress={() => router.push('/decks')}
              activeOpacity={0.85}
              accessibilityLabel={t('a11yOpenDecks')}
              accessibilityRole="button"
            >
              <View style={[styles.rowIcon, { backgroundColor: accentColor + '15' }]}>
                <Layers size={22} color={accentColor} strokeWidth={2.5} />
              </View>
              <View style={{ flex: 1 }}>
                <Text style={[styles.rowTitle, { color: textColor }]}>{t('homeMyDecks')}</Text>
                <Text style={[styles.rowSub, { color: mutedForeground }]}>
                  {decks.length === 0
                    ? t('homeCreateFirstDeck')
                    : t('homeDeckCountSummary')
                      .replace('{decks}', `${decks.length} ${decks.length === 1 ? t('homeDeck') : t('homeDecks')}`)
                      .replace('{cards}', String(decks.reduce((s, d) => s + (d.totalCards || 0), 0)))}
                </Text>
              </View>
              <ChevronRight size={20} color={mutedForeground} />
            </TouchableOpacity>

            {decks.length === 0 && (
              <View style={styles.emptyContainer}>
                <View style={{ marginBottom: 20 }}>
                  <SprigLogo size={96} />
                </View>
                <Text style={[styles.emptyTitle, { color: textColor }]}>{t('homePlantFirstDeckTitle')}</Text>
                <Text style={[styles.emptyText, { color: mutedForeground }]}>
                  {t('homePlantFirstDeckText')}
                </Text>
                <Button
                  title={t('homeCreateNewDeck')}
                  onPress={() => router.push({ pathname: '/decks', params: { create: '1' } })}
                  style={styles.emptyButton}
                />
              </View>
            )}
          </View>
        );
  };

  const visibleSections = sectionOrder.filter(id => !sectionsHidden.includes(id));
  const [activityWidth, setActivityWidth] = useState(0);
  const topCards = (
    <>
      {stats && <LevelCard stats={stats} displayStreak={displayStreak} />}

      {todayPlan && todayPlan.totalCards > 0 && (
        <TouchableOpacity
          style={[styles.rowCard, { backgroundColor: secondaryBg }]}
          onPress={handleStartToday}
          activeOpacity={0.85}
          accessibilityLabel={t('a11yStartToday').replace('{n}', String(todayPlan.totalCards))}
          accessibilityRole="button"
        >
          <View style={[styles.rowIcon, { backgroundColor: accentColor + '15' }]}>
            <CalendarCheck size={22} color={accentColor} strokeWidth={2.5} />
          </View>
          <View style={{ flex: 1 }}>
            <Text style={[styles.rowTitle, { color: textColor }]}>
              {t('homeTodayTitle').replace('{n}', String(todayPlan.totalCards))}
            </Text>
            <Text style={[styles.rowSub, { color: mutedForeground }]} numberOfLines={1}>
              {[
                todayPlan.dueCount > 0 ? t('homeDueCount').replace('{n}', String(todayPlan.dueCount)) : null,
                todayPlan.examCount > 0 ? t('homeExamPrepCount').replace('{n}', String(todayPlan.examCount)) : null,
                todayPlan.trickyCount > 0 ? t('homeTrickyCount').replace('{n}', String(todayPlan.trickyCount)) : null,
              ].filter(Boolean).join(' · ') || t('homeReadyWhenYouAre')}
              {todayPlan.entries.length > 1 ? t('homeDecksSuffix').replace('{n}', String(todayPlan.entries.length)) : ''}
            </Text>
          </View>
          <View style={[styles.goButton, { backgroundColor: accentColor }]}>
            <Play size={16} color={primaryForeground} fill={primaryForeground} />
          </View>
        </TouchableOpacity>
      )}

    </>
  );

  return (
    <ScrollView
      style={[styles.container, { backgroundColor }]}
      // Scrolls under the transparent navigation bar; the large title collapses
      contentInsetAdjustmentBehavior="automatic"
      contentContainerStyle={[wide ? styles.dashboard : readableColumn, { paddingBottom: insets.bottom + 32 }]}
      showsVerticalScrollIndicator={false}
    >
      <Stack.Screen
        options={{
          title: 'Sprig',
          // iPhone: Settings isn't a tab there (five tab items at most), so
          // it opens from here; iPad shows it in the sidebar
          headerRight: () => Platform.OS === 'ios' && !Platform.isPad ? (
            <TouchableOpacity
              onPress={() => router.push('/preferences')}
              hitSlop={8}
              accessibilityLabel={t('settings_title')}
              accessibilityRole="button"
              style={styles.headerButton}
            >
              <Settings size={22} color={textColor} strokeWidth={2} />
            </TouchableOpacity>
          ) : <SprigLogo size={32} />,
        }}
      />
      <Text style={[styles.greeting, { color: mutedForeground }, wide && { paddingHorizontal: 12 }]}>{t(greetingKey())}</Text>
      {wide ? (
        // iPad and the open foldable: a two-column dashboard over the full
        // width: progress, today and shortcuts on the left, the Grove on the right
        <View style={styles.dashRow}>
          <View style={styles.dashCol}>
            {topCards}
            {visibleSections.filter(id => id !== 'grove').map(renderSection)}
          </View>
          <View style={styles.dashCol}>
            {visibleSections.includes('grove') && renderSection('grove')}
            {stats && (
              // The wide dashboard's second column also shows recent activity
              <View
                style={[styles.groveCard, styles.activityCard, { backgroundColor: secondaryBg }]}
                onLayout={e => setActivityWidth(e.nativeEvent.layout.width)}
              >
                <Text style={[styles.rowTitle, styles.activityTitle, { color: textColor }]}>{t('statsActivity')}</Text>
                <ReviewHeatmap data={stats.dailyReviews} weeks={Math.max(12, Math.min(52, Math.floor((activityWidth - 40) / 17)))} />
              </View>
            )}
          </View>
        </View>
      ) : (
        <>
          {topCards}
          {visibleSections.map(renderSection)}
        </>
      )}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  activityCard: { paddingHorizontal: 16, alignItems: 'center' },
  activityTitle: { alignSelf: 'flex-start', marginBottom: 12 },
  headerButton: { width: 36, height: 36, alignItems: 'center', justifyContent: 'center' },
  dashboard: { width: '100%', maxWidth: 1400, alignSelf: 'center', paddingHorizontal: 8 },
  dashRow: { flexDirection: 'row', alignItems: 'flex-start' },
  dashCol: { flex: 1 },
  container: {
    flex: 1,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 24,
    paddingBottom: 20,
  },
  greeting: {
    fontSize: 15,
    fontWeight: '600',
    paddingHorizontal: 20,
    marginBottom: 12,
  },
  title: {
    fontSize: 32,
    fontWeight: '900',
    letterSpacing: -1,
  },
  rowCard: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 14,
    marginHorizontal: 16,
    marginBottom: 12,
    padding: 16,
    borderRadius: 20,
  },
  rowIcon: {
    width: 44,
    height: 44,
    borderRadius: 14,
    alignItems: 'center',
    justifyContent: 'center',
  },
  rowTitle: {
    fontSize: 16,
    fontWeight: '900',
    letterSpacing: -0.3,
  },
  rowSub: {
    fontSize: 12,
    fontWeight: '600',
    opacity: 0.85,
    marginTop: 2,
  },
  goButton: {
    width: 40,
    height: 40,
    borderRadius: 20,
    alignItems: 'center',
    justifyContent: 'center',
  },
  groveCard: {
    marginHorizontal: 16,
    marginBottom: 12,
    borderRadius: 20,
    paddingVertical: 14,
  },
  groveHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 16,
    marginBottom: 10,
  },
  emptyContainer: {
    // Phone-width empty state: a full-width button on an iPad looks like a banner
    width: '100%',
    maxWidth: 480,
    alignSelf: 'center',
    alignItems: 'center',
    paddingHorizontal: 40,
    paddingTop: 32,
  },
  emptyTitle: {
    fontSize: 22,
    fontWeight: '800',
    marginBottom: 10,
    letterSpacing: -0.5,
  },
  emptyText: {
    fontSize: 15,
    textAlign: 'center',
    lineHeight: 22,
    marginBottom: 24,
  },
  emptyButton: {
    width: '100%',
    height: 52,
    borderRadius: 16,
  },
});
