package com.pan.mobile

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.net.UploadManager
import com.pan.mobile.ui.CodeSyntax
import com.pan.mobile.ui.SyntaxHighlighter
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 文本预览 / 编辑 / 保存。
 *
 * - 默认预览态：不显示「保存」；.html/.htm 默认渲染网页，可切「源码」只读查看。
 * - 点「编辑」后：编辑器可写，显示「保存」；保存用原文件同名覆盖上传（duplicate=2，对应原版 _saveText），
 *   完成后回到预览态，直接显示保存后的内容。
 * - 支持：txt log ini cfg conf csv md json xml yaml yml py java c cpp h kt js css html htm bat sh sql
 */
class TextPreviewActivity : Activity() {

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
        const val EXTRA_PARENT = "parent"
        const val EXTRA_EXTERNAL_URI = "external_uri"

        fun start(ctx: Context, url: String, title: String, parentId: Long = 0L, externalUri: String? = null) {
            val i = Intent(ctx, TextPreviewActivity::class.java)
            i.putExtra(EXTRA_URL, url)
            i.putExtra(EXTRA_TITLE, title)
            i.putExtra(EXTRA_PARENT, parentId)
            i.putExtra(EXTRA_EXTERNAL_URI, externalUri)
            ctx.startActivity(i)
        }

        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d + 0.5f).toInt()

    private val url: String get() = intent?.getStringExtra(EXTRA_URL).orEmpty()
    private val title: String get() = intent?.getStringExtra(EXTRA_TITLE).orEmpty()
    private val parentId: Long get() = intent?.getLongExtra(EXTRA_PARENT, 0L) ?: 0L
    private val externalUri: String? get() = intent?.getStringExtra(EXTRA_EXTERNAL_URI)

    private var dark = false
    private var colBg = 0xFFF7F8FA.toInt()
    private var colBar = 0xFFFFFFFF.toInt()
    private var colFg = 0xFF22252B.toInt()
    private var colSub = 0xFF8A919E.toInt()
    private var colBd = 0xFFE4E7EC.toInt()

    private var editor: EditText? = null
    private var web: WebView? = null
    private var tip: TextView? = null
    private var titleView: TextView? = null
    private var srcBtn: TextView? = null
    private var renderBtn: TextView? = null
    private var editBtn: TextView? = null
    private var saveBtn: TextView? = null
    private var copyBtn: TextView? = null
    /** 字号（原版默认 14px，范围 2~32px；文本不能用 transform 缩放，否则光标/选区错位） */
    private var fs = 14f

    private var fullText: String? = null
    private var loaded = false
    private var editing = false
    private var loadedBytes = 0
    private var eof = false
    private var loadingMore = false
    private val pageBytes = 3 * 64 * 1024
    private var sourceMode = false

    private val ui = Handler(Looper.getMainLooper())
    private var highlightTask: Runnable? = null

    private fun isHtmlFile(): Boolean {
        val e = title.substringAfterLast('.', "").lowercase()
        return e == "html" || e == "htm"
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        computeTheme()
        buildUi()
        val inline = intent?.getStringExtra(EXTRA_TEXT).orEmpty()
        if (inline.isNotEmpty()) {
            fullText = inline
            loaded = true
            onReady()
        } else if (url.isNotEmpty()) {
            load()
        } else {
            tip?.text = "内容为空"
        }
    }

    private fun computeTheme() {
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        colBg = if (dark) 0xFF14171D.toInt() else 0xFFF7F8FA.toInt()
        colBar = if (dark) 0xFF1C2027.toInt() else 0xFFFFFFFF.toInt()
        colFg = if (dark) 0xFFE6E9EF.toInt() else 0xFF22252B.toInt()
        colSub = if (dark) 0xFF8A919E.toInt() else 0xFF8A919E.toInt()
        colBd = if (dark) 0xFF2A2F38.toInt() else 0xFFE4E7EC.toInt()
    }

    private fun applyStatusBarIcons() {
        try {
            val w = window
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            w.statusBarColor = 0x00000000
            var f = w.decorView.systemUiVisibility
            f = f or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            f = if (dark) f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            else f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            w.decorView.systemUiVisibility = f
        } catch (ig: Throwable) {
            // 忽略
        }
    }

    private val statusBarH: Int by lazy {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    }

    private fun chip(text: String, onClick: (() -> Unit)? = null): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
        setTextColor(0xFF4673D3.toInt())
        setPadding(dp(12f), 0, dp(12f), 0)
        background = GradientDrawable().apply {
            setColor(0xFFEDF2FF.toInt())
            cornerRadius = dp(999f).toFloat()
        }
        isClickable = true
        visibility = View.GONE
        onClick?.let { setOnClickListener { it() } }
    }

    private fun buildUi() {
        applyStatusBarIcons()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colBg)
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(colBar)
            setPadding(dp(8f), dp(8f) + statusBarH, dp(12f), dp(8f))
        }
        val back = android.widget.ImageView(this).apply {
            setImageResource(com.pan.mobile.R.drawable.back)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setColorFilter(colFg)
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            isClickable = true
            setOnClickListener { finish() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(42f), dp(44f)))
        titleView = TextView(this).apply {
            text = title.ifBlank { "文本" }
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(colFg)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            setHorizontallyScrolling(true)
            setPadding(dp(4f), 0, 0, 0)
        }
        bar.addView(titleView, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { rightMargin = dp(8f) })

        copyBtn = chip("复制") { copyAll() }
        editBtn = chip("编辑") { enterEdit() }
        saveBtn = chip("保存") { save() }
        srcBtn = chip("源码") { switchSource(true) }
        renderBtn = chip("预览") { switchSource(false) }

        bar.addView(copyBtn, LinearLayout.LayoutParams(WRAP, dp(30f)).apply { rightMargin = dp(8f) })
        if (isHtmlFile()) {
            bar.addView(srcBtn, LinearLayout.LayoutParams(WRAP, dp(30f)).apply { rightMargin = dp(8f) })
            bar.addView(renderBtn, LinearLayout.LayoutParams(WRAP, dp(30f)).apply { rightMargin = dp(8f) })
        }
        bar.addView(editBtn, LinearLayout.LayoutParams(WRAP, dp(30f)).apply { rightMargin = dp(8f) })
        bar.addView(saveBtn, LinearLayout.LayoutParams(WRAP, dp(30f)))
        saveBtn?.visibility = View.GONE

        val divider = View(this).apply { setBackgroundColor(colBd) }
        root.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(divider, LinearLayout.LayoutParams(MATCH, Math.max(1, dp(1f))))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
        }
        root.addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val edt = EditText(this).apply {
            setTextColor(colFg)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, fs * d)
            setHintTextColor(colSub)
            hint = "内容将显示在这里"
            background = GradientDrawable().apply {
                setColor(colBar)
                cornerRadius = dp(12f).toFloat()
                setStroke(Math.max(1, dp(1f)), colBd)
            }
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            scrollBarStyle = View.SCROLLBARS_INSIDE_INSET
        }
        body.addView(edt, LinearLayout.LayoutParams(MATCH, MATCH))
        editor = edt
        edt.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) { scheduleHighlight() }
        })
        // 文本缩放：严格按原版逻辑只改字号（textarea 不能用 transform 缩放，光标/选区会错位）
        val scaleDetector = android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private var startSpan = 0f
            private var startFs = fs
            override fun onScaleBegin(detector: android.view.ScaleGestureDetector): Boolean {
                startSpan = detector.currentSpan
                startFs = fs
                return true
            }
            override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                if (startSpan > 0f) setFs(startFs * detector.currentSpan / startSpan)
                return true
            }
        })
        edt.setOnTouchListener { _, e ->
            scaleDetector.onTouchEvent(e)
            scaleDetector.isInProgress
        }
        edt.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (!isHtmlFile() && scrollY + edt.height >= edt.layout.height - dp(120f) && !eof && !loadingMore) loadMore()
        }

        val wv = WebView(this)
        wv.setBackgroundColor(colBg)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.cacheMode = WebSettings.LOAD_DEFAULT
        wv.settings.setSupportZoom(true)
        wv.settings.builtInZoomControls = true
        wv.settings.displayZoomControls = false
        wv.webViewClient = WebViewClient()
        wv.webChromeClient = WebChromeClient()
        wv.visibility = View.GONE
        body.addView(wv, LinearLayout.LayoutParams(MATCH, MATCH))
        web = wv

        tip = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(colSub)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(0, dp(24f), 0, 0)
        }
        body.addView(tip, LinearLayout.LayoutParams(MATCH, WRAP))
        tip?.visibility = View.GONE

        setContentView(root)
        refreshMode()
    }

    private fun refreshMode() {
        val html = isHtmlFile()
        editor?.setTextSize(TypedValue.COMPLEX_UNIT_PX, fs * d)
        copyBtn?.visibility = View.VISIBLE
        if (html) {
            srcBtn?.visibility = View.VISIBLE
            renderBtn?.visibility = if (editing) View.GONE else View.VISIBLE
            when {
                editing -> {
                    editor?.isEnabled = true
                    editor?.visibility = View.VISIBLE
                    web?.visibility = View.GONE
                }
                sourceMode -> {
                    editor?.isEnabled = false
                    editor?.visibility = View.VISIBLE
                    web?.visibility = View.GONE
                }
                else -> {
                    editor?.visibility = View.GONE
                    web?.visibility = View.VISIBLE
                    web?.loadDataWithBaseURL(null, fullText ?: "", "text/html", "utf-8", null)
                }
            }
        } else {
            srcBtn?.visibility = View.GONE
            renderBtn?.visibility = View.GONE
            editor?.visibility = View.VISIBLE
            editor?.isEnabled = true
            editor?.isFocusable = editing
            editor?.isFocusableInTouchMode = editing
            editor?.isCursorVisible = editing
            web?.visibility = View.GONE
        }
        editBtn?.visibility = if (editing) View.GONE else View.VISIBLE
        saveBtn?.visibility = if (editing) View.VISIBLE else View.GONE
        if (editing) {
            if (editor?.text.isNullOrEmpty() && fullText != null) editor?.setText(fullText)
            editor?.setSelection(editor?.text?.length ?: 0)
        } else {
            editor?.setText(fullText ?: "")
        }
        applySyntaxNow()
    }

    private fun scheduleHighlight() {
        val syntax = SyntaxHighlighter.detect(title) ?: return
        if (syntax == CodeSyntax.HTML && !editing && !sourceMode) return
        highlightTask?.let { ui.removeCallbacks(it) }
        val t = Runnable {
            highlightTask = null
            applySyntaxNow()
        }
        highlightTask = t
        ui.postDelayed(t, 120)
    }

    private fun applySyntaxNow() {
        val e = editor ?: return
        val syntax = SyntaxHighlighter.detect(title) ?: return
        if (syntax == CodeSyntax.HTML && !editing && !sourceMode) return
        SyntaxHighlighter.apply(e.text, syntax, dark)
    }

    /** 原版 _setFs：字号 2~32px，双指捏合改字号（不用按钮） */
    private fun setFs(v: Float) {
        fs = v.coerceIn(2f, 32f)
        editor?.setTextSize(TypedValue.COMPLEX_UNIT_PX, fs * d)
    }

    private fun switchSource(src: Boolean) {
        if (editing) return
        sourceMode = src
        refreshMode()
    }

    private fun enterEdit() {
        editing = true
        sourceMode = false
        refreshMode()
    }

    private fun copyAll() {
        val t = fullText ?: ""
        if (t.isEmpty()) {
            Toast.makeText(this, "内容为空", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(title, t))
            Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
        } catch (ig: Throwable) {
            Toast.makeText(this, "复制失败", Toast.LENGTH_SHORT).show()
        }
    }

    private fun save() {
        val text = editor?.text?.toString() ?: ""
        if (text.isEmpty()) {
            Toast.makeText(this, "内容为空，无法保存", Toast.LENGTH_SHORT).show()
            return
        }
        val extUri = externalUri
        if (!extUri.isNullOrEmpty()) {
            // 外部打开：直接写回原文件，不进缓存、不进上传列表
            try {
                ExternalFileUtil.writeText(this, extUri, text)
                fullText = text
                loaded = true
                editing = false
                refreshMode()
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
            } catch (e: Throwable) {
                Toast.makeText(this, "保存失败：" + (e.message ?: e.javaClass.simpleName), Toast.LENGTH_SHORT).show()
            }
            return
        }
        Toast.makeText(this, "正在保存…", Toast.LENGTH_SHORT).show()
        val name = title.ifBlank { "文本.txt" }
        // 照原版 _saveText：upload_request(duplicate=2) → s3_upload_object/auth → PUT → upload_complete/v2
        UploadManager.saveText(this, name, parentId, text) { ok, msg ->
            if (ok) {
                fullText = text
                loaded = true
                editing = false
                refreshMode()
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "保存失败：" + msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun load() {
        tip?.visibility = View.VISIBLE
        tip?.text = "加载中…"
        if (isHtmlFile()) { loadAll(); return }
        loadedBytes = 0; eof = false
        loadBatch { text ->
            fullText = text
            loaded = true
            onReady()
            ui.postDelayed({ if (!eof && !loadingMore) loadMore() }, 500)
        }
    }

    /** HTML 整页加载（HTML 不参与分页流式） */
    private fun loadAll() {
        Thread {
            var text = ""
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000; conn.readTimeout = 60000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                val code = conn.responseCode
                text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                conn.disconnect()
            } catch (e: Throwable) {}
            ui.post { fullText = text; loaded = true; onReady() }
        }.start()
    }

    /** 分页流式读取：每批 3×64KB（Range） */
    private fun loadBatch(cb: (String) -> Unit) {
        Thread {
            val sb = StringBuilder()
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000; conn.readTimeout = 60000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                conn.setRequestProperty("Range", "bytes=" + loadedBytes + "-" + (loadedBytes + pageBytes - 1))
                val code = conn.responseCode
                val ins = if (code in 200..299) conn.inputStream else conn.errorStream
                val bytes = ins?.use { it.readBytes() } ?: ByteArray(0)
                loadedBytes += bytes.size
                if (bytes.size < pageBytes) eof = true
                sb.append(String(bytes, Charsets.UTF_8))
                conn.disconnect()
            } catch (t: Throwable) { eof = true }
            val text = sb.toString()
            ui.post { cb(text) }
        }.start()
    }

    private fun loadMore() {
        if (isHtmlFile() || loadingMore || eof) return
        loadingMore = true
        loadBatch { text ->
            loadingMore = false
            if (text.isEmpty()) { eof = true; return@loadBatch }
            fullText = (fullText ?: "") + text
            editor?.post { editor?.append(text) }
        }
    }

    private fun onReady() {
        tip?.visibility = View.GONE
        refreshMode()
    }

    override fun onDestroy() {
        super.onDestroy()
        highlightTask?.let { ui.removeCallbacks(it) }
    }

    override fun finish() {
        super.finish()
        try {
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        } catch (ig: Throwable) {
            // 忽略
        }
    }
}