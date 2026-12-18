import { requireOptionalNativeModule } from 'expo-modules-core';
import { Platform } from 'react-native';
import type { TranslationKey } from '../constants/translations';

// The focus session's Live Activity (Lock Screen and Dynamic Island, iOS
// 16.2+). The SwiftUI side lives in targets/sprig-activity, the ActivityKit
// bridge in modules/sprig-live-activity. Everything here degrades to a no-op
// on Android, on web, in Expo Go and when the user turned Live Activities
// off — like notifications, this is a nice-to-have that must never break a
// session.

export type ActivityPhase = 'focus' | 'paused' | 'away' | 'break' | 'done' | 'wilted';
export type ActivityKind = 'focus' | 'break';

// Mirrors SprigActivityAttributes.ContentState (plus staleAt) — dates are
// epoch milliseconds.
export interface ActivityState {
    phase: ActivityPhase;
    endsAt: number | null;
    startedAt: number | null;
    remainingSeconds: number;
    progress: number;
    title: string;
    detail: string;
    staleTitle: string;
    staleAt: number | null;
}

interface NativeLiveActivity {
    areActivitiesEnabled(): boolean;
    start(kind: string, name: string, state: ActivityState): Promise<string>;
    update(id: string, state: ActivityState): Promise<boolean>;
    end(id: string, state: ActivityState | null, dismissAfterSeconds: number): Promise<void>;
    endAll(): Promise<void>;
}

let nativeModule: NativeLiveActivity | null | undefined;
function getNative(): NativeLiveActivity | null {
    if (nativeModule === undefined) {
        nativeModule = Platform.OS === 'ios' ? requireOptionalNativeModule<NativeLiveActivity>('SprigLiveActivity') : null;
    }
    return nativeModule;
}

// Growth stages of the focus plant, as fractions of the session — the same
// thresholds the study-screen companion uses (45 s, 2, 4 and 6 of 6 min).
const STAGES: { at: number; key: TranslationKey }[] = [
    { at: 0, key: 'focusPlantSeedling' },
    { at: 0.125, key: 'focusPlantSprouting' },
    { at: 1 / 3, key: 'focusPlantGrowing' },
    { at: 2 / 3, key: 'focusPlantFlourishing' },
    { at: 1, key: 'focusPlantInBloom' },
];

export function plantStageKey(progress: number): TranslationKey {
    let key = STAGES[0].key;
    for (const s of STAGES) if (progress >= s.at) key = s.key;
    return key;
}

export interface FocusActivityInput {
    phase: ActivityPhase;
    secondsLeft: number;
    totalSeconds: number;
    minutes: number;
    // Set while a running session is in the background: when the user left.
    awayStartedAt?: number | null;
    graceMs: number;
    now: number;
    t: (key: TranslationKey) => string;
}

// Pure: what the Live Activity should show for the focus screen's state.
export function focusActivityState(input: FocusActivityInput): ActivityState {
    const { phase, secondsLeft, totalSeconds, minutes, awayStartedAt, graceMs, now, t } = input;
    const total = Math.max(1, totalSeconds);
    const left = Math.max(0, Math.round(secondsLeft));
    const progress = Math.min(1, Math.max(0, (total - left) / total));
    const endsAt = now + left * 1000;
    const startedAt = endsAt - total * 1000;
    const stage = t(plantStageKey(progress));
    const base = { remainingSeconds: left, progress, staleTitle: '', staleAt: null };

    switch (phase) {
        case 'focus':
            // A running session that is still showing after its end was
            // left behind (the app was killed): let iOS mark it outdated.
            return { ...base, phase, endsAt, startedAt, title: t('focusStayFocused'), detail: stage, staleAt: endsAt };
        case 'away': {
            const away = awayStartedAt ?? now;
            const wiltsAt = away + graceMs;
            return {
                ...base, phase, endsAt: wiltsAt, startedAt: away,
                title: t('liveAwayTitle'), detail: t('liveAwayDetail'),
                staleTitle: t('focusWilted'), staleAt: wiltsAt,
            };
        }
        case 'paused':
            return { ...base, phase, endsAt: null, startedAt: null, title: t('focusPaused'), detail: stage };
        case 'break':
            return { ...base, phase, endsAt, startedAt, title: t('liveBreakTitle'), detail: t('focusRelax'), staleAt: endsAt };
        case 'done':
            return {
                ...base, phase, endsAt: null, startedAt: null, remainingSeconds: 0, progress: 1,
                title: t('focusBloomed'), detail: t('liveDoneDetail').replace('{n}', String(minutes)),
            };
        case 'wilted':
            return { ...base, phase, endsAt: null, startedAt: null, title: t('focusWilted'), detail: t('liveWiltedDetail') };
    }
}

// --- controller -----------------------------------------------------------
// One activity at a time. Calls are chained so a quick start → update → end
// reaches ActivityKit in order even though each native call is async.

let currentId: string | null = null;
let currentKind: ActivityKind | null = null;
let chain: Promise<void> = Promise.resolve();

function enqueue(work: () => Promise<void>): Promise<void> {
    chain = chain.then(work).catch(() => {
        // A failed request (activities disabled, budget exhausted) leaves no
        // activity behind; forget it so the next call starts fresh.
        currentId = null;
        currentKind = null;
    });
    return chain;
}

export function liveActivitiesAvailable(): boolean {
    try {
        const native = getNative();
        return !!native && native.areActivitiesEnabled();
    } catch {
        return false;
    }
}

// Starts the activity, or updates it when one of the same kind is showing.
export function showLiveActivity(kind: ActivityKind, name: string, state: ActivityState): Promise<void> {
    const native = getNative();
    if (!native) return Promise.resolve();
    return enqueue(async () => {
        if (currentId && currentKind === kind && (await native.update(currentId, state))) return;
        if (!native.areActivitiesEnabled()) return;
        currentId = await native.start(kind, name, state);
        currentKind = kind;
    });
}

// Ends the activity. With a final state it stays on the Lock Screen for
// `dismissAfterSeconds`; without one it disappears at once.
export function endLiveActivity(finalState: ActivityState | null = null, dismissAfterSeconds = 0): Promise<void> {
    const native = getNative();
    if (!native) return Promise.resolve();
    return enqueue(async () => {
        const id = currentId;
        currentId = null;
        currentKind = null;
        if (id) await native.end(id, finalState, finalState ? dismissAfterSeconds : 0);
    });
}

// Removes every Sprig activity, including one a killed run left behind.
export function endAllLiveActivities(): Promise<void> {
    const native = getNative();
    if (!native) return Promise.resolve();
    return enqueue(async () => {
        currentId = null;
        currentKind = null;
        await native.endAll();
    });
}

// For tests: forget the tracked activity.
export function resetLiveActivityForTests(): void {
    currentId = null;
    currentKind = null;
    chain = Promise.resolve();
}
