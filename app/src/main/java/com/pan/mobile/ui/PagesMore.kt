package com.pan.mobile.ui

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.R
import com.pan.mobile.net.PanApi
import org.json.JSONObject

/**
 * 登录记录 —— 对应原版 #page-history / loadLoginHistory / renderLoginHistory
 *   GET https://api.123278.com/api/user/use_history?page=1&limit=20
 *   返回：按日期分组（{date, info:[{device_name,device_type,login_type,login_time,ip,login_address}]}）
 * 逐条复刻原版渲染：日期分组头 + 白卡片（设备图标 + 名称 + 类型药丸 + 登录时间/IP/地址行）
 */
class HistoryActivity : PageActivity() {

    override fun title(): String = "登录记录"

    private lateinit var box: LinearLayout

    override fun buildContent(container: LinearLayout) {
        // 原版 #page-history rc-tip
        container.addView(TextView(this).apply {
            text = "以下是您最近3个月的登录记录，若存在异常登录记录，请尽快修改密码。"
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
            setPadding(0, 0, 0, dp(12f))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        load()
    }

    private fun load() {
        box.removeAllViews()
        box.addView(loading("加载中..."), LinearLayout.LayoutParams(MATCH, WRAP))
        PanApi.useHistory { days, err ->
            if (isFinishing) return@useHistory
            box.removeAllViews()
            var total = 0
            days.forEach { dy ->
                val date = dy.optString("date", dy.optString("Date", ""))
                val infos = dy.optJSONArray("info") ?: dy.optJSONArray("list") ?: dy.optJSONArray("infos")
                if (infos == null || infos.length() == 0) return@forEach
                if (date.isNotEmpty()) {
                    box.addView(header(date), LinearLayout.LayoutParams(MATCH, WRAP).apply {
                        topMargin = dp(12f); bottomMargin = dp(8f)
                    })
                }
                for (i in 0 until infos.length()) {
                    infos.optJSONObject(i)?.let { it ->
                        total++
                        box.addView(card(it), LinearLayout.LayoutParams(MATCH, WRAP).apply {
                            bottomMargin = dp(10f)
                        })
                    }
                }
            }
            if (total == 0) {
                box.addView(emptyView(err ?: "暂无登录记录"), LinearLayout.LayoutParams(MATCH, WRAP))
            }
        }
    }

    private fun loading(s: String): TextView = TextView(this).apply {
        text = s
        gravity = Gravity.CENTER
        setTextColor(0xFF9AA8BB.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
        setPadding(0, dp(30f), 0, 0)
    }

    private fun header(date: String): TextView = TextView(this).apply {
        text = date
        setTextColor(0xFF9AA8BB.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
    }

    /** 原版设备类型 → 标签 + 内置图标（.li-icon 36×36 radius10 灰底） */
    private fun kind(raw: String): Pair<String, Int> {
        val s = raw.lowercase()
        return when {
            s.contains("web") || s.contains("browser") || s.contains("chrome") ||
                s.contains("safari") || s.contains("edge") || s.contains("firefox") ||
                s.contains("h5") || s.contains("html") || s.contains("网页") ||
                s.contains("浏览器") || s.contains("小程序") || s.contains("mini") ->
                "网页" to devIconRes("web")
            s.contains("pc") || s.contains("windows") || s.contains("macos") || s.contains("win") ||
                s.contains("linux") || s.contains("desktop") || s.contains("computer") ||
                s.contains("电脑") || s.contains("桌面") -> "电脑" to devIconRes("pc")
            s.contains("phone") || s.contains("iphone") || s.contains("android") ||
                s.contains("ios") || s.contains("ipad") || s.contains("mobile") ||
                s.contains("app") || s.contains("手机") || s.contains("平板") -> "手机" to devIconRes("phone")
            else -> "未知设备" to devIconRes("")
        }
    }

    private fun pill(text: String, bg: Int, fg: Int): TextView = TextView(this).apply {
        this.text = text
        setTextColor(fg)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)
        setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
        background = GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(6f).toFloat()
        }
    }

    private fun card(o: JSONObject): LinearLayout {
        val rawName = pick(o, "device_name", "deviceName", "name", "Name")
        val dtype = pick(o, "device_type", "deviceType")
        val ltype = pick(o, "login_type", "loginType", "client_type", "ClientType")
        val k = kind(dtype + " " + ltype)
        val name = rawName.ifEmpty { k.first }
        val t = pick(o, "login_time", "loginTime")
        val hm = if (t.length >= 8) t.takeLast(8) else t
        val ip = pick(o, "ip", "IP").ifEmpty { "-" }
        val addr = pick(o, "login_address", "loginAddress", "address", "Address").ifEmpty { "-" }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(16f).toFloat()
            }
        }
        // 顶行：图标 + 名称 + 药丸
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconWrap = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10f).toFloat()
                setColor(0x1A7F7F7F)
            }
        }
        iconWrap.addView(ImageView(this).apply {
            setImageResource(k.second)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
        top.addView(iconWrap, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { rightMargin = dp(10f) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = name
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        val tags = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(5f), 0, 0)
        }
        tags.addView(pill(k.first, 0xFFEAF1FF.toInt(), 0xFF2B6DE8.toInt()),
            LinearLayout.LayoutParams(WRAP, WRAP))
        if (dtype.isNotEmpty() && !dtype.equals(k.first, true)) {
            tags.addView(pill(dtype, 0x1F7F7F7F, 0xFF9AA8BB.toInt()),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(6f) })
        }
        if (ltype.isNotEmpty()) {
            tags.addView(pill(ltype, 0x1F7F7F7F, 0xFF9AA8BB.toInt()),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(6f) })
        }
        col.addView(tags, LinearLayout.LayoutParams(MATCH, WRAP))
        top.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
        card.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

        // 分隔线
        val div = android.view.View(this).apply { setBackgroundColor(0x267F7F7F) }
        card.addView(div, LinearLayout.LayoutParams(MATCH, Math.max(1, dp(1f))).apply {
            topMargin = dp(10f); bottomMargin = dp(8f)
        })

        card.addView(metaRow("登录时间", hm.ifEmpty { "-" }), LinearLayout.LayoutParams(MATCH, WRAP))
        card.addView(metaRow("登录IP", ip), LinearLayout.LayoutParams(MATCH, WRAP))
        card.addView(metaRow("登录地址", addr), LinearLayout.LayoutParams(MATCH, WRAP))
        return card
    }

    private fun metaRow(k: String, v: String): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r.addView(TextView(this).apply {
            text = k
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
        }, LinearLayout.LayoutParams(dp(76f), WRAP).apply { topMargin = dp(4f); bottomMargin = dp(4f) })
        r.addView(TextView(this).apply {
            text = v
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { topMargin = dp(4f); bottomMargin = dp(4f) })
        return r
    }

    private fun pick(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.optString(k, "")
            if (v.isNotEmpty()) return v
        }
        return ""
    }
}

/**
 * 我的申诉 —— 对应原版 #page-appeal / openAppealPage
 *   POST https://api.123278.com/api/appeal/list  body {page:1,pageSize:200}
 *   逐条复刻：.file-card（📄 图标 + 标题 + 状态·时间 meta）
 */
class AppealActivity : PageActivity() {

    override fun title(): String = "我的申诉"

    private lateinit var box: LinearLayout

    override fun buildContent(container: LinearLayout) {
        headerRight.addView(TextView(this).apply {
            text = "刷新"
            setTextColor(0xFF2B6DE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            isClickable = true
            setOnClickListener { load() }
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        load()
    }

    private fun load() {
        box.removeAllViews()
        box.addView(loading(), LinearLayout.LayoutParams(MATCH, WRAP))
        PanApi.appealList { list, err ->
            if (isFinishing) return@appealList
            box.removeAllViews()
            if (list.isEmpty()) {
                box.addView(emptyView(err ?: "暂无申诉记录"), LinearLayout.LayoutParams(MATCH, WRAP))
                return@appealList
            }
            list.forEach { o ->
                val title = pick(o, "title", "Title", "shareTitle", "fileName", "FileName")
                val id = pick(o, "id", "Id")
                val st = pick(o, "statusText", "StatusText", "status", "Status")
                val tm = pick(o, "createAt", "CreateAt", "createTime", "CreateTime", "time", "Time")
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                    background = GradientDrawable().apply {
                        setColor(0xFFFFFFFF.toInt())
                        cornerRadius = dp(22f).toFloat()
                    }
                }
                val icon = TextView(this).apply {
                    text = "📄"
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * d)
                }
                card.addView(icon, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply {
                    rightMargin = dp(12f)
                })
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(this).apply {
                    text = title.ifEmpty { "申诉 #" + id }
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                val meta = listOf(st, fmtDate(tm)).filter { it.isNotEmpty() }.joinToString(" · ")
                col.addView(TextView(this).apply {
                    text = meta
                    setTextColor(0xFF9AA8BB.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                card.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
                box.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    bottomMargin = dp(6f)
                })
            }
        }
    }

    private fun loading(): TextView = TextView(this).apply {
        text = "加载中..."
        gravity = Gravity.CENTER
        setTextColor(0xFF9AA8BB.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
        setPadding(0, dp(30f), 0, 0)
    }

    private fun pick(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.optString(k, "")
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun fmtDate(s: String): String {
        if (s.isEmpty()) return ""
        var t = s.replace("T", " ").trim()
        if (t.length >= 16) t = t.take(16)
        return t
    }
}

/**
 * 公告中心 —— 对应原版 #page-announce / loadAnnounce
 *   GET https://api.123278.com/api/announcement/list?page=1&limit=30
 *   逐条复刻：📢 图标 + 标题 + 时间，点击弹详情
 */
class AnnounceActivity : PageActivity() {

    override fun title(): String = "公告中心"

    private lateinit var box: LinearLayout

    override fun buildContent(container: LinearLayout) {
        headerRight.addView(TextView(this).apply {
            text = "刷新"
            setTextColor(0xFF2B6DE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            isClickable = true
            setOnClickListener { load() }
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        load()
    }

    private fun load() {
        box.removeAllViews()
        box.addView(TextView(this).apply {
            text = "加载中..."
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(0, dp(30f), 0, 0)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        PanApi.announceList { list, err ->
            if (isFinishing) return@announceList
            box.removeAllViews()
            if (list.isEmpty()) {
                box.addView(emptyView(err ?: "暂无公告"), LinearLayout.LayoutParams(MATCH, WRAP))
                return@announceList
            }
            list.forEach { o ->
                val title = pick(o, "title", "Title", "noticeTitle", "announcementTitle", "name", "Name")
                val content = pick(o, "content", "Content", "noticeContent", "body", "description")
                val time = pick(o, "createTime", "CreateTime", "time", "Time", "publishTime", "created_at")
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                    background = GradientDrawable().apply {
                        setColor(0xFFFFFFFF.toInt())
                        cornerRadius = dp(22f).toFloat()
                    }
                    isClickable = true
                    setOnClickListener {
                        Dialogs.detail(this@AnnounceActivity, title.ifEmpty { "公告详情" },
                            listOf("时间" to time, "内容" to content.ifEmpty { "（无正文）" }))
                    }
                }
                val icon = TextView(this).apply {
                    text = "📢"
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * d)
                }
                card.addView(icon, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply {
                    rightMargin = dp(12f)
                })
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(this).apply {
                    text = title.ifEmpty { "公告" }
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                col.addView(TextView(this).apply {
                    text = time
                    setTextColor(0xFF9AA8BB.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(2f) })
                card.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
                box.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    bottomMargin = dp(6f)
                })
            }
        }
    }

    private fun pick(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.optString(k, "")
            if (v.isNotEmpty()) return v
        }
        return ""
    }
}
