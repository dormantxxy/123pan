package com.pan.mobile

import android.content.Intent
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.example.liquidglass.LiquidGlassTabBar
import com.example.liquidglass.LiquidGlassView
import com.pan.mobile.net.Session
import com.pan.mobile.net.PanApi
import com.pan.mobile.net.UploadManager
import com.pan.mobile.ui.AppealActivity
import com.pan.mobile.ui.Bars
import com.pan.mobile.ui.Dialogs
import com.pan.mobile.net.CrossPan
import com.pan.mobile.ui.AnnounceActivity
import com.pan.mobile.ui.CrossPanActivity
import com.pan.mobile.ui.FilesFragment
import com.pan.mobile.ui.FileState
import com.pan.mobile.ui.HistoryActivity
import com.pan.mobile.ui.MineFragment
import com.pan.mobile.ui.NoticeActivity
import com.pan.mobile.ui.ReceiveActivity
import com.pan.mobile.ui.SettingsActivity
import com.pan.mobile.ui.ShareKey
import com.pan.mobile.ui.TopBar
import com.pan.mobile.ui.TransfersFragment
import kotlin.math.abs

/**
 * 123云盘 — 主界面
 *
 * 底栏使用开源库 QWEA0/Liquid-Glass-Android 的 LiquidGlassTabBar
 * （真实 SDF 折射 + 物理色散 + 传感器驱动镜面反射；MIT；View 体系；API 24+）
 *
 * 底栏交互严格对齐原版 app.js：
 *   - 点页面 tab → 切页（原：tab click → switchView）
 *   - 长按「主页」500ms → 显示底部工具栏（整理·上传·新建·去重）+ 震动 20ms
 *   - 400ms 内双击「主页」→ 回到主目录（无提示）
 *   - 切走 / 回到文件页 → 工具栏收起（原：updateToolbarVisibility）
 *
 * 状态栏：原版由 JS 把「#topbar 的实测背景色」下发给原生 setStatusBarColor，
 * 这里等价实现：状态栏颜色 = 当前页顶部颜色（三页顶栏都是白色/深色主题为 #1A1F26），
 * 并按亮度切换状态栏图标明暗，保证「沉浸且与下方颜色一致」。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var content: FrameLayout
    /** 内容层（顶栏 + 列表，不含底栏）：作为底栏液态玻璃的背景捕获源 */
    private lateinit var contentCol: LinearLayout
    private lateinit var tabBar: LiquidGlassTabBar
    private lateinit var topBar: TopBar
    private var currentTab = 0

    private val titles = listOf("主页", "传输列表", "我的")
    private val tabIcons = listOf(R.drawable.tab_home_unchoose, R.drawable.tab_transmission_unchoose, R.drawable.tab_user_unchoose)
    private val tabIconsOn = listOf(R.drawable.tab_home_choose, R.drawable.tab_transmission_choose, R.drawable.tab_user_choose)

    // 原始 #tabbar 规格（1 CSS px == 1 dp）
    private val BAR_H_DP = 64           // border-box：62 内容 + 上下各 1px 边框
    private val BAR_BOTTOM_DP = 12      // bottom: 12px
    private val BAR_SIDE_FRAC = 0.125f  // left/right: 12.5% → 宽 75%

    // 底栏「主页」手势状态（对齐原版 initFileTabDoubleClick / initToolbarLongPress）
    private val ui = Handler(Looper.getMainLooper())
    private var homePressActive = false
    private var homeLongFired = false
    private var homeClicks = 0
    private var longPressTask: Runnable? = null
    private var clickResetTask: Runnable? = null

    companion object {
        private const val CONTENT_ID = 0x0F0F0001

        /** 外部打开时可选指定初始 tab（0=主页 1=下载 2=我的） */
        private const val EXTRA_TAB = "tab"

        /** Fragment tag：add/hide/show 保留三页实例（切 tab 不重建、不重置目录） */
        private const val TAG_FILES = "tab_files"
        private const val TAG_TRANSFERS = "tab_transfers"
        private const val TAG_MINE = "tab_mine"

        /** 各页顶部颜色（原版 #topbar：文件页搜索栏纯白；传输/我的页白 92% 叠加页面底 → 近似白） */
        private const val TOP_LIGHT = 0xFFFFFFFF.toInt()
        private const val TOP_DARK = 0xFF1A1F26.toInt()

        /** 本应用当前是否深色（跟随系统） */
        fun isDark(ctx: android.content.Context): Boolean =
            (ctx.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES

        fun topColor(ctx: android.content.Context): Int = if (isDark(ctx)) TOP_DARK else TOP_LIGHT
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Session.init(this)   // 会话 / 设备身份（pan_prefs、loginuuid）
        CrossPan.init(this)   // 跨盘 Cookie 存储（crosspan）
        // 外部唤醒（网页/其他App分享链接）：先暂存，登录完成后统一消费
        deepLinkOf(intent)?.let { Session.pendingLink = it }
        UploadManager.load(this)   // 恢复上次未完成的上传任务（pan_uploads）
        com.pan.mobile.net.Tasks.init(this)   // 下载任务持久化 + 通知渠道

        // 未登录 → 先去登录页（登录成功后 LoginActivity 启动本页并 finish 自己）
        if (!Session.isLoggedIn) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFFF0F2F8.toInt())
        }

        // 顶栏 #topbar + 内容区：纵向排列（顶栏在状态栏之下，与原版 WebView 布局一致）；
        // 液态底栏仍然浮在最上层
        // 顶栏右侧动作（仅我的页显示）：消息铃铛 → 消息中心；设置 → 设置页
        topBar = TopBar(this, onSearch = { kw -> filesFragment()?.doSearch(kw) },
            onActions = { act ->
                val i = when (act) {
                    "msg" -> Intent(this, NoticeActivity::class.java)
                    else -> Intent(this, SettingsActivity::class.java)
                }
                startActivity(i)
            })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        contentCol = col
        col.addView(
            topBar.root,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        content = FrameLayout(this).apply { id = CONTENT_ID }
        col.addView(
            content,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        root.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // ===== 液态玻璃底栏（参数取自《底栏适配.txt》最终效果 v14） =====
        tabBar = LiquidGlassTabBar(this).apply {
            val d = resources.displayMetrics.density
            enableBackdropBlur = true
            // 24f = 性能/观感平衡点（原 40f 太奶、也偏重）
            blurAmount = 24f
            highQualityBlur = true
            // Android 12+ 走 GPU 硬件模糊
            useHardwareBlurWhenPossible = true
            enableChromaticDispersion = false
            enableChromaticAberration = false
            enableEdgeHighlight = true
            // 库自带阴影是方形直角 → 关掉；底栏不加任何描边（保持原样）
            enableShadow = false
            // ★ 核心：每帧重捕获，否则会残留旧画面（不要设 enableOptimizedCapture）
            enableDynamicBackground = true
            enableAdaptiveTint = false
            // 原版 border-radius: 31px
            val r31 = 31f * d
            cornerRadiusTopLeft = r31
            cornerRadiusTopRight = r31
            cornerRadiusBottomLeft = r31
            cornerRadiusBottomRight = r31
            // 选中色 = var(--primary) #4F7CFF；必须在 setTabs 之前设，否则内部先用了默认白色
            selectedTintColor = 0xFF4F7CFF.toInt()
            // 三等分：每格 = 图标 + 标题
            setTabs(titles.mapIndexed { i, t ->
                LiquidGlassTabBar.TabItem(t, this@MainActivity.getDrawable(tabIcons[i]))
            })
            selectedIndex = 0
            // 背景源取「内容层」（顶栏 + 列表），不含底栏自身
            // → 液态模糊不会拍到自己的图标/文字，杜绝残留
            runCatching { backdropSource = contentCol }
            onTabSelected = { index ->
                switchTab(index)
                tabBar.post { tuneTabBar() }   // 库每次切换都会重刷样式，动画后再纠正一次
            }
        }

        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(BAR_H_DP)
        ).apply {
            gravity = Gravity.BOTTOM
            val side = (resources.displayMetrics.widthPixels * BAR_SIDE_FRAC).toInt()
            leftMargin = side
            rightMargin = side
            bottomMargin = dp(BAR_BOTTOM_DP)
        }
        root.addView(tabBar, lp)

        setContentView(root)

        // 真沉浸：内容绘制到状态栏下，状态栏透明（露出的就是顶部栏颜色）
        Bars.immersive(window)
        applyStatusBar()

        // 软键盘弹出时不压缩布局/不回推底栏（键盘盖住内容即可，底栏固定在底部）
        try {
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        } catch (ig: Throwable) {
            // 忽略
        }

        // 底栏手势：长按主页=显示工具栏；400ms 双击主页=回主目录
        tabBar.setOnTouchListener { v, e -> onTabBarTouch(v, e) }

        // 布局完成后微调库内部视图（图标尺寸 / 居中 / 配色）
        tabBar.post {
            tuneTabBar()
            hideFilesToolbar()
        }
        switchTab(0)

        // 外部打开跳到指定 tab（调试/后续深链可用）
        intent?.getIntExtra(EXTRA_TAB, -1)?.takeIf { it in 0..2 }?.let { tab ->
            ui.post { switchTab(tab) }
        }

        // 消费外部分享链接（登录前暂存/刚收到）
        ui.post { processPendingLink() }
        // 第三方应用分享文件 → 上传到网盘
        ui.post { handleUploadIntent(intent) }
        // 剪贴板识别：进主界面读一次 + 1.6s 补一次（原版 scheduleClipboardCheck）
        ui.postDelayed({ scheduleClipboardCheck() }, 350)
    }

    // ==================== 底栏手势（对齐原版） ====================

    private fun onTabBarTouch(v: View, e: MotionEvent): Boolean {
        val w = v.width
        val inHome = w > 0 && e.x < w / 3f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                homePressActive = inHome
                homeLongFired = false
                if (inHome) {
                    val t = Runnable {
                        if (!homePressActive) return@Runnable
                        homeLongFired = true
                        // 原版：长按 → showToolbar() + vibrate(20)
                        filesFragment()?.showToolbar()
                        try {
                            val vib = getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                vib?.vibrate(android.os.VibrationEffect.createOneShot(20, 80))
                            } else {
                                @Suppress("DEPRECATION")
                                vib?.vibrate(20)
                            }
                        } catch (ig: Throwable) {
                            // 忽略
                        }
                    }
                    longPressTask = t
                    ui.postDelayed(t, 500)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                // 原版 touchmove 会取消长按
                cancelLongPress()
            }
            MotionEvent.ACTION_UP -> {
                cancelLongPress()
                if (homePressActive && inHome && !homeLongFired) onHomeTap()
                homePressActive = false
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelLongPress()
                homePressActive = false
            }
        }
        return false   // 不消费，点击仍由库处理切页
    }

    private fun cancelLongPress() {
        longPressTask?.let { ui.removeCallbacks(it) }
        longPressTask = null
    }

    /** 已停留在文件页时再点「主页」→ 计数；400ms 内第二次 → 回主目录 */
    private fun onHomeTap() {
        if (currentTab != 0) return   // 切页交给库（onTabSelected 里处理）
        homeClicks++
        if (homeClicks == 1) {
            val t = Runnable { homeClicks = 0 }
            clickResetTask = t
            ui.postDelayed(t, 400)
        } else {
            clickResetTask?.let { ui.removeCallbacks(it) }
            clickResetTask = null
            homeClicks = 0
            filesFragment()?.goRoot()
        }
    }

    private fun filesFragment(): FilesFragment? =
        supportFragmentManager.findFragmentByTag(TAG_FILES) as? FilesFragment

    private fun hideFilesToolbar() {
        filesFragment()?.hideToolbar()
    }

    /** 退出搜索时：顶栏清空搜索字符 + 收起键盘（用户要求） */
    fun clearTopSearch() {
        topBar.clearSearch()
    }

    // ==================== 状态栏 ====================

    /** 状态栏图标反色：浅色顶栏 → 深色图标；深色顶栏 → 浅色图标（界面已绘制到状态栏下） */
    private fun applyStatusBar() {
        // 图标明暗跟随顶部色（浅色 → 深色图标），与弹窗保持一致
        Bars.icons(window, luminance(topColor(this)) > 0.6)
    }

    private fun luminance(c: Int): Double {
        val r = Color.red(c) / 255.0
        val g = Color.green(c) / 255.0
        val b = Color.blue(c) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    // ==================== 底栏外观微调 ====================

    /**
     * 微调开源库内部的视图，使其符合原始 CSS 的 #tabbar / .tab / .tab-icon / .tab-img 规格：
     *   三等分（flex:1）；每格内容各自居中；padding 4px 0；gap 3px
     *   .tab-icon 23px × 23px（object-fit: contain）
     *   font-size 11px；未选中 #9AA8BB / 选中 #4F7CFF
     *   .tab-img 未选中 grayscale(1) + opacity .5，选中原色 + 不透明
     *   液滴 .liquid-blob：26px 圆角，宽 = tabW×0.82 居中
     */
    private fun tuneTabBar() {
        val row = (0 until tabBar.childCount)
            .map { tabBar.getChildAt(it) }
            .firstOrNull { it is LinearLayout && it.childCount == titles.size } as? LinearLayout
            ?: return

        (row.layoutParams as? FrameLayout.LayoutParams)?.gravity =
            Gravity.LEFT or Gravity.CENTER_VERTICAL
        // 不要 bringToFront：让气泡（liquid-blob）保持在图标/标题之上，气泡玻璃才能折射到图标和标题

        val sel = tabBar.selectedIndex
        val d = resources.displayMetrics.density

        for (i in 0 until row.childCount) {
            val cell = row.getChildAt(i) as? LinearLayout ?: continue
            cell.gravity = Gravity.CENTER                       // 每格内部居中
            cell.setPadding(0, dp(4), 0, dp(4))                 // .tab{padding:4px 0}

            val icon = cell.getChildAt(0) as? ImageView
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
            }

            val label = cell.getChildAt(1) as? TextView
            if (label != null) {
                label.setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)   // font-size:11px
                label.gravity = Gravity.CENTER
                label.includeFontPadding = false
                (label.layoutParams as? LinearLayout.LayoutParams)?.let { p ->
                    p.topMargin = dp(3)                         // .tab{gap:3px}
                    label.layoutParams = p
                }
                label.setTextColor(if (i == sel) 0xFF4F7CFF.toInt() else 0xFF9AA8BB.toInt())
            }
        }

        applyDroplet()
    }

    /**
     * 选中气泡（原版 .liquid-blob：26px 圆角药丸）—— 单独抽出来，可在
     * 切页 / 恢复前台 / 配置变化 多个时机重复调用，避免「移除后台回来气泡上下变窄」。
     * 液态玻璃背景源改成 tabsRow：气泡滑动时图标+标题也一并被玻璃折射。
     *
     * 气泡（方案 B）：不加边框，只用很淡的蓝色玻璃 tint，白底上也能和白色底栏区分开。
     *   浅色 8% 蓝 0x144F7CFF / 深色 10% 白 0x1AFFFFFF
     */
    private val dropletFixed = java.util.HashSet<Int>()

    private fun applyDroplet() {
        val d = resources.displayMetrics.density
        if (::tabBar.isInitialized) {
            val night = isDark(this)
            for (i in 0 until tabBar.childCount) {
                val v = tabBar.getChildAt(i)
                if (v is LiquidGlassView) {
                    val r26 = 26f * d
                    v.cornerRadiusTopLeft = r26
                    v.cornerRadiusTopRight = r26
                    v.cornerRadiusBottomLeft = r26
                    v.cornerRadiusBottomRight = r26
                    v.translationY = 0f
                    v.enableShadow = false
                    v.useHardwareBlurWhenPossible = true
                    // 气泡面积小，可以比底栏更糊
                    v.blurAmount = 40f
                    v.highQualityBlur = true
                    v.enableAdaptiveTint = false
                    v.glassTint = if (night) 0x1AFFFFFF else 0x144F7CFF
                    runCatching { v.backdropSource = rowOf() }
                    // 库每次 onLayout → syncDroplet 都会重置尺寸/可能重置 scale；
                    // 通过 OnLayoutChangeListener 碾压式重设 scale，杜绝「后台回来变窄」。
                    if (dropletFixed.add(System.identityHashCode(v))) {
                        v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                            runCatching { fixDropletScale(v) }
                        }
                    }
                    fixDropletScale(v)
                }
            }
        }
    }

    /** 气泡缩放 / 枢轴 —— 幂等，宽度未就绪时跳过（layout 触发时会再调） */
    private fun fixDropletScale(v: LiquidGlassView) {
        if (v.width <= 0 || v.height <= 0) return
        v.pivotX = v.width / 2f
        v.pivotY = v.height / 2f
        v.scaleX = 0.82f
        v.scaleY = 0.68f
    }

    private fun rowOf(): LinearLayout? =
        (0 until tabBar.childCount)
            .map { tabBar.getChildAt(it) }
            .firstOrNull { it is LinearLayout && it.childCount == titles.size } as? LinearLayout

    /**
     * 切换页签。用户要求：
     *   · 从其他 tab 回到「主页」不重置目录/列表（还是上次的页面）
     *   · 切 tab 不闪现浮动工具栏
     * 实现：add/hide/show 保留三个 Fragment 实例（不再 replace 重建）。
     */
    private fun switchTab(index: Int) {
        currentTab = index
        // 顶栏模式：#topbar.search-mode（文件页）/ #topbar.center-title（传输、我的）
        // 右侧动作按钮仅「我的」页显示（原版 updateTopActions(v) v==='mine'）
        topBar.setMode(if (index == 0) 0 else 1, if (index == 0) "" else titles[index],
            showActions = index == 2)
        // 到「我的」页刷新消息未读红点（原版 updateTopActions(v==='mine') → scheduleNoticeBadge）
        if (index == 2) refreshMsgBadge()

        // 先同步收起文件页悬浮工具栏（避免切换后闪现）
        filesFragment()?.hideToolbar()
        if (index != 0) filesFragment()?.exitSelect()

        val fm = supportFragmentManager
        val tx = fm.beginTransaction()
            .setTransition(androidx.fragment.app.FragmentTransaction.TRANSIT_NONE)
        // 隐藏当前显示的所有 fragment
        fm.fragments.forEach { f -> if (f.isAdded && !f.isHidden) tx.hide(f) }
        val tag = tagOf(index)
        val exist = fm.findFragmentByTag(tag)
        if (exist == null) {
            val f: Fragment = when (index) {
                1 -> TransfersFragment()
                2 -> MineFragment()
                else -> FilesFragment()
            }
            tx.add(CONTENT_ID, f, tag)
        } else {
            tx.show(exist)
        }
        tx.commitAllowingStateLoss()
        applyStatusBar()
    }

    private fun tagOf(index: Int): String = when (index) {
        1 -> TAG_TRANSFERS
        2 -> TAG_MINE
        else -> TAG_FILES
    }

    /** 拉取消息未读数 → 顶栏铃铛红点（原版 refreshNoticeBadge + updateNoticeBadge） */
    private fun refreshMsgBadge() {
        if (!Session.isLoggedIn) return
        PanApi.noticeUnread { n -> topBar.setMsgBadge(n) }
    }

    /**
     * 从传输页点击「已完成任务」：切到主页并进入所在目录，红字高亮该文件。
     */
    fun openFileLocation(fileId: Long, parentId: Long, name: String) {
        switchTab(0)
        ui.post { filesFragment()?.revealFile(fileId, parentId) }
    }

    /**
     * 离线下载完成任务点击跳转（原版 jumpToOfflineFile）：按文件名全盘搜索原位高亮。
     */
    fun jumpToOffline(name: String) {
        switchTab(0)
        ui.post { filesFragment()?.jumpToFileByName(name) }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyStatusBar()
        tabBar.post { tuneTabBar() }
    }

    /** 弹窗关闭/界面回焦时重新设置状态栏图标（避免弹窗后图标颜色遗留异常） */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyStatusBar()
            // 从弹窗/后台回来：完整重刷底栏样式与气泡（关键：必须在 layout 之后 post，否则宽度未就绪）
            if (::tabBar.isInitialized) {
                tabBar.post { tuneTabBar() }
            }
        }
    }

    // ==================== 外部唤醒：分享链接识别下载 ====================

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent == null) return
        setIntent(intent)
        deepLinkOf(intent)?.let { Session.pendingLink = it }
        ui.post { processPendingLink() }
        ui.post { handleUploadIntent(intent) }
    }

    /** 第三方应用分享文件（ACTION_SEND / SEND_MULTIPLE）→ 选择目标文件夹后加入上传队列 */
    private fun handleUploadIntent(i: Intent?) {
        if (i == null) return
        val action = i.action ?: return
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return
        val uris = ArrayList<android.net.Uri>()
        try {
            if (action == Intent.ACTION_SEND) {
                @Suppress("DEPRECATION")
                val u = i.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
                if (u != null) uris.add(u)
            } else {
                @Suppress("DEPRECATION")
                val list = i.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM)
                if (list != null) uris.addAll(list)
            }
        } catch (t: Throwable) { }
        if (uris.isEmpty()) return
        ui.postDelayed({
            try {
                com.pan.mobile.ui.MovePickerDialog.show(
                    this, "上传到", "选择上传保存到的文件夹（点「确定上传」上传到当前目录）",
                    "确定上传", emptyList()
                ) { targetId ->
                    uris.forEach { u -> runCatching { UploadManager.addFile(this, u, targetId) } }
                    Toast.makeText(this, "已加入上传任务 ${uris.size} 项", Toast.LENGTH_SHORT).show()
                    switchTab(1)
                }
            } catch (t: Throwable) {
                Toast.makeText(this, "上传失败：" + t.message, Toast.LENGTH_SHORT).show()
            }
        }, 350)
    }

    private fun deepLinkOf(i: Intent?): String? {
        if (i == null) return null
        if (Intent.ACTION_VIEW == i.action) return i.dataString
        if (Intent.ACTION_SEND == i.action) {
            return i.getStringExtra(Intent.EXTRA_TEXT)?.take(4000)
        }
        return null
    }

    private fun processPendingLink() {
        if (!Session.isLoggedIn) return
        val link = Session.pendingLink
        if (link.isBlank()) return
        Session.pendingLink = ""
        if (com.pan.mobile.net.CrossPan.detect(link).isNotEmpty()) {
            Toast.makeText(this, "已识别跨盘链接", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, CrossPanActivity::class.java).apply {
                putExtra(CrossPanActivity.EXTRA_LINK, link)
            })
            return
        }
        val parsed = ShareKey.parse(link)
        if (parsed != null) {
            Toast.makeText(this, "已识别分享链接", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, ReceiveActivity::class.java).apply {
                putExtra(ReceiveActivity.EXTRA_LINK, link)
            })
        } else {
            Toast.makeText(this, "未识别到网盘链接", Toast.LENGTH_SHORT).show()
        }
    }

    // ==================== 剪贴板识别（原版 tryAutoOpenFromClipboard / looksLikeShareText） ====================

    private val clipPrefs by lazy { getSharedPreferences("pan_clip_seen", MODE_PRIVATE) }

    override fun onResume() {
        super.onResume()
        scheduleClipboardCheck()
        if (::tabBar.isInitialized) tabBar.post { tuneTabBar() }
        if (FileState.needRefresh) {
            FileState.needRefresh = false
            filesFragment()?.refreshCurrent()
        }
    }

    private fun scheduleClipboardCheck() {
        tryAutoOpenFromClipboard()
        ui.postDelayed({ tryAutoOpenFromClipboard() }, 1600)
    }

    private fun tryAutoOpenFromClipboard() {
        if (!Session.isLoggedIn) return
        val raw = readClipboard() ?: return
        if (raw.isBlank()) return
        val text = raw.trim()
        if (!looksLikeShareText(text)) return
        if (clipSeen(text)) return
        // 跨盘链接（夸克/UC）→ 直接进跨盘解析
        if (CrossPan.detect(text).isNotEmpty()) {
            clipMark(text)
            startActivity(Intent(this, CrossPanActivity::class.java).apply {
                putExtra(CrossPanActivity.EXTRA_LINK, text)
            })
            return
        }
        val parsed = ShareKey.parse(text) ?: return
        if (parsed.key.isEmpty()) return
        clipMark(text)
        // 123 分享链接 → 弹确认条（原版 showClipConfirm），确认后进接收分享
        Dialogs.confirm(this, "检测到剪贴板中的分享链接，是否打开？ " + text, okText = "打开") {
            startActivity(Intent(this, ReceiveActivity::class.java).apply {
                putExtra(ReceiveActivity.EXTRA_LINK, text)
            })
        }
    }

    private fun readClipboard(): String? = try {
        val cm = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
    } catch (t: Throwable) {
        null
    }

    private fun is123ShareHost(s: String): Boolean {
        val m = Regex("^(?:https?)://([^/?#]+)", RegexOption.IGNORE_CASE).find(s) ?: return false
        val host = m.groupValues[1].substringBefore(':').lowercase()
        if (host.isEmpty()) return false
        return host == "www.123pan.com" || host == "www.123pan.cn" ||
            host == "123pan.com" || host == "123pan.cn" ||
            host == "yun.123pan.cn" || host == "yun.123pan.com" ||
            host == "share.123pan.cn" || host == "share.123pan.com" ||
            host == "mshare.123pan.cn" || host == "mshare.123pan.com" ||
            host.endsWith(".share.123pan.cn") || host.endsWith(".share.123pan.com") ||
            host.endsWith(".mshare.123pan.cn") || host.endsWith(".mshare.123pan.com")
    }

    private fun looksLikeShareText(text: String?): Boolean {
        if (text.isNullOrEmpty()) return false
        val s = text.trim()
        if (s.isEmpty() || s.length > 3000) return false
        // 多行散文本（超过 3 段）不考虑
        if (s.contains(10.toChar()) || s.contains(13.toChar())) {
            val words = s.replace(13.toChar(), ' ').replace(10.toChar(), ' ').split(' ').filter { it.isNotEmpty() }
            if (words.size > 3) return false
        }
        if (s.startsWith("pan://", true)) return true
        if (s.startsWith("http://", true) || s.startsWith("https://", true)) {
            return is123ShareHost(s) || CrossPan.detect(s).isNotEmpty()
        }
        if (Regex("(?i)^(?:quark|qkcloudlink|uclink2?|ucweb|ucpro|ucdrive|cloud189|mcloud|hecaiyun|baiduyun|bdnetdisk)://").containsMatchIn(s)) {
            return CrossPan.detect(s).isNotEmpty()
        }
        // 分享码（去掉「分享码/提取码/密码/链接：」前缀）
        var t = s
        for (p in listOf("分享码", "提取码", "密码", "链接")) {
            if (t.startsWith(p)) { t = t.substring(p.length).trimStart(':', '：', ' '); break }
        }
        if (Regex("^[A-Za-z0-9]{4,64}-[A-Za-z0-9]{1,32}$").matches(t)) return true
        // 分享码 + 提取码（"UzfMvd 提取码:Xknuh"）
        for (sep in listOf("提取码", "密码", "pwd", "提取密码")) {
            val idx = t.indexOf(sep, ignoreCase = true)
            if (idx > 0) {
                val codePart = t.substring(0, idx).trim()
                val pwdPart = t.substring(idx + sep.length).trimStart(':', '：', ' ').trim()
                if (codePart.matches(Regex("[A-Za-z0-9]{4,64}")) && pwdPart.matches(Regex("[A-Za-z0-9]{1,16}"))) return true
            }
        }
        return false
    }

    private fun clipMark(text: String) {
        clipPrefs.edit().putString("t", text.take(300)).putLong("at", System.currentTimeMillis()).apply()
    }

    private fun clipSeen(text: String): Boolean {
        val t = clipPrefs.getString("t", "") ?: ""
        val at = clipPrefs.getLong("at", 0L)
        return t == text.take(300) && (System.currentTimeMillis() - at) < 5 * 60 * 1000L
    }

    /**
     * 禁止返回直接退出 App：每次返回都是逐级返回，直到到根路径。
     * 文件页：搜索态→退出搜索、多选态→退出多选、非根目录→返上级；到根路径后才放行回桌面。
     * 其他 tab：先切回「主页」。
     */
    override fun onBackPressed() {
        val f = filesFragment()
        if (currentTab == 0 && f != null) {
            if (f.goBack()) return
            // 已在根路径：回桌面（不销毁 Activity，保持登录态与现场）
            try {
                val home = Intent(Intent.ACTION_MAIN)
                home.addCategory(Intent.CATEGORY_HOME)
                home.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                startActivity(home)
            } catch (t: Throwable) {
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
            return
        }
        // 非主页：逐级返回 → 先回主页
        switchTab(0)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
}
