#!/system/bin/sh
# ============================================================
# PanNative 快速调试打包（增量）
#   · 只编译上次之后改过的 .kt/.java
#   · 依赖 dex 只打一次，后续复用
#   · 资源/Manifest 未变化时复用上次 aapt2 的 base.apk
# 用法： sh build_fast.sh
# 产物： build/123pan-mobile-fast.apk
# ============================================================
set -e

FILES=/data/user/0/cn.chengnm.mobicode/files
REAL_PROJ="/storage/emulated/0/MobiCode Studio/Projects/PanNative"
PROJ=/data/user/0/cn.chengnm.mobicode/files/panproj
if [ ! -L "$PROJ" ]; then
    python3 -c "import os; os.path.islink('$PROJ') or os.symlink('$REAL_PROJ', '$PROJ')" 2>/dev/null || true
fi
SRC=$PROJ/app/src/main
MAIN_JAVA=$SRC/java
DEPS=$PROJ/deps
BUILD=$PROJ/build
FAST=$BUILD/fast
OBJ=$FAST/obj
RCLASS=$FAST/rclass
BASE=$FAST/base.apk
STAMP=$FAST/stamp

JDKBIN=$FILES/extensions/mobicode.tool.apktool/3.0.3/payload/lib/jvm/java-21-openjdk/bin
GL=$FILES/environment/home/gradle/gradle-8.13/lib
BT=$FILES/sdk/build-tools/34.0.0
AJ=$FILES/sdk/platforms/android-34/android.jar
R8JAR=$FILES/r8.jar
KS=$FILES/pan.keystore

JARS=$(cat "$DEPS/libs.txt" | tr '\n' ':')
GLJARS=$(ls "$GL"/*.jar | tr '\n' ':')
KTS=$GL/kotlin-stdlib-2.0.21.jar

mkdir -p "$FAST"

need_full() {
    if [ ! -f "$BASE" ] || [ ! -d "$OBJ" ] || [ ! -d "$RCLASS" ]; then
        return 0
    fi
    if [ -n "$(find "$SRC/res" "$SRC/AndroidManifest.xml" -newer "$STAMP" 2>/dev/null | head -1)" ]; then
        return 0
    fi
    return 1
}

if need_full; then
    echo "=== 首次/资源变化：先跑完整 build.sh ==="
    sh "$PROJ/build.sh"
    rm -rf "$FAST"
    mkdir -p "$FAST"
    cp "$BUILD/w/base.apk" "$BASE"
    cp -r "$BUILD/w/obj" "$OBJ"
    cp -r "$BUILD/w/rclass" "$RCLASS"
    touch "$STAMP"
fi

# 依赖 dex 只生成一次
if [ ! -f "$FAST/depsdex/classes.dex" ]; then
    echo "=== 预编译依赖 dex（仅第一次） ==="
    rm -rf "$FAST/depsdex"; mkdir -p "$FAST/depsdex"
    "$JDKBIN/java" -Xmx2048m -cp "$R8JAR" com.android.tools.r8.D8 \
        --lib "$AJ" --min-api 24 --output "$FAST/depsdex" "$DEPS"/jars/*.jar >/dev/null 2>&1
    echo "  依赖 dex 完成"
fi

# 增量 Kotlin
KT_LIST=$FAST/changed_kt.txt
find "$MAIN_JAVA" -name '*.kt' -newer "$STAMP" > "$KT_LIST"
if [ -s "$KT_LIST" ]; then
    echo "=== 增量 kotlinc（$(wc -l < "$KT_LIST") 个文件） ==="
    "$JDKBIN/java" -Xmx1536m -cp "$GLJARS" \
        org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
        -no-stdlib -nowarn \
        -classpath "$AJ:$JARS:$KTS:$RCLASS:$OBJ" \
        -jvm-target 11 -d "$OBJ" @"$KT_LIST" > "$FAST/kotlinc.log" 2>&1 || true
    grep -vE '^warning:|^WARNING|jansi' "$FAST/kotlinc.log" | head -40
    if grep -qE ': error:' "$FAST/kotlinc.log"; then
        echo "  !! 增量编译失败，请看 $FAST/kotlinc.log（可改用完整 build.sh）"
        exit 1
    fi
fi

# 增量 Java（如果有）
J_LIST=$FAST/changed_java.txt
find "$MAIN_JAVA" -name '*.java' -newer "$STAMP" > "$J_LIST"
if [ -s "$J_LIST" ]; then
    echo "=== 增量 javac（$(wc -l < "$J_LIST") 个文件） ==="
    "$JDKBIN/javac" --release 8 -nowarn -cp "$AJ:$JARS:$KTS:$OBJ" -d "$OBJ" @"$J_LIST" 2>&1 | head -30
fi

# app dex
echo "=== d8 app classes ==="
rm -rf "$FAST/appdex"; mkdir -p "$FAST/appdex"
"$JDKBIN/java" -Xmx2048m -cp "$R8JAR" com.android.tools.r8.D8 \
    --lib "$AJ" --classpath "$JARS" --min-api 24 --output "$FAST/appdex" \
    $(find "$OBJ" -name '*.class') >/dev/null 2>&1

# 重打包（base.apk + app dex + deps dex + jni/services）
echo "=== repack ==="
rm -f "$FAST/unaligned.apk" "$FAST/aligned.apk" "$FAST/final.apk"
python3 - "$FAST" <<'PYEOF'
import sys, os, zipfile, glob
FAST = sys.argv[1]
out = os.path.join(FAST, 'unaligned.apk')
src = os.path.join(FAST, 'base.apk')
with zipfile.ZipFile(src) as zin, zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as zout:
    for item in zin.infolist():
        data = zin.read(item.filename)
        info = zipfile.ZipInfo(item.filename, item.date_time)
        info.external_attr = item.external_attr
        info.compress_type = zipfile.ZIP_STORED if item.filename == 'resources.arsc' else zipfile.ZIP_DEFLATED
        zout.writestr(info, data)
    n = 0
    for d in sorted(glob.glob(os.path.join(FAST, 'appdex', '*.dex'))):
        zout.write(d, 'classes.dex' if n == 0 else 'classes%d.dex' % (n + 1)); n += 1
    for d in sorted(glob.glob(os.path.join(FAST, 'depsdex', '*.dex'))):
        zout.write(d, 'classes%d.dex' % (n + 1)); n += 1
    # jni / services from deps
    root = os.path.join(os.path.dirname(FAST), '..', 'deps')
    jroot = os.path.join(os.path.dirname(FAST), 'deps', 'jni')
    # actual deps path is $BUILD/../deps
    deps = os.path.abspath(os.path.join(FAST, '..', '..', 'deps'))
    for sub, prefix in (('jni', 'lib/'), ('services', '')):
        base = os.path.join(deps, sub)
        if os.path.isdir(base):
            for dp, _, fs in os.walk(base):
                for f in fs:
                    full = os.path.join(dp, f)
                    rel = prefix + os.path.relpath(full, base).replace(os.sep, '/')
                    zout.write(full, rel)
print('repacked dex=%d' % n)
PYEOF
"$BT/zipalign" -f 4 "$FAST/unaligned.apk" "$FAST/aligned.apk"
"$JDKBIN/java" -jar "$BT/lib/apksigner.jar" sign \
    --ks "$KS" --ks-pass pass:123456 --key-pass pass:123456 --ks-key-alias pan \
    --out "$FAST/final.apk" "$FAST/aligned.apk" >/dev/null
cp "$FAST/final.apk" "$BUILD/123pan-mobile-fast.apk"
touch "$STAMP"
echo "=== 完成 ==="
ls -l "$BUILD/123pan-mobile-fast.apk"
