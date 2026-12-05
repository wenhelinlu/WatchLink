# 构建与签名

本仓库是 [wenhelinlu/WatchLink](https://github.com/wenhelinlu/WatchLink) 的独立分支
（HyperWatchLink），增加了 HyperOS 适配。

**应用内更新检查指向本分支自己的 GitHub Releases**，不跟随上游：上游构建没有 HyperOS 宿主
适配器，装上去会静默失去闹钟联动能力。`applicationId` 与原版不同
（`io.github.wenhelinlu.hyperwatchlink`），因此**可与原版共存**。

## 本地构建

```powershell
.\gradlew.bat test              # 单元测试
.\gradlew.bat assembleDebug     # 调试包
.\gradlew.bat assembleRelease   # 发布包（需签名配置，见下）
```

环境：JDK 17、Android SDK（`compileSdk = 37`、`build-tools 36.0.0`、`minSdk = 26`）。

## 签名

签名信息**不写进仓库**。Gradle 按以下顺序查找，任一组齐全即可签名：

1. 仓库根目录的 `keystore.properties`（已在 `.gitignore` 中，适合本地）
2. 环境变量（适合 CI）

| `keystore.properties` | 环境变量 | 含义 |
| --- | --- | --- |
| `storeFile` | `WATCHLINK_STORE_FILE` | 密钥库路径 |
| `storePassword` | `WATCHLINK_STORE_PASSWORD` | 密钥库密码 |
| `keyAlias` | `WATCHLINK_KEY_ALIAS` | 密钥别名 |
| `keyPassword` | `WATCHLINK_KEY_PASSWORD` | 密钥密码 |

`keystore.properties` 示例：

```properties
storeFile=C:/path/to/release.jks
storePassword=****
keyAlias=****
keyPassword=****
```

两者都没有时，`assembleRelease` 会产出**未签名** APK（仍然可用，只是不能覆盖安装已签名的版本）。
仍支持旧的 `-PwatchlinkUseExistingSigner=true` 用 debug 密钥签名本地构建。

> 换签名等于换应用：Android 不允许签名不同的 APK 互相覆盖，必须卸载重装。LSPosed 的作用域
> 绑定在重装后也会丢失，需要重新勾选。

## CI

`.github/workflows/build.yml` 包含两个 job：

- **build**（所有 push / PR）：跑单元测试 + 构建 debug APK，上传测试报告与 APK。
- **release**（tag `v*` push，或手动触发并勾选 `publish`）：构建签名 release APK，
  产出 `WatchLink-<version>.apk` 与 `SHA256SUMS`，并发布为 GitHub Release。

### 发布流程

```bash
# 1. 改版本号（版本名是有意义的：更新器按它比较新旧）
#    app/build.gradle.kts -> versionCode / versionName
# 2. 打 tag 并推送，CI 自动编译 + 签名 + 发布
git tag v0.77.0
git push origin v0.77.0
```

手动发布：Actions → Build and release → Run workflow → 勾选 `publish`。

> ⚠️ **tag 指向当前提交。** 如果先打 tag 再补充修复，tag 仍指向旧提交，CI 会用旧代码构建。
> 移动 tag 需要 `git tag -f v0.77.0 && git push origin v0.77.0 --force`。
> 另外 tag 里写 `v0.77.0` 时，`versionName` 也必须是 `0.77.0`——更新器比较的是
> `versionName`，不是 tag。

### CI 踩过的坑

这些都已修复，但改 CI 时值得留意：

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| `Failed to find package 'tools'` | `setup-android` 的引导调用已被 SDK 仓库移除 | 不再使用该 action，直接用 runner 的 SDK |
| SDK 步骤 0 秒失败、无日志 | `shell: bash` 实为 `bash -eo pipefail`，探测管道返回非零即中止 | 改用 `shell: bash --noprofile --norc {0}` |
| `aapt2: command not found` | `apksigner` 用 find 定位而 `aapt2` 裸调用 | 两者统一从 `build-tools` 最高版本目录解析 |

> ⚠️ **产物命名不能随意改。** 应用内更新器按
> `WatchLink-<version>.apk` 和 `SHA256SUMS` 查找资产（见
> `ReleaseUpdateModel.fallbackApkNamesForTag`）。改名前请同时更新
> `app/src/test/.../ReleaseContractTest.java`，它把 CI 与更新器的契约钉死了。
> 注意资产前缀是 `WatchLink-`，**与应用显示名 HyperWatchLink 无关**。

### 启用 CI 签名

在仓库 `Settings → Secrets and variables → Actions` 添加四个 secret：

| Secret | 内容 |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | 密钥库文件的 Base64 |
| `SIGNING_STORE_PASSWORD` | 密钥库密码 |
| `SIGNING_KEY_ALIAS` | 密钥别名 |
| `SIGNING_KEY_PASSWORD` | 密钥密码 |

生成 Base64（PowerShell）：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\path\to\release.jks"))
```

macOS / Linux：

```bash
base64 -w0 release.jks
```

配置后，release job 会执行 `apksigner verify --print-certs` 打印实际签名指纹，并校验
`applicationId` 是否为 `io.github.wenhelinlu.hyperwatchlink`——更新器只安装同包名的构建，
在这里断言比在用户设备上才发现不匹配要好。

## 注意事项

- `keystore.properties`、`*.jks`、`*.keystore` 均已在 `.gitignore` 中；**不要**用
  `git add -f` 强行提交。
- `INTERNET` / `REQUEST_INSTALL_PACKAGES` 权限仅用于更新检查与安装下载的 APK；模块其余部分
  不做任何联网，也不上传数据。
- **换签名等于换应用**：Android 不允许签名不同的 APK 互相覆盖。签名一旦发布就不要再换，
  否则所有用户都必须卸载重装。
