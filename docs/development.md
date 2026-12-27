# 开发与验证

## 提交约定

本仓库的 Git 提交标题与正文使用简体中文。类型和范围沿用小写英文，保留必要的代码标识符、版本号和产品名。例如 `fix(phone): 从搜索返回书库时恢复滚动位置`。

## 标准版 1.1.1

使用 JDK 21、Gradle 9.6.0、Android Gradle Plugin 9.4.1、Kotlin Compose 插件 2.4.21、Android SDK 37.1 和 Build Tools 37.0.0。最低 API 31，目标 API 35。`ANDROID_HOME` 指向包含对应平台的 SDK。请保留仓库根目录的 `app/`，供标准版复用核心代码、字体索引和测试夹具。

在仓库根目录执行以下命令。macOS 和 Linux 可将 `.\phone\gradlew.bat` 换成 `./phone/gradlew`。

```powershell
.\phone\gradlew.bat -p phone :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintRelease
```

调试包使用独立应用标识 `top.steeefanie.leafreader.phone.testing`。以下命令仅用于空白测试模拟器，替换设备序列号后执行。

```powershell
adb -s emulator-5554 install -r -t phone/app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r -t phone/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w top.steeefanie.leafreader.phone.testing.test/androidx.test.runner.AndroidJUnitRunner
```

正式 APK 使用独立的 `release` 类型，签名与校验见[发布说明](releasing.md)。

## 根工程环境（墨水屏版及旧标准版）

JDK 17、Gradle 8.14.3（Wrapper 已包含）、Android Gradle Plugin 8.10.1、Kotlin 2.1.21、Android SDK 35 与 Build Tools 35.0.0。最低运行版本 Android 7.0 / API 24。依赖由 Google Maven、Maven Central 和 JitPack 获取，版本固定在 Gradle 文件中。

## 根工程调试构建

```powershell
$env:JAVA_HOME = '<JDK 17 目录>'
$env:ANDROID_HOME = '<Android SDK 目录>'
.\tools\build.ps1
# 本机依赖已齐全时才使用 -Offline。
.\tools\build.ps1 -Offline -WithAndroidTests
```

默认构建调试 APK、运行 JVM 测试和 Lint；`-WithAndroidTests` 另外编译仪器测试包，不自动连接设备。首次开发构建会生成标准开发测试签名；维护者本机有固定签名时复用同一签名。首次独立克隆不能覆盖其他签名安装的应用。

调试 APK 位于 `app/build/outputs/apk/debug/`；仪器测试包位于 `app/build/outputs/apk/androidTest/debug/`。发布签名需按 [releasing.md](releasing.md) 单独配置。

## 根工程 ARM64 精简测试包

在 ARM64 真机上测试时可以单独构建精简包。它沿用对应版本的应用 ID 和本机开发签名。覆盖安装前须确认签名一致。保留通用调试包用于其他架构和调试，网页调参仍使用独立预览包。

| 版本 | Windows 构建命令 | APK（相对于 `app/build/outputs/apk/`） |
| --- | --- | --- |
| 标准版 1.1.0 | `.\tools\build.ps1 -Compact -Phone` | `phoneCompact/app-phoneCompact.apk` |
| 墨水屏版 | `.\tools\build.ps1 -Compact` | `paperCompact/app-paperCompact.apk` |

macOS 和 Linux 可运行 `./gradlew -PreaderCompact=true :app:assemblePhoneCompact :app:assemblePaperCompact`。两种精简测试包和对应的发布包均使用 ARM64 过滤、R8、资源裁剪和原生库压缩。系统安装时会解压这些库，因此下载体积与安装占用的变化不同。仅排除读取代码已由 R8 裁掉的五张查找表，`compact-rules.pro` 在读取类仍被使用时让构建失败。更新依赖后需重新测试 EPUB、PDF 渲染和搜索。

精简包关闭调试标记，构建命令不会自动安装或发布。精简包与相应正式包共用应用标识和构建号。即使签名相同，已安装同一版本精简包的设备也不会通过检查更新收到相同版本的正式包。建议在独立测试设备或模拟器上验证。正式发布仍按 [发布流程](releasing.md) 操作。

在发布前一次检查两版，可用以下命令在项目根目录构建两份精简包并运行各自的单元测试和 Lint。Windows 使用 `.\gradlew.bat` 替换 `./gradlew`。

```sh
./gradlew -PreaderCompact=true :app:assemblePhoneCompact :app:assemblePaperCompact :app:testPhoneCompactUnitTest :app:testPaperCompactUnitTest :app:lintPhoneCompact :app:lintPaperCompact
```

## 模拟器测试

先启动测试模拟器，再明确指定序列号，避免在非测试设备上运行：

```powershell
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w top.steeefanie.leafreader.test/androidx.test.runner.AndroidJUnitRunner
```

仪器测试会在目标模拟器内导入自建书籍、打开页面、修改测试设置并清理夹具。JVM 测试覆盖进度交换、接口校验、三方合并、续传、字体元数据和 EPUB 内容解析；Android 回归覆盖实际阅读、文字选择、恢复、界面、数据库持久化及模拟云盘。需要用户书籍的可选测试默认跳过，书籍不会打包进仓库。

## 数据存储

本地书库、阅读记录、云端状态、删除标记及逐书仅本地设置保存在 Room 数据库中。数据库版本为 5，与正式发布的 1.0.0 一致。进度交换 JSON 为 schemaVersion 1。设备凭证由 Android Keystore 加密保存。

## 原生 EPUB 的边界

正文通过 `EpubChapterParser` 提取内容，`EpubTypesetter` 分页，`NativeEpubView` 绘制，`NativeEpubNavigatorFragment` 提供兼容的内容定位和翻页接口。常用结构受支持，完整 CSS、复杂文字塑形及出版者版式不等同于浏览器渲染。

静止渲染采样只能说明该短时窗口的帧变化，不能推导真实墨水屏耗电或续航；实际设备刷新与休眠需单独验收。
