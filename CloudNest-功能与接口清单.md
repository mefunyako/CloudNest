# 云栖 CloudNest 功能、页面、按钮与接口清单

**版本** 0.1.38 · versionCode 40 · Git 1d22f62 · Android 10 及以上。上传、下载和测速说明已更新至 0.1.40（42）。

**依据** 本地 CloudNest 源码和简体中文资源。项目是 Kotlin、Jetpack Compose、Miuix 和 Media3 构建的 Android 百度网盘客户端。以下行为按代码静态梳理，接口输出指客户端实际读取或检查的字段。未连接真实账号、运行设备或验证百度线上返回。

**快速定位** [页面与按钮](#一页面与按钮行为) · [接口输入输出](#二接口与输入输出) · [关键业务流程](#三关键业务流程) · [源码索引](#四源码索引)

### 三种下载操作

| 用户操作 | 结果 | 在哪里查看 |
| --- | --- | --- |
| 首页选中文件或文件夹 → 下载 | 文件保存到手机或平板 | 传输 → 下载，默认目录 Download/云栖 |
| 首页只选文件 → 下载链接 | 获取可复制的地址和 User-Agent | 下载链接面板，复制后在剪贴板中 |
| 首页 → 更多 → 离线下载 → ＋ | 百度根据源链接下载到网盘 | 离线下载任务列表，点文件夹图标进入网盘保存位置 |

## 一、页面与按钮行为

### 1. 页面结构

| 顶层入口 | 页面和子页面 | 弹窗、底部面板与外部界面 |
| --- | --- | --- |
| 首页 | 未登录、我的网盘根目录、子目录、搜索历史、搜索结果、打开分享链接、网盘分享、分享内搜索、转存记录、离线下载、新建离线任务 | 登录、更多选项、目标目录选择、新建文件夹、重命名、批量重命名、文件信息、下载链接、图片预览、删除确认、分享有效期 |
| 首页「＋」 | 本机文件选择、视频相册选择 | 系统目录授权、系统多文件选择、系统照片选择 |
| 传输 | 下载、上传。各自有全部、进行中、已完成、失败四种筛选 | 并发数菜单、取消任务确认、删除记录确认、系统文件管理器或文件查看器 |
| 设置 | 账号与容量、我的分享、回收站、外观主题、播放设置、播放手势、界面偏好、OSD 信息显示、自定义播放器按钮 | 切换或添加账号、移除账号、退出确认、语言与网络选项、取消分享、再次分享、恢复、永久删除 |
| 独立界面 | 百度账号密码登录、视频播放器、音频播放器 | 百度 WebView、播放器菜单、系统画中画、媒体通知、系统分享面板 |

应用声明 3 个 Activity。MainActivity 承载底部导航和大多数子页面。BaiduLoginActivity 在独立进程中加载百度登录页。PlayerActivity 承载音视频播放。后台播放由 PlaybackService 负责，上传下载由 WorkManager 调度。

底部导航为「首页 / 传输 / 设置」。多选时导航栏换成对应操作栏，键盘弹出时隐藏底栏。选中状态下返回通常先退出选择。列表分页使用「加载更多」，失败时可点「重试」。下文的全选范围均为已加载且当前可选的条目。

### 2. 启动、登录和账号管理

| 入口或按钮 | 行为 |
| --- | --- |
| 启动 | 恢复本地账号、配置和传输状态，默认使用首个有效账号。登录后刷新用户资料、会员等级、容量及队列。没有账号时首页显示登录入口。 |
| 首页「使用百度账号登录」或设置「登录百度网盘」 | 打开登录弹窗，默认选择「账号密码」。可切换到 Cookie 登录。提交时显示进度，失败在弹窗内显示原因。取消会终止当前认证。 |
| 账号密码 → 登录 | 打开百度官方网页，在网页内输入账号密码并完成验证。返回网盘域名后读取会话。网页加载失败可重试，返回关闭登录页。 |
| Cookie → 登录 | 粘贴单行 Cookie。输入内容遮蔽。校验格式及 BDUSS，去除旧 BDCLND，调用用户资料接口确认身份。部分网盘网页操作需要 STOKEN。 |
| 设置 → 刷新 | 重取头像、名称、VIP 或 SVIP 与等级、已用及总容量。容量刷新失败时显示提示，有旧数据时保留旧值。 |
| 切换账号 | 展示已保存账号、登录方式及当前账号。点其他账号切换文件、分享、回收站和传输视图，并停止原账号播放。 |
| 添加账号 | 复用登录流程。识别到同一百度账号时更新会话并激活。 |
| 移除 / 退出登录 | 二次确认后取消对应账号进行中的传输和暂停任务，移除本地登录信息。退出登录作用于当前账号。若仍有账号则激活下一账号，否则回首页。 |

### 3. 首页浏览、搜索与选择

| 控件 | 行为 |
| --- | --- |
| 目录列表 | 默认从根目录 / 按名称升序加载，每页 100 项。点文件夹进入，点面包屑返回任一上级。子目录顶部返回按钮直达根目录，系统返回逐级上退。 |
| 下拉刷新 | 重载当前目录或搜索结果的第一页，清理文件信息缓存，保留仍出现在结果中的选择。 |
| 排序 | 名称、修改时间、文件大小。再次选同一字段切换升降序，换字段沿用当前方向。 |
| 列表 / 网格 | 切换布局并持久化。图片、视频显示缩略图，失败尝试候选地址，最后显示类型图标。 |
| 搜索 | 聚焦输入框进入搜索。点击放大镜或键盘搜索键提交非空关键词，范围是整个网盘。清空输入返回搜索历史，返回键退出搜索。 |
| 搜索历史 | 本机保存最近 50 条去重关键词。点一条重新搜索，点叉删除单条，长按或全选后可取消选择、删除所选。 |
| 单击文件 | 音频或视频打开播放器。图片弹出原图预览，可关闭。文档及其他文件打开「文件信息」。 |
| 选择圆点 / 长按 / 长按拖动 | 选中一项或一段连续项目，拖到屏幕边缘自动滚动。选中后点行切换勾选，顶部可全选、取消全选或取消选择。 |
| 右上角更多 | 打开分享、离线下载。未登录时离线下载引导登录，分享链接可以先输入。 |
| 右下角「＋」 | 展开新建文件夹、上传文件、上传照片、上传视频。再次点击收起。普通浏览时向下滚动会隐藏，反向滚动恢复。 |

### 4. 首页文件操作

| 按钮 | 条件与输入 | 执行结果 |
| --- | --- | --- |
| 新建文件夹 | 当前目录，输入名称后保存 | 在当前路径创建目录，刷新文件列表和账号容量。 |
| 下载 | 单个或多个文件、文件夹 | 加入本机下载队列并退出选择。若同时选中父目录和子项，仅提交父目录。 |
| 下载链接 | 只选文件时显示 | 获取每个文件的下载地址，单条或全部复制，批量结果按换行拼接。可复制 User-Agent，部分失败时可重试。链接有时效。 |
| 重命名 | 仅选一项，修改原名称 | 保存后在原目录执行移动改名。名称去除首尾空格，拒绝空名、点目录、斜杠、反斜杠和控制字符。 |
| 批量重命名 | 选多项，配置规则并预览 | 提交实际发生变化且通过检查的原路径和新路径。失败时刷新列表以核对结果。 |
| 信息 | 单选或多选 | 展示文件类型、网盘存储时间、最后修改时间、大小、文件及文件夹数量、所在目录。点位置跳转到对应父目录。 |
| 复制 / 移动 | 选择目标目录 | 保留原名称。复制保留来源，移动改变原位置。同一父目录、目录自身及其子目录会被拒绝。 |
| 分享 | 选择 1 天、7 天或永久 | 生成带四位提取码的链接，记录结果，成功后调起系统分享面板。 |
| 删除 | 确认名称或选中数量 | 从网盘原位置移除，进入回收站管理。成功刷新文件列表和账号信息。 |

**目标目录选择器** 供复制、移动、分享转存、离线下载复用。分享转存与新建离线任务使用同一组件，分别按账号记忆上次确认的目录。只显示文件夹，可进入下级、返回上级、点面包屑、加载更多、重试、取消，或确认「选择根目录 / 选择此文件夹」。

**文件信息** 时间显示为 `YYYY-MM-DD HH:mm`。单项缺少时间或大小时尝试补查元数据，失败沿用列表数据。选中目录时每页最多读取 1000 项，最多并行查询 6 个目录页，逐步汇总子文件大小、文件数和子文件夹数。父子重复选择只计算一次。统计失败可重试。

**批量重命名** 有「规则 / 预览」两个页签。可新增、切换类型、上移、下移、移除规则，按顺序应用。先在本地计算，点击「重命名」才提交。

| 规则 | 可配置项 |
| --- | --- |
| 文本替换 | 查找内容、替换内容、区分大小写、替换全部匹配或首个匹配。 |
| 正则替换 | 正则表达式、替换内容（可用 $1、$2 引用捕获组）、大小写、匹配范围、是否包含扩展名。 |
| 前缀 / 后缀 | 添加文字及分隔符。 |
| 自动编号 | 前置或后置、起始值、位数 1–10、包含 {num} 的格式、分隔符。 |
| 名称清理 | 删除指定字符、合并连续空白、用下划线替换非法字符。 |
| 剧集提取 | 识别 S01E02、EP02、第 2 集等集号。可设前缀、季号、集号偏移、补零位数、前后定位文本和模板，支持 {prefix}、{season}、{episode}、{ext}。 |

预览显示新旧名称、变更数量和错误。嵌套选择、规则非法、新名称无效、目标重复或占用会阻止提交。无法识别集号的条目跳过，其余合格条目可以提交。

### 5. 分享链接、转存与我的分享

| 页面 / 操作 | 行为 |
| --- | --- |
| 首页 → 更多 → 打开分享 | 全屏页面可点击标签或左右滑动切换「单个打开 / 批量转存」，保留两页各自的输入。右上角时钟打开本账号的转存记录。 |
| 单个打开 | 进入时读取剪贴板并填入链接及提取码。可重新粘贴、手动修改或清空链接。最近打开可直接重开或清空，显示最近一次验证结果及已转存状态。 |
| 外部链接或系统分享 | Android VIEW 接收百度 HTTPS 分享链接，SEND 接收纯文本。应用获得焦点或剪贴板变化时检查分享文本，提示「查看 / 取消」，同一链接去重。 |
| 未登录打开分享 | 提示登录，成功后继续打开原分享。批量链接可以在登录前录入。 |
| 批量转存 | 粘贴分享文本时每条链接独占一行，也可用竖屏摄像头或从相册选图扫码。按短码去重后逐条校验，可补填提取码或重试并用右侧圆圈勾选。「保存到」同行右侧可选择同名策略。键盘弹出时保持底栏原位，列表使用键盘上方的可见空间。 |
| 网盘分享 | 吸顶搜索框沿用首页样式。搜索范围可选整个分享或当前文件夹，结果显示从分享根目录起算的路径并高亮关键词。标题显示分享者与头像，头像无法读取时显示姓名首字。副标题显示文件总大小和 `YYYY-MM-DD` 有效期。含文件夹的分享打开即开始递归统计大小。搜索输入时底栏保持原位，列表使用键盘上方的可见空间。支持面包屑、列表与网格、排序、全选及单项圆形勾选。 |
| 保存到网盘 | 选中后显示底部操作栏，目标目录沿用「新建离线任务」的保存位置选择器，默认显示并打开该账号上一次确认的分享转存目录。单条和批量共用此默认位置。转存成功后刷新首页及容量，失败时保留界面和错误。 |
| 同名处理 | 单条和批量默认「智能处理」，也可选「同名跳过」「保留两者」「覆盖同名」。智能处理依次核对文件名、大小和 MD5，三项均能确认一致时才跳过。同名且任一项不同，或补查后仍只能确认同名时，保留两者。副本使用 `名称(1).扩展名` 递增编号。两个同名文件夹始终合并，文件与文件夹同名时「覆盖同名」保留两者。 |
| 转存记录 | 按登录账号读取 CloudNest 在本机保存的转存和打开记录，同一分享短码归为一条。顶部可点击或横滑切换「全部／已转存／未转存／分享失效」。记录右侧可复制原分享链接及提取码，失效时复制按钮禁用。勾选圆圈后底部显示居中的「删除」。点击记录可查看时间、结果、错误，也可重新打开分享或进入转存目标目录。 |
| 设置 → 我的分享 | 合并设备记录与百度分享列表，按时间倒序。点击或横滑切换全部、分享有效、分享过期、分享失败。可刷新、重试。 |
| 有效记录 → 复制链接 | 将原链接复制到剪贴板，有提取码时一并保留。有效期使用 `YYYY-MM-DD HH:mm` 显示。 |
| 过期记录 → 再次分享 | 选择新有效期，按原文件 ID 找回源文件，创建新链接并分享。找不到全部源项时提示回首页重新选择。 |
| 取消分享 | 仅有效且有分享编号的记录可选，支持长按拖选、全选。确认后按 100 条分批撤销，更新本地记录并重新同步。 |

### 6. 回收站

设置 → 回收站显示文件名、原路径及可用大小，按页加载。顶部可刷新，勾选或长按拖选后出现「恢复 / 永久删除」。两项都需要确认，每批最多处理 100 个 ID，完成后刷新回收站、首页和账号信息。

- **恢复** 将所选项目还原到原网盘目录。
- **永久删除** 彻底删除所选项目，确认框明确提示无法撤销。

### 7. 离线下载

入口为首页 → 更多 → 离线下载。任务在百度服务器运行，结果保存在网盘。

| 页面或按钮 | 行为 |
| --- | --- |
| 正在下载 / 下载失败 / 已完成 | 点标签或横滑切换。刷新从头拉取，按 50 条分页。当前分类为空且还有后续页时继续查找。页面活跃时立即查询运行中的任务详情，之后每 8 秒继续查询。 |
| 任务卡片 | 显示任务名、总大小和创建时间。运行中在名称下显示进度条，在大小和时间右侧显示可计算的百分比。点复制可复制源链接，已完成的任务可点文件夹跳到首页保存目录。缺字段时先查详情。 |
| 「＋」新建离线任务 | 每行一个 HTTP、HTTPS、FTP、磁力或 eD2k 链接。忽略空行，指出第一条无效链接的行号。 |
| 保存到 | 选择同一批任务的网盘目标文件夹，初始为根目录。 |
| 提交任务 | 所有非空行有效时可提交。逐条发送，全部成功回到正在下载。部分失败时显示成功数和错误，保留剩余链接。服务端结果无法确认时停止当前批次并刷新历史。 |
| 删除记录 | 默认只删除任务记录。勾选「同时将对应网盘文件移到回收站」后先核对任务产物，再删除对应网盘文件。无法确认对应关系时保留记录并提示。 |

### 8. 上传入口与传输中心

| 入口或按钮 | 行为 |
| --- | --- |
| 上传文件 | 选择本机访问位置，进入文件夹浏览，勾选文件、子文件夹或当前文件夹。勾选上级后，其下项目随父目录上传。可更换位置、从其他位置添加多个文件、移除附加项、重试。点击上传后提交到打开菜单时的网盘目录。 |
| 上传照片 | 打开系统图片多选器，选完直接加入上传队列。 |
| 上传视频 | 请求视频访问权限，支持相册筛选、多选、管理部分授权、前往系统设置、读取失败重试。选中后点上传。 |
| 传输 → 下载 / 上传 | 标签或横滑切换。两类任务分别记住筛选，按完成时间或创建时间的本地日期分组，最新在前。 |
| 全部 / 进行中 / 已完成 / 失败 | 进行中包含排队、等待 Wi-Fi、运行和暂停。卡片显示大小、进度、速度、预计剩余时间或错误信息。日期使用 `YYYY-MM-DD`，分组标题保留「今天」和「昨天」。传输中每秒更新一次，速度按最近 2 秒的传输量计算，连续 3 秒没有新进度时隐藏速度和剩余时间。 |
| 同时传输数量 | 上传和下载分别设置 1、2、3 个，默认各 1 个。限制的是任务数，每个文件内部仍可分片并发。同一账号上传到相同目标路径的任务依次执行。 |
| 全部暂停 / 全部开始 | 对当前账号、当前方向的未完成队列操作。存在可暂停任务时全部暂停，全部暂停后可全部开始。 |
| 单个暂停 / 继续 | 下载保留可验证的连续数据，单文件上传继续时重新发起。文件夹上传可跳过已登记且未变化的子文件。 |
| 取消上传 / 取消下载 | 二次确认后终止该任务，清理未完成的数据或检查点。 |
| 重试 | 失败任务重新入队，采用当前网络偏好。 |
| 文件名与位置 | 已完成下载可点文件名交给系统应用打开，下载目录可交给文件管理器。已删除的本地文件以删除线标记。上传位置跳转首页网盘父目录。 |
| 选择 → 删除 | 可逐项、拖选、全选当前筛选结果。默认删除记录，未完成任务先取消。勾选「同时删除本地文件」会尝试删除下载产物或上传源文件、文件夹。失败时显示未删除数量。 |

### 9. 设置与偏好

| 页面 | 控件与选项 |
| --- | --- |
| 外观主题 | 应用主题为跟随系统、浅色、深色。底部导航可切换液态玻璃、显示或隐藏导航栏名称。 |
| 语言 | 自动、英语、简体中文、繁体中文、日语、韩语。Android 13 起使用系统应用语言设置，旧版在本机保存并重建页面。 |
| 传输网络设置 | 允许移动数据或仅 Wi-Fi。影响新建、重试和继续的手动传输任务。已入队任务保留原策略。 |
| 播放设置 | 继续上次播放、视频后台播放、回到前台自动播放、暂停时保持屏幕常亮、后台自动画中画、精准定位进度。快退和快进分别可选 5、10、15、30 秒，默认各 10 秒。 |
| 播放手势 | 分别启用左侧亮度、右侧音量、长按临时倍速。起始倍率可选 1、1.5、2、2.5、3 倍，默认 2 倍。 |
| 界面偏好 | 进度条显示总时长或剩余时间，控制栏 3、4、5、8 秒后隐藏或保持显示，默认 4 秒。进入播放器按视频方向、竖屏或横屏。 |
| OSD 信息显示 | 独立开关系统时间、播放速度、播放时间、设备电量。设置文字背景、大小和仅横屏显示。 |
| 自定义播放器按钮 | 独立显示或隐藏快退快进、上一集和下一集、缩放、横竖屏、画中画、章节选择、速度调节。 |

### 10. 视频播放器

| 控件或手势 | 行为 |
| --- | --- |
| 点击画面 / 锁定 | 单击显示或隐藏控制栏。锁定后屏蔽常规控件和手势，点画面可调出解锁按钮。 |
| 播放 / 暂停 / 重播 | 切换播放状态，结束后再次播放从头开始。返回先关闭选集面板，通常退出播放器并停止视频。 |
| 进度条 / 快退快进 | 拖动结束后跳到目标时间。快退和快进使用各自的设置秒数。 |
| 横向滑动 | 可定位的视频按滑动距离预览时间，松手跳转。一个屏幕宽度对应最多 120 秒。 |
| 左侧或右侧上下滑 | 左侧调窗口亮度，右侧调媒体音量，显示即时反馈。 |
| 长按画面 | 临时使用设定倍率，继续左右移动在 0.5–4 倍间调节，松开恢复原速度。 |
| 速度菜单 | 常规倍率为 0.5、0.75、1、1.25、1.5、2、2.5、3 倍。宽屏可用加减按钮按 0.25 倍调整。 |
| 适应 / 填满屏幕 | 切换缩放方式。横竖屏按钮切换方向，系统多窗口和画中画限制方向请求。 |
| 画中画 | 有视频尺寸且设备支持时进入系统画中画。自动画中画要求 Android 12 及以上、系统支持且视频正在播放。 |
| 选集 / 上一集 / 下一集 | 加载同目录视频并按数字自然顺序排列。侧栏可选择、关闭、重试。相邻按钮在列表边界禁用，切集从头开始。 |
| 章节 | 读取媒体元数据，必要时解析容器章节。显示当前章节和时间，点章节跳转。无章节时显示提示。 |
| 音轨 / 字幕 | 可自动选择或手动选支持的轨道，字幕可关闭。不支持的音轨标为不可用。 |
| 播放选项 | 切换后台播放、仅音频、自动画中画。仅音频会关闭视频轨并启用后台播放。 |
| 视频解码 | 硬件优先或软件优先。切换后从当前进度重新加载，播放器允许解码器回退。 |
| 视频信息 | 显示名称、大小、时长、分辨率、编码、帧率、声道和原始文件片源，缺失字段按可用性展示。 |
| 播放失败 | 显示网络、权限或解码错误。可重试，也可更换解码优先级。 |

### 11. 音频播放器与后台播放

- 音频有独立界面。显示曲名、歌手、专辑、时长，缺少标题时使用文件名。点击播放或暂停，拖动进度条，切换顺序或随机播放，选上一首、下一首。当前曲目播完后有下一首时自动切换。
- 播放队列由当前目录的音频组成。点曲目切换，点叉从队列移除。队列操作只改变播放顺序和可选曲目。加载失败可重试。
- 「收起播放器」继续播放，回到首页后出现音频按钮。第一次点击展开操作，第二次点击打开播放器，叉号停止并关闭。音频页返回先关闭队列，播放就绪时收起，否则关闭。
- 后台播放未启用的视频在离开界面时暂停。启用「回到前台自动播放」后，只恢复因离开界面而暂停的播放。音频默认允许后台播放。
- 开启「继续上次播放」时按账号、文件 ID 或路径、修改时间保存最近 100 个播放位置。播完清除该条位置。
- Android 16 起，正在播放的音频或仅音频模式在收起或离开应用时可申请实时播放通知。系统通知和实时更新权限决定显示效果。点通知回到播放器。
- 调试构建若检测到上次播放异常退出，启动时可复制本地诊断信息或关闭提示。

## 二、接口与输入输出

### 12. 访问方式与公共字段

本工程直接调用百度服务。以下路径以 HTTPS 为准。表格列出客户端读取的字段、兼容字段和消费结果，服务端可能返回更多内容。查询参数和表单中的数组通常是 JSON 序列化字符串。

| 简称 | 域名 / 基础路径 | 公共参数 |
| --- | --- | --- |
| PAN | pan.baidu.com | 网盘网页接口。使用 web() 的请求在 URL 添加 app_id=250528、web=1、channel=chunlei、clienttype=0，Referer 默认指向 /disk/main。 |
| PCS | pcs.baidu.com/rest/2.0/pcs | 普通文件管理及容量请求使用 app_id=266719，method 区分业务。下载及上传主机定位使用 250528。 |
| CLOUD | pan.baidu.com/rest/2.0/services/cloud_dl | 百度离线任务接口。app_id=250528，method 区分操作。 |

除登录网页、头像等资源外，业务请求使用当前账号 Cookie。分享校验成功后按需加入 BDCLND。部分管理操作需要网页会话值 bdstoken。普通 POST 表单使用 URL 编码，PCS 批处理与分片上传使用 multipart/form-data。

**通用响应处理**

- JSON 请求检查 HTTP 状态和 errno、error_code、error。非零有效错误值会转换成异常。部分接口从 data 读取业务对象，缺失时读顶层。
- 表中的「成功状态」表示客户端检查业务错误和 HTTP 状态后完成操作，调用方没有依赖额外返回字段。批处理可能还要检查每项结果。
- 文件对象从 list 数组中读取。fs_id 或 fsid 为文件编号，path 为网盘路径，server_filename 或 filename 为名称，isdir 表示目录，size 为字节数。server_mtime 或 mtime 为修改时间，server_ctime 或 ctime 为存储时间，均按秒读取。缩略图支持 thumbs.url2、url1、url3、数组或字符串，以及 thumb、thumbnail。
- 页面页码从 1 开始，离线任务偏移量从 0 开始。文件列表按路径去重，回收站按文件 ID 去重。

### 13. 登录、用户、容量与目录

| 方法和路径 | 输入 | 输出与用途 |
| --- | --- | --- |
| GET wappass.baidu.com/passport/login | 查询 tpl=netdisk，u 指向 https://pan.baidu.com/disk/main | WebView 登录页和百度验证流程。回到网盘后通过 CookieManager 读取会话，返回 baidu_session 给主界面。 |
| GET PAN /api/user/getinfo | 查询 need_selfinfo=1，账号 Cookie | 从 user_info、self_info、records[0]、data 或顶层取用户信息。uk 或 user_id，netdisk_name、baidu_name、uname、username 或 display_name，avatar_url、avatar 或 portrait，vip_type 或 is_svip、is_vip，vip_level。 |
| GET PAN /api/user/getinfo | web 公共参数，user_list=[用户ID]、need_relation=0、need_secret_info=1 | 会员缺少等级时补查 records[0].vip_level。未取得等级时可显示 VIP 或 SVIP。 |
| GET PCS /quota · method=info | app_id=266719 | used、total，total 无效时取 quota。要求已用非负且总容量大于 0。 |
| GET PAN /api/list | web 公共参数，dir、page、num=100、order=name/time/size、desc=0/1。分享转存选目录时另带 bdstoken | list 文件数组。原始条目达到 100 条时允许加载下一页。目标目录选择在客户端筛选 isdir。 |
| GET PAN /api/list 兼容请求 | 普通目录查询出现业务错误时，用 dir、order、desc、clienttype=0、num、page 及网盘客户端 User-Agent 再请求 | 仍读取 list。带 bdstoken 的转存目录查询单独处理错误。 |
| GET PAN /api/list 文件信息统计 | dir、order=name、desc=0、clienttype=0、num=1000、page，使用网盘客户端 User-Agent | 分页读取目录内容，递归统计文件大小和数量。 |
| GET PCS /file · method=search | path=/、wd=关键词、re=1 | list 文件数组。递归搜索整个网盘，客户端一次展示结果。 |
| POST PCS /file · method=mkdir | 查询 path=新目录完整路径，空请求体 | 成功状态。新建文件夹及文件夹上传复用。 |

### 14. 文件管理与回收站

下表 PCS 批量操作统一调用 POST PCS /file，查询含 app_id=266719 和相应 method。multipart 的 param 字段承载 JSON 对象，外层为 {"list":[…]}。表内给出每个数组元素的字段。

| 方法和操作 | 输入 | 输出 |
| --- | --- | --- |
| POST PCS /file · method=meta | 每项 path，元数据查询按 100 项分组 | list 文件对象，按 path 补全信息。离线任务删除也会使用这些字段核对产物。 |
| POST PCS /file · method=copy | 每项 from=原完整路径、to=目标文件夹加原名称 | 成功状态，检查 extra.list 中每项错误。 |
| POST PCS /file · method=move | 每项 from、to。移动使用新目录，单项或批量改名使用原目录加新名称 | 成功状态，检查 extra.list。无变化的改名项直接跳过。 |
| POST PCS /file · method=delete | 每项 path=待删除完整路径 | 成功状态，检查 extra.list。用于首页删除和离线任务产物移除。 |
| GET PAN /api/recycle/list | web 公共参数，num=100、page | list，保留有效正数 ID。优先读取 has_more，否则以原始条目数判断是否继续。 |
| POST PCS /file · method=restore | 每项 fs_id=回收站项目 ID | 成功状态。若返回 extra.list，客户端检查条目数是否符合请求数量。 |
| POST PAN /api/recycle/delete | web 公共参数，表单 fidlist=文件 ID 的 JSON 数组 | 成功状态，永久删除。 |

两个典型 param 字段值如下，分别表示同目录改名和删除。实际传输时外层是 multipart 表单。

```json
{"list":[{"from":"/资料/旧名.pdf","to":"/资料/新名.pdf"}]}
```

```json
{"list":[{"path":"/资料/新名.pdf"}]}
```

### 15. 创建分享、同步与撤销

| 方法和路径 | 输入 | 输出 |
| --- | --- | --- |
| POST PAN /share/pset | 表单 path_list=完整路径数组、schannel=4、channel_list=[]、period=1/7/0、pwd=随机四位码、share_type=9 | link 或 short_url、shareid 或 share_id、pwd。客户端组合为 HTTPS 分享链接，优先使用返回的有效提取码。 |
| GET PAN /share/record | 查询 page、order=time、desc=1 | list、has_more。记录取 shareId、shortlink、passwd、typicalPath、name、fsIds、ctime 或 createTime、expiredTime、expiredType。 |
| POST PAN /share/cancel | 表单 shareid_list=分享 ID 数组 | 成功状态。撤销后更新本地记录并同步。 |

本地分享记录保存名称、创建及到期时间、链接、错误、分享 ID 和源文件 ID、路径。远端与本地按分享 ID 或短码合并，优先保留本地可用链接和完整源信息。失败记录可在「我的分享」中查看。

### 16. 打开分享与转存

入口支持 https://pan.baidu.com/s/…、/share/init?surl=…、/netdisk/share?surl=… 三种格式。短码来自路径或 surl，/s/ 形式去掉开头的 1。客户端解析链接并用短码请求分享列表。

| 方法和路径 | 输入 | 输出 |
| --- | --- | --- |
| GET PAN /api/gettemplatevariable | web 公共参数，fields=["bdstoken"] | result.bdstoken、data.bdstoken 或顶层 bdstoken。用于后续校验和转存。 |
| POST PAN /share/verify | 查询 app_id=250528、channel=chunlei、web=1、clienttype=0、surl、t=毫秒时间戳、bdstoken。表单 pwd、vcode=""、vcode_str="" | 从 Set-Cookie 取 BDCLND，或使用 URL 编码后的 randsk。无提取码时跳过此请求。 |
| GET PAN /share/list | 查询 app_id=250528、channel=chunlei、web=5、shorturl、bdstoken、page、num=100、order=name、desc=0。根目录 root=1，子目录 root=0 加 dir | list、has_more、uk 或 share_uk、share_id / shareid / shareId。后两组标识分别表示分享者和分享编号。根目录存在 title 时取末段用于摘要标题。从响应外层、data 及分享信息对象补充可选昵称、头像和有效期。 |
| GET PAN /pcloud/user/getinfo | web 公共参数，method=userinfo、query_uk=分享者 UK，使用当前分享作为 Referer | 补充匹配分享者资料的昵称与头像 URL。头像读取 photo、avatar_url、avatar 或 portrait 中可用的百度图片地址，经 HTTPS 加载图片。 |
| GET PAN /s/… | 已验证的分享会话和对应分享链接，与 /share/list 返回的分享编号核对。支持百度网盘同源 HTTPS 跳转 | 从匹配的页面初始化数据补充昵称、头像及有效期。优先读取绝对日期或时间戳，明确标为限时分享时也可根据剩余秒数计算。永久链接显示「永久」，未取得有效期时显示「有效期未知」。 |
| GET PAN /share/list 子目录兼容请求 | 原方式返回 2 或 -9 时，使用根目录返回的 uk、shareid，带 dir、page、num、bdstoken、showempty=0、view_mode=1、order=name、desc=0、web=1、clienttype=0 | 读取子目录 list 及 has_more，复用原分享会话。 |
| GET PAN /api/list | web 公共参数，bdstoken、dir、page、num=100、order=name、desc=0 | 账号自己的目录列表，供选择转存位置和检查重名。 |
| POST PCS /rest/2.0/pcs/file | `method=mkdir` 用 path 创建暂存目录。`method=meta` 和 `method=delete` 的 multipart `param.list` 使用 path。`method=move` 使用 from/to | 优先补查目标项的大小和 MD5。需要暂存时核对实际暂存项，再补查校验值。保留副本先在暂存目录改名，再移动到目标目录。操作完成或百度明确返回失败时清理已确认的空目录。 |
| POST PAN /share/transfer | web 公共参数，查询 shareid、from=分享者 ID、bdstoken。表单 fsidlist=选中文件 ID 数组、path=目标目录 | 检查 info 及 extra.list 各项。支持数字或字符串形式的正数 task_id 或 taskid，存在时查询任务。 |
| GET PAN /share/taskquery | web 公共参数，taskid、shareid、from、bdstoken，并沿用分享链接 Referer | status=success 成功，failed、fail 或非零 task_errno 失败。其他状态每 1.5 秒查询一次，最多 30 次。 |
| POST PAN /api/filemanager | `opera=move`、`async=2`、`onnest=fail`、`bdstoken`、`newVerify=1`、`clienttype=0`、`app_id=250528`、`web=1`。表单 `filelist` 各项包含 `path`、`dest`、`newname`、`ondup`，覆盖时使用 `overwrite` | 仅用暂存文件覆盖目标的同名文件，文件夹的合并由客户端逐层处理。返回 taskid 时进入任务查询。 |
| GET PAN /share/taskquery | 文件管理任务仅带 `taskid`、`clienttype=0`、`app_id=250528`、`web=1`，使用网盘主页面 Referer | 检查 status、task_errno 和 list 的逐项 error_code。移动失败时在记录里提示暂存目录。 |

整个分享的搜索使用上述分享目录接口递归遍历并按文件名在本地匹配。当前文件夹搜索及类型筛选使用已读列表。分享总大小从根目录开始递归计入子文件，统计完成后展示。打开与转存记录显示 YYYY-MM-DD HH:mm。ZXing 在设备上解码摄像头或系统照片选择器返回的图像，识别结果进入同一百度链接解析流程。

个人版转存的参数参考 [BaiduPCS-Go 的转存实现](https://github.com/qjfoidnh/BaiduPCS-Go/blob/1b9131817aaf8ca7dee24bc00e33ebc4c7a5cc73/baidupcs/transfer.go)。分享者资料查询参考 [BaiduPCS-Rust 的用户信息请求](https://github.com/komorebiCarry/BaiduPCS-Rust/blob/745b74e1b730495d09111dae42d0db15fa4d9367/backend/src/netdisk/client.rs#L611-L628)。子目录兼容参数、task_id 和任务错误字段参考 [BaiduPCS-Rust 的个人版分享实现](https://github.com/komorebiCarry/BaiduPCS-Rust/blob/745b74e1b730495d09111dae42d0db15fa4d9367/backend/src/netdisk/client.rs#L2608-L3125)。

个人版分享转存不提供同名参数。同名覆盖使用 Web 文件管理移动，`ondup` 写入 `filelist` 单项。编号副本使用 PCS 移动在暂存目录改名后再移入目标。参考 [BaiduPCS-Rust 的文件管理实现](https://github.com/komorebiCarry/BaiduPCS-Rust/blob/745b74e1b730495d09111dae42d0db15fa4d9367/backend/src/netdisk/client.rs#L4462-L4814) 和 [BaiduPCS-Rust 的文件管理类型定义](https://github.com/komorebiCarry/BaiduPCS-Rust/blob/745b74e1b730495d09111dae42d0db15fa4d9367/backend/src/netdisk/types.rs#L1057-L1107)。

账号历史转存没有可确认的百度枚举接口。`/share/record` 返回账号创建的分享，`/share/taskquery` 需要已知任务号。BaiduPCS-Rust 的 `GET /api/v1/transfers` 读取其服务自己的任务和历史存储。CloudNest 的转存记录按账号从本地存储读取。参考 [BaiduPCS-Rust 的分享列表](https://github.com/komorebiCarry/BaiduPCS-Rust/blob/745b74e1b730495d09111dae42d0db15fa4d9367/backend/src/netdisk/client.rs#L3987-L4043) 和 [BaiduPCS-Rust 的转存列表处理](https://github.com/komorebiCarry/BaiduPCS-Rust/blob/745b74e1b730495d09111dae42d0db15fa4d9367/backend/src/server/handlers/transfer.rs#L273-L333)。

### 17. 离线下载接口

所有请求使用 CLOUD 路径和账号 Cookie。除磁力元数据查询外，method、app_id 和业务参数均在 URL 中。POST 使用空请求体，磁力查询把所有参数放在表单中。磁力查询限时 6 秒，其余离线请求限时 18 秒。

| HTTP 方法 / method | 输入 | 输出 |
| --- | --- | --- |
| POST list_task | start=偏移量、limit=50、status=255、need_task_info=1 | task_info、total，用于列表和下一页偏移。 |
| GET query_task | op_type=1、task_ids=逗号分隔的任务 ID | task_info，按任务 ID 合并最新详情和进度。 |
| POST query_magnetinfo | 表单 method、app_id、source_url、save_path、type=4 | magnet_info 数组。按数量生成从 1 开始的选中序号。 |
| POST add_task | task_from=0、source_url、save_path、selected_idx。普通链接传空字符串，磁力任务传逗号分隔的序号 | 正数 task_id，用于立即显示新任务并查询详情。提交结果无法确认时保留链接，提示刷新列表。 |
| POST cancel_task | task_id | 成功状态。删除运行中的任务时先取消。 |
| POST delete_task | task_id | 成功状态。仍在处理中时等待 600 毫秒再试一次。 |

**任务字段** task_info 支持数组和按 ID 索引的对象。读取 task_id、task_name、save_path、status、file_size、finished_size、source_url、create_time、finish_time、file_list。子文件包含 file_name、file_size、fs_id。列表先显示，再查询运行中的任务详情。总大小可由子文件、磁力预查结果、eD2k 链接或任务完成后的字节数补齐。运行中总大小未知时，显示不定进度。

| status | 客户端状态 |
| --- | --- |
| 0 | 已完成 |
| 1 | 正在下载 |
| 2、5 | 下载失败 |
| 3 | 资源不存在 |
| 4 | 下载超时 |
| 6 | 网盘空间不足 |
| 7 | 已取消 |
| 其他 | 未知状态 |

除 0 和 1 之外的状态均归入「下载失败」筛选。

### 18. 上传接口

| 方法和路径 | 输入 | 输出 |
| --- | --- | --- |
| POST PAN /api/precreate | 表单 path、size、isdir=0、rtype=1、block_list=分片 MD5 数组、autoinit=1、content-md5=文件 MD5、slice-md5=前 256 KiB 的 MD5 | return_type=2 表示秒传完成。否则读取 uploadid、path、block_list 分片序号。缺少列表时上传所有分片，空数组按第 0 片处理。 |
| GET PCS /file · method=locateupload | 查询 app_id=250528、upload_version=2.0 | 从 host、servers[].server、bak_servers[].server、server 数组选择上传主机。失败回退 pcs.baidu.com。 |
| POST 上传主机 /rest/2.0/pcs/superfile2 | 查询 method=upload、type=tmpfile、app_id=266719、path、uploadid、partseq、partoffset、vip=1。multipart 字段 uploadedfile 传本片字节 | md5，和本地分片 MD5 比较。进度按请求体写入的文件字节统计，重试不重复计数。 |
| POST PAN /api/create | 表单 path、size、isdir=0、rtype=1、block_list、uploadid、target_path=父目录 | 成功状态，合并并创建网盘文件。 |

precreate 有两种请求方式。能取得账号 uk 时，额外发送 target_path、local_mtime、local_ctime、checkexist=0、mode=1，以及最多 4 KiB 的样本信息 data_time、data_offset、data_length、data_content。缺少 uk 时使用 web 公共参数与基础表单。

### 19. 下载、链接导出、图片及媒体

| 方法和路径 | 输入 | 输出 |
| --- | --- | --- |
| POST PCS /file · method=locatedownload | 查询 app_id=250528、path、ver=4.0、clienttype=17、channel=0、ant=1、check_blue=1、es=1、esl=1、apn_id=1_0、freeisp=0、queryfree=0、use=0、time、rand、devuid、cuid。空表单，账号 Cookie 和网盘客户端 User-Agent | urls[].url、urls[].encrypt。优先选可用的 HTTPS 百度地址，要求 encrypt=0，跳过 nb.cache 主机。定位超时为 8 秒。 |
| GET PCS /file · method=download | 查询 app_id=250528、path。请求文件时可带 Range、If-Range、Accept-Encoding=identity | 重定向 Location 或文件内容。200 为完整响应，206 为部分内容。按需读取 Content-Range、Content-Length、ETag、Last-Modified、Content-MD5。 |
| GET 动态下载地址 | 定位或重定向返回的 URL，断点续传或分片时按范围请求 | 实际文件字节流。按范围、大小和可用版本信息校验。 |
| GET 下载链接探测 | 直接地址不可导出时调用 download，使用 Range=bytes=0-0，首跳带账号 Cookie 和 Referer | 最多发起 5 次请求，8 秒内尝试取得提供文件的重定向地址。识别 206、空文件 416 或带 Content-Disposition 的成功响应。 |
| GET 图片或视频缩略图 | 文件列表给出的缩略图 URL | 图片字节，失败尝试下一候选。 |
| GET 头像 | 资料中的 HTTPS 头像 URL | 图片字节，由 Coil 加载。 |
| GET 图片预览 | PCS download 路径、文件 path、会话 | 原图数据，预览加载器关闭内存和磁盘缓存。 |
| GET 音视频及章节 | PCS download 或动态地址，按播放、拖动、预读和容器解析需要取字节。m3u8 由播放器读取清单及媒体分段 | 原始媒体或清单。播放器解码媒体并读取音轨、字幕、时长等信息。章节可从媒体元数据或容器解析获取。 |

下载链接面板每批最多并发 6 项。内部结果为按原顺序排列的可空地址列表和 User-Agent。含 access_token、bduss、stoken 或 ptoken 查询参数的地址会被排除。媒体请求对重定向目标校验 HTTPS 和百度域名，按主机决定是否附加账号 Cookie。

### 20. Android 本机接口与后台任务

| 接口或组件 | 输入 | 输出 / 行为 |
| --- | --- | --- |
| MainActivity · ACTION_VIEW / ACTION_SEND | HTTPS 分享 URL 或 text/plain 的 EXTRA_TEXT | 解析为分享链接及可选提取码，显示分享界面或错误提示。 |
| MainActivity · transfers=true | 传输通知的 Intent 附加值 | 切换到传输页。通知另有取消任务按钮。 |
| BaiduLoginActivity | 由主界面发起，用户在 WebView 登录 | RESULT_OK 和 baidu_session。取消或网页失败时不激活新账号。 |
| OpenDocumentTree / OpenMultipleDocuments / PickMultipleVisualMedia | 目录、多个任意文件或多张照片 | 返回 URI，读取名称、大小及授权。视频另用 MediaStore 查询相册。 |
| WorkManager · TransferWorker | spec 含 id、session、name、path、fileId、size、source、wifi、folder、createdAt、downloadSubfolder | 进度字段为 done、total、bytesPerSecond、speedSampleTime。成功输出 finished、total，下载另有 local 或 localFolder。失败给出 error。 |
| MediaStore.Downloads | 文件名、目标目录、类型、字节内容 | 保存为待发布文件，通过检查后公开，返回内容 URI。 |
| PlayerActivity / MediaSession · LOAD_MEDIA | account、id、path、name、size、modified、force、position。position 以毫秒计 | SessionResult。成功可附 existing、audioOnly，失败附 message。 |
| MediaSession · STOP_VIDEO | 当前视频控制器发起，空参数 | 停止视频、保存位置、清理播放资源并返回成功状态。 |
| 系统分享 / 剪贴板 / 文件打开 | 分享文本、下载链接、User-Agent 或本地 URI | 系统分享选择器、复制结果或系统文件查看器。 |
| 本地持久化 | 账号、分享历史、最近打开、转存记录、上次转存目录、搜索历史、传输配置与进度、播放配置与位置 | 账号及分享记录由 Android Keystore 密钥加密保存。偏好、任务记录和传输检查点用于恢复界面及后台工作。 |

### 21. 主要错误处理

| 错误码或条件 | 客户端处理 |
| --- | --- |
| 110、111、-6、31045、invalid_grant | 通常提示登录已过期。转存选目录时 -6 单独提示目录请求失败。 |
| -9、13003 | 提示检查提取码。无提取码读分享遇到 -9 或 9019 时提示输入四位提取码。 |
| 8001、9019 | 百度要求额外验证。 |
| 31061、-8、-30 | 目标位置重名。文件夹上传会查询同名项，确认其为目录后复用。 |
| 31066、-7、13001 | 文件或分享失效。离线删除产物核对时可跳过已不存在的文件。 |
| 31064 | 网盘空间不足。 |
| 36019、36017、36016 | 离线任务正在处理中、取消时任务已结束、记录已被移除。删除流程分别处理重试或已完成情况。 |
| 网络异常、非 JSON 响应、非成功 HTTP | 提示连接或响应错误。列表保留可用内容并提供重试，传输队列按重试策略运行。 |

## 三、关键业务流程

### 22. 会话恢复与登录

1. 应用启动后读取加密账号列表，取首个可用账号，恢复该账号的传输队列。若无账号，首页展示登录入口。
2. 账号密码登录从百度网页回到网盘后，最多检查 6 次 Cookie，间隔 500 毫秒。优先取得 BDUSS 和 STOKEN，最后一次允许仅有 BDUSS。手动 Cookie 登录直接进入格式校验。
3. 两种登录均通过 /api/user/getinfo 验证账号。验证成功后保存会话，激活账号，查询会员等级与容量，加载网盘根目录。若是同账号重新登录，沿用已有的本地账号标识。
4. 切换账号会改变页面数据和停止原账号播放。移除或退出时才会主动取消相应账号的传输工作。

### 23. 文件浏览、搜索与管理

1. 进入目录 → /api/list → 展示列表和缩略图。切换排序或下拉刷新从第一页重新获取。
2. 搜索词提交 → 写入本地历史 → PCS search → 点击结果按文件类型打开，或长按进入多选。
3. 复制或移动时先选择网盘目标目录。改名时在原目录构造新路径。批量改名按规则顺序计算预览，检查目标冲突。
4. 通过 PCS copy、move 或 delete 提交。成功后退出选择，刷新目录和账号。普通删除后的项目可在回收站恢复或永久删除。

### 24. 创建分享和重新分享

1. 选中项目 → 选择有效期 → 生成四位码 → /share/pset。
2. 成功时保存带提取码的链接并打开系统分享面板。失败时保存错误供「我的分享」查看。
3. 我的分享先读本机记录，再分页同步 /share/record，按分享 ID 或短码合并。有效记录可复制链接或取消分享，过期记录可再次分享。
4. 再次分享时优先查原路径所在目录，必要时按名称搜索。全部原文件 ID 匹配后创建新分享。

### 25. 打开分享并转存

1. 首页打开分享、粘贴或扫码导入 → 解析短码和提取码 → 登录检查。系统 VIEW 和 SEND 可以直接进入单条分享。
2. 取 bdstoken → 有提取码时调用 /share/verify → 用账号 Cookie 和分享会话请求 /share/list。目录切换、分页和分享内搜索复用会话。
3. 单条分享可选择任意文件或文件夹。批量模式按已选分享转存根目录条目。对选中的上级文件夹及其子项去重，先核对目标目录，无同名项按最多 100 项一批转存。同名文件夹读取下一级列表继续合并。
4. 文件按所选策略处理。智能处理先匹配包含后缀的完整文件名。只有完整文件名相同才比较大小，只有确认大小相同才比较 MD5。优先读取已有网盘文件的元数据，仍有缺项时通过暂存补查。三项均一致才跳过，确认有差异或补查后仍无法确认一致时以递增编号保留新副本。覆盖同名通过网盘移动暂存文件完成。
5. 有任务编号时轮询 /share/taskquery。达到轮询上限时提示百度仍在处理，可稍后刷新目标目录。每条分享写入本机转存记录，随后刷新首页和容量。
6. 转存记录合并本机转存尝试与尚无尝试记录的已打开分享。按转存结果和最近获取的分享有效期分类。可复制原始分享链接，勾选后删除本地记录。

### 26. 上传与秒传

1. 选择本机来源 → 检查 URI 访问权 → 记录网盘目标及网络策略 → WorkManager 入队。仅 Wi-Fi 任务等待可用网络，断开后重新调度。
2. 单文件暂存至应用缓存的同时计算完整 MD5、前 256 KiB 的 MD5 和各分片 MD5。小于 8 GiB 用 4 MiB 分片，8 GiB 至不足 32 GiB 用 16 MiB，32 GiB 起用 64 MiB。
3. precreate 命中秒传则直接完成。否则 locateupload 选择主机，只向 superfile2 发送服务器要求的分片。文件小于 8 MiB 时单路上传，达到 8 MiB 且不超过 500,000,000 字节时最多 2 路，更大时最多 3 路。
4. 分片遇到可重试的网络或 HTTP 错误时，等待 750 毫秒再试一次。各片 MD5 匹配后调用 create，成功才报告完成。
5. 文件夹上传先遍历本地目录树，逐层 mkdir、逐文件上传。继续时可复用已完成且版本一致的子文件记录。上传完成后刷新首页及容量。

### 27. 下载、续传和链接复制

1. 选中项目 → 下载 → 生成任务。单文件默认落在 Download/云栖，多文件按各自父目录名组织，文件夹以选中目录名建立子目录。
2. 优先调用 locatedownload。定位失败或定位地址读取异常时回退到 PCS download。文件夹先并行扫描子目录，再按条目下载文件，保留目录结构。
3. 小于 4 MiB 或大小未知时顺序读取。其余文件先请求首字节核对范围和文件信息，再按大小分配连接。4–10 MiB 使用 2 路，大于 10 MiB 且不足 32 MiB 使用 4 路，32 MiB 起使用 8 路。
4. 各路根据上次请求耗时动态调整分片大小，最大 4 MiB。分片按偏移写入，断线重试时优先请求当前分片尚未写入的部分，暂停时保留连续已确认部分。继续时检查范围、总长及版本标识。缺少版本信息时尝试从 PCS meta 获取。分片无法继续时依次尝试另一个定位主机和 PCS 下载地址，重新验证文件版本。所有地址都无法安全分片时转为顺序下载，无法安全续传时重新开始。
5. 校验通过 → MediaStore 发布 → 传输页可打开本地文件和目录。普通任务异常最多自动重试 3 次，之后显示失败并支持手动重试。
6. 如果选择「下载链接」，只定位或探测可复制的 URL。结果进入剪贴板，用户可另行复制所需的 User-Agent。

### 28. 离线任务

1. 逐行检查链接 → 统一选择网盘保存位置 → 逐条提交。磁力链先查询文件信息，生成选中序号，再调用 add_task。
2. list_task 分页展示记录，query_task 补齐大小及运行中进度。任务完成后可从卡片返回网盘保存目录。
3. 删除运行中任务先发 cancel_task。选择同时删除网盘文件时，根据任务详情和 PCS meta 校验输出路径与文件 ID。缺少 ID 时结合大小及存储时间判断。
4. 可确认的目标通过 PCS delete 移入回收站，再调用 delete_task。无法确认产物时保留任务记录。取消、文件移除、记录删除是分步执行的请求。

### 29. 播放与进度恢复

1. 文件点击 → PlayerActivity 连接 PlaybackService → LOAD_MEDIA 传递账号、文件和起始位置。
2. 播放器读取原始文件，已知大小的普通媒体可异步定位下载地址并按范围预读。预读失败时尝试继续顺序读取。m3u8 使用清单播放。
3. 视频首帧就绪后加载同目录选集。音频进入同目录播放队列。定位、字幕、音轨、解码和画中画由设备与播放器能力决定。
4. 暂停、切换或停止时按设置保存位置，播完清除位置。音频收起后继续播放，用户可从首页或媒体通知重新打开。

## 四、源码索引

以下文件相对于 CloudNest 的 app/src/main/java/com/cloudnest/app。界面文字见 app/src/main/res/values/strings.xml，入口及权限见 app/src/main/AndroidManifest.xml，版本见 app/build.gradle.kts。

| 范围 | 文件 |
| --- | --- |
| 启动和账号 | MainActivity.kt、BaiduLoginActivity.kt、CloudModel.kt、CloudServices.kt、AppLanguage.kt、data/SessionStore.kt |
| 页面导航和设置 | ui/CloudNest.kt、ui/AppearanceSettings.kt、ui/PlaybackSettings.kt、ui/SettingsComponents.kt |
| 文件浏览和管理 | ui/Files.kt、ui/FileBrowserControls.kt、ui/FileSelection.kt、ui/FileCommands.kt、ui/FileInfo.kt、ui/BatchRenameSheet.kt、data/BatchRename.kt、data/DriveModels.kt |
| 网络请求和图片 | data/BaiduApi.kt、CloudNestApplication.kt、ui/DownloadLinks.kt |
| 分享及回收站 | ui/OpenShareScreen.kt、ui/BatchShareScreen.kt、ui/ShareFilesScreen.kt、ui/Shares.kt、ui/MyShares.kt、ui/Recycle.kt、data/IncomingShare.kt、data/ShareMetadata.kt、data/ShareRecord.kt、data/WebShare.kt |
| 离线下载 | ui/OfflineDownloads.kt、data/OfflineDownload.kt |
| 上传、下载和任务 | ui/LocalUploadPicker.kt、ui/VideoUploadPicker.kt、ui/TransferScreen.kt、ui/TransferLimitMenu.kt、transfer/Transfers.kt、transfer/TransferSlots.kt、transfer/WifiNetworks.kt、data/BaiduUpload.kt |
| 目录与续传 | transfer/FolderUpload.kt、transfer/FolderDownload.kt、transfer/DownloadDestination.kt、transfer/DownloadMedia.kt、transfer/DownloadPart.kt |
| 播放与通知 | player/PlayerActivity.kt、player/PlayerScreen.kt、player/PlayerControls.kt、player/PlaybackPanel.kt、player/MusicPlayer.kt、player/AudioPlayback.kt、player/PlaybackService.kt、player/PlaybackHttpClient.kt、player/PlaybackPreferences.kt、player/PlaybackLiveUpdate.kt、player/ContainerChapters.kt |
