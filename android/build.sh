#!/bin/bash
# Builds DeepSeek Assist with Gradle and optionally installs it.
#   ./build.sh                     -> build/DeepSeekAssist.apk, signed with ~/.android/debug.keystore
#   ./build.sh <device-serial>     -> same, then installs it on that device
#   ./build.sh --for NAME          -> build/DeepSeekAssist-NAME.apk, signed with keys/NAME.keystore
#                                     (created on first use). Give that copy to NAME: its SHA-1 is
#                                     unique, so they can register it in their own Google Cloud
#                                     project for Google Home (see README, "Giving the app to someone").
set -e
cd "$(dirname "$0")"
export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home
export ANDROID_HOME=~/Library/Android/sdk
export PATH="$JAVA_HOME/bin:$PATH"

PERSON=""
SERIAL=""
while [ $# -gt 0 ]; do
  case "$1" in
    --for) PERSON="$2"; shift 2 ;;
    *) SERIAL="$1"; shift ;;
  esac
done

EXTRA=()
OUT=build/DeepSeekAssist.apk
if [ -n "$PERSON" ]; then
  if ! [[ "$PERSON" =~ ^[A-Za-z0-9_-]+$ ]]; then
    echo "Use a simple name for --for (letters, digits, - or _)." >&2
    exit 1
  fi
  mkdir -p keys
  KS="$(pwd)/keys/$PERSON.keystore"
  if [ ! -f "$KS" ]; then
    keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias "$PERSON" \
      -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=DeepSeek Assist ($PERSON)" >/dev/null 2>&1
    echo "Created signing key $KS (keep it: future updates for $PERSON must use the same key)."
  fi
  EXTRA=(-PpersonKeystore="$KS" -PpersonAlias="$PERSON")
  OUT="build/DeepSeekAssist-$PERSON.apk"
fi

gradle --console=plain -q assembleDebug "${EXTRA[@]}"
cp build/outputs/apk/debug/*-debug.apk "$OUT"
echo "Built: $(pwd)/$OUT"
if [ -z "$PERSON" ]; then
  echo "(Your own copy. To give the app to someone, build theirs with: ./build.sh --for NAME)"
fi
if [ -n "$PERSON" ]; then
  echo "SHA-1 for $PERSON's Google Cloud Android client:"
  keytool -list -v -keystore "$KS" -storepass android -alias "$PERSON" 2>/dev/null | grep -m1 "SHA1:" | sed 's/^[[:space:]]*SHA1:[[:space:]]*/  /'
fi

if [ -n "$SERIAL" ]; then
  adb -s "$SERIAL" install -r --no-incremental "$OUT" | tail -1
fi
