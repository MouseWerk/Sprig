const { withAndroidStyles } = require('@expo/config-plugins');

// Android 15 (API 35) deprecated the theme attributes that colour the system
// bars: with edge-to-edge enforced the platform ignores them, and Play's
// pre-release scan reports the app as "using deprecated edge-to-edge APIs or
// parameters" for as long as they sit in the theme.
//
// They are leftovers. `/android` is generated but gitignored, so it is long
// lived: these items were written into styles.xml by an older Expo config and
// nothing in the current config manages them any more, which means prebuild
// merges around them instead of rewriting them. Stripping them here makes the
// generated theme match what the config actually asks for.
//
// Dropping android:statusBarColor is safe on the older devices that still
// honour it (minSdk 24): AppCompat falls back to ?attr/colorPrimaryDark, which
// colors.xml defines as the same #EAF1EC, so the bar keeps its colour.
const DEPRECATED_ITEMS = [
  'android:statusBarColor',
  'android:navigationBarColor',
  'android:navigationBarDividerColor',
  'android:enforceStatusBarContrast',
  'android:enforceNavigationBarContrast',
];

module.exports = function withoutDeprecatedSystemBarAttrs(config) {
  return withAndroidStyles(config, (config) => {
    for (const style of config.modResults.resources.style ?? []) {
      if (!style.item) continue;
      style.item = style.item.filter((item) => !DEPRECATED_ITEMS.includes(item.$.name));
    }
    return config;
  });
};
