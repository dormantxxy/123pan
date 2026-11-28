package com.pan.mobile.net

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * 下载通知 —— 对应原版 DownloadService 的通知栏进度
 *
 * 单通道「pan_download」，共用一条通知（id = NOTIFY_ID）汇总所有下载任务：
 *   进行中 → 进度条 + 「N 个任务下载中」+ 百分比
 *   全部结束 → 「下载完成」/「N 个任务失败」
 * 点击通知回到 MainActivity。
 */
object Notify {

    private const val CHANNEL_ID = "pan_download"
    private const val CHANNEL_NAME = "下载"
    private const val NOTIFY_ID = 0x1234
    /** 是否曾经有进行中的任务（用于「完成」只提示一次；启动时不再重复显示） */
    private var hadActive = false

    private fun channel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
            description = "显示文件下载进度"
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun builder(ctx: Context): Notification.Builder {
        channel(ctx)
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(ctx, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(ctx)
        }
        b.setSmallIcon(android.R.drawable.stat_sys_download)
        b.setWhen(System.currentTimeMillis())
        b.setOnlyAlertOnce(true)
        try {
            val i = Intent().apply {
                setClassName(ctx.packageName, "com.pan.mobile.MainActivity")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            else PendingIntent.FLAG_UPDATE_CURRENT
            b.setContentIntent(PendingIntent.getActivity(ctx, 0, i, flags))
        } catch (ig: Throwable) {
            // 忽略
        }
        return b
    }

    /** 根据当前下载列表刷新通知（对应原版的实时进度通知） */
    fun update(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val tasks = Tasks.downloads()
            val active = tasks.filter { it.running }
            val failed = tasks.count { it.st == Tasks.St.FAILED }
            val done = tasks.count { it.st == Tasks.St.DONE }
            if (tasks.isEmpty()) {
                hadActive = false
                nm.cancel(NOTIFY_ID)
                return
            }
            val app = ctx.applicationContext
            if (active.isNotEmpty()) {
                hadActive = true
                var total = 0L
                var got = 0L
                active.forEach {
                    if (it.size > 0) {
                        total += it.size
                        got += it.done
                    }
                }
                val pct = if (total > 0) ((got * 100) / total).toInt() else 0
                val cur = active.first()
                val b = builder(app)
                    .setContentTitle(if (active.size == 1) cur.name else active.size.toString() + " 个任务下载中")
                    .setContentText(
                        PanPercent.text(cur, pct)
                    )
                    .setProgress(100, pct, total <= 0)
                    .setOngoing(true)
                nm.notify(NOTIFY_ID, b.build())
            } else {
                // 只在「进行中 → 全部结束」那一刻提示一次；之后（含每次进 App）不再重复显示
                if (hadActive) {
                    hadActive = false
                    val b = builder(app)
                        .setContentTitle(if (failed > 0) "下载结束（$failed 个失败）" else "下载完成")
                        .setContentText("已完成 $done 项")
                        .setOngoing(false)
                        .setAutoCancel(true)
                        .setProgress(0, 0, false)
                    nm.notify(NOTIFY_ID, b.build())
                } else {
                    nm.cancel(NOTIFY_ID)
                }
            }
        } catch (ig: Throwable) {
            // 忽略通知异常（无权限/渠道被禁用等）
        }
    }

    fun cancel(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIFY_ID)
        } catch (ig: Throwable) {
            // 忽略
        }
    }

    /** 前台服务 startForeground 需要的占位通知（随后由 update() 覆盖为实时进度） */
    fun startNotification(ctx: Context): Notification {
        channel(ctx)
        return builder(ctx)
            .setContentTitle("下载")
            .setContentText("准备中...")
            .setOngoing(true)
            .setProgress(100, 0, true)
            .build()
    }
}

/** 通知副标题文案 */
private object PanPercent {
    fun text(t: Tasks.Task, overall: Int): String {
        val size = if (t.size > 0) t.size.toDouble() else 0.0
        val pct = if (size > 0) ((t.done * 100) / t.size).toInt() else overall
        val speed = if (t.speed > 0) "  " + com.pan.mobile.model.PanFile.fmtSize(t.speed) + "/s" else ""
        return pct.toString() + "%" + speed
    }
}
