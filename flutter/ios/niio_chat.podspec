# The iOS side of the niio_chat Flutter plugin. It compiles in the Niio iOS
# SDK's sources (Classes/NiioChatSDK, copied by scripts/sync-ios-sdk.sh).
Pod::Spec.new do |s|
  s.name             = 'niio_chat'
  s.version          = '1.3.0'
  s.summary          = 'Niio chat support (your Niio chat agent) inside Flutter apps.'
  s.homepage         = 'https://github.com/devsy-tech/niio-android-sdk'
  s.license          = { :type => 'Proprietary', :text => 'Copyright Niio. All rights reserved.' }
  s.author           = { 'Niio' => 'https://niio.ai' }
  s.source           = { :path => '.' }
  s.source_files     = 'Classes/**/*.swift'
  s.dependency 'Flutter'
  s.platform         = :ios, '15.0'
  s.swift_version    = '5.0'
  s.frameworks       = 'UIKit', 'WebKit'
  s.pod_target_xcconfig = { 'DEFINES_MODULE' => 'YES' }
end
