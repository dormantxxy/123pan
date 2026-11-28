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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 排序面板 —— 照 index.html 的 #sort-pop 与 style.css 复刻
 *
 *   .sort-pop-mask  全屏遮罩（点外面关闭）
 *   .sort-card      宽 178px；padding 12；bg rgba(255,255,255,.25)；border 1px rgba(15,23,42,.10)
 *                   border-radius 16；shadow 0 8 32 rgba(0,0,0,.2)；popIn 0.16s
 *   .sort-card-title 12px var(--text-muted) margin 2 4 8
 *   .sort-opts      纵向 gap 2；.sort-opt padding 8 10 radius 10 14px；active 底 rgba(79,124,255,.16) 主色 600 + ✓
 *   .sd-btn         flex1 h32 radius10 border1 rgba(15,23,42,.08) 13px；active 主色底白字
 *
 * 排序偏好持久化在 prefs：orderBy / orderDir / view（list|grid）
 */
object SortPanel {

    const val PREF = "pan_sort"

    data class Pref(val by: String, val dir: String, val grid: Boolean)

    private fun ctxPrefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun load(c: Context): Pref {
        val p = ctxPrefs(c)
        return Pref(
            by = p.getString("by", "file_name") ?: "file_name",
            dir = p.getString("dir", "asc") ?: "asc",
            grid = p.getBoolean("grid", false)
        )
    }

    fun save(c: Context, p: Pref) {
        ctxPrefs(c).edit()
            .putString("by", p.by)
            .putString("dir", p.dir)
            .putBoolean("grid", p.grid)
            .apply()
    }

    fun byLabel(by: String): String = when (by) {
        "file_size" -> "大小"
        "updated_at" -> "修改时间"
        "file_id" -> "默认排序"
        else -> "文件名"
    }

    /** 点路径栏右侧按钮弹出，锚定在按钮下方（对应 openSortPop(anchor)） */
    fun show(c: Context, anchor: View, grid: Boolean, persist: Boolean = true, onApply: (Pref) -> Unit) {
        val d = Dialog(c)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        Bars.dialog(d)

        var cur = load(c)

        // 点击任意选项立即生效（用户要求）：持久化可选（搜索界面不写全局）+ 回调（不关闭弹窗）
        fun applyNow() {
            if (persist) save(c, cur)
            onApply(cur)
        }

        val root = FrameLayout(c)
        val mask = View(c).apply {
            setBackgroundColor(Bars.MASK)
            setOnClickListener { d.dismiss() }
        }
        root.addView(mask, FrameLayout.LayoutParams(MATCH, MATCH))

        // .sort-card
        val card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(c, 12f), dp(c, 12f), dp(c, 12f), dp(c, 12f))
            background = GradientDrawable().apply {
                setColor(0xE6FFFFFF.toInt())
                cornerRadius = dp(c, 16f).toFloat()
                setStroke(Math.max(1, dp(c, 1f)), 0x1A0F172A)
            }
        }

        fun title(t: String, gap: Boolean): TextView = TextView(c).apply {
            text = t
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * c.resources.displayMetrics.density)
            setPadding(dp(c, 4f), dp(c, 2f), dp(c, 4f), dp(c, 8f))
            if (gap) setPadding(dp(c, 4f), dp(c, 12f), dp(c, 4f), dp(c, 8f))
        }

        card.addView(title("排序方式", false), LinearLayout.LayoutParams(MATCH, WRAP))

        val fields = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val byList = listOf("file_name" to "文件名", "file_size" to "大小",
            "updated_at" to "修改时间", "file_id" to "默认排序")
        val fieldViews = ArrayList<TextView>()
        byList.forEach { (key, label) ->
            val tv = TextView(c).apply {
                text = label
                gravity = Gravity.CENTER_VERTICAL
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * c.resources.displayMetrics.density)
                setPadding(dp(c, 10f), dp(c, 8f), dp(c, 10f), dp(c, 8f))
            }
            fieldViews.add(tv)
            fields.addView(tv, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                bottomMargin = dp(c, 2f)
            })
            tv.setOnClickListener {
                cur = cur.copy(by = key)
                renderFields(fieldViews, byList.map { it.first }, cur.by, c)
                applyNow()
            }
        }
        card.addView(fields, LinearLayout.LayoutParams(MATCH, WRAP))

        // 升序 / 降序
        val dirRow = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        val asc = sdBtn(c, "升序 ↑")
        val desc = sdBtn(c, "降序 ↓")
        dirRow.addView(asc, LinearLayout.LayoutParams(0, dp(c, 32f), 1f).apply {
            rightMargin = dp(c, 6f)
        })
        dirRow.addView(desc, LinearLayout.LayoutParams(0, dp(c, 32f), 1f))
        card.addView(dirRow, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            topMargin = dp(c, 8f)
        })

        card.addView(title("展示方式", true), LinearLayout.LayoutParams(MATCH, WRAP))
        val viewRow = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        val list = sdBtn(c, "列表")
        val tile = sdBtn(c, "平铺")
        viewRow.addView(list, LinearLayout.LayoutParams(0, dp(c, 32f), 1f).apply {
            rightMargin = dp(c, 6f)
        })
        viewRow.addView(tile, LinearLayout.LayoutParams(0, dp(c, 32f), 1f))
        card.addView(viewRow, LinearLayout.LayoutParams(MATCH, WRAP))

        fun paintDir() {
            styleSd(asc, cur.dir == "asc", c)
            styleSd(desc, cur.dir == "desc", c)
        }
        fun paintView() {
            styleSd(list, !cur.grid, c)
            styleSd(tile, cur.grid, c)
        }
        asc.setOnClickListener { cur = cur.copy(dir = "asc"); paintDir(); applyNow() }
        desc.setOnClickListener { cur = cur.copy(dir = "desc"); paintDir(); applyNow() }
        list.setOnClickListener { cur = cur.copy(grid = false); paintView(); applyNow() }
        tile.setOnClickListener { cur = cur.copy(grid = true); paintView(); applyNow() }

        renderFields(fieldViews, byList.map { it.first }, cur.by, c)
        paintDir()
        paintView()

        root.addView(card, FrameLayout.LayoutParams(dp(c, 178f), WRAP).apply {
            gravity = Gravity.TOP or Gravity.END
            val loc = IntArray(2)
            anchor.getLocationOnScreen(loc)
            topMargin = loc[1] + anchor.height + dp(c, 6f)
            rightMargin = dp(c, 12f)
        })

        d.setContentView(root)
        Bars.dialog(d)
        val w = d.window
        w?.setLayout(MATCH, MATCH)
        w?.setGravity(Gravity.TOP or Gravity.START)
        d.show()
        Bars.dialog(d)
        w?.setLayout(MATCH, MATCH)


        // 关闭时兜底保存一次（点空白关闭时也确保已生效；搜索界面不写全局）
        d.setOnDismissListener {
            if (persist) save(c, cur)
        }
    }

    private fun renderFields(views: List<TextView>, keys: List<String>, cur: String, c: Context) {
        views.forEachIndexed { i, tv ->
            val on = keys[i] == cur
            tv.setTextColor(if (on) 0xFF4F7CFF.toInt() else 0xFF1A2332.toInt())
            tv.typeface = android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT,
                if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            )
            tv.background = GradientDrawable().apply {
                setColor(if (on) 0x294F7CFF else Color.TRANSPARENT)
                cornerRadius = dp(c, 10f).toFloat()
            }
            tv.text = if (on) keys[i].let { keysLabel(it) } + "   ✓" else keysLabel(keys[i])
        }
    }

    private fun keysLabel(k: String): String = when (k) {
        "file_size" -> "大小"
        "updated_at" -> "修改时间"
        "file_id" -> "默认排序"
        else -> "文件名"
    }

    private fun sdBtn(c: Context, label: String): TextView = TextView(c).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * c.resources.displayMetrics.density)
        isClickable = true
    }

    private fun styleSd(v: TextView, active: Boolean, c: Context) {
        v.setTextColor(if (active) 0xFFFFFFFF.toInt() else 0xFF6B7A8F.toInt())
        v.typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.DEFAULT,
            if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
        )
        v.background = GradientDrawable().apply {
            cornerRadius = dp(c, 10f).toFloat()
            if (active) {
                setColor(0xFF4F7CFF.toInt())
                setStroke(Math.max(1, dp(c, 1f)), 0xFF4F7CFF.toInt())
            } else {
                setColor(Color.TRANSPARENT)
                setStroke(Math.max(1, dp(c, 1f)), 0x140F172A)
            }
        }
    }

    private fun dp(c: Context, v: Float): Int =
        (v * c.resources.displayMetrics.density + 0.5f).toInt()

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
}
