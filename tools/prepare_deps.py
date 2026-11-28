#!/usr/bin/env python3
"""下载并展开所有 androidx 依赖到 native/build/deps/{jars,res}"""
import os, sys, zipfile, shutil, time, urllib.request, urllib.error
sys.path.insert(0, '/data/user/0/cn.chengnm.mobicode/files/deps')
import resolver as R

NATIVE = '/data/user/0/cn.chengnm.mobicode/files/native'
DEPS   = NATIVE + '/build/deps'
JARS   = DEPS + '/jars'
RES    = DEPS + '/res'
os.makedirs(JARS, exist_ok=True); os.makedirs(RES, exist_ok=True)
CACHE  = R.CACHE

ROOTS = [
    ('androidx.appcompat','appcompat','1.6.1'),
    ('androidx.core','core','1.12.0'),
    ('androidx.recyclerview','recyclerview','1.3.2'),
    ('androidx.fragment','fragment','1.6.2'),
    ('androidx.swiperefreshlayout','swiperefreshlayout','1.1.0'),
    ('androidx.viewpager2','viewpager2','1.0.0'),
    ('androidx.constraintlayout','constraintlayout','2.1.4'),
]
SKIP = {
    'org.jetbrains.kotlin:kotlin-stdlib', 'org.jetbrains:annotations',
    'org.slf4j:slf4j-api', 'com.google.guava:listenablefuture',
    'org.jetbrains.kotlinx:kotlinx-coroutines-android',
    'org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm',
    'androidx.profileinstaller:profileinstaller',
    'androidx.resourceinspection:resourceinspection-annotation',
    'androidx.emoji2:emoji2', 'androidx.emoji2:emoji2-views-helper',
    'androidx.tracing:tracing', 'androidx.startup:startup-runtime',
    'androidx.customview:customview-poolingcontainer',
    'androidx.concurrent:concurrent-futures',
}

def dl_with_retry(g, a, v, ext, dest, tries=6):
    """带重试与退避的下载"""
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        return True
    rel = R._rel(g, a, v, ext)
    for i in range(tries):
        for base in (R.GOOGLE, R.CENTRAL):
            try:
                urllib.request.urlretrieve(base + rel, dest)
                if os.path.getsize(dest) > 0:
                    time.sleep(0.35)          # 关键：放慢，避免被 reset
                    return True
            except urllib.error.HTTPError:
                continue                      # 404 → 试下一个仓库
            except Exception:
                time.sleep(1.2 * (i + 1))     # 网络错 → 退避
    return False

def main():
    print("=== 解析依赖 ===", flush=True)
    r = R.resolve(ROOTS)
    print("   共 %d 个" % len(r), flush=True)
    jars, pkgs, failed = [], set(), []
    nres = 0
    for key in sorted(r):
        g, a = key.split(':')
        v = r[key]['version']; pkg = r[key]['packaging']
        if key in SKIP:
            print("   skip %-46s" % key, flush=True); continue
        if g.startswith('androidx'): pkgs.add(g)
        ext = 'aar' if pkg == 'aar' else 'jar'
        tmp = os.path.join(CACHE, '%s-%s.dl.%s' % (a, v, ext))
        ok = dl_with_retry(g, a, v, ext, tmp)
        if not ok:
            print("   %-48s ✗" % ('%s:%s' % (key, v)), flush=True)
            failed.append(key); continue
        try:
            if pkg == 'aar':
                with zipfile.ZipFile(tmp) as z:
                    names = z.namelist()
                    if 'classes.jar' in names:
                        z.extract('classes.jar', DEPS + '/tmp')
                        dst = os.path.join(JARS, '%s.jar' % a)
                        shutil.move(DEPS + '/tmp/classes.jar', dst); jars.append(dst)
                    for n in names:
                        if not n.startswith('res/') or n.endswith('/'): continue
                        rel = n[4:]; d, base = os.path.split(rel)
                        if d.split('-')[0] == 'values': base = '%s_%s' % (a, base)
                        tgt = os.path.join(RES, d, base)
                        os.makedirs(os.path.dirname(tgt), exist_ok=True)
                        with open(tgt,'wb') as f: f.write(z.read(n))
                        nres += 1
            else:
                shutil.copy(tmp, os.path.join(JARS, '%s.jar' % a)); jars.append(os.path.join(JARS,'%s.jar'%a))
            print("   %-48s ✓" % ('%s:%s' % (key, v)), flush=True)
        except Exception as e:
            print("   %-48s ✗ %s" % (key, str(e)[:30]), flush=True); failed.append(key)
    shutil.rmtree(DEPS + '/tmp', ignore_errors=True)
    open(DEPS + '/libs.txt','w').write('\n'.join(jars))
    extra = ':'.join(sorted(pkgs))
    open(DEPS + '/rpackages.txt','w').write(extra)
    print("\n=== 结果 ===", flush=True)
    print("  jars: %d   res: %d   rpkgs: %d" % (len(jars), nres, len(pkgs)), flush=True)
    if failed: print("  失败: %s" % ', '.join(failed), flush=True)

if __name__ == '__main__': main()
