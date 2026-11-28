package com.pan.mobile.ui

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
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
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.LoginActivity
import com.pan.mobile.R
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.PanApi
import com.pan.mobile.net.Session
import org.json.JSONObject

/**
 * 设置 —— 对应原版 #page-settings
 *   主题（跟随系统 / 浅色 / 深色）、下载目录、清除缓存、应用版本、退出登录
 */
class SettingsActivity : PageActivity() {

    override fun title(): String = "个人中心"

    private lateinit var themeValue: TextView
    private lateinit var cacheValue: TextView
    private lateinit var dirValue: TextView

    override fun buildContent(container: LinearLayout) {
        val card1 = card()
        card1.addView(row("个人信息", null, 0, true) {
            startActivity(Intent(this, ProfileActivity::class.java))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        card1.addView(row("我的申诉", null, 0, true) {
            startActivity(Intent(this, AppealActivity::class.java))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        card1.addView(row("设备管理", null, 0, true) {
            startActivity(Intent(this, DeviceActivity::class.java))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        card1.addView(row("登录记录", null, 0, true) {
            startActivity(Intent(this, HistoryActivity::class.java))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        card1.addView(redRow("注销账号") {
            startActivity(Intent(this, LogoffActivity::class.java))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(card1, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        val card2 = card()
        card2.addView(TextView(this).apply {
            text = "退出登录"
            gravity = Gravity.CENTER
            setTextColor(0xFFE5484D.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(0, dp(16f), 0, dp(16f))
            isClickable = true
            setOnClickListener { logout() }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(card2, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun redRow(label: String, onClick: () -> Unit): LinearLayout =
        row(label, null, 0, true, onClick).apply {
            val left = getChildAt(0) as? LinearLayout
            (left?.getChildAt(1) as? TextView)?.setTextColor(0xFFE5484D.toInt())
        }

    private fun valueText(): TextView = TextView(this).apply {
        setTextColor(0xFF1A2332.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun themeLabel(v: String): String = when (v) {
        "light" -> "浅色"
        "dark" -> "深色"
        else -> "跟随系统"
    }

    private fun pickTheme() {
        val prefs = getSharedPreferences("pan_settings", Context.MODE_PRIVATE)
        val cur = prefs.getString("theme", "system") ?: "system"
        val items = listOf(
            Dialogs.SheetItem("跟随系统") { setTheme("system") },
            Dialogs.SheetItem("浅色") { setTheme("light") },
            Dialogs.SheetItem("深色") { setTheme("dark") },
            Dialogs.SheetItem("当前：" + themeLabel(cur)) { toast("已选 " + themeLabel(cur)) }
        )
        Dialogs.sheet(this, "主题", items)
    }

    private fun setTheme(v: String) {
        getSharedPreferences("pan_settings", Context.MODE_PRIVATE).edit().putString("theme", v).apply()
        toast("已切换为「" + themeLabel(v) + "」，重启应用后生效")
        recreate()
    }

    private fun clearCache() {
        var size = 0L
        try {
            cacheDir?.listFiles()?.forEach { size += it.length() }
        } catch (t: Throwable) {
            // 忽略
        }
        try {
            cacheDir?.listFiles()?.forEach { it.delete() }
        } catch (t: Throwable) {
            // 忽略
        }
        cacheValue.text = "0 B"
        toast("已清除缓存（" + PanFile.fmtSize(size) + "）")
    }

    private fun appVersion(): String = try {
        val pi = packageManager.getPackageInfo(packageName, 0)
        pi.versionName
    } catch (t: Throwable) {
        "-"
    }

    private fun logout() {
        Dialogs.confirm(this, "确认退出当前账号？", danger = true, okText = "退出") {
            Session.clear()
            val i = Intent(this, LoginActivity::class.java)
            i.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(i)
            finish()
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private companion object {
        const val DEFAULT_DIR = "123云盘"
    }
}

/**
 * 注销账号 —— 对应原版 #page-logoff / doLogoffGetCode / doLogoffConfirm
 * 布局：重要提示卡（红色标题 + 3 条说明）+ 校验身份卡（手机号 / 验证码+获取验证码）+ 红色确认注销按钮 + msg
 */
class LogoffActivity : PageActivity() {

    override fun title(): String = "注销账号"

    private lateinit var phoneEt: EditText
    private lateinit var codeEt: EditText
    private lateinit var msg: TextView
    private lateinit var sendBtn: TextView

    override fun buildContent(container: LinearLayout) {
        // 重要提示卡（原版 .mine-card-box + card-inner-title color:#E5484D）
        val tipCard = card()
        tipCard.addView(TextView(this).apply {
            text = "注销账号重要提示"
            setTextColor(0xFFE5484D.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            setPadding(dp(16f), dp(14f), dp(16f), 0)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        tipCard.addView(TextView(this).apply {
            text = "1.注销账号后，您的云盘内文件将全部清空，并且将无法使用原账号密码登录。\n" +
                "2.注销账号后，您的分享链接将全部失效，导致无法转存之前分享的文件。\n" +
                "3.注销账号后，此账号内的123云盘资产和权益都要被清除，包括但不限于VIP权益，容量购买，积分，存储的文件等。"
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
            setPadding(dp(16f), dp(8f), dp(16f), dp(14f))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(tipCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        // 校验身份卡
        val formCard = card()
        formCard.addView(TextView(this).apply {
            text = "校验身份"
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            setPadding(dp(16f), dp(14f), dp(16f), 0)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        phoneEt = coverInput("请输入绑定的手机号", phone = true)
        formCard.addView(coverRow("手机号", phoneEt, null), LinearLayout.LayoutParams(MATCH, WRAP))
        codeEt = coverInput("短信验证码", phone = true)
        formCard.addView(coverRow("验证码", codeEt, { sendCode() }, { sendBtn = it }),
            LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(formCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        // 确认注销（原版红色按钮）
        val confirmBtn = TextView(this).apply {
            text = "确认注销"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(0xFFE5484D.toInt())
                cornerRadius = dp(10f).toFloat()
            }
            isClickable = true
            setOnClickListener { confirm() }
        }
        container.addView(confirmBtn, LinearLayout.LayoutParams(MATCH, dp(48f)))

        msg = TextView(this).apply {
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
        }
        container.addView(msg, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12f) })

        // 原版 openLogoffPage：先填 pfinfo.phone，再 fillPhoneFromServer
        val u = Session.user
        if (u.length == 11 && u.startsWith("1")) phoneEt.setText(u)
        else PanApi.userInfo { data ->
            if (isFinishing) return@userInfo
            val pp = data?.optString("Passport", data?.optString("passport", "") ?: "") ?: ""
            if (pp.isNotEmpty() && phoneEt.text.isEmpty()) phoneEt.setText(pp)
        }
    }

    private fun sendCode() {
        val ph = phoneEt.text.toString().trim()
        if (!Regex("^1\\d{10}$").matches(ph)) {
            msg.text = "请输入正确的11位手机号"
            toast("请输入正确的手机号")
            return
        }
        if (!sendBtn.isEnabled) return
        requestSmsCode(this, ph, 13, sendBtn, { t -> msg.text = t }) { _, _ -> }
    }

    private fun confirm() {
        val ph = phoneEt.text.toString().trim()
        val code = codeEt.text.toString().trim()
        if (!Regex("^1\\d{10}$").matches(ph)) { toast("请输入绑定的手机号"); return }
        if (code.isEmpty()) { toast("请输入验证码"); return }
        Dialogs.confirm(this, "注销后账号将永久删除且无法恢复，确认注销？", danger = true, okText = "确认注销") {
            PanApi.logoffConfirm(ph, code) { ok, text ->
                if (isFinishing) return@logoffConfirm
                if (ok) {
                    toast("注销成功")
                    Session.clear()
                    val i = Intent(this, com.pan.mobile.LoginActivity::class.java)
                    i.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    startActivity(i)
                    finish()
                } else {
                    msg.text = "注销失败：" + text
                    toast("注销失败")
                }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

/**
 * 消息中心 —— 对应原版 #page-notice / loadNotices
 *   GET https://api.123278.com/api/notice?page=1&page_size=100&type=255
 */
class NoticeActivity : PageActivity() {

    override fun title(): String = "消息中心"

    override fun buildContent(container: LinearLayout) {
        // 头部右侧：全部已读 + 刷新（原版 #notice-readall / #notice-refresh）
        headerRight.addView(headAction("全部已读") { markAllRead() },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(12f) })
        headerRight.addView(headAction("刷新") { load() }, LinearLayout.LayoutParams(WRAP, WRAP))

        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        load()
    }

    private lateinit var box: LinearLayout

    private fun headAction(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        setTextColor(0xFF2B6DE8.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
        setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun load() {
        if (!::box.isInitialized) return
        box.removeAllViews()
        box.addView(TextView(this).apply {
            text = "加载中..."
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(0, dp(30f), 0, 0)
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        PanApi.noticeList { list, err ->
            if (isFinishing) return@noticeList
            box.removeAllViews()
            if (list.isEmpty()) {
                box.addView(emptyView(err ?: "暂无消息"), LinearLayout.LayoutParams(MATCH, WRAP))
                return@noticeList
            }
            list.forEach { o ->
                val id = pick(o, "id", "Id", "noticeId", "NoticeId")
                val title = pick(o, "title", "Title", "noticeTitle", "name")
                val content = pick(o, "content", "Content", "noticeContent", "body", "note")
                val time = pick(o, "createTime", "CreateTime", "createAt", "CreateAt", "time", "publishTime")
                val stat = o.optString("status", o.optString("Status", "1"))
                val unread = stat == "0"
                val card = cardC()
                val titleRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                if (unread) {
                    titleRow.addView(View(this).apply {
                        setBackgroundColor(0xFFE5484D.toInt())
                    }, LinearLayout.LayoutParams(dp(6f), dp(6f)).apply { rightMargin = dp(8f) })
                }
                titleRow.addView(TextView(this).apply {
                    text = title
                    setTextColor(if (unread) 0xFF1A2332.toInt() else 0xFF6B7A8F.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
                    typeface = Typeface.create(Typeface.DEFAULT, if (unread) Typeface.BOLD else Typeface.NORMAL)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
                card.addView(titleRow, LinearLayout.LayoutParams(MATCH, WRAP))
                if (time.isNotEmpty()) {
                    card.addView(TextView(this).apply {
                        text = time
                        setTextColor(0xFF9AA8BB.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                        setPadding(dp(14f), dp(4f), 0, 0)
                    }, LinearLayout.LayoutParams(MATCH, WRAP))
                }
                if (content.isNotEmpty()) {
                    card.addView(TextView(this).apply {
                        text = content
                        setTextColor(0xFF6B7A8F.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
                        setLineSpacing(dp(5f).toFloat(), 1f)
                        setPadding(dp(14f), dp(8f), 0, 0)
                    }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4f) })
                }
                card.isClickable = true
                card.setOnClickListener {
                    markRead(id)
                    Dialogs.detail(
                        this, title, listOf(
                            "时间" to time.ifEmpty { "—" },
                            "内容" to content.ifEmpty { "（无正文）" }
                        )
                    )
                }
                box.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    bottomMargin = dp(10f)
                })
            }
        }
    }

    private fun markRead(id: String) {
        if (id.isBlank()) return
        getSharedPreferences("pan_notice_read", Context.MODE_PRIVATE)
            .edit().putBoolean(id, true).apply()
        // 抓包：PUT /api/notice {ids:[id],type:255,status:1,all:null}（原版 markNoticeRead）
        try {
            val nid = id.toLongOrNull()
            val arr = org.json.JSONArray()
            if (nid != null) arr.put(nid)
            val body = org.json.JSONObject()
                .put("ids", arr).put("type", 255).put("status", 1).put("all", org.json.JSONObject.NULL)
                .toString()
            com.pan.mobile.net.ApiClient.request("PUT", "https://api.123278.com/api/notice", body, true) {}
        } catch (ig: Throwable) {
        }
        // 用户要求：点击列表项后不要整表重载（会闪一下）——已读状态下次进入时生效
    }

    private fun markAllRead() {
        PanApi.noticeList { list, _ ->
            runOnUiThread {
                val p = getSharedPreferences("pan_notice_read", Context.MODE_PRIVATE).edit()
                list.forEach { o ->
                    val id = pick(o, "id", "Id", "noticeId", "NoticeId")
                    if (id.isNotBlank()) p.putBoolean(id, true)
                }
                p.apply()
                // 抓包：PUT /api/notice {ids:[...],type:255,status:1,all:true}（原版 markAllNoticesRead）
                try {
                    val arr = org.json.JSONArray()
                    list.forEach { o ->
                        val id = pick(o, "id", "Id", "noticeId", "NoticeId").toLongOrNull()
                        if (id != null) arr.put(id)
                    }
                    val body = org.json.JSONObject()
                        .put("ids", arr).put("type", 255).put("status", 1).put("all", true)
                        .toString()
                    com.pan.mobile.net.ApiClient.request("PUT", "https://api.123278.com/api/notice", body, true) {}
                } catch (ig: Throwable) {
                }
                Toast.makeText(this, "已全部标记为已读", Toast.LENGTH_SHORT).show()
                load()
            }
        }
    }

    private fun cardC(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        background = GradientDrawable().apply {
            setColor(0xFFFFFFFF.toInt())
            cornerRadius = dp(16f).toFloat()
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

/**
 * VIP —— 对应原版 #page-vip / renderVipPage（展示会员状态与权益）
 */
class VipActivity : PageActivity() {

    override fun title(): String = "会员中心"

    override fun buildContent(container: LinearLayout) {
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16f), dp(24f), dp(16f), dp(24f))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
            ).apply { cornerRadius = dp(16f).toFloat() }
        }
        head.addView(TextView(this).apply {
            text = Session.user.ifEmpty { "未登录" }
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        head.addView(TextView(this).apply {
            text = "VIP 会员"
            setTextColor(0xFFEAF0FF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(0, dp(6f), 0, 0)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        container.addView(head, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        val card1 = card()
        card1.addView(row("会员状态", "—", 0, false, null), LinearLayout.LayoutParams(MATCH, WRAP))
        card1.addView(row("会员到期", "—", 0, false, null), LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(card1, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        val card2 = card()
        listOf(
            "大容量存储空间" to "会员专属容量池",
            "极速上传下载" to "不限速通道",
            "在线解压" to "云端直接解压压缩包",
            "回收站保留更久" to "误删文件更安全"
        ).forEach { (t, s) ->
            card2.addView(row(t, s, 0, false, null), LinearLayout.LayoutParams(MATCH, WRAP))
        }
        container.addView(card2, LinearLayout.LayoutParams(MATCH, WRAP))
    }
}

/**
 * 个人信息 —— 对应原版 #page-profile-info / renderProfile / doChangeNick
 *   POST https://api.123278.com/b/api/user/modify_info
 */
class ProfileActivity : PageActivity() {

    override fun title(): String = "个人信息"

    private lateinit var nickValue: TextView
    private lateinit var uidValue: TextView
    private lateinit var phoneValue: TextView
    private lateinit var mailValue: TextView
    private lateinit var realValue: TextView

    override fun buildContent(container: LinearLayout) {
        val card1 = card()
        val valueStyle: TextView.() -> Unit = {
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            text = "—"
        }
        nickValue = TextView(this).apply(valueStyle)
        uidValue = TextView(this).apply(valueStyle).apply { text = "—" }
        phoneValue = TextView(this).apply(valueStyle)
        mailValue = TextView(this).apply(valueStyle)
        realValue = TextView(this).apply(valueStyle)
        card1.addView(row("账号", Session.user, 0, false, null), LinearLayout.LayoutParams(MATCH, WRAP))
        val uidRow = row("用户ID", "—", 0, true) { copyUid() }.also { r ->
            (r.getChildAt(1) as? LinearLayout)?.also { right ->
                right.removeAllViews()
                right.addView(uidValue, LinearLayout.LayoutParams(WRAP, WRAP))
                right.addView(TextView(this).apply {
                    text = "复制"
                    setTextColor(0xFF2B6DE8.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(8f) })
            }
        }
        card1.addView(uidRow, LinearLayout.LayoutParams(MATCH, WRAP))
        card1.addView(row("账号昵称", null, 0, false) { changeNick() }.also { r ->
            (r.getChildAt(1) as? LinearLayout)?.also { right ->
                right.removeAllViews()
                right.addView(nickValue, LinearLayout.LayoutParams(WRAP, WRAP))
                right.addView(TextView(this).apply {
                    text = "›"
                    setTextColor(0xFFC3C8D1.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * d)
                }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(8f) })
            }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        card1.addView(valueRow("手机号", phoneValue) { changePhone() }, LinearLayout.LayoutParams(MATCH, WRAP))
        card1.addView(valueRow("邮箱", mailValue) { changeMail() }, LinearLayout.LayoutParams(MATCH, WRAP))
        card1.addView(valueRow("实名认证", realValue) {
            val t = realValue.text?.toString() ?: ""
            Toast.makeText(this, if (t == "已认证") "已完成实名认证" else "实名认证需在官方123云盘App内完成", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        card1.addView(row("设置密码", "修改", 0, true) { changePwd() }, LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(card1, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        PanApi.userInfo { data ->
            if (isFinishing) return@userInfo
            val nick = data?.optString("Nickname", "") ?: ""
            val uid = data?.optString("UID", data?.optString("Uid", data?.optString("id", "") ?: "") ?: "") ?: ""
            val phone = data?.optString("Passport", data?.optString("passport", "") ?: "") ?: ""
            val mail = data?.optString("Mail", data?.optString("mail", "") ?: "") ?: ""
            val real = data?.optBoolean("IsAuthentication", data?.optBoolean("isAuthentication", false) ?: false) ?: false
            nickValue.text = nick.ifEmpty { "未设置" }
            uidValue.text = uid.ifEmpty { "—" }
            phoneValue.text = phone.ifEmpty { "—" }
            mailValue.text = mail.ifEmpty { "—" }
            realValue.text = if (real) "已认证" else "未认证"
        }
    }

    /** 值行（右侧值 + ›），可点 */
    private fun valueRow(label: String, value: TextView, onClick: () -> Unit): LinearLayout =
        row(label, null, 0, false, onClick).also { r ->
            (r.getChildAt(1) as? LinearLayout)?.also { right ->
                right.removeAllViews()
                right.addView(value, LinearLayout.LayoutParams(WRAP, WRAP))
                right.addView(TextView(this).apply {
                    text = "›"
                    setTextColor(0xFFC3C8D1.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * d)
                }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(8f) })
            }
        }

    /** 更换手机号（原版 page-phone / doPhoneGetCode / doPhoneSave） */
    private fun changePhone() {
        startActivity(Intent(this, ChangePhoneActivity::class.java))
    }

    /** 更换邮箱（原版 page-email / doEmailGetCode / doEmailSave） */
    private fun changeMail() {
        val cur = mailValue.text?.toString() ?: ""
        Dialogs.confirm(this, "更换绑定的邮箱 · 当前绑定：" + cur) {
            startActivity(Intent(this, ChangeMailActivity::class.java))
        }
    }

    /** 设置密码（原版 page-pwd / doPwdGetCode / doPwdSave） */
    private fun changePwd() {
        startActivity(Intent(this, ChangePwdActivity::class.java))
    }

    private fun copyUid() {
        val v = uidValue.text?.toString() ?: ""
        if (v.isEmpty() || v == "—") {
            Toast.makeText(this, "暂无用户ID", Toast.LENGTH_SHORT).show()
            return
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("uid", v))
        Toast.makeText(this, "已复制 " + v, Toast.LENGTH_SHORT).show()
    }

    private fun changeNick() {
        Dialogs.input(this, "修改昵称", nickValue.text.toString().takeIf { it != "未设置" } ?: "", "请输入新昵称") { v ->
            val body = JSONObject().put("nickname", v)
            PanApi.userModifyInfo(body) { ok, msg ->
                if (isFinishing) return@userModifyInfo
                Toast.makeText(this, if (ok) "昵称已更新" else ("修改失败：" + msg), Toast.LENGTH_SHORT).show()
                if (ok) nickValue.text = v
            }
        }
    }
}

// ====== 多字段表单辅助（个人中心换手机号/换邮箱/改密码用）======
private object MultiForm {
    private fun dp(v: Float) = (v * 2.75f + 0.5f).toInt()
    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    private fun LL(w: Int, h: Int) = LinearLayout.LayoutParams(w, h)
    private fun LL3(w: Int, h: Int, wt: Int) = LinearLayout.LayoutParams(w, h, wt.toFloat())

    fun show(ctx: Activity, title: String, hint1: String, hint2: String, hint3: String?, submit: String,
             onSendCode: ((String) -> Unit)?, onSubmit: (String, String) -> Unit,
             prefill1: String = "") {
        val d = Dialog(ctx)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFFFFFFFF.toInt()); setPadding(dp(20f), dp(24f), dp(20f), dp(20f)) }
        root.addView(TextView(ctx).apply { text = title; setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * ctx.resources.displayMetrics.density); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); setPadding(0, 0, 0, dp(16f)) })
        val e1 = EditText(ctx).apply { hint = hint1; setHintTextColor(0xFF9AA8BB.toInt()); setTextColor(0xFF1A2332.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * ctx.resources.displayMetrics.density); setPadding(dp(14f), 0, dp(14f), 0); background = GradientDrawable().apply { setColor(0xFFF6F8FC.toInt()); cornerRadius = dp(10f).toFloat(); setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt()) } }
        if (prefill1.isNotEmpty()) e1.setText(prefill1)
        root.addView(e1, LL(MATCH, dp(46f)).apply { bottomMargin = dp(10f) })
        val row2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val e2 = EditText(ctx).apply { hint = hint2; setHintTextColor(0xFF9AA8BB.toInt()); setTextColor(0xFF1A2332.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * ctx.resources.displayMetrics.density); setPadding(dp(14f), 0, dp(14f), 0); background = GradientDrawable().apply { setColor(0xFFF6F8FC.toInt()); cornerRadius = dp(10f).toFloat(); setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt()) } }
        row2.addView(e2, LL3(0, dp(46f), 1))
        if (onSendCode != null) {
            val send = TextView(ctx).apply { text = "获取验证码"; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * ctx.resources.displayMetrics.density); setTextColor(0xFF2B6DE8.toInt()); setPadding(dp(12f), 0, dp(12f), 0); isClickable = true; setOnClickListener { onSendCode(e1.text.toString().trim()) } }
            row2.addView(send, LL(WRAP, dp(46f)).apply { leftMargin = dp(8f) })
        }
        root.addView(row2, LL(MATCH, WRAP).apply { bottomMargin = dp(12f) })
        val ok = TextView(ctx).apply { text = submit; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * ctx.resources.displayMetrics.density); setTextColor(0xFFFFFFFF.toInt()); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); background = GradientDrawable().apply { setColor(0xFF4F7CFF.toInt()); cornerRadius = dp(10f).toFloat() }; isClickable = true; setOnClickListener { d.dismiss(); onSubmit(e1.text.toString().trim(), e2.text.toString().trim()) } }
        root.addView(ok, LL(MATCH, dp(44f)))
        d.setContentView(root)
        val w = d.window
        w?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000))
        w?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w?.setDimAmount(0f)
        w?.setLayout(MATCH, WRAP)
        w?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        d.show()
        Bars.dialog(d)
    }

    fun showMulti(ctx: Activity, title: String, hints: List<String>, submit: String,
                  onSendCode: ((String) -> Unit)?, onSubmit: (List<String>) -> Unit) {
        val d = Dialog(ctx)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFFFFFFFF.toInt()); setPadding(dp(20f), dp(24f), dp(20f), dp(20f)) }
        root.addView(TextView(ctx).apply { text = title; setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * ctx.resources.displayMetrics.density); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); setPadding(0, 0, 0, dp(16f)) })
        val edits = ArrayList<EditText>()
        hints.forEachIndexed { i, h ->
            val e = EditText(ctx).apply {
                this.hint = h; setHintTextColor(0xFF9AA8BB.toInt()); setTextColor(0xFF1A2332.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * ctx.resources.displayMetrics.density)
                setPadding(dp(14f), 0, dp(14f), 0)
                background = GradientDrawable().apply { setColor(0xFFF6F8FC.toInt()); cornerRadius = dp(10f).toFloat(); setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt()) }
            }
            edits.add(e)
            root.addView(e, LL(MATCH, dp(46f)).apply { bottomMargin = dp(8f) })
            if (i == 0 && onSendCode != null) {
                val s = TextView(ctx).apply { text = "获取验证码"; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * ctx.resources.displayMetrics.density); setTextColor(0xFF2B6DE8.toInt()); setPadding(dp(12f), 0, dp(12f), 0); isClickable = true; setOnClickListener { onSendCode(edits[0].text.toString().trim()) } }
                root.addView(s, LL(MATCH, dp(38f)).apply { bottomMargin = dp(8f) })
            }
        }
        val ok = TextView(ctx).apply { text = submit; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * ctx.resources.displayMetrics.density); setTextColor(0xFFFFFFFF.toInt()); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); background = GradientDrawable().apply { setColor(0xFF4F7CFF.toInt()); cornerRadius = dp(10f).toFloat() }; isClickable = true; setOnClickListener { d.dismiss(); onSubmit(edits.map { it.text.toString().trim() }) } }
        root.addView(ok, LL(MATCH, dp(44f)))
        d.setContentView(root)
        val w = d.window
        w?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000))
        w?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w?.setDimAmount(0f)
        w?.setLayout(MATCH, WRAP)
        w?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        d.show()
        Bars.dialog(d)
    }
}

/**
 * 更换手机号 —— 原版 #page-phone / doPhoneGetCode / doPhoneSave
 * 布局：pc-head + rc-tip + mine-card-box（新手机号 / 新手机验证码 + 获取验证码）+ 确认更换按钮 + msg
 */
class ChangePhoneActivity : PageActivity() {

    override fun title(): String = "更换手机号"

    private lateinit var curTv: TextView
    private lateinit var newEt: EditText
    private lateinit var codeEt: EditText
    private lateinit var msg: TextView
    private lateinit var saveBtn: TextView
    private lateinit var codeSendBtn: TextView

    override fun buildContent(container: LinearLayout) {
        // rc-tip 提示（原版 index.html）
        curTv = TextView(this).apply {
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
        }
        container.addView(curTv, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })
        curTv.text = "当前绑定手机号：${currentPhoneOrUnknown()}。更换后该号码将用于登录与安全验证，请谨慎操作（新手机号需为已注册123云盘的号码）。"

        // mine-card-box 表单
        val card = card().apply { setPadding(dp(16f), 0, dp(16f), 0) }
        newEt = coverInput("请输入新手机号", phone = true)
        codeEt = coverInput("短信验证码", phone = true)
        card.addView(coverRow("新手机号", newEt, null), LinearLayout.LayoutParams(MATCH, WRAP))
        card.addView(coverRow("新手机验证码", codeEt, {
            val ph = newEt.text.toString().trim()
            if (ph.length != 11) { toast("请输入正确的新手机号"); return@coverRow }
            requestSmsCode(this, ph, 4, codeSendBtn, { t -> msg.text = t }) { _, _ -> }
        }, { codeSendBtn = it }), LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        // 确认更换按钮
        saveBtn = primaryButton("确认更换") { doSave() }
        container.addView(saveBtn, LinearLayout.LayoutParams(MATCH, dp(48f)))

        msg = TextView(this).apply {
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
        }
        container.addView(msg, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12f) })
    }

    private fun currentPhoneOrUnknown(): String {
        val u = Session.user
        return if (u.length == 11 && u.startsWith("1") && u.all { it.isDigit() }) u else "未绑定"
    }

    private fun doSave() {
        val ph = newEt.text.toString().trim()
        val code = codeEt.text.toString().trim()
        if (ph.length != 11) { toast("请输入正确的新手机号"); return }
        if (code.isEmpty()) { toast("请输入新手机验证码"); return }
        saveBtn.isEnabled = false; saveBtn.alpha = 0.6f
        PanApi.modifyPassport(ph, code) { ok, m ->
            if (isFinishing) return@modifyPassport
            saveBtn.isEnabled = true; saveBtn.alpha = 1f
            if (ok) {
                toast("手机号码更改成功")
                finish()
            } else {
                toast("更换失败")
                msg.text = "更换失败：" + m
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

/**
 * 更换绑定邮箱 —— 原版 #page-email / doEmailGetCode / doEmailSave
 * 布局：pc-head + 邮箱输入 + 验证码 + 获取验证码 + 保存按钮 + msg
 */
class ChangeMailActivity : PageActivity() {

    override fun title(): String = "更换绑定邮箱"

    private lateinit var mailEt: EditText
    private lateinit var codeEt: EditText
    private lateinit var msg: TextView
    private lateinit var saveBtn: TextView

    override fun buildContent(container: LinearLayout) {
        // 原版 #page-email：全宽白底输入框（不是 mine-row 右对齐透明输入框）
        mailEt = mailInput("请输入邮箱")
        container.addView(mailEt, LinearLayout.LayoutParams(MATCH, dp(50f)).apply { bottomMargin = dp(12f) })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        codeEt = mailInput("请输入验证码")
        row.addView(codeEt, LinearLayout.LayoutParams(0, dp(50f), 1f))
        row.addView(TextView(this).apply {
            text = "获取验证码"
            gravity = Gravity.CENTER
            setTextColor(0xFF2B6DE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            setPadding(dp(16f), 0, dp(4f), 0)
            isClickable = true
            setOnClickListener { doGetCode() }
        }, LinearLayout.LayoutParams(WRAP, dp(50f)).apply { leftMargin = dp(6f) })
        container.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(16f) })

        saveBtn = primaryButton("保存") { doSave() }
        container.addView(saveBtn, LinearLayout.LayoutParams(MATCH, dp(48f)))

        msg = TextView(this).apply {
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
        }
        container.addView(msg, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12f) })

        PanApi.userInfo { data ->
            if (isFinishing) return@userInfo
            val mail = (data?.optString("Mail", "") ?: "").ifEmpty { data?.optString("mail", "") ?: "" }
            if (mail.isNotEmpty() && (mailEt.text?.isEmpty() ?: true)) mailEt.setText(mail)
        }
    }

    private fun mailInput(hint: String): EditText = EditText(this).apply {
        this.hint = hint
        setHintTextColor(0xFF9AA8BB.toInt())
        setTextColor(0xFF1A2332.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
        setPadding(dp(14f), 0, dp(14f), 0)
        isSingleLine = true
        background = GradientDrawable().apply {
            setColor(0xFFFFFFFF.toInt())
            cornerRadius = dp(12f).toFloat()
            setStroke(Math.max(1, dp(1f)), 0x407F7F7F)
        }
    }

    private fun doGetCode() {
        val mail = mailEt.text.toString().trim()
        if (mail.isEmpty()) { toast("请输入邮箱"); return }
        PanApi.mailCode(mail) { ok, t ->
            if (isFinishing) return@mailCode
            if (ok) {
                toast("验证码已发送")
                msg.text = "验证码已发送至邮箱"
            } else {
                msg.text = t
            }
        }
    }

    private fun doSave() {
        val mail = mailEt.text.toString().trim()
        val code = codeEt.text.toString().trim()
        if (mail.isEmpty() || code.isEmpty()) { toast("请填写邮箱和验证码"); return }
        saveBtn.isEnabled = false; saveBtn.alpha = 0.6f
        PanApi.optionMail(mail, code) { ok, m ->
            if (isFinishing) return@optionMail
            saveBtn.isEnabled = true; saveBtn.alpha = 1f
            if (ok) {
                toast("邮箱操作成功")
                finish()
            } else {
                toast("操作失败")
                msg.text = m
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

/**
 * 设置密码 —— 原版 #page-pwd / doPwdGetCode / doPwdSave（官方 forget_pwd 协议）
 * 布局：pc-head + rc-tip + mine-card-box（手机号/短信验证码+获取验证码/新密码/确认密码）+ 确认设置按钮 + msg
 */
class ChangePwdActivity : PageActivity() {

    override fun title(): String = "设置密码"

    private lateinit var phoneEt: EditText
    private lateinit var codeEt: EditText
    private lateinit var p1Et: EditText
    private lateinit var p2Et: EditText
    private lateinit var msg: TextView
    private lateinit var saveBtn: TextView
    private lateinit var codeSendBtn: TextView

    override fun buildContent(container: LinearLayout) {
        container.addView(TextView(this).apply {
            text = "设置密码后，可使用手机号+密码登录。若该账号暂无密码，请先通过短信验证码验证身份。"
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        val card = card().apply { setPadding(dp(16f), 0, dp(16f), 0) }
        phoneEt = coverInput("请输入手机号", phone = true).apply {
            val u = Session.user
            if (u.length == 11 && u.startsWith("1") && u.all { it.isDigit() }) setText(u)
        }
        codeEt = coverInput("短信验证码", phone = true)
        p1Et = coverInput("请输入新密码", pwd = true)
        p2Et = coverInput("请再次输入新密码", pwd = true)
        card.addView(coverRow("手机号", phoneEt, null), LinearLayout.LayoutParams(MATCH, WRAP))
        card.addView(coverRow("短信验证码", codeEt, {
            val ph = phoneEt.text.toString().trim()
            if (ph.length != 11) { toast("请输入正确的11位手机号"); return@coverRow }
            requestPwdVcode(this, ph, codeSendBtn, { t -> msg.text = t }) { _, _ -> }
        }, { codeSendBtn = it }), LinearLayout.LayoutParams(MATCH, WRAP))
        card.addView(coverRow("新密码", p1Et, null), LinearLayout.LayoutParams(MATCH, WRAP))
        card.addView(coverRow("确认密码", p2Et, null), LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        saveBtn = primaryButton("确认设置") { doSave() }
        container.addView(saveBtn, LinearLayout.LayoutParams(MATCH, dp(48f)))

        msg = TextView(this).apply {
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
        }
        container.addView(msg, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12f) })
    }

    private fun doSave() {
        val ph = phoneEt.text.toString().trim()
        val code = codeEt.text.toString().trim()
        val p1 = p1Et.text.toString()
        val p2 = p2Et.text.toString()
        when {
            ph.length != 11 -> toast("请输入正确的手机号")
            !Regex("^\\d{6}$").matches(code) -> toast("请输入6位短信验证码")
            p1.length < 6 -> toast("新密码至少 6 位")
            p1 != p2 -> toast("两次输入的密码不一致")
            else -> {
                saveBtn.isEnabled = false; saveBtn.alpha = 0.6f
                PanApi.forgetPwd(ph, code, p1, p2) { ok, m ->
                    if (isFinishing) return@forgetPwd
                    saveBtn.isEnabled = true; saveBtn.alpha = 1f
                    if (ok) {
                        toast("密码设置成功")
                        msg.text = "密码设置成功"
                        msg.postDelayed({ if (!isFinishing) finish() }, 800)
                    } else {
                        toast("设置失败")
                        msg.text = "设置失败：" + m
                    }
                }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
