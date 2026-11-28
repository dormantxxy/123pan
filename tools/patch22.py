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

# ============ 1. FilePicker 排序弹窗重写（现代底部卡片） ============
FP = "app/src/main/java/com/pan/mobile/ui/FilePickerActivity.kt"
s = read(FP)
a = s.find("    private fun pickSort() {")
b = s.find("    private fun renderBreadcrumb() {")
if a < 0 or b <= a:
    print("[FAIL] pickSort bounds"); sys.exit(1)
new_sort = '''    /** 现代排序弹窗：底部圆角卡片 + 单选高亮 + 勾选 */
    private fun pickSort() {
        val dlg = android.app.Dialog(this)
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
                cornerRadius = dp(22f).toFloat()
            }
            setPadding(dp(18f), dp(16f), dp(18f), dp(12f))
        }
        panel.addView(TextView(this).apply {
            text = "排序方式"
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(6f), dp(2f), 0, dp(8f))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val items = listOf("名称 ↑" to 0, "名称 ↓" to 1, "日期 ↓" to 2, "大小 ↓" to 3, "大小 ↑" to 4)
        items.forEach { (label, value) ->
            val on = sort == value
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14f), 0, dp(14f), 0)
                background = GradientDrawable().apply {
                    setColor(if (on) 0xFFE8EEFF.toInt() else 0x00000000)
                    cornerRadius = dp(12f).toFloat()
                }
                isClickable = true
                setOnClickListener {
                    sort = value
                    renderList()
                    dlg.dismiss()
                }
            }
            row.addView(TextView(this).apply {
                text = label
                setTextColor(if (on) 0xFF2B6DE8.toInt() else 0xFF1A2332.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
                typeface = Typeface.create(Typeface.DEFAULT, if (on) Typeface.BOLD else Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (on) {
                row.addView(TextView(this).apply {
                    text = "✓"
                    setTextColor(0xFF2B6DE8.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            panel.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46f)).apply {
                bottomMargin = dp(3f)
            })
        }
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

'''
s = s[:a] + new_sort + s[b:]
write(FP, s)
print("[OK] sort dialog rewritten")

# ============ 2. 接收分享跳转跨盘后关闭自身（返回直达最前面） ============
SHARE = "app/src/main/java/com/pan/mobile/ui/PagesShare.kt"
patch(SHARE,
'''            if (!p.isNullOrEmpty()) i.putExtra(CrossPanActivity.EXTRA_PWD, p)
            startActivity(i)
            return''',
'''            if (!p.isNullOrEmpty()) i.putExtra(CrossPanActivity.EXTRA_PWD, p)
            startActivity(i)
            finish()   // 关闭接收分享页：跨盘页返回时直达主界面
            return''')

print("ALL OK")
