#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
SDK_DIR="/opt/android-sdk"
BUILD_TOOLS="$SDK_DIR/build-tools/35.0.0"
ANDROID_JAR="$SDK_DIR/platforms/android-35/android.jar"
GRADLE_LIB="/usr/share/gradle/lib"
KOTLIN_COMPILER="$GRADLE_LIB/kotlin-compiler-embeddable-1.9.22.jar"
KOTLIN_STDLIB="$GRADLE_LIB/kotlin-stdlib-1.9.22.jar"
JUNIT_JAR="$GRADLE_LIB/junit-4.13.2.jar"

OUT_DIR="$PROJECT_DIR/build-offline"
rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR/res-flat" "$OUT_DIR/gen" "$OUT_DIR/classes" "$OUT_DIR/test-classes" "$OUT_DIR/dex"

echo "==> 1. Compiling Android resources with aapt2..."
"$BUILD_TOOLS/aapt2" compile --dir "$PROJECT_DIR/app/src/main/res" -o "$OUT_DIR/res-flat/resources.zip"

echo "==> 2. Linking resources & manifest..."
sed 's/<manifest /<manifest package="com.foxassist.controller" /' \
  "$PROJECT_DIR/app/src/main/AndroidManifest.xml" > "$OUT_DIR/AndroidManifest.xml"
"$BUILD_TOOLS/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$OUT_DIR/AndroidManifest.xml" \
  --java "$OUT_DIR/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 35 \
  --version-code 1 \
  --version-name "1.0.0" \
  -o "$OUT_DIR/unaligned.apk" \
  "$OUT_DIR/res-flat/resources.zip"

echo "==> 3. Compiling generated R.java..."
javac -source 17 -target 17 -cp "$ANDROID_JAR" -d "$OUT_DIR/classes" \
  "$OUT_DIR/gen/com/foxassist/controller/R.java"

KOTLIN_CP="$GRADLE_LIB/*"

echo "==> 4. Compiling Kotlin app sources..."
java -cp "$KOTLIN_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -jvm-target 17 \
  -no-stdlib \
  -cp "$ANDROID_JAR:$KOTLIN_STDLIB:$OUT_DIR/classes" \
  -d "$OUT_DIR/classes" \
  "$PROJECT_DIR/app/src/main/java/com/foxassist/controller/"*.kt

echo "==> 5. Compiling & running unit tests..."
HAMCREST_JAR="$(ls "$GRADLE_LIB"/hamcrest*.jar 2>/dev/null | head -n 1 || true)"
TEST_CP="$ANDROID_JAR:$KOTLIN_STDLIB:$OUT_DIR/classes:$JUNIT_JAR${HAMCREST_JAR:+:$HAMCREST_JAR}"
java -cp "$KOTLIN_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -jvm-target 17 \
  -no-stdlib \
  -cp "$TEST_CP" \
  -d "$OUT_DIR/test-classes" \
  "$PROJECT_DIR/app/src/test/java/com/foxassist/controller/"*.kt

java -cp "$OUT_DIR/test-classes:$TEST_CP" org.junit.runner.JUnitCore \
  com.foxassist.controller.OfflineCommandEngineTest

echo "==> 6. Dexing classes + Kotlin stdlib with d8..."
jar cf "$OUT_DIR/app-classes.jar" -C "$OUT_DIR/classes" .
"$BUILD_TOOLS/d8" \
  --min-api 26 \
  --lib "$ANDROID_JAR" \
  --output "$OUT_DIR/dex" \
  "$OUT_DIR/app-classes.jar" \
  "$KOTLIN_STDLIB"

echo "==> 7. Packaging classes.dex into APK..."
cp "$OUT_DIR/unaligned.apk" "$OUT_DIR/packaged.apk"
(cd "$OUT_DIR/dex" && zip -q -u "$OUT_DIR/packaged.apk" classes*.dex)

echo "==> 8. Aligning & signing debug APK..."
"$BUILD_TOOLS/zipalign" -f -p 4 "$OUT_DIR/packaged.apk" "$OUT_DIR/aligned.apk"

KEYSTORE="$OUT_DIR/debug.keystore"
keytool -genkeypair -v \
  -keystore "$KEYSTORE" \
  -storepass android \
  -keypass android \
  -alias androiddebugkey \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -dname "CN=FoxAssist Debug,O=FoxAssist,C=US" >/dev/null 2>&1

FINAL_APK="$PROJECT_DIR/FoxAssist-debug.apk"
"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:android \
  --key-pass pass:android \
  --ks-key-alias androiddebugkey \
  --out "$FINAL_APK" \
  "$OUT_DIR/aligned.apk"

"$BUILD_TOOLS/apksigner" verify "$FINAL_APK"
echo "==> SUCCESS! Signed APK ready at: $FINAL_APK ($(du -h "$FINAL_APK" | cut -f1))"
