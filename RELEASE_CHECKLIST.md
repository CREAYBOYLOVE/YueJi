# 月迹（Xifei Cycle）发布检查清单

> **文档状态：发布准备参考，不构成发布批准。最终结论留待最终审计。**
>
> 本清单只记录已核实的事实与建议动作；任何标注为「未验证」的事项在拿到真机/审计证据前不得改标为通过。

---

## 1. 版本与构建标识

来源：`app/build.gradle.kts`

| 项目 | 当前值 |
| --- | --- |
| applicationId | `com.xifei.cycle` |
| namespace | `com.xifei.cycle` |
| versionCode | `4` |
| versionName | `0.2.1` |
| compileSdk | `36` |
| minSdk | `26` |
| targetSdk | `36` |

- 工程为**单模块**（`:app`）。
- 每次正式发版必须递增 `versionCode` 并同步更新 `versionName`；不得用同一个 `versionCode` 重复分发不同产物。

---

## 2. 签名方案（发布前必须配置正式签名）

Gradle 默认生成未签名的 Release 包。v0.2.1 预览版在构建后使用旧版的调试密钥签名，以便已有用户保留数据升级。该密钥不会随源码分发。正式分发前须解决签名迁移和已有数据导出问题。

发布前须由发布负责人完成以下步骤：

### 2.1 生成正式 keystore（模板，在受控本机执行，勿写入仓库）

```bash
keytool -genkeypair -v \
  -keystore <受控安全目录>/xifei-cycle-release.jks \
  -alias xifei-cycle \
  -keyalg RSA -keysize 2048 -validity 10000
```

命令会交互式询问 keystore 口令与证书主体信息；请使用强口令，并妥善记录（见 2.3）。

### 2.2 在 Gradle 中引用（示意，不改动当前 `app/build.gradle.kts`）

```kotlin
android {
    signingConfigs {
        create("release") {
            // 路径与口令均来自未入库的本机配置或 CI secrets
            storeFile = file(providers.gradleProperty("releaseKeystoreDir").get() +
                             "/xifei-cycle-release.jks")
            storePassword = providers.gradleProperty("releaseStorePassword").get()
            keyAlias = providers.gradleProperty("releaseKeyAlias").get()
            keyPassword = providers.gradleProperty("releaseKeyPassword").get()
        }
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
        }
    }
}
```

口令可通过 `-P` 参数、`ORG_GRADLE_PROJECT_*` 环境变量、本机未入库配置或 CI secrets 注入；**严禁把口令字面量写进版本库**。

### 2.3 安全保管

- keystore 文件放入 `keystores/`（已在 `.gitignore` 中排除），或存放于仓库之外的受控目录；口令与 keystore 分开保管。
- 建议离线备份一份 keystore 与口令，并限制知悉范围；keystore 一旦丢失，已有用户将无法收到同一签名身份的升级包。
- CI 环境中用 secrets 管理口令与 keystore，流水线日志不得回显。
- **本次基线提交不包含任何真实 keystore / 签名密钥**；仓库中也未生成正式签名密钥。

---

## 3. 混淆与资源压缩

- 现状：`debug` 与 `release` 均为 `isMinifyEnabled = false`。
- 阶段 1 决策原由：SQLCipher 与 Room 生成代码需要额外 keep 规则，**未经验证的混淆规则比不混淆风险更高**。`app/proguard-rules.pro` 目前仅是占位文件，尚无实际规则。
- 发布前若决定开启混淆：需补齐 SQLCipher、Room 生成类及相关反射/序列化路径的 keep 规则，并在开启后完整回归测试与人工冒烟；未经回归不得开启。

---

## 4. 隐私与用户数据说明

### 4.1 数据边界（依据 `AndroidManifest.xml` 与依赖声明）

- **无 `INTERNET` 权限**；manifest 仅声明 `POST_NOTIFICATIONS` 与 `RECEIVE_BOOT_COMPLETED`。
- 无账号体系、无云同步、无第三方上传、无分析/广告 SDK。
- `allowBackup="false"`、`fullBackupContent="false"`。
- 健康数据仅存本地，由 SQLCipher 加密的 Room 数据库保存。

### 4.2 用户数据导出与清除路径

- **导出**：应用内「本地备份与分享」→ 导出加密备份文件（AES-256-GCM + PBKDF2，密码由用户在应用内输入）。
- **清除**：系统设置 → 应用 → 清除数据。应用内**刻意不提供**删除全部数据的入口，以避免误触。

### 4.3 隐私页可引用的免责声明文案 key

三语资源（`values/`、`values-en/`、`values-zh-rTW/`）中均包含以下 key：

| key | 简体中文文案 |
| --- | --- |
| `home_disclaimer` | 仅为估算，不用于避孕或医学诊断。 |
| `trends_disclaimer` | 以上只是你记录内容的汇总，不构成医学判断。 |
| `caretips_disclaimer_title` | 免责声明 |
| `widget_estimate_disclaimer` | 估算，不用于避孕或诊断 |

---

## 5. 已知平台限制

- **提醒**：使用非精确闹钟 `AlarmManager.setWindow`，Doze 低电耗模式下可能延后触发。
- **首次启动**：阶段 3 起需解密数据库，首次启动约需 **15–20 秒**，属预期行为。
- **小部件**：`updatePeriodMillis = 0`，不做系统定时刷新；刷新依赖系统广播与应用内数据变更触发。两款小部件均如此（`widget_small_info.xml`、`widget_medium_info.xml`）。

---

## 6. 未验证项（必须原样保留，不得标为通过）

| # | 未验证事项 | 原因 |
| --- | --- | --- |
| 1 | 真机小部件实际放置与渲染 | 无 shell 命令可把 widget 添加到桌面 |
| 2 | 真机完整导入交互 | 无头模拟器 SAF 文件选择器导航受阻 |
| 3 | 通知 Doze 准时性 | 缺少真机长时间低功耗场景观测 |
| 4 | 大字体 200% 与真实设备旋转观感 | 尚未在真实设备上验证 |
| 5 | 国产 ROM 权限设置页兼容性 | 未覆盖各厂商定制系统 |

---

## 7. 发布前 Gate（建议检查步骤）

1. 跑全量 JVM 测试（已验证基线：**283 项通过**）。
2. `assembleRelease` 产出 release 包，按第 2 节配置正式签名，并校验签名有效性（如 `apksigner verify --verbose <apk>`）。
3. 跑 lint（已验证基线：**0 error**）；确认 `SmallSp` 等可读性警告已处理（`widget_medium.xml` 两处免责声明/更新时间字号已由 10sp 调整为 11sp）。
4. 人工冒烟清单（建议覆盖）：首次启动解密耗时 → 新建/编辑每日记录 → 趋势页与注意事项页 → 提醒设置与通知触发 → 备份导出与导入 → 两款桌面小部件的尺寸与渲染 → 三语切换与深色模式。
5. 核对 `versionCode` / `versionName` 已按第 1 节递增，产物与渠道对应无误。
6. 复核第 6 节未验证项是否已取得真机/审计证据；未取得则如实标注。

> 再次强调：**本文档不构成发布批准，最终结论留待最终审计。**

---

## 8. 灰度与回滚策略（建议，发布时由发布负责人结合渠道确定）

- **灰度**：应用无联网能力，无法做服务端开关式灰度；建议通过分发渠道按批次放量（内部测试 → 小比例用户 → 全量），每批次观察崩溃与反馈。
- **回滚**：保留每个已发布版本的**已签名 APK** 与对应 `versionCode` 记录。出现严重问题时，优先发布递增 `versionCode` 的修复版本；若必须回退到旧包，需确认分发渠道允许对应版本号的重新分发。
- 当前未开启混淆，因此没有 mapping 文件需要随版本归档；若将来开启混淆，须同时归档 mapping 文件以支持崩溃堆栈还原。

---

## 9. 工具链与环境

| 组件 | 版本 |
| --- | --- |
| Kotlin | 2.2.10 |
| Android Gradle Plugin | 8.13.0 |
| KSP | 2.2.10-2.0.2 |
| Compose BOM | 2025.06.00 |
| Room | 2.8.4 |
| SQLCipher | 4.20.0 |
| Robolectric | 4.14.1 |
| compileSdk | 36 |

- 构建时使用 JDK 17，通过 JAVA_HOME 或 Android Studio 的 Gradle JDK 指定。
- `gradle/wrapper/gradle-wrapper.jar` 属于构建基础设施，须随源码入库。
