#!/usr/bin/env bash
# Ephemeral CI runner only. Use the installed Android SDK tools.
set -euo pipefail
mkdir -p evidence
API_LEVEL=36
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
sdkmanager "emulator" "platform-tools" "system-images;android-${API_LEVEL};default;x86_64"
df -h "$HOME"
echo no | avdmanager create avd --force -n privacy -k "system-images;android-${API_LEVEL};default;x86_64"
config="${ANDROID_AVD_HOME:-$HOME/.android/avd}/privacy.avd/config.ini"
sed -i '/^disk.dataPartition.size/d' "$config"
echo "disk.dataPartition.size=2048M" >> "$config"
sudo chown "$(id -u)" /dev/kvm
emulator -avd privacy -partition-size 2048 -port 5554 -no-window -no-boot-anim -noaudio -no-snapshot -gpu swiftshader_indirect -no-metrics > evidence/emulator.log 2>&1 &
emu=$!
trap 'kill "$emu" 2>/dev/null || true' EXIT
export ANDROID_SERIAL=emulator-5554
adb start-server
for n in {1..80}; do
  if ! kill -0 "$emu" 2>/dev/null; then tail -40 evidence/emulator.log; exit 1; fi
  if adb get-state 2>/dev/null | grep -q device; then break; fi
  sleep 2
done
adb get-state
for n in {1..90}; do
  if [[ $(adb shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; then break; fi
  sleep 2
done
adb devices
adb shell input keyevent 82
adb shell svc wifi disable
adb shell svc data disable
adb shell dumpsys webviewupdate | sed -n "1,20p" | tee evidence/provider.txt
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -t -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
trap 'adb logcat -d -s AndroidRuntime:E ProxyTrial:I ActivityTaskManager:W | tail -100' EXIT
timeout 110 adb shell am instrument -w -r com.example.webedge.privacytrial.test/com.example.webedge.PrivacyTrialProbe | tee evidence/trial.txt
grep -q 'privacyTrial=PASS' evidence/trial.txt
grep -q 'combos=PASS' evidence/trial.txt
grep -q 'proxy=PASS' evidence/trial.txt
