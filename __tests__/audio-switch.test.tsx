import React from 'react';
import { act, create, ReactTestRenderer } from 'react-test-renderer';
import { Text, TouchableOpacity } from 'react-native';
import AudioPlayerScreen from '@/app/(tabs)/audio';
import { setAudioPosition } from '@/utils/Storage';

// Fast track switching: tap A, tap B, and tap C while B is still seeking to
// its resume point. The position saved for A must be A's, never B's.

const mockTracks = [
    { id: 'a', name: 'Track A', uri: 'file:///a.m4a', folderId: null, position: 100 },
    { id: 'b', name: 'Track B', uri: 'file:///b.m4a', folderId: null, position: 50 },
    { id: 'c', name: 'Track C', uri: 'file:///c.m4a', folderId: null },
];
const mockPendingSeeks: (() => void)[] = [];
jest.mock('expo-audio', () => ({
    setAudioModeAsync: async () => { },
    createAudioPlayer: ({ uri }: { uri: string }) => {
        const player = {
            currentTime: uri === 'file:///a.m4a' ? 120 : uri === 'file:///b.m4a' ? 7 : 0,
            duration: 300,
            playing: false,
            addListener: () => ({ remove: () => { } }),
            setPlaybackRate: () => { },
            // B's seek stays pending until the test releases it
            seekTo: (to: number) => uri === 'file:///b.m4a'
                ? new Promise<void>(resolve => mockPendingSeeks.push(() => { player.currentTime = to; resolve(); }))
                : Promise.resolve().then(() => { player.currentTime = to; }),
            play: () => { player.playing = true; },
            pause: () => { player.playing = false; },
            remove: () => { },
            setActiveForLockScreen: () => { },
            clearLockScreenControls: () => { },
        };
        return player;
    },
}));
jest.mock('@/utils/Storage', () => ({
    getAudioFiles: jest.fn(async () => mockTracks),
    getFolders: jest.fn(async () => []),
    setAudioPosition: jest.fn(),
    deleteAudioFile: jest.fn(), deleteFolder: jest.fn(), saveAudioFile: jest.fn(),
    saveFolder: jest.fn(), updateAudioFile: jest.fn(), updateFolder: jest.fn(),
}));
jest.mock('@/utils/WebServer', () => ({ subscribeWebServerSaves: () => () => { } }));
jest.mock('@/components/ui/Toast', () => ({ useToast: () => ({ showToast: () => { } }) }));
jest.mock('@/contexts/LanguageContext', () => ({ useLanguage: () => ({ t: (k: string) => k }) }));
jest.mock('@/hooks/use-tab-press-reset', () => ({ useTabPressReset: () => { } }));
jest.mock('@/hooks/use-theme-color', () => ({ useThemeColor: () => '#000000' }));
jest.mock('@/components/ui/ConfirmDialog', () => ({ useConfirm: () => async () => false }));
jest.mock('@/components/FolderCard', () => ({ FolderCard: () => null }));
jest.mock('@/components/SoundMixer', () => ({ SoundMixer: () => null }));
jest.mock('@/components/ui/BottomSheet', () => ({ BottomSheet: () => null }));
jest.mock('@/components/ui/Button', () => ({ Button: () => null }));
jest.mock('@/components/ui/Input', () => ({ Input: () => null }));
jest.mock('@react-native-community/slider', () => () => null);
jest.mock('expo-blur', () => ({ BlurView: ({ children }: { children?: React.ReactNode }) => children ?? null }));
jest.mock('expo-document-picker', () => ({}));
jest.mock('expo-router', () => ({
    useFocusEffect: (cb: () => void) => { jest.requireActual('react').useEffect(cb, [cb]); },
    // The screen sets its native navigation bar; nothing to render in tests
    Stack: { Screen: () => null },
}));
jest.mock('react-native-safe-area-context', () => ({
    useSafeAreaInsets: () => ({ top: 0, bottom: 0, left: 0, right: 0 }),
}));
jest.mock('lucide-react-native', () => new Proxy({}, { get: () => () => null }));

const flush = () => act(async () => { await new Promise(r => setTimeout(r, 0)); });

function pressTrack(tree: ReactTestRenderer, name: string) {
    const textOf = (n: { props: { children?: unknown } }) => [n.props.children].flat().join('');
    // The innermost touchable holding the track's name is its list card
    const card = tree.root.findAllByType(TouchableOpacity)
        .filter(t => t.findAllByType(Text).some(n => textOf(n) === name))
        .sort((x, y) => x.findAllByType(Text).length - y.findAllByType(Text).length)[0];
    act(() => { card.props.onPress(); });
}

describe('audio track switching', () => {
    it('never saves the next track\'s position under the previous track', async () => {
        let tree!: ReactTestRenderer;
        await act(async () => { tree = create(<AudioPlayerScreen />); });
        await flush();

        pressTrack(tree, 'Track A');
        await flush();
        pressTrack(tree, 'Track B'); // B now seeking, A still shown as current
        await flush();
        pressTrack(tree, 'Track C'); // superseded B while it was seeking
        await flush();
        mockPendingSeeks.forEach(release => release());
        await flush();

        const calls = (setAudioPosition as jest.Mock).mock.calls;
        // A resumed at 100 and was left there; B's player position (7) is
        // filed under B, never under A
        expect(calls.filter(([id]) => id === 'a').map(([, at]) => at)).toEqual([100]);
        expect(calls).toContainEqual(['b', 7]);
        tree.unmount();
    });
});
