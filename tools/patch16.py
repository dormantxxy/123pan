# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
FILES = "app/src/main/java/com/pan/mobile/ui/FilesFragment.kt"

def read(rel): return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()
def write(rel, s): io.open(os.path.join(ROOT, rel), "w", encoding="utf-8", newline="").write(s); print("[OK] " + rel)
def patch(rel, old, new, count=1):
    s = read(rel); n = s.count(old)
    if n != count:
        print("[FAIL] %s expected %d found %d" % (rel, count, n)); print(old[:300]); sys.exit(1)
    write(rel, s.replace(old, new, count))

# 压缩包文件：点击列表项直接进入云解压预览（不弹 8 按钮菜单）
patch(FILES,
'''        if (f.isDir) {
            openDir(f)
        } else {
            vibrate(20)      // 点击名字弹 8 按钮弹窗 → 震动（用户要求）
            showSheet(f)
        }
    }''',
'''        if (f.isDir) {
            openDir(f)
        } else {
            // 压缩包：直接进入云解压预览（用户要求点击列表即可预览）
            if (isArchiveName(f.name)) {
                openPreview(f)
                return
            }
            vibrate(20)      // 点击名字弹 8 按钮弹窗 → 震动（用户要求）
            showSheet(f)
        }
    }''')

print("ALL OK")
