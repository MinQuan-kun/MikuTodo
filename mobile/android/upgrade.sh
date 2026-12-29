#!/usr/bin/env bash
set -eu
app=com.minquankun.todoapp
trap 'adb logcat -d -b crash; adb logcat -d -s UpdaterTests; adb exec-out screencap -p > android-upgrade-last.png' EXIT
tests=mobile/android/update-tests.apk
tools="$ANDROID_HOME/build-tools/36.0.0"
"$tools/apksigner" verify --print-certs "$tests" > android-test-cert.txt
grep -Fx 'Signer #1 certificate SHA-256 digest: 956a3a2ad30b8ffe71eb0d0f43488f7ddf68100cbfa4ef6eb0ec0567f9f9688c' android-test-cert.txt
unzip -p "$tests" assets/old.apk > android-old.apk
adb install android-old.apk
adb install -t "$tests"
adb shell am instrument -w "$app.tests/$app.Seed" | tee android-seed.txt
grep -q 'PASS seeded existing app data' android-seed.txt
adb install -r "$APK"
test "$(adb shell pm list packages | tr -d '\r' | grep -cx "package:$app")" = 1
adb shell appops set "$app" REQUEST_INSTALL_PACKAGES allow
adb shell am instrument -w "$app.tests/$app.UpdaterTests" | tee android-upgrade.txt
grep -Eq 'PASS [0-9]+ update and data-preservation assertions' android-upgrade.txt
sleep 3
adb exec-out screencap -p > android-install-update.png
adb shell uiautomator dump /sdcard/installer.xml
adb pull /sdcard/installer.xml android-installer.xml
grep -qi 'update' android-installer.xml
adb shell input keyevent KEYCODE_BACK
adb shell am force-stop "$app"
adb uninstall "$app.tests"
