#!/bin/sh
# Builds the APK without Gradle or Android Studio. Needs a JDK (11 or newer) and two files:
#   ANDROID_JAR  android.jar for API 34
#   BUNDLETOOL   Google's bundletool-all jar (contains the aapt2, D8 and apksig tools)
set -e
cd "$(dirname "$0")/.."
B=${BUILD_DIR:-build/manual}; rm -rf "$B"; mkdir -p "$B/gen" "$B/cls" "$B/dex"
if [ -z "$AAPT2" ]; then unzip -o -q -j "$BUNDLETOOL" linux/aapt2 -d "$B"; chmod +x "$B/aapt2"; AAPT2="$B/aapt2"; fi
sed 's|<manifest |<manifest package="app.pockethl2" |' app/src/main/AndroidManifest.xml > "$B/AndroidManifest.xml"
"$AAPT2" compile --dir app/src/main/res -o "$B/res.zip"
"$AAPT2" link -I "$ANDROID_JAR" --manifest "$B/AndroidManifest.xml" -A app/src/main/assets --java "$B/gen" --min-sdk-version 26 --target-sdk-version 34 --version-code 1 --version-name 1.0 -o "$B/base.apk" "$B/res.zip"
mkdir -p "$B/stubs"; javac -nowarn -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -d "$B/stubs" $(find tools/stubs -name '*.java')
# -parameters works around a D8 crash on class files from JDK 21
javac -parameters -nowarn -source 8 -target 8 -bootclasspath "$ANDROID_JAR:$B/stubs" -d "$B/cls" $(find app/src/main/java "$B/gen" -name '*.java')
java -cp "$BUNDLETOOL" com.android.tools.r8.D8 --release --min-api 26 --lib "$ANDROID_JAR" --output "$B/dex" $(find "$B/cls" -name '*.class')
java -cp "$BUNDLETOOL" tools/Pack.java "$B/base.apk" "$B/dex/classes.dex" tools/debug.keystore "${OUT:-$B/PocketHL2.apk}"
