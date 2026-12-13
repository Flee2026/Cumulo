# Cumulo 保留规则
#
# 本项目已开启 R8（`isMinifyEnabled = true`）。R8 会把"只被反射 / 只被系统按类名实例化"
# 的类当成死代码删掉或改名——**症状是运行时崩溃或功能静默失效，而不是编译报错**，
# 所以这些类必须按**类名**显式钉住。
#
# ⚠ 本文件里每一条 `-keep` 都必须对应一个**当前真实存在**且**确实由系统实例化**的类。
# 钉住一个已删除的类不会报错，只会让这份文件慢慢变成一份没人敢删的历史；
# 而真正需要保护的新类漏在这里，则只会在 release 包上暴露。

# ── WorkManager：Worker 由框架反射实例化 ────────────────────────────
# 必须 keep **类名**，不能只 keep 构造器：WorkManager 把 workerClassName 作为字符串
# 存进自己的库，跨版本升级后仍按旧名 Class.forName——R8 改名后这个字符串就对不上了，
# 症状是新版本装上去之后，旧版本排队的对账任务再也跑不起来（静默，无报错）。
-keep class cumulo.app.boot.ReconcileWorker { *; }
-keepclassmembers class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# ── BroadcastReceiver：由系统按清单实例化 ───────────────────────────
# `NotifyActionReceiver` 已在清单注册，由 `NotifyActions` 的显式 Intent 触发。
-keep class cumulo.app.boot.BootReceiver { *; }
-keep class cumulo.app.notify.AlarmFiredReceiver { *; }
-keep class cumulo.app.notify.NotifyActionReceiver { *; }
-keep class cumulo.app.notify.ReminderAlarmService { *; }

# ── 序列化：本项目自实现 JSON（Json.kt），无 Gson/反射，无需额外规则 ──
# ⚠ 但 `behavior_events.deltas` 是 JSON 字符串，**key 是维度 key**（body/mind/…），
#   它们既不在代码里也不在字段名里——所以维度 key 不能被 R8 混淆掉形状之外的东西。
#   实际风险为零（key 是数据不是符号），此处留此记录以免将来有人误加反射式序列化。

# ── 调试信息（保留行号，便于线上堆栈定位）────────────────────────────
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Shorten internal descriptors; system-created classes above retain their names.
-repackageclasses
