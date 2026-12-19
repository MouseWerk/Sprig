import { useThemeColor } from '@/hooks/use-theme-color';
import { Stack } from 'expo-router';
import React from 'react';
import { Platform, View } from 'react-native';
import { SafeAreaInsetsContext, SafeAreaProvider, SafeAreaView, useSafeAreaInsets } from 'react-native-safe-area-context';

// Keeps a tab's content clear of the iPad sidebar. When the system tab bar
// turns into a sidebar (landscape, or the user opens it), UIKit moves the
// screen's safe area past it: the native navigation bar follows on its own,
// React content doesn't. A provider measured inside the screen sees that
// inset, the content pads its sides by it, and the screens below still get
// the window insets they were written against.
function SidebarSafeArea({ children }: { children: React.ReactNode }) {
  const windowInsets = useSafeAreaInsets();
  if (Platform.OS !== 'ios' || !Platform.isPad) return <>{children}</>;
  return (
    <SafeAreaProvider style={{ flex: 1 }}>
      <SafeAreaView edges={['left', 'right']} style={{ flex: 1 }}>
        {/* Inner box: absolutely placed panes (split views) measure from here,
            inside the padding, not from the padded view's edge */}
        <View style={{ flex: 1 }}>
          <SafeAreaInsetsContext.Provider value={windowInsets}>{children}</SafeAreaInsetsContext.Provider>
        </View>
      </SafeAreaView>
    </SafeAreaProvider>
  );
}

// Each tab has its own navigation stack, so its screen gets the native iOS
// navigation bar: a large title that collapses into the bar on scroll, the
// system search field and toolbar buttons (Liquid Glass on iOS 26+).
export function TabStack() {
  const text = useThemeColor({}, 'text');
  const background = useThemeColor({}, 'background');
  return (
    <Stack
      screenLayout={({ children }) => <SidebarSafeArea>{children}</SidebarSafeArea>}
      screenOptions={{
        headerLargeTitle: true,
        headerTransparent: true,
        headerLargeTitleShadowVisible: false,
        headerShadowVisible: false,
        headerTintColor: text,
        headerLargeStyle: { backgroundColor: 'transparent' },
        contentStyle: { backgroundColor: background },
      }}
    />
  );
}
