package com.pan.mobile.net

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/**
 * 蓝奏云分享解析（网页版，无需登录）。
 *
 * 实测结论（2026-10，样本 iSNXf46ku8wb / file=315108501）：
 *   页面自身 JS 的请求就是：url='https://apifile.woozooo.com/ajaxfile.php?file=<id>'
 *                          data={action:downprocess, sign:isngis, kd:kdns(=1), p:pwd}
 *   → 本实现与页面完全一致（含提取码时需带 p，否则服务端返回 {"zt":0,"inf":"密码错误"}）
 *   → 真实文件名只在 POST 响应的 inf 里（页面 <title> 往往就是“文件”）
 *   → 文件大小在 <meta name="description"> 的“文件大小：56.7 M”
 *
 * 兼容两种页面：
 *   A. 密码页/单文件页：var isngis = '...' + file=xxxxx → apifile.woozooo.com/ajaxfile.php
 *   B. iframe 页：/fn?... 内 html 含 wp_sign / ajaxdata / domain1 → POST domain1
 */
object LanzouPan {

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    private val main = Handler(Looper.getMainLooper())

    /**
     * 只轮询“证书链正常 + 实测可用”的域名。
     * 原来那份 lanzoua..z 全量列表里，lanzoua.com / lanzouf.com / lanzouz.com 的证书链不完整，
     * 会抛 CertPathValidatorException: Trust anchor for certification path not found，
     * 而 lanzouz.com 恰好排在最后 → 全部失败时这个技术异常就被当成提示显示给用户。
     */
    private val MIRRORS = listOf(
        "www.lanzoux.com", "www.lanzouu.com", "www.lanzouy.com",
        "www.lanzoui.com", "www.lanzouw.com", "www.lanzouo.com"
    )

    /** 解析中间结果：url 为空表示失败，err 为服务端原文（如“密码错误”） */
    private class R(val url: String = "", val name: String = "", val err: String = "")

    fun resolve(sourceUrl: String, key: String, pwd: String, cb: (List<CrossPan.Entry>, String?) -> Unit) {
        Thread {
            var last = "蓝奏云分享不存在或已失效"
            val host = try {
                URI(sourceUrl).host ?: ""
            } catch (e: Throwable) { "" }
            val domains = ArrayList<String>()
            if (host.contains("lanzou")) domains.add(host)
            domains.addAll(MIRRORS)

            for (domain in domains.distinct()) {
                try {
                    val page = get("https://$domain/$key", "https://$domain/")
                    // 分享被取消/删除：官网页面有固定提示语，直接给明确结论
                    if (Regex("来晚[啦了]|文件取消分享|文件不存在|页面不存在|已被删除|sharedeleted|分享已取消").containsMatchIn(page)) {
                        main.post { cb(emptyList(), "该分享已被取消或删除") }
                        return@Thread
                    }
                    if (page.length < 300) { last = "蓝奏云返回内容异常（可能被风控）"; continue }
                    // WAF 挑战页：本实现不处理 arg1，跳过换下个域名
                    if (page.contains("arg1=") && !page.contains("ajaxfile.php") && !page.contains("isngis")) continue
                    if (page.contains("filemoreajax.php")) { last = "蓝奏云文件夹分享暂不支持"; continue }

                    val r = parsePage(page, domain, pwd)
                    if (r != null) {
                        if (r.url.isEmpty()) {
                            main.post { cb(emptyList(), mapErr(r.err, pwd)) }
                            return@Thread
                        }
                        main.post { cb(listOf(entry(page, r, key)), null) }
                        return@Thread
                    }

                    val iframe = Regex("src=\"(/fn\\?[^\"]+)\"").find(page)
                    if (iframe != null) {
                        val inner = get("https://$domain${iframe.groupValues[1]}", "https://$domain/")
                        val r2 = parseIframe(inner)
                        if (r2 != null) {
                            if (r2.url.isEmpty()) {
                                main.post { cb(emptyList(), mapErr(r2.err, pwd)) }
                                return@Thread
                            }
                            val sz = if (sizeOf(page) > 0) sizeOf(page) else sizeOf(inner)
                            main.post { cb(listOf(entry(page, r2, key, sz)), null) }
                            return@Thread
                        }
                    }
                    last = "蓝奏云页面结构未识别"
                } catch (e: javax.net.ssl.SSLException) {
                    // 该镜像域名证书链不完整（Trust anchor）：静默跳过，不把技术异常当成提示
                } catch (e: java.net.UnknownHostException) {
                    // 域名解析失败（网络/代理）：换成人话，不把系统异常原文丢给用户
                    last = "网络异常：无法解析蓝奏云域名，请检查网络或代理"
                } catch (e: java.net.SocketTimeoutException) {
                    last = "网络超时，请重试"
                } catch (e: Throwable) {
                    last = e.message ?: "蓝奏云请求失败"
                }
            }
            main.post { cb(emptyList(), last) }
        }.start()
    }

    fun downloadUrl(entry: CrossPan.Entry, cb: (String?, String?) -> Unit) {
        if (entry.directUrl.isNotEmpty()) cb(entry.directUrl, null)
        else cb(null, "蓝奏云直链未解析")
    }

    // ==================== 解析 ====================

    /** 密码页/单文件页：file= + var isngis（页面 JS 的原始调用格式） */
    private fun parsePage(page: String, domain: String, pwd: String): R? {
        val file = Regex("file=(\\d+)").find(page)?.groupValues?.get(1) ?: return null
        val sign = Regex("var\\s+isngis\\s*=\\s*'([^']+)'").find(page)?.groupValues?.get(1)
            ?: Regex("'sign'\\s*:\\s*'([^']+)'").find(page)?.groupValues?.get(1)
            ?: return null
        val kd = Regex("kdns\\s*=\\s*(\\d+)").find(page)?.groupValues?.get(1) ?: "1"
        val body = "action=downprocess&sign=" + enc(sign) + "&kd=" + kd + "&p=" + enc(pwd)
        val resp = post("https://apifile.woozooo.com/ajaxfile.php?file=$file", body, "https://$domain/")
        return parseResult(resp, kd.toIntOrNull() ?: 1)
    }

    /** iframe 页：wp_sign / ajaxdata / domain1 */
    private fun parseIframe(html: String): R? {
        val sign = Regex("var\\s+wp_sign\\s*=\\s*'([^']*)'").find(html)?.groupValues?.get(1) ?: return null
        val ajax = Regex("var\\s+ajaxdata\\s*=\\s*'([^']*)'").find(html)?.groupValues?.get(1) ?: ""
        val kdns = Regex("var\\s+kdns\\s*=\\s*(\\d+)").find(html)?.groupValues?.get(1) ?: "1"
        val domain1 = Regex("var\\s+domain1\\s*=\\s*'([^']+)'").find(html)?.groupValues?.get(1)
            ?: return null
        val body = "action=downprocess&websignkey=" + enc(ajax) + "&signs=" + enc(ajax) +
            "&sign=" + enc(sign) + "&websign=&kd=" + kdns + "&ves=1"
        val resp = post(domain1, body, "https://www.lanzou.com/")
        return parseResult(resp, kdns.toIntOrNull() ?: 1)
    }

    private fun parseResult(resp: String, kdns: Int): R? {
        return try {
            val json = JSONObject(resp)
            val zt = json.optString("zt", "")
            if (zt != "1" && zt != "1.0") return R(err = json.optString("inf", ""))
            var dom = json.optString("dom", "")
            val url = json.optString("url", "")
            if (url.isEmpty() || url == "0") return R(err = json.optString("inf", ""))
            if (kdns == 0 || dom.isEmpty()) dom = "https://developer2oss.lanzouc.com:661"
            // inf 就是真实文件名（带正常后缀）
            R(url = dom.trimEnd('/') + "/file/" + url, name = json.optString("inf", ""))
        } catch (e: Throwable) { null }
    }

    /** 组装列表项：名字优先用 POST 返回的 inf（页面 title 常常就是“文件”） */
    private fun entry(page: String, r: R, key: String, size: Long = -1L): CrossPan.Entry {
        var name = r.name.trim()
        // inf 偶尔是纯数字/空（服务端标志位），这类不能当文件名，回退到页面 title；再不行用分享码
        if (name.isEmpty() || name.toDoubleOrNull() != null) name = nameOfTitle(page, key)
        if (name.isEmpty() || name.toDoubleOrNull() != null) name = key
        return CrossPan.Entry(name, if (size >= 0) size else sizeOf(page), false, key, "", "lanzou", r.url)
    }

    private fun mapErr(err: String, pwd: String): String = when {
        err.contains("密码") && pwd.isBlank() -> "该分享需要提取码，请在「提取码」框填写后重试"
        err.contains("密码") -> "提取码错误，请检查后重试"
        err.isBlank() -> "解析失败"
        else -> "蓝奏云：" + err
    }

    // ==================== 页面小工具 ====================

    /** 页面里的“文件大小：56.7 M” → 字节数 */
    private fun sizeOf(page: String): Long {
        val cands = arrayOf(
            Regex("文件大小[:：]\\s*([0-9.]+\\s*[KMGTP]?B?)").find(page)?.groupValues?.get(1),
            Regex("class=\"n_filesize\"[^>]*>\\s*大小[:：]\\s*([^<]+)<").find(page)?.groupValues?.get(1),
            Regex("大小[:：]\\s*</span>\\s*([0-9.]+\\s*[KMGTP]?B?)").find(page)?.groupValues?.get(1)
        )
        for (c in cands) {
            val v = c?.trim()
            if (v.isNullOrEmpty()) continue
            val n = parseSize(v)
            if (n > 0) return n
        }
        return 0L
    }

    private fun parseSize(s: String): Long {
        val m = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*([KMGTPE]?)", RegexOption.IGNORE_CASE).find(s.trim()) ?: return 0L
        val num = m.groupValues[1].toDoubleOrNull() ?: return 0L
        val mul = when (m.groupValues[2].uppercase()) {
            "K" -> 1024.0
            "M" -> 1024.0 * 1024
            "G" -> 1024.0 * 1024 * 1024
            "T" -> 1024.0 * 1024 * 1024 * 1024
            else -> 1.0
        }
        return (num * mul).toLong()
    }

    /** title 兜底名：去掉尾部的“ - 蓝奏云”等后缀 */
    private fun nameOfTitle(page: String, key: String): String {
        var n = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
            .find(page)?.groupValues?.get(1)?.trim().orEmpty()
        n = n.replace(
            Regex("\\s*[-—_|]\\s*(蓝奏云|lanzou[a-z]{0,2}\\.com)(\\s*网盘)?(\\s*密码)?\\s*$", RegexOption.IGNORE_CASE),
            ""
        )
        return unescape(n).trim().ifBlank { key }
    }

    private fun unescape(s: String): String = s
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#039;", "'").replace("&#39;", "'")

    // ==================== HTTP ====================

    private fun get(url: String, referer: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Cookie", "acw_sc__v2=")
        c.setRequestProperty("Referer", referer)
        c.setRequestProperty("Accept", "text/html,application/xhtml+xml")
        val s = if (c.responseCode in 200..299) c.inputStream else c.errorStream
        val text = s?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        c.disconnect()
        return text
    }

    private fun post(url: String, body: String, referer: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000; c.instanceFollowRedirects = true
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Cookie", "acw_sc__v2=")
        c.setRequestProperty("Referer", referer)
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val s = if (c.responseCode in 200..299) c.inputStream else c.errorStream
        val text = s?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        c.disconnect()
        return text
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")
}
