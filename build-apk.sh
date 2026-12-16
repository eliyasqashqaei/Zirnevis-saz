#!/bin/bash
# Local/CI release builder for FarsiSub.
# Needs: JDK 17, Android SDK (platform 34 + build-tools 34.0.0), internet, curl, unzip, keytool.
# Usage: ./build-apk.sh [path-to-android-sdk]
set -euo pipefail
cd "$(dirname "$0")"

export JAVA_HOME="${JAVA_HOME:-}"
if ! command -v java >/dev/null 2>&1; then
  if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    export PATH="$JAVA_HOME/bin:$PATH"
  else
    echo "Java 17 is required. Set JAVA_HOME." >&2
    exit 1
  fi
fi

if [ $# -ge 1 ]; then
  echo "sdk.dir=$1" > local.properties
elif [ ! -f local.properties ] && [ -n "${ANDROID_HOME:-}" ]; then
  echo "sdk.dir=$ANDROID_HOME" > local.properties
fi

# 1) Fetch the real Vosk English model into APK assets (not stored in git).
mkdir -p app/src/main/assets
MODEL_ZIP="app/src/main/assets/vosk-model-en.zip"
if [ ! -f "$MODEL_ZIP" ]; then
  echo "Downloading Vosk English model (about 40 MB)..."
  curl -fL --retry 3 --retry-delay 2 -o "$MODEL_ZIP" \
    "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
fi
echo "09ab50ccd62b674cbaa231b825f9c1cb  $MODEL_ZIP" | md5sum -c -

# 2) Get Gradle 8.7 if it is not installed.
GRADLE_VERSION="8.7"
GRADLE_BIN="$(command -v gradle || true)"
WORK_DIR="${TMPDIR:-/tmp}/farsisub-build"
if [ -z "$GRADLE_BIN" ]; then
  GRADLE_DIR="$WORK_DIR/gradle-$GRADLE_VERSION"
  if [ ! -x "$GRADLE_DIR/bin/gradle" ]; then
    echo "Downloading Gradle $GRADLE_VERSION..."
    mkdir -p "$WORK_DIR"
    curl -fsSL -o "$WORK_DIR/gradle.zip" \
      "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"
    unzip -q -o "$WORK_DIR/gradle.zip" -d "$WORK_DIR"
  fi
  GRADLE_BIN="$GRADLE_DIR/bin/gradle"
fi

# 3) Ephemeral release keystore (replace with your own for long-term updates).
KS="release.keystore"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -alias farsisub \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass farsisub-release -keypass farsisub-release \
    -dname "CN=FarsiSub, OU=Mobile, O=FarsiSub, L=Tehran, C=IR"
fi

# 4) Build the signed release APK.
"$GRADLE_BIN" --no-daemon assembleRelease \
  -Pandroid.injected.signing.store.file="$PWD/$KS" \
  -Pandroid.injected.signing.store.password=farsisub-release \
  -Pandroid.injected.signing.key.alias=farsisub \
  -Pandroid.injected.signing.key.password=farsisub-release

APK="app/build/outputs/apk/release/app-release.apk"
VERSION="1.1.0"
mkdir -p dist
cp "$APK" "dist/FarsiSub-v$VERSION.apk"
(cd dist && sha256sum "FarsiSub-v$VERSION.apk" | tee "FarsiSub-v$VERSION.apk.sha256")
echo "APK: $(pwd)/dist/FarsiSub-v$VERSION.apk"
