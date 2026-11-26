# 自动旁路 / BypassAuto

按电量阈值自动开关旁路供电的 Android 小工具，支持 ColorOS（一加 / OPPO）与联想 ZUI（Y700 等）。

## 背景

旁路供电让充电器直接给主板供电，电流不再经过电池，适合长期插电打游戏、挂机。
系统通常把这个开关藏在控制中心磁贴、游戏助手或电池设置里，每次插电都要手动点一下。

本项目用前台服务监听电量变化，达到预设阈值后自动开启旁路，拔电自动关闭，
重新插电后按阈值再次开启。

## 支持平台

| 平台 | 控制通道 | 前提 |
| --- | --- | --- |
| ColorOS 15 / 16（一加、OPPO） | `Settings.System.bypass_charge_state` 与控制中心磁贴 | root、Shizuku，或授予「修改系统设置」 |
| 联想 ZUI / ZUXOS（Y700 等） | vendor 服务 `zuibattery` 的 binder 事务 | Shizuku（或兼容实现，如 Stellar）或 root |

其他厂商没有验证过，通道不可用时应用会在日志里给出失败原因。

## 工作原理

- 监听 `ACTION_BATTERY_CHANGED` 粘性广播，不做轮询
- 电量达到阈值（或已满 100%）且正在充电时开启旁路
- 拔电后由系统复位旁路，重新插电达到阈值时再由本应用开启
- 前台服务常驻，开机与覆盖安装后自动恢复
- 只在主用户运行，系统「应用分身」里的副本会直接退出，避免重复控制

## ColorOS 通道

探测结论：旁路状态存在 `Settings.System`，键名 `bypass_charge_state`（1 开 / 0 关），
系统阈值键为 `bypass_charge_value`，磁贴组件是
`com.oplus.battery/com.oplus.powermanager.fuelgaue.bypasscharge.BypassChargeTile`。

写入顺序为 **root → Shizuku → 系统设置 → 磁贴**，任一条成功即停，写完读回校验。
把阈值拖到 100% 时应用会检查系统充电保护，若开启会在保护上限停充、电量到不了 100%，
日志里会提示去「设置 - 电池 - 电池健康」关闭。

## ZUI 通道

联想机型没有 `bypass_charge_state`，旁路由 vendor binder 服务实现，对应 AIDL
`android.hardware.battery.IZuiBatteryManager`：

| 操作 | 命令 |
| --- | --- |
| 读取 | `service call zuibattery 21`，返回 boolean |
| 写入 | `service call zuibattery 20 i32 0/1` |

该服务要求调用方持有 `com.lenovo.permission.ZUI_BATTERY_CONTROL`，
protectionLevel 为 `signature|privileged`，普通应用申请不到，只能以 shell 身份调用，
因此需要 Shizuku / Stellar 授权或 root。sysfs 节点（`batt_charge_bypass_en`）在应用侧不可见。

`Settings.Global` 里的 `intelligent_bypass_charging_value` 是游戏助手「智能旁路」的总开关，
按温度触发，与按电量触发无关。

未 root 时 Shizuku 类的服务随重启失效，重启后需要先重新启动 Shizuku / Stellar，
自动化才会恢复。

## 使用

1. 安装 APK 并打开
2. 授权 Shizuku（或 Stellar），root 环境可跳过；ColorOS 也可在系统设置里授予「修改系统设置」
3. 拖动滑块设置阈值，打开「插电自动旁路」
4. 点击「电池白名单」，并在系统里允许自启动，避免服务被回收
5. 「立即开旁路 / 立即关旁路」可手动验证通道是否生效，「通道自检」会对比切换前后的电流

## 构建

需要 JDK 17、Android SDK（platform-35、build-tools 35.0.0），`local.properties` 里的
`sdk.dir` 指向本机 SDK。

```bash
$HOME/devtools/gradle/gradle-8.9/bin/gradle assembleDebug
```

产物：

- `app/build/outputs/apk/full/debug/app-full-debug.apk`
- `app/build/outputs/apk/shizuku/debug/app-shizuku-debug.apk`

两个变体只在 ColorOS 的通道顺序上有差别：`full` 为 root → Shizuku → 系统设置 → 磁贴，
`shizuku` 只走 Shizuku（先点磁贴，再写设置），包名带 `.shizuku` 后缀，可与 `full` 共存。

## 发布与签名

GitHub Actions 在打 tag 时构建并发布 APK 到 Release：

```bash
# 改 app/build.gradle 里的 versionCode / versionName
git tag -a v0.10 -m "v0.10"
git push origin v0.10
```

也可以在 Actions 页面手动触发 `build`，只产出 artifact，不发 Release。

仓库内的 `keystore/release.jks` 是固定签名（口令 `bypass2026`，别名 `bypass`），
用于保证版本间覆盖安装。密钥是公开的，只适合个人分发，不要用于上架。
想换成自己的签名，在仓库 Secrets 里配置 `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、
`KEY_ALIAS`、`KEY_PASSWORD`，工作流会优先使用。

## 版本记录

- v0.1 只读探针：确认本机用哪种方式切换旁路
- v0.2 ColorOS 通道：Settings 键与控制中心磁贴
- v0.3 支持「修改系统设置」权限，免 root
- v0.6 接入 Shizuku，前台服务开机自启
- v0.9 拆分 full 与 shizuku 两个变体
- v0.10 支持联想 ZUI 的 zuibattery 服务
