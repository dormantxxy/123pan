package com.pan.mobile

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pan.mobile.ui.Bars
import com.pan.mobile.ui.ZoomLayout
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * PDF 在线预览。
 *
 * 缩放/移动严格参考旧版 app.js 的 PDF 预览逻辑：
 *   · 内容按页面基准宽度排版，双指缩放只改变显示宽度（0.5x~4x）；
 *   · 放大后由双向滚动容器负责上下左右移动（对应原版 overflow:auto）；
 *   · 不再对整棵页面树做 scaleX/scaleY + translation，避免拖不到边缘、位置跑偏。
 */
class PdfPreviewActivity : Activity() {

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"

        fun start(ctx: Context, url: String, title: String) {
            val i = Intent(ctx, PdfPreviewActivity::class.java)
            i.putExtra(EXTRA_URL, url)
            i.putExtra(EXTRA_TITLE, title)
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

    private lateinit var pages: LinearLayout
    private lateinit var tip: TextView
    private lateinit var zoom: ZoomLayout
    private val pageViews = ArrayList<View>()
    private val ui = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2)
    private var renderer: PdfRenderer? = null
    private var fd: ParcelFileDescriptor? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            Bars.immersive(window)
            window.statusBarColor = 0xFFFFFFFF.toInt()
        } catch (ig: Throwable) { }
        window.decorView.setBackgroundColor(0xFFF0F2F8.toInt())
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF0F2F8.toInt())
        }

        // 顶部标题栏：返回 + 标题（跑马灯）+ 目录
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
            text = title.ifBlank { "PDF 预览" }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, 0, 0)
            setTextColor(0xFF1A2332.toInt())
            maxLines = 1
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            setHorizontallyScrolling(true)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
        }, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { rightMargin = dp(8f) })
        val tocBtn = TextView(this).apply {
            text = "目录"
            gravity = Gravity.CENTER
            setTextColor(0xFF2B6DE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            background = GradientDrawable().apply {
                setColor(0xFFE8EEFF.toInt())
                cornerRadius = dp(999f).toFloat()
            }
            isClickable = true
            setOnClickListener { showToc() }
        }
        bar.addView(tocBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30f)))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val baseW = (resources.displayMetrics.widthPixels - dp(16f)).coerceAtLeast(1)
        zoom = ZoomLayout(this).apply {
            minScale = 0.5f
            maxScale = 4f
        }
        pages = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        zoom.setContent(pages, baseW)
        root.addView(zoom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        tip = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
        }
        root.addView(tip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(40f)
            bottomMargin = dp(40f)
        })

        setContentView(root)
        if (url.isEmpty()) {
            tip.text = "PDF 地址为空"
        } else {
            tip.text = "正在加载..."
            pool.execute { load() }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        pool.shutdownNow()
        runCatching { renderer?.close() }
        runCatching { fd?.close() }
    }

    private fun load() {
        val cache = File(cacheDir, "pdf_preview_" + System.currentTimeMillis() + ".pdf")
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
            val code = conn.responseCode
            if (code < 200 || code >= 300) {
                ui.post { tip.text = "加载失败：HTTP $code" }
                return
            }
            conn.inputStream.use { ins -> FileOutputStream(cache).use { os -> ins.copyTo(os) } }
            ui.post { renderPdf(cache) }
        } catch (e: Exception) {
            ui.post { tip.text = "加载失败：" + (e.message ?: e.javaClass.simpleName) }
        }
    }

    private fun renderPdf(file: File) {
        try {
            fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val r = PdfRenderer(fd!!)
            renderer = r
            val count = r.pageCount
            if (count <= 0) {
                tip.text = "PDF 没有页面"
                return
            }
            tip.text = ""
            pages.removeAllViews()
            pageViews.clear()
            val baseW = (resources.displayMetrics.widthPixels - dp(16f)).coerceAtLeast(1)
            // 渲染分辨率略高于基准宽度，放大时更清晰；布局宽度仍按 baseW 计算。
            val renderW = (baseW * 2f).toInt().coerceAtLeast(1)
            for (i in 0 until count) {
                val page = r.openPage(i)
                val ratio = page.width.toFloat() / page.height.toFloat()
                val h = Math.max(1, (renderW / ratio).toInt())
                val bmp = Bitmap.createBitmap(renderW, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                val pv = ImageView(this).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundColor(Color.WHITE)
                }
                pageViews.add(pv)
                pages.addView(pv, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.max(1, (baseW / ratio).toInt())
                ).apply { bottomMargin = dp(10f) })
            }
            tip.text = ""
        } catch (e: Exception) {
            tip.text = "打开失败：" + (e.message ?: e.javaClass.simpleName)
        }
    }

    /** 目录：按页码跳转 */
    private fun showToc() {
        if (pageViews.isEmpty()) return
        val dlg = Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val root = FrameLayout(this)
        root.addView(View(this).apply {
            setBackgroundColor(Bars.MASK)
            setOnClickListener { dlg.dismiss() }
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(20f).toFloat()
            }
            setPadding(dp(16f), dp(16f), dp(16f), dp(10f))
        }
        panel.addView(TextView(this).apply {
            text = "目录（共 " + pageViews.size + " 页）"
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            setPadding(dp(4f), 0, 0, dp(8f))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val listScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pageViews.forEachIndexed { i, _ ->
            list.addView(TextView(this).apply {
                text = "第 " + (i + 1) + " 页"
                setTextColor(0xFF1A2332.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                isClickable = true
                setOnClickListener {
                    dlg.dismiss()
                    val target = pages.getChildAt(i)
                    if (target != null) zoom.scrollToContentY(target.top)
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        listScroll.addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        panel.addView(listScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320f)))
        root.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM
            leftMargin = dp(14f); rightMargin = dp(14f); bottomMargin = dp(16f)
        })
        dlg.setContentView(root)
        Bars.dialog(dlg)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dlg.show()
        Bars.dialog(dlg)
    }
}
