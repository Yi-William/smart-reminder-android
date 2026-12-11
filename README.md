# 出门提醒 · Smart Reminder

出门提醒是一款 Android 待办应用。手机持续断开指定的 Wi‑Fi 30 秒后，App 会为每条未完成事项分别发送通知。适合在离开宿舍时提醒自己打印资料、取快递等。

## 使用方法

1. 连上宿舍 Wi‑Fi，打开 App 并点「设为宿舍 Wi-Fi」。
2. 按提示开启系统定位，允许精确位置和通知权限，确认首页显示「已连上宿舍 Wi-Fi」。
3. 添加待办。离开网络覆盖范围并持续断开 30 秒后，点通知可打开对应待办。标记完成后就会停止提醒。划掉通知的未完成事项会在下次连回 Wi‑Fi 再断开时重新提醒。

监听开启时，通知栏会显示一条低打扰的状态通知，可在 App 内暂停。手机重启或系统停止监听后，可以打开 App 手动恢复。

App 按 Wi‑Fi 名称识别网络。如果同名 Wi‑Fi 覆盖楼外，计时会等到手机实际断开时才开始。手动关闭 Wi‑Fi 也会触发。ColorOS 16 真机测试中，需要在应用的电池设置里打开「允许后台活动」，锁屏时才能收到断网事件并提醒。

## 数据和权限

待办和选定的 Wi‑Fi 名称保存在设备本地。Android 要求精确位置权限才能读取连接的 Wi‑Fi 名称。应用不会请求 GPS 坐标，也没有服务器或注册流程。

## 构建

- 手机最低支持 Android 16（API 36），应用目标版本为 API 36。
- 使用 Android Studio 打开仓库根目录。构建需要 Android SDK Platform 37 和可运行项目 Gradle Wrapper 的 JDK 25。
- 在 Android Studio 同步工程后运行 `app`，也可在项目根目录运行以下命令。

```powershell
.\gradlew.bat :app:assembleDebug
```

在 macOS 或 Linux 上使用 `./gradlew :app:assembleDebug`。调试安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 许可证

项目源码按 [MIT](LICENSE) 发布。随附的 Gradle Wrapper 使用 [Apache License 2.0](gradle/LICENSE)。
