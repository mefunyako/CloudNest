# 云栖

面向安卓手机和平板的自用百度网盘客户端。项目使用 Kotlin、Jetpack Compose、Miuix 和 Media3，最低支持 Android 10，当前 APK 面向 arm64-v8a 设备。

## 登录

1. 首页登录默认使用「账号密码」。在云栖内打开百度登录页，输入账号密码并完成百度要求的验证。
2. 也可选择「Cookie」登录。Cookie 需包含 `BDUSS`，部分网页操作还需要 `STOKEN`。账号会话由 Android Keystore 加密后保存在设备上。

账号密码和 Cookie 登录均使用同一账号的 Cookie 访问网盘网页和 PCS 接口。旧版授权账号如曾绑定同账号 Cookie，会继续使用该 Cookie 登录状态；其他旧版授权账号需重新登录。

## 分享与链接

- 在文件菜单中创建分享。云栖会校验链接附带的提取码，也可以手动填写四位提取码。文件目录加载成功后会收起提取码输入框。选中文件或文件夹后可直接选择目标目录并转存。
- 分享短码可直接校验提取码并读取文件列表。转存使用同一账号的网盘会话和百度签发的分享会话，网盘 Cookie 可能还需包含 `STOKEN`。
- 可将链接通过系统分享发送给云栖，或使用「首页 → 更多选项 → 打开分享」粘贴链接。「设置 → 我的分享」会显示云栖的分享记录，并通过网盘 Cookie 同步百度的分享列表。
- 选中一个或多个文件后，使用底部菜单的「下载链接」复制单个链接或批量复制。云栖通过 PCS 获取下载地址。弹层中也可复制下载器所需的 User-Agent。

## 使用

- 首页支持创建文件夹、排序、切换列表与网格、搜索、管理搜索历史，以及长按多选。点击音视频打开播放器，点击图片可预览。
- 从首页右上角三点菜单打开「离线下载」，再点右下角加号添加 HTTP、HTTPS、FTP、磁力或 eD2k 链接。每行可输入一个链接，同批任务保存到选定的网盘目录。左右滑动可切换正在下载、下载失败和已完成，可打开网盘保存位置、复制任务的源链接或删除记录。删除记录时可勾选将对应网盘文件移到回收站。
- 设置页的会员信息显示实际成长等级，例如 `SVIP8`。百度暂未返回等级时显示 `SVIP` 或 `VIP`。
- 播放器优先使用设备硬件解码。按住画面临时倍速，按住后左右移动调整倍率，松手恢复。左侧上下滑调亮度，右侧上下滑调音量。播放菜单可切换后台播放、仅音频、屏幕方向并查看媒体信息。Android 多窗口布局的方向由系统控制。
- 在首页「＋」中可选择上传文件、文件夹、照片或视频。传输页分别管理上传和下载，每类可设置 1–3 个同时任务，支持单个暂停和全部暂停。下载暂停后保留已确认的连续数据，百度确认文件版本和下载范围后继续接收剩余字节。上传继续时重新开始。传输记录按当地日期分组，可单选或多选删除。默认保留本地文件。下载保存到 `Download/云栖`。
- 上传使用 BaiduPCS-Go 兼容接口，先检测秒传，未命中时上传分片并校验 MD5。大文件最多使用三路分片上传，网络故障时可重试当前分片。
- 下载按文件大小使用最多 8 路并发，空闲连接会继续领取分片。分片重试后仍失败或服务端无法确认分片范围及文件版本时，云栖会回退到顺序下载。下载文件夹会并行扫描子目录，下载数据按偏移写入目标文件，校验完成后在下载目录显示。
- 播放音频时，收起播放器或离开应用后，云栖会在 Android 16 及以上请求实时播放通知。状态栏胶囊由系统显示，需要允许云栖的通知和实时更新。
- 在「设置 → 传输网络设置」可为新建、重试和继续的任务选择允许移动数据或仅 Wi-Fi。「外观主题」支持自动、浅色和深色，自动模式跟随系统。

## 构建

使用 JDK 21、Android SDK Platform 37.2 和 Build Tools 37.0.0。

应用目前以 Android 16（API 36）为运行目标，以便播放器在大屏设备上继续请求横竖屏切换。Android 17 会忽略面向 API 37 的应用在大屏上的方向限制。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

调试 APK 位于 `app/build/outputs/apk/debug/CloudNest-<版本名>-debug.apk`。

正式版使用 R8 和资源裁剪，签名配置位于项目根目录的 `cloudnest.release.properties`，包含 `storeFile`、`storePassword`、`keyAlias` 和 `keyPassword`。使用同一签名构建后续版本，运行 `./gradlew :app:assembleRelease` 生成 `app/build/outputs/apk/release/CloudNest-<版本名>-release.apk`。

## 自检

构建后按[手机和平板人工自检流程](MANUAL_CHECK.md)验证覆盖安装、异常重试和账号隔离。优先回归部分适合每次发版，完整流程还覆盖分享转存、离线任务、回收站和播放器设置。

### 维护入口

下列文件位于 `app/src/main/java/com/cloudnest/app/`。

| 功能 | 入口和职责 |
| --- | --- |
| 首页 | `ui/Files.kt` 处理导航、搜索和操作，`ui/FileListing.kt` 渲染列表、网格、面包屑和预览，`ui/HomeActions.kt` 管理上传选择器与授权。 |
| 分页 | `ui/Pages.kt` 用于文件、分享、目标目录和回收站。普通列表按路径去重，回收站按文件 ID 去重。目标目录允许跳过只含文件的页。 |
| 传输 | `transfer/Transfers.kt` 负责队列和状态观察，`transfer/TransferWorker.kt` 执行任务并更新通知，`ui/TransferScreen.kt` 管理筛选及操作。 |

## 致谢

本项目参考并受到了以下优秀项目的启发：

- [qjfoidnh/BaiduPCS-Go](https://github.com/qjfoidnh/BaiduPCS-Go) - 百度网盘命令行客户端，提供分享链接/秒传链接转存功能
- [komorebiCarry/BaiduPCS-Rust](https://github.com/komorebiCarry/BaiduPCS-Rust) - 基于 Rust + Vue 3 的百度网盘客户端
- [lhly/cloud-drive-renamer](https://github.com/lhly/cloud-drive-renamer) - 覆盖多家主流网盘的文件批量重命名工具

感谢这些项目的开源贡献，为本项目的开发提供了重要参考。
