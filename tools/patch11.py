# -*- coding: utf-8 -*-
import io, os, glob, shutil

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
SRC = os.path.join(ROOT, "tools/svg_xml")
DST = os.path.join(ROOT, "app/src/main/res/drawable")
os.makedirs(DST, exist_ok=True)

names = [os.path.basename(p)[:-4] for p in glob.glob(os.path.join(SRC, "*.xml"))]
for n in names:
    shutil.copyfile(os.path.join(SRC, n + ".xml"), os.path.join(DST, n + ".xml"))
    print("[XML] " + n)

removed = 0
for d in glob.glob(os.path.join(ROOT, "app/src/main/res/drawable-*")):
    for n in names:
        p = os.path.join(d, n + ".png")
        if os.path.exists(p):
            os.remove(p)
            removed += 1
            print("[DEL] " + os.path.relpath(p, ROOT))
print("xml:", len(names), "png removed:", removed)

# 检查还有哪些 drawable 目录里的 png 名字与 XML 冲突
conflicts = []
for d in glob.glob(os.path.join(ROOT, "app/src/main/res/drawable-*")):
    for p in glob.glob(os.path.join(d, "*.png")):
        base = os.path.basename(p)[:-4]
        if os.path.exists(os.path.join(DST, base + ".xml")):
            conflicts.append(p)
print("conflicts:", conflicts)
