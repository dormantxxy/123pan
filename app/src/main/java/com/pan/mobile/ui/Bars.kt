package com.pan.mobile.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsetsController
import android.view.WindowManager

/**
 * 状态栏统一处理（真沉浸）
 *
 * 用户要求：
 *   1) 状态栏颜色 = 弹窗出现前那个界面的颜色 —— 任何弹窗都不许改动它；
 *   2) 弹窗的遮罩要「沉浸」到状态栏：遮罩盖住状态栏区域，压暗的是页面自己顶栏的颜色，
 *      而不是把状态栏刷成一个独立颜色（更不能发黑）。
 *
 * 做法：
 *   · 状态栏颜色一律设为【透明】+ FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS，并把窗口整体
 *     绘制到状态栏下（SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN）→ 状态栏区域露出的就是下层页面；
 *   · 图标明暗跟随「顶栏底色」（浅色顶栏 → 深色图标）；
 *   · 弹窗额外清掉 FLAG_DIM_BEHIND，禁止系统再叠一层自己的变暗（那层会把状态栏压黑）。
 */
object Bars {

    /** 弹窗遮罩（半透明黑，全屏铺满并延伸进状态栏） */
    const val MASK = 0x59000000

    const val TOP_LIGHT = 0xFFFFFFFF.toInt()
    const val TOP_DARK = 0xFF1A1F26.toInt()

    fun topColor(ctx: Context): Int = if (isDark(ctx)) TOP_DARK else TOP_LIGHT

    fun isDark(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** 状态栏高度（沉浸布局下顶栏内容要自带这个内边距） */
    fun statusBarHeight(ctx: Context): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) {
            runCatching { ctx.resources.getDimensionPixelSize(id) }.getOrDefault(0)
        } else 0
    }

    /** 状态栏图标明暗：light = true → 深色图标（浅色底） */
    fun icons(w: Window?, light: Boolean) {
        val win = w ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val c = win.insetsController
                if (c != null) {
                    val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    c.setSystemBarsAppearance(if (light) mask else 0, mask)
                }
            }
        } catch (t: Throwable) {
            // 忽略
        }
        try {
            val dv = win.decorView
            var f = dv.systemUiVisibility
            f = f or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            f = if (light) {
                f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            } else {
                f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            }
            dv.systemUiVisibility = f
        } catch (t: Throwable) {
            // 忽略
        }
    }

    /** Activity：沉浸（内容绘制到状态栏下，状态栏透明 → 露出自身顶栏色） */
    fun immersive(w: Window?) {
        val win = w ?: return
        try {
            win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            win.statusBarColor = Color.TRANSPARENT
        } catch (t: Throwable) {
            // 忽略
        }
        icons(win, !isDark(win.context))
    }

    /** 按顶栏颜色刷新图标明暗（图标始终跟随顶栏底色） */
    fun syncIcons(w: Window?) {
        val win = w ?: return
        icons(win, !isDark(win.context))
    }

    /**
     * Dialog：状态栏完全交给下层页面 + 遮罩沉浸
     *   · 窗口背景透明（面板与遮罩自己画）
     *   · 清掉 DIM_BEHIND：系统自带那层变暗会把状态栏压黑
     *   · 状态栏透明 + 绘制到状态栏下 → 遮罩自然盖住状态栏，露出的仍是下层页面颜色
     *   · 导航栏颜色与宿主 Activity 保持一致（避免弹窗把导航栏也改了）
     */
    fun dialog(d: Dialog) {
        val win = d.window ?: return
        try {
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            win.setDimAmount(0f)
            win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            win.statusBarColor = Color.TRANSPARENT
            val act = d.context as? Activity
            if (act != null) {
                runCatching { win.navigationBarColor = act.window.navigationBarColor }
            }
        } catch (t: Throwable) {
            // 忽略
        }
        icons(win, !isDark(win.context))
        // 窗口真正挂上后再刷一次（部分机型 show() 时会重置外观标志）
        try {
            win.decorView.post { icons(win, !isDark(win.context)) }
        } catch (t: Throwable) {
            // 忽略
        }
    }
}
