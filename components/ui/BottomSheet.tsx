import { useReducedMotion } from '@/hooks/use-reduced-motion';
import React, { useEffect, useState } from 'react';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { Animated, Easing, KeyboardAvoidingView, Modal, Platform, StyleProp, StyleSheet, TouchableOpacity, ViewStyle } from 'react-native';

// Shared bottom-sheet with the SoundMixer's animation: the backdrop fades in
// while the sheet springs up, instead of the native "slide" Modal where the
// dark overlay pops in instantly with no transition.
//
// The modal stays mounted slightly longer than `visible` so the close
// animation (backdrop fade + sheet slide-down) can finish before the modal
// actually disappears.

const CLOSED_TRANSLATE_Y = 600;

interface BottomSheetProps {
    visible: boolean;
    onClose: () => void;
    // Style of the sheet container itself (background, radius, maxHeight…).
    // Applied directly so percentage maxHeight keeps resolving against the
    // full-screen overlay.
    sheetStyle?: StyleProp<ViewStyle>;
    children: React.ReactNode;
}

export function BottomSheet({ visible, onClose, sheetStyle, children }: BottomSheetProps) {
    const [mounted, setMounted] = useState(visible);
    const [overlayOpacity] = useState(() => new Animated.Value(0));
    const [sheetTranslateY] = useState(() => new Animated.Value(CLOSED_TRANSLATE_Y));
    const reducedMotion = useReducedMotion();
    // A Modal is its own native window, outside the root's side padding: keep
    // the sheet clear of a side sensor column (foldable outer screen)
    const { left: insetLeft, right: insetRight } = useSafeAreaInsets();

    // Mount as soon as the sheet opens, and with reduced motion unmount as
    // soon as it closes (adjusting state while rendering, not in the effect)
    if (visible && !mounted) setMounted(true);
    if (reducedMotion && !visible && mounted) setMounted(false);

    useEffect(() => {
        if (reducedMotion) {
            // Reduced motion: appear and disappear in place
            overlayOpacity.setValue(visible ? 1 : 0);
            sheetTranslateY.setValue(visible ? 0 : CLOSED_TRANSLATE_Y);
            return;
        }
        if (visible) {
            Animated.parallel([
                Animated.timing(overlayOpacity, { toValue: 1, duration: 220, useNativeDriver: true }),
                Animated.spring(sheetTranslateY, { toValue: 0, damping: 22, stiffness: 220, mass: 0.9, useNativeDriver: true }),
            ]).start();
        } else if (mounted) {
            Animated.parallel([
                Animated.timing(overlayOpacity, { toValue: 0, duration: 180, useNativeDriver: true }),
                Animated.timing(sheetTranslateY, { toValue: CLOSED_TRANSLATE_Y, duration: 200, easing: Easing.in(Easing.cubic), useNativeDriver: true }),
            ]).start(({ finished }) => {
                // A rapid reopen interrupts the close — don't unmount out from
                // under the animation that's now playing us back in.
                if (finished) setMounted(false);
            });
        }
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [visible, reducedMotion]);

    if (!mounted) return null;

    return (
        <Modal visible={mounted} animationType="none" transparent onRequestClose={onClose}>
            {/* Android resizes the window for the keyboard on its own, so a
                "height" behavior here shrinks the overlay a second time — after
                the keyboard closes the sheet is left floating above the bottom
                edge with a strip of the screen behind it showing through. Only
                iOS needs the manual padding. */}
            <KeyboardAvoidingView
                behavior={Platform.OS === 'ios' ? 'padding' : undefined}
                style={{ flex: 1 }}
            >
                <Animated.View style={[styles.overlay, { opacity: overlayOpacity, paddingLeft: insetLeft, paddingRight: insetRight }]}>
                    <TouchableOpacity accessible={false} style={styles.dismiss} activeOpacity={1} onPress={onClose} />
                    <Animated.View style={[sheetStyle, styles.sheetWidth, { transform: [{ translateY: sheetTranslateY }] }]}>
                        {children}
                    </Animated.View>
                </Animated.View>
            </KeyboardAvoidingView>
        </Modal>
    );
}

const styles = StyleSheet.create({
    overlay: {
        flex: 1,
        backgroundColor: 'rgba(0,0,0,0.6)',
        justifyContent: 'flex-end',
    },
    dismiss: {
        flex: 1,
    },
    // Phone-width sheet, centred, on iPad and open foldables: a form that
    // spans a 13-inch screen edge to edge is hard to read and reach
    sheetWidth: {
        width: '100%',
        maxWidth: 600,
        alignSelf: 'center',
    },
});
