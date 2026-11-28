#!/usr/bin/env python3
"""补 coroutines：国内镜像（阿里云）+ 多源重试。"""
import os, time, urllib.request, urllib.error, shutil, zipfile, glob

DEPS = '/data/user/0/cn.chengnm.mobicode/files/panproj/deps'
JARS = DEPS + '/jars'
RES = DEPS + '/res'
CACHE = DEPS + '/cache'
LOG = DEPS + '/cache/add2.log'

MIRRORS = [
    'https://maven.aliyun.com/repository/public/',
    'https://maven.aliyun.com/repository/central/',
    'https://mirrors.cloud.tencent.com/nexus/repository/maven-public/',
    'https://repo.huaweicloud.com/repository/maven/',
    'https://repo1.maven.org/maven2/',
]

WANT = [
    ('org.jetbrains.kotlinx', 'kotlinx-coroutines-android', '1.7.3', 'aar', 'kotlinx-coroutines-android.jar'),
    ('org.jetbrains.kotlinx', 'kotlinx-coroutines-core-jvm', '1.7.3', 'jar', 'kotlinx-coroutines-core.jar'),
]


def log(s):
    print(s, flush=True)
    with open(LOG, 'a') as f:
        f.write(s + '\n')


def fetch(g, a, v, ext, tries=3):
    rel = '%s/%s/%s/%s-%s.%s' % (g.replace('.', '/'), a, v, a, v, ext)
    dest = os.path.join(CACHE, '%s-%s.%s' % (a, v, ext))
    if os.path.exists(dest) and os.path.getsize(dest) > 2000:
        return dest
    for i in range(tries):
        for base in MIRRORS:
            part = dest + '.part'
            try:
                req = urllib.request.Request(base + rel, headers={'User-Agent': 'curl/8'})
                with urllib.request.urlopen(req, timeout=25) as r, open(part, 'wb') as f:
                    shutil.copyfileobj(r, f)
                if os.path.getsize(part) > 2000:
                    shutil.move(part, dest)
                    log('  got %s from %s (%d B)' % (a, base.split('/')[2], os.path.getsize(dest)))
                    return dest
            except urllib.error.HTTPError as e:
                log('  %s -> %s %s' % (a, base.split('/')[2], e.code))
                continue
            except Exception as e:
                log('  %s -> %s %s' % (a, base.split('/')[2], str(e)[:50]))
                time.sleep(0.8)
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


ok = True
for g, a, v, pkg, out in WANT:
    if os.path.exists(os.path.join(JARS, out)):
        log('  skip existing ' + out)
        continue
    f = fetch(g, a, v, pkg)
    if not f:
        log('  FAIL %s:%s' % (a, v))
        ok = False
        continue
    if pkg == 'aar':
        n = unpack(f, a, out)
        log('  OK %s:%s res=%d -> %s' % (a, v, n, out))
    else:
        shutil.copy(f, os.path.join(JARS, out))
        log('  OK %s:%s -> %s' % (a, v, out))

for name in ('constraintlayout.jar',):
    p = os.path.join(JARS, name)
    if os.path.exists(p):
        os.remove(p)
        log('  remove ' + name)

rp = DEPS + '/rpackages.txt'
pkgs = set(x for x in open(rp).read().strip().split(':') if x)
pkgs |= {'androidx.core', 'androidx.concurrent', 'androidx.tracing',
         'androidx.viewpager', 'androidx.emoji2'}
pkgs = set(x for x in pkgs if not x.startswith('androidx.constraintlayout'))
open(rp, 'w').write(':'.join(sorted(pkgs)))
for f in glob.glob(RES + '/**/constraintlayout_values*.xml', recursive=True):
    os.remove(f)

libs = sorted(glob.glob(JARS + '/*.jar'))
open(DEPS + '/libs.txt', 'w').write('\n'.join(libs) + '\n')
log('%s libs=%d rpkgs=%d' % ('DONE' if ok else 'PARTIAL', len(libs), len(pkgs)))
