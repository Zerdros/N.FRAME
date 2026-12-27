#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
B=${BUILD_TOOLS:-$ANDROID_HOME/build-tools/35.0.0}
A=${ANDROID_JAR:-$ANDROID_HOME/platforms/android-35/android.jar}
export PATH="$JAVA_HOME/bin:$PATH"
mkdir -p build/classes build/dex
"$B/aapt2" compile --dir res -o build/res.zip
"$B/aapt2" link -I "$A" --manifest AndroidManifest.xml -o build/base.apk build/res.zip
javac --release 11 -encoding UTF-8 -cp "$A" -d build/classes src/studio/rinnco/frame/*.java
"$B/d8" --min-api 33 --lib "$A" --output build/dex build/classes/studio/rinnco/frame/*.class
(cd build/dex && zip -q ../base.apk classes.dex)
"$B/zipalign" -f 4 build/base.apk build/aligned.apk
if [ ! -f build/debug.p12 ]; then
 keytool -genkeypair -keystore build/debug.p12 -alias debug -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 3650 -dname "CN=N.FRAME Local Debug"
fi
"$B/apksigner" sign --ks build/debug.p12 --ks-pass pass:android --out N.FRAME.apk build/aligned.apk
"$B/apksigner" verify --verbose N.FRAME.apk
"$B/aapt2" dump badging N.FRAME.apk | head -12
