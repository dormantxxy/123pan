package com.pan.mobile

import android.animation.ObjectAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.view.animation.LinearInterpolator
import com.pan.mobile.ui.WaveSeekBar

/**
 * 原生音频预览 —— 对应原版音频弹窗（#audio-player-overlay / showAudioPlayer / toggleAudioDialogPlay）
 *
 * 深色背景 + 居中卡片：文件名 / 时长 / 细进度条（可拖动）/ 时间 / 播放暂停按钮。
 * 与视频预览同一套细进度条样式（3dp 圆角，蓝底 + 半透灰槽）。
 */
class AudioPreviewActivity : Activity() {

    private var player: MediaPlayer? = null
    private var playing = false
    private var prepared = false
    private var userSeeking = false

    private lateinit var seek: WaveSeekBar
    private var artView: FrameLayout? = null
    private var artAnimator: ObjectAnimator? = null
    private lateinit var timeCur: TextView
    private lateinit var timeTotal: TextView
    private lateinit var playBtn: ImageView
    private lateinit var statusText: TextView

    private val ui = Handler(Looper.getMainLooper())

    private val url: String get() = intent?.getStringExtra(EXTRA_URL).orEmpty()
    private val title: String get() = intent?.getStringExtra(EXTRA_TITLE).orEmpty()

    private fun dp(v: Int): Int = Math.round(resources.displayMetrics.density * v)

    private fun dp(v: Float): Int = Math.round(resources.displayMetrics.density * v)

    private val ticker = object : Runnable {
        override fun run() {
            try {
                val p = player
                if (p != null && prepared && !userSeeking) {
                    val pos = p.currentPosition
                    val dur = p.duration
                    if (dur > 0) {
                        seek.max = dur
                        seek.progress = pos
                        timeTotal.text = fmt(dur)
                    }
                    timeCur.text = fmt(pos)
                }
            } catch (ig: Throwable) {
                // 忽略
            }
            ui.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (url.isEmpty()) {
            toast("音频地址为空")
            return
        }
        prepare(url)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
    }

    /** 窗口重新获得焦点时再刷一次状态栏外观（防止被系统重置成白图标） */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) com.pan.mobile.ui.Bars.syncIcons(window)
    }

    private fun buildUi() {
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
            isClickable = true
            setOnClickListener { }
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
        artView = art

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

        val sb = WaveSeekBar(this).apply { max = 1000 }
        seek = sb
        card.addView(sb, LinearLayout.LayoutParams(MATCH, dp(64)).apply { topMargin = dp(8) })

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

        sb.onProgressChanged = { p, fromUser -> if (fromUser) timeCur.text = fmt(p) }
        sb.onStartTracking = { userSeeking = true }
        sb.onStopTracking = {
            userSeeking = false
            runCatching { player?.seekTo(sb.progress) }
        }
    }

    private fun startArtRotation() {
        val a = artView ?: return
        if (artAnimator == null) {
            artAnimator = ObjectAnimator.ofFloat(a, "rotation", 0f, 360f).apply {
                duration = 12000
                repeatCount = ObjectAnimator.INFINITE
                interpolator = LinearInterpolator()
            }
        }
        if (artAnimator?.isStarted != true) artAnimator?.start()
    }

    private fun stopArtRotation() {
        artAnimator?.pause()
    }

    private fun prepare(link: String) {
        try {
            val mp = MediaPlayer()
            player = mp
            mp.setDataSource(link)
            mp.setOnPreparedListener {
                prepared = true
                statusText.text = "准备就绪"
                val dur = runCatching { it.duration }.getOrDefault(0)
                if (dur > 0) {
                    seek.max = dur
                    timeTotal.text = fmt(dur)
                }
                // 原版音频弹窗：打开即播放
                try {
                    it.start()
                    playing = true
                    playBtn.setImageResource(R.drawable.audio_pause)
                    seek.startAnimation()
                    startArtRotation()
                } catch (ig: Throwable) {
                    // 忽略
                }
            }
            mp.setOnCompletionListener {
                playing = false
                playBtn.setImageResource(R.drawable.audio_play)
                seek.stopAnimation()
                stopArtRotation()
            }
            mp.setOnErrorListener { _, what, extra ->
                statusText.text = "播放失败（$what/$extra）"
                playing = false
                playBtn.setImageResource(R.drawable.audio_play)
                seek.stopAnimation()
                stopArtRotation()
                true
            }
            mp.prepareAsync()
        } catch (e: Throwable) {
            statusText.text = "播放失败：" + (e.message ?: e.javaClass.simpleName)
        }
    }

    private fun togglePlay() {
        val p = player ?: return
        try {
            if (playing) {
                p.pause()
                playing = false
            } else {
                p.start()
                playing = true
            }
        } catch (ig: Throwable) {
            // 忽略
        }
        playBtn.setImageResource(if (playing) R.drawable.audio_pause else R.drawable.audio_play)
        if (playing) {
            seek.startAnimation()
            startArtRotation()
        } else {
            seek.stopAnimation()
            stopArtRotation()
        }
    }

    private fun toast(s: String) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
        } catch (ig: Throwable) {
            // 忽略
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            ui.removeCallbacks(ticker)
        } catch (ig: Throwable) {
            // 忽略
        }
        try {
            player?.stop()
        } catch (ig: Throwable) {
            // 忽略
        }
        try {
            player?.release()
        } catch (ig: Throwable) {
            // 忽略
        }
        try { seek.stopAnimation() } catch (ig: Throwable) { }
        try { artAnimator?.cancel() } catch (ig: Throwable) { }
        artAnimator = null
        player = null
    }

    override fun finish() {
        super.finish()
        try {
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        } catch (ig: Throwable) {
            // 忽略
        }
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        private const val MATCH = FrameLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = FrameLayout.LayoutParams.WRAP_CONTENT

        fun start(ctx: Context, url: String, title: String) {
            val i = Intent(ctx, AudioPreviewActivity::class.java)
            i.putExtra(EXTRA_URL, url)
            i.putExtra(EXTRA_TITLE, title)
            ctx.startActivity(i)
        }

        fun fmt(ms: Int): String = try {
            val s = Math.max(0, ms / 1000)
            String.format("%d:%02d", s / 60, s % 60)
        } catch (e: Throwable) {
            "0:00"
        }
    }
}
