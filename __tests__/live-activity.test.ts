import * as fs from 'fs';
import * as path from 'path';
import { translations, TranslationKey } from '@/constants/translations';
import { activityPhaseFor, focusActivityKey } from '@/hooks/use-focus-live-activity';

const mockNative = {
    areActivitiesEnabled: jest.fn(() => true),
    start: jest.fn(async () => 'act-1'),
    update: jest.fn(async () => true),
    end: jest.fn(async () => undefined),
    endAll: jest.fn(async () => undefined),
};
jest.mock('expo-modules-core', () => ({ requireOptionalNativeModule: () => mockNative }));
jest.mock('react-native', () => ({ Platform: { OS: 'ios' } }));

// eslint-disable-next-line @typescript-eslint/no-require-imports
const LA = require('@/utils/LiveActivity') as typeof import('@/utils/LiveActivity');

const t = (key: TranslationKey) => translations.en[key];
const NOW = 1_800_000_000_000;

beforeEach(() => {
    jest.clearAllMocks();
    mockNative.update.mockImplementation(async () => true);
    LA.resetLiveActivityForTests();
});

describe('focusActivityState', () => {
    const base = { secondsLeft: 15 * 60, totalSeconds: 25 * 60, minutes: 25, graceMs: 10_000, now: NOW, t };

    it('counts down to the session end with the plant stage as detail', () => {
        const s = LA.focusActivityState({ ...base, phase: 'focus' });
        expect(s.endsAt).toBe(NOW + 15 * 60_000);
        expect(s.startedAt).toBe(NOW - 10 * 60_000);
        expect(s.progress).toBeCloseTo(0.4);
        expect(s.title).toBe('Stay focused');
        expect(s.detail).toBe('Growing');
        expect(s.staleAt).toBe(s.endsAt);
    });

    it('freezes the clock while paused', () => {
        const s = LA.focusActivityState({ ...base, phase: 'paused' });
        expect(s.endsAt).toBeNull();
        expect(s.remainingSeconds).toBe(15 * 60);
        expect(s.title).toBe('Paused');
    });

    it('counts the grace period down while away and goes stale when the plant wilts', () => {
        const s = LA.focusActivityState({ ...base, phase: 'away', awayStartedAt: NOW - 3000 });
        expect(s.startedAt).toBe(NOW - 3000);
        expect(s.endsAt).toBe(NOW + 7000);
        expect(s.staleAt).toBe(NOW + 7000);
        expect(s.staleTitle).toBe('Your plant wilted');
    });

    it('shows the bloom with the session length once done', () => {
        const s = LA.focusActivityState({ ...base, phase: 'done', secondsLeft: 0 });
        expect(s.progress).toBe(1);
        expect(s.detail).toBe('25 focused minutes');
    });

    it('localises through the translations', () => {
        const de = (key: TranslationKey) => translations.de[key];
        const s = LA.focusActivityState({ ...base, phase: 'wilted', t: de });
        expect(s.title).toBe(translations.de.focusWilted);
        expect(s.detail).toBe(translations.de.liveWiltedDetail);
    });
});

describe('plantStageKey', () => {
    it('follows the study companion thresholds', () => {
        expect(LA.plantStageKey(0)).toBe('focusPlantSeedling');
        expect(LA.plantStageKey(0.2)).toBe('focusPlantSprouting');
        expect(LA.plantStageKey(0.5)).toBe('focusPlantGrowing');
        expect(LA.plantStageKey(0.9)).toBe('focusPlantFlourishing');
        expect(LA.plantStageKey(1)).toBe('focusPlantInBloom');
    });
});

describe('controller', () => {
    const state = LA.focusActivityState({ phase: 'focus', secondsLeft: 60, totalSeconds: 60, minutes: 1, graceMs: 10_000, now: NOW, t });

    it('starts once, then updates the same activity', async () => {
        await LA.showLiveActivity('focus', 'Focus Session', state);
        await LA.showLiveActivity('focus', 'Focus Session', state);
        expect(mockNative.start).toHaveBeenCalledTimes(1);
        expect(mockNative.update).toHaveBeenCalledWith('act-1', state);
    });

    it('starts a new activity for a break', async () => {
        await LA.showLiveActivity('focus', 'Focus Session', state);
        await LA.showLiveActivity('break', 'Focus Session', state);
        expect(mockNative.start).toHaveBeenCalledTimes(2);
    });

    it('starts again when the tracked activity is gone', async () => {
        await LA.showLiveActivity('focus', 'Focus Session', state);
        mockNative.update.mockImplementation(async () => false);
        await LA.showLiveActivity('focus', 'Focus Session', state);
        expect(mockNative.start).toHaveBeenCalledTimes(2);
    });

    it('does nothing when Live Activities are turned off', async () => {
        mockNative.areActivitiesEnabled.mockReturnValueOnce(false);
        await LA.showLiveActivity('focus', 'Focus Session', state);
        expect(mockNative.start).not.toHaveBeenCalled();
    });

    it('ends with a final state that lingers, or at once without one', async () => {
        await LA.showLiveActivity('focus', 'Focus Session', state);
        await LA.endLiveActivity(state, 600);
        expect(mockNative.end).toHaveBeenLastCalledWith('act-1', state, 600);
        await LA.showLiveActivity('focus', 'Focus Session', state);
        await LA.endLiveActivity();
        expect(mockNative.end).toHaveBeenLastCalledWith('act-1', null, 0);
    });

    it('survives a failing native call', async () => {
        mockNative.start.mockImplementationOnce(async () => { throw new Error('budget'); });
        await expect(LA.showLiveActivity('focus', 'Focus Session', state)).resolves.toBeUndefined();
        await LA.endLiveActivity();
        expect(mockNative.end).not.toHaveBeenCalled();
    });
});

describe('focus screen mapping', () => {
    it('maps screen phases to activity phases', () => {
        expect(activityPhaseFor('setup', false)).toBeNull();
        expect(activityPhaseFor('running', false)).toBe('focus');
        expect(activityPhaseFor('running', true)).toBe('away');
        expect(activityPhaseFor('dead', false)).toBe('wilted');
    });

    it('only changes the update key every 5 % of growth', () => {
        expect(focusActivityKey('focus', 0.41, null)).toBe(focusActivityKey('focus', 0.44, null));
        expect(focusActivityKey('focus', 0.44, null)).not.toBe(focusActivityKey('focus', 0.46, null));
        expect(focusActivityKey('away', 0.44, 1)).not.toBe(focusActivityKey('focus', 0.44, null));
    });
});

describe('native sources', () => {
    const root = path.resolve(__dirname, '..');
    const read = (p: string) => fs.readFileSync(path.join(root, p), 'utf8');

    it('keeps both copies of the ActivityAttributes identical', () => {
        // ActivityKit matches the app's and the extension's type by name and shape
        expect(read('modules/sprig-live-activity/ios/SprigActivityAttributes.swift'))
            .toBe(read('targets/sprig-activity/SprigActivityAttributes.swift'));
    });

    it('sends every field the Swift ContentState decodes', () => {
        const swift = read('targets/sprig-activity/SprigActivityAttributes.swift');
        const fields = [...swift.matchAll(/public var (\w+):/g)].map(m => m[1]).filter(f => f !== 'kind' && f !== 'name');
        const state = LA.focusActivityState({ phase: 'focus', secondsLeft: 1, totalSeconds: 1, minutes: 1, graceMs: 1, now: NOW, t });
        for (const f of fields) expect(state).toHaveProperty(f);
    });

    it('uses no yellow in the activity', () => {
        const swift = read('targets/sprig-activity/SprigLiveActivity.swift');
        expect(swift).not.toMatch(/\.yellow|\.orange|facc15|fbbf24/i);
    });
});
