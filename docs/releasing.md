# 构建与发布 APK

源码通过 Git 提交，APK 通过 GitHub Release 分发。所有发布说明使用简体中文；私有签名、凭证、用户书籍、原始设备数据及本机缓存不上传。

## 版本和签名

1. 修改 `app/build.gradle.kts` 的 `versionName`，并递增 `versionCode`。
2. 维护者使用固定发布签名；本机保存在 Git 忽略的 `work/signing/personal-reader.keystore`。不要重新生成密钥来替换发布签名。
3. 通过环境变量向 Gradle 提供签名，不写入代码、项目属性或命令行明文口令：

```powershell
$env:READER_KEYSTORE = '<固定签名文件绝对路径>'
$env:READER_KEY_ALIAS = '<签名别名>'
$env:READER_STORE_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host '密钥库口令' -AsSecureString)).Password
$env:READER_KEY_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host '签名密钥口令' -AsSecureString)).Password
.\tools\build.ps1 -Release -WithAndroidTests
```

构建脚本缺少签名配置时会停止，执行 Release 构建、JVM 测试和 Release Lint。依赖已缓存时可加 `-Offline`。首次自行分发者须创建并备份自己的固定密钥；自行签名的 APK 不能覆盖维护者签名版本。

使用 `-Release` 构建墨水屏版，再使用 `.\tools\build.ps1 -Release -Phone` 构建标准版。命令都需要配置正式签名。两版的 [Compact 本地测试包](development.md) 复用同一套代码裁剪、资源和压缩规则，使用开发签名，仅供本地测试。

## 核验与交付

- 检查墨水屏 `app/build/outputs/apk/release/app-release.apk` 和手机 `app/build/outputs/apk/phoneRelease/app-phoneRelease.apk` 的包名、版本、minSdk、ARM64 架构和非 debuggable 标记。
- 从 GitHub Release 取得上一个正式 APK，用 `aapt dump badging` 比较两个安装包的实际 `versionCode`。新包的构建号必须大于上一个正式 APK 的构建号。
- 用 Android SDK 的 `apksigner verify --verbose --print-certs` 验证签名，证书指纹应与既有发布一致。
- 在测试模拟器验证待发布版本的源码。ARM64 Release 包应在 ARM64 设备实测；x86 模拟器测试不能替代该验证。
- 按下表命名已验证的正式 APK，与 `SHA256SUMS.txt` 放在 `outputs/<versionName>/`。本地测试用的 `compact/` 子目录不能上传。清理构建目录前，将 `app/build/outputs/mapping/` 下的 `release/mapping.txt` 和 `phoneRelease/mapping.txt` 分别按构建类型保存在本机验证目录。
- 将实际测试数量、失败／跳过项目、环境及未测范围写入根目录 `VALIDATION.md`，发布摘要写入 `docs/releases/v<versionName>.md`。不引用未经测量的性能、内存或耗电比例。

## GitHub 发布

两版共用同一个提交、标签、GitHub Release 和 `SHA256SUMS.txt`。确认暂存区没有密钥、凭证、缓存、用户电子书和 APK。确认发布后，将 `main` 推送至远端，在同一提交创建并推送 `v<versionName>` 标签。Release 使用中文标题与正文。

先创建草稿，检查标签提交与构建源码一致，核对附件后发布正式版本。验证发布后返回的附件校验值；需要时再下载附件复算。GitHub 自带 Source code ZIP/TAR 来自对应标签，不额外上传包含本机目录的源码压缩包。

## 安装包命名与应用内更新

| 版本 | 应用标识 | 正式 APK 文件名 | GitHub 附件显示名称 |
| --- | --- | --- | --- |
| 标准版 | `top.steeefanie.leafreader.phone` | `personal-reader-<versionName>-phone-arm64.apk` | `图书 <versionName> · 标准版 · ARM64` |
| 墨水屏版 | `top.steeefanie.leafreader` | `personal-reader-<versionName>-arm64.apk` | `图书 <versionName> · 墨水屏版 · ARM64` |

每次只上传两个 APK 和一份 `SHA256SUMS.txt`。文件名中的 `<versionName>` 使用三段数字，与发布标签 `v<versionName>` 和包内版本一致。校验文件写两行，每行依次为小写 SHA-256、两个空格和实际 APK 文件名，使用 UTF-8 无 BOM 编码。显示名称只用于 GitHub 下载页。

1.0.1 至 1.0.3 的更新器只识别 `personal-reader-<versionName>-arm64.apk`，并用它拼接下载地址。墨水屏版保留该名称，让旧用户可以跨版本直接升级。新版优先匹配上表中本版的文件名。下载后校验 SHA-256、应用标识、版本和签名，再由 Android 系统确认覆盖安装。

### 为 1.1.0 草稿添加附件

取得发布授权并创建对应的 Release 草稿后，从仓库根目录执行。使用 [GitHub CLI 的附件标签](https://cli.github.com/manual/gh_release_upload) 设置显示名称，`#` 及其后面的文字不属于文件名。

```powershell
gh release upload v1.1.0 --repo Steeefanie/personal-reader `
  'outputs/1.1.0/personal-reader-1.1.0-phone-arm64.apk#图书 1.1.0 · 标准版 · ARM64' `
  'outputs/1.1.0/personal-reader-1.1.0-arm64.apk#图书 1.1.0 · 墨水屏版 · ARM64' `
  'outputs/1.1.0/SHA256SUMS.txt'
```

发布前核对草稿中两个 APK 的名称、显示标签和校验值。发布后检查最新正式 Release 的 `SHA256SUMS.txt` 和两个 APK 的文件名下载地址，并验证旧客户端选中墨水屏版。
