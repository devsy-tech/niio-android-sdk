#!/usr/bin/env bash
# The Android SDK, the Flutter plugin and the React Native package share one
# version. Fails if any of them differs from gradle.properties (or from the
# tag given as $1, when releasing).
set -euo pipefail
cd "$(dirname "$0")/.."

want="${1:-$(sed -n 's/^sdkVersion=//p' gradle.properties)}"
bad=0
check() {
  if [ "$2" != "$want" ]; then
    echo "::error file=$1::$1 says '$2', expected '$want'"
    bad=1
  fi
}
check gradle.properties "$(sed -n 's/^sdkVersion=//p' gradle.properties)"
check flutter/pubspec.yaml "$(sed -n 's/^version: //p' flutter/pubspec.yaml)"
check flutter/ios/niio_chat.podspec "$(sed -n "s/^ *s.version *= *'\(.*\)'$/\1/p" flutter/ios/niio_chat.podspec)"
check flutter/android/build.gradle "$(sed -n 's/^def niioSdkVersion = "\(.*\)"$/\1/p' flutter/android/build.gradle)"
check react-native/package.json "$(node -p "require('./react-native/package.json').version")"
check react-native/android/build.gradle "$(sed -n 's/^def niioSdkVersion = "\(.*\)"$/\1/p' react-native/android/build.gradle)"
[ "$bad" = 0 ] && echo "All versions are $want"
exit "$bad"
