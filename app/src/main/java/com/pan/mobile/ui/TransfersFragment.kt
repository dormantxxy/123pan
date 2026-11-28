package com.pan.mobile.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.pan.mobile.R
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.PanApi
import com.pan.mobile.net.Tasks
import com.pan.mobile.net.UploadManager
import org.json.JSONObject

/**
 * 传输页 —— 严格照 index.html 的 #view-transfers 与 style.css 复刻
 *
 *   #view-transfers          padding 0 16 16；列表延伸到底栏下方（底部不再留 108）
 *   .transfer-tabs           bg var(--surface-secondary) #F6F8FC; radius 12; padding 3;
 *                            margin 12 0; border 1px var(--border)
 *   .tt-indicator            白底药丸，宽 (100%-6)/3，随选中项位移
 *   .transfer-tab            flex1；padding 9 0；14px；active → #4F7CFF 600
 *   .transfer-group-head     进行中 / 已完成 分组标题
 *   .transfer-card           padding 12 14；radius 22；白底
 *   .transfer-progress       h3 圆角2 bg var(--border)；填充主色渐变
 *   #offline-panel           .offline-tip / .offline-input / .offline-go
 *
 * 页面：三页横向 ViewPager2（下载 / 上传 / 离线下载），跟手左右滑动切换。
 * 数据源：下载 = net/Tasks，上传 = net/UploadManager，离线 = api.123278.com。
 * 已完成任务点击 → 打开本地文件（旧版 bridge.openFile → openDownloadedFile）。
 */
class TransfersFragment : Fragment() {

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d + 0.5f).toInt()

    private val tabNames = listOf("下载", "上传", "离线下载")
    private var sel = 0

    private lateinit var tabsBox: FrameLayout
    private lateinit var indicator: View
    private lateinit var tabsRow: LinearLayout
    private lateinit var tabViews: List<TextView>
    private lateinit var pager: ViewPager2

    /** 下载页（第一页） */
    private lateinit var dlList: RecyclerView
    private lateinit var dlEmpty: TextView
    /** 上传页（第二页） */
    private lateinit var upList: RecyclerView
    private lateinit var upEmpty: TextView
    /** 离线下载页（第三页） */
    private lateinit var offlineBox: LinearLayout
    private lateinit var offlineDoneList: LinearLayout
    private lateinit var offlineScroll: ScrollView
    private lateinit var offlineResult: TextView
    private lateinit var offlineInput: EditText
    private lateinit var offlineEmpty: TextView

    private lateinit var dlAdapter: RowAdapter
    private lateinit var upAdapter: RowAdapter

    private val onTasks: () -> Unit = { if (isAdded) refresh() }

    /** 统一展示模型：下载（Tasks）与上传（UploadManager）共用一套卡片 */
    private class Row(
        val id: Long,
        val name: String,
        val size: Long,
        val done: Long,
        val status: String,
        val speed: Long,
        val kind: Int,      // 0 下载 1 上传
        val fileId: Long = 0L,
        val parentFileId: Long = 0L,
        val disk: String = ""   // 跨盘下载网盘类型(lanzou/quark/uc)，非跨盘为空
    ) {
        val progress: Int get() = if (size > 0) ((done * 100) / size).toInt().coerceIn(0, 100) else 0

        val active: Boolean
            get() = status == "下载中" || status == "上传中" ||
                status == "等待中" || status == "已暂停"
    }

    /** 列表项：分组标题 或 任务卡片 */
    private sealed class Item {
        class Head(val active: Boolean, val count: Int, val pausedN: Int, val kind: Int) : Item()
        class Card(val row: Row) : Item()
    }

    override fun onCreateView(inflater: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF0F2F8.toInt())
            // 用户要求：列表拓展到底栏下方，不再留 108 的大底空
            setPadding(dp(16f), 0, dp(16f), 0)
        }

        // ---- .transfer-tabs ----
        tabsBox = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                setColor(0xFFF6F8FC.toInt())
                cornerRadius = dp(12f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
        }
        indicator = View(ctx).apply {
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(12f).toFloat()
            }
        }
        tabsRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        tabViews = tabNames.mapIndexed { i, t ->
            TextView(ctx).apply {
                text = t
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
                setPadding(0, dp(9f), 0, dp(9f))
                setOnClickListener { pager.setCurrentItem(i, true) }
            }
        }
        tabViews.forEach { tabsRow.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        tabsBox.addView(indicator, FrameLayout.LayoutParams(0, dp(40f)))
        tabsBox.addView(tabsRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(tabsBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12f)
            bottomMargin = dp(12f)
        })

        // ---- 三页内容 ----
        dlAdapter = RowAdapter()
        upAdapter = RowAdapter()

        // 下载页
        val dlBox = FrameLayout(ctx)
        dlList = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            adapter = dlAdapter
            setBackgroundColor(0x00000000)
            clipToPadding = false
            // 用户要求：列表底部留空白（底栏 64+12+额外），最后一个文件可滚出底栏操作
            setPadding(0, 0, 0, dp(112f))
        }
        dlBox.addView(dlList, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dlEmpty = TextView(ctx).apply {
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            text = "暂无下载任务"
            visibility = View.GONE
        }
        dlBox.addView(dlEmpty, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 上传页
        val upBox = FrameLayout(ctx)
        upList = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            adapter = upAdapter
            setBackgroundColor(0x00000000)
            clipToPadding = false
            setPadding(0, 0, 0, dp(112f))
        }
        upBox.addView(upList, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        upEmpty = TextView(ctx).apply {
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            text = "暂无上传任务"
            visibility = View.GONE
        }
        upBox.addView(upEmpty, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 离线下载页
        offlineBox = buildOffline(ctx)

        // ViewPager2：跟手左右滑动切换三页
        pager = ViewPager2(ctx).apply {
            orientation = ViewPager2.ORIENTATION_HORIZONTAL
            adapter = SimplePageAdapter(listOf(dlBox, upBox, offlineBox))
            offscreenPageLimit = 1
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(pos: Int) {
                    select(pos)
                }
            })
        }
        root.addView(pager, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // 到最左/最右时不要过度滚动拉伸（用户要求）
        pager.post {
            runCatching {
                (pager.getChildAt(0) as? androidx.recyclerview.widget.RecyclerView)?.overScrollMode = View.OVER_SCROLL_NEVER
            }
        }

        select(0)
        return root
    }

    /** 简单三页适配器：每页一个固定 View */
    private class SimplePageAdapter(private val pages: List<View>) : RecyclerView.Adapter<SimplePageAdapter.VH>() {
        class VH(v: View) : RecyclerView.ViewHolder(v)
        override fun getItemCount(): Int = pages.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = pages[viewType]
            v.layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            return VH(v)
        }
        override fun onBindViewHolder(holder: VH, position: Int) {}
        override fun getItemViewType(position: Int): Int = position
    }

    override fun onStart() {
        super.onStart()
        Tasks.addListener(onTasks)
        UploadManager.addListener(onTasks)
        refresh()
    }

    override fun onStop() {
        super.onStop()
        Tasks.removeListener(onTasks)
        UploadManager.removeListener(onTasks)
    }

    private fun select(i: Int) {
        sel = i
        tabViews.forEachIndexed { idx, tv ->
            val on = idx == i
            tv.setTextColor(if (on) 0xFF4F7CFF.toInt() else 0xFF6B7A8F.toInt())
            tv.typeface = Typeface.create(Typeface.DEFAULT, if (on) Typeface.BOLD else Typeface.NORMAL)
        }
        tabsBox.post {
            val w = tabsBox.width - dp(6f)
            if (w > 0) {
                val one = w / 3
                (indicator.layoutParams as? FrameLayout.LayoutParams)?.let { p ->
                    p.width = one
                    p.height = if (tabsRow.height > 0) tabsRow.height else dp(40f)
                    p.leftMargin = 0
                    indicator.layoutParams = p
                }
                indicator.translationX = (one * i).toFloat()
                indicator.animate().translationX((one * i).toFloat()).setDuration(300).start()
            }
        }
        if (i == 2) loadOfflineDone(false)
        refresh()
    }

    // ==================== 列表刷新 ====================

    private fun refresh() {
        if (!isAdded) return
        if (sel == 2) return
        val rows = ArrayList<Row>()
        if (sel == 0) {
            Tasks.downloads().filter { !(it.st == Tasks.St.FAILED && it.err == "已取消") }.forEach { t ->
                val st = when (t.st) {
                    Tasks.St.QUEUED -> "等待中"
                    Tasks.St.RUNNING -> "下载中"
                    Tasks.St.PAUSED -> "已暂停"
                    Tasks.St.DONE -> "已完成"
                    Tasks.St.FAILED -> "失败" + (t.err?.let { "：" + it } ?: "")
                }
                rows.add(Row(t.id, t.name, t.size, t.done, st, t.speed, 0, t.fileId, t.parentFileId, if (t.cross) t.disk else ""))
            }
        } else {
            UploadManager.list.filter { !(u2cancelled(it)) }.forEach { u ->
                val st = when (u.st) {
                    UploadManager.St.QUEUED -> "等待中"
                    UploadManager.St.RUNNING -> "上传中"
                    UploadManager.St.PAUSED -> "已暂停"
                    UploadManager.St.DONE -> "已完成"
                    UploadManager.St.FAILED -> "失败" + (u.err?.let { "：" + it } ?: "")
                }
                rows.add(Row(u.id, u.name, u.size, u.done, st, u.speed, 1, 0L, 0L))
            }
        }

        val active = ArrayList<Row>()
        val done = ArrayList<Row>()
        rows.forEach { (if (it.active) active else done).add(it) }
        val items = ArrayList<Item>()
        if (active.isNotEmpty()) {
            val pausedN = active.count { it.status == "已暂停" }
            items.add(Item.Head(true, active.size, pausedN, sel))
            active.forEach { items.add(Item.Card(it)) }
        }
        if (done.isNotEmpty()) {
            items.add(Item.Head(false, done.size, 0, sel))
            done.forEach { items.add(Item.Card(it)) }
        }

        if (sel == 0) {
            dlAdapter.submit(items)
            dlEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
            dlList.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        } else {
            upAdapter.submit(items)
            upEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
            upList.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun u2cancelled(u: UploadManager.Up): Boolean = u.st == UploadManager.St.FAILED && u.err == "已取消"

    private fun onRowAction(row: Row, act: String) {
        val ctx = requireContext()
        if (row.kind == 0) {
            when (act) {
                "pause" -> Tasks.pause(row.id)
                "resume" -> Tasks.resume(ctx, row.id)
                "cancel" -> Tasks.cancel(ctx, row.id)
                "remove" -> Tasks.remove(row.id)
                "del" -> { Tasks.cancel(ctx, row.id); Tasks.remove(row.id) }
                "open" -> openDownloaded(row.name)   // 打开本地文件（旧版 bridge.openFile）
                else -> Toast.makeText(ctx, "文件已在系统「下载」目录", Toast.LENGTH_SHORT).show()
            }
        } else {
            when (act) {
                "pause" -> UploadManager.pause(ctx, row.id)
                "resume" -> UploadManager.resume(ctx, row.id)
                "cancel" -> UploadManager.cancel(ctx, row.id)
                "remove" -> UploadManager.remove(ctx, row.id)
                "del" -> { UploadManager.cancel(ctx, row.id); UploadManager.remove(ctx, row.id) }
                else -> { /* 点击已上传卡片不提示 */ }
            }
        }
        refresh()
    }

    /**
     * 打开已下载文件 —— 完整移植旧版 MainActivity.openDownloadedFile：
     *   1) MediaStore.Downloads 前缀查询（去扩展名 baseName LIKE，跳过 IS_PENDING，取最新完整记录）
     *   2) 根目录/123网盘 → Download 根目录 → App 私有下载目录
     *   3) apk 走系统安装器；其它走 PanProvider content:// + 系统「打开方式」
     */
    private fun openDownloaded(name: String) {
        if (name.isBlank()) { toast("文件名无效"); return }
        val ctx = requireContext()
        val act = activity ?: run { toast("无法打开文件"); return }
        val fname = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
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
                val c1 = java.io.File(com.pan.mobile.net.DownloadPaths.root(), fname)
                if (c1.exists() && c1.length() > 0) f = c1
                if (f == null) {
                    val root = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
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

    private fun guessMime(name: String): String {
        val e = name.substringAfterLast('.', "").lowercase()
        val map = android.webkit.MimeTypeMap.getSingleton()
        return map.getMimeTypeFromExtension(e) ?: "*/*"
    }

    private fun runBatch(kind: Int, active: Boolean, pausedN: Int) {
        val ctx = requireContext()
        if (kind == 0) {
            when {
                !active -> Tasks.clearFinished()
                pausedN > 0 -> Tasks.resumeAll(ctx)
                else -> Tasks.pauseAll()
            }
        } else {
            when {
                !active -> UploadManager.clearDone(ctx)
                pausedN > 0 -> UploadManager.resumeAll(ctx)
                else -> UploadManager.pauseAll(ctx)
            }
        }
        refresh()
    }

    // ==================== 离线下载面板 ====================

    private fun buildOffline(ctx: Context): LinearLayout {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        col.addView(TextView(ctx).apply {
            text = "输入磁力链接或 HTTP(S) 直链，提交后云端离线下载到你的网盘"
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6f)
            bottomMargin = dp(8f)
        })

        offlineInput = EditText(ctx).apply {
            hint = "magnet:?xt=... 或 https://..."
            setHintTextColor(0xFF9AA8BB.toInt())
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(10f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
        }
        col.addView(offlineInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96f)))

        offlineResult = TextView(ctx).apply {
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
        }

        col.addView(TextView(ctx).apply {
            text = "提交离线下载"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(0xFF4F7CFF.toInt())
                cornerRadius = dp(10f).toFloat()
            }
            isClickable = true
            setOnClickListener { submitOffline() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44f)).apply { topMargin = dp(12f) })
        col.addView(offlineResult, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12f)
        })

        // 完成任务 表头 + 刷新 / 清除全部
        col.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(ctx).apply {
                text = "完成任务"
                setTextColor(0xFF1A2332.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(pillBtn(ctx, "刷新", 0xFF2B6DE8.toInt(), 0xFFE8EEFF.toInt()) {
                loadOfflineDone(true)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8f) })
            addView(pillBtn(ctx, "清除全部", 0xFFE5484D.toInt(), 0x14E5484D) {
                clearAllOffline()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16f)
            bottomMargin = dp(8f)
        })

        box.addView(col, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        offlineDoneList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        offlineScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(112f))
            addView(offlineDoneList, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        box.addView(offlineScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        offlineEmpty = TextView(ctx).apply {
            text = "暂无已完成任务"
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            setPadding(0, dp(60f), 0, 0)
            visibility = View.GONE
        }
        box.addView(offlineEmpty, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return box
    }

    private fun pillBtn(ctx: Context, text: String, color: Int, bg: Int, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            this.text = text
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setPadding(dp(10f), dp(3f), dp(10f), dp(3f))
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = dp(999f).toFloat()
            }
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun submitOffline() {
        val url = offlineInput.text.toString().trim()
        if (url.isEmpty()) {
            toast("请输入链接")
            return
        }
        offlineResult.text = "正在解析…"
        PanApi.offlineResolve(url) { rid, fileIds, err ->
            if (!isAdded) return@offlineResolve
            if (rid == 0L) {
                offlineResult.text = "解析失败：" + (err ?: "")
                offlineInput.setText("")
                return@offlineResolve
            }
            offlineResult.text = "解析成功（资源 $rid），正在提交…"
            PanApi.offlineSubmit(rid, fileIds) { ok, msg ->
                if (!isAdded) return@offlineSubmit
                offlineResult.text = if (ok) "已提交离线下载，可稍后在「完成任务」查看" else "提交失败：" + msg
                if (ok) {
                    offlineInput.setText("")
                    loadOfflineDone(true)
                }
            }
        }
    }

    private fun loadOfflineDone(force: Boolean) {
        if (!isAdded) return
        offlineDoneList.removeAllViews()
        offlineDoneList.addView(TextView(requireContext()).apply {
            text = "加载中..."
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(0, dp(20f), 0, 0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        PanApi.offlineList { listData, err ->
            if (!isAdded || sel != 2) return@offlineList
            offlineDoneList.removeAllViews()
            if (listData.isEmpty()) {
                offlineEmpty.text = err ?: "暂无已完成任务"
                offlineEmpty.visibility = View.VISIBLE
                offlineScroll.visibility = View.GONE
                return@offlineList
            }
            offlineEmpty.visibility = View.GONE
            offlineScroll.visibility = View.VISIBLE
            listData.filter { it.optInt("status", -1) != 5 }.forEach { o ->
                val name = pick(o, "file_name", "fileName", "name", "File_name", "title")
                val st = o.optInt("status", -1)
                val size = o.optLong("file_size", o.optLong("size", 0L))
                val id = o.optLong("id", o.optLong("task_id", o.optLong("taskId", 0L)))
                offlineDoneList.addView(offlineRow(name.ifEmpty { "离线任务" },
                    (if (st >= 0) statusLabel(st) else "处理中") + "  ·  " + PanFile.fmtSize(size),
                    id, st), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f) })
            }
        }
    }

    private fun statusLabel(st: Int): String = when (st) {
        0 -> "等待中"
        1 -> "下载中"
        2 -> "已完成"
        3 -> "失败"
        4 -> "已暂停"
        5 -> "已取消"
        else -> "状态 $st"
    }

    private fun offlineRow(name: String, meta: String, id: Long, st: Int): LinearLayout {
        val ctx = requireContext()
        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(14f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
        }
        // 已完成（status==2）点击 → 打开本地文件（旧版 openFile 语义，不跳主页）
        if (st == 2) {
            r.isClickable = true
            r.setOnClickListener { openDownloaded(name) }
        }

        val icon = android.widget.ImageView(ctx).apply {
            setImageResource(PanFile.iconOfName(name))
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }
        r.addView(icon, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { rightMargin = dp(10f) })

        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        body.addView(TextView(ctx).apply {
            text = name
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val metaRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metaRow.addView(TextView(ctx).apply {
            text = "链接任务"
            setTextColor(0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)
            setPadding(dp(7f), dp(1f), dp(7f), dp(1f))
            background = GradientDrawable().apply {
                setColor(0xFFE8EEFF.toInt())
                cornerRadius = dp(6f).toFloat()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6f) })
        metaRow.addView(TextView(ctx).apply {
            text = meta
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(metaRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f) })
        r.addView(body, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        if (id != 0L) {
            val del = android.widget.ImageView(ctx).apply {
                setImageResource(R.drawable.ic_del)
                setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0x00000000)
                }
                isClickable = true
                setOnClickListener {
                    PanApi.offlineDelete(listOf(id)) { ok, _ ->
                        if (isAdded && ok) loadOfflineDone(true)
                    }
                }
            }
            r.addView(del, LinearLayout.LayoutParams(dp(28f), dp(28f)))
        }
        return r
    }

    private fun clearAllOffline() {
        if (!isAdded) return
        PanApi.offlineList { listData, _ ->
            if (!isAdded) return@offlineList
            val ids = ArrayList<Long>()
            listData.forEach { o ->
                val id = o.optLong("id", o.optLong("task_id", o.optLong("taskId", 0L)))
                if (id != 0L) ids.add(id)
            }
            if (ids.isEmpty()) {
                toast("没有可清除的离线任务")
                return@offlineList
            }
            PanApi.offlineDelete(ids) { ok, _ ->
                if (isAdded && ok) {
                    toast("已清除 " + ids.size + " 条记录")
                    loadOfflineDone(true)
                }
            }
        }
    }

    private fun pick(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.optString(k, "")
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun toast(s: String) {
        if (isAdded) Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()
    }

    // ==================== 列表适配器（分组标题 + 任务卡片） ====================

    private inner class RowAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val items = ArrayList<Item>()
        private val TYPE_HEAD = 0
        private val TYPE_CARD = 1

        fun submit(listData: List<Item>) {
            items.clear()
            items.addAll(listData)
            notifyDataSetChanged()
        }

        override fun getItemViewType(position: Int): Int =
            if (items[position] is Item.Head) TYPE_HEAD else TYPE_CARD

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val ctx = parent.context
            if (viewType == TYPE_HEAD) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4f), dp(10f), dp(4f), dp(6f))
                }
                val title = TextView(ctx).apply {
                    setTextColor(0xFF4A5A6E.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
                val badge = TextView(ctx).apply {
                    setTextColor(0xFF8A9AA8.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    background = GradientDrawable().apply {
                        setColor(0xFFEDF0F5.toInt())
                        cornerRadius = dp(9f).toFloat()
                    }
                    setPadding(dp(7f), dp(1f), dp(7f), dp(1f))
                }
                val left = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                left.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                left.addView(badge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6f) })
                val action = actionPill(ctx)
                row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(action, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                return HeadVH(row, title, badge, action)
            }

            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                background = GradientDrawable().apply {
                    setColor(0xFFFFFFFF.toInt())
                    cornerRadius = dp(22f).toFloat()
                }
            }
            card.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(3f)
            }

            val icon = android.widget.ImageView(ctx).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            }
            card.addView(icon, LinearLayout.LayoutParams(dp(44f), dp(44f)).apply {
                rightMargin = dp(14f)
            })

            val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val name = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
                setTextColor(0xFF1A2332.toInt())
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            }
            val meta = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                setTextColor(0xFF9AA8BB.toInt())
            }
            val track = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                background = GradientDrawable().apply {
                    setColor(0xFFE8ECF3.toInt())
                    cornerRadius = dp(2f).toFloat()
                }
            }
            val fill = View(ctx).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
                ).apply { cornerRadius = dp(2f).toFloat() }
            }
            track.addView(fill, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT).apply { weight = 0.001f })
            // 跨盘来源小标签（样式照 PagesCross 解析列表：蓝字+浅蓝底+圆角）
            val diskTag = TextView(ctx).apply {
                visibility = View.GONE
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 10f * d)
                setTextColor(0xFF4F7CFF.toInt())
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(6f), dp(1f), dp(6f), dp(1f))
                background = GradientDrawable().apply {
                    setColor(0xFFE8EEFF.toInt())
                    cornerRadius = dp(6f).toFloat()
                }
            }
            val nameRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            nameRow.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            nameRow.addView(diskTag, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6f) })
            body.addView(nameRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            body.addView(meta, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            body.addView(track, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3f)).apply { topMargin = dp(6f) })
            card.addView(body, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val actions = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            card.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(4f)
            })
            return CardVH(card, icon, name, diskTag, meta, track, fill, actions)
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            val item = items[position]
            if (item is Item.Head) bindHead(h as HeadVH, item) else bindCard(h as CardVH, item as Item.Card)
        }

        private fun bindHead(h: HeadVH, head: Item.Head) {
            h.title.text = if (head.active) "进行中" else "已完成"
            h.badge.text = head.count.toString()
            h.action.text = when {
                !head.active -> "清除全部"
                head.pausedN > 0 -> "全部继续"
                else -> "全部暂停"
            }
            h.action.setOnClickListener {
                runBatch(head.kind, head.active, head.pausedN)
            }
        }

        private fun bindCard(h: CardVH, item: Item.Card) {
            val row = item.row
            val ctx = h.itemView.context
            h.icon.setImageResource(PanFile.iconOfName(row.name))
            h.name.text = row.name
            // 蓝奏云等跨盘下载：显示与解析页一致的蓝色小提示
            if (row.disk.isEmpty()) {
                h.diskTag.visibility = View.GONE
            } else {
                h.diskTag.visibility = View.VISIBLE
                h.diskTag.text = "【" + com.pan.mobile.net.CrossPan.displayName(row.disk) + "】"
            }

            val finished = row.status == "已完成" || row.status.startsWith("失败")
            h.track.visibility = if (finished) View.GONE else View.VISIBLE
            if (!finished) {
                (h.fill.layoutParams as? LinearLayout.LayoutParams)?.let { p ->
                    p.weight = row.progress.coerceAtLeast(1).toFloat()
                    h.fill.layoutParams = p
                }
                h.fill.background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
                ).apply { cornerRadius = dp(2f).toFloat() }
            }

            val sizeText = if (row.size > 0) PanFile.fmtSize(row.size) else "未知"
            val meta = SpannableStringBuilder()
            when {
                row.status == "已完成" -> meta.append(sizeText)
                row.status.startsWith("失败") -> {
                    meta.append(PanFile.fmtSize(row.done) + "/" + sizeText + "  ·  ")
                    appendColored(meta, row.status, 0xFFE74C3C.toInt())
                }
                row.status == "下载中" || row.status == "上传中" -> {
                    meta.append(PanFile.fmtSize(row.done) + "/" + sizeText + "  ·  ")
                    if (row.speed > 0) {
                        appendColored(meta, PanFile.fmtSize(row.speed) + "/s", 0xFFC8A24A.toInt())
                    } else {
                        appendColored(meta, row.status, 0xFF4F7CFF.toInt())
                    }
                }
                else -> {
                    val doneText = if (row.status == "等待中") "0" else PanFile.fmtSize(row.done)
                    meta.append(doneText + "/" + sizeText + "  ·  ")
                    appendColored(
                        meta, row.status,
                        if (row.status == "已暂停") 0xFFF39C12.toInt() else 0xFF4F7CFF.toInt()
                    )
                }
            }
            h.meta.text = meta

            // 动作：进行中=暂停/继续+删除；完成/失败=删除
            h.actions.removeAllViews()
            if (finished) {
                h.actions.addView(actionIcon(ctx, R.drawable.icon_file_delete) { onRowAction(row, "del") },
                    LinearLayout.LayoutParams(dp(34f), dp(34f)))
            } else {
                val paused = row.status == "已暂停"
                h.actions.addView(actionBtn(ctx, if (paused) "继续" else "暂停") {
                    onRowAction(row, if (paused) "resume" else "pause")
                })
                h.actions.addView(actionIcon(ctx, R.drawable.icon_file_delete) { onRowAction(row, "del") },
                    LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { leftMargin = dp(2f) })
            }

            // 点卡片主体 = 暂停/继续；已完成点击打开本地文件（旧版行为）
            h.itemView.setOnClickListener {
                when {
                    row.status == "已暂停" -> onRowAction(row, "resume")
                    row.active -> onRowAction(row, "pause")
                    row.status == "已完成" -> onRowAction(row, "open")
                }
            }
        }

        private fun appendColored(sb: SpannableStringBuilder, text: String, color: Int) {
            val start = sb.length
            sb.append(text)
            sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        private fun actionPill(ctx: Context): TextView =
            TextView(ctx).apply {
                gravity = Gravity.CENTER
                setTextColor(0xFF4F7CFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
                background = GradientDrawable().apply {
                    setColor(0x00000000)
                    cornerRadius = dp(12f).toFloat()
                }
                isClickable = true
            }

        private fun actionIcon(ctx: Context, res: Int, onClick: () -> Unit): android.widget.ImageView =
            android.widget.ImageView(ctx).apply {
                setImageResource(res)
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
                isClickable = true
                setOnClickListener { onClick() }
            }

        private fun actionBtn(ctx: Context, label: String, onClick: () -> Unit): TextView =
            TextView(ctx).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                setTextColor(0xFF6B7A8F.toInt())
                setPadding(dp(12f), 0, dp(12f), 0)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                isClickable = true
                setOnClickListener { onClick() }
            }

        inner class HeadVH(
            v: View,
            val title: TextView,
            val badge: TextView,
            val action: TextView
        ) : RecyclerView.ViewHolder(v)

        inner class CardVH(
            v: View,
            val icon: android.widget.ImageView,
            val name: TextView,
            val diskTag: TextView,
            val meta: TextView,
            val track: LinearLayout,
            val fill: View,
            val actions: LinearLayout
        ) : RecyclerView.ViewHolder(v)

        override fun getItemCount(): Int = items.size
    }
}
