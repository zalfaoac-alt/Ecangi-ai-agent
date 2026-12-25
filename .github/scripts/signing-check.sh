#!/usr/bin/env bash
# Installs a trial APK signed the way the owner's file is signed. The key is made here and thrown away.
set -uo pipefail
trial=org.ignacio.aiagent.trial
echo "sdk.dir=$ANDROID_HOME" > local.properties
gradle --no-daemon -q :app:assembleDebug || exit 1
cp app/build/outputs/apk/debug/app-debug.apk stable.apk
gradle --no-daemon -q :app:assembleDebug -PeagleTrial=true || exit 1
cp app/build/outputs/apk/debug/app-debug.apk old-trial.apk
pass=$(openssl rand -hex 16)
keytool -genkeypair -keystore k.p12 -storetype PKCS12 -alias t -keyalg RSA -keysize 4096 -sigalg SHA256withRSA -validity 10950 -dname "CN=Check" -storepass "$pass"
/usr/bin/apksigner sign --ks k.p12 --ks-key-alias t --ks-pass "pass:$pass" --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --out new-trial.apk old-trial.apk
echo "RESULT 1 stable: $(adb install stable.apk 2>&1 | tail -1)"
echo "RESULT 2 new signature beside stable, clean phone: $(adb install new-trial.apk 2>&1 | tail -1)"
adb shell monkey -p $trial -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 8
echo "RESULT 3 running pid: $(adb shell pidof $trial)"
adb uninstall $trial >/dev/null
echo "RESULT 4 old trial: $(adb install old-trial.apk 2>&1 | tail -1)"
echo "RESULT 5 new signature over old trial: $(adb install -r new-trial.apk 2>&1 | tail -1)"
rm -f k.p12
