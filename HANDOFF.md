# HANDOFF — HyperWatchLink（WatchLink 的 HyperOS 分支）

交接文档。记录已完成的工作、踩过的坑与经验，供新对话快速接手。

最后更新：2026-12-31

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
| 当前版本 | `0.82.6` / versionCode `181` |
| 签名 | `release.jks`（别名 `nerdcontrol`），SHA-256 `dfb9422f...39333b47` |
| 密钥位置 | `D:\Work\AndroidStudioProjects\NerdControl-release\`（**仓库外，需备份**） |

真机验证环境：Redmi K90 Pro Max（HyperOS 4 / Android 17）、HUAWEI WATCH 5、
华为运动健康 17.0.10.330、小米时钟 18.28.0（versionCode 1306002800）。

适配方法论已沉淀为 skill：`skills/hyperwatchlink-adapt/SKILL.md`
（复制到 `~/.dsh/skills/hyperwatchlink-adapt/SKILL.md` 即可被 DSH 自动加载）。
本文件是原始记录，skill 是可复用的提炼版，两者互补。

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
| 倒计时实况窗 | ✅ HyperOS 已实现（真机 CREATE/UPDATE/CLOSE 全部送达） | HyperOS: `HyperOsTimerBridge`；ColorOS: `ClockCountdownBridge` |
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

### 3.14 实况文本带 `<font>` 标签，且尾部被截断（淘宝外卖实测）

**症状**（用户反馈）：淘宝闪送/闪购点外卖后，手表实况窗里出现 `<font` 等字符，后面的信息没有显示全。

**根因（两层，缺一不可）**：

1. **没有剥 HTML**：淘宝把 `Html.toHtml()` 的输出塞进 `miui.focus.param`，形如
   `<font color="#FF5500">已送达</font>`。`LiveWindowPayload.sanitizeText` 只合并空白并**按字符数**
   截断（title 48 / text 120），标签既原样显示，又占掉了字符预算，正文尾部被挤掉。
2. **外卖被归类成取餐码模板**：`HyperOsFocusParser.BUSINESS_HINTS` 把 `takeout`/`delivery` 映射成
   `EVENT_PICK_UP`，而 PICK_UP 会跑 `compactPickupLine`——把标题和正文都压到 **10 个表宽单元格**
   以保护取餐码。即使剥掉标签，「预计 12:30 送达 骑手已取餐」也会变成「预计 12:30…」。

**修复**：

- 新增纯 Java 的 `LiveTextHtml.toPlain()`（对标 `Html.fromHtml(FROM_HTML_MODE_COMPACT)`）：
  只对含已知格式标签（font/span/b/i/u/br/p/div…）的字符串生效；`<br>`/块级标签换空格，
  其余标签剥除，再解实体（`&amp;` `&#39;` `&#x1F600;` 等），折叠空白。
  纯 Java 是因为 live 层跑 JVM 单测，不能用 `android.text.Html`。
- 两个调用点：`LiveWindowPayload.sanitizeText`（统一入口，ColorOS 来源也受益）；
  `HyperOsFocusParser.string()`（空标签标题要当「缺失」处理，好让 `firstNonEmpty` 落到下一个候选）。
- `takeout`/`delivery` → `EVENT_DELIVERY`（与 ColorOS 解析器一致）；`express`/`parcel` 仍是 `PICK_UP`。

**参考**：同类项目 WristKit（`Mengchuxia/WristKit`）`XiaomiLiveRelay.clean()` 用
`INLINE_FORMAT` 正则 + `Html.fromHtml` 做同一件事，并把外卖归为 `DELIVERY`。它还多读
`extraTitle`/`subContent`/`subTitle`/`highlightInfo`/`param_island` 等字段，并对淘宝外卖强制
`progress=-1`（其 progress 数字会驱动样式布局）——这两点我们暂未采用，遇到再说。

**回归验证入口**：应用「状态与诊断 → 功能测试 → 外卖实况测试（模拟淘宝）」。
载荷在 `LiveTestScenarios`（纯 Java，可直接单测）：两段带 `<font>` 标签的原始 `miui.focus.param`
经 `HyperOsFocusParser` 真实路径解析后下发，create → 6s update → 14s close。
日志带 `scenario=TAKEOUT` 区分；真机实测 23:15 一轮 CREATE/UPDATE/CLOSE 全部 `START_SERVICE`。
样例正文控制在 24 字内（胶囊字段上限），避免次显示面截尾。

### 3.15 弦月窗只显示「淘宝闪购」四个字 —— 胶囊字段来源不对

**症状**（用户反馈）：外卖实况测试发送后，完整实况窗正常；缩到**弦月窗**只显示淘宝图标 + 「淘宝闪购」，
没有消息内容。而原来的「实况窗测试」在弦月窗能正常显示消息。

**对比两张卡的报文**（`LiveWindowPayload.encodeSmartEdge`）：

| 卡片 | capsuleTitle | capsuleContent | progress |
| --- | --- | --- | --- |
| 实况窗测试 | 模拟配送 | 预计10分钟 | 35（liveType 3） |
| 外卖测试（旧） | 淘宝闪购 | 正文 | -1（liveType 1） |

**根因**：`HyperOsFocusParser` 把 `display`（`baseInfo.title`）**同时**当作卡片 title 和 `capsuleTitle`。
外卖卡的标题是品牌名，于是弦月窗读 `capsuleTitle` 时只拿到品牌。解析器此前也完全没读
`param_island`（手机超级岛自己的胶囊文案）和 `ticker`。

**修复**（`HyperOsFocusParser`）：

1. 读取 `param_island.bigIslandArea`：`imageTextInfoLeft.textInfo.title/content` 作胶囊主/副文案，
   `imageTextInfoRight.textInfo` 作副文案兜底，`fixedWidthDigitInfo.digit+content` 作主文案兜底；
   `param_island` 可能在 `param_v2` 内也可能在根级，两处都查。字段名参照 WristKit。
2. `ticker`（v2 或根级）作无 island 时的胶囊主文案。
3. 仍然没有时：若事件为 `EVENT_DELIVERY` 且标题**只是品牌**（等于 appLabel，或互以前缀），
   把正文提升为 `capsuleTitle`、品牌降为 `capsuleContent`；有信息量的标题（如「骑手已取餐」）保持不变。
4. `LiveTestScenarios` 两段样例补上 `param_island`（最初为 `骑手已取餐 / 预计 12:30 送达` →
   `骑手即将送达 / 请保持电话畅通`），`LiveTestScenariosTest` 断言报文 `capsule`/`feature` 槽位是消息而非品牌。
   （样例后来为验证长文滚动已加长，见 §3.18。）

> 真机实测（用户反馈）：第一段弦月窗显示「骑手已取餐」，随后「骑手即将送达」——修复生效。
>
> **进一步实测发现**：弦月窗只渲染 `capsuleTitle`；`capsuleContent`（副文案）不会出现在弦月窗。
> 因此再做折叠：非 `PICK_UP` 事件且主副文案都存在、`primary + " · " + secondary` 不超过
> `LiveWindowPayload.MAX_CAPSULE_TITLE_LEN` 时合并进 `capsuleTitle`，否则保留主文案不动（不截断任何一半）。
> **预算值后来被纠正**：最初沿用 ColorOS 的 20 字上限，用户指出华为弦月窗支持文字滚动 → 现已提高到 120，详见 §3.18。
> 原样例 `骑手已取餐 · 预计 12:30 送达` 的真机显示已由用户复测确认（2026-12-27 11:05：「现在可以了」）。
> 至此弦月窗问题闭环：`param_island` → `capsuleTitle`（主副折叠，长文案由手表滚动）。
> `0.80.0` 之后的这批未发布改动 = HTML 清洗 + 外卖归类 DELIVERY + 胶囊来源/折叠 + 外卖实况测试。

### 3.16 HyperOS 倒计时：数据不在 Provider 里，而在一份设备保护 SharedPreferences

**症状**（用户反馈）：手机时钟倒计时进行时，手表实况窗不显示任何东西。

**根因**：ColorOS 的 `ClockCountdownBridge` 整个不适用于小米时钟——它要求
`com.oplus.alarmclock.timer.TimerFloatingViewService` 等符号（`ClockTimerSymbolResolver` 在 HyperOS 返回 null），
并且读 `content://com.coloros.alarmclock.alarmclock/timer_schedule`。`AlarmObserverInstaller` 的
HyperOS 分支（`installHyperOsClock`）只装了闹钟桥，**从未创建计时桥**。
另外 `TimerCards` 把包名写死 `com.coloros.alarmclock`，而 `LiveWindowWire.fromIntent` 校验
`TargetProfile.CLOCK.packageName.equals(pkg)`（HyperOS=com.android.deskclock），关闭卡片也曾用错包名。

**取证（反编译小米时钟 18.28.0，`com.android.deskclock` 未混淆）**：

- `TimerDao.queryTimer(Context)` 并不走 ContentProvider：直接读
  `FBEUtil.getDefaultSharedPreferences(ctx)` 的四个 key，组成 `MatrixCursor`：
  `timestate`(int) / `endtime`(long) / `duration`(long) / `timerremained`(long)。
- `FBEUtil.getDefaultSharedPreferences` = `PreferenceManager.getDefaultSharedPreferences(createDeviceProtectedStorageContext(ctx))`
  → 文件 `/data/user_de/0/com.android.deskclock/shared_prefs/com.android.deskclock_preferences.xml`。
- `saveTimer` 写入上述 4 个 key + `timer_type`/`alert_mute`/`KeepScreen` 等；`TimerService.pauseTimer`
  证实：暂停时先算 `remain = timer.getTime() - System.currentTimeMillis()`，再写 `timerremained`。
- `Timer` 状态常量：`STATE_STOP=0 / STATE_RUNNING=1 / STATE_PAUSE=2 / STATE_TIME_OFF=3`（响铃态）。
- `endtime` 是**墙钟 epoch 毫秒**（`getTime()` 与 `System.currentTimeMillis()` 比较），`duration`/`timerremained` 毫秒。

**修复**：

- 纯 Java `HyperOsTimerState`：`Raw(state,endTimeWall,duration,remained)` → `Countdown`。
  RUNNING：`remaining = endtime - nowWall`，`value = nowElapsed + remaining`（现有 Countdown 用 elapsed 截止点）；
  PAUSED：`value = clamp(timerremained, 0, duration)`；STOP/TIME_OFF/已过期/无效 → null。
  `TIMER_ID = 1`（小米只有一个计时）；`firstStart` 由桥接生成的稳定 run token 充当（存模块私有 prefs
  `...hyperos_timer_v1` 的 `run_token`，跨进程存活；离开活动态即清除）。
- `HyperOsTimerBridge`（@RequiresApi(34)，运行在时钟进程）：
  - prefs 用反射调 `FBEUtil.getDefaultSharedPreferences(app)` 取得，失败回退
    `createDeviceProtectedStorageContext().getSharedPreferences(pkg+"_preferences", MODE_PRIVATE)`。
  - 注册 `OnSharedPreferenceChangeListener`（四个 key），**80ms 去抖**（一次操作会连续写多个 key；
    未去抖时首帧会 CREATE+UPDATE×2）。`worker.postDelayed` + `removeCallbacks`。
  - 活动期间按 `TimerCards.nextUpdate()` 调度 tick 刷新剩余/进度；空闲零轮询。
  - 监听 `DailyAlarmWire.HEALTH_READY`（SenderVerifier 校验后 `refresh(replay=true)`）做健康重连重放。
  - 受既有开关 `countdown_enabled` + `countdown_live_window_enabled` 控制；关闭时 `reconcile(List.of())` 发 CLOSE。
- `AlarmObserverInstaller.installHyperOsClock` 末尾创建并 `install()`；失败只记事件不影响闹钟桥；
  `isBusy()`/`close()` 已纳入 `hyperOsTimer`。
- `TimerCards` 包名参数化：`new TimerCards(clockPackage)`，`close(key, pkg)`；健康侧
  `HealthLiveWindowBridge` 的两处 `TimerCards.close(key)` 改传 `TargetProfile.CLOCK.packageName`。
- `TimerCards.format`：`capsuleTitle` 由泛泛的「倒计时」改为 `"倒计时 · " + capsule`（超过 `MAX_CAPSULE_TITLE_LEN` 则退回「倒计时」），
  因为弦月窗只显示 `capsuleTitle`——否则弦月窗只会显示「倒计时」三个字。暂停时为「倒计时 · 已暂停」。
- 诊断事件 `HYPEROS_TIMER_READY / HYPEROS_TIMER_UNAVAILABLE / HYPEROS_TIMER_CARD` 已加白名单+测试。

**真机验证**（Redmi K90 Pro Max，小米时钟设 1 分钟计时）：

```
14:16:04 HYPEROS_TIMER_READY
14:17:51.978 HYPEROS_TIMER_CARD op=CREATE
14:17:51.987 HEALTH_LIVE_DISPATCH source=CLOCK_TIMER live_op=CREATE live_event=PICK_UP mode=START_SERVICE
14:18:22.003 HYPEROS_TIMER_CARD op=UPDATE   (+30s)
14:18:22.012 HEALTH_LIVE_DISPATCH ... UPDATE ... START_SERVICE
14:18:51.912 HYPEROS_TIMER_CARD op=CLOSE    (+60s)
14:18:51.919 HEALTH_LIVE_DISPATCH ... CLOSE ... START_SERVICE
```

**边界**：暂停/恢复依赖小米写 prefs 的实测行为（pause 写 timerremained；resume 应重算 endtime）——暂停态单测已覆盖
转换逻辑，真机暂停未单独点验。到点响铃的手表强提醒已实现（见下「到点提示」）。

**补充：进度不实时（用户反馈）→ 逐秒刷新模式**

用户实测第一版后反馈「实况通知显示了，但没有实时更新倒计时进度」。原因：`TimerCards` 原本
**刻意低频**——≥2 分钟每 60s、30–120s 每 30s、最后 30s 只推一次——且文案是「不走的语义」
（预计 HH:mm 结束 / 剩 N 分钟），进度条自然长时间不动。

修复：`TimerCards` 增加 `ticking` 模式（`new TimerCards(pkg, true)`，仅 HyperOS 桥接使用；ColorOS 默认 false 不变）：

- RUNNING 时每 1 秒调度一次（`TICK_INTERVAL_MS = 1000`，到点前的最后一个 tick 正好落在截止时刻 → close）；
- 文案改为会走的读数：text = `剩 mm:ss · 预计 HH:mm 结束`（**含秒的倒计时**），capsule = `剩 mm:ss`，
  capsuleTitle = `倒计时 · 剩 mm:ss`（弦月窗也能逐秒跳）；≥1 小时用 `h:mm:ss`；
- 暂停态不变：`已暂停 · 剩余 mm:ss` / capsuleTitle `倒计时 · 已暂停`；
- 进度整数 percent 仍按原公式（25→26 每 1–2 秒动一格，取决于 duration），秒级文字保证每秒可见变化。

测试：`tickingModeRefreshesEverySecondWhileRunning`（+999ms 无更新、+1000ms UPDATE 文案 01:29、+2000ms 进度 26、
到截止点 CLOSE）、`tickingModeShowsHoursWhenNeeded`；旧 `TimerCardsTest` 仍验证 ColorOS 低频 cadence 未变。
全量 **638 tests / 0 failures**。真机已重装并重启时钟/健康（`HYPEROS_TIMER_READY` 可见）。

**真机复测（用户确认）**：手表上进度条与显示逐秒更新。日志实测 20 秒预设：
`CREATE 15:02:03.556` → 每秒一条 `HYPEROS_TIMER_CARD op=UPDATE`（15:02:04.557、05.560、06.562…）
→ `CLOSE 15:02:23.479`，健康侧对应 `HEALTH_LIVE_DISPATCH … START_SERVICE`。

### 3.17 倒计时到点：手表强提醒（复用 DailyAlarmWire / TimerRing 通道）

用户问「倒计时结束时手表上是否应该有提示」——第一版只发了实况卡 CLOSE，没有提示。现已实现：

**取证（小米时钟 18.28.0，真机 + 反汇编）**：

- 到点后 `timestate` 直接回到 `0`（不是稳定的 3），所以 prefs 判断不了「正在响铃」；但到点瞬间系统日志：
  `AlarmManager MSG_REPORT_ACTIVE statsTag=*walarm*:com.android.deskclock.TIMER_ALERT`
  → `ActivityManager Background started FGS … cmp=com.android.deskclock/.alarm.alert.AlarmService`
  → `DC:AlarmService: action: com.android.deskclock.TIMER_ALERT / coming timer / start AlarmService#play`
  → `DC:TimerPlaybackDelegate: Play ringtone via TimerPlaybackDelegate.`（手机真的在响）。
- 停铃：`com.android.deskclock.util.AlarmHelper.dismissTimer(Context)` 是 **public static void**；
  语音助手/通知栏停止都走它（`am broadcast -a action.timer_dismiss -p com.android.deskclock` 实测会触发
  `DC:AlarmHelper: sendBroadcast com.android.deskclock.ALERT_UI_DISMISS` → AlarmService onDestroy → 停铃）。
- 另有 `action.timer_continue` 等给 TimerService$1 动态广播接收器；`TimerService.pauseTimer` 写 timerremained。

**实现（`HyperOsTimerBridge` 内）**：

- 用 `installer.observe` 挂两个 after-hook（都走既有 Hook 生命周期，不用另建 Xposed 入口）：
  - `timer.hyperos.ring_start`：`AlarmService.onStartCommand(Intent,int,int)`（public，`Intent.class,int.class,int.class`），
    `intent.getAction() == "com.android.deskclock.TIMER_ALERT"` → `worker.post(onRingStarted)`。
  - `timer.hyperos.ring_end`：`AlarmHelper.dismissTimer(Context)` → `worker.post(finishRing("PHONE_DISMISSED"))`。
  - 反射持有同一个 `dismissTimer` Method 作 `nativeDismiss`；解析失败记 `HYPEROS_TIMER_ALERT_UNAVAILABLE`（已加白名单）。
- `onRingStarted`：若 `alertEnabled`（仅 `countdown_enabled` 总开关 + SenderVerifier，**不要求开启实况窗**）
  → `TimerRing.start(1, elapsed, wall, elapsed)` 生成 UUID run + reminder（0x3xxxxxxx）→
  `DailyAlarmWire.OPEN` 给 HEALTH：`TimerRing.TYPE_EXTRA="reminderKind"="TIMER"`、`run`、`reminder`、`at`、`elapsed`、
  `title="倒计时"`、`snoozeMinutes=HuaweiReminderService.SNOOZE_MINUTES`（5）、
  `openIdentifier=HuaweiReminderService.dailyIdentifier(run, reminder, 1)`。
  ⚠️ **`snoozeMinutes` 必须非 0**：`HuaweiReminderService.openIntent` 只在 `PhoneRingWire.validSnooze()` 时写
  `snooze_delay`；给 0 时字段缺失，华为把提醒降级为普通通知——用户实测手表只有实况卡关闭、不震动。
  与 §3.5 闹钟是同一个坑。改回 5 后华为才按强提醒下发（`R_ExternalPhoneService: sendAlarmToDevice`）。
  设置 `ring`、`ringActionTaken=false`、`ringDurationMs=prefs.duration`，`worker.postDelayed(ringTimeout,
  MAX_WINDOW=10min)` 兜底 END。重复的 TIMER_ALERT 启动在 `ring != null` 时忽略。
- 手表回传：注册 `DailyAlarmWire.STATUS`（同一 receiver，同样 SenderVerifier + registered-only 校验）。
  - `kind=="DISMISS"` 且 `ring.event.accepts(type,run,reminder,at,seen,now,monotonic)` → `nativeDismiss.invoke(null, app)`
    → `HYPEROS_TIMER_ACTION kind=DISMISS` → `finishRing("WATCH_DISMISS")`。
  - `kind=="SNOOZE"` → 同样先 `nativeDismiss.invoke(null, app)` 停手机铃声 →
    `HYPEROS_TIMER_ACTION kind=SNOOZE duration_ms=…` → `finishRing("WATCH_SNOOZE")` → `startCountdown(duration)`。
- 延后时长：`settings.isTimerRestartEnabled()`（UI「表端延后改为再次计时」）开启且 `ringDurationMs>0` → **原时长**；
  否则默认 `HuaweiReminderService.SNOOZE_MINUTES * 60_000 = 300000`（**5 分钟**）。`ringDurationMs` 在 onRingStarted
  时从 prefs `duration` 读取（到点后 duration 仍保留原值）。
- `startCountdown(durationMs)`：`app.startService(new Intent().setComponent(new ComponentName(pkg,
  "com.android.deskclock.timer.TimerService")).putExtra("timer.intent.extra", ms).putExtra("timer.intent.extra.duration", ms))`。
  反编译 `TimerService.onStartCommand` 证实：有 `timer.intent.extra` 即取该 long 为剩余毫秒，
  `time = System.currentTimeMillis() + extra`、`remain=extra`、`duration=extra.duration?:extra`、label 取
  `action.timer_name`，随后 `startTimer(Timer)`——与用户点开始等价。成功记 `HYPEROS_TIMER_RESTART duration_ms=…`。
- `finishRing(reason)`：清 `ring`、取消 timeout、发 `DailyAlarmWire.END`（同 run/reminder/type + `closeWatch=true`）
  → `HYPEROS_TIMER_RING_END reason=…`。触发原因：`PHONE_DISMISSED`（hook）、`WATCH_DISMISS`、`WATCH_SNOOZE`、`TIMEOUT`、
  `DISABLED`（关总开关）、`CLOSED`（模块关闭）。
- `HEALTH_READY` 重放：实况卡仍 replay；若 `ring != null` 且在 `MAX_WINDOW` 内 → 重新 `openRing()`。
- `busy()` 在 `ring != null` 时也返回 true。

**真机验证一**（20 秒预设，`snoozeMinutes=0` 的旧版；手机端停止）：日志只有 `HYPEROS_TIMER_RING`、
`DAILY_HEALTH_OUTBOUND` 与停铃后的 `DAILY_HEALTH_CLOSE_OUTBOUND`；华为降级为普通通知，手表不震动。

**真机验证二**（改成 `snoozeMinutes=5` 后，20 秒预设；日志 + 用户实际在手表上按了「延后」）：

```
15:27:34.162 HYPEROS_TIMER_CARD op=CREATE
            … 每秒 HYPEROS_TIMER_CARD op=UPDATE …
15:27:54.085 HYPEROS_TIMER_CARD op=CLOSE
15:27:54.100 HYPEROS_TIMER_RING
15:27:54.117 DAILY_HEALTH_SENT / SERVICE_RECEIVED / OUTBOUND source=CLOCK
15:27:54.117 R_ExternalPhoneService: … sendAlarmToDevice isSendClockToDevice = true
15:27:58.917 DAILY_HEALTH_SNOOZE source=CLOCK           ← 手表回传 SNOOZE（证明强提醒已响并被操作）
15:27:58.922 HYPEROS_TIMER_ACTION kind=SNOOZE duration_ms=300000
15:27:58.922 HYPEROS_TIMER_RING_END reason=WATCH_SNOOZE
15:27:58.923 HYPEROS_TIMER_RESTART duration_ms=300000
15:27:58.932 DAILY_HEALTH_CLOSE_OUTBOUND source=CLOCK
15:27:59.011 HYPEROS_TIMER_CARD op=CREATE                ← 新的 5 分钟计时卡片
（系统）ActivityManager Background started FGS … cmp=com.android.deskclock/.timer.TimerService (has extras)
（prefs）timestate=1 duration=300000 timerremained=300000 endtime=1798356778927
（清理测试）am broadcast -a action.timer_cancel -p com.android.deskclock → 15:28:12.720 CARD op=CLOSE，timestate=0
```

手机端停铃（`am broadcast -a action.timer_dismiss` 或 `AlarmHelper.dismissTimer`）此前也已验证：
`HYPEROS_TIMER_RING_END reason=PHONE_DISMISSED` → `DAILY_HEALTH_CLOSE_OUTBOUND` → AlarmService onDestroy。

**已验证 / 边界**：
- ✅ 到点强提醒：手表震动/响铃并被实际操作（SNOOZE 回传）；✅ 表端延后 → 停手机铃 + 重开 5 分钟计时
  （`duration_ms=300000`，小米原生 `timestate=1`、卡片重建）；✅ 手机端停铃 → `PHONE_DISMISSED` → 手表收提醒。
- 表端「关闭（DISMISS）」已于 2026-12-27 23:05 真机点验通过（`HYPEROS_TIMER_ACTION kind=DISMISS` → `HYPEROS_TIMER_RING_END reason=WATCH_DISMISS`）。
- 延后**原时长**分支（设置「表端延后改为再次计时」开启）未单独真机点验（当前该开关为关，走了默认 5 分钟）。
- 若响铃经非 `dismissTimer` 的路径结束（异常中断），`ring` 可能保留到 10 分钟超时兜底。

### 3.18 弦月窗长文案：可滚动，最终上限 32 字（20 → 120 → 32）

用户纠正：「手表上的弦月窗是支持文字滚动显示的」。此前 HANDOFF/回复里「弦月窗单行静态、不滚动」的结论**有误**：
华为 WATCH 5 的弦月窗是**单行滚动**显示 `capsuleTitle`；而模块一直把 `capsuleTitle` 在发送前截到 20 字
（`MAX_CAPSULE_TITLE_LEN=20`，来自 0.54.0 移植的 ColorOS SmartEdge 编解码），手表永远收不到需要滚动的长文案。

先改成 120 后，用户进一步决定：「还是设置文字长度上限吧，弦月窗也不适合显示太长的消息」→ **最终定为 32 字**。

最终规则：

- `LiveWindowPayload`：`MAX_CAPSULE_TITLE_LEN = 32`（public），`MAX_CAPSULE_CONTENT_LEN = 32`。
  20 太紧（截掉正常的 27 字句子、也藏掉了滚动）；120 太宽（整段话在手腕上一直爬）。32 能完整容纳回归样例
  27/25 字，又把滚动时长控制在「一眼能看完」的范围。超出 32 由 `sanitizeText` 硬截到 32 字（不加省略号）；
  完整内容仍在卡片 `title`（48）/`text`（120）里。`PICK_UP` 的 `compactPickupCapsule` 独立仍按 20 half-cells（10 格）压缩。
- `HyperOsFocusParser.joinCapsule`：主副文案 `primary + " · " + secondary` 合计 ≤32 才折叠进 `capsuleTitle`；
  超过则只保留主文案（两半都不截断，`capsuleContent` 仍单独存副文案并被自己的 32 字上限约束）。
  **brandOnly 分支不折叠**（`foldCapsule=false`）——正文提升为主文案后，副文案是被降级的品牌，滚过品牌名没有意义。
- `TimerCards.format` 逻辑不变（`倒计时 · 剩 00:45` 等本来就在预算内）。
- 回归样例：`LiveTestScenarios` 外卖测试弦月窗保持 27/25 字长文——
  第一段 `骑手已取餐，预计 12:30 送达 · 请保持电话畅通`（27 字），
  更新 `骑手即将送达，请准备取餐 · 预计 2 分钟内到达`（25 字）；两者都在 32 内，可验证滚动。

测试（**642 tests / 0 failures**）：

- `longPhoneIslandWordingIsKeptWholeForTheScrollingCrescent`：27 字完整、>20 且 ≤32；
- `longStatusWithoutIslandBecomesTheScrollingCapsuleTitle`：无 island 的 25 字状态完整上弦月窗，品牌不折入；
- `foldingThatWouldExceedTheCapsuleBudgetKeepsThePrimaryLineOnly`：17+3+16=36>32 → 只留 17 字主文案，副文案原样在 capsuleContent；
- `oversizedCapsuleTitleIsClippedAtTheLengthBudget`：34 字主文案被截为前 32 字，`card.text()` 仍保留完整 34 字；
- `secondaryCapsuleTextIsDroppedWhenFoldingWouldExceedTheBudget`：252 字副文案 → capsuleContent 截为前 32 字，主文案保留；
- `LiveTestScenariosTest` 断言两段 >20 且 ≤32、完整进 wire JSON。

真机日志（120 版触发，样例文案与 32 版相同）：应用 → 应用与诊断 → 状态与诊断 → 功能测试 → 外卖实况测试（模拟淘宝）→
`15:48:48.307 CREATE / 15:48:54.311 UPDATE / 15:49:02.308 CLOSE` 均送达。
32 字上限的截断行为由 JVM 单测锁定；**真实超过 32 字的系统消息在手表上被截短的实际观感、以及 27 字长句滚动效果未由我目视确认**。

### 3.19 应用内更新「下完不装、反复下载」——调试签名版无法覆盖正式版

**症状**（用户反馈，v0.82.0 发布后）：检查更新 → 下载完成后没有弹出系统安装器，反而一次次从头下载。

**根因**：开发期间我们用 `adb install -r app-debug.apk` 装的调试包是 **Android debug 签名**（证书 SHA-256
`be6036…`），而 GitHub Release 资产由 CI 用 `release.jks` 签的**正式签名**（`dfb942…`）。
`AppUpdater.downloadReleaseApk` 下载完整包并做完 SHA/签名校验后，`verifyDownloadedApkSignature` 发现
安装包签名与已安装版本不同，抛 `IOException("安装包签名与当前版本不一致")`。但外层 `for (candidate : candidates)`
把这个异常当普通节点失败吞掉，删掉 `.part` 后换下一个节点**重新下载整包**；候选是 5 个 CDN + GitHub 直连共 **6 个**，
于是整包下 6 遍，最后才 ERROR。任何调试版/自签名版都不可能应用内覆盖官方正式版（Android 签名校验本身也禁止），
设备上后来变成 release 签名的 0.82.0 是手动装的正式 APK，不是更新器装的。正式版用户（安装签名=官方签名）不受影响。

**修复**：

- `ReleaseUpdateModel` 新增 `OFFICIAL_SIGNER_SHA256 = dfb942…`（官方 release 证书指纹）、
  `DEBUG_BUILD_UPDATE_MESSAGE`、`NON_OFFICIAL_INSTALL_MESSAGE`、`UNOFFICIAL_ARCHIVE_MESSAGE`。
- `AppUpdater`：
  - 新增 `NonRetryableUpdateException`；候选循环单独捕获它并**立即抛出**，不再换节点重下。
  - `verifyDownloadedApkSignature` 两级判定：先要求下载包签名包含官方指纹（否则视为可疑镜像，可重试下一节点）；
    再要求已安装版本也包含官方指纹——不满足说明当前是调试/自签名安装，下载的是真官方包也装不上，
    抛 `NonRetryableUpdateException(NON_OFFICIAL_INSTALL_MESSAGE)`，一次下载后立即给出可操作提示。
- `WatchLinkController.downloadAndInstallUpdate`：`BuildConfig.DEBUG` 时在开始下载前直接置
  `AppUpdateStatus.ERROR` + 提示（先导出备份、卸载调试版、从 Releases 安装正式版），完全避免空下载。
- 测试：`ReleaseContractTest.updaterPinsTheOfficialReleaseSignerAndExplainsSignatureSkips` 锁定指纹与文案；
  全量 **643 tests / 0 failures**。

**真机验证（2026-12-27 18:44，用户确认）**：从官方签名的 0.82.0（175）经应用内「检查更新」升级到 0.82.1（176），
只下载一次、正常调起系统安装器并安装成功；用户反馈「可以正常应用内更新了」。设备核对 `versionName=0.82.1 / versionCode=176`，
`lastUpdateTime=18:44:30`，签名保持官方证书 `dfb942…`。0.82.1 由此闭环。

**注意**：官方正式版（release 签名）的应用内更新路径逻辑不变；固定指纹只接受本仓库官方证书签的 APK。
以后若轮换发布密钥，必须同步更新 `OFFICIAL_SIGNER_SHA256`。

### 3.20 「方向锁定被自动解除」——真凶是 adb `monkey`，不是模块

**症状**（用户多次反馈）：用着用着发现控制中心的「方向锁定」被关掉了，怀疑和模块有关。

**排查过程**：模块源码无任何 rotation/orientation API；LSPosed 作用域只有 deskclock/calendar/settings/health，
不在 SystemUI/system_server；模块唯一写系统设置的是睡眠自动关屏的 `SCREEN_OFF_TIMEOUT`，且近期未触发。
在设备上放了一个只读监视脚本（每 1s `settings get system accelerometer_rotation[_inner]`，每 5s 记录
WindowManager `mUserRotationMode`）。抓到的解锁记录：`15:47:21 outer=0→1`、`18:50:03 outer=0→1`、`18:51:28`、`18:51:44`。

**对照实验（2026-12-27 18:50–18:52）**：

1. `settings put system accelerometer_rotation 0` + `_inner 0` → `USER_ROTATION_LOCKED`。
2. `am force-stop com.huawei.health` + `am start -n com.huawei.health/com.huawei.health.MainActivity`（**不用 monkey**）
   → 6 秒后仍是 `outer=0 inner=0`、`USER_ROTATION_LOCKED`。
3. 单独运行 `adb shell monkey -p com.huawei.health -c android.intent.category.LAUNCHER 1`
   → **立刻变 `outer=1 inner=1`、`USER_ROTATION_FREE`**。换 `monkey -p com.android.deskclock ... 1` 同样。
   logcat：`18:51:27.997 Monkey: Events injected: 1`，`.998 SettingsProvider … accelerometer_rotation`（外/内各写一次）。
4. 之前 15:47:21 等所有解锁时刻，都对应我们调试时用 `monkey -p … -c LAUNCHER 1` 启动宿主包的时刻。

**结论**：这是 HyperOS 上 **`adb shell monkey` 的行为**（Monkey 注入/预备动作会清掉方向锁定），与 HyperWatchLink、
华为健康无关。用户设备 18:49 看到的解锁状态是此前调试残留。**以后在真机上冷启动测试请改用
`am start -n 包/Activity`（或手动点图标），不要用 `monkey`**，否则会反复破坏用户的旋转锁定。
已把设备恢复为 `accelerometer_rotation=0`、`_inner=0`、`USER_ROTATION_LOCKED` 并清理监视脚本。无模块代码改动。

### 3.21 0.82.2 代码审查与稳定性优化

全面 review 后修复了一批功能边界、IO 刷屏与资源管理问题（单测增至 **647 tests / 0 failures**）：

- **焦点通知关闭键不匹配**：`HealthDaemonLiveBridge` 将 `activeKeys` 改为 `Map<String, String>` 记录 `sbn.getKey() -> stableKey`，修复 `focus:` 卡片在通知移除时按 `daemon:` 关不掉的僵尸卡片问题。
- **HyperOS 专注模式静默**：`PhoneModeObserver.refreshDnd()` 在 HyperOS 上同步调用 `refreshFocus()`，修复 `focusActive` 停留在启动初值的问题。
- **小组件与磁贴**：`WatchBatteryWidget` 改用 `goAsync()` + 防重入守卫，刷新后同步触发 `WatchBatteryTileService.requestUpdate()`；移除 Manifest 中多余的 `REFRESH` intent-filter。
- **倒计时日志与磁盘 IO**：`HyperOsTimerBridge` 与 `HealthLiveWindowBridge` 跳过 1Hz 倒计时 `UPDATE` 落盘，避免 2 分钟洗空 120 行日志；`DiagnosticJournal` 增加 500ms 批量防抖刷盘；补全 `HYPEROS_TIMER_RESTART` 与 `op=/kind=/reason=` 白名单字段。
- **其他**：修复 `HyperOsClockBridge` DISMISS 异常误判、`TargetProfile` UNKNOWN ROM `supported()`、热重载 `ClockEarlyCapture` 守卫、`HyperOsDeliveryPipeline` 线程池关闭、`WatchLinkController` 导入备份有界读取防 OOM、`AppUpdater` 下载前签名校验与分片魔数、`SettingsBackup` 稳定键序、CI `apksigner` 失败中止与 tag/version 校验；删除未使用的 `HyperOsAlarmInventory`。
- 真机验证（2026-12-27 23:05）：覆盖安装后热重载正常；15s 倒计时仅记 `CREATE`/`CLOSE` 零 `UPDATE` 刷屏，表端 `WATCH_DISMISS` 闭环通过。

### 3.22 手表接听微信语音来电：自管理 Telecom + HFP（Phase 1 已真机验证）

**思路（iOS CallKit 的 Android 对应物）**：微信语音是 VoIP，不给系统 Telecom；把来电以一个
`CAPABILITY_SELF_MANAGED` 的 `ConnectionService` 上报给 Telecom，Telecom 会通过
`BluetoothInCallService` 把来电状态发给已配对的 HFP 设备（华为手表），手表按键从
HFP 回传到 `Connection` 的 `onAnswer()` / `onReject()` / `onDisconnect()`，接通后 Telecom
把音频路由切到该 HFP 设备。

**Phase 1 PoC（2026-12-30，Redmi K90 Pro Max / HyperOS / HUAWEI WATCH 5-925，真机已验证）**：

- 假来电：`TelecomManager.addNewIncomingCall()` → `CallsManager NEW->RINGING, selfMgd=true`；
  系统自动拉起此前未连接的 `HUAWEI WATCH 5-925` HFP（`Connected count 1`）。
- HFP 向手表发 `RING` / `clcc`（`callState=4 ringingType=129`），用户在手表看到系统来电界面。
- 手表拒接：`EVENT_TYPE_HANGUP_CALL[5]` → `BluetoothInCallService.hangupCall` →
  `WatchLinkCallPoc: CONN onReject`，Connection 进入 DISCONNECTED。
- 手表接听：`CONN onAnswer` → `STATE_ACTIVE`；约 0.2s 后
  `onCallAudioStateChanged route=BLUETOOTH, activeBluetoothDevice=[HUAWEI WATCH 5-925]`。
- 结论：手表来电界面、接听/拒接回传、通话音频路由三项全部打通；**真实微信音频是否走 SCO 仍待联调**。

**Phase 2 已写代码（Hook 微信进程；本地编译/单测通过，尚未在真机验证）**：

- `call/WechatCallWire.java`：两条认证 IPC。
  1. Health `:DaemonService` → 本应用：显式组件广播 `ACTION_EVENT`，接收器校验 OS 提供的
     `getSentFromUid()` == 已安装 Huawei Health UID、`getSentFromPackage()` == `com.huawei.health`，并校验 15s 新鲜度；
  2. 本应用 → 微信主进程：`ACTION_COMMAND` 带模块签名权限
     `io.github.wenhelinlu.hyperwatchlink.permission.CONTROL_RINGING`，且在微信进程内再次校验
     `getSentFromUid()` == 模块应用 UID、`getSentFromPackage()` == 本应用包名。
- `call/WechatCallEventReceiver.java`：manifest 导出的唤醒入口（发送方不是 Health 则拒绝）；
  `state=RINGING` → `WatchLinkCallHub.startIncoming()`，`state=ENDED` → `onWechatEnded()`。
- `call/WatchLinkCallHub.java` + `call/WatchLinkCallService.java`：正式化 self-managed 通话。
  PhoneAccount id `watchlink-wechat`（首次注册时清理旧 `watchlink-wechat-poc`），label `微信语音`。
  `Connection.onAnswer()` → 发 `ACCEPT` 给微信并 `setActive()`；`onReject()` → 发 `REJECT`；
  `onDisconnect()` → 发 `HANGUP`；微信通知消失走 `onWechatEnded()` 本地静默断开（不向微信回发挂断）。
- `xposed/WechatCallNotificationBridge.java`：挂在 `HealthDaemonLiveBridge` 的
  `onNotificationPosted/onNotificationRemoved` 上，只认 `com.tencent.mm` + `Notification.category == "call"`，
  按通知 key 聚合存在性并做 450ms 去抖，合并「来电通知被移除→接通通知重发」的间隙；
  首次出现发 `RINGING`，全部消失发 `ENDED`。该监听独立于微信静默接管开关，不改动现有普通消息链路。
- `xposed/WechatCallBridge.java`：微信 8.0.69 (3022) `classes13.dex` 内的已有蓝牙快捷接听入口：
  反射构造 `com.tencent.mm.autogen.events.ShortcutVoipControllerEvent`，设置其 public final 字段
  `g`（`Llm/mu;`）的 public int 字段 `a`：`1=ANSWER_CALL`、`2=HANGUP_CALL`，调用 public `e()Z`
  发布到微信事件总线。`NewVoipMgr$14` 已监听该事件，operation 1 最终走 `d0.g0()Z`（接听），
  operation 2 按状态走 `d0.y0/j0/s0`（拒接/挂断）。**发布事件前必须先把 `tm4.f.f`（public static
  volatile boolean）置为 true**；这是微信 `IPCSyncInvokeTask_AnswerVoIP/HangupVoIP` 自身也做的事。
  漏掉时 `NewVoipMgr$14` 在两个分支都会打 `current has not broadcast coming message, not allow to
  response accept/reject` 并静默返回（真机实测：手表拒接后微信仍振铃到超时）。未触碰微信 UI 或音频栈。
- `WatchLinkModule`：只对 `hostPackage == processName == com.tencent.mm` 安装微信桥；
  `onPackageReady` 在 `HostApplicationReady.observe` 后注册动态接收器。微信桥不参与热重载，
  模块更新后需重启微信主进程。`ModuleScope.requestAll()` 现在会在微信已安装时把 `com.tencent.mm`
  加入作用域申请列表；**还必须在 `app/src/main/resources/META-INF/xposed/scope.list` 加一行
  `com.tencent.mm`**（`module.prop` 是 `staticScope=true`，LSPosed 管理器只列出 `scope.list`
  里的应用；漏掉这行时模块页只会显示原来的四个推荐应用，根本搜不到微信）。已加入并由 LSPosed 勾选；
  未授权时桥不会加载。
- 诊断事件（均已入 `DiagnosticEvents` 白名单并由测试锁定）：`WECHAT_CALL_BRIDGE_READY/UNAVAILABLE/REJECTED`、
  `WECHAT_CALL_COMMAND/_FAILED`、`WECHAT_CALL_DETECTED/_SEND_FAILED`、`WECHAT_CALL_APP_STATE/_REJECTED`、
  `WECHAT_CALL_TELECOM/_FAILED`。单测基线：**649 tests / 0 failures**（新增通知分类策略与诊断白名单测试）。

**当前状态与下一步（2026-12-30 12:20）**：

- 本地 `assembleRelease` 成功：versionCode 177 / 0.82.2，官方签名 `dfb942…`，含新桥代码。
- 设备在 Phase 1 验证后网络离线（旧地址 192.168.8.100 不可达，新 WiFi 下未能重新建立 ADB），
  因此 **Phase 2 新 APK 尚未安装、微信作用域尚未授权、真实微信来电未联调**。
- 设备恢复步骤：安装 APK → 在 LSPosed 给 `com.tencent.mm` 授权（或应用诊断页「一键申请全部未勾选作用域」）
  → 重启微信主进程 → 确认 logcat `WatchLink: WECHAT_CALL_BRIDGE_READY` → 打真实微信语音来电，依次验证：
  手表弹系统来电界面、拒接驱动微信拒接、接听驱动微信接听、真实微信语音是否从手表 HFP 出声。
- 临时测试设施已清理：导出 `WatchLinkCallPocReceiver` 已移除，`WatchLinkCallPoc` 旧 tag 已统一为
  `WatchLinkCall`。`WatchLinkCallService` 是正式功能组件，保留。
- 微信来电检测目前依赖微信在整通通话期间至少保留一条 `category=call` 的通知；若实测发现接听后
  微信改发非 call 类别通知导致误断，需要把检测扩展到通话中的通知或改为 Hook 微信 VoIP 状态回调。
  **2026-12-30 真机实测更新**：微信 8.0.69 的 `category=call` 通知（id 41）只存在约 233ms，随后由
  `channel=reminder_channel_id`、`FLAG_ONGOING_EVENT` 的前台通知（id 40）接管直到通话结束；因此
  `WechatCallPolicy` 已同时识别 `category=call`、`voip_*` 通道和 ONGOING 的 reminder 通道。
  Health daemon 在 `onListenerConnected` 后还会打 `HEALTH_PURIFY_NOTIFICATION_LISTENER_CONNECTED process=daemon`。

**Health 原生 VoIP 通道实验结论（2026-12-30，已测，探针默认关闭）**：

- 微信 8.0.69 的微信来电推送在 Health `PhoneService` 的 `IntegratedServicesReceiver.a(Bundle, boolean, boolean)`
  中会进入特殊 WeChat 分支：原 bundle `category=call, type=3, voip_type=0, incoming_type=-1`。
  `NotificationPushListener.d` 会设置 `data_extra_send_call_wechat=true`；`IntegratedServicesReceiver.e(Intent)`
  用它作为 `wechatCall` 参数调用 `a()`。
- 在 `a()` 中注入 `voip_type=1`、`incoming_type=8`、`reject_button_key` 后，**真机手表立即显示**
  “`<微信昵称>邀请你语音通话，请前往手机接听`” + **红色拒接按钮**；说明 Health 原生推送能显示昵称并到达手表。
- 但 Health 17.0.10.330 / 17.0.11.310 的 VoIP 推送代码只有 `reject_button_key`、没有接听按钮字段；
  `voip_type=1` + `incoming_type=8` 的手表界面明确是“前往手机接听”，只提供拒接。
- 尝试在 `e(Intent)` 上强制 `data_extra_send_call_wechat=false`、保留 `data_category=call`（含
  `proceed(Object[])`、`replaceExtras`、反射直接调用已 hook 的 `a(Bundle,false,false)` 三种方式）：
  手表均**不再显示**该来电，说明当前 Health 的 WeChat 推送依赖 `wechatCall=true` 分支，且该分支会把类别
  改写为 msg 后按 VoIP 通知下发；无法靠 simple hook 得到绿色接听按钮。
- 临时探针代码已移除（`HealthWechatTakeover` 保持原微信静默接管逻辑，不影响正式 Telecom/HFP 路径）。
  结论：Health 17.0.10/17.0.11 的原生 WeChat VoIP 推送是“来电人名称 + 仅拒接”通道；完整的接听+
  音频要走系统/HFP 或其他系统级集成，单靠 Health hook 当前 APK 不可兼得。

### 3.23 手表来电显示微信联系人昵称（NotifySendData Service 2 / Cmd 1）

- **实现方案**：
  - `WechatCallNotificationBridge` 从微信通知提取 `Notification.EXTRA_CALL_PERSON` 与
    `Notification.EXTRA_CONVERSATION_TITLE`，通过 4 参 `WechatCallPolicy.callerName(...)` 解析联系人昵称
    （过滤 `"微信"` / `"WeChat"` 等泛化名称）。
  - `WatchLinkCallHub` 将 `CALL_ADDRESS` 改为 `"00000000"`（`WatchLinkCallService` 兜底 URI 同步改为
    `"00000000"`），并在来电/接听/结束时发送 `WechatCallWire.ACTION_HEALTH_CALL_META`
    （`RINGING` / `ANSWERED` / `ENDED`）。
  - 新增 `HealthWechatCallBridge`（运行于华为健康 `:PhoneService`）：按唯一参数/返回值签名反射定位
    `NotifySendData`（17.0.10.330 为 `ocp`）与 `PhoneListManager`，发送 `Service 2 / Cmd 1`
    （`msgType = 1 / 13 / 12`，`sendCommand(..., 3)`），并在 `PhoneListManager` 上安装 fail-open 的
    60s 空来电包抑制 Hook（`health.wechat.call.suppress_empty_ring`）。
- **诊断与单测**：`DiagnosticEvents` 新增 `WECHAT_CALL_META_READY/UNAVAILABLE`、`WECHAT_CALL_META`、
  `WECHAT_CALL_META_FAILED` 及 `state=ANSWERED` 白名单；单测基线提升至 **658 tests / 0 failures**。
- **WATCH 5 固件实测规则（4 轮真机验证）**：
  1. `textType=5`（黄页）和 `textType=6`（标记）都会在第一行覆盖 `textType=1`（联系人昵称）。
  2. `13912345678` 会触发手表归属地数据库显示（`江苏常州 移动`）；改用 `"00000000"` 可避免。
  3. `PhoneListManager` 会在响铃约 3s 后补发空来电包覆盖昵称，已由
     `health.wechat.call.suppress_empty_ring` 抑制。
  4. **`textType=7` 必须与 HFP `CALL_ADDRESS`（`"00000000"`）严格一致**；将 `textType=7` 改为
     `"微信语音"` 后，约 1s 后 HFP 连接时手表会丢弃 BLE 昵称并回退显示 `"00000000"`。
- **当前已发布状态（2026-12-30）**：`MsgText(1, "<昵称> 💬")`（`CALLER_BADGE = "\uD83D\uDCAC"`）+
  `MsgText(7, "00000000")`，WATCH 5 实测 Emoji 正常渲染，随 `0.82.4 / 179` 发布。
- **TLV 17 实验结论（已否决）**：`NotifySendData.buildCommand` 第 5 参传入 `"com.tencent.mm"`（TLV 17）后，WATCH 5 仍不显示微信图标，且在手表拒接/挂断后手表会持续震动（`msgType=12` 的 `packageName=null` 无法匹配停止带包名的 `msgType=1` 震动状态机）；已回退为 `null`。
- **HFP 号码实验结论（已否决，2026-12-31）**：分别测试方案 1（`address = null` + `PRESENTATION_UNKNOWN` → `BluetoothInCallService` 发 `type=-1`）与方案 2A（`"WeChat"`），HyperOS `HeadsetStateMachine` 均会将非纯数字或空 VoIP 号码强行改写为 `10000000`，导致 WATCH 5 静默丢弃整通来电不提醒；确认必须保留 `"00000000"`。

### 3.24 锁屏手表接听防误触（WechatCallBridge）

- **方案（纯公开 Android API）**：在 `WechatCallBridge`（微信主进程）内，仅当收到 `CMD_ACCEPT` 且
  `KeyguardManager.isKeyguardLocked() || !PowerManager.isInteractive()` 时开启 6s 保护窗口；
  通过 `Application.ActivityLifecycleCallbacks` 监听 `com.tencent.mm.plugin.voip.ui.*Activity`
  （如 `VideoActivity`），在 `onActivityPostCreated` / `onActivityPostResumed` 中调用
  `setTurnScreenOn(false)`、`setShowWhenLocked(false)`，并清除
  `FLAG_SHOW_WHEN_LOCKED | FLAG_TURN_SCREEN_ON | FLAG_KEEP_SCREEN_ON | FLAG_DISMISS_KEYGUARD`；
  随后延时 `250ms`（若通话页已存在则兜底 `400ms`）调用 `moveTaskToBack(true)`，确保
  `VoipNewForegroundService` 先正常拉起后再将通话页退回锁屏后方；手机解锁、拒接、挂断或退回成功后
  立即解除保护窗口。
- **诊断与验证**：`DiagnosticEvents` 新增 `WECHAT_CALL_LOCK_GUARD` 与
  `WECHAT_CALL_LOCK_GUARD_FAILED`；单测基线 **658 tests / 0 failures**。
  真机实测（Redmi K90 Pro Max，2026-12-30）：`WECHAT_CALL_LOCK_GUARD result=APPLIED`，
  锁屏不暴露通话按钮且手表音频/挂断均正常。注意：`WechatCallBridge` 不参与热重载，
  涉及该文件的模块更新后需重启微信主进程。
- **0.82.5 加固修复（2026-12-31）**：
  - `WechatCallPolicy.isLockSuppressionActive` + `WechatCallBridge` 统一使用
    `keyguardLocked || !interactive` 判定锁屏/息屏保护（修复息屏未上锁时保护不生效），并在解锁且亮屏
    返回 `VideoActivity` 时 best-effort 恢复曾清除的 `FLAG_KEEP_SCREEN_ON`。
  - 新增纯 Java `HealthCallMetaTracker` 并在 `WatchLinkCallHub` / `WatchLinkCallService` 的
    `onWechatEnded`（含 `current == null`）、`onAbort`、`onCreateIncomingConnectionFailed` 上统一
    执行单次 `STATE_ENDED` 兜底清理（真机实测拒接/挂断后无重复 `ENDED`）。
  - 刻意跳过无回执的 `STATE_RINGING` 广播盲目重试，避免向手表重复下发 `msgType=1` 触发二次震动。

### 3.25 小米时钟表端停止/延后同步关闭全屏闹钟界面

- **根因（反编译 `xiaomi-clock-18.28.0.apk` 确认）**：`AlarmHelper.dismissAlarm` / `snoozeAlarm`
  只负责停止铃声/震动、清理通知与更新调度，**不会关闭 `AlarmAlertFullScreenActivity`**；
  小米时钟自身调用方（如 `AlarmService$KlaxonReceiver`、`snoozeOrDismissAlarmByKey`）会另外调用
  `AlarmHelper.notifyToFinishAlertUI(Context)` 发送包内广播 `com.android.deskclock.ALERT_UI_DISMISS`。
- **修复**：`HyperOsClockSymbols` 解析可选方法 `AlarmHelper#notifyToFinishAlertUI(Context)`
  （fail-open）；`HyperOsClockBridge.watchAction` 在 `DISMISS` 与 `SNOOZE` 成功后调用
  `finishAlertUi(app)`（失败时兜底发送同包 `com.android.deskclock.ALERT_UI_DISMISS` 广播）。
- **真机验证（Redmi K90 Pro Max，2026-12-31）**：手表端停止与延后均能同步关闭手机锁屏全屏闹钟界面。

### 3.26 手机接听微信通话时自动退出手表来电并保留手机音频

- **根因**：微信语音/视频来电在手机接听后，常驻通知（id `40`，`reminder_channel_id`）不会刷新或移除，`WatchLinkCallService` 的自管理 Telecom 通话停留在 `STATE_RINGING`，持续占用音频路由并可能被 HFP 切到 `STATE_ACTIVE`（SCO），导致手表呈接通态且语音走手表。
- **修复**：在主应用侧新增 `WechatCallAudioMonitor`（公开 `AudioManager` 播放/录音回调与快照，fail-open，非响铃自动注销），结合 `WechatCallPolicy` 识别活跃语音通话流（`USAGE_VOICE_COMMUNICATION` + `CONTENT_TYPE_SPEECH`/`UNKNOWN` 或 `AudioSource.VOICE_COMMUNICATION`，排除铃声与挂断提示音 `CONTENT_TYPE_SONIFICATION`）。`WatchLinkCallHub` 在 `startIncoming` 前预检并在 `STATE_RINGING` 期间监听，检测到手机已接听即以 `DisconnectCause.ANSWERED_ELSEWHERE` 拆除镜像通话并发送单次 Health `STATE_ENDED`；`WatchLinkCallService.PendingConnection.onAnswer()` 先 `setActive()` 再触发 `onConnectionAnswered` 停掉监听，避免误拆手表接听。`DiagnosticEvents` 补充 `result=PHONE_ANSWERED`。
- **单测与真机验证**：单测基线提升至 **660 tests / 0 failures**；Redmi K90 Pro Max 真机实测（2026-12-31）：手机端接听微信语音/视频时手表立即退出且声音留在手机，手表端接听/音频/锁屏防误触/挂断均正常（无需重启微信）。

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

.\gradlew.bat test                      # 647 个单测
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
