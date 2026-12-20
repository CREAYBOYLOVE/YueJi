<p align="center"><img src="docs/icon.svg" width="96" alt="月迹红蓝面罩图标"></p>

# 月迹 · YueJi

一款为女性日常使用设计的 Android 经期记录应用。你可以只记下经期开始和结束的日期，也可以在想记录时写下疼痛、情绪或睡眠变化。无需注册，离线可用，数据加密保存在自己的设备上。

**[下载 v0.2.1 预览版 APK](https://github.com/CREAYBOYLOVE/YueJi/releases/download/v0.2.1/YueJi-v0.2.1.apk)** · [使用说明](使用说明.md) · [版本记录](https://github.com/CREAYBOYLOVE/YueJi/releases) · [反馈问题](https://github.com/CREAYBOYLOVE/YueJi/issues)

支持 Android 8.0 及以上，提供简体中文、繁体中文和英文界面，随系统切换浅色与深色模式。

## 按自己的节奏记录

| 想做什么 | 在哪里操作 |
| --- | --- |
| 经期来了，记下日期 | 首页点红色的「记录经期」，选择起止日期。之后可以编辑或删除 |
| 只想记下今天的感受 | 点蓝色的「记录今天」，按需填写流量、疼痛、情绪、睡眠和备注 |
| 回看过去一段时间 | 在「日历」选中某一天，或在「趋势」查看有记录的天数和分布。没填的项目不会当成零 |
| 提前准备经期用品 | 在首页开启提醒，选择预计当天或提前 1 至 7 天。省电模式可能使提醒延迟 |
| 和医生讨论近期变化 | 在「本地备份与分享」预览摘要。疼痛、情绪、睡眠及备注默认不分享，由你逐项选择 |
| 换手机 | 导出加密备份，保存到应用之外，在新设备导入。请妥善保管密码，应用没有云端找回功能 |

### 预计日期是怎么算的？

月迹使用相邻两次经期开始日之间的有效间隔。至少需要两个有效间隔，通常要记下三次经期开始日。样本不足时会显示进度。可以预登记未来 30 天内的经期，开始日到来前不计入历史周期。

**预测和阶段提示仅供日常参考，不能用于避孕或医学诊断。** 周期变化时，估算与实际日期可能有偏差。

## 隐私与选择

- 应用没有联网权限、账号、广告或云同步。数据库使用 Room 和 SQLCipher，本机密钥由 Android Keystore 保护。
- 提醒和桌面小部件可以按需开启。共用设备时，请留意锁屏通知和小部件可能展示的个人信息。
- 主动分享摘要或备份后，接收应用可以读取你分享的内容。建议先核对摘要，并将备份文件和密码分开保管。
- 卸载或清除应用数据会丢失本机记录。升级前建议导出备份，确认已保存到其他位置。遇到签名冲突请保留原应用。

## v0.2.1 红蓝主题

亮蓝用于主要操作，深蓝用于导航和预测卡，红色突出经期和当前选中的标签。首页用蛛网和面罩做装饰，日历用形状和文字区分记录与估算。

相较早期版本，日历新增「今天」快捷跳转，首页将经期和每日记录入口并排展示。修复了未来记录提前改变预测、当前阶段消失和旋转后经期表单日期丢失的问题。

此预览版为 Release 构建，使用原测试版的调试签名以支持覆盖安装。签名密钥不在仓库中。自行构建的 APK 通常无法直接覆盖已下载的版本。

## 从源码构建

准备 JDK 17、Android SDK Platform 36，设置 `JAVA_HOME` 和 `ANDROID_HOME`，或用 Android Studio 打开项目并选择 Gradle JDK 17。首次构建需要下载依赖。

```powershell
git clone https://github.com/CREAYBOYLOVE/YueJi.git
cd YueJi
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest lintDebug
```

macOS 和 Linux 使用 `./gradlew`。调试包生成在 `app/build/outputs/apk/debug/app-debug.apk`。运行 `assembleRelease` 生成未签名的 Release 包，签名与发版步骤见[发布清单](RELEASE_CHECKLIST.md)。

| 目录 | 内容 |
| --- | --- |
| [ui](app/src/main/java/com/xifei/cycle/ui) | Jetpack Compose 界面、主题、日历和趋势 |
| [domain](app/src/main/java/com/xifei/cycle/domain) | 周期计算、记录校验、提醒规则和趋势统计 |
| [data](app/src/main/java/com/xifei/cycle/data) | 加密存储、备份、通知与桌面小部件 |
| [test](app/src/test) | Kotlin 单元测试及 Robolectric 界面测试 |

## 已知限制与反馈

注意事项正文与分享摘要目前使用简体中文。桌面小部件及通知标题跟随系统语言。不同厂商的后台限制会影响提醒与小部件刷新。

提交公开 Issue 时，请用虚构日期重现问题，注明手机型号、Android 版本及操作步骤。请勿附上真实健康记录、备份文件或密码。
