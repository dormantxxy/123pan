# PanNative 图标源文件（SVG）

从原始 WebView 版（`123pan-mobile-app-main/app/src/main/assets/`）提取，
共 52 个 SVG。

## 为什么是 SVG 而不是 VectorDrawable

原图标大量使用 **SVG 滤镜**：
- `feGaussianBlur` + `feComposite(k2=-1,k3=1)` → 内阴影
- `feOffset` + `feGaussianBlur` → 投影
- `feColorMatrix` → 调色

Android 的 VectorDrawable **不支持滤镜**，强行转会把立体感丢掉，
变成扁平色块。所以保留 SVG 原样，手动转 PNG。

## 目录

| 目录 | 数量 | 说明 |
|---|---|---|
| `tabbar/` | 3 | 底栏 3 个 tab 图标（主页/传输/我的），23dp |
| `app-icons/` | 30 | 文件类型图标（pdf/word/excel/zip/…），列表用 24dp |
| `ui/` | 19 | 界面零散图标（搜索/排序/配额/缓存…） |

## 建议导出的 PNG 尺寸

| 密度 | 倍数 | 底栏(23dp) | 文件图标(24dp) |
|---|---|---|---|
| mdpi | 1.0x | 23px | 24px |
| hdpi | 1.5x | 35px | 36px |
| xhdpi | 2.0x | 46px | 48px |
| xxhdpi | 3.0x | 69px | 72px |
| xxxhdpi | 4.0x | 92px | 96px |

放进 `app/src/main/res/drawable-<密度>/`，文件名用 SVG 同名（小写+下划线）。

## 底栏 3 个图标（重点）

- `tabbar/tab_files.svg`     → 主页
- `tabbar/tab_transfers.svg` → 传输
- `tabbar/tab_mine.svg`      → 我的

原始 CSS：
```css
.tab-icon { width:23px; height:23px; }
.tab-img  { filter: grayscale(1) brightness(2.05); opacity:.78; }   /* 未选中 */
.tab.active .tab-img { filter:none; opacity:1; }                    /* 选中 */
```
即：**未选中 = 灰度 + 提亮 + 78% 不透明；选中 = 原色 + 全不透明**。
原生端可用 `ImageView.setColorFilter` 或准备两套 PNG。
