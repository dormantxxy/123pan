# -*- coding: utf-8 -*-
"""扫描 drawable 引用并删除未使用图标"""
import io, os, re, glob, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
res = os.path.join(ROOT, "app/src/main/res")

# 1. 收集引用
refs = set()
for fp in glob.glob(os.path.join(ROOT, "app/src/main/java/**/*.kt"), recursive=True) + \
          glob.glob(os.path.join(ROOT, "app/src/main/java/**/*.java"), recursive=True):
    s = io.open(fp, "r", encoding="utf-8").read()
    refs.update(re.findall(r"R\.drawable\.(\w+)", s))
refs.add("ic_launcher")  # mipmap，防误删
for fp in glob.glob(os.path.join(res, "**/*.xml"), recursive=True):
    s = io.open(fp, "r", encoding="utf-8").read()
    refs.update(re.findall(r"@drawable/(\w+)", s))

print("referenced:", len(refs))

# 2. 检查 drawable 文件
removed = []
kept = []
for d in sorted(glob.glob(os.path.join(res, "drawable*"))):
    for fp in sorted(glob.glob(os.path.join(d, "*"))):
        base = os.path.basename(fp)
        name = re.sub(r"\.(png|webp|xml|jpg)$", "", base)
        if name in refs:
            kept.append(os.path.relpath(fp, ROOT))
        else:
            os.remove(fp)
            removed.append(os.path.relpath(fp, ROOT))

print("--- removed (%d) ---" % len(removed))
for r in removed:
    print("  " + r)
print("--- kept (%d) ---" % len(kept))
for r in kept:
    print("  " + r)