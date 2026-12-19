import { GrowingPlant } from '@/components/GrowingPlant';
import { SoundMixer, anySoundPlaying, stopAllSounds } from '@/components/SoundMixer';
import { useConfirm } from '@/components/ui/ConfirmDialog';
import { useToast } from '@/components/ui/Toast';
import { useLanguage } from '@/contexts/LanguageContext';
import { useFocusLiveActivity } from '@/hooks/use-focus-live-activity';
import { useThemeColor } from '@/hooks/use-theme-color';
import * as Haptics from '@/utils/AppHaptics';
import { FOCUS_MINUTES_OPTIONS, getPrefsSync, setPref } from '@/utils/Preferences';
import { rankLabelKey } from '@/utils/Levels';
import { recordFocusSession } from '@/utils/Storage';
import { activateKeepAwakeAsync, deactivateKeepAwake } from 'expo-keep-awake';
import { Stack, useNavigation, usePreventRemove } from 'expo-router';
import { Coffee, Music, Pause, Play, RotateCcw, X } from 'lucide-react-native';
import React, { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { AppState, AppStateStatus, StyleSheet, Text, TouchableOpacity, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import Svg, { Circle } from 'react-native-svg';
import { cancelNotification, ensureNotificationPermissions, scheduleBreakOver, scheduleFocusWarning } from '../utils/Notifications';

const GRACE_MS = 10_000;
const DURATIONS = FOCUS_MINUTES_OPTIONS;
const BREAK_MINUTES = 5;

function fmt(totalSeconds: number): string {
    const m = Math.floor(totalSeconds / 60);
    const s = totalSeconds % 60;
    return `${m}:${s.toString().padStart(2, '0')}`;
}

type Phase = 'setup' | 'running' | 'paused' | 'done' | 'dead' | 'break';

interface RingProps { size: number; progress: number; color: string; track: string; }
function Ring({ size, progress, color, track }: RingProps) {
    const stroke = 12;
    const r = (size - stroke) / 2;
    const c = 2 * Math.PI * r;
    const center = size / 2;
    return (
        <Svg width={size} height={size} style={StyleSheet.absoluteFill}>
            <Circle cx={center} cy={center} r={r} stroke={track} strokeWidth={stroke} fill="none" />
            <Circle
                cx={center} cy={center} r={r} stroke={color} strokeWidth={stroke} fill="none"
                strokeDasharray={c} strokeDashoffset={c * (1 - Math.max(0, Math.min(1, progress)))}
                strokeLinecap="round" transform={`rotate(-90 ${center} ${center})`}
            />
        </Svg>
    );
}

export default function FocusScreen() {
    const insets = useSafeAreaInsets();
    const { showToast } = useToast();
    const confirm = useConfirm();
    // Typed loosely: expo-router's root param list does not declare the stack's beforeRemove event.
    const navigation = useNavigation<any>();
    const { t } = useLanguage();

    const [phase, setPhase] = useState<Phase>('setup');
    const [minutes, setMinutes] = useState(() => getPrefsSync().defaultFocusMinutes);
    const [secondsLeft, setSecondsLeft] = useState(() => getPrefsSync().defaultFocusMinutes * 60);
    const [mixerVisible, setMixerVisible] = useState(false);
    const [soundsOn, setSoundsOn] = useState(false);

    const [total, setTotal] = useState(() => getPrefsSync().defaultFocusMinutes * 60);
    // When the running countdown reaches zero, on the monotonic clock. The
    // countdown used to subtract one per interval tick, and timers are
    // throttled or paused while the screen is off or the app is in the
    // background (within the grace period), so a 25-minute session ran
    // noticeably longer than 25 minutes.
    const endAtRef = useRef(0);
    const secondsLeftRef = useRef(secondsLeft);
    useLayoutEffect(() => {
        secondsLeftRef.current = secondsLeft;
    }, [secondsLeft]);
    const awayStartRef = useRef<number | null>(null);
    // The same moment as state, for the Live Activity's "come back" countdown
    const [awayStartedAt, setAwayStartedAt] = useState<number | null>(null);
    const warningIdRef = useRef<string | null>(null);
    const breakOverIdRef = useRef<string | null>(null);
    const finishedRef = useRef(false);
    const phaseRef = useRef<Phase>('setup');
    useLayoutEffect(() => {
        phaseRef.current = phase;
    }, [phase]);

    const backgroundColor = useThemeColor({}, 'background');
    const textColor = useThemeColor({}, 'text');
    const mutedForeground = useThemeColor({}, 'mutedForeground');
    const secondaryBg = useThemeColor({}, 'secondary');
    const primaryColor = useThemeColor({}, 'primary');
    const primaryForeground = useThemeColor({}, 'primaryForeground');
    const successColor = useThemeColor({}, 'success');
    const dangerColor = useThemeColor({}, 'danger');

    // The screen dimming/locking mid-session would background the app and
    // wilt the plant — keep the display on while a session or break runs.
    useEffect(() => {
        if (phase !== 'running' && phase !== 'break') return;
        activateKeepAwakeAsync('focus-session').catch(() => { });
        return () => { deactivateKeepAwake('focus-session'); };
    }, [phase]);

    // Countdown ticker. Entering running or break (start, resume, a new
    // break) sets the deadline from what is left; each tick only reads it.
    useEffect(() => {
        if (phase !== 'running' && phase !== 'break') return;
        endAtRef.current = performance.now() + secondsLeftRef.current * 1000;
        const t = setInterval(() => {
            setSecondsLeft(Math.max(0, Math.ceil((endAtRef.current - performance.now()) / 1000)));
        }, 1000);
        return () => clearInterval(t);
    }, [phase]);

    const finishSession = () => {
        setPhase('done');
        Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
        recordFocusSession(minutes)
            .then(result => {
                let delay = 400;
                showToast({ message: t('focusComplete').replace('{xp}', String(result.xpGained)), type: 'success' });
                if (result.leveledUp) {
                    setTimeout(() => showToast({ message: t('focusLevelUp').replace('{level}', String(result.newLevel)).replace('{rank}', t(rankLabelKey(result.newRank))), type: 'success' }), delay);
                    delay += 600;
                }
                result.newAchievements.forEach(a => {
                    setTimeout(() => showToast({ message: t('focusAchievementUnlocked').replace('{title}', t(a.titleKey)), type: 'success' }), delay);
                    delay += 600;
                });
            })
            .catch(() => { });
    };

    // Handle reaching zero here (not inside the tick updater) so completion
    // side effects run exactly once, even under StrictMode / React Compiler.
    useEffect(() => {
        if (secondsLeft > 0) return;
        if (phase === 'running' && !finishedRef.current) {
            finishedRef.current = true;
            finishSession();
        } else if (phase === 'break') {
            Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
            // eslint-disable-next-line react-hooks/set-state-in-effect -- one-shot transition when the break countdown hits zero; kept out of the tick so it runs exactly once (see above)
            setPhase('setup');
        }
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [secondsLeft, phase]);

    // Leave-to-wilt: minimizing during a running session kills the plant.
    // Leaving during a break is fine; a notification says when it is over.
    useEffect(() => {
        const handle = (next: AppStateStatus) => {
            if (next === 'active') {
                const start = awayStartRef.current;
                awayStartRef.current = null;
                setAwayStartedAt(null);
                cancelNotification(warningIdRef.current);
                warningIdRef.current = null;
                cancelNotification(breakOverIdRef.current);
                breakOverIdRef.current = null;
                if (start !== null && phaseRef.current === 'running' && Date.now() - start > GRACE_MS) {
                    setPhase('dead');
                    Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
                }
            } else if (phaseRef.current === 'running' && awayStartRef.current === null) {
                const now = Date.now();
                awayStartRef.current = now;
                setAwayStartedAt(now);
                scheduleFocusWarning(GRACE_MS / 1000).then(id => {
                    if (awayStartRef.current === null) cancelNotification(id);
                    else warningIdRef.current = id;
                });
            } else if (phaseRef.current === 'break' && breakOverIdRef.current === null) {
                const left = (endAtRef.current - performance.now()) / 1000;
                if (left >= 1) {
                    breakOverIdRef.current = 'pending';
                    scheduleBreakOver(left).then(id => {
                        if (breakOverIdRef.current === 'pending') breakOverIdRef.current = id;
                        else cancelNotification(id);
                    });
                }
            }
        };
        const sub = AppState.addEventListener('change', handle);
        return () => sub.remove();
    }, []);

    useEffect(() => {
        return () => {
            cancelNotification(warningIdRef.current);
            if (breakOverIdRef.current !== 'pending') cancelNotification(breakOverIdRef.current);
            breakOverIdRef.current = null;
        };
    }, []);

    // Lock Screen / Dynamic Island
    useFocusLiveActivity({ phase, secondsLeft, total, minutes, awayStartedAt, graceMs: GRACE_MS });

    // Leaving mid-session (back button, swipe-back) would silently kill the plant —
    // confirm first. usePreventRemove also covers iOS's native back button and
    // gesture, which a plain beforeRemove listener can't stop. Setup/done/dead
    // phases navigate away freely.
    const [confirmedLeave, setConfirmedLeave] = useState<{ action: any } | null>(null);
    usePreventRemove((phase === 'running' || phase === 'paused') && !confirmedLeave, ({ data }) => {
        confirm({
            title: t('focusGiveUpTitle'),
            message: t('focusGiveUpMessage'),
            confirmText: t('focusGiveUp'),
            destructive: true,
        }).then(ok => {
            if (ok) setConfirmedLeave({ action: data.action });
        });
    });
    useEffect(() => {
        if (confirmedLeave) navigation.dispatch(confirmedLeave.action);
    }, [confirmedLeave, navigation]);

    const startSession = async (mins: number) => {
        await ensureNotificationPermissions();
        finishedRef.current = false;
        setTotal(mins * 60);
        setMinutes(mins);
        setSecondsLeft(mins * 60);
        setPhase('running');
        Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium);
    };

    const togglePause = () => {
        setPhase(p => (p === 'running' ? 'paused' : 'running'));
        Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
    };

    const giveUp = () => {
        awayStartRef.current = null;
        setAwayStartedAt(null);
        finishedRef.current = false;
        cancelNotification(warningIdRef.current);
        setPhase('setup');
        setSecondsLeft(minutes * 60);
    };

    const replant = () => {
        finishedRef.current = false;
        setPhase('setup');
        setSecondsLeft(minutes * 60);
        awayStartRef.current = null;
        setAwayStartedAt(null);
    };

    const startBreak = () => {
        setSecondsLeft(BREAK_MINUTES * 60);
        setTotal(BREAK_MINUTES * 60);
        setPhase('break');
    };

    const stopSounds = async () => {
        await stopAllSounds();
        setSoundsOn(false);
    };

    const elapsed = total - secondsLeft;
    const progress = total > 0 ? elapsed / total : 0;

    return (
        <View style={[styles.container, { backgroundColor, paddingTop: insets.top, paddingBottom: insets.bottom + 20 }]}>
            <Stack.Screen options={{
                title: t('homeFocusSession'),
                headerStyle: { backgroundColor },
                headerTintColor: textColor,
                headerShadowVisible: false,
            }} />

            {phase === 'setup' && (
                <View style={styles.center}>
                    <View style={{ marginBottom: 8 }}>
                        <GrowingPlant progress={0} size={120} color={primaryColor} soilColor={secondaryBg} sway />
                    </View>
                    <Text style={[styles.title, { color: textColor }]}>{t('focusSetupTitle')}</Text>
                    <Text style={[styles.subtitle, { color: mutedForeground }]}>
                        {t('focusSetupSubtitle')}
                    </Text>

                    <View style={styles.durationRow}>
                        {DURATIONS.map(d => (
                            <TouchableOpacity
                                accessibilityRole="button"
                                key={d}
                                style={[styles.durationChip, { backgroundColor: minutes === d ? primaryColor : secondaryBg }]}
                                accessibilityState={{ selected: minutes === d }}
                                onPress={() => {
                                    setMinutes(d);
                                    setSecondsLeft(d * 60);
                                    // Remember the pick as the new default length
                                    setPref('defaultFocusMinutes', d);
                                }}
                                activeOpacity={0.85}
                            >
                                <Text style={{ color: minutes === d ? primaryForeground : textColor, fontWeight: '900', fontSize: 18 }}>{d}</Text>
                                <Text style={{ color: minutes === d ? primaryForeground : mutedForeground, fontWeight: '700', fontSize: 10 }}>{t('focusMin')}</Text>
                            </TouchableOpacity>
                        ))}
                    </View>

                    <TouchableOpacity accessibilityRole="button" style={[styles.primaryBtn, { backgroundColor: primaryColor }]} onPress={() => startSession(minutes)} activeOpacity={0.9}>
                        <Play size={20} color={primaryForeground} fill={primaryForeground} />
                        <Text style={[styles.primaryBtnText, { color: primaryForeground }]}>{t('focusStartFocusing')}</Text>
                    </TouchableOpacity>

                    <TouchableOpacity accessibilityRole="button" style={styles.soundLink} onPress={() => setMixerVisible(true)}>
                        <Music size={16} color={mutedForeground} />
                        <Text style={[styles.soundLinkText, { color: mutedForeground }]}>
                            {soundsOn ? t('focusAmbientSoundsOn') : t('focusAddAmbientSounds')}
                        </Text>
                    </TouchableOpacity>
                </View>
            )}

            {(phase === 'running' || phase === 'paused' || phase === 'break') && (
                <View style={styles.center}>
                    {phase === 'break' && <Text style={[styles.breakLabel, { color: primaryColor }]}>{t('focusBreakLabel')}</Text>}
                    <View style={styles.ringWrap}>
                        <Ring size={280} progress={progress} color={phase === 'break' ? successColor : primaryColor} track={secondaryBg} />
                        <View style={styles.ringInner}>
                            <View style={{ marginBottom: 2 }}>
                                {phase === 'break'
                                    ? <View style={{ height: 104, justifyContent: 'center' }}><Coffee size={56} color={successColor} strokeWidth={2} /></View>
                                    : <GrowingPlant progress={progress} size={104} color={primaryColor} soilColor={secondaryBg} sway={phase === 'running'} />}
                            </View>
                            <Text style={[styles.timer, { color: textColor }]}>{fmt(secondsLeft)}</Text>
                            <Text style={[styles.timerSub, { color: mutedForeground }]}>
                                {phase === 'paused' ? t('focusPaused') : phase === 'break' ? t('focusRelax') : t('focusStayFocused')}
                            </Text>
                        </View>
                    </View>

                    {phase !== 'break' && (
                        <View style={styles.controlsRow}>
                            <TouchableOpacity
                                style={[styles.circleBtn, { backgroundColor: secondaryBg }]}
                                onPress={giveUp}
                                accessibilityLabel={t('a11yGiveUpSession')}
                                accessibilityRole="button"
                            >
                                <X size={24} color={textColor} />
                            </TouchableOpacity>
                            <TouchableOpacity
                                style={[styles.circleBtn, styles.bigBtn, { backgroundColor: primaryColor }]}
                                onPress={togglePause}
                                accessibilityLabel={t(phase === 'running' ? 'a11yPauseSession' : 'a11yResumeSession')}
                                accessibilityRole="button"
                            >
                                {phase === 'running'
                                    ? <Pause size={30} color={primaryForeground} fill={primaryForeground} />
                                    : <Play size={30} color={primaryForeground} fill={primaryForeground} />}
                            </TouchableOpacity>
                            <TouchableOpacity
                                style={[styles.circleBtn, { backgroundColor: soundsOn ? primaryColor : secondaryBg }]}
                                onPress={() => setMixerVisible(true)}
                                accessibilityLabel={t('a11yOpenSoundMixer')}
                                accessibilityRole="button"
                            >
                                <Music size={22} color={soundsOn ? primaryForeground : textColor} />
                            </TouchableOpacity>
                        </View>
                    )}
                </View>
            )}

            {phase === 'done' && (
                <View style={styles.center}>
                    <View style={{ marginBottom: 12 }}>
                        <GrowingPlant progress={1} size={150} color={primaryColor} soilColor={secondaryBg} sway />
                    </View>
                    <Text style={[styles.title, { color: textColor }]}>{t('focusBloomed')}</Text>
                    <Text style={[styles.subtitle, { color: mutedForeground }]}>
                        {t('focusBloomedSubtitle').replace('{n}', String(minutes))}
                    </Text>
                    <TouchableOpacity style={[styles.primaryBtn, { backgroundColor: primaryColor }]} onPress={startBreak} activeOpacity={0.9} accessibilityRole="button">
                        <Coffee size={18} color={primaryForeground} strokeWidth={2.5} />
                        <Text style={[styles.primaryBtnText, { color: primaryForeground }]}>{t('focusTakeBreak').replace('{n}', String(BREAK_MINUTES))}</Text>
                    </TouchableOpacity>
                    <TouchableOpacity accessibilityRole="button" style={[styles.secondaryBtn, { backgroundColor: secondaryBg }]} onPress={() => setPhase('setup')} activeOpacity={0.9}>
                        <Text style={[styles.secondaryBtnText, { color: textColor }]}>{t('focusNewSession')}</Text>
                    </TouchableOpacity>
                </View>
            )}

            {phase === 'dead' && (
                <View style={styles.center}>
                    <View style={{ marginBottom: 12 }}>
                        <GrowingPlant progress={1} size={150} color="#a8a29e" soilColor={secondaryBg} wilted />
                    </View>
                    <Text style={[styles.title, { color: dangerColor }]}>{t('focusWilted')}</Text>
                    <Text style={[styles.subtitle, { color: mutedForeground }]}>
                        {t('focusWiltedSubtitle')}
                    </Text>
                    <TouchableOpacity accessibilityRole="button" style={[styles.primaryBtn, { backgroundColor: primaryColor }]} onPress={replant} activeOpacity={0.9}>
                        <RotateCcw size={18} color={primaryForeground} strokeWidth={2.5} />
                        <Text style={[styles.primaryBtnText, { color: primaryForeground }]}>{t('focusTryAgain')}</Text>
                    </TouchableOpacity>
                </View>
            )}

            <SoundMixer
                visible={mixerVisible}
                onClose={() => { setMixerVisible(false); setSoundsOn(anySoundPlaying()); }}
            />

            {soundsOn && !mixerVisible && (
                <TouchableOpacity accessibilityRole="button" style={styles.stopSoundsBar} onPress={stopSounds}>
                    <Text style={[styles.stopSoundsText, { color: mutedForeground }]}>{t('focusStopSounds')}</Text>
                </TouchableOpacity>
            )}
        </View>
    );
}

const styles = StyleSheet.create({
    container: { flex: 1 },
    center: { flex: 1, alignItems: 'center', justifyContent: 'center', paddingHorizontal: 32 },
    title: { fontSize: 26, fontWeight: '900', letterSpacing: -0.5, textAlign: 'center', marginBottom: 12 },
    subtitle: { fontSize: 15, lineHeight: 22, textAlign: 'center', marginBottom: 32, maxWidth: 320 },
    durationRow: { flexDirection: 'row', gap: 12, marginBottom: 36 },
    durationChip: {
        width: 64, height: 64, borderRadius: 20, alignItems: 'center', justifyContent: 'center',
    },
    primaryBtn: {
        flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 10,
        height: 58, borderRadius: 20, paddingHorizontal: 32, minWidth: 240,
    },
    primaryBtnText: { fontSize: 17, fontWeight: '800' },
    secondaryBtn: {
        height: 52, borderRadius: 18, paddingHorizontal: 32, alignItems: 'center', justifyContent: 'center',
        marginTop: 12, minWidth: 240,
    },
    secondaryBtnText: { fontSize: 16, fontWeight: '800' },
    soundLink: { flexDirection: 'row', alignItems: 'center', gap: 6, marginTop: 24 },
    soundLinkText: { fontSize: 14, fontWeight: '700' },
    ringWrap: { width: 280, height: 280, alignItems: 'center', justifyContent: 'center', marginBottom: 40 },
    ringInner: { alignItems: 'center', justifyContent: 'center' },
    timer: { fontSize: 52, fontWeight: '900', letterSpacing: -1, fontVariant: ['tabular-nums'], marginTop: 4 },
    timerSub: { fontSize: 14, fontWeight: '700', marginTop: 2 },
    breakLabel: { fontSize: 14, fontWeight: '900', letterSpacing: 2, marginBottom: 20 },
    controlsRow: { flexDirection: 'row', alignItems: 'center', gap: 24 },
    circleBtn: { width: 60, height: 60, borderRadius: 30, alignItems: 'center', justifyContent: 'center' },
    bigBtn: { width: 76, height: 76, borderRadius: 38 },
    stopSoundsBar: { position: 'absolute', bottom: 24, alignSelf: 'center', paddingVertical: 8, paddingHorizontal: 16 },
    stopSoundsText: { fontSize: 13, fontWeight: '700', textDecorationLine: 'underline' },
});
