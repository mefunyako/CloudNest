# CloudNest 0.1.34 APK 体积报表

实测签名 release APK 从 **53.52 MiB** 降到 **6.37 MiB**，共减少 **47.15 MiB（88.10%）**。三次测量使用相同的应用源码、依赖版本和 arm64-v8a 配置。项目改动集中在 release 构建配置与两条保留规则。

## 每步构建体积

| 构建 | APK 字节数 | APK（MiB） | 相对上一步减少 |
| --- | ---: | ---: | ---: |
| 原始 release | 56,116,039 | 53.52 | — |
| 第 1 步 · 仅 R8 | 7,061,956 | 6.73 | 46.78 MiB（87.42%） |
| 第 2 步 · R8 和资源裁剪 | 6,675,679 | 6.37 | 0.37 MiB（5.47%） |

| APK 组成（MiB） | 原始 | 第 1 步 | 第 2 步 |
| --- | ---: | ---: | ---: |
| DEX | 52.07 | 5.29 | 5.29 |
| `resources.arsc` | 1.09 | 1.09 | 0.76 |
| `res/` | 0.19 | 0.19 | 0.16 |
| 其他条目及封装开销 | 0.17 | 0.16 | 0.16 |

### 第 1 步 · 启用 R8

**53.52 → 6.73 MiB**。R8 裁剪未引用代码并优化 DEX。文件夹上传选择器用 Java 序列化保存两个类的实例状态，保留规则固定了类及其成员。Worker 名称和构造函数由 WorkManager 的依赖规则保留。

```diff
--- a/app/build.gradle.kts
+++ b/app/build.gradle.kts
@@ -51,6 +51,13 @@
         buildTypes.getByName("release").signingConfig = releaseSigning
     }
 
+    buildTypes {
+        release {
+            isMinifyEnabled = true
+            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
+        }
+    }
+
     buildFeatures {
         compose = true
         buildConfig = true
--- /dev/null
+++ b/app/proguard-rules.pro
@@ -0,0 +1,3 @@
+# The folder upload picker stores these Java-serializable values in saved instance state.
+-keep class com.cloudnest.app.ui.LocalDocument { *; }
+-keep class com.cloudnest.app.ui.CheckedDocument { *; }
```

### 第 2 步 · 启用资源裁剪

**6.73 → 6.37 MiB**。这一阶段主要减少资源表和 `res/`，两阶段的 DEX 内容一致。

```diff
--- a/app/build.gradle.kts
+++ b/app/build.gradle.kts
@@ -54,6 +54,7 @@
     buildTypes {
         release {
             isMinifyEnabled = true
+            isShrinkResources = true
             proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
         }
     }
```

## Top 20 依赖

用 APK Analyzer 的 `dex packages --defined-only` 统计已定义类的估算体积，以 Gradle release 依赖的 AAR/JAR 类清单归属 Maven 坐标，启用 R8 的构建通过 `mapping.txt` 还原类名。共享 DEX 结构、资源以及归属有歧义的类独立于依赖排名。内联的代码随承载类计算。`0.00` 表示该依赖在相应构建中归属到的独立类体积按 KiB 四舍五入后的值。

### 按原始体积排名

| 排名 | 已解析依赖 | 原始（KiB） | 第 1 步（KiB） | 第 2 步（KiB） |
| ---: | --- | ---: | ---: | ---: |
| 1 | `androidx.compose.material:material-icons-extended-android:1.7.8` | 10,921.90 | 0.00 | 0.00 |
| 2 | `androidx.compose.material3:material3-android:1.4.0` | 1,933.91 | 317.19 | 317.19 |
| 3 | `androidx.compose.foundation:foundation-android:1.9.4` | 1,448.17 | 426.51 | 426.51 |
| 4 | `com.google.guava:guava:33.3.1-android` | 1,164.79 | 60.65 | 60.65 |
| 5 | `androidx.compose.ui:ui-android:1.9.4` | 1,068.02 | 380.13 | 380.13 |
| 6 | `org.jetbrains.kotlin:kotlin-stdlib:2.2.21` | 933.52 | 101.32 | 101.32 |
| 7 | `androidx.media3:media3-exoplayer:1.8.0` | 815.57 | 348.78 | 348.78 |
| 8 | `androidx.compose.runtime:runtime-android:1.9.4` | 506.00 | 184.03 | 184.03 |
| 9 | `androidx.core:core:1.15.0` | 494.35 | 57.48 | 57.48 |
| 10 | `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.8.1` | 439.44 | 114.96 | 114.96 |
| 11 | `androidx.media3:media3-session:1.8.0` | 422.60 | 224.04 | 224.04 |
| 12 | `androidx.collection:collection-jvm:1.5.0` | 379.33 | 58.29 | 58.29 |
| 13 | `androidx.media3:media3-extractor:1.8.0` | 372.27 | 287.83 | 287.83 |
| 14 | `androidx.compose.ui:ui-text-android:1.9.4` | 331.47 | 97.41 | 97.41 |
| 15 | `androidx.media3:media3-common:1.8.0` | 324.90 | 126.61 | 126.61 |
| 16 | `com.squareup.okhttp3:okhttp:4.12.0` | 276.44 | 123.90 | 123.90 |
| 17 | `androidx.work:work-runtime:2.10.5` | 273.40 | 145.38 | 145.38 |
| 18 | `androidx.compose.ui:ui-graphics-android:1.9.4` | 268.37 | 69.29 | 69.29 |
| 19 | `androidx.compose.foundation:foundation-layout-android:1.9.4` | 212.82 | 78.84 | 78.84 |
| 20 | `androidx.recyclerview:recyclerview:1.3.0` | 206.23 | 89.51 | 89.51 |

### 按最终体积排名

| 排名 | 已解析依赖 | 第 2 步（KiB） |
| ---: | --- | ---: |
| 1 | `androidx.compose.foundation:foundation-android:1.9.4` | 426.51 |
| 2 | `androidx.compose.ui:ui-android:1.9.4` | 380.13 |
| 3 | `androidx.media3:media3-exoplayer:1.8.0` | 348.78 |
| 4 | `androidx.compose.material3:material3-android:1.4.0` | 317.19 |
| 5 | `androidx.media3:media3-extractor:1.8.0` | 287.83 |
| 6 | `androidx.media3:media3-session:1.8.0` | 224.04 |
| 7 | `androidx.compose.runtime:runtime-android:1.9.4` | 184.03 |
| 8 | `androidx.work:work-runtime:2.10.5` | 145.38 |
| 9 | `androidx.media3:media3-common:1.8.0` | 126.61 |
| 10 | `com.squareup.okhttp3:okhttp:4.12.0` | 123.90 |
| 11 | `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.8.1` | 114.96 |
| 12 | `org.jetbrains.kotlin:kotlin-stdlib:2.2.21` | 101.32 |
| 13 | `androidx.compose.ui:ui-text-android:1.9.4` | 97.41 |
| 14 | `androidx.recyclerview:recyclerview:1.3.0` | 89.51 |
| 15 | `androidx.compose.foundation:foundation-layout-android:1.9.4` | 78.84 |
| 16 | `androidx.compose.ui:ui-graphics-android:1.9.4` | 69.29 |
| 17 | `com.google.guava:guava:33.3.1-android` | 60.65 |
| 18 | `androidx.collection:collection-jvm:1.5.0` | 58.29 |
| 19 | `androidx.core:core:1.15.0` | 57.48 |
| 20 | `androidx.media3:media3-exoplayer-hls:1.8.0` | 57.38 |

## Top 10 chunk

按 APK 内 ZIP 条目的存储字节数排序。表中数值为每个条目的实际大小，签名、对齐填充和 ZIP 目录计入上方的封装开销。

### 原始 release

| 排名 | APK ZIP 条目 | 存储大小（KiB） |
| ---: | --- | ---: |
| 1 | `classes.dex` | 29,279.41 |
| 2 | `classes2.dex` | 11,925.09 |
| 3 | `classes3.dex` | 10,283.46 |
| 4 | `classes4.dex` | 1,832.17 |
| 5 | `resources.arsc` | 1,113.03 |
| 6 | `okhttp3/internal/publicsuffix/publicsuffixes.gz` | 40.42 |
| 7 | `res/zq.png` | 29.68 |
| 8 | `assets/dexopt/baseline.prof` | 10.86 |
| 9 | `lib/arm64-v8a/libandroidx.graphics.path.so` | 9.86 |
| 10 | `res/Dn.png` | 6.84 |

### 第 1 步 · 仅 R8

| 排名 | APK ZIP 条目 | 存储大小（KiB） |
| ---: | --- | ---: |
| 1 | `classes.dex` | 5,420.91 |
| 2 | `resources.arsc` | 1,113.03 |
| 3 | `okhttp3/internal/publicsuffix/publicsuffixes.gz` | 40.44 |
| 4 | `res/zq.png` | 29.68 |
| 5 | `lib/arm64-v8a/libandroidx.graphics.path.so` | 9.86 |
| 6 | `res/Dn.png` | 6.84 |
| 7 | `assets/dexopt/baseline.prof` | 6.13 |
| 8 | `kotlin/kotlin.kotlin_builtins` | 5.22 |
| 9 | `res/WB.png` | 4.67 |
| 10 | `AndroidManifest.xml` | 3.96 |

### 第 2 步 · R8 和资源裁剪

| 排名 | APK ZIP 条目 | 存储大小（KiB） |
| ---: | --- | ---: |
| 1 | `classes.dex` | 5,420.91 |
| 2 | `resources.arsc` | 775.68 |
| 3 | `okhttp3/internal/publicsuffix/publicsuffixes.gz` | 40.44 |
| 4 | `res/zq.png` | 29.68 |
| 5 | `lib/arm64-v8a/libandroidx.graphics.path.so` | 9.86 |
| 6 | `res/Dn.png` | 6.84 |
| 7 | `assets/dexopt/baseline.prof` | 6.13 |
| 8 | `kotlin/kotlin.kotlin_builtins` | 5.22 |
| 9 | `AndroidManifest.xml` | 3.96 |
| 10 | `META-INF/androidx/annotation/annotation/LICENSE.txt` | 3.48 |

## 验证

- `:app:assembleRelease` 和 release vital lint 通过。 `:app:testReleaseUnitTest` 共通过 101 项测试。
- 原包与最终包均通过 APK 签名和 ZIP 对齐校验。签名证书 SHA-256、包名 `com.cloudnest.app`、版本名 `0.1.34` 和版本号 `36` 一致。
- 最终 DEX 保留了应用入口、登录和播放器 Activity、播放服务、传输 Worker，以及文件夹上传选择器的两个序列化类。当前环境无 ADB 设备，真机覆盖安装和功能验证待完成。
- 最终 APK 位于 `app/build/outputs/apk/release/CloudNest-0.1.34-release.apk`。
- 原始 APK SHA-256 为 `772ea01a32248b0e8fa422f824282dba17458b47560ce89477e2f1b3747f306e`。
- 第 1 步 APK SHA-256 为 `0e48201d88ef2ffb0c4953bc881686f5299b8b94289d715681137e8e3bf7aae3`。
- 第 2 步 APK SHA-256 为 `c62b8ea9e45089693415f4e482632cb03d08520da6cae5bfc36edfaa9428d091`。
