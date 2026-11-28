package com.pan.mobile.ui

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.R
import com.pan.mobile.net.PanApi
import com.pan.mobile.net.Session

/** 设备类型 → 内置图标（111图/设备管理和登录记录图标，直接应用 webp） */
fun devIconRes(raw: String): Int {
    val s = raw.lowercase()
    return when {
        s.contains("chrome") -> R.drawable.dev_chrome
        s.contains("edge") -> R.drawable.dev_edge
        s.contains("firefox") -> R.drawable.dev_firefox
        s.contains("safari") -> R.drawable.dev_safari
        s.contains("web") || s.contains("browser") || s.contains("h5") ||
            s.contains("html") || s.contains("网页") || s.contains("浏览器") ||
            s.contains("小程序") || s.contains("mini") -> R.drawable.dev_chrome
        s.contains("windows") || s.contains("pc") || s.contains("desktop") ||
            s.contains("computer") || s.contains("macos") || s.contains("mac os") ||
            s.contains("linux") || s.contains("win") || s.contains("电脑") ||
            s.contains("桌面") -> R.drawable.dev_windows
        s.contains("ios") || s.contains("iphone") || s.contains("ipad") -> R.drawable.dev_ios
        s.contains("ohos") || s.contains("harmony") || s.contains("鸿蒙") -> R.drawable.dev_ohos
        s.contains("android") || s.contains("phone") || s.contains("mobile") ||
            s.contains("手机") || s.contains("平板") -> R.drawable.dev_android
        else -> R.drawable.dev_unknown
    }
}

/**
 * 设备身份验证弹窗 —— 1:1 对应原版 #dv-modal / openVerifyModal / doDvGetCode / doDvConfirm：
 *   标题固定「安全验证」；tip / 确认按钮文案按 mode 切换；
 *   发码：阿里云无痕验证 → get_vCodeV2（operation：退出设备 6 / 绑定主设备 12），成功后 60s 倒计时；
 *   确认：绑定主设备 PUT /b/api/device/set {vCode}；退出设备 POST kick_device {del_derive,v_code,passport}。
 */
object DeviceVerifyDialog {

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun show(activity: Activity, mode: String, key: String, onDone: (() -> Unit)? = null) {
        val master = mode == "master"
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * d + 0.5f).toInt()

        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.setCancelable(true)

        val root = FrameLayout(activity)
        root.addView(View(activity).apply {
            setBackgroundColor(Bars.MASK)
            setOnClickListener { dlg.dismiss() }
        }, FrameLayout.LayoutParams(MATCH, MATCH))

        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(20f).toFloat()
            }
            setPadding(dp(22f), dp(24f), dp(22f), dp(20f))
            isClickable = true
        }
        panel.addView(TextView(activity).apply {
            text = "安全验证"
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(16f) })

        val tip = TextView(activity).apply {
            text = if (master) "绑定主设备需验证身份，请获取短信验证码后确认"
            else "为保证为本人操作，请验证身份信息后再试"
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(5f).toFloat(), 1f)
        }
        panel.addView(tip, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14f) })

        panel.addView(TextView(activity).apply {
            text = "手机号"
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(5f) })
        val phoneEt = EditText(activity).apply {
            setHint("请输入手机号")
            setHintTextColor(0xFF9AA8BB.toInt())
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            setPadding(dp(12f), 0, dp(12f), 0)
            background = GradientDrawable().apply {
                setColor(0xFFF6F8FC.toInt())
                cornerRadius = dp(10f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            if (Session.user.length == 11 && Session.user.startsWith("1")) setText(Session.user)
        }
        panel.addView(phoneEt, LinearLayout.LayoutParams(MATCH, dp(46f)).apply { bottomMargin = dp(10f) })

        panel.addView(TextView(activity).apply {
            text = "验证码"
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(5f) })
        val codeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val codeEt = EditText(activity).apply {
            setHint("短信验证码")
            setHintTextColor(0xFF9AA8BB.toInt())
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            setPadding(dp(12f), 0, dp(12f), 0)
            background = GradientDrawable().apply {
                setColor(0xFFF6F8FC.toInt())
                cornerRadius = dp(10f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
        }
        codeRow.addView(codeEt, LinearLayout.LayoutParams(0, dp(46f), 1f))
        val msg = TextView(activity).apply {
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(5f).toFloat(), 1f)
        }
        val sendBtn = TextView(activity).apply {
            text = "获取验证码"
            gravity = Gravity.CENTER
            setTextColor(0xFF2B6DE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(12f), 0, dp(12f), 0)
            isClickable = true
        }
        sendBtn.setOnClickListener {
            val ph = phoneEt.text.toString().trim()
            if (!Regex("^1\\d{10}$").matches(ph)) {
                msg.text = "请输入正确的11位手机号"
                return@setOnClickListener
            }
            if (!sendBtn.isEnabled) return@setOnClickListener
            requestSmsCode(activity, ph, if (master) 12 else 6, sendBtn, { t -> msg.text = t }) { _, _ -> }
        }
        codeRow.addView(sendBtn, LinearLayout.LayoutParams(WRAP, dp(46f)).apply { leftMargin = dp(8f) })
        panel.addView(codeRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10f) })
        panel.addView(msg, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14f) })

        val btns = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(TextView(activity).apply {
            text = "取消"
            gravity = Gravity.CENTER
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            background = GradientDrawable().apply {
                setColor(0x00000000)
                cornerRadius = dp(10f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
            isClickable = true
            setOnClickListener { dlg.dismiss() }
        }, LinearLayout.LayoutParams(0, dp(44f), 1f))
        btns.addView(TextView(activity).apply {
            text = if (master) "确认绑定" else "确认退出"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
            ).apply { cornerRadius = dp(10f).toFloat() }
            isClickable = true
            setOnClickListener {
                val ph = phoneEt.text.toString().trim()
                val code = codeEt.text.toString().trim()
                when {
                    !Regex("^1\\d{10}$").matches(ph) -> msg.text = "请输入正确的手机号"
                    !Regex("^\\d{4,6}$").matches(code) -> msg.text = "请输入验证码"
                    master -> {
                        PanApi.deviceSetMaster(code) { ok, m ->
                            if (ok) {
                                Toast.makeText(activity, "绑定成功：本机已设为主设备", Toast.LENGTH_SHORT).show()
                                activity.getSharedPreferences("pan_maindev_bind", 0)
                                    .edit().putBoolean("bound", true).apply()
                                dlg.dismiss()
                                onDone?.invoke()
                            } else {
                                msg.text = "绑定失败：" + m.take(70)
                            }
                        }
                    }
                    else -> {
                        if (key.isEmpty()) {
                            msg.text = "设备信息缺失，请重新进入设备管理"
                            return@setOnClickListener
                        }
                        PanApi.deviceKickVerify(key, code, ph) { ok, m ->
                            if (ok) {
                                Toast.makeText(activity, "该设备已退出登录", Toast.LENGTH_SHORT).show()
                                dlg.dismiss()
                                onDone?.invoke()
                            } else {
                                msg.text = "下线失败：" + m.take(70)
                            }
                        }
                    }
                }
            }
        }, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { leftMargin = dp(12f) })
        panel.addView(btns, LinearLayout.LayoutParams(MATCH, WRAP))

        root.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP).apply {
            gravity = Gravity.CENTER
            leftMargin = dp(28f)
            rightMargin = dp(28f)
        })
        dlg.setContentView(root)
        val w = dlg.window
        w?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000))
        w?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w?.setDimAmount(0f)
        w?.setLayout(MATCH, MATCH)
        w?.setGravity(Gravity.CENTER)
        dlg.show()
        Bars.dialog(dlg)

        // 原版 fillPhoneFromServer：手机号为空时异步补全（不覆盖用户输入）
        if (phoneEt.text.isEmpty()) {
            PanApi.userInfo { data ->
                if (dlg.isShowing && phoneEt.text.isEmpty()) {
                    val pp = data?.optString("Passport", data?.optString("passport", "") ?: "") ?: ""
                    if (pp.isNotEmpty()) phoneEt.setText(pp)
                }
            }
        }
    }
}

/**
 * 绑定主设备 —— 对应原版 #page-main-device / openMainDevicePage / doBindMainDevice。
 * 独立二级页：居中手机图标 + 状态文案 + 两条说明 + 底部「绑定本机为主设备」按钮。
 */
class MainDeviceActivity : PageActivity() {

    override fun title(): String = "绑定主设备"

    private lateinit var stateTv: TextView
    private lateinit var bindBtn: TextView

    override fun buildContent(container: LinearLayout) {
        (container.parent as? android.widget.ScrollView)?.isFillViewport = true
        container.layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)

        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24f), dp(50f), dp(24f), dp(20f))
        }
        center.addView(ImageView(this).apply {
            setImageResource(R.drawable.dev_android)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(64f), dp(64f)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        stateTv = TextView(this).apply {
            text = "暂未绑定主设备"
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 19f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        center.addView(stateTv, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(22f) })
        center.addView(TextView(this).apply {
            text = "绑定主设备后，当同时登录设备数超过限制时，主设备不会被强制下线"
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(7f).toFloat(), 1f)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(22f) })
        center.addView(TextView(this).apply {
            text = "主设备仅支持绑定APP端设备"
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(7f).toFloat(), 1f)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12f) })
        container.addView(center, LinearLayout.LayoutParams(MATCH, 0, 1f))

        bindBtn = TextView(this).apply {
            text = "绑定本机为主设备"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
            ).apply { cornerRadius = dp(12f).toFloat() }
            isClickable = true
            setOnClickListener {
                DeviceVerifyDialog.show(this@MainDeviceActivity, "master", "") {
                    stateTv.text = "已绑定主设备：本机"
                    bindBtn.visibility = View.GONE
                }
            }
        }
        container.addView(bindBtn, LinearLayout.LayoutParams(MATCH, dp(48f)).apply { bottomMargin = dp(8f) })

        refreshState()
    }

    private fun refreshState() {
        val local = getSharedPreferences("pan_maindev_bind", 0).getBoolean("bound", false)
        stateTv.text = if (local) "已绑定主设备：本机" else "暂未绑定主设备"
        bindBtn.visibility = if (local) View.GONE else View.VISIBLE
        PanApi.deviceMaster { name, isCur ->
            if (isFinishing) return@deviceMaster
            if (!name.isNullOrEmpty()) {
                stateTv.text = "已绑定主设备：" + name + (if (isCur) "（本机）" else "（非本机）")
                bindBtn.visibility = View.GONE
            } else if (!local) {
                stateTv.text = "暂未绑定主设备"
                bindBtn.visibility = View.VISIBLE
            }
        }
    }
}

/**
 * 设备管理 —— 对应原版 #page-device / loadDevices / kickDevice。
 * 主设备行固定「主设备 / 去绑定 ›」→ 打开绑定主设备页（原版 openMainDevicePage）。
 */
class DeviceActivity : PageActivity() {

    override fun title(): String = "设备管理"

    private lateinit var box: LinearLayout
    private lateinit var mainValue: TextView

    override fun buildContent(container: LinearLayout) {
        headerRight.addView(TextView(this).apply {
            text = "刷新"
            setTextColor(0xFF2B6DE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            isClickable = true
            setOnClickListener { load() }
        }, LinearLayout.LayoutParams(WRAP, WRAP))

        container.addView(TextView(this).apply {
            text = "尊敬的会员，目前您的会员权益支持您同时在线10台登录设备"
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
            setPadding(0, 0, 0, dp(12f))
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        // 主设备行（原版 .mine-card-box > #device-main-bind，padding 15 16）
        val mainCard = card()
        val mainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(15f), dp(20f), dp(15f))
            isClickable = true
            setOnClickListener {
                startActivity(Intent(this@DeviceActivity, MainDeviceActivity::class.java))
            }
        }
        mainRow.addView(TextView(this).apply {
            text = "主设备"
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        mainValue = TextView(this).apply {
            text = "去绑定 ›"
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
        }
        mainRow.addView(mainValue, LinearLayout.LayoutParams(WRAP, WRAP))
        mainCard.addView(mainRow, LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(mainCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        refreshMainState()
        load()
    }

    /** 主设备行：已绑定 → 「查看 ›」；未绑定 → 「去绑定 ›」（用户要求） */
    private fun refreshMainState() {
        val local = getSharedPreferences("pan_maindev_bind", 0).getBoolean("bound", false)
        mainValue.text = if (local) "查看 ›" else "去绑定 ›"
        PanApi.deviceMaster { name, _ ->
            if (isFinishing) return@deviceMaster
            if (!name.isNullOrEmpty()) mainValue.text = "查看 ›"
        }
    }

    private fun load() {
        box.removeAllViews()
        PanApi.deviceList { list, err ->
            if (isFinishing) return@deviceList
            box.removeAllViews()
            if (list.isEmpty()) {
                box.addView(emptyView(err ?: "暂无设备"), LinearLayout.LayoutParams(MATCH, WRAP))
                return@deviceList
            }
            list.forEach { o ->
                val name = pick(o, "device_name", "deviceName", "devicename", "name")
                val dtype = pick(o, "device_type", "deviceType", "plat_form")
                val ltype = pick(o, "login_type", "loginType")
                val time = pick(o, "last_login_time", "lastLoginTime", "loginTime")
                val ip = pick(o, "ip", "IP").ifEmpty { "-" }
                val addr = pick(o, "login_address", "loginAddress").ifEmpty { "-" }
                val id = pick(o, "key", "Key", "deviceKey", "id")
                val curRaw = o.opt("cur_device")
                val cur = when {
                    curRaw == null -> o.optBoolean("isCurrent", o.optBoolean("CurDevice", false))
                    curRaw is Boolean -> curRaw
                    else -> {
                        val s = curRaw.toString()
                        s == "1" || s.equals("true", true)
                    }
                }
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                    background = GradientDrawable().apply {
                        setColor(0xFFFFFFFF.toInt())
                        cornerRadius = dp(16f).toFloat()
                    }
                }
                val top = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                // 图标：内置 drawable（原版 LI_ICON_* 线框图标）
                val iconWrap = FrameLayout(this).apply {
                    background = GradientDrawable().apply {
                        setColor(0x1A7F7F7F.toInt())
                        cornerRadius = dp(10f).toFloat()
                    }
                }
                iconWrap.addView(ImageView(this).apply {
                    setImageResource(devIconRes(dtype + " " + ltype))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
                top.addView(iconWrap, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { rightMargin = dp(10f) })
                val nameCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                nameCol.addView(TextView(this).apply {
                    text = name.ifEmpty { "未知设备" }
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
                if (dtype.isNotEmpty()) tags.addView(tagPill(dtype), LinearLayout.LayoutParams(WRAP, WRAP))
                if (ltype.isNotEmpty()) tags.addView(tagPill(ltype), LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(6f) })
                nameCol.addView(tags, LinearLayout.LayoutParams(MATCH, WRAP))
                top.addView(nameCol, LinearLayout.LayoutParams(0, WRAP, 1f))
                if (cur) {
                    top.addView(TextView(this).apply {
                        text = "当前设备"
                        setTextColor(0xFF9AA8BB.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                        setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
                        background = GradientDrawable().apply {
                            setColor(0x1F7F7F7F.toInt())
                            cornerRadius = dp(8f).toFloat()
                        }
                    }, LinearLayout.LayoutParams(WRAP, WRAP))
                } else if (id.isNotEmpty()) {
                    top.addView(TextView(this).apply {
                        text = "退出登录"
                        setTextColor(0xFF2B6DE8.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                        setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
                        background = GradientDrawable().apply {
                            setColor(0xFFEAF1FF.toInt())
                            cornerRadius = dp(8f).toFloat()
                        }
                        isClickable = true
                        setOnClickListener { kick(id) }
                    }, LinearLayout.LayoutParams(WRAP, WRAP))
                }
                card.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

                card.addView(View(this).apply { setBackgroundColor(0x26B3B9C4) },
                    LinearLayout.LayoutParams(MATCH, Math.max(1, dp(1f))).apply {
                        topMargin = dp(10f); bottomMargin = dp(8f)
                    })

                card.addView(deviceMetaRow("最后登录时间", fmtTime(time)), LinearLayout.LayoutParams(MATCH, WRAP))
                card.addView(deviceMetaRow("登录IP", ip), LinearLayout.LayoutParams(MATCH, WRAP))
                card.addView(deviceMetaRow("登录地址", addr), LinearLayout.LayoutParams(MATCH, WRAP))
                // 间距：必须放在 addView 的 LayoutParams 上（原实现被覆盖导致挤在一起）
                box.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })
            }
        }
    }

    private fun tagPill(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(0xFF9AA8BB.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)
        setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
        background = GradientDrawable().apply {
            setColor(0x1F7F7F7F.toInt())
            cornerRadius = dp(6f).toFloat()
        }
    }

    private fun deviceMetaRow(k: String, v: String): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r.addView(TextView(this).apply {
            text = k
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
        }, LinearLayout.LayoutParams(dp(90f), WRAP).apply { topMargin = dp(4f); bottomMargin = dp(4f) })
        r.addView(TextView(this).apply {
            text = v.ifEmpty { "-" }
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { topMargin = dp(4f); bottomMargin = dp(4f) })
        return r
    }

    private fun fmtTime(t: String): String {
        if (t.isEmpty()) return ""
        var s = t.replace("T", " ").trim()
        if (s.length >= 19) s = s.take(19)
        return s
    }

    private fun kick(deviceId: String) {
        Dialogs.confirm(this, "是否确认退出登录该设备？", danger = true, okText = "退出") {
            // 原版 kickDevice 第一步：免验证码 POST kick_device {del_derive}
            PanApi.deviceKick(deviceId) { ok, msg ->
                if (isFinishing) return@deviceKick
                if (ok) {
                    Toast.makeText(this, "该设备已退出登录", Toast.LENGTH_SHORT).show()
                    load()
                } else if (Regex("验证码|验证|vcode", RegexOption.IGNORE_CASE).containsMatchIn(msg)) {
                    // 服务端要求验证 → 弹安全验证（原版 openVerifyModal('kick', k)）
                    DeviceVerifyDialog.show(this, "kick", deviceId) { load() }
                } else {
                    Toast.makeText(this, "下线失败：" + msg.take(70), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun pick(o: org.json.JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.optString(k, "")
            if (v.isNotEmpty()) return v
        }
        return ""
    }
}
