# 123云盘 App — 原生迁移进度

> **给下一个窗口**：先读本文件，从「当前任务」继续。**每完成一项打勾并更新本文件**。
> 目标（用户明确要求）：**用原生代码一比一复刻旧 WebView 工程的 UI 与功能**。
> 底栏模块（LiquidGlassTabBar）**用户要求先不动**。

## 0. 路径速查

| 项 | 路径 |
|---|---|
| 原生工程（MobiCode Studio） | `/storage/emulated/0/MobiCode Studio/Projects/PanNative` |
| 构建脚本 | 同上 `build.sh`（8 步流水线，约 50~120s，**run_command 常超时但后台会继续**） |
| 依赖目录 | 同上 `deps/{jars,res,services,libs.txt,rpackages.txt}` |
| 旧 WebView 版（**源码是唯一标准**） | `/storage/emulated/0/MobiCode Studio/Projects/123pan-mobile-app/123pan-mobile-app-main` |
| 旧版 UI 源码 | 同上 `app/src/main/assets/{index.html,app.js,style.css,appicons.js}` |
| **旧版原生可复用件（已移植）** | 同上 `app/src/main/java/com/pan/mobile/{Image,Video,Text}PreviewActivity.java`、`UploadManager.java`、`DownloadService.java`、`PanProvider.java`、`CrossPan.java` |
| 产物 | `<工程>/build/123pan-mobile-<ver>.apk` |
| 包名 | `com.pan.mobile` |

## 1. 环境事实

| 项 | 值 |
|---|---|
| 设备 | **Android 12 (API 31)**，arm64，1080×2356（截图 2400），density 440（**2.75×**） |
| JDK | `$F/extensions/mobicode.tool.apktool/3.0.3/payload/lib/jvm/java-21-openjdk/bin` |
| build-tools / android.jar | `$F/sdk/build-tools/34.0.0`、`$F/sdk/platforms/android-34/android.jar` |
| d8 | `$F/r8.jar`（**必须用**） |
| keystore | `$F/pan.keystore`（123456 / alias pan） |
| Shizuku | ✅ root；可 `pm install`/`am start`/`uiautomator dump`/`screencap`，**但 `input` 注入被拒（无 INJECT_EVENTS）** |

> `$F` = `/data/user/0/cn.chengnm.mobicode/files`；`$F/panproj` 是工程的**无空格 symlink**（build.sh 依赖它）
> **换算：1 CSS px ≡ 1 dp**。旧版 CSS 里的 px 直接当 dp 用。

## 2. 技术决策

| 决策 | 选择 |
|---|---|
| UI | 原生 View 代码构建，全部照 `style.css` 逐值复刻（无 layout XML） |
| 语言 | 新代码全部 Kotlin（kotlinc 在 javac 之前跑，**Kotlin 不能引用同名 .java**；旧 Java 件已改写成 .kt） |
| 底栏 | 沿用 `LiquidGlassTabBar` 库 + `post{}` 遍历微调（**用户要求暂不动**） |
| 图标 | SVG 带滤镜 → VectorDrawable 不支持 → 彩色图标用 PNG；纯线条图标手写 vector |
| 状态栏 | 颜色 = 当前页顶部颜色（原版 JS 下发 `#topbar` 背景色）；**不做 edge-to-edge**（原版 WebView 也在状态栏之下） |

## 3. 进度清单

### 阶段 0/1：地基 + 框架 ✅
- [x] 依赖解析 / build.sh / 首次装机不崩
- [x] 单 Activity + Fragment 容器 + 3 tab
- [x] 底栏按 CSS 复刻（宽 75%、高 64dp、圆角 31dp、图标 23dp、文字 11sp、下移 2dp、气泡也下移 2dp）

### 阶段 2：网络层 + 登录 ✅
- [x] `net/Session.kt`、`net/ApiClient.kt`（双请求头）、`net/Api.kt`、`net/PanApi.kt`
- [x] 账号密码登录可用；未登录自动跳登录页
- [ ] 短信验证码登录（需网易易盾 SDK）

### 阶段 3：文件页 ⏳
- [x] 列表 + 下拉刷新 + 空态 + 图标映射 + 体积格式化
- [x] **顶栏 `#topbar`**（搜索栏模式；`ui/TopBar.kt`，尺寸严格照 CSS）+ 顶栏搜索已接通 `PanApi.fileList(keyword)`
- [x] 底部悬浮工具栏（整理/上传/新建/去重）+ 长按主页显示 + 列表上下滑收放
- [x] 多选整理栏（全选/取消/复制/删除/下载/移动）
- [x] 长按菜单（8 项：下载/分享/重命名/详细信息/移动/复制/删除/去重）
- [x] 重命名 / 删除 / 新建文件夹 / 详细信息（`ui/Dialogs.kt`）
- [x] 双击主页回主目录、列表项卡片（圆角 22dp、间距 3px、勾选圆点叠图标右上）
- [ ] **上传**（需移植 `UploadManager.java` + SAF 选择器）
- [ ] 移动 / 复制（需文件夹选择器 `#move-picker`）
- [ ] 分享（`API.shareCreate`）
- [x] **`#sort-pop` 排序面板 1:1**（`ui/SortPanel.kt`）：`.sort-card` 宽 178 / padding 12 / radius 16 / 玻璃底；
      `.sort-card-title` 12px muted；`.sort-opt` padding 8 10 radius 10 14px（active 底 `rgba(79,124,255,.16)` + ✓）；
      `.sd-btn` flex1 h32 radius10 13px（active 主色白字）；排序偏好持久化 `pan_sort`(by/dir/grid)，
      点 `#sort-btn` 锚定在按钮下方弹出。**实测卡宽 154 内宽 + 定位均与源码一致**
- [x] **`#files-header` 1:1**：白底 / padding 0 16 4 / 圆角 0 0 20 20；`.crumb` 13px padding 2 8 radius 6
      （active 加粗），`#path-display` 胶囊 11px padding 2 10 radius 12 h23，`#sort-btn` 25×25 radius 8 margin-left 16
- [x] 排序真正生效：`PanApi.fileList(orderBy=..., orderDir=...)`
- [ ] 去重（`dedupeStart`）
- [ ] 列表 / 平铺切换（`.file-card.grid-card`：图标 46、名称 12px 居中两行、meta 11px；`#file-list.grid` 网格列数待核）
- [ ] 搜索摘要行 `#search-summary`（「搜索共 N 项」+ 右侧 25×25 排序按钮）—— 框架已留（summaryText）

### 阶段 4：传输页 ✅ UI 已 1:1
- [x] `net/Tasks.kt`：**真实下载任务队列**（暂停/继续/Range 断点续传/取消，MediaStore 落盘系统「下载」目录）
- [x] **`#view-transfers` 1:1**：padding 0 16 108；`.transfer-tabs`（bg #F6F8FC/radius12/padding3/margin12 0/border1）
      + `.tt-indicator` 白药丸宽 (100%-6)/3 位移 300ms + 三 tab（padding 9 0 / 14px，选中 #4F7CFF 粗体）
- [x] **`.transfer-card` 1:1**：padding 12 14 / radius22 / 图标容器44（素材42，按扩展名）、名称15px/500、
      meta 12px muted、`.transfer-progress` h3 圆角2（渐变填充，完成绿 #22A45C、失败红 #E74C3C）、
      右侧按钮 h28 radius14 12px/600
- [x] **`#offline-panel` 1:1**：`.offline-tip` 13px、`.offline-input` h96 radius10、`.offline-go` h44 radius10 主色、
      `.offline-result`、`.offline-done-head`（刷新胶囊 #E8EEFF）
- [x] 实测：三 tab 均分（52–377 / 377–702 / 702–1028px）+ 顶栏居中标题「下载」
- [ ] 上传任务（等 UploadManager 移植）
- [ ] 离线下载接口（云端磁力/直链）
- [ ] 前台服务 + 通知栏进度
- [ ] 任务列表持久化（重启保留）
- [ ] 新装首次进传输页时「暂无下载任务」空态未出现在 dump 中（不影响功能，待排查）

### 阶段 5：我的页 ✅ UI 已 1:1
- [x] **`#view-mine` 1:1**（padding 12 16 108）：
      · 卡片1 `.mine-card-box.account-card`（padding 14 16 / radius16）+ `.card-inner-title`「账号管理」16px
        + `.acct-summary`（padding 12 14 / radius14 / border1）+ 头像 40×40 圆（#E8EEFF 底 / #4F7CFF 字）
        + `.acct-user` 14px/600 + `.acct-meta` 11px 主色 + `.acct-toggle` 28×28 radius8
        + `.mine-item`「添加账号 ›」
      · 卡片2 四宫格（padding 12 6）：图标 30×30 + 12px muted 标签，间距 5
      · 卡片4 `.mine-row`（padding 18 20 / 15px）：存储空间 / 清除缓存 / 应用版本，右值 `.mine-val` 13px/500
      · 卡片5「退出登录」（红字，二次确认后清会话回登录页）
- [x] 实测真机数据：账号 dormantxx、存储空间 1139.70 GB / 22304.00 GB、版本 1.7.210 均正确渲染
- [ ] 二级页：设置 / 回收站 / 我的分享 / 接收分享 / 直链解析 / 公告 / 设备管理 / VIP / 关于
- [ ] 账号展开面板 `.acct-expand`（多账号切换）+ 头像拉取

### 阶段 6：预览 ✅（已从旧工程移植）
- [x] `ImagePreviewActivity.kt`（捏合缩放 1~6×、双击放大、拖动、GIF/WebP 动图、SVG 光栅化、圆角 12dp、圆形进度）
- [x] `VideoPreviewActivity.kt`（居中等比、顶部文件名、底部细进度、点击暂停、左右滑动快进）
- [x] `TextPreviewActivity.kt`（渐进分块下载 + ListView 分块 + 字号 A-/A+ + 复制）
- [ ] 文本编辑保存（依赖 UploadManager 覆盖上传）
- [ ] 音频预览（旧版是音频弹窗）
- [ ] pdf/doc/xlsx 在线预览

## 4. 当前任务（按用户要求：**UI 一比一照源码移植，底栏先不动**）

1. **文件页 UI 补齐**：`#files-header`（路径栏 25px + `#path-display` 胶囊 + `#sort-btn` 25×25）、排序面板 `#sort-pop`、网格/列表切换
2. **我的页 1:1**：`.mine-card-box` 卡片组（圆角 16dp、`card-inner-title` 16sp）、四宫格入口、各二级页
3. **传输页 1:1**：`.transfer-tabs` 指示器动画、`.transfer-card` 卡片细节、离线面板
4. **上传链路**：移植 `UploadManager.java`（分片上传 s3_*）、SAF 选择文件、上传任务进传输页
5. **移动/复制**：文件夹选择器 `#move-picker`
6. 排版类细节统一走 CSS 数值（见 §6 速查）

## 5. UI 数值速查（全部来自 style.css，直接照抄）

```
:root  --primary #4F7CFF  --primary-light #E8EEFF  --bg #F0F2F8
       --surface #FFFFFF  --surface-secondary #F6F8FC  --surface-hover #EDF0F7
       --text #1A2332    --text-secondary #6B7A8F      --text-muted #9AA8BB
       --border #E8ECF3  --radius-sm 10  --radius-md 14  --radius-lg 20  --radius-xl 24
       --tab-height 64   --header-height 52  --toolbar-height 58
#topbar            h52 padding 0 20 bg rgba(255,255,255,.92) border-bottom 1px var(--border)
#topbar.search-mode padding 8 15 4 bg #fff 无边框；#search-bar h44 bg var(--bg)
                   border 1px rgba(15,23,42,.06) radius 20 padding 0 14 gap 10；input 14px
#files-header      bg #fff padding 0 16 4 圆角 0 0 20 20
#breadcrumb-container h25 gap8；#path-display 11px 胶囊 h23 radius12 padding 2 10
#sort-btn          25×25 radius8 margin-left16 icon18
#scroll-area       padding 6 16 16，bottom = 16+64+28 = 108
#file-list         gap 3
.file-card         padding 10.8 14 radius 22 bg var(--surface)；图标容器 44，素材 42
.file-check        22 圆形 绝对定位 left46 top4
#file-toolbar      h58 bottom 64+28=92 圆角 20 padding 0 12；.tool-btn icon22 文字10px
#select-toolbar    padding 10 12 圆角 22 min-width 84%；.st-btn h36 radius18；3列2排 gap8
.transfer-tabs     bg var(--surface-secondary) radius12 padding3 margin 12 0 border1
.transfer-tab      flex1 padding 9 0 14px；.tt-indicator top/bottom/left 3 width (100%-6)/3 radius12
.mine-card-box     bg #fff radius16 margin 0 0 12
.card-inner-title  16px/500
.mine-item         padding 14 16 radius18 border1 14px
.sheet-panel       圆角 24 顶部 padding 20 16 26；.sheet-grid 4列 gap 12 8；
                   .sgi-icon h56 radius17 border 1.5px rgba(15,23,42,.20) 11px
.modal-panel       宽86% max340 圆角20 padding 24 20 20；按钮 h48 radius10 渐变 #4F7CFF→#6C5CE7
.liquid-blob       圆角26 top/bottom 5 宽 tabW×0.82 居中；切换时拉伸 1.30× 220ms 回弹
```

## 6. 踩坑记录（**重要**）

1. AAR 资源合并：values 文件名要加库名前缀
2. aapt2 `--extra-packages` 要列全 androidx 包名（当前 34 个）
3. `libs.txt` 必须绝对路径
4. Style 名不能带点
5. `pm install` 前先 `cp` 到 `/data/local/tmp`
6. kotlin-stdlib 必带
7. 构建脚本要防残留（d8 失败时旧 apk 还在）
8. `cat <<'EOF'` 里 `https://` 会被破坏 → 写 .py 文件
9. 下载限流：连续请求会 `Connection reset` → 重试 + sleep；**用腾讯/阿里云镜像更快**
10. d8 **必须用 r8.jar**（build-tools 自带 d8 处理 JDK21 class 会 NPE）
11. Kotlin 属性 ≠ setter：`x = ...`
12. 判断目录空用 `find ... | wc -l`
13. jni 路径别用 dirname 推算
14. JDK21 `-target 8` 有 minor=37 → 用 r8.jar
15. kotlinc 拿不到 `R` → build.sh 先 javac 编 R.java 加进 kotlinc classpath
16. build.sh 必须检查 kotlinc 退出码（否则装机闪退）
17. **Kotlin 块注释会嵌套**：注释里别出现 `/*`
18. Kotlin 数值严格：dp/sp 参数类型要和调用处一致
19. LayoutParams 类型必须匹配父容器（否则 ClassCastException）
20. toybox `grep` 不支持 `\|`，用 `grep -E`
21. `run_command` 里别用 `cd X && ...`
22. LiquidGlassTabBar 是硬编码的，只能在 `post{}` 里改（图标会被告成单色）
23. LiquidGlassView 忽略 `bottomMargin`
24. 资源文件名只能 `[a-z0-9_.]`
25. 图标必须 PNG（SVG 有滤镜）
26. 网易易盾是外部 SDK
27. 旧版官方登录页已移除（`openOfficialLogin()` 是空实现）

### 本次新增（血泪）

28. **RecyclerView 1.3.2 构造会引用 `androidx.customview.poolingcontainer.PoolingContainer`**。旧 `prepare_deps.py` 把 `androidx.customview:customview-poolingcontainer` 放进了 SKIP → 一进文件页就
    `NoClassDefFoundError` 闪退。已用 `tools/fix_poolingcontainer.py` 补上。
29. **`-ktx` / `SKIP` 丢依赖连锁缺失**（resolver 的 `DROP_A=(-ktx)$` 把 ktx 全丢了）：
    `androidx.core.view.ViewGroupKt`(core-ktx)、`androidx.concurrent.futures.ResolvableFuture`、
    `androidx.tracing.Trace`、`androidx.emoji2.*`、`kotlinx.coroutines.*`。
    **排查工具：`python3 tools/scan_missing.py`**（解析所有 class 常量池，列出被引用但缺失的类）。
    已补：`tools/add_missing_deps.py` + `tools/add_deps3.py` + `tools/add_coroutines_android.py`。
30. **kotlinx-coroutines-android 在腾讯镜像上文件名是 `.jar` 不是 `.aar`**（Maven Central 直连被限流）；
    且它的 `META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory` **必须打进 APK**，
    否则 `Dispatchers.Main` 抛异常 → build.sh 打包步骤已加 `deps/services/**` 复制。
31. **Shizuku `input` 无法注入触摸**（`SecurityException: INJECT_EVENTS`）→ 不能用 `input tap/swipe` 做点击测试。
    替代验证手段：`uiautomator dump --compressed` 看视图树 + `screencap` 截图 + `tools/px.py` 读像素颜色。
    注意：**界面有持续动画时 `uiautomator dump`（非 --compressed）会 `could not get idle state`**，用 `--compressed`。
32. **`dumpsys activity top` 给的是全系统最上层 Activity**（常是聊天应用），要验证自己的 app 必须在**同一个 shizuku 调用里**先 `am start` 再 dump。
33. **run_command 有 ~60s 上限**，构建约 50~120s → 经常「Request timed out」，但**进程会继续**，之后查 `build/*.apk` 时间戳和 `build/w/kotlinc.log` 即可。
34. **弹窗不能让状态栏变黑**：Dialog 要 `clearFlags(FLAG_DIM_BEHIND)` + `FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS` + `statusBarColor` 设成当前页顶部色（见 `Dialogs.fullScreen`）。
35. **状态栏颜色要"跟随下方颜色"**：原版是 JS 把 `#topbar` 的 computed background-color 通过 `bridge.setStatusBarColor` 下发给原生。
    原生等价实现：`MainActivity.applyStatusBar()`（顶部色 #FFFFFF / 深色 #1A1F26，按亮度切图标明暗）。
36. **底栏真实交互（源码结论）**：
    - 点页面 tab → `switchView(view)`；**`toggleHomeToolbar()` 是死代码，从未被调用**
    - 长按「主页」500ms → `showToolbar()` + `vibrate(20)`
    - 400ms 内双击「主页」→ 回主目录（无提示）
    - `bindToolbarSwipe`：工具栏为 on 时列表上下滑 >40dp 收放
    - 切页 / 返回 / 进入整理 → 收起工具栏
37. **预览页传参**：旧工程用 `public static volatile` 静态字段传 url/title，已改为 Intent extras（`EXTRA_URL/EXTRA_TITLE`），并注册进 AndroidManifest。

## 7. 构建 / 装机 / 验证命令

```sh
sh build.sh                     # 产物 build/123pan-mobile-<ver>.apk（超时也别慌，看时间戳）

# Shizuku root（必须同一个调用里先 am start 再 dump）
cp <apk> /data/local/tmp/n.apk && chmod 644 /data/local/tmp/n.apk && pm install -r /data/local/tmp/n.apk
logcat -c && am start -n com.pan.mobile/.MainActivity; sleep 6
logcat -d -b crash -t 30        # 看崩溃
uiautomator dump --compressed /data/local/tmp/u.xml >/dev/null 2>&1
sed 's/></>\n</g' /data/local/tmp/u.xml | grep 'package="com.pan.mobile"' | head -40
screencap -p /sdcard/s.png      # 截图后用 tools/px.py 读像素核对颜色
python3 tools/px.py build/shot.png 540,20 540,120
```

辅助脚本：`tools/scan_missing.py`（缺失类）、`tools/px.py`（读 PNG 像素）、`tools/dexls.py`、`tools/dl2.py`

## 8. 当前已验证状态

- **构建 1.7.209 通过**（20 个 .kt，kotlinc OK，APK 3.79MB）
- 装机不崩；登录页 → 主界面正常；文件列表显示真实文件（用户已登录，`pan_prefs` 有 token）
- 顶栏搜索栏、面包屑、文件卡片、悬浮工具栏、多选栏、长按菜单、重命名/删除/新建/详情、下载任务队列、三套预览页 **均已编译进包且页面不崩**
- 状态栏：白色（与顶栏同色），已核对截图像素 `(540,20)=#FFFFFF`
- ⚠️ 因 Shizuku 无 `INJECT_EVENTS`，**点击类交互只能由用户在真机上验证**；请把用户反馈作为下一轮输入


---

## 9. 本轮修复（1.7.229 · 严格照旧版 app.js）

### 9.1 列表交互（1:1 旧版）
- **长按文件夹** → 8 项操作菜单（下载/分享/重命名/详细信息/移动/复制/删除/去重）
- **长按文件** → 进入整理（多选）+ **6 按钮整理栏**（全选/取消/复制 + 删除/下载/移动）
- 长按震动 30ms（原版 `bridge.vibrate(30)`，文件夹/文件都震）
- **点击图标**：可预览 → 预览；不可预览 → 操作菜单（原版 `isIconClick && canPreview`）
- **点击名称/其他区域** → 操作菜单；点击文件夹 → 进入目录
- 实现位置：`FileAdapter`（新增 `onIconClick`，`iconWrap` 单独挂点击）/ `FilesFragment`（`onItemClick` / `onIconClick` / `onItemLong` / `openDir` / `isPreviewable`）
- ⚠️ 上一版「10 按钮合并 + 移除 6 按钮栏」已按用户要求**回退**

### 9.2 弹窗状态栏：改用「不碰状态栏」实现（关键结论）
- 旧版 6 按钮多选栏是**布局内 View**（非 Dialog），从不碰状态栏 → 状态栏永远正常
- 因此所有 Dialog 现在统一：`clearFlags(FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)`，**不设 statusBarColor / 不设图标标志**
  → 系统栏外观完全由底层 Activity 决定，弹窗出现/关闭都不再出现白图标、黑条
- 已删除 `Dialogs.applyWhiteStatusBar` / `Dialogs.syncStatusBar`（不再做反色）

### 9.3 沉浸：绘制到状态栏下 + 布局不被遮挡
- `MainActivity`：window `LAYOUT_FULLSCREEN` + 透明状态栏；`TopBar` 顶部内边距 = `statusBarH`；图标按顶栏亮度反色
- `PageActivity`（二级页）：同法（白色头部延伸进状态栏，内容下移 `statusBarH`）
- `TextPreviewActivity`：顶部栏延伸进状态栏 + 内容下移；图标按明暗反色
- `ImagePreviewActivity`：状态栏透明沉浸（图片可放大进状态栏区域），浅色底 = **#FFFFFF**
- `AudioPreviewActivity`：弹窗形式（**遮罩全透明**、点空白关闭）；状态栏 **#FFFFFF**；卡片改白玻璃（原版 `rgba(255,255,255,.25)` 近似）

### 9.4 其它
- `#files-header`（全部文件 + 排序按钮所在行）→ **透明背景**（移除白底）；「全部文件」去掉白胶囊底
- 搜索框：**失焦隐藏光标**（`isCursorVisible`，不再有竖条闪烁）
- 底部操作菜单面板背景：半透白 → **全白**
- 排序面板：选项**点击立即生效**、点空白关闭（状态栏不再被它改动）

> 构建：`sh build.sh` → `build/123pan-mobile-1.7.229.apk`（构建超时属正常，后台继续）


---

## 10. 本轮修复（1.7.232 · 状态栏统一 + 底栏）

### 10.1 状态栏：全部弹窗走统一实现 `ui/Bars.kt`（新文件）
结论：**"不碰状态栏"（clearFlags(DRAWS_SYSTEM_BAR_BACKGROUNDS)）反而会让状态栏变黑**——
顶层窗口不声明绘制系统栏背景时，系统会用默认色（黑）画。实测 1.7.229 长按文件夹 → 状态栏 `#000`。

`Bars` 统一做法（Activity / Dialog 同一套）：
- `statusBarColor = TRANSPARENT` + `FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS` + `LAYOUT_FULLSCREEN`
  → 状态栏区域露出的是**下层页面**（所以颜色 = 弹窗出现前的界面颜色）；
- 图标明暗按顶栏底色（浅色顶栏 → `LIGHT_STATUS_BAR` 深色图标），同时写
  `decorView.systemUiVisibility` 与 API30+ 的 `insetsController`（双保险）；
- Dialog 额外：`clearFlags(FLAG_DIM_BEHIND)` + `setDimAmount(0)`（系统那层变暗正是把状态栏压黑的元凶）、
  导航栏颜色复制宿主 Activity（弹窗不改导航栏）；
- **遮罩延伸进状态栏**：因为窗口绘制到状态栏下，根视图里的全屏遮罩自然盖住状态栏
  → 表现 = 页面顶栏色被遮罩压暗（实测 `#FFFFFF` → `#A6A6A6`）。

已改：`Dialogs.fullScreen/afterShow`（覆盖 sheet/input/confirm/uploadChoice/detail/progress）、
`SortPanel`、`MovePickerDialog`、`ShareDedupe`（3 个弹窗）、`AudioPreviewActivity`（原来的白状态栏+白图标 → 透明+深色图标）、
`MainActivity`（`Bars.immersive` + `applyStatusBar` 走 `Bars.icons`）。
遮罩统一为 `Bars.MASK = 0x59_000000`（长按 8 按钮菜单原来是全透明的，按用户要求改成和别的弹窗一致）。

### 10.2 底栏
1. **灰底（直角）去掉**：那是库自带的 `enableShadow` 阴影层（`drawShadow`），
   `enableShadow = false`（底栏 + 气泡两处）。实测底栏四周 `#DCDEE4/#CFD1D6` → `#F0F2F8`（页面底色），**布局未动**。
2. **气泡居中**：原来把气泡 `translationY = 2dp`（跟着图标+标题一起下移），导致气泡偏心；
   现改为 `translationY = 0f`（用库自身的居中位置），图标+标题仍下移 2dp。
3. **气泡液态模糊实时化**（原来不刷新、残留文字/图形）：
   - `enableDynamicBackground = true`（库在 `drawGlassEffect` 末尾每帧 `invalidate()`，并跳过 backdrop 签名缓存）；
   - `useHardwareBlurWhenPossible = true`（API31+ 走 `HardwareBackdropBlur` 的 RenderEffect 实时模糊）；
   - `backdropSource = contentCol`（顶栏 + 内容层，**不含底栏自身**）。
     库默认背景源是 `getParent()` = 底栏自己 → 模糊到的是自己的图标/文字（就是"残留文字"的来源）。
   ⚠️ 实时化的代价是底栏持续重绘（耗电略增），如不接受可把 `enableDynamicBackground` 关掉换回按需刷新。

### 10.3 顺带按用户清单改掉的交互
- **长按头像 = 长按卡片**：`FileAdapter` 给 `iconWrap` 加 `setOnLongClickListener`（原来头像只能点，长按没反应）。
- **长按文件头像不再弹 8 按钮菜单**：文件夹 → 8 按钮弹窗；文件 → 整理栏（全选/取消/复制/删除/下载/移动）。
  实测：长按文件夹头像 → 8 项（下载/分享/重命名/详细信息/移动/复制/删除/去重）；长按文件头像 → 整理栏 6 项。✅
- **震动**：原来**清单里没有 VIBRATE 权限** → 所有 `vibrate()` 全部静默失败。已加
  `<uses-permission android:name="android.permission.VIBRATE"/>`；长按 30ms、点头像/名字弹 8 按钮菜单 20ms。
- **点击头像**：可预览 → 预览；不可预览 → 8 按钮弹窗 + 震动；点击名字 → 8 按钮弹窗 + 震动。
- **移动/复制弹窗路径不返回**：`MovePickerDialog` 点面包屑只 `loadDir` 没截断 `path`
  → 顶部路径一直停在最深层。已改为点「全部文件」`path.clear()`、点中间层截断到该层。

### 10.4 目录滚动位置（新会话语义）
`FilesFragment`：`load(parentId, restore)` + `forgetScroll/forgetAllScroll`
- 进目录 = 新会话：`forgetScroll(目标)` 后 `load(restore=false)`（从顶部开始）；
- 后退 / 点上层面包屑：`load(restore=true)` 恢复原位（连退几次都保留）；
- 双击主页回主目录：`forgetAllScroll()` + 回顶部；
- 下拉刷新：`forgetScroll(当前)` + `load(restore=false)` 直接回顶部；
- 重命名/删除/新建/移动/复制/排序/去重后就地重载：先 `saveScroll()` 再 `load()`（保持当前位）。

### 10.5 验证（Shizuku `input` 现在可用了）
- 主界面状态栏 `#FFFFFF`；长按文件夹弹 8 按钮 → 状态栏 `#A6A6A6`（白底被遮罩压暗，**不再是黑**）；
- 排序弹窗 → 状态栏同样是 `#A6A6A6`；
- 音频预览 → 状态栏透出下层页面（`#FFFFFF`）+ 深色图标；
- 底栏阴影层消失（四周回到底色 `#F0F2F8`）。

### 10.6 还没做（下一轮）
- **下载页 / 我的页：UI + 功能完整对照原版 app.js / style.css 重排一遍（用户要求"不要有遗漏"）**；
- 上传链路、离线下载、PDF/Office 在线预览、二级页（回收站/分享/直链…）。
---

## 11. 本轮（传输页/我的页 对照原版补缺，1.7.233 待构建）

> 注意：本轮会话 AI/SHIZUKU MCP 服务（mcp__ai__）连接不上（`MCP client ... is not connected`），
> 无法用 `run_command` 跑 `sh build.sh`，也无法装机验证。以下代码均为直接文件编辑，**尚未编译验证**。

### 11.1 传输页（`ui/TransfersFragment.kt` 全量重写）
对照旧版 `app.js` `renderTransferList` / `style.css` `.transfer-group-head`，补齐此前遗漏的分组逻辑：
- 列表改为 **分节**：`进行中 N`（含 下载中/上传中/等待中/已暂停）+ `已完成 N`（含 已完成/失败）。
- 分组标题 `.transfer-group-head` 1:1：title 13px/600 `#4A5A6E`、badge 11px/600 `#8A9AA8`、
  底 `#EDF0F5` 圆角 9、padding 1 7；右侧动作 `.tg-btn` 12px/600 主色、radius 12、padding 4 10。
- 「进行中」右侧按钮：有暂停项 → **全部继续**，否则 → **全部暂停**；「已完成」右侧 → **清除全部**。
- 批次动作：下载走 `Tasks.pauseAll/resumeAll/clearFinished`；上传走 `UploadManager.pauseAll/resumeAll/clearDone`。
- 卡片 meta 状态着色：完成绿 `#22A45C`、失败红 `#E74C3C`、暂停琥珀 `#F39C12`、进行中主色 `#4F7CFF`。
- 失败任务按钮从「继续/取消」改为 **重试/删除**（重试复用了 resume 链路）。
- 点卡片主体 = 暂停/继续（与旧版 `transfer-card` 点击行为一致）。
- 文件图标区补齐 `fi-*` 语义保持不变（仍用 `PanFile.iconOfName`）。

### 11.2 我的页（`ui/MineFragment.kt`）
- 卡片4 与 index.html `#view-mine` 对齐：**删除多余「设置」行**，
  现为 存储空间 / 清除缓存 / 应用版本 三行（原版无「设置」行）。
- 「应用版本」改用 `ic_mine_about`（信息圆图标，原版为 tips 图标），版本号显示完整 `versionName`
  （不再写死 `"1.7."` 前缀）。
- 「添加账号」行图标改 `ic_user_plus`（原版 `data-icon="user-plus"`）。
- `clearCache()` 对齐旧版 `clearCache`：除应用 cacheDir 外，同步清空已完成的下载/上传传输记录
  （`Tasks.clearFinished()` + `UploadManager.clearDone()`）。

### 11.3 网络（`net/Tasks.kt`）
- 新增 `pauseAll()` / `resumeAll(ctx)` / `cancelAll(ctx)`（下载批量控制，供传输页分组动作使用）。

### 11.4 资源
- 新增 `res/drawable/ic_user_plus.xml`（添加账号 grayscale user-plus）。
- 新增 `res/drawable/ic_mine_about.xml`（应用版本 grayscale info 圆图标）。

### 11.5 待办（下轮）
- 构建 + 装机回归：`sh build.sh` → `build/123pan-mobile-1.7.233.apk`（构建脚本会自增版本）。
- 上真机检查传输页分组标题 / 我的页三行是否与截图一致。
- 上传链路（SAF 选择器接 `UploadManager.addFile/addSafFile`）、离线下载、pdf/office 在线预览、
  设置页二级行（PagesMine）、账号展开面板、短信登录（网易易盾）仍待做。
- 顶层 `#topbar` 在「下载/上传/离线」页的居中标题与状态栏色仍需按原版确认。---

## 12. 本轮（底栏气泡修正 + 加重模糊；1.7.233 待构建）

### 12.1 底栏（`MainActivity.kt` / LiquidGlassTabBar）
- **气泡盖住图标+标题** 的根因：库构造函数先 `addView(tabsRow)` 再 `addView(droplet)` → 气泡绘制在 tabsRow 之上，
  且我们之前把 `backdropSource = contentCol`（不含底栏自身），气泡模糊只会透出内容层 → 图标/标题被盖住。
  修复：`tuneTabBar()` 里 `row.bringToFront()` 把 tabsRow 提到最前层，图标/标题画在气泡之上。
- **气泡偏上**：tabsRow 只有 WRAP 高且默认对齐 FrameLayout 顶部。现把它的 `FrameLayout.LayoutParams.gravity`
  设为 `LEFT | CENTER_VERTICAL` → 整行（含气泡）在 64dp 底栏内上下居中；并移除 `cell.translationY = 2dp`
  （不再把图标+标题单独下移）。
- **加重模糊**：`blurAmount = 40f` + `highQualityBlur = true`（bar 与 droplet 两处）；API31 硬件路径
  `HardwareBackdropBlur` 会直接用 `blurAmount` 作为 RenderEffect 半径，模糊更重。

### 12.2 其余待办（下轮；需终端恢复后才能编译/装机核对）
- 传输页/我的页继续对照原版逐级补（上传 SAF 选择器接 `UploadManager`、离线下载 API、PDF/Office 预览）。
- **跨盘完整移植**：`CrossPan.java`（夸克/UC）仍依赖 WebView bridge（`evalJs`/`postUi`/`downloadRelPath`），
  原生化需改造成监听器回调并接进 `net/Tasks` 或独立 `net/CrossPan`，同时移植 `assets/crosspan.js` 的
  分享页解析逻辑（Cookie/取链/目录遍历）。
- **唤醒 App**：在 AndroidManifest 给主活动加 `VIEW` intent-filter（`www.123pan.com/s/*`、`pan.quark.cn/s/*`、
  `drive.uc.cn/s/*` 及跨盘 scheme `qkcloudlink/uclink/...`），MainActivity 里 `onNewIntent` 解析链接 →
  识别（123 直链/分享码/跨盘分享）→ 进入对应下载 UI。### 12.3 验证（1.7.233）
- `sh build.sh` 成功：`build/123pan-mobile-1.7.233.apk`（3947583 字节，2 dex / 2 so）。
- 装机成功、启动无崩溃（logcat crash 为空）。
- `uiautomator` 底栏三个标题 **主页/下载/我的 均在视图树中**；
- 我的页已对齐：账号管理/添加账号/四宫格/存储空间/清除缓存/应用版本/退出登录，无线多余「设置」行，
  版本正确 `1.7.233`，存储 `1139.70 GB / 22304.00 GB` 正常。
- 传输页三 tab 与顶栏「下载」标题正常；**「暂无下载任务」空态仍未出现在 uiautomator dump**（待排查，可能是
  RecyclerView 空态视图被 FrameLayout 覆盖/压缩 dump 忽略）。
- 截图：`/sdcard/bottombar.png`（主页底栏）、`Exports/screenshots/screen-20261016-050809-transfers-1_7_233.png`。
  气泡图标/居中/模糊强度的最终目测请用户确认。---

## 13. 本轮（网页打开 App 唤醒 + 分享链接识别接 ReceiveActivity；1.7.234 已装）

### 13.1 入口
- `AndroidManifest.xml` MainActivity 加 `android:launchMode="singleTop"`；
- 新增 VIEW intent-filter：`www.123pan.com|123pan.cn|share.123pan.cn`（/s/）、`pan.quark.cn|drive.uc.cn|fast.uc.cn`（/s/）、
  scheme `123pan`、跨盘 scheme `quark/qkcloudlink/uclink/uclink2/ucweb/ucpro`；
- 新增 `ACTION_SEND text/plain`（其它 App 分享文本过来）。

### 13.2 路由
- `Session.pendingLink`（prefs）暂存冷启动外部链接：未登录时先进登录页，登录成功后 MainActivity 消费。
- `MainActivity.deepLinkOf(intent)`（VIEW→dataString / SEND→EXTRA_TEXT）、`onNewIntent`（singleTop 二次唤醒）、
  `processPendingLink()`：
  - 123 分享链接 → 打开 `ReceiveActivity` 并 `EXTRA_LINK` 预填；
  - quark/uc 跨盘链接 → 暂提示「解析能力移植中」（待 CrossPan）；
  - 其它 → 提示未识别。
- `ReceiveActivity` 新增 `EXTRA_LINK`：打开时预填链接 + 用 `ShareKey.parse` 预填提取码。

### 13.3 验证（1.7.234）
- 构建成功、装机成功、无崩溃。
- `am start -a VIEW -d https://www.123pan.com/s/AbCdEf-8888 -n com.pan.mobile/.MainActivity`
  → `ReceiveActivity` 前台；dump：输入框 = 完整链接、提取码 = `8888`。✅

### 13.4 下一步
- CrossPan 原生化（quark/uc 解析下载）替换 toast。
- 冷启动未登录场景实测：深链暂存→登录→自动进 ReceiveActivity。
- pdf/office 在线预览、账号展开面板。---

## 14. 本轮（CrossPan 原生化 + 跨盘 UI；1.7.238 已装）

### 14.1 新增 `net/CrossPan.kt`
移植旧 `CrossPan.java` + `crosspan.js` 核心（去掉 WebView 依赖，回调入主线程）：
- `detect(text)`（quark/uc）、`candidates(text)`（分享码提取，含 /s/、shareCode、32hex、12hex 候选）。
- Cookie：`cookieOf(type)/setCookie(type, raw)` 存 prefs `crosspan`；取链过程自动捕获 `Set-Cookie` 进 `chainCookies`；
  CDN 下载请求拼 `raw + chain`（对应旧版 `__sdid/__pugs` 链路 Cookie）。
- `resolve(type,key,pwd,pdir)`：sharepage/token → sharepage/detail 列目录（Entry：name/size/isDir/fid/ftoken/disk）。
- `openDir(pdir)`（目录浏览）、`downloadUrl(entry)`（file/download 双 pr 尝试取直链，暂不含 save 转存兜底）。
- `startDownload(ctx,url,name,size)`：CDN 直连下载（浏览器 UA + Referer + Cookie），MediaStore 落盘 `Download/123云盘`。

### 14.2 新增 `ui/PagesCross.kt`（`CrossPanActivity`）
- 对应旧版 `#page-cross`：链接输入 + 提取码 + 解析按钮 + 目录浏览 + 勾选 + 底部「下载」，
  右侧「登录」可粘贴对应网盘 Cookie（`Dialogs.input`）。
- 外部唤醒 `EXTRA_LINK` 自动预填链接与类型。

### 14.3 路由修正
- `MainActivity.processPendingLink()`：**先判跨盘**（quark/uc.cn）→ `CrossPanActivity`，再判 123 分享 → `ReceiveActivity`。
- AndroidManifest 注册 `CrossPanActivity`。

### 14.4 验证（1.7.238）
- 构建成功、装机成功、无崩溃。
- `am start -a VIEW -d https://drive.uc.cn/s/AbCdEf123456 -n com.pan.mobile/.MainActivity`
  → 前台 `CrossPanActivity`，链接已自动填入「https://drive.uc.cn/s/AbCdEf123456」。✅

### 14.5 待办
- 真实夸克/UC 分享链接端到端验证（需要有效链接；大文件 save 转存兜底和 Cookie 登录态待实机）。
- 跨盘下载进度接入传输页（当前在 CrossPanActivity 内直接下载 + toast）。
- 冷启动未登录深链流程实机验证。---

## 15. 本轮（跨盘下载接入传输页队列；1.7.239 已装）

- `Tasks.Task` 增加 `cross/disk` 字段；`Tasks.enqueueCross(ctx,name,size,url,disk)` 入下载队列。
- `runDownload()` 按 `cross` 分支：cross 任务用 `CrossPan.DOWNLOAD_UA` + 夸克 Referer/Origin + `CrossPan.buildDownloadCookie(disk,url)`，
  普通任务仍走 123 鉴权 UA；Range 断点、暂停/继续/取消、MediaStore 落盘共用同一套。
- `CrossPan.buildDownloadCookie()` 与 `CrossPan.DOWNLOAD_UA` 改为公开。
- `CrossPanActivity.downloadSelected()` 取到直链后 → `Tasks.enqueueCross(...)`（文件名加 `【夸克】/【UC】` 前缀），
  不再页内直接下载；进度在传输页「下载」列表展示。

### 验证
- 构建成功、装机成功、无崩溃。
- `am start -a VIEW -d https://drive.uc.cn/s/AbCdEf123456` → `CrossPanActivity` 正常。✅
- 真实取链下载仍需有效夸克/UC 链接实机验证。---

## 16. 本轮（下载前台服务 + 通知保活；1.7.240 已装）

- 新增 `DownloadService.kt`（折叠旧版 DownloadService）：`onStartCommand` 里 `startForeground(0x1234, Notify.startNotification)`，
  随后 `Notify.update` 覆盖为实时进度；`onDestroy` 取消通知。
- `net/Notify.kt` 新增 `startNotification()`（前台服务占位通知，复用 `pan_download` 渠道）。
- `net/Tasks.changed()`：有进行中任务 → `startForegroundService(DownloadService)`；全部结束 → `stopService`。
- Manifest：加 `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` 权限，注册 `DownloadService`
  （`foregroundServiceType="dataSync"`、exported=false）。

### 验证（1.7.240）
- 构建成功、装机成功、主界面无崩溃。
- `am start-foreground-service -n com.pan.mobile/.DownloadService` → `dumpsys activity services`：
  `isForeground=true foregroundId=4660 foregroundNoti=Notification(channel=pan_download...)`。✅
- 真实下载时通知栏进度仍需一个有效下载任务实机确认。---

## 17. 本轮（账号展开面板；1.7.241 已装）

- 新增 `net/Accounts.kt`：多账号列表持久化（prefs `pan_accounts`），`upsert/switchTo/remove`。
- `MineFragment.load()`：初始化 Accounts 并把当前登录账号 `upsert`。
- `renderAccount()`：当前账号下方加 `.acct-expand` 面板；`⌄` 不再跳设置页，改为展开/收起。
- 面板行：头像字母 + 账号 + 「（当前）」；非当前账号行可点击切换（`Accounts.switchTo` 后 `activity.recreate()`）。
- 切换/移除操作与 Session 同步。

### 验证（1.7.241）
- 构建成功、装机成功、无崩溃。
- 点「我的」→ 点 `⌄` → 展开面板显示 `19533774514（当前）`（当前账号行），折叠正常。✅

### 待办
- 账号行「移除」按钮（左滑/长按）尚未补；
- 账号头像拉取（网络头像 → 圆形）未接；
- 真实夸克/UC 链接端到端、pdf/office 预览、短信登录。---

## 18. 本轮（账号行长按移除；1.7.242 已装）

- `MineFragment.acctRow()`：长按账号行 → `Dialogs.confirm` 确认后 `Accounts.remove(a.user)`，
  若无剩余账号则 Session.clear（回登录页），否则自动切到第一个账号并 `activity.recreate()`。

### 验证（1.7.242）
- 构建成功、装机成功、主界面无崩溃（未执行破坏性移除实测）。✅---

## 19. 本轮（PDF 在线预览；1.7.244 已装）

- 新增 `PdfPreviewActivity.kt`：下载 PDF 到缓存 → `android.graphics.pdf.PdfRenderer` 逐页光栅化，
  ScrollView 垂直排列展示；顶部返回 + 文件名；白底页面；错误提示。
- `model/PanFile.kt` 增加 `EXT_PDF = setOf("pdf")`。
- `FilesFragment` 预览路由新增 `PdfPreviewActivity.start`，Manifest 注册。

### 验证（1.7.244）
- 构建成功、装机成功。
- `am start -n com.pan.mobile/.PdfPreviewActivity` 无崩溃，页面打开（空地址提示）。✅
- 真实文件点击→PDF 预览仍需一个云盘 PDF 实机验证。

### 待办
- office（docx/xlsx/ppt）在线预览（无外部渲染库，建议后续接 WebView 在线预览服务）；
- 真实夸克/UC 链接端到端、短信登录。---

## 20. 本轮（Office 只读预览；1.7.245 已装）

- 复制旧版 `assets/lib/mammoth.browser.min.js`、`xlsx.full.min.js` 到原生工程。
- 新增 `assets/lib/docview.html`：本地 WebView 页，提供 `docxPreview(b64)` / `xlsxPreview(b64)`。
- 新增 `OfficePreviewActivity.kt`：下载原始文件字节 → base64 → `evaluateJavascript` 交给 docview.html 渲染；
  顶部返回 + 文件名；加载失败提示。
- `PanFile` 增加 `EXT_DOC(docx)` / `EXT_XLS(xlsx,xls,csv)`。
- `FilesFragment` 预览路由接入 `OfficePreviewActivity`；Manifest 注册。

### 验证（1.7.245）
- 构建成功（APK 4.43MB，含 front libs）、装机成功。
- `am start -n com.pan.mobile/.OfficePreviewActivity` 打开无崩溃。✅
- 真实云盘 docx/xlsx 点击预览仍需实机验证。

### 待办
- 真实夸克/UC 链接端到端；短信登录（网易易盾 SDK）。---

## 21. 本轮（下载页 vs 原版逐项对齐；1.7.246 已装）

对照旧版 `updateTransferCardBody` 修正 `TransfersFragment`：
- 卡片动作恢复旧版：进行中 = 暂停/继续 + 删除；完成/失败 = 仅删除（移除多余「打开/重试/取消」按钮）。
- 删除动作新增 `del`：先 `cancel` 再 `remove`（进行中任务也能真正移除）。
- 进度条：完成/失败时整条（含底槽）移除；进行中才显示渐变填充。
- meta 文案 1:1：
  - 下载完成 → 只显示总大小（不改色）；
  - 下载中/上传中 → `done/total · 速率(金色 #C8A24A)` 或 `· 下载中/上传中(主色)`；
  - 暂停/排队 → `done/total · 状态`（暂停琥珀 #F39C12）；
  - 失败 → `done/total · 失败:原因` + 红字。
- 名称字体 15px 改 `sans-serif-medium`（原版 500，不再加粗）。

### 验证（1.7.246）
- 构建成功、装机成功。屏锁/躺屏导致 uiautomator 落在 AOD，未能截传输页构图，
  但无 crash（logcat crash 为空）。后续解锁屏后可复核。---

## 23. 本轮（修复传输页顶部白色竖条占满全屏；1.7.250 已装）

- 根因：`.tt-indicator`（白色选中背景块）用 `FrameLayout.LayoutParams(0, MATCH)` 且作为 tabsBox 的子 View，
  在某些测量路径下被拉高到整个内容区 → 从「下载/上传/离线下载」一直白条到底。
- 修复：indicator 初始高度改为 `dp(40)`；每次 `select()` 在 `tabsBox.post{}` 里把它高度设为 `tabsRow.height`
  （只包住三个 tab 文本），宽度仍为三等分 `(w-6)/3`，`leftMargin=0`，并先复位 translationX 再动画。
- 同时把 `tabsRow` 提为字段供 select 取高。

### 验证
- 构建成功、装机成功、`am start --ei tab 1` 打开传输页无崩溃。
- 视觉白条是否只包住三个 tab 文字，请解锁屏后截图确认。---

## 24. 本轮（修复下载落盘 EBADF；1.7.251 已装）

- 定位到真实下载失败原因：`MediaStoreTarget.stream()` 用
  `contentResolver.openFileDescriptor(uri,\"rw\")!!.fileDescriptor` 但**没有持有 ParcelFileDescriptor**，
  其被 GC finalize 关闭 → 后续 `write` 报 `EBADF (Bad file descriptor)`，
  表现为 `xxx MB · 失败：write failed: EBADF`。
- 修复：`MediaStoreTarget` 增加 `pfd` 字段并持有；`seek` 改用 `Os.lseek(fd, pos, SEEK_SET)`；
  `keep()` 同时关闭 fos + pfd。
- 清除了旧的失败任务记录，现在新下载应能正常落盘 `Download/123云盘`。

### 验证
- 构建成功、装机成功、无崩溃（捕获 dump 时屏幕又进 AOD）。
- 请解锁后手动下载一个小文件，看传输页是否显示进度并最终「已完成」。---

## 25. 本轮（1.7.258 · 深链补全 + 预览重做 + 下载/我的页等）

### 25.1 深链（修复网页「打开App」无反应）
- AndroidManifest 对照旧版补齐：`*.share.123pan.cn`、`mshare.123pan.cn`、`yun.123pan.*`、`pan://umeng.com`（友盟 U-Link，priority=100）、`pan.quark.cn/myquark.cn`、`drive.uc.cn/fast.uc.cn`、`cloud.189.cn/t/`、跨盘 scheme（qkcloudlink/uclink/uclink2/ucweb/ucpro/ucdrive/cloud189）。
- 关键修复：123 /s/ 与 share 域名拆成两个 filter（同一 filter 有 pathPrefix 时 /123pan/ 路径会被漏）。
- `ShareKey.parse` 全量对齐旧版 parseShareKey + parseUmengDeepLink（/s/、/123pan/、share.123pan.cn、pan://umeng.com?shareKey=…）。
- 实测：pan://umeng→ReceiveActivity（预填链接+提取码）、www.123pan.com/s→ReceiveActivity、pan.quark.cn/s→CrossPanActivity、drive.uc.cn/s→CrossPanActivity。

### 25.2 文本 / Office / PDF 预览重做
- `TextPreviewActivity.kt` 全量重写：现代单编辑框；.txt/log/ini/cfg/conf/csv/md/json/xml/yaml/yml/py/java/c/cpp/h/kt/js/css/html/htm/bat/sh/sql；html 默认渲染 WebView，可切「源码」编辑；编辑+保存（临时文本→UploadManager.addMedia 覆盖上传）。
- `OfficePreviewActivity.kt` 去掉 mammoth/xlsx JS，改原生 ZipFile+XML 抽文本：.docx/.wps、.xlsx（含共享字符串）、.pptx、.odt/.ods/.odp；旧二进制 .doc/.xls/.ppt 给出提示；编辑+保存（保存为 原名.txt 上传，不破坏原文件）。
- `PanFile` 扩展名补齐 EXT_TEXT/EXT_DOC/EXT_XLS/EXT_PPT（doc/docx/wps/odt、xls/xlsx/ods/csv、ppt/pptx/odp）。
- `FilesFragment` 预览路由：PDF/DOC/XLS/PPT 点击图标可预览（此前 PDF 无反应），并传 parentId。
- PDF 点击图标无反应已修复（isPreviewable + openPreview 分流）。

### 25.3 文件列表缩略图 + 交互
- 新增 `ui/ThumbCache.kt`：图片文件头像级缩略图、磁盘+内存缓存、圆角裁切（FileAdapter）。
- 移除目录「返回保留位置」逻辑（每次进入/返回从顶部开始）。
- 移除进文件夹时顶部「小圆放大刷新」指示（改为不在普通目录加载时触发 SwipeRefreshLayout）。
- 搜索：键盘收回取消焦点不闪蓝条（TopBar 键盘监听）；搜索态下拉刷新=刷新当前搜索（不回根目录）；搜索态排序只作用搜索（SortPanel persist=false，不写全局 pan_sort）。

### 25.4 下载页
- 离线下载切页时隐藏下载/上传列表 + 空态（修复上传内容溢出）。
- 离线解析失败或提交成功后清空输入。
- 已完成下载任务点击→切主页→进入所在目录→红字高亮（Tasks 增加 parentFileId；MainActivity.openFileLocation；FilesFragment.revealFile；FileAdapter.highlightId）。

### 25.5 我的页 / 登录
- MineFragment：头像点击→个人信息；账号后 VIP/普通用户标志；移除「点击可退出」；「添加账号」移入展开面板并实现（LoginActivity.add 模式）；移除「清除缓存」行。
- TopBar 消息铃铛红点（PanApi.noticeUnread + setMsgBadge，切「我的」页刷新）。
- LoginActivity 完整重写（账号密码/短信发码/短信登录；EXTRA_ADD 只入账号列表不切换）。

> 构建产物：build/123pan-mobile-1.7.258.apk，已装机，无崩溃。

---

## 26. 本轮（1.7.315 · 图标体系 / 验证码抓包 / ZIP 云解压 / 传输页）

### 26.1 顶栏与预览
- PageActivity 二级页标题改为 FrameLayout 绝对居中（不受返回键/右侧按钮影响）；返回键改为 back.xml 图标。
- ReceiveActivity 自定义顶栏同步改为绝对居中。
- Office/Text/Pdf 预览：返回图标 back.xml；标题紧跟返回图标（小间隔、同行）、超长跑马灯（MARQUEE）、限制在右侧按钮前。
- ZipPreview：标题与按钮同行、整体上移 20dp（paddingTop 方式，修复白条遮挡）。

### 26.2 验证码（按原版抓包实现完整补齐）
- sendVcodeWithCaptcha：op=6（踢设备）固定走 sendVcodeLegacy（get_vcode+traceless，3 host × 4 body）；
  其它 op 走 get_vCodeV2 + buildVcodeCands（3 host × ops × passport/phoneNo/mobile）兜底。
- sendPwdVcode 补 data.traceless.code 校验（0/200 通过，否则「安全验证未通过」）。
- logoffConfirm / modifyPassport / optionMail / mailCode / deviceMaster / deviceList 全部按原版多 host × 多 body 组合补全。
- 所有二级页发码：阶段提示（安全验证中…/验证码发送中…/已发送/失败）+ 60s 倒计时（startSmsCountdown）。

### 26.3 设备与登录记录
- 设备管理：卡片间距修复（addView LayoutParams）、主设备行已绑定显示「查看 ›」、绑定页已绑定隐藏按钮。
- 设备/登录记录图标改用 111图/设备管理和登录记录图标 的 webp（dev_android/chrome/edge/firefox/ios/ohos/safari/windows/unknown）。
- 设备退出登录：原版 kickDevice 流程（免码→需要验证→安全验证弹窗 op=6），绑定主设备 op=12。

### 26.4 ZIP 云解压
- 新增 ZipPreviewActivity：archive/file/list → status 轮询 → uncompress；VIP 横幅、目录树、勾选/全选、解压到文件夹。
- FilesFragment：zip/rar/7z/tar/gz… 点击直接进入云解压预览。

### 26.5 传输页
- 下载落盘改 Download/123云盘（MediaStore RELATIVE_PATH）。
- openDownloaded 完整移植旧版 openDownloadedFile（MediaStore 前缀查询→Download 子目录→根目录→私有目录；apk 安装器 / PanProvider content://）。
- 列表底部增加 112dp 空白（防底栏遮挡最后一项）；过滤「已取消」任务；删除按钮改 icon_file_delete 图标。
- 通知：下载完成只在「进行中→结束」时提示一次，进 App 不再重复显示。

### 26.6 图标体系
- PanNative-icons/app-icons 全量文件类型图标 SVG→VectorDrawable（32 个，删除同名 PNG）。
- tab 六态图标（home/transmission/user × choose/unchoose）转 XML，MainActivity 按选中切换。
- VIP 三态：vip_blue / vip_gold / vip_gray。
- 我的页：分享/接收/回收站用 111图 webp；直链 copy_link、储存空间 icon_points_vip、顶栏设置 icon_user_set 转 XML。
- 文件夹 foler.svg、音频播放/暂停、back 均转 XML。
- App 图标使用旧工程 mipmap/ic_launcher.png。

### 26.7 其他
- 更换邮箱页改为原版全宽白底输入框布局。
- 注销页按原版重做（重要提示卡 + 校验身份卡 + 红色确认注销）。
- 消息中心点击消息不再整表重载（防闪）。
- 图片预览：现代化细圆弧 LoadingRing；单指任意拖动。
- 回收站列表与「我的分享」一致的横向布局；清空按钮 pill 化。
- 图片列表缩略图：修复 ThumbCache 异步链（此前 bmp 永远为空），128px 缓存 + 圆角。


---

## 27. 本轮（1.7.320 · 文件选择器 / 第三方上传 / JiaoZiVideoPlayer）

### 27.1 文件选择器（自写原生，不依赖系统文件管理器）
- 新增 `ui/FilePickerActivity`：文件多选 / 文件夹选择两种模式；MANAGE_EXTERNAL_STORAGE 权限引导（已授权 appops）。
- 系统返回键逐级返回；顶栏返回按钮直接退出。
- 面包屑每级可点击；「排序」按钮（名称↑/↓、日期↓、大小↑/↓）。
- 文件行显示系统真实文件图标（queryIntentActivities）+ 修改日期 + 大小；文件夹用 foler.xml。
- 状态栏白色沉浸、布局上移；上传入口改为 FilePicker（FilesFragment pickNativeFiles/pickNativeFolder + uploadNativeFolder）。

### 27.2 第三方上传
- Manifest MainActivity 增加 SEND / SEND_MULTIPLE `*/*` filter。
- MainActivity.handleUploadIntent：接收 EXTRA_STREAM（单/多）→ MovePickerDialog 选择目标文件夹 → UploadManager.addFile 加入上传队列。

### 27.3 视频预览（JiaoZiVideoPlayer 7.7.0）
- deps 集成 `jiaozivideoplayer.aar`（classes.jar + res + libs.txt + rpackages cn.jzvd）。
- `VideoPreviewActivity` 改用 `JzvdStd`：内置手势（进度/音量/亮度）、全屏按钮；额外「小窗」按钮调用 setScreenTiny()。
- 主题改 MiuixTheme（AppCompat 兼容）。

### 27.4 其他
- 接收分享/跨盘/直链输入框：单行横向滚动 + 长按清空。
- 接收分享支持夸克/UC/天翼链接识别 → 跳转 CrossPanActivity 并自动填链接/提取码（CrossPan.detect 增加 189）。
- ZipPreview：系统返回逐级返回、顶栏按钮直接关闭；顶栏再上移 8dp。
- 文本/HTML 预览标题垂直居中（与按钮同行）。
- 回收站删除按钮文字「删除」、与还原等宽。
- 清理未引用图标（44 个 png/xml 移除）。

---

## 28. 本轮（PDF / Office / TXT 缩放修复 + xlsx 显示修复；1.7.504 构建通过）

### 28.1 新增 `ui/ZoomLayout.kt`（严格参考旧版 app.js PDF 预览逻辑）
- 旧版 PDF：`img.style.width = zoom*100%` + 外层 `overflow:auto`，缩放只改内容显示宽度，拖动交给滚动容器。
- 原生实现：`ZoomLayout` 内部按基准宽度排版，`scale` 只改变内容显示尺寸；`scrollX/scrollY` 按缩放后的内容尺寸计算并限制边界，支持双指缩放 + 单指拖动（横竖双向）+ 惯性滚动。
- 不再对整棵 View 树做 `scaleX/scaleY + translation`（旧实现放大后滚动范围不跟着变，拖不到边缘、位置乱飘）。

### 28.2 PDF / DOCX / PPTX
- `PdfPreviewActivity`：页面列表改用 `ZoomLayout`（0.5x~4x），目录跳页同步换算缩放后的 Y 坐标。
- `OfficePreviewActivity`：docx / wps / pptx 改用 `ZoomLayout`（0.5x~3x），文字、表格、图片整体缩放不重排。

### 28.3 TXT / JS 等字符类文件
- 移除对 `EditText` 的 `scaleX/scaleY + translation`（原版注释明确：textarea 不能用 transform 缩放，光标/选区会错位）。
- 改为双指捏合只改字号（默认 14px，范围 2~32px），与旧版 `_setFs` 一致。
- 按用户要求**不加 A-/A+ 按钮**。

### 28.4 XLSX 显示 / 缩放
- 按单元格 `r="A1"` 的列号解析并补齐空单元格，解决缺列导致整行错位的问题。
- 列宽按内容自适应（min 46dp / max 240dp），去掉固定 92dp 导致的截断/错位。
- xlsx 也使用 `ZoomLayout`（0.5x~3x，`interactiveChild=true` 保留单元格点击编辑）。
- `saveXlsx` 修复：编辑空白单元格时原实现会把 `<c>` 加到每一行，现按行号定位对应 `<row>` 插入。

### 28.5 视频
- 按用户要求回撤 `VideoPreviewActivity` 为原 JiaoZiVideoPlayer 版本（不改动）。

> 构建：`sh build.sh` → `build/123pan-mobile-1.7.504.apk`（构建通过；用户要求不做真机实测）。

---

## 29. 本轮（完整 XLS/XLSX + 外部文件打开；1.7.508 构建通过）

### 29.1 XLS / XLSX：改用旧版同款 SheetJS
- 复制旧版 `assets/lib/xlsx.full.min.js` 到 `app/src/main/assets/lib/xlsx.full.min.js`。
- 新增 `XlsxPreviewActivity` + `assets/xlsx_viewer.html`：
  - 用 `XLSX.read` 完整解析 xls/xlsx（多 Sheet、公式结果、日期、合并单元格数据）；
  - 复刻原版 `renderXlsxPreview`：顶部 Sheet 标签、表格、单元格 `contenteditable` 编辑；
  - 双指缩放按原版 `bindPinchZoom`：只改 `table.style.zoom`（0.5x~3x），外层 `overflow:auto` 负责移动；
  - 保存用 `XLSX.utils.aoa_to_sheet` + `XLSX.write`（xls 尝试 `biff8`，失败回退 xlsx）。
- `FilesFragment` 的 xls/xlsx 预览路由改到 `XlsxPreviewActivity`。

### 29.2 外部文件打开
- 新增 `ExternalOpenActivity` + `LocalFileServer`：
  - 接收 `ACTION_VIEW`（content:// / file://），复制到 cache，生成 `http://127.0.0.1:<port>/f/<token>` 本地预览地址（支持 Range，音频/视频可拖动）；
  - 按扩展名分流：xls/xlsx → XlsxPreviewActivity；txt/html 等 → TextPreviewActivity；docx/wps/pptx → OfficePreviewActivity；pdf → PdfPreviewActivity；音频/视频/图片 → 对应预览页。
- AndroidManifest 增加 ExternalOpenActivity 的 VIEW intent-filter（PDF、Excel、Word、PPT、text/*、javascript/json/xml、audio/*、video/*、image/*、octet-stream，以及 file:// 扩展名 pathPattern）。
- 新增 `res/xml/network_security_config.xml` + `usesCleartextTraffic="true"`，修复外部打开时
  `Cleartext HTTP traffic to 127.0.0.1 not permitted`（LocalFileServer 的 http 回环地址）。

> 构建：`sh build.sh` → `build/123pan-mobile-1.7.508.apk`（构建通过；不做真机实测）。

---

## 30. 本轮（原生 XLS/XLSX + 外部打开原位读写 + 下载目录；1.7.513 构建通过）

### 30.1 彻底移除 xlsx.full.min.js / xlsx_viewer.html
- 已删除 `assets/lib/xlsx.full.min.js` 与 `assets/xlsx_viewer.html`。
- 新增 `model/SheetIO.kt` + 原生 `XlsxPreviewActivity`：
  - XLSX：原生解析 `workbook.xml` / rels / sharedStrings / styles / worksheet XML，支持多 Sheet、空单元格补齐、日期/数字/字符串、列宽；
  - XLS：使用纯 Java `jxl-2.6.12.jar`（JExcelApi，无 AWT/WebView）读取和写入 BIFF8；
  - 表格渲染：原生 `TableLayout`，首行表头底色+加粗、单元格 1px 边框、固定列宽，避免“全是文字/只有框线”；
  - 缩放/移动：`ZoomLayout` 双指 0.5~3x，内容宽度变化 + 双向滚动，与 PDF 同一套逻辑；
  - 编辑：单元格可编辑，保存时 xlsx 只回写编辑过的单元格（保留原工作簿其它内容），xls 用 JExcelApi 重写。
- `FilesFragment` 与外部打开均改为 `XlsxPreviewActivity`。

### 30.2 外部打开：不进缓存、原位读取、原位保存
- `LocalFileServer` 不再复制到 cache：
  - `file://` 直接 `RandomAccessFile` 读取原文件；
  - `content://` 直接通过 `ContentResolver.openFileDescriptor` + `Os.lseek` 原位读取，支持 Range。
- `ExternalOpenActivity` 不再 `copyToCache`；`takePersistableUriPermission` 尽量保留读权限。
- 外部打开后编辑保存：
  - `TextPreviewActivity` / `XlsxPreviewActivity` 收到 `EXTRA_EXTERNAL_URI` 时直接写回原文件/原 content URI；
  - 不进入上传队列、不提示上传。
- 仍保留云盘文件原有的“保存后上传”流程（仅外部打开走原位保存）。

### 30.3 下载目录
- 新增 `net/DownloadPaths.kt`：默认根目录 `/storage/emulated/0/123网盘`。
- `Tasks` / `Downloader` / `CrossPan` 优先直接写该根目录；不可写时回退 MediaStore/私有目录。
- `TransfersFragment` 打开已下载文件的查找顺序同步改为 `根目录/123网盘 → Download 根目录 → 私有目录`。
- `Session.DEFAULT_DOWNLOAD_SUBDIR` 默认值改为 `123网盘`。

> 构建：`sh build.sh` → `build/123pan-mobile-1.7.513.apk`（构建通过；未做真机实测）。

---

## 31. 本轮（表格性能/列宽 + 视频播放器替换；1.7.514 构建通过）

### 31.1 XLS / XLSX 表格性能与显示
- `XlsxPreviewActivity` 不再为每个单元格创建 `EditText`，改为：
  - 预览/编辑都用轻量 `TextView` 渲染表格（表头加粗+浅灰底、1px 网格边框）；
  - 点击「编辑」只切换 `ZoomLayout.interactiveChild`，**不重建整张表**，解决点击编辑卡几秒；
  - 点单元格弹出输入框修改，保存时写回 `SheetData.rows` / `edits`。
- 列宽不再固定 96dp：按每列内容长度估算（60~240dp），长文本自动换行，解决文字显示不全；
- XLS 读取按 `Cell.column` 计算真实列数，避免 JExcelApi `getColumns()` 异常导致所有内容挤成一列。

### 31.2 视频播放器
- 移除 JiaoZiVideoPlayer（`cn.jzvd`）及其 jar 依赖。
- `VideoPreviewActivity` 改为 Android 系统 `VideoView` / `MediaPlayer`（公开 API、零额外库体积）：
  - 本地文件、HTTP 流均可直接播放；
  - 保留播放/暂停、进度拖动、左右滑动快进、上下滑动音量、画中画；
  - 不再使用 `MediaPlayer.setDataSource(String, Map)` 隐藏 API，避免 Android 12/targetSdk34 一直转圈。

### 31.3 验证
- `sh build.sh` → `build/123pan-mobile-1.7.514.apk` 构建通过。
- 已安装到设备做冒烟验证：`sample1.xlsx` 外部打开能显示 5 列表格（Postcode/Sales_Rep_ID/...），本地 mp4 外部打开能进入 `VideoPreviewActivity` 并开始播放（MediaPlayer state:started）。

---

## 32. 本轮（视频仿 JiaoZi UI / 音频波形+旋转封面 / 外部保存权限；1.7.515 构建通过）

### 32.1 视频播放界面
- 系统 `VideoView` 播放器按 JiaoZi 标准布局重做：
  - 顶栏固定屏幕顶部：返回 + 标题 + 右侧时间；48dp、黑色渐变；
  - 底栏固定屏幕底部：当前时间 + 细 SeekBar + 总时长 + 全屏按钮；50dp、黑色渐变；
  - 底部 2dp 细进度条；
  - 中央播放/暂停按钮、加载圈；
  - 视频默认铺满全屏，`onPrepared` 后按文件宽高比居中显示（黑边）；
  - 横竖屏切换后重新按文件比例适配。

### 32.2 音频预览
- 新增 `ui/WaveSeekBar.kt`：波浪柱状进度条，播放时波浪缓慢流动，可点击/拖动跳转。
- `AudioPreviewActivity`：
  - 用 `WaveSeekBar` 替换系统 SeekBar；
  - 封面唱片 `ObjectAnimator` 12s/圈持续旋转，播放开始/继续时旋转，暂停/完成/错误时停止；
  - 保留原白玻璃卡片、时间显示、播放按钮。

### 32.3 外部打开保存权限
- `ExternalFileUtil` 增加 `content://` → 真实文件路径解析：
  - `com.android.externalstorage.documents` 的 `primary:...` / `volume:...`；
  - MediaStore / Downloads provider 的 `_data` 查询；
  - 最后再尝试 `ContentResolver.openOutputStream(uri, "w"/"rwt")`。
- `ExternalOpenActivity` 的 `takePersistableUriPermission` 同时申请读/写权限。
- 修复外部打开编辑保存时 `Permission Denial: opening provider ...`。

> 构建：`sh build.sh` → `build/123pan-mobile-1.7.515.apk`（构建通过；已安装冒烟测试音频/视频页面可打开）。

---

## 33. 本轮（语法高亮 / 视频 UI / 音频波形 / 跨盘识别 / 1.7.524）

### 33.1 文本语法高亮
- 从 `/storage/emulated/0/MobiCode Studio/语法/` 的 xml/json/js/html/css/bat.mtsx 提取规则，新增 `ui/SyntaxHighlighter.kt`。
- 支持 XML、JSON、JavaScript、HTML、CSS、BAT；HTML 只在源码/编辑态高亮，渲染预览仍走 WebView。
- `TextPreviewActivity` 编辑时 120ms 防抖刷新 span，不改变文本和光标位置。

### 33.2 视频
- 改为 Media3 ExoPlayer core + SurfaceView（不引入 media3-ui / PlayerView 资源），保留顶栏仿 JiaoZi 48dp 布局。
- 底部只保留 3dp 蓝色进度条，去掉时间/拖动条；视频默认铺满，准备完成后按文件比例居中（fit，不裁剪）。
- 移除 `media3-database`、`media3-container` 非播放必需模块；JiaoZi 已移除。
- 本地/在线视频冒烟测试可进入 MediaCodec 播放。

### 33.3 音频
- 新增 `ui/WaveSeekBar.kt` 波浪进度条，播放时波浪流动。
- `AudioPreviewActivity` 封面唱片随播放旋转（ObjectAnimator 12s/圈），暂停/完成停止。

### 33.4 跨盘 / 深链
- `CrossPan.detect` 增加移动云、小飞机、蓝奏优享、蓝奏、光鸭、百度、天翼域名识别；`displayName` 统一标签。
- `CrossPan.candidates` 增加 `/w/i/`、`linkId=`、`surl=`、蓝奏/百度路径候选。
- 新增 `net/ExtraPan.kt`：
  - 蓝奏云：分享页/iframe/ajaxm 取直链；
  - 移动云盘：AES-CBC（PVGDwmcvfs1uV3d1）+ getOutLinkInfoV6/dlFromOutLinkV3；
  - 天翼云盘：getShareInfoByCodeV2/listShareDir/getFileDownloadUrl；
  - 百度/小飞机/蓝奏优享/光鸭：先给出明确 Cookie/Token 提示，后续接完整解析。
- AndroidManifest 增加移动云/小飞机/蓝奏/优享/光鸭/百度/天翼深链 host（含蓝奏常见子域与 http）。

> 构建：`sh build.sh` → `build/123pan-mobile-1.7.524.apk`（构建通过）。

---

## 34. 本轮（代码回撤到 1.7.521 + 仅保留蓝奏云链接识别；1.7.525）

- 删除 `net/ExtraPan.kt`，移除 1.7.521 之后的移动云/小飞机/优享/光鸭/百度解析代码。
- `CrossPan` 回撤到 1.7.521 状态，仅保留：
  - 原有夸克/UC/天翼识别；
  - 新增蓝奏云链接识别 `detect` / `candidates`；
  - 新增 `net/LanzouPan.kt` 基础解析（分享页 → iframe → ajaxm 取直链）。
- `CrossPanActivity` 提示恢复为「夸克/UC/蓝奏云」。
- 移除 1.7.521 之后新增的移动云/小飞机/蓝奏/优享/光鸭/百度/天翼深链 host；不添加蓝奏深链。
- 回撤 Xlsx 的选中保留改动；恢复 `media3-database` / `media3-container`（与 1.7.521 依赖一致）。
- 构建：`build/123pan-mobile-1.7.525.apk`，大小 6,626,259 字节（与 1.7.521 相同）。
