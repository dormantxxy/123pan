#!/system/bin/sh
# ============================================================
# 123云盘（PanNative）— 原生构建脚本（无 Gradle）
#   aapt2 compile -> aapt2 link -> kotlinc -> javac -> d8
#   -> 重打包(+jni) -> zipalign -> apksigner
#
# 用法：  sh build.sh
# 产物：  <本项目>/build/123pan-mobile-<版本>.apk
# ============================================================
set -e

# 所有路径都可用环境变量覆盖（CI 就是这么跑的），不设则用本机 MobiCode 的默认值
FILES=${FILES_HOME:-/data/user/0/cn.chengnm.mobicode/files}
# 真实路径（含空格，产物落这里）
REAL_PROJ=${PROJ_DIR:-"/storage/emulated/0/MobiCode Studio/Projects/PanNative"}
# 无空格路径（javac @argfile / kotlinc 不能用带空格路径）—— 启动时自动创建 symlink
PROJ=${PROJ_LINK:-/data/user/0/cn.chengnm.mobicode/files/panproj}
if [ "$PROJ" != "$REAL_PROJ" ] && [ ! -e "$PROJ" ]; then
    python3 -c "import os; os.path.islink('$PROJ') or os.symlink('$REAL_PROJ', '$PROJ')" 2>/dev/null || true
fi
if [ ! -d "$PROJ" ]; then echo "  !! 项目目录不存在: $PROJ"; exit 1; fi

SRC=$PROJ/app/src/main          # Kotlin/Java/res/AndroidManifest 都在这里
MAIN_JAVA=$SRC/java             # .kt 和 .java 混放（标准 Android 布局）
DEPS=$PROJ/deps                 # 依赖（脚本自动生成：jars/res/jni）
BUILD=$PROJ/build               # 中间产物 + 最终 APK
OUT=$BUILD

JDKBIN=${JDK_BIN:-$FILES/extensions/mobicode.tool.apktool/3.0.3/payload/lib/jvm/java-21-openjdk/bin}
GL=${KOTLIN_LIB:-$FILES/environment/home/gradle/gradle-8.13/lib}
BT=${BUILD_TOOLS:-$FILES/sdk/build-tools/34.0.0}
AJ=${ANDROID_JAR:-$FILES/sdk/platforms/android-34/android.jar}
R8JAR=${R8_JAR:-$FILES/r8.jar}
KS=${KEYSTORE:-$FILES/pan.keystore}
KSPASS=${KEYSTORE_PASS:-123456}
KSALIAS=${KEYSTORE_ALIAS:-pan}

W=$BUILD/w
GEN=$W/gen
OBJ=$W/obj
APK=$W/apk

echo "=== [1/8] 依赖检查 ==="
# 直接 glob deps/jars —— libs.txt 里记的是旧机器的绝对路径，换机器/CI 就失效
JARS=$(ls "$DEPS"/jars/*.jar 2>/dev/null | tr '\n' ':')
EXTRA=$(cat "$DEPS/rpackages.txt" 2>/dev/null)
if [ -z "$JARS" ]; then echo "  !! 缺少 $DEPS/jars/*.jar，先跑 tools/ 里的依赖脚本"; exit 1; fi
echo "  jars: $(ls "$DEPS"/jars/*.jar | wc -l)  rpkgs: $(echo "$EXTRA" | tr ':' '\n' | wc -l)"

echo "=== [2/8] 版本号 ==="
VC_FILE=$BUILD/.version_code
mkdir -p "$BUILD"
BASE=170
if [ -n "$VERSION_CODE" ]; then VC=$VERSION_CODE
elif [ -f "$VC_FILE" ]; then VC=$(( $(cat "$VC_FILE") + 1 ))
else VC=$(( BASE + 1 )); fi
# set -e 下不能写 `[ -z x ] && cmd`：条件不成立时整条返回 1 会中断构建
if [ -z "$NO_VERSION_BUMP" ]; then echo "$VC" > "$VC_FILE"; fi
VN="1.7.$(( VC - BASE ))"
echo "  versionCode=$VC versionName=$VN"

rm -rf "$W"; mkdir -p "$GEN" "$OBJ" "$APK"

echo "=== [3/8] 注入版本到 manifest ==="
python3 - "$SRC/AndroidManifest.xml" "$W/AndroidManifest.xml" "$VC" "$VN" <<'PYEOF'
import sys, re
src, dst, vc, vn = sys.argv[1:5]
s = open(src, encoding='utf-8').read()
s = re.sub(r'android:versionCode="[0-9]+"', 'android:versionCode="%s"' % vc, s)
s = re.sub(r'android:versionName="[^"]*"', 'android:versionName="%s"' % vn, s)
open(dst, 'w', encoding='utf-8').write(s)
print('  manifest ok')
PYEOF

echo "=== [4/8] aapt2 compile ==="
rm -rf "$W/res"; mkdir -p "$W/res"
[ -d "$SRC/res" ] && cp -r "$SRC/res/." "$W/res/"
[ -d "$DEPS/res" ] && cp -r "$DEPS/res/." "$W/res/"
echo "  res 文件: $(find "$W/res" -type f | wc -l)"
"$BT/aapt2" compile --dir "$W/res" -o "$W/res.zip"

echo "=== [5/8] aapt2 link ==="
"$BT/aapt2" link \
  -I "$AJ" \
  --manifest "$W/AndroidManifest.xml" \
  -o "$W/base.apk" \
  --java "$GEN" \
  --extra-packages "$EXTRA" \
  --min-sdk-version 24 --target-sdk-version 34 \
  --auto-add-overlay \
  -A "$SRC/assets" \
  "$W/res.zip" 2>&1 | grep -v '^warn:' || true
echo "  R.java: $(find "$GEN" -name R.java | wc -l)"

echo "=== [5.4/8] 预编译 R.java（kotlinc 需要能解析 R） ==="
RCLASS=$W/rclass
rm -rf "$RCLASS"; mkdir -p "$RCLASS"
find "$GEN" -name 'R.java' > "$W/rsources.txt"
if [ -s "$W/rsources.txt" ]; then
    "$JDKBIN/javac" --release 8 -nowarn -cp "$AJ" -d "$RCLASS" @"$W/rsources.txt" 2>&1 | head -20
fi
echo "  R.class: $(find "$RCLASS" -name '*.class' 2>/dev/null | wc -l)"

echo "=== [5.5/8] kotlinc ==="
KTC=$(ls "$GL"/kotlin-compiler-embeddable*.jar 2>/dev/null | head -1)
[ -z "$KTC" ] && KTC=$(ls "$GL"/kotlin-compiler.jar 2>/dev/null | head -1)
KTS=$(ls "$GL"/kotlin-stdlib*.jar 2>/dev/null | head -1)
echo "  kotlinc: $(basename "${KTC:-未找到}") / stdlib: $(basename "${KTS:-未找到}")"
KT_N=$(find "$MAIN_JAVA" -name '*.kt' 2>/dev/null | wc -l)
if [ "$KT_N" -gt 0 ] && [ -f "$KTC" ]; then
    find "$MAIN_JAVA" -name '*.kt' > "$W/ktsources.txt"
    echo "  kt 文件: $KT_N"
    "$JDKBIN/java" -Xmx1536m -cp "$(ls "$GL"/*.jar | tr '\n' ':')" \
      org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
      -no-stdlib -nowarn \
      -classpath "$AJ:$JARS:$KTS:$RCLASS" \
      -jvm-target 11 \
      -d "$OBJ" @"$W/ktsources.txt" > "$W/kotlinc.log" 2>&1 || true
    grep -vE '^warning:|^WARNING|jansi' "$W/kotlinc.log" | head -30
    if grep -qE ': error:' "$W/kotlinc.log"; then echo "  !! kotlinc 有错误 → 终止构建"; exit 1; fi
    echo "  kotlinc OK"
else
    echo "  （无 .kt，跳过）"
fi
# 关键：R.java 预编译产物（含 androidx.appcompat.R$drawable 等资源包）必须并入 dex
cp -r "$RCLASS"/. "$OBJ"/ 2>/dev/null || true

echo "=== [6/8] javac ==="
find "$MAIN_JAVA" -name '*.java' > "$W/jsources.txt"
find "$GEN" -name 'R.java' >> "$W/jsources.txt"
echo "  java 文件: $(wc -l < "$W/jsources.txt")"
(cd "$W" && "$JDKBIN/javac" --release 8 -nowarn \
   -cp "$AJ:$JARS:$KTS" -d "$OBJ" @"$W/jsources.txt") 2>&1 | head -40
echo "  class: $(find "$OBJ" -name '*.class' | wc -l)"

echo "=== [7/8] d8 ==="
rm -f "$APK"/*.dex "$APK"/*.apk "$APK"/*.idsig 2>/dev/null || true
"$JDKBIN/java" -Xmx2048m -cp "$R8JAR" com.android.tools.r8.D8 \
  --lib "$AJ" --output "$APK" \
  --min-api 24 \
  $(find "$OBJ" -name '*.class') "$DEPS"/jars/*.jar 2>&1 | grep -vE '^Warning|^Type |^$' | head -20
DEXN=$(ls "$APK"/*.dex 2>/dev/null | wc -l)
if [ "$DEXN" -eq 0 ]; then echo "  !! d8 未产出 dex"; exit 1; fi

echo "=== [8/8] 重打包 + 签名 ==="
export DEPS_DIR="$DEPS"
export BUILD_DIR="$BUILD"
python3 - "$BUILD" "$APK" <<'PYEOF'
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

rm -f "$APK/aligned.apk" "$APK/final.apk"
"$BT/zipalign" -f 4 "$APK/unaligned.apk" "$APK/aligned.apk"
"$JDKBIN/java" -jar "$BT/lib/apksigner.jar" sign \
  --ks "$KS" --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" --ks-key-alias "$KSALIAS" \
  --out "$APK/final.apk" "$APK/aligned.apk"
echo "  签名 OK"

APKNAME="123pan-mobile-$VN.apk"
OUT_REAL="$REAL_PROJ/build"
mkdir -p "$OUT_REAL"
cp "$APK/final.apk" "$OUT_REAL/$APKNAME"
python3 - "$OUT_REAL/$APKNAME" <<'PYV'
import sys, zipfile
z = zipfile.ZipFile(sys.argv[1])
dex = [i.filename for i in z.infolist() if i.filename.endswith('.dex')]
so  = [i.filename for i in z.infolist() if i.filename.endswith('.so')]
if not dex: raise SystemExit('  !! APK 内无 dex')
print('  校验: dex=%s  so=%d' % (dex, len(so)))
PYV
echo
echo "=== 完成 ==="
echo "  APK: $OUT_REAL/$APKNAME"
ls -l "$OUT_REAL/$APKNAME"
