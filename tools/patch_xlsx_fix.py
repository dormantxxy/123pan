# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
FILE = os.path.join(ROOT, "app/src/main/java/com/pan/mobile/OfficePreviewActivity.kt")

def read():
    return io.open(FILE, "r", encoding="utf-8").read()

def write(s):
    io.open(FILE, "w", encoding="utf-8", newline="").write(s)

s = read()

old_build = '''        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (ext == "xlsx" || ext == "xls") {
            // 表格：保留内部横向滚动 + 单元格编辑，不接管触摸
            val sv = ZoomScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                clipToPadding = false
                setPadding(dp(10f), dp(10f), dp(10f), dp(6f))
            }
            sv.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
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
        }'''

new_build = '''        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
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
        }'''

if old_build not in s:
    print("build block not found")
    sys.exit(1)
s = s.replace(old_build, new_build, 1)

start = s.find("    private fun renderXlsx(bytes: ByteArray) {")
end = s.find("    private fun saveXlsx() {", start)
if start < 0 or end <= start:
    print("renderXlsx bounds not found", start, end)
    sys.exit(1)

new_render = '''    private fun renderXlsx(bytes: ByteArray) {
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
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun afterTextChanged(s: android.text.Editable?) {
                            cellEdits[ref] = s?.toString() ?: ""
                        }
                    })
                }
                row.addView(cell, TableRow.LayoutParams(dp(92f), ViewGroup.LayoutParams.WRAP_CONTENT))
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
        val zoom = ZoomLayout(this).apply {
            minScale = 0.5f
            maxScale = 3f
            interactiveChild = true   // 单元格要能点击编辑
        }
        val tableW = (maxCols * dp(92f) + dp(2f))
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

'''
s = s[:start] + new_render + s[end:]
write(s)
print("patched")
