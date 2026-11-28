package com.pan.mobile.net

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * 多账号列表 —— 对应旧版 addAccount/loadAccounts/saveAccounts/removeAccount/currentAccountUser。
 * 当前账号以 Session（token/user/pass）为准；本模块持久化全量账号列表用于切换/移除。
 * 额外保存 head（头像 URL）、isVip、vipKind，供「我的页」头像/VIP 标志渲染。
 */
object Accounts {

    data class Acct(
        val user: String,
        val token: String,
        val pass: String,
        val head: String = "",
        val isVip: Boolean = false,
        val vipKind: String = ""
    )

    private const val PREF = "pan_accounts"
    private const val KEY = "accounts"

    @Volatile private var sp: SharedPreferences? = null

    fun init(ctx: Context) {
        if (sp == null) sp = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    }

    private fun p(): SharedPreferences = sp ?: throw IllegalStateException("Accounts.init 未调用")

    fun list(): List<Acct> {
        val s = p().getString(KEY, "") ?: ""
        if (s.isEmpty()) return emptyList()
        val arr = try { JSONArray(s) } catch (e: Exception) { return emptyList() }
        val out = ArrayList<Acct>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                Acct(
                    o.optString("user"),
                    o.optString("token"),
                    o.optString("pass"),
                    o.optString("head"),
                    o.optBoolean("isVip"),
                    o.optString("vipKind")
                )
            )
        }
        return out
    }

    private fun save(list: List<Acct>) {
        val arr = JSONArray()
        list.forEach { a ->
            arr.put(
                JSONObject()
                    .put("user", a.user)
                    .put("token", a.token)
                    .put("pass", a.pass)
                    .put("head", a.head)
                    .put("isVip", a.isVip)
                    .put("vipKind", a.vipKind)
            )
        }
        p().edit().putString(KEY, arr.toString()).apply()
    }

    /** 登录/启动时把当前账号纳入列表并更新令牌 */
    fun upsert(user: String, token: String, pass: String = "") {
        if (user.isBlank() || token.isBlank()) return
        val list = list().toMutableList()
        val exist = list.firstOrNull { it.user == user }
        val cur = Acct(
            user, token,
            pass.ifBlank { exist?.pass ?: "" },
            exist?.head ?: "",
            exist?.isVip ?: false,
            exist?.vipKind ?: ""
        )
        if (exist == null) list.add(0, cur) else list[list.indexOf(exist)] = cur
        save(list)
    }

    /** 更新某账号的头像 / VIP 资料（保持 token/pass 不变） */
    fun updateProfile(user: String, head: String, isVip: Boolean, vipKind: String) {
        if (user.isBlank()) return
        val list = list().toMutableList()
        val idx = list.indexOfFirst { it.user == user }
        if (idx < 0) return
        val a = list[idx]
        if (a.head == head && a.isVip == isVip && a.vipKind == vipKind) return
        list[idx] = a.copy(head = head, isVip = isVip, vipKind = vipKind)
        save(list)
    }

    fun switchTo(user: String): Boolean {
        val a = list().firstOrNull { it.user == user } ?: return false
        Session.token = a.token
        Session.user = a.user
        Session.pass = a.pass
        return true
    }

    fun remove(user: String): Boolean {
        val kept = list().filterNot { it.user == user }
        save(kept)
        if (Session.user == user) {
            val first = kept.firstOrNull()
            if (first != null) {
                Session.token = first.token
                Session.user = first.user
                Session.pass = first.pass
            } else {
                Session.clear()
            }
        }
        return true
    }
}