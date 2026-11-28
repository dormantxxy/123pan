package com.pan.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.R
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.PanApi
import com.pan.mobile.net.Tasks

/**
 * 分享链接解析 —— 对应原版 parseDeepLink / parseShareKey（1:1 对照旧版 parseShareKey）
 */
object ShareKey {
    data class Parsed(val key: String, val pwd: String)

    private fun decode(v: String?): String =
        runCatching { java.net.URLDecoder.decode((v ?: "").replace("+", " "), "UTF-8") }.getOrDefault(v ?: "")

    fun parseUmeng(raw: String?): Parsed? {
        val s = raw?.trim() ?: return null
        if (!Regex("(?i)\\Apan:").containsMatchIn(s)) return null
        val key = qv(s, "shareKey").ifEmpty { qv(s, "share_key") }
        if (key.isEmpty()) return null
        val pwd = qv(s, "sharePwd").ifEmpty { qv(s, "share_pwd") }.ifEmpty { qv(s, "pwd") }
        return Parsed(key, pwd)
    }

    private fun qv(s: String, name: String): String {
        val q = s.substringAfter('?', "").replace("&amp;", "&")
        val m = Regex("(?:[?&]" + name + "=)([^&]*)").find(q) ?: return ""
        return decode(m.groupValues[1])
    }

    fun parse(raw: String?): Parsed? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        val um = parseUmeng(raw)
        if (um != null) return um

        var pwd = ""
        var m = Regex("[?&#](?:pwd|Pwd|p|password)=([A-Za-z0-9]{1,16})").find(text)
        if (m != null) pwd = m.groupValues[1]
        if (pwd.isEmpty()) {
            m = Regex("(?:提取码|密码|提取密码)\\s*[:：]?\\s*([A-Za-z0-9]{1,16})").find(text)
            if (m != null) pwd = m.groupValues[1]
        }

        // 1:1 对应 1.0.120 parseShareKey：
        //   纯分享码（非 URL）才把「-后段」拆成提取码；
        //   URL 匹配到的 ShareKey 整段保留（例如 /123pan/diJ5Vv-SJKWH 整体为 key）。
        var key = ""
        var fromUrl = false
        var pm = Regex("/(?:s|123|123pan)/([A-Za-z0-9_-]+)").find(text)
        if (pm != null) { key = pm.groupValues[1]; fromUrl = true }

        if (key.isEmpty()) {
            val m2 = Regex("([A-Za-z0-9]{4,})(?:-([A-Za-z0-9]{1,16}))?$").find(text)
            if (m2 != null) {
                key = m2.groupValues[1]
                if (pwd.isEmpty() && m2.groupValues.getOrNull(2)?.isNotEmpty() == true) pwd = m2.groupValues[2]
            }
        }
        if (key.isEmpty()) return null
        key = key.replace(Regex("^[-_\\s]+|[-_\\s]+$"), "")
        if (key.isEmpty()) return null
        if (!fromUrl) {
            val dash = key.indexOf('-')
            if (dash >= 0) {
                if (pwd.isEmpty()) pwd = key.substring(dash + 1)
                key = key.substring(0, dash)
            }
        }
        return Parsed(key, pwd)
    }
}

/**
 * 接收分享 —— 原版 #page-receive / doOpenReceiveShare / renderReceiveList / updateReceiveBar
 * 布局：输入区（不滚动）+ 列表（可滚动）+ 底部栏（固定在下方）
 */
class ReceiveActivity : PageActivity() {

    companion object {
        const val EXTRA_LINK = "extra_link"
    }

    override fun title(): String = "接收分享"

    private lateinit var linkEt: EditText
    private lateinit var pwdEt: EditText
    private lateinit var listBox: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var selInfo: TextView
    private lateinit var backRow: LinearLayout

    private var key = ""
    private var pwd = ""
    private val stack = ArrayList<PanFile>()
    private val selected = LinkedHashMap<Long, PanFile>()
    /** 当前目录列表快照：点击文件勾选后据此重渲染，避免清空列表 */
    private var curList: List<PanFile> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Build custom layout: fixed bottom bar outside scroll
        setContentView(buildReceiveUI())
        buildContent(content)
    }

    private fun buildReceiveUI(): View {
        setStatusBar()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF0F2F8.toInt())
        }

        // Header（用户要求：标题在整个顶栏内绝对居中，返回图标用 back.xml）
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(0, statusBarH, 0, 0)
        }
        val headBar = FrameLayout(this)
        val back = ImageView(this).apply {
            setImageResource(R.drawable.back)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            isClickable = true; setOnClickListener { finish() }
        }
        headBar.addView(back, FrameLayout.LayoutParams(dp(40f), MATCH).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            leftMargin = dp(6f)
        })
        val tv = TextView(this).apply {
            text = title(); gravity = Gravity.CENTER; setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        headBar.addView(tv, FrameLayout.LayoutParams(WRAP, MATCH).apply { gravity = Gravity.CENTER })
        headerRight = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        headBar.addView(headerRight, FrameLayout.LayoutParams(WRAP, MATCH).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            rightMargin = dp(12f)
        })
        head.addView(headBar, LinearLayout.LayoutParams(MATCH, dp(52f)))
        root.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(View(this).apply { setBackgroundColor(0xFFE8ECF3.toInt()) },
            LinearLayout.LayoutParams(MATCH, Math.max(1, dp(1f))))

        // Input area (fixed, not scrolling)
        val inputArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), 0)
        }
        linkEt = linkField("粘贴分享链接或分享码")
        inputArea.addView(withFade(linkEt), LinearLayout.LayoutParams(MATCH, dp(46f)))
        pwdEt = EditText(this).apply {
            hint = "提取码（可留空）"
            setHintTextColor(0xFF9AA8BB.toInt()); setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(dp(14f), 0, dp(14f), 0)
            background = inputBg()
        }
        inputArea.addView(pwdEt, LinearLayout.LayoutParams(MATCH, dp(46f)).apply { topMargin = dp(10f) })

        intent?.getStringExtra(EXTRA_LINK)?.takeIf { it.isNotBlank() }?.let { l ->
            linkEt.setText(l)
            ShareKey.parse(l)?.let { p -> if (p.pwd.isNotEmpty()) pwdEt.setText(p.pwd) }
        }
        inputArea.addView(primaryButton("解析并打开") { open() },
            LinearLayout.LayoutParams(MATCH, dp(44f)).apply { topMargin = dp(12f) })

        backRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        inputArea.addView(backRow, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(10f) })
        root.addView(inputArea, LinearLayout.LayoutParams(MATCH, WRAP))

        // Scrollable list
        val scrollArea = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            setPadding(dp(16f), dp(8f), dp(16f), dp(70f))
            clipToPadding = false
        }
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scrollArea.addView(listBox, ViewGroup.LayoutParams(MATCH, WRAP))
        root.addView(scrollArea, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // Fixed bottom bar
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(22f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
            visibility = View.GONE
        }
        selInfo = TextView(this).apply {
            setTextColor(0xFF6B7A8F.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d); text = "已选 0 项"
        }
        bottomBar.addView(selInfo, LinearLayout.LayoutParams(0, WRAP, 1f))
        bottomBar.addView(smallBtn("下载") { downloadSelected() },
            LinearLayout.LayoutParams(WRAP, dp(34f)).apply { rightMargin = dp(8f) })
        bottomBar.addView(smallBtn("转存", primary = true) { transferSelected() },
            LinearLayout.LayoutParams(WRAP, dp(34f)))
        root.addView(bottomBar, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            leftMargin = dp(16f); rightMargin = dp(16f); bottomMargin = dp(12f)
            gravity = Gravity.BOTTOM
        })
        // Put bottom bar in a FrameLayout wrapper at bottom
        val rootFrame = FrameLayout(this)
        rootFrame.addView(root, FrameLayout.LayoutParams(MATCH, MATCH))
        return rootFrame
    }

    // Override buildContent to be empty since we handle layout in onCreate
    override fun buildContent(container: LinearLayout) {}

    private fun inputBg(): GradientDrawable = GradientDrawable().apply {
        setColor(0xFFF6F8FC.toInt()); cornerRadius = dp(10f).toFloat()
        setStroke(Math.max(1, dp(2f)), 0xFFE8ECF3.toInt())
    }

    private fun smallBtn(text: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text; gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d); setPadding(dp(14f), 0, dp(14f), 0)
            if (primary) {
                setTextColor(0xFFFFFFFF.toInt())
                background = GradientDrawable().apply { setColor(0xFF4F7CFF.toInt()); cornerRadius = dp(17f).toFloat() }
            } else {
                setTextColor(0xFF6B7A8F.toInt())
                background = GradientDrawable().apply {
                    setColor(0x00000000); cornerRadius = dp(17f).toFloat()
                    setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
                }
            }
            isClickable = true; setOnClickListener { onClick() }
        }

    private fun open() {
        val raw = linkEt.text.toString().trim()
        // 用户要求：接收分享同时识别夸克/UC/天翼链接 → 跳转跨盘解析并自动填充链接/提取码
        val crossType = com.pan.mobile.net.CrossPan.detect(raw)
        if (crossType.isNotEmpty()) {
            val i = android.content.Intent(this, CrossPanActivity::class.java)
            i.putExtra(CrossPanActivity.EXTRA_LINK, raw)
            val m = Regex("(?i)[?&#]pwd[_=]([A-Za-z0-9]{1,16})").find(raw)
            val p = m?.groupValues?.getOrNull(1)
                ?: Regex("(?:提取码|密码)\\s*[:：]?\\s*([A-Za-z0-9]{1,16})").find(raw)?.groupValues?.getOrNull(1)
            if (!p.isNullOrEmpty()) i.putExtra(CrossPanActivity.EXTRA_PWD, p)
            startActivity(i)
            finish()   // 关闭接收分享页：跨盘页返回时直达主界面
            return
        }
        val parsed = ShareKey.parse(raw)
        if (parsed == null) { toast("请输入有效的分享链接或分享码"); return }
        key = parsed.key
        pwd = pwdEt.text.toString().trim().ifEmpty { parsed.pwd }
        stack.clear(); selected.clear()
        loadShareDir("0")
    }

    private fun loadShareDir(parentFileId: String) {
        listBox.removeAllViews()
        listBox.addView(loading(), LinearLayout.LayoutParams(MATCH, WRAP))
        // 1:1 对应 1.0.120：share_key=裸key + SharePwd 始终带上，单次请求
        PanApi.shareDir(key, pwd, parentFileId) { list, err ->
            if (isFinishing) return@shareDir
            if (list.isNotEmpty() || err == null) {
                curList = list
                renderShareList(list, err)
            } else {
                listBox.removeAllViews()
                listBox.addView(emptyView(err ?: "分享不存在、已失效或提取码错误"), LinearLayout.LayoutParams(MATCH, WRAP))
            }
        }
    }

    /**
     * 渲染分享目录列表。
     * 空态文案精准区分：
     *  - 根目录（未进入任何子文件夹）为空 → 「链接中暂无文件」（链接本身没有内容）
     *  - 子目录为空（stack 非空）→ 「此目录为空」
     */
    private fun renderShareList(list: List<PanFile>, err: String? = null) {
        listBox.removeAllViews()
        renderBack()
        if (list.isEmpty()) {
            val msg = when {
                err != null -> err
                stack.isEmpty() -> "链接中暂无文件"
                else -> "此目录为空"
            }
            listBox.addView(emptyView(msg), LinearLayout.LayoutParams(MATCH, WRAP))
            return
        }
        list.forEach { f -> listBox.addView(shareRow(f), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(4f) }) }
        refreshSel()
    }

    private fun shareRow(f: PanFile): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(22f).toFloat() }
        }
        val sel = selected.containsKey(f.fileId)
        val ck = TextView(this).apply {
            gravity = Gravity.CENTER; setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            text = if (sel) "✓" else ""
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (sel) { setColor(0xFF4F7CFF.toInt()); setStroke(Math.max(1, dp(2f)), 0xFF4F7CFF.toInt()) }
                else { setColor(0xFFFFFFFF.toInt()); setStroke(Math.max(1, dp(2f)), 0xFFE8ECF3.toInt()) }
            }
        }
        r.addView(ck, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { rightMargin = dp(12f) })
        val icon = ImageView(this).apply { setImageResource(PanFile.iconOf(f)) }
        r.addView(icon, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { rightMargin = dp(12f) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = f.name; setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(TextView(this).apply {
            text = if (f.isDir) "文件夹" else PanFile.fmtSize(f.size)
            setTextColor(0xFF9AA8BB.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        r.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (f.isDir) {
            r.addView(TextView(this).apply {
                text = "›"; setTextColor(0xFFC3C8D1.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * d)
                // 点右侧箭头 → 进入该文件夹（原版 onEnter / data-enter）
                isClickable = true
                setOnClickListener {
                    stack.add(f)
                    loadShareDir(f.fileId.toString())
                }
            }, LinearLayout.LayoutParams(dp(30f), dp(30f)))
        }
        // 点文件主体 → 勾选/取消；文件夹主体 → 进入目录（同箭头）
        r.setOnClickListener {
            if (f.isDir) {
                stack.add(f)
                loadShareDir(f.fileId.toString())
            } else {
                if (selected.containsKey(f.fileId)) selected.remove(f.fileId) else selected[f.fileId] = f
                renderShareList(curList)  // 重渲染当前目录，保持勾选状态（不显示「此目录为空」）
            }
        }
        return r
    }

    private fun renderBack() {
        backRow.removeAllViews()
        if (stack.isEmpty()) { backRow.visibility = View.GONE; return }
        backRow.visibility = View.VISIBLE
        val parentName = if (stack.size > 1) stack[stack.size - 2].name else "分享根目录"
        backRow.addView(TextView(this).apply {
            text = "‹ 返回 $parentName"; setTextColor(0xFF4F7CFF.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            background = GradientDrawable().apply { setColor(0xFFE8EEFF.toInt()); cornerRadius = dp(999f).toFloat() }
            isClickable = true; setOnClickListener {
                if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                loadShareDir(if (stack.isEmpty()) "0" else stack.last().fileId.toString())
            }
        }, LinearLayout.LayoutParams(WRAP, WRAP))
    }

    private fun refreshSel() {
        selInfo.text = "已选 ${selected.size} 项"
        bottomBar.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun downloadSelected() {
        if (selected.isEmpty()) { toast("请先勾选要下载的内容"); return }
        val files = selected.values.filter { !it.isDir }
        if (files.isEmpty()) { toast("已选的都是文件夹，请先转存后再下载"); return }
        files.forEach { f ->
            PanApi.shareDownloadUrl(key, pwd, f) { url, msg ->
                if (isFinishing) return@shareDownloadUrl
                if (url.isNullOrEmpty()) toast(msg ?: "获取直链失败")
                else Tasks.enqueueDirect(this, f.name, f.size, url)
            }
        }
        toast("已加入下载任务 ${files.size} 项")
    }

    private fun transferSelected() {
        if (selected.isEmpty()) { toast("请先勾选要转存的内容"); return }
        val items = selected.values.toList()
        MovePickerDialog.show(this, "转存到", "选择要转存到的文件夹", "确定转存", emptyList()) { targetId ->
            PanApi.shareTransfer(key, pwd, items, targetId) { ok, msg ->
                if (isFinishing) return@shareTransfer
                toast(if (ok) "已转存到所选目录" else ("转存失败：" + msg))
                if (ok) { selected.clear(); refreshSel() }
            }
        }
    }

    private fun loading(): TextView = TextView(this).apply {
        text = "加载中..."; gravity = Gravity.CENTER; setTextColor(0xFF9AA8BB.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d); setPadding(0, dp(30f), 0, 0)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

/**
 * 直链解析 —— 原版 #page-dlink / doDlinkParse
 */
class DlinkActivity : PageActivity() {

    override fun title(): String = "直链解析"

    private lateinit var linkEt: EditText
    private lateinit var pwdEt: EditText
    private lateinit var listBox: LinearLayout
    private lateinit var backRow: LinearLayout
    private var key = ""; private var pwd = ""
    private val stack = ArrayList<PanFile>()

    override fun buildContent(container: LinearLayout) {
        linkEt = linkField("粘贴分享链接或分享码")
        container.addView(withFade(linkEt), LinearLayout.LayoutParams(MATCH, dp(46f)))
        pwdEt = EditText(this).apply {
            hint = "提取码（可留空）"; setHintTextColor(0xFF9AA8BB.toInt()); setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d); setPadding(dp(14f), 0, dp(14f), 0)
            background = GradientDrawable().apply { setColor(0xFFF6F8FC.toInt()); cornerRadius = dp(10f).toFloat(); setStroke(Math.max(1, dp(2f)), 0xFFE8ECF3.toInt()) }
        }
        container.addView(pwdEt, LinearLayout.LayoutParams(MATCH, dp(46f)).apply { topMargin = dp(10f) })
        container.addView(primaryButton("解析") { open() }, LinearLayout.LayoutParams(MATCH, dp(44f)).apply { topMargin = dp(12f) })
        container.addView(TextView(this).apply {
            text = "解析后可复制或直接下载。支持文件夹逐层进入，也可一次复制本目录全部直链。"
            setTextColor(0xFF9AA8BB.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(5f).toFloat(), 1f)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12f) })
        backRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        container.addView(backRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10f) })
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(listBox, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun open() {
        val parsed = ShareKey.parse(linkEt.text.toString())
        if (parsed == null) { Toast.makeText(this, "请输入有效的分享链接或分享码", Toast.LENGTH_SHORT).show(); return }
        key = parsed.key; pwd = pwdEt.text.toString().trim().ifEmpty { parsed.pwd }
        stack.clear(); load("0")
    }

    private fun load(parentFileId: String) {
        listBox.removeAllViews()
        listBox.addView(TextView(this).apply { text = "解析中..."; gravity = Gravity.CENTER; setTextColor(0xFF9AA8BB.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d); setPadding(0, dp(30f), 0, 0) }, LinearLayout.LayoutParams(MATCH, WRAP))
        PanApi.shareDir(key, pwd, parentFileId) { list, err ->
            if (isFinishing) return@shareDir
            listBox.removeAllViews(); renderTop()
            if (list.isEmpty()) { listBox.addView(emptyView(err ?: "此目录为空"), LinearLayout.LayoutParams(MATCH, WRAP)); return@shareDir }
            list.forEach { f -> listBox.addView(dlinkRow(f), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(4f) }) }
        }
    }

    private fun renderTop() {
        backRow.removeAllViews()
        if (stack.isEmpty()) { backRow.visibility = View.GONE; return }
        backRow.visibility = View.VISIBLE
        val parentName = if (stack.size > 1) stack[stack.size - 2].name else "分享根目录"
        backRow.addView(TextView(this).apply {
            text = "‹ 返回 $parentName"; setTextColor(0xFF4F7CFF.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            background = GradientDrawable().apply { setColor(0xFFE8EEFF.toInt()); cornerRadius = dp(999f).toFloat() }
            isClickable = true; setOnClickListener {
                if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                load(if (stack.isEmpty()) "0" else stack.last().fileId.toString())
            }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8f) })
        backRow.addView(TextView(this).apply {
            text = "复制本目录全部直链"; setTextColor(0xFF4F7CFF.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            background = GradientDrawable().apply { setColor(0xFFE8EEFF.toInt()); cornerRadius = dp(999f).toFloat() }
            isClickable = true; setOnClickListener { copyAll() }
        }, LinearLayout.LayoutParams(WRAP, WRAP))
    }

    private fun dlinkRow(f: PanFile): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14f), dp(12f), dp(14f), dp(12f)); background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(22f).toFloat() } }
        val icon = ImageView(this).apply { setImageResource(PanFile.iconOf(f)) }
        r.addView(icon, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { rightMargin = dp(12f) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply { text = f.name; setTextColor(0xFF1A2332.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(TextView(this).apply { text = if (f.isDir) "文件夹" else PanFile.fmtSize(f.size); setTextColor(0xFF9AA8BB.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d) }, LinearLayout.LayoutParams(MATCH, WRAP))
        r.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (f.isDir) { r.addView(TextView(this).apply { text = "›"; setTextColor(0xFFC3C8D1.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * d) }, LinearLayout.LayoutParams(WRAP, WRAP)); r.setOnClickListener { stack.add(f); load(f.fileId.toString()) } }
        else { val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }; btns.addView(linkBtn("复制直链") { resolveAndCopy(f) }, LinearLayout.LayoutParams(WRAP, dp(32f)).apply { rightMargin = dp(6f) }); btns.addView(linkBtn("下载", true) { resolveAndCopy(f, download = true) }, LinearLayout.LayoutParams(WRAP, dp(32f))); r.addView(btns, LinearLayout.LayoutParams(WRAP, WRAP)) }
        return r
    }

    private fun linkBtn(t: String, p: Boolean = false, onClick: () -> Unit): TextView = TextView(this).apply {
        text = t; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d); setPadding(dp(12f), 0, dp(12f), 0)
        if (p) { setTextColor(0xFFFFFFFF.toInt()); background = GradientDrawable().apply { setColor(0xFF4F7CFF.toInt()); cornerRadius = dp(16f).toFloat() } }
        else { setTextColor(0xFF4F7CFF.toInt()); background = GradientDrawable().apply { setColor(0x00000000); cornerRadius = dp(16f).toFloat(); setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt()) } }
        isClickable = true; setOnClickListener { onClick() }
    }

    private fun resolveAndCopy(f: PanFile, download: Boolean = false) {
        PanApi.shareDownloadUrl(key, pwd, f) { url, msg ->
            if (isFinishing) return@shareDownloadUrl
            if (url.isNullOrEmpty()) { Toast.makeText(this, msg ?: "获取直链失败", Toast.LENGTH_SHORT).show(); return@shareDownloadUrl }
            if (download) { PanApiDownload.enqueue(this, f, url); Toast.makeText(this, "已加入下载任务：" + f.name, Toast.LENGTH_SHORT).show() }
            else copy(url)
        }
    }

    private fun copyAll() {
        PanApi.shareDir(key, pwd, if (stack.isEmpty()) "0" else stack.last().fileId.toString()) { list, _ ->
            if (isFinishing) return@shareDir
            val files = list.filter { !it.isDir }
            if (files.isEmpty()) { Toast.makeText(this, "本目录没有可解析的文件", Toast.LENGTH_SHORT).show(); return@shareDir }
            val out = StringBuilder(); var left = files.size
            files.forEach { f -> PanApi.shareDownloadUrl(key, pwd, f) { url, _ -> if (url != null) out.append(f.name).append("\n").append(url).append("\n\n"); left--; if (left == 0 && !isFinishing) copy(out.toString().trim()) } }
        }
    }

    private fun copy(text: String) {
        try { val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager; cm.setPrimaryClip(ClipData.newPlainText("dlink", text)); Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show() }
        catch (t: Throwable) { Toast.makeText(this, "复制失败", Toast.LENGTH_SHORT).show() }
    }
}

object PanApiDownload {
    fun enqueue(ctx: Context, f: PanFile, url: String) { Tasks.enqueueDirect(ctx, f.name, f.size, url) }
}