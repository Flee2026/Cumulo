# Cumulo · 个人成长记录

Android 14+ 的本地优先应用，使用 Kotlin、Compose 与 SQLite。记录任务、习惯、维度和计划，不提供惩罚或行为建议。
应用 ID 为 `app.cumulo.mobile`，当前版本为 **1.0.0**。

## 当前结构

- `core-domain/`：纯 JVM 模型、规则、命令及交换格式。
- `data/`：SQLite、仓储、事务、导入导出及提醒对账。
- `app/`：Compose 页面、状态和 Android 平台接入。
- `tools/`：节假日生成及 SQLite 验证工具。
- `docs/`：产品契约、架构、构建方法与当前验收结果。

SQLite 是运行时存储，Markdown／JSON 是交换格式；出厂维度与节假日也从 Markdown 资产读取。
版本以构建配置为准，先读源码，截图和旧构建产物不作为实现依据。项目使用单一 `main` 分支。

## 构建与验证

需要 JDK 17+、Android SDK 35。使用仓库 Gradle wrapper：

```powershell
.\gradlew.bat :core-domain:test :data:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:assembleRelease --console=plain
python tools/verify_sqlite_migrations.py --legacy-edge-cases
```

签名、安装及回退步骤见 [构建与安装](docs/RELEASE.md)，产品契约见 [SPEC](docs/SPEC.md)，架构见 [DESIGN](docs/DESIGN.md)。
本轮结果见 `docs/verification/current.md`；未完成验证必须明确标注，不沿用历史通过声明。
