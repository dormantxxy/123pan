package com.pan.mobile.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.pan.mobile.LoginActivity
import com.pan.mobile.R
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.Accounts
import com.pan.mobile.net.PanApi
import com.pan.mobile.net.Session
import com.pan.mobile.net.Tasks
import com.pan.mobile.net.UploadManager

/**
 * 我的页 —— 严格照 index.html 的 #view-mine 与 style.css 复刻
 *
 *   #view-mine        padding 12 16 16；bottom = 16+64+28 = 108
 *   .mine-card-box    bg var(--surface)；radius 16；margin 0 0 12；shadow 0 2 8 rgba(0,0,0,.04)
 *   .account-card     padding 14 16（内含 .card-inner-title 16px/500）
 *   .acct-summary     flex；gap 10；padding 12 14；radius 14（--radius-md）；border 1px
 *   .acct-avatar.sm   40×40 圆；bg var(--primary-light)；字色 var(--primary)；16px/600
 *   .acct-user 14px/600  .acct-meta 11px muted  .acct-toggle 28×28 radius8 bg surface-secondary
 *   四宫格             padding 12 6；space-around；图标 30×30；文字 12px muted margin-top 5
 *   .mine-item        padding 14 16；radius 18；border 1px；14px（「添加账号」行）
 *   .mine-row         flex；padding 18 20；15px；左图标 20×20；右值 .mine-val 13px/500
 */
class MineFragment : Fragment() {

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d + 0.5f).toInt()

    private lateinit var accountBox: LinearLayout
    private lateinit var quotaVal: TextView
    private lateinit var cacheVal: TextView
    private lateinit var versionVal: TextView
    private var acctExpand: LinearLayout? = null

    override fun onCreateView(inflater: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        val ctx = requireContext()
        val sv = ScrollView(ctx).apply {
            setBackgroundColor(0xFFF0F2F8.toInt())
            isVerticalScrollBarEnabled = false
            setPadding(dp(16f), dp(12f), dp(16f), dp(108f))
            clipToPadding = false
        }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // ===== 卡片 1：账号管理 =====
        val card1 = cardBox(ctx).apply { setPadding(dp(16f), dp(14f), dp(16f), dp(14f)) }
        card1.addView(TextView(ctx).apply {
            text = "账号管理"
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10f) })

        accountBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        card1.addView(accountBox, LinearLayout.LayoutParams(MATCH, WRAP))

        col.addView(card1, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        // ===== 卡片 2：四宫格 =====
        val card2 = cardBox(ctx).apply { setPadding(0, 0, 0, 0) }
        val grid = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6f), dp(12f), dp(6f), dp(12f))
        }
        grid.addView(gridCell(ctx, R.drawable.ic_mine_share, "我的分享") { open(SharesActivity::class.java) })
        grid.addView(gridCell(ctx, R.drawable.ic_mine_receive, "接收分享") { open(ReceiveActivity::class.java) })
        grid.addView(gridCell(ctx, R.drawable.ic_mine_dlink, "直链解析") { open(DlinkActivity::class.java) })
        grid.addView(gridCell(ctx, R.drawable.ic_mine_recycle, "回收站") { open(RecycleActivity::class.java) })
        card2.addView(grid, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(card2, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        // ===== 卡片 4：存储空间 / 清除缓存 / 应用版本 =====
        val card4 = cardBox(ctx).apply { setPadding(0, 0, 0, 0) }
        quotaVal = valueText(ctx)
        cacheVal = valueText(ctx)
        versionVal = valueText(ctx)
        // 用户要求：存储空间行点击不弹窗
        card4.addView(mineRow(ctx, R.drawable.mine_quota, "存储空间", quotaVal, false, null),
            LinearLayout.LayoutParams(MATCH, WRAP))
        card4.addView(mineRow(ctx, R.drawable.ic_mine_about, "应用版本", versionVal, false, null),
            LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(card4, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        // ===== 卡片 5：退出登录 =====
        val card5 = cardBox(ctx).apply { setPadding(dp(16f), dp(14f), dp(16f), dp(14f)) }
        card5.addView(TextView(ctx).apply {
            text = "退出登录"
            gravity = Gravity.CENTER
            setTextColor(0xFFE5484D.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(0, dp(10f), 0, dp(10f))
            setOnClickListener { confirmLogout() }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(card5, LinearLayout.LayoutParams(MATCH, WRAP))

        sv.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        load()
        return sv
    }

    // ==================== 组件 ====================

    private fun cardBox(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(0xFFFFFFFF.toInt())
            cornerRadius = dp(16f).toFloat()
        }
    }

    private fun valueText(ctx: Context): TextView = TextView(ctx).apply {
        setTextColor(0xFF1A2332.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        text = "-"
    }

    /** .mine-item（白底、radius 18、border 1px、padding 14 16） */
    private fun mineItem(ctx: Context, icon: Int, label: String, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(18f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
            setOnClickListener { onClick() }
        }
        val ic = ImageView(ctx).apply { setImageResource(icon) }
        row.addView(ic, LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { rightMargin = dp(10f) })
        row.addView(TextView(ctx).apply {
            text = label
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(TextView(ctx).apply {
            text = "›"
            setTextColor(0xFFC3C8D1.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * d)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        return row
    }

    /** 四宫格单元：图标 30×30 + 12px muted 文字 */
    private fun gridCell(ctx: Context, icon: Int, label: String, onClick: () -> Unit): LinearLayout {
        val cell = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setOnClickListener { onClick() }
        }
        cell.layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        val ic = ImageView(ctx).apply {
            setImageResource(icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        cell.addView(ic, LinearLayout.LayoutParams(dp(30f), dp(30f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(5f)
        })
        cell.addView(TextView(ctx).apply {
            text = label
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(5f)
        })
        return cell
    }

    /** .mine-row：padding 18 20、15px、左图标 20×20、右值 */
    private fun mineRow(
        ctx: Context,
        icon: Int,
        label: String,
        value: TextView?,
        arrow: Boolean,
        onClick: (() -> Unit)?
    ): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(18f), dp(20f), dp(18f))
            if (onClick != null) setOnClickListener { onClick() }
        }
        val left = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val ic = ImageView(ctx).apply { setImageResource(icon) }
        left.addView(ic, LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { rightMargin = dp(12f) })
        left.addView(TextView(ctx).apply {
            text = label
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        row.addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))

        val right = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (value != null) right.addView(value, LinearLayout.LayoutParams(WRAP, WRAP))
        if (arrow) {
            right.addView(TextView(ctx).apply {
                text = "›"
                setTextColor(0xFFC3C8D1.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(8f) })
        }
        row.addView(right, LinearLayout.LayoutParams(WRAP, WRAP))
        return row
    }

    // ==================== 账号卡（.acct-summary）====================

    private fun renderAccount(user: String, sub: String, vip: Boolean, vipKind: String = "", head: String = "") {
        if (!isAdded) return
        val ctx = requireContext()
        accountBox.removeAllViews()

        // 有/无账号都用同一套 .acct-summary
        val sum = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(14f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
        }
        // 头像 40×40（原版 acctAvatarHtml：有 head 显示图片，否则字母回退）
        val avatarBox = FrameLayout(ctx)
        val letterTv = TextView(ctx).apply {
            val letter = if (user.isEmpty()) "用" else user.substring(0, 1).uppercase()
            text = letter
            gravity = Gravity.CENTER
            setTextColor(0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFE8EEFF.toInt())
            }
        }
        avatarBox.addView(letterTv, FrameLayout.LayoutParams(dp(40f), dp(40f)))
        if (head.isNotEmpty()) {
            val img = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setOval(0, 0, view.width, view.height)
                    }
                }
            }
            avatarBox.addView(img, FrameLayout.LayoutParams(dp(40f), dp(40f)))
            ThumbCache.loadUrl(ctx, head) { bmp ->
                if (bmp != null && isAdded) img.setImageBitmap(bmp)
            }
        }
        // 点击头像 → 个人信息（原版 data-profile → openProfile）
        avatarBox.isClickable = true
        avatarBox.setOnClickListener { showProfileDialog() }
        sum.addView(avatarBox, LinearLayout.LayoutParams(dp(40f), dp(40f)).apply {
            rightMargin = dp(10f)
        })

        val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val nameRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nameRow.addView(TextView(ctx).apply {
            text = if (user.isEmpty()) "未登录账号" else user
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        // VIP 标志（111图/vip：蓝=VIP / 金=年费SVIP / 灰=普通用户）
        val vipRes = when {
            !vip -> R.drawable.vip_gray
            vipKind == "svip" -> R.drawable.vip_gold
            else -> R.drawable.vip_blue
        }
        nameRow.addView(ImageView(ctx).apply {
            setImageResource(vipRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }, LinearLayout.LayoutParams(WRAP, dp(16f)).apply { leftMargin = dp(8f) })
        info.addView(nameRow, LinearLayout.LayoutParams(MATCH, WRAP))
        info.addView(TextView(ctx).apply {
            text = "当前账号"
            setTextColor(0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(2f) })
        sum.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))

        val toggle = TextView(ctx).apply {
            text = "⌄"
            gravity = Gravity.CENTER
            setTextColor(0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            background = GradientDrawable().apply {
                setColor(0xFFF6F8FC.toInt())
                cornerRadius = dp(8f).toFloat()
            }
            setOnClickListener { toggleExpand() }
        }
        sum.addView(toggle, LinearLayout.LayoutParams(dp(28f), dp(28f)))

        accountBox.addView(sum, LinearLayout.LayoutParams(MATCH, WRAP))

        // 账号展开面板（.acct-expand）：多账号切换
        val expand = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        Accounts.list().forEach { a ->
            expand.addView(acctRow(a), LinearLayout.LayoutParams(MATCH, WRAP).apply {
                topMargin = dp(8f)
            })
        }
        // 「添加账号」移入展开列表（原版：「添加账号」在折叠面板末尾）
        expand.addView(mineItem(ctx, R.drawable.ic_user_plus, "添加账号") { addAccount() },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8f) })
        acctExpand = expand
        accountBox.addView(expand, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            topMargin = dp(8f)
        })
    }

    private fun toggleExpand() {
        val ex = acctExpand ?: return
        ex.visibility = if (ex.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun acctRow(a: Accounts.Acct): LinearLayout {
        val ctx = requireContext()
        val cur = a.user == Session.user
        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply {
                setColor(if (cur) 0xFFF6F8FC.toInt() else 0xFFFFFFFF.toInt())
                cornerRadius = dp(14f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
            setOnClickListener {
                if (!cur) {
                    Accounts.switchTo(a.user)
                    Toast.makeText(ctx, "已切换到 " + a.user, Toast.LENGTH_SHORT).show()
                    activity?.recreate()
                }
            }
            setOnLongClickListener {
                removeAccountRow(a)
                true
            }
        }
        val avBox = FrameLayout(ctx)
        avBox.addView(TextView(ctx).apply {
            text = a.user.take(1).uppercase()
            gravity = Gravity.CENTER
            setTextColor(0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFE8EEFF.toInt())
            }
        }, FrameLayout.LayoutParams(dp(34f), dp(34f)))
        if (a.head.isNotEmpty()) {
            val img = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setOval(0, 0, view.width, view.height)
                    }
                }
            }
            avBox.addView(img, FrameLayout.LayoutParams(dp(34f), dp(34f)))
            ThumbCache.loadUrl(ctx, a.head) { bmp -> if (bmp != null && isAdded) img.setImageBitmap(bmp) }
        }
        r.addView(avBox, LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { rightMargin = dp(10f) })
        r.addView(TextView(ctx).apply {
            text = a.user + if (cur) "（当前）" else ""
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (!cur) {
            r.addView(TextView(ctx).apply {
                text = "切换"
                setTextColor(0xFF4F7CFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                isClickable = true
                setOnClickListener {
                    Accounts.switchTo(a.user)
                    activity?.recreate()
                }
            }, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        return r
    }

    private fun removeAccountRow(a: Accounts.Acct) {
        if (!isAdded) return
        Dialogs.confirm(
            requireContext(),
            "移除账号「" + a.user + "」？",
            danger = true,
            okText = "移除"
        ) {
            Accounts.remove(a.user)
            toast("已移除账号 " + a.user)
            activity?.recreate()
        }
    }

    private fun confirmLogout() {
        if (!isAdded) return
        Dialogs.confirm(
            requireContext(),
            "确认退出当前账号「" + Session.user + "」？",
            danger = true,
            okText = "退出"
        ) {
            Session.clear()
            val i = Intent(requireContext(), LoginActivity::class.java)
            i.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(i)
            activity?.finish()
        }
    }

    private fun todo(name: String) {
        if (isAdded) Toast.makeText(requireContext(), name + " 功能开发中", Toast.LENGTH_SHORT).show()
    }

    /**
     * 点头像 → 个人资料弹窗（原版 openProfile + renderProfile：13 行资料）
     */
    private fun showProfileDialog() {
        if (!isAdded) return
        val ctx = requireContext()
        PanApi.userInfo { data ->
            if (!isAdded) return@userInfo
            val uid = data?.optString("UID", data?.optString("Uid", data?.optString("id", "") ?: "") ?: "") ?: ""
            val nick = data?.optString("Nickname", "") ?: ""
            val mail = data?.optString("Mail", "") ?: ""
            val acct = data?.optString("Passport", "") ?: Session.user
            val vip = data?.optBoolean("Vip", data?.optBoolean("vip", false) ?: false) ?: false
            val level = data?.optInt("VipLevel", data?.optInt("vipLevel", 0) ?: 0) ?: 0
            val vipText = if (vip || level > 0) "VIP" + (if (level > 0) level.toString() else "") else "普通用户"
            val expire = data?.optString("VipExpire", "") ?: ""
            val duration = data?.optString("VipExplain", "") ?: ""
            val real = data?.optBoolean("IsAuthentication", data?.optBoolean("isAuthentication", false) ?: false) ?: false
            val wx = data?.optBoolean("BindWechat", data?.optBoolean("bindWechat", false) ?: false) ?: false
            val fileCount = data?.optLong("FileCount", 0L) ?: 0L
            val used = data?.optLong("SpaceUsed", 0L) ?: 0L
            val permanent = data?.optLong("SpacePermanent", 0L) ?: 0L
            val direct = data?.optLong("DirectTraffic", data?.optLong("directTraffic", 0L) ?: 0L) ?: 0L
            val share = data?.optLong("ShareTraffic", data?.optLong("shareTraffic", 0L) ?: 0L) ?: 0L
            val rows = arrayListOf<Pair<String, String>>()
            rows.add("UID" to (uid.ifEmpty { "-" }))
            rows.add("昵称" to (nick.ifEmpty { "-" }))
            rows.add("邮箱" to (mail.ifEmpty { "-" }))
            rows.add("账号" to (acct.ifEmpty { "-" }))
            rows.add("VIP等级" to vipText)
            rows.add("VIP到期" to (expire.ifEmpty { "-" }))
            rows.add("VIP时长" to (duration.ifEmpty { "-" }))
            rows.add("实名认证" to if (real) "已认证" else "未认证")
            rows.add("微信绑定" to if (wx) "已绑定" else "未绑定")
            rows.add("文件总数" to (if (fileCount > 0) "$fileCount 个" else "-"))
            rows.add("已用空间" to if (used > 0) PanFile.fmtSize(used) else "-")
            rows.add("直链流量" to if (direct > 0) PanFile.fmtSize(direct) else "-")
            rows.add("分享流量" to if (share > 0) PanFile.fmtSize(share) else "-")
            Dialogs.detail(ctx, "个人资料", rows)
        }
    }

    /** 添加账号：进入登录页（登录成功后自动入列表，回到此页时不切换当前账号） */
    private fun addAccount() {
        if (!isAdded) return
        val i = android.content.Intent(requireContext(), com.pan.mobile.LoginActivity::class.java)
        i.putExtra(com.pan.mobile.LoginActivity.EXTRA_ADD, true)
        startActivity(i)
    }

    private fun toast(s: String) {
        if (isAdded) Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()
    }

    private fun open(cls: Class<*>) {
        if (isAdded) startActivity(android.content.Intent(requireContext(), cls))
    }

    /** 清除缓存：本地缓存 + 已完成的传输记录（与旧版 clearCache 一致） */
    private fun clearCache() {
        if (!isAdded) return
        val ctx = requireContext()
        var size = 0L
        try {
            val dir = ctx.cacheDir
            dir?.listFiles()?.forEach { size += it.length() }
            dir?.listFiles()?.forEach { runCatching { it.delete() } }
        } catch (t: Throwable) {
            // 忽略
        }
        Tasks.clearFinished()
        UploadManager.clearDone(ctx)
        cacheVal.text = "0 B"
        toast(if (size > 0) "已清除缓存（" + PanFile.fmtSize(size) + "）" else "缓存已清除")
    }

    // ==================== 数据 ====================

    private var loaded = false

    override fun onResume() {
        super.onResume()
        // 添加账号后回来，展开列表要立即显示新账号（不再需要重启）
        if (!::accountBox.isInitialized) return
        Accounts.upsert(Session.user, Session.token, Session.pass)
        val cur = Accounts.list().firstOrNull { it.user == Session.user }
        if (cur != null) renderAccount(Session.user, "当前账号", cur.isVip, cur.vipKind, cur.head)
    }

    private fun load() {
        if (loaded) return
        loaded = true
        Accounts.init(requireContext())
        Accounts.upsert(Session.user, Session.token, Session.pass)
        versionVal.text = appVersionName()
        renderAccount(Session.user, "当前账号", false, "", "")
        PanApi.userInfo { data ->
            if (!isAdded) return@userInfo
            val name = data?.optString("Passport", "") ?: ""
            val nick = data?.optString("Nickname", "") ?: ""
            val spaceUsed = data?.optLong("SpaceUsed", 0L) ?: 0L
            val spaceTotal = data?.optLong("SpacePermanent", 0L) ?: 0L
            val user = when {
                nick.isNotEmpty() -> nick
                name.isNotEmpty() -> name
                else -> Session.user
            }
            // 照原版 fetchUserProfile：headImage 优先
            var head = ""
            for (k in listOf("headImage", "headImg", "HeadImage", "avatar")) {
                val v = data?.optString(k, "") ?: ""
                if (v.isNotEmpty()) { head = v; break }
            }
            if (head.isNotEmpty() && !head.startsWith("http") && head.startsWith("/")) {
                head = "https://www.123pan.com" + head
            }
            val (vip, vipKind) = profileVip(data)
            Accounts.updateProfile(Session.user, head, vip, vipKind)
            renderAccount(user, "当前账号", vip, vipKind, head)
            quotaVal.text = if (spaceTotal > 0) {
                PanFile.fmtSize(spaceUsed) + " / " + PanFile.fmtSize(spaceTotal)
            } else {
                "—"
            }
            cacheVal.text = "0 B"
        }
    }

    /** 照原版 profileVipInfo：会员/非会员 + 会员类型（svip/vip） */
    private fun profileVip(data: org.json.JSONObject?): Pair<Boolean, String> {
        if (data == null) return false to ""
        var isVip = data.optBoolean("isVip", false) || data.optBoolean("IsVip", false)
        val flag = data.optString("isVip", data.optString("IsVip", data.optString("vipFlag", data.optString("VipFlag", ""))))
        if (flag == "1" || flag.equals("true", true)) isVip = true
        var level = data.optInt("vipLevel", -1)
        if (level < 0) level = data.optInt("VipLevel", -1)
        if (level < 0) level = data.optInt("VIPLevel", -1)
        if (level < 0) level = data.optInt("vip_level", -1)
        val vipObj = data.optJSONObject("vip") ?: data.optJSONObject("Vip")
            ?: data.optJSONObject("VIP") ?: data.optJSONObject("vipInfo")
            ?: data.optJSONObject("VipInfo") ?: data.optJSONObject("member")
            ?: data.optJSONObject("memberInfo")
        if (level < 0 && vipObj != null) {
            level = vipObj.optInt("level", -1)
            if (level < 0) level = vipObj.optInt("Level", -1)
            if (level < 0) level = vipObj.optInt("vipLevel", -1)
            if (!isVip) {
                val f = vipObj.optString("isVip", vipObj.optString("IsVip", vipObj.optString("vip", "")))
                isVip = f == "1" || f.equals("true", true)
            }
        }
        if (level > 0) isVip = true
        if (!isVip) return false to ""
        val name = data.optString("vipName", data.optString("VipName", data.optString("vipLevelName", "")))
        val kind = if (name.contains("svip", true) || name.contains("超级", true) || name.contains("年费", true)) "svip" else "vip"
        return true to kind
    }

    private fun appVersionName(): String = try {
        val pi = requireContext().packageManager.getPackageInfo(requireContext().packageName, 0)
        pi.versionName ?: "1.7.0"
    } catch (t: Throwable) {
        "1.7.0"
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
