# 当前源码验证

日期：2026-12-14（Asia/Singapore）
源码提交：`fccba31`（Cumulo 1.0.0 mobile UI baseline）
包名：`app.cumulo.mobile`
版本：`1.0.0`，`versionCode=1`

## 自动验证

- `:core-domain:test`、`:data:test`、`:app:testDebugUnitTest`：467 项通过，0 失败，0 错误。
- `:app:lintRelease`：通过，存在项目既有依赖版本、Compose 参数顺序及 Android 资源配置警告。
- `:app:assembleDebug` 和 `:app:assembleRelease`：通过。
- R8 Release 产物尚未配置正式签名，当前生成的是未签名 APK。
- Release APK SHA-256：`E0D02118F921380AC84DD24EBC37CEC6D35B1D336780A46086C0F39B707D87E7`。
- Debug APK SHA-256：`2F254B152E60CFF05053D6E0F982CC307ADF6F7FA03C1A6F264921EF0D0567C7`。

## 设备验收

本次 ADB 未发现已连接的手机，手机 UI 检查、安装和交互回归尚未完成。声音与振动未测试。

## GitHub

仓库为公开状态，默认及唯一远端分支为 `main`。源码保护提交为本文件记录的提交。
