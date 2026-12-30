#!/usr/bin/env bash
# Runs the demo app on a connected emulator (or phone) against a stand-in widget
# page: opens the chat, taps a card, goes back to the chat, and checks that it
# is the page as it was and not one loaded again, and that what the app says
# there arrives. Then drags its panel to the whole screen and away. Takes
# screenshots.
#   scripts/smoke-test.sh <path to the demo's debug APK>
set -uo pipefail
apk="$1"
app=ai.niio.demo
out="${RUNNER_TEMP:-/tmp}/smoke"
mkdir -p "$out"
root="$(cd "$(dirname "$0")/.." && pwd)"

python3 -m http.server 8765 --bind 127.0.0.1 --directory "$root/scripts/fake-widget" > "$out/server.log" 2>&1 &
server=$!
trap 'kill $server 2>/dev/null' EXIT
adb reverse tcp:8765 tcp:8765 > /dev/null

shot() { adb exec-out screencap -p > "$out/$1.png"; }
log() { adb logcat -d -s NiioDemo:I NiioChat:V AndroidRuntime:E; }
loads() { grep -c 'GET /report?loaded=yes' "$out/server.log"; }
# until <seconds> <command...>: waits for the command to succeed.
until_ok() {
  local end=$((SECONDS + $1)); shift
  while ! "$@" > /dev/null 2>&1; do
    [ "$SECONDS" -ge "$end" ] && return 1
    sleep 1
  done
}
said() { log | grep -q "$1"; }
times() { [ "$(log | grep -c "$1")" -ge "$2" ]; }
reported() { grep -q "GET /report?$1" "$out/server.log"; }
loaded() { [ "$(loads)" -ge "$1" ]; }
# What the app said in the chat, as the page heard it.
messages() { grep -c 'GET /report?said=Done%3A%20open_product' "$out/server.log"; }
told() { [ "$(messages)" -ge "$1" ]; }
# Taps the middle of the view with this id.
tap() {
  local at
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  at="$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep "resource-id=\"$app:id/$1\"" | head -1 |
    sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' |
    awk '{ print int(($1 + $3) / 2), int(($2 + $4) / 2) }')"
  # shellcheck disable=SC2086
  [ -n "$at" ] && adb shell input tap $at
}

adb install -r -g "$apk" > /dev/null || { echo "::error::couldn't install $apk"; exit 1; }
adb logcat -c

# Connected, the way scanning the portal's QR code leaves it.
payload="$(printf '{"exp":%s,"deployment_id":"1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed"}' "$(($(date +%s) + 3600))" | base64 | tr '+/' '-_' | tr -d '=\n')"
cat > "$out/niio.xml" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
  <string name="widgetUrl">http://localhost:8765</string>
  <string name="deploymentId">1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed</string>
  <string name="theme">light</string>
  <string name="pastedToken">ci.$payload.sig</string>
  <boolean name="mintHere" value="false" />
  <boolean name="connected" value="true" />
</map>
XML
adb push "$out/niio.xml" /data/local/tmp/niio.xml > /dev/null
adb shell "run-as $app sh -c 'mkdir -p shared_prefs && cat > shared_prefs/niio.xml' < /data/local/tmp/niio.xml"

# 1. The store; its button opens the chat.
adb shell am start -W -n "$app/.HomeActivity" > /dev/null
sleep 3
shot 1-home
until_ok 20 tap chat_fab
until_ok 60 reported loaded=yes
sleep 5
shot 2-chat

# 2. The page taps a card 14 seconds after it loaded, which closes the chat.
until_ok 40 said "Tapped: open_product"
sleep 2
shot 3-after-tap

# 3. Back to the chat with a message: the same page, which gets it at once.
until_ok 20 tap say_done
until_ok 20 reported back=yes
until_ok 10 told 1
sleep 2
shot 4-back-in-chat
loads_when_back="$(loads)"

# 4. It taps again with a call going: that page has to end, so back loads one,
# and the message waits for its chat.
until_ok 30 times "Tapped: open_product" 2
sleep 2
until_ok 20 tap say_done
until_ok 30 loaded 2
until_ok 10 told 2
loads_after_call="$(loads)"

# 5. The panel opened small: dragged up it takes the whole screen, down it goes.
# (The page taps its card 14 seconds after it loaded: this is done before.)
size="$(adb shell wm size | tail -1 | grep -o '[0-9]*x[0-9]*')"
width="${size%x*}"; tall="${size#*x}"
density="$(adb shell wm density | tail -1 | grep -o '[0-9]*')"
dp() { echo $(($1 * density / 160)); }
height() { grep -o 'GET /report?height=[0-9]*' "$out/server.log" | tail -1 | grep -o '[0-9]*$'; }
sleep 1
height_small="$(height)"
adb shell input swipe $((width / 2)) $((tall * 40 / 100 + $(dp 10))) $((width / 2)) $((tall * 5 / 100)) 400
sleep 2
height_full="$(height)"
shot 5-dragged-up
adb shell input swipe $((width / 2)) "$(dp 70)" $((width / 2)) $((tall * 95 / 100)) 400
until_ok 5 times "Chat closed" 3
sleep 1
shot 6-dragged-away
log > "$out/app.log"
echo "--- app log"; cat "$out/app.log"
echo "--- server log"; cat "$out/server.log"

fail=0
check() {
  local what="$1"; shift
  if "$@"; then
    echo "::notice::smoke ok: $what"
  else
    echo "::error::smoke: $what"
    fail=1
  fi
}
check "the page got the token" reported token=present
check "the page got the widget's id" reported deployment=1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed
check "the page was told taps are heard" reported actions=1
check "the page was told of the drag bar" reported drag=1
check "the panel opened at the portal's small size (page height ${height_small:-?}%)" [ "${height_small:-0}" -ge 40 -a "${height_small:-0}" -le 60 ]
check "dragged up, it took the whole screen (page height ${height_full:-?}%)" [ "${height_full:-0}" -ge 75 ]
check "dragged down, it closed" times "Chat closed" 3
check "that wasn't the card" [ "$(grep -c 'Tapped: open_product' "$out/app.log")" = 2 ]
check "the page's token request reached the app" said "Widget asked for a new token: sent"
check "the app got the event with its data" said "Tapped: open_product {product_id=42}"
check "the page was kept" reported kept=yes
check "back to the chat without loading it again (loaded $loads_when_back time(s))" [ "$loads_when_back" = 1 ]
check "a page with a call going isn't kept (loaded $loads_after_call time(s))" [ "$loads_after_call" = 2 ]
check "the app's message reached the page once each time ($(messages))" [ "$(messages)" = 2 ]
check "the chat opened three times" [ "$(grep -c 'Chat opened' "$out/app.log")" = 3 ]
check "nothing crashed" eval '! grep -q "FATAL EXCEPTION" "$out/app.log"'
exit "$fail"
