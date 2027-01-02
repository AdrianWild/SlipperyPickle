#!/bin/sh
# Builds build/SlipperyPickle.apk with the Android SDK's own tools (no Gradle, no downloads).
# Needs a JDK (11 or newer) and an Android SDK with one build-tools and one platform package:
#   sdkmanager "build-tools;36.1.0" "platforms;android-36"
# The SDK is looked for in $ANDROID_HOME, $ANDROID_SDK_ROOT, then ~/Library/Android/sdk and ~/Android/Sdk.
# Signing: set KEYSTORE, KEYSTORE_PASS and optionally KEY_ALIAS to sign with your own key. Without
# them a local key is made once in .signing/ (kept out of git) and reused, so each new build
# installs over the last one. A build signed with a different key cannot update an installed app.
set -e
cd "$(dirname "$0")"
VERSION_NAME=0.14.1
VERSION_CODE=26
MIN_SDK=26
for d in "$ANDROID_HOME" "$ANDROID_SDK_ROOT" "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
  if [ -n "$d" ] && [ -d "$d/build-tools" ]; then SDK=$d; break; fi
done
[ -n "$SDK" ] || { echo "Android SDK not found: set ANDROID_HOME" >&2; exit 1; }
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
JAR=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar
[ -x "$BT/aapt2" ] && [ -f "$JAR" ] || { echo "the SDK at $SDK needs a build-tools and a platforms package" >&2; exit 1; }
grep -q "VERSION = \"$VERSION_NAME\"" src/org/slipperypickle/core/Engine.java || { echo "Engine.VERSION and VERSION_NAME differ" >&2; exit 1; }

rm -rf build/gen build/classes build/dex build/res.zip   # keeps build/screenshots
mkdir -p build/gen build/classes build/dex
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/unaligned.apk -I "$JAR" --manifest AndroidManifest.xml -A assets --java build/gen \
  --min-sdk-version $MIN_SDK --target-sdk-version 36 --version-code $VERSION_CODE --version-name $VERSION_NAME build/res.zip
javac -nowarn -Xlint:-options --release 11 -cp "$JAR" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --release --min-api $MIN_SDK --lib "$JAR" --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q -j ../unaligned.apk classes.dex)
"$BT/zipalign" -f -p 4 build/unaligned.apk build/aligned.apk
if [ -z "$KEYSTORE" ]; then
  KEYSTORE=.signing/test.keystore; KEYSTORE_PASS=android; KEY_ALIAS=test
  if [ ! -f "$KEYSTORE" ]; then
    mkdir -p .signing
    keytool -genkeypair -keystore "$KEYSTORE" -storepass "$KEYSTORE_PASS" -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 \
      -validity 10000 -dname "CN=SlipperyPickle test build" >/dev/null 2>&1
  fi
  echo "note: signed with the local key in .signing/ (set KEYSTORE and KEYSTORE_PASS to use your own)"
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$KEYSTORE_PASS" --ks-key-alias "${KEY_ALIAS:-test}" --out build/SlipperyPickle.apk build/aligned.apk
"$BT/apksigner" verify build/SlipperyPickle.apk
rm -f build/unaligned.apk build/aligned.apk build/SlipperyPickle.apk.idsig
echo "Built: build/SlipperyPickle.apk ($VERSION_NAME)"
