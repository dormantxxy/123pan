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

# 1. FilePicker：APK 用真实 APK 图标，其它用内置图标
FP = "app/src/main/java/com/pan/mobile/ui/FilePickerActivity.kt"
patch(FP,
'''        val icon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            if (f.isDirectory) setImageResource(R.drawable.foler)
            else setImageDrawable(realFileIcon(f))
        }''',
'''        val icon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            if (f.isDirectory) setImageResource(R.drawable.foler)
            else if (f.name.endsWith(".apk", true)) setImageDrawable(apkIcon(f))
            else setImageResource(PanFile.iconOfName(f.name))
        }''')
patch(FP,
'''    /** 系统真实文件图标：按扩展名查系统关联应用图标 */
    private fun realFileIcon(f: File): Drawable? {
        return try {
            val ext = f.name.substringAfterLast('.', "").lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            val i = Intent(Intent.ACTION_VIEW).setType(mime)
            val list = packageManager.queryIntentActivities(i, 0)
            val ai = list.firstOrNull()?.activityInfo
            ai?.loadIcon(packageManager) ?: packageManager.defaultActivityIcon
        } catch (t: Throwable) {
            try { packageManager.defaultActivityIcon } catch (e: Throwable) { null }
        }
    }''',
'''    /** APK 文件使用包自身真实应用图标（淘宝/知乎等每个 App 独一份） */
    private fun apkIcon(f: File): Drawable? {
        return try {
            val ai = packageManager.getPackageArchiveInfo(f.absolutePath, 0)?.applicationInfo
            if (ai != null) {
                ai.sourceDir = f.absolutePath
                ai.publicSourceDir = f.absolutePath
                ai.loadIcon(packageManager)
            } else null
        } catch (t: Throwable) { null }
    }''')

# 2. 传输页：点击已上传卡片不再提示「已完成上传」
patch("app/src/main/java/com/pan/mobile/ui/TransfersFragment.kt",
'''                "del" -> { UploadManager.cancel(ctx, row.id); UploadManager.remove(row.id) }
                else -> Toast.makeText(ctx, "已完成上传", Toast.LENGTH_SHORT).show()''',
'''                "del" -> { UploadManager.cancel(ctx, row.id); UploadManager.remove(row.id) }
                else -> { /* 点击已上传卡片不提示 */ }''')

# 3. PDF：PdfRenderer 必须 ARGB_8888
patch("app/src/main/java/com/pan/mobile/PdfPreviewActivity.kt",
'''                val bmp = Bitmap.createBitmap(renderW, h, Bitmap.Config.RGB_565)''',
'''                val bmp = Bitmap.createBitmap(renderW, h, Bitmap.Config.ARGB_8888)''')

# 4. ZipPreview 返回按钮用 back.xml
ZIP = "app/src/main/java/com/pan/mobile/ui/ZipPreviewActivity.kt"
s = read(ZIP)
a = s.find("        val exit = TextView(this).apply {")
b = s.find("        header.addView(exit, FrameLayout.LayoutParams(WRAP, dp(30f)).apply {", a)
if a < 0 or b <= a:
    print("[FAIL] zip exit block"); sys.exit(1)
new_exit = '''        val exit = ImageView(this).apply {
            setImageResource(R.drawable.back)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(9f), dp(9f), dp(9f), dp(9f))
            isClickable = true
            setOnClickListener { finish() }
        }
'''
s = s[:a] + new_exit + s[b:]
s = s.replace("        exit.translationY = -dp(20f).toFloat()\n", "")
write(ZIP, s)
print("[OK] zip back icon")

# 5. Video：传完整 PanFile 字段（etag/size/s3keyFlag）
VID = "app/src/main/java/com/pan/mobile/VideoPreviewActivity.kt"
patch(VID,
'''    private var player: GestureJzvd? = null
    private var fileId = 0L''',
'''    private var player: GestureJzvd? = null
    private var fileId = 0L
    private var fileSize = 0L
    private var fileEtag = ""
    private var fileS3Key = ""
    private var fileParentId = 0L''')
patch(VID,
'''        fileId = intent?.getLongExtra(EXTRA_FILE_ID, 0L) ?: 0L''',
'''        fileId = intent?.getLongExtra(EXTRA_FILE_ID, 0L) ?: 0L
        fileSize = intent?.getLongExtra(EXTRA_SIZE, 0L) ?: 0L
        fileEtag = intent?.getStringExtra(EXTRA_ETAG) ?: ""
        fileS3Key = intent?.getStringExtra(EXTRA_S3KEY) ?: ""
        fileParentId = intent?.getLongExtra(EXTRA_PARENT, 0L) ?: 0L''')
patch(VID,
'''            val f = PanFile(fileId, title, 0, 0L, 0L, 0, "", "", "")''',
'''            val f = PanFile(fileId, title, 0, fileSize, fileParentId, 0, "", fileEtag, fileS3Key)''')
patch(VID,
'''        fun start(ctx: Context, url: String, title: String, fileId: Long = 0L) {
            val i = Intent(ctx, VideoPreviewActivity::class.java)
            i.putExtra(EXTRA_URL, url)
            i.putExtra(EXTRA_TITLE, title)
            i.putExtra(EXTRA_FILE_ID, fileId)
            ctx.startActivity(i)
        }''',
'''        fun start(ctx: Context, url: String, title: String, fileId: Long = 0L,
                  size: Long = 0L, etag: String = "", s3key: String = "", parentId: Long = 0L) {
            val i = Intent(ctx, VideoPreviewActivity::class.java)
            i.putExtra(EXTRA_URL, url)
            i.putExtra(EXTRA_TITLE, title)
            i.putExtra(EXTRA_FILE_ID, fileId)
            i.putExtra(EXTRA_SIZE, size)
            i.putExtra(EXTRA_ETAG, etag)
            i.putExtra(EXTRA_S3KEY, s3key)
            i.putExtra(EXTRA_PARENT, parentId)
            ctx.startActivity(i)
        }''')
patch(VID,
'''        const val EXTRA_FILE_ID = "file_id"''',
'''        const val EXTRA_FILE_ID = "file_id"
        const val EXTRA_SIZE = "file_size"
        const val EXTRA_ETAG = "file_etag"
        const val EXTRA_S3KEY = "file_s3key"
        const val EXTRA_PARENT = "file_parent"''')

# FilesFragment 视频入口传字段
patch("app/src/main/java/com/pan/mobile/ui/FilesFragment.kt",
'''            VideoPreviewActivity.start(ctx, "", f.name, f.fileId)''',
'''            VideoPreviewActivity.start(ctx, "", f.name, f.fileId, f.size, f.etag, f.s3keyFlag, f.parentFileId)''')

# 6. 移除 xls/odt/doc/ods 预览
patch("app/src/main/java/com/pan/mobile/ui/FilesFragment.kt",
'''    private fun isPreviewable(f: PanFile): Boolean {
        val ext = f.ext
        return ext in PanFile.EXT_IMAGE || ext in PanFile.EXT_VIDEO ||
            ext in PanFile.EXT_TEXT || ext in PanFile.EXT_AUDIO ||
            ext in PanFile.EXT_PDF || ext in PanFile.EXT_DOC ||
            ext in PanFile.EXT_XLS || ext in PanFile.EXT_PPT ||
            isArchiveName(f.name)
    }''',
'''    private fun isPreviewable(f: PanFile): Boolean {
        val ext = f.ext
        val officeOk = ext == "docx" || ext == "wps" || ext == "xlsx" || ext == "pptx"
        return ext in PanFile.EXT_IMAGE || ext in PanFile.EXT_VIDEO ||
            ext in PanFile.EXT_TEXT || ext in PanFile.EXT_AUDIO ||
            ext in PanFile.EXT_PDF || officeOk ||
            isArchiveName(f.name)
    }''')
patch("app/src/main/java/com/pan/mobile/ui/FilesFragment.kt",
'''            ext in PanFile.EXT_PDF -> "PDF"
            ext in PanFile.EXT_DOC -> "文档"
            ext in PanFile.EXT_XLS -> "表格"
            ext in PanFile.EXT_PPT -> "演示"''',
'''            ext in PanFile.EXT_PDF -> "PDF"
            ext == "docx" || ext == "wps" -> "文档"
            ext == "xlsx" -> "表格"
            ext == "pptx" -> "演示"''')
patch("app/src/main/java/com/pan/mobile/ui/FilesFragment.kt",
'''                ext in PanFile.EXT_PDF -> PdfPreviewActivity.start(ctx, url, f.name)
                ext in PanFile.EXT_DOC -> OfficePreviewActivity.start(ctx, url, f.name, ext, dirId)
                ext in PanFile.EXT_XLS -> OfficePreviewActivity.start(ctx, url, f.name, ext, dirId)
                ext in PanFile.EXT_PPT -> OfficePreviewActivity.start(ctx, url, f.name, ext, dirId)''',
'''                ext in PanFile.EXT_PDF -> PdfPreviewActivity.start(ctx, url, f.name)
                ext == "docx" || ext == "wps" || ext == "xlsx" || ext == "pptx" ->
                    OfficePreviewActivity.start(ctx, url, f.name, ext, dirId)''')

# 7. 多选栏：返回/下拉刷新/离开页面自动关闭；复制/移动完成已有关闭（确保 exitSelect 公开）
FF = "app/src/main/java/com/pan/mobile/ui/FilesFragment.kt"
patch(FF, '''    private fun exitSelect() {''', '''    fun exitSelect() {''')
patch(FF, '''    private fun enterSelect(seed: PanFile?) {''',
'''    fun isSelecting(): Boolean = selectMode

    private fun enterSelect(seed: PanFile?) {''')
patch(FF,
'''        refresh.setOnRefreshListener {
            if (searching) {''',
'''        refresh.setOnRefreshListener {
            if (selectMode) exitSelect()
            if (searching) {''')

# MainActivity：切 tab / 返回关闭多选栏
MAIN = "app/src/main/java/com/pan/mobile/MainActivity.kt"
patch(MAIN,
'''        // 先同步收起文件页悬浮工具栏（避免切换后闪现）
        filesFragment()?.hideToolbar()''',
'''        // 先同步收起文件页悬浮工具栏（避免切换后闪现）
        filesFragment()?.hideToolbar()
        if (index != 0) filesFragment()?.exitSelect()''')
s = read(MAIN)
if "override fun onBackPressed" not in s:
    # 在 onCreate 结束后不好插；在类末尾找 finish? 简单插入到 onNewIntent 前
    marker = "    override fun onNewIntent(intent: Intent?) {"
    s = s.replace(marker, '''    override fun onBackPressed() {
        if (currentTab == 0 && filesFragment()?.isSelecting() == true) {
            filesFragment()?.exitSelect()
            return
        }
        super.onBackPressed()
    }

''' + marker, 1)
    write(MAIN, s)
    print("[OK] MainActivity onBackPressed")

# 8. Dialogs.sheet 现代化
DLG = "app/src/main/java/com/pan/mobile/ui/Dialogs.kt"
patch(DLG,
'''            val cell = TextView(c).apply {
                text = item.label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(c, 13f))
                setTextColor(if (item.tone == 2) DANGER else TEXT)
                background = round(
                    0x00000000, 17f, c, 1.5f,
                    if (item.tone == 2) 0x55E5484D else 0x330F172A
                )''',
'''            val cell = TextView(c).apply {
                text = item.label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(c, 14f))
                setTextColor(if (item.tone == 2) DANGER else TEXT)
                background = round(
                    if (item.tone == 2) 0x14E5484D else 0xFFF5F7FB.toInt(),
                    14f, c
                )''')
patch(DLG,
'''        val cancel = TextView(c).apply {
            text = "取消"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(c, 16f))
            setTextColor(TEXT)
            background = round(0x00000000, 12f, c, 1.5f, 0x330F172A)
            setOnClickListener { d.dismiss() }
        }''',
'''        val cancel = TextView(c).apply {
            text = "取消"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(c, 15f))
            setTextColor(TEXT)
            background = round(0xFFF5F7FB.toInt(), 14f, c)
            setOnClickListener { d.dismiss() }
        }''')

print("ALL OK")
