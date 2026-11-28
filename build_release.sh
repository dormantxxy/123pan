#!/system/bin/sh
# ============================================================
# PanNative 正式版（2.0）构建 —— R8 混淆 + 压缩 + dex
#   aapt2 compile -> link -> kotlinc -> javac -> R8(release)
#   -> 重打包(+jni+services) -> zipalign -> apksigner
#
# 用法：  sh build_release.sh
# 产物：  <项目>/build/123pan-mobile-2.0.apk
# 映射：  <项目>/build/mapping-2.0.txt   （混淆名对照表，务必留档！）
# 日志：  <项目>/build/r8.log
# 版本：  versionCode=15  versionName=2.0（固定，不参与 1.7.x 自增）
# ============================================================
set -e

die() { echo "  !! $*" >&2; exit 1; }

FILES=/data/user/0/cn.chengnm.mobicode/files
# 真实路径（含空格，产物落这里）
REAL_PROJ="/storage/emulated/0/MobiCode Studio/Projects/PanNative"
# 无空格路径（javac @argfile / kotlinc 不能用带空格路径）—— 启动时自动创建 symlink
PROJ=/data/user/0/cn.chengnm.mobicode/files/panproj
if [ ! -L "$PROJ" ]; then
    python3 -c "import os; os.path.islink('$PROJ') or os.symlink('$REAL_PROJ', '$PROJ')" 2>/dev/null || true
fi
if [ ! -d "$PROJ" ]; then echo "  !! symlink 创建失败: $PROJ"; exit 1; fi

SRC=$PROJ/app/src/main
MAIN_JAVA=$SRC/java
DEPS=$PROJ/deps
BUILD=$PROJ/build
OUT=$BUILD

JDKBIN=$FILES/extensions/mobicode.tool.apktool/3.0.3/payload/lib/jvm/java-21-openjdk/bin
GL=$FILES/environment/home/gradle/gradle-8.13/lib
BT=$FILES/sdk/build-tools/34.0.0
AJ=$FILES/sdk/platforms/android-34/android.jar
R8JAR=$FILES/r8.jar
KS=$FILES/pan.keystore

W=$BUILD/w
GEN=$W/gen
OBJ=$W/obj
APK=$W/apk

VC=15
VN=2.0

echo "=== [0/9] 原生库检查 ==="
if [ -f "$DEPS/jni/arm64-v8a/libpansec.so" ]; then
    NEWER=$(find "$PROJ/native" \( -name '*.c' -o -name '*.h' -o -name '*.py' \) -newer "$DEPS/jni/arm64-v8a/libpansec.so" 2>/dev/null | head -1)
    if [ -n "$NEWER" ]; then
        echo "  !! 警告: native 源码比 .so 新（$NEWER）"
        echo "  !! 请先运行: sh native/build_native.sh 再执行本脚本"
    else
        echo "  libpansec.so 与源码同步"
    fi
else
    echo "  !! 缺少 libpansec.so（先跑 native/build_native.sh）"
fi

echo "=== [1/9] 依赖检查 ==="
JARS=$(cat "$DEPS/libs.txt" 2>/dev/null | tr '\n' ':')
EXTRA=$(cat "$DEPS/rpackages.txt" 2>/dev/null)
if [ -z "$JARS" ]; then echo "  !! 缺少 $DEPS/libs.txt，先跑 tools/ 里的依赖脚本"; exit 1; fi
echo "  jars: $(wc -l < "$DEPS/libs.txt")  rpkgs: $(echo "$EXTRA" | tr ':' '\n' | wc -l)"

rm -rf "$W"; mkdir -p "$GEN" "$OBJ" "$APK"

echo "=== [2/9] 注入版本（固定 $VC / $VN）==="
python3 - "$SRC/AndroidManifest.xml" "$W/AndroidManifest.xml" "$VC" "$VN" <<'PYEOF'
import sys, re
src, dst, vc, vn = sys.argv[1:5]
s = open(src, encoding='utf-8').read()
s = re.sub(r'android:versionCode="[0-9]+"', 'android:versionCode="%s"' % vc, s)
s = re.sub(r'android:versionName="[^"]*"', 'android:versionName="%s"' % vn, s)
open(dst, 'w', encoding='utf-8').write(s)
print('  manifest ok')
PYEOF

echo "=== [3/9] aapt2 compile ==="
rm -rf "$W/res"; mkdir -p "$W/res"
[ -d "$SRC/res" ] && cp -r "$SRC/res/." "$W/res/"
[ -d "$DEPS/res" ] && cp -r "$DEPS/res/." "$W/res/"
echo "  res 文件: $(find "$W/res" -type f | wc -l)"
"$BT/aapt2" compile --dir "$W/res" -o "$W/res.zip"

echo "=== [4/9] aapt2 link ==="
ASSET_OPT=""
if [ -d "$SRC/assets" ]; then ASSET_OPT="-A $SRC/assets"; fi
"$BT/aapt2" link \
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
      die "aapt2 link 失败（完整日志: $W/link.log）"
  }
grep -v '^warn:' "$W/link.log" | head -10 || true
RN=$(find "$GEN" -name R.java | wc -l)
if [ "$RN" -eq 0 ]; then die "aapt2 link 未生成 R.java"; fi
echo "  R.java: $RN"

echo "=== [5/9] 预编译 R.java（kotlinc 需要能解析 R）==="
RCLASS=$W/rclass
rm -rf "$RCLASS"; mkdir -p "$RCLASS"
find "$GEN" -name 'R.java' > "$W/rsources.txt"
if [ -s "$W/rsources.txt" ]; then
    "$JDKBIN/javac" --release 8 -nowarn -cp "$AJ" -d "$RCLASS" @"$W/rsources.txt" 2>&1 | head -20
fi
echo "  R.class: $(find "$RCLASS" -name '*.class' 2>/dev/null | wc -l)"

echo "=== [6/9] kotlinc ==="
KTC="$GL/kotlin-compiler-embeddable-2.0.21.jar"
KTS="$GL/kotlin-stdlib-2.0.21.jar"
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

echo "=== [7/9] javac ==="
find "$MAIN_JAVA" -name '*.java' > "$W/jsources.txt"
find "$GEN" -name 'R.java' >> "$W/jsources.txt"
echo "  java 文件: $(wc -l < "$W/jsources.txt")"
(cd "$W" && "$JDKBIN/javac" --release 8 -nowarn \
   -cp "$AJ:$JARS:$KTS" -d "$OBJ" @"$W/jsources.txt") > "$W/javac.log" 2>&1 || true
grep -vE '^Note|^warning' "$W/javac.log" | head -30
if grep -qE 'error:' "$W/javac.log"; then echo "  !! javac 有错误 → 终止构建"; exit 1; fi
echo "  class: $(find "$OBJ" -name '*.class' | wc -l)"

echo "=== [8/9] R8（release：混淆 + 压缩 + dex）==="
rm -f "$APK"/*.dex "$APK"/*.apk "$APK"/*.idsig 2>/dev/null || true
"$JDKBIN/java" -Xmx3072m -cp "$R8JAR" com.android.tools.r8.R8 \
  --release --min-api 24 \
  --no-data-resources \
  --lib "$AJ" \
  --output "$APK" \
  --pg-conf "$PROJ/release-rules.pro" \
  --pg-map-output "$BUILD/mapping-2.0.txt" \
  $(find "$OBJ" -name '*.class') "$DEPS"/jars/*.jar > "$OUT/r8.log" 2>&1 || {
      echo "  !! R8 失败，日志尾部："; tail -60 "$OUT/r8.log"; exit 1; }
DEXN=$(ls "$APK"/*.dex 2>/dev/null | wc -l)
if [ "$DEXN" -eq 0 ]; then echo "  !! R8 未产出 dex"; tail -40 "$OUT/r8.log"; exit 1; fi
echo "  dex: $DEXN 个；mapping: $(wc -l < "$BUILD/mapping-2.0.txt" 2>/dev/null || echo 0) 行"
echo "  [R8 摘要]（完整日志: build/r8.log / 摘要: build/r8_digest.txt）"
python3 - "$OUT/r8.log" "$BUILD/r8_digest.txt" <<'PYD'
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

echo "=== [9/9] 重打包 + 签名 ==="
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
  --ks "$KS" --ks-pass pass:123456 --key-pass pass:123456 --ks-key-alias pan \
  --out "$APK/final.apk" "$APK/aligned.apk"
echo "  签名 OK"

APKNAME="123pan-mobile-2.0.apk"
OUT_REAL="$REAL_PROJ/build"
mkdir -p "$OUT_REAL"
cp "$APK/final.apk" "$OUT_REAL/$APKNAME"
cp "$BUILD/mapping-2.0.txt" "$OUT_REAL/mapping-2.0.txt" 2>/dev/null || true

echo
echo "=== 校验 ==="
RC=0
python3 - "$OUT_REAL/$APKNAME" "$BUILD/mapping-2.0.txt" <<'PYV' || RC=$?
import sys, zipfile, re, hashlib
apk, mapf = sys.argv[1], sys.argv[2]
z = zipfile.ZipFile(apk)
dex = [i.filename for i in z.infolist() if i.filename.endswith('.dex')]
so  = [i.filename for i in z.infolist() if i.filename.endswith('.so')]
if not dex: raise SystemExit('!! APK 内无 dex')
blob = b''.join(z.read(d) for d in dex)
def has(s): return s.encode() in blob
checks = [
    ('已混淆(应消失) com/pan/mobile/ui/FileAdapter', not has('com/pan/mobile/ui/FileAdapter')),
    ('JNI 类保留     com/pan/mobile/net/BaiduPan', has('com/pan/mobile/net/BaiduPan')),
    ('JNI 桥保留     bridgeHttp',                  has('bridgeHttp')),
    ('组件保留       com/pan/mobile/MainActivity', has('com/pan/mobile/MainActivity')),
]
ok = True
for name, cond in checks:
    print('  %s  %s' % ('PASS' if cond else 'FAIL', name))
    ok = ok and cond
app_renamed = 0
lib_renamed = 0
libpfx = ('androidx.', 'android.support.', 'com.google.', 'kotlin', 'org.jetbrains',
          'org.intellij', 'jxl.', 'com.example.', '_COROUTINE')
try:
    for line in open(mapf, encoding='utf-8'):
        m = re.match(r'^(\S+) -> (\S+):$', line.strip())
        if not m or m.group(1) == m.group(2):
            continue
        if '$$ExternalSynthetic' in m.group(1):
            continue  # R8 脱糖合成类，不属于任何库，改名无害
        if m.group(1).startswith(libpfx):
            lib_renamed += 1
        elif m.group(1).startswith('com.pan.mobile.'):
            app_renamed += 1
except FileNotFoundError:
    print('  !! 无 mapping 文件')
    ok = False
print('  %s  第三方库被改名数(应为0): %d' % ('PASS' if lib_renamed == 0 else 'FAIL', lib_renamed))
print('  %s  我方被改名类数(应>0):   %d' % ('PASS' if app_renamed > 0 else 'FAIL', app_renamed))
ok = ok and lib_renamed == 0 and app_renamed > 0
print('  dex=%s  so=%d' % (dex, len(so)))
h = hashlib.sha256(open(apk, 'rb').read()).hexdigest()
print('  sha256: %s' % h)
sys.exit(0 if ok else 1)
PYV

if [ "$RC" -ne 0 ]; then
    echo "  !! 校验有失败项，请检查上方输出与 $BUILD/mapping-2.0.txt"
fi

echo
echo "=== 完成 ==="
echo "  APK: $OUT_REAL/$APKNAME"
ls -l "$OUT_REAL/$APKNAME"
exit $RC
