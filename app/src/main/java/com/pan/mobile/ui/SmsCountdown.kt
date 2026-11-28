package com.pan.mobile.ui

import android.os.Handler
import android.os.Looper
import android.widget.TextView

/**
 * 发码按钮倒计时 —— 1:1 复刻原版 app.js 的 startSmsCountdown：
 *   按钮禁用 → 每秒显示「Ns后重发」 → 结束时恢复「获取验证码」并解除禁用。
 */
object SmsCountdown {

    private val handler = Handler(Looper.getMainLooper())
    private val tasks = java.util.HashMap<Int, Runnable>()

    fun start(btn: TextView?, sec: Int = 60) {
        val b = btn ?: return
        cancel(b)
        b.isEnabled = false
        b.alpha = 0.6f
        var left = sec
        val tick = object : Runnable {
            override fun run() {
                if (left <= 0) {
                    tasks.remove(System.identityHashCode(b))
                    b.isEnabled = true
                    b.alpha = 1f
                    b.text = "获取验证码"
                    return
                }
                b.text = left.toString() + "s后重发"
                left--
                handler.postDelayed(this, 1000)
            }
        }
        tasks[System.identityHashCode(b)] = tick
        tick.run()
    }

    private fun cancel(btn: TextView) {
        tasks.remove(System.identityHashCode(btn))?.let { handler.removeCallbacks(it) }
    }

    /** 释放所有倒计时（通常无需调用；按钮随页面销毁后会停止更新） */
    fun cancelAll() {
        handler.removeCallbacksAndMessages(null)
        tasks.clear()
    }
}