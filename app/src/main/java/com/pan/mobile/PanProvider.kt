package com.pan.mobile

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * 轻量文件 Provider：把下载目录文件以 content:// 暴露给其它 App（打开/安装），
 * 规避 API 24+ FileUriExposedException。用法：content://com.pan.mobile.pan/file?path=<绝对路径>
 * （移植自旧工程 PanProvider.java）
 */
class PanProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val path = uri.getQueryParameter("path") ?: throw FileNotFoundException("no path")
        val f = File(path)
        if (!f.exists() || !f.canRead()) throw FileNotFoundException(path)
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri, projection: Array<String>?, selection: String?,
        selectionArgs: Array<String>?, sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0
}
