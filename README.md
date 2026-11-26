# 自动旁路 / OplusBypassAuto

一加 15T（ColorOS 16）旁路供电自动化的前置探测工具。

## 背景

ColorOS 16 原生提供「全场景旁路供电」（设置 > 电池 > 充电设置 > 旁路供电），
可以设置生效电量，但每次插电后仍需手动下拉控制中心点亮磁贴。

目标是把这一步自动化。Android 没有控制充电的公开 API，必须先确认本机用哪种
方式可以切换旁路，所以先做一个只读探针，用数据决定后续实现路线。

## 探针做什么

1. 检查 su 是否可用，即临时 root 能否被第三方应用调用
2. 导出 ColorOS 与充电相关的 Settings 键值
3. 导出 `/sys/class/power_supply` 与 `/sys/class/oplus_chg` 节点内容及权限
4. 对「旁路关闭 / 开启」两次快照做差分，定位真正变化的开关

## 构建

需要 JDK 17、Android SDK（platform-35、build-tools 35.0.0）。
`local.properties` 里的 `sdk.dir` 指向本机 SDK。

```bash
$HOME/devtools/gradle/gradle-8.9/bin/gradle assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

## 使用

1. 安装 APK，确认临时 root 已激活
2. 插上充电器，点「运行探测」，先看 `## 身份 ##` 是否为 `uid=0`
3. 保持插电、关闭旁路磁贴，点「快照A 旁路关」
4. 保持插电、打开旁路磁贴，等几秒状态稳定，点「快照B 旁路开」
5. 点「比对 A/B」，再点「复制输出」把结果贴出来

两次快照都必须插着电，只切换旁路开关，这样差异只反映旁路本身。

## 结果判读

| 关键差异里出现的内容 | 结论 |
| --- | --- |
| `settings.system/...` 某个 key | 旁路开关在 Settings 里，可用 Shizuku 授予 WRITE_SECURE_SETTINGS 静默切换，不必常驻 root |
| 只有 `/sys/class/...` 节点 | 必须 root 写节点，需要确认节点权限与写入值 |
| 两类都没有差异 | 旁路由 Binder 服务控制，需要逆向 `com.oplus.battery` |

## 注意

- 探针只读，不写任何节点。
- 若临时 root 只对 adb shell 生效，应用内 `su` 会失败，第 2 步会直接显示出来，
  这种情况需要换成 Shizuku 或常驻 root。

---

# v0.2 旁路自动

探测结论：ColorOS 把旁路开关放在 `Settings.System`，键名 `bypass_charge_state`（1 开 / 0 关），
阈值在 `bypass_charge_value`。因此不需要写 sysfs，root 下 `settings put` 即可。

## 两条控制通道

| 通道 | 命令 | 说明 |
| --- | --- | --- |
| A Settings | `settings put system bypass_charge_state 1` | 直接改状态，最快，但可能只改 UI |
| B 磁贴 | `cmd statusbar click-tile com.oplus.battery/com.oplus.powermanager.fuelgaue.bypasscharge.BypassChargeTile` | 走原生磁贴的 onClick，切换语义 |

应用默认先走 A，读回状态不符时自动回退 B。

## 使用

1. 安装 `旁路自动-v0.2.apk`
2. 打开应用，KernelSU 弹 root 授权时选永久允许
3. 插上充电器，点「通道自检」；看日志里 state 与电流的变化
4. 电流从 1000mA 左右降到 300mA 左右，说明真正进入旁路
5. 打开「插电自动旁路」，拖到目标阈值
6. 点「加入电池优化白名单」，并在 ColorOS 里允许自启动

## 自检结论怎么读

- `通道有效，电流下降约 NmA`：A 可用，自动逻辑走 A
- `state 已变但电流未明显下降`：A 只改了状态，实际要靠 B，届时把自动逻辑改成强制走磁贴
- `两条通道都未生效`：旁路可能受电量/温度/充电器条件限制，需要带日志再查

## v0.3 免 root 尝试

写入通道改为三级回退：**系统设置权限 → root → 磁贴**。

`bypass_charge_state` 是 `Settings.System` 的键，写它需要 `WRITE_SETTINGS` 特殊权限，
用户可以在系统设置里手动授予，不需要 root。授予后 `Settings.System.putInt` 与
`settings put system` 写入同一个数据库、触发同一套 ContentObserver，效果等价。

验证方法：授予权限后点「通道自检」，日志里 `channel=系统设置` 且电流下降即成立；
再到 KernelSU 里撤销本应用的 root 授权，点「立即开旁路」，仍成功就说明彻底脱离 root。

若 `channel` 回落到 `root`，说明 ColorOS 的 SettingsProvider 拦截了第三方写这个键，
此时可改用 Shizuku 以 shell 身份执行 `settings put`，同样不需要 root。

## v0.5 触发条件

开启条件为「电量达到阈值」或「电量达到 100%」，任一满足即开旁路：

```java
boolean reached = level >= threshold || level >= 100;
```

阈值滑块范围 30% 到 100%。把阈值拖到 100% 时，应用会检查 ColorOS 的充电保护：
若 `regular_charge_protection_switch_state=1`，系统会在保护上限（默认 90%）停充，
电量永远到不了 100%，此时日志会提示去「设置 - 电池 - 电池健康」关闭该功能。

## v0.6 Shizuku 通道与自动启动

执行顺序改为 **root → Shizuku → 系统设置 → 磁贴**，任一条成功即停：

```java
if (root) writeState();              // su -c settings put
else if (shizukuGranted) ShizukuHelper.sh("settings put ...");
else if (canWriteSettings) Settings.System.putInt(...);
else clickTile();
```

Shizuku 13.x 把 `newProcess` 收成了 private，代码里用反射调用。

自动启动：`BootReceiver` 在开机和应用更新后启动前台服务；若 ColorOS 拦截自启，
再用 Shizuku 以 shell 身份执行 `am start-foreground-service` 兜底。
为此 `MonitorService` 改为 `exported="true"`，服务本身不接受外部参数。

前提：Shizuku 必须在开机后处于运行状态。用 root 启动 Shizuku 可以随系统常驻；
非 root 的无线调试模式在重启后需要重新激活，这是 Shizuku 自身的限制。

## 最近任务隐藏

主界面「从最近任务隐藏」开关，写入 `Prefs.hideRecents`，切换时对当前任务调用：

```java
ActivityManager.AppTask task = am.getAppTasks().get(0);
task.setExcludeFromRecents(true);
```

只影响最近任务里的卡片，不影响任务本身和前台服务。切换后需要回到桌面，
再打开最近任务才能看到效果。关闭时从桌面图标进入应用即可（隐藏状态下图标仍在桌面）。

任务被系统回收后新建任务，`onCreate` 会按保存的设置重新应用一次。

## 图标

自适应图标，深色底 #0B1520，青色 #2DD4BF 电流弧绕过白色电池，箭头指向系统。
资源在 `app/src/main/res/`：`drawable/ic_launcher_foreground.xml`、
`drawable/ic_launcher_monochrome.xml`（Android 13 主题图标）、`mipmap-anydpi-v26/`。
预览脚本 `tools/render_icon.py`，输出 `icon-preview.png`。

## 已实现

- 前台服务监听 `ACTION_BATTERY_CHANGED`，无轮询
- 达到阈值开旁路，拔电自动关
- 开机 / 应用更新后恢复服务
- 阈值同步到系统 `bypass_charge_value`，控制中心磁贴显示一致

## v0.10 联想 Y700 二代（TB320FC / ZUXOS 1.1）

联想机型没有 ColorOS 的 `bypass_charge_state` 键，旁路由 vendor binder 服务
`zuibattery` 实现，对应 AIDL `android.hardware.battery.IZuiBatteryManager`。

### 探测结论

| 项目 | 结果 |
| --- | --- |
| 服务 | `dumpsys zuibattery` 可读，含 `Battery bypass status` |
| 读取 | `service call zuibattery 21`，返回 boolean |
| 写入 | `service call zuibattery 20 i32 0/1` |
| 权限 | `com.lenovo.permission.ZUI_BATTERY_CONTROL`，protectionLevel 为 signature\|privileged，普通应用申请不到 |
| sysfs | `/sys/class/qcom-battery/` 对应用不可见，shell 也读不到；ZUI 自己写的是 `batt_charge_bypass_en`（本机内核未暴露） |
| Settings | `intelligent_bypass_charging_value` 是游戏助手里「智能旁路」的总开关（1/0），按温度自动开关，不是按电量 |

因此联想机型必须借助 shell 身份调用服务：**Shizuku（或兼容实现，如 Stellar）
授权，或者 root**。应用优先级为 Shizuku → root。

### 与 ColorOS 的差异

- 状态读取、写入都换成 `service call zuibattery`
- 电流改用 `BatteryManager.BATTERY_PROPERTY_CURRENT_NOW`，不再读 sysfs
- 不写系统阈值，开关阈值只存在应用内
- 拔电后 ZUI 会把旁路复位为关，重新插电且电量达到阈值时由本应用重新开启

### 前提与限制

1. 安装 Shizuku（或 Stellar），以 ADB/无线调试或 root 启动服务，并在管理器里授权本应用
2. 未 root 时服务随重启失效，重启后要先重新启动 Shizuku/Stellar，自动化才会恢复
3. ZUI 的「应用分身」会给本应用建一份副用户实例，副用户里的服务会直接退出，
   不会重复控制；建议在设置里删除这个分身，否则点桌面图标会先弹出「请选择」实例
4. ZUI 游戏助手自带的「智能旁路充电」按温度触发，与本应用的按电量触发互不影响

### 验证

- 手机在 100% 插电时执行 `service call zuibattery 20 i32 1`，
  `dumpsys zuibattery` 的 `Battery bypass status` 变 true，电流从数百 mA 降到约 90 mA
- 电量低于阈值时通知栏显示「充电中 N%（阈值 M%）」，不会开启旁路

## 构建与发布

GitHub Actions 在打 tag 时构建并发布 APK 到 Release。

```bash
# 改 app/build.gradle 里的 versionCode / versionName
git tag -a v0.9 -m "v0.9"
git push origin v0.9
```

也可以在 Actions 页面手动触发 `build`（只产出 artifact，不发 release）。

### 签名

仓库内的 `keystore/release.jks` 是固定签名（口令 `bypass2026`，别名 `bypass`），
所有版本用它签名，保证覆盖安装不冲突。**密钥是公开的，只适合个人分发，不要用于上架。**

想换成自己的签名，在仓库 Secrets 里配置 `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、
`KEY_ALIAS`、`KEY_PASSWORD`，工作流会优先使用它。