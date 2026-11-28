package com.pan.mobile.net

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * 123 云盘网络层。
 *
 * 严格移植旧版 WebView 工程 MainActivity.java 的
 * httpRequest / httpRequestWithRetry / doApi。
 *
 * 两套请求头（不能合并，服务端行为不同）：
 *   ─ 普通接口：platform=android，app-version=69，x-app-version=3.2.17，
 *            UA=123pan/v3.2.17(Android_<rel>;<mfr>)，Origin/Referer=www.123pan.com
 *   ─ 上传链路（upload_request / s3_* / upload_complete）：platform=web，
 *            app-version=61，x-app-version=2.4.0，UA=123pan/v2.4.0(...)，
 *            Origin/Referer=yun.123pan.cn
 *            ！platform 必须是 web，走 android 分支会导致 complete 后文件不落盘
 *            （Location 空 / 文件夹 Total:0）
 */
object ApiClient {

    const val API = "https://api.123pan.cn"
    const val WEB_HOST = "https://yun.123pan.cn"
    const val USER_HOST = "https://user.123pan.cn"

    private const val CONNECT_TIMEOUT = 15000
    private const val READ_TIMEOUT = 20000

    private val pool = Executors.newFixedThreadPool(12)
    private val main = Handler(Looper.getMainLooper())

    private val crcTable = IntArray(256).apply {
        for (n in 0 until 256) {
            var c = n.toLong()
            for (k in 0 until 8) {
                c = if ((c and 1L) == 1L) ((0xEDB88320L xor (c ushr 1)) and 0xFFFFFFFFL) else (c ushr 1)
            }
            this[n] = c.toInt()
        }
    }

    /** 与原版 app.js signPath/withSign 一致：123 分享接口的 timeSign URL 签名。 */
    fun withSign(pathWithQuery: String): String {
        val idx = pathWithQuery.indexOf('?')
        val path = if (idx >= 0) pathWithQuery.substring(0, idx) else pathWithQuery
        val nowMs = System.currentTimeMillis()
        val timestamp = (nowMs / 1000).toString()
        val random = Math.round(1e7 * Math.random()).toString()
        val cst = Calendar.getInstance(TimeZone.getTimeZone("GMT+8")).apply { timeInMillis = nowMs }
        fun p2(n: Int): String = if (n < 10) "0$n" else n.toString()
        val nowStr = "" + cst.get(Calendar.YEAR) +
            p2(cst.get(Calendar.MONTH) + 1) + p2(cst.get(Calendar.DAY_OF_MONTH)) +
            p2(cst.get(Calendar.HOUR_OF_DAY)) + p2(cst.get(Calendar.MINUTE))
        val table = "adefghlmyijnopkqrstubcvwsz"
        val mapped = StringBuilder()
        for (ch in nowStr) mapped.append(table[ch - '0'])
        val timeSign = crc32(mapped.toString()).toString()
        val data = listOf(timestamp, random, path, "web", "3", timeSign).joinToString("|")
        val dataSign = crc32(data).toString()
        val sep = if (idx >= 0) "&" else "?"
        return pathWithQuery + sep + timeSign + "=" + "$timestamp-$random-$dataSign"
    }

    private fun crc32(str: String): Long {
        var c = 0xFFFFFFFFL
        for (b in str.toByteArray(StandardCharsets.UTF_8)) {
            val idx = ((c xor (b.toLong() and 0xFF)) and 0xFF).toInt()
            c = ((c ushr 8) xor (crcTable[idx].toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
        }
        return (c xor 0xFFFFFFFFL) and 0xFFFFFFFFL
    }

    /** 一次请求的结果 */
    class Res(val raw: String, val error: String?) {
        val ok: Boolean get() = error == null
        fun json(): JSONObject? = try {
            if (raw.isEmpty()) null else JSONObject(raw)
        } catch (t: Throwable) {
            null
        }

        /** 123pan 业务码，成功为 0；解析不到时返回 -1 */
        fun code(): Int = json()?.optInt("code", -1) ?: -1
        fun message(): String = json()?.optString("message", "") ?: ""
    }

    fun url(pathOrUrl: String): String =
        if (pathOrUrl.startsWith("http")) pathOrUrl else API + pathOrUrl

    /** 上传链路判定 */
    private fun isUploadChain(url: String?): Boolean {
        if (url == null) return false
        return url.contains("upload_request") || url.contains("s3_upload_object") ||
            url.contains("s3_repare") || url.contains("s3_list_upload_parts") ||
            url.contains("upload_complete")
    }

    @Throws(IOException::class)
    fun requestSync(method: String, url: String, body: String?, withAuth: Boolean): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = CONNECT_TIMEOUT
        conn.readTimeout = READ_TIMEOUT
        conn.requestMethod = method

        val token = if (Session.isLoggedIn) Session.token else ""
        val auth = if (withAuth && token.isNotEmpty()) "Bearer $token" else ""

        if (!isUploadChain(url)) {
            conn.setRequestProperty("user-agent",
                "123pan/v3.2.17(Android_" + Session.osVersion + ";" + android.os.Build.MANUFACTURER + ")")
            conn.setRequestProperty("authorization", auth)
            conn.setRequestProperty("osversion", Session.osVersion)
            conn.setRequestProperty("loginuuid", Session.loginuuid)
            conn.setRequestProperty("platform", "android")
            conn.setRequestProperty("devicetype", android.os.Build.MODEL)
            conn.setRequestProperty("devicename", Session.deviceName)
            conn.setRequestProperty("app-version", "69")
            conn.setRequestProperty("x-app-version", "3.2.17")
            conn.setRequestProperty("Origin", "https://www.123pan.com")
            conn.setRequestProperty("Referer", "https://www.123pan.com/")
        } else {
            conn.setRequestProperty("user-agent",
                "123pan/v2.4.0(" + Session.osVersion + ";" + android.os.Build.MANUFACTURER + ")")
            conn.setRequestProperty("authorization", auth)
            conn.setRequestProperty("osversion", Session.osVersion)
            conn.setRequestProperty("loginuuid", Session.loginuuid)
            conn.setRequestProperty("platform", "web")
            conn.setRequestProperty("devicetype", Session.deviceType)
            conn.setRequestProperty("devicename", Session.deviceName)
            conn.setRequestProperty("app-version", "61")
            conn.setRequestProperty("x-app-version", "2.4.0")
            conn.setRequestProperty("Origin", "https://yun.123pan.cn")
            conn.setRequestProperty("Referer", "https://yun.123pan.cn/")
        }

        if (!body.isNullOrEmpty()) {
            conn.doOutput = true
            conn.setRequestProperty("content-type", "application/json; charset=UTF-8")
            conn.outputStream.use { out ->
                out.write(body.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }
        }

        val code = conn.responseCode
        // HttpURLConnection (API 19+) 未手动设 Accept-Encoding 时会自动 gzip 并解压，直接读明文即可
        val stream: InputStream? = if (code >= 400) conn.errorStream else conn.inputStream
        val sb = StringBuilder()
        if (stream != null) {
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { r ->
                var line = r.readLine()
                while (line != null) {
                    sb.append(line)
                    line = r.readLine()
                }
            }
        }
        conn.disconnect()
        return sb.toString()
    }

    /** 指数退避重试：首次失败后 800ms、1600ms…，最多 maxRetries 次 */
    @Throws(IOException::class)
    fun requestWithRetry(method: String, url: String, body: String?, withAuth: Boolean, maxRetries: Int): String {
        var last: IOException? = null
        for (i in 0..maxRetries) {
            try {
                if (i > 0) {
                    try {
                        Thread.sleep(800L * i)
                    } catch (ie: InterruptedException) {
                        break
                    }
                }
                return requestSync(method, url, body, withAuth)
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("request failed")
    }

    /** 异步请求（主线程回调），对应旧版 doApi 的线程池 + 错误包装 */
    fun request(method: String, pathOrUrl: String, body: String?, withAuth: Boolean, cb: (Res) -> Unit) {
        val u = url(pathOrUrl)
        pool.execute {
            val r: Res = try {
                Res(requestSync(method, u, body, withAuth), null)
            } catch (e: Exception) {
                Res("", "网络异常: " + (e.message ?: e.javaClass.simpleName))
            }
            main.post { cb(r) }
        }
    }

    fun get(path: String, withAuth: Boolean = true, cb: (Res) -> Unit) =
        request("GET", path, null, withAuth, cb)

    fun post(path: String, body: String?, withAuth: Boolean = true, cb: (Res) -> Unit) =
        request("POST", path, body, withAuth, cb)

    fun getSync(path: String, withAuth: Boolean = true): String =
        requestSync("GET", url(path), null, withAuth)

    fun postSync(path: String, body: String?, withAuth: Boolean = true): String =
        requestSync("POST", url(path), body, withAuth)

    /**
     * H5 平台请求 —— 移植原版 app.js extVcodeXhr：
     *   content-type: application/json;charset=UTF-8
     *   platform: h5（短信发码走 h5 通道，非 android/app）
     *   可选 authorization
     */
    @Throws(IOException::class)
    fun requestSyncH5(method: String, url: String, body: String?, withAuth: Boolean): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = CONNECT_TIMEOUT
        conn.readTimeout = READ_TIMEOUT
        conn.requestMethod = method
        conn.setRequestProperty("content-type", "application/json; charset=UTF-8")
        conn.setRequestProperty("platform", "h5")
        conn.setRequestProperty(
            "user-agent",
            "Mozilla/5.0 (Linux; Android " + Session.osVersion + "; " + android.os.Build.MODEL +
                ") AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        )
        conn.setRequestProperty("origin", "https://www.123pan.com")
        conn.setRequestProperty("referer", "https://www.123pan.com/")
        val token = if (Session.isLoggedIn) Session.token else ""
        if (withAuth && token.isNotEmpty()) {
            conn.setRequestProperty("authorization", "Bearer " + token)
        }
        if (!body.isNullOrEmpty()) {
            conn.doOutput = true
            conn.outputStream.use { out ->
                out.write(body.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }
        }
        val code = conn.responseCode
        val stream: InputStream? = if (code >= 400) conn.errorStream else conn.inputStream
        val sb = StringBuilder()
        if (stream != null) {
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { r ->
                var line = r.readLine()
                while (line != null) {
                    sb.append(line)
                    line = r.readLine()
                }
            }
        }
        conn.disconnect()
        return sb.toString()
    }

    /** 异步 H5 请求（主线程回调） */
    fun requestH5(method: String, pathOrUrl: String, body: String?, withAuth: Boolean, cb: (Res) -> Unit) {
        val u = url(pathOrUrl)
        pool.execute {
            val r: Res = try {
                Res(requestSyncH5(method, u, body, withAuth), null)
            } catch (e: Exception) {
                Res("", "网络异常: " + (e.message ?: e.javaClass.simpleName))
            }
            main.post { cb(r) }
        }
    }

    fun postH5(path: String, body: String?, withAuth: Boolean = true, cb: (Res) -> Unit) =
        requestH5("POST", path, body, withAuth, cb)

    fun getH5(path: String, withAuth: Boolean = true, cb: (Res) -> Unit) =
        requestH5("GET", path, null, withAuth, cb)
}