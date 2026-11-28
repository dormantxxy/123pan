package com.pan.mobile.net

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 百度网盘（Java 薄壳）
 *
 * ★ 协议实现全部在 libpansec.so 内（native，动态注册，字符串加密 + 符号剥离）。
 *   Java 层只保留：
 *     ① 通用 HTTP 执行桥 bridgeHttp()（native 回调，纯 HttpURLConnection 转发，不含任何端点）
 *     ② JSON → CrossPan.Entry 适配
 *     ③ 线程 / 回调封装
 */
object BaiduPan {

    private val uiH = Handler(Looper.getMainLooper())

    /** 下载用 UA（与官方抓包一致：含设备型号；仅传输层标识，不含协议） */
    fun downloadUA(): String =
        "netdisk;P2SP;2.2.91.74;netdisk;12.1.3;" + android.os.Build.MODEL +
            ";android-android;12;JSbridge4.4.0;jointBridge;1.1.0;"

    fun cookie(): String = CrossPan.cookieOf("baidu")

    fun hasLogin(): Boolean = cookie().contains("BDUSS")

    // ==================== native（libpansec.so，JNI_OnLoad 动态注册） ====================

    external fun nativeResolve(link: String, key: String, pwd: String, pdir: String, cookie: String, devuid: String): String
    external fun nativeDownloadUrl(pack: String, cookie: String, devuid: String, ua: String): String
    external fun nativeRefresh(path: String, md5: String, fid: String, dlink: String, cookie: String, devuid: String, ua: String): String

    @Volatile
    private var nativeReady = false

    init {
        nativeReady = try {
            System.loadLibrary("pansec")
            true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * native 回调：通用 HTTP 执行（method / url / headers("K: V\n...") / body）。
     * 只做网络转发，不包含任何业务逻辑。
     */
    fun bridgeHttp(method: String, url: String, headers: String, body: ByteArray?): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            requestMethod = method
            setRequestProperty("Accept-Encoding", "identity")
            for (line in headers.split("\n")) {
                val idx = line.indexOf(':')
                if (idx > 0) {
                    val k = line.substring(0, idx).trim()
                    val v = line.substring(idx + 1).trim()
                    if (k.isNotEmpty()) setRequestProperty(k, v)
                }
            }
        }
        return try {
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val s = if (code in 200..299) conn.inputStream else conn.errorStream
            s?.use { it.readBytes() } ?: ByteArray(0)
        } catch (t: Throwable) {
            ByteArray(0)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    // ==================== 对外 API ====================

    fun resolve(
        sourceUrl: String,
        key: String,
        pwd: String,
        pdir: String,
        cb: (List<CrossPan.Entry>, String?) -> Unit
    ) {
        if (!hasLogin()) {
            cb(emptyList(), "百度网盘需先点右上角「登录」登录一次（会持久保存）")
            return
        }
        if (!nativeReady) {
            cb(emptyList(), "百度网盘解析失败：native 库加载失败")
            return
        }
        Thread {
            try {
                val js = nativeResolve(sourceUrl, key, pwd, pdir, cookie(), CrossPan.deviceId())
                val o = JSONObject(js)
                val err = o.optString("err", "")
                if (err.isNotEmpty()) {
                    uiH.post { cb(emptyList(), err) }
                    return@Thread
                }
                val arr = o.optJSONArray("list") ?: JSONArray()
                val out = ArrayList<CrossPan.Entry>()
                for (i in 0 until arr.length()) {
                    val it = arr.optJSONObject(i) ?: continue
                    val isDir = it.optBoolean("isdir", false)
                    val path = it.optString("path", "")
                    out.add(
                        CrossPan.Entry(
                            it.optString("name", ""),
                            it.optLong("size", 0L),
                            isDir,
                            it.optString("pack", ""),
                            "",
                            "baidu",
                            it.optString("dlink", ""),
                            nav = if (isDir) path else ""
                        )
                    )
                }
                if (out.isEmpty()) uiH.post { cb(emptyList(), "百度网盘：分享为空") }
                else uiH.post { cb(out, null) }
            } catch (t: Throwable) {
                uiH.post { cb(emptyList(), "百度网盘解析失败：" + (t.message ?: t.javaClass.simpleName)) }
            }
        }.start()
    }

    fun downloadUrl(entry: CrossPan.Entry, cb: (String?, String?) -> Unit) {
        if (!hasLogin()) {
            cb(null, "百度网盘需先登录（点右上角「登录」）")
            return
        }
        if (!nativeReady) {
            cb(null, "百度网盘取链失败：native 库加载失败")
            return
        }
        Thread {
            try {
                val js = nativeDownloadUrl(entry.fid, cookie(), CrossPan.deviceId(), downloadUA())
                val o = JSONObject(js)
                val err = o.optString("err", "")
                if (err.isNotEmpty()) {
                    uiH.post { cb(null, err) }
                    return@Thread
                }
                val url = o.optString("url", "")
                if (url.isBlank()) {
                    uiH.post { cb(null, "任务终止") }
                    return@Thread
                }
                val refreshPath = o.optString("refreshPath", "")
                val md5 = o.optString("md5", "")
                val fid = o.optString("fid", "")
                val dlink = o.optString("dlink", "")
                // 下载被拒（403/404）时由 Tasks 触发：回调 native 重新取链
                CrossPan.registerRefresh(url) {
                    try {
                        val rj = nativeRefresh(refreshPath, md5, fid, dlink, cookie(), CrossPan.deviceId(), downloadUA())
                        JSONObject(rj).optString("url", "")
                    } catch (t: Throwable) {
                        ""
                    }
                }
                uiH.post { cb(url, null) }
            } catch (t: Throwable) {
                uiH.post { cb(null, "百度网盘取链失败：" + (t.message ?: t.javaClass.simpleName)) }
            }
        }.start()
    }
}
