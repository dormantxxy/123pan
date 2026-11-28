# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
FILE = os.path.join(ROOT, "app/src/main/java/com/pan/mobile/VideoPreviewActivity.kt")
s = io.open(FILE, "r", encoding="utf-8").read()

# fields
s = s.replace("    private var bottomBar: LinearLayout? = null\n", "")
s = s.replace("    private var timeCur: TextView? = null\n", "")
s = s.replace("    private var timeTotal: TextView? = null\n", "")
s = s.replace("    private var seek: SeekBar? = null\n", "")
s = s.replace("    private var fullscreenBtn: ImageView? = null\n", "")

# ticker
old_ticker = '''    private val ticker = object : Runnable {
        override fun run() {
            try {
                val vv = videoView
                if (vv != null && !userSeeking) {
                    val pos = vv.currentPosition
                    val dur = vv.duration
                    if (dur > 0) {
                        seek?.max = dur
                        seek?.progress = pos
                        bottomProgress?.max = dur
                        bottomProgress?.progress = pos
                        timeTotal?.text = fmt(dur)
                    }
                    timeCur?.text = fmt(pos)
                }
            } catch (ig: Throwable) { }
            ui.postDelayed(this, 500)
        }
    }'''
new_ticker = '''    private val ticker = object : Runnable {
        override fun run() {
            try {
                val vv = videoView
                if (vv != null) {
                    val pos = vv.currentPosition
                    val dur = vv.duration
                    if (dur > 0) {
                        bottomProgress?.max = dur
                        bottomProgress?.progress = pos
                    }
                }
            } catch (ig: Throwable) { }
            ui.postDelayed(this, 500)
        }
    }'''
if old_ticker not in s:
    print("ticker not found"); sys.exit(1)
s = s.replace(old_ticker, new_ticker, 1)

# remove bottom bar block
start = s.find("        // 底栏：50dp")
end = s.find("        // 底部细进度条", start)
if start < 0 or end <= start:
    print("bottom block not found", start, end); sys.exit(1)
s = s[:start] + s[end:]

s = s.replace("            progressDrawable = getDrawable(R.drawable.jz_bottom_progress)",
              "            progressDrawable = getDrawable(R.drawable.video_bottom_progress)")

# remove seekbar listener block
old_listener = '''        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) timeCur?.text = fmt(p)
            }
            override fun onStartTrackingTouch(s: SeekBar?) { userSeeking = true }
            override fun onStopTrackingTouch(s: SeekBar?) {
                userSeeking = false
                runCatching { videoView?.seekTo(s?.progress ?: 0) }
            }
        })
'''
s = s.replace(old_listener, "", 1)

# remove styleSeek function
start = s.find("    private fun styleSeek(sb: SeekBar) {")
end = s.find("    private fun play(link: String) {", start)
if start < 0 or end <= start:
    print("styleSeek not found", start, end); sys.exit(1)
s = s[:start] + s[end:]

# play duration block
s = s.replace("                if (dur > 0) {\n                    seek?.max = dur\n                    bottomProgress?.max = dur\n                    timeTotal?.text = fmt(dur)\n                }",
              "                if (dur > 0) bottomProgress?.max = dur", 1)

# remove toggleFullscreen + onConfigurationChanged
start = s.find("    private fun toggleFullscreen() {")
end = s.find("    private fun togglePlay() {", start)
if start < 0 or end <= start:
    print("toggle fullscreen block not found", start, end); sys.exit(1)
s = s[:start] + s[end:]

s = s.replace("        topBar?.visibility = v\n        bottomBar?.visibility = v\n", "        topBar?.visibility = v\n", 1)
s = s.replace("                topBar?.visibility = View.GONE\n                bottomBar?.visibility = View.GONE\n                bottomProgress?.visibility = View.GONE\n",
              "                topBar?.visibility = View.GONE\n                bottomProgress?.visibility = View.GONE\n", 1)

# gesture seek refs
s = s.replace("                            seek?.progress = t\n                            timeCur?.text = fmt(t)", "                            bottomProgress?.progress = t")
s = s.replace("if (horizontal) runCatching { videoView?.seekTo(seek?.progress ?: 0) }", "if (horizontal) runCatching { videoView?.seekTo(bottomProgress?.progress ?: 0) }")

io.open(FILE, "w", encoding="utf-8", newline="").write(s)
print("patched")
