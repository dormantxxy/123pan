package com.pan.mobile.net

import android.os.Environment
import java.io.File

/** 下载落盘根目录：/storage/emulated/0/123网盘 */
object DownloadPaths {

    const val DIR_NAME = "123网盘"

    fun root(): File = File(Environment.getExternalStorageDirectory(), DIR_NAME)

    /** 确保目录存在且可写；不可写返回 null（调用方回退 MediaStore/私有目录） */
    fun ensure(): File? {
        val d = root()
        try {
            if (!d.exists()) d.mkdirs()
            return if (d.isDirectory && d.canWrite()) d else null
        } catch (t: Throwable) {
            return null
        }
    }

    fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "download" }

    fun fileFor(name: String): File = File(root(), sanitize(name))
}
