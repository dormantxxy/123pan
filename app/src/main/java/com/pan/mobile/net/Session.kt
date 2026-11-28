package com.pan.mobile.net

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import java.util.UUID

/**
 * 会话 + 设备身份。
 *
 * 移植自旧版 WebView 工程 `MainActivity.java`：
 *   PREF="pan_prefs"、KEY_TOKEN/KEY_USER/KEY_PASS/KEY_DEVICE、loginuuid
 *   NativeBridge.saveSession / loadToken / clearSession
 *   deviceMarketName()：读隐藏系统属性 ro.product.*.marketname
 */
object Session {

    private const val PREF = "pan_prefs"
    private const val KEY_TOKEN = "token"
    private const val KEY_USER = "user"
    private const val KEY_PASS = "pass"
    private const val KEY_DEVICE = "deviceType"
    private const val KEY_LOGIN_UUID = "loginuuid"
    private const val KEY_DL_SUBDIR = "download_sub_dir"
    private const val KEY_PENDING_LINK = "pending_link"

    const val DEFAULT_DOWNLOAD_SUBDIR = "123\u7f51\u76d8"

    @Volatile private var sp: SharedPreferences? = null

    fun init(ctx: Context) {
        if (sp != null) return
        synchronized(this) {
            if (sp != null) return
            val p = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            sp = p
            if (p.getString(KEY_LOGIN_UUID, null).isNullOrEmpty()) {
                p.edit().putString(KEY_LOGIN_UUID, UUID.randomUUID().toString().replace("-", "")).apply()
            }
        }
    }

    private fun p(): SharedPreferences =
        sp ?: throw IllegalStateException("Session.init(context) \u5c1a\u672a\u8c03\u7528")

    var token: String
        get() = p().getString(KEY_TOKEN, "") ?: ""
        set(v) = p().edit().putString(KEY_TOKEN, v).apply()

    var user: String
        get() = p().getString(KEY_USER, "") ?: ""
        set(v) = p().edit().putString(KEY_USER, v).apply()

    var pass: String
        get() = p().getString(KEY_PASS, "") ?: ""
        set(v) = p().edit().putString(KEY_PASS, v).apply()

    var deviceType: String
        get() = p().getString(KEY_DEVICE, Build.MODEL) ?: Build.MODEL
        set(v) = p().edit().putString(KEY_DEVICE, v).apply()

    val loginuuid: String
        get() = p().getString(KEY_LOGIN_UUID, "") ?: ""

    var downloadSubDir: String
        get() = p().getString(KEY_DL_SUBDIR, DEFAULT_DOWNLOAD_SUBDIR) ?: DEFAULT_DOWNLOAD_SUBDIR
        set(v) = p().edit().putString(KEY_DL_SUBDIR, v).apply()

    /** 冷启动未登录时暂存的外部分享链接，登录后由 MainActivity 消费 */
    var pendingLink: String
        get() = p().getString(KEY_PENDING_LINK, "") ?: ""
        set(v) = p().edit().putString(KEY_PENDING_LINK, v ?: "").apply()

    val isLoggedIn: Boolean get() = token.isNotEmpty()

    /** NativeBridge.saveSession */
    fun save(token: String, user: String, pass: String) {
        p().edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_USER, user)
            .putString(KEY_PASS, pass)
            .putString(KEY_LOGIN_UUID, loginuuid)
            .apply()
    }

    /** NativeBridge.clearSession */
    fun clear() {
        p().edit().remove(KEY_TOKEN).remove(KEY_USER).remove(KEY_PASS).apply()
    }

    // ==================== 设备身份 ====================

    val osVersion: String get() = Build.VERSION.RELEASE ?: ""

    /** 读系统属性（隐藏 API，失败返回空串） */
    private fun sysProp(key: String): String = try {
        val c = Class.forName("android.os.SystemProperties")
        val m = c.getMethod("get", String::class.java)
        (m.invoke(null, key) as? String)?.trim() ?: ""
    } catch (t: Throwable) {
        ""
    }

    /** 设备市场名（如 "Xiaomi Civi"）：优先系统市场名属性，缺失时回退 厂商+机型 */
    val deviceName: String by lazy {
        var mn = sysProp("ro.product.marketname")
        if (mn.isEmpty()) mn = sysProp("ro.product.odm.marketname")
        if (mn.isEmpty()) mn = sysProp("ro.product.vendor.marketname")
        if (mn.isEmpty()) mn = sysProp("ro.product.system.marketname")
        if (mn.isNotEmpty()) mn else (Build.MANUFACTURER + " " + Build.MODEL)
    }
}
