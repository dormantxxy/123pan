package com.pan.mobile.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.PanApi
import com.pan.mobile.net.Session
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * 文件列表图片缩略图缓存（用户要求：保留缓存、与头像同尺寸、圆角由列表侧裁切）。
 *
 * 两级缓存：内存 LruCache + 磁盘 cacheDir/thumb。
 * 首次加载经 PanApi.downloadUrl 下载直链 → 解码为约 2 倍列表头像尺寸的位图 → 落盘。
 */
object ThumbCache {

    private val ui = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(3)
    private val mem = object : android.util.LruCache<Long, Bitmap>((Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt()) {
        override fun sizeOf(key: Long, value: Bitmap): Int =
            (value.rowBytes * value.height) / 1024
    }

    private val pending = HashMap<Long, MutableList<(Bitmap?) -> Unit>>()

    private val urlMem = object : android.util.LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.rowBytes * value.height) / 1024
    }

    private fun urlDiskFile(ctx: Context, key: String): File =
        File(ctx.cacheDir, "avatar/av_" + key.hashCode().toString() + ".jpg")

    /** 按 URL 加载头像（带内存+磁盘缓存），主线程回调 */
    fun loadUrl(ctx: Context, url: String, cb: (Bitmap?) -> Unit) {
        if (url.isBlank()) {
            cb(null)
            return
        }
        urlMem.get(url)?.let { cb(it); return }
        val f = urlDiskFile(ctx, url)
        if (f.exists() && f.length() > 0) {
            pool.execute {
                runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()?.let { b ->
                    urlMem.put(url, b)
                    ui.post { cb(b) }
                } ?: ui.post { loadUrlNetwork(ctx, url, cb) }
            }
            return
        }
        loadUrlNetwork(ctx, url, cb)
    }

    private fun loadUrlNetwork(ctx: Context, url: String, cb: (Bitmap?) -> Unit) {
        pool.execute {
            var bmp: Bitmap? = null
            try {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                // 头像为 123pan CDN 资源，需带认证头（与原版 previewSrc/代理一致）
                if (Session.isLoggedIn && Session.token.isNotEmpty()) {
                    conn.setRequestProperty("authorization", "Bearer " + Session.token)
                }
                conn.setRequestProperty("osversion", Session.osVersion)
                conn.setRequestProperty("loginuuid", Session.loginuuid)
                conn.setRequestProperty("platform", "android")
                conn.setRequestProperty("app-version", "69")
                conn.setRequestProperty("x-app-version", "3.2.17")
                conn.setRequestProperty("Origin", "https://www.123pan.com")
                conn.setRequestProperty("Referer", "https://www.123pan.com/")
                val bytes = conn.inputStream.use { it.readBytes() }
                var b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (b != null) {
                    if (b.width > 128 || b.height > 128) {
                        val s = minOf(128f / b.width, 128f / b.height)
                        b = Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true)
                    }
                    val dir = File(ctx.cacheDir, "avatar")
                    dir.mkdirs()
                    FileOutputStream(urlDiskFile(ctx, url)).use { os -> b.compress(Bitmap.CompressFormat.JPEG, 88, os) }
                }
                bmp = b
            } catch (e: Throwable) {
                // 忽略
            }
            val r = bmp
            ui.post {
                if (r != null) urlMem.put(url, r)
                cb(r)
            }
        }
    }

    private fun diskFile(ctx: Context, id: Long): File =
        File(ctx.cacheDir, "thumb/th_$id.jpg")

    fun peek(ctx: Context, id: Long): Bitmap? {
        mem.get(id)?.let { return it }
        val f = diskFile(ctx, id)
        if (f.exists() && f.length() > 0) {
            return runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()?.also { mem.put(id, it) }
        }
        return null
    }

    /**
     * 异步加载缩略图；命中内存缓存则同步回调。
     * cb 在主线程回调（Bitmap 可能为 null 表示加载失败）。
     */
    fun load(ctx: Context, f: PanFile, cb: (Bitmap?) -> Unit) {
        val id = f.fileId
        val hit = mem.get(id)
        if (hit != null) {
            cb(hit)
            return
        }
        val df = diskFile(ctx, id)
        if (df.exists() && df.length() > 0) {
            pool.execute {
                runCatching { BitmapFactory.decodeFile(df.absolutePath) }.getOrNull()?.let { b ->
                    mem.put(id, b)
                    ui.post { cb(b) }
                } ?: ui.post { loadNetwork(ctx, f, cb) }
            }
            return
        }
        loadNetwork(ctx, f, cb)
    }

    private fun loadNetwork(ctx: Context, f: PanFile, cb: (Bitmap?) -> Unit) {
        if (pending.containsKey(f.fileId)) {
            pending[f.fileId]?.add(cb)
            return
        }
        pending[f.fileId] = mutableListOf(cb)
        // 先异步取下载直链，再在线程池里下载并解码（原实现把异步回调当同步用 → bmp 永远为空）
        PanApi.downloadUrl(f) { url, _ ->
            if (url.isNullOrEmpty()) {
                ui.post {
                    val cbs = pending.remove(f.fileId)
                    cbs?.forEach { it(null) }
                }
                return@downloadUrl
            }
            pool.execute {
                val result = runCatching {
                    val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 15000
                    conn.readTimeout = 30000
                    conn.instanceFollowRedirects = true
                    conn.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                    val bytes = conn.inputStream.use { it.readBytes() }
                    var b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    val size = 128
                    if (b != null && (b.width > size || b.height > size)) {
                        val scale = minOf(size.toFloat() / b.width, size.toFloat() / b.height)
                        b = Bitmap.createScaledBitmap(
                            b,
                            (b.width * scale).toInt().coerceAtLeast(1),
                            (b.height * scale).toInt().coerceAtLeast(1),
                            true
                        )
                    }
                    if (b != null) {
                        val dir = File(ctx.cacheDir, "thumb")
                        dir.mkdirs()
                        FileOutputStream(diskFile(ctx, f.fileId)).use { os ->
                            b.compress(Bitmap.CompressFormat.JPEG, 82, os)
                        }
                    }
                    b
                }.getOrNull()
                ui.post {
                    val cbs = pending.remove(f.fileId)
                    if (result != null) mem.put(f.fileId, result)
                    cbs?.forEach { it(result) }
                }
            }
        }
    }
}
