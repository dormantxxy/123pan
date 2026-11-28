package com.pan.mobile.net

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.pan.mobile.model.PanFile
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * 文件下载：先取直链，再落盘。
 *
 * Android 10+ 写入系统「下载」目录（MediaStore，无需存储权限）；
 * Android 9 及以下写入应用私有下载目录。
 *
 * 后续阶段 4 的传输页会在本类基础上加任务列表 / 暂停续传。
 */
object Downloader {

    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    /**
     * 解析直链并下载。
     * onProgress(已下载字节, 总字节)  — 主线程回调，节流 200ms
     * cb(是否成功, 落盘说明或错误信息) — 主线程回调
     */
    fun download(
        ctx: Context,
        f: PanFile,
        onProgress: (Long, Long) -> Unit,
        cb: (Boolean, String) -> Unit
    ) {
        PanApi.downloadUrl(f) { url, err ->
            if (url.isNullOrEmpty()) {
                cb(false, err ?: "获取下载链接失败")
                return@downloadUrl
            }
            val appCtx = ctx.applicationContext
            val link = url
            pool.execute {
                var outs: OutputStream? = null
                var uri: Uri? = null
                var tmp: File? = null
                var live: HttpURLConnection? = null
                try {
                    val c = URL(link).openConnection() as HttpURLConnection
                    live = c
                    c.connectTimeout = 15000
                    c.readTimeout = 30000
                    c.instanceFollowRedirects = true
                    c.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                    c.setRequestProperty("authorization", if (Session.token.isNotEmpty()) "Bearer " + Session.token else "")
                    c.setRequestProperty("osversion", Session.osVersion)
                    c.setRequestProperty("loginuuid", Session.loginuuid)
                    c.setRequestProperty("platform", "android")
                    c.setRequestProperty("devicetype", android.os.Build.MODEL)
                    c.setRequestProperty("devicename", Session.deviceName)
                    c.setRequestProperty("app-version", "69")
                    c.setRequestProperty("x-app-version", "3.2.17")
                    c.setRequestProperty("Origin", "https://www.123pan.com")
                    c.setRequestProperty("Referer", "https://www.123pan.com/")
                    c.connect()
                    val total = c.contentLengthLong.takeIf { it > 0 } ?: f.size

                    val root = DownloadPaths.ensure()
                    if (root != null) {
                        val file = File(root, DownloadPaths.sanitize(f.name))
                        tmp = file
                        outs = FileOutputStream(file)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val cv = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                            put(MediaStore.Downloads.IS_PENDING, 1)
                        }
                        val u = appCtx.contentResolver
                            .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                            ?: throw IllegalStateException("无法创建下载文件")
                        uri = u
                        outs = appCtx.contentResolver.openOutputStream(u)
                            ?: throw IllegalStateException("无法写入下载文件")
                    } else {
                        val dir = appCtx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                            ?: appCtx.filesDir
                        if (!dir.exists()) dir.mkdirs()
                        val file = File(dir, f.name)
                        tmp = file
                        outs = FileOutputStream(file)
                    }

                    val out = outs
                    c.inputStream.use { ins ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastTick = 0L
                        var n = ins.read(buf)
                        while (n > 0) {
                            out.write(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - lastTick > 200L) {
                                lastTick = now
                                val d0 = done
                                main.post { onProgress(d0, total) }
                            }
                            n = ins.read(buf)
                        }
                        out.flush()
                    }
                    out.close()
                    outs = null
                    c.disconnect()

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri != null) {
                        val cv = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                        appCtx.contentResolver.update(uri, cv, null, null)
                    }
                    val where = tmp?.absolutePath ?: if (uri != null) "系统「下载」目录" else ""
                    main.post { cb(true, where) }
                } catch (e: Exception) {
                    try {
                        outs?.close()
                    } catch (t: Throwable) {
                        // 忽略
                    }
                    try {
                        live?.disconnect()
                    } catch (t: Throwable) {
                        // 忽略
                    }
                    val u = uri
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && u != null) {
                        try {
                            appCtx.contentResolver.delete(u, null, null)
                        } catch (t: Throwable) {
                            // 忽略
                        }
                    }
                    val msg = e.message ?: e.javaClass.simpleName
                    main.post { cb(false, msg) }
                }
            }
        }
    }
}
