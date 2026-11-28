package com.pan.mobile.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.R
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.PanApi

/**
 * 文件夹选择器 —— 对应原版 #move-picker / openMovePicker / openPickerFor / loadPickerDir / confirmMove
 *
 * 头部：标题（移动文件 / 复制到…）+ 提示
 * 面包屑：全部文件 › a › b（可点回退）
 * 列表：只显示文件夹（orderBy=file_id / desc）
 * 底部：取消 / 确定（确定 = 选中当前所在目录）
 * 校验（原版 confirmMove）：不能移动到自身、不能移动到所选文件夹的子目录
 */
object MovePickerDialog {

    fun show(
        ctx: Context,
        title: String,
        tip: String,
        confirmText: String,
        subjects: List<PanFile>,
        onConfirm: (targetId: Long) -> Unit
    ) {
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        Bars.dialog(d)

        val dd = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * dd + 0.5f).toInt()
        fun dpI(v: Int) = (v * dd + 0.5f).toInt()

        val root = FrameLayout(ctx)
        val mask = View(ctx).apply {
            setBackgroundColor(Bars.MASK)
            setOnClickListener { d.dismiss() }
        }
        root.addView(mask, FrameLayout.LayoutParams(MATCH, MATCH))

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpI(16), dpI(16), dpI(16), dpI(14))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(20f).toFloat()
            }
        }

        panel.addView(TextView(ctx).apply {
            text = title
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * dd)
            typeface = android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD
            )
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        panel.addView(TextView(ctx).apply {
            text = tip
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * dd)
            gravity = Gravity.CENTER
            setPadding(0, dpI(6), 0, 0)
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        val crumb = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        panel.addView(crumb, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            topMargin = dpI(12)
        })

        val listBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val sv = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        sv.addView(listBox, FrameLayout.LayoutParams(MATCH, WRAP))
        panel.addView(sv, LinearLayout.LayoutParams(MATCH, dpI(300)).apply {
            topMargin = dpI(6)
        })

        val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val target = longArrayOf(0L)
        val path = ArrayList<Pair<Long, String>>()

        // 先声明 load 的持有者，保证面包屑点击回调能引用到（Kotlin 局部函数不能前向引用）
        val loadRef = arrayOfNulls<(Long) -> Unit>(1)

        fun crumbText(name: String, active: Boolean, onClick: (() -> Unit)?): TextView =
            TextView(ctx).apply {
                text = name
                setTextColor(if (active) 0xFF1A2332.toInt() else 0xFF6B7A8F.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * dd)
                typeface = android.graphics.Typeface.create(
                    android.graphics.Typeface.DEFAULT,
                    if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
                )
                setPadding(dpI(6), dpI(4), dpI(6), dpI(4))
                if (onClick != null) {
                    isClickable = true
                    setOnClickListener { onClick() }
                }
            }

        fun renderCrumb() {
            crumb.removeAllViews()
            crumb.addView(
                crumbText("全部文件", path.isEmpty()) {
                    if (path.isNotEmpty()) {
                        path.clear()
                        loadRef[0]?.invoke(0L)
                    }
                }, LinearLayout.LayoutParams(WRAP, WRAP)
            )
            path.forEachIndexed { i, c ->
                crumb.addView(TextView(ctx).apply {
                    text = "›"
                    setTextColor(0xFF9AA8BB.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * dd)
                }, LinearLayout.LayoutParams(WRAP, WRAP))
                crumb.addView(crumbText(c.second, i == path.size - 1) {
                    if (i < path.size - 1) {
                        while (path.size > i + 1) path.removeAt(path.size - 1)
                        loadRef[0]?.invoke(c.first)
                    }
                }, LinearLayout.LayoutParams(WRAP, WRAP))
            }
        }

        // 真正的目录加载（可被面包屑/列表回调递归调用）
        val loadDir: (Long) -> Unit = { pid ->
            target[0] = pid
            renderCrumb()
            listBox.removeAllViews()
            listBox.addView(TextView(ctx).apply {
                text = "加载中..."
                gravity = Gravity.CENTER
                setTextColor(0xFF9AA8BB.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * dd)
                setPadding(0, dpI(20), 0, 0)
            }, LinearLayout.LayoutParams(MATCH, WRAP))

            PanApi.dirList(pid) { list, err ->
                listBox.removeAllViews()
                val dirs = list.filter { it.isDir }
                if (dirs.isEmpty()) {
                    listBox.addView(TextView(ctx).apply {
                        text = err ?: "此目录没有子文件夹"
                        gravity = Gravity.CENTER
                        setTextColor(0xFF9AA8BB.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * dd)
                        setPadding(0, dpI(20), 0, 0)
                    }, LinearLayout.LayoutParams(MATCH, WRAP))
                    return@dirList
                }
                dirs.forEach { f ->
                    listBox.addView(LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dpI(10), dpI(12), dpI(10), dpI(12))
                        isClickable = true
                        setOnClickListener {
                            path.add(f.fileId to f.name)
                            loadRef[0]?.invoke(f.fileId)
                        }
                        addView(ImageView(ctx).apply {
                            setImageResource(R.drawable.foler)
                        }, LinearLayout.LayoutParams(dpI(28), dpI(28)).apply {
                            rightMargin = dpI(10)
                        })
                        addView(TextView(ctx).apply {
                            text = f.name
                            setTextColor(0xFF1A2332.toInt())
                            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * dd)
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                        }, LinearLayout.LayoutParams(0, WRAP, 1f))
                        addView(TextView(ctx).apply {
                            text = "›"
                            setTextColor(0xFFC3C8D1.toInt())
                            setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * dd)
                        }, LinearLayout.LayoutParams(WRAP, WRAP))
                    }, LinearLayout.LayoutParams(MATCH, WRAP))
                }
            }
        }
        loadRef[0] = loadDir

        btns.addView(button(ctx, "取消", false) { d.dismiss() },
            LinearLayout.LayoutParams(0, dpI(44), 1f).apply { rightMargin = dpI(12) })
        btns.addView(button(ctx, confirmText, true) {
            // 原版 confirmMove 校验：不能移动到自身、不能移动到所选文件夹的子目录
            for (s in subjects) {
                if (s.isDir && s.fileId == target[0]) {
                    Toast.makeText(ctx, "不能移动到自身所在文件夹", Toast.LENGTH_SHORT).show()
                    return@button
                }
                if (s.isDir && path.any { it.first == s.fileId }) {
                    Toast.makeText(ctx, "不能移动到所选文件夹的子目录", Toast.LENGTH_SHORT).show()
                    return@button
                }
            }
            d.dismiss()
            onConfirm(target[0])
        }, LinearLayout.LayoutParams(0, dpI(44), 1f))
        panel.addView(btns, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            topMargin = dpI(14)
        })

        root.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP).apply {
            gravity = Gravity.CENTER
            leftMargin = dpI(16)
            rightMargin = dpI(16)
        })

        d.setContentView(root)
        d.window?.setLayout(MATCH, MATCH)
        d.window?.setGravity(Gravity.CENTER)
        d.show()
        Bars.dialog(d)
        d.window?.setLayout(MATCH, MATCH)
        loadDir(0L)
    }

    private fun button(ctx: Context, label: String, primary: Boolean, onClick: () -> Unit): TextView {
        val dd = ctx.resources.displayMetrics.density
        return TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * dd)
            isClickable = true
            if (primary) {
                setTextColor(0xFFFFFFFF.toInt())
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
                ).apply { cornerRadius = 10f * dd }
            } else {
                setTextColor(0xFF6B7A8F.toInt())
                background = GradientDrawable().apply {
                    setColor(0x00000000)
                    cornerRadius = 10f * dd
                    setStroke(Math.max(1, (1f * dd).toInt()), 0xFFE8ECF3.toInt())
                }
            }
            setOnClickListener { onClick() }
        }
    }

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
}
