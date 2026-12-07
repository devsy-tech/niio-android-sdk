# The iOS side of react-native-niio-chat. It compiles in the Niio iOS SDK's
# sources (ios/NiioChatSDK, copied by scripts/sync-ios-sdk.sh).
require "json"

package = JSON.parse(File.read(File.join(__dir__, "package.json")))

Pod::Spec.new do |s|
  s.name         = "react-native-niio-chat"
  s.version      = package["version"]
  s.summary      = package["description"]
  s.homepage     = package["homepage"]
  s.license      = { :type => "Proprietary", :text => "Copyright Niio. All rights reserved." }
  s.authors      = { "Niio" => "https://niio.ai" }
  s.platforms    = { :ios => "15.0" }
  s.source       = { :git => "https://github.com/devsy-tech/niio-android-sdk.git", :tag => s.version.to_s }
  s.source_files = "ios/**/*.{h,m,mm,swift}"
  s.swift_version = "5.0"
  s.frameworks   = "UIKit", "WebKit"

  if respond_to?(:install_modules_dependencies, true)
    install_modules_dependencies(s)
  else
    s.dependency "React-Core"
  end
end
