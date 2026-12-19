import { useLanguage } from '@/contexts/LanguageContext';
import { ActivityPhase, endLiveActivity, focusActivityState, showLiveActivity } from '@/utils/LiveActivity';
import { useEffect, useLayoutEffect, useRef } from 'react';

export type FocusScreenPhase = 'setup' | 'running' | 'paused' | 'done' | 'dead' | 'break';

// How long a finished session stays on the Lock Screen after it ended.
export const DONE_DISMISS_SECONDS = 10 * 60;
export const WILTED_DISMISS_SECONDS = 5 * 60;

export function activityPhaseFor(phase: FocusScreenPhase, away: boolean): ActivityPhase | null {
    switch (phase) {
        case 'running': return away ? 'away' : 'focus';
        case 'paused': return 'paused';
        case 'break': return 'break';
        case 'done': return 'done';
        case 'dead': return 'wilted';
        default: return null;
    }
}

// Updates are sent when something visible changes: the phase, leaving or
// returning, and every 5 % of growth (the countdown itself runs on its own
// in the activity, so per-second updates are neither needed nor allowed).
export function focusActivityKey(phase: ActivityPhase | null, progress: number, awayStartedAt: number | null): string {
    const bucket = Math.floor(Math.min(1, Math.max(0, progress)) * 20);
    return `${phase}|${bucket}|${awayStartedAt ?? ''}`;
}

interface Options {
    phase: FocusScreenPhase;
    secondsLeft: number;
    total: number;
    minutes: number;
    awayStartedAt: number | null;
    graceMs: number;
}

// Mirrors the focus screen into its Live Activity (Lock Screen, Dynamic
// Island) and removes it when the screen goes away.
export function useFocusLiveActivity({ phase, secondsLeft, total, minutes, awayStartedAt, graceMs }: Options) {
    const { t } = useLanguage();
    const activityPhase = activityPhaseFor(phase, awayStartedAt !== null);
    const progress = total > 0 ? (total - secondsLeft) / total : 0;
    const key = focusActivityKey(activityPhase, progress, awayStartedAt);

    const latest = useRef({ secondsLeft, total, minutes, awayStartedAt, graceMs, t });
    useLayoutEffect(() => {
        latest.current = { secondsLeft, total, minutes, awayStartedAt, graceMs, t };
    });

    useEffect(() => {
        const { secondsLeft: left, total: tot, minutes: mins, awayStartedAt: away, graceMs: grace, t: tr } = latest.current;
        if (!activityPhase) {
            endLiveActivity().catch(() => { });
            return;
        }
        const state = focusActivityState({
            phase: activityPhase, secondsLeft: left, totalSeconds: tot, minutes: mins,
            awayStartedAt: away, graceMs: grace, now: Date.now(), t: tr,
        });
        if (activityPhase === 'done') endLiveActivity(state, DONE_DISMISS_SECONDS).catch(() => { });
        else if (activityPhase === 'wilted') endLiveActivity(state, WILTED_DISMISS_SECONDS).catch(() => { });
        else showLiveActivity(activityPhase === 'break' ? 'break' : 'focus', tr('homeFocusSession'), state).catch(() => { });
        // eslint-disable-next-line react-hooks/exhaustive-deps -- `key` captures every visible change; the rest is read from `latest`
    }, [key]);

    useEffect(() => () => { endLiveActivity().catch(() => { }); }, []);
}
