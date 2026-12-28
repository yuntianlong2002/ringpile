#!/usr/bin/env bash
# Run by .github/workflows/android-apk.yml with an emulator up. Every part runs, also after one failed.
cd "$(dirname "$0")" && mkdir -p check && bad=0
# The emulator is slow, and its home screen likes to say so on top of everything.
adb shell settings put global hide_error_dialogs 1
./gradlew --no-daemon -Pemulator :app:connectedLiteDebugAndroidTest > check/tests.txt 2>&1 || bad=1
tail -40 check/tests.txt
for p in sleep-need find find-page; do adb pull /data/local/tmp/$p.png check/$p.png; done
# What Android itself has stored, whatever it lets an app read back.
stored() {
  # A copy: Android has the real one open, and does not take it well when somebody else opens it too.
  adb shell 'd=/data/local/tmp/hc$$; mkdir $d; cp /data/system_ce/0/healthconnect/healthconnect.db* $d; f=$d/healthconnect.db; for t in sleep_session_record_table heart_rate_variability_rmssd_record_table; do sqlite3 $f "select count(*) from $t"; done' | tr -d '\r' | xargs
}
adb root > /dev/null; sleep 3
N="$(stored)"; echo "after two years of nights: $N" | tee check/stored.txt
[ "$N" = "730 730" ] || bad=1
adb uninstall io.github.yuntianlong2002.ringpile
TOOLS="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
keytool -genkeypair -keystore /tmp/ci.jks -storepass android -alias a -keyalg RSA -validity 30 -dname CN=ci 2>/dev/null
"$TOOLS/apksigner" sign --ks /tmp/ci.jks --ks-pass pass:android --out /tmp/app.apk app/build/outputs/apk/lite/release/*unsigned.apk
adb install -r /tmp/app.apk && python3 check-health-screen.py check || bad=1
N="$(stored)"; echo "after taking it back: $N" | tee -a check/stored.txt
[ "$N" = "0 0" ] || bad=1
adb logcat -d -b crash > check/crashes.txt
cp -r app/build/outputs/androidTest-results/connected check/results 2>/dev/null
exit $bad
