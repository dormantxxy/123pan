#!/usr/bin/env python3
"""安装 kotlinx-coroutines-android：
  - classes -> deps/jars/kotlinx-coroutines-android.jar
  - META-INF/services/** -> deps/services/**（build.sh 打包时塞进 APK，
    否则 ServiceLoader 找不到 MainDispatcherFactory，Dispatchers.Main 会抛异常）
"""
import os, glob, shutil, zipfile

DEPS = '/data/user/0/cn.chengnm.mobicode/files/panproj/deps'
JARS = DEPS + '/jars'
SVC = DEPS + '/services'
CACHE = DEPS + '/cache'

src = os.path.join(CACHE, 'kotlinx-coroutines-android-1.6.4.jar')
if not os.path.exists(src):
    raise SystemExit('先下载 kotlinx-coroutines-android-1.6.4.jar 到 cache')

shutil.copy(src, os.path.join(JARS, 'kotlinx-coroutines-android.jar'))
print('jar ->', os.path.getsize(os.path.join(JARS, 'kotlinx-coroutines-android.jar')))

n = 0
with zipfile.ZipFile(src) as z:
    for name in z.namelist():
        if not name.startswith('META-INF/services/') or name.endswith('/'):
            continue
        tgt = os.path.join(SVC, name)
        os.makedirs(os.path.dirname(tgt), exist_ok=True)
        with open(tgt, 'wb') as f:
            f.write(z.read(name))
        n += 1
        print('svc ->', name)
print('services:', n)

libs = sorted(glob.glob(JARS + '/*.jar'))
open(DEPS + '/libs.txt', 'w').write('\n'.join(libs) + '\n')
print('libs=%d' % len(libs))
