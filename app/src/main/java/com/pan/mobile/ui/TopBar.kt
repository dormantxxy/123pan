package com.pan.mobile.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 顶栏 #topbar —— 严格照 style.css 复刻
 *
 *   #topbar            : height 52px; padding 0 20px;
 *                        background rgba(255,255,255,.92) + blur(12px);
 *                        border-bottom 1px solid var(--border) #E8ECF3
 *   #topbar.search-mode: height auto; padding 8px 15px 4px; background #ffffff; 无下边框
 *                        （文件页：顶栏即搜索框）
 *   #topbar.center-title: 居中标题，font-size 17px / weight 700（传输页、我的页）
 *   #top-actions        : 仅我的页显示（消息铃铛 + 设置），right 14px 垂直居中  gap 14px
 *   #search-bar        : height 44px; background var(--bg) #F0F2F8;
 *                        border 1px solid rgba(15,23,42,.06);
 *                        border-radius var(--radius-lg) 20px; padding 0 14px; gap 10px
 *   #search-input      : font-size 14px; color var(--text); placeholder var(--text-muted)
 *   #search-clear      : 20×20 圆形
 *   #top-title         : 18px weight 700（文件页默认标题，搜索模式下隐藏）
 */
class TopBar(
    private val ctx: Context,
    private val onSearch: (String) -> Unit,
    private val onActions: ((String) -> Unit)? = null
) {

    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d + 0.5f).toInt()

    /** 状态栏高度（沉浸绘制 → 顶部栏内容下移，避免被状态栏遮挡） */
    private val statusBarH: Int by lazy {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) runCatching { ctx.resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    }

    /** 0 = 文件页（搜索栏）  1 = 居中标题 */
    private var mode = 0

    lateinit var root: LinearLayout
        private set
    private lateinit var searchBar: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var searchClear: TextView
    lateinit var titleView: TextView
        private set
    private lateinit var msgBadge: TextView

    init {
        build()
    }

    /** 更新消息未读红点（与原版 updateNoticeBadge 一致：>0 显示，0 隐藏，>99 显示 99+） */
    fun setMsgBadge(n: Int) {
        if (!::msgBadge.isInitialized) return
        if (n <= 0) {
            msgBadge.visibility = View.GONE
        } else {
            msgBadge.text = if (n > 99) "99+" else n.toString()
            msgBadge.visibility = View.VISIBLE
        }
    }

    private fun build() {
        root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }

        // ---- 顶栏动作（仅我的页）：消息铃铛 + 设置，right 14px 垂直居中 gap 14px ----
        actionsBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        val msgWrap = android.widget.FrameLayout(ctx)
        val msgBtn = ImageView(ctx).apply {
            setImageResource(com.pan.mobile.R.drawable.ic_msg)
            isClickable = true
            contentDescription = "消息中心"
            setOnClickListener { onActions?.invoke("msg") }
        }
        msgWrap.addView(msgBtn, android.widget.FrameLayout.LayoutParams(dp(22f), dp(22f), Gravity.CENTER))
        msgBadge = TextView(ctx).apply {
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 9f * d)
            includeFontPadding = false
            background = GradientDrawable().apply {
                setColor(0xFFE5484D.toInt())
                cornerRadius = dp(8f).toFloat()
            }
            visibility = View.GONE
        }
        msgWrap.addView(msgBadge, android.widget.FrameLayout.LayoutParams(WRAP, dp(15f)).apply {
            gravity = Gravity.TOP or Gravity.RIGHT
            topMargin = -dp(6f)
            rightMargin = -dp(9f)
        })
        actionsBox.addView(msgWrap, LinearLayout.LayoutParams(dp(22f), dp(22f)))
        val setBtn = ImageView(ctx).apply {
            setImageResource(com.pan.mobile.R.drawable.btn_top_set)
            isClickable = true
            contentDescription = "设置"
            setOnClickListener { onActions?.invoke("set") }
        }
        actionsBox.addView(setBtn, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply {
            leftMargin = dp(14f)
        })

        val row = FrameLayout(ctx)
        root.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))

        // ---- 搜索栏（文件页）----
        searchBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFFF0F2F8.toInt())                 // var(--bg)
                cornerRadius = dp(20f).toFloat()             // var(--radius-lg)
                setStroke(Math.max(1, dp(1f)), 0x0F0F172A)   // rgba(15,23,42,.06)
            }
            setPadding(dp(14f), 0, dp(14f), 0)
        }
        // 搜索图标
        val icon = ImageView(ctx).apply {
            setImageResource(com.pan.mobile.R.drawable.ic_search)
            alpha = 0.75f
        }
        searchBar.addView(icon, LinearLayout.LayoutParams(dp(18f), dp(18f)))

        searchInput = EditText(ctx).apply {
            setBackgroundColor(0x00000000)
            hint = "搜索全盘文件"
            setHintTextColor(0xFF9AA8BB.toInt())
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(10f), 0, 0, 0)
        }
        searchBar.addView(searchInput, LinearLayout.LayoutParams(0, MATCH, 1f))

        searchClear = TextView(ctx).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            visibility = View.GONE
            setOnClickListener {
                searchInput.setText("")
                onSearch("")
            }
        }
        // 用户要求：失焦后不显示闪烁光标（只在聚焦时显示）
        searchInput.isCursorVisible = false
        searchInput.setOnFocusChangeListener { _, hasFocus ->
            searchInput.isCursorVisible = hasFocus
        }
        searchBar.addView(searchClear, LinearLayout.LayoutParams(dp(20f), dp(20f)))
        row.addView(searchBar, LinearLayout.LayoutParams(MATCH, dp(44f)))

        // ---- 居中标题（传输页 / 我的页）----
        titleView = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)   // .center-title #top-title 17px
            setTextColor(0xFF1A2332.toInt())
            typeface = android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD
            )
            text = "123云盘"
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchClear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
        })
        searchInput.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                onSearch(searchInput.text.toString().trim())
                v.clearFocus()
                true
            } else false
        }

        watchKeyboard()
        applyMode()
    }

    /**
     * 键盘收回时取消搜索框焦点，不残留蓝色闪烁光标（用户要求）。
     * 设计：全局布局监听，键盘高度掉到 100dp 以下且搜索框持有焦点时，清焦点并隐藏光标。
     */
    private fun watchKeyboard() {
        root.viewTreeObserver.addOnGlobalLayoutListener {
            if (!::root.isInitialized || !::searchInput.isInitialized) return@addOnGlobalLayoutListener
            val r = Rect()
            root.getWindowVisibleDisplayFrame(r)
            val h = root.rootView.height - r.bottom
            if (h < dp(100f) && searchInput.hasFocus()) {
                searchInput.clearFocus()
                searchInput.isCursorVisible = false
            }
        }
    }

    private lateinit var actionsBox: LinearLayout

    /** 0 = 文件页（搜索栏），1 = 居中标题；showActions：仅我的页显示右侧 消息/设置 钮 */
    fun setMode(m: Int, title: String = "", showActions: Boolean = false) {
        mode = m
        if (m == 1) {
            titleView.text = title
            hideKeyboard()
            searchInput.isCursorVisible = false
            searchInput.clearFocus()
        }
        actionsBox.visibility = if (m == 1 && showActions) View.VISIBLE else View.GONE
        applyMode()
    }

    private fun applyMode() {
        val row = root.getChildAt(0) as FrameLayout
        row.removeAllViews()
        if (mode == 0) {
            // #topbar.search-mode：padding 8px 15px 4px；实色白底；无下边框；搜索页底部圆角
            // 沉浸：顶栏绘制到状态栏下，内容加状态栏高度内边距（不被遮挡）
            root.setBackgroundColor(0xFFFFFFFF.toInt())
            root.setPadding(dp(15f), dp(8f) + statusBarH, dp(15f), dp(4f))
            row.addView(searchBar, FrameLayout.LayoutParams(MATCH, dp(44f)))
        } else {
            // #topbar：#header-height 52px；rgba(255,255,255,.92)
            root.setBackgroundColor(0xEBFFFFFF.toInt())
            root.setPadding(0, statusBarH, 0, 0)
            // 标题绝对居中（原版 #topbar.center-title justify-content:center）
            row.addView(titleView, FrameLayout.LayoutParams(WRAP, dp(52f)).apply {
                gravity = Gravity.CENTER
            })
            // 右侧动作绝对贴 right（原版 #top-actions position:absolute; right:14px）
            row.addView(actionsBox, FrameLayout.LayoutParams(WRAP, dp(52f)).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                rightMargin = dp(14f)
            })
        }
        // 底部圆角：#topbar.tv-rounded（传输/我的页底部圆角 20）+ 搜索页也底部圆角（用户要求）
        root.background = if (mode == 0) {
            GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadii = floatArrayOf(
                    0f, 0f, 0f, 0f,
                    dp(20f).toFloat(), dp(20f).toFloat(),
                    dp(20f).toFloat(), dp(20f).toFloat()
                )
            }
        } else {
            GradientDrawable().apply {
                setColor(0xEBFFFFFF.toInt())
                // 传输/我的页同样底部圆角（与文件页 header 圆角一致）
                cornerRadii = floatArrayOf(
                    0f, 0f, 0f, 0f,
                    dp(20f).toFloat(), dp(20f).toFloat(),
                    dp(20f).toFloat(), dp(20f).toFloat()
                )
            }
        }
    }

    fun searchKeyword(): String = searchInput.text.toString().trim()

    /** 退出搜索/清空搜索：清空字符 + 收起键盘 + 隐藏光标（用户要求） */
    fun clearSearch() {
        searchInput.setText("")
        searchInput.isCursorVisible = false
        hideKeyboard()
        searchInput.clearFocus()
        searchClear.visibility = View.GONE
    }

    fun focus() {
        searchInput.isCursorVisible = true
        searchInput.requestFocus()
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    /** 深色主题开关（本应用 UI 固定浅色，保留接口） */
    fun isDark(): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
