#!/usr/bin/env bash
# Runs Desk Buddy in demo mode on the emulator and screenshots every tab.
set -x
OUT=shots
mkdir -p $OUT
adb install -r -g DeskBuddy.apk
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put system accelerometer_rotation 0
adb logcat -c
names=(pet home mixer stats focus pc)

shoot () {  # $1 = rotation (0 portrait, 1 landscape), $2 = prefix
  adb shell settings put system user_rotation $1
  sleep 3
  for i in 0 1 2 3 4 5; do
    adb wait-for-device
    adb shell am start -S -W -n com.deskbuddy.app/.MainActivity --ez demo true --ei page $i
    sleep 6
    adb shell screencap -p /sdcard/shot.png
    adb pull /sdcard/shot.png $OUT/$2-$i-${names[$i]}.png
  done
}

shoot 1 landscape
shoot 0 portrait
adb logcat -d -b crash > $OUT/crash-log.txt 2>&1
adb logcat -d -s AndroidRuntime:E DeskBuddy:* > $OUT/app-log.txt 2>&1
ls -la $OUT
