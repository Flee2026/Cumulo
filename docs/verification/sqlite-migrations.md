# SQLite 验证方法

在仓库根目录执行，使用 Python 标准库及真实桌面 SQLite，不读取用户数据库：

```text
python tools/verify_sqlite_migrations.py
python tools/verify_sqlite_migrations.py --legacy-edge-cases
```

工具从 `MigrationIntegrity.kt` 读取清单并验证原始字节 SHA-256，拒绝 CR 换行；SQL 由 `.gitattributes` 固定 LF。
每个 schema 版本构建真实数据库快照，再通过 SQLiteOpenHelper 风格外层事务和自动提交路径升级到当前 schema。
检查 `integrity_check`、`foreign_key_check`、schema 一致、代表数据保留和记录的校验和。

`--legacy-edge-cases` 使用三个合成 V1 样本验证删除任务关联、日程和父项引用的升级边界。
运行时收尾 SQL 从 `CumuloDatabase.kt` 直接读取，确保工具验证的内容与实现相同。
这些 SQL 是当前建库与升级链的一部分，不是可删除的临时历史版本。

临时数据库在结束后删除。此工具不能代替 Android 的资产读取、播种、SQLiteOpenHelper 重开和提醒恢复测试；这些需要 instrumentation 或实机验证。
结果只记录在当前轮验收中，不在方法文档保留历史通过流水。
