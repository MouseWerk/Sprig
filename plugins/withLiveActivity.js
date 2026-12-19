const { withEntitlementsPlist, withInfoPlist } = require('expo/config-plugins');

// The app side of the focus Live Activity and its notifications. The widget
// extension itself comes from targets/sprig-activity via @bacons/apple-targets.
//
// - NSSupportsLiveActivities: without it ActivityKit refuses every request.
// - Time Sensitive Notifications: lets the "your plant wilted" warning of a
//   running focus session through an active Focus mode. Only that one
//   notification uses the level (see utils/Notifications.ts); everything else
//   stays 'active'.
module.exports = function withLiveActivity(config) {
  config = withInfoPlist(config, (config) => {
    config.modResults.NSSupportsLiveActivities = true;
    return config;
  });
  return withEntitlementsPlist(config, (config) => {
    config.modResults['com.apple.developer.usernotifications.time-sensitive'] = true;
    return config;
  });
};
