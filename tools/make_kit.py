#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
PanNative 便携源码包（build kit）打包器
  · 产出: <工程根>/PanNative-src-kit-2.0-<日期>.zip
  · 内容: app 源码 + deps 依赖库 + native 源码 + tools/libs/icons
          + 根目录脚本与文档
          + vendor/（aapt2 zipalign apksigner r8.jar keystore —— 内置便携工具）
          + prebuilt/（已构建 APK + 混淆对照表）
  · 不做下载；kotlin/android.jar 由目标手机的 AI 自行补齐（见 README-BUILD.txt）

用法:  python3 tools/make_kit.py [工程根] [输出zip]
"""
import os, sys, time, zipfile, glob

FILES = '/data/user/0/cn.chengnm.mobicode/files'
ROOT = os.path.abspath(sys.argv[1]) if len(sys.argv) > 1 else os.path.abspath(os.path.join(os.path.dirname(__file__), '..'))
STAMP = time.strftime('%Y%m%d-%H%M')
OUT = sys.argv[2] if len(sys.argv) > 2 else os.path.join(ROOT, 'PanNative-src-kit-2.0-%s.zip' % STAMP)

SKIP_DIRS = {'__pycache__', '.git', '.gradle', 'build', '.mobicode', '.tools', '.idea'}
SKIP_EXT = {'.pyc', '.pyo'}

def add_tree(z, base, prefix, extra_skip=None):
    n = 0
    for dp, dns, fns in os.walk(base):
        dns[:] = [d for d in dns if d not in SKIP_DIRS and d != 'cache' and d != '.t']
        for f in fns:
            if os.path.splitext(f)[1] in SKIP_EXT:
                continue
            if '.bak' in f or f.endswith('.orig') or f.endswith('.rej'):
                continue
            full = os.path.join(dp, f)
            rel = os.path.relpath(full, base).replace(os.sep, '/')
            if extra_skip and extra_skip(rel):
                continue
            arc = prefix + '/' + rel
            z.write(full, arc)
            n += 1
    return n

def add_file(z, src, arc, mode=0o644):
    zi = zipfile.ZipInfo.from_file(src, arc)
    zi.external_attr = (mode & 0xFFFF) << 16
    zi.compress_type = zipfile.ZIP_DEFLATED
    with open(src, 'rb') as fp:
        z.writestr(zi, fp.read())

total = 0
print('打包根: %s' % ROOT)
z = zipfile.ZipFile(OUT, 'w', zipfile.ZIP_DEFLATED, compresslevel=6)

# 1) 源码与库
for sub in ('app', 'deps', 'native', 'tools', 'libs', 'icons'):
    b = os.path.join(ROOT, sub)
    if os.path.isdir(b):
        n = add_tree(z, b, 'PanNative/' + sub, extra_skip=lambda rel: rel.startswith('build/'))
        total += n
        print('  + PanNative/%s  (%d 文件)' % (sub, n))

# 1.5) 保留空目录（zip 默认不存空目录；assets 是空目录，aapt2 需要）
def add_dir(z, arc):
    zi = zipfile.ZipInfo(arc + '/')
    zi.external_attr = (0o755 | 0o040000) << 16
    z.writestr(zi, b'')

for d in ('app/src/main/assets', 'app/src/main/assets/lib'):
    if os.path.isdir(os.path.join(ROOT, d)):
        add_dir(z, 'PanNative/' + d)
        print('  + PanNative/%s/  (空目录占位)' % d)

# 2) 根目录脚本与文档
for f, mode in (('build_auto.sh', 0o755), ('build_release.sh', 0o755), ('build.sh', 0o755),
                ('build_fast.sh', 0o755), ('release-rules.pro', 0o644),
                ('README-BUILD.txt', 0o644), ('PROGRESS.md', 0o644), ('HANDOVER_pans.md', 0o644),
                ('settings.gradle', 0o644), ('build.gradle', 0o644), ('gradle.properties', 0o644)):
    p = os.path.join(ROOT, f)
    if os.path.isfile(p):
        add_file(z, p, 'PanNative/' + f, mode)
        total += 1
print('  + 根目录脚本/文档')

# 3) vendor 便携工具（来自本机环境；aapt2/zipalign 为 Android arm64 原生）
BT = os.path.join(FILES, 'sdk', 'build-tools', '34.0.0')
ven = glob.glob(os.path.join(FILES, 'sdk', 'build-tools', '*'))
if ven:
    BT = sorted(ven)[-1]
for src, arc, mode in (
    (os.path.join(BT, 'aapt2'), 'PanNative/vendor/build-tools/aapt2', 0o755),
    (os.path.join(BT, 'zipalign'), 'PanNative/vendor/build-tools/zipalign', 0o755),
    (os.path.join(BT, 'lib', 'apksigner.jar'), 'PanNative/vendor/build-tools/lib/apksigner.jar', 0o644),
    (os.path.join(FILES, 'r8.jar'), 'PanNative/vendor/r8.jar', 0o644),
    (os.path.join(FILES, 'pan.keystore'), 'PanNative/vendor/keystore/pan.keystore', 0o644),
):
    if os.path.isfile(src):
        add_file(z, src, arc, mode)
        total += 1
        print('  + %s  (%.1f MB)' % (arc, os.path.getsize(src) / 1e6))
    else:
        print('  !! 缺失: %s' % src)

# 4) prebuilt（成品 APK + 混淆对照表）
for src, arc in (
    (os.path.join(ROOT, 'build', '123pan-mobile-2.0.apk'), 'PanNative/prebuilt/123pan-mobile-2.0.apk'),
    (os.path.join(ROOT, 'build', 'mapping-2.0.txt'), 'PanNative/prebuilt/mapping-2.0.txt'),
):
    if os.path.isfile(src):
        add_file(z, src, arc, 0o644)
        total += 1
        print('  + %s  (%.1f MB)' % (arc, os.path.getsize(src) / 1e6))
    else:
        print('  （跳过缺失的 %s）' % src)

z.close()
print()
print('完成: %s' % OUT)
print('  条目 %d 个，体积 %.1f MB' % (total, os.path.getsize(OUT) / 1e6))
with zipfile.ZipFile(OUT) as zz:
    bad = zz.testzip()
    print('  完整性: %s' % ('OK' if bad is None else ('损坏: ' + bad)))
