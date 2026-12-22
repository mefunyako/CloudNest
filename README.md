# 云栖

面向安卓手机和平板的自用百度网盘客户端。项目使用 Kotlin、Jetpack Compose 和 Media3，面向 Android 16（API 36）构建，最低 Android 10。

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
- 上传在首页「＋」中选择系统文件。传输页分别管理上传和下载，每类可设置 1–3 个同时任务，支持单个暂停和全部暂停。下载暂停后保留已确认的连续数据，百度确认文件版本和下载范围后继续接收剩余字节。上传继续时重新开始。已完成记录按当地日期分组，可以按条清除或全部清空。下载保存到 `Download/云栖`。
- 上传使用 BaiduPCS-Go 兼容接口，先检测秒传，未命中时上传分片并校验 MD5。大文件最多使用三路分片上传，网络故障时可重试当前分片。
- 下载按文件大小使用最多 8 路并发，空闲连接会继续领取分片。分片重试后仍失败或服务端无法确认分片范围及文件版本时，云栖会回退到顺序下载。下载文件夹会并行扫描子目录，下载数据按偏移写入目标文件，校验完成后在下载目录显示。
- 播放音频时，收起播放器或离开应用后，云栖会在 Android 16 及以上请求实时播放通知。状态栏胶囊由系统显示，需要允许云栖的通知和实时更新。
- 在「设置 → 传输网络设置」可为新建、重试和继续的任务选择允许移动数据或仅 Wi-Fi。「外观主题」支持自动、浅色和深色，自动模式跟随系统。

## 构建

使用 JDK 17、Android SDK Platform 36 和 Build Tools 36.0.0。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

调试 APK 位于 `app/build/outputs/apk/debug/CloudNest-<版本名>-debug.apk`。

正式版使用 R8 和资源裁剪，签名配置位于项目根目录的 `cloudnest.release.properties`，包含 `storeFile`、`storePassword`、`keyAlias` 和 `keyPassword`。使用同一签名构建后续版本，运行 `./gradlew :app:assembleRelease` 生成 `app/build/outputs/apk/release/CloudNest-<版本名>-release.apk`。

## 接口来源

- 百度网盘 Cookie 接口兼容参考。 [BaiduPCS-Go](https://github.com/qjfoidnh/BaiduPCS-Go) · [BaiduPCS-Rust](https://github.com/komorebiCarry/BaiduPCS-Rust) · [AList 百度分享驱动](https://github.com/AlistGo/alist/tree/main/drivers/baidu_share)
