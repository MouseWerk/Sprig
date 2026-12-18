// Widget extension for the focus session Live Activity (Dynamic Island and
// Lock Screen). Linked into the generated Xcode project by
// @bacons/apple-targets on `expo prebuild`; /ios itself is gitignored.
/** @type {import('@bacons/apple-targets/app.plugin').Config} */
module.exports = {
  type: 'widget',
  name: 'SprigActivity',
  displayName: 'Sprig',
  bundleIdentifier: '.activity',
  deploymentTarget: '16.4',
  frameworks: ['SwiftUI', 'WidgetKit', 'ActivityKit'],
};
