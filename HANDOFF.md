# HANDOFF — HyperWatchLink（WatchLink 的 HyperOS 分支）

交接文档。记录已完成的工作、踩过的坑与经验，供新对话快速接手。

最后更新：2026-12-08

---

## 1. 项目定位

`wenhelinlu/WatchLink` 的 fork，把原版「ColorOS ↔ 华为手表」的 LSPosed 模块扩展到
**Xiaomi HyperOS**，并改为独立应用身份以便与原版共存。

| 项目 | 值 |
| --- | --- |
| 仓库 | `https://github.com/wenhelinlu/WatchLink` |
| applicationId | `io.github.maimaiguanfan.watchlink` → **`io.github.wenhelinlu.hyperwatchlink`** |
| Java 包名 namespace | `io.github.watchlink`（**未改**，只改 applicationId） |
| 应用显示名 | HyperWatchLink |
| 当前版本 | `0.80.0` / versionCode `173` |
| 签名 | `release.jks`（别名 `nerdcontrol`），SHA-256 `dfb9422f...39333b47` |
| 密钥位置 | `D:\Work\AndroidStudioProjects\NerdControl-release\`（**仓库外，需备份**） |

真机验证环境：Redmi K90 Pro Max（HyperOS 4 / Android 17）、HUAWEI WATCH 5、
华为运动健康 17.0.10.330、小米时钟 18.28.0（versionCode 1306002800）。

---

## 2. 已完成的功能

### 2.1 HyperOS 宿主适配（核心）

| 能力 | 状态 | 实现位置 |
| --- | --- | --- |
| 手机闹钟 → 手表震动提醒 | ✅ 真机验证 | `HyperOsClockBridge` |
| 手表「关闭」→ 手机关闭闹钟 | ✅ 真机验证 | `AlarmHelper.dismissAlarm` |
| 手表「延后」→ 5 分钟后重响 | ✅ 真机验证 | `AlarmHelper.snoozeAlarm` |
| 焦点通知/超级岛 → 实况窗 | ✅ 已实现 | `HyperOsFocusParser` |
| 免打扰时静默推送 | ✅ 已实现 | `PhoneModeObserver` |
| 充电/电量双向提醒 | ✅ 已实现（无充电上限） | `HealthBatteryAlertBridge` |
| 入睡联动 | ✅ 已实现 | 华为侧回调 |
| 倒计时实况窗 | ⚠️ 仅符号可用时 | `ClockCountdownBridge` |
| 日历强提醒 | ❌ 不可用 | 解析器锚定 ColorOS 类名 |
| Wi-Fi 自动同步 | ❌ 不可用 | 唤醒接收器是 ColorOS 专有类 |
| 游戏前台静默 | ❌ 不可用 | HyperOS 无可读系统状态 |
| 设备空间卡片 | ❌ 不可用 | HyperOS 融合设备中心不开放第三方接入（见 §8.1） |

### 2.2 手机端界面（新增）

| 能力 | 状态 | 实现位置 |
| --- | --- | --- |
| 桌面小组件：电量环 | ✅ 真机验证 | `WatchBatteryWidget` + `WatchStatusCache` |
| 控制中心磁贴：电量数字 | ✅ 真机验证 | `WatchBatteryTileService` + `TileIconRenderer` |
| 配置备份导出/导入 | ✅ 真机验证 | `SettingsBackup` + `SettingsBackupStore` |

**关键约束**：小组件与磁贴都**不轮询、无后台进程**。
- 小组件 `updatePeriodMillis = 0`，点击才刷新
- 磁贴只在面板展开时从缓存重绘，点击才查询
- 二者共用 `WatchStatusCache`，任一处刷新都会同步另一处

### 2.3 基础设施

- **ROM 抽象**：`RomFamily`（纯函数检测）+ `TargetProfile`（ROM 感知包名，但仍接受两套包名）
- **CI**：`.github/workflows/build.yml`，tag 推送自动编译+签名+发 Release
- **更新检查**：指向本 fork 的 Releases，不跟随上游

---

## 3. 踩过的坑（重要，按代价排序）

### 3.1 小米时钟 ABI 与所有公开示例都不同 ⚠️ 最贵

**症状**：`HYPEROS_CLOCK_SYMBOLS_UNAVAILABLE`，适配器完全装不上，且日志什么都没有。

**根因**：我按其他 LSPosed 模块的公开示例推断符号，实际反编译真机 APK 后发现两处不符：

| 项目 | 假设 | 实际 |
| --- | --- | --- |
| `AlarmService#handleAlarm` | public | **private** |
| `Alarm.id` / `Alarm.time` | `getId()` / `getTime()` | **只有 public 字段，无 getter** |

**教训**：涉及宿主内部 ABI，**第一件事就是拉真机 APK 反编译**，不要信二手示例。
反编译只花了十几分钟，我却为此猜了四轮。

**方法**：`adb pull` 出 APK，用 dexlib2 写个一次性探针（项目已依赖 `smali-dexlib2`），
列出类名/方法签名/字段。临时目录已加入 `.gitignore`（`.apk-analysis/`、`.apk2/`、`.apk3/`）。

### 3.2 用 provider 的 `enabled` 判断「正在响铃」是错的

**症状**：符号修好后仍不提醒。

**根因**：小米时钟**在响铃瞬间就把该行禁用**（或把 `time` 推到下一次）。
用 `enabled` 判断会把「正在响」判成「已结束」，从而完全压制提醒。

**正确做法**：唯一权威判据是 `AlarmService.getCurrentAlarm()` 返回同一实例。

### 3.3 ROM 检测失败会静默丢弃整个适配器

**症状**：健康进程日志正常，时钟进程**一条日志都没有**。

**根因**：`TargetProfile` 构造器按 `RomFamily.current()` 解析包名。ROM 检测用
`SystemProperties` 隐藏 API 反射，在时钟进程里失败一次就退化成 `UNKNOWN`，包名回落成
ColorOS 的，于是 `fromPackage("com.android.deskclock")` 返回 null，`onPackageReady` 第一行
就静默 return。

**修复**：`TargetProfile` 记住所有已知包名，`fromPackage` / `matchesIdentity` /
`isReminderProcess` / `SenderVerifier` **全部接受两套包名**。鉴权语义没放松——真正要保证的
是「这是真实宿主包且 UID 匹配」，不是「猜对了厂商」。

**同一个错误我犯了两次**：先只修了 `fromPackage`，忘了 `isReminderProcess`。

### 3.4 诊断日志的时序死锁

**症状**：时钟进程的失败完全不可见，导出文件里该段是空的。

**根因**：`ProbeLog` 只在 `DiagnosticJournal.install()` 之后才落盘，而安装需要时钟进程的
`Context`，它只在 `installReminder` 里拿得到。**没走到安装点就没日志，没日志就不知道为何
没走到**——闭环。

**修复**：`installReminder` 最开头就 bootstrap 日志；新增 `REMINDER_INSTALL_BEGIN` 作为第一条
事件；`DiagnosticJournal` 加 pre-install 缓冲，Context 就绪前的事件不丢弃。

**另外**：所有 HyperOS 事件名必须在 `DiagnosticEvents` 白名单里，否则会被过滤器**静默丢弃**。
已有测试（`DiagnosticEventsTest`）锁定这一点。

### 3.5 `snooze_delay=0` 会让强提醒降级为普通通知

**症状**：测试按钮能让手表震动，真闹钟不行。

**根因**：我把 snooze 硬编码成 0，导致华为协议里 `snooze_delay` 字段根本不写入，
华为把请求当成普通通知而非强提醒。

**修复**：统一用 `HuaweiReminderService.SNOOZE_MINUTES`（5）。

### 3.6 `snoozeAlarm` 尾部异常是误报

**根因**：`snoozeAlarm` 先完成 `saveSnoozeAlert` + `setNextAlert` + AlarmManager 注册，
**之后**才在 `setWakeAlarm` 抛异常（无关机闹钟能力的设备必然发生）。此时延后已生效。

**修复**：捕获 `InvocationTargetException` 后先校验副作用（实例 `time` 是否前移，或
`getCurrentAlarm()` 是否已不返回它），确认生效就记 `HYPEROS_CLOCK_SNOOZE_TAIL_IGNORED`
并上报 `APPLIED`。

### 3.7 延后时长没有参数可传

**根因**：`snoozeAlarm(Context, Alarm, int)` 的 `int` **不是**分钟数。真正时长在方法内部由
`Util.getSnoozeMinutes()` 读取：

```java
FBEUtil.getDefaultSharedPreferences(ctx).getString("snooze_duration", "10")  // String，分钟
```

**修复**：调用期间临时改写该 key，返回后 `finally` 恢复。恢复是同步的、早于下次响铃，
用户设置不会被观察到改动（真机确认无残留）。

### 3.8 CI 三连坑

| 现象 | 根因 | 修复 |
| --- | --- | --- |
| `Failed to find package 'tools'` | `setup-android` 引导调用已被 SDK 仓库移除 | 弃用该 action |
| SDK 步骤 0 秒失败、无日志 | `shell: bash` 实为 `bash -eo pipefail`，探测管道返回非零即中止 | `shell: bash --noprofile --norc {0}` |
| `aapt2: command not found` | `apksigner` 用 find 定位，`aapt2` 裸调用 | 两者统一从 build-tools 最高版本解析 |

**第 2 条最有价值**：我用 WSL 本地复现脚本，几秒就看出 `-e` 的差异；此前凭 GitHub
上「0 秒失败」的时间戳推测了两轮。**能本地复现就别隔着 CI 猜**。

### 3.9 增量构建状态污染

**症状**：`R8: Missing class io.github.watchlink.alarm.probe.RomFamily`——报的「缺失类」
全是本模块自己的类。

**根因**：`compileReleaseJavaWithJavac` 被判 UP-TO-DATE 却没产出 class，R8 只拿到 Kotlin
产物。

**修复**：`.\gradlew.bat :app:compileReleaseJavaWithJavac --rerun-tasks`；
CI 的 release job 已加 `--rerun-tasks`。

另：**改版本号后必须 `clean` 再构建**，否则增量缓存会产出旧版本号的 APK。
本地核对：`aapt2 dump badging app-release.apk | grep '^package:'`

### 3.10 磁贴数字「调不大」——收缩循环不收敛 ⚠️ 本轮的教训

**症状**：磁贴上的电量数字明显偏小。我连续调大 `TEXT_FRACTION` 三四轮，
肉眼觉得「变大了」，但用户反复反馈「还是很小」。

**量了才知真相**：写脚本量像素，数字高度占磁贴圆盘的比例是

```
第一轮测量：39.0%
调了三轮后：39.4%      ← 几乎没变
```

我前一版回复「明显变大」是**错的**。

**根因（两层）**：

1. **收缩循环不收敛**：`fitInsideIcon` 用循环 `textSize *= 0.96` 直到宽高都满足。
   `getTextBounds` 返回**整数像素**，接近上限时测量值不再变化，但循环仍在缩小，
   每次都跑满 16 次上限——日志显示 `textSize` 恰好等于初始值 × 0.96^16。
2. **宽度才是瓶颈**：两位数字宽度（140px）先撞线，高度（110px）还有余量，
   却因「宽高各自判断」跟着一起被缩小。

**修复**：改成一次性求解，避开整数量化：

```java
scale = min(maxWidth / inkWidth, maxHeight / inkHeight)
```

**教训**：
- **不要凭肉眼判断尺寸类问题**，量像素。我的「变大了」错觉持续了三轮提交。
- **循环收敛要有兜底**：迭代式 fit 遇到整数量化必然卡死，能解析求解就别迭代。
- 给 `Paint` 加过 `letterSpacing(-0.06f)` 收紧字距，对宽度瓶颈有帮助。

### 3.11 HyperOS 会强制重着色磁贴图标

**症状**：磁贴图标本来画了绿色/橙色分级，实际显示却是蓝色。

**根因**：`Tile.STATE_ACTIVE` 时 HyperOS 把整个图标 tint 成主题色；
`STATE_INACTIVE` 时染成灰色（灰到数字看不清）。**两种状态都会覆盖位图里的颜色**。

**结论**：磁贴上的颜色分级做不到。最终方案是
- 数字用白色（两种状态下对比度都够）
- 用 `STATE_ACTIVE` 保证清晰（宁可失去颜色，不能失去可读性）
- 颜色分级保留在桌面小组件上（launcher 不重着色）

### 3.12 磁贴图标被系统放大 3 倍

**症状**：数字模糊且偏小。

**根因**：系统声明图标槽位 24dp，我按此渲染 72px；但 HyperOS 实际画在
约 66dp 的圆形里（200px），**放大 3 倍**必然发虚。

**修复**：`SIZE_DP` 提到 72dp（216px），略大于实际显示尺寸，放大消失。
**教训**：调字号解决不了分辨率问题；先确认位图尺寸与显示尺寸的关系。

### 3.13 圈和数字在同一枚 24dp 图标里无法共存

试过三种组合，真机逐一否决：

| 方案 | 结果 |
| --- | --- |
| 大轮廓圈 + 数字 | 圈挤压数字到 40% 以下，读不出 |
| 小轮廓圈 + 大数字 | 圈顶弧穿过数字，表带被遮，形状读不出是手表 |
| 圈在数字下方分层 | 两者都小，拥挤 |

**最终方案**：数字满尺寸 + **右下角小手表符号**（半径 0.115×图标）。
这是唯一能同时保住「数字够大」和「看得出是手表」的组合。

---

## 4. 关键设计决策

### 4.1 为什么只改 applicationId 不改 Java 包名

`namespace` 只影响源码组织和 R 类；`applicationId` 才是安装身份。只改后者即可与原版共存，
且 69 处 `BuildConfig.APPLICATION_ID` 引用自动跟随，测试路径不动。

**但有两处硬编码自身包名必须同步修**（否则换包名后静默失效）：
- `PantanalFluidParser.isOwnPackage()` — 已改为读 `BuildConfig`
- `HyperOsFocusParser.isExcludedPackage()` — 同上

### 4.2 能力失败必须「关闭」而非「半装」

`TargetProfile.supported()` 为 false 的宿主解析到永不安装的占位包名，作用域授权里永不出现，
适配器也不会去解析别的应用的符号。

### 4.3 不要猜 HyperOS 的 DND / 游戏状态

流传的 `Settings.System "silence_mode" == 4` 无法核实，且 `4` 与 AOSP 的
`INTERRUPTION_FILTER_ALARMS` 撞车。现在：
- 免打扰改读 `NotificationManager.getCurrentInterruptionFilter()`（HyperOS 保留 AOSP 管道）
- 游戏前台直接返回 `false`（无可读系统状态），让「游戏时静默」保持惰性而非误压

---

## 5. 手机端展示（小组件 + 磁贴）

### 5.1 数据链路

```
华为健康 :PhoneService（权威电量来源）
        ↓ 有序广播 HealthHostControl.QUERY（5s 超时，身份校验）
WatchLink 应用
        ↓
WatchStatusCache（SharedPreferences，含测量时间戳）
        ↓                    ↓
WatchBatteryWidget    WatchBatteryTileService
（桌面小组件）          （控制中心磁贴）
```

**为什么不用蓝牙读电量**：Android 标准 API 只能拿到已配对设备名与连接状态，
电量需要厂商私有 GATT/SPP 协议。华为健康本身就是权威来源，我们的
`HEALTH_WATCH_BATTERY_QUERY_SENT` 路径已经能拿到准确值。

### 5.2 零后台的具体做法

| 机制 | 做法 |
| --- | --- |
| 小组件刷新 | `updatePeriodMillis = 0`，点按才触发一次查询 |
| 磁贴刷新 | `onStartListening` 从缓存重绘；`onClick` 才查询 |
| 应用内查询 | 顺带写入缓存并刷新两个界面（不额外耗电） |
| 耗时拖累 | 无。查询是进程内 IPC，不联网、不唤醒新进程 |

### 5.3 视觉规格（实测调参结果）

**小组件**（`widget_watch_battery.xml`）：
- 纵向：顶部图标+完整名称；下方 52dp 环形 + 说明文字
- 环用预生成矢量（21 档 @5%），`RING_RADIUS_FRACTION = 0.50`
- 配色：>20% 绿（`ring_ok`），≤20% 橙（`ring_low`）
- 环内只放数字，**不带 % 号**（弧形已表达百分比）

**磁贴**（`TileIconRenderer`）：
- `SIZE_DP = 72`（渲染 216px，略大于系统显示的 160px，避免放大模糊）
- `fitInsideIcon` 上限 `0.72` —— 0.86 会显得被裁切
- 数字白色 + 右下角小手表符号（`CORNER_MARK_RADIUS = 0.115`）
- 数字向**左上偏移**（`CORNER_MARK_SHIFT`）避开角标

> **为什么磁贴不用环形**：24dp 内放不下一个可辨识的环 + 可读的大数字，
> 三种组合真机验证后都被否决（见 §3.13）。

---

## 6. 配置备份功能

### 6.1 文件格式

```json
{
  "format": "hyperwatchlink-settings",
  "version": 1,
  "app": "0.80.0",
  "exportedAt": 1700000000000,
  "settings": { "daily_reminder_enabled": true, "notify_burst_throttle_sec": 15 }
}
```

### 6.2 设计原则

- **纯 Java 编解码**（`SettingsBackup`），格式由 JVM 单测锁定，不靠真机摸索
- **导出直写下载目录**：`Download/HyperWatchLink/`，不弹分享面板（见 §5.4）
- **空配置拒绝**：没有任何可导出项时报错，绝不产出「看起来成功但恢复不了」的空文件
- **导入严格**：只接受已知 key + 声明类型，未知项计入 ignored 而非应用
- **范围钳制**：复用 UI 的 clamp 逻辑，导入无法产生越界值
- **单次 commit**：全部写入在一个 `Editor.commit()` 内，宿主不会看到半套配置
- **刻意排除** `wechat_silent_takeover_enabled`（本 build 硬禁用）和 `updated_at`（簿记）

### 6.3 真机验证结果（已实测）

在 Redmi K90 Pro Max / HyperOS 4 上点验通过：

| 环节 | 证据 |
| --- | --- |
| UI 渲染 | 关于页正确显示「配置备份」分区与两项入口 |
| **导出落盘** | 提示「已保存到 Download/HyperWatchLink/HyperWatchLink-settings-20261206-175602.json」，文件 1060 字节，27 项配置 |
| **不再弹分享面板** | 点击后直接写入下载目录，用户无需再选目标应用 |
| 空配置拒绝 | 配置为空时不写文件、不建目录，报「没有可导出的配置，请确认 LSPosed 已连接」 |
| 导入 | 界面提示「已导入 26 项配置。」，日志记 `REMOTE_PREFS_IMPORTED` |

### 6.4 导出为什么直接写下载目录

`MediaStore.Downloads` + `RELATIVE_PATH = Download/HyperWatchLink`，Android 10+ 无需任何存储
权限，文件在卸载应用后仍保留。写入分三步，缺一不可：

1. `insert` 时带 `IS_PENDING=1`（此时用户看不到）
2. 写入字节
3. `update` 置 `IS_PENDING=0` 发布

任一步失败都会 `delete` 那条 pending 记录，否则会留下用户看不见却占空间的孤儿行。

Android 9 及以下退回 `getExternalFilesDir()`，同样免权限，但卸载时会被清除。

> **踩坑**：`SETTINGS_BACKUP_EXPORTED` / `SETTINGS_BACKUP_IMPORTED` / `REMOTE_PREFS_IMPORTED`
> 三个事件名当初**没加进 `DiagnosticEvents` 白名单**，被静默丢弃——导出导入出问题时日志里
> 什么都没有。已补入白名单并加测试锁定。

---

## 7. 常用命令

```powershell
$env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
$env:JAVA_TOOL_OPTIONS="-Duser.language=en -Duser.country=US"   # 让 javac 输出英文错误

.\gradlew.bat test                      # 605 个单测
.\gradlew.bat assembleDebug
.\gradlew.bat assembleRelease           # 需 keystore.properties 或环境变量

# 真机（无线调试地址会随 WiFi 变化，连不上就问题主）
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb connect 192.168.8.100:5555
& $adb logcat -d -s WatchLink                       # 全部事件（不过白名单）
$pid = (& $adb shell pidof com.android.deskclock) -join ''
& $adb logcat -d --pid=$pid                          # 按时钟进程过滤

# 打开控制中心并截图（验证磁贴/小组件用）
& $adb shell cmd statusbar expand-settings
& $adb shell screencap -p /sdcard/x.png; & $adb pull /sdcard/x.png "$env:TEMP\x.png"

# 打开融合设备中心（调研用）
& $adb shell am start -n com.milink.service/com.miui.circulate.world.CirculateWorldActivity

# 发版（先改 app/build.gradle.kts 的 versionCode/versionName）
git tag v0.80.0 && git push origin v0.80.0
```

**注意**：

- `--tests` 必须放在任务名之后（`:app:testDebugUnitTest --tests "..."`），不能放 `:app:test` 后。
- **改版本号后必须 `clean` 再构建**，否则增量缓存会产出旧版本号的 APK。本地核对：
  `aapt2 dump badging app/build/outputs/apk/release/app-release.apk | grep '^package:'`
- **`clean` 和 `assembleRelease` 别写在同一条命令里**，任务顺序会冲突导致构建失败。
- 设备锁屏时 `screencap` 会得到黑图（几 KB）；先 `dumpsys window | grep isKeyguardShowing` 确认。

---

## 8. 待办

1. 日历强提醒：需按 AOSP 蓝图（`com.android.calendar.alerts.AlertService`）重写契约
2. Wi-Fi 自动同步：改为注册运行时 `WifiManager.NETWORK_STATE_CHANGED_ACTION`
3. `HOST_STARTUP_CAPTURE_UNAVAILABLE source=HEALTH` 偶发，不影响主要功能

### 明确不做（已调研，用户决定保持现状）

- **融合设备中心显示手表**：见 §8.1，系统不开放写入，代价与脆弱性不成正比
- **手表闹钟同步到手机**：华为不下发该事件，见 §8.2

### 已完成

- ~~真机验证配置备份~~：已点验（导出/导入/写入，见 §6.3）
- ~~CI 弃用警告~~：`checkout@v7`、`setup-java@v6`、`setup-gradle@v6`、`upload-artifact@v6`，
  run #14 零注解；run #15 验证 release 流水线 12 步全绿
- ~~桌面小组件 + 控制中心磁贴~~：`0.80.0` 发布

### 8.1 融合设备中心显示手表 —— 调研结论（不可行）

**实际验证**（2026-12-08，HyperOS 4 / Android 17）：

打开 `com.milink.service/com.miui.circulate.world.CirculateWorldActivity`，
设备列表只有小米生态设备（电视、摄像头、净水器、路由器、音箱），**没有华为手表**。

**为什么难以接入**：

| 事实 | 含义 |
| --- | --- |
| 设备接入是白名单子系统 | 只支持 `MiCar` / `Camera` / `AppleWatch` / `MiWear` |
| 所有服务受 `BIND_CONTINUITY_LISTENER_SERVICE` 保护 | 小米私签权限，第三方拿不到 |
| 每张卡片绑定真实设备通道 | 点进去要有对应控制能力，华为手表没有 |
| 华为健康未声明任何 milink 组件 | 华为侧也没有对接 |

**注意**：华为设备**能配对为标准蓝牙设备**。我们实测到：

```
Bonded devices: HUAWEI WATCH 5-925 [DUAL]  厂商自定义 UUID 82ff3820-...
```

但 Android 标准 API 只能读名称与连接状态，**电量要厂商私有 GATT/SPP 协议**。
而且华为健康已经能提供准确电量，没必要走蓝牙逆向。

**若将来要做**：只能 Hook `com.milink.service` 在 `CirculateWorldActivity` 里插卡片
（参照本项目 MyDevices 的 2586 行实现）。代价：新增作用域、点击后无真实通道、
小米更新可能失效。**用户已决定保持现状。**

### 8.2 手表闹钟 → 手机 —— 不可行

`alarm_clock_msg_from_device` 回调存在且已接入（`HealthAlarmBridge` 第 639 行），
但它只处理 `action=1/2`（延后/关闭），**没有「手表新建闹钟」或「手表闹钟响铃」事件**。

反向还需往小米时钟 provider 写记录，受 `miui.permission.ACCESS_ALARM_PROVIDER` 保护
（实测 `SecurityException`），必须反射写 `AlarmProvider` 并正确填充多个字段。

**用户已确认不需要此功能。**

---

## 9. 安全须知

- `release.jks` 与密码**仅在本地** `D:\Work\AndroidStudioProjects\NerdControl-release\`，
  仓库外，未被 git 跟踪。**务必另做备份**——丢失后已发布版本永远无法覆盖升级。
- `keystore.properties`、`*.jks`、`log/`、`ci-secrets.tmp`、`.apk-analysis/` 均已在 `.gitignore`。
- 提交前用此命令确认无密钥泄漏：

```powershell
git diff --cached --name-only | Select-String 'keystore|\.jks|\.keystore|^log/'
```
