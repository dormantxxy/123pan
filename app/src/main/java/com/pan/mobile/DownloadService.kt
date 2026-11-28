package com.pan.mobile

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.pan.mobile.net.Notify

/**
 * 下载前台服务 —— 对应旧版 DownloadService。
 * 下载进行中提升进程优先级，通知由 net/Notify 统一刷新；全部结束时停止服务。
 */
class DownloadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching { startForeground(0x1234, Notify.startNotification(this)) }
        Notify.update(applicationContext)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Notify.cancel(applicationContext)
        super.onDestroy()
    }
}
