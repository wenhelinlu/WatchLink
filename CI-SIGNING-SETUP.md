# CI 签名 Secrets 配置步骤

> 这一步必须在 GitHub 网页上完成，需要你的账号权限。配置完成后，CI 才能产出
> **可安装、可覆盖升级**的签名 APK。

## 为什么必须配

应用内更新在安装前会校验 APK 签名与已安装版本一致。签名不同的包 Android 拒绝覆盖安装，
更新会失败。CI 若没有密钥，产出的 release APK 是**未签名**的，无法安装。

## 四个 Secrets

打开 <https://github.com/wenhelinlu/WatchLink/settings/secrets/actions>

点 **New repository secret**，依次添加：

| Name | Value |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | 见下方生成方法（5912 字符的一整行） |
| `SIGNING_STORE_PASSWORD` | `release-password.txt` 的内容 |
| `SIGNING_KEY_ALIAS` | `nerdcontrol` |
| `SIGNING_KEY_PASSWORD` | 与 store 密码相同 |

### 生成 SIGNING_KEYSTORE_BASE64

已生成到仓库根的 `ci-secrets.tmp`（已 git 忽略），直接复制全部内容：

```powershell
Get-Content .\ci-secrets.tmp -Raw | Set-Clipboard
```

重新生成（如需）：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("D:\Work\AndroidStudioProjects\NerdControl-release\release.jks"))
```

> 注意：Base64 必须是**单行无换行**。GitHub 输入框里粘贴后不要有多余空格或回车。

## 验证配置是否生效

1. 打一个 tag 触发 release job：

```bash
# 先提升版本号，否则应用内更新会判定“已是最新”
# app/build.gradle.kts -> versionCode / versionName
git tag v0.77.0
git push origin v0.77.0
```

2. 在 Actions 页面看 release job 的 **Verify signature and package identity** 步骤，
   应打印：

```
Signer #1 certificate DN: CN=NerdControl, OU=Android, O=wenhelinlu, ...
Signer #1 certificate SHA-256 digest: dfb9422f8449ba9f0e665fabf06ba6f742e4ce8bea4b6f3a257b85ba39333b47
package=io.github.wenhelinlu.hyperwatchlink
```

指纹必须是 `dfb9422f...39333b47`。若不同，说明 Secret 内容错了。

3. Release 页面应出现 `WatchLink-0.77.0.apk` 与 `SHA256SUMS` 两个资产。

## 安全提醒

- `release.jks` 与 `release-password.txt` 目前只在本地
  `D:\Work\AndroidStudioProjects\NerdControl-release\`，**仓库外**，不会被推送。
  **请务必另做备份**——一旦丢失，已发布的 APK 就再也不能用同一签名更新，所有用户
  必须卸载重装。
- 不要把 Base64 或密码贴到 issue、PR 或任何公开位置。
- 配置完成后可删除 `ci-secrets.tmp`：

```powershell
Remove-Item .\ci-secrets.tmp
```

## 已知构建陷阱（已处理）

### 1. `setup-android` 无法运行

CI 首次运行在 **Set up Android SDK** 步骤失败：

```
Warning: Failed to find package 'tools'
Error: The process '.../sdkmanager' failed with exit code 1
```

原因是 `android-actions/setup-android@v3` 的引导流程会执行 `sdkmanager tools`，而旧的
`tools` 包已从当前 SDK 仓库移除，该调用**必然失败**，与我们的代码无关。

处理方式：**完全不再使用该 action**，直接用 runner 镜像预装的 `$ANDROID_HOME`。工作流里
改为自行定位 `cmdline-tools` 下的 `sdkmanager`，接受许可证后显式安装
`platforms;android-37.0` 与 `build-tools;36.0.0`。

### 2. R8 报「缺失类」全是本模块自己的类

本地曾出现 `assembleRelease` 失败：

```
ERROR: R8: Missing class io.github.watchlink.alarm.probe.RomFamily
       (referenced from: void io.github.watchlink.ui.HomeChecksKt.<clinit>() ...)
```

根因不是代码问题，而是增量构建状态变脏：`compileReleaseJavaWithJavac` 被判定
UP-TO-DATE 却没有产出 class，导致 R8 只拿到 Kotlin 产物、看不到 Java 产物。

修复方式：

```powershell
.\gradlew.bat :app:compileReleaseJavaWithJavac --rerun-tasks
.\gradlew.bat assembleRelease
```

CI 的 release job 已加 `--rerun-tasks` 规避同类问题。若本地再遇到，直接
`.\gradlew.bat clean assembleRelease` 即可。
