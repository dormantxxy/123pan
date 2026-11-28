#!/usr/bin/env python3
"""扫描所有 jar / 自己编译的 class，列出被引用但缺失的类。

用法： python3 tools/scan_missing.py
"""
import os, glob, struct, sys, zipfile

DEPS = '/data/user/0/cn.chengnm.mobicode/files/panproj/deps'
JARS = DEPS + '/jars'
OBJ = '/data/user/0/cn.chengnm.mobicode/files/panproj/build/w/obj'
AJ = '/data/user/0/cn.chengnm.mobicode/files/sdk/platforms/android-34/android.jar'
RCLASS = '/data/user/0/cn.chengnm.mobicode/files/panproj/build/w/rclass'


def class_refs(data):
    """从 class 文件常量池里取出所有 CONSTANT_Class 引用"""
    try:
        pos = 8
        cp_count = struct.unpack_from('>H', data, pos)[0]
        pos += 2
        utf8 = {}
        cls_idx = []
        i = 1
        while i < cp_count:
            tag = data[pos]
            pos += 1
            if tag == 1:
                ln = struct.unpack_from('>H', data, pos)[0]
                pos += 2
                utf8[i] = data[pos:pos + ln].decode('utf-8', 'replace')
                pos += ln
            elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
                pos += 4
            elif tag in (5, 6):
                pos += 8
                i += 1
            elif tag == 7:
                cls_idx.append(struct.unpack_from('>H', data, pos)[0])
                pos += 2
            elif tag in (8, 16, 19, 20):
                pos += 2
            elif tag == 15:
                pos += 3
            else:
                return set()
            i += 1
        out = set()
        for idx in cls_idx:
            nm = utf8.get(idx)
            if nm:
                out.add(nm.replace('/', '.'))
        return out
    except Exception:
        return set()


def names_in_zip(path):
    out = set()
    try:
        with zipfile.ZipFile(path) as z:
            for n in z.namelist():
                if n.endswith('.class') and not n.startswith('META-INF'):
                    out.add(n[:-6].replace('/', '.'))
    except Exception:
        pass
    return out


def names_in_dir(path):
    out = set()
    for root, _, fs in os.walk(path):
        for f in fs:
            if f.endswith('.class'):
                rel = os.path.relpath(os.path.join(root, f), path)
                out.add(rel[:-6].replace(os.sep, '.'))
    return out


avail = set()
if os.path.exists(AJ):
    avail |= names_in_zip(AJ)
jar_list = sorted(glob.glob(JARS + '/*.jar'))
for j in jar_list:
    avail |= names_in_zip(j)
for d in (OBJ, RCLASS):
    if os.path.isdir(d):
        avail |= names_in_dir(d)

print('可用类: %d   （android.jar + %d 个 jar + 自编译）' % (len(avail), len(jar_list)))
print('android.jar 在可用集里: %s' % os.path.exists(AJ))

missing = {}
for j in jar_list:
    try:
        with zipfile.ZipFile(j) as z:
            for n in z.namelist():
                if not n.endswith('.class') or n.startswith('META-INF'):
                    continue
                for ref in class_refs(z.read(n)):
                    if ref in avail or ref.startswith('['):
                        continue
                    top = ref.split('.')[0]
                    if top in ('java', 'javax', 'jdk', 'sun', 'com.sun'):
                        continue
                    missing.setdefault(ref, set()).add(os.path.basename(j))
    except Exception as e:
        print('  !! %s: %s' % (j, e))

for d in (OBJ,):
    if not os.path.isdir(d):
        continue
    for root, _, fs in os.walk(d):
        for f in fs:
            if not f.endswith('.class'):
                continue
            for ref in class_refs(open(os.path.join(root, f), 'rb').read()):
                if ref in avail or ref.startswith('['):
                    continue
                top = ref.split('.')[0]
                if top in ('java', 'javax', 'jdk', 'sun', 'com.sun'):
                    continue
                missing.setdefault(ref, set()).add('(自己)')

print('\n=== 缺失类: %d ===' % len(missing))
for k in sorted(missing):
    print('  %-70s <- %s' % (k, ','.join(sorted(missing[k]))))
