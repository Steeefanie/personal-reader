# 文档索引

**标准版 1.1.1** 面向 Android 12 及以上的 ARM64 手机。Android 7–11 手机和墨水屏设备继续使用 1.1.0。两版共用核心代码，分别构建。

## 按任务查找

- **第一次构建**　先看[两套工程的边界](structure.md)，再按[开发说明](development.md)选择对应的 Gradle 任务。
- **排查云端同步**　先对照[接口约定](drive-contract-v1.md)，再检查[书库同步](cloud-library-sync.md)和[图书删除](cloud-book-deletion.md)。
- **准备升级**　先看[发布流程](releasing.md)，再按版本查[验证记录](../VALIDATION.md)。旧版本的结果只适用于对应构建。

## 完整索引

| 文档 | 内容 |
| --- | --- |
| [项目结构](structure.md) | 目录职能、模块边界、本机缓存与交付文件 |
| [开发说明](development.md) | 环境、构建、测试与数据存储 |
| [双版本界面预览](preview.md) | 模拟器、网页调参和局域网观看 |
| [发布流程](releasing.md) | 私有签名、版本、校验与 GitHub Release |
| [基础云盘契约](drive-contract-v1.md) | 绑定、身份、目录、下载、单书进度 |
| [书库联动扩展](cloud-library-sync.md) | 完整列表、上传、能力与权限 |
| [单书删除](cloud-book-deletion.md) | 一个文件与一个 JSON、幂等和删除标记 |
| [客户端接入说明](drive-integration.md) | 云盘客户端模块、隔离和联调边界 |
| [进度 JSON 示例](progress-format.json) | schemaVersion 1 的单书记录 |
| [文字书签](text-bookmarks.md) | 内容范围、定位锚点及返回原处 |
| [连接页导航](connection-navigation.md) | 两个入口与返回栈 |
| [1.1.1 版本说明](releases/v1.1.1.md) | 标准版界面与设备兼容范围 |
| [1.1.0 版本说明](releases/v1.1.0.md) | 标准版、墨水屏版、阅读改进与升级选择 |
| [1.0.3 发布说明](releases/v1.0.3.md) | 云盘书籍下载与删除修复 |
| [1.0.2 发布说明](releases/v1.0.2.md) | EPUB 破折号显示修复与下载信息 |
| [1.0.1 发布说明](releases/v1.0.1.md) | 更新内容与下载信息 |
| [1.0.0 发布说明](releases/v1.0.0.md) | 首发功能与下载信息 |
| [验证记录](../VALIDATION.md) | 当前构建和测试结论 |

`releases/` 保存版本发布说明，`licenses/` 保存第三方许可。接口不规定任何特定服务端源码文件、数据库实现或磁盘路径。
