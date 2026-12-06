# HANDOFF — HyperWatchLink（WatchLink 的 HyperOS 分支）

交接文档。记录已完成的工作、踩过的坑与经验，供新对话快速接手。

最后更新：2026-12-05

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
| 当前版本 | `0.78.0` / versionCode `171` |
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
| 设备空间卡片 | ❌ 不可用 | HyperOS 无第三方卡片契约 |

### 2.2 基础设施

- **ROM 抽象**：`RomFamily`（纯函数检测）+ `TargetProfile`（ROM 感知包名，但仍接受两套包名）
- **配置备份**（新增）：`SettingsBackup`（纯 Java 编解码）+ `SettingsBackupStore`（文件读写）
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

## 5. 配置备份功能（本轮新增）

### 5.1 文件格式

```json
{
  "format": "hyperwatchlink-settings",
  "version": 1,
  "app": "0.77.0",
  "exportedAt": 1700000000000,
  "settings": { "daily_reminder_enabled": true, "notify_burst_throttle_sec": 15 }
}
```

### 5.2 设计原则

- **纯 Java 编解码**（`SettingsBackup`），格式由 JVM 单测锁定，不靠真机摸索
- **导出直写下载目录**：`Download/HyperWatchLink/`，不弹分享面板（见 §5.4）
- **空配置拒绝**：没有任何可导出项时报错，绝不产出「看起来成功但恢复不了」的空文件
- **导入严格**：只接受已知 key + 声明类型，未知项计入 ignored 而非应用
- **范围钳制**：复用 UI 的 clamp 逻辑，导入无法产生越界值
- **单次 commit**：全部写入在一个 `Editor.commit()` 内，宿主不会看到半套配置
- **刻意排除** `wechat_silent_takeover_enabled`（本 build 硬禁用）和 `updated_at`（簿记）

### 5.3 真机验证结果（已实测）

在 Redmi K90 Pro Max / HyperOS 4 上点验通过：

| 环节 | 证据 |
| --- | --- |
| UI 渲染 | 关于页正确显示「配置备份」分区与两项入口 |
| **导出落盘** | 提示「已保存到 Download/HyperWatchLink/HyperWatchLink-settings-20261206-175602.json」，文件 1060 字节，27 项配置 |
| **不再弹分享面板** | 点击后直接写入下载目录，用户无需再选目标应用 |
| 空配置拒绝 | 配置为空时不写文件、不建目录，报「没有可导出的配置，请确认 LSPosed 已连接」 |
| 导入 | 界面提示「已导入 26 项配置。」，日志记 `REMOTE_PREFS_IMPORTED` |

### 5.4 导出为什么直接写下载目录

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

## 6. 常用命令

```powershell
$env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
$env:JAVA_TOOL_OPTIONS="-Duser.language=en -Duser.country=US"   # 让 javac 输出英文错误

.\gradlew.bat test                      # 594 个单测
.\gradlew.bat assembleDebug
.\gradlew.bat assembleRelease           # 需 keystore.properties 或环境变量

# 真机
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb connect 192.168.3.186:5555
& $adb logcat -d -s WatchLink                       # 全部事件（不过白名单）
$pid = (& $adb shell pidof com.android.deskclock) -join ''
& $adb logcat -d --pid=$pid                          # 按时钟进程过滤

# 发版（先改 app/build.gradle.kts 的 versionCode/versionName）
git tag v0.78.0 && git push origin v0.78.0
```

**注意**：

- `--tests` 必须放在任务名之后（`:app:testDebugUnitTest --tests "..."`），不能放 `:app:test` 后。
- **改版本号后必须 `clean` 再构建**，否则增量缓存会产出旧版本号的 APK。本地核对：
  `aapt2 dump badging app/build/outputs/apk/release/app-release.apk | grep '^package:'`

---

## 7. 待办

1. **手动走一遍导入闭环**（见 §5.3 未完成的那一步）
2. 日历强提醒：需按 AOSP 蓝图（`com.android.calendar.alerts.AlertService`）重写契约
3. Wi-Fi 自动同步：改为注册运行时 `WifiManager.NETWORK_STATE_CHANGED_ACTION`
4. `HOST_STARTUP_CAPTURE_UNAVAILABLE source=HEALTH` 偶发，不影响主要功能

### 已完成

- ~~真机验证配置备份~~：已点验（导出/导入/写入，见 §5.3）
- ~~CI 弃用警告~~：`checkout@v7`、`setup-java@v6`、`setup-gradle@v6`、`upload-artifact@v6`，
  run #14 零注解；run #15 验证 release 流水线 12 步全绿

---

## 8. 安全须知

- `release.jks` 与密码**仅在本地** `D:\Work\AndroidStudioProjects\NerdControl-release\`，
  仓库外，未被 git 跟踪。**务必另做备份**——丢失后已发布版本永远无法覆盖升级。
- `keystore.properties`、`*.jks`、`log/`、`ci-secrets.tmp`、`.apk-analysis/` 均已在 `.gitignore`。
- 提交前用此命令确认无密钥泄漏：

```powershell
git diff --cached --name-only | Select-String 'keystore|\.jks|\.keystore|^log/'
```
