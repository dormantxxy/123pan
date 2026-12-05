package com.pan.mobile.net

/**
 * 接口表 —— 逐条搬自原版 WebView 工程 assets/app.js 的 `var API = {...}`。
 *
 * 注意：signIn / vcodeSignIn / qr* 在 login.123pan.com（不带 token）；
 *       业务接口在 api.123pan.cn；短信发码在 user.123pan.cn。
 */
object Api {

    // ---- 文件 ----
    const val list = "https://api.123pan.cn/b/api/file/list/new"
    const val rename = "https://api.123pan.cn/a/api/file/rename"
    const val trash = "https://api.123pan.cn/a/api/file/trash"
    const val trashDeleteAll = "https://api.123pan.cn/a/api/file/trash_delete_all"
    const val trashDelete = "https://api.123pan.cn/a/api/file/delete"
    // 取直链走 /b/ 前缀（老 /a/ 通道会假报 5113）。body 必须带全
    // FileName / Size / Etag / S3KeyFlag，缺任一项服务端会先回 400「请输入xxx」。
    const val download = "https://api.123pan.cn/b/api/file/download_info"
    const val batchDownload = "https://api.123pan.cn/b/api/file/batch_download_info"
    const val mkdir = "https://api.123pan.cn/b/api/file/upload_request"
    const val move = "https://api.123pan.cn/b/api/file/mod_pid"
    const val uploadComplete = "https://api.123pan.cn/b/api/file/upload_complete/v2"
    const val s3Repare = "https://api.123pan.cn/b/api/file/s3_repare"
    const val s3Parts = "https://api.123pan.cn/b/api/file/s3_list_upload_parts"
    const val s3Auth = "https://api.123pan.cn/b/api/file/s3_upload_object/auth"

    // ---- 下载流量 / 权益 ----
    /** 下载前流量预检：{"Fids":[fileId]} → balance / isTrafficExceeded / isBlocked */
    const val trafficCheck = "https://api.123pan.cn/api/file/download/traffic/check"
    /** 账号权益清单（自用下载流量余额等） */
    const val userBenefit = "https://api.123pan.cn/api/v2/user/benefit"

    // ---- 每日任务（看广告领流量） ----
    const val taskList = "https://api.123pan.cn/api/task/list"

    // ---- 用户 ----
    const val userInfo = "https://api.123pan.cn/b/api/user/info"

    // ---- 分享 ----
    const val shareCreate = "https://api.123pan.cn/a/api/share/create"

    // ---- 登录 ----
    const val signIn = "https://login.123pan.com/b/api/user/sign_in"
    const val vcodeSignIn = "https://login.123pan.com/b/api/user/sign_in"
    const val qrGenerate = "https://login.123pan.com/api/user/qr-code/generate"
    const val qrResult = "https://login.123pan.com/api/user/qr-code/result"

    /** 短信验证码（官方 obtainVCode） */
    const val getVcode = "https://user.123pan.cn/api/user/get_vcode"
}
