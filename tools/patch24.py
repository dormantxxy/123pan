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

# ============ OfficePreview：沉浸 + 底部 6dp + docx 只读 + xlsx 直接编辑 + 双指缩放 ============
OFF = "app/src/main/java/com/pan/mobile/OfficePreviewActivity.kt"
patch(OFF,
'''    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d + 0.5f).toInt()''',
'''    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d + 0.5f).toInt()
    private val statusBarH: Int by lazy {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    }''')
patch(OFF,
'''    private fun buildUi() {
        window.decorView.setBackgroundColor(0xFFF5F7FB.toInt())''',
'''    private fun buildUi() {
        try {
            Bars.immersive(window)
            window.statusBarColor = 0xFFFFFFFF.toInt()
        } catch (ig: Throwable) { }
        window.decorView.setBackgroundColor(0xFFF5F7FB.toInt())''')
patch(OFF,
'''            setPadding(dp(8f), dp(10f), dp(12f), dp(10f))''',
'''            setPadding(dp(8f), dp(10f) + statusBarH, dp(12f), dp(10f))''')
patch(OFF,
'''        val sv = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(10f), dp(10f), dp(10f), dp(16f))
        }''',
'''        val sv = ZoomScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(10f), dp(10f), dp(10f), dp(6f))
        }''')
# docx 不显示编辑
patch(OFF,
'''        editBtn.visibility = View.VISIBLE
        saveBtn.visibility = View.GONE
    }

    private fun renderTable''',
'''        editBtn.visibility = View.GONE
        saveBtn.visibility = View.GONE
    }

    private fun renderTable''')
# xlsx 单元格直接 EditText 编辑
patch(OFF,
'''                val cell = TextView(this).apply {
                    text = valText
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                    setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
                    background = GradientDrawable().apply { setColor(Color.WHITE) }
                    isClickable = true
                    setOnClickListener {
                        Dialogs.input(this@OfficePreviewActivity, "编辑单元格 " + ref, text.toString(), "请输入内容") { v ->
                            cellEdits[ref] = v
                            text = v
                        }
                    }
                }''',
'''                val cell = EditText(this).apply {
                    setText(valText)
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                    setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
                    background = GradientDrawable().apply { setColor(Color.WHITE) }
                    isSingleLine = true
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun afterTextChanged(s: android.text.Editable?) {
                            cellEdits[ref] = s?.toString() ?: ""
                        }
                    })
                }''')
# 加 ZoomScrollView 类
s = read(OFF)
marker = "    private fun toast(s: String) {"
zoom = '''    /** 双指缩放滚动容器（缩放内容不模糊，因为直接缩放 View 层） */
    private class ZoomScrollView(ctx: Context) : ScrollView(ctx) {
        private val detector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val c = getChildAt(0) ?: return false
                val s = (c.scaleX * d.scaleFactor).coerceIn(0.3f, 4f)
                c.scaleX = s
                c.scaleY = s
                return true
            }
        })

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            detector.onTouchEvent(e)
            return super.onTouchEvent(e)
        }
    }

'''
if s.count(marker) != 1:
    print("[FAIL] zoom marker"); sys.exit(1)
s = s.replace(marker, zoom + marker)
write(OFF, s)

# ============ PDF：沉浸 + 底部 6dp ============
PDF = "app/src/main/java/com/pan/mobile/PdfPreviewActivity.kt"
patch(PDF,
'''    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d + 0.5f).toInt()''',
'''    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d + 0.5f).toInt()
    private val statusBarH: Int by lazy {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    }''')
patch(PDF,
'''    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(0xFFF0F2F8.toInt())''',
'''    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            Bars.immersive(window)
            window.statusBarColor = 0xFFFFFFFF.toInt()
        } catch (ig: Throwable) { }
        window.decorView.setBackgroundColor(0xFFF0F2F8.toInt())''')
patch(PDF,
'''            setPadding(dp(8f), dp(10f), dp(12f), dp(10f))''',
'''            setPadding(dp(8f), dp(10f) + statusBarH, dp(12f), dp(10f))''')
patch(PDF,
'''            setPadding(dp(8f), dp(8f), dp(8f), dp(16f))''',
'''            setPadding(dp(8f), dp(8f), dp(8f), dp(6f))''')

# ============ 工具按钮图标：原版 ICON_SVG 转 XML ============
icons = {
"ic_tool_upload.xml": ("M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2M12 3v12M7 8l5-5 5 5", 2.0),
"ic_tool_newfolder.xml": ("M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2zM12 11v6M9 14h6", 2.0),
"ic_tool_organize.xml": ("M20 4l-7 7M13 11l-9 9 8-3.5L17 11zM8 15l2.5 2.5M10.5 12.5l2 2", 2.0),
"ic_tool_dedupe.xml": ("M8 3h11a2 2 0 0 1 2 2v11M16 21H5a2 2 0 0 1-2-2V8M12 9.5l2 2 3.5-3.5", 2.0),
}
for name, (d, w) in icons.items():
    xml = '''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="%s" android:strokeColor="#FF6B7A8F" android:strokeWidth="%g"
        android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000" />
</vector>
''' % (d, w)
    write("app/src/main/res/drawable/" + name, xml)

print("ALL OK")
