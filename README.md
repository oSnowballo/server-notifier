# 服务器通知（ServerNotifier）

[![License: CC0-1.0](https://img.shields.io/badge/License-CC0_1.0-lightgrey.svg)](https://creativecommons.org/publicdomain/zero/1.0/)

无界面 Android 应用：通过 WebSocket 长连接接收服务器消息并弹出通知。仓库附带可直接运行的 Python 测试服务器。

> **AI 生成说明**：本仓库的代码、文档和测试均由 AI 生成。

> 已在 vivo V2270A（Android 15）真机验证。安装包：[dist/ServerNotifier-debug.apk](dist/ServerNotifier-debug.apk)。

## 快速开始

以下命令在仓库根目录的 PowerShell 中执行。`adb` 不在 PATH 时可换成 `C:\adb\adb.exe`。

1. 手机开启「开发者选项 → USB 调试」，连接电脑并允许调试；`adb devices` 应列出设备。
2. 启动测试服务器（保持窗口开着）：
   ```powershell
   python -m pip install -r server\requirements.txt
   python server\server.py --token demo-secret
   ```
   正常会输出：
   ```text
   WebSocket:     ws://127.0.0.1:8787/ws
   Send endpoint: http://127.0.0.1:8788/send
   ```
3. 另开一个 PowerShell 窗口，安装并配置应用：
   ```powershell
   adb reverse tcp:8787 tcp:8787
   adb install -r .\dist\ServerNotifier-debug.apk
   adb shell pm grant com.example.servernotifier android.permission.POST_NOTIFICATIONS
   adb shell am start -n com.example.servernotifier/.MainActivity `
     --es server_url ws://127.0.0.1:8787/ws --es token demo-secret
   ```
   Android 13 以下执行 `pm grant` 会提示未知权限，忽略即可；Android 13 及以上也可在手机上直接允许通知权限。配置后应用无界面并立即退出，通知栏会出现「服务器通知 / 已连接，等待服务器消息」。
4. 发送测试消息：
   ```powershell
   python server\send_test.py "服务器发来的第一条消息" --title "测试成功" --token demo-secret
   ```
   返回 `{"ok": true, "delivered": 1}` 后，手机应弹出标题「测试成功」的通知。`delivered` 是发送时已连接手机的数量。
5. 在常驻通知上点「停止监听」可停止；重新执行第 3 步的 `am start` 命令可再次启动。

`adb reverse` 在手机重新插拔后可能失效，需要重新执行。测试服务器默认只监听 127.0.0.1。

## 构建

用 Android Studio 打开仓库根目录，或在根目录运行：

```powershell
.\gradlew.bat assembleDebug
```

工程使用 SDK 37 编译（minSdk 26 / targetSdk 36）；首次同步会下载 Gradle 9.6.0、AGP 9.5.3 和 OkHttp 5.5.1。`dist/ServerNotifier-debug.apk` 是预构建的 Debug 包，与 `app/build/outputs/apk/debug/app-debug.apk` 相同。Debug 包使用调试签名，仅适合本机测试，不要作为正式版分发。

也可在 Android Studio 中点击 Run 安装；首次从桌面图标启动时因为还没有服务器地址，只会弹出一条提示，执行上面的 `am start` 命令配置一次即可。若移动工程，建议放到纯英文路径并删除 `gradle.properties` 中的 `android.overridePathCheck=true`。

## 局域网与公网

手机与电脑在同一局域网且路由器未开启客户端隔离时：

1. 用 token 启动监听：
   ```powershell
   python server\server.py --host 0.0.0.0 --token demo-secret
   ```
   未提供 `--token` 时会拒绝监听非本机地址。
2. 用 `ipconfig` 查到电脑的局域网 IPv4（如 `192.168.1.23`），把上面 `am start` 命令里的 `server_url` 换成 `ws://192.168.1.23:8787/ws` 后重新执行。
3. 在 Windows 防火墙中放行 TCP 8787；发送接口 8788 只应本机访问。

跨公网时不要把明文 `ws://` 服务器直接暴露出去。应使用 Caddy/Nginx 等 HTTPS 反向代理提供 `wss://你的域名/ws`，设置强 token，并只在代理上启用 TLS。

## 消息格式与接口

- WebSocket 地址为 `ws://主机:8787/ws`；配置 token 时连接需带 `Authorization: Bearer <token>`。服务器每发一条文本帧，手机就弹一条通知。
- 纯文本：全文为正文，默认标题「服务器消息」。
- JSON：`title` 是可选标题；正文取 `body`、`message`、`content`、`text` 中第一个非空项。例：`{"title": "构建完成", "body": "APK 已生成"}`。
- HTTP 发送：`POST http://127.0.0.1:8788/send`，带相同的 `Authorization` 头。可用 `server\send_test.py`（`--url` 改发送地址，`--token` 或环境变量 `NOTIFIER_TOKEN` 提供 token）。`GET /health` 返回 `{"ok":true,"clients":N}`，可查看当前连接数。

## 应用行为

- 无主界面：`MainActivity` 是透明的配置入口，保存服务器地址和 token 后立即结束；`NotifierService` 前台持有 WebSocket，断线后按 1、2、4、8、16、30 秒退避重连。
- 高优先级通知渠道「服务器消息」用于每条消息；低优先级静默常驻通知显示连接状态和「停止监听」。
- 已配置且未手动停止时，开机或应用更新后自动恢复监听。
- 不保存历史消息，不做离线补发或送达确认；未连接时服务器返回 `delivered: 0`。
- token 保存在应用私有 SharedPreferences 中，已关闭备份和设备迁移；这是演示级配置，不是硬件级密钥存储。
- 仅支持 Android 8.0（API 26）及以上。工程用 SDK 37 编译，但有意保持 targetSdk 36：Android 17 对 target 37+ 的应用强制要求 `ACCESS_LOCAL_NETWORK` 运行时权限。以后若要升到 target 37，必须同时声明并申请该权限，否则局域网访问会超时。

## 真机注意事项

- Android 13+ 需授予通知权限，并打开系统里「服务器通知」的通知总开关；部分系统会单独管理横幅和锁屏通知。
- 想拔掉 USB 后继续在后台接收，需将应用设为不受电池优化限制；小米、华为、OPPO、vivo 等还需开启自启动或后台运行并锁定后台。不要对应用执行「强行停止」，否则它不会继续运行。系统强行冻结时，纯本地方案无法保证即时送达，可改用 FCM 等系统级推送。

### vivo / OriginOS

实测只开「允许后台高耗电」仍可能在 5–10 秒内被 `fast_freezer` 冻结。在「应用信息」中同时设置以下三项后，应用退到后台仍能保持连接并立即弹出横幅：

- **自启动**：设置 → 应用 → 应用管理 → 服务器通知 → 权限 → 自启动（开机启动、后台启动）。
- **后台耗电**：服务器通知 → 电量 → 应用耗电详情 → 后台耗电管理 → 允许后台高耗电。
- **通知**：服务器通知 → 通知 → 打开悬浮通知和锁屏通知，关闭智能静默；「显示锁屏通知详情」选择始终。

## 验证与项目结构

- 已验证：vivo V2270A（Android 15）真机可弹横幅通知（[截图](dist/notification-success.png)）；`.\gradlew.bat assembleDebug`、`lintDebug` 通过；`python server\smoke_test.py` 通过。
- 尚未验证：重启手机、长时间息屏后的后台行为。
- `app/`：Android 应用源码；`server/`：测试服务器、发送脚本 `send_test.py`、冒烟测试 `smoke_test.py`；`dist/`：预构建 APK 和真机截图。

## 许可证

[![CC0 1.0 Universal](https://licensebuttons.net/p/zero/1.0/88x31.png)](https://creativecommons.org/publicdomain/zero/1.0/)

第三方组件（包括 Gradle、Android Gradle Plugin、OkHttp、`websockets` 等）以及 APK 等构建产物中的第三方部分不在此 CC0 声明范围内，仍适用各自的许可证。详见各依赖项目附带的许可证信息。
