#!/usr/bin/env bash
# Orange N64 — nucleo libretro libre:
#   Mupen64Plus (mupen64plus-next, GPL-2.0+) con GLideN64
#   https://github.com/libretro/mupen64plus-libretro-nx
# Requiere JDK 17, Android SDK 35/build-tools 35 y NDK r26.
set -euo pipefail
cd "$(dirname "$0")"; ROOT="$PWD"; WORK="${WORK:-$ROOT/.build}"; mkdir -p "$WORK"
export PATH="$JAVA_HOME/bin:$PATH"
ABIS="${ABIS:-arm64-v8a armeabi-v7a x86_64 x86}"

# 1) Nucleo (fuente publica, licencia en docs/LICENCIAS.md y assets)
[ -d "$WORK/mupen/.git" ] || git clone --depth 1 https://github.com/libretro/mupen64plus-libretro-nx.git "$WORK/mupen"
echo "Mupen64Plus $(git -C "$WORK/mupen" rev-parse HEAD)"
cp "$WORK/mupen/LICENSE" app/src/main/assets/LICENSE-Mupen64Plus.txt

# REUSE_LIBS=1: reutiliza libmupen64plus/liborange ya compiladas en .build/apk/lib
if [ "${REUSE_LIBS:-}" = "1" ]; then
  for ABI in $ABIS; do
    [ -f "$WORK/apk/lib/$ABI/libmupen64plus.so" ] && [ -f "$WORK/apk/lib/$ABI/liborange.so" ] || {
      echo "REUSE_LIBS=1 pero faltan librerías de $ABI en $WORK/apk/lib"; exit 1; }
  done
  echo "Reutilizando libmupen64plus/liborange existentes (sin recompilar Mupen64Plus)"
else
rm -rf "$WORK/apk"; mkdir -p "$WORK/apk/lib"
for ABI in $ABIS; do
  echo "=== Mupen64Plus $ABI (GLES3) ==="
  # Sin ParaLLEl/Angrylion: GLideN64 + RSP HLE, mas ligero para el telefono.
  (cd "$WORK/mupen/libretro/jni" && "$ANDROID_NDK_HOME/ndk-build" -j"$(nproc)" GLES3=1 \
     HAVE_PARALLEL_RSP=0 HAVE_PARALLEL_RDP=0 HAVE_THR_AL=0 LLE=0 \
     APP_ABI="$ABI" APP_PLATFORM=android-24 APP_OPTIM=release NDK_PROJECT_PATH=. \
     APP_BUILD_SCRIPT=./Android.mk NDK_APPLICATION_MK=./Application.mk)
  mkdir -p "$WORK/apk/lib/$ABI"
  cp "$WORK/mupen/libretro/jni/libs/$ABI/libretro.so" "$WORK/apk/lib/$ABI/libmupen64plus.so"

  echo "=== Puente Orange $ABI ==="
  case "$ABI" in
    arm64-v8a) TRIPLE=aarch64-linux-android24;;
    armeabi-v7a) TRIPLE=armv7a-linux-androideabi24;;
    x86_64) TRIPLE=x86_64-linux-android24;;
    x86) TRIPLE=i686-linux-android24;;
  esac
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" \
    --target="$TRIPLE" -O3 -DNDEBUG -fPIC -shared -Wl,-z,max-page-size=16384 \
    -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    app/src/main/cpp/orange_bridge.c -o "$WORK/apk/lib/$ABI/liborange.so" \
    -ldl -llog -landroid -lEGL -lGLESv3
  for so in "$WORK/apk/lib/$ABI"/*.so; do
    "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$so" || true
  done
done
fi

# 2) Recursos + Java -> dex
BT="$ANDROID_HOME/build-tools/35.0.0"; PLATFORM="$ANDROID_HOME/platforms/android-35/android.jar"
rm -rf "$WORK/classes" "$WORK/gen"; mkdir -p "$WORK/classes"
"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/res.zip"
"$BT/aapt2" link -o "$WORK/unsigned.apk" -I "$PLATFORM" \
  --manifest app/src/main/AndroidManifest.xml -A app/src/main/assets "$WORK/res.zip" \
  --java "$WORK/gen" --min-sdk-version 24 --target-sdk-version 35
find app/src/main/java "$WORK/gen" -name '*.java' > "$WORK/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 -cp "$PLATFORM" -d "$WORK/classes" @"$WORK/sources.txt"
"$BT/d8" --lib "$PLATFORM" --min-api 24 --output "$WORK" $(find "$WORK/classes" -name '*.class')

# 3) Empaquetar (resources.arsc y .so sin comprimir), alinear y firmar
cp "$WORK/unsigned.apk" "$WORK/orange.apk"
(cd "$WORK" && zip -q orange.apk classes.dex && zip -q -r orange.apk apk/lib)
python3 - "$WORK" <<'PY'
import zipfile, shutil, sys, os
os.chdir(sys.argv[1])
src=zipfile.ZipFile('orange.apk'); out=zipfile.ZipFile('orange2.apk','w',zipfile.ZIP_DEFLATED)
for item in src.infolist():
    name=item.filename[4:] if item.filename.startswith('apk/') else item.filename
    comp=zipfile.ZIP_STORED if name.endswith('.so') or name=='resources.arsc' else zipfile.ZIP_DEFLATED
    out.writestr(zipfile.ZipInfo(name),src.read(item.filename),compress_type=comp)
out.close(); src.close(); shutil.move('orange2.apk','orange.apk')
PY
"$BT/zipalign" -f -p 4 "$WORK/orange.apk" "$WORK/orange-aligned.apk"
KEYSTORE="${ORANGE_KEYSTORE:-$HOME/workspace/orange-n64-signing/orange-n64.p12}"
if [ -n "${ORANGE_KEYSTORE_PASSWORD:-}" ]; then PASS="$ORANGE_KEYSTORE_PASSWORD";
else PASS="$(cat "$HOME/workspace/orange-n64-signing/password.txt")"; fi
VERSION="$(grep -o 'android:versionName="[^"]*"' app/src/main/AndroidManifest.xml | cut -d'"' -f2)"
OUT="$ROOT/Orange-N64-v$VERSION.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-type PKCS12 --ks-pass "pass:$PASS" \
  --key-pass "pass:$PASS" --out "$OUT" "$WORK/orange-aligned.apk"
"$BT/apksigner" verify --print-certs "$OUT" | grep -E "DN:|SHA-256"
"$BT/zipalign" -c -p 4 "$OUT"
python3 - "$OUT" $ABIS <<'PY'
import sys,zipfile
z=zipfile.ZipFile(sys.argv[1]); names=z.namelist()
for abi in sys.argv[2:]:
    for lib in ("libmupen64plus.so","liborange.so"):
        assert f"lib/{abi}/{lib}" in names, f"Falta lib/{abi}/{lib}"
bad=[i.filename for i in z.infolist() if (i.filename=="resources.arsc" or i.filename.endswith(".so"))
     and i.compress_type!=zipfile.ZIP_STORED]
assert not bad,bad
print("APK universal OK:",", ".join(sys.argv[2:]))
PY
cp "$OUT" "$ROOT/orange.apk"
ls -lh "$OUT"; echo "APK listo: $OUT"
