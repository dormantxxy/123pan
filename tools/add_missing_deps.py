#!/usr/bin/env python3
"""补齐被 resolver 的 -ktx / SKIP 规则丢掉的必需依赖，并去掉用不到的 constraintlayout。

缺失清单（tools/scan_missing.py 扫出来的）：
  core-ktx            -> androidx.core.view.ViewGroupKt / ViewKt / os.BundleKt
  concurrent-futures  -> androidx.concurrent.futures.ResolvableFuture
  tracing             -> androidx.tracing.Trace（ComponentActivity 用到）
  viewpager           -> androidx.viewpager.widget.PagerAdapter（fragment 引用）
  coroutines-android / -core-jvm -> kotlinx.coroutines.*（lifecycle / activity 引用）
  emoji2              -> androidx.emoji2.text.EmojiCompat（appcompat 引用）
"""
import os, glob, shutil, time, urllib.request, urllib.error, zipfile

DEPS = '/data/user/0/cn.chengnm.mobicode/files/panproj/deps'
JARS = DEPS + '/jars'
RES = DEPS + '/res'
CACHE = DEPS + '/cache'
os.makedirs(CACHE, exist_ok=True)
os.makedirs(JARS, exist_ok=True)

GOOGLE = 'https://dl.google.com/dl/android/maven2/'
CENTRAL = 'https://repo1.maven.org/maven2/'

# (group, artifact, version, packaging, 输出 jar 名)
WANT = [
    ('androidx.core', 'core-ktx', '1.12.0', 'aar', 'core-ktx.jar'),
    ('androidx.concurrent', 'concurrent-futures', '1.1.0', 'jar', 'concurrent-futures.jar'),
    ('androidx.tracing', 'tracing', '1.0.0', 'aar', 'tracing.jar'),
    ('androidx.viewpager', 'viewpager', '1.0.0', 'aar', 'viewpager.jar'),
    ('androidx.emoji2', 'emoji2', '1.4.0', 'aar', 'emoji2.jar'),
    ('androidx.emoji2', 'emoji2-views-helper', '1.4.0', 'aar', 'emoji2-views-helper.jar'),
    ('org.jetbrains.kotlinx', 'kotlinx-coroutines-android', '1.7.3', 'aar', 'kotlinx-coroutines-android.jar'),
    ('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.7.3', 'jar', 'kotlinx-coroutines-core.jar'),
]


def rel_path(g, a, v, ext):
    return '%s/%s/%s/%s-%s.%s' % (g.replace('.', '/'), a, v, a, v, ext)


def fetch(g, a, v, ext, tries=4):
    rel = rel_path(g, a, v, ext)
    dest = os.path.join(CACHE, '%s-%s.%s' % (a, v, ext))
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        return dest
    for i in range(tries):
        for base in (GOOGLE, CENTRAL):
            try:
                urllib.request.urlretrieve(base + rel, dest)
                if os.path.getsize(dest) > 0:
                    time.sleep(0.3)
                    return dest
            except urllib.error.HTTPError:
                continue
            except Exception:
                time.sleep(1.0 * (i + 1))
    return None


def unpack(aar, artifact, out_jar):
    """解包 AAR：classes.jar -> jars/xxx.jar，res/** -> deps/res（values 加前缀）"""
    nres = 0
    with zipfile.ZipFile(aar) as z:
        names = z.namelist()
        if 'classes.jar' in names:
            tmp = os.path.join(DEPS, '.t')
            os.makedirs(tmp, exist_ok=True)
            z.extract('classes.jar', tmp)
            shutil.move(os.path.join(tmp, 'classes.jar'), os.path.join(JARS, out_jar))
        for f in names:
            if not f.startswith('res/') or f.endswith('/'):
                continue
            rel = f[4:]
            d, base = os.path.split(rel)
            if d.split('-')[0] == 'values':
                base = '%s_%s' % (artifact, base)
            tgt = os.path.join(RES, d, base)
            os.makedirs(os.path.dirname(tgt), exist_ok=True)
            with open(tgt, 'wb') as fp:
                fp.write(z.read(f))
            nres += 1
    return nres


pkgs = set()
for g, a, v, pkg, out in WANT:
    f = fetch(g, a, v, 'aar' if pkg == 'aar' else 'jar')
    if not f:
        print('  ✗ %s:%s:%s' % (g, a, v))
        continue
    if pkg == 'aar':
        n = unpack(f, a, out)
        print('  ✓ %s:%s:%s  res=%d -> %s' % (g, a, v, n, out))
    else:
        shutil.copy(f, os.path.join(JARS, out))
        print('  ✓ %s:%s:%s -> %s' % (g, a, v, out))
    if g.startswith('androidx'):
        pkgs.add(g)

# ---- 去掉用不到的 constraintlayout（全是程序化 View，不用它） ----
for name in ('constraintlayout.jar',):
    p = os.path.join(JARS, name)
    if os.path.exists(p):
        os.remove(p)
        print('  - 删除', name)
rp = DEPS + '/rpackages.txt'
old = set(x for x in open(rp).read().strip().split(':') if x)
old |= pkgs
old = set(x for x in old if not x.startswith('androidx.constraintlayout'))
open(rp, 'w').write(':'.join(sorted(old)))
print('  rpackages:', len(old))

# 删掉 constraintlayout 的 res（已不再需要）
for f in glob.glob(RES + '/**/constraintlayout_values*.xml', recursive=True):
    os.remove(f)
    print('  - 删除 res', os.path.basename(f))

libs = sorted(glob.glob(JARS + '/*.jar'))
open(DEPS + '/libs.txt', 'w').write('\n'.join(libs) + '\n')
print('\nlibs.txt: %d jars' % len(libs))
for x in libs:
    print('   ', os.path.basename(x))
