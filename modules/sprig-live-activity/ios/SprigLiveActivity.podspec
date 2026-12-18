Pod::Spec.new do |s|
  s.name           = 'SprigLiveActivity'
  s.version        = '1.0.0'
  s.summary        = 'Starts, updates and ends Sprig\'s focus Live Activity'
  s.description    = 'Local Expo module bridging ActivityKit to JS for the Sprig app.'
  s.license        = 'UNLICENSED'
  s.author         = 'Sprig'
  s.homepage       = 'https://github.com/expo/expo'
  s.platforms      = { :ios => '16.4' }
  s.swift_version  = '5.9'
  s.source         = { git: '' }
  s.static_framework = true

  s.dependency 'ExpoModulesCore'

  s.source_files = '**/*.swift'
  s.frameworks = 'ActivityKit'
  s.pod_target_xcconfig = {
    'DEFINES_MODULE' => 'YES',
    'SWIFT_COMPILATION_MODE' => 'wholemodule'
  }
end
