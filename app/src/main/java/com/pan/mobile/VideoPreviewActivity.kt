package com.pan.mobile

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.PanApi
import kotlin.math.abs

/**
 * 视频预览 —— ExoPlayer（Media3，体积远小于带 UI 的播放器库）+ 仿 JiaoZi 顶栏。
 *
 * 只使用 ExoPlayer core + SurfaceView，不引入 media3-ui / PlayerView 资源；
 * 底部只保留一条蓝色细进度条（按你的要求去掉时间/拖动条）。
 * 视频默认铺满全屏，准备完成后按文件宽高比居中显示（fit，不裁剪）。
 */
@UnstableApi
class VideoPreviewActivity : AppCompatActivity() {

    private var rootView: FrameLayout? = null
    private var videoWrap: FrameLayout? = null
    private var surfaceView: SurfaceView? = null
    private var player: ExoPlayer? = null
    private var loading: ProgressBar? = null
    private var centerBtn: ImageView? = null
    private var topBar: LinearLayout? = null
    private var bottomProgress: ProgressBar? = null

    private var playing = false
    private var wasPlayingBeforePause = false
    private var videoW = 0
    private var videoH = 0

    private var fileId = 0L
    private var fileSize = 0L
    private var fileEtag = ""
    private var fileS3Key = ""
    private var fileParentId = 0L

    private val ui = Handler(Looper.getMainLooper())

    private val url: String get() = intent?.getStringExtra(EXTRA_URL).orEmpty()
    private val title: String get() = intent?.getStringExtra(EXTRA_TITLE).orEmpty()

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private val hideCenter = Runnable {
        centerBtn?.animate()?.alpha(0f)?.setDuration(220)?.withEndAction {
            centerBtn?.visibility = View.GONE
        }?.start()
    }

    private val ticker = object : Runnable {
        override fun run() {
            try {
                val p = player
                if (p != null) {
                    val pos = p.currentPosition
                    val dur = p.duration
                    if (dur > 0 && dur != androidx.media3.common.C.TIME_UNSET) {
                        bottomProgress?.max = dur.toInt()
                        bottomProgress?.progress = pos.toInt()
                    }
                }
            } catch (ig: Throwable) { }
            ui.postDelayed(this, 400)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        com.pan.mobile.net.Session.init(this)
        fileId = intent?.getLongExtra(EXTRA_FILE_ID, 0L) ?: 0L
        fileSize = intent?.getLongExtra(EXTRA_SIZE, 0L) ?: 0L
        fileEtag = intent?.getStringExtra(EXTRA_ETAG) ?: ""
        fileS3Key = intent?.getStringExtra(EXTRA_S3KEY) ?: ""
        fileParentId = intent?.getLongExtra(EXTRA_PARENT, 0L) ?: 0L

        try {
            window.statusBarColor = Color.BLACK
            var flags = window.decorView.systemUiVisibility
            flags = flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            window.decorView.systemUiVisibility = flags
        } catch (ig: Throwable) { }

        buildUi()
        if (url.isNotEmpty()) play(url)
        else if (fileId > 0L) {
            loading?.visibility = View.VISIBLE
            val f = PanFile(fileId, title, 0, fileSize, fileParentId, 0, "", fileEtag, fileS3Key)
            PanApi.downloadUrl(f) { link, err ->
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (!link.isNullOrEmpty()) play(link)
                    else {
                        loading?.visibility = View.GONE
                        toast(if (err.isNullOrEmpty()) "视频加载失败" else err)
                    }
                }
            }
        } else toast("视频地址为空")
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        rootView = root

        val wrap = FrameLayout(this)
        root.addView(wrap, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ).apply { gravity = Gravity.CENTER })
        videoWrap = wrap

        val surface = SurfaceView(this)
        wrap.addView(surface, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        surfaceView = surface

        // 顶栏：仿 JiaoZi 48dp 标题栏，固定在屏幕顶部
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.jz_title_bg)
            setPadding(dp(10f), 0, dp(14f), 0)
        }
        val back = ImageView(this).apply {
            setImageResource(R.drawable.back)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(Color.WHITE)
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            isClickable = true
            setOnClickListener { finish() }
        }
        top.addView(back, LinearLayout.LayoutParams(dp(26f), dp(26f)))
        top.addView(TextView(this).apply {
            text = title.ifBlank { "视频" }
            setTextColor(Color.WHITE)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18f)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8f), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(top, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)
        ).apply { gravity = Gravity.TOP })
        topBar = top

        // 底部只有一条蓝色细进度条
        val bp = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            progressDrawable = getDrawable(R.drawable.video_bottom_progress)
        }
        root.addView(bp, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(3f)
        ).apply { gravity = Gravity.BOTTOM })
        bottomProgress = bp

        val btn = ImageView(this).apply {
            setImageResource(R.drawable.jz_click_play_selector)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            isClickable = true
            setOnClickListener { togglePlay() }
        }
        root.addView(btn, FrameLayout.LayoutParams(dp(64f), dp(64f)).apply { gravity = Gravity.CENTER })
        centerBtn = btn

        val pb = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateDrawable = getDrawable(R.drawable.jz_loading)
        }
        root.addView(pb, FrameLayout.LayoutParams(dp(42f), dp(42f)).apply { gravity = Gravity.CENTER })
        loading = pb

        setContentView(root)
        wrap.setOnTouchListener(VideoGesture())
        ui.removeCallbacks(ticker)
        ui.post(ticker)
    }

    private fun play(link: String) {
        loading?.visibility = View.VISIBLE
        try {
            val p = ExoPlayer.Builder(this).build()
            player = p
            p.setVideoSurfaceView(surfaceView)
            p.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_BUFFERING -> loading?.visibility = View.VISIBLE
                        Player.STATE_READY -> loading?.visibility = View.GONE
                        Player.STATE_ENDED -> {
                            playing = false
                            loading?.visibility = View.GONE
                            applyControls()
                            showCenter()
                        }
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                    applyControls()
                    showCenter()
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    videoW = videoSize.width
                    videoH = videoSize.height
                    applyVideoSize(videoW, videoH)
                }

                override fun onPlayerError(error: PlaybackException) {
                    loading?.visibility = View.GONE
                    playing = false
                    applyControls()
                    toast("视频播放失败：" + (error.message ?: error.errorCodeName))
                }
            })
            p.setMediaItem(MediaItem.fromUri(Uri.parse(link)))
            p.prepare()
            p.playWhenReady = true
        } catch (e: Throwable) {
            loading?.visibility = View.GONE
            toast("视频播放失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun applyVideoSize(vw: Int, vh: Int) {
        try {
            if (vw <= 0 || vh <= 0) return
            val w = videoWrap ?: return
            val root = rootView ?: return
            val availW = if (root.width > 0) root.width else resources.displayMetrics.widthPixels
            val availH = if (root.height > 0) root.height else resources.displayMetrics.heightPixels
            val sc = Math.min(availW.toFloat() / vw, availH.toFloat() / vh)
            val wpx = Math.max(1, (vw * sc).toInt())
            val hpx = Math.max(1, (vh * sc).toInt())
            val lp = w.layoutParams as FrameLayout.LayoutParams
            lp.width = wpx
            lp.height = hpx
            lp.gravity = Gravity.CENTER
            w.layoutParams = lp
        } catch (ig: Throwable) { }
    }

    private fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
        playing = p.isPlaying
        applyControls()
        showCenter()
    }

    private fun applyControls() {
        topBar?.visibility = if (playing) View.GONE else View.VISIBLE
        if (playing) {
            ui.removeCallbacks(hideCenter)
            ui.postDelayed(hideCenter, 1200)
        } else {
            centerBtn?.visibility = View.VISIBLE
            centerBtn?.alpha = 1f
        }
    }

    private fun showCenter() {
        ui.removeCallbacks(hideCenter)
        centerBtn?.setImageResource(if (playing) R.drawable.jz_click_pause_selector else R.drawable.jz_click_play_selector)
        centerBtn?.visibility = View.VISIBLE
        centerBtn?.alpha = 1f
        if (playing) ui.postDelayed(hideCenter, 1000)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && playing) {
            try {
                val ratio = if (videoW > 0 && videoH > 0) Rational(videoW, videoH) else Rational(16, 9)
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build())
            } catch (t: Throwable) { }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        try {
            if (isInPictureInPictureMode) {
                topBar?.visibility = View.GONE
                bottomProgress?.visibility = View.GONE
                centerBtn?.visibility = View.GONE
            } else {
                bottomProgress?.visibility = View.VISIBLE
                applyControls()
            }
        } catch (ig: Throwable) { }
    }

    override fun onPause() {
        super.onPause()
        if (Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode) return
        wasPlayingBeforePause = playing
        try { player?.pause() } catch (ig: Throwable) { }
        playing = false
        applyControls()
    }

    override fun onResume() {
        super.onResume()
        if (wasPlayingBeforePause) {
            wasPlayingBeforePause = false
            try { player?.play() } catch (ig: Throwable) { }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacks(ticker)
        ui.removeCallbacks(hideCenter)
        try { player?.release() } catch (ig: Throwable) { }
        player = null
    }

    private fun toast(s: String) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() } catch (ig: Throwable) { }
    }

    private inner class VideoGesture : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var downPos = 0L
        private var moved = false
        private var horizontal = false
        private var startVolume = 0

        override fun onTouch(v: View?, e: MotionEvent?): Boolean {
            val ev = e ?: return true
            val p = player ?: return true
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    downPos = p.currentPosition
                    moved = false
                    horizontal = false
                    try {
                        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        startVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                    } catch (ig: Throwable) { }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (!moved && (abs(dx) > dp(10f) || abs(dy) > dp(10f))) {
                        moved = true
                        horizontal = abs(dx) > abs(dy)
                    }
                    if (horizontal) {
                        val dur = p.duration
                        if (dur > 0 && dur != androidx.media3.common.C.TIME_UNSET) {
                            val w = (videoWrap?.width ?: 1).coerceAtLeast(1)
                            val t = (downPos + (dx / w * dur)).toLong().coerceIn(0L, dur)
                            bottomProgress?.max = dur.toInt()
                            bottomProgress?.progress = t.toInt()
                        }
                    } else if (moved) {
                        try {
                            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                            val delta = (-dy / (videoWrap?.height ?: 1).coerceAtLeast(1) * max).toInt()
                            val target = (startVolume + delta).coerceIn(0, max)
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                        } catch (ig: Throwable) { }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (horizontal) {
                        val t = (bottomProgress?.progress ?: 0).toLong()
                        runCatching { p.seekTo(t) }
                    } else if (!moved) togglePlay()
                    moved = false
                    horizontal = false
                }
            }
            return true
        }
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_FILE_ID = "file_id"
        const val EXTRA_SIZE = "file_size"
        const val EXTRA_ETAG = "file_etag"
        const val EXTRA_S3KEY = "file_s3key"
        const val EXTRA_PARENT = "file_parent"

        fun start(ctx: Context, url: String, title: String, fileId: Long = 0L,
                  size: Long = 0L, etag: String = "", s3key: String = "", parentId: Long = 0L) {
            val i = Intent(ctx, VideoPreviewActivity::class.java)
            i.putExtra(EXTRA_URL, url)
            i.putExtra(EXTRA_TITLE, title)
            i.putExtra(EXTRA_FILE_ID, fileId)
            i.putExtra(EXTRA_SIZE, size)
            i.putExtra(EXTRA_ETAG, etag)
            i.putExtra(EXTRA_S3KEY, s3key)
            i.putExtra(EXTRA_PARENT, parentId)
            ctx.startActivity(i)
        }
    }
}
