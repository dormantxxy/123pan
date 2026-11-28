# -*- coding: utf-8 -*-
import io, os, sys, shutil

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def read(rel):
    return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()

def write(rel, s):
    p = os.path.join(ROOT, rel)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    if not os.path.exists(p + ".bak4"):
        try: shutil.copyfile(p, p + ".bak4")
        except Exception: pass
    io.open(p, "w", encoding="utf-8", newline="").write(s)
    print("[OK] " + rel)

def patch(rel, old, new, count=1):
    s = read(rel)
    n = s.count(old)
    if n != count:
        print("[FAIL] %s: expected %d, found %d" % (rel, count, n))
        print(old[:300]); sys.exit(1)
    write(rel, s.replace(old, new, count))

# 1. UploadManager 类型修正
patch("app/src/main/java/com/pan/mobile/ui/TransfersFragment.kt",
      "private fun u2cancelled(u: UploadManager.Task): Boolean = u.st == UploadManager.St.FAILED && u.err == \"已取消\"",
      "private fun u2cancelled(u: UploadManager.Up): Boolean = u.st == UploadManager.St.FAILED && u.err == \"已取消\"")

# 2. PanProvider.kt
provider = '''package com.pan.mobile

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
'''
write("app/src/main/java/com/pan/mobile/PanProvider.kt", provider)

# 3. Manifest: application icon + provider
s = read("app/src/main/AndroidManifest.xml")
old = '''    <application
        android:label="123云盘"
        android:theme="@style/MiuixTheme">'''
new = '''    <application
        android:label="123云盘"
        android:icon="@mipmap/ic_launcher"
        android:theme="@style/MiuixTheme">
        <provider
            android:name="com.pan.mobile.PanProvider"
            android:authorities="com.pan.mobile.pan"
            android:exported="false"
            android:grantUriPermissions="true" />'''
if s.count(old) != 1:
    print("[FAIL] manifest application"); sys.exit(1)
write("app/src/main/AndroidManifest.xml", s.replace(old, new, 1))

# 4. App icon: 复制旧工程 mipmap
src_base = "/storage/emulated/0/MobiCode Studio/Projects/123pan-mobile-app/123pan-mobile-app-main/app/src/main/res"
dst_base = os.path.join(ROOT, "app/src/main/res")
for d in ["mipmap", "mipmap-hdpi", "mipmap-mdpi", "mipmap-xhdpi", "mipmap-xxhdpi", "mipmap-xxxhdpi"]:
    src = os.path.join(src_base, d, "ic_launcher.png")
    if os.path.exists(src):
        dd = os.path.join(dst_base, d)
        os.makedirs(dd, exist_ok=True)
        shutil.copyfile(src, os.path.join(dd, "ic_launcher.png"))
        print("[OK] icon " + d)

# 5. 四宫格图标（现代彩色圆角风格）
icons = {
"ic_mine_share.xml": '''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="30dp" android:height="30dp" android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="M4.5,2.5 L19.5,2.5 A2,2 0 0 1 21.5,4.5 L21.5,19.5 A2,2 0 0 1 19.5,21.5 L4.5,21.5 A2,2 0 0 1 2.5,19.5 L2.5,4.5 A2,2 0 0 1 4.5,2.5 Z" android:fillColor="#E8EEFF" />
    <path android:pathData="M17.5,5.5 m-1.6,0 a1.6,1.6 0 1,0 3.2,0 a1.6,1.6 0 1,0 -3.2,0" android:fillColor="#4F7CFF" />
    <path android:pathData="M6.5,12 m-1.6,0 a1.6,1.6 0 1,0 3.2,0 a1.6,1.6 0 1,0 -3.2,0" android:fillColor="#4F7CFF" />
    <path android:pathData="M17.5,18.5 m-1.6,0 a1.6,1.6 0 1,0 3.2,0 a1.6,1.6 0 1,0 -3.2,0" android:fillColor="#4F7CFF" />
    <path android:pathData="M8.1,11.2 L15.9,6.3 M8.1,12.8 L15.9,17.7" android:strokeColor="#4F7CFF" android:strokeWidth="1.8" android:strokeLineCap="round" android:fillColor="#00000000" />
</vector>
''',
"ic_mine_receive.xml": '''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="30dp" android:height="30dp" android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="M4.5,2.5 L19.5,2.5 A2,2 0 0 1 21.5,4.5 L21.5,19.5 A2,2 0 0 1 19.5,21.5 L4.5,21.5 A2,2 0 0 1 2.5,19.5 L2.5,4.5 A2,2 0 0 1 4.5,2.5 Z" android:fillColor="#E8EEFF" />
    <path android:pathData="M12,5 L12,14.5 M8.2,10.8 L12,14.6 L15.8,10.8" android:strokeColor="#4F7CFF" android:strokeWidth="2" android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000" />
    <path android:pathData="M5.5,16 L5.5,18 A1.5,1.5 0 0 0 7,19.5 L17,19.5 A1.5,1.5 0 0 0 18.5,18 L18.5,16" android:strokeColor="#4F7CFF" android:strokeWidth="2" android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000" />
</vector>
''',
"ic_mine_dlink.xml": '''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="30dp" android:height="30dp" android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="M4.5,2.5 L19.5,2.5 A2,2 0 0 1 21.5,4.5 L21.5,19.5 A2,2 0 0 1 19.5,21.5 L4.5,21.5 A2,2 0 0 1 2.5,19.5 L2.5,4.5 A2,2 0 0 1 4.5,2.5 Z" android:fillColor="#E8EEFF" />
    <path android:pathData="M10,13.5 a4,4 0 0 0 5.66,0.54 L17.2,12.5 a4,4 0 0 0 -5.66,-5.66 L10.4,8" android:strokeColor="#4F7CFF" android:strokeWidth="1.9" android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000" />
    <path android:pathData="M14,10.5 a4,4 0 0 0 -5.66,-0.54 L6.8,11.5 a4,4 0 0 0 5.66,5.66 L13.6,16" android:strokeColor="#4F7CFF" android:strokeWidth="1.9" android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000" />
</vector>
''',
"ic_mine_recycle.xml": '''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="30dp" android:height="30dp" android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="M4.5,2.5 L19.5,2.5 A2,2 0 0 1 21.5,4.5 L21.5,19.5 A2,2 0 0 1 19.5,21.5 L4.5,21.5 A2,2 0 0 1 2.5,19.5 L2.5,4.5 A2,2 0 0 1 4.5,2.5 Z" android:fillColor="#E8EEFF" />
    <path android:pathData="M5,7 L19,7 M9.5,7 L9.5,5.2 A1.2,1.2 0 0 1 10.7,4 L13.3,4 A1.2,1.2 0 0 1 14.5,5.2 L14.5,7 M17.5,7 L16.8,18.4 A1.8,1.8 0 0 1 15,20 L9,20 A1.8,1.8 0 0 1 7.2,18.4 L6.5,7" android:strokeColor="#4F7CFF" android:strokeWidth="1.8" android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000" />
    <path android:pathData="M10.2,10.5 L10.2,16.5 M13.8,10.5 L13.8,16.5" android:strokeColor="#4F7CFF" android:strokeWidth="1.6" android:strokeLineCap="round" android:fillColor="#00000000" />
</vector>
'''
}
for name, content in icons.items():
    write("app/src/main/res/drawable/" + name, content)

print("ALL OK")
