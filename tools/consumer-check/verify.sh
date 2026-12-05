#!/bin/sh
# Publishes the SDK to build/repo, builds a minified consumer app against those artifacts only,
# installs it on the connected device and waits for its self-test result.
#   tools/consumer-check/verify.sh            (ANDROID_SERIAL selects the device)
set -e
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
APP="$ROOT/tools/consumer-check/app"
cd "$ROOT"
./gradlew -q publishAllPublicationsToLocalRepository
# Assets the consumer ships itself (generated, project-owned test content).
python3 tools/testhead/generate_test_head.py "$APP/src/main/assets/avatars/testhead" >/dev/null
python3 tools/samples/generate_sample_clip.py "$APP/src/main/assets/samples" >/dev/null
./gradlew -q -p tools/consumer-check :app:assembleRelease --refresh-dependencies
APK="$APP/build/outputs/apk/release/app-release.apk"
ls -l "$APK"
adb install -r "$APK" >/dev/null
adb logcat -c
adb shell am force-stop com.example.consumer
adb shell am start -n com.example.consumer/.MainActivity >/dev/null
i=0
while [ $i -lt 60 ]; do
  out=$(adb logcat -d -s ConsumerCheck:* AndroidRuntime:E | grep -E "CONSUMER_CHECK|FATAL" || true)
  if [ -n "$out" ]; then echo "$out"; echo "$out" | grep -q "CONSUMER_CHECK PASS" && exit 0 || exit 1; fi
  i=$((i+1)); sleep 1
done
echo "CONSUMER_CHECK TIMEOUT"; exit 1
