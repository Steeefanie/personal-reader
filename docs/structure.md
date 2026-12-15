# 项目目录与模块边界

工程只维护一个 `app` 模块。标准版和墨水屏版从同一份源码构建，共用 `versionName` 和 `versionCode`。不同的应用标识让两版可以同时安装，各自保存本地数据。

## 版本与目录

| 版本 | 应用标识 | 调试 / 精简测试 / 正式构建类型 |
| --- | --- | --- |
| 标准版 | `top.steeefanie.leafreader.phone` | `phone` / `phoneCompact` / `phoneRelease` |
| 墨水屏版 | `top.steeefanie.leafreader` | `debug` / `paperCompact` / `release` |

- `app/src/main/` 包含两版共用的阅读、同步和存储代码，以及默认清单与墨水屏资源。标准版的界面代码也在此目录中，由 `BuildConfig.PHONE_EDITION` 选择。两版修改阅读行为时共用同一份实现。
- `app/src/phone/` 为标准版提供清单、图标、主题和许可文件。标准版的测试与正式构建均复用这些资源。
- `app/src/preview/` 和 `app/src/paperPreview/` 提供独立的模拟器预览入口。预览接收器和样书生成器仅随预览包编译，使用方法见[界面调试](preview.md)。
- `app/src/test/` 和 `app/src/androidTest/` 分别提供 JVM 与 Android 仪器测试。

## 应用代码

两版共用 Kotlin 命名空间 `top.steeefanie.leafreader`。应用标识由构建类型决定。

| 路径（`app/src/main/java/top/steeefanie/leafreader/` 下） | 职能 |
| --- | --- |
| `library/` | 文件导入、书库视图、元数据与封面缓存 |
| `reader/` | 阅读页、Publication 打开、搜索、书签、跳转与翻页 |
| `reader/epub/` | XHTML 内容解析、原生分页布局、Canvas 绘制与文字选择 |
| `reader/fonts/` | 可读系统字体发现、名称索引、字体元数据和预览 |
| `storage/` | Room、DataStore、JSON 交换与校验 |
| `drive/` | 可选 HTTP 客户端、授权凭证、上传下载、同步与删除 |
| `ui/` | 共用控件、底栏图标、面板及设置页 |

`io/nayuki/qrcodegen/` 为保留原许可头的二维码第三方源码。`assets/font-index.json` 仅含名称信息；`res/` 为应用原生资源。测试 EPUB/PDF 均为自建材料，不含用户出版物。

EPUB 继续使用 Readium 解析与 Locator 数据模型，正文显示采用原生 Canvas；PDF 使用 Readium 的 PDFium 适配器。云盘只依赖接口契约，不能引用相邻服务端目录、配置或私有数据库。

## 本机内容

- `work/toolchain/`：本机 JDK 与 Gradle；`work/android-sdk/`、`work/android-user/`：SDK 和模拟器。
- `work/gradle-home/`：依赖与 Wrapper 缓存，便于离线构建。
- `work/signing/personal-reader.keystore`：维护者本机固定签名，严格排除 Git 和 Release。
- `work/validation/v<版本>/` 按版本保留本机验证记录和 R8 映射。公开摘要见 [VALIDATION.md](../VALIDATION.md)。
- `outputs/<版本>/` 按版本保存两版正式 APK 和同一份校验文件。精简测试包单独放在 `outputs/<版本>/compact/`，不作为 Release 附件。
- `app/build/`、`build/reports/`、`.gradle/`、`.kotlin/` 为可再生成的构建产物。保留 `build/debug.keystore` 以维持本机开发签名。

## 清理规则

```powershell
.\tools\clean.ps1 -Build              # 预览构建缓存目标
.\tools\clean.ps1 -History            # 预览旧交付与临时资料
.\tools\clean.ps1 -Build -History -Apply
```

脚本逐个校验绝对路径处于本项目内，拒绝链接目录。`-Build` 保留本机签名，`-History` 保留按版本归档的验证和交付目录。清理前先结束相关构建和日志写入，预览并核对目标后再执行。
