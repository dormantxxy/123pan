package com.pan.mobile.ui

import android.os.Bundle
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.CrossPan
import com.pan.mobile.net.Tasks

/**
 * 跨盘分享解析页（夸克 / UC）—— 原版 crosspan.js openCover UI
 * 布局：输入区（不滚动）+ 列表（可滚动）+ 底部下载栏（选中时显示，固定下方）
 */
class CrossPanActivity : PageActivity() {

    companion object {
        const val EXTRA_LINK = "extra_link"
        const val EXTRA_PWD = "extra_pwd"
    }

    override fun title(): String = "跨盘解析"

    private lateinit var linkEt: EditText
    private lateinit var pwdEt: EditText
    private lateinit var listBox: LinearLayout
    private lateinit var selInfo: TextView
    private lateinit var bottomBar: LinearLayout
    private lateinit var upRow: LinearLayout
    private lateinit var tipTv: TextView

    private var type = ""
    private var pdir = "0"
    private lateinit var loginBtn: TextView
    private val dirStack = ArrayList<String>()
    private val selected = LinkedHashMap<String, CrossPan.Entry>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildCrossUI())
        buildContent(content)
    }

    private fun buildCrossUI(): View {
        setStatusBar()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFFF0F2F8.toInt()) }

        // Header：与其它二级页（接收分享）完全一致 —— FrameLayout 绝对居中标题 + back.xml 图标
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(0, statusBarH, 0, 0)
        }
        val headBar = android.widget.FrameLayout(this)
        val back = ImageView(this).apply {
            setImageResource(com.pan.mobile.R.drawable.back)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            isClickable = true
            setOnClickListener { finish() }
        }
        headBar.addView(back, android.widget.FrameLayout.LayoutParams(dp(40f), MATCH).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            leftMargin = dp(6f)
        })
        headBar.addView(TextView(this).apply {
            text = title()
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, android.widget.FrameLayout.LayoutParams(WRAP, MATCH).apply { gravity = Gravity.CENTER })
        headerRight = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        loginBtn = TextView(this).apply {
            text = "登录"; setTextColor(0xFF4F7CFF.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f)); isClickable = true; setOnClickListener { loginCookie() }
        }
        headerRight.addView(loginBtn, LinearLayout.LayoutParams(WRAP, WRAP))
        headBar.addView(headerRight, android.widget.FrameLayout.LayoutParams(WRAP, MATCH).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            rightMargin = dp(12f)
        })
        head.addView(headBar, LinearLayout.LayoutParams(MATCH, dp(52f)))
        root.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(View(this).apply { setBackgroundColor(0xFFE8ECF3.toInt()) }, LinearLayout.LayoutParams(MATCH, Math.max(1, dp(1f))))

        // Input area (fixed, not scrolling)
        val inputArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16f), dp(12f), dp(16f), 0) }
        linkEt = linkField("粘贴分享链接（夸克 / UC / 移动云盘 / 天翼 / 百度 / 蓝奏云）")
        inputArea.addView(withFade(linkEt), LinearLayout.LayoutParams(MATCH, dp(46f)))
        pwdEt = EditText(this).apply {
            hint = "提取码（可留空）"; setHintTextColor(0xFF9AA8BB.toInt()); setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d); setPadding(dp(14f), 0, dp(14f), 0); background = inputBg()
        }
        inputArea.addView(pwdEt, LinearLayout.LayoutParams(MATCH, dp(46f)).apply { topMargin = dp(10f) })
        val inLink = intent?.getStringExtra(EXTRA_LINK)
        inLink?.takeIf { it.isNotBlank() }?.let { l -> linkEt.setText(l); type = CrossPan.detect(l) }
        intent?.getStringExtra(EXTRA_PWD)?.takeIf { it.isNotBlank() }?.let { p -> pwdEt.setText(p) }
        // 剪贴板/分享文本里常带「提取码：xxxx」→ 自动带进提取码框
        if (pwdEt.text.isNullOrBlank() && !inLink.isNullOrBlank()) {
            // 天翼是「访问码：a5am」，百度是「提取码：xxxx」/「pwd=8888」，夸克/UC 是「密码：xxxx」
            Regex("(?i)(?:访问码|访问密码|提取码|提取密码|密码|pwd|password)\\s*[:：=＝]?\\s*([A-Za-z0-9]{2,12})")
                .find(inLink)?.groupValues?.get(1)
                ?.takeIf { !it.equals("null", true) && !it.equals("none", true) }
                ?.let { pwdEt.setText(it) }
        }
        inputArea.addView(primaryButton("解析并打开") { open() }, LinearLayout.LayoutParams(MATCH, dp(44f)).apply { topMargin = dp(12f) })

        // 只有「App 识别剪贴板/深链后自动填充」才自动解析；用户手动填写不自动解析（点「解析并打开」）
        // 蓝奏云免登录；移动云盘列目录免登录、但**取链要登录**，所以保留「登录」按钮
        loginBtn.visibility = if (type == "lanzou") View.GONE else View.VISIBLE
        val autoLink = intent?.getStringExtra(EXTRA_LINK)
        if (!autoLink.isNullOrBlank() && CrossPan.detect(autoLink).isNotEmpty()) {
            linkEt.postDelayed({ open(true) }, 250)
        }

        tipTv = TextView(this).apply {
            setTextColor(0xFF6B7A8F.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(6f).toFloat(), 1f); setPadding(0, dp(8f), 0, 0)
        }
        inputArea.addView(tipTv, LinearLayout.LayoutParams(MATCH, WRAP))

        upRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        upRow.addView(TextView(this).apply {
            text = "↰  返回上级"; setTextColor(0xFF4F7CFF.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(4f), dp(8f), dp(4f), dp(8f)); isClickable = true; setOnClickListener { goUp() }
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        inputArea.addView(upRow, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(inputArea, LinearLayout.LayoutParams(MATCH, WRAP))

        // Scrollable list
        val scrollArea = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; setPadding(dp(16f), dp(8f), dp(16f), dp(70f)); clipToPadding = false
        }
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scrollArea.addView(listBox, ViewGroup.LayoutParams(MATCH, WRAP))
        root.addView(scrollArea, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // Fixed bottom bar (only shown when selected)
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(22f).toFloat(); setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt()) }
            visibility = View.GONE
        }
        selInfo = TextView(this).apply { setTextColor(0xFF6B7A8F.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d); text = "已选 0 项" }
        bottomBar.addView(selInfo, LinearLayout.LayoutParams(0, WRAP, 1f))
        bottomBar.addView(smallBtn("下载", primary = true) { downloadSelected() }, LinearLayout.LayoutParams(WRAP, dp(34f)))
        root.addView(bottomBar, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            leftMargin = dp(16f); rightMargin = dp(16f); bottomMargin = dp(12f)
        })

        val rootFrame = android.widget.FrameLayout(this)
        rootFrame.addView(root, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        return rootFrame
    }

    override fun buildContent(container: LinearLayout) {}

    // 返回键：与「接收分享」一致 —— 直接关闭本页（不再逐级返回上级目录）

    private fun inputBg(): GradientDrawable = GradientDrawable().apply { setColor(0xFFF6F8FC.toInt()); cornerRadius = dp(10f).toFloat(); setStroke(Math.max(1, dp(2f)), 0xFFE8ECF3.toInt()) }

    private fun smallBtn(text: String, primary: Boolean = false, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d); setPadding(dp(14f), 0, dp(14f), 0)
        if (primary) { setTextColor(0xFFFFFFFF.toInt()); background = GradientDrawable().apply { setColor(0xFF4F7CFF.toInt()); cornerRadius = dp(17f).toFloat() } }
        else { setTextColor(0xFF6B7A8F.toInt()); background = GradientDrawable().apply { setColor(0x00000000); cornerRadius = dp(17f).toFloat(); setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt()) } }
        isClickable = true; setOnClickListener { onClick() }
    }

    private fun loginCookie() {
        val t = if (type.isNotEmpty()) type else CrossPan.detect(linkEt.text.toString().trim()).ifEmpty { "quark" }
        // 移动云盘 / 天翼云盘 / 百度网盘：一键获取（可见页面，页内还有「手动粘贴」）；其他网盘仍走手动粘贴
        if (t == "mcloud" || t == "189" || t == "baidu") {
            AuthCaptureActivity.onDone = {
                if (!isFinishing) {
                    toast("已保存，正在重新解析")
                    open(true)
                }
            }
            startActivity(android.content.Intent(this, AuthCaptureActivity::class.java).apply {
                putExtra(AuthCaptureActivity.EXTRA_TYPE, t)
                putExtra(AuthCaptureActivity.EXTRA_LINK, linkEt.text.toString().trim())
            })
            return
        }
        Dialogs.input(
            this,
            CrossPan.displayName(t) + " Cookie",
            CrossPan.cookieOf(t),
            "粘贴浏览器复制到的完整 Cookie"
        ) { v ->
            CrossPan.setCookie(t, v)
            toast(if (v.isEmpty()) "已清除" else "已保存，可重新解析")
        }
    }

    private fun open(silent: Boolean = false) {
        val text = linkEt.text.toString().trim()
        if (text.isEmpty()) { if (!silent) toast("请粘贴分享链接"); return }
        val t = CrossPan.detect(text)
        if (t.isEmpty()) { if (!silent) toast("仅支持夸克/UC/移动云盘/天翼/百度/蓝奏云分享链接"); return }
        type = t
        loginBtn.visibility = if (t == "lanzou") View.GONE else View.VISIBLE
        // ★手动粘贴的文本也自动带出提取码（支持「提取码: 31eh」「pwd=8888」两种写法）
        if (pwdEt.text.isNullOrBlank()) {
            Regex("(?i)(?:访问码|访问密码|提取码|提取密码|密码|pwd|password)\\s*[:：=＝]?\\s*([A-Za-z0-9]{2,12})")
                .find(text)?.groupValues?.get(1)
                ?.takeIf { !it.equals("null", true) && !it.equals("none", true) }
                ?.let { pwdEt.setText(it) }
        }
        val cands = CrossPan.candidates(text)
        if (cands.isEmpty()) {
            // 回显链接前 60 字，方便把真实链接发回来定位
            if (!silent) toast("无法识别分享码，请用分享页的完整链接：" + text.take(60))
            return
        }
        pdir = "0"; dirStack.clear()
        CrossPan.setSourceLink(text)
        startResolve(t, cands[0], pwdEt.text.toString().trim(), "0")
    }

    private fun startResolve(t: String, key: String, pwd: String, dir: String) {
        selected.clear(); bottomBar.visibility = View.GONE
        listBox.removeAllViews()
        listBox.addView(TextView(this).apply { text = "解析中..."; gravity = Gravity.CENTER; setTextColor(0xFF9AA8BB.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d); setPadding(0, dp(40f), 0, 0) }, LinearLayout.LayoutParams(MATCH, WRAP))
        CrossPan.resolve(t, key, pwd, dir) { list, err ->
            if (isFinishing) return@resolve
            if (list.isEmpty()) renderEmpty(err ?: "分享为空") else render(list)
        }
    }

    private fun renderEmpty(msg: String) { listBox.removeAllViews(); listBox.addView(emptyView(msg), LinearLayout.LayoutParams(MATCH, WRAP)) }

    private fun render(list: List<CrossPan.Entry>) {
        listBox.removeAllViews()
        upRow.visibility = if (dirStack.isNotEmpty()) View.VISIBLE else View.GONE
        // 原版：返回上级  + 路径提示
        tipTv.text = if (dirStack.isNotEmpty()) "路径: " + dirStack.joinToString(" / ") else ""
        list.forEach { e -> listBox.addView(buildRow(e), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6f) }) }
        updateSelInfo()
    }

    // 1:1 原版 crosspan.js rd(): 使用图标 + 标签样式
    private fun buildRow(e: CrossPan.Entry): LinearLayout {
        val sel = selected.containsKey(e.fid)
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(22f).toFloat() }
        }
        // 文件图标（原版 iconNode）
        val icon = ImageView(this).apply {
            setImageResource(
                if (e.isDir) com.pan.mobile.R.drawable.foler
                else if (!e.name.contains('.')) com.pan.mobile.R.drawable.unknown_file
                else PanFile.iconOfName(e.name)
            )
        }
        r.addView(icon, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { rightMargin = dp(12f) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = e.name; setTextColor(0xFF1A2332.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        val tag = CrossPan.displayName(e.disk)
        val metaRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        metaRow.addView(TextView(this).apply {
            text = "【" + CrossPan.displayName(e.disk) + "】"
            setTextColor(0xFF4F7CFF.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 10f * d); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(6f), dp(1f), dp(6f), dp(1f))
            background = GradientDrawable().apply { setColor(0xFFE8EEFF.toInt()); cornerRadius = dp(6f).toFloat() }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(6f) })
        metaRow.addView(TextView(this).apply {
            text = if (e.isDir) "文件夹" else PanFile.fmtSize(e.size)
            setTextColor(0xFF9AA8BB.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        col.addView(metaRow, LinearLayout.LayoutParams(MATCH, WRAP))
        r.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))

        // 勾选标记
        val ck = TextView(this).apply {
            text = if (sel) "✓" else "○"
            setTextColor(if (e.isDir) 0xFFC3C8D1.toInt() else 0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
        }
        r.addView(ck, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(8f) })

        r.setOnClickListener {
            if (e.isDir) { dirStack.add(pdir); val nav = CrossPan.navIdOf(e); pdir = nav; CrossPan.openDir(nav) { list2, err2 -> if (isFinishing) return@openDir; if (list2.isEmpty()) renderEmpty(err2 ?: "空文件夹") else render(list2) }; return@setOnClickListener }
            if (selected.containsKey(e.fid)) selected.remove(e.fid) else selected[e.fid] = e
            ck.text = if (selected.containsKey(e.fid)) "✓" else "○"; updateSelInfo()
        }
        return r
    }

    private fun updateSelInfo() {
        selInfo.text = "已选 " + selected.size + " 项"
        bottomBar.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun goUp() {
        if (dirStack.isEmpty()) { pdir = "0"; upRow.visibility = View.GONE; startResolve(type, CrossPan.sessionKey(), CrossPan.sessionPwd(), "0") }
        else { pdir = dirStack.removeAt(dirStack.size - 1); startResolve(type, CrossPan.sessionKey(), CrossPan.sessionPwd(), pdir) }
    }

    private fun downloadSelected() {
        if (selected.isEmpty()) { toast("请先勾选文件"); return }
        val entries = selected.values.toList()
        toast("开始取链（" + entries.size + " 项）...")
        entries.forEach { e -> CrossPan.downloadUrl(e) { link, err -> if (isFinishing) return@downloadUrl; if (link.isNullOrEmpty()) { toast(err ?: "取链失败"); return@downloadUrl }; val label = e.name; Tasks.enqueueCross(this, label, e.size, link, e.disk); toast("已加入下载队列：" + label) } }
        selected.clear(); updateSelInfo()
    }

    private fun toast(s: String) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() }
}