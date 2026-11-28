#!/usr/bin/env python3
"""把 liquidglass AAR 解包进 deps 目录（jars / res / jni）"""
import os, zipfile, shutil
AAR='/data/user/0/cn.chengnm.mobicode/files/native/libs/liquidglass-2.0.11.aar'
D='/data/user/0/cn.chengnm.mobicode/files/native/build/deps'
JARS=D+'/jars'; RES=D+'/res'; JNI=D+'/jni'
for p in (JARS, RES, JNI): os.makedirs(p, exist_ok=True)

with zipfile.ZipFile(AAR) as z:
    names=z.namelist()
    # 1) classes.jar
    if 'classes.jar' in names:
        z.extract('classes.jar', D+'/.t')
        shutil.move(D+'/.t/classes.jar', JARS+'/liquidglass.jar')
        print("  ✓ classes.jar -> jars/liquidglass.jar")
    # 2) res/  (values 加前缀避免覆盖)
    n=0
    for f in names:
        if not f.startswith('res/') or f.endswith('/'): continue
        rel=f[4:]; d,b=os.path.split(rel)
        if d.split('-')[0]=='values': b='liquidglass_'+b
        t=os.path.join(RES,d,b); os.makedirs(os.path.dirname(t),exist_ok=True)
        with open(t,'wb') as fp: fp.write(z.read(f))
        n+=1
    print("  ✓ res: %d 个文件" % n)
    # 3) jni/*.so
    m=0
    for f in names:
        if not f.startswith('jni/') or f.endswith('/'): continue
        t=os.path.join(JNI, f[4:]); os.makedirs(os.path.dirname(t),exist_ok=True)
        with open(t,'wb') as fp: fp.write(z.read(f))
        m+=1
    print("  ✓ jni: %d 个 .so" % m)
shutil.rmtree(D+'/.t', ignore_errors=True)

# 4) 更新 libs.txt（绝对路径）
import glob
libs=sorted(glob.glob(JARS+'/*.jar'))
open(D+'/libs.txt','w').write('\n'.join(libs)+'\n')
print("  ✓ libs.txt 更新: %d 个 jar" % len(libs))

# 5) 把 liquidglass 的包名加进 rpackages
rp=D+'/rpackages.txt'
pkgs=set(x for x in open(rp).read().strip().split(':') if x)
pkgs.add('com.example.liquidglass')
open(rp,'w').write(':'.join(sorted(pkgs)))
print("  ✓ rpackages: %d 个包" % len(pkgs))
