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

# ============ 1. OfficePreviewActivity ============
OFF = "app/src/main/java/com/pan/mobile/OfficePreviewActivity.kt"
patch(OFF,
'''        val back = TextView(this).apply {
            text = "‹"
            gravity = Gravity.CENTER
            setTextColor(0xFF22252B.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f * d)
            setPadding(0, 0, 0, dp(3f))
            isClickable = true
            setOnClickListener { finish() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(42f), dp(44f)))
        bar.addView(TextView(this).apply {
            text = title.ifBlank { "文档预览" }
            gravity = Gravity.CENTER''',
'''        val back = android.widget.ImageView(this).apply {
            setImageResource(com.pan.mobile.R.drawable.back)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            isClickable = true
            setOnClickListener { finish() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(42f), dp(44f)))
        bar.addView(TextView(this).apply {
            text = title.ifBlank { "文档预览" }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, 0, 0)''')

# ============ 2. TextPreviewActivity ============
TXT = "app/src/main/java/com/pan/mobile/TextPreviewActivity.kt"
patch(TXT,
'''        val back = TextView(this).apply {
            text = "‹"
            gravity = Gravity.CENTER
            setTextColor(colFg)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f * d)
            setPadding(0, 0, 0, dp(3f))
            isClickable = true
            setOnClickListener { finish() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(42f), dp(44f)))
        titleView = TextView(this).apply {
            text = title.ifBlank { "文本" }
            setTextColor(colFg)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }''',
'''        val back = android.widget.ImageView(this).apply {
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
            setTextColor(colFg)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(dp(4f), 0, 0, 0)
        }''')

# ============ 3. PdfPreviewActivity ============
PDF = "app/src/main/java/com/pan/mobile/PdfPreviewActivity.kt"
patch(PDF,
'''        val back = TextView(this).apply {
            text = "‹"
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f * d)
            isClickable = true
            setOnClickListener { finish() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(40f), dp(44f)))
        bar.addView(TextView(this).apply {
            text = title.ifBlank { "PDF 预览" }
            gravity = Gravity.CENTER''',
'''        val back = android.widget.ImageView(this).apply {
            setImageResource(com.pan.mobile.R.drawable.back)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            isClickable = true
            setOnClickListener { finish() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(40f), dp(44f)))
        bar.addView(TextView(this).apply {
            text = title.ifBlank { "PDF 预览" }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, 0, 0)''')

# ============ 4. ZipPreviewActivity 标题紧跟返回图标、与按钮同行 ============
ZIP = "app/src/main/java/com/pan/mobile/ui/ZipPreviewActivity.kt"
patch(ZIP,
'''        val title = TextView(this).apply {
            text = zipName
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        header.addView(title, FrameLayout.LayoutParams(MATCH, MATCH).apply {
            gravity = Gravity.CENTER
            leftMargin = dp(64f); rightMargin = dp(64f)
        })''',
'''        val title = TextView(this).apply {
            text = zipName
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            setPadding(dp(4f), 0, 0, 0)
        }
        title.translationY = -dp(20f).toFloat()
        header.addView(title, FrameLayout.LayoutParams(MATCH, MATCH).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            leftMargin = dp(68f); rightMargin = dp(96f)
        })''')

# ============ 5. 登录记录图标使用 devIconRes（webp 设备图标） ============
MORE = "app/src/main/java/com/pan/mobile/ui/PagesMore.kt"
s = read(MORE)
s = s.replace('"网页" to R.drawable.ic_dev_web', '"网页" to devIconRes("web")')
s = s.replace('"电脑" to R.drawable.ic_dev_pc', '"电脑" to devIconRes("pc")')
s = s.replace('"手机" to R.drawable.ic_dev_phone', '"手机" to devIconRes("phone")')
s = s.replace('"未知设备" to R.drawable.ic_dev_unknown', '"未知设备" to devIconRes("")')
write(MORE, s)
print("[OK] HistoryActivity icons -> devIconRes")

print("ALL OK")
