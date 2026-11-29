const fs = require('fs');
const path = require('path');
const { withDangerousMod } = require('expo/config-plugins');

// Xcode 27 refuses to build any target whose IPHONEOS_DEPLOYMENT_TARGET is below
// iOS 15 ("the range of supported deployment target versions is 15.0 to …"),
// and a handful of pods still declare 9.0–13.4. /ios is generated, so the fix
// lives here: after React Native's own post_install, raise every pod target that
// is lower than the app's deployment target to match it.
const MARKER = '# withPodsDeploymentTarget';

module.exports = function withPodsDeploymentTarget(config) {
  return withDangerousMod(config, [
    'ios',
    (config) => {
      const podfile = path.join(config.modRequest.platformProjectRoot, 'Podfile');
      let src = fs.readFileSync(podfile, 'utf8');
      if (!src.includes(MARKER)) {
        const hook = `
    ${MARKER}
    min_target = podfile_properties['ios.deploymentTarget'] || installer.aggregate_targets.first.platform.deployment_target.to_s
    installer.pods_project.targets.each do |target|
      target.build_configurations.each do |bc|
        current = bc.build_settings['IPHONEOS_DEPLOYMENT_TARGET']
        if current.nil? || Gem::Version.new(current) < Gem::Version.new(min_target)
          bc.build_settings['IPHONEOS_DEPLOYMENT_TARGET'] = min_target
        end
      end
    end
`;
        src = src.replace(/(react_native_post_install\([\s\S]*?\n\s*\)\n)/, `$1${hook}`);
        if (!src.includes(MARKER)) throw new Error('withPodsDeploymentTarget: post_install hook not found in Podfile');
        fs.writeFileSync(podfile, src);
      }
      return config;
    },
  ]);
};
