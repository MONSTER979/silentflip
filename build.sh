#!/usr/bin/env bash
# 构建「静音开关」APK —— 不需要 Gradle：aapt2 + javac + d8 + apksigner
#
# 需要：
#   - JDK 17+
#   - Android SDK（设置 ANDROID_HOME，需要 platforms/android-34 与 build-tools）
#   - 在非 x86_64 机器上（比如手机上的 proot），请设置 R8_JAR 指向 r8.jar，
#     因为官方 build-tools 里只提供 x86_64 的二进制。
#
# 用法：./build.sh
set -euo pipefail
cd "$(dirname "$0")"

MIN_SDK=26
TARGET_SDK=34
OUT_APK="${OUT_APK:-MuteSwitch.apk}"
VERSION_CODE="${VERSION_CODE:-9}"
VERSION_NAME="${VERSION_NAME:-1.8}"
ARCH=$(uname -m)

# ---------- 定位 SDK ----------
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
ANDROID_JAR=""
BT=""
if [ -n "$SDK" ]; then
  ANDROID_JAR=$(ls -1 "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1 || true)
  BT=$(ls -1d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1 || true)
fi
# 作者的开发环境回退路径（可按需删掉）
if [ -z "$ANDROID_JAR" ] && [ -f /root/sdk/p34/android-34/android.jar ]; then
  ANDROID_JAR=/root/sdk/p34/android-34/android.jar
fi
if [ -z "$BT" ] && [ -d /root/sdk/bt ]; then
  BT=$(ls -1d /root/sdk/bt/* 2>/dev/null | sort -V | tail -1 || true)
fi
[ -n "$ANDROID_JAR" ] || { echo "找不到 android.jar：请设置 ANDROID_HOME"; exit 1; }

pick() {
  local tool="$1"
  if [ "$ARCH" = "x86_64" ] && [ -n "$BT" ] && [ -x "$BT/$tool" ]; then
    printf '%s' "$BT/$tool"
  else
    command -v "$tool" || { echo "缺少 $tool"; exit 1; }
  fi
}

AAPT2=$(pick aapt2)
ZIPALIGN=$(pick zipalign)
APKSIGNER=$(pick apksigner)

if [ "$ARCH" = "x86_64" ] && [ -n "$BT" ] && [ -x "$BT/d8" ]; then
  D8=( "$BT/d8" )
elif [ -n "${R8_JAR:-}" ] && [ -f "$R8_JAR" ]; then
  D8=( java -cp "$R8_JAR" com.android.tools.r8.D8 )
elif [ -f /root/sdk/r8.jar ]; then
  D8=( java -cp /root/sdk/r8.jar com.android.tools.r8.D8 )
else
  echo "找不到 d8：请设置 R8_JAR 指向 r8.jar"; exit 1
fi

echo "SDK     : $ANDROID_JAR"
echo "aapt2   : $AAPT2"
echo "d8      : ${D8[*]}"

rm -rf build && mkdir -p build/gen build/classes build/dex

echo "== 1/6 compile resources"
"$AAPT2" compile --dir res -o build/res.zip

echo "== 2/6 link resources"
"$AAPT2" link -o build/base.apk \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  --java build/gen \
  --min-sdk-version "$MIN_SDK" \
  --target-sdk-version "$TARGET_SDK" \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  build/res.zip

echo "== 3/6 javac"
find src build/gen -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR" \
  -d build/classes @build/sources.txt

echo "== 4/6 d8"
find build/classes -name '*.class' > build/classes.txt
"${D8[@]}" --min-api "$MIN_SDK" --release --lib "$ANDROID_JAR" \
  --output build/dex @build/classes.txt

echo "== 5/6 package"
cp build/base.apk build/unsigned.apk
( cd build/dex && zip -q -j ../unsigned.apk classes.dex )
"$ZIPALIGN" -f -p 4 build/unsigned.apk build/aligned.apk

echo "== 6/6 sign"
if [ -n "${KEYSTORE:-}" ] && [ -f "$KEYSTORE" ]; then
  KS="$KEYSTORE"
  KS_PASS="${KS_PASS:-android}"
  KEY_ALIAS="${KEY_ALIAS:-androiddebugkey}"
  KEY_PASS="${KEY_PASS:-$KS_PASS}"
else
  # 仓库里不带私钥：首次构建自动生成本地调试签名（已在 .gitignore 中）
  KS=debug.keystore
  KS_PASS=android
  KEY_ALIAS=androiddebugkey
  KEY_PASS=android
  if [ ! -f "$KS" ]; then
    keytool -genkeypair -keystore "$KS" -alias "$KEY_ALIAS" \
      -keyalg RSA -keysize 2048 -validity 10000 \
      -storepass "$KS_PASS" -keypass "$KEY_PASS" \
      -dname "CN=Android Debug, O=Android, C=US" >/dev/null 2>&1
    echo "已生成本地调试签名 $KS（不要提交）"
  fi
fi

"$APKSIGNER" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
  --min-sdk-version "$MIN_SDK" --out "build/$OUT_APK" build/aligned.apk
"$APKSIGNER" verify --min-sdk-version "$MIN_SDK" "build/$OUT_APK"

ls -lh "build/$OUT_APK"
