# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
P = os.path.join(ROOT, "app/src/main/java/com/pan/mobile/ui/DevicePages.kt")

s = io.open(P, "r", encoding="utf-8").read()
old = '''        val sendBtn = TextView(activity).apply {
            text = "获取验证码"
            gravity = Gravity.CENTER
            setTextColor(0xFF2B6DE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(12f), 0, dp(12f), 0)
            isClickable = true
            setOnClickListener {
                val ph = phoneEt.text.toString().trim()
                if (!Regex("^1\\\\d{10}$").matches(ph)) {
                    msg.text = "请输入正确的11位手机号"
                    return@setOnClickListener
                }
                if (!sendBtn.isEnabled) return@setOnClickListener
                requestSmsCode(activity, ph, if (master) 12 else 6, sendBtn, { t -> msg.text = t }) { _, _ -> }
            }
        }'''
new = '''        val sendBtn = TextView(activity).apply {
            text = "获取验证码"
            gravity = Gravity.CENTER
            setTextColor(0xFF2B6DE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(12f), 0, dp(12f), 0)
            isClickable = true
        }
        sendBtn.setOnClickListener {
            val ph = phoneEt.text.toString().trim()
            if (!Regex("^1\\\\d{10}$").matches(ph)) {
                msg.text = "请输入正确的11位手机号"
                return@setOnClickListener
            }
            if (!sendBtn.isEnabled) return@setOnClickListener
            requestSmsCode(activity, ph, if (master) 12 else 6, sendBtn, { t -> msg.text = t }) { _, _ -> }
        }'''
if s.count(old) != 1:
    print("[FAIL] found %d" % s.count(old))
    sys.exit(1)
io.open(P, "w", encoding="utf-8", newline="").write(s.replace(old, new))
print("[OK] DevicePages.kt sendBtn fixed")
