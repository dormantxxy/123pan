package com.pan.mobile

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.File
import java.io.FileOutputStream

/**
 * 图标工坊（一次性工具）
 *
 * 把 assets/icons 目录下的 SVG 用 WebView 光栅化成各密度 PNG。
 * 用 WebView 而不是 VectorDrawable，是因为原图标依赖 SVG 滤镜
 * （feGaussianBlur + feComposite 内阴影、feOffset 投影），
 * VectorDrawable 不支持滤镜，转出来会变成扁平色块。
 * WebView 与原 App 同引擎 → 像素级一致。
 *
 * 用法：
 *   am start -n com.pan.mobile/.IconForgeActivity
 * 产物：
 *   /data/data/com.pan.mobile/files/icons/<density>/<name>.png
 */
class IconForgeActivity : Activity() {

    /** 图标名 -> assets 路径 */
    private val icons = listOf("tab_files", "tab_transfers", "tab_mine")

    /** 密度后缀 -> 像素尺寸（基准 23dp，与原始 CSS .tab-icon{w:23px;h:23px} 一致） */
    private val buckets = listOf(
        "mdpi"    to 23,   // 1.0x
        "hdpi"    to 35,   // 1.5x
        "xhdpi"   to 46,   // 2.0x
        "xxhdpi"  to 69,   // 3.0x
        "xxxhdpi" to 92    // 4.0x
    )

    private lateinit var web: WebView
    private var iIcon = 0
    private var iBucket = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.setBackgroundColor(Color.TRANSPARENT)
        web.settings.javaScriptEnabled = false
        web.settings.allowFileAccess = true
        setContentView(web)
        Log.i(TAG, "IconForge 启动，共 ${icons.size} 图标 × ${buckets.size} 密度 = ${icons.size * buckets.size} 张")
        next()
    }

    private fun next() {
        if (iBucket >= buckets.size) { iBucket = 0; iIcon++ }
        if (iIcon >= icons.size) {
            Log.i(TAG, "全部完成 → ${outRoot().absolutePath}")
            finish()
            return
        }
        val (dens, size) = buckets[iBucket]
        val name = icons[iIcon]
        render(name, dens, size) {
            Log.i(TAG, "  ✓ $name/$dens  ${size}x$size")
            iBucket++
            next()
        }
    }

    private fun outRoot() = File(filesDir, "icons")

    /**
     * 渲染单个 SVG。
     * 页面尺寸与图标一一对应、body 无内外边距，所以截出来就是纯图标、无需裁剪。
     */
    private fun render(name: String, density: String, size: Int, done: () -> Unit) {
        // 内联 SVG（base64 避免转义问题）
        val svg = assets.open("icons/$name.svg").use { it.readBytes() }
        val b64 = android.util.Base64.encodeToString(svg, android.util.Base64.NO_WRAP)
        val html = """
            <!doctype html><html><head>
            <meta name="viewport" content="width=${size},initial-scale=1">
            <style>
              html,body{margin:0;padding:0;width:${size}px;height:${size}px;
                        background:transparent;overflow:hidden;}
              img{width:${size}px;height:${size}px;display:block;}
            </style></head>
            <body><img src="data:image/svg+xml;base64,$b64"></body></html>
        """.trimIndent()

        web.layout(0, 0, size, size)
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                // 等一帧确保 SVG 已解码绘制
                view.postDelayed({ capture(name, density, size, done) }, 220)
            }
        }
        web.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "utf-8", null)
    }

    private fun capture(name: String, density: String, size: Int, done: () -> Unit) {
        try {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.TRANSPARENT)
            val c = Canvas(bmp)
            web.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(size, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(size, android.view.View.MeasureSpec.EXACTLY)
            )
            web.layout(0, 0, size, size)
            web.draw(c)

            val dir = File(outRoot(), density).apply { mkdirs() }
            val f = File(dir, "$name.png")
            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        } catch (t: Throwable) {
            Log.e(TAG, "  ✗ $name/$density 失败: ${t.message}")
        }
        done()
    }

    override fun onDestroy() {
        try { web.destroy() } catch (_: Throwable) {}
        super.onDestroy()
    }

    companion object { const val TAG = "IconForge" }
}
