# -*- coding: utf-8 -*-
import io
P = "/storage/emulated/0/MobiCode Studio/Projects/PanNative/tools/patch7.py"
s = io.open(P, "r", encoding="utf-8").read()
old = '''def patch(rel, old, new, count=1):
    s = read(rel)
    n = s.count(old)
    if n != count:
        print("[FAIL] %s: expected %d, found %d" % (rel, count, n))
        print(old[:400])
        sys.exit(1)
    write(rel, s.replace(old, new, count))'''
new = '''def patch(rel, old, new, count=1):
    s = read(rel)
    n = s.count(old)
    if n == 0 and s.count(new) >= 1:
        print("[SKIP] " + rel + " (already applied)")
        return
    if n != count:
        print("[FAIL] %s: expected %d, found %d" % (rel, count, n))
        print(old[:400])
        sys.exit(1)
    write(rel, s.replace(old, new, count))'''
if old not in s:
    print("pattern not found")
    raise SystemExit(1)
io.open(P, "w", encoding="utf-8", newline="").write(s.replace(old, new))
print("patched patch7.py")
