package com.pan.mobile

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.net.UploadManager
import com.pan.mobile.ui.Bars
import com.pan.mobile.ui.Dialogs
import com.pan.mobile.ui.ZoomLayout
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Office 预览/编辑（原生实现）：
 *   · docx：段落 + 表格 + 图片渲染；可编辑文本并保存回 docx
 *   · xlsx：表格渲染（sharedStrings），单元格点击编辑并保存回 xlsx
 *   · pptx：幻灯片卡片（文本 + 图片）只读预览
 *   · doc/xls/ppt/wps 等旧二进制格式：提示使用下载后打开
 */
class OfficePreviewActivity : Activity() {

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_EXT = "ext"
        const val EXTRA_DIR = "dir"

        fun start(ctx: Context, url: String, title: String, ext: String, dirId: Long) {
            val i = Intent(ctx, OfficePreviewActivity::class.java)
            i.putExtra(EXTRA_URL, url)
            i.putExtra(EXTRA_TITLE, title)
            i.putExtra(EXTRA_EXT, ext)
            i.putExtra(EXTRA_DIR, dirId)
            ctx.startActivity(i)
        }
    }

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d + 0.5f).toInt()
    private val statusBarH: Int by lazy {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    }

    private lateinit var body: LinearLayout
    private lateinit var tip: TextView
    private var zoomLayout: ZoomLayout? = null
    private lateinit var editBtn: TextView
    private lateinit var saveBtn: TextView

    private val url: String get() = intent?.getStringExtra(EXTRA_URL).orEmpty()
    private val title: String get() = intent?.getStringExtra(EXTRA_TITLE).orEmpty()
    private var ext: String = ""
    private var dirId: Long = 0L

    private val ui = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2)
    private var entries = LinkedHashMap<String, ByteArray>()
    private var editing = false
    private var editText: EditText? = null
    private var docPlain = ""
    private val cellEdits = LinkedHashMap<String, String>()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        ext = (intent?.getStringExtra(EXTRA_EXT) ?: "").lowercase()
        dirId = intent?.getLongExtra(EXTRA_DIR, 0L) ?: 0L
        buildUi()
        if (url.isEmpty()) {
            tip.text = "文件地址为空"
        } else {
            tip.text = "正在加载..."
            pool.execute { download() }
        }
    }

    private fun buildUi() {
        try {
            Bars.immersive(window)
            window.statusBarColor = 0xFFFFFFFF.toInt()
        } catch (ig: Throwable) { }
        window.decorView.setBackgroundColor(0xFFF5F7FB.toInt())
        val root = LinearLayout(this).apply {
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
            text = title.ifBlank { "文档预览" }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, 0, 0)
            setTextColor(0xFF1A2332.toInt())
            maxLines = 1
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            setHorizontallyScrolling(true)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { rightMargin = dp(8f) })

        editBtn = TextView(this).apply {
            text = "编辑"
            gravity = Gravity.CENTER
            setTextColor(0xFF2B6DE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            background = GradientDrawable().apply {
                setColor(0xFFE8EEFF.toInt()); cornerRadius = dp(999f).toFloat()
            }
            isClickable = true
            setOnClickListener { toggleEdit() }
        }
        bar.addView(editBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30f)).apply { rightMargin = dp(6f) })
        saveBtn = TextView(this).apply {
            text = "保存"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            background = GradientDrawable().apply {
                setColor(0xFF4F7CFF.toInt()); cornerRadius = dp(999f).toFloat()
            }
            isClickable = true
            setOnClickListener { save() }
        }
        bar.addView(saveBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30f)))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (ext == "xlsx" || ext == "xls") {
            // 表格：renderXlsx 内部自建 ZoomLayout（单元格可编辑）
            body.setPadding(dp(10f), dp(10f), dp(10f), dp(6f))
            root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            // docx / pptx：与旧版 PDF 相同的缩放/拖动逻辑
            body.setPadding(dp(10f), dp(10f), dp(10f), dp(6f))
            val z = ZoomLayout(this).apply {
                minScale = 0.5f
                maxScale = 3f
            }
            val baseW = (resources.displayMetrics.widthPixels - dp(20f)).coerceAtLeast(1)
            z.setContent(body, baseW)
            zoomLayout = z
            root.addView(z, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        tip = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(10f), dp(16f), dp(10f), dp(16f))
        }
        root.addView(tip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)
        editBtn.visibility = View.GONE
        saveBtn.visibility = View.GONE
    }

    private fun download() {
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
            val bytes = conn.inputStream.use { it.readBytes() }
            cachedBytes = bytes
            ui.post { render(bytes) }
        } catch (e: Throwable) {
            ui.post { tip.text = "加载失败：" + (e.message ?: e.javaClass.simpleName) }
        }
    }

    private fun render(bytes: ByteArray) {
        try {
            when (ext) {
                "docx", "wps" -> renderDocx(bytes)
                "xlsx", "xls" -> if (ext == "xlsx") renderXlsx(bytes) else renderOld()
                "pptx" -> renderPptx(bytes)
                else -> renderOld()
            }
            tip.text = ""
        } catch (e: Throwable) {
            tip.text = "解析失败：" + (e.message ?: e.javaClass.simpleName)
        }
    }

    private fun renderOld() {
        body.removeAllViews()
        body.addView(TextView(this).apply {
            text = "该格式（." + ext + "）暂不支持原生渲染\n可下载后使用 WPS / Office 打开"
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
            setPadding(0, dp(60f), 0, 0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // ==================== DOCX ====================

    private fun renderDocx(bytes: ByteArray) {
        entries = unzip(bytes)
        val docBytes = entries["word/document.xml"] ?: throw IllegalStateException("缺少 document.xml")
        val dom = parseXml(docBytes)
        val rels = parseRels(entries["word/_rels/document.xml.rels"])
        val bodyEl = elements(dom, "w:body").firstOrNull() ?: throw IllegalStateException("文档结构异常")
        body.removeAllViews()
        docPlain = ""
        val kids = bodyEl.childNodes
        for (i in 0 until kids.length) {
            val n = kids.item(i)
            if (n !is Element) continue
            when (n.nodeName) {
                "w:p" -> {
                    val txt = textOf(n, "w:t")
                    if (txt.isNotBlank()) {
                        docPlain += txt + "\n"
                        body.addView(TextView(this).apply {
                            text = txt
                            setTextColor(0xFF1A2332.toInt())
                            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
                            setLineSpacing(dp(5f).toFloat(), 1.15f)
                            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    }
                    // 图片
                    elements(n, "a:blip").forEach { blip ->
                        val rid = blip.getAttribute("r:embed")
                        val target = rels[rid]
                        if (!target.isNullOrEmpty()) {
                            val key = norm("word/" + target)
                            entries[key]?.let { b ->
                                BitmapFactory.decodeByteArray(b, 0, b.size)?.let { bmp ->
                                    body.addView(ImageView(this).apply {
                                        setImageBitmap(bmp)
                                        scaleType = ImageView.ScaleType.FIT_CENTER
                                        adjustViewBounds = true
                                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                        topMargin = dp(4f); bottomMargin = dp(4f)
                                    })
                                }
                            }
                        }
                    }
                }
                "w:tbl" -> body.addView(renderTable(n), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6f); bottomMargin = dp(6f)
                })
            }
        }
        editBtn.visibility = View.GONE
        saveBtn.visibility = View.GONE
    }

    private fun renderTable(tbl: Element): HorizontalScrollView {
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val table = TableLayout(this).apply {
            setBackgroundColor(0xFFE8ECF3.toInt())
            setPadding(1, 1, 1, 1)
        }
        val rows = elements(tbl, "w:tr")
        rows.forEach { tr ->
            val row = TableRow(this)
            elements(tr, "w:tc").forEach { tc ->
                val cell = TextView(this).apply {
                    text = textOf(tc, "w:t")
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                    setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
                    background = GradientDrawable().apply { setColor(Color.WHITE) }
                }
                row.addView(cell, TableRow.LayoutParams(dp(96f), ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            table.addView(row, TableLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        hs.addView(table, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return hs
    }

    private fun toggleEdit() {
        if (ext != "docx" && ext != "wps") return
        editing = !editing
        if (editing) {
            body.removeAllViews()
            editText = EditText(this).apply {
                setText(docPlain)
                setTextColor(0xFF1A2332.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
                gravity = Gravity.TOP or Gravity.START
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
                background = GradientDrawable().apply {
                    setColor(Color.WHITE); cornerRadius = dp(10f).toFloat()
                }
            }
            body.addView(editText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(420f)))
            editBtn.text = "取消"
            saveBtn.visibility = View.VISIBLE
        } else {
            editBtn.text = "编辑"
            saveBtn.visibility = View.GONE
            rawBytes()?.let { render(it) }
        }
    }

    private var cachedBytes: ByteArray? = null
    private fun rawBytes(): ByteArray? = cachedBytes

    private fun save() {
        when (ext) {
            "docx", "wps" -> saveDocx()
            "xlsx" -> saveXlsx()
            else -> toast("该格式暂不支持编辑")
        }
    }

    private fun saveDocx() {
        try {
            val text = editText?.text?.toString() ?: docPlain
            val esc = xmlEsc(text)
            val paragraphs = esc.split("\n").joinToString("") { line ->
                "<w:p><w:r><w:t xml:space=\"preserve\">" + line + "</w:t></w:r></w:p>"
            }
            val docXml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" +
                paragraphs + "</w:body></w:document>"
            entries["word/document.xml"] = docXml.toByteArray(Charsets.UTF_8)
            val out = zipEntries(entries)
            saveAndUpload(out, title.ifBlank { "document.docx" })
        } catch (e: Throwable) {
            toast("保存失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    // ==================== XLSX ====================

    private fun renderXlsx(bytes: ByteArray) {
        entries = unzip(bytes)
        cachedBytes = bytes
        val shared = ArrayList<String>()
        entries["xl/sharedStrings.xml"]?.let { b ->
            val dom = parseXml(b)
            elements(dom, "si").forEach { si -> shared.add(textOf(si, "t")) }
        }
        val sheetBytes = entries["xl/worksheets/sheet1.xml"] ?: throw IllegalStateException("缺少 sheet1.xml")
        val dom = parseXml(sheetBytes)
        val rows = elements(dom, "row")
        // 按单元格 r="A1" 的列号补空单元格，避免缺列导致整行错位（显示问题的根因）
        val grid = ArrayList<ArrayList<String>>()
        var maxCols = 1
        rows.forEach { rowEl ->
            val rowMap = sortedMapOf<Int, String>()
            elements(rowEl, "c").forEach { c ->
                val ref = c.getAttribute("r")
                val col = colIndex(ref)
                val type = c.getAttribute("t")
                val raw = textOf(c, "v")
                val valText = when {
                    type == "s" -> raw.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                    type == "inlineStr" -> textOf(c, "t")
                    type == "str" -> textOf(c, "v")
                    else -> raw
                }
                rowMap[col] = valText
                if (col + 1 > maxCols) maxCols = col + 1
            }
            val line = ArrayList<String>()
            for (i in 0 until maxCols) line.add(rowMap[i] ?: "")
            grid.add(line)
        }
        grid.forEach { line -> while (line.size < maxCols) line.add("") }

        val table = TableLayout(this).apply {
            setBackgroundColor(0xFFE8ECF3.toInt())
            setPadding(1, 1, 1, 1)
        }
        grid.forEachIndexed { rowIndex, line ->
            val row = TableRow(this)
            line.forEachIndexed { col, value ->
                val ref = colName(col) + (rowIndex + 1)
                val cell = EditText(this).apply {
                    setText(value)
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                    setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
                    background = GradientDrawable().apply { setColor(Color.WHITE) }
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    includeFontPadding = false
                    minHeight = 0
                    minWidth = dp(46f)
                    maxWidth = dp(240f)
                    gravity = Gravity.CENTER_VERTICAL
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun afterTextChanged(s: android.text.Editable?) {
                            cellEdits[ref] = s?.toString() ?: ""
                        }
                    })
                }
                row.addView(cell, TableRow.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            table.addView(row, TableLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        body.removeAllViews()
        body.addView(TextView(this).apply {
            text = "点击任意单元格可编辑，改完点右上「保存」"
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setPadding(dp(4f), 0, dp(4f), dp(6f))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // xlsx 与 PDF 同一套缩放逻辑：内容按基准宽度排版，缩放只改变显示宽度，双向滚动负责移动
        table.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val zoom = ZoomLayout(this).apply {
            minScale = 0.5f
            maxScale = 3f
            interactiveChild = true   // 单元格要能点击编辑
        }
        val tableW = (table.measuredWidth + dp(2f))
            .coerceAtLeast(resources.displayMetrics.widthPixels - dp(20f))
        zoom.setContent(table, tableW)
        body.addView(zoom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        editBtn.visibility = View.GONE
        saveBtn.visibility = View.VISIBLE
    }

    /** "A1" -> 0, "AA10" -> 26 */
    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1)
            else if (ch in 'a'..'z') n = n * 26 + (ch - 'a' + 1)
            else break
        }
        return (n - 1).coerceAtLeast(0)
    }

    /** 0 -> A, 26 -> AA */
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

    private fun saveXlsx() {
        try {
            val sheetKey = "xl/worksheets/sheet1.xml"
            var sheet = entries[sheetKey]?.toString(Charsets.UTF_8) ?: throw IllegalStateException("缺少 sheet1.xml")
            cellEdits.forEach { (ref, value) ->
                sheet = putXlsxCell(sheet, ref, value)
            }
            entries[sheetKey] = sheet.toByteArray(Charsets.UTF_8)
            saveAndUpload(zipEntries(entries), title.ifBlank { "workbook.xlsx" })
        } catch (e: Throwable) {
            toast("保存失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    /** 把单元格写入对应行（原来直接 replace("</row>") 会把单元格加到每一行，导致保存后表格错乱） */
    private fun putXlsxCell(sheet: String, ref: String, value: String): String {
        val esc = xmlEsc(value)
        val cellXml = "<c r=\"" + ref + "\" t=\"inlineStr\"><is><t>" + esc + "</t></is></c>"
        val cellRe = Regex("<c[^>]*r=\"" + Regex.escape(ref) + "\"[^>]*>.*?</c>", RegexOption.DOT_MATCHES_ALL)
        if (cellRe.containsMatchIn(sheet)) return cellRe.replaceFirst(sheet, cellXml)
        val rowNum = ref.dropWhile { it !in '0'..'9' }.toIntOrNull() ?: 0
        val rowRe = Regex("<row[^>]*r=\"" + rowNum + "\"[^>]*>.*?</row>", RegexOption.DOT_MATCHES_ALL)
        val m = rowRe.find(sheet)
        if (m != null) {
            val block = m.value
            return sheet.replaceRange(m.range, block.replace("</row>", cellXml + "</row>"))
        }
        val newRow = "<row r=\"" + rowNum + "\">" + cellXml + "</row>"
        return if (sheet.contains("</sheetData>")) sheet.replace("</sheetData>", newRow + "</sheetData>") else sheet + newRow
    }

    // ==================== PPTX ====================

    private fun renderPptx(bytes: ByteArray) {
        entries = unzip(bytes)
        body.removeAllViews()
        val slides = entries.keys.filter { Regex("ppt/slides/slide\\d+\\.xml").matches(it) }
            .sortedBy { Regex("(\\d+)").find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0 }
        slides.forEachIndexed { idx, key ->
            val dom = parseXml(entries[key]!!)
            val texts = elements(dom, "a:t").map { it.textContent ?: "" }.filter { it.isNotBlank() }
            val rels = parseRels(entries["ppt/slides/_rels/" + key.substringAfterLast('/') + ".rels"])
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                background = GradientDrawable().apply {
                    setColor(Color.WHITE); cornerRadius = dp(14f).toFloat()
                }
            }
            card.addView(TextView(this).apply {
                text = "第 " + (idx + 1) + " 页"
                setTextColor(0xFF2B6DE8.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            elements(dom, "a:blip").forEach { blip ->
                val rid = blip.getAttribute("r:embed")
                val target = rels[rid] ?: return@forEach
                val path = norm("ppt/slides/" + target)
                entries[path]?.let { b ->
                    BitmapFactory.decodeByteArray(b, 0, b.size)?.let { bmp ->
                        card.addView(ImageView(this).apply {
                            setImageBitmap(bmp)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            adjustViewBounds = true
                        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(6f)
                        })
                    }
                }
            }
            if (texts.isNotEmpty()) {
                card.addView(TextView(this).apply {
                    text = texts.joinToString("\n")
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
                    setLineSpacing(dp(4f).toFloat(), 1.1f)
                    setPadding(0, dp(6f), 0, 0)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            body.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            })
        }
        if (slides.isEmpty()) renderOld()
        editBtn.visibility = View.GONE
        saveBtn.visibility = View.GONE
    }

    // ==================== 工具 ====================

    private fun parseXml(bytes: ByteArray): org.w3c.dom.Document {
        val f = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = false
        return f.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun elements(root: Node, name: String): List<Element> {
        val out = ArrayList<Element>()
        fun walk(n: Node) {
            if (n is Element && n.nodeName == name) out.add(n)
            val kids = n.childNodes
            for (i in 0 until kids.length) walk(kids.item(i))
        }
        walk(root)
        return out
    }

    private fun textOf(root: Node, tag: String): String =
        elements(root, tag).joinToString("") { it.textContent ?: "" }

    private fun parseRels(bytes: ByteArray?): Map<String, String> {
        if (bytes == null) return emptyMap()
        val map = HashMap<String, String>()
        try {
            val dom = parseXml(bytes)
            elements(dom, "Relationship").forEach { e ->
                val id = e.getAttribute("Id")
                val target = e.getAttribute("Target")
                if (id.isNotEmpty() && target.isNotEmpty()) map[id] = target
            }
        } catch (ig: Throwable) { }
        return map
    }

    private fun norm(path: String): String {
        val parts = ArrayList<String>()
        path.split('/').forEach { p ->
            when (p) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(p)
            }
        }
        return parts.joinToString("/")
    }

    private fun unzip(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            var e: ZipEntry? = z.nextEntry
            while (e != null) {
                if (!e.isDirectory) map[e.name] = z.readBytes()
                e = z.nextEntry
            }
        }
        return map
    }

    private fun zipEntries(map: LinkedHashMap<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            map.forEach { (name, data) ->
                val e = ZipEntry(name)
                z.putNextEntry(e)
                z.write(data)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun xmlEsc(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun saveAndUpload(bytes: ByteArray, name: String) {
        try {
            val f = File(cacheDir, name)
            FileOutputStream(f).use { it.write(bytes) }
            UploadManager.addMedia(this, f.absolutePath, dirId)
            toast("已保存并加入上传任务：" + name)
            finish()
        } catch (e: Throwable) {
            toast("保存失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    /** 双指缩放滚动容器（缩放内容不模糊，因为直接缩放 View 层） */
    private class ZoomScrollView(ctx: Context) : ScrollView(ctx) {
        private val detector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val c = getChildAt(0) ?: return false
                val s = (c.scaleX * d.scaleFactor).coerceIn(0.3f, 4f)
                c.pivotX = 0f; c.pivotY = 0f
                c.scaleX = s; c.scaleY = s
                return true
            }
        })

        private var pdx = 0f
        private var pdy = 0f
        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            val c = getChildAt(0)
            if (e.pointerCount == 1 && c != null && c.scaleX > 1.01f) {
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { pdx = e.x; pdy = e.y }
                    android.view.MotionEvent.ACTION_MOVE -> { c.translationX += e.x - pdx; c.translationY += e.y - pdy; pdx = e.x; pdy = e.y }
                }
                return true
            }
            detector.onTouchEvent(e)
            return super.onTouchEvent(e)
        }
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        pool.shutdownNow()
    }
}
