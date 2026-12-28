# Personal Reader

- 先读 [结构说明](docs/structure.md)。标准版使用 `phone/` 独立工程，墨水屏版使用根工程。共享源码按 Gradle 配置同步，不编辑生成副本。
- 按 [开发说明](docs/development.md) 选择对应任务。标准版在根目录运行 `.\phone\gradlew.bat -p phone :app:testDebugUnitTest`，共享逻辑改动还要验证墨水屏版。
- 保持书库接口、阅读进度格式及升级路径兼容。测试只用可公开样例或合成数据，不提交个人书库、连接信息或签名材料。
- 文档从 [索引](docs/README.md) 进入。保留根目录验证记录和发布链接，区分已实测与待验证项。
