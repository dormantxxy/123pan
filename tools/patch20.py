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

# ============ 1. FilePickerActivity 增加 intent 工厂 ============
FP = "app/src/main/java/com/pan/mobile/ui/FilePickerActivity.kt"
patch(FP,
'''        fun startFiles(activity: Activity, requestCode: Int) {''',
'''        fun intent(ctx: android.content.Context, mode: String): Intent {
            val i = Intent(ctx, FilePickerActivity::class.java)
            i.putExtra(EXTRA_MODE, mode)
            return i
        }

        fun startFiles(activity: Activity, requestCode: Int) {''')

# ============ 2. FilesFragment：接入原生文件选择器 ============
FILES = "app/src/main/java/com/pan/mobile/ui/FilesFragment.kt"
patch(FILES,
'''    /** SAF 选择多个文件 → 加入上传队列（原版 pickUploadFiles / #upload-input multiple） */''',
'''    /** 自写原生文件选择器：选择文件（不依赖系统文件管理器） */
    private val pickNativeFiles = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { r ->
        if (r.resultCode != android.app.Activity.RESULT_OK || !isAdded) return@registerForActivityResult
        val paths = r.data?.getStringArrayListExtra(FilePickerActivity.EXTRA_PATHS)
            ?: return@registerForActivityResult
        if (paths.isEmpty()) return@registerForActivityResult
        paths.forEach { p -> runCatching { UploadManager.addMedia(requireContext(), p, dirId) } }
        toast("已加入上传任务 " + paths.size + " 项")
    }

    /** 自写原生文件选择器：选择文件夹（保留目录结构上传） */
    private val pickNativeFolder = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { r ->
        if (r.resultCode != android.app.Activity.RESULT_OK || !isAdded) return@registerForActivityResult
        val paths = r.data?.getStringArrayListExtra(FilePickerActivity.EXTRA_PATHS)
            ?: return@registerForActivityResult
        paths.firstOrNull()?.let { uploadNativeFolder(it) }
    }

    /** SAF 选择多个文件 → 加入上传队列（原版 pickUploadFiles / #upload-input multiple） */''')

patch(FILES,
'''        Dialogs.uploadChoice(
            requireContext(), path,
            onFiles = { pickFiles.launch(arrayOf("*/*")) },
            onFolder = { runCatching { pickFolder.launch(null) } }
        )''',
'''        Dialogs.uploadChoice(
            requireContext(), path,
            onFiles = { pickNativeFiles.launch(FilePickerActivity.intent(requireContext(), FilePickerActivity.MODE_FILES)) },
            onFolder = { pickNativeFolder.launch(FilePickerActivity.intent(requireContext(), FilePickerActivity.MODE_FOLDER)) }
        )''')

# 在 uploadTree 函数前插入 uploadNativeFolder
patch(FILES,
'''    /**
     * 递归遍历 SAF 树，逐文件加入上传队列（保留目录结构）。''',
'''    /** 递归遍历原生文件夹，逐文件加入上传队列（保留目录结构；根文件夹名作为云端第一层） */
    private fun uploadNativeFolder(rootPath: String) {
        val ctx = requireContext()
        UploadManager.clearDirCache()
        val root = java.io.File(rootPath)
        val rootName = root.name.ifEmpty { "文件夹" }
        Thread {
            var count = 0
            fun walk(dir: java.io.File, rel: String) {
                dir.listFiles()?.sortedBy { it.name.lowercase() }?.forEach { f ->
                    if (f.isDirectory) {
                        walk(f, if (rel.isEmpty()) f.name else "$rel/${f.name}")
                    } else if (f.isFile) {
                        val r = rel.ifEmpty { rootName }
                        ui.post {
                            if (isAdded) runCatching { UploadManager.addMedia(ctx, f.absolutePath, dirId, r) }
                        }
                        count++
                    }
                }
            }
            walk(root, rootName)
            ui.post { if (isAdded) toast("已加入上传任务 " + count + " 项") }
        }.start()
    }

    /**
     * 递归遍历 SAF 树，逐文件加入上传队列（保留目录结构）。''')

# ============ 3. Manifest：权限 + 注册 FilePickerActivity ============
MAN = "app/src/main/AndroidManifest.xml"
patch(MAN,
'''    <uses-permission android:name="android.permission.INTERNET" />''',
'''    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" android:maxSdkVersion="32" />
    <uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE" />''')

patch(MAN,
'''        <activity android:name="com.pan.mobile.ui.DeviceActivity" android:exported="false" />''',
'''        <activity android:name="com.pan.mobile.ui.DeviceActivity" android:exported="false" />
        <activity android:name="com.pan.mobile.ui.FilePickerActivity" android:exported="false" />''')

print("ALL OK")
