import { useThemeColor } from '@/hooks/use-theme-color';
import { Stack } from 'expo-router';

// Each tab has its own navigation stack, so its screen gets the native iOS
// navigation bar: a large title that collapses into the bar on scroll, the
// system search field and toolbar buttons (Liquid Glass on iOS 26+).
export default function TabStackLayout() {
  const text = useThemeColor({}, 'text');
  const background = useThemeColor({}, 'background');
  return (
    <Stack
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
