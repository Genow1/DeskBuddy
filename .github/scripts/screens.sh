#!/usr/bin/env bash
# Runs Desk Buddy in demo mode on the emulator and screenshots every tab.
set -x
APK=DeskBuddy.apk
OUT=shots
mkdir -p $OUT
adb install -r -g $APK
adb shell settings put global window_animation_scale 0
adb shell settings put system accelerometer_rotation 0
names=(pet home mixer stats focus pc)

shoot () {  # $1 = rotation (0 portrait, 1 landscape), $2 = prefix
  adb shell settings put system user_rotation $1
  sleep 3
  for i in 0 1 2 3 4 5; do
    adb shell am start -S -W -n com.deskbuddy.app/.MainActivity --ez demo true --ei page $i
    sleep 5
    adb exec-out screencap -p > $OUT/$2-$i-${names[$i]}.png
  done
}

shoot 1 landscape
shoot 0 portrait
ls -la $OUT
