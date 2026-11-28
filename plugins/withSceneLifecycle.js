const fs = require('fs');
const path = require('path');
const { withDangerousMod, withInfoPlist } = require('@expo/config-plugins');

// Apps linked against the iOS 27 SDK must adopt the UIScene life cycle — UIKit
// traps at launch otherwise (UIApplicationEvaluateRuntimeIssueForNoSceneLifecycleAdoption).
// Expo SDK 54's template still builds its window in application(_:didFinishLaunching…),
// so this plugin:
//   1. declares a single-scene UIApplicationSceneManifest pointing at SceneDelegate,
//   2. keeps the React Native factory set-up in AppDelegate but moves window creation
//      and startReactNative into SceneDelegate,
//   3. forwards URLs (deep links and files opened "in Sprig") and user activities
//      from the scene to React Native's linking manager, including a cold start.
const MARKER = '// withSceneLifecycle';

const SCENE_DELEGATE = `
${MARKER}
class SceneDelegate: UIResponder, UIWindowSceneDelegate {
  var window: UIWindow?

  func scene(
    _ scene: UIScene,
    willConnectTo session: UISceneSession,
    options connectionOptions: UIScene.ConnectionOptions
  ) {
    guard let windowScene = scene as? UIWindowScene,
          let appDelegate = UIApplication.shared.delegate as? AppDelegate,
          let factory = appDelegate.reactNativeFactory else { return }

    let window = UIWindow(windowScene: windowScene)
    self.window = window
    appDelegate.window = window

    // A cold start from a link or an opened file: hand the URL to React Native as a
    // launch option so Linking.getInitialURL() sees it, exactly as before scenes.
    var launchOptions: [UIApplication.LaunchOptionsKey: Any] = [:]
    if let url = connectionOptions.urlContexts.first?.url {
      launchOptions[.url] = url
    }
    if let activity = connectionOptions.userActivities.first {
      launchOptions[.userActivityDictionary] = [
        "UIApplicationLaunchOptionsUserActivityTypeKey": activity.activityType,
        "UIApplicationLaunchOptionsUserActivityKey": activity,
      ]
    }
    factory.startReactNative(withModuleName: "main", in: window, launchOptions: launchOptions)
  }

  func scene(_ scene: UIScene, openURLContexts URLContexts: Set<UIOpenURLContext>) {
    for context in URLContexts {
      _ = RCTLinkingManager.application(UIApplication.shared, open: context.url, options: [:])
    }
  }

  func scene(_ scene: UIScene, continue userActivity: NSUserActivity) {
    _ = RCTLinkingManager.application(UIApplication.shared, continue: userActivity, restorationHandler: { _ in })
  }
}
`;

function withSceneManifest(config) {
  return withInfoPlist(config, (config) => {
    config.modResults.UIApplicationSceneManifest = {
      UIApplicationSupportsMultipleScenes: false,
      UISceneConfigurations: {
        UIWindowSceneSessionRoleApplication: [
          {
            UISceneConfigurationName: 'Default Configuration',
            UISceneDelegateClassName: '$(PRODUCT_MODULE_NAME).SceneDelegate',
          },
        ],
      },
    };
    return config;
  });
}

function withSceneDelegate(config) {
  return withDangerousMod(config, [
    'ios',
    (config) => {
      const file = path.join(config.modRequest.platformProjectRoot, config.modRequest.projectName, 'AppDelegate.swift');
      let src = fs.readFileSync(file, 'utf8');
      if (src.includes(MARKER)) return config;

      // The window and the React Native start move into SceneDelegate.
      const start = /#if os\(iOS\) \|\| os\(tvOS\)\s*window = UIWindow\(frame: UIScreen\.main\.bounds\)\s*factory\.startReactNative\([\s\S]*?\)\s*#endif\n/;
      if (!start.test(src)) throw new Error('withSceneLifecycle: window set-up not found in AppDelegate.swift');
      src = src.replace(start, '    // Window and React Native start: see SceneDelegate (UIScene life cycle).\n');
      src += SCENE_DELEGATE;
      fs.writeFileSync(file, src);
      return config;
    },
  ]);
}

module.exports = function withSceneLifecycle(config) {
  return withSceneDelegate(withSceneManifest(config));
};
