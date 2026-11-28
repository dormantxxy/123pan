package com.pan.mobile.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.sin

/**
 * 现代化波浪进度条：竖向波形柱表示进度，可拖动/点击跳转。
 * 用于音频预览（替换系统 SeekBar）。
 */
class WaveSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var max = 1000
    var progress = 0
        set(value) {
            field = value.coerceIn(0, max)
            invalidate()
        }

    var onProgressChanged: ((Int, Boolean) -> Unit)? = null
    var onStartTracking: (() -> Unit)? = null
    var onStopTracking: (() -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var phase = 0f
    private var animator: ValueAnimator? = null

    private val trackColor = 0x33000000
    private val activeColor = 0xFF4F7CFF.toInt()
    private val activeColor2 = 0xFF6C5CE7.toInt()
    private val bars = 42

    init {
        setWillNotDraw(false)
    }

    fun startAnimation() {
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
            duration = 1600
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopAnimation() {
        animator?.cancel()
        animator = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val gap = w / bars
        val barW = (gap * 0.56f).coerceAtLeast(2f)
        val centerY = h / 2f
        val maxBarH = h * 0.78f
        val progressIndex = if (max <= 0) 0 else (progress.toFloat() / max * bars).toInt()
        for (i in 0 until bars) {
            val x = i * gap + gap / 2f
            val wave = 0.30f + 0.70f * abs(sin(i * 0.42f + phase))
            val barH = (maxBarH * wave).coerceAtLeast(barW)
            rect.set(x - barW / 2f, centerY - barH / 2f, x + barW / 2f, centerY + barH / 2f)
            if (i < progressIndex) {
                paint.color = if (i < bars / 2) activeColor else activeColor2
            } else {
                paint.color = trackColor
            }
            canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                onStartTracking?.invoke()
                updateFromTouch(event.x)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event.x)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                updateFromTouch(event.x)
                onStopTracking?.invoke()
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float) {
        if (width <= 0) return
        progress = (x / width * max).toInt()
        onProgressChanged?.invoke(progress, true)
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }
}
