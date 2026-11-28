#!/usr/bin/env python3
import os, sys, zipfile, shutil, time, socket, urllib.request, urllib.error
socket.setdefaulttimeout(25)

GOOGLE='https://dl.google.com/dl/android/maven2/'
CENTRAL='https://repo1.maven.org/maven2/'
CACHE='/data/user/0/cn.chengnm.mobicode/files/deps/cache'
D='/data/user/0/cn.chengnm.mobicode/files/native/build/deps'
JARS=D+'/jars'; RES=D+'/res'
for p in (CACHE,JARS,RES): os.makedirs(p,exist_ok=True)

ITEMS=[
 ('androidx.appcompat','appcompat','1.6.1','aar'),
 ('androidx.appcompat','appcompat-resources','1.6.1','aar'),
 ('androidx.core','core','1.12.0','aar'),
 ('androidx.recyclerview','recyclerview','1.3.2','aar'),
 ('androidx.fragment','fragment','1.6.2','aar'),
 ('androidx.swiperefreshlayout','swiperefreshlayout','1.1.0','aar'),
 ('androidx.viewpager2','viewpager2','1.0.0','aar'),
 ('androidx.constraintlayout','constraintlayout','2.1.4','aar'),
 ('androidx.activity','activity','1.7.2','aar'),
 ('androidx.loader','loader','1.0.0','aar'),
 ('androidx.customview','customview','1.1.0','aar'),
 ('androidx.drawerlayout','drawerlayout','1.2.0','aar'),
 ('androidx.cursoradapter','cursoradapter','1.0.0','aar'),
 ('androidx.interpolator','interpolator','1.0.0','aar'),
 ('androidx.vectordrawable','vectordrawable','1.1.0','aar'),
 ('androidx.vectordrawable','vectordrawable-animated','1.1.0','aar'),
 ('androidx.versionedparcelable','versionedparcelable','1.1.1','aar'),
 ('androidx.savedstate','savedstate','1.2.1','aar'),
 ('androidx.lifecycle','lifecycle-runtime','2.6.2','aar'),
 ('androidx.lifecycle','lifecycle-viewmodel','2.6.2','aar'),
 ('androidx.lifecycle','lifecycle-viewmodel-savedstate','2.6.2','aar'),
 ('androidx.lifecycle','lifecycle-livedata-core','2.6.2','aar'),
 ('androidx.lifecycle','lifecycle-common','2.6.2','jar'),
 ('androidx.annotation','annotation-jvm','1.7.1','jar'),
 ('androidx.collection','collection','1.2.0','jar'),
 ('androidx.arch.core','core-common','2.2.0','jar'),
 ('androidx.arch.core','core-runtime','2.2.0','aar'),
 ('androidx.autofill','autofill','1.0.0','aar'),
 ('androidx.annotation','annotation-experimental','1.3.0','aar'),
]

def fetch(g,a,v,ext):
    dest='%s/%s-%s.%s'%(CACHE,a,v,ext)
    if os.path.exists(dest) and os.path.getsize(dest)>0:
        return dest, 'cached'
    rel='%s/%s/%s/%s-%s.%s'%(g.replace('.','/'),a,v,a,v,ext)
    err=''
    for i in range(4):
        for base in (GOOGLE,CENTRAL):
            try:
                req=urllib.request.Request(base+rel, headers={'User-Agent':'Mozilla/5.0'})
                with urllib.request.urlopen(req, timeout=25) as r, open(dest,'wb') as f:
                    shutil.copyfileobj(r, f, 65536)
                if os.path.getsize(dest)>0:
                    return dest, 'ok'
            except urllib.error.HTTPError as e:
                err='HTTP %s'%e.code
                continue
            except Exception as e:
                err=str(e)[:50]; time.sleep(1.5*(i+1))
    return None, err

def extract(p, a, ext):
    if ext=='aar':
        with zipfile.ZipFile(p) as z:
            names=z.namelist()
            if 'classes.jar' in names:
                d='%s/.t_%s'%(JARS,a)
                shutil.rmtree(d,ignore_errors=True); os.makedirs(d)
                z.extract('classes.jar',d)
                shutil.move(d+'/classes.jar','%s/%s.jar'%(JARS,a))
                shutil.rmtree(d,ignore_errors=True)
            for n in names:
                if not n.startswith('res/') or n.endswith('/'): continue
                rel=n[4:]; dd,bb=os.path.split(rel)
                if dd.split('-')[0]=='values': bb='%s_%s'%(a,bb)
                t=os.path.join(RES,dd,bb)
                os.makedirs(os.path.dirname(t),exist_ok=True)
                with open(t,'wb') as f: f.write(z.read(n))
    else:
        shutil.copy(p,'%s/%s.jar'%(JARS,a))

good=[];bad=[]
for g,a,v,ext in ITEMS:
    p,st=fetch(g,a,v,ext)
    if not p:
        print("✗ %-26s %s"%(a,st),flush=True); bad.append(a); continue
    # 避免重复解包
    if os.path.exists('%s/%s.jar'%(JARS,a)):
        print("· %-26s 已存在"%a,flush=True); good.append(a); continue
    try:
        extract(p,a,ext); print("✓ %-26s %s"%(a,st),flush=True); good.append(a)
    except Exception as e:
        print("✗ %-26s %s"%(a,str(e)[:45]),flush=True); bad.append(a)

print("\n=== 完成: %d ok / %d fail ==="%(len(good),len(bad)),flush=True)
if bad: print("失败:", ','.join(bad),flush=True)
open(D+'/rpackages.txt','w').write(':'.join(sorted({i[0] for i in ITEMS})))
open(D+'/libs.txt','w').write('\n'.join('%s/%s.jar'%(JARS,i) for i in good))
