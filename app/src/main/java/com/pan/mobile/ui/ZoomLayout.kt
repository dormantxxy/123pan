package com.pan.mobile.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.max

/**
 * 双指缩放 + 单指拖动（横竖双向滚动）容器。
 *
 * 严格参考旧版 app.js 的 PDF 预览逻辑：
 *   · 缩放只改变内容的「显示宽度」（0.5x ~ 4x），不是给 View 做 transform；
 *   · 放大后由滚动容器负责上下左右移动，不会出现「放大后拖不到左上角 / 位置跑偏」；
 *   · 内容按基准宽度排版一次，缩放时整体等比缩放，文字不会重排。
 *
 * interactiveChild=true 时（xlsx 单元格编辑）：
 *   · 轻点事件会正常交给子 View；
 *   · 只有移动超过 touchSlop 才拦截为拖动，双指时始终由本容器处理。
 */
class ZoomLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {

    private var content: View? = null
    private var baseWidth = 0
    private var contentHeight = 0

    var scale = 1f
        private set

    var minScale = 0.5f
    var maxScale = 4f

    /** true = 子 View 可点击/编辑（xlsx 单元格）；false = 整个内容只用于查看（PDF/docx/pptx） */
    var interactiveChild = false

    private val scroller = OverScroller(context)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var velocityTracker: VelocityTracker? = null

    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var scaleStartSpan = 0f
    private var scaleStartScale = 1f
    private var scaleFocusX = 0f
    private var scaleFocusY = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            scaleStartSpan = detector.currentSpan
            scaleStartScale = scale
            scaleFocusX = detector.focusX
            scaleFocusY = detector.focusY
            scroller.forceFinished(true)
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (scaleStartSpan <= 0f) return false
            val target = (scaleStartScale * detector.currentSpan / scaleStartSpan)
                .coerceIn(minScale, maxScale)
            applyScale(target, scaleFocusX, scaleFocusY)
            return true
        }
    })

    fun setContent(v: View, baseWidthPx: Int) {
        content?.let { removeView(it) }
        content = v
        baseWidth = baseWidthPx.coerceAtLeast(1)
        addView(v, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        requestLayout()
    }

    fun setScale(value: Float) {
        applyScale(value.coerceIn(minScale, maxScale), width / 2f, height / 2f)
    }

    /** 跳到内容的某个 Y 坐标（用于 PDF 目录跳页），内部会乘以当前缩放。 */
    fun scrollToContentY(y: Int) {
        scrollToInternal(0, (y * scale).toInt())
    }

    private fun applyScale(target: Float, focusX: Float, focusY: Float) {
        if (target == scale) return
        val old = scale
        val contentX = (scrollX + focusX) / old
        val contentY = (scrollY + focusY) / old
        scale = target
        content?.let {
            it.pivotX = 0f
            it.pivotY = 0f
            it.scaleX = scale
            it.scaleY = scale
        }
        requestLayout()
        post {
            scrollToInternal(
                (contentX * scale - focusX).toInt(),
                (contentY * scale - focusY).toInt()
            )
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (baseWidth <= 0) baseWidth = w
        val c = content
        if (c != null) {
            c.measure(
                MeasureSpec.makeMeasureSpec(baseWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            )
            contentHeight = c.measuredHeight
        } else {
            contentHeight = 0
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        content?.let {
            it.layout(0, 0, baseWidth, contentHeight)
            it.pivotX = 0f
            it.pivotY = 0f
            it.scaleX = scale
            it.scaleY = scale
        }
        clampScroll()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!interactiveChild) return true
        if (ev.pointerCount >= 2 || scaleDetector.isInProgress) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                lastX = ev.x
                lastY = ev.y
                dragging = false
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - lastX
                val dy = ev.y - lastY
                if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    dragging = true
                    return true
                }
            }
        }
        return dragging
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                lastX = ev.x
                lastY = ev.y
                dragging = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val dx = ev.x - lastX
                val dy = ev.y - lastY
                if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    dragging = true
                }
                if (dragging) {
                    scrollByInternal((-dx).toInt(), (-dy).toInt())
                    lastX = ev.x
                    lastY = ev.y
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.addMovement(ev)
                if (dragging) {
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val vy = velocityTracker?.yVelocity ?: 0f
                    fling((-vx).toInt(), (-vy).toInt())
                }
                velocityTracker?.recycle()
                velocityTracker = null
                dragging = false
                return true
            }
        }
        return true
    }

    private fun maxScrollX(): Int = max(0, (baseWidth * scale).toInt() - width)
    private fun maxScrollY(): Int = max(0, (contentHeight * scale).toInt() - height)

    private fun scrollToInternal(x: Int, y: Int) {
        val nx = x.coerceIn(0, maxScrollX())
        val ny = y.coerceIn(0, maxScrollY())
        if (nx != scrollX || ny != scrollY) {
            scrollTo(nx, ny)
            invalidate()
        }
    }

    private fun scrollByInternal(dx: Int, dy: Int) {
        scrollToInternal(scrollX + dx, scrollY + dy)
    }

    private fun clampScroll() {
        scrollToInternal(scrollX, scrollY)
    }

    private fun fling(vx: Int, vy: Int) {
        if (maxScrollX() <= 0 && maxScrollY() <= 0) return
        scroller.fling(scrollX, scrollY, vx, vy, 0, maxScrollX(), 0, maxScrollY())
        postInvalidateOnAnimation()
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, scroller.currY)
            postInvalidateOnAnimation()
        }
    }
}
