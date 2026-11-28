package com.pan.mobile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 原生图片预览 —— 移植自旧工程 ImagePreviewActivity.java
 *
 * 圆形进度 + 「正在加载中」；捏合缩放（1~6 倍）+ 双击放大 + 拖动；
 * 整图圆角 12dp；gif/webp 动图用 ImageDecoder 播动画；svg 用离屏 WebView 光栅化。
 */
class ImagePreviewActivity : Activity() {

    private var dark = false
    private var root: FrameLayout? = null
    private var iv: ImageView? = null
    private var tip: TextView? = null
    private var loadingBox: View? = null
    private var loadedBitmap: Bitmap? = null
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f
    private var lastX = -1f
    private var lastY = -1f
    private val ui = Handler(Looper.getMainLooper())

    private val url: String get() = intent?.getStringExtra(EXTRA_URL).orEmpty()
    private val title: String get() = intent?.getStringExtra(EXTRA_TITLE).orEmpty()

    private fun dp(v: Int): Int = Math.round(resources.displayMetrics.density * v)

    private fun bgColor(): Int = if (dark) 0xFF0E1116.toInt() else 0xFFFFFFFF.toInt()
    private fun fgColor(): Int = if (dark) 0xFFE8ECF3.toInt() else 0xFF1A1A1A.toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        buildUi()
        if (url.isNotEmpty()) load(url) else tip?.text = "图片地址为空"
    }

    override fun onConfigurationChanged(nc: Configuration) {
        super.onConfigurationChanged(nc)
        dark = (nc.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        buildUi()
        loadedBitmap?.let { iv?.setImageBitmap(roundBitmap(it, dp(12))) }
    }

    private fun buildUi() {
        // 沉浸：界面直接绘制到状态栏下（图片可放大到状态栏区域）；状态栏图标按明暗反色
        try {
            val w = window
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            w.statusBarColor = 0x00000000
            val dv = w.decorView
            var flags = dv.systemUiVisibility
            flags = flags or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            flags = flags and View.SYSTEM_UI_FLAG_FULLSCREEN.inv()
            flags = if (dark) flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            else flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            dv.systemUiVisibility = flags
        } catch (ig: Throwable) {
            // 忽略
        }

        val r = FrameLayout(this)
        r.setBackgroundColor(bgColor())

        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            background = GradientDrawable().apply {
                setColor(0x00000000)
                cornerRadius = dp(12).toFloat()
            }
        }
        try {
            image.clipToOutline = true
        } catch (ig: Throwable) {
            // 忽略
        }
        // 沉浸 + 图片可放大到状态栏里显示：去掉上边距，图片区域铺满屏幕（含状态栏区）
        r.addView(image, FrameLayout.LayoutParams(MATCH, MATCH).apply {
            setMargins(dp(12), 0, dp(12), dp(12))
            gravity = Gravity.CENTER
        })
        iv = image

        val loading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val bar = LoadingRing(this)
        loading.addView(bar, LinearLayout.LayoutParams(dp(38), dp(38)))
        val t = TextView(this).apply {
            text = "正在加载中"
            setTextColor(fgColor())
            textSize = 13f
        }
        tip = t
        loading.addView(t, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(12) })
        r.addView(loading, FrameLayout.LayoutParams(MATCH, MATCH))
        loadingBox = loading

        setContentView(r)
        root = r

        val sgd = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                scale = (scale * d.scaleFactor).coerceIn(1f, 6f)
                image.scaleX = scale
                image.scaleY = scale
                return true
            }
        })
        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                scale = if (scale > 1.2f) 1f else 2.5f
                image.scaleX = scale
                image.scaleY = scale
                return true
            }

            override fun onDown(e: MotionEvent): Boolean = true
        })
        r.setOnTouchListener { _, e ->
            sgd.onTouchEvent(e)
            gd.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = e.x
                    lastY = e.y
                }
                MotionEvent.ACTION_MOVE -> {
                    // 双指缩放过程中也允许任意拖动（使用焦点位移）
                    if (e.pointerCount >= 2) {
                        val focusX = (e.getX(0) + e.getX(1)) / 2f
                        val focusY = (e.getY(0) + e.getY(1)) / 2f
                        if (lastX >= 0) {
                            tx += focusX - lastX
                            ty += focusY - lastY
                            image.translationX = tx
                            image.translationY = ty
                        }
                        lastX = focusX
                        lastY = focusY
                    } else if (lastX >= 0) {
                        tx += e.x - lastX
                        ty += e.y - lastY
                        image.translationX = tx
                        image.translationY = ty
                        lastX = e.x
                        lastY = e.y
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> lastX = -1f
            }
            true
        }
    }

    private fun load(link: String) {
        Thread {
            var data: ByteArray? = null
            // 省流：优先请求 CDN 缩放图（1440px），失败再回退原图
            val previewLink = if (link.contains("x-oss-process")) link
                else link + (if (link.contains("?")) "&" else "?") + "x-oss-process=image/resize,w_1440/quality,q_85"
            try {
                var c = URL(previewLink).openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 60000
                c.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                if (c.responseCode !in 200..299) {
                    c = URL(link).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000
                    c.readTimeout = 60000
                    c.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                }
                c.inputStream.use { ins ->
                    val bos = ByteArrayOutputStream()
                    val buf = ByteArray(16384)
                    var n = ins.read(buf)
                    while (n > 0) {
                        bos.write(buf, 0, n)
                        n = ins.read(buf)
                    }
                    data = bos.toByteArray()
                }
            } catch (e: Throwable) {
                data = null
            }
            val bytes = data
            if (bytes == null) {
                ui.post { tip?.text = "图片加载失败" }
                return@Thread
            }

            val t = title.lowercase()
            if (t.endsWith(".svg")) {
                val svgText = String(bytes, Charsets.UTF_8)
                ui.post { rasterizeSvg(svgText) }
                return@Thread
            }

            var bmp: Bitmap? = null
            var anim: Drawable? = null
            try {
                val isAnim = t.endsWith(".gif") || t.endsWith(".webp")
                if (isAnim && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    try {
                        val src = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                        anim = ImageDecoder.decodeDrawable(src)
                    } catch (e: Throwable) {
                        anim = null
                    }
                }
                if (anim == null) {
                    val o = BitmapFactory.Options()
                    o.inJustDecodeBounds = true
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                    val dm = resources.displayMetrics
                    val maxSide = Math.max(dm.widthPixels, dm.heightPixels)
                    var sample = 1
                    val longer = Math.max(o.outWidth, o.outHeight)
                    while (longer / sample > maxSide * 2) sample *= 2
                    val o2 = BitmapFactory.Options()
                    o2.inSampleSize = sample
                    bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2)
                }
            } catch (e: Throwable) {
                bmp = null
                anim = null
            }
            val sb = bmp
            val sa = anim
            ui.post {
                loadingBox?.let { b -> runCatching { root?.removeView(b) } }
                loadingBox = null
                if (sa != null) {
                    iv?.setImageDrawable(sa)
                    try {
                        if (sa is AnimatedImageDrawable) sa.start()
                    } catch (ig: Throwable) {
                        // 忽略
                    }
                    return@post
                }
                if (sb == null) {
                    tip?.text = "图片加载失败"
                    return@post
                }
                loadedBitmap = sb
                iv?.setImageBitmap(roundBitmap(sb, dp(12)))
            }
        }.start()
    }

    /** svg：离屏 WebView 光栅化成位图（预览界面仍为原生） */
    private fun rasterizeSvg(svgText: String) {
        try {
            val wv = android.webkit.WebView(this)
            try {
                wv.settings.javaScriptEnabled = false
            } catch (ig: Throwable) {
                // 忽略
            }
            try {
                wv.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            } catch (ig: Throwable) {
                // 忽略
            }
            wv.setBackgroundColor(0x00000000)
            val dm = resources.displayMetrics
            val w = dm.widthPixels
            val h = dm.heightPixels
            root?.addView(wv, FrameLayout.LayoutParams(w, h).apply {
                leftMargin = -20000
                topMargin = -20000
            })
            wv.webViewClient = object : android.webkit.WebViewClient() {
                override fun onPageFinished(view: android.webkit.WebView, u: String) {
                    view.postDelayed({
                        try {
                            view.measure(
                                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
                            )
                            view.layout(0, 0, w, h)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            val c = Canvas(bmp)
                            c.drawColor(0xFFFFFFFF.toInt())
                            view.draw(c)
                            loadingBox?.let { b -> runCatching { root?.removeView(b) } }
                            loadingBox = null
                            iv?.setImageBitmap(roundBitmap(bmp, dp(12)))
                        } catch (e: Throwable) {
                            tip?.text = "图片加载失败"
                        }
                        runCatching { root?.removeView(view) }
                    }, 350)
                }
            }
            val html = "<html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"></head>" +
                "<body style=\"margin:0;background:#ffffff;display:flex;align-items:center;justify-content:center;height:100vh;\">" +
                svgText + "</body></html>"
            wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        } catch (e: Throwable) {
            loadingBox?.let { b -> runCatching { root?.removeView(b) } }
            loadingBox = null
            tip?.text = "图片加载失败"
        }
    }

    private fun roundBitmap(src: Bitmap, r: Int): Bitmap = try {
        val w = src.width
        val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r.toFloat(), r.toFloat(), p)
        out
    } catch (e: Throwable) {
        src
    }

    override fun finish() {
        super.finish()
        try {
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        } catch (ig: Throwable) {
            // 忽略
        }
    }

    /** 现代化加载环：细圆弧旋转（替代系统默认粗圈 ProgressBar） */
    private class LoadingRing(ctx: Context) : View(ctx) {
        private val density = resources.displayMetrics.density
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * density
            strokeCap = Paint.Cap.ROUND
            color = 0xFF4F7CFF.toInt()
        }
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * density
            color = 0xFFE8ECF3.toInt()
        }
        private var angle = 0f
        private val anim = android.animation.ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 900
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { angle = it.animatedValue as Float; invalidate() }
        }

        init { anim.start() }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = Math.min(width, height) / 2f - ring.strokeWidth
            canvas.drawCircle(cx, cy, r, track)
            val rect = RectF(cx - r, cy - r, cx + r, cy + r)
            canvas.drawArc(rect, -90f + angle, 100f, false, ring)
        }

        override fun onDetachedFromWindow() {
            anim.cancel()
            super.onDetachedFromWindow()
        }
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        private const val MATCH = FrameLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = FrameLayout.LayoutParams.WRAP_CONTENT

        fun start(ctx: Context, url: String, title: String) {
            val i = Intent(ctx, ImagePreviewActivity::class.java)
            i.putExtra(EXTRA_URL, url)
            i.putExtra(EXTRA_TITLE, title)
            ctx.startActivity(i)
        }
    }
}
