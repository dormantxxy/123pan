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
    // 取直链必须走 /b/ 前缀：/a/ 是老通道，实测对任何文件都回 5113「自用下载流量不足」（假报，
    // 账号额度是满的）；/b/ 同一 body 同一 token 直接回 code=0 + DownloadUrl。
    const val download = "https://api.123pan.cn/b/api/file/download_info"
    const val batchDownload = "https://api.123pan.cn/b/api/file/batch_download_info"
    const val mkdir = "https://api.123pan.cn/b/api/file/upload_request"
    const val move = "https://api.123pan.cn/b/api/file/mod_pid"
    const val uploadComplete = "https://api.123pan.cn/b/api/file/upload_complete/v2"
    const val s3Repare = "https://api.123pan.cn/b/api/file/s3_repare"
    const val s3Parts = "https://api.123pan.cn/b/api/file/s3_list_upload_parts"
    const val s3Auth = "https://api.123pan.cn/b/api/file/s3_upload_object/auth"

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
