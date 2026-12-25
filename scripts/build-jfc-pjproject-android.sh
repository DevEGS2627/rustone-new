#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$ROOT/.native-build"
SRC="$WORK/JFC-pjproject-jfc-rustone-2.17"
OUT="$ROOT/android/pjsua2/src/main"
ARCHIVE="$ROOT/native/JFC-pjproject-jfc-rustone-2.17.zip"
: "${ANDROID_NDK_ROOT:?Set ANDROID_NDK_ROOT to an installed Android NDK}"
: "${OPENSSL_DIR:?Set OPENSSL_DIR to an Android arm64 OpenSSL install prefix}"
: "${AMR_PREFIX:?Set AMR_PREFIX to the Android arm64 AMR codec install prefix}"
: "${JAVA_HOME:?Set JAVA_HOME to JDK 17}"

rm -rf "$WORK"
mkdir -p "$WORK"
unzip -q "$ARCHIVE" -d "$WORK"

cat > "$SRC/pjlib/include/pj/config_site.h" <<'CONFIG'
/* Android configuration for the JFC-pjproject 2.17 Jio SIP stack. */
#define PJ_CONFIG_ANDROID 1
#include <pj/config_site_sample.h>
#define PJMEDIA_HAS_VIDEO 0
#define PJMEDIA_HAS_OPENCORE_AMRNB_CODEC 1
#define PJMEDIA_HAS_OPENCORE_AMRWB_CODEC 1
#define PJ_HAS_SSL_SOCK 1
#define PJ_HAS_IPV6 1
CONFIG

export APP_PLATFORM=android-26
export TARGET_ABI=arm64-v8a
export PATH="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH"
export CFLAGS="${CFLAGS:-} -D__BIONIC_NO_PAGE_SIZE_MACRO"
export LDFLAGS="${LDFLAGS:-} -Wl,-z,max-page-size=16384"

cd "$SRC"
./configure-android --with-ssl="$OPENSSL_DIR" --with-opencore-amr="$AMR_PREFIX" --with-opencore-amrwbenc="$AMR_PREFIX" --disable-video
make dep
make -j"${BUILD_JOBS:-2}"

# Generate PJSUA2 Java/JNI bindings. PJSIP 2.17's configure-android build path
# is used because the uploaded source is 2.17; do not use the 2.18-only CMake path.
export JAVA_HOME
cd "$SRC/pjsip-apps/src/swig"
# The top-level SWIG Makefile's default target only refreshes symbols.i.
# Explicitly build the Java target, which invokes the Android Java sub-Makefile
# and links libpjsua2.so against the just-built JFC-pjproject libraries.
make java

GENERATED="$SRC/pjsip-apps/src/swig/java/android/pjsua2/src/main"
if [[ ! -d "$GENERATED/java/org/pjsip/pjsua2" || ! -f "$GENERATED/jniLibs/arm64-v8a/libpjsua2.so" ]]; then
  echo "PJSUA2 Android bindings were not generated at the expected path." >&2
  find "$SRC/pjsip-apps/src/swig/java/android" -maxdepth 7 -type f \
    \( -name 'libpjsua2.so' -o -name 'Endpoint.java' \) -print >&2 || true
  exit 1
fi
mkdir -p "$OUT/java/org/pjsip" "$OUT/jniLibs/arm64-v8a"
cp -R "$GENERATED/java/org/pjsip/." "$OUT/java/org/pjsip/"
cp "$GENERATED/jniLibs/arm64-v8a/"*.so "$OUT/jniLibs/arm64-v8a/"
# PJSUA2 uses the NDK's shared C++ runtime on Android.
if [[ -f "$GENERATED/jniLibs/arm64-v8a/libc++_shared.so" ]]; then
  cp "$GENERATED/jniLibs/arm64-v8a/libc++_shared.so" "$OUT/jniLibs/arm64-v8a/"
fi
echo "JFC-pjproject 2.17 Android arm64 PJSUA2 libraries and Java bindings copied into android/pjsua2/src/main."
