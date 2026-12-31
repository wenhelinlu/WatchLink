# HyperWatchLink

面向 **Xiaomi HyperOS（小米 / Redmi / POCO）与 ColorOS（一加 / OPPO / realme）↔ 华为手表** 的轻量、零后台 LSPosed 联动模块，补全华为手表与手机之间的常用协同体验。

> 本项目是 [wenhelinlu/WatchLink](https://github.com/wenhelinlu/WatchLink) 的独立分支，增加了
> HyperOS 适配。**应用内更新检查指向本分支自己的 Releases，不跟随上游**——上游构建缺少
> HyperOS 宿主适配器。`applicationId` 与原版不同，因此**可与原版共存**。
> HyperOS 适配细节与已知限制见 [HYPEROS-ADAPTATION.md](HYPEROS-ADAPTATION.md)；
> 构建、签名与发版见 [BUILDING.md](BUILDING.md)。

## 特性

- **零后台运行**：全部开关默认关闭，配置通过 LSPosed `RemotePreferences` 持久化（不支持时回退宿主本地存储）。设置完成后即可关闭应用，重启后由宿主进程直接点对点协同。
- **LSPosed API 102**：支持自动与手动热重载宿主（响铃期间自动延后保护）；联动功能内置 `dexlib2` 动态符号解析与 APK 指纹缓存，自动适配宿主升级。
- **本地优先**：日常运行无后台联网与数据上传，不记录或持久化通知正文、闹钟/日程内容、Wi-Fi 明文密码及设备 MAC。网络权限仅用于手动检查更新与安装下载的 APK。

## 主要功能

### 1. 提醒同步
- **手机闹钟**：系统时钟响铃时通过华为运动健康原生强提醒协议下发手表，支持表端停止或延后反控手机；手机端先停也会同步关闭表端提醒。
- **倒计时**：支持手表实况窗实时显示进度与预计结束时间（HyperOS 与 ColorOS 均已适配），到期触发原生强提醒并支持双端停止，可将表端「延后」映射为按原时长「再次计时」。
- **日历强提醒**：同步系统日历中开启「强提醒」的日程与待办，支持表端停止或延后 5 分钟。

### 2. 实况窗与游戏闪回
- **流体云与实况通知**：将取餐码、外卖配送、打车、地图导航、航班/高铁、快递取件码、电影票及排号进度同步至支持实况窗的华为手表，自动适配弦月窗宽度，静默展示与更新并按需同步应用图标。
- **游戏闪回**：独立同步游戏复活与起飞倒计时，支持自定义提前 `0–300` 秒震动提醒，并在游戏前台静默期间自动放行。

### 3. 通知管理
- **手表静默推送**：提供手机免打扰、手机静默通知、禅定空间（含轻禅定）/专注模式、游戏前台 4 项独立开关，开启后普通通知静默送达手表而不震动。
- **连发防轰炸**：自定义冷却间隔（`1–300` 秒，默认 `10` 秒），窗口内同一应用仅首条震动，后续普通通知自动静默。
- **通知同步清理**：手机划掉、清空或应用撤回通知时，同步清理手表上对应通知。
- **短时断连暂存**：手表短暂断连时于内存中暂存 1 分钟内最多 5 条去重通知（手机已清除的同步移除），重连后仅最新 1 条非静默通知震动，其余静默补发。

### 4. 入睡联动
- 联动手表实时入睡/醒来监测，提供 4 项独立开关：
  - 入睡自动开启手机免打扰 / 醒来自动退出免打扰；
  - 入睡暂停手机媒体播放；
  - 入睡停止短视频与直播（支持内置常见平台与自定义包名，停止后返回桌面并自动息屏）。

### 5. 充电与电量提醒
- **手机提醒手表**：支持 `100%` 完全充满及 ColorOS 自定义充电上限（如 `80% / 85% / 90% / 95%`，自动排除智能充电暂缓与游戏旁路供电），以及 `1%–80%` 自定义低电量提醒（默认 `20%`），遵循静默推送规则。
- **手表提醒手机**：支持 `60%–100%` 自定义充电提醒阈值（默认 `100%`）及 `1%–80%` 自定义低电量提醒（默认 `20%`）。

### 6. 微信语音来电联动
- **表端接听、拒接与挂断**：通过 Android 自管理 Telecom `ConnectionService` + 蓝牙 HFP + 微信主进程快捷接听桥，让华为手表在收到微信语音来电时弹出系统来电界面，支持表端接听（蓝牙通话音频）、拒接与挂断。
- **来电联系人显示**：通过华为运动健康 `:PhoneService` 下发来电元数据，第一行显示 `<昵称> 💬`，第二行使用不触发归属地匹配的占位号 `00000000`（蓝牙栈与手表固件强依赖非空纯数字号码进行关联）。
- **锁屏防误触保护**：手机锁屏或息屏时通过手表接听，自动清除微信通话页的亮屏/锁屏显示标志并将其退回锁屏后方，避免口袋误触挂断或静音，不影响手表通话音频。
- 说明：微信桥运行在 `com.tencent.mm` 主进程，**不参与热重载**，更新模块后需重启一次微信生效。

### 7. 设备、小组件与网络
- **桌面电量小组件与控制中心磁贴**：提供零后台桌面电量环小组件与控制中心电量数字磁贴，点按时通过华为运动健康进程内查询刷新并共享缓存。
- **ColorOS 设备空间**：将华为手表接入设备空间、桌面卡片及控制中心手表磁贴，展示同配色高清手表图标、连接状态、实时电量与充电样式；点击打开原生面板，提供华为运动健康、HyperWatchLink 与蓝牙设置快捷入口。
- **Wi-Fi 同步**：支持手机连入新网络时免 Root 自动下发手表，以及按需通过临时 Root 在内存中批量导入已保存网络（不展示、不保存明文密码，离开页面即清空）。

### 8. 运动健康净化
- 提供 4 项分组开关（默认关闭，支持一键全开）：
  - **释放闲置主进程**：主进程后台空闲且无活跃运动/服务时自动释放；
  - **退后台彻底净化**：切后台、锁屏或划卡后释放主进程与全部辅助进程，后台仅保留 `:PhoneService` 与 `:DaemonService`（进行手机运动记录、固件升级或文件传输时请保持前台）；
  - **关闭监控与启动冗余**：停用性能与 ANR 监控、后台诊断日志上传，跳过广告预加载、海外推送、WebView 预热及自动更新检查；
  - **精简后台周期任务**：暂停手机计步、运动三环提醒与闲置小组件任务，保留手表同步并支持自定义后台云同步（默认 `6` 小时）与账号刷新（默认 `1` 小时）间隔（`1–168` 小时）。
- 全部开启后不影响手表连接、通知与模块联动，运动健康内存占用可压至约 `170–280 MB`。修改开关后需停止华为运动健康生效，建议全部开启后重启手机一次。

### 9. 界面、备份与更新
- 内置 Miuix 与 [COUI](https://github.com/suqi8/coui) 双界面风格，跟随系统深色模式，支持 Android 预测性返回手势。
- **配置备份与恢复**：支持一键导出 JSON 配置到 `Download/HyperWatchLink/`，以及导入恢复（带类型与范围校验、单次原子写入）。
- 内置手动检查更新：从**本分支的 GitHub Releases** 获取新版本，支持国内加速节点下载，安装前自动校验包名、SHA-256 与签名一致。

## 运行要求与作用域

- **系统**：**Xiaomi HyperOS 3 / 4（Android 16 / 17）**，或 **ColorOS 17**（一加 / OPPO / realme，ColorOS 16 请自测）
- **应用与设备**：华为运动健康（`com.huawei.health`）+ 华为手表
- **框架**：支持 Modern Xposed API 101 / 102 的 LSPosed 框架

> 开发与实测环境：Redmi K90 Pro Max（HyperOS 4 / Android 17）、HUAWEI WATCH 5、华为运动健康 `17.0.10.330`、小米时钟 `18.28.0`。
> 上游原始验证环境为 OnePlus PLK110（ColorOS 17）+ HUAWEI WATCH 6 Pro。

模块会按运行时检测到的 ROM 自动选择对应宿主，下表两套包名均已声明；未安装的一侧不会生效：

| 宿主能力 | HyperOS 包名 | ColorOS 包名 | 对应功能 |
| --- | --- | --- | --- |
| 系统时钟 | `com.android.deskclock` | `com.coloros.alarmclock` | 手机闹钟与倒计时双向同步（响铃 / 关闭 / 延后 / 倒计时实况窗） |
| 华为运动健康 | `com.huawei.health` | `com.huawei.health` | 表端通信、通知管理、电量提醒、入睡联动、后台净化 |
| 系统日历 | `com.android.calendar` | `com.coloros.calendar` | 日程强提醒同步（HyperOS 暂不支持，见适配文档） |
| 焦点通知 / 流体云 | 通知 extra，**无需额外作用域** | `com.oplus.pantanal.ums` | 实况窗与游戏闪回同步 |
| 设备空间 | 桌面小组件与控制中心磁贴（**无需额外作用域**） | `com.heytap.mydevices` | 设备空间卡片与控制中心磁贴 |
| 无线设置 | `com.android.settings` | `com.oplus.wirelesssettings` | 新连 Wi-Fi 自动同步（HyperOS 暂不支持） |
| 微信 | `com.tencent.mm` | `com.tencent.mm` | 微信语音来电表端接听 / 拒接 / 挂断与锁屏防误触（可选，更新后需重启微信） |

## 快速开始

1. 安装 HyperWatchLink（`io.github.wenhelinlu.hyperwatchlink`，可与原版 WatchLink 共存）。
2. 在 LSPosed 管理器中启用模块，按需勾选上述作用域（也可在「状态与诊断」中直接申请）。
3. 首次勾选后重启已勾选宿主；后续更新支持自动热重载（也可在「状态与诊断」手动重载，需 API 102）。
4. 打开 HyperWatchLink 按需开启功能，设置完成后关闭应用即可。

> **HyperOS 用户请注意**：华为健康的消息转发依赖进程存活，请在
> 设置 → 应用设置 → 华为运动健康 / HMS Core → 打开「自启动」并将「省电策略」设为「无限制」，
> 否则手表会漏消息（与本模块无关）。详见 [HYPEROS-ADAPTATION.md](HYPEROS-ADAPTATION.md)。

## 工作原理

```text
HyperOS / ColorOS 宿主（时钟 / 日历 / 智慧服务 / 无线设置 / 设备空间 / 微信）
   ▲                                          │
   │ 包名与 UID 校验点对点广播（零 WatchLink 后台进程）│
   │                                          ▼
华为运动健康（:DaemonService / :PhoneService）
   │ 读取 LSPosed RemotePreferences 配置
   │ 进程内直调原生协议（8/9 强提醒 · 5.55.2 实况窗 · 5.2.1 静默通知 · 1/8 电量 · Wi-Fi 同步）
   │ Telecom HFP + Service 2 来电元数据
   ▼
华为手表 ◄── 双向实时联动（停止/延后 · 睡眠状态 · 实时电量）
```

## 本地构建与测试

环境要求：JDK 17、Android SDK（`compileSdk = 37`、`minSdk = 26`、`targetSdk = 37`）。

```sh
# 运行全部 JVM 单元测试
./gradlew test

# 构建 Debug APK
./gradlew assembleDebug

# 构建 Release APK 与 Lint 检查
./gradlew assembleRelease :app:lintRelease
```

签名配置（`keystore.properties` 或环境变量）与 CI 说明见 [BUILDING.md](BUILDING.md)。

## 鸣谢

排名不分先后，感谢以下项目与社区开发者提供的技术参考、工具支持与灵感：

- **Skill**：[hujiayucc/LSPosed-Mod-Dev.skill](https://github.com/hujiayucc/LSPosed-Mod-Dev.skill)
- **酷安** [@虫纸先生爱吃菜](https://www.coolapk.com/u/2513938)
- **酷安** [@Myfyfy](https://www.coolapk.com/u/501644)

### 开源组件

- [libxposed/api](https://github.com/libxposed/api) & [libxposed/service](https://github.com/libxposed/service)（Modern Xposed API 102）
- [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix)（Apache-2.0）
- [suqi8/coui](https://github.com/suqi8/coui)
- [smali-dexlib2](https://github.com/google/smali)（BSD-3-Clause）

## 开源协议

本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。
