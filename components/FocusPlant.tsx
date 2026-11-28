import { TranslationKey } from '@/constants/translations';
import { useLanguage } from '@/contexts/LanguageContext';
import { useReducedMotion } from '@/hooks/use-reduced-motion';
import { useThemeColor } from '@/hooks/use-theme-color';
import * as Haptics from '@/utils/AppHaptics';
import { RotateCcw } from 'lucide-react-native';
import React, { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Animated, AppState, AppStateStatus, StyleSheet, Text, TouchableOpacity, View } from 'react-native';
import { cancelNotification, ensureNotificationPermissions, scheduleFocusWarning } from '../utils/Notifications';
import { GrowingPlant } from './GrowingPlant';

// Grace period: leave the app for longer than this and the plant withers.
const GRACE_MS = 10_000;

// The plant reaches full bloom after 6 minutes of focus.
const BLOOM_SECONDS = 360;

interface Stage {
    min: number;      // focus seconds needed to reach this stage
    labelKey: TranslationKey;
}

const STAGES: Stage[] = [
    { min: 0, labelKey: 'focusPlantSeedling' },
    { min: 45, labelKey: 'focusPlantSprouting' },
    { min: 120, labelKey: 'focusPlantGrowing' },
    { min: 240, labelKey: 'focusPlantFlourishing' },
    { min: BLOOM_SECONDS, labelKey: 'focusPlantInBloom' },
];

function stageIndexFor(seconds: number): number {
    let idx = 0;
    for (let i = 0; i < STAGES.length; i++) {
        if (seconds >= STAGES[i].min) idx = i;
    }
    return idx;
}

function formatTime(totalSeconds: number): string {
    const m = Math.floor(totalSeconds / 60);
    const s = totalSeconds % 60;
    return `${m}:${s.toString().padStart(2, '0')}`;
}

interface FocusPlantProps {
    // Only grows while the study session is actually running
    active: boolean;
}

// A Forest-style focus companion. The plant grows the longer you stay
// focused in the app; if you leave the app for more than GRACE_MS and
// come back, it withers and has to be replanted.
export function FocusPlant({ active }: FocusPlantProps) {
    const { t } = useLanguage();
    const [focusSeconds, setFocusSeconds] = useState(0);
    const [dead, setDead] = useState(false);

    const awayStartRef = useRef<number | null>(null);
    const tickRef = useRef<ReturnType<typeof setInterval> | null>(null);
    const warningIdRef = useRef<string | null>(null);

    // Mirror state into refs so the AppState listener (subscribed once) always
    // reads the latest values without re-subscribing.
    const deadRef = useRef(dead);
    const activeRef = useRef(active);
    useLayoutEffect(() => {
        deadRef.current = dead;
        activeRef.current = active;
    }, [dead, active]);

    const [popAnim] = useState(() => new Animated.Value(1));
    const reducedMotion = useReducedMotion();
    const [swayAnim] = useState(() => new Animated.Value(0));

    const textColor = useThemeColor({}, 'text');
    const mutedForeground = useThemeColor({}, 'mutedForeground');
    const secondaryBg = useThemeColor({}, 'secondary');
    const primaryColor = useThemeColor({}, 'primary');
    const primaryForeground = useThemeColor({}, 'primaryForeground');
    const dangerColor = useThemeColor({}, 'danger');

    const stageIndex = stageIndexFor(focusSeconds);
    const stage = STAGES[stageIndex];

    // Progress toward the next stage (0..1); full once in bloom
    const nextStage = STAGES[stageIndex + 1];
    const stageProgress = nextStage
        ? Math.min(1, (focusSeconds - stage.min) / (nextStage.min - stage.min))
        : 1;

    // Tick focus time forward once per second while active, foregrounded,
    // and alive. Backgrounding suspends JS, so time only counts in-app.
    useEffect(() => {
        const shouldRun = active && !dead;
        if (shouldRun) {
            tickRef.current = setInterval(() => {
                setFocusSeconds(s => s + 1);
            }, 1000);
        }
        return () => {
            if (tickRef.current) {
                clearInterval(tickRef.current);
                tickRef.current = null;
            }
        };
    }, [active, dead]);

    // Ask for notification permission once a focus session is underway, so we
    // can warn the user if they wander off and the plant is about to wilt.
    useEffect(() => {
        if (active) ensureNotificationPermissions();
    }, [active]);

    // Watch for the user leaving the app. Subscribed once; reads live state
    // via refs. Any non-active state (background OR inactive — iOS reports
    // 'inactive' when minimizing) starts the away clock and schedules a wilt
    // notification. Returning after the grace period kills the plant.
    useEffect(() => {
        const handleChange = (next: AppStateStatus) => {
            if (next === 'active') {
                const start = awayStartRef.current;
                awayStartRef.current = null;
                // If we came back in time, cancel the pending wilt notification
                cancelNotification(warningIdRef.current);
                warningIdRef.current = null;
                if (start !== null && !deadRef.current && activeRef.current) {
                    if (Date.now() - start > GRACE_MS) {
                        setDead(true);
                        Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
                    }
                }
            } else {
                // Leaving the app (background/inactive). Only arm once.
                if (awayStartRef.current === null && activeRef.current && !deadRef.current) {
                    awayStartRef.current = Date.now();
                    scheduleFocusWarning(GRACE_MS / 1000).then(id => {
                        // If we already returned before scheduling resolved, drop it
                        if (awayStartRef.current === null) {
                            cancelNotification(id);
                        } else {
                            warningIdRef.current = id;
                        }
                    });
                }
            }
        };
        const sub = AppState.addEventListener('change', handleChange);
        return () => sub.remove();
    }, []);

    // Pop the plant when it advances to a new growth stage
    useEffect(() => {
        popAnim.setValue(0.55);
        Animated.spring(popAnim, {
            toValue: 1,
            friction: 4,
            tension: 90,
            useNativeDriver: true,
        }).start();
        if (stageIndex > 0) {
            Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
        }
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [stageIndex]);

    // Gentle idle sway while the plant is alive
    useEffect(() => {
        if (dead || reducedMotion) {
            swayAnim.stopAnimation();
            swayAnim.setValue(0);
            return;
        }
        const loop = Animated.loop(
            Animated.sequence([
                Animated.timing(swayAnim, { toValue: 1, duration: 2200, useNativeDriver: true }),
                Animated.timing(swayAnim, { toValue: -1, duration: 2200, useNativeDriver: true }),
            ])
        );
        loop.start();
        return () => loop.stop();
    }, [dead, swayAnim, reducedMotion]);

    const replant = () => {
        setDead(false);
        setFocusSeconds(0);
        awayStartRef.current = null;
        cancelNotification(warningIdRef.current);
        warningIdRef.current = null;
        Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium);
    };

    // Cancel any pending wilt notification if we leave the study screen
    useEffect(() => {
        return () => {
            cancelNotification(warningIdRef.current);
            warningIdRef.current = null;
        };
    }, []);

    const rotate = swayAnim.interpolate({
        inputRange: [-1, 1],
        outputRange: ['-4deg', '4deg'],
    });

    // The pot grows a little with each stage, but inside a fixed-size slot so
    // the bar keeps a constant height — study screens measure their pager
    // against this bar, and a resizing bar would misalign their pages.
    const potSize = 46 + stageIndex * 5;
    const plantSize = potSize - 8;
    const growth = Math.min(1, focusSeconds / BLOOM_SECONDS);

    if (dead) {
        return (
            <View style={[styles.container, { backgroundColor: dangerColor + '14' }]}>
                <View style={styles.potSlot}>
                    <View style={[styles.pot, { width: potSize, height: potSize, backgroundColor: dangerColor + '1F' }]}>
                        <GrowingPlant wilted progress={1} size={plantSize} color="#a8a29e" soilColor={dangerColor + '2A'} />
                    </View>
                </View>
                <View style={styles.info}>
                    <Text style={[styles.title, { color: dangerColor }]}>{t('focusPlantWithered')}</Text>
                    <Text style={[styles.subtitle, { color: mutedForeground }]} numberOfLines={2}>
                        {t('focusPlantWitheredHint')}
                    </Text>
                </View>
                <TouchableOpacity
                    accessibilityRole="button"
                    style={[styles.replantBtn, { backgroundColor: primaryColor }]}
                    onPress={replant}
                    activeOpacity={0.85}
                >
                    <RotateCcw size={16} color={primaryForeground} strokeWidth={2.5} />
                    <Text style={[styles.replantText, { color: primaryForeground }]}>{t('focusPlantReplant')}</Text>
                </TouchableOpacity>
            </View>
        );
    }

    return (
        <View style={[styles.container, { backgroundColor: secondaryBg }]}>
            <View style={styles.potSlot}>
                <Animated.View style={[
                    styles.pot,
                    { width: potSize, height: potSize, backgroundColor: primaryColor + '18', transform: [{ scale: popAnim }, { rotate }] },
                ]}>
                    <GrowingPlant progress={growth} size={plantSize} color={primaryColor} soilColor={primaryColor + '2A'} />
                </Animated.View>
            </View>

            <View style={styles.info}>
                <Text style={[styles.title, { color: textColor }]}>{t(stage.labelKey)}</Text>
                <View style={[styles.progressTrack, { backgroundColor: primaryColor + '20' }]}>
                    <View style={[styles.progressFill, { width: `${Math.round(stageProgress * 100)}%`, backgroundColor: primaryColor }]} />
                </View>
            </View>

            <View style={styles.timerWrap}>
                <Text style={[styles.timer, { color: textColor }]}>{formatTime(focusSeconds)}</Text>
                <Text style={[styles.timerLabel, { color: mutedForeground }]}>{t('focusPlantTimerLabel')}</Text>
            </View>
        </View>
    );
}

const styles = StyleSheet.create({
    container: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 14,
        marginHorizontal: 20,
        marginTop: 8,
        marginBottom: 4,
        paddingVertical: 10,
        paddingHorizontal: 14,
        borderRadius: 20,
    },
    // Sized for the largest pot (46 + 4 stages * 5) so growth never changes
    // the bar's outer height.
    potSlot: {
        width: 66,
        height: 66,
        alignItems: 'center',
        justifyContent: 'center',
    },
    pot: {
        borderRadius: 16,
        alignItems: 'center',
        justifyContent: 'center',
    },
    info: {
        flex: 1,
        gap: 6,
    },
    title: {
        fontSize: 14,
        fontWeight: '800',
        letterSpacing: -0.2,
    },
    subtitle: {
        fontSize: 11,
        fontWeight: '500',
    },
    progressTrack: {
        height: 5,
        borderRadius: 3,
        overflow: 'hidden',
    },
    progressFill: {
        height: '100%',
        borderRadius: 3,
    },
    timerWrap: {
        alignItems: 'center',
        minWidth: 48,
    },
    timer: {
        fontSize: 18,
        fontWeight: '900',
        letterSpacing: -0.5,
        fontVariant: ['tabular-nums'],
    },
    timerLabel: {
        fontSize: 9,
        fontWeight: '700',
        textTransform: 'uppercase',
        letterSpacing: 1,
    },
    replantBtn: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 6,
        paddingHorizontal: 14,
        paddingVertical: 9,
        borderRadius: 14,
    },
    replantText: {
        fontSize: 13,
        fontWeight: '800',
    },
});
