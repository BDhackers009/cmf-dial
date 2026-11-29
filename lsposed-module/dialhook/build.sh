#!/data/data/com.termux/files/usr/bin/bash
set -e
cd "$(dirname "$0")"

# Framework resources: the device path works on a rooted phone; CI passes an android.jar.
FRAMEWORK="${ANDROID_JAR:-/system/framework/framework-res.apk}"
KS="${CMF_KEYSTORE:-$(pwd)/debug.keystore}"
KS_PASS="${CMF_KEYSTORE_PASS:-android}"
KEY_PASS="${CMF_KEY_PASS:-android}"

rm -rf build
mkdir -p build/stubs build/classes build/dex

# 1. Compile stub Xposed API (not packaged; LSPosed provides the real classes at runtime).
javac --release 8 -d build/stubs $(find stubs -name '*.java')

# 2. Compile the hook against the stubs.
javac --release 8 -cp build/stubs -d build/classes \
    src/com/cmf/dialhook/Hook.java

# 3. Dex only our hook classes.
d8 --min-api 26 --output build/dex \
    $(find build/classes -name '*.class')

# 4. Package manifest + resources + assets + dex.
aapt package -f \
    -M AndroidManifest.xml \
    -I "$FRAMEWORK" \
    -S res \
    -A assets \
    -F build/base.apk

(cd build/dex && aapt add ../base.apk classes.dex)

zipalign -f 4 build/base.apk build/aligned.apk

if [ ! -f "$KS" ]; then
    keytool -genkeypair \
        -keystore "$KS" -alias debug \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass "$KS_PASS" -keypass "$KEY_PASS" \
        -dname "CN=CMFDialHook" >/dev/null 2>&1
fi

apksigner sign \
    --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
    --out build/dialhook.apk build/aligned.apk

echo "built: $(pwd)/build/dialhook.apk"
