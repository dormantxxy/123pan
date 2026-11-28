# -*- coding: utf-8 -*-
import io, os, sys, shutil

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def read(rel):
    return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()

def write(rel, s):
    p = os.path.join(ROOT, rel)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    if not os.path.exists(p + ".bak3"):
        try: shutil.copyfile(p, p + ".bak3")
        except Exception: pass
    io.open(p, "w", encoding="utf-8", newline="").write(s)
    print("[OK] " + rel)

def patch(rel, old, new, count=1):
    s = read(rel)
    n = s.count(old)
    if n != count:
        print("[FAIL] %s: expected %d, found %d" % (rel, count, n))
        print(old[:300])
        sys.exit(1)
    write(rel, s.replace(old, new, count))

DEV = "app/src/main/java/com/pan/mobile/ui/DevicePages.kt"
TF = "app/src/main/java/com/pan/mobile/ui/TransfersFragment.kt"
TH = "app/src/main/java/com/pan/mobile/ui/ThumbCache.kt"
NOTIFY = "app/src/main/java/com/pan/mobile/net/Notify.kt"
LOGIN = "app/src/main/java/com/pan/mobile/LoginActivity.kt"
PANAPI = "app/src/main/java/com/pan/mobile/net/PanApi.kt"
TASKS = "app/src/main/java/com/pan/mobile/net/Tasks.kt"
MANIFEST = "app/src/main/AndroidManifest.xml"

# ============ 1. DeviceActivity 主设备行：已绑定显示「查看 ›」 ============
patch(DEV,
'''    private lateinit var box: LinearLayout

    override fun buildContent(container: LinearLayout) {
        headerRight.addView(TextView(this).apply {
            text = "刷新"''',
'''    private lateinit var box: LinearLayout
    private lateinit var mainValue: TextView

    override fun buildContent(container: LinearLayout) {
        headerRight.addView(TextView(this).apply {
            text = "刷新"''')

patch(DEV,
'''        mainRow.addView(TextView(this).apply {
            text = "去绑定 ›"
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        mainCard.addView(mainRow, LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(mainCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        load()
    }''',
'''        mainValue = TextView(this).apply {
            text = "去绑定 ›"
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
        }
        mainRow.addView(mainValue, LinearLayout.LayoutParams(WRAP, WRAP))
        mainCard.addView(mainRow, LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(mainCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        refreshMainState()
        load()
    }

    /** 主设备行：已绑定 → 「查看 ›」；未绑定 → 「去绑定 ›」（用户要求） */
    private fun refreshMainState() {
        val local = getSharedPreferences("pan_maindev_bind", 0).getBoolean("bound", false)
        mainValue.text = if (local) "查看 ›" else "去绑定 ›"
        PanApi.deviceMaster { name, _ ->
            if (isFinishing) return@deviceMaster
            if (!name.isNullOrEmpty()) mainValue.text = "查看 ›"
        }
    }''')

# ============ 2. MainDeviceActivity：已绑定隐藏「绑定本机为主设备」按钮 ============
patch(DEV,
'''    private lateinit var stateTv: TextView

    override fun buildContent(container: LinearLayout) {''',
'''    private lateinit var stateTv: TextView
    private lateinit var bindBtn: TextView

    override fun buildContent(container: LinearLayout) {''')

patch(DEV,
'''        val btn = TextView(this).apply {
            text = "绑定本机为主设备"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
            ).apply { cornerRadius = dp(12f).toFloat() }
            isClickable = true
            setOnClickListener {
                DeviceVerifyDialog.show(this@MainDeviceActivity, "master", "") {
                    stateTv.text = "已绑定主设备：本机"
                }
            }
        }
        container.addView(btn, LinearLayout.LayoutParams(MATCH, dp(48f)).apply { bottomMargin = dp(8f) })

        refreshState()
    }

    private fun refreshState() {
        if (getSharedPreferences("pan_maindev_bind", 0).getBoolean("bound", false)) {
            stateTv.text = "已绑定主设备：本机"
        }
        PanApi.deviceMaster { name, isCur ->
            if (isFinishing) return@deviceMaster
            if (!name.isNullOrEmpty()) {
                stateTv.text = "已绑定主设备：" + name + (if (isCur) "（本机）" else "（非本机）")
            }
        }
    }''',
'''        bindBtn = TextView(this).apply {
            text = "绑定本机为主设备"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
            ).apply { cornerRadius = dp(12f).toFloat() }
            isClickable = true
            setOnClickListener {
                DeviceVerifyDialog.show(this@MainDeviceActivity, "master", "") {
                    stateTv.text = "已绑定主设备：本机"
                    bindBtn.visibility = View.GONE
                }
            }
        }
        container.addView(bindBtn, LinearLayout.LayoutParams(MATCH, dp(48f)).apply { bottomMargin = dp(8f) })

        refreshState()
    }

    private fun refreshState() {
        val local = getSharedPreferences("pan_maindev_bind", 0).getBoolean("bound", false)
        stateTv.text = if (local) "已绑定主设备：本机" else "暂未绑定主设备"
        bindBtn.visibility = if (local) View.GONE else View.VISIBLE
        PanApi.deviceMaster { name, isCur ->
            if (isFinishing) return@deviceMaster
            if (!name.isNullOrEmpty()) {
                stateTv.text = "已绑定主设备：" + name + (if (isCur) "（本机）" else "（非本机）")
                bindBtn.visibility = View.GONE
            } else if (!local) {
                stateTv.text = "暂未绑定主设备"
                bindBtn.visibility = View.VISIBLE
            }
        }
    }''')

# ============ 3. ThumbCache：pending 回调列表 + 128px ============
patch(TH,
'''    private val pending = HashMap<Long, Future<*>>()''',
'''    private val pending = HashMap<Long, MutableList<(Bitmap?) -> Unit>>()''')

patch(TH,
'''    fun load(ctx: Context, f: PanFile, cb: (Bitmap?) -> Unit) {
        val id = f.fileId
        val hit = mem.get(id)''',
'''    fun load(ctx: Context, f: PanFile, cb: (Bitmap?) -> Unit) {
        val id = f.fileId
        val hit = mem.get(id)''')

patch(TH,
'''    private fun loadNetwork(ctx: Context, f: PanFile, cb: (Bitmap?) -> Unit) {
        if (pending.containsKey(f.fileId)) return
        val task = pool.submit {''',
'''    private fun loadNetwork(ctx: Context, f: PanFile, cb: (Bitmap?) -> Unit) {
        if (pending.containsKey(f.fileId)) {
            pending[f.fileId]?.add(cb)
            return
        }
        pending[f.fileId] = mutableListOf(cb)
        pool.submit {''')

patch(TH,
'''                val result = bmp
                ui.post {
                    pending.remove(f.fileId)
                    if (result != null) mem.put(f.fileId, result)
                    cb(result)
                }
            } catch (e: Throwable) {
                ui.post {
                    pending.remove(f.fileId)
                    cb(null)
                }
            }
        }
        pending[f.fileId] = task
    }''',
'''                val result = bmp
                ui.post {
                    val cbs = pending.remove(f.fileId)
                    if (result != null) mem.put(f.fileId, result)
                    cbs?.forEach { it(result) }
                }
            } catch (e: Throwable) {
                ui.post {
                    val cbs = pending.remove(f.fileId)
                    cbs?.forEach { it(null) }
                }
            }
        }
    }''')

patch(TH,
'''                            val maxW = 88 * ctx.resources.displayMetrics.density.toInt() / ctx.resources.displayMetrics.density.toInt().coerceAtLeast(1)
                            val target = 88 * (ctx.resources.displayMetrics.density.toInt() / (ctx.resources.displayMetrics.density.toInt())).coerceAtLeast(1)
                            val size = 96''',
'''                            val size = 128''')

# ============ 4. TransfersFragment：底部 padding + 过滤已取消 + 打开文件重写 ============
patch(TF,
'''        dlList = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            adapter = dlAdapter
            setBackgroundColor(0x00000000)
            clipToPadding = false
        }''',
'''        dlList = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            adapter = dlAdapter
            setBackgroundColor(0x00000000)
            clipToPadding = false
            // 用户要求：列表底部留空白（底栏 64+12+额外），最后一个文件可滚出底栏操作
            setPadding(0, 0, 0, dp(112f))
        }''')

patch(TF,
'''        upList = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            adapter = upAdapter
            setBackgroundColor(0x00000000)
            clipToPadding = false
        }''',
'''        upList = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            adapter = upAdapter
            setBackgroundColor(0x00000000)
            clipToPadding = false
            setPadding(0, 0, 0, dp(112f))
        }''')

patch(TF,
'''        offlineScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(offlineDoneList, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }''',
'''        offlineScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(112f))
            addView(offlineDoneList, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }''')

patch(TF,
'''        if (sel == 0) {
            Tasks.downloads().forEach { t ->''',
'''        if (sel == 0) {
            Tasks.downloads().filter { !(it.st == Tasks.St.FAILED && it.err == "已取消") }.forEach { t ->''')

patch(TF,
'''            UploadManager.list.forEach { u ->''',
'''            UploadManager.list.filter { !(u2cancelled(it)) }.forEach { u ->''')

# 帮助函数：上传已取消过滤
patch(TF,
'''    private fun onRowAction(row: Row, act: String) {''',
'''    private fun u2cancelled(u: UploadManager.Task): Boolean = u.st == UploadManager.St.FAILED && u.err == "已取消"

    private fun onRowAction(row: Row, act: String) {''')

# 离线列表过滤 status==5（已取消）
patch(TF,
'''            listData.forEach { o ->
                val name = pick(o, "file_name", "fileName", "name", "File_name", "title")''',
'''            listData.filter { it.optInt("status", -1) != 5 }.forEach { o ->
                val name = pick(o, "file_name", "fileName", "name", "File_name", "title")''')

# 重写 openDownloaded（原版 openDownloadedFile 完整移植：MediaStore → Download/123云盘 → 根目录 → 私有目录 → PanProvider）
s = read(TF)
start = s.find("    /**\n     * 打开已下载到系统「下载」目录的文件 —— 对应旧版 bridge.openFile → openDownloadedFile：")
end = s.find("    private fun guessMime(name: String): String {")
if start < 0 or end <= start:
    print("[FAIL] openDownloaded boundaries: %d %d" % (start, end)); sys.exit(1)
new_open = '''    /**
     * 打开已下载文件 —— 完整移植旧版 MainActivity.openDownloadedFile：
     *   1) MediaStore.Downloads 前缀查询（去扩展名 baseName LIKE，跳过 IS_PENDING，取最新完整记录）
     *   2) Download/123云盘 子目录 → Download 根目录 → App 私有下载目录
     *   3) apk 走系统安装器；其它走 PanProvider content:// + 系统「打开方式」
     */
    private fun openDownloaded(name: String) {
        if (name.isBlank()) { toast("文件名无效"); return }
        val ctx = requireContext()
        val act = activity ?: run { toast("无法打开文件"); return }
        val fname = name.replace(Regex("[\\\\\\\\/:*?\\"<>|]"), "_")
        val base = fname.substringBeforeLast('.', fname)

        var bestUri: Uri? = null
        var bestPath: String? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ctx.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(
                        MediaStore.MediaColumns._ID,
                        MediaStore.MediaColumns.DISPLAY_NAME,
                        MediaStore.MediaColumns.SIZE,
                        MediaStore.MediaColumns.DATA,
                        MediaStore.MediaColumns.IS_PENDING
                    ),
                    MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? ",
                    arrayOf(base + "%"),
                    MediaStore.MediaColumns.DATE_MODIFIED + " DESC"
                )?.use { c ->
                    while (c.moveToNext()) {
                        val dn = c.getString(1) ?: continue
                        val size = c.getLong(2)
                        val pending = c.getInt(4)
                        if (dn.startsWith(base) && pending == 0 && size > 0) {
                            bestUri = android.content.ContentUris.withAppendedId(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0))
                            bestPath = c.getString(3)
                            break
                        }
                    }
                }
            } catch (ig: Throwable) { /* 忽略 */ }
        }

        var f: java.io.File? = null
        if (bestPath != null) {
            val bf = java.io.File(bestPath!!)
            if (bf.exists() && bf.length() > 0) f = bf
        }
        if (f == null) {
            try {
                val root = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                val c1 = java.io.File(java.io.File(root, com.pan.mobile.net.Session.downloadSubDir), fname)
                if (c1.exists() && c1.length() > 0) f = c1
                if (f == null) {
                    val c0 = java.io.File(root, fname)
                    if (c0.exists() && c0.length() > 0) f = c0
                }
            } catch (ig: Throwable) { /* 忽略 */ }
        }
        if (f == null) {
            try {
                val pd = java.io.File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), fname)
                if (pd.exists() && pd.length() > 0) f = pd
            } catch (ig: Throwable) { /* 忽略 */ }
        }

        val isApk = fname.endsWith(".apk", true)
        try {
            var uri: Uri? = bestUri
            if (uri == null && f != null) {
                uri = Uri.parse("content://com.pan.mobile.pan/file?path=" + Uri.encode(f!!.absolutePath))
            }
            if (uri == null) {
                toast("文件不存在：$name")
                return
            }
            val mime = if (isApk) "application/vnd.android.package-archive"
            else (ctx.contentResolver.getType(uri) ?: guessMime(fname))
            val intent = Intent(if (isApk) Intent.ACTION_INSTALL_PACKAGE else Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                setClipData(android.content.ClipData.newRawUri("", uri))
            }
            act.startActivity(if (isApk) intent else Intent.createChooser(intent, "打开方式"))
        } catch (e: Throwable) {
            toast("没有可打开该文件的应用")
        }
    }

'''
s = s[:start] + new_open + s[end:]
write(TF, s)
print("[OK] openDownloaded rewritten")

# ============ 5. Notify：下载完成通知只显示一次 ============
patch(NOTIFY,
'''    private const val NOTIFY_ID = 0x1234''',
'''    private const val NOTIFY_ID = 0x1234
    /** 是否曾经有进行中的任务（用于「完成」只提示一次；启动时不再重复显示） */
    private var hadActive = false''')

patch(NOTIFY,
'''            if (tasks.isEmpty()) {
                nm.cancel(NOTIFY_ID)
                return
            }
            val app = ctx.applicationContext
            if (active.isNotEmpty()) {''',
'''            if (tasks.isEmpty()) {
                hadActive = false
                nm.cancel(NOTIFY_ID)
                return
            }
            val app = ctx.applicationContext
            if (active.isNotEmpty()) {
                hadActive = true''')

patch(NOTIFY,
'''            } else {
                val b = builder(app)
                    .setContentTitle(if (failed > 0) "下载结束（$failed 个失败）" else "下载完成")
                    .setContentText("已完成 $done 项")
                    .setOngoing(false)
                    .setAutoCancel(true)
                    .setProgress(0, 0, false)
                nm.notify(NOTIFY_ID, b.build())
            }''',
'''            } else {
                // 只在「进行中 → 全部结束」那一刻提示一次；之后（含每次进 App）不再重复显示
                if (hadActive) {
                    hadActive = false
                    val b = builder(app)
                        .setContentTitle(if (failed > 0) "下载结束（$failed 个失败）" else "下载完成")
                        .setContentText("已完成 $done 项")
                        .setOngoing(false)
                        .setAutoCancel(true)
                        .setProgress(0, 0, false)
                    nm.notify(NOTIFY_ID, b.build())
                } else {
                    nm.cancel(NOTIFY_ID)
                }
            }''')

# ============ 6. LoginActivity：123 渐变文字在布局完成后设置 ============
patch(LOGIN,
'''        val logo1 = TextView(this).apply {
            text = "123"
            setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(30).toFloat())
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = -0.017f
        }
        logo1.post {
            logo1.paint.shader = LinearGradient(
                0f, 0f, logo1.width.toFloat(), logo1.height.toFloat(),
                cPrimary, cPrimary2, Shader.TileMode.CLAMP
            )
        }''',
'''        val logo1 = TextView(this).apply {
            text = "123"
            setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(30).toFloat())
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = -0.017f
        }
        // 原版 .login-logo：123 为主色渐变（background-clip:text），云盘 span 为普通文字色
        logo1.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) {
                (v as TextView).paint.shader = LinearGradient(
                    0f, 0f, v.width.toFloat(), v.height.toFloat(),
                    cPrimary, cPrimary2, Shader.TileMode.CLAMP
                )
                v.invalidate()
            }
        }''')

# ============ 7. PanApi.sendPwdVcode：补 traceless 检查（原版完整逻辑） ============
patch(PANAPI,
'''                if (d != null && d.optInt("code", -1) == 0) {
                    val dd = d.optJSONObject("data")
                    if (dd != null && dd.optBoolean("VerifyUser", false)) {
                        cb(false, "验证失败，请重试")
                    } else {
                        cb(true, "验证码已发送")
                    }
                } else next()''',
'''                if (d != null && d.optInt("code", -1) == 0) {
                    val dd = d.optJSONObject("data")
                    if (dd != null && dd.optBoolean("VerifyUser", false)) {
                        cb(false, "验证失败，请重试")
                        return@post
                    }
                    val tc = dd?.optJSONObject("traceless")?.optInt("code", 0) ?: 0
                    if (tc != 0 && tc != 200) {
                        cb(false, "安全验证未通过，请重试")
                        return@post
                    }
                    cb(true, "验证码已发送")
                } else next()''')

# ============ 8. Tasks：下载落盘到 Download/123云盘（原版 downloadRelPath） ============
patch(TASKS,
'''                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, t.name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }''',
'''                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, t.name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                    // 原版落盘 Download/<downloadSubDir>（默认 123云盘）
                    put(MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/" + Session.downloadSubDir)
                }''')

print("ALL OK")
