# 交接：跨盘【移动云盘 / 天翼云盘 / 百度网盘】修复提示词（给下一个窗口）

> 目标：把移动云盘、天翼云盘、百度网盘的【解析 + 下载】修到可用。
> 工程：`/storage/emulated/0/MobiCode Studio/Projects/PanNative`（包名 `com.pan.mobile`，Kotlin 原生）
> 构建：`sh build.sh`（产物 `build/123pan-mobile-<ver>.apk`，版本号自动 +1；kotlinc 报错会终止构建，看 `build/build_<n>.log`）
> 当前最新包：`build/123pan-mobile-1.7.547.apk`（548 构建进行中）

## 0. 铁律（用户明确要求）
1. **不要再新增页面**（不要加 Activity / WebView 流程）；现有 `ui/AuthCaptureActivity.kt` 保留但不要扩展成新页面方案。
2. **用抓包工具把协议搞实**再写代码：ProxyPin（`mcp__pro__*`）+ 内置浏览器/CDP（`mcp__web__browser_open` / `network_cdp_requests` / `network_get` / `debugger_runtime_evaluate`）。
3. 每轮先沟通，不要埋头苦干；**构建要等用户下令**。
4. 用户自测提示里的括号诊断信息（`account=`、`errno=`、`res_code=`、`shareId=`）就是给排障用的，别删。

## 1. 已确认可用（别动）
- 识别/深链：`net/CrossPan.kt`（detect/candidates/displayName/openDir/downloadUrl 路由）
- 夸克/UC：`net/CrossPan.kt` 内置实现（分享码即凭证，无需登录）→ 正常
- 蓝奏云：`net/LanzouPan.kt`（解析）+ `net/LanzouFetch.kt`（下载过 WAF，acw_sc__v2）→ 正常
- 传输页/标签：`ui/TransfersFragment.kt`（`diskTag` 蓝色小标签）
- 下载头分支：`net/Tasks.kt`（`t.disk` = lanzou/mcloud/189/baidu 各自 headers）

## 2. 移动云盘（`net/McloudPan.kt`）
**协议（照网页版真包，已用 CDP 抓到）**
- 端点：`https://share-kd-njs.yun.139.com/yun-share/richlifeApp/devapp/IOutLink/getOutLinkInfoV6`（列目录）
       `.../IOutLink/dlFromOutLinkV3`（取直链）
- 加密：**AES-128-CBC/PKCS7，key `PVGDwmcvfs1uV3d1`，随机 16 字节 IV 前置再 Base64**（请求体与响应体都是）
- 请求头（真包，**没有 mcloud-sign**）：
  `Authorization: Basic base64("pc:手机号:token")`、`Content-Type: application/json;charset=UTF-8`、
  `hcy-cool-flag: 1`、`x-DeviceInfo: ||3|12.27.0|||||chrome 120.0.0.0|0X0|zh-cn|||`、`x-MM-Source: 0002`、
  `x-huawei-channelSrc: 10245500`、`Referer: https://yun.139.com/`、移动端 Chrome UA
- Body 模板：
  `{"getOutLinkInfoReq":{"account":"<手机号>","linkID":"<分享码>","passwd":"","caSrt":0,"coSrt":0,"srtDr":1,"bNum":1,"pCaID":"root","eNum":200},"commonAccountInfo":{"account":"<手机号>","accountType":1}}`
- 响应：`data.caLst`(文件夹) / `data.coLst`(文件)；直链 `data.redrUrl|downloadUrl|url`
**已知 bug / 待验证**
1. **账号提取曾是错的**（把 base64 文本拿去正则，抽出了时间戳 17922777304 / 17922791295 → 服务端报“功能参数值非法”“查询不到用户信息”）。已修：`accountOf()` 只解析 **base64 解码后** 的 `pc:手机号:token` 第二段，解不开就返回空并给明确提示。→ **让用户重新粘贴一次 Authorization 验证**（真包里的真账号形如 `19533774514`）。
2. 若仍报“功能参数值非法”：把 App 发出的请求头再与上面真包逐项对比（当前实现已按真包对齐并删掉了从 JxPan 抄来的 `Mcloud-*`/`Caller`/`X-M4c-*`）。
3. 取直链后 CDN 下载走 `Tasks` 的 mcloud 分支（移动端 UA + `Referer: https://yun.139.com/`，不带 Cookie）。

## 3. 天翼云盘（`net/EcloudPan.kt`）
**已确认**
- `POST https://api.cloud.189.cn/open/share/getShareInfoByCodeV2.action?shareCode=<码>&noCache=<r>` → `res_code:0`，字段：
  `fileId / fileName / fileSize / fileType / isFolder / needAccessCode / shareMode / creator...`（**响应里没有 shareId**）
  且会下发匿名会话 Cookie（`COOKIE_LOGIN_USER`），要合并保存。
- 取直链两套要求（实测报错原文）：
  - `https://api.cloud.189.cn/open/file/getFileDownloadUrl.action` → `InvalidArgument: date/signature is null`（要 `Date` + `Signature`，即 App 签名：`hmacSha1(sessionSecret, "SessionKey=..&Operate=GET&RequestURI=..&Date=..")`）
  - `https://cloud.189.cn/api/open/file/getFileDownloadUrl.action?fileId=&dt=1&shareId=` → `InvalidSessionKey: cookieUserSession is null`（要**登录态 Cookie**）
- H5 分享页（匿名可用）：`https://h5.cloud.189.cn/share.html#/t/<码>`；单文件分享只会调 `getShareInfoByCodeV2`，**不会调列目录**。
**已知 bug / 下一步**
1. **文件夹分享列目录失败**：`listShareDir.action`（`shareId=<分享码>&fileId=<fileId>&shareMode=1&isFolder=true&iconOption=5&pageSize=200&pageNum=1&accessCode=`）→ `res_code=InvalidArgument / InternalError`。怀疑 **shareId 不该用分享码**（H5 页面用的可能是另一个数字 id）或参数名不同。
   **修复办法（用抓包）**：让用户给一个**天翼文件夹分享链接**，用内置浏览器打开 `h5.cloud.189.cn/share.html#/t/<码>`，用 `network_cdp_requests(urlFilter="189.cn")` 抓它自己的 `listShareDir` 请求，照参数 1:1 复刻；再抓它点「下载」时的取链接口（含必要 Cookie/签名）。
2. 提取码：`needAccessCode=1` 且未填时已给明确提示（不要把空提取码丢给接口）。
3. 登录态获取：`ui/AuthCaptureActivity.kt` 的 189 分支会读 `CookieManager` 的 `cloud.189.cn` / `m.cloud.189.cn` / `api.cloud.189.cn` 合并保存；用户反馈“始终没读到”，需实测确认是在**我们页面里**登录（App/浏览器里的登录态不共享）。若确实拿不到，改为让用户手动粘贴 Cookie（`cookieUserSession`/`COOKIE_LOGIN_USER`）。

## 4. 百度网盘（`net/BaiduPan.kt`）
**已验证的 Web 协议（内置浏览器实测 errno:0）**
- 分享信息：`GET https://pan.baidu.com/api/shorturlinfo?web=5&app_id=250528&channel=chunlei&clienttype=5&shorturl=<带开头1的码>&requestSource=extract-new` → `shareid / uk`（**无需 csign**）
- **列目录（可用）**：`GET https://pan.baidu.com/share/list?web=5&app_id=250528&channel=chunlei&clienttype=5&desc=1&showempty=0&page=1&num=200&order=time&shorturl=<**去掉开头 1** 的码>&root=1[&dir=/子目录]`
  → `list[]` 每项含：`server_filename / size / isdir / fs_id / md5 / path / dlink / thumbs / picdocpreview`
- 提取码：`POST /share/verify?surl=&csign=&bioc=1...`（`csign` 来源未解）；实测不带 csign 返回 `errno:105`。**替代做法**：先用「登录」页打开分享页（带 `?pwd=`）让网页自己校验，Cookie 里落 `BDCLND`，之后 `/share/list` 裸调即可（实测成功）。
- 登录页 URL：`https://pan.baidu.com/disk/home` 能显示登录（1.7.535 实测）；`https://pan.baidu.com/` 会**白屏**（已改回 disk/home）。
**“改名 .txt 走预览通道绕过限速”（用户要求，照官方抓包）**
- 官方 App 取链：`POST https://d.pcs.baidu.com/rest/2.0/pcs/file?app_id=250528&method=locatedownload&check_blue=1&es=1&esl=1&path=<路径或md5>&fid=<uk>-250528-<fs_id>&dstime=&rt=sh&sign=&expires=8h&sh=1&ver=4.0&dtype=1&err_ver=1.0&ehps=1&eck=1&version=2.2.91.74&time=&rand=&devuid=&channel=0&version_app=12.1.3&apn_id=0_-1&freeisp=0&queryfree=0&cuid=&use=<0|1>`
  Headers：`Cookie: BDUSS=…; STOKEN=…`、`User-Agent: netdisk;P2SP;2.2.91.74;netdisk;12.1.3;…`、**`Content-Length: 1`（body 是一个空格）**
  → `{"urls":[{"url":"https://appall0X.baidupcs.com/file/…&fin=<名>&size=<字节>…"}]}`
- **关键：只有文本类（.txt）能走预览通快速道**。所以流程：
  1) `/share/transfer`（转存到 `/来自分享`）需要 BDUSS
  2) `/api/filemanager?opera=rename...` 把文件**改名加 `.txt`**
  3) `locatedownload`（`path=/来自分享/xxx.txt`、`use=1`）拿 CDN 直链
  4) 云端**立刻 rename 回原名**；本地仍按**真实文件名**落盘
- 当前实现已按此写（`BaiduPan.downloadUrl` 非 txt 必走此路；失败会明确告诉你哪一步失败：转存/改名/取链）。**待验证**：用户上次反馈“没走 txt 逻辑/还是慢”——很可能是**没登录**（只有 BDCLND），此时会直接提示“必须登录”；若已登录仍失败，请看提示里的步骤名，并用抓包对照 `transfer`/`rename` 的 errno。
- CDN 403：之前带 Cookie + 错误 UA 被拒；现已改为**不带 Cookie + 桌面 UA + Referer pan.baidu.com**。

## 5. 排查工具箱（实测可用）
- ProxyPin：`mcp__pro__get_request_list(domain=…)`、`search_requests(urlKeyword=…)`、`get_request_detail(requestId=…)`（能看请求头/体；但 App 侧有 SSL Pinning 时可能抓不到）。
- 内置浏览器 + CDP（当前已 attach）：
  - 打开页面：`browser_open`；等待：`browser_wait`
  - 看请求：`network_cdp_requests(urlFilter="IOutLink")`（带 postData/initiator）；取详情/头：`network_get(entryId)`
  - **在页面里直接调接口做实验**：`debugger_runtime_evaluate(awaitPromise=true, expression="(async()=>{const r=await fetch(URL,{credentials:'include'});return r.status+' '+(await r.text()).substring(0,300)})()")`
  - 取响应体：`network_get_response_body(requestId=…)`
- 设备终端 curl 是坏的（`SSL_get_ex_new_index` 链接失败），别指望它；Shizuku 服务时开时关，装机验证前让用户启动。

## 6. 构建/踩坑速记
- `sh build.sh` → `build/123pan-mobile-<ver>.apk`；日志 `build/build_<n>.log`；kotlinc ~2-3 分钟。
- **Kotlin 块注释会嵌套**：文档注释别写 `/**` 结尾（曾把后面 5 个函数吞掉）。
- 字符串里的正则别手写 `\"?` 这种转义，用**原始字符串** `Regex(""""$k"\s*:\s*"?([0-9A-Za-z_-]+)""")`。
- `LinearLayout(this).apply{ … Bars.statusBarHeight(this) … }` 里的 `this` 是 LinearLayout → 先取变量。
- 新用到的控件要**导入或全限定**（`android.widget.ImageView`）。
- 一批多处编辑若报 `FILE_TEXT_MATCH_NOT_FOUND` 会整批回滚，需重发。

## 7. 建议的修复顺序（先容易后难）
1. **移动云盘**：让用户重新粘贴 Authorization（有了账号提取修复）→ 若仍报错，把 `account=` 的真假与真包对比（真包账号形如 `19533774514`）。
2. **百度**：确认是否已登录（`BDUSS`）；非 txt 走 txt 快速通道并回传每一步失败原因；txt 直接 dlink。
3. **天翼**：抓一个**文件夹**分享的 H5 真实请求（listShareDir + 取链），照包复刻；登录态改手动粘贴 Cookie 也可。

---

## 8. 本轮（1.7.549 · 三大盘协议「实测修正」）

### 8.1 实测手法（以后别再猜协议）
- **天翼**：把 `h5.cloud.189.cn` 的 `share.*.js / 13 / 6 / 53 / vendor` 全部下载回来 grep 源码 → 接口与参数一清二楚；
  再用 CDP 抓真包验证。**关键：`api.cloud.189.cn` 现在所有请求都要签名头**（这就是之前 `InvalidArgument` 的根因）：
  - `AccessToken`（匿名时是**空串**）、`Timestamp`(ms)、`Sign-Type: 1`
  - `Signature = md5( 排序后的 "k=v" 用 & 拼接 )`，签名集合 = `{AccessToken, Timestamp} ∪ 请求参数`
  - 另有 `X-Request-ID`(32 hex)、`Referer: https://h5.cloud.189.cn/`、POST 用 `application/x-www-form-urlencoded`
  - 真包验证：`md5("AccessToken=&Timestamp=1792280630128&shareCode=abc123XYZ") == dd9afbf3317b92470ee08581101c6263` ✅
- **天翼接口（照 H5 1:1）**
  - `POST /open/share/getShareInfoByCodeV2.action` ~ `shareCode=<码>` → `shareId/fileId/fileName/isFolder/needAccessCode/shareMode`
  - `GET /open/share/listShareDir.action` ~ `uuid,shareId,fileId,shareMode,isFolder=true,iconOption=5,pageSize=30,pageNum=1[,accessCode]`
  - `GET /open/file/getFileDownloadUrl.action` ~ `fileId,dt=1,shareId` → `fileDownloadUrl`（**官网前端明确要求已登录**才给下载）
  - 网页版登录：**桌面 UA** 打开 `https://cloud.189.cn/web/main` → 跳 `open.e.189.cn` 免密登录页（实测可渲染）；
    登录后 `localStorage.accessToken` 就是签名要用的令牌（Cookie 只是附带）
- **移动云盘：分享解析完全免登录**（实测：不带 Authorization、`account` 传空串 → HTTP 200，desc=外链不存在 ⇒ 鉴权已过）
  - `POST share-kd-njs.yun.139.com/yun-share/richlifeApp/devapp/IOutLink/getOutLinkInfoV6`
  - AES-128-CBC/PKCS7，key `PVGDwmcvfs1uV3d1`，随机 16B IV 前置再 Base64（请求体与响应体同）
  - 网页版 Authorization 藏在 **Cookie `authorization`**（形如 `Basic base64("pc:手机号:token")`，长约 294）
- **百度**：登录页改用 `https://wappass.baidu.com/passport/?login&tpl=netdisk`（一键登录页，实测可渲染）；
  `pan.baidu.com/disk/home` 在移动 UA 下会跳 `wap/welcome`（welcome 页的登录按钮在 WebView 里点不动）

### 8.2 代码改动（1.7.549）
- `net/EcloudPan.kt` **重写**：签名请求 + 正确接口/参数；删除 H5 兜底；错误带 `res_code/res_message`；令牌失效自动回退匿名
- `net/McloudPan.kt` **重写**：匿名优先（不再强制 Authorization）；`accountOf` 宽容解析（`authorization=`/引号/URL 编码/无 padding）；
  失败信息回显 `linkID/account`
- `net/BaiduPan.kt`：非 txt 快速通道每一步带回 `errno + show_msg`；先 `api/create` 建 `/来自分享`；`bdstoken` 空时明确提示
- `ui/AuthCaptureActivity.kt` **重写**：**只加载 http(s)**（深链先规范化 —— 白屏根因就是 `loadUrl("mcloud://…")`）；
  顶栏「标题 + 刷新/保存/手动」**同高 48dp、垂直居中、同一行**；天翼用桌面 UA 且读 accessToken；百度开一键登录页；移动云盘读 Cookie/localStorage/XHR 钩子里的 authorization
- `net/CrossPan.kt`：新增 `tokenOf/setToken/kvGet/kvSet`；候选码兜底（`mcloud://sharelink`、`cloud189://…`、百度短码）
- `ui/PagesCross.kt`：移动云盘不再显示「登录」；识别失败时 toast 回显链接前 60 字（方便回传排查）
- 新增 **`build/chk.sh`**：只跑 kotlinc（不打包不签名），改完代码先跑它，1 分钟内发现语法错误

### 8.3 待用户回传（下一轮输入）
1. **天翼**：一个**真实的文件夹分享链接**（原样文本）—— 用来核对 `shareId/fileId` 与 `accessCode` 的实际形态
2. **移动云盘**：`mcloud://sharelink…` 的**原样文本** —— 现在会先规范化成 `https://yun.139.com/w/i/<id>`，要确认 linkID 抽对
3. **百度**：转存失败时新提示里的 `errno + show_msg` 原文（1.7.549 已把服务端原文带出来）


### 8.4 1.7.550 追加（装机验证后的收紧）
- 实测发现 App 的 WebView Cookie jar 里**已有天翼登录 Cookie**（`COOKIE_LOGIN_USER`，另有匿名 `JSESSIONID`）：
  - `AuthCaptureActivity` 不再拿 `SESSION` 当登录态（JSESSIONID 匿名也有，会误判）；只认 `COOKIE_LOGIN_USER=`；
  - 且**在登录页（open.e.189.cn）时不自动返回**，避免刚打开就"假装已采集"关掉；
  - `EcloudPan.downloadUrl`：有 Cookie 也允许试一次（不一定非要 accessToken），失败会把 `res_code/res_message` 带回来。
- 移动云盘：用户之前粘的 `cookie_mcloud` 其实是**无效 blob**（URL 编码的二进制），会被当 Authorization 发出去污染请求；
  现在**只有能解出手机号的 Authorization 才带上**（匿名本来就能解析），`McloudPan.accountOf` 改为公开并在保存时给出提示。
- 装机：1.7.549 + 1.7.550 均已 `pm install -r` 成功；启动无崩溃（crash buffer 0）。
- 已知限制：自动化点击不可用（Shizuku 无 INJECT_EVENTS；宿主窗口还会抢焦点），UI 交互仍需用户真机确认。


---

## 9. 本轮（1.7.551 · 天翼「复制链接 / 深链」按真链实测修通）

### 9.1 关键真相：shareId 来自 `checkAccessCode`，不在分享信息里
真链实测（`https://cloud.189.cn/t/u26V7vMzeEBz` 访问码 a5am，fileId=424952216549512748，单文件 apk）：
```
POST /open/share/getShareInfoByCodeV2.action  {shareCode}      → fileId/fileName/isFolder/needAccessCode/shareMode（**无 shareId**）
POST /open/share/checkAccessCode.action       {shareCode,accessCode}
     → {"res_code":0,"res_message":"成功","shareId":12415122592136}      ★shareId 只在这里出现
GET  /open/share/listShareDir.action
     ~ uuid + **shareId** + fileId + shareMode + **isFolder=true|false** + iconOption=5 + pageSize=30 + pageNum=1 [& accessCode]
     → 200 fileListAO{fileList:[{id,name,size,md5,…}]}
GET  /open/file/getFileDownloadUrl.action  ~ fileId + dt=1 [& shareId]
     → 匿名被拒：{"errorCode":"InvalidArgument","errorMsg":"date/accessToken/sessionKey/signature is null"}  ⇒ **下载必须登录**
```
- 缺 `shareId` → `InvalidArgument`；缺 `isFolder` → `InvalidArgument`；错访问码 → `checkAccessCode` 回 `success:false` 且无 shareId。
- 所以完整链路：`getShareInfoByCodeV2` → `checkAccessCode`(拿 shareId) → `listShareDir`（三个参数一个都不能少）。

### 9.2 代码改动（1.7.551）
- `net/EcloudPan.kt`：
  - 删掉「缺少 shareId 就报错」的错误拦截；新增 `shareIdOf()`（checkAccessCode，带内存 + prefs 持久化缓存 `sid_189_<code>`，因为取链可能发生在另一个会话/传输页）；
  - `listDir()` 必带 shareId/fileId/isFolder；`downloadUrl()` 有 Cookie 无 accessToken 时也试一次并把服务端原文带回来；
  - 新增 `pwdOf()`：从「复制链接」文本里抽访问码（访问码/访问密码/提取码/密码/pwd/password）；界面里没填也能自动带上。
- 深链解析：`shareCode()` 改为**参数优先**（`?code=`/`shareCode=`/`token=`/`surl=`），其次路径末段；新增噪音词过滤
  （share/sharing/webshare/sharelink/index/main/html/wap/web/home/open/download）；`resolve()` 里候选码若是噪音词就从源文本重抽。
- `ui/PagesCross.kt`：自动带入提取码的正则补上「访问码/访问密码/提取密码」（以前只认 提取码/密码 → 天翼的「访问码：a5am」会漏）。

### 9.3 仍受限（官方限制，非 bug）
- 天翼**取直链必须登录**（官网前端同样：没登录就 goLogin）。点「登录」→ 网页里本机号码免密登录（桌面 UA，1.7.550 起）→ 自动读 `localStorage.accessToken`。
- 移动云盘：列目录免登录可用；**取直链要鉴权**（用户实测报「IP鉴权失败/用户账号鉴权失败」）→ 也需在「登录」页登录一次拿网页 Cookie `authorization`。
- 百度：`bdstoken 为空` = BDUSS 过期 → 用新的「一键登录」页重新登录。


### 9.4 1.7.552（两个「自伤式」bug + 下载走对域）
实测发现 1.7.551 的两处错都出在自己代码：
1. **`checkAccessCode` 的成功判定写错**：访问码**正确**时响应里**没有 `success` 字段**（只有 `shareId`）；只有错误时才回 `success:false`。
   我原来要求 `success==true` → 正确访问码也被判失败。现改为「有 shareId 即成功」。
   （验证：`{"res_code":0,"res_message":"成功","shareId":12415122592136}` ← 正确；`{"res_code":0,...,"success":false}` ← 错误）
2. **取直链走错了域**：实测 **网页域** `https://cloud.189.cn/api/open/file/getFileDownloadUrl.action?fileId=..&dt=1&shareId=..`
   **只要登录 Cookie 就能回 `fileDownloadUrl`**（无需签名、无需 accessToken）；api 域那条才要签名+accessToken。
   现已改为「网页域优先（Cookie）→ api 域签名退路」。
   **端到端验证**：取链 → CDN `206 Partial Content`、`Content-Range: bytes 0-2047/62196`、前 4 字节 `PK\x03\x04` ✅
3. `AuthCaptureActivity`：既然不需要 accessToken，文案改为「天翼登录 Cookie 已保存（列目录/取链都用它）」。
4. 因此天翼的**唯一前置条件**：在 App 内「登录」页登录一次（拿 `COOKIE_LOGIN_USER` Cookie）；之后列目录（匿名签名）+ 取链 + CDN 下载全通。

> 顺带：App WebView 的 leveldb 里发现 h5.cloud.189.cn 存着一个**旧 accessToken**（`1860E659…`），但天翼下载不需要它 —— 别再去读它。


### 9.5 1.7.553（天翼登录页换成「登录入口端点」）
- **病根**：`cloud.189.cn/web/main` 的登录框是个 **iframe**（`cloud.189.cn/api/portal/loginUrl.action?redirectURL=…&browserId=…`），
  在手机屏上等于一片空白 → 用户「找不到登录按钮」。
- **改法**：天翼登录页直接加载 iframe 里那个端点：
  `https://cloud.189.cn/api/portal/loginUrl.action?redirectURL=https%3A%2F%2Fcloud.189.cn%2Fweb%2Fmain&defaultSaveName=3&defaultSaveNameCheck=uncheck`
  并用**移动 UA**（实测渲染出「扫码登录 / 账号登录 / 短信验证登录」，输入框 320×44 的移动版布局）。
- 天翼不再需要桌面 UA（之前那套是为了硬开 /web/main）。
- **深链 `code=15D8E5D0FE8757F46667E7345C95B28B` 结案**：用网页版打开同一个码（`cloud.189.cn/web/share?code=…`）
  官网自己也是 **400 ShareInfoNotFound**；我们用签名接口同样 400，而有效码返回 200 ⇒ **该分享已失效，不是解析 bug**。
  （这条顺带证明了：这类 32 位 hex 码就是 shareCode 本体，直接进 getShareInfoByCodeV2 即可。）


---

## 10. 本轮（1.7.554 · 移动云盘取链鉴权 + 深链多候选；天翼深链多候选）

### 10.1 移动云盘「取链失败：IP鉴权失败/用户账号鉴权失败」
- 结论：移动云盘**列目录可以匿名**，但**取直链（dlFromOutLinkV3）必须登录态**——网页版就是拿 Cookie `authorization`
  （形如 `Basic base64("pc:手机号:token")`，长度 ~294）当 `Authorization` 头发出去的。
- 改动：
  - 跨盘页**恢复显示「登录」按钮**（之前因为"列目录免登录"把按钮藏了，结果用户没法登录 → 取链必然失败）；
  - 取链失败且服务端 desc 含「鉴权」时，提示追加「（取链需要登录：点右上角「登录」登录一次）」；
  - 「登录」页走移动云盘网页版（`https://yun.139.com/m/` 或分享页 `/w/i/<id>`），一键登录依赖**移动认证**，
    实测该 SDK 需要**蜂窝网络**（页面文案：请关闭 WiFi，在 4G/5G 下用）——用户需关 WiFi 才能一键登录。

### 10.2 深链 `linkID=sharelink` 的真相
- `mcloud://sharelink/xxxx` 里的 `sharelink` 是**路径名**，旧正则把第一个路径段当成了分享码。
- 现在两家的解析都是：**参数优先**（`linkID/linkId/id/code/surl/token`）→ 网页路径（`/w/i/<id>`、`/t/<code>`）→ 深链路径末段，
  并统一加了噪音词过滤（sharelink/outlinks/launch/index/html/wap/web/home/…）。
- 更进一步：`McloudPan.resolve` / `EcloudPan.resolve` 都改成**多候选依次尝试**（最多 4 个），
  一个候选返回「外链不存在/分享不存在」就自动换下一个；全部失败时提示会列出「已试 A/B/C」。

### 10.3 天翼 32 位 hex 深链码的结论（再次验证）
- `code=3C54BFE414BF47C15C906E670D1678E8`：用官网网页版打开同类链接（`cloud.189.cn/web/share?code=…`）官网自己也是
  **400 ShareInfoNotFound**；我们用同一接口（V2）同样 400，而有效码 200 ⇒ **分享已失效**。
- 抓包（官方客户端 v8.7.2）显示：App 取链走的是 `api.cloud.189.cn/getFileDownloadUrl.action?fileId=…&dt=1&shortUrl=false&shareId=…&flag=1`
  （App 私有登录态）；而网页版那句"用APP下载"其实是**网页先把 shareId+fileId 解析好**，再桥接给客户端：
  `https://h5.cloud.189.cn/m.html?go=openShareFile&account=&action=download&shareId=…&fileId=…&name=…&size=…&md5=…&blank=true`
  —— 所以 App 并没有"解析那个 hex 码"的能力，那条链接确实已废。
- App 深链页的真实形态（抓包可见）：`https://h5.cloud.189.cn/share.html#/t/<码>?appId=cloud&paras=<96hex>&sign=<40hex>`。


---

## 11. 1.7.563 回撤记录 + 百度直链「短命」实测结论

### 11.1 实测结论（重要）
- 百度 CDN 直链（预览通道 `use=1`）**是分钟级短命的**：同一 URL
  - 刚取到时：`206 Partial Content` ✅
  - 过 ~20~30 分钟：`403 {"error_code":31326,"error_msg":"user is not authorized, hitcode:104"}`
    （桌面 UA 则是 `403 31362 sign error`）
- **账号没有被风控**：当场重新取链的文件（`/lib.zip`）预览/普通通道都立即 206 ✅
- 推论：**任务排队久了、或点旧任务「重试/继续」（用的是存下来的旧 URL）→ 必然 403/404**
  （`Tasks.load()` 对未完成任务是置为暂停的，旧 URL 已废）

### 11.2 1.7.563 曾做的改动（已按用户要求**完整回撤**）
- `BaiduPan`：`prepared`（fsid→已就绪 .txt 路径）快速重取链、`queueRestore/flushRestores`（下载完再改回原名）
- `Tasks`：`entry/relink` 字段、下载开始时自动重取链、403/404 自动重取链重试、跨盘 entry 持久化（重试也能重取链）
- `PagesCross`：`enqueueCross` 传 entry
→ 回撤后源码与 1.7.562 一致（grep 校验：`freshCrossUrl/flushRestores/prepared[ / t.relink` 均 0 命中），
  设备已 `pm install -r -d` 装回 **1.7.562**。

### 11.3 下次继续攻 403 的建议
- 让用户开着 **ProxyPin** 点一次下载，然后 `mcp__pro__search_requests(urlKeyword="baidupcs")` 看那条真实请求的
  status/响应体（能直接分辨 31326 风控 / 31362 sign / 31066 not exist），比盲改有效。

