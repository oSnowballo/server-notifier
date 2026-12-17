# 服务器通知（ServerNotifier）

[![License: CC0-1.0](https://img.shields.io/badge/License-CC0_1.0-lightgrey.svg)](https://creativecommons.org/publicdomain/zero/1.0/)

一个没有界面的 Android 小应用：保持与服务器的 WebSocket 长连接，收到服务器推送的每一条消息就弹出一条通知。
项目里同时带了一个可以直接运行的 Python 测试服务器，方便马上验证。

> 当前状态：已在 vivo V2270A（Android 15）真机上安装并验证，按下面的 vivo 设置操作后，应用在后台时也能弹出系统横幅通知。
> 可直接安装的包：[dist/ServerNotifier-debug.apk](dist/ServerNotifier-debug.apk)

## 快速开始（USB + 本机测试）

以下命令在 `server-notifier` 目录里的 PowerShell 中执行。如果 `adb` 不在 PATH 里，把下面的 `adb` 换成
`C:\adb\adb.exe`。

1. 手机开启「开发者选项 → USB 调试」，用数据线连上电脑，解锁手机并允许这台电脑调试。

   ```powershell
   adb devices
   ```

   列表中应出现设备号（显示 `unauthorized` 时，请在手机上点「允许」）。

2. 启动测试服务器（保持这个窗口开着）：

   ```powershell
   python server\server.py --token demo-secret
   ```

   看到下面几行就说明服务器已启动：

   ```text
   WebSocket:     ws://127.0.0.1:8787/ws
   Send endpoint: http://127.0.0.1:8788/send
   ```

3. 打开**另一个** PowerShell 窗口，把手机的 8787 端口反向转发到电脑，然后安装并配置应用：

   ```powershell
   adb reverse tcp:8787 tcp:8787
   adb install -r .\dist\ServerNotifier-debug.apk
   adb shell pm grant com.example.servernotifier android.permission.POST_NOTIFICATIONS
   adb shell am start -n com.example.servernotifier/.MainActivity `
     --es server_url ws://127.0.0.1:8787/ws --es token demo-secret
   ```

   `pm grant` 在 Android 13 以下会报「未知权限」，忽略即可（旧系统不需要该权限）。
   在 Android 13 及以上，也可以不执行 `pm grant`，启动时在手机上允许通知权限。

   配置完成后没有界面，应用会立刻结束 Activity；通知栏里应出现一条常驻的「服务器通知 / 已连接，等待服务器消息」。

4. 发送消息（仍在第二个窗口）：

   ```powershell
   python server\send_test.py "服务器发来的第一条消息" --title "测试成功" --token demo-secret
   ```

   预期输出：

   ```json
   {"ok": true, "delivered": 1}
   ```

   手机应弹出一条标题为「测试成功」的通知。`delivered` 是发送时已连接手机的数量；手机所在网络和服务器必须一直保持连接。

5. 停止监听：在手机通知栏的常驻通知上点「停止监听」；下次需要时重新执行第 3 步中的 `am start` 命令。

> `adb reverse` 在手机重新插拔后可能失效，需要重新执行。测试服务器默认只监听电脑本机（127.0.0.1），
> 这正是通过 `adb reverse` 使用的方式。

## 用 Android Studio 打开

用 Android Studio 的 **Open** 选择 `server-notifier` 文件夹（不是 `app` 文件夹）。工程使用已安装好的 SDK 37；
第一次同步会从网络下载 Gradle 9.6.0、AGP 9.5.3 和 OkHttp 5.5.1。

也可以直接命令行构建：

```powershell
.\gradlew.bat assembleDebug
```

可直接安装的包在 [dist/ServerNotifier-debug.apk](dist/ServerNotifier-debug.apk)，它与本次构建的
[app/build/outputs/apk/debug/app-debug.apk](app/build/outputs/apk/debug/app-debug.apk) 内容相同
（SHA-256：`1EF6D80303634A2B22BBD3031BCA903E9DB73A84FA14744D7345932CA43C6ECB`）。
工程路径包含中文，`gradle.properties` 里启用了 `android.overridePathCheck=true`（AGP 的实验性选项）才能正常构建；
如果以后移动工程，建议放到纯英文路径并删掉这一行。

在 Android Studio 里点 Run 也能安装。首次从桌面图标启动时，因为还没有服务器地址，只会弹出一条提示；
按上面的 `adb shell am start ... --es server_url ... --es token ...` 配置一次后，以后点图标就会使用已保存的配置。

## 不用 USB：同一 Wi-Fi 下使用

1. 让服务器监听局域网地址，并一定设置一个只有你知道的 token：

   ```powershell
   python server\server.py --host 0.0.0.0 --token demo-secret
   ```

   没有 `--token` 时，服务器会拒绝监听非本机地址。
2. 用 `ipconfig` 找到电脑的局域网 IPv4 地址（例如 `192.168.1.23`）。Windows 防火墙第一次询问时允许 Python 的
   专用网络访问（TCP 8787；发送接口 8788 只需本机可访问，不要对外网暴露）。
3. 把应用里的地址改成电脑的局域网地址（重新执行带新地址的 `am start`）：

   ```powershell
   adb shell am start -n com.example.servernotifier/.MainActivity `
     --es server_url ws://192.168.1.23:8787/ws --es token demo-secret
   ```

   手机和电脑需要在同一个局域网，且路由器没有开启客户端隔离。
4. 发送消息仍然在电脑上执行 `send_test.py ... --token demo-secret`。

跨公网请不要直接暴露这个明文 `ws://` 服务器。应使用 HTTPS 反向代理（Caddy/Nginx 等）把它升级成
`wss://你的域名/ws`，设置强 token，并只在代理上启用 TLS；应用支持填写 `wss://` 地址。

## 消息格式与发送方式

WebSocket 连接地址是 `ws://主机:8787/ws`。配置了 token 时，手机连接会带
`Authorization: Bearer <token>`。服务器每发一条 WebSocket 文本帧，手机就弹一条通知：

- 纯文本：全文作为通知正文，默认标题是「服务器消息」。
- JSON 对象：`title` 是可选标题；正文取 `body`、`message`、`content`、`text` 中第一个非空项。

  ```json
  {"title": "构建完成", "body": "APK 已生成"}
  ```

演示服务器另外提供 HTTP 发送接口，方便别的程序调用：

```powershell
python server\send_test.py "部署成功" --title "发布通知" --token demo-secret
```

或者用 PowerShell 直接 POST JSON：

```powershell
$headers = @{ Authorization = "Bearer demo-secret" }
$json = @{ title = "发布通知"; body = "部署成功" } | ConvertTo-Json
Invoke-RestMethod -Uri "http://127.0.0.1:8788/send" -Method Post `
  -Headers $headers -ContentType "application/json; charset=utf-8" `
  -Body ([Text.Encoding]::UTF8.GetBytes($json))
```

- `--url` 可改发送地址；`--token` 也可通过环境变量 `NOTIFIER_TOKEN` 提供。
- `GET http://127.0.0.1:8788/health` 返回 `{"ok":true,"clients":N}`，可检查当前连接数。
- 没装 App 的服务器可以自己实现：手机端只需要 WebSocket 推送文本帧即可，不需要回发任何消息。

## 应用行为

- 无主界面：`MainActivity` 是透明的配置入口，保存服务器地址/token 后立即结束。
- 前台服务 `NotifierService` 持有 WebSocket；断线后按 1、2、4、8、16、30 秒退避自动重连。
- 高优先级通知渠道「服务器消息」用于每条消息（Android 8.0+ 需要渠道）；低优先级静默常驻通知显示连接状态和「停止监听」。
- 支持开机/应用更新后自动恢复监听（仅当已配置且没有手动停止）。
- 应用不保存历史消息、不做离线补发/送达确认：手机没连上服务器时，服务器返回 `delivered: 0`，这条消息不会补发。
- token 保存在应用私有 SharedPreferences 中，已关闭备份/设备迁移复制。这是演示级配置，不是硬件级密钥存储。
- 仅 Android 8.0（API 26）及以上。Debug 包使用调试签名，适合本机测试，不要作为正式版分发。
- 工程用 SDK 37 编译，但有意保持 `targetSdk = 36`：Android 17 对 target 37+ 的应用强制要求
  `ACCESS_LOCAL_NETWORK` 运行时权限才能访问局域网地址；target 36 时系统按兼容规则保留局域网访问。
  以后若要升到 target 37，必须同时声明并申请该权限（以及处理拒绝/撤销的情况），否则访问局域网地址会超时。

## 真机注意事项

- Android 13+ 必须授予通知权限，否则只能看到系统的前台服务提示，消息不会弹出。
- 弹通知还需要系统里「服务器通知」应用的通知总开关打开；部分手机系统会单独管理横幅/锁屏通知。
- 想拔掉 USB 后继续在后台接收，需要允许应用后台运行：在系统设置里将「服务器通知」设为**不受电池优化限制**；
  小米、华为、OPPO、vivo 等还需要打开「自启动」或「后台运行」开关并锁定后台。系统强行冻结/深度睡眠时，
  任何纯本地方案都无法保证即时送达；这种情况适合改用 FCM 等系统级推送。
- 不要对应用执行「强行停止」后期待它继续运行；Android 会冻结被强行停止的应用，直到你再次打开它或重启。

### vivo / OriginOS 实测设置（这台手机必须做）

只在「应用信息」里点过一次「允许后台高耗电」仍然会被系统在 5–10 秒内冻结（`fast_freezer`）：
服务器显示 `delivered: 1`，但通知要等到下次打开应用才弹出。以下三项都设置后，实测应用退到后台、
停留在系统设置页时连接仍保持，消息能立即弹出横幅。

1. **自启动**：设置 → 应用 → 应用管理 → 服务器通知 → 权限 → **自启动**（开机启动、后台启动）打开。
2. **后台耗电**：服务器通知 → 电量 → 应用耗电详情 → 后台耗电管理 → 选择**允许后台高耗电**。
3. **横幅/锁屏**：服务器通知 → 通知 → 打开**悬浮通知**和**锁屏通知**，关闭**智能静默**；
   点「显示锁屏通知详情」选择**始终**。OriginOS 默认给这个应用关闭了悬浮通知，不打开就不会弹横幅。

可以在手机上长按应用图标进入「应用信息」，也可以从电脑执行：

```powershell
adb shell am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:com.example.servernotifier
adb shell am start -a android.settings.APP_NOTIFICATION_SETTINGS --es android.provider.extra.APP_PACKAGE com.example.servernotifier
```

- 快捷排障：

  ```powershell
  adb shell dumpsys notification --noredact | Select-String "servernotifier"
  adb logcat -s NotifierService BootReceiver
  adb shell dumpsys activity services com.example.servernotifier
  adb reverse --list
  ```

## 验证情况与项目结构

已验证：

- `.\gradlew.bat assembleDebug` 成功（minSdk 26 / targetSdk 36），APK 的包名、权限和启动 Activity 通过 `aapt2 dump badging` 检查；`lintDebug` 通过（只剩 3 条提示性 warning：有意保持 targetSdk 36、Gradle 有更新版本、adaptive icon 的 `-v26` 目录在 minSdk 26 下可合并）。
- `python server\smoke_test.py` 通过：无 token 握手指回 401；JSON 中文/emoji 广播到 2 个客户端；纯文本默认标题；未授权 POST 401；错误 JSON、空消息 400；断开后连接数更新且只投递给仍连接的客户端。
- `send_test.py` 通过真实 WebSocket 客户端收包测试（标题/中文/emoji 正确，错误 token 时退出码 1）。
- 真机（vivo V2270A，Android 15）：APK 安装成功，通知权限已授予；按上面的 vivo 设置启用自启动、后台高耗电、悬浮通知、锁屏通知后，WebSocket 在应用后台时保持连接，服务器发送消息后手机上弹出带标题和正文的横幅通知（实测截图：[dist/notification-success.png](dist/notification-success.png)）。未设置前的现象是进程被 `fast_freezer` 冻结，消息延迟处理。

尚未验证：重启手机、长时间息屏后的后台行为；不同厂商的省电策略需要按上面的思路在系统设置中单独放行。

```text
server-notifier/
├── app/                         Android 应用（Java）
│   └── src/main/java/com/example/servernotifier/
│       ├── ConfigStore.java     配置存取与地址校验
│       ├── MainActivity.java    透明入口：保存配置、权限、启动服务
│       ├── NotifierService.java 前台 WebSocket 监听、通知、断线重连
│       └── BootReceiver.java    开机/更新后恢复
├── server/
│   ├── server.py                本地测试用 WebSocket + HTTP 发送服务器
│   ├── send_test.py             发送测试消息的命令行
│   ├── smoke_test.py            服务器端到端冒烟测试
│   └── requirements.txt         pip install -r server\requirements.txt
├── build.gradle.kts / settings.gradle.kts / gradle.properties
└── gradlew.bat / gradlew / gradle/wrapper/...   Gradle 9.6.0 wrapper
```

测试服务器需要 `websockets`（当前环境已装 15.0.1；换电脑可先执行 `python -m pip install -r server\requirements.txt`）。

## 许可证

[![CC0 1.0 Universal](https://licensebuttons.net/p/zero/1.0/88x31.png)](https://creativecommons.org/publicdomain/zero/1.0/)

本项目原创的源码、文档、脚本和测试素材采用 **[CC0 1.0 Universal](LICENSE)**（公有领域贡献）发布。
在法律允许的范围内，作者放弃全部著作权及相关权利；你可以复制、修改、分发和商用，无需署名。

第三方组件（包括 Gradle、Android Gradle Plugin、OkHttp、`websockets` 等）以及 APK 等构建产物中的第三方部分
不在此 CC0 声明范围内，仍适用各自的许可证。详见各依赖项目附带的许可证信息。
