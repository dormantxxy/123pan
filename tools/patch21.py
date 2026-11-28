# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def read(rel): return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()
def write(rel, s): io.open(os.path.join(ROOT, rel), "w", encoding="utf-8", newline="").write(s); print("[OK] " + rel)
def patch(rel, old, new, count=1):
    s = read(rel); n = s.count(old)
    if n != count:
        print("[FAIL] %s expected %d found %d" % (rel, count, n)); print(old[:300]); sys.exit(1)
    write(rel, s.replace(old, new, count))

MAIN = "app/src/main/java/com/pan/mobile/MainActivity.kt"

# onCreate 末尾：处理第三方上传
patch(MAIN,
'''        // 消费外部分享链接（登录前暂存/刚收到）
        ui.post { processPendingLink() }''',
'''        // 消费外部分享链接（登录前暂存/刚收到）
        ui.post { processPendingLink() }
        // 第三方应用分享文件 → 上传到网盘
        ui.post { handleUploadIntent(intent) }''')

# onNewIntent 增加
patch(MAIN,
'''        deepLinkOf(intent)?.let { Session.pendingLink = it }
        ui.post { processPendingLink() }
    }''',
'''        deepLinkOf(intent)?.let { Session.pendingLink = it }
        ui.post { processPendingLink() }
        ui.post { handleUploadIntent(intent) }
    }

    /** 第三方应用分享文件（ACTION_SEND / SEND_MULTIPLE）→ 选择目标文件夹后加入上传队列 */
    private fun handleUploadIntent(i: Intent?) {
        if (i == null) return
        val action = i.action ?: return
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return
        val uris = ArrayList<android.net.Uri>()
        try {
            if (action == Intent.ACTION_SEND) {
                @Suppress("DEPRECATION")
                val u = i.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
                if (u != null) uris.add(u)
            } else {
                @Suppress("DEPRECATION")
                val list = i.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM)
                if (list != null) uris.addAll(list)
            }
        } catch (t: Throwable) { }
        if (uris.isEmpty()) return
        ui.postDelayed({
            try {
                com.pan.mobile.ui.MovePickerDialog.show(
                    this, "上传到", "选择上传保存到的文件夹（点「确定上传」上传到当前目录）",
                    "确定上传", emptyList()
                ) { targetId ->
                    uris.forEach { u -> runCatching { UploadManager.addFile(this, u, targetId) } }
                    Toast.makeText(this, "已加入上传任务 ${uris.size} 项", Toast.LENGTH_SHORT).show()
                    switchTab(1)
                }
            } catch (t: Throwable) {
                Toast.makeText(this, "上传失败：" + t.message, Toast.LENGTH_SHORT).show()
            }
        }, 350)
    }''')

# Manifest：SEND / SEND_MULTIPLE 文件
MAN = "app/src/main/AndroidManifest.xml"
patch(MAN,
'''            <intent-filter>
                <action android:name="android.intent.action.SEND" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="text/plain" />
            </intent-filter>''',
'''            <intent-filter>
                <action android:name="android.intent.action.SEND" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="text/plain" />
            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.SEND" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="*/*" />
            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.SEND_MULTIPLE" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="*/*" />
            </intent-filter>''')

print("ALL OK")
