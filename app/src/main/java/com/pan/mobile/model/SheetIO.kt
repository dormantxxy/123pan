package com.pan.mobile.model

import android.graphics.BitmapFactory
import jxl.Cell
import jxl.Workbook
import jxl.write.Label
import jxl.write.WritableWorkbook
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 一个工作表的纯数据模型（用于原生表格预览/编辑）。 */
class SheetData(
    var name: String,
    var key: String = "",
    val rows: MutableList<MutableList<String>> = ArrayList(),
    var colWidths: IntArray? = null,
    val merged: MutableList<IntArray> = ArrayList(),
    /** 本次编辑过的单元格：A1 -> 新文本 */
    val edits: LinkedHashMap<String, String> = LinkedHashMap()
)

/** 工作簿模型：xlsx 保留原始 zip entries 以便保存时只改编辑过的单元格。 */
class SheetBook(
    var ext: String,
    val sheets: MutableList<SheetData>,
    val entries: LinkedHashMap<String, ByteArray>? = null
)

/**
 * 原生 XLS / XLSX 读写：
 *   · XLSX：自己解析 workbook.xml / rels / sharedStrings / styles / worksheet XML；
 *   · XLS ：使用 JExcelApi（纯 Java，不依赖 xlsx.full.min.js / WebView）。
 *
 * 目标：与旧版 SheetJS 的预览/编辑行为一致（多 Sheet、完整行列、日期、数字、字符串）。
 */
object SheetIO {

    // ==================== XLSX ====================

    fun readXlsx(bytes: ByteArray): SheetBook {
        val entries = unzip(bytes)
        val shared = ArrayList<String>()
        entries["xl/sharedStrings.xml"]?.let { b ->
            val dom = parseXml(b)
            elements(dom, "si").forEach { si -> shared.add(textOf(si, "t")) }
        }
        val styleDate = parseDateStyles(entries["xl/styles.xml"])
        val defs = xlsxSheetDefs(entries)
        val sheets = ArrayList<SheetData>()
        defs.forEach { (name, key) ->
            val sheetBytes = entries[key] ?: return@forEach
            sheets.add(parseXlsxSheet(name, key, sheetBytes, shared, styleDate))
        }
        if (sheets.isEmpty()) {
            val key = entries.keys.firstOrNull { Regex("xl/worksheets/sheet\\d+\\.xml").matches(it) }
            if (key != null) sheets.add(parseXlsxSheet("Sheet1", key, entries[key]!!, shared, styleDate))
        }
        if (sheets.isEmpty()) throw IllegalStateException("没有可读取的工作表")
        return SheetBook("xlsx", sheets, entries)
    }

    private fun xlsxSheetDefs(entries: LinkedHashMap<String, ByteArray>): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val wb = entries["xl/workbook.xml"]
        if (wb != null) {
            try {
                val dom = parseXml(wb)
                val rels = parseRels(entries["xl/_rels/workbook.xml.rels"])
                elements(dom, "sheet").forEach { e ->
                    val name = e.getAttribute("name").ifEmpty { "Sheet" + (out.size + 1) }
                    val rid = e.getAttribute("r:id")
                        .ifEmpty { e.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id") }
                        .ifEmpty { e.getAttribute("id") }
                    val target = rels[rid] ?: ("worksheets/sheet" + (out.size + 1) + ".xml")
                    val full = if (target.startsWith("/")) target.trimStart('/') else "xl/" + target
                    out.add(name to norm(full))
                }
            } catch (ig: Throwable) { }
        }
        if (out.isEmpty()) {
            entries.keys.filter { Regex("xl/worksheets/sheet\\d+\\.xml").matches(it) }
                .sortedBy { it.substringAfterLast("sheet").substringBefore(".").toIntOrNull() ?: 0 }
                .forEachIndexed { i, key -> out.add("Sheet" + (i + 1) to key) }
        }
        return out
    }

    private fun parseXlsxSheet(
        name: String,
        key: String,
        bytes: ByteArray,
        shared: List<String>,
        styleDate: BooleanArray
    ): SheetData {
        val dom = parseXml(bytes)
        val rows = ArrayList<MutableList<String>>()
        var maxCols = 1
        elements(dom, "row").forEach { rowEl ->
            val rowNum = rowEl.getAttribute("r").toIntOrNull() ?: (rows.size + 1)
            while (rows.size < rowNum) rows.add(ArrayList())
            val line = rows[rowNum - 1]
            elements(rowEl, "c").forEachIndexed { idx, c ->
                val ref = c.getAttribute("r")
                val col = if (ref.isNotEmpty()) colIndex(ref) else idx
                while (line.size <= col) line.add("")
                val type = c.getAttribute("t")
                val raw = textOf(c, "v")
                val text = when (type) {
                    "s" -> raw.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                    "inlineStr" -> textOf(c, "t")
                    "str" -> raw
                    "b" -> if (raw == "1") "TRUE" else "FALSE"
                    "e" -> raw
                    else -> {
                        val style = c.getAttribute("s").toIntOrNull() ?: -1
                        if (style >= 0 && style < styleDate.size && styleDate[style]) excelDate(raw) else numberText(raw)
                    }
                }
                line[col] = text
                if (col + 1 > maxCols) maxCols = col + 1
            }
        }
        val widthArr = parseColWidths(dom, maxCols)
        rows.forEach { while (it.size < maxCols) it.add("") }
        val merged = ArrayList<IntArray>()
        elements(dom, "mergeCell").forEach { e ->
            val r = e.getAttribute("ref")
            val p = r.split(":")
            if (p.size == 2) {
                val a = cellRef(p[0]); val b = cellRef(p[1])
                if (a != null && b != null) merged.add(intArrayOf(a[0], a[1], b[0], b[1]))
            }
        }
        return SheetData(name, key, rows, widthArr, merged)
    }

    private fun parseColWidths(dom: Document, maxCols: Int): IntArray? {
        val arr = IntArray(maxCols)
        elements(dom, "col").forEach { c ->
            val min = c.getAttribute("min").toIntOrNull() ?: return@forEach
            val max = c.getAttribute("max").toIntOrNull() ?: return@forEach
            val w = c.getAttribute("width").toDoubleOrNull() ?: return@forEach
            val px = (w * 7.0).toInt().coerceIn(46, 360)
            for (i in min - 1..max - 1) if (i in arr.indices) arr[i] = px
        }
        return if (arr.any { it > 0 }) arr else null
    }

    /** styles.xml → cellXfs 的 numFmtId 是否为日期格式 */
    private fun parseDateStyles(bytes: ByteArray?): BooleanArray {
        if (bytes == null) return BooleanArray(0)
        return try {
            val dom = parseXml(bytes)
            val custom = HashMap<Int, String>()
            elements(dom, "numFmt").forEach { e ->
                val id = e.getAttribute("numFmtId").toIntOrNull() ?: return@forEach
                custom[id] = e.getAttribute("formatCode")
            }
            val xfs = ArrayList<Int>()
            elements(dom, "cellXfs").firstOrNull()?.let { cf ->
                elements(cf, "xf").forEach { xf ->
                    xfs.add(xf.getAttribute("numFmtId").toIntOrNull() ?: 0)
                }
            }
            BooleanArray(xfs.size) { i ->
                val id = xfs[i]
                id in 14..22 || id in 27..36 || id in 45..47 ||
                    (custom[id]?.let { code ->
                        Regex("(?i)(yy|yyyy|mm|dd|hh|ss|h:mm|m/d|d/m)").containsMatchIn(code)
                    } ?: false)
            }
        } catch (t: Throwable) {
            BooleanArray(0)
        }
    }

    fun saveXlsx(book: SheetBook): ByteArray {
        val entries = book.entries ?: throw IllegalStateException("原始工作簿不可用")
        book.sheets.forEach { sheet ->
            if (sheet.edits.isEmpty()) return@forEach
            val key = sheet.key
            var xml = entries[key]?.toString(Charsets.UTF_8) ?: minimalSheetXml()
            sheet.edits.forEach { (ref, value) ->
                xml = putXlsxCell(xml, ref, value)
            }
            entries[key] = xml.toByteArray(Charsets.UTF_8)
        }
        return zipEntries(entries)
    }

    private fun minimalSheetXml(): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData></sheetData></worksheet>"

    /** 把单元格写入对应行（不能把 <c> 加到每一行，否则保存后表格错乱）。 */
    private fun putXlsxCell(sheet: String, ref: String, value: String): String {
        val esc = xmlEsc(value)
        val cellXml = "<c r=\"$ref\" t=\"inlineStr\"><is><t>$esc</t></is></c>"
        val cellRe = Regex("<c[^>]*r=\"" + Regex.escape(ref) + "\"[^>]*>.*?</c>", RegexOption.DOT_MATCHES_ALL)
        if (cellRe.containsMatchIn(sheet)) return cellRe.replaceFirst(sheet, cellXml)
        val rowNum = ref.dropWhile { it !in '0'..'9' }.toIntOrNull() ?: 0
        val rowRe = Regex("<row[^>]*r=\"$rowNum\"[^>]*>.*?</row>", RegexOption.DOT_MATCHES_ALL)
        val m = rowRe.find(sheet)
        if (m != null) {
            val block = m.value
            return sheet.replaceRange(m.range, block.replace("</row>", cellXml + "</row>"))
        }
        val newRow = "<row r=\"$rowNum\">$cellXml</row>"
        return if (sheet.contains("</sheetData>")) sheet.replace("</sheetData>", newRow + "</sheetData>") else sheet + newRow
    }

    // ==================== XLS（JExcelApi） ====================

    fun readXls(bytes: ByteArray): SheetBook {
        val wb = Workbook.getWorkbook(ByteArrayInputStream(bytes))
        val sheets = ArrayList<SheetData>()
        try {
            for (i in 0 until wb.numberOfSheets) {
                val sh = wb.getSheet(i)
                val rows = ArrayList<MutableList<String>>()
                val rowCount = sh.rows
                // 以实际 Cell.column 计算列数，避免部分 xls 的 getColumns() 返回 1 导致所有内容挤成一列
                var colCount = 0
                for (r in 0 until rowCount) {
                    try { sh.getRow(r).forEach { cell -> if (cell.column + 1 > colCount) colCount = cell.column + 1 } } catch (t: Throwable) { }
                }
                if (colCount <= 0) colCount = sh.columns.coerceAtLeast(1)
                for (r in 0 until rowCount) {
                    val map = HashMap<Int, String>()
                    try { sh.getRow(r).forEach { cell -> map[cell.column] = cell.contents ?: "" } } catch (t: Throwable) { }
                    val line = ArrayList<String>(colCount)
                    for (c in 0 until colCount) line.add(map[c] ?: "")
                    rows.add(line)
                }
                val widths = IntArray(colCount)
                for (c in 0 until colCount) {
                    try { widths[c] = (sh.getColumnWidth(c) / 256 * 7).coerceIn(46, 360) } catch (t: Throwable) { }
                }
                sheets.add(SheetData(sh.name, "", rows, widths))
            }
        } finally {
            wb.close()
        }
        if (sheets.isEmpty()) throw IllegalStateException("没有可读取的工作表")
        return SheetBook("xls", sheets)
    }

    fun saveXls(book: SheetBook): ByteArray {
        val out = ByteArrayOutputStream()
        val wb: WritableWorkbook = Workbook.createWorkbook(out)
        try {
            book.sheets.forEachIndexed { si, sheet ->
                val ws = wb.createSheet(sheet.name.ifBlank { "Sheet" + (si + 1) }, si)
                sheet.rows.forEachIndexed { r, line ->
                    line.forEachIndexed { c, text ->
                        if (text.isNotEmpty()) {
                            try { ws.addCell(Label(c, r, text)) } catch (ig: Throwable) { }
                        }
                    }
                }
            }
            wb.write()
        } finally {
            wb.close()
        }
        return out.toByteArray()
    }

    // ==================== 通用工具 ====================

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
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun parseXml(bytes: ByteArray): Document {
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
                "", "." -> { }
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(p)
            }
        }
        return parts.joinToString("/")
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1)
            else if (ch in 'a'..'z') n = n * 26 + (ch - 'a' + 1)
            else break
        }
        return (n - 1).coerceAtLeast(0)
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

    private fun cellRef(ref: String): IntArray? {
        val col = colIndex(ref)
        val row = ref.dropWhile { it !in '0'..'9' }.toIntOrNull() ?: return null
        return intArrayOf(col, row - 1)
    }

    private fun numberText(raw: String): String {
        val d = raw.toDoubleOrNull() ?: return raw
        return if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else raw
    }

    private fun excelDate(raw: String): String {
        val d = raw.toDoubleOrNull() ?: return raw
        return try {
            val ms = ((d - 25569.0) * 86400000.0).toLong()
            val date = Date(ms)
            val hasTime = Math.abs(d - Math.floor(d)) > 1e-8
            val fmt = SimpleDateFormat(if (hasTime) "yyyy-MM-dd HH:mm" else "yyyy-MM-dd", Locale.US)
            fmt.format(date)
        } catch (t: Throwable) {
            raw
        }
    }

    private fun xmlEsc(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
