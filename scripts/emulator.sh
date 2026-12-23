#!/usr/bin/env bash
# Starts an Android emulator on a GitHub Linux runner and waits until it is ready.
set -euo pipefail
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?}}"
tools="$sdk/cmdline-tools/latest/bin"
image="system-images;android-34;google_apis;x86_64"
out="${RUNNER_TEMP:-/tmp}"
# avdmanager and the emulator look for virtual phones in different places on
# some runners: name one for both.
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
mkdir -p "$ANDROID_AVD_HOME"

# Runners have KVM, but only for root until this rule.
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm4all.rules > /dev/null
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm

(yes || true) | "$tools/sdkmanager" --install emulator platform-tools "$image" > "$out/sdkmanager.log" 2>&1 \
  || { tail -20 "$out/sdkmanager.log"; exit 1; }
echo no | "$tools/avdmanager" create avd --force --name smoke --package "$image" --device pixel_6 > /dev/null
nohup "$sdk/emulator/emulator" -avd smoke -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -camera-back none -memory 4096 > "$out/emulator.log" 2>&1 &

adb="$sdk/platform-tools/adb"
timeout 300 "$adb" wait-for-device || { tail -20 "$out/emulator.log"; exit 1; }
for _ in $(seq 150); do
  [ "$("$adb" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
  sleep 2
done
[ "$("$adb" shell getprop sys.boot_completed | tr -d '\r')" = 1 ] || { echo "::error::the emulator didn't start"; exit 1; }
for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
  "$adb" shell settings put global "$setting" 0
done
echo "$(dirname "$adb")" >> "${GITHUB_PATH:-/dev/null}"
