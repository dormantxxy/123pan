# -*- coding: utf-8 -*-
import io, os, sys, shutil, re

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def read(rel):
    return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()

def write(rel, s):
    p = os.path.join(ROOT, rel)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    io.open(p, "w", encoding="utf-8", newline="").write(s)
    print("[OK] " + rel)

def patch(rel, old, new, count=1):
    s = read(rel)
    n = s.count(old)
    if n != count:
        print("[FAIL] %s: expected %d, found %d" % (rel, count, n))
        print(old[:400]); sys.exit(1)
    write(rel, s.replace(old, new, count))

# ============ 1. 安装第二批 XML ============
SRC = os.path.join(ROOT, "tools/svg_xml2")
DST = os.path.join(ROOT, "app/src/main/res/drawable")
for p in sorted(os.listdir(SRC)):
    if p.endswith(".xml"):
        shutil.copyfile(os.path.join(SRC, p), os.path.join(DST, p))
        print("[XML2] " + p)

# tab_user_choose.xml 去掉 pattern 变成的黑色方块 path
p = os.path.join(DST, "tab_user_choose.xml")
s = io.open(p, "r", encoding="utf-8").read()
s = s.replace('    <path android:pathData="M8.62,13.17 H15.62 V20.17 H8.62 Z" android:fillColor="#FF000000" />\n', '')
io.open(p, "w", encoding="utf-8", newline="").write(s)

# ============ 2. 删除冲突的旧 XML / PNG ============
for n in ["ic_mine_share", "ic_mine_receive", "ic_mine_recycle"]:
    fp = os.path.join(DST, n + ".xml")
    if os.path.exists(fp):
        os.remove(fp); print("[DEL] drawable/%s.xml" % n)
for d in [os.path.join(ROOT, "app/src/main/res")] + [os.path.join(ROOT, "app/src/main/res", x) for x in os.listdir(os.path.join(ROOT, "app/src/main/res")) if x.startswith("drawable-")]:
    fp = os.path.join(d, "foler.png")
    if os.path.exists(fp):
        os.remove(fp); print("[DEL] " + os.path.relpath(fp, ROOT))

# ============ 3. 复制 webp 图标 ============
BASE = "/storage/emulated/0/MobiCode Studio/111图"
HD = os.path.join(ROOT, "app/src/main/res/drawable-xxxhdpi")
os.makedirs(HD, exist_ok=True)
copies = {
    "设备管理和登录记录图标/icon_device_android.webp": "dev_android.webp",
    "设备管理和登录记录图标/icon_device_chrome.webp": "dev_chrome.webp",
    "设备管理和登录记录图标/icon_device_edge.webp": "dev_edge.webp",
    "设备管理和登录记录图标/icon_device_firefox.webp": "dev_firefox.webp",
    "设备管理和登录记录图标/icon_device_ios.webp": "dev_ios.webp",
    "设备管理和登录记录图标/icon_device_ohos.webp": "dev_ohos.webp",
    "设备管理和登录记录图标/icon_device_safari.webp": "dev_safari.webp",
    "设备管理和登录记录图标/icon_device_unknown.webp": "dev_unknown.webp",
    "设备管理和登录记录图标/icon_device_windows.webp": "dev_windows.webp",
    "设备管理和登录记录图标/icon_fail.webp": "dev_fail.webp",
    "我的界面/recycle_no_data_new.webp": "ic_mine_recycle.webp",
    "我的界面/icon_problem_classify_3.webp": "ic_mine_share.webp",
    "我的界面/icon_problem_classify_6.webp": "ic_mine_receive.webp",
}
for rel, dst in copies.items():
    shutil.copyfile(os.path.join(BASE, rel), os.path.join(HD, dst))
    print("[WEBP] " + dst)

# ============ 4. DevicePages：设备图标映射 & 绑定页大图标 ============
DEV = "app/src/main/java/com/pan/mobile/ui/DevicePages.kt"
s = read(DEV)
start = s.find("/** 设备类型 → 内置图标（原版 LI_ICON_PHONE / LI_ICON_WEB / LI_ICON_PC / LI_ICON_UNK 线框图标） */")
end = s.find("/**\n * 设备身份验证弹窗")
if start < 0 or end <= start:
    print("[FAIL] devIconRes boundaries"); sys.exit(1)
new_fn = '''/** 设备类型 → 内置图标（111图/设备管理和登录记录图标，直接应用 webp） */
fun devIconRes(raw: String): Int {
    val s = raw.lowercase()
    return when {
        s.contains("chrome") -> R.drawable.dev_chrome
        s.contains("edge") -> R.drawable.dev_edge
        s.contains("firefox") -> R.drawable.dev_firefox
        s.contains("safari") -> R.drawable.dev_safari
        s.contains("web") || s.contains("browser") || s.contains("h5") ||
            s.contains("html") || s.contains("网页") || s.contains("浏览器") ||
            s.contains("小程序") || s.contains("mini") -> R.drawable.dev_chrome
        s.contains("windows") || s.contains("pc") || s.contains("desktop") ||
            s.contains("computer") || s.contains("macos") || s.contains("mac os") ||
            s.contains("linux") || s.contains("win") || s.contains("电脑") ||
            s.contains("桌面") -> R.drawable.dev_windows
        s.contains("ios") || s.contains("iphone") || s.contains("ipad") -> R.drawable.dev_ios
        s.contains("ohos") || s.contains("harmony") || s.contains("鸿蒙") -> R.drawable.dev_ohos
        s.contains("android") || s.contains("phone") || s.contains("mobile") ||
            s.contains("手机") || s.contains("平板") -> R.drawable.dev_android
        else -> R.drawable.dev_unknown
    }
}

'''
s = s[:start] + new_fn + s[end:]
write(DEV, s)
print("[OK] devIconRes rewritten")

# MainDeviceActivity 大图标
patch(DEV,
'''        center.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_dev_phone)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(54f), dp(54f)).apply { gravity = Gravity.CENTER_HORIZONTAL })''',
'''        center.addView(ImageView(this).apply {
            setImageResource(R.drawable.dev_android)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(64f), dp(64f)).apply { gravity = Gravity.CENTER_HORIZONTAL })''')

# ============ 5. PageActivity 返回按钮 -> back.xml ============
PAGE = "app/src/main/java/com/pan/mobile/ui/PageActivity.kt"
patch(PAGE,
'''        val back = TextView(this).apply {
            text = "‹"
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f * d)
            setPadding(0, 0, 0, dp(3f))
            isClickable = true
            setOnClickListener { finish() }
        }''',
'''        val back = ImageView(this).apply {
            setImageResource(com.pan.mobile.R.drawable.back)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            isClickable = true
            setOnClickListener { finish() }
        }''')

# ============ 6. AudioPreviewActivity 播放/暂停图标 ============
AUDIO = "app/src/main/java/com/pan/mobile/AudioPreviewActivity.kt"
s = read(AUDIO)
s = s.replace("R.drawable.ic_play", "R.drawable.audio_play").replace("R.drawable.ic_pause", "R.drawable.audio_pause")
write(AUDIO, s)

# ============ 7. MainActivity tab 双态图标 ============
MAIN = "app/src/main/java/com/pan/mobile/MainActivity.kt"
patch(MAIN,
'''    private val tabIcons = listOf(R.drawable.tab_files, R.drawable.tab_transfers, R.drawable.tab_mine)''',
'''    private val tabIcons = listOf(R.drawable.tab_home_unchoose, R.drawable.tab_transmission_unchoose, R.drawable.tab_user_unchoose)
    private val tabIconsOn = listOf(R.drawable.tab_home_choose, R.drawable.tab_transmission_choose, R.drawable.tab_user_choose)''')

patch(MAIN,
'''            val icon = cell.getChildAt(0) as? ImageView
            if (icon != null) {
                (icon.layoutParams as? LinearLayout.LayoutParams)?.let { p ->
                    p.width = dp(23)                            // .tab-icon{width:23px}
                    p.height = dp(23)
                    icon.layoutParams = p
                }
                icon.imageTintList = null                       // 库会给图标着色 → 还原原始配色
                val on = i == sel
                icon.alpha = if (on) 1f else 0.5f               // opacity: 1 / .5
                icon.colorFilter =
                    if (on) null
                    else ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })  // grayscale(1)
            }''',
'''            val icon = cell.getChildAt(0) as? ImageView
            if (icon != null) {
                (icon.layoutParams as? LinearLayout.LayoutParams)?.let { p ->
                    p.width = dp(23)                            // .tab-icon{width:23px}
                    p.height = dp(23)
                    icon.layoutParams = p
                }
                icon.imageTintList = null                       // 库会给图标着色 → 还原原始配色
                val on = i == sel
                // 用户要求：tab 使用选中 / 未选中两套 SVG（转 XML）
                icon.setImageDrawable(getDrawable(if (on) tabIconsOn[i] else tabIcons[i]))
                icon.alpha = 1f
                icon.colorFilter = null
            }''')

# ============ 8. ZipPreviewActivity：x / 全选上移 20dp ============
ZIP = "app/src/main/java/com/pan/mobile/ui/ZipPreviewActivity.kt"
patch(ZIP,
'''        val header = FrameLayout(this).apply {
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(0, statusBarH, 0, 0)
        }''',
'''        val header = FrameLayout(this).apply {
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(0, statusBarH, 0, 0)
            clipChildren = false
        }''')
patch(ZIP,
'''        header.addView(exit, FrameLayout.LayoutParams(WRAP, dp(30f)).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            leftMargin = dp(18f)
        })''',
'''        exit.translationY = -dp(20f)
        header.addView(exit, FrameLayout.LayoutParams(WRAP, dp(30f)).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            leftMargin = dp(18f)
        })''')
patch(ZIP,
'''        header.addView(selAllBtn, FrameLayout.LayoutParams(WRAP, dp(30f)).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            rightMargin = dp(18f)
        })''',
'''        selAllBtn.translationY = -dp(20f)
        header.addView(selAllBtn, FrameLayout.LayoutParams(WRAP, dp(30f)).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            rightMargin = dp(18f)
        })''')

# ============ 9. ThumbCache：修复异步下载（原实现把异步当同步，永远 null） ============
TH = "app/src/main/java/com/pan/mobile/ui/ThumbCache.kt"
s = read(TH)
start = s.find("    private fun loadNetwork(ctx: Context, f: PanFile, cb: (Bitmap?) -> Unit) {")
end = s.rfind("}\n")
if start < 0 or end <= start:
    print("[FAIL] ThumbCache.loadNetwork boundaries"); sys.exit(1)
new_thumb = '''    private fun loadNetwork(ctx: Context, f: PanFile, cb: (Bitmap?) -> Unit) {
        if (pending.containsKey(f.fileId)) {
            pending[f.fileId]?.add(cb)
            return
        }
        pending[f.fileId] = mutableListOf(cb)
        // 先异步取下载直链，再在线程池里下载并解码（原实现把异步回调当同步用 → bmp 永远为空）
        PanApi.downloadUrl(f) { url, _ ->
            if (url.isNullOrEmpty()) {
                ui.post {
                    val cbs = pending.remove(f.fileId)
                    cbs?.forEach { it(null) }
                }
                return@downloadUrl
            }
            pool.execute {
                val result = runCatching {
                    val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 15000
                    conn.readTimeout = 30000
                    conn.instanceFollowRedirects = true
                    conn.setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                    val bytes = conn.inputStream.use { it.readBytes() }
                    var b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    val size = 128
                    if (b != null && (b.width > size || b.height > size)) {
                        val scale = minOf(size.toFloat() / b.width, size.toFloat() / b.height)
                        b = Bitmap.createScaledBitmap(
                            b,
                            (b.width * scale).toInt().coerceAtLeast(1),
                            (b.height * scale).toInt().coerceAtLeast(1),
                            true
                        )
                    }
                    if (b != null) {
                        val dir = File(ctx.cacheDir, "thumb")
                        dir.mkdirs()
                        FileOutputStream(diskFile(ctx, f.fileId)).use { os ->
                            b.compress(Bitmap.CompressFormat.JPEG, 82, os)
                        }
                    }
                    b
                }.getOrNull()
                ui.post {
                    val cbs = pending.remove(f.fileId)
                    if (result != null) mem.put(f.fileId, result)
                    cbs?.forEach { it(result) }
                }
            }
        }
    }
}
'''
s = s[:start] + new_thumb
write(TH, s)
print("[OK] ThumbCache.loadNetwork rewritten")

print("ALL OK")
