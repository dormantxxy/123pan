#!/usr/bin/env python3
"""探测镜像 + 重试下载 kotlinx-coroutines（1.6.4，与 Gradle 自带 core 同版本）"""
import os, time, urllib.request, urllib.error, shutil, zipfile, glob, sys

DEPS = '/data/user/0/cn.chengnm.mobicode/files/panproj/deps'
JARS = DEPS + '/jars'
RES = DEPS + '/res'
CACHE = DEPS + '/cache'

PROBE = [
    ('aliyun-public', 'https://maven.aliyun.com/repository/public/'),
    ('aliyun-central', 'https://maven.aliyun.com/repository/central/'),
    ('aliyun-google', 'https://maven.aliyun.com/repository/google/'),
    ('tencent', 'https://mirrors.cloud.tencent.com/nexus/repository/maven-public/'),
    ('huawei', 'https://repo.huaweicloud.com/repository/maven/'),
    ('central', 'https://repo1.maven.org/maven2/'),
    ('google', 'https://dl.google.com/dl/android/maven2/'),
]

# 验证目标：androidx.core:core:1.12.0 的 pom（所有源都该有）
TEST = 'androidx/core/core/1.12.0/core-1.12.0.pom'

print('=== 镜像探测 ===', flush=True)
good = []
for name, base in PROBE:
    try:
        req = urllib.request.Request(base + TEST, headers={'User-Agent': 'Mozilla/5.0'})
        with urllib.request.urlopen(req, timeout=12) as r:
            n = len(r.read())
        print('  %-16s OK  %d B' % (name, n), flush=True)
        good.append((name, base))
    except urllib.error.HTTPError as e:
        print('  %-16s HTTP %s' % (name, e.code), flush=True)
    except Exception as e:
        print('  %-16s ERR %s' % (name, str(e)[:40]), flush=True)

print('\n=== 下载 coroutines ===', flush=True)
VER = '1.6.4'
WANT = [
    ('kotlinx-coroutines-android', VER, 'aar', 'kotlinx-coroutines-android.jar'),
    ('kotlinx-coroutines-core-jvm', VER, 'jar', 'kotlinx-coroutines-core.jar'),
]
DEADLINE = time.time() + float(sys.argv[1] if len(sys.argv) > 1 else 45)


def fetch(a, v, ext):
    rel = 'org/jetbrains/kotlinx/%s/%s/%s-%s.%s' % (a, v, a, v, ext)
    dest = os.path.join(CACHE, '%s-%s.%s' % (a, v, ext))
    if os.path.exists(dest) and os.path.getsize(dest) > 2000:
        return dest
    for name, base in good:
        if time.time() > DEADLINE:
            return None
        for attempt in range(3):
            if time.time() > DEADLINE:
                return None
            part = dest + '.part'
            try:
                req = urllib.request.Request(base + rel, headers={'User-Agent': 'Mozilla/5.0'})
                with urllib.request.urlopen(req, timeout=20) as r, open(part, 'wb') as f:
                    shutil.copyfileobj(r, f)
                if os.path.getsize(part) > 2000:
                    shutil.move(part, dest)
                    print('  OK %s <- %s (%d B)' % (a, name, os.path.getsize(dest)), flush=True)
                    return dest
            except urllib.error.HTTPError as e:
                print('  %s %s: HTTP %s' % (a, name, e.code), flush=True)
                break
            except Exception as e:
                print('  %s %s: %s' % (a, name, str(e)[:40]), flush=True)
                time.sleep(1.5)
    return None


def unpack(aar, artifact, out_jar):
    with zipfile.ZipFile(aar) as z:
        names = z.namelist()
        if 'classes.jar' in names:
            tmp = os.path.join(DEPS, '.t')
            os.makedirs(tmp, exist_ok=True)
            z.extract('classes.jar', tmp)
            shutil.move(os.path.join(tmp, 'classes.jar'), os.path.join(JARS, out_jar))
        n = 0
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
            n += 1
    return n


for a, v, pkg, out in WANT:
    if os.path.exists(os.path.join(JARS, out)):
        print('  skip ' + out, flush=True)
        continue
    f = fetch(a, v, pkg)
    if not f:
        print('  FAIL ' + a, flush=True)
        continue
    if pkg == 'aar':
        n = unpack(f, a, out)
        print('  -> %s (res=%d)' % (out, n), flush=True)
    else:
        shutil.copy(f, os.path.join(JARS, out))
        print('  -> ' + out, flush=True)

rp = DEPS + '/rpackages.txt'
pkgs = set(x for x in open(rp).read().strip().split(':') if x)
pkgs |= {'androidx.core', 'androidx.concurrent', 'androidx.tracing',
         'androidx.viewpager', 'androidx.emoji2'}
pkgs = set(x for x in pkgs if not x.startswith('androidx.constraintlayout'))
open(rp, 'w').write(':'.join(sorted(pkgs)))
for f in glob.glob(RES + '/**/constraintlayout_values*.xml', recursive=True):
    os.remove(f)
cl = os.path.join(JARS, 'constraintlayout.jar')
if os.path.exists(cl):
    os.remove(cl)

libs = sorted(glob.glob(JARS + '/*.jar'))
open(DEPS + '/libs.txt', 'w').write('\n'.join(libs) + '\n')
print('\nlibs=%d rpkgs=%d' % (len(libs), len(pkgs)), flush=True)
