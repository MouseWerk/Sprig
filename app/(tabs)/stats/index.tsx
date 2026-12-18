import { ReviewHeatmap } from '@/components/ReviewHeatmap';
import { LevelCard } from '@/components/LevelCard';
import { useLanguage } from '@/contexts/LanguageContext';
import { readableColumn, useAdaptiveLayout } from '@/hooks/use-adaptive-layout';
import { useThemeColor } from '@/hooks/use-theme-color';
import { ACHIEVEMENTS, unlockedCount } from '@/utils/Achievements';
import { toDisplayText } from '@/utils/CardText';
import { getLevelInfo, rankLabelKey } from '@/utils/Levels';
import { getDecks, getHardestCards, getRecentReflections, getUserStats, HardCard, liveStreak, localDateKey, ReflectionEntry, UserStats } from '@/utils/Storage';
import { startTodaySession, TodayDeckEntry } from '@/utils/TodayPlan';
import { Stack, useFocusEffect, useRouter } from 'expo-router';
import { Award, BookOpen, Brain, ChevronRight, Clock, Database, Flame, Snowflake, TrendingUp, Zap } from 'lucide-react-native';
import React, { useCallback, useState } from 'react';
import { ScrollView, StyleSheet, Text, TouchableOpacity, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

const DAY_NAME_KEYS = ['statsSun', 'statsMon', 'statsTue', 'statsWed', 'statsThu', 'statsFri', 'statsSat'] as const;

interface WeekRecap {
    thisWeek: number;
    activeDays: number;
    bestDayIndex: number | null;
    bestCount: number;
    deltaPct: number | null; // vs previous 7 days; null when last week was empty
}

// Sums the last 7 days (incl. today) and the 7 before from the per-day
// review counts the heatmap already stores.
function computeWeekRecap(dailyReviews: Record<string, number> | undefined): WeekRecap {
    const recap: WeekRecap = { thisWeek: 0, activeDays: 0, bestDayIndex: null, bestCount: 0, deltaPct: null };
    if (!dailyReviews) return recap;
    let lastWeek = 0;
    for (let i = 0; i < 14; i++) {
        const d = new Date();
        d.setDate(d.getDate() - i);
        const key = localDateKey(d);
        const n = dailyReviews[key] || 0;
        if (i < 7) {
            recap.thisWeek += n;
            if (n > 0) recap.activeDays++;
            if (n > recap.bestCount) {
                recap.bestCount = n;
                recap.bestDayIndex = d.getDay();
            }
        } else {
            lastWeek += n;
        }
    }
    if (lastWeek > 0) {
        recap.deltaPct = Math.round(((recap.thisWeek - lastWeek) / lastWeek) * 100);
    }
    return recap;
}

function StatRow({ icon: Icon, label, value, onPress }: any) {
    const cardColor = useThemeColor({}, 'card');
    const textColor = useThemeColor({}, 'text');
    const mutedForeground = useThemeColor({}, 'mutedForeground');
    const accentColor = useThemeColor({}, 'primary');
    const secondaryBg = useThemeColor({}, 'secondary');
    return (
        <TouchableOpacity
            accessibilityRole="button"
            style={[styles.item, { backgroundColor: cardColor }]}
            onPress={onPress}
            activeOpacity={onPress ? 0.7 : 1}
        >
            <View style={[styles.iconContainer, { backgroundColor: secondaryBg }]}>
                <Icon size={20} color={accentColor} strokeWidth={2.5} />
            </View>
            <Text style={[styles.itemLabel, { color: textColor }]}>{label}</Text>
            {value !== undefined && <Text style={[styles.itemValue, { color: mutedForeground }]}>{value}</Text>}
            {onPress && <ChevronRight size={18} color={mutedForeground} />}
        </TouchableOpacity>
    );
}

function SectionHeader({ title }: { title: string }) {
    const mutedForeground = useThemeColor({}, 'mutedForeground');
    return <Text style={[styles.sectionHeader, { color: mutedForeground }]}>{title}</Text>;
}

export default function StatsScreen() {
    const insets = useSafeAreaInsets();

    const backgroundColor = useThemeColor({}, 'background');
    const cardColor = useThemeColor({}, 'card');
    const textColor = useThemeColor({}, 'text');
    const mutedForeground = useThemeColor({}, 'mutedForeground');
    const accentColor = useThemeColor({}, 'primary');
    const successColor = useThemeColor({}, 'success');
    const warningColor = useThemeColor({}, 'warning');
    const dangerColor = useThemeColor({}, 'danger');

    const router = useRouter();
    const { t } = useLanguage();
    const [stats, setStats] = useState<UserStats | null>(null);
    const [deckCount, setDeckCount] = useState(0);
    const [hardest, setHardest] = useState<HardCard[]>([]);
    const [reflections, setReflections] = useState<ReflectionEntry[]>([]);

    useFocusEffect(
        useCallback(() => {
            Promise.all([getUserStats(), getDecks(), getHardestCards(8), getRecentReflections(5)])
                .then(([userStats, decks, hard, recentReflections]) => {
                    setStats(userStats);
                    setDeckCount(decks.filter(d => d.type !== 'pdf').length); // PDFs live in the library, not among the decks
                    setHardest(hard);
                    setReflections(recentReflections);
                })
                .catch(() => { });
        }, [])
    );

    const formatReflectionDate = (ts: number): string => {
        const date = new Date(ts);
        const today = new Date();
        const yesterday = new Date();
        yesterday.setDate(today.getDate() - 1);
        const sameDay = (a: Date, b: Date) => a.toDateString() === b.toDateString();
        if (sameDay(date, today)) return t('statsToday');
        if (sameDay(date, yesterday)) return t('statsYesterday');
        return date.toLocaleDateString();
    };

    // Drill all listed hard cards, grouped per deck and chained like a
    // Today session.
    const drillHardest = () => {
        if (hardest.length === 0) return;
        const byDeck = new Map<string, TodayDeckEntry>();
        for (const c of hardest) {
            const entry = byDeck.get(c.deckId) ?? { deckId: c.deckId, deckName: c.deckName, uri: c.deckUri, cardIndices: [] };
            if (!entry.cardIndices.includes(c.cardIndex)) entry.cardIndices.push(c.cardIndex);
            byDeck.set(c.deckId, entry);
        }
        const entries = Array.from(byDeck.values());
        const first = startTodaySession({ entries, totalCards: hardest.length, dueCount: 0, examCount: 0, trickyCount: hardest.length });
        if (!first) return;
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

    const recap = computeWeekRecap(stats?.dailyReviews);

    const formatStudyTime = (seconds: number) => {
        if (seconds < 60) return t('statsSeconds').replace('{n}', String(seconds));
        const hours = Math.floor(seconds / 3600);
        const minutes = Math.floor((seconds % 3600) / 60);
        return hours > 0
            ? t('statsHoursMinutes').replace('{h}', String(hours)).replace('{m}', String(minutes))
            : t('statsMinutes').replace('{n}', String(minutes));
    };

    const displayStreak = stats ? liveStreak(stats) : 0;

    const level = getLevelInfo(stats?.totalXp ?? 0);
    const unlocked = stats ? unlockedCount(stats) : 0;

    const { wide } = useAdaptiveLayout();
    // Weeks of the activity calendar that fit its card (17 on phones), measured
    // so an open iPad sidebar or a narrow window is accounted for
    const [heatmapCardWidth, setHeatmapCardWidth] = useState(0);
    const heatmapWeeks = Math.max(17, Math.min(52, Math.floor((heatmapCardWidth - 40) / 17)));
    // Blocks of the screen: one column on phones, a two-column dashboard on
    // iPad and the open foldable (progress on the left, cards and totals on the right)
    const levelBlock = (
        <>
                {stats && <LevelCard stats={stats} displayStreak={displayStreak} />}
        </>
    );
    const weekBlock = (
        <>
                {recap.thisWeek > 0 && (
                    <>
                        <SectionHeader title={t('statsThisWeek')} />
                        <View style={[styles.recapCard, { backgroundColor: cardColor }]}>
                            <View style={styles.recapTop}>
                                <Text style={[styles.recapBig, { color: textColor }]}>{recap.thisWeek}</Text>
                                <View style={{ flex: 1 }}>
                                    <Text style={[styles.recapLabel, { color: mutedForeground }]}>
                                        {t('statsCardsLast7Days')}
                                    </Text>
                                    {recap.deltaPct !== null && (
                                        <Text style={[styles.recapDelta, { color: recap.deltaPct >= 0 ? successColor : dangerColor }]}>
                                            {recap.deltaPct >= 0 ? '▲' : '▼'} {t('statsVsWeekBefore').replace('{n}', String(Math.abs(recap.deltaPct)))}
                                        </Text>
                                    )}
                                </View>
                            </View>
                            <Text style={[styles.recapSub, { color: mutedForeground }]}>
                                {t(recap.activeDays === 1 ? 'statsActiveDayOne' : 'statsActiveDayMany').replace('{n}', String(recap.activeDays))}
                                {recap.bestDayIndex !== null ? t('statsBestDay').replace('{day}', t(DAY_NAME_KEYS[recap.bestDayIndex])).replace('{n}', String(recap.bestCount)) : ''}
                            </Text>
                        </View>
                    </>
                )}
        </>
    );
    const activityBlock = (
        <>
                <SectionHeader title={t('statsActivity')} />
                <View style={[styles.heatmapCard, { backgroundColor: cardColor }]} onLayout={e => setHeatmapCardWidth(e.nativeEvent.layout.width)}>
                    <ReviewHeatmap data={stats?.dailyReviews} weeks={heatmapWeeks} />
                </View>
        </>
    );
    const hardestBlock = (
        <>
                {hardest.length > 0 && (
                    <>
                        <View style={styles.hardHeaderRow}>
                            <SectionHeader title={t('statsToughestCards')} />
                            <TouchableOpacity
                                style={[styles.hardDrillBtn, { backgroundColor: accentColor }]}
                                onPress={drillHardest}
                                accessibilityLabel={t('a11yDrillToughest')}
                                accessibilityRole="button"
                            >
                                <Brain size={13} color={backgroundColor} strokeWidth={2.5} />
                                <Text style={[styles.hardDrillText, { color: backgroundColor }]}>{t('statsDrill')}</Text>
                            </TouchableOpacity>
                        </View>
                        <View style={styles.group}>
                            {hardest.map(c => (
                                <View key={`${c.deckId}-${c.cardIndex}`} style={[styles.item, { backgroundColor: cardColor }]}>
                                    <View style={[styles.hardDot, { backgroundColor: c.easeFactor <= 1.5 ? dangerColor : warningColor }]} />
                                    <View style={{ flex: 1 }}>
                                        <Text style={[styles.hardQuestion, { color: textColor }]} numberOfLines={1}>{toDisplayText(c.question)}</Text>
                                        <Text style={[styles.hardDeck, { color: mutedForeground }]} numberOfLines={1}>{c.deckName}</Text>
                                    </View>
                                </View>
                            ))}
                        </View>
                    </>
                )}
        </>
    );
    const reflectionsBlock = (
        <>
                {reflections.length > 0 && (
                    <>
                        <SectionHeader title={t('statsReflectionsTitle')} />
                        <View style={styles.group}>
                            {reflections.map(r => (
                                <View key={r.id} style={[styles.item, { backgroundColor: cardColor }]}>
                                    {/* Same leading marker as the toughest-card
                                        rows above, so the two lists share one
                                        left edge instead of stepping in and out. */}
                                    <View style={[styles.reflectionDot, { backgroundColor: mutedForeground }]} />
                                    <View style={{ flex: 1 }}>
                                        <Text style={[styles.hardQuestion, { color: textColor }]} numberOfLines={2}>{r.note}</Text>
                                        <Text style={[styles.hardDeck, { color: mutedForeground }]} numberOfLines={1}>
                                            {r.deckName} · {formatReflectionDate(r.createdAt)}
                                        </Text>
                                    </View>
                                </View>
                            ))}
                        </View>
                    </>
                )}
        </>
    );
    const lifetimeBlock = (
        <>
                <SectionHeader title={t('statsLifetime')} />
                <View style={styles.group}>
                    <StatRow icon={Zap} label={t('statsLevelLabel')} value={t('statsLvlRank').replace('{n}', String(level.level)).replace('{rank}', t(rankLabelKey(level.rank)))} />
                    <StatRow icon={Zap} label={t('statsTotalXp')} value={`${(stats?.totalXp ?? 0).toLocaleString()} XP`} />
                    <StatRow icon={BookOpen} label={t('statsCardsReviewed')} value={`${stats?.totalCardsReviewed ?? 0}`} />
                    <StatRow icon={Clock} label={t('statsStudyTime')} value={formatStudyTime(stats?.totalStudyTime ?? 0)} />
                    <StatRow icon={Flame} label={t('statsCurrentStreak')} value={t(displayStreak === 1 ? 'statsDayOne' : 'statsDayMany').replace('{n}', String(displayStreak))} />
                    <StatRow icon={TrendingUp} label={t('statsLongestStreak')} value={t(stats?.longestStreak === 1 ? 'statsDayOne' : 'statsDayMany').replace('{n}', String(stats?.longestStreak ?? 0))} />
                    <StatRow icon={Snowflake} label={t('statsStreakFreezes')} value={`${stats?.streakFreezes ?? 0}`} />
                    <StatRow icon={Database} label={t('decks')} value={`${deckCount}`} />
                </View>
        </>
    );
    const achievementsBlock = (
        <>
                <SectionHeader title={t('statsAchievementsTitle')} />
                <View style={styles.group}>
                    <StatRow
                        icon={Award}
                        label={t('statsAchievements')}
                        value={`${unlocked} / ${ACHIEVEMENTS.length}`}
                        onPress={() => router.push('/achievements')}
                    />
                </View>
        </>
    );
    return (
        <>
            <Stack.Screen
                options={{
                    title: t('stats'),
                    headerRight: () => (
                        <View style={[styles.levelPill, { backgroundColor: accentColor + '18' }]}>
                            <Zap size={13} color={accentColor} strokeWidth={2.5} fill={accentColor} />
                            <Text style={[styles.levelPillText, { color: accentColor }]}>{t('statsLevel').replace('{n}', String(level.level))}</Text>
                        </View>
                    ),
                }}
            />
            <ScrollView
                // The scroll view is the screen's first view so the native large
                // title tracks it and collapses into the bar
                style={[styles.container, { backgroundColor }]}
                // Scrolls under the transparent navigation bar; the large title collapses
                contentInsetAdjustmentBehavior="automatic"
                showsVerticalScrollIndicator={false}
                contentContainerStyle={[wide ? styles.dashboard : readableColumn, { paddingHorizontal: 20, paddingBottom: insets.bottom + 40 }]}
            >
                {wide ? (
                    <View style={styles.dashRow}>
                        <View style={styles.dashCol}>{levelBlock}{weekBlock}{activityBlock}{achievementsBlock}</View>
                        <View style={styles.dashCol}>{hardestBlock}{reflectionsBlock}{lifetimeBlock}</View>
                    </View>
                ) : (
                    <>{levelBlock}{weekBlock}{activityBlock}{hardestBlock}{reflectionsBlock}{lifetimeBlock}{achievementsBlock}</>
                )}
            </ScrollView>
        </>
    );
}

const styles = StyleSheet.create({
    dashboard: { width: '100%', maxWidth: 1240, alignSelf: 'center' },
    dashRow: { flexDirection: 'row', alignItems: 'flex-start', gap: 24 },
    dashCol: { flex: 1, minWidth: 0 },
    container: {
        flex: 1,
    },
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
    levelPill: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 5,
        paddingHorizontal: 12,
        paddingVertical: 7,
        borderRadius: 14,
    },
    levelPillText: {
        fontSize: 13,
        fontWeight: '800',
    },
    sectionHeader: {
        fontSize: 12,
        fontWeight: '800',
        letterSpacing: 1.2,
        marginBottom: 12,
        marginTop: 20,
        marginLeft: 4,
        textTransform: 'uppercase',
    },
    heatmapCard: {
        borderRadius: 24,
        padding: 16,
        alignItems: 'center',
    },
    recapCard: {
        borderRadius: 24,
        padding: 18,
        gap: 8,
    },
    recapTop: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 14,
    },
    recapBig: {
        fontSize: 40,
        fontWeight: '900',
        letterSpacing: -1,
    },
    recapLabel: {
        fontSize: 13,
        fontWeight: '600',
    },
    recapDelta: {
        fontSize: 12,
        fontWeight: '800',
        marginTop: 2,
    },
    recapSub: {
        fontSize: 12,
        fontWeight: '600',
    },
    hardHeaderRow: {
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'space-between',
        paddingRight: 4,
    },
    hardDrillBtn: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 5,
        paddingHorizontal: 12,
        paddingVertical: 6,
        borderRadius: 12,
        marginTop: 8,
    },
    hardDrillText: {
        fontSize: 12,
        fontWeight: '900',
    },
    hardDot: {
        width: 10,
        height: 10,
        borderRadius: 5,
        marginRight: 14,
        marginLeft: 4,
    },
    reflectionDot: {
        width: 6,
        height: 6,
        borderRadius: 3,
        opacity: 0.5,
        marginRight: 16,
        marginLeft: 6,
    },
    hardQuestion: {
        fontSize: 14,
        fontWeight: '700',
    },
    hardDeck: {
        fontSize: 11,
        fontWeight: '600',
        marginTop: 1,
    },
    group: {
        borderRadius: 24,
        overflow: 'hidden',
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
});
