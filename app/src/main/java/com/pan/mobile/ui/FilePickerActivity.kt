package com.pan.mobile.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.R
import com.pan.mobile.model.PanFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 自写原生文件选择器（不依赖系统文件管理器）：
 *   · 文件模式：多选文件后返回路径列表；文件夹模式：选择当前文件夹
 *   · 系统返回键逐级返回，顶栏返回按钮直接退出
 *   · 面包屑每级可点击；排序按钮（名称/日期/大小）
 *   · 文件行显示系统真实文件图标 + 修改日期
 */
class FilePickerActivity : Activity() {

    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_FILES = "files"
        const val MODE_FOLDER = "folder"
        const val EXTRA_PATHS = "paths"
        const val EXTRA_IS_FOLDER = "is_folder"

        fun intent(ctx: android.content.Context, mode: String): Intent {
            val i = Intent(ctx, FilePickerActivity::class.java)
            i.putExtra(EXTRA_MODE, mode)
            return i
        }

        fun startFiles(activity: Activity, requestCode: Int) {
            activity.startActivityForResult(intent(activity, MODE_FILES), requestCode)
        }

        fun startFolder(activity: Activity, requestCode: Int) {
            activity.startActivityForResult(intent(activity, MODE_FOLDER), requestCode)
        }
    }

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d + 0.5f).toInt()

    private var mode = MODE_FILES
    private var current: File = Environment.getExternalStorageDirectory()
    private val selected = LinkedHashSet<String>()
    private var sort = 0 // 0=名称升序 1=名称降序 2=日期降序 3=大小降序 4=大小升序

    private lateinit var pathRow: LinearLayout
    private lateinit var listBox: LinearLayout
    private lateinit var bottomBtn: TextView
    private var awaitingPermission = false

    private val statusBarH: Int by lazy {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent?.getStringExtra(EXTRA_MODE) ?: MODE_FILES
        try {
            Bars.immersive(window)
            window.statusBarColor = 0xFFFFFFFF.toInt()
        } catch (ig: Throwable) { }
        buildUi()
        if (hasStorageAccess()) {
            loadDir(Environment.getExternalStorageDirectory())
        } else {
            requestStorageAccess()
        }
    }

    override fun onResume() {
        super.onResume()
        if (awaitingPermission) {
            awaitingPermission = false
            if (hasStorageAccess()) loadDir(Environment.getExternalStorageDirectory())
        }
    }

    /** 系统返回：逐级返回；顶栏返回按钮：直接退出 */
    override fun onBackPressed() {
        val root = Environment.getExternalStorageDirectory()
        if (current.absolutePath != root.absolutePath) {
            val p = current.parentFile
            if (p != null && p.canRead()) { loadDir(p); return }
        }
        super.onBackPressed()
    }

    private fun hasStorageAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                awaitingPermission = true
                startActivity(Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                ))
            } catch (t: Throwable) {
                try {
                    awaitingPermission = true
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (ig: Throwable) { showNoPermission() }
            }
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 1001)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1001) {
            if (hasStorageAccess()) loadDir(Environment.getExternalStorageDirectory()) else showNoPermission()
        }
    }

    private fun showNoPermission() {
        listBox.removeAllViews()
        listBox.addView(TextView(this).apply {
            text = "需要「所有文件访问」权限才能浏览本地文件\n请点击下方按钮前往设置授予"
            gravity = Gravity.CENTER
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
            setPadding(dp(20f), dp(60f), dp(20f), dp(20f))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bottomBtn.text = "去授权"
        bottomBtn.setOnClickListener { requestStorageAccess() }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF0F2F8.toInt())
        }

        // 顶栏（沉浸：内容从状态栏下开始）
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(0, statusBarH, 0, 0)
        }
        val bar = FrameLayout(this)
        val back = ImageView(this).apply {
            setImageResource(R.drawable.back)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            isClickable = true
            setOnClickListener { finish() }  // 顶栏返回 = 直接退出
        }
        bar.addView(back, FrameLayout.LayoutParams(dp(40f), dp(52f)).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            leftMargin = dp(6f)
        })
        val titleTv = TextView(this).apply {
            text = if (mode == MODE_FOLDER) "选择文件夹" else "选择文件"
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        bar.addView(titleTv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52f)).apply {
            gravity = Gravity.CENTER
        })
        val sortBtn = TextView(this).apply {
            text = "排序"
            gravity = Gravity.CENTER
            setTextColor(0xFF2B6DE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            background = GradientDrawable().apply {
                setColor(0xFFE8EEFF.toInt())
                cornerRadius = dp(999f).toFloat()
            }
            isClickable = true
            setOnClickListener { pickSort() }
        }
        bar.addView(sortBtn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30f)).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            rightMargin = dp(14f)
        })
        header.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // 面包屑路径（每级可点击）
        val hs = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        pathRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(4f), dp(14f), dp(8f))
        }
        hs.addView(pathRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        header.addView(hs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // 列表
        val sv = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(12f), dp(6f), dp(12f), dp(100f))
        }
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(listBox, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // 底部按钮
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(dp(16f), dp(8f), dp(16f), dp(12f))
        }
        bottomBtn = TextView(this).apply {
            text = if (mode == MODE_FOLDER) "选择此文件夹" else "上传选中 (0)"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
            ).apply { cornerRadius = dp(12f).toFloat() }
            isClickable = true
            setOnClickListener {
                if (mode == MODE_FOLDER) {
                    val r = Intent().putStringArrayListExtra(EXTRA_PATHS, arrayListOf(current.absolutePath))
                        .putExtra(EXTRA_IS_FOLDER, true)
                    setResult(RESULT_OK, r); finish()
                } else {
                    if (selected.isEmpty()) { toast("请选择文件"); return@setOnClickListener }
                    val r = Intent().putStringArrayListExtra(EXTRA_PATHS, ArrayList(selected))
                        .putExtra(EXTRA_IS_FOLDER, false)
                    setResult(RESULT_OK, r); finish()
                }
            }
        }
        bottom.addView(bottomBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46f)))
        root.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        setContentView(root)
    }

    /** 现代排序弹窗：底部圆角卡片 + 单选高亮 + 勾选 */
    private fun pickSort() {
        val dlg = android.app.Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val root = FrameLayout(this)
        root.addView(View(this).apply {
            setBackgroundColor(Bars.MASK)
            setOnClickListener { dlg.dismiss() }
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(22f).toFloat()
            }
            setPadding(dp(18f), dp(16f), dp(18f), dp(12f))
        }
        panel.addView(TextView(this).apply {
            text = "排序方式"
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(6f), dp(2f), 0, dp(8f))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val items = listOf("名称 ↑" to 0, "名称 ↓" to 1, "日期 ↓" to 2, "大小 ↓" to 3, "大小 ↑" to 4)
        items.forEach { (label, value) ->
            val on = sort == value
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14f), 0, dp(14f), 0)
                background = GradientDrawable().apply {
                    setColor(if (on) 0xFFE8EEFF.toInt() else 0x00000000)
                    cornerRadius = dp(12f).toFloat()
                }
                isClickable = true
                setOnClickListener {
                    sort = value
                    renderList()
                    dlg.dismiss()
                }
            }
            row.addView(TextView(this).apply {
                text = label
                setTextColor(if (on) 0xFF2B6DE8.toInt() else 0xFF1A2332.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
                typeface = Typeface.create(Typeface.DEFAULT, if (on) Typeface.BOLD else Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (on) {
                row.addView(TextView(this).apply {
                    text = "✓"
                    setTextColor(0xFF2B6DE8.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            panel.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46f)).apply {
                bottomMargin = dp(3f)
            })
        }
        root.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM
            leftMargin = dp(14f); rightMargin = dp(14f); bottomMargin = dp(16f)
        })
        dlg.setContentView(root)
        Bars.dialog(dlg)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dlg.show()
        Bars.dialog(dlg)
    }

    private fun renderBreadcrumb() {
        pathRow.removeAllViews()
        val root = Environment.getExternalStorageDirectory()
        val rel = try {
            current.absolutePath.removePrefix(root.absolutePath).trim('/')
        } catch (t: Throwable) { "" }
        fun crumb(text: String, target: File?) {
            val tv = TextView(this).apply {
                this.text = text
                setTextColor(if (target == null) 0xFF1A2332.toInt() else 0xFF2B6DE8.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12.5f * d)
                setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                isClickable = target != null
                if (target != null) setOnClickListener { loadDir(target) }
            }
            pathRow.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        crumb("内部存储", root)
        if (rel.isNotEmpty()) {
            var acc = root
            rel.split('/').filter { it.isNotEmpty() }.forEach { seg ->
                val sep = TextView(this).apply {
                    text = "›"
                    setTextColor(0xFFC3C8D1.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                    setPadding(dp(2f), 0, dp(2f), 0)
                }
                pathRow.addView(sep, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                acc = File(acc, seg)
                crumb(seg, acc)
            }
        }
    }

    private fun loadDir(dir: File) {
        current = dir
        renderBreadcrumb()
        renderList()
    }

    private fun renderList() {
        listBox.removeAllViews()
        val files = try {
            dirList(current)
        } catch (t: Throwable) { emptyList() }
        if (files.isEmpty()) {
            listBox.addView(TextView(this).apply {
                text = "此文件夹为空"
                gravity = Gravity.CENTER
                setTextColor(0xFF9AA8BB.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
                setPadding(0, dp(40f), 0, 0)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        files.forEach { f ->
            listBox.addView(row(f), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4f) })
        }
    }

    private fun dirList(dir: File): List<File> {
        val arr = dir.listFiles()?.filter { !it.name.startsWith(".") } ?: return emptyList()
        val dirs = arr.filter { it.isDirectory }
        val fs = arr.filter { it.isFile }
        val cmp: Comparator<File> = when (sort) {
            1 -> compareByDescending { it.name.lowercase() }
            2 -> compareByDescending { it.lastModified() }
            3 -> compareByDescending { it.length() }
            4 -> compareBy { it.length() }
            else -> compareBy { it.name.lowercase() }
        }
        return dirs.sortedWith(cmp) + fs.sortedWith(cmp)
    }

    private fun row(f: File): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(12f).toFloat()
            }
            isClickable = true
        }
        val icon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            if (f.isDirectory) setImageResource(R.drawable.foler)
            else if (f.name.endsWith(".apk", true)) setImageDrawable(apkIcon(f))
            else setImageResource(PanFile.iconOfName(f.name))
        }
        r.addView(icon, LinearLayout.LayoutParams(dp(32f), dp(32f)).apply { rightMargin = dp(10f) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = f.name
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(f.lastModified()))
        col.addView(TextView(this).apply {
            text = if (f.isDirectory) "文件夹 · " + date else PanFile.fmtSize(f.length()) + " · " + date
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)
            setPadding(0, dp(2f), 0, 0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        r.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        if (f.isDirectory) {
            r.addView(TextView(this).apply {
                text = "›"
                setTextColor(0xFFC3C8D1.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * d)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            r.setOnClickListener { loadDir(f) }
        } else {
            val check = TextView(this).apply {
                gravity = Gravity.CENTER
                setTextColor(0xFFFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                updateCheck(this, selected.contains(f.absolutePath))
            }
            r.addView(check, LinearLayout.LayoutParams(dp(22f), dp(22f)))
            if (mode == MODE_FILES) {
                r.setOnClickListener {
                    if (selected.contains(f.absolutePath)) selected.remove(f.absolutePath)
                    else selected.add(f.absolutePath)
                    updateCheck(check, selected.contains(f.absolutePath))
                    bottomBtn.text = "上传选中 (${selected.size})"
                }
            }
        }
        return r
    }

    /** APK 文件使用包自身真实应用图标（淘宝/知乎等每个 App 独一份） */
    private fun apkIcon(f: File): Drawable? {
        return try {
            val ai = packageManager.getPackageArchiveInfo(f.absolutePath, 0)?.applicationInfo
            if (ai != null) {
                ai.sourceDir = f.absolutePath
                ai.publicSourceDir = f.absolutePath
                ai.loadIcon(packageManager)
            } else null
        } catch (t: Throwable) { null }
    }

    private fun updateCheck(tv: TextView, on: Boolean) {
        tv.text = if (on) "✓" else ""
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (on) {
                setColor(0xFF4F7CFF.toInt())
                setStroke(dp(1.5f), 0xFF4F7CFF.toInt())
            } else {
                setColor(0x00000000)
                setStroke(dp(1.5f), 0x400F172A)
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
