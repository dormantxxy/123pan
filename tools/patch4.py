# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def patch(rel, old, new, count=1):
    p = os.path.join(ROOT, rel)
    s = io.open(p, "r", encoding="utf-8").read()
    n = s.count(old)
    if n != count:
        print("[FAIL] %s: expected %d, found %d" % (rel, count, n))
        sys.exit(1)
    io.open(p, "w", encoding="utf-8", newline="").write(s.replace(old, new, count))
    print("[OK] " + rel)

patch("app/src/main/java/com/pan/mobile/ui/TopBar.kt",
'''import android.widget.EditText
import android.widget.ImageView''',
'''import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView''')

print("DONE")
