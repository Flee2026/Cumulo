# Cumulo 构建与安装

当前应用标识 `app.cumulo.mobile`，版本 `1.0.0`、versionCode `1`。
数据库 schema 编号独立于应用版本。

## 构建

准备 JDK 17+、Android SDK 35、Build Tools 36.0.0，在仓库根目录执行 README 中的构建命令。
签名密钥始终留在仓库外；保留既有证书，不重新生成。签名构建在专用进程中提供四项环境变量：
`CUMULO_KEYSTORE_PATH`、`CUMULO_KEY_ALIAS`、`CUMULO_KEYSTORE_PASSWORD`、`CUMULO_KEY_PASSWORD`。
四项须全部提供，路径须为仓库外绝对路径。未提供时生成未签名 release，仅用于 R8 校验。
证书 SHA-256：`B02F6443FED8D6CCECF688344145B177D372FA39176378DABEC7215B920A7CEB`。
不得输出口令、把密钥提交进仓库或用新的证书覆盖现有身份。

## 校验与手机安装

```powershell
$apk = 'app/build/outputs/apk/release/app-release.apk'
$bt = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
& "$bt/apksigner.bat" verify --verbose --print-certs $apk
& "$bt/zipalign.exe" -c -P 16 4 $apk
$resources = & "$bt/aapt2.exe" dump resources $apk
if (-not ($resources -match 'raw/cumulo_reminder')) { throw 'APK 缺少内置提醒音' }
$resources | Select-String 'raw/cumulo_reminder' -Context 0,1
Get-FileHash $apk -Algorithm SHA256
adb -s <目标设备> install -r $apk
adb -s <目标设备> shell am start -W -n app.cumulo.mobile/cumulo.ui.MainActivity
```

先核对设备、包名、版本及证书。测试结果必须记录源码提交、APK SHA-256 和设备信息；临时截图、日志与设备 XML 统一留在项目外的单一本轮验收目录。
构建成功不等于 UI 或提醒已通过实机验收。声音和振动分别需要实际听感／触感确认；不以日志代替。
内置铃声通过资源引用和 `res/raw/keep.xml` 保留；R8 构建后必须检查最终 APK 的资源表与对应音频文件，不能只检查源码目录。
安装后通过 `pm path app.cumulo.mobile` 获取实际安装包路径，拉回项目外的本轮验收目录并比对 SHA-256；版本号相同不代表安装包相同。
不通过 ADB 修改全局音量、勿扰、显示参数、系统时间或静默授予权限。

## 回退

`codex/mobile-ui-baseline` 是清理后的手机 UI 修改前回退点，开发位于 `codex/mobile-ui`。
项目外源码恢复包提供清理前源码恢复。安装旧版本前核对签名；数据库结构变化时需要与相应版本匹配的数据重置或备份恢复。
