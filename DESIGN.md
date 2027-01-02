---
name: CloudNest 云栖
description: Android 界面设计、Compose 组件复用与验收规范
---

# 云栖 UI 规范

## Overview

适用于云栖 Android 手机和平板上的新增界面、现有界面调整和 UI 评审。界面以 Jetpack Compose 和 Material 3 为基础。页面先呈现用户正在处理的内容，如文件名、传输状态和当前设置，再呈现可执行的操作。浅色页面使用近白背景和白色表面，深色页面使用近黑背景和不同层次的中性灰表面，蓝色强调当前选中项和主要操作。

页面开发从 `CloudTheme` 和现有组件开始。尺寸与颜色表记录当前实现，文末清单用于验收新增或调整的界面。运行时取值以主题和组件源码为准。修改全局主题或共享组件时，同步更新本文并检查受影响的页面。 [CloudDesign.kt](app/src/main/java/com/cloudnest/app/ui/CloudDesign.kt)

## Colors

应用支持自动、浅色和深色。自动跟随 Android 系统主题。页面通过 `MaterialTheme.colorScheme` 取得颜色，用对应的 `on*` 角色设置文字和图标。 [MainActivity.kt](app/src/main/java/com/cloudnest/app/MainActivity.kt)

| 色彩角色 | 浅色 | 深色 | 用途 |
| --- | --- | --- | --- |
| `background` / `onBackground` | `#FAFAF9` / `#202124` | `#090909` / `#F1F1F1` | 主界面背景和页面标题 |
| `surface` / `onSurface` | `#FFFFFF` / `#202124` | `#151515` / `#F1F1F1` | 卡片、菜单、弹层和主要文字 |
| `onSurfaceVariant` | `#585B60` | `#BDBDBD` | 元数据、辅助说明和次要图标 |
| `surfaceContainer` | `#F5F5F3` | `#1B1B1B` | 默认工具图标底色 |
| `surfaceContainerHigh` | `#EEEEEC` | `#222222` | 深色设置分组和单项的底色 |
| `surfaceVariant` | `#F1F1EF` | `#252525` | 浅色设置页底色、进度条轨道等弱强调表面 |
| `outlineVariant` | `#E4E4E0` | `#353535` | 细边框与分隔线 |
| `primary` / `onPrimary` | `#2259C5` / `#FFFFFF` | `#A9C5FF` / `#142D58` | 主要按钮、选中导航文字和进度条 |
| `primaryContainer` / `onPrimaryContainer` | `#DDE9FF` / `#173967` | `#25334A` / `#E0EBFF` | 强调容器 |
| `secondaryContainer` / `onSecondaryContainer` | `#F0F0EE` / `#273D5C` | `#2B2B2B` / `#E1E1E1` | 分段控件的选中底色和选中记录卡片 |
| `error` / `onError` | `#B62E3A` / `#FFFFFF` | `#FFA8AA` / `#5A111D` | 错误文字和破坏性确认按钮 |
| `errorContainer` / `onErrorContainer` | `#FFEAED` / `#92212D` | `#502632` / `#FFD9DC` | 破坏性图标按钮 |

文件类型图标由 `FileArtwork` 管理，设置项图标由 `SettingsIconColor` 管理，两者都提供明暗配色。选中、失败和禁用状态还要通过文字、图标或可访问性语义表达。 [CloudDesign.kt](app/src/main/java/com/cloudnest/app/ui/CloudDesign.kt) · [SettingsComponents.kt](app/src/main/java/com/cloudnest/app/ui/SettingsComponents.kt)

## Typography

使用 `MaterialTheme.typography` 的角色和系统字体缩放。下面列出云栖的常用角色，其他属性继承 Material 3 默认值。

| 角色 | 常用位置 | 云栖主题调整 |
| --- | --- | --- |
| `headlineSmall` | 页面标题 | 26 sp，行高 34 sp，Bold |
| `titleLarge` | 抽屉和紧凑弹窗标题 | SemiBold |
| `titleMedium` | 空状态标题等内容标题 | SemiBold |
| `titleSmall` | 区块标题、记录名称 | SemiBold |
| `bodyMedium` | 正文和设置项名称 | 行高 21 sp |
| `bodySmall` | 文件元数据、说明和当前设置值 | 行高 18 sp |
| `labelLarge` / `labelMedium` | 操作标签和紧凑导航标签 | `labelLarge` 为 SemiBold |

文件名较长时，优先给名称分配剩余宽度。紧凑列表可以省略显示，完整名称应能通过详情或相应的无障碍语义读取。新增可见文案和操作描述使用 `stringResource`。日期、大小和数量使用本地化格式。新增或调整文案时检查简体中文、繁体中文、英语、日语和韩语。 [CloudDesign.kt](app/src/main/java/com/cloudnest/app/ui/CloudDesign.kt) · [Files.kt](app/src/main/java/com/cloudnest/app/ui/Files.kt) · [AppLanguage.kt](app/src/main/java/com/cloudnest/app/AppLanguage.kt)

## Layout

| 项目 | 当前基准 | 应用方式 |
| --- | --- | --- |
| 通用间距 | `CloudSpacing.gap` 8 dp、`gutter` 16 dp | 采用共享间距布置控件与页面边距，密集列表沿用该列表组件的内部间距 |
| 触控区域 | `CloudSpacing.touch` 48 dp | 新增独立交互目标按至少 48 × 48 dp 布置，图标本身可以更小。复用现有紧凑菜单或标签时实测触控区域 |
| 页面标题栏 | `Header` 最小高度 62 dp | 左侧放标题和可选返回，右侧放页面操作。允许标题栏随内容增高 |
| 主内容和设置页 | 分别居中限宽 960 dp、640 dp | 以当前窗口约束适配平板、横屏和分屏。文件网格用 `GridCells.Adaptive(138.dp)` 随宽度增加列数 |
| 文件网格预览 | 4:3 预览框 | 文件夹图标按框宽缩放，照片和视频的缩略图裁切填满预览框。选择圈叠放在右上角，名称和修改时间在下方居中 |
| 分享扫码 | 全屏相机，扫描框最大 264 dp | 取景框与解码区域对齐。浅色用淡蓝扫描角，深色用薄荷绿。返回在左上，相册按钮位于底部安全区上方 |
| 底部抽屉 | `CloudSheet` 最大宽度 560 dp | 长内容在面板内滚动，标题和底部操作可分别放在 `header` 和 `footer` |
| 底部导航 | 有标签时限宽 480 dp，仅图标时 340 dp | 使用主壳的 `PillNavigation`，根据用户的外观设置呈现 |

主界面由 `Scaffold` 处理系统栏和屏幕挖孔，在内容层消费这些内边距，再用 `imePadding()` 处理键盘。内容列表和临时提示通过 `LocalBottomClearance` 为底部导航或批量操作栏留出空间。键盘打开时，主壳隐藏底栏，输入页仍应能滚动到当前字段和提交动作。独立全屏界面在控件层处理 `WindowInsets.safeDrawing`。 [CloudNest.kt](app/src/main/java/com/cloudnest/app/ui/CloudNest.kt) · [SettingsComponents.kt](app/src/main/java/com/cloudnest/app/ui/SettingsComponents.kt) · [PlayerScreen.kt](app/src/main/java/com/cloudnest/app/player/PlayerScreen.kt)

## Elevation & Depth

普通卡片使用 `surface` 和 1 dp 的 `outlineVariant` 边框。设置分组和单项靠填充色区分层次，浅色用 `surface` 白色底板和 `surfaceVariant` 浅灰页面，深色用 `surfaceContainerHigh` 深灰底板和 `background` 近黑页面。组内沿用分隔线。菜单及独立的 `PillTabs` 使用 5 dp 阴影。抽屉通过遮罩区分前后层级。底部导航的毛玻璃和液态玻璃由 `NavigationGlass` 集中实现，Android 12 起支持背景模糊，Android 13 起可使用着色器。低版本或效果不可用时，检查主题底色上的图标、文字和选中态。 [CloudDesign.kt](app/src/main/java/com/cloudnest/app/ui/CloudDesign.kt) · [NavigationGlass.kt](app/src/main/java/com/cloudnest/app/ui/NavigationGlass.kt)

常规状态过渡使用 `CloudMotion.tween` 的 `FastOutSlowInEasing`。现有时长为主导航 260 ms、区块切换 210 ms、控件反馈 160 ms。用 `SlidingPages` 和 `LocalPageActive` 管理页签切换，让非活动页退出触控和无障碍交互。新增动效在系统关闭动画时验收，操作结果和焦点变化应仍然可辨认。 [CloudMotion.kt](app/src/main/java/com/cloudnest/app/ui/CloudMotion.kt)

## Shapes

| 主题圆角 | 尺寸 | 典型用法 |
| --- | --- | --- |
| `extraSmall` | 10 dp | 设置项的图标底板 |
| `small` | 12 dp | 工具按钮底板、主要按钮、输入框、文件图标底板 |
| `medium` | 18 dp | 普通卡片、文件项和下拉菜单 |
| `large` | 22 dp | 空状态图标底板等较大的容器 |
| `extraLarge` | 26 dp | 对话框。底部抽屉使用同样尺寸的顶部圆角 |

胶囊使用 `CircleShape`，用于主导航和横向分段选择。播放器沿用 `player` 模块的全屏控件和覆盖层。 [CloudDesign.kt](app/src/main/java/com/cloudnest/app/ui/CloudDesign.kt) · [PlayerScreen.kt](app/src/main/java/com/cloudnest/app/player/PlayerScreen.kt)

## Components

| 需求 | 优先复用 | 使用约定 |
| --- | --- | --- |
| 页面标题和右侧操作 | `Header`、`HeaderActionIcon` | 返回、更多和刷新图标使用 36 dp 圆形底板。深色主题为黑底白图标，圆边用 22% 不透明度的白色。浅色主题为白底黑图标，圆边用灰白色 `#E8E8E6`。触控区为 48 dp，图标为 20 dp |
| 主操作与确认 | `CloudButton`、`TextButton` | 主操作用填充按钮，取消和辅助动作用文字按钮。破坏性确认使用 `CloudButton(danger = true)`，按钮写明具体动作 |
| 设置页 | `SettingsPageLayout`、`SettingsGroup`、`SettingsLink`、`SettingsChoice`、`SettingsSwitch` | 设置行提供整行触控目标。外观主题和播放设置入口右侧仅显示箭头。应用主题的当前值显示在外观主题子页。设置名称和展开菜单中的选项在深色主题用纯白、浅色主题用纯黑。菜单内的勾选图标标明当前选项 |
| 文件和记录 | `FileListing`、`FileArtwork`、`CompactRecordCard` | 文件列表复用名称、类型、详情和多选行为。选中文件使用浅蓝灰或深灰的圆角底色，行尾实心圆与勾号随主题反色，未选中时显示灰色空心圆。紧凑记录保留标题、辅助信息及行尾操作。可重排列表使用稳定的条目键 |
| 菜单和筛选 | `CloudMenu`、`CompactMenuItem`、`PillTabs`、`SegmentedFilters` | 用菜单承载就地命令，用分段组件切换同一区域的视图或筛选。单选项暴露选中语义 |
| 确认与输入 | `CloudDialog`、`TextDialog`、`CompactDialog` | 文本输入保留字段标签，校验错误放在字段下方。提交期间限制重复操作，关闭和返回行为与当前状态一致 |
| 删除确认与账号弹窗 | `ConfirmationDialog`、`AccountLoginDialog` | 居中面板圆角 28 dp，操作按钮等宽且至少高 52 dp。破坏性操作用实心红色确认按钮。传输删除的本地文件选项默认未选中 |
| 底部面板 | `CloudSheet`、`SheetHeading` | 用于文件操作、选择目录等上下文任务。内容为 `LazyColumn` 时使用 `scroll = false`，由列表负责滚动。分享链接和离线任务的保存位置共用 `SaveLocationDialog`。需要衔接下一步时使用关闭回调 |
| 批量操作 | `SelectionTitle`、`SelectionActions`、`FileSelectionActions` | 展示选中数量，主壳在多选期间显示批量操作栏。首页操作按五列逐行排列。传输、我的分享和回收站的操作横向均分并居中。禁用项的图标和文字随主题变灰。让系统返回先退出选择模式，恢复正常导航 |
| 传输任务 | `TransferScreen`、`TransferThumbnail` | 进行中与已完成的任务均优先使用缩略图。进行中任务显示进度和传输数据，行尾提供暂停或继续。完成后行尾显示选择圈。日期分组按本地日期显示今天、昨天或月日。下载与上传页签使用纯黑或纯白表示选中，主题色短线宽度为文字的八成 |

组件实现见 [CloudDesign.kt](app/src/main/java/com/cloudnest/app/ui/CloudDesign.kt) · [CloudNest.kt](app/src/main/java/com/cloudnest/app/ui/CloudNest.kt) · [SettingsComponents.kt](app/src/main/java/com/cloudnest/app/ui/SettingsComponents.kt) · [FileCommands.kt](app/src/main/java/com/cloudnest/app/ui/FileCommands.kt)。

### 页面状态与操作反馈

| 情况 | 界面行为 |
| --- | --- |
| 首次加载 | 内容区显示 `LoadingSpinner`。刷新已有列表时保留列表，用顶部或局部指示器反馈 |
| 确认无数据 | 使用 `EmptyState` 说明当前结果。有明确下一步时提供一个动作，如登录或修改搜索条件 |
| 请求失败 | 首次加载失败在内容区给出错误和重试。分页失败保留已有数据，在 `PageFooter` 提供重试。字段错误就地提示 |
| 操作进行中 | 禁用重复提交。总量已知时用 `CloudProgress`，配合文本说明当前状态。总量未知时用不定进度 |
| 操作完成 | 更新受影响的条目或页面状态。短暂结果使用主壳的 `SnackbarHost` |
| 返回与恢复 | 系统返回优先关闭当前模态层或退出当前操作模式，再返回上一级。需要跨配置变化保留的页面状态使用 `rememberSaveable`，账号相关状态按账号隔离 |

首页文件加载、传输任务进度和列表选择可参考 [Files.kt](app/src/main/java/com/cloudnest/app/ui/Files.kt) · [TransferScreen.kt](app/src/main/java/com/cloudnest/app/ui/TransferScreen.kt) · [CloudNest.kt](app/src/main/java/com/cloudnest/app/ui/CloudNest.kt)。

## Do's and Don'ts

### 开发与评审

- [ ] 主要任务和入口清楚。标题、列表、设置或弹层复用了对应组件，新增样式能说明适用场景。
- [ ] 浅色和深色下，正文、辅助文字、错误和选中态可辨认。关闭导航标签时，图标仍可通过 TalkBack 读出名称。
- [ ] 在窄屏手机、平板及涉及的横屏或分屏窗口中检查内容，包括加大系统字号、长文件名和较长译文。
- [ ] 在手势导航、键盘弹出和存在挖孔的窗口中检查页面。列表最后一项、弹层主按钮和错误提示均可达。
- [ ] 验证相关的加载、空、错误和有数据状态。重试、快速连点、取消和系统返回均产生预期结果。
- [ ] 检查 TalkBack 焦点顺序、标题、控件角色、标签、选中和禁用状态。可点击图标的触控区域达到约定尺寸，装饰图标由相邻文字提供语义。

### 复用模板

提交 UI 设计或实现时，可复制以下条目，并填入该次改动的具体验收条件。

- **页面与任务**　从哪里进入，用户要完成什么。
- **组件与状态**　复用哪些组件，加载、空、失败和完成时分别显示什么。
- **交互与返回**　主操作、禁用条件、重试方式和返回后的落点。
- **验收记录**　已检查的设备或窗口、主题、字号和语言，以及对应截图或复现步骤。
