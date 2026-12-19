import { HeaderHeightContext } from 'expo-router/react-navigation';
import { useContext } from 'react';
import { Dimensions, Platform, useWindowDimensions, ViewStyle } from 'react-native';

// One set of size rules for every screen, so iPad (full screen, split view,
// Stage Manager windows) and both screens of a foldable get layouts made for
// their width instead of a stretched phone column. Everything keys off the
// window size, not the device: a narrow split-view pane on an iPad is laid
// out like a phone, and the layout follows live when a window is resized or
// a foldable is opened or closed.

/** Text, forms and settings stop growing here (about 75 characters a line). */
export const READABLE_MAX_WIDTH = 720;
/** Grids (decks, audio, grove) may use more of the screen, then centre. */
export const GRID_MAX_WIDTH = 1120;
/** From this window width on, screens may show two panes side by side. */
export const WIDE_BREAKPOINT = 700;
/**
 * Extra top space for screens that draw their own header, when the app runs
 * in a resizable iPad window: the window controls (the three dots) sit in the
 * top-left corner and the safe-area inset doesn't cover them. Native stack
 * headers make room on their own.
 */
export const WINDOW_CONTROLS_INSET = 22;

/** True when an iPad app runs in a window smaller than the screen. */
export function isWindowedIpad(width: number, height: number): boolean {
    if (Platform.OS !== 'ios' || !Platform.isPad) return false;
    const screen = Dimensions.get('screen');
    return width < screen.width - 1 || height < screen.height - 1;
}

/**
 * From this window width on, list screens become a split view: the list on
 * the left, the selected item on the right (iPad full screen and wide
 * windows, the open foldable). Narrower windows push a detail screen.
 */
export const SPLIT_BREAKPOINT = 800;

/** Width of the list pane in a split view. */
export function splitListWidth(windowWidth: number): number {
    return Math.round(Math.min(440, Math.max(320, windowWidth * 0.4)));
}

/** Content column that stops at the readable width and stays centred. */
export const readableColumn: ViewStyle = { width: '100%', maxWidth: READABLE_MAX_WIDTH, alignSelf: 'center' };
/** Same for grids. */
export const gridColumn: ViewStyle = { width: '100%', maxWidth: GRID_MAX_WIDTH, alignSelf: 'center' };

/**
 * Number of columns for a grid whose items should be at least `minItemWidth`
 * wide. Phones keep their two columns (`min`), wider windows add more.
 */
export function gridColumns(windowWidth: number, minItemWidth: number, min = 1, max = 5, horizontalPadding = 32): number {
    const usable = Math.min(windowWidth, GRID_MAX_WIDTH) - horizontalPadding;
    return Math.max(min, Math.min(max, Math.floor(usable / minItemWidth)));
}

/**
 * Width cap for one item of a `flex: 1` grid row, so a half-empty last row
 * keeps the same item width instead of stretching its items.
 */
export function gridItemMaxWidth(windowWidth: number, columns: number, itemMargin: number, horizontalPadding = 32): number {
    const usable = Math.min(windowWidth, GRID_MAX_WIDTH) - horizontalPadding;
    return usable / columns - itemMargin * 2;
}

export function useAdaptiveLayout() {
    const { width, height, fontScale } = useWindowDimensions();
    return {
        width,
        height,
        fontScale,
        /** Window is wide enough for two panes or a sidebar. */
        wide: width >= WIDE_BREAKPOINT,
        /** List screens show list and detail side by side. */
        split: width >= SPLIT_BREAKPOINT,
        /** Width of the list pane when `split`. */
        listWidth: splitListWidth(width),
        /** Window is wider than tall (iPad landscape, an open foldable on its side). */
        landscape: width > height,
        /** Width the content actually gets inside a readable column. */
        readableWidth: Math.min(width, READABLE_MAX_WIDTH),
        /** Add to the top padding of a self-drawn header (see WINDOW_CONTROLS_INSET). */
        windowControlsInset: isWindowedIpad(width, height) ? WINDOW_CONTROLS_INSET : 0,
    };
}

/**
 * Height of the screen's navigation bar, 0 outside a navigator. Panes of a
 * split view that aren't the screen's main scroll view pad by this, since
 * the bar is transparent and iOS only insets the main scroll view.
 */
export function useNavBarHeight(): number {
    return useContext(HeaderHeightContext) ?? 0;
}
