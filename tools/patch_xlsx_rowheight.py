# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
FILE = os.path.join(ROOT, "app/src/main/java/com/pan/mobile/XlsxPreviewActivity.kt")
s = io.open(FILE, "r", encoding="utf-8").read()

# add selectedCell field
if "private var selectedCell: TextView? = null" not in s:
    s = s.replace("    private var editing = false\n", "    private var editing = false\n    private var selectedCell: TextView? = null\n", 1)

start = s.find("    private fun renderSheet(index: Int) {")
end = s.find("    private fun toggleEdit() {", start)
if start < 0 or end <= start:
    print("bounds not found", start, end); sys.exit(1)

new_render = '''    private fun renderSheet(index: Int) {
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
            colWidths[c] = dp((displayLen * 9 + 16).coerceIn(48, 200).toFloat())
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
            if (ch == '\\n') {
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

'''
s = s[:start] + new_render + s[end:]

# toggleEdit: clear selected highlight when leaving edit mode
old_toggle_start = s.find("    private fun toggleEdit() {")
old_toggle_end = s.find("    private fun save() {", old_toggle_start)
if old_toggle_start < 0 or old_toggle_end <= old_toggle_start:
    print("toggle bounds not found"); sys.exit(1)
new_toggle = '''    private fun toggleEdit() {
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

'''
s = s[:old_toggle_start] + new_toggle + s[old_toggle_end:]
io.open(FILE, "w", encoding="utf-8", newline="").write(s)
print("patched")
