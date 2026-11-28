package com.pan.mobile.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.pan.mobile.model.PanFile

/**
 * 文件列表适配器 —— 对应原版 #file-list 的两种展示方式
 *
 * 列表模式（.file-card）：
 *   flex 行；gap 14；padding 10.8 14；白底；圆角 22；shadow-sm
 *   图标容器 44（素材 42）；.file-name 15px/500；.file-meta 12px muted margin-top 1
 *   勾选圆点 .file-check：22 圆形，叠在图标右上角（left 46 / top 4），不占布局
 *
 * 平铺模式（.file-card.grid-card，对应 #file-list.grid）：
 *   3 列；gap 8；行高 124；卡片纵向居中、gap 6、padding 8 2；
 *   背景透明 / 无边框 / 无圆角 / 无阴影；图标容器 46（素材 44）
 *   .file-name 12px 居中，最多两行（max-height 2.7em）；.file-meta 11px 居中 margin-top 3
 *   勾选圆点：left 50% + translateX(12px)、top 2
 */
class FileAdapter(
    private val onClick: (PanFile) -> Unit,
    private val onLongClick: (PanFile) -> Unit,
    private val onIconClick: (PanFile) -> Unit
) : RecyclerView.Adapter<FileAdapter.VH>() {

    private val items = ArrayList<PanFile>()
    private val selected = LinkedHashSet<Long>()

    /** 平铺模式（对应 curViewMode === 'grid'） */
    var grid = false
        set(value) {
            if (field == value) return
            field = value
            notifyDataSetChanged()
        }

    var selectMode = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) selected.clear()
            notifyDataSetChanged()
        }

    /** 需高亮红字的文件 id（点击已完成下载任务跳转后标记；-1 表示无） */
    var highlightId: Long = -1L
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    /** 按文件名高亮（离线下载任务跳转：原版 state.highlightName / .hl-jump） */
    var highlightName: String = ""
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    val selectedCount: Int get() = selected.size

    fun selectedItems(): List<PanFile> = items.filter { selected.contains(it.fileId) }

    fun toggle(f: PanFile) {
        if (!selected.add(f.fileId)) selected.remove(f.fileId)
        val i = items.indexOfFirst { it.fileId == f.fileId }
        if (i >= 0) notifyItemChanged(i)
    }

    fun selectAll() {
        items.forEach { selected.add(it.fileId) }
        notifyDataSetChanged()
    }

    fun itemAt(position: Int): PanFile? = items.getOrNull(position)

    fun submit(list: List<PanFile>) {
        items.clear()
        items.addAll(list)
        val ids = HashSet<Long>()
        items.forEach { ids.add(it.fileId) }
        selected.retainAll(ids)
        notifyDataSetChanged()
    }

    /** 两种布局必须用不同 viewType，否则切换展示方式时 RecyclerView 不会重建视图 */
    override fun getItemViewType(position: Int): Int = if (grid) 1 else 0

    class VH(
        v: View,
        val card: LinearLayout,
        val iconWrap: FrameLayout,
        val icon: ImageView,
        val check: TextView,
        val name: TextView,
        val meta: TextView
    ) : RecyclerView.ViewHolder(v)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d + 0.5f).toInt()

        val isGrid = viewType == 1

        val card = LinearLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
            if (isGrid) {
                // .file-card.grid-card
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
                setPadding(dp(2f), dp(8f), dp(2f), dp(8f))
                background = null                       // 平铺不用白卡片
                // gap 6 → 用子视图 margin 实现
            } else {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                background = cardBg(false, ctx)
            }
        }

        // 图标容器（列表 44 / 平铺 46）
        val iconPx = dp(if (isGrid) 46f else 44f)
        val artPx = dp(if (isGrid) 44f else 42f)
        val iconWrap = FrameLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
        }
        val icon = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        iconWrap.addView(icon, FrameLayout.LayoutParams(artPx, artPx).apply {
            gravity = Gravity.CENTER
        })

        // 勾选圆点
        val check = TextView(ctx).apply {
            text = ""
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            includeFontPadding = false
            visibility = View.GONE
        }
        if (isGrid) {
            // left 50% + translateX(12px)，top 2
            iconWrap.addView(check, FrameLayout.LayoutParams(dp(22f), dp(22f)).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = dp(2f)
                leftMargin = dp(24f)
            })
        } else {
            // left 46 / top 4（相对卡片；叠在图标右上角）
            iconWrap.addView(check, FrameLayout.LayoutParams(dp(22f), dp(22f)).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = dp(32f)
                topMargin = -dp(7f)
            })
        }
        card.addView(iconWrap, LinearLayout.LayoutParams(iconPx, iconPx))

        val name = TextView(ctx).apply {
            includeFontPadding = false
            if (isGrid) {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                setTextColor(0xFF1A2332.toInt())
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(0f, 1.35f)
            } else {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
                setTextColor(0xFF1A2332.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }
        }
        val meta = TextView(ctx).apply {
            includeFontPadding = false
            if (isGrid) {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)
                setTextColor(0xFF9AA8BB.toInt())
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            } else {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                setTextColor(0xFF9AA8BB.toInt())
                setPadding(0, dp(3f), 0, 0)
            }
        }

        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            if (isGrid) {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(name, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    topMargin = dp(6f)
                })
                addView(meta, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    topMargin = dp(3f)
                })
            } else {
                gravity = Gravity.CENTER_VERTICAL
                addView(name, LinearLayout.LayoutParams(MATCH, WRAP))
                addView(meta, LinearLayout.LayoutParams(MATCH, WRAP))
            }
        }
        if (isGrid) {
            card.addView(textCol, LinearLayout.LayoutParams(MATCH, WRAP))
        } else {
            card.addView(textCol, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                leftMargin = dp(14f)
            })
        }

        // item 的 layoutParams：列表 gap 3px；平铺由 GridLayoutManager 排布（gap 8px）
        card.layoutParams = RecyclerView.LayoutParams(MATCH, if (isGrid) dp(124f) else WRAP).apply {
            if (!isGrid) bottomMargin = dp(3f)
        }
        return VH(card, card, iconWrap, icon, check, name, meta)
    }

    override fun onBindViewHolder(h: VH, position: Int) {
        val f = items[position]
        val ctx = h.itemView.context
        val isGrid = grid

        // 图片文件：显示真实缩略图（带缓存、头像尺寸、圆角）
        if (!f.isDir && f.ext in PanFile.EXT_IMAGE) {
            h.icon.scaleType = ImageView.ScaleType.CENTER_CROP
            val radius = 10f * ctx.resources.displayMetrics.density
            h.icon.clipToOutline = true
            h.icon.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
            h.icon.setImageResource(PanFile.iconOf(f))
            val fileId = f.fileId
            ThumbCache.load(ctx, f) { bmp ->
                if (bmp != null && h.bindingAdapterPosition != androidx.recyclerview.widget.RecyclerView.NO_POSITION) {
                    val cur = items.getOrNull(h.bindingAdapterPosition)
                    if (cur != null && cur.fileId == fileId) h.icon.setImageBitmap(bmp)
                }
            }
        } else {
            h.icon.scaleType = ImageView.ScaleType.FIT_CENTER
            h.icon.clipToOutline = false
            h.icon.setImageResource(PanFile.iconOf(f))
        }
        h.name.text = f.name
        h.name.setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
        h.meta.text = if (f.isDir) "文件夹" else PanFile.fmtSize(f.size)

        val sel = selectMode && selected.contains(f.itemIdKey())
        if (isGrid) {
            // 平铺：卡片本身透明，选中用名称颜色表达
            h.card.background = null
            h.name.setTextColor(when {
                (highlightName.isNotEmpty() && f.name == highlightName) || f.fileId == highlightId -> 0xFFE5484D.toInt()
                sel -> Dialogs.PRIMARY
                else -> 0xFF1A2332.toInt()
            })
        } else {
            h.card.background = cardBg(sel, ctx)
            h.name.setTextColor(when {
                (highlightName.isNotEmpty() && f.name == highlightName) || f.fileId == highlightId -> 0xFFE5484D.toInt()
                sel -> Dialogs.PRIMARY
                else -> 0xFF1A2332.toInt()
            })
        }

        if (selectMode) {
            h.check.visibility = View.VISIBLE
            val d = ctx.resources.displayMetrics.density
            val on = sel
            h.check.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (on) {
                    setColor(Dialogs.PRIMARY)
                    setStroke((2f * d + 0.5f).toInt(), Dialogs.PRIMARY)
                } else {
                    setColor(Color.WHITE)
                    setStroke((2f * d + 0.5f).toInt(), 0xFFE8ECF3.toInt())
                }
            }
            h.check.text = if (on) "✓" else ""
        } else {
            h.check.visibility = View.GONE
        }

        h.itemView.setOnClickListener { onClick(f) }
        // 点头像（图标）→ 预览 / 8 按钮操作菜单（原版：点击 .file-icon-wrap）
        h.iconWrap.setOnClickListener { onIconClick(f) }
        // 长按头像 → 与长按卡片同一条逻辑（文件夹 → 8 按钮弹窗；文件 → 整理栏）
        h.iconWrap.setOnLongClickListener {
            onLongClick(f)
            true
        }
        h.itemView.setOnLongClickListener {
            onLongClick(f)
            true
        }
    }

    override fun getItemCount(): Int = items.size

    private fun PanFile.itemIdKey(): Long = fileId

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        fun cardBg(selected: Boolean, ctx: Context): GradientDrawable {
            val d = ctx.resources.displayMetrics.density
            return GradientDrawable().apply {
                cornerRadius = 22f * d
                if (selected) {
                    setColor(0xFFE8EEFF.toInt())
                    setStroke((1f * d + 0.5f).toInt(), Dialogs.PRIMARY)
                } else {
                    setColor(Color.WHITE)
                }
            }
        }
    }
}
