package com.pan.mobile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.model.SheetBook
import com.pan.mobile.model.SheetData
import com.pan.mobile.model.SheetIO
import com.pan.mobile.net.UploadManager
import com.pan.mobile.ui.Bars
import com.pan.mobile.ui.Dialogs
import com.pan.mobile.ui.ZoomLayout
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 原生 XLS / XLSX 预览与编辑（不使用 xlsx.full.min.js / WebView）。
 *
 * 功能对齐旧版 renderXlsxPreview：
 *   · 多 Sheet 标签；
 *   · 完整行列（空单元格补齐，避免错位）；
 *   · 双指缩放只改显示宽度（0.5~3x），外层双向滚动负责移动；
 *   · 编辑态单元格可编辑，保存回原格式（xlsx 保留原工作簿条目，xls 用 JExcelApi 重写）。
 */
class XlsxPreviewActivity : Activity() {

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_EXT = "ext"
        const val EXTRA_PARENT = "parent"
        const val EXTRA_EXTERNAL_URI = "external_uri"

        fun start(ctx: Context, url: String, title: String, ext: String, parentId: Long = 0L, externalUri: String? = null) {
            val i = Intent(ctx, XlsxPreviewActivity::class.java)
            i.putExtra(EXTRA_URL, url)
            i.putExtra(EXTRA_TITLE, title)
            i.putExtra(EXTRA_EXT, ext)
            i.putExtra(EXTRA_PARENT, parentId)
            i.putExtra(EXTRA_EXTERNAL_URI, externalUri)
            ctx.startActivity(i)
        }
    }

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d + 0.5f).toInt()
    private val statusBarH: Int by lazy {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    }

    private val url: String get() = intent?.getStringExtra(EXTRA_URL).orEmpty()
    private val title: String get() = intent?.getStringExtra(EXTRA_TITLE).orEmpty()
    private var ext: String = "xlsx"
    private var parentId: Long = 0L
    private var externalUri: String? = null

    private lateinit var root: LinearLayout
    private lateinit var tabsScroll: HorizontalScrollView
    private lateinit var tabsRow: LinearLayout
    private lateinit var zoom: ZoomLayout
    private lateinit var tip: TextView
    private lateinit var editBtn: TextView
    private lateinit var saveBtn: TextView

    private var book: SheetBook? = null
    private var current = 0
    private var editing = false
    private var selectedCell: TextView? = null
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ext = (intent?.getStringExtra(EXTRA_EXT) ?: title.substringAfterLast('.', "xlsx")).lowercase()
        parentId = intent?.getLongExtra(EXTRA_PARENT, 0L) ?: 0L
        externalUri = intent?.getStringExtra(EXTRA_EXTERNAL_URI)
        buildUi()
        if (url.isEmpty()) tip.text = "文件地址为空" else load()
    }

    private fun buildUi() {
        try {
            Bars.immersive(window)
            window.statusBarColor = 0xFFFFFFFF.toInt()
        } catch (ig: Throwable) { }
        window.decorView.setBackgroundColor(0xFFF5F7FB.toInt())

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF5F7FB.toInt())
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(dp(8f), dp(10f) + statusBarH, dp(12f), dp(10f))
        }
        val back = ImageView(this).apply {
            setImageResource(R.drawable.back)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            isClickable = true
            setOnClickListener { finish() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(40f), dp(44f)))
        bar.addView(TextView(this).apply {
            text = title.ifBlank { "表格预览" }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, 0, 0)
            setTextColor(0xFF1A2332.toInt())
            maxLines = 1
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            setHorizontallyScrolling(true)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { rightMargin = dp(8f) })

        editBtn = chip("编辑") { toggleEdit() }
        saveBtn = chip("保存") { save() }
        saveBtn.visibility = View.GONE
        bar.addView(editBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30f)).apply { rightMargin = dp(6f) })
        bar.addView(saveBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30f)))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
        }
        tabsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(0xFFFFFFFF.toInt())
            addView(tabsRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(tabsScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val frame = FrameLayout(this)
        zoom = ZoomLayout(this).apply {
            minScale = 0.5f
            maxScale = 3f
            interactiveChild = true
        }
        frame.addView(zoom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        tip = TextView(this).apply {
            text = "正在加载表格…"
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            setBackgroundColor(0xCCF5F7FB.toInt())
        }
        frame.addView(tip, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun chip(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextColor(0xFF2B6DE8.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
        setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
        background = GradientDrawable().apply {
            setColor(0xFFE8EEFF.toInt())
            cornerRadius = dp(999f).toFloat()
        }
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun load() {
        Thread {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 60000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                val bytes = conn.inputStream.use { it.readBytes() }
                val parsed = if (ext == "xls") SheetIO.readXls(bytes) else SheetIO.readXlsx(bytes)
                ui.post {
                    book = parsed
                    tip.visibility = View.GONE
                    buildTabs()
                    renderSheet(0)
                }
            } catch (e: Throwable) {
                ui.post { tip.text = "加载失败：" + (e.message ?: e.javaClass.simpleName) }
            }
        }.start()
    }

    private fun buildTabs() {
        tabsRow.removeAllViews()
        val b = book ?: return
        b.sheets.forEachIndexed { i, s ->
            val tab = TextView(this).apply {
                text = s.name.ifBlank { "Sheet" + (i + 1) }
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                isClickable = true
                setOnClickListener { if (!editing) { current = i; buildTabs(); renderSheet(i) } }
            }
            styleTab(tab, i == current)
            tabsRow.addView(tab, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30f)).apply { rightMargin = dp(6f) })
        }
        if (b.sheets.size <= 1) tabsScroll.visibility = View.GONE else tabsScroll.visibility = View.VISIBLE
    }

    private fun styleTab(tab: TextView, active: Boolean) {
        if (active) {
            tab.setTextColor(0xFF2B6DE8.toInt())
            tab.background = GradientDrawable().apply {
                setColor(0xFFE8EEFF.toInt())
                cornerRadius = dp(8f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0x664F7CFF)
            }
        } else {
            tab.setTextColor(0xFF1A2332.toInt())
            tab.background = GradientDrawable().apply {
                setColor(0x00000000)
                cornerRadius = dp(8f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0x330F172A)
            }
        }
    }

    private fun renderSheet(index: Int) {
        val b = book ?: return
        val sheet = b.sheets.getOrNull(index) ?: return
        current = index
        selectedCell = null
        val rows = sheet.rows
        var maxCols = 1
        rows.forEach { if (it.size > maxCols) maxCols = it.size }
        if (maxCols > 40) maxCols = 40
        val maxRows = Math.min(rows.size, 400)

        // 列宽：一个单元格最多按 20 个字符计算，超过 20 个字符换行
        val colWidths = IntArray(maxCols)
        for (c in 0 until maxCols) {
            var maxLen = 1
            for (r in 0 until maxRows) {
                val v = rows[r].getOrNull(c) ?: ""
                if (v.length > maxLen) maxLen = v.length
            }
            val displayLen = maxLen.coerceAtMost(20)
            colWidths[c] = dp((displayLen * 12 + 16).coerceIn(48, 280).toFloat())
        }

        // 行高：同一行所有单元格统一高度；按本行最多行数计算，换行后整行一起变高
        val rowHeights = IntArray(maxRows)
        for (r in 0 until maxRows) {
            var maxLines = 1
            for (c in 0 until maxCols) {
                val v = rows[r].getOrNull(c) ?: ""
                val lines = lineCount(v, 20)
                if (lines > maxLines) maxLines = lines
            }
            rowHeights[r] = dp((maxLines * 18 + 8).toFloat())
        }

        val table = TableLayout(this).apply {
            setBackgroundColor(Color.WHITE)
            setPadding(0, 0, 0, 0)
        }
        for (r in 0 until maxRows) {
            val isHeader = r == 0
            val row = TableRow(this)
            val line = rows[r]
            for (c in 0 until maxCols) {
                val value = line.getOrNull(c) ?: ""
                val ref = colName(c) + (r + 1)
                val cell = TextView(this).apply {
                    text = value
                    tag = isHeader
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                    setPadding(dp(6f), dp(3f), dp(6f), dp(3f))
                    background = normalCellBg(isHeader)
                    if (isHeader) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    includeFontPadding = false
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true
                    setOnClickListener {
                        if (!editing) return@setOnClickListener
                        selectCell(this, isHeader)
                        Dialogs.input(this@XlsxPreviewActivity, "编辑 " + ref, text.toString(), "请输入内容") { v ->
                            text = v
                            sheet.edits[ref] = v
                            while (sheet.rows.size <= r) sheet.rows.add(ArrayList())
                            val rowData = sheet.rows[r]
                            while (rowData.size <= c) rowData.add("")
                            rowData[c] = v
                            // 编辑后重算行高（整行一起变高/变矮）
                            renderSheet(current)
                        }
                    }
                }
                row.addView(cell, TableRow.LayoutParams(colWidths[c], rowHeights[r]))
            }
            table.addView(row, TableLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        table.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val baseW = (table.measuredWidth + dp(2f)).coerceAtLeast(resources.displayMetrics.widthPixels - dp(20f))
        zoom.interactiveChild = editing
        zoom.setContent(table, baseW)
    }

    private fun normalCellBg(isHeader: Boolean): GradientDrawable = GradientDrawable().apply {
        setColor(if (isHeader) 0xFFF1F5FB.toInt() else Color.WHITE)
        setStroke(Math.max(1, dp(1f)), 0xFFDDE3EC.toInt())
    }

    private fun selectCell(cell: TextView, isHeader: Boolean) {
        if (selectedCell === cell) return
        selectedCell?.let { old -> old.background = normalCellBg(old.tag == true) }
        selectedCell = cell
        cell.background = GradientDrawable().apply {
            setColor(0xFFE59700.toInt())
            setStroke(Math.max(1, dp(1f)), 0xFFC88600.toInt())
        }
    }

    private fun lineCount(text: String, perLine: Int): Int {
        if (text.isEmpty()) return 1
        var lines = 1
        var count = 0
        for (ch in text) {
            if (ch == '\n') {
                lines++
                count = 0
            } else {
                count++
                if (count > perLine) {
                    lines++
                    count = 1
                }
            }
        }
        return lines
    }

    private fun toggleEdit() {
        editing = !editing
        editBtn.text = if (editing) "取消" else "编辑"
        saveBtn.visibility = if (editing) View.VISIBLE else View.GONE
        if (!editing) {
            selectedCell?.let { old -> old.background = normalCellBg(old.tag == true) }
            selectedCell = null
        }
        // 不重建整张表：编辑/预览只切换点击接管，避免几千个单元格重建造成卡顿
        zoom.interactiveChild = editing
    }

    private fun save() {
        val b = book ?: return
        try {
            val bytes = if (b.ext == "xls") SheetIO.saveXls(b) else SheetIO.saveXlsx(b)
            val extUri = externalUri
            if (!extUri.isNullOrEmpty()) {
                // 外部打开：直接写回原文件，不进缓存、不进上传列表
                ExternalFileUtil.write(this, extUri, bytes)
                toast("已保存")
                finish()
                return
            }
            val f = File(cacheDir, title.ifBlank { if (b.ext == "xls") "workbook.xls" else "workbook.xlsx" })
            FileOutputStream(f).use { it.write(bytes) }
            UploadManager.addMedia(this, f.absolutePath, parentId)
            toast("已保存并加入上传任务：" + f.name)
            finish()
        } catch (e: Throwable) {
            toast("保存失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun toast(s: String) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() } catch (ig: Throwable) { }
    }

    override fun finish() {
        super.finish()
        try { overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out) } catch (ig: Throwable) { }
    }

    private fun colName(index: Int): String {
        var n = index + 1
        val sb = StringBuilder()
        while (n > 0) {
            val r = (n - 1) % 26
            sb.insert(0, ('A' + r))
            n = (n - 1) / 26
        }
        return sb.toString()
    }
}
