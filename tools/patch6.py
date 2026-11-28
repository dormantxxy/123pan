# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
P = os.path.join(ROOT, "app/src/main/java/com/pan/mobile/ui/PageActivity.kt")

s = io.open(P, "r", encoding="utf-8").read()
old = '''    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStatusBar()'''
new = '''    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 二级页可能被系统单独恢复（Activity 栈重建）→ 确保 Session 已初始化
        com.pan.mobile.net.Session.init(this)
        setStatusBar()'''
if s.count(old) != 1:
    print("[FAIL] found %d" % s.count(old))
    sys.exit(1)
io.open(P, "w", encoding="utf-8", newline="").write(s.replace(old, new))
print("[OK] PageActivity Session.init")
