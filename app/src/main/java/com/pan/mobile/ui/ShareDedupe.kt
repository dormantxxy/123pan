package com.pan.mobile.ui

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.PanApi

/**
 * 创建分享配置面板 —— 1:1 对应原版 #share-config-modal / doCreateShare / showShareModal
 *
 *   .sc-panel     底部 sheet：padding 24 20 24；圆角 24 顶部
 *   .sc-handle    36×4 圆角条；下距 18
 *   .sc-title     17px bold 居中；下距 20
 *   .sc-group     下距 18；.sc-group-title 13px muted 下距 8
 *   .sc-pill      h38 radius10 border2；选中：主色字 + #E8EEFF 底 + 主色边框 600
 *   .sc-custom    自定义提取码输入：h44 居中 大写字距
 *   .sc-btns      取消 / 创建分享
 */
object ShareConfigDialog {

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun dp(c: Context, v: Float): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()
    private fun dpx(c: Context, v: Float): Float = v * c.resources.displayMetrics.density
    private fun spx(c: Context, v: Float): Float = v * c.resources.displayMetrics.density

    private fun round(c: Context, color: Int, radiusDp: Float, strokeDp: Float = 0f, strokeColor: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dpx(c, radiusDp)
            if (strokeDp > 0f) setStroke(dp(c, strokeDp), strokeColor)
        }

    private fun pill(c: Context, label: String): TextView = TextView(c).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(c, 13f))
        isClickable = true
    }

    private fun stylePill(c: Context, tv: TextView, on: Boolean) {
        if (on) {
            tv.setTextColor(0xFF4F7CFF.toInt())
            tv.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            tv.background = round(c, 0xFFE8EEFF.toInt(), 10f, 2f, 0xFF4F7CFF.toInt())
        } else {
            tv.setTextColor(0xFF6B7A8F.toInt())
            tv.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            tv.background = round(c, 0xFFF6F8FC.toInt(), 10f, 2f, 0xFFE8ECF3.toInt())
        }
    }

    private fun groupTitle(c: Context, s: String): TextView = TextView(c).apply {
        text = s
        setTextColor(0xFF9AA8BB.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(c, 13f))
        setPadding(dp(c, 2f), 0, 0, dp(c, 8f))
    }

    private fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_SHORT).show()

    /** 打开分享配置（1:1 原版 #share-config-modal） */
    fun show(ctx: Context, items: List<PanFile>) {
        if (items.isEmpty()) return
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        Bars.dialog(d)

        val root = FrameLayout(ctx)
        root.addView(View(ctx).apply {
            setBackgroundColor(Bars.MASK)
            setOnClickListener { d.dismiss() }
        }, FrameLayout.LayoutParams(MATCH, MATCH))

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 20f), dp(ctx, 24f), dp(ctx, 20f), dp(ctx, 24f))
            background = round(ctx, 0xFFFFFFFF.toInt(), 24f)
        }
        // .sc-handle
        panel.addView(View(ctx).apply {
            background = round(ctx, 0xFFE8ECF3.toInt(), 2f)
        }, LinearLayout.LayoutParams(dp(ctx, 36f), dp(ctx, 4f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(ctx, 18f)
        })
        // .sc-title
        panel.addView(TextView(ctx).apply {
            text = "创建分享"
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 17f))
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(ctx, 20f) })

        // ---- 有效期：1天/7天/30天/永久有效（默认 4）----
        var expireVal = 4
        panel.addView(groupTitle(ctx, "有效期"), LinearLayout.LayoutParams(MATCH, WRAP))
        val expireLabels = listOf("1天", "7天", "30天", "永久有效")
        val expireRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val expireViews = ArrayList<TextView>()
        expireLabels.forEachIndexed { i, label ->
            val tv = pill(ctx, label)
            val lp = LinearLayout.LayoutParams(0, dp(ctx, 38f), 1f)
            if (i > 0) lp.leftMargin = dp(ctx, 8f)
            expireRow.addView(tv, lp)
            expireViews.add(tv)
        }
        fun paintExpire() {
            expireViews.forEachIndexed { i, tv -> stylePill(ctx, tv, i == expireVal - 1) }
        }
        expireViews.forEachIndexed { i, tv ->
            tv.setOnClickListener { expireVal = i + 1; paintExpire() }
        }
        paintExpire()
        panel.addView(expireRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(ctx, 18f) })

        // ---- 分享形式：无提取码2 / 随机提取码1 / 自定义提取码3 / 直连分享4（默认 1）----
        var pwdType = 1
        val pwdValues = listOf(2, 1, 3, 4)
        panel.addView(groupTitle(ctx, "分享形式"), LinearLayout.LayoutParams(MATCH, WRAP))
        val pwdLabels = listOf("无提取码", "随机提取码", "自定义提取码", "直连分享")
        val pwdRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val pwdViews = ArrayList<TextView>()
        pwdLabels.forEachIndexed { i, label ->
            val tv = pill(ctx, label)
            val lp = LinearLayout.LayoutParams(0, dp(ctx, 38f), 1f)
            if (i > 0) lp.leftMargin = dp(ctx, 8f)
            pwdRow.addView(tv, lp)
            pwdViews.add(tv)
        }
        // .sc-custom 自定义提取码
        val custom = EditText(ctx).apply {
            hint = "请输入4位提取码"
            setHintTextColor(0xFF9AA8BB.toInt())
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 15f))
            gravity = Gravity.CENTER
            letterSpacing = 0.25f
            filters = arrayOf(InputFilter.LengthFilter(4))
            isSingleLine = true
            setPadding(dp(ctx, 14f), 0, dp(ctx, 14f), 0)
            background = round(ctx, 0xFFF6F8FC.toInt(), 10f, 2f, 0xFFE8ECF3.toInt())
            visibility = View.GONE
        }
        fun paintPwd() {
            pwdViews.forEachIndexed { i, tv -> stylePill(ctx, tv, pwdValues[i] == pwdType) }
            custom.visibility = if (pwdType == 3) View.VISIBLE else View.GONE
        }
        pwdViews.forEachIndexed { i, tv ->
            tv.setOnClickListener { pwdType = pwdValues[i]; paintPwd() }
        }
        paintPwd()
        panel.addView(pwdRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(ctx, 10f) })
        panel.addView(custom, LinearLayout.LayoutParams(MATCH, dp(ctx, 44f)).apply { bottomMargin = dp(ctx, 10f) })

        // ---- 按钮：取消 / 创建分享 ----
        val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(TextView(ctx).apply {
            text = "取消"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 15f))
            setTextColor(0xFF6B7A8F.toInt())
            background = round(ctx, 0xFFF6F8FC.toInt(), 10f)
            isClickable = true
            setOnClickListener { d.dismiss() }
        }, LinearLayout.LayoutParams(0, dp(ctx, 46f), 1f).apply { rightMargin = dp(ctx, 12f) })
        val create = TextView(ctx).apply {
            text = "创建分享"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 15f))
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
            ).apply { cornerRadius = dpx(ctx, 10f) }
            isClickable = true
        }
        btns.addView(create, LinearLayout.LayoutParams(0, dp(ctx, 46f), 1f))
        panel.addView(btns, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(ctx, 10f) })

        create.setOnClickListener {
            val customPwd = custom.text.toString().trim().uppercase()
            if (pwdType == 3 && !customPwd.matches(Regex("^[A-Z0-9]{4}$"))) {
                toast(ctx, "请输入4位提取码（字母/数字）")
                return@setOnClickListener
            }
            d.dismiss()
            if (pwdType == 4) {
                // 直连分享（原版 doShareDirect：文件夹不支持）
                val item = items[0]
                if (item.isDir) {
                    toast(ctx, "文件夹暂不支持直连分享，请改用官方方式")
                    return@setOnClickListener
                }
                toast(ctx, "正在获取直连链接...")
                PanApi.downloadUrl(item) { url, msg ->
                    if (url.isNullOrEmpty()) {
                        var m = msg ?: "获取直链失败"
                        if (m.contains("size", true)) m = "获取直链失败：文件缺少大小信息，请刷新列表后重试"
                        toast(ctx, m)
                    } else {
                        showResult(ctx, item.name, url, "")
                    }
                }
                return@setOnClickListener
            }
            toast(ctx, "正在创建分享...")
            PanApi.shareCreate(items, pwdType, expireVal, customPwd) { link, pwd, err ->
                if (link.isNullOrEmpty()) {
                    toast(ctx, err ?: "创建分享失败")
                    return@shareCreate
                }
                showResult(ctx, items[0].name, link, pwd ?: "")
            }
        }

        root.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP).apply { gravity = Gravity.BOTTOM })
        d.setContentView(root)
        val w = d.window
        w?.setLayout(MATCH, MATCH)
        w?.setGravity(Gravity.BOTTOM)
        d.show()
        Bars.dialog(d)
        w?.setLayout(MATCH, MATCH)
    }

    /** 分享结果弹窗 —— 1:1 对应原版 #share-modal / showShareModal */
    fun showResult(ctx: Context, title: String, link: String, pwd: String) {
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        Bars.dialog(d)

        val root = FrameLayout(ctx)
        root.addView(View(ctx).apply {
            setBackgroundColor(Bars.MASK)
            setOnClickListener { d.dismiss() }
        }, FrameLayout.LayoutParams(MATCH, MATCH))

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 20f), dp(ctx, 24f), dp(ctx, 20f), dp(ctx, 20f))
            background = round(ctx, 0xFFFFFFFF.toInt(), 20f)
        }
        panel.addView(TextView(ctx).apply {
            text = "分享链接"
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 17f))
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        panel.addView(TextView(ctx).apply {
            text = title
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 12f))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            setPadding(0, dp(ctx, 6f), 0, 0)
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        // 链接盒子（可全选复制）
        panel.addView(TextView(ctx).apply {
            text = link
            setTextColor(0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 13f))
            setPadding(dp(ctx, 12f), dp(ctx, 12f), dp(ctx, 12f), dp(ctx, 12f))
            background = round(ctx, 0xFFF6F8FC.toInt(), 10f, 1f, 0xFFE8ECF3.toInt())
            setTextIsSelectable(true)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(ctx, 14f) })

        if (pwd.isNotEmpty()) {
            val pr = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            pr.addView(TextView(ctx).apply {
                text = "提取码"
                setTextColor(0xFF6B7A8F.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 13f))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            pr.addView(TextView(ctx).apply {
                text = pwd
                setTextColor(0xFF1A2332.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 15f))
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                letterSpacing = 0.2f
            }, LinearLayout.LayoutParams(WRAP, WRAP))
            panel.addView(pr, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(ctx, 12f) })
        }

        val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(TextView(ctx).apply {
            text = "关闭"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 15f))
            setTextColor(0xFF6B7A8F.toInt())
            background = round(ctx, 0x00000000, 10f, 2f, 0xFFE8ECF3.toInt())
            isClickable = true
            setOnClickListener { d.dismiss() }
        }, LinearLayout.LayoutParams(0, dp(ctx, 44f), 1f).apply { rightMargin = dp(ctx, 12f) })
        btns.addView(TextView(ctx).apply {
            text = "复制链接"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 15f))
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
            ).apply { cornerRadius = dpx(ctx, 10f) }
            isClickable = true
            setOnClickListener {
                try {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("share", link))
                    toast(ctx, "已复制链接")
                } catch (t: Throwable) {
                    toast(ctx, "复制失败")
                }
            }
        }, LinearLayout.LayoutParams(0, dp(ctx, 44f), 1f))
        panel.addView(btns, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(ctx, 20f) })

        root.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP).apply {
            gravity = Gravity.CENTER
            leftMargin = dp(ctx, 20f)
            rightMargin = dp(ctx, 20f)
        })
        d.setContentView(root)
        val w = d.window
        w?.setLayout(MATCH, MATCH)
        w?.setGravity(Gravity.CENTER)
        d.show()
        w?.setLayout(MATCH, MATCH)
    }
}

/**
 * 去重弹窗 —— 1:1 对应原版 #dedupe-modal / dedupeStart / scanAllFiles / dedupeRender / dedupeDelete / dedupeOrganize
 *
 * 规则：
 *   · 递归扫描（BFS）当前目录树下所有文件，实时刷新（≤300ms 节流）
 *   · 分组：Etag(MD5)+大小；无 Etag 则 同名+大小；按组大小降序
 *   · 默认每组保留第 1 个，其余勾选；点条目可切换勾选
 *   · 扫描中点空白 = 暂停/继续（显示「继续扫描」）
 *   · 按钮：取消 / 整理(N) / 删除(N)；删除 = 移入回收站；整理 = 移动到选定文件夹
 */
object DedupeDialog {

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun dp(c: Context, v: Float): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()
    private fun dpx(c: Context, v: Float): Float = v * c.resources.displayMetrics.density
    private fun spx(c: Context, v: Float): Float = v * c.resources.displayMetrics.density

    private fun round(c: Context, color: Int, radiusDp: Float, strokeDp: Float = 0f, strokeColor: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dpx(c, radiusDp)
            if (strokeDp > 0f) setStroke(dp(c, strokeDp), strokeColor)
        }

    data class Group(val items: MutableList<PanFile>) {
        val size: Long get() = items.firstOrNull()?.size ?: 0L
    }

    fun show(ctx: Context, rootId: Long, onChanged: () -> Unit) {
        val ui = Handler(Looper.getMainLooper())

        var scanning = true
        var paused = false
        var cancelled = false
        val files = ArrayList<PanFile>()
        var dirsScanned = 0
        val groups = ArrayList<Group>()
        val sel = LinkedHashMap<Long, PanFile>()
        var lastDraw = 0L

        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        Bars.dialog(d)

        val root = FrameLayout(ctx)
        val mask = View(ctx).apply {
            setBackgroundColor(Bars.MASK)
            isClickable = true
        }
        root.addView(mask, FrameLayout.LayoutParams(MATCH, MATCH))

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 20f), dp(ctx, 22f), dp(ctx, 20f), dp(ctx, 18f))
            background = round(ctx, 0xFFFFFFFF.toInt(), 20f)
        }
        panel.addView(TextView(ctx).apply {
            text = "去重文件"
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 17f))
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        val sum = TextView(ctx).apply {
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 12f))
            setLineSpacing(dp(ctx, 4f).toFloat(), 1f)
        }
        panel.addView(sum, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(ctx, 10f) })

        // 「继续扫描」条（暂停时显示）
        val pauseBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        val resumeBtn = TextView(ctx).apply {
            text = "继续扫描"
            gravity = Gravity.CENTER
            setTextColor(0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 13f))
            setPadding(dp(ctx, 18f), dp(ctx, 6f), dp(ctx, 18f), dp(ctx, 6f))
            background = round(ctx, 0xFFE8EEFF.toInt(), 999f)
            isClickable = true
        }
        pauseBar.addView(resumeBtn, LinearLayout.LayoutParams(WRAP, WRAP))
        panel.addView(pauseBar, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(ctx, 8f) })

        val listBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val sv = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        sv.addView(listBox, FrameLayout.LayoutParams(MATCH, WRAP))
        panel.addView(sv, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(ctx, 8f) })

        // 按钮：取消 / 整理(N) / 删除(N)
        val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(label: String, primary: Boolean, danger: Boolean): TextView = TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 14f))
            isClickable = true
            when {
                danger -> {
                    setTextColor(0xFFFFFFFF.toInt())
                    background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(0xFFE5484D.toInt(), 0xFFFF6B6B.toInt())
                    ).apply { cornerRadius = dpx(ctx, 10f) }
                }
                primary -> {
                    setTextColor(0xFFFFFFFF.toInt())
                    background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
                    ).apply { cornerRadius = dpx(ctx, 10f) }
                }
                else -> {
                    setTextColor(0xFF6B7A8F.toInt())
                    background = round(ctx, 0x00000000, 10f, 2f, 0xFFE8ECF3.toInt())
                }
            }
        }
        val cancelBtn = btn("取消", false, false)
        val orgBtn = btn("整理", true, false)
        val delBtn = btn("删除", false, true)
        btns.addView(cancelBtn, LinearLayout.LayoutParams(0, dp(ctx, 44f), 1f).apply { rightMargin = dp(ctx, 8f) })
        btns.addView(orgBtn, LinearLayout.LayoutParams(0, dp(ctx, 44f), 1f).apply { rightMargin = dp(ctx, 8f) })
        btns.addView(delBtn, LinearLayout.LayoutParams(0, dp(ctx, 44f), 1f))
        panel.addView(btns, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(ctx, 14f) })

        root.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP).apply {
            gravity = Gravity.CENTER
            leftMargin = dp(ctx, 16f)
            rightMargin = dp(ctx, 16f)
        })
        d.setContentView(root)
        val w = d.window
        w?.setLayout(MATCH, MATCH)
        w?.setGravity(Gravity.CENTER)
        d.show()
        w?.setLayout(MATCH, MATCH)

        // ==================== 状态与渲染 ====================

        fun rebuildGroups() {
            val map = LinkedHashMap<String, MutableList<PanFile>>()
            files.forEach { f ->
                val etag = f.etag.lowercase()
                val k = if (etag.isNotEmpty()) "e|$etag|${f.size}" else "n|${f.name.lowercase()}|${f.size}"
                map.getOrPut(k) { ArrayList() }.add(f)
            }
            groups.clear()
            map.values.forEach { g -> if (g.size > 1) groups.add(Group(g)) }
            groups.sortByDescending { it.size }
        }

        fun updateButtons() {
            val n = sel.size
            delBtn.text = if (n > 0) "删除($n)" else "删除"
            orgBtn.text = if (n > 0) "整理($n)" else "整理"
            val enabled = n > 0 && !scanning
            delBtn.alpha = if (enabled) 1f else 0.45f
            orgBtn.alpha = if (enabled) 1f else 0.45f
        }

        fun render(live: Boolean, stopped: Boolean) {
            rebuildGroups()
            // 默认勾选：每组保留第 1 个，其余选中（同原版，每次渲染重置）
            sel.clear()
            var dupCount = 0
            var wasted = 0L
            groups.forEach { g ->
                g.items.forEachIndexed { i, f ->
                    if (i > 0) {
                        sel[f.fileId] = f
                        dupCount++
                        wasted += f.size
                    }
                }
            }
            sum.text = if (scanning) {
                val pauseTag = if (paused) "已暂停" else "正在扫描…"
                "$pauseTag 已扫描 $dirsScanned 个文件夹，发现 ${files.size} 个文件，已找到 ${groups.size} 组重复（列表实时刷新）"
            } else if (groups.isEmpty()) {
                "已递归扫描 ${files.size} 个文件" + (if (stopped) "（扫描已提前停止）" else "") + "，没有发现重复文件。"
            } else {
                "已递归扫描 ${files.size} 个文件" + (if (stopped) "（扫描已提前停止）" else "") +
                    "，${groups.size} 组重复，待处理 $dupCount 项，可释放 ${PanFile.fmtSize(wasted)}。默认每组保留第 1 个，点条目可切换勾选。"
            }
            // 列表
            listBox.removeAllViews()
            if (groups.isEmpty()) {
                listBox.addView(TextView(ctx).apply {
                    text = if (scanning) "扫描中…" else "暂未发现重复文件"
                    gravity = Gravity.CENTER
                    setTextColor(0xFF9AA8BB.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 13f))
                    setPadding(0, dp(ctx, 24f), 0, dp(ctx, 24f))
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                sv.layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
            } else {
                groups.forEachIndexed { gi, g ->
                    listBox.addView(TextView(ctx).apply {
                        text = "组 ${gi + 1} · ${g.items.size} 个相同文件 · ${PanFile.fmtSize(g.size)}"
                        setTextColor(0xFF9AA8BB.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 12f))
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        setPadding(0, dp(ctx, 10f), 0, dp(ctx, 4f))
                    }, LinearLayout.LayoutParams(MATCH, WRAP))
                    g.items.forEachIndexed { fi, f ->
                        val row = LinearLayout(ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(ctx, 6f), dp(ctx, 8f), dp(ctx, 6f), dp(ctx, 8f))
                            background = round(ctx, 0x00000000, 10f)
                        }
                        val ck = TextView(ctx).apply {
                            gravity = Gravity.CENTER
                            setTextColor(0xFFFFFFFF.toInt())
                            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 12f))
                        }
                        fun paintRow() {
                            val on = sel.containsKey(f.fileId)
                            ck.text = if (on) "✓" else ""
                            ck.background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                if (on) {
                                    setColor(0xFF4F7CFF.toInt())
                                    setStroke(Math.max(1, dp(ctx, 2f)), 0xFF4F7CFF.toInt())
                                } else {
                                    setColor(0x00000000)
                                    setStroke(Math.max(1, dp(ctx, 2f)), 0xFFC3C8D1.toInt())
                                }
                            }
                            row.background = round(
                                ctx, if (on) 0x144F7CFF else 0x00000000, 10f
                            )
                        }
                        paintRow()
                        row.addView(ck, LinearLayout.LayoutParams(dp(ctx, 22f), dp(ctx, 22f)).apply {
                            rightMargin = dp(ctx, 10f)
                        })
                        row.addView(TextView(ctx).apply {
                            text = "${fi + 1}"
                            setTextColor(0xFF9AA8BB.toInt())
                            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 12f))
                        }, LinearLayout.LayoutParams(dp(ctx, 22f), WRAP))
                        row.addView(TextView(ctx).apply {
                            text = f.name
                            setTextColor(0xFF1A2332.toInt())
                            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 13f))
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(ctx, 8f) })
                        row.addView(TextView(ctx).apply {
                            text = PanFile.fmtSize(f.size)
                            setTextColor(0xFF9AA8BB.toInt())
                            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(ctx, 11f))
                        }, LinearLayout.LayoutParams(WRAP, WRAP))
                        row.setOnClickListener {
                            if (sel.containsKey(f.fileId)) sel.remove(f.fileId) else sel[f.fileId] = f
                            paintRow()
                            updateButtons()
                        }
                        listBox.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
                    }
                }
                sv.layoutParams = LinearLayout.LayoutParams(MATCH, dp(ctx, 260f))
            }
            updateButtons()
        }

        fun updatePauseUi() {
            pauseBar.visibility = if (scanning && paused) View.VISIBLE else View.GONE
            render(true, false)
        }

        // ==================== 扫描（BFS） ====================

        val queue = ArrayList<Long>()
        queue.add(rootId)
        val visited = HashSet<Long>()

        fun step() {
            if (cancelled) return
            if (paused) {
                ui.postDelayed({ step() }, 200)
                return
            }
            if (queue.isEmpty()) {
                scanning = false
                paused = false
                pauseBar.visibility = View.GONE
                render(false, false)
                return
            }
            val pid = queue.removeAt(0)
            if (!visited.add(pid)) {
                step()
                return
            }
            PanApi.fileList(pid, orderBy = "file_id", orderDir = "desc") { items, _, _ ->
                if (cancelled) return@fileList
                items.forEach { f -> if (f.isDir) queue.add(f.fileId) else files.add(f) }
                dirsScanned++
                val now = System.currentTimeMillis()
                if (now - lastDraw >= 300) {
                    lastDraw = now
                    render(true, false)
                }
                step()
            }
        }

        // 初始渲染 + 1 秒后强制一次完整渲染（对应原版 liveTimer）
        render(true, false)
        ui.postDelayed({
            if (!cancelled && scanning) render(true, false)
        }, 1000)
        ui.post { step() }

        // ==================== 按钮 ====================

        mask.setOnClickListener {
            // 扫描中点击空白 = 暂停/继续（不关闭）；扫描结束无动作
            if (scanning) {
                paused = !paused
                updatePauseUi()
            }
        }
        resumeBtn.setOnClickListener {
            if (scanning) {
                paused = false
                updatePauseUi()
            }
        }
        cancelBtn.setOnClickListener {
            cancelled = true
            paused = false
            d.dismiss()
        }
        d.setOnDismissListener {
            cancelled = true
        }
        delBtn.setOnClickListener {
            val items = sel.values.toList()
            if (items.isEmpty()) {
                toast(ctx, "请先勾选要删除的重复文件")
                return@setOnClickListener
            }
            val ids = items.map { it.fileId }
            toast(ctx, "正在删除 ${ids.size} 项...")
            PanApi.trash(ids) { ok, msg ->
                if (ok) {
                    d.dismiss()
                    toast(ctx, "已删除 ${ids.size} 个重复项（可在回收站还原）")
                    onChanged()
                } else {
                    toast(ctx, if (msg.isEmpty()) "删除失败" else msg)
                }
            }
        }
        orgBtn.setOnClickListener {
            val items = sel.values.toList()
            if (items.isEmpty()) {
                toast(ctx, "请先勾选要整理的文件")
                return@setOnClickListener
            }
            d.dismiss()
            MovePickerDialog.show(
                ctx,
                "整理到（${items.size} 项）",
                "选择要把勾选的重复文件移动到的文件夹（点「确定整理」移入当前目录）",
                "确定整理",
                items
            ) { target ->
                PanApi.move(items.map { it.fileId }, target) { ok, msg ->
                    if (ok) {
                        toast(ctx, "已整理 ${items.size} 项")
                        onChanged()
                    } else {
                        toast(ctx, if (msg.isEmpty()) "整理失败" else msg)
                    }
                }
            }
        }
    }

    private fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_SHORT).show()
}
