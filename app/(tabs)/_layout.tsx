import { useLanguage } from '@/contexts/LanguageContext';
import { READABLE_MAX_WIDTH } from '@/hooks/use-adaptive-layout';
import { useThemeColor } from '@/hooks/use-theme-color';
import { Tabs } from 'expo-router';
import { NativeTabs } from 'expo-router/native-tabs';
import { BarChart3, Home, Layers, Library, Music, Settings } from 'lucide-react-native';
import React from 'react';
import { Platform, useWindowDimensions } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

// Android keeps the JS tab bar it shipped with.
function JsTabLayout() {
  const activeColor = useThemeColor({}, 'tint');
  const inactiveColor = useThemeColor({}, 'tabIconDefault');
  const backgroundColor = useThemeColor({}, 'background');
  const borderColor = useThemeColor({}, 'border');
  const insets = useSafeAreaInsets();
  const { fontScale, width } = useWindowDimensions();
  // iPad and open foldables use the phone's tab bar: icon above label, the six
  // items grouped in the centre column instead of spread over the whole width
  // with the labels beside the icons.
  const tabInset = Math.max(8, (width - READABLE_MAX_WIDTH) / 2);
  const { t } = useLanguage();
  // The labels grow with the system font size; a fixed bar height clipped
  // them at large text settings. 14 is the label line at 100 %.
  const labelHeight = Math.ceil(14 * Math.min(fontScale, 2));

  return (
    <Tabs
      screenOptions={{
        tabBarActiveTintColor: activeColor,
        tabBarInactiveTintColor: inactiveColor,
        tabBarStyle: {
          backgroundColor: backgroundColor,
          borderTopColor: borderColor,
          elevation: 0,
          shadowOpacity: 0,
          height: 50 + labelHeight + insets.bottom,
          paddingBottom: insets.bottom + 8, // Proper bottom padding for modern devices
          paddingTop: 12,
          paddingHorizontal: tabInset,
        },
        tabBarLabelPosition: 'below-icon',
        tabBarLabelStyle: {
          fontSize: 12,
          fontWeight: '600',
          marginTop: 4,
        },
        headerShown: false,
      }}>
      <Tabs.Screen
        name="(home)"
        options={{
          title: t('home'),
          tabBarIcon: ({ color, size }) => <Home size={28} color={color} strokeWidth={2.5} />,
        }}
      />
      <Tabs.Screen
        name="decks"
        options={{
          title: t('decks'),
          tabBarIcon: ({ color, size }) => <Layers size={28} color={color} strokeWidth={2.5} />,
        }}
      />
      <Tabs.Screen
        name="explore"
        options={{
          title: t('explore'),
          tabBarIcon: ({ color, size }) => <Library size={28} color={color} strokeWidth={2.5} />,
        }}
      />
      <Tabs.Screen
        name="audio"
        options={{
          title: t('audio'),
          tabBarIcon: ({ color, size }) => <Music size={28} color={color} strokeWidth={2.5} />,
        }}
      />
      <Tabs.Screen
        name="stats"
        options={{
          title: t('stats'),
          tabBarIcon: ({ color, size }) => <BarChart3 size={28} color={color} strokeWidth={2.5} />,
        }}
      />
      <Tabs.Screen
        name="settings"
        options={{
          title: t('settings'),
          tabBarLabel: t('tabSettings'),
          tabBarIcon: ({ color, size }) => <Settings size={28} color={color} strokeWidth={2.5} />,
        }}
      />
    </Tabs>
  );
}

// iOS uses the system tab bar (UITabBarController): the Liquid Glass bar at
// the bottom on iPhone; on iPad the floating tab bar at the top, which people
// can turn into a sidebar (sidebarAdaptable). It follows split view, Stage
// Manager windows and an opening foldable by itself, with SF Symbols, the
// system's large-text and VoiceOver behaviour and pointer hover for free.
function NativeTabLayout() {
  const tint = useThemeColor({}, 'tint');
  const { t } = useLanguage();
  return (
    <NativeTabs sidebarAdaptable tintColor={tint} minimizeBehavior="onScrollDown">
      <NativeTabs.Trigger name="(home)">
        <NativeTabs.Trigger.Icon sf={{ default: 'house', selected: 'house.fill' }} />
        <NativeTabs.Trigger.Label>{t('home')}</NativeTabs.Trigger.Label>
      </NativeTabs.Trigger>
      <NativeTabs.Trigger name="decks">
        <NativeTabs.Trigger.Icon sf={{ default: 'square.stack', selected: 'square.stack.fill' }} />
        <NativeTabs.Trigger.Label>{t('decks')}</NativeTabs.Trigger.Label>
      </NativeTabs.Trigger>
      <NativeTabs.Trigger name="explore">
        <NativeTabs.Trigger.Icon sf={{ default: 'books.vertical', selected: 'books.vertical.fill' }} />
        <NativeTabs.Trigger.Label>{t('explore')}</NativeTabs.Trigger.Label>
      </NativeTabs.Trigger>
      <NativeTabs.Trigger name="audio">
        <NativeTabs.Trigger.Icon sf={{ default: 'music.note', selected: 'music.note' }} />
        <NativeTabs.Trigger.Label>{t('audio')}</NativeTabs.Trigger.Label>
      </NativeTabs.Trigger>
      <NativeTabs.Trigger name="stats">
        <NativeTabs.Trigger.Icon sf={{ default: 'chart.bar', selected: 'chart.bar.fill' }} />
        <NativeTabs.Trigger.Label>{t('stats')}</NativeTabs.Trigger.Label>
      </NativeTabs.Trigger>
      {/* A phone's tab bar holds five items: there Settings opens from Home */}
      <NativeTabs.Trigger name="settings" hidden={Platform.OS === 'ios' && !Platform.isPad}>
        <NativeTabs.Trigger.Icon sf={{ default: 'gearshape', selected: 'gearshape.fill' }} />
        <NativeTabs.Trigger.Label>{t('tabSettings')}</NativeTabs.Trigger.Label>
      </NativeTabs.Trigger>
    </NativeTabs>
  );
}

export default function TabLayout() {
  return Platform.OS === 'ios' ? <NativeTabLayout /> : <JsTabLayout />;
}
