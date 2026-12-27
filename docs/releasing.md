# 构建与发布 APK

源码通过 Git 提交，APK 通过 GitHub Release 分发。所有发布说明使用简体中文；私有签名、凭证、用户书籍、原始设备数据及本机缓存不上传。

## 版本和签名

1. 按发布目标修改 `phone/app/build.gradle.kts`（标准版）或 `app/build.gradle.kts`（墨水屏版）的 `versionName`，并递增 `versionCode`。
2. 维护者使用固定发布签名；本机保存在 Git 忽略的 `work/signing/personal-reader.keystore`。不要重新生成密钥来替换发布签名。
3. 通过环境变量向 Gradle 提供签名，不写入代码、项目属性或命令行明文口令：

```powershell
$env:READER_KEYSTORE = '<固定签名文件绝对路径>'
$env:READER_KEY_ALIAS = '<签名别名>'
$env:READER_STORE_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host '密钥库口令' -AsSecureString)).Password
$env:READER_KEY_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host '签名密钥口令' -AsSecureString)).Password
.\phone\gradlew.bat -p phone :app:assembleRelease :app:testDebugUnitTest :app:lintRelease :app:assembleDebug :app:assembleDebugAndroidTest
```

上述命令仅构建和验证标准版。工具链见[开发说明](development.md)。缺少签名配置时正式包无法签发。首次自行分发者须创建并备份自己的固定密钥，自行签名的安装包不能覆盖维护者签名版本。

单独构建墨水屏版时使用根工程和 `.\tools\build.ps1 -Release -WithAndroidTests`。根工程 `-Phone` 仅用于旧标准版。

## 核验与交付

- 按本次发布目标检查墨水屏 `app/build/outputs/apk/release/app-release.apk` 或手机 `phone/app/build/outputs/apk/release/app-release.apk` 的包名、版本、minSdk、ARM64 架构和非 debuggable 标记。
- 从 GitHub Release 取得上一个正式 APK，用 `aapt dump badging` 比较两个安装包的实际 `versionCode`。新包的构建号必须大于上一个正式 APK 的构建号。
- 用 Android SDK 的 `apksigner verify --verbose --print-certs` 验证签名，证书指纹应与既有发布一致。
- 在测试模拟器验证待发布版本的源码。ARM64 Release 包应在 ARM64 设备实测；x86 模拟器测试不能替代该验证。
- 按下表命名已验证的正式 APK，与 `SHA256SUMS.txt` 放在 `outputs/<versionName>/`。本地测试用的 `compact/` 子目录不能上传。清理构建目录前，将各工程的 `app/build/outputs/mapping/release/mapping.txt` 分别保存在本机验证目录的 `phoneRelease/` 或 `release/` 中。
- 将实际测试数量、失败／跳过项目、环境及未测范围写入根目录 `VALIDATION.md`，发布摘要写入 `docs/releases/v<versionName>.md`。不引用未经测量的性能、内存或耗电比例。

## GitHub 发布

同一次发布共用一个提交、标签、GitHub Release 和 `SHA256SUMS.txt`。确认暂存区没有密钥、凭证、缓存、用户电子书和 APK。确认发布后，将 `main` 推送至远端，在同一提交创建并推送 `v<versionName>` 标签。Release 使用中文标题与正文。

先创建草稿，检查标签提交与构建源码一致，核对附件后发布正式版本。验证发布后返回的附件校验值；需要时再下载附件复算。GitHub 自带 Source code ZIP/TAR 来自对应标签，不额外上传包含本机目录的源码压缩包。

## 安装包命名与应用内更新

| 版本 | 应用标识 | 正式 APK 文件名 | GitHub 附件显示名称 |
| --- | --- | --- | --- |
| 标准版 | `top.steeefanie.leafreader.phone` | `personal-reader-<versionName>-phone-arm64.apk` | `图书 <versionName> · 标准版 · ARM64` |
| 墨水屏版 | `top.steeefanie.leafreader` | `personal-reader-<versionName>-arm64.apk` | `图书 <versionName> · 墨水屏版 · ARM64` |

每次仅上传本次更新的 APK 和一份 `SHA256SUMS.txt`。文件名中的 `<versionName>` 使用三段数字，与发布标签 `v<versionName>` 和包内版本一致。校验文件写两行，每行依次为小写 SHA-256、两个空格和实际 APK 文件名，使用 UTF-8 无 BOM 编码。显示名称只用于 GitHub 下载页。

1.0.1 至 1.0.3 的更新器只识别 `personal-reader-<versionName>-arm64.apk`，并用它拼接下载地址。墨水屏版保留该名称，让旧用户可以跨版本直接升级。新版优先匹配上表中本版的文件名。下载后校验 SHA-256、应用标识、版本和签名，再由 Android 系统确认覆盖安装。

### 仅发布标准版 1.1.1

`SHA256SUMS.txt` 的首行是本次手机 APK 的校验值。第二行引用已发布的 `personal-reader-1.1.0-arm64.apk` 及其原校验值。必须核对该文件仍可从 `v1.1.0` 标签下载。旧客户端按文件名选版，再按解析出的版本拼接下载地址。只下载了一个 APK 时，校验该文件对应的一行即可。

```powershell
gh release upload v1.1.1 --repo Steeefanie/personal-reader `
  'outputs/1.1.1/personal-reader-1.1.1-phone-arm64.apk#图书 1.1.1 · 标准版 · ARM64' `
  'outputs/1.1.1/SHA256SUMS.txt'
```

发布前核对草稿中 APK 的文件名、显示名称和两项附件的校验值。发布后检查最新正式 Release 的校验文件和下载地址，确认标准版识别为 1.1.1，墨水屏版识别为 1.1.0。
