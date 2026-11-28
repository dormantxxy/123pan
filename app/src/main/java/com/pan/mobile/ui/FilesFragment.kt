package com.pan.mobile.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.activity.result.contract.ActivityResultContracts
import com.pan.mobile.AudioPreviewActivity
import com.pan.mobile.ImagePreviewActivity
import com.pan.mobile.OfficePreviewActivity
import com.pan.mobile.PdfPreviewActivity
import com.pan.mobile.R
import com.pan.mobile.TextPreviewActivity
import com.pan.mobile.VideoPreviewActivity
import com.pan.mobile.XlsxPreviewActivity
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.Downloader
import com.pan.mobile.net.PanApi
import com.pan.mobile.net.Tasks
import com.pan.mobile.net.UploadManager

/**
 * 文件页（对应原版 view-files）
 *
 * 布局自上而下：面包屑 / 列表（下拉刷新 + 空态）
 * 底部悬浮工具栏 #file-toolbar：整理 · 上传 · 新建 · 去重
 *   —— 位置 bottom = 底栏 64 + 28 = 92dp；高 58dp；圆角 20dp；玻璃白
 * 底部多选整理栏 #select-toolbar：全选/取消/复制 + 删除/下载/移动（3 列 2 排）
 *
 * 交互（照搬原版）：
 *   长按「文件夹」→ 弹操作菜单；长按「文件」→ 进入整理（多选）
 *   点文件夹进目录；点文件预览
 */
class FilesFragment : Fragment() {

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d + 0.5f).toInt()

    private var dirId = 0L
    private val crumbs = ArrayList<Pair<Long, String>>()

    private lateinit var crumbBar: LinearLayout
    private lateinit var list: RecyclerView
    private lateinit var refresh: SwipeRefreshLayout
    private lateinit var emptyView: TextView
    private lateinit var adapter: FileAdapter
    private lateinit var fileToolbar: LinearLayout
    private lateinit var selectBar: LinearLayout
    private lateinit var pathDisplay: TextView
    private lateinit var sortBtn: ImageView
    private lateinit var sortInline: ImageView
    private lateinit var summaryText: TextView
    private var summaryRow: LinearLayout? = null
    private var crumbRowRef: LinearLayout? = null

    /** 是否处于搜索态（搜索时路径栏隐藏、换成搜索摘要行） */
    private var searching = false
    /** 当前搜索关键字（下拉刷新时重新搜索，不回到根目录） */
    private var searchKeyword = ""
    /** 搜索排序只作用于搜索界面，不写全局 pan_sort */
    private var sSortBy = "file_name"
    private var sSortDir = "asc"

    /** 排序偏好（原版 pan_sort：by / dir / view） */
    private var sortBy = "file_name"
    private var sortDir = "asc"
    private var grid = false

    private var selectMode = false

    /** 自写原生文件选择器：选择文件（不依赖系统文件管理器） */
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

    /** SAF 选择多个文件 → 加入上传队列（原版 pickUploadFiles / #upload-input multiple） */
    private val pickFiles = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNullOrEmpty() || !isAdded) return@registerForActivityResult
        uris.forEach { u -> runCatching { UploadManager.addFile(requireContext(), u, dirId) } }
        toast("已加入上传任务 " + uris.size + " 项")
    }

    /** SAF 选择文件夹 → 递归遍历并入上传队列（原版 pickFolderForUpload / bridge.pickFolderForUpload） */
    private val pickFolder = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null || !isAdded) return@registerForActivityResult
        uploadTree(uri)
    }

    private val ui = Handler(Looper.getMainLooper())

    /**
     * 目录滚动位置记忆（用户要求）：
     *   · 只有「后退 / 点上层面包屑」才恢复原位（后退一次或连续后退几次都保留）；
     *   · 从上级重新点进某个目录 = 全新会话 → 必须先 forgetScroll 掉旧记录，从顶部开始；
     *   · 下拉刷新 → 记录作废，直接回顶部。
     */
    private val scrollPos = HashMap<Long, Int>()
    private val scrollOff = HashMap<Long, Int>()

    /** 丢弃某个目录的位置记录（下次进入 = 全新会话） */
    private fun forgetScroll(id: Long) {
        scrollPos.remove(id)
        scrollOff.remove(id)
    }

    /** 全部作废（双击主页回主目录） */
    private fun forgetAllScroll() {
        scrollPos.clear()
        scrollOff.clear()
    }

    private fun saveScroll() {
        if (!::list.isInitialized) return
        val lm = list.layoutManager as? LinearLayoutManager ?: return
        val pos = lm.findFirstVisibleItemPosition()
        if (pos >= 0) {
            scrollPos[dirId] = pos
            val v = lm.findViewByPosition(pos)
            scrollOff[dirId] = v?.top ?: 0
        }
    }

    private fun restoreScroll(id: Long) {
        val pos = scrollPos[id] ?: return
        val lm = list.layoutManager as? LinearLayoutManager ?: return
        if (pos <= 0) {
            list.post { list.scrollToPosition(0) }
            return
        }
        val off = scrollOff[id] ?: 0
        list.post { lm.scrollToPositionWithOffset(pos, off) }
        list.post { lm.scrollToPositionWithOffset(pos, off) }   // 兜底：布局未完成时再设一次
    }

    /** 递归遍历原生文件夹，逐文件加入上传队列（保留目录结构；根文件夹名作为云端第一层） */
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
     * 递归遍历 SAF 树，逐文件加入上传队列（保留目录结构）。
     * 关键：根文件夹名作为云端第一层目录 —— 选文件夹 F 上传 → 新建 F 目录，
     * 文件（含子目录）都放进 F 内，而不是平铺到当前目录。
     */
    private fun uploadTree(treeUri: Uri) {
        val ctx = requireContext()
        UploadManager.clearDirCache()   // 新批次：清空目录 id 缓存，避免复用已删除目录
        val rootName = treeDisplayName(ctx, treeUri)   // 根文件夹名 → 第一层目录
        Thread {
            var count = 0
            try {
                fun walk(docId: String, rel: String) {
                    val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                    ctx.contentResolver.query(
                        childUri,
                        arrayOf(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE,
                            DocumentsContract.Document.COLUMN_SIZE
                        ), null, null, null
                    )?.use { cur ->
                        while (cur.moveToNext()) {
                            val id = cur.getString(0)
                            val name = cur.getString(1) ?: "file"
                            val mime = cur.getString(2)
                            val size = if (cur.isNull(3)) 0L else cur.getLong(3)
                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                walk(id, if (rel.isEmpty()) name else "$rel/$name")
                            } else {
                                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                                val r = rel
                                ui.post {
                                    if (isAdded) {
                                        runCatching {
                                            UploadManager.addSafFile(ctx, docUri, name, size, dirId, treeUri.toString(), r)
                                        }
                                    }
                                }
                                count++
                            }
                        }
                    }
                }
                walk(DocumentsContract.getTreeDocumentId(treeUri), rootName)
            } catch (t: Throwable) {
                ui.post { if (isAdded) toast("文件夹读取失败：" + (t.message ?: "")) }
            }
            val n = count
            ui.post { if (isAdded) toast("已加入上传任务 $n 项") }
        }.start()
    }

    /** 获取 SAF 树根文件夹的显示名（作为上传后的第一层目录名） */
    private fun treeDisplayName(ctx: Context, treeUri: Uri): String {
        var result = ""
        try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            ctx.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getString(0)
                    if (!n.isNullOrEmpty()) result = n
                }
            }
            if (result.isEmpty()) {
                val p = docId.lastIndexOf(':')
                val tail = if (p >= 0) docId.substring(p + 1) else docId
                result = tail.substringAfterLast('/').ifEmpty { "文件夹" }
            }
        } catch (t: Throwable) {
            result = "文件夹"
        }
        return result
    }

    /** 原版 toolState：off/on —— 只有 on（长按主页开启）时列表滑动才会唤出/收起 */
    private var toolState = "off"

    private var dlProgress: Dialogs.Progress? = null
    private val dlQueue = ArrayList<PanFile>()
    private var dlIndex = 0

    override fun onCreateView(inflater: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        val ctx = requireContext()
        val root = FrameLayout(ctx).apply { setBackgroundColor(0xFFF0F2F8.toInt()) }

        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // ---- #files-header：白底、padding 0 16 4、圆角 0 0 20 20 ----
        // 用户要求：全部文件+排序按钮所在布局用透明背景（移除白底）
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), 0, dp(16f), dp(4f))
        }
        val crumbRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        crumbRowRef = crumbRow
        val hs = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(0x00000000)
        }
        crumbBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0x00000000)
        }
        hs.addView(crumbBar, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        crumbRow.addView(hs, LinearLayout.LayoutParams(0, dp(25f), 1f))

        // 用户要求：路径右侧不再显示路径胶囊（#path-display）→ 直接不加入布局
        pathDisplay = TextView(ctx).apply {
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(10f), 0, dp(10f), 0)
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(12f).toFloat()
            }
            text = "全部文件"
        }
        pathDisplay.visibility = View.GONE

        sortBtn = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_sort)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            isClickable = true
            setOnClickListener { openSortPop(sortBtn) }
        }
        crumbRow.addView(sortBtn, LinearLayout.LayoutParams(dp(25f), dp(25f)).apply {
            leftMargin = dp(16f)
        })
        header.addView(crumbRow, LinearLayout.LayoutParams(MATCH, dp(25f)))

        // #search-summary-container：搜索中才显示
        //   .search-summary  12px var(--text-secondary) 500；flex + space-between + gap 10
        //   .sort-inline     25×25 radius 8，图标 18
        val sRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        summaryRow = sRow
        summaryText = TextView(ctx).apply {
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        sRow.addView(summaryText, LinearLayout.LayoutParams(0, WRAP, 1f))
        sortInline = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_sort)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            isClickable = true
            setOnClickListener { openSortPop(sortInline) }
        }
        sRow.addView(sortInline, LinearLayout.LayoutParams(dp(25f), dp(25f)))
        header.addView(sRow, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))

        // ---- 列表 + 空态 ----
        val box = FrameLayout(ctx)
        refresh = SwipeRefreshLayout(ctx)
        list = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            setBackgroundColor(0xFFF0F2F8.toInt())
            setPadding(dp(16f), dp(6f), dp(16f), dp(108f))
            clipToPadding = false
        }
        adapter = FileAdapter({ f -> onItemClick(f) }, { f -> onItemLong(f) }, { f -> onIconClick(f) })
        list.adapter = adapter
        refresh.addView(list, FrameLayout.LayoutParams(MATCH, MATCH))
        // 下拉刷新：搜索态→重新刷新当前搜索内容；普通态→刷新当前目录，列表回顶部
        refresh.setOnRefreshListener {
            if (selectMode) exitSelect()
            if (searching) {
                doSearch(searchKeyword)
            } else {
                refresh.isRefreshing = true
                forgetScroll(dirId)   // 下拉刷新：位置作废，回到顶部
                load(dirId, restore = false)
            }
        }
        box.addView(refresh, FrameLayout.LayoutParams(MATCH, MATCH))

        emptyView = TextView(ctx).apply {
            text = "加载中..."
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            visibility = View.GONE
        }
        box.addView(emptyView, FrameLayout.LayoutParams(MATCH, MATCH))
        col.addView(box, LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        // ---- 底部悬浮工具栏 ----
        fileToolbar = buildToolbar(ctx)
        root.addView(fileToolbar, FrameLayout.LayoutParams(WRAP, dp(58f)).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(92f)
        })

        // ---- 多选整理栏（长按文件 → 6 按钮：全选/取消/复制 + 删除/下载/移动）----
        selectBar = buildSelectBar(ctx)
        root.addView(selectBar, FrameLayout.LayoutParams(MATCH, WRAP).apply {
            gravity = Gravity.BOTTOM
            bottomMargin = dp(92f)
            leftMargin = dp(18f)
            rightMargin = dp(18f)
        })
        selectBar.visibility = View.GONE

        loadSortPref()
        applyViewMode()
        crumbs.clear()
        crumbs.add(0L to "全部文件")
        renderCrumbs()
        load(0L)
        setToolbarVisible(false)   // 原版：进文件页时工具栏默认收起
        bindToolbarSwipe()
        return root
    }

    /**
     * 悬浮工具栏收放（用户要求：只能通过长按主页显示；点空白/列表关闭；上滑关闭；不再下滑唤出）
     */
    private fun bindToolbarSwipe() {
        var sy = 0f
        var tracking = false
        list.setOnTouchListener(object : View.OnTouchListener {
            override fun onTouch(v: View?, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        tracking = true
                        sy = e.y
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!tracking) return false
                        tracking = false
                        val dy = e.y - sy
                        if (toolState == "on") {
                            // 上滑关闭；轻点（无位移）也算点击空白 → 关闭
                            if (dy < -dp(40f) || Math.abs(dy) < dp(8f)) hideToolbar()
                        }
                    }
                }
                return false
            }
        })
    }

    // ==================== 底部悬浮工具栏 ====================

    private fun buildToolbar(ctx: Context): LinearLayout {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = glass(ctx, 20f)
            setPadding(dp(12f), 0, dp(12f), 0)
            minimumWidth = dp(220f)
            alpha = 1f
        }
        bar.addView(toolBtn(ctx, R.drawable.ic_tool_organize, "整理") { enterSelect(null) })
        bar.addView(separator(ctx))
        bar.addView(toolBtn(ctx, R.drawable.ic_tool_upload, "上传") { uploadChoice() })
        bar.addView(separator(ctx))
        bar.addView(toolBtn(ctx, R.drawable.ic_tool_newfolder, "新建") { doNewFolder() })
        bar.addView(separator(ctx))
        bar.addView(toolBtn(ctx, R.drawable.ic_tool_dedupe, "去重") { doDedupe() })
        return bar
    }

    /** 上传：先选内容（文件/文件夹）—— 1:1 原版 showUploadChoice */
    private fun uploadChoice() {
        hideToolbar()
        val path = crumbs.lastOrNull()?.second ?: "全部文件"
        Dialogs.uploadChoice(
            requireContext(), path,
            onFiles = { pickNativeFiles.launch(FilePickerActivity.intent(requireContext(), FilePickerActivity.MODE_FILES)) },
            onFolder = { pickNativeFolder.launch(FilePickerActivity.intent(requireContext(), FilePickerActivity.MODE_FOLDER)) }
        )
    }

    /** 去重：递归扫描当前目录（1:1 原版 dedupeStart(null)） */
    private fun doDedupe() {
        hideToolbar()
        DedupeDialog.show(requireContext(), dirId) {
            if (isAdded) {
                saveScroll()
                load(dirId)
            }
        }
    }

    private fun toolBtn(ctx: Context, iconRes: Int, label: String, onClick: () -> Unit): LinearLayout {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
            isClickable = true
            setOnClickListener { onClick() }
        }
        val ic = ImageView(ctx).apply { setImageResource(iconRes) }
        col.addView(ic, LinearLayout.LayoutParams(dp(22f), dp(22f)))
        val tv = TextView(ctx).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 10f * d)
            setTextColor(0xFF6B7A8F.toInt())
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        col.addView(tv, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(2f) })
        return col
    }

    private fun separator(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(0xFFE8ECF3.toInt())
    }.also {
        it.layoutParams = LinearLayout.LayoutParams(dp(1f), dp(28f))
    }

    /**
     * 底部悬浮工具栏显隐 —— 对齐原版：
     *   长按底栏「主页」500ms → showToolbar()（+ 震动）
     *   列表上滑 >40dp → 收起；下滑 >40dp → 展开（仅 toolState=on 时生效）
     *   切页 / 返回 / 进入整理 → 收起
     */
    fun showToolbar() {
        if (toolState != "on") toolState = "on"
        setToolbarVisible(true)
    }

    /** 立即收起（无动画，避免切 tab/进文件夹时闪现） */
    fun hideToolbar() {
        toolState = "off"
        if (!::fileToolbar.isInitialized) return
        val v = fileToolbar
        v.animate().cancel()
        v.alpha = 0f
        v.translationY = dp(12f).toFloat()
        v.visibility = View.GONE
    }

    /** 双击「主页」：回主目录 + 列表回到顶部 */
    fun goRoot() {
        if (dirId == 0L && crumbs.size <= 1) return
        forgetAllScroll()
        crumbs.clear()
        crumbs.add(0L to "全部文件")
        dirId = 0L
        renderCrumbs()
        load(0L, restore = false)
        list.scrollToPosition(0)
    }

    /**
     * 返回上一级目录（逐级返回，直到根路径）。
     * @return true=已退到上一级/退出搜索态；false=已在根路径，无需再拦截。
     */
    fun goBack(): Boolean {
        if (!isAdded) return true
        // 搜索态优先：退出搜索恢复列表
        if (searching) {
            doSearch("")
            return true
        }
        // 多选态：先退出多选
        if (selectMode) {
            exitSelect()
            return true
        }
        // 非根目录：退一级（保留上一级滚动位置，用户要求不回到文件头）
        if (crumbs.size > 1) {
            saveScroll()
            crumbs.removeAt(crumbs.size - 1)
            dirId = if (crumbs.isEmpty()) 0L else crumbs.last().first
            renderCrumbs()
            load(dirId, restore = true)     // 后退 → 保留原位
            return true
        }
        return false
    }

    private fun setToolbarVisible(show: Boolean) {
        if (!::fileToolbar.isInitialized) return
        val v = fileToolbar
        v.animate().cancel()
        v.visibility = View.VISIBLE
        v.animate()
            .alpha(if (show) 1f else 0f)
            .translationY(if (show) 0f else dp(12f).toFloat())
            .setDuration(220)
            .withEndAction { if (!show) v.visibility = View.GONE }
            .start()
    }

    // ==================== 多选整理栏 ====================

    private fun refreshSelectBar() {
        if (!selectMode) return
        selectBar.visibility = View.VISIBLE
    }

    fun isSelecting(): Boolean = selectMode

    private fun enterSelect(seed: PanFile?) {
        selectMode = true
        adapter.selectMode = true
        if (seed != null) adapter.toggle(seed)
        selectBar.visibility = View.VISIBLE
        setToolbarVisible(false)
    }

    fun exitSelect() {
        selectMode = false
        adapter.selectMode = false
        selectBar.visibility = View.GONE
    }

    // ---- 多选整理栏：原版 6 按钮（两排三列） ----
    private fun buildSelectBar(ctx: Context): LinearLayout {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(ctx, 22f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }
        val r1 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        r1.addView(stBtn(ctx, "全选", 0) { adapter.selectAll(); refreshSelectBar() }, stLp(0))
        r1.addView(stBtn(ctx, "取消", 0) { exitSelect() }, stLp(1))
        r1.addView(stBtn(ctx, "复制", 0) { copyItems(adapter.selectedItems()) }, stLp(2))
        bar.addView(r1, LinearLayout.LayoutParams(MATCH, WRAP))

        val r2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        r2.addView(stBtn(ctx, "删除", 2) { doDelete(adapter.selectedItems()) }, stLp(0))
        r2.addView(stBtn(ctx, "下载", 0) { downloadAll(adapter.selectedItems()) }, stLp(1))
        r2.addView(stBtn(ctx, "移动", 1) { moveItems(adapter.selectedItems()) }, stLp(2))
        bar.addView(r2, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8f) })
        return bar
    }

    private fun stLp(pos: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, dp(36f), 1f).apply {
            if (pos < 2) rightMargin = dp(8f)
        }

    /** kind：0 普通；1 主色；2 危险 */
    private fun stBtn(ctx: Context, label: String, kind: Int, onClick: () -> Unit): TextView {
        val tv = TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            isClickable = true
            setOnClickListener { onClick() }
            val g = GradientDrawable().apply { cornerRadius = 18f * d }
            when (kind) {
                1 -> {
                    g.setColor(Dialogs.PRIMARY)
                    setTextColor(0xFFFFFFFF.toInt())
                }
                2 -> {
                    g.setColor(0xFFFDECEC.toInt())
                    g.setStroke(dp(1f), 0xFFFDE3E3.toInt())
                    setTextColor(Dialogs.DANGER)
                }
                else -> {
                    g.setColor(0xFFFFFFFF.toInt())
                    g.setStroke(dp(1f), 0xFFE8ECF3.toInt())
                    setTextColor(0xFF6B7A8F.toInt())
                }
            }
            background = g
        }
        return tv
    }

    // ==================== 列表交互 ====================

    /** 点击名称/空白区：文件 → 操作菜单；文件夹 → 进入；多选 → 勾选 */
    private fun onItemClick(f: PanFile) {
        if (selectMode) {
            adapter.toggle(f)
            if (adapter.selectedCount == 0) exitSelect()
            return
        }
        if (f.isDir) {
            openDir(f)
        } else {
            // 点名字 = 弹操作菜单（压缩包也一样，不再直接进云解压）
            // 预览统一走「点头像」（包括 zip → 云解压）
            vibrate(20)      // 点击名字弹 8 按钮弹窗 → 震动（用户要求）
            showSheet(f)
        }
    }

    /** 点击头像（图标）：可预览 → 预览；不可预览 → 操作菜单（同长按文件夹） */
    private fun onIconClick(f: PanFile) {
        if (selectMode) {
            adapter.toggle(f)
            if (adapter.selectedCount == 0) exitSelect()
            return
        }
        if (f.isDir) {
            openDir(f)
        } else {
            if (isPreviewable(f)) {
                openPreview(f)                       // 可预览 → 点头像直接预览
            } else {
                vibrate(20)                          // 不可预览 → 头像弹 8 按钮弹窗 + 震动
                showSheet(f)
            }
        }
    }

    private fun openDir(f: PanFile) {
        hideToolbar()                   // 进入文件夹关闭悬浮工具栏（用户要求）
        adapter.highlightId = -1L       // 普通导航清除高亮
        saveScroll()                    // 保存当前目录滚动位置，返回时恢复（原版 snapshotDir）
        dirId = f.fileId
        crumbs.add(f.fileId to f.name)
        renderCrumbs()
        load(dirId, restore = false)    // 从顶部开始
    }

    private fun isPreviewable(f: PanFile): Boolean {
        val ext = f.ext
        val officeOk = ext == "docx" || ext == "wps" || ext == "pptx" || ext == "xlsx" || ext == "xls"
        return ext in PanFile.EXT_IMAGE || ext in PanFile.EXT_VIDEO ||
            ext in PanFile.EXT_TEXT || ext in PanFile.EXT_AUDIO ||
            ext in PanFile.EXT_PDF || officeOk ||
            isArchiveName(f.name)
    }

    /** 原版 isArchOtherExt：zip/rar/7z/tar/gz/bz2/cab/arj/lzh/ace/iso/tgz + tar.* */
    private fun isArchiveName(name: String): Boolean {
        val n = name.lowercase()
        if (n.endsWith(".tar.gz") || n.endsWith(".tar.bz2") || n.endsWith(".tar.xz")) return true
        val e = n.substringAfterLast('.', "")
        return e in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "cab", "arj", "lzh", "ace", "iso", "tgz")
    }

    private fun onItemLong(f: PanFile) {
        if (selectMode) {
            adapter.toggle(f)
            if (adapter.selectedCount == 0) exitSelect()
            return
        }
        // 原版：长按震动 30ms（文件夹 → 8 按钮弹窗；文件 → 整理栏 6 按钮）
        vibrate(30)
        if (f.isDir) showSheet(f) else enterSelect(f)
    }

    /**
     * 预览：先取下载直链，再按扩展名分流到原生预览页。
     * 图片 / 视频 / 文本 已接；音频与文档（pdf、office）待接。
     */
    private fun openPreview(f: PanFile) {
        val ctx = requireContext()
        val ext = f.ext
        // 压缩包：原版 previewArchiveOther —— 云解压协议，不需要下载直链
        if (isArchiveName(f.name)) {
            hideToolbar()
            ZipPreviewActivity.start(ctx, f.fileId, f.name, dirId)
            return
        }
        val kind = when {
            ext in PanFile.EXT_IMAGE -> "图片"
            ext in PanFile.EXT_VIDEO -> "视频"
            ext in PanFile.EXT_TEXT -> "文本"
            ext in PanFile.EXT_AUDIO -> "音频"
            ext in PanFile.EXT_PDF -> "PDF"
            ext == "docx" || ext == "wps" -> "文档"
            ext == "xlsx" || ext == "xls" -> "表格"
            ext == "pptx" -> "演示"
            else -> ""
        }
        // 只有标注可预览的类型才给预览（其余类型点击走操作菜单）
        if (kind.isEmpty()) return
        hideToolbar()
        toast("正在获取" + kind + "预览链接…")
        PanApi.downloadUrl(f) { url, err ->
            if (!isAdded) return@downloadUrl
            if (url.isNullOrEmpty()) {
                toast(if (err.isNullOrEmpty()) "预览失败" else err)
                return@downloadUrl
            }
            when {
                ext in PanFile.EXT_IMAGE -> ImagePreviewActivity.start(ctx, url, f.name)
                ext in PanFile.EXT_VIDEO -> VideoPreviewActivity.start(ctx, url, f.name)
                ext in PanFile.EXT_TEXT -> TextPreviewActivity.start(ctx, url, f.name, dirId)
                ext in PanFile.EXT_AUDIO -> AudioPreviewActivity.start(ctx, url, f.name)
                ext in PanFile.EXT_PDF -> PdfPreviewActivity.start(ctx, url, f.name)
                ext == "docx" || ext == "wps" || ext == "pptx" ->
                    OfficePreviewActivity.start(ctx, url, f.name, ext, dirId)
                ext == "xlsx" || ext == "xls" ->
                    XlsxPreviewActivity.start(ctx, url, f.name, ext, dirId)
                else -> notYet("该类型预览")
            }
        }
    }

    /** 操作菜单：原版 8 项、两排（下载/分享/重命名/详细信息 + 移动/复制/删除/去重） */
    /** 操作菜单（长按文件夹）：原版 8 项（下载/分享/重命名/详细信息 + 移动/复制/删除/去重） */
    private fun showSheet(f: PanFile) {
        hideToolbar()   // 打开其他界面时关闭悬浮工具栏（用户要求）
        Dialogs.sheet(
            requireContext(), f.name,
            listOf(
                Dialogs.SheetItem("下载") { downloadAll(listOf(f)) },
                Dialogs.SheetItem("分享") { doShare(listOf(f)) },
                Dialogs.SheetItem("重命名") { doRename(f) },
                Dialogs.SheetItem("详细信息") { showDetail(f) },
                Dialogs.SheetItem("移动") { moveItems(listOf(f)) },
                Dialogs.SheetItem("复制") { copyItems(listOf(f)) },
                Dialogs.SheetItem("删除", 2) { doDelete(listOf(f)) },
                Dialogs.SheetItem("去重") { doDedupeFor(f) }
            )
        )
    }

    /** 去重（单个对象）：文件夹 → 递归扫该文件夹；文件 → 扫当前目录（原版 dedupeStart(item)） */
    private fun doDedupeFor(f: PanFile) {
        val root = if (f.isDir) f.fileId else dirId
        DedupeDialog.show(requireContext(), root) {
            if (isAdded) {
                saveScroll()
                load(dirId)
            }
        }
    }

    private fun notYet(name: String) = toast(name + "功能开发中")

    // ==================== 分享 / 移动 / 复制 / 去重 ====================

    /** 分享：原版 #share-config-modal（有效期 + 分享形式 + 自定义提取码）1:1 */
    private fun doShare(items: List<PanFile>) {
        if (items.isEmpty()) {
            toast("请先选择要分享的文件")
            return
        }
        ShareConfigDialog.show(requireContext(), items)
        if (selectMode) exitSelect()
    }

    /** 移动：原版 #move-picker + POST /b/api/file/mod_pid */
    private fun moveItems(items: List<PanFile>) {
        if (items.isEmpty()) {
            toast("请先选择要移动的文件")
            return
        }
        hideToolbar()
        MovePickerDialog.show(
            requireContext(), "移动文件",
            "选择要把文件移动到的文件夹（点击「确定移动」移入当前目录）", "确定移动", items
        ) { target ->
            PanApi.move(items.map { it.fileId }, target) { ok, msg ->
                if (!isAdded) return@move
                if (ok) {
                    toast("已移动")
                    if (selectMode) exitSelect()
                    saveScroll()
                    load(dirId)
                } else {
                    toast(if (msg.isEmpty()) "移动失败" else msg)
                }
            }
        }
    }

    /** 复制：原版用「临时分享 + 转存」实现（doCopyViaShare） */
    private fun copyItems(items: List<PanFile>) {
        if (items.isEmpty()) {
            toast("请先选择要复制的文件")
            return
        }
        hideToolbar()
        MovePickerDialog.show(
            requireContext(), "复制到",
            "选择要复制到的文件夹（点「确定复制」复制到当前目录）", "确定复制", items
        ) { target ->
            toast("正在复制…")
            PanApi.copyTo(items, target) { ok, msg ->
                if (!isAdded) return@copyTo
                if (ok) {
                    toast("已复制")
                    if (selectMode) exitSelect()
                    saveScroll()
                    load(dirId)
                } else {
                    toast(if (msg.isEmpty()) "复制失败" else msg)
                }
            }
        }
    }

    private fun doRename(f: PanFile) {
        Dialogs.input(requireContext(), "重命名", f.name, "请输入新名称") { name ->
            PanApi.rename(f.fileId, name) { ok, msg ->
                if (!isAdded) return@rename
                if (ok) {
                    toast("重命名成功")
                    saveScroll()
                    load(dirId)
                } else {
                    toast(if (msg.isEmpty()) "重命名失败" else msg)
                }
            }
        }
    }

    private fun doDelete(target: List<PanFile>) {
        if (target.isEmpty()) {
            toast("请先选择要删除的文件")
            return
        }
        val msg = if (target.size == 1) "确认删除「${target[0].name}」？"
        else "确认删除选中的 ${target.size} 项？（移入回收站）"
        Dialogs.confirm(requireContext(), msg, danger = true, okText = "删除") {
            PanApi.trash(target.map { it.fileId }) { ok, m ->
                if (!isAdded) return@trash
                if (ok) {
                    toast("已移入回收站")
                    if (selectMode) exitSelect()
                    saveScroll()
                    load(dirId)
                } else {
                    toast(if (m.isEmpty()) "删除失败" else m)
                }
            }
        }
    }

    private fun doNewFolder() {
        Dialogs.input(requireContext(), "新建文件夹", "", "请输入文件夹名称", okText = "创建") { name ->
            PanApi.mkdir(dirId, name) { ok, msg ->
                if (!isAdded) return@mkdir
                if (ok) {
                    toast("文件夹已创建")
                    saveScroll()
                    load(dirId)
                } else {
                    toast(if (msg.isEmpty()) "创建失败" else msg)
                }
            }
        }
    }

    private fun showDetail(f: PanFile) {
        val rows = ArrayList<Pair<String, String>>()
        rows.add("名称" to f.name)
        rows.add("类型" to if (f.isDir) "文件夹" else (f.ext.uppercase() + " 文件"))
        rows.add("大小" to if (f.isDir) "—" else PanFile.fmtSize(f.size))
        if (f.updateAt.isNotEmpty()) rows.add("修改时间" to f.updateAt.replace("T", " ").take(19))
        rows.add("文件ID" to f.fileId.toString())
        rows.add("父目录" to f.parentFileId.toString())
        Dialogs.detail(requireContext(), f.name, rows)
    }

    // ==================== 下载 ====================

    private fun downloadAll(target: List<PanFile>) {
        val files = target.filter { !it.isDir }
        if (files.isEmpty()) {
            toast("所选都是文件夹，先转存后再下载")
            return
        }
        // 交给 Tasks 队列（传输页可看到进度、可暂停/续传/取消）
        files.forEach { Tasks.enqueueDownload(requireContext(), it) }
        toast(if (files.size == 1) "已加入下载任务" else "已加入下载任务 ${files.size} 项")
        if (selectMode) exitSelect()
    }

    private fun downloadNext() {
        if (!isAdded) {
            dlProgress?.dismiss()
            dlProgress = null
            return
        }
        if (dlIndex >= dlQueue.size) {
            dlProgress?.dismiss()
            dlProgress = null
            toast("下载完成")
            return
        }
        val f = dlQueue[dlIndex]
        val ctx = requireContext()
        if (dlProgress == null) dlProgress = Dialogs.progress(ctx, "正在下载")
        val tag = if (dlQueue.size > 1) "(${dlIndex + 1}/${dlQueue.size}) " else ""
        dlProgress?.set(0, tag + f.name)
        Downloader.download(ctx, f, { done, total ->
            val p = if (total > 0) ((done * 100) / total).toInt() else 0
            dlProgress?.set(
                p,
                tag + f.name + "\n" + PanFile.fmtSize(done) + " / " + PanFile.fmtSize(total)
            )
        }, { ok, msg ->
            if (ok) {
                if (dlQueue.size == 1) toast("已下载到" + msg)
            } else {
                toast(f.name + " 下载失败：" + msg)
            }
            dlIndex++
            downloadNext()
        })
    }

    // ==================== 数据 ====================

    /** 面包屑（.crumb：13px / padding 2 8 / radius 6；.crumb.active 加粗白底） */
    private fun renderCrumbs() {
        crumbBar.removeAllViews()
        crumbs.forEachIndexed { i, entry ->
            val last = i == crumbs.size - 1
            val tv = TextView(requireContext()).apply {
                text = entry.second
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                if (last) {
                    setTextColor(0xFF1A2332.toInt())
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    background = null   // 用户要求：移除「全部文件」白底
                } else {
                    setTextColor(0xFF6B7A8F.toInt())
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                    background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat() }
                    setOnClickListener {
                        saveScroll()                        // 当前位置留作「后退」用
                        while (crumbs.size > i + 1) crumbs.removeAt(crumbs.size - 1)
                        dirId = entry.first
                        renderCrumbs()
                        load(dirId, restore = true)         // 回到上级 → 保留原位
                    }
                }
                setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
            }
            crumbBar.addView(tv, LinearLayout.LayoutParams(WRAP, WRAP))
            if (!last) {
                crumbBar.addView(TextView(requireContext()).apply {
                    text = "/"
                    setTextColor(0xFF9AA8BB.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                    setPadding(dp(1f), 0, dp(1f), 0)
                }, LinearLayout.LayoutParams(WRAP, WRAP))
            }
        }
        pathDisplay.text = if (crumbs.isEmpty()) "全部文件" else crumbs.last().second
    }

    // ==================== 排序 ====================

    private fun openSortPop(anchor: View) {
        val ctx = context ?: return
        // 搜索界面：排序只作用于当前搜索，不写全局 pan_sort
        if (searching) {
            SortPanel.show(ctx, anchor, grid, persist = false) { pref ->
                sSortBy = pref.by
                sSortDir = pref.dir
                if (isAdded) doSearch(searchKeyword)
            }
            return
        }
        SortPanel.show(ctx, anchor, grid) { pref ->
            sortBy = pref.by
            sortDir = pref.dir
            val gridChanged = grid != pref.grid
            grid = pref.grid
            if (!isAdded) return@show
            if (gridChanged) applyViewMode()
            saveScroll()
            load(dirId)
        }
    }

    /** 从 pan_sort 读取排序偏好（首次进页时调用） */
    private fun loadSortPref() {
        val p = SortPanel.load(requireContext())
        sortBy = p.by
        sortDir = p.dir
        grid = p.grid
    }

    /**
     * 列表 / 平铺切换 —— 对应原版 curViewMode（list | grid）
     *   #file-list.grid: grid-template-columns repeat(3, minmax(0,1fr)); gap 8px; grid-auto-rows 124px
     */
    private fun applyViewMode() {
        val ctx = context ?: return
        if (!::list.isInitialized || !::adapter.isInitialized) return
        adapter.grid = grid
        if (grid) {
            list.layoutManager = androidx.recyclerview.widget.GridLayoutManager(ctx, 3)
            if (list.itemDecorationCount == 0) list.addItemDecoration(GridGap(dp(8f)))
        } else {
            list.layoutManager = LinearLayoutManager(ctx)
            while (list.itemDecorationCount > 0) list.removeItemDecorationAt(0)
        }
        list.setPadding(dp(16f), dp(6f), dp(16f), dp(108f))
    }

    /** 平铺模式的列/行间距（gap 8px；最后一列不加右间距） */
    private inner class GridGap(private val gap: Int) : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(
            out: android.graphics.Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State
        ) {
            val pos = parent.getChildAdapterPosition(view)
            if (pos == RecyclerView.NO_POSITION) return
            out.right = if (pos % 3 == 2) 0 else gap
            out.bottom = gap
        }
    }

    /** 顶栏搜索（原版：搜索时 parentFileId=0，带 SearchData 关键字） */
    fun doSearch(keyword: String) {
        if (!isAdded) return
        if (keyword.isEmpty()) {
            searchKeyword = ""
            setSearching(false)
            load(dirId)
            return
        }
        searchKeyword = keyword
        setSearching(true)
        refresh.isRefreshing = true
        PanApi.fileList(0L, orderBy = sSortBy, orderDir = sSortDir, keyword = keyword) { items, total, err ->
            if (!isAdded) return@fileList
            refresh.isRefreshing = false
            adapter.submit(items)
            val n = if (total > 0) total else items.size.toLong()
            summaryText.text = "搜索「" + keyword + "」共 " + n + " 项"
            if (items.isEmpty()) {
                emptyView.visibility = View.VISIBLE
                emptyView.text = if (err.isNullOrEmpty()) "没有找到相关文件" else err
            } else {
                emptyView.visibility = View.GONE
            }
        }
    }

    /** 切换搜索态：路径栏 ⇄ 搜索摘要行（原版 #breadcrumb-container / #search-summary-container） */
    private fun setSearching(on: Boolean) {
        searching = on
        crumbRowRef?.visibility = if (on) View.GONE else View.VISIBLE
        summaryRow?.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) {
            summaryText.text = ""
            // 退出搜索：顶栏自动清空字符 + 收起键盘（用户要求）
            (activity as? com.pan.mobile.MainActivity)?.clearTopSearch()
        }
    }

    private fun load(parentId: Long, restore: Boolean = true) {
        if (!isAdded) return
        if (searching) setSearching(false)
        PanApi.fileList(parentId, orderBy = sortBy, orderDir = sortDir) { items, _, err ->
            if (!isAdded) return@fileList
            refresh.isRefreshing = false
            if (err != null && items.isEmpty()) {
                emptyView.visibility = View.VISIBLE
                emptyView.text = err
                adapter.submit(emptyList())
                return@fileList
            }
            adapter.submit(items)
            if (items.isEmpty()) {
                emptyView.visibility = View.VISIBLE
                emptyView.text = "此文件夹为空"
            } else {
                emptyView.visibility = View.GONE
            }
            // 滚动定位：高亮跳转 > 后退恢复原位 > 从顶部
            val hi = if (adapter.highlightId > 0) items.indexOfFirst { it.fileId == adapter.highlightId } else -1
            when {
                hi >= 0 -> list.scrollToPosition(hi)
                restore -> restoreScroll(parentId)   // 后退 / 就地重载 → 保留原位
                else -> list.scrollToPosition(0)     // 进目录 / 下拉刷新 → 从顶部
            }
        }
    }

    /**
     * 离线下载完成任务点击跳转（原版 jumpToOfflineFile）：按文件名全盘搜索原位渲染命中项，
     * 面包屑显示所在目录（不显示搜索框/摘要），命中项红字高亮。
     */
    fun jumpToFileByName(name: String) {
        if (!isAdded) return
        setSearching(false)
        crumbRowRef?.visibility = View.VISIBLE
        summaryRow?.visibility = View.GONE
        adapter.highlightName = name
        adapter.highlightId = -1L
        refresh.isRefreshing = true
        PanApi.fileList(0L, orderBy = sortBy, orderDir = sortDir, keyword = name) { items, _, _ ->
            if (!isAdded) return@fileList
            refresh.isRefreshing = false
            if (items.isEmpty()) {
                emptyView.visibility = View.GONE
                toast("未找到文件：" + name)
                return@fileList
            }
            val hit = items.firstOrNull { it.name == name } ?: items[0]
            crumbs.clear()
            crumbs.add(0L to "全部文件")
            val pid = hit.parentFileId
            if (pid != 0L) crumbs.add(pid to name)
            dirId = pid
            renderCrumbs()
            adapter.submit(items)
            emptyView.visibility = View.GONE
            val idx = items.indexOfFirst { it.name == name }
            list.scrollToPosition(if (idx >= 0) idx else 0)
        }
    }

    /**
     * 从传输页点击「已完成任务」跳转：进入该文件所在目录，并红字高亮它。
     */
    fun revealFile(fileId: Long, parentId: Long) {
        if (!isAdded) return
        crumbs.clear()
        crumbs.add(0L to "全部文件")
        if (parentId != 0L) crumbs.add(parentId to "文件所在目录")
        dirId = parentId
        renderCrumbs()
        adapter.highlightId = fileId
        load(parentId)
    }

    /** 从回收站/其他页返回时刷新当前目录（还原后同步刷新主页） */
    fun refreshCurrent() {
        if (!isAdded) return
        load(dirId, restore = false)
    }

    // ==================== 工具 ====================

    private fun glass(ctx: Context, radiusDp: Float): GradientDrawable = GradientDrawable().apply {
        setColor(0xF2FFFFFF.toInt())
        cornerRadius = radiusDp * d
        setStroke(dp(1f), 0x1A0F172A)
    }

    /** 震动（原版 bridge.vibrate；需要 VIBRATE 权限） */
    private fun vibrate(ms: Long) {
        try {
            val vib = requireContext()
                .getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(android.os.VibrationEffect.createOneShot(ms, 90))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(ms)
            }
        } catch (t: Throwable) {
            // 忽略
        }
    }

    private fun toast(s: String) {
        if (isAdded) Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        dlProgress?.dismiss()
        dlProgress = null
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}

/** 文件页刷新标记（回收站还原后刷新主页用） */
object FileState {
    @Volatile var needRefresh = false
}
