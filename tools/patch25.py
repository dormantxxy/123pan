# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
def read(rel): return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()
def write(rel, s): io.open(os.path.join(ROOT, rel), "w", encoding="utf-8", newline="").write(s); print("[OK] " + rel)
def patch(rel, old, new, count=1):
    s = read(rel); n = s.count(old)
    if n != count:
        print("[FAIL] %s expected %d found %d" % (rel, count, n)); print(old[:300]); sys.exit(1)
    write(rel, s.replace(old, new, count))

# ============ 音频预览：现代化 UI ============
AUD = "app/src/main/java/com/pan/mobile/AudioPreviewActivity.kt"
s = read(AUD)
a = s.find("    private fun buildUi() {")
b = s.find("    private fun styleSeek() {")
if a < 0 or b <= a:
    print("[FAIL] audio buildUi bounds"); sys.exit(1)
new_ui = '''    private fun buildUi() {
        try { window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000)) } catch (ig: Throwable) { }
        com.pan.mobile.ui.Bars.immersive(window)

        val root = FrameLayout(this)
        root.addView(View(this).apply {
            setBackgroundColor(0x00000000)
            isClickable = true
            setOnClickListener { finish() }
        }, FrameLayout.LayoutParams(MATCH, MATCH))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(26), dp(28), dp(24))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFFFFFFFF.toInt(), 0xFFF3F6FF.toInt())).apply {
                cornerRadius = dp(28f).toFloat()
            }
            elevation = dp(10f).toFloat()
        }

        // 顶部小标题
        card.addView(TextView(this).apply {
            text = "正在播放"
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * resources.displayMetrics.density)
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        // 渐变唱片
        val art = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())).apply {
                shape = GradientDrawable.OVAL
            }
        }
        art.addView(ImageView(this).apply {
            setImageResource(R.drawable.icon_audio_file)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setColorFilter(0xFFFFFFFF.toInt())
            setPadding(dp(22), dp(22), dp(22), dp(22))
        }, FrameLayout.LayoutParams(dp(96), dp(96), Gravity.CENTER))
        card.addView(art, LinearLayout.LayoutParams(dp(96), dp(96)).apply {
            topMargin = dp(18)
            gravity = Gravity.CENTER_HORIZONTAL
        })

        card.addView(TextView(this).apply {
            text = if (TextUtils.isEmpty(title)) "音频" else title
            setTextColor(0xFF181C32.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * resources.displayMetrics.density)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(0, dp(18), 0, 0)
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        statusText = TextView(this).apply {
            text = "正在加载…"
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * resources.displayMetrics.density)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        card.addView(statusText, LinearLayout.LayoutParams(MATCH, WRAP))

        val sb = SeekBar(this).apply { max = 1000 }
        seek = sb
        styleSeek()
        card.addView(sb, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(20) })

        val times = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        timeCur = TextView(this).apply {
            text = "0:00"; setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * resources.displayMetrics.density)
        }
        timeTotal = TextView(this).apply {
            text = "0:00"; setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * resources.displayMetrics.density)
        }
        times.addView(timeCur, LinearLayout.LayoutParams(0, WRAP, 1f))
        times.addView(timeTotal, LinearLayout.LayoutParams(WRAP, WRAP))
        card.addView(times, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(2) })

        playBtn = ImageView(this).apply {
            setImageResource(R.drawable.audio_play)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())).apply { shape = GradientDrawable.OVAL }
            imageTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt())
            isClickable = true
            setOnClickListener { togglePlay() }
        }
        card.addView(playBtn, LinearLayout.LayoutParams(dp(64), dp(64)).apply {
            topMargin = dp(22)
            gravity = Gravity.CENTER_HORIZONTAL
        })

        root.addView(card, FrameLayout.LayoutParams(MATCH, WRAP).apply {
            gravity = Gravity.CENTER
            leftMargin = dp(24); rightMargin = dp(24)
        })
        setContentView(root)

        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) timeCur.text = fmt(p)
            }
            override fun onStartTrackingTouch(s: SeekBar?) { userSeeking = true }
            override fun onStopTrackingTouch(s: SeekBar?) {
                userSeeking = false
                runCatching { player?.seekTo(s?.progress ?: 0) }
            }
        })
    }

'''
s = s[:a] + new_ui + s[b:]
write(AUD, s)
print("[OK] audio modern UI")

# ============ 图片预览：省流 + 双指缩放中可拖动 ============
IMG = "app/src/main/java/com/pan/mobile/ImagePreviewActivity.kt"
patch(IMG,
'''    private fun load(link: String) {
        Thread {
            var data: ByteArray? = null
            try {
                val c = URL(link).openConnection() as HttpURLConnection''',
'''    private fun load(link: String) {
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
                    c = URL(link).openConnection() as HttpURLConnection''')
patch(IMG,
'''                c.connectTimeout = 15000
                c.readTimeout = 60000
                c.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                c.inputStream.use { ins ->''',
'''                    c.connectTimeout = 15000
                    c.readTimeout = 60000
                    c.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                }
                c.inputStream.use { ins ->''')
patch(IMG,
'''            if (e.pointerCount >= 2) {
                lastX = -1f
                return@setOnTouchListener true
            }
            when (e.actionMasked) {''',
'''            when (e.actionMasked) {''')
patch(IMG,
'''                MotionEvent.ACTION_MOVE -> {
                    if (lastX >= 0) {
                        tx += e.x - lastX
                        ty += e.y - lastY
                        image.translationX = tx
                        image.translationY = ty
                    }
                    lastX = e.x
                    lastY = e.y
                }''',
'''                MotionEvent.ACTION_MOVE -> {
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
                }''')

print("ALL OK")
