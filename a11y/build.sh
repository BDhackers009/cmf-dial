#!/data/data/com.termux/files/usr/bin/bash
set -e
cd "$(dirname "$0")"

# Framework resources: the device path works on a rooted phone; CI passes an android.jar.
FRAMEWORK="${ANDROID_JAR:-/system/framework/framework-res.apk}"
KS="${CMF_KEYSTORE:-$(cd .. && pwd)/lsposed-module/dialhook/debug.keystore}"
KS_PASS="${CMF_KEYSTORE_PASS:-android}"
KEY_PASS="${CMF_KEY_PASS:-android}"

rm -rf build
mkdir -p build/classes build/dex
javac --release 8 -d build/classes $(find stubs -name '*.java')
javac --release 8 -cp build/classes -d build/classes $(find src -name '*.java')
d8 --min-api 26 --output build/dex $(find build/classes/com -name '*.class')
aapt package -f -M AndroidManifest.xml -I "$FRAMEWORK" -S res -F build/base.apk
(cd build/dex && aapt add ../base.apk classes.dex)
zipalign -f 4 build/base.apk build/aligned.apk
apksigner sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
    --out build/cmfscroll.apk build/aligned.apk
echo "built: $(pwd)/build/cmfscroll.apk"
