# HyperOS 4 适配说明（Redmi K90 Pro Max + HUAWEI WATCH 5）

本仓库是 [wenhelinlu/WatchLink](https://github.com/wenhelinlu/WatchLink) 的 fork，在原版
「ColorOS ↔ 华为手表」的基础上增加了 **Xiaomi HyperOS** 适配。

原版只在 ColorOS 17 + OnePlus PLK110 + WATCH 6 Pro 上验证过。HyperOS 的宿主 ABI 与 ColorOS
几乎完全不同，因此本次改动的核心是**把「宿主」抽成一层 ROM 抽象**，再为 HyperOS 重新实现每个
宿主适配器，而不是简单改包名。

---

## 一、先说清楚：哪些能用，哪些不能用

| 功能 | HyperOS 4 状态 | 说明 |
| --- | --- | --- |
| **闹钟强提醒同步**（手机闹钟 → 手表响铃） | ✅ 已实现 | 走 `AlarmService#handleAlarm` |
| **手表侧关闭闹钟**（DISMISS 反控手机） | ✅ 已实现 | 走 `AlarmHelper.dismissAlarm` |
| **表端「延后」** | ✅ 已实现 | 走 `AlarmHelper.snoozeAlarm`，10 分钟后重新响铃 |
| **通知静默推送**（免打扰 / 静默通知 / 就寝） | ✅ 已实现 | 免打扰改读 AOSP 中断过滤器 |
| **连发防轰炸 / 同步清理 / 断连暂存** | ✅ 已实现 | 纯逻辑，与 ROM 无关 |
| **焦点通知 · 超级岛 → 实况窗** | ✅ 已实现 | 读 `miui.focus.param` 通知 extra |
| **充电 / 电量双向提醒** | ✅ 已实现（降级） | 读不到 ColorOS 自定义充电上限 |
| **入睡联动** | ✅ 已实现 | 依赖华为健康进程内回调 |
| **倒计时实况窗** | ⚠️ 部分 | 仅当小米时钟暴露对应符号时启用 |
| **日历强提醒** | ❌ 当前不可用 | 解析器锚定 ColorOS 日历类名，在小米日历上必然失败并安全降级 |
| **Wi-Fi 自动同步** | ❌ 当前不可用 | 唤醒接收器是 ColorOS 设置专有类名，HyperOS 上必然失败并安全降级 |
| **游戏前台静默** | ❌ 不可用 | HyperOS 无可读的游戏前台系统状态 |
| **设备空间手表卡片** | ❌ 不可用 | HyperOS 融合设备中心未开放第三方卡片 |
| **游戏闪回** | ❌ 不可用 | 依赖 ColorOS 流体云的闪回信号 |

> 表中标 ❌ 的项目都是**明确不支持**而非「大概能用」：代码路径会快速失败并降级，不会崩溃，也
> 不会假装成功。日历与 Wi-Fi 之所以标 ❌ 而不是「待实测」，是因为二者的解析器分别硬编码了
> `com.coloros.calendar.app.app.OPlusCalendarApplication` 和
> `com.android.settingslib.bluetooth.BluetoothDiscoverableTimeoutReceiver` 这类 ColorOS
> 专有锚点——在小米兰 / 小米设置上不可能命中。要让它们工作，需要按 §8 的方式重写符号契约。

---

## 二、架构改动：ROM 抽象层

### 2.1 `RomFamily`（新增）

`io.github.watchlink.alarm.probe.RomFamily` 在进程内**只检测一次**，只用 `Build` 字段和系统属性：

```
ro.mi.os.version.code / ro.miui.ui.version.name   → HYPEROS
ro.build.version.oplusrom / ro.build.version.opporom → COLOROS
Build.FINGERPRINT / Build.MANUFACTURER（兜底）      → HYPEROS / COLOROS / UNKNOWN
```

`pureDetect(...)` 是纯函数接缝，单元测试直接覆盖全部输入组合（`RomFamilyTest`，7 个用例）。

### 2.2 `TargetProfile` 变成 ROM 感知

原先包名是编译期常量，现在在类初始化时按 `RomFamily.current()` 解析：

| 宿主 | ColorOS | HyperOS |
| --- | --- | --- |
| 时钟 | `com.coloros.alarmclock` | `com.android.deskclock` |
| 日历 | `com.coloros.calendar` | `com.android.calendar` |
| 华为健康 | `com.huawei.health` | `com.huawei.health`（不变） |
| 无线设置 | `com.oplus.wirelesssettings` | `com.android.settings` |
| 智慧服务（流体云） | `com.oplus.pantanal.ums` | **无等价宿主** |
| 设备空间 | `com.heytap.mydevices` | **无等价宿主** |

### 2.2.1 真机验证到的小米时钟契约（18.28.0 / 1306002800）

直接从 Redmi K90 Pro Max 上拉取 `com.android.deskclock` 的 APK 反混淆确认。**两处与网上流传的
hook 示例都不同**，任何按示例写的适配都会静默失败：

| 项目 | 实际情况 | 影响 |
| --- | --- | --- |
| `AlarmService#handleAlarm(Alarm, boolean)` | **private** | 只接受 public 方法的契约找不到任何响铃入口 |
| `com.android.deskclock.Alarm` | **只有 public 字段**：`id`、`time`、`label`、`enabled`、`hour`、`minutes` 等 | 没有 `getId()`/`getTime()` 之类 getter，必须读字段 |
| `AlarmService.getCurrentAlarm()` | public static，返回 `Alarm` | 唯一的权威存活判据 |
| `AlarmHelper.dismissAlarm(Context, Alarm)` | public static | 手表反控关闭的入口 |
| provider | `content://com.android.deskclock/alarm`，受 `miui.permission.ACCESS_ALARM_PROVIDER` 保护 | 外部进程读不了，必须在时钟进程内 |

另外一个反直觉的点：**闹钟响铃时小米会禁用该行或把 `time` 推到下一次**。因此绝不能用
`enabled` 字段判断「是否在响」——那会让正在响的闹钟被判为已结束，从而完全压制手表提醒。
存活判据只能是 `getCurrentAlarm()` 返回同一实例。

新增 `TargetProfile.supported()`。无等价宿主的项解析到一个**永不安装的占位包名**，因此作用域
授权永远不会包含它，适配器也不会去解析别的应用的符号——失败方向是关闭而不是误伤。

> ⚠️ 代价：包名在进程生命周期内固定。若在 ColorOS 上装了 HyperOS 的时钟（反之亦然），需要重启
> 宿主进程。这是有意的取舍：包名被用在 IPC 鉴权（`SenderVerifier`）中，不能随每次调用抖动。

### 2.3 `scope.list` 同时声明两套

LSPosed 的静态作用域在**安装时**就固定，而 ROM 只有运行时才知道，所以两套包名都声明：

```
com.coloros.alarmclock   com.android.deskclock
com.coloros.calendar     com.android.calendar
com.huawei.health
com.oplus.wirelesssettings   com.android.settings
com.oplus.pantanal.ums   com.heytap.mydevices
```

未安装的包在 LSPosed 里显示为未安装，不会造成问题。`ModuleScope.REQUIRED_PACKAGES` /
`OPTIONAL_PACKAGES` 则按 ROM 过滤，只向用户索要本机真实存在的宿主。

---

## 三、HyperOS 时钟适配器（核心）

### 3.1 为什么不能直接复用 ColorOS 的解析器

小米时钟**不是 AOSP 换个皮**。两个独立模块（HyperAlarm、HyperModes）与 WatchSync 的实机 hook
一致确认了以下差异，任何一处踩错都会「编译通过、静默不工作」：

| 概念 | AOSP | 小米 HyperOS |
| --- | --- | --- |
| 包结构 | `com.android.deskclock.alarms`（复数） | `com.android.deskclock.alarm`（**单数**）+ `alarm.alert` |
| 闹钟响铃入口 | `AlarmKlaxon.start(Context, AlarmInstance)` | `alarm.alert.AlarmService#handleAlarm(Alarm, …)` |
| 闹钟模型 | `com.android.deskclock.provider.Alarm` | `com.android.deskclock.Alarm`（**顶层**） |
| 状态机 | `AlarmStateManager`（静态方法） | `com.android.deskclock.util.AlarmHelper`（静态工具） |
| Provider | `ClockProvider` / 路径 `/alarms` | `AlarmProvider` / 路径 `/alarm`、`/shift_alarms` |
| 应用类 | `DeskClockApplication` | `com.android.deskclock.DeskClockApp` |

关键区别在于：**小米时钟没有 `AlarmKlaxon.start` 这样一个可锚定的「开始响铃」点**，响铃是
`AlarmService#handleAlarm` 内部的副作用。所以监听点必须换。

### 3.2 实现

新增三个文件：

- **`HyperOsClockSymbols`** — 结构契约。小米时钟**未混淆**，所以直接用宿主 `ClassLoader` 反射
  解析，不走 DEX 扫描（也因此比 ColorOS 的 `ClockSymbolResolver` 便宜得多）。契约不完整时返回
  `null`，调用方按「不支持的宿主」降级。
- **`HyperOsClockBridge`** — 响铃捕获与手表反控。实现 `ClockDailyAlarms.ClockDeliveryTarget`
  接口，与 ColorOS 的 `ClockLiveActions` 平级。
- **`HyperOsAlarmInventory`** — 读 provider 行，用来确认闹钟是否仍在响。

**响铃捕获**：围绕 `handleAlarm`（所有 `Alarm` 形参、`void` 返回的重载）观测，在原生调用**之前**
绑定实例、调用之后发布 occurrence。不写死签名——小米改重载时不会整段失效。

**存活判据**：`AlarmService.getCurrentAlarm()` 返回同一实例 + provider 行未变。HyperOS 没有可读
的单实例「已响铃」状态字段，所以用实例身份 + 数据库行作为权威判据。

**身份向量**：ColorOS 的 occurrence 用时钟自带的 `uuid` 列，小米时钟没有这一列。新增
`PhoneRingWire.occurrenceFor(romTag, parent, schedule, time, snoozes)`，仍然产出 64 位十六进制
`DeviceToken`，因此下游的投递账本、手表动作绑定、诊断全部不用改。`romTag` 保证换 ROM 后不会
复用旧的 key。

### 3.3 共享投递管线

`ClockDailyAlarms` 原先直接依赖具体类 `ClockLiveActions`，现在依赖一个 5 方法接口
`ClockDeliveryTarget`。两个适配器都实现它，于是**投递重试、账本恢复、关闭同步、诊断字段在两套
ROM 上完全一样**。这是本次改动里风险最低、收益最大的重构。

---

## 四、焦点通知 / 超级岛 → 手表实况窗

ColorOS 用 `com.oplus.pantanal.ums`（智慧服务）推送流体云卡片，WatchLink 必须单独申请该作用域。
HyperOS 的对应物是 **焦点通知 / 超级岛**，但它把状态放在**普通通知的一个字符串 extra** 里：

```json
{"param_v2":{"business":"takeout","baseInfo":{"title":"待取餐","content":"3号柜台"}}}
```

所以 `HyperOsFocusParser` 直接从华为健康的通知监听进程读 `miui.focus.param` 即可：

- **不需要 hook SystemUI**，不需要小米签名，不需要白名单权限，**不需要额外作用域**；
- 权限面比原来的 ColorOS 路径**更小**；
- 读取的 key 全部来自小米官方文档（岛通知开发指南 pId=2131）。

解析器按不可信输入设计（`HyperOsFocusParserTest`，12 个用例）：超长载荷直接拒绝、已知商品包名
排除、无可用文案不出卡片、`cancel` 当作关闭而非更新、未知业务类型落到中性卡片。
`MAX_PAYLOAD_BYTES = 3072` 与小米自己的上限一致。

---

## 五、明确的不支持项与取舍

### 5.1 表端「延后」已实现（真机验证）

原先因为只验证了 `dismissAlarm` 而把 SNOOZE 降级为拒绝。反编译确认 18.28.0 存在对称的
`AlarmHelper.snoozeAlarm(Context, Alarm)`（public static），现已接入：

| 手表动作 | 原生调用 | 真机结果 |
| --- | --- | --- |
| 关闭 | `AlarmHelper.dismissAlarm(Context, Alarm)` | 手机闹钟同步关闭 ✅ |
| 延后 | `AlarmHelper.snoozeAlarm(Context, Alarm)` | 固定 5 分钟后重新响铃 ✅ |

**坑 1 — 尾部异常**：`snoozeAlarm` 内部先完成 `saveSnoozeAlert` + `setNextAlert` + AlarmManager
注册，随后才在 `setWakeAlarm` 这一步抛异常（无关机闹钟能力的设备上必然发生）。此时延后**已经
生效**，若照常上报失败会误导用户。现在会先校验原生副作用（实例 `time` 是否前移，或
`getCurrentAlarm()` 是否已不再返回该实例），确认生效后记 `HYPEROS_CLOCK_SNOOZE_TAIL_IGNORED`
并上报 `APPLIED`。

**坑 2 — 延后时长不可作为参数传入**：`snoozeAlarm` 的 `(Context, Alarm, int)` 重载里的 `int`
**不是**延后分钟数（它是通知/提示的计数），真正的时长在方法内部由
`Util.getSnoozeMinutes(Context)` 读取，而后者是

```java
FBEUtil.getDefaultSharedPreferences(ctx).getString("snooze_duration", "10")   // 字符串，单位分钟
```

没有任何参数能覆盖它。因此统一时长的做法是**在调用期间临时改写 `snooze_duration`，调用返回后
立即恢复**（`finally` 保证异常路径也恢复）。由于恢复是同步的、且早于闹钟下次响铃，用户自己的
设置不会被 observable 地改动 —— 已在真机确认调用后该键无残留。

> 当前固定为 **5 分钟**（`HuaweiReminderService.SNOOZE_MINUTES`），与发给手表的 `snooze_delay`
> 一致，所以手表上显示的和手机实际执行的是同一个数。若要改成别的值，改这一处常量即可，但必须
> 是 5–30 之间 5 的倍数（`PhoneRingWire.validSnooze` 会校验华为协议的取值范围）。

### 5.2 游戏前台静默不可用

网上流传的「`Settings.System silence_mode == 4` 表示免打扰」「`debug_gamemode_value` 表示游戏
前台」这类说法**无法在 HyperOS 上核实**，而且 `4` 与 AOSP 的 `INTERRUPTION_FILTER_ALARMS`
冲突。本适配**不采用**这些键：

- 免打扰改读 `NotificationManager.getCurrentInterruptionFilter()`（HyperOS 保留 AOSP Zen 管道，
  仅重做 SystemUI 表现），可用且无需权限；
- 专注 / 就寝额外叠加小米时钟自己的就寝标志（由时钟适配器发布）；
- 游戏前台：HyperOS **没有**可读的系统状态，`PhoneModeObserver` 在 HyperOS 上直接返回 `false`，
  而不是猜测。这样「游戏时静默」规则保持惰性，不会误压无关通知。

### 5.3 设备空间手表卡片不可用

HyperOS 的融合设备中心在 `com.milink.service` 的 `CirculateWorldActivity` 里渲染，但**没有公开
的第三方设备卡片契约**。本适配不臆造接口，UI 上明确标注不可用。

---

## 六、安装与使用

1. 构建并安装：`.\gradlew.bat assembleDebug`（输出 `app/build/outputs/apk/debug/`）。
2. LSPosed / Vector 中启用模块，作用域至少勾选：
   - **小米时钟** `com.android.deskclock`（核心）
   - **华为运动健康** `com.huawei.health`（核心）
   - 可选：`com.android.calendar`、`com.android.settings`
3. 强制停止并重启已勾选宿主，让模块注入。
4. 打开 WatchLink 按需开启功能，设置完成后关闭应用即可。

### 华为健康在 HyperOS 上必须做的两件事

HyperOS 的 `powerkeeper` 会积极回收后台，而 **华为健康的消息转发 100% 依赖进程存活**（非华为
手机没有系统级 HMS 推送通道）。请按华为官方对小米机型的要求设置：

> 设置 → 应用设置 → **华为运动健康 / HMS Core** → 打开「自启动」→ 「省电策略」设为**无限制**。

未做这一步时，手表会漏消息，且与本模块无关。

### 模块版本要求

- Android 16 / HyperOS 3 起可用；本次以 **HyperOS 4（Android 17）** 为主目标。
- 框架：支持 Modern Xposed API 101/102 的 LSPosed 或 Vector。
- `module.prop` 保持 `exceptionMode=protective` —— 在新 ROM 上，hook 失败必须被吞掉，
  而不是让 `:PhoneService` 崩溃（那会直接毁掉用户的手表配对）。

---

## 七、真机排查顺序

如果装上去没反应，按这个顺序排查，每一步都有明确日志前缀：

1. `REMINDER_INSTALL_BEGIN source=CLOCK rom=HYPEROS ready_context=…` —— 适配器是否开始安装。
   这一条**必须在任何其他时钟日志之前出现**；如果连它都没有，说明代码没有走到安装点。
2. `MODULE_LOADED source=…` —— 模块是否注入成功。
3. `HYPEROS_CLOCK_SYMBOLS_UNAVAILABLE` / `HYPEROS_CLOCK_ADAPTER_READY ring=… current=… dismiss=…`
   —— 时钟契约是否解析成功。这里会打印每个可选能力是否拿到。
4. `HYPEROS_CLOCK_DELIVERY_READY local_control=…` —— 投递管线是否就绪。
5. `HYPEROS_CLOCK_PENDING_REPLAY` —— 响铃发生在管线就绪之前，已被补发（正常，不应丢）。
6. `HYPEROS_CLOCK_OCCURRENCE_UNAVAILABLE` —— 响铃了但读不到 occurrence（`getAlarmId` /
   `getTime` 形状不符）。
7. `DAILY_CLOCK_OPEN_SENT` → `DAILY_CLOCK_HEALTH_OUTBOUND` —— 消息是否真的发到手表。
8. `HEALTH_SDK_OBSERVER_DEGRADED` —— 华为健康的混淆符号没解析出来，实况窗 / 电量等功能降级。

诊断日志可在应用内「状态与诊断」导出。

> **排查时请以 logcat 为准的前提**：早期版本存在一个顺序缺陷——`ProbeLog` 要等
> `DiagnosticShare.installHost` 之后才会写入可导出日志，而时钟适配器的失败点在这之前，于是
> 时钟段导出为空、只能去 logcat 看。现已提前 bootstrap 日志，并新增
> `REMINDER_INSTALL_BEGIN`，同时用单元测试锁定「HyperOS 事件名必须在导出白名单内」
> （`DiagnosticEventsTest`），避免再次出现「导出为空、无从排查」。
> 用 `adb logcat -s WatchLink` 可看到未经白名单过滤的全部事件。

---

## 八、未验证项（请勿当作已支持）

以下是本次改动中**没有真机验证**的部分，如实列出：

1. **小米日历的强提醒符号**。作用域已指向 `com.android.calendar`，但 `CalendarSymbolResolver`
   仍按 ColorOS 的 `ForceAlert` / `OPlusCalendarApplication` 结构解析，在小米日历上会返回
   `null` 并降级为 `REMINDER_ADAPTER_UNAVAILABLE source=CALENDAR`。要在 HyperOS 上支持日历，
   需要按 AOSP 蓝图（`com.android.calendar.alerts.AlertService` / `AlertReceiver`）重写契约。
2. **`com.android.settings` 作为 Wi-Fi 凭证来源**。作用域已改指 `com.android.settings`，但
   `WirelessSettingsBridge` 依赖 ColorOS 设置里的
   `com.android.settingslib.bluetooth.BluetoothDiscoverableTimeoutReceiver` 作为同步唤醒点，
   该点在小米兰上不存在，`WIFI_1B_HOOK_UNAVAILABLE` 后整体降级。替代方案是注册运行时的
   `WifiManager.NETWORK_STATE_CHANGED_ACTION`（AOSP 只对 manifest 接收器设限，运行时注册不受
   影响），但这需要在设置进程内改写事件源，尚未实现。
3. **WATCH 5 与 WATCH 6 Pro 的协议差异**。原版只在 6 Pro 上开发。WATCH 5 在硬件与固件上支持
   实况窗（华为官方支持列表包含 WATCH 5、6、6 Pro），但注入原生协议后的表现未实测。
4. **HyperOS 4 的小米时钟具体构建**。类名证据来自三个在 HyperOS 3/4 上工作的模块，但没有直接
   反编译 K90 Pro Max 上的时钟 APK。若你的时钟版本较新，契约可能少几项——此时会打印
   `HYPEROS_CLOCK_SYMBOLS_UNAVAILABLE` 并安全降级，不会崩溃。
5. **表端延后** —— 现已实现并在真机验证（见 §5.1）。

---

## 九、改动文件清单

新增：

- `alarm/probe/RomFamily.java` — ROM 检测
- `validation/ClockHostKind.java` — 时钟 ABI 变体标识
- `xposed/HyperOsClockSymbols.java` — 小米时钟契约解析
- `xposed/HyperOsClockBridge.java` — 小米时钟响铃捕获与反控
- `xposed/HyperOsAlarmInventory.java` — 小米时钟 provider 读取
- `xposed/HyperOsDeliveryPipeline.java` — 投递管线接线
- `live/HyperOsFocusParser.java` — 焦点通知 / 超级岛解析
- `test/.../RomFamilyTest.java`、`test/.../HyperOsFocusParserTest.java`

修改：

- `alarm/probe/TargetProfile.java` — ROM 感知包名 + `supported()`
- `validation/PhoneRingWire.java` — `occurrenceFor(...)`
- `xposed/AlarmObserverInstaller.java` — HyperOS 时钟安装分支、关闭路径
- `xposed/ClockDailyAlarms.java` — 抽出 `ClockDeliveryTarget` 接口
- `xposed/ClockLiveActions.java` — 实现该接口
- `xposed/PhoneModeObserver.java` — HyperOS 免打扰 / 专注 / 游戏分支
- `xposed/HealthDaemonLiveBridge.java` — 焦点通知实况窗来源
- `xposed/HealthBatteryAlertBridge.java` — HyperOS 充电上限降级
- `notify/NotificationDndPolicy.java` — `isHyperOsFocusActive(...)`
- `live/PantanalFluidParser.java` — 排除包名补充
- `setup/ModuleScope.java` — 按 ROM 过滤作用域
- `ui/HomeChecks.kt`、`ui/WatchLinkApp.kt` — HyperOS 文案
- `AndroidManifest.xml`、`resources/META-INF/xposed/scope.list`
- `test/.../ModuleScopeTest.java` — 双 ROM 作用域断言

---

## 十、许可

原项目为 **GPL-3.0**，本 fork 沿用同一许可。
