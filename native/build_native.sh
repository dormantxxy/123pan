#!/system/bin/sh
# ============================================================
# 编译 libpansec.so（arm64-v8a + armeabi-v7a）——加固版
#   · 字符串池 RC4（密钥 4x8 分段掩码存储，运行时组装）
#   · VMP 字节码（opcode 置换 + RC4 + CRC）
#   · -O2 + 全符号剥离 + visibility hidden + 去 .comment
# ============================================================
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
NDK=/data/user/0/cn.chengnm.mobicode/files/extensions/mobicode.ndk.android.arm64/29.0.13113456/payload/ndk
CLANG=$NDK/toolchains/llvm/prebuilt/linux-aarch64/bin/clang
OBJCOPY=$NDK/toolchains/llvm/prebuilt/linux-aarch64/bin/llvm-objcopy
PY=/data/user/0/cn.chengnm.mobicode/files/extensions/mobicode.runtime.python/3.14.6/payload/bin/python3

cd "$HERE"
$PY gen_secrets.py
$PY gen_vmp.py

OUT="$HERE/../deps/jni"
mkdir -p "$OUT/arm64-v8a" "$OUT/armeabi-v7a"

CFLAGS="-fPIC -shared -O2 -llog -fvisibility=hidden -fno-asynchronous-unwind-tables -fno-unwind-tables -ffunction-sections -fdata-sections -Wl,--gc-sections -Wl,-s -Wl,--build-id=none"

echo "=== arm64-v8a ==="
$CLANG --target=aarch64-linux-android26 $CFLAGS -o "$OUT/arm64-v8a/libpansec.so" pansec.c
$OBJCOPY --remove-section=.comment "$OUT/arm64-v8a/libpansec.so" 2>/dev/null || true

echo "=== armeabi-v7a ==="
$CLANG --target=armv7a-linux-androideabi26 $CFLAGS -o "$OUT/armeabi-v7a/libpansec.so" pansec.c
$OBJCOPY --remove-section=.comment "$OUT/armeabi-v7a/libpansec.so" 2>/dev/null || true

echo "=== done ==="
ls -la "$OUT/arm64-v8a/libpansec.so" "$OUT/armeabi-v7a/libpansec.so"
