#!/system/bin/sh
# ============================================================
# PanNative 便携构建 —— 任意手机，一句话构建
#
#   用法:   sh build_auto.sh           → R8 正式版 APK（混淆 + 压缩）
#           sh build_auto.sh chk       → 只编译检查（不打包，先验证工具链）
#
#   工具来源（按优先级）:
#     1) 环境变量覆盖（见下）
#     2) 本机已装：MobiCode 扩展 / SDK / gradle libs / Termux
#     3) 包内 vendor/（aapt2、zipalign、apksigner、r8.jar、签名 已内置）
#   缺失项会打印【明确补齐指引】（含可用下载地址）——交给手机上的 AI 处理即可。
#
#   环境变量覆盖:
#     JDK_BIN PYTHON3 AAPT2 ZIPALIGN APKSIGNER_JAR ANDROID_JAR
#     KOTLIN_DIR R8_JAR KS_PATH KS_PASS KS_ALIAS
#     VERSION_CODE(15) VERSION_NAME(2.0) OUT_NAME
#     PAN_NO_LOCAL=1   跳过"本机发现"，强制用包内 vendor（便携性验证）
#
#   产物: build/123pan-mobile-<版本>.apk（默认 123pan-mobile-2.0.apk）
#   留档: build/mapping-<版本>.txt（混淆对照表） build/r8.log build/r8_digest.txt
# ============================================================
set -e

MODE="${1:-full}"
HERE=$(cd "$(dirname "$0")" && pwd)
REAL="$HERE"

die() { echo "  !! $*" >&2; exit 1; }

echo "============================================"
echo " PanNative 便携构建（$MODE）"
echo " 工程: $REAL"
echo "============================================"

# ---------- 0) MobiCode 环境根（PAN_NO_LOCAL 时跳过） ----------
MOBI=""
if [ -z "${PAN_NO_LOCAL:-}" ]; then
    for c in /data/user/0/cn.chengnm.mobicode/files /data/data/cn.chengnm.mobicode/files; do
        if [ -d "$c" ]; then MOBI="$c"; break; fi
    done
fi
if [ -n "$MOBI" ]; then echo "  MobiCode 环境: $MOBI"; fi

# ---------- 1) 无空格工程路径（javac/kotlinc 的 @argfile 不吃空格） ----------
PROJ="$REAL"
case "$PROJ" in
    *" "*)
        LINKBASE=""
        for base in "${TMPDIR:-}" /data/local/tmp "$HOME"; do
            if [ -n "$base" ] && [ -d "$base" ] && [ -w "$base" ]; then LINKBASE="$base"; break; fi
        done
        if [ -z "$LINKBASE" ]; then die "工程路径含空格，且找不到可写中转目录（请解压到无空格路径）"; fi
        LINK="$LINKBASE/panproj_auto_$$"
        ln -s "$REAL" "$LINK" 2>/dev/null || die "无法创建无空格软链接: $LINK"
        PROJ="$LINK"
        echo "  路径含空格 → 已链接: $LINK"
        ;;
esac

SRC=$PROJ/app/src/main
MAIN_JAVA=$SRC/java
DEPS=$PROJ/deps
BUILD=$PROJ/build
W=$BUILD/w
GEN=$W/gen
OBJ=$W/obj
APKOUT=$W/apk
VENDOR=$PROJ/vendor

VC="${VERSION_CODE:-15}"
VN="${VERSION_NAME:-2.0}"
OUTNAME="${OUT_NAME:-123pan-mobile-$VN.apk}"
KSPASS="${KS_PASS:-123456}"
KSALIAS="${KS_ALIAS:-pan}"

mkdir -p "$BUILD"

# ---------- 2) JDK（唯一不可内置的大件；缺了就按提示装） ----------
JDK_BIN="${JDK_BIN:-}"
if [ -z "$JDK_BIN" ] && [ -n "$MOBI" ]; then
    for d in $MOBI/extensions/mobicode.tool.apktool/*/payload/lib/jvm/*/bin; do
        if [ -x "$d/java" ] && [ -x "$d/javac" ]; then JDK_BIN="$d"; break; fi
    done
fi
if [ -z "$JDK_BIN" ]; then
    if command -v javac >/dev/null 2>&1; then JDK_BIN=$(dirname "$(command -v javac)"); fi
fi
if [ -z "$JDK_BIN" ] && [ -n "$JAVA_HOME" ]; then
    if [ -x "$JAVA_HOME/bin/javac" ]; then JDK_BIN="$JAVA_HOME/bin"; fi
fi
if [ -z "$JDK_BIN" ]; then
    die "找不到 JDK（需要 java + javac 17+）。
     · MobiCode Studio：在「扩展/工具」里安装 apktool(JDK) 扩展后重试
     · Termux：pkg install openjdk-17
     · 或指定：JDK_BIN=/路径/jdk/bin sh build_auto.sh"
fi
echo "  JDK: $JDK_BIN"

# ---------- 3) python3 ----------
PY="${PYTHON3:-}"
if [ -z "$PY" ]; then
    if command -v python3 >/dev/null 2>&1; then PY=python3; fi
fi
if [ -z "$PY" ]; then
    if command -v python >/dev/null 2>&1; then PY=python; fi
fi
if [ -z "$PY" ] && [ -n "$MOBI" ]; then
    for f in $MOBI/extensions/mobicode.runtime.python/*/payload/bin/python3; do
        if [ -x "$f" ]; then PY="$f"; break; fi
    done
fi
if [ -z "$PY" ]; then
    die "找不到 python3（构建脚本用它做打包与校验）。MobiCode 装 Python 扩展，或 Termux: pkg install python"
fi
echo "  python: $PY"

# ---------- 4) aapt2 / zipalign / apksigner（vendor 内置优先） ----------
AAPT2_SRC="${AAPT2:-}"
ZIPALIGN_SRC="${ZIPALIGN:-}"
APKSIGNER_JAR="${APKSIGNER_JAR:-}"
FROM_VENDOR_BT=0
if [ -z "$AAPT2_SRC" ] && [ -x "$VENDOR/build-tools/aapt2" ]; then
    AAPT2_SRC="$VENDOR/build-tools/aapt2"
    ZIPALIGN_SRC="$VENDOR/build-tools/zipalign"
    APKSIGNER_JAR="$VENDOR/build-tools/lib/apksigner.jar"
    FROM_VENDOR_BT=1
fi
if [ -z "$APKSIGNER_JAR" ] && [ -n "$MOBI" ]; then
    for d in $MOBI/sdk/build-tools/*/; do
        if [ -x "$d/aapt2" ] && [ -x "$d/zipalign" ] && [ -f "$d/lib/apksigner.jar" ]; then
            AAPT2_SRC="$d/aapt2"; ZIPALIGN_SRC="$d/zipalign"; APKSIGNER_JAR="$d/lib/apksigner.jar"; break
        fi
    done
fi
if [ -n "$AAPT2_SRC" ]; then
    if [ -z "$ZIPALIGN_SRC" ]; then ZIPALIGN_SRC="$(dirname "$AAPT2_SRC")/zipalign"; fi
    if [ -z "$APKSIGNER_JAR" ] && [ -f "$(dirname "$AAPT2_SRC")/lib/apksigner.jar" ]; then
        APKSIGNER_JAR="$(dirname "$AAPT2_SRC")/lib/apksigner.jar"
    fi
fi
if [ -z "$APKSIGNER_JAR" ]; then
    die "找不到 aapt2/zipalign/apksigner（包内 vendor/build-tools 缺失且本机无 SDK）。
     · MobiCode Studio：安装 SDK 组件
     · 或把 build-tools 的 aapt2/zipalign/lib/apksigner.jar 放进 vendor/build-tools/"
fi

# 可执行中转：/sdcard 上不能直接执行二进制，必须拷到内部可执行目录
probe_exec() {
    if [ ! -d "$1" ] || [ ! -w "$1" ]; then return 1; fi
    P="$1/.pan_probe_$$"
    printf '#!/system/bin/sh\necho ok\n' > "$P" 2>/dev/null || return 1
    chmod 755 "$P" 2>/dev/null || true
    R=$("$P" 2>/dev/null) || { rm -f "$P"; return 1; }
    rm -f "$P"
    [ "$R" = "ok" ]
}
WORKBIN=""
for base in "${TMPDIR:-}" /data/local/tmp "$HOME" "$MOBI/environment/home" "$PROJ/build" "$MOBI"; do
    if [ -n "$base" ]; then
        if probe_exec "$base"; then
            if mkdir -p "$base/.panbin" 2>/dev/null; then
                WORKBIN="$base/.panbin"
                break
            fi
        fi
    fi
done

AAPT2=""
ZIPALIGN=""
if [ -n "$WORKBIN" ]; then
    cp -f "$AAPT2_SRC" "$WORKBIN/aapt2" 2>/dev/null || true
    cp -f "$ZIPALIGN_SRC" "$WORKBIN/zipalign" 2>/dev/null || true
    chmod 755 "$WORKBIN/aapt2" "$WORKBIN/zipalign" 2>/dev/null || true
    if [ -x "$WORKBIN/aapt2" ]; then
        AAPT2="$WORKBIN/aapt2"
        ZIPALIGN="$WORKBIN/zipalign"
    fi
fi
if [ -z "$AAPT2" ]; then
    AAPT2="$AAPT2_SRC"
    ZIPALIGN="$ZIPALIGN_SRC"
    "$AAPT2" version >/dev/null 2>&1 || die "无法执行 aapt2（可能工程在 /sdcard 这类不允执行的位置，且找不到内部可执行中转目录）。
     · 解法1：把工程解压到 /data/local/tmp 或 Termux 家目录再构建
     · 解法2：设置环境变量 TMPDIR 指向可写目录"
fi
if [ "$FROM_VENDOR_BT" = "1" ]; then echo "  aapt2: $AAPT2（包内 vendor）"; else echo "  aapt2: $AAPT2"; fi
echo "  zipalign: $ZIPALIGN"
echo "  apksigner: $APKSIGNER_JAR"

# ---------- 5) android.jar（本机 SDK / vendor 手工放置；缺了给下载指引） ----------
AJ="${ANDROID_JAR:-}"
if [ -z "$AJ" ] && [ -f "$VENDOR/android-34/android.jar" ]; then
    AJ="$VENDOR/android-34/android.jar"
fi
if [ -z "$AJ" ] && [ -n "$MOBI" ]; then
    for f in $MOBI/sdk/platforms/android-*/android.jar; do
        if [ -f "$f" ]; then AJ="$f"; fi
    done
fi
if [ -z "$AJ" ]; then
    for f in $HOME/Android/Sdk/platforms/android-*/android.jar ${ANDROID_HOME:-/nonexistent}/platforms/android-*/android.jar; do
        if [ -f "$f" ]; then AJ="$f"; fi
    done
fi
if [ -z "$AJ" ]; then
    die "找不到 android.jar（编译 Android 工程必需）。
     · MobiCode Studio：安装 SDK 组件即可（$MOBI/sdk/platforms/android-34/android.jar）
     · 或下载平台包并解出 android.jar 放到 vendor/android-34/：
         https://dl.google.com/android/repository/platform-34-ext7_r03.zip
         （解压出 android-34/android.jar 即可）
     · 或指定：ANDROID_JAR=/路径/android.jar sh build_auto.sh"
fi
echo "  android.jar: $AJ"

# ---------- 6) Kotlin 编译器（本机 gradle libs / vendor/kotlin；缺了给下载指引） ----------
KLIB="${KOTLIN_DIR:-}"
if [ -z "$KLIB" ] && [ -d "$VENDOR/kotlin" ]; then
    if ls "$VENDOR/kotlin"/kotlin-compiler-embeddable-*.jar >/dev/null 2>&1; then
        KLIB="$VENDOR/kotlin"
    fi
fi
if [ -z "$KLIB" ] && [ -n "$MOBI" ]; then
    for d in $MOBI/environment/home/gradle/*/lib; do
        if ls "$d"/kotlin-compiler-embeddable-*.jar >/dev/null 2>&1; then KLIB="$d"; break; fi
    done
fi
if [ -z "$KLIB" ]; then
    KLD=$(dirname "$(command -v kotlinc 2>/dev/null || echo /nonexistent/none)")/../lib
    if [ -d "$KLD" ] && ls "$KLD"/kotlin-compiler-embeddable-*.jar >/dev/null 2>&1; then KLIB="$KLD"; fi
fi
if [ -z "$KLIB" ]; then
    die "找不到 Kotlin 编译器（kotlin-compiler-embeddable + stdlib + coroutines + trove4j）。
     · 从任意 Gradle 缓存 / gradle 安装目录的 lib/ 里找（本工程环境为：
         \$MOBI/environment/home/gradle/*/lib）
     · 或下载这 6 个 jar 放到 vendor/kotlin/（Maven 坐标）：
         org.jetbrains.kotlin:kotlin-compiler-embeddable:2.0.21
         org.jetbrains.kotlin:kotlin-stdlib:2.0.21
         org.jetbrains.kotlin:kotlin-reflect:2.0.21
         org.jetbrains.kotlin:kotlin-daemon-embeddable:2.0.21
         org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.6.4
         org.jetbrains.intellij.deps:trove4j:1.0.20200330
       （镜像示例前缀：https://maven.aliyun.com/repository/public/）
     · 或指定：KOTLIN_DIR=/路径/lib sh build_auto.sh"
fi
KTC=$(ls "$KLIB"/kotlin-compiler-embeddable-*.jar 2>/dev/null | head -1)
KTS=$(ls "$KLIB"/kotlin-stdlib-*.jar 2>/dev/null | head -1)
if [ ! -f "$KTC" ] || [ ! -f "$KTS" ]; then die "Kotlin 编译器目录不完整: $KLIB"; fi
echo "  Kotlin: $KLIB"

# ---------- 7) r8.jar（vendor 内置优先；无则退回 d8 不混淆） ----------
R8JAR="${R8_JAR:-}"
if [ -z "$R8JAR" ] && [ -f "$VENDOR/r8.jar" ]; then R8JAR="$VENDOR/r8.jar"; fi
if [ -z "$R8JAR" ] && [ -n "$MOBI" ]; then
    if [ -f "$MOBI/r8.jar" ]; then R8JAR="$MOBI/r8.jar"; fi
fi
USE_R8=0
if [ -n "$R8JAR" ] && [ -f "$R8JAR" ]; then
    echo "  r8: $R8JAR"
    USE_R8=1
else
    echo "  !! r8.jar 不可用 → 回退 d8（不做混淆）。要混淆请把 r8.jar 放到 vendor/r8.jar"
fi

# ---------- 8) 签名密钥（本机 → 包内 → 新生成） ----------
KS="${KS_PATH:-}"
if [ -z "$KS" ] && [ -n "$MOBI" ]; then
    if [ -f "$MOBI/pan.keystore" ]; then KS="$MOBI/pan.keystore"; fi
fi
if [ -z "$KS" ] && [ -f "$VENDOR/keystore/pan.keystore" ]; then
    KS="$VENDOR/keystore/pan.keystore"
fi
if [ -z "$KS" ]; then
    KS="$VENDOR/keystore/pan.keystore"
    mkdir -p "$VENDOR/keystore"
    "$JDK_BIN/keytool" -genkeypair -keystore "$KS" -storepass "$KSPASS" -keypass "$KSPASS" \
        -alias "$KSALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=pan123, OU=pan, O=pan, C=CN" >/dev/null 2>&1 || die "签名密钥生成失败（keytool 不可用）"
    echo "  （已生成新签名密钥: $KS）"
fi
echo "  keystore: $KS"

# ---------- 9) 依赖检查 + 清工作区 ----------
JARS=$(cat "$DEPS/libs.txt" 2>/dev/null | tr '\n' ':')
EXTRA=$(cat "$DEPS/rpackages.txt" 2>/dev/null || true)
if [ -z "$JARS" ]; then die "缺少 deps/libs.txt（依赖库不完整，请重新解压完整包）"; fi
rm -rf "$W"; mkdir -p "$GEN" "$OBJ" "$APKOUT"

echo "=== [1/9] 注入版本（$VC / $VN）==="
"$PY" - "$SRC/AndroidManifest.xml" "$W/AndroidManifest.xml" "$VC" "$VN" <<'PYEOF'
import sys, re
src, dst, vc, vn = sys.argv[1:5]
s = open(src, encoding='utf-8').read()
s = re.sub(r'android:versionCode="[0-9]+"', 'android:versionCode="%s"' % vc, s)
s = re.sub(r'android:versionName="[^"]*"', 'android:versionName="%s"' % vn, s)
open(dst, 'w', encoding='utf-8').write(s)
print('  manifest ok')
PYEOF

echo "=== [2/9] aapt2 compile ==="
rm -rf "$W/res"; mkdir -p "$W/res"
if [ -d "$SRC/res" ]; then cp -r "$SRC/res/." "$W/res/"; fi
if [ -d "$DEPS/res" ]; then cp -r "$DEPS/res/." "$W/res/"; fi
echo "  res 文件: $(find "$W/res" -type f | wc -l)"
"$AAPT2" compile --dir "$W/res" -o "$W/res.zip"

echo "=== [3/9] aapt2 link ==="
ASSET_OPT=""
if [ -d "$SRC/assets" ]; then ASSET_OPT="-A $SRC/assets"; fi
"$AAPT2" link \
  -I "$AJ" \
  --manifest "$W/AndroidManifest.xml" \
  -o "$W/base.apk" \
  --java "$GEN" \
  --extra-packages "$EXTRA" \
  --min-sdk-version 24 --target-sdk-version 34 \
  --auto-add-overlay \
  $ASSET_OPT \
  "$W/res.zip" > "$W/link.log" 2>&1 || {
      grep -v '^warn:' "$W/link.log" | head -30
      die "aapt2 link 失败（见上方输出；完整日志: $W/link.log）"
  }
grep -v '^warn:' "$W/link.log" | head -10 || true
RN=$(find "$GEN" -name R.java | wc -l)
if [ "$RN" -eq 0 ]; then die "aapt2 link 未生成 R.java"; fi
echo "  R.java: $RN"

echo "=== [4/9] 预编译 R.java ==="
RCLASS=$W/rclass
rm -rf "$RCLASS"; mkdir -p "$RCLASS"
find "$GEN" -name 'R.java' > "$W/rsources.txt"
if [ -s "$W/rsources.txt" ]; then
    "$JDK_BIN/javac" --release 8 -nowarn -cp "$AJ" -d "$RCLASS" @"$W/rsources.txt" 2>&1 | head -20
fi
echo "  R.class: $(find "$RCLASS" -name '*.class' 2>/dev/null | wc -l)"

echo "=== [5/9] kotlinc ==="
KT_N=$(find "$MAIN_JAVA" -name '*.kt' 2>/dev/null | wc -l)
if [ "$KT_N" -gt 0 ]; then
    find "$MAIN_JAVA" -name '*.kt' > "$W/ktsources.txt"
    echo "  kt 文件: $KT_N"
    "$JDK_BIN/java" -Xmx1536m -cp "$(ls "$KLIB"/*.jar | tr '\n' ':')" \
      org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
      -no-stdlib -nowarn \
      -classpath "$AJ:$JARS:$KTS:$RCLASS" \
      -jvm-target 11 \
      -d "$OBJ" @"$W/ktsources.txt" > "$W/kotlinc.log" 2>&1 || true
    grep -vE '^warning:|^WARNING|jansi' "$W/kotlinc.log" | head -30
    if grep -qE ': error:' "$W/kotlinc.log"; then die "kotlinc 有错误（见 $W/kotlinc.log）"; fi
    echo "  kotlinc OK"
fi
cp -r "$RCLASS"/. "$OBJ"/ 2>/dev/null || true

echo "=== [6/9] javac ==="
find "$MAIN_JAVA" -name '*.java' > "$W/jsources.txt"
find "$GEN" -name 'R.java' >> "$W/jsources.txt"
echo "  java 文件: $(wc -l < "$W/jsources.txt")"
(cd "$W" && "$JDK_BIN/javac" --release 8 -nowarn \
   -cp "$AJ:$JARS:$KTS" -d "$OBJ" @"$W/jsources.txt") > "$W/javac.log" 2>&1 || true
grep -vE '^Note|^warning' "$W/javac.log" | head -30
if grep -qE 'error:' "$W/javac.log"; then die "javac 有错误（见 $W/javac.log）"; fi
echo "  class: $(find "$OBJ" -name '*.class' | wc -l)"

if [ "$MODE" = "chk" ]; then
    echo
    echo "=== chk 通过：工具链完全可用（已跳过打包）==="
    exit 0
fi

echo "=== [7/9] 混淆 + dex ==="
rm -f "$APKOUT"/*.dex "$APKOUT"/*.apk "$APKOUT"/*.idsig 2>/dev/null || true
if [ "$USE_R8" = "1" ]; then
    "$JDK_BIN/java" -Xmx3072m -cp "$R8JAR" com.android.tools.r8.R8 \
      --release --min-api 24 \
      --no-data-resources \
      --lib "$AJ" \
      --output "$APKOUT" \
      --pg-conf "$PROJ/release-rules.pro" \
      --pg-map-output "$BUILD/mapping-$VN.txt" \
      $(find "$OBJ" -name '*.class') "$DEPS"/jars/*.jar > "$BUILD/r8.log" 2>&1 || {
          echo "  !! R8 失败，日志尾部："; tail -60 "$BUILD/r8.log"; exit 1; }
    echo "  [R8 摘要]（完整日志: build/r8.log）"
    "$PY" - "$BUILD/r8.log" "$BUILD/r8_digest.txt" <<'PYD'
import sys, re
log_path, out_path = sys.argv[1], sys.argv[2]
text = open(log_path, encoding='utf-8', errors='replace').read()
lines = text.splitlines()
sig = text.count('Invalid signature')
notmatch = text.count('does not match anything')
dup = text.count('already exists')
other = [l for l in lines
         if re.match(r'^\s*(Warning|Error|Exception)', l)
         and 'Invalid signature' not in l and 'already exists' not in l]
rep = ['R8 digest (%s)' % log_path,
       '  invalid_signature_dropped = %d  (第三方 Kotlin 合成类泛型签名元数据，R8 已剔除，无运行时影响)' % sig,
       '  rule_not_matched_info    = %d  (防御性/内嵌规则未命中，无害)' % notmatch,
       '  resource_duplicate       = %d  (应为 0)' % dup,
       '  other_warning_error      = %d' % len(other)]
for l in other[:8]:
    rep.append('    | %s' % l[:200])
open(out_path, 'w', encoding='utf-8').write('\n'.join(rep) + '\n')
print('    签名元数据降级: %d 条（第三方库合成类，已剔除，无影响）' % sig)
print('    规则未命中 info: %d 条（无害）' % notmatch)
print('    资源重复告警: %d 条（应为 0）' % dup)
if other:
    print('    其他告警/错误: %d 条（样本：%s）' % (len(other), other[0][:120]))
else:
    print('    其他告警/错误: 0 条')
PYD
else
    D8JAR="$(dirname "$APKSIGNER_JAR")/d8.jar"
    if [ ! -f "$D8JAR" ]; then die "R8 不可用且找不到 d8.jar（$D8JAR）"; fi
    "$JDK_BIN/java" -Xmx2048m -cp "$D8JAR" com.android.tools.r8.D8 \
      --lib "$AJ" --output "$APKOUT" --min-api 24 \
      $(find "$OBJ" -name '*.class') "$DEPS"/jars/*.jar 2>&1 | grep -vE '^Warning|^Type |^$' | head -20
fi
DEXN=$(ls "$APKOUT"/*.dex 2>/dev/null | wc -l)
if [ "$DEXN" -eq 0 ]; then die "未产出 dex"; fi
echo "  dex: $DEXN 个"

echo "=== [8/9] 重打包 ==="
export DEPS_DIR="$DEPS"
"$PY" - "$BUILD" "$APKOUT" <<'PYEOF'
import sys, zipfile, os, glob
BUILD, APK = sys.argv[1], sys.argv[2]
out = os.path.join(APK, 'unaligned.apk')
src = os.path.join(os.path.dirname(APK), 'base.apk')
with zipfile.ZipFile(src) as zin, zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as zout:
    for item in zin.infolist():
        data = zin.read(item.filename)
        info = zipfile.ZipInfo(item.filename, item.date_time)
        info.external_attr = item.external_attr
        info.compress_type = zipfile.ZIP_STORED if item.filename == 'resources.arsc' else zipfile.ZIP_DEFLATED
        zout.writestr(info, data)
    n = 0
    for d in sorted(glob.glob(os.path.join(APK, '*.dex'))):
        zout.write(d, os.path.basename(d)); n += 1
    if n == 0: raise SystemExit('  !! 没有 dex')
    jni = 0
    jroot = os.environ.get('DEPS_DIR', '') + '/jni'
    if os.path.isdir(jroot):
        for dp, _, fs in os.walk(jroot):
            for f in fs:
                full = os.path.join(dp, f)
                rel = 'lib/' + os.path.relpath(full, jroot).replace(os.sep, '/')
                info = zipfile.ZipInfo(rel)
                info.compress_type = zipfile.ZIP_DEFLATED
                info.external_attr = 0o644 << 16
                with open(full, 'rb') as fp: zout.writestr(info, fp.read())
                jni += 1
    nsvc = 0
    sroot = os.environ.get('DEPS_DIR', '') + '/services'
    if os.path.isdir(sroot):
        for dp, _, fs in os.walk(sroot):
            for f in fs:
                full = os.path.join(dp, f)
                rel = os.path.relpath(full, sroot).replace(os.sep, '/')
                with open(full, 'rb') as fp: zout.writestr(rel, fp.read())
                nsvc += 1
print('  repacked (%d dex, %d so, %d svc)' % (n, jni, nsvc))
PYEOF

echo "=== [9/9] zipalign + 签名 ==="
rm -f "$APKOUT/aligned.apk" "$APKOUT/final.apk"
"$ZIPALIGN" -f 4 "$APKOUT/unaligned.apk" "$APKOUT/aligned.apk"
"$JDK_BIN/java" -jar "$APKSIGNER_JAR" sign \
  --ks "$KS" --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" --ks-key-alias "$KSALIAS" \
  --out "$APKOUT/final.apk" "$APKOUT/aligned.apk"
echo "  签名 OK"

OUT_REAL="$REAL/build"
mkdir -p "$OUT_REAL"
cp "$APKOUT/final.apk" "$OUT_REAL/$OUTNAME"

echo
echo "=== 校验 ==="
RC=0
MAPF="$BUILD/mapping-$VN.txt"
"$PY" - "$OUT_REAL/$OUTNAME" "$MAPF" <<'PYV' || RC=$?
import sys, zipfile, re, hashlib, os
apk, mapf = sys.argv[1], sys.argv[2]
z = zipfile.ZipFile(apk)
dex = [i.filename for i in z.infolist() if i.filename.endswith('.dex')]
so  = [i.filename for i in z.infolist() if i.filename.endswith('.so')]
if not dex: raise SystemExit('!! APK 内无 dex')
blob = b''.join(z.read(d) for d in dex)
def has(s): return s.encode() in blob
checks = [
    ('JNI 类保留     com/pan/mobile/net/BaiduPan', has('com/pan/mobile/net/BaiduPan')),
    ('JNI 桥保留     bridgeHttp',                  has('bridgeHttp')),
    ('组件保留       com/pan/mobile/MainActivity', has('com/pan/mobile/MainActivity')),
]
if os.path.exists(mapf):
    checks.append(('已混淆(应消失) com/pan/mobile/ui/FileAdapter', not has('com/pan/mobile/ui/FileAdapter')))
ok = True
for name, cond in checks:
    print('  %s  %s' % ('PASS' if cond else 'FAIL', name))
    ok = ok and cond
if os.path.exists(mapf):
    app_renamed = 0; lib_renamed = 0
    libpfx = ('androidx.', 'android.support.', 'com.google.', 'kotlin', 'org.jetbrains',
              'org.intellij', 'jxl.', 'com.example.', '_COROUTINE')
    for line in open(mapf, encoding='utf-8'):
        m = re.match(r'^(\S+) -> (\S+):$', line.strip())
        if not m or m.group(1) == m.group(2): continue
        if '$$ExternalSynthetic' in m.group(1): continue
        if m.group(1).startswith(libpfx): lib_renamed += 1
        elif m.group(1).startswith('com.pan.mobile.'): app_renamed += 1
    print('  %s  第三方库被改名数(应0): %d' % ('PASS' if lib_renamed == 0 else 'FAIL', lib_renamed))
    print('  %s  我方被改名类数(应>0): %d' % ('PASS' if app_renamed > 0 else 'FAIL', app_renamed))
    ok = ok and lib_renamed == 0 and app_renamed > 0
print('  dex=%s  so=%d' % (dex, len(so)))
print('  sha256: %s' % hashlib.sha256(open(apk, 'rb').read()).hexdigest())
sys.exit(0 if ok else 1)
PYV

echo
echo "=== 完成 ==="
echo "  APK: $OUT_REAL/$OUTNAME"
ls -l "$OUT_REAL/$OUTNAME"
exit $RC
