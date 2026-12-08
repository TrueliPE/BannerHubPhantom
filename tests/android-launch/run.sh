#!/usr/bin/env bash
set -euo pipefail
APK=$(realpath "$1")
WORK="$PWD/android-launch-results"
mkdir -p "$WORK/classes" "$WORK/dex"
ANDROID_JAR=$(find "$ANDROID_SDK_ROOT/platforms" -name android.jar | sort -V | tail -1)
BUILD_TOOLS=$(find "$ANDROID_SDK_ROOT/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)

# Compile only the instrumentation; execute unchanged DEX from the just-built APK.
javac -source 8 -target 8 -cp "$ANDROID_JAR" -d "$WORK/classes" tests/android-launch/AndroidLaunchInstrumentation.java tests/mali/*.java tests/ai/*.java
"$BUILD_TOOLS/d8" --min-api 26 --lib "$ANDROID_JAR" --output "$WORK/dex" $(find "$WORK/classes" -name '*.class')
mv "$WORK/dex/classes.dex" "$WORK/dex/classes19.dex"
unzip -q "$APK" 'classes*.dex' -d "$WORK/dex"
"$BUILD_TOOLS/aapt" package -f -M tests/android-launch/AndroidManifest.xml -I "$ANDROID_JAR" -F "$WORK/test-unsigned.apk"
zip -jq "$WORK/test-unsigned.apk" "$WORK"/dex/*.dex
# Coroutine dispatcher discovery uses the application's service resources as well as DEX.
python3 - "$APK" "$WORK/test-unsigned.apk" <<'PY'
import sys
from zipfile import ZipFile
with ZipFile(sys.argv[1]) as source, ZipFile(sys.argv[2], 'a') as target:
    for name in source.namelist():
        if ((name.startswith('META-INF/services/') or name.startswith('res/')) and not name.endswith('/')) or name == 'resources.arsc':
            target.writestr(name, source.read(name))
PY
"$BUILD_TOOLS/zipalign" -f 4 "$WORK/test-unsigned.apk" "$WORK/test-aligned.apk"
"$BUILD_TOOLS/apksigner" sign --key testkey.pk8 --cert testkey.x509.pem --out "$WORK/test.apk" "$WORK/test-aligned.apk"
adb install -r "$WORK/test.apk"
adb shell am instrument -w -r com.phantom.launchtest/com.phantom.launchtest.AndroidLaunchInstrumentation | tee "$WORK/instrumentation.txt"
grep -F 'PHANTOM_LAUNCH_TESTS_OK:' "$WORK/instrumentation.txt"
grep -F 'PHANTOM_MALI_TESTS_OK:' "$WORK/instrumentation.txt"
adb exec-out run-as com.phantom.launchtest cat cache/mali-controls.png > "$WORK/mali-controls.png"
grep -F 'PHANTOM_AI_TESTS_OK:' "$WORK/instrumentation.txt"
adb exec-out run-as com.phantom.launchtest cat cache/ai-assistant.png > "$WORK/ai-assistant.png"
adb shell dumpsys activity activities > "$WORK/activity.txt"
grep -E 'mResumedActivity:.*com.android.settings' "$WORK/activity.txt"
# A resumed Activity can precede its first frame; wait for accessibility idle and content.
adb shell uiautomator dump /sdcard/phantom-launch-window.xml
adb pull /sdcard/phantom-launch-window.xml "$WORK/window.xml"
python3 - "$WORK/window.xml" <<'PY'
import sys
import xml.etree.ElementTree as ET
nodes = ET.parse(sys.argv[1]).getroot().iter('node')
assert any(node.get('package') == 'com.android.settings' and
           (node.get('text', '').strip() or node.get('content-desc', '').strip())
           for node in nodes), 'Settings has not rendered accessible content'
print('Android Settings rendered visible content.')
PY
adb exec-out screencap -p > "$WORK/launched-settings.png"

# Exercise the real Activity again in a compact landscape window.
adb shell wm size 640x360
trap 'adb shell wm size reset' EXIT
adb shell am instrument -w -r com.phantom.launchtest/com.phantom.launchtest.AndroidLaunchInstrumentation | tee "$WORK/instrumentation-landscape.txt"
grep -F 'PHANTOM_AI_TESTS_OK:' "$WORK/instrumentation-landscape.txt"
grep -F 'PHANTOM_LAUNCH_TESTS_OK:' "$WORK/instrumentation-landscape.txt"
grep -F 'PHANTOM_MALI_TESTS_OK:' "$WORK/instrumentation-landscape.txt"
adb exec-out run-as com.phantom.launchtest cat cache/ai-assistant.png > "$WORK/ai-assistant-landscape.png"
