package com.pan.mobile.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * 通用浮层组件 —— 逐条对应原版 index.html 的
 *   操作菜单 #action-sheet / 重命名 #rename-modal / 确认框 #confirm-modal / 详情 #detail-modal
 *
 * 尺寸与配色取自 assets/style.css 的 :root 变量：
 *   --primary #4F7CFF  --text #1A2332  --text-secondary #6B7A8F  --text-muted #9AA8BB
 *   --border #E8ECF3   --surface-secondary #F6F8FC
 *   .sheet-panel 圆角 24 顶部、内边距 20/16/26；.modal-panel 宽 86% 圆角 20、内边距 24/20/20
 */
object Dialogs {

    const val PRIMARY = 0xFF4F7CFF.toInt()
    const val PRIMARY2 = 0xFF6C5CE7.toInt()
    const val TEXT = 0xFF1A2332.toInt()
    const val TEXT2 = 0xFF6B7A8F.toInt()
    const val MUTED = 0xFF9AA8BB.toInt()
    const val DANGER = 0xFFE5484D.toInt()
    const val BORDER = 0xFFE8ECF3.toInt()
    const val SURFACE2 = 0xFFF6F8FC.toInt()

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    /** 顶部栏颜色（与 MainActivity.topColor 保持一致） */
    private const val TOP_LIGHT = 0xFFFFFFFF.toInt()
    private const val TOP_DARK = 0xFF1A1F26.toInt()

    private fun dp(c: Context, v: Float): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()
    private fun dpx(c: Context, v: Float): Float = v * c.resources.displayMetrics.density
    private fun spx(c: Context, v: Float): Float = v * c.resources.displayMetrics.density

    private fun round(
        color: Int,
        radiusDp: Float,
        c: Context,
        strokeDp: Float = 0f,
        strokeColor: Int = 0
    ): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dpx(c, radiusDp)
        if (strokeDp > 0f) g.setStroke(dp(c, strokeDp), strokeColor)
        return g
    }

    private fun mask(c: Context, d: Dialog): View = View(c).apply {
        setBackgroundColor(0x59000000)
        setOnClickListener { d.dismiss() }
    }

    private fun fullScreen(d: Dialog, root: View, gravity: Int) {
        d.setContentView(root)
        val w = d.window ?: return
        Bars.dialog(d)
        w.setLayout(MATCH, MATCH)
        w.setGravity(gravity)
    }

    private fun afterShow(d: Dialog, gravity: Int) {
        d.show()
        Bars.dialog(d)
        val w = d.window ?: return
        w.setLayout(MATCH, MATCH)
        w.setGravity(gravity)
    }

    private fun textView(c: Context, s: String, sizeSp: Float, color: Int): TextView =
        TextView(c).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(c, sizeSp))
            setTextColor(color)
            includeFontPadding = false
        }

    // ==================== 底部操作菜单 ====================

    /** tone：0 普通；1 主色；2 危险（红） */
    class SheetItem(val label: String, val tone: Int = 0, val onClick: () -> Unit)

    fun sheet(c: Context, title: String, items: List<SheetItem>) {
        val d = Dialog(c)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = FrameLayout(c)
        // 遮罩统一为半透明黑（与其他弹窗一致），并沉浸到状态栏；点空白关闭
        root.addView(View(c).apply {
            setBackgroundColor(Bars.MASK)
            setOnClickListener { d.dismiss() }
        }, FrameLayout.LayoutParams(MATCH, MATCH))

        val panel = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            // 用户要求：底部弹窗背景不要半透白 → 全白
            background = round(0xFFFFFFFF.toInt(), 24f, c, 1f, 0x1A0F172A)
            setPadding(dp(c, 16f), dp(c, 20f), dp(c, 16f), dp(c, 26f))
        }
        val t = textView(c, title, 16f, TEXT).apply {
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        panel.addView(t, LinearLayout.LayoutParams(MATCH, WRAP))

        // 4 列网格（.sheet-grid：grid-template-columns repeat(4,1fr) gap 12px 8px）
        val grid = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        var row: LinearLayout? = null
        items.forEachIndexed { i, item ->
            if (i % 4 == 0) {
                val r = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(r, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    if (i > 0) topMargin = dp(c, 12f)
                })
                row = r
            }
            val cell = TextView(c).apply {
                text = item.label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(c, 14f))
                setTextColor(if (item.tone == 2) DANGER else TEXT)
                background = round(
                    if (item.tone == 2) 0x14E5484D else 0xFFF5F7FB.toInt(),
                    14f, c
                )
                setOnClickListener {
                    d.dismiss()
                    item.onClick()
                }
            }
            val lp = LinearLayout.LayoutParams(0, dp(c, 56f), 1f)
            if (i % 4 != 3) lp.rightMargin = dp(c, 8f)
            row?.addView(cell, lp)
        }
        panel.addView(grid, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(c, 16f) })

        // .sheet-item.cancel：取消按钮（描边、无底色）
        val cancel = TextView(c).apply {
            text = "取消"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(c, 15f))
            setTextColor(TEXT)
            background = round(0xFFF5F7FB.toInt(), 14f, c)
            setOnClickListener { d.dismiss() }
        }
        panel.addView(cancel, LinearLayout.LayoutParams(MATCH, dp(c, 48f)).apply {
            topMargin = dp(c, 18f)
        })

        root.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP).apply {
            gravity = Gravity.BOTTOM
        })
        fullScreen(d, root, Gravity.BOTTOM)
        afterShow(d, Gravity.BOTTOM)
    }

    // ==================== 按钮 ====================

    private fun button(c: Context, label: String, primary: Boolean, onClick: () -> Unit): TextView =
        TextView(c).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(c, 16f))
            isClickable = true
            if (primary) {
                setTextColor(Color.WHITE)
                val g = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(PRIMARY, PRIMARY2)
                )
                g.cornerRadius = dpx(c, 10f)
                background = g
            } else {
                setTextColor(TEXT2)
                background = round(0x00000000, 10f, c, 2f, BORDER)
            }
            setOnClickListener { onClick() }
        }

    private fun panelRoot(c: Context, d: Dialog): Pair<FrameLayout, LinearLayout> {
        val root = FrameLayout(c)
        root.addView(mask(c, d), FrameLayout.LayoutParams(MATCH, MATCH))
        val panel = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = round(0xF2FFFFFF.toInt(), 20f, c, 1f, 0x1A0F172A)
            setPadding(dp(c, 20f), dp(c, 24f), dp(c, 20f), dp(c, 20f))
        }
        return root to panel
    }

    private fun addPanel(root: FrameLayout, panel: LinearLayout, c: Context) {
        // 面板自身拦截点击：点弹窗内容不关闭（只有 取消/确定/返回/点遮罩空白 才关）
        panel.isClickable = true
        panel.setOnClickListener { }
        root.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP).apply {
            gravity = Gravity.CENTER
            leftMargin = dp(c, 30f)
            rightMargin = dp(c, 30f)
        })
    }

    // ==================== 输入框（重命名 / 新建文件夹） ====================

    fun input(
        c: Context,
        title: String,
        initial: String,
        hint: String,
        okText: String = "确定",
        onOk: (String) -> Unit
    ) {
        val d = Dialog(c)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val (root, panel) = panelRoot(c, d)

        val t = textView(c, title, 17f, TEXT).apply {
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        panel.addView(t, LinearLayout.LayoutParams(MATCH, WRAP))

        val et = EditText(c).apply {
            setText(initial)
            setHint(hint)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(c, 15f))
            setTextColor(TEXT)
            setHintTextColor(MUTED)
            setPadding(dp(c, 16f), 0, dp(c, 16f), 0)
            background = round(SURFACE2, 10f, c, 2f, BORDER)
        }
        panel.addView(et, LinearLayout.LayoutParams(MATCH, dp(c, 48f)).apply {
            topMargin = dp(c, 16f)
        })
        if (initial.isNotEmpty()) et.setSelection(initial.length)

        val btns = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(button(c, "取消", false) { d.dismiss() }, LinearLayout.LayoutParams(0, dp(c, 44f), 1f))
        btns.addView(button(c, okText, true) {
            val s = et.text.toString().trim()
            if (s.isEmpty()) {
                Toast.makeText(c, "名称不能为空", Toast.LENGTH_SHORT).show()
            } else {
                d.dismiss()
                onOk(s)
            }
        }, LinearLayout.LayoutParams(0, dp(c, 44f), 1f).apply { leftMargin = dp(c, 12f) })
        panel.addView(btns, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(c, 20f) })

        addPanel(root, panel, c)
        fullScreen(d, root, Gravity.CENTER)
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        et.requestFocus()
        afterShow(d, Gravity.CENTER)
    }

    // ==================== 确认框 ====================

    fun confirm(c: Context, message: String, danger: Boolean = false, okText: String = "确定", onOk: () -> Unit) {
        val d = Dialog(c)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val (root, panel) = panelRoot(c, d)

        val t = textView(c, if (danger) "确认删除" else "确认", 17f, TEXT).apply {
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        panel.addView(t, LinearLayout.LayoutParams(MATCH, WRAP))

        val msg = textView(c, message, 14f, TEXT2).apply {
            gravity = Gravity.CENTER
            setLineSpacing(dp(c, 5f).toFloat(), 1f)
        }
        panel.addView(msg, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(c, 12f) })

        val btns = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(button(c, "取消", false) { d.dismiss() }, LinearLayout.LayoutParams(0, dp(c, 44f), 1f))
        val okBtn = button(c, okText, true) {
            d.dismiss()
            onOk()
        }
        if (danger) {
            okBtn.setTextColor(Color.WHITE)
            val g = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(DANGER, 0xFFFF6B6B.toInt())
            )
            g.cornerRadius = dpx(c, 10f)
            okBtn.background = g
        }
        btns.addView(okBtn, LinearLayout.LayoutParams(0, dp(c, 44f), 1f).apply { leftMargin = dp(c, 12f) })
        panel.addView(btns, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(c, 22f) })

        addPanel(root, panel, c)
        fullScreen(d, root, Gravity.CENTER)
        afterShow(d, Gravity.CENTER)
    }

    // ==================== 上传方式选择（原版 showUploadChoice） ====================

    /**
     * 上传到「path」—— 选择上传内容：
     *   取消 / 选择文件夹 / 选择文件（主色）
     */
    fun uploadChoice(c: Context, path: String, onFiles: () -> Unit, onFolder: () -> Unit) {
        val d = Dialog(c)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val (root, panel) = panelRoot(c, d)

        val t = textView(c, "上传", 17f, TEXT).apply {
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        panel.addView(t, LinearLayout.LayoutParams(MATCH, WRAP))

        val msg = textView(c, "上传到「$path」\n\n选择上传内容：", 14f, TEXT2).apply {
            gravity = Gravity.CENTER
            setLineSpacing(dp(c, 6f).toFloat(), 1f)
        }
        panel.addView(msg, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(c, 12f) })

        val btns = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(button(c, "取消", false) { d.dismiss() },
            LinearLayout.LayoutParams(0, dp(c, 44f), 1f))
        btns.addView(button(c, "选择文件夹", false) {
            d.dismiss()
            onFolder()
        }, LinearLayout.LayoutParams(0, dp(c, 44f), 1f).apply { leftMargin = dp(c, 10f) })
        btns.addView(button(c, "选择文件", true) {
            d.dismiss()
            onFiles()
        }, LinearLayout.LayoutParams(0, dp(c, 44f), 1f).apply { leftMargin = dp(c, 10f) })
        panel.addView(btns, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(c, 22f) })

        addPanel(root, panel, c)
        fullScreen(d, root, Gravity.CENTER)
        afterShow(d, Gravity.CENTER)
    }

    // ==================== 详细信息 ====================

    fun detail(c: Context, title: String, rows: List<Pair<String, String>>) {
        val d = Dialog(c)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val (root, panel) = panelRoot(c, d)

        val t = textView(c, "详细信息", 17f, TEXT).apply {
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        panel.addView(t, LinearLayout.LayoutParams(MATCH, WRAP))

        val name = textView(c, title, 14f, TEXT2).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        panel.addView(name, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(c, 8f) })

        val body = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = round(SURFACE2, 12f, c, 1f, BORDER)
            setPadding(dp(c, 14f), dp(c, 6f), dp(c, 14f), dp(c, 6f))
        }
        rows.forEach { (k, v) ->
            val line = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
            val ktv = textView(c, k, 13f, MUTED)
            ktv.setPadding(0, dp(c, 8f), 0, dp(c, 8f))
            line.addView(ktv, LinearLayout.LayoutParams(dp(c, 74f), WRAP))
            val vtv = textView(c, v, 13f, TEXT)
            vtv.setPadding(0, dp(c, 8f), 0, dp(c, 8f))
            vtv.gravity = Gravity.END
            vtv.maxLines = 3
            vtv.ellipsize = TextUtils.TruncateAt.MIDDLE
            line.addView(vtv, LinearLayout.LayoutParams(0, WRAP, 1f))
            body.addView(line, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val sc = ScrollView(c).apply { isVerticalScrollBarEnabled = false }
        sc.addView(body, FrameLayout.LayoutParams(MATCH, WRAP))
        panel.addView(sc, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(c, 14f) })

        val ok = button(c, "知道了", true) { d.dismiss() }
        panel.addView(ok, LinearLayout.LayoutParams(MATCH, dp(c, 44f)).apply { topMargin = dp(c, 20f) })

        addPanel(root, panel, c)
        fullScreen(d, root, Gravity.CENTER)
        afterShow(d, Gravity.CENTER)
    }

    // ==================== 进度框 ====================

    class Progress(val dialog: Dialog, val bar: ProgressBar, val label: TextView) {
        fun set(percent: Int, text: String?) {
            bar.progress = percent.coerceIn(0, 100)
            if (text != null) label.text = text
        }

        fun dismiss() {
            try {
                if (dialog.isShowing) dialog.dismiss()
            } catch (t: Throwable) {
                // 忽略
            }
        }
    }

    fun progress(c: Context, title: String): Progress {
        val d = Dialog(c)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        d.setCancelable(false)
        val (root, panel) = panelRoot(c, d)

        val t = textView(c, title, 16f, TEXT).apply {
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        panel.addView(t, LinearLayout.LayoutParams(MATCH, WRAP))

        val label = textView(c, "准备中...", 13f, MUTED)
        panel.addView(label, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(c, 10f) })

        val bar = ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(PRIMARY)
        }
        panel.addView(bar, LinearLayout.LayoutParams(MATCH, dp(c, 6f)).apply { topMargin = dp(c, 12f) })

        addPanel(root, panel, c)
        fullScreen(d, root, Gravity.CENTER)
        d.show()
        return Progress(d, bar, label)
    }
}
