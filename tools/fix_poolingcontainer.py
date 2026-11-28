#!/usr/bin/env python3
"""补依赖：androidx.customview:customview-poolingcontainer
RecyclerView 1.3.2 的构造函数会引用 PoolingContainer，缺失会
NoClassDefFoundError → 文件页一进去就闪退。
"""
import os, glob, zipfile, urllib.request

DEPS = '/data/user/0/cn.chengnm.mobicode/files/panproj/deps'
JARS = DEPS + '/jars'
RES = DEPS + '/res'
CACHE = DEPS + '/cache'
os.makedirs(CACHE, exist_ok=True)

REL = 'androidx/customview/customview-poolingcontainer/1.0.0/customview-poolingcontainer-1.0.0.aar'
tmp = os.path.join(CACHE, 'poolingcontainer-1.0.0.aar')
if not os.path.exists(tmp) or os.path.getsize(tmp) == 0:
    urllib.request.urlretrieve('https://dl.google.com/dl/android/maven2/' + REL, tmp)
print('aar bytes:', os.path.getsize(tmp))

with zipfile.ZipFile(tmp) as z:
    names = z.namelist()
    print('entries:', names)
    if 'classes.jar' in names:
        dst = os.path.join(JARS, 'poolingcontainer.jar')
        with open(dst, 'wb') as f:
            f.write(z.read('classes.jar'))
        print('jar ->', dst, os.path.getsize(dst))
    n = 0
    for f in names:
        if not f.startswith('res/') or f.endswith('/'):
            continue
        rel = f[4:]
        d, base = os.path.split(rel)
        if d.split('-')[0] == 'values':
            base = 'poolingcontainer_' + base
        tgt = os.path.join(RES, d, base)
        os.makedirs(os.path.dirname(tgt), exist_ok=True)
        with open(tgt, 'wb') as fp:
            fp.write(z.read(f))
        n += 1
    print('res copied:', n)
    if n > 0 or True:
        rp = DEPS + '/rpackages.txt'
        pkgs = set(x for x in open(rp).read().strip().split(':') if x)
        pkgs.add('androidx.customview.poolingcontainer')
        open(rp, 'w').write(':'.join(sorted(pkgs)))
        print('rpackages:', len(pkgs))

libs = sorted(glob.glob(JARS + '/*.jar'))
open(DEPS + '/libs.txt', 'w').write('\n'.join(libs) + '\n')
print('libs.txt:', len(libs), 'jars')
