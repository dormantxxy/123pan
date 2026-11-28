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

# ============ 1. ReceiveActivity 顶栏标题绝对居中 ============
SHARE = "app/src/main/java/com/pan/mobile/ui/PagesShare.kt"
patch(SHARE,
'''        // Header
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(dp(8f), statusBarH, dp(12f), 0)
        }
        val back = TextView(this).apply {
            text = "‹"; gravity = Gravity.CENTER; setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f * d); setPadding(0, 0, 0, dp(3f))
            isClickable = true; setOnClickListener { finish() }
        }
        head.addView(back, LinearLayout.LayoutParams(dp(40f), dp(52f)))
        val tv = TextView(this).apply {
            text = title(); gravity = Gravity.CENTER; setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        head.addView(tv, LinearLayout.LayoutParams(0, dp(52f), 1f))
        headerRight = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(headerRight, LinearLayout.LayoutParams(WRAP, dp(52f)))
        root.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))''',
'''        // Header（用户要求：标题在整个顶栏内绝对居中，返回图标用 back.xml）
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
        root.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))''')

# ============ 2. 消息中心：点击不再整表重载（防闪烁） ============
MINE = "app/src/main/java/com/pan/mobile/ui/PagesMine.kt"
patch(MINE,
'''            com.pan.mobile.net.ApiClient.request("PUT", "https://api.123278.com/api/notice", body, true) {}
        } catch (ig: Throwable) {
        }
        load()
    }

    private fun markAllRead() {''',
'''            com.pan.mobile.net.ApiClient.request("PUT", "https://api.123278.com/api/notice", body, true) {}
        } catch (ig: Throwable) {
        }
        // 用户要求：点击列表项后不要整表重载（会闪一下）——已读状态下次进入时生效
    }

    private fun markAllRead() {''')

# ============ 3. 图片预览：现代化加载环 + 单指任意拖动 ============
IMG = "app/src/main/java/com/pan/mobile/ImagePreviewActivity.kt"
patch(IMG, '''    private var pb: ProgressBar? = null\n''', '')
patch(IMG,
'''        val loading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val bar = ProgressBar(this).apply { isIndeterminate = true }
        try {
            bar.indeterminateDrawable.setColorFilter(0xFF2B6DE8.toInt(), android.graphics.PorterDuff.Mode.SRC_IN)
        } catch (ig: Throwable) {
            // 忽略
        }
        pb = bar
        loading.addView(bar, LinearLayout.LayoutParams(WRAP, WRAP))''',
'''        val loading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val bar = LoadingRing(this)
        loading.addView(bar, LinearLayout.LayoutParams(dp(38), dp(38)))''')

patch(IMG,
'''                MotionEvent.ACTION_MOVE -> {
                    if (lastX >= 0 && scale > 1f) {
                        tx += e.x - lastX
                        ty += e.y - lastY
                        image.translationX = tx
                        image.translationY = ty
                    }
                    lastX = e.x
                    lastY = e.y
                }''',
'''                MotionEvent.ACTION_MOVE -> {
                    // 用户要求：点开图片即可单指任意拖动（不再限制 scale > 1）
                    if (lastX >= 0) {
                        tx += e.x - lastX
                        ty += e.y - lastY
                        image.translationX = tx
                        image.translationY = ty
                    }
                    lastX = e.x
                    lastY = e.y
                }''')

# 在 ImagePreviewActivity 末尾（companion object 前）插入 LoadingRing
s = read(IMG)
marker = "    companion object {\n        const val EXTRA_URL = \"url\""
ring = '''    /** 现代化加载环：细圆弧旋转（替代系统默认粗圈 ProgressBar） */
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

'''
if s.count(marker) != 1:
    print("[FAIL] LoadingRing marker"); sys.exit(1)
s = s.replace(marker, ring + marker)
write(IMG, s)
print("[OK] ImagePreview LoadingRing + drag")

# ============ 4. 回收站列表 = 我的分享样式（横排 + 右侧纵向 mini 按钮） ============
REC = "app/src/main/java/com/pan/mobile/ui/PagesFile.kt"
s = read(REC)
recycle_pos = s.find("class RecycleActivity")
start = s.find("                val card = LinearLayout(this).apply {", recycle_pos)
end = s.find("                listBox.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply {\n                    bottomMargin = dp(6f)\n                })", recycle_pos)
if start < 0 or end <= start:
    print("[FAIL] Recycle card bounds %d %d" % (start, end)); sys.exit(1)
end += len("                listBox.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply {\n                    bottomMargin = dp(6f)\n                })")
new_card = '''                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(0xFFFFFFFF.toInt())
                        cornerRadius = dp(14f).toFloat()
                        setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
                    }
                    setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                }
                val icon = android.widget.ImageView(this).apply {
                    setImageResource(PanFile.iconOf(f))
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                }
                card.addView(icon, LinearLayout.LayoutParams(dp(32f), dp(32f)).apply { rightMargin = dp(10f) })
                val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                info.addView(TextView(this).apply {
                    text = f.name
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                info.addView(TextView(this).apply {
                    text = if (f.isDir) "文件夹" else PanFile.fmtSize(f.size)
                    setTextColor(0xFF9AA8BB.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)
                    setPadding(0, dp(2f), 0, 0)
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                card.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
                val btns = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                }
                btns.addView(recycleMiniBtn("还原", false) { restore(f) },
                    LinearLayout.LayoutParams(WRAP, dp(28f)).apply { bottomMargin = dp(6f) })
                btns.addView(recycleMiniBtn("彻底删除", true) { hardDelete(f) },
                    LinearLayout.LayoutParams(WRAP, dp(28f)))
                card.addView(btns, LinearLayout.LayoutParams(WRAP, WRAP))
                listBox.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    bottomMargin = dp(10f)
                })'''
s = s[:start] + new_card + s[end:]
# 加 recycleMiniBtn 函数（Recycle 的 actionBtn 前）
marker2 = "    private fun actionBtn(text: String, color: Int, onClick: () -> Unit): TextView ="
idx = s.find(marker2, s.find("class RecycleActivity"))
if idx < 0:
    print("[FAIL] recycleMiniBtn marker"); sys.exit(1)
mini = '''    /** 原版 .mini-btn：h28 padding 0 12 radius14 12px */
    private fun recycleMiniBtn(text: String, danger: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(if (danger) 0xFFE5484D.toInt() else 0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setPadding(dp(12f), 0, dp(12f), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(if (danger) 0xFFFDECEC.toInt() else 0xFFE8EEFF.toInt())
                cornerRadius = dp(14f).toFloat()
            }
            isClickable = true
            setOnClickListener { onClick() }
        }

'''
s = s[:idx] + mini + s[idx:]
write(REC, s)
print("[OK] Recycle list share-style")

print("ALL OK")
