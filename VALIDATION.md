# 图书 1.0.3 验证记录

验证日期为 2026-12-09。版本 1.0.3，`versionCode` 为 17，包名为 `top.steeefanie.leafreader`，最低 Android 7.0（API 24），目标 API 35。

## 验证结果

| 检查 | 结果 |
| --- | --- |
| Release、Debug、AndroidTest 构建 | 通过 |
| JVM 单元测试 | 61 项通过，0 失败 |
| Android 回归 | 58 项通过，1 项可选外部 EPUB 测试跳过，0 失败 |
| Release Lint | 0 错误、59 警告、1 提示 |
| 调试包覆盖安装 | 1.0.2 覆盖到 1.0.3，安装前后 `reader.db` 的 SHA-256 一致 |
| 正式 APK | ARM64、非调试构建、APK v2 签名验证通过，签名证书与 GitHub Release 上的 1.0.2 一致，构建号由 16 递增至 17 |

Android 回归使用 Android 11（API 30）x86_64 模拟器，安装同版本调试包。回归覆盖历史删除标记下的下载、并发删除时的缓存复用保护，以及旧删除响应丢失后重试和恢复后再次删除。

在递增版本号前，同一套云盘业务代码已通过本机 HTTPS 与实际运行的 `private-drive` 对接。测试使用专用模拟器和隔离数据库，从书库界面执行旧删除重试和新文件删除。服务端记录显示旧请求复用原文件 ID 和幂等键，新请求使用新文件 ID 和幂等键。另一个测试设备在保留历史删除标记的情况下可下载恢复的书籍，旧进度未回传。

## 发布包

- `personal-reader-1.0.3-arm64.apk` 通过 GitHub Release 分发。[SHA256SUMS.txt](https://github.com/Steeefanie/personal-reader/releases/download/v1.0.3/SHA256SUMS.txt)
- 签名证书 SHA-256 为 `3e540b07f5659b983cd8ef5a3f4a3c06cefd93df527970e3b9cb17a534671cb4`。

ARM64 正式包覆盖安装、实体墨水屏设备和线上云盘部署尚未联调验证。
