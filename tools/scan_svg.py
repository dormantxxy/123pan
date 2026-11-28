# -*- coding: utf-8 -*-
import io, os, re, glob
import xml.etree.ElementTree as ET

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
SVG_DIR = "/storage/emulated/0/PanNative-icons/app-icons"

# 1. 代码中的 R.drawable 引用
refs = set()
for fp in glob.glob(os.path.join(ROOT, "app/src/main/java/**/*.kt"), recursive=True) + \
          glob.glob(os.path.join(ROOT, "app/src/main/java/**/*.java"), recursive=True):
    s = io.open(fp, "r", encoding="utf-8").read()
    for m in re.finditer(r"R\.drawable\.(\w+)", s):
        refs.add(m.group(1))
for fp in glob.glob(os.path.join(ROOT, "app/src/main/res/**/*.xml"), recursive=True):
    s = io.open(fp, "r", encoding="utf-8").read()
    for m in re.finditer(r"@drawable/(\w+)", s):
        refs.add(m.group(1))

print("=== R.drawable refs (%d) ===" % len(refs))
print(", ".join(sorted(refs)))

# 2. SVG 统计
print("\n=== SVG stats ===")
for fp in sorted(glob.glob(os.path.join(SVG_DIR, "*.svg"))):
    name = os.path.basename(fp)[:-4]
    s = io.open(fp, "r", encoding="utf-8").read()
    try:
        root = ET.fromstring(s)
    except Exception as e:
        print(name, "PARSE_FAIL", e)
        continue
    tags = {}
    for el in root.iter():
        t = el.tag.split('}')[-1]
        tags[t] = tags.get(t, 0) + 1
    print("%-22s len=%-6d tags=%s" % (name, len(s), ",".join("%s:%d" % (k, v) for k, v in sorted(tags.items()))))
