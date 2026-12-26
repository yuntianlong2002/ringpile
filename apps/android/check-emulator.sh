#!/usr/bin/env bash
# Run by .github/workflows/android-apk.yml with an emulator up. Every part runs, also after one failed.
cd "$(dirname "$0")" && mkdir -p check && bad=0
./gradlew --no-daemon -Pemulator :app:connectedLiteDebugAndroidTest > check/tests.txt 2>&1 || bad=1
tail -40 check/tests.txt
# What Android itself has stored, whatever it lets an app read back.
adb root > /dev/null; sleep 3
adb shell 'for f in $(find /data/system_ce /data/misc_ce -name "healthconnect.db" 2>/dev/null); do echo $f; for t in sleep_session_record_table heart_rate_variability_rmssd_record_table steps_record_table; do echo $t $(sqlite3 $f "select count(*) from $t"); done; done' | tee check/stored.txt
adb uninstall io.github.yuntianlong2002.ringpile
TOOLS="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
keytool -genkeypair -keystore /tmp/ci.jks -storepass android -alias a -keyalg RSA -validity 30 -dname CN=ci 2>/dev/null
"$TOOLS/apksigner" sign --ks /tmp/ci.jks --ks-pass pass:android --out /tmp/app.apk app/build/outputs/apk/lite/release/*unsigned.apk
adb install -r /tmp/app.apk && python3 check-health-screen.py check || bad=1
cp -r app/build/outputs/androidTest-results/connected check/results 2>/dev/null
exit $bad
