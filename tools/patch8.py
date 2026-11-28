# -*- coding: utf-8 -*-
import io, os

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
P = os.path.join(ROOT, "app/src/main/java/com/pan/mobile/net/PanApi.kt")
s = io.open(P, "r", encoding="utf-8").read()
old = 'cb(false, "发码失败：" + lastMsg.ifEmpty { "请稍后重试" })'
new = 'cb(false, lastMsg.ifEmpty { "请稍后重试" })'
if s.count(old) != 1:
    print("[FAIL] count=%d" % s.count(old))
    raise SystemExit(1)
io.open(P, "w", encoding="utf-8", newline="").write(s.replace(old, new))
print("[OK] sendVcodeLegacy message fixed")
