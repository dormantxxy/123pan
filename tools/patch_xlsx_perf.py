# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
FILE = os.path.join(ROOT, "app/src/main/java/com/pan/mobile/XlsxPreviewActivity.kt")

s = io.open(FILE, "r", encoding="utf-8").read()

if "import com.pan.mobile.ui.Dialogs" not in s:
    s = s.replace("import com.pan.mobile.ui.Bars\n", "import com.pan.mobile.ui.Bars\nimport com.pan.mobile.ui.Dialogs\n", 1)

start = s.find("    private fun renderSheet(index: Int) {")
end = s.find("    private fun toggleEdit() {", start)
if start < 0 or end <= start:
    print("bounds not found", start, end)
    sys.exit(1)

new_render = '''    private fun renderSheet(index: Int) {
        val b = book ?: return
        val sheet = b.sheets.getOrNull(index) ?: return
        current = index
        val rows = sheet.rows
        var maxCols = 1
        rows.forEach { if (it.size > maxCols) maxCols = it.size }
        if (maxCols > 40) maxCols = 40
        val maxRows = Math.min(rows.size, 400)

        // 按内容估算列宽：不再固定 96dp，长文本会换行显示完整内容
        val colWidths = IntArray(maxCols)
        for (c in 0 until maxCols) {
            var maxLen = 4
            for (r in 0 until maxRows) {
                val v = rows[r].getOrNull(c) ?: ""
                if (v.length > maxLen) maxLen = v.length
            }
            val fromSheet = sheet.colWidths?.getOrNull(c) ?: 0
            colWidths[c] = if (fromSheet > 0) dp(fromSheet.toFloat())
            else dp((maxLen * 8 + 20).coerceIn(60, 240).toFloat())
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
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                    setPadding(dp(8f), dp(5f), dp(8f), dp(5f))
                    background = GradientDrawable().apply {
                        setColor(if (isHeader) 0xFFF1F5FB.toInt() else Color.WHITE)
                        setStroke(Math.max(1, dp(1f)), 0xFFDDE3EC.toInt())
                    }
                    if (isHeader) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    includeFontPadding = false
                    minHeight = 0
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true
                    setOnClickListener {
                        if (!editing) return@setOnClickListener
                        Dialogs.input(this@XlsxPreviewActivity, "编辑 " + ref, text.toString(), "请输入内容") { v ->
                            text = v
                            sheet.edits[ref] = v
                            while (sheet.rows.size <= r) sheet.rows.add(ArrayList())
                            val rowData = sheet.rows[r]
                            while (rowData.size <= c) rowData.add("")
                            rowData[c] = v
                        }
                    }
                }
                row.addView(cell, TableRow.LayoutParams(colWidths[c], ViewGroup.LayoutParams.WRAP_CONTENT))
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

'''
s = s[:start] + new_render + s[end:]

old_toggle_start = s.find("    private fun toggleEdit() {")
old_toggle_end = s.find("    private fun save() {", old_toggle_start)
if old_toggle_start < 0 or old_toggle_end <= old_toggle_start:
    print("toggle bounds not found")
    sys.exit(1)
new_toggle = '''    private fun toggleEdit() {
        editing = !editing
        editBtn.text = if (editing) "取消" else "编辑"
        saveBtn.visibility = if (editing) View.VISIBLE else View.GONE
        // 不重建整张表：编辑/预览只切换点击接管，避免几千个单元格重建造成卡顿
        zoom.interactiveChild = editing
    }

'''
s = s[:old_toggle_start] + new_toggle + s[old_toggle_end:]
io.open(FILE, "w", encoding="utf-8", newline="").write(s)
print("patched")
