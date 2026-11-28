package com.pan.mobile.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 二级页基类 —— 对应原版 index.html 里所有 `page-cover`（覆盖式二级页）
 *
 *   .page-cover   铺满全屏（覆盖底栏），白底
 *   头部：返回箭头 + 居中标题 + 右侧可放置操作（h52，border-bottom 1px var(--border)）
 *   内容：纵向 padding 16，底部留 16
 *
 * 子类只需实现 `title()` 与 `buildContent(container)`。
 */
abstract class PageActivity : Activity() {

    protected val d get() = resources.displayMetrics.density
    protected fun dp(v: Float): Int = (v * d + 0.5f).toInt()

    /** 状态栏高度（沉浸绘制 → 顶部栏内容下移，避免被状态栏遮挡） */
    protected val statusBarH: Int by lazy {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    }

    protected lateinit var content: LinearLayout
    protected lateinit var headerRight: LinearLayout

    abstract fun title(): String

    /** 构建内容（已放入可滚动容器） */
    abstract fun buildContent(container: LinearLayout)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 二级页可能被系统单独恢复（Activity 栈重建）→ 确保 Session 已初始化
        com.pan.mobile.net.Session.init(this)
        setStatusBar()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF0F2F8.toInt())
        }

        // ---- 头部（.rc-head 等价：白底 + 1px 分隔线）----
        // 用户要求：标题在整个顶栏内绝对居中（不受返回键 / 右侧按钮宽度影响）
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            // 沉浸：头部绘制到状态栏下，内容加状态栏高度内边距（不被遮挡）
            setPadding(0, statusBarH, 0, 0)
        }
        val headBar = FrameLayout(this)
        val back = ImageView(this).apply {
            setImageResource(com.pan.mobile.R.drawable.back)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            isClickable = true
            setOnClickListener { finish() }
        }
        headBar.addView(back, FrameLayout.LayoutParams(dp(40f), MATCH).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            leftMargin = dp(6f)
        })

        val titleView = TextView(this).apply {
            text = title()
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        headBar.addView(titleView, FrameLayout.LayoutParams(WRAP, MATCH).apply {
            gravity = Gravity.CENTER
        })

        headerRight = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headBar.addView(headerRight, FrameLayout.LayoutParams(WRAP, MATCH).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            rightMargin = dp(12f)
        })
        head.addView(headBar, LinearLayout.LayoutParams(MATCH, dp(52f)))
        root.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))

        val divider = View(this).apply { setBackgroundColor(0xFFE8ECF3.toInt()) }
        root.addView(divider, LinearLayout.LayoutParams(MATCH, Math.max(1, dp(1f))))

        // ---- 内容 ----
        val sv = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            setPadding(dp(16f), dp(12f), dp(16f), dp(16f))
            clipToPadding = false
        }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(content, ViewGroup.LayoutParams(MATCH, WRAP))
        root.addView(sv, LinearLayout.LayoutParams(MATCH, 0, 1f))

        setContentView(root)
        buildContent(content)
    }

    /** 沉浸：界面直接绘制到状态栏下（白色头部）；状态栏图标反色为深色（浅底） */
    protected fun setStatusBar() {
        try {
            val w = window
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            w.statusBarColor = 0x00000000
            var flags = w.decorView.systemUiVisibility
            flags = flags or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            w.decorView.systemUiVisibility = flags
        } catch (ig: Throwable) {
            // 忽略
        }
    }

    override fun finish() {
        super.finish()
        try {
            // no animation
        } catch (ig: Throwable) {
            // 忽略
        }
    }

    // ==================== 供子类使用的常用控件（照 CSS 复刻） ====================

    /** .mine-card-box：白底 radius16 */
    protected fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(0xFFFFFFFF.toInt())
            cornerRadius = dp(16f).toFloat()
        }
    }

    /** .mine-row：padding 18 20，15px，右侧值 13px/500 */
    protected fun row(
        label: String,
        value: String? = null,
        icon: Int = 0,
        arrow: Boolean = true,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(18f), dp(20f), dp(18f))
            isClickable = onClick != null
            onClick?.let { cb -> setOnClickListener { cb() } }
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (icon != 0) {
            val iv = ImageView(this).apply { setImageResource(icon) }
            left.addView(iv, LinearLayout.LayoutParams(dp(20f), dp(20f)).apply {
                rightMargin = dp(12f)
            })
        }
        left.addView(TextView(this).apply {
            text = label
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        r.addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (value != null) {
            right.addView(TextView(this).apply {
                text = value
                setTextColor(0xFF1A2332.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        if (arrow) {
            right.addView(TextView(this).apply {
                text = "›"
                setTextColor(0xFFC3C8D1.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * d)
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(8f) })
        }
        r.addView(right, LinearLayout.LayoutParams(WRAP, WRAP))
        return r
    }

    /** .rc-row / 列表行：图标 36 + 名称 14px + 副标题 12px muted */
    protected fun listRow(
        iconRes: Int,
        name: String,
        meta: String?,
        trailing: String? = null,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(22f).toFloat()
            }
            isClickable = onClick != null
            onClick?.let { cb -> setOnClickListener { cb() } }
        }
        val iv = ImageView(this).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        r.addView(iv, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { rightMargin = dp(12f) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = name
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        if (meta != null) {
            col.addView(TextView(this).apply {
                text = meta
                setTextColor(0xFF9AA8BB.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            }, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        r.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (trailing != null) {
            r.addView(TextView(this).apply {
                text = trailing
                setTextColor(0xFF6B7A8F.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            }, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        return r
    }

    /** 空态（.panel-empty） */
    protected fun emptyView(text: String): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextColor(0xFF9AA8BB.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
        setPadding(0, dp(60f), 0, 0)
    }

    /** .btn-primary 风格按钮 */
    protected fun primaryButton(text: String, onClick: () -> Unit): TextView {
        val g = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
        ).apply { cornerRadius = dp(10f).toFloat() }
        return TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = g
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    /** 链接输入框：单行 + 右侧渐变模糊尾巴（超长渐隐、不换行） */
    protected fun linkField(hint: String): EditText = EditText(this).apply {
        this.hint = hint
        setHintTextColor(0xFF9AA8BB.toInt())
        setTextColor(0xFF1A2332.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
        setPadding(dp(14f), 0, dp(14f), 0)
        isSingleLine = true
        maxLines = 1
        ellipsize = null
        // 用户要求：完整内容单行显示不换行（横向滚动），长按清空
        setHorizontallyScrolling(true)
        setOnLongClickListener { v ->
            (v as EditText).setText("")
            true
        }
        background = GradientDrawable().apply {
            setColor(0xFFF6F8FC.toInt())
            cornerRadius = dp(10f).toFloat()
            setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
        }
    }

    /** 链接输入框包装（用户要求取消尾部渐变，直接返回原输入框） */
    protected fun withFade(et: EditText): EditText = et

    /** cover 表单输入框（无边框、右对齐、透明底 —— 原版 mine-row 右侧 input 样式） */
    protected fun coverInput(hint: String, pwd: Boolean = false, phone: Boolean = false): EditText =
        EditText(this).apply {
            this.hint = hint
            setHintTextColor(0xFF9AA8BB.toInt())
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setBackgroundColor(0x00000000)
            setPadding(dp(8f), 0, dp(8f), 0)
            isSingleLine = true
            if (pwd) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            if (phone) inputType = android.text.InputType.TYPE_CLASS_PHONE
        }

    /** cover 表单行：左标签 + 右输入框[+获取验证码按钮]（原版 .mine-row：padding 14 16） */
    protected fun coverRow(
        label: String,
        et: EditText,
        onSend: (() -> Unit)?,
        sendBtnRef: ((TextView) -> Unit)? = null
    ): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        }
        r.addView(TextView(this).apply {
            text = label
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(16f) })
        r.addView(et, LinearLayout.LayoutParams(0, dp(46f), 1f))
        if (onSend != null) {
            val sendBtn = TextView(this).apply {
                text = "获取验证码"
                gravity = Gravity.CENTER
                setTextColor(0xFF2B6DE8.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
                setPadding(dp(10f), 0, dp(10f), 0)
                isClickable = true
                setOnClickListener { onSend() }
            }
            sendBtnRef?.invoke(sendBtn)
            r.addView(sendBtn, LinearLayout.LayoutParams(WRAP, dp(46f)))
        }
        return r
    }

    protected companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        fun start(ctx: Context, cls: Class<*>) {
            ctx.startActivity(Intent(ctx, cls))
        }
    }
}
