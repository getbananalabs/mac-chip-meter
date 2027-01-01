#!/bin/sh
# Builds and signs the panel without Gradle. Needs a JDK (11+) and the Android SDK.
set -eu
cd "$(dirname "$0")"

for candidate in "${ANDROID_HOME:-}" "$HOME/Library/Android/sdk" /opt/homebrew/share/android-commandlinetools /usr/local/share/android-commandlinetools; do
    if [ -n "$candidate" ] && [ -d "$candidate/build-tools" ] && [ -d "$candidate/platforms" ]; then
        SDK=$candidate
        break
    fi
done
if [ -z "${SDK:-}" ]; then
    echo "Android SDK not found. Install build-tools and a platform, or set ANDROID_HOME." >&2
    exit 1
fi
TOOLS=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
PLATFORM=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar
KEYSTORE="${KEYSTORE:-$HOME/.android/debug.keystore}"
if [ -z "${JAVA_HOME:-}" ]; then
    # Homebrew does not register its JDKs with macOS.
    JAVA_HOME=$(/usr/libexec/java_home -v 11+ 2>/dev/null || ls -d /opt/homebrew/opt/openjdk* /usr/local/opt/openjdk* 2>/dev/null | tail -1 || true)
fi
if [ ! -x "$JAVA_HOME/bin/javac" ]; then
    echo "JDK not found. Install one, for example: brew install openjdk@17" >&2
    exit 1
fi
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"

if [ ! -f "$KEYSTORE" ]; then
    mkdir -p "$(dirname "$KEYSTORE")"
    keytool -genkeypair -keystore "$KEYSTORE" -storepass "${KEYSTORE_PASSWORD:-android}" -keypass "${KEYSTORE_PASSWORD:-android}" \
        -alias androiddebugkey -dname "CN=Android Debug,O=Android,C=US" -keyalg RSA -validity 10000
fi

rm -rf out
mkdir -p out/classes out/gen
"$TOOLS/aapt2" compile --dir res -o out/res.zip
"$TOOLS/aapt2" link -o out/linked.apk -I "$PLATFORM" --manifest AndroidManifest.xml -A assets --java out/gen out/res.zip
find src out/gen -name '*.java' > out/sources.txt
javac -g:none -Xlint:-options -source 8 -target 8 -bootclasspath "$PLATFORM" -classpath "$TOOLS/core-lambda-stubs.jar" -d out/classes @out/sources.txt
# R8 ships inside d8.jar. It removes unused code and shortens every name.
find out/classes -name '*.class' -exec java -cp "$TOOLS/lib/d8.jar" com.android.tools.r8.R8 \
    --release --min-api 26 --lib "$PLATFORM" --pg-conf rules.pro --output out {} +
# Repacked from scratch so that everything is compressed, the resource table included.
mkdir out/apk
(cd out/apk && unzip -q ../linked.apk && cp ../classes.dex . && zip -qr9X ../unsigned.apk .)
"$TOOLS/zipalign" -f -z 4 out/unsigned.apk out/aligned.apk
# Android 7 and newer need only the signature of the whole file.
"$TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:${KEYSTORE_PASSWORD:-android}" \
    --v1-signing-enabled false --v3-signing-enabled false --v4-signing-enabled false --out out/mac-chip-meter.apk out/aligned.apk
echo "Built $(pwd)/out/mac-chip-meter.apk"
