# RunLog 开源版项目结构说明书

更新时间：2026-12-04（v2.1）

开源地址：`https://github.com/hzjh22/yunrun-apk`

---

## 1. 开源版定位

RunLog 开源版是 Android 原生跑步数据管理与运行测试工作台，采用 Kotlin（`:core`）+ Java（`:app`）分层结构，覆盖 `com.yunzhi.tiyu` `3.6.7` 通信协议、二维轨迹形变合成、只读准入探测、离线 `Dry-Run` 与轻量化人脸比对能力，仅用于学习、研究与个人测试。

软件内置本地开源免费声明，无任何私有服务或远程校验依赖。

---

## 2. 仓库根目录结构

```text
yunrun-apk/
├── README.md                              GitHub 首页说明与构建指南
├── RUNLOG_USER_GUIDE_README.md            v2.1 软件操作说明书
├── OPEN_SOURCE_PROJECT_STRUCTURE.md       开源版完整结构说明书（本文件）
├── UPGRADE_ARCHITECTURE_V2.md             v2.0 / v2.1 架构改进书
├── UPGRADE_PROGRESS_LOG.md                改造进度与验证日志
├── APK_KOTLIN_PROGRESS_AND_BUGFIX_LOG.md  历史重构与缺陷修复记录
├── KOTLIN_REFACTOR_FRAMEWORK_AND_CLEANUP.md
├── RunLogKotlin/                          Gradle 多模块 Android 主工程
│   ├── app/                               Android 客户端模块（:app）
│   ├── core/                              纯 JVM Kotlin 核心引擎与自测（:core）
│   ├── tools/                             辅助校验脚本
│   ├── build.gradle
│   ├── gradle.properties
│   └── settings.gradle
└── 旧/                                    已净化的历史说明归档
```

---

## 3. 核心模块划分

### 3.1 `:core`（`RunLogKotlin/core/src/main/kotlin/com/runlog/core/`）

纯 JVM 17 Kotlin 库（无 `android.*` 依赖），支撑所有密码学、几何算法、协议投影与状态机，并通过 `:core:runSelfTest`（`core/src/testlike/kotlin/com/runlog/selftest/SelfTest.kt`）独立运行离线单元测试：

- `crypto/YunCrypto.kt`：MD5 请求签名、随机 16B SM4、SM2 `0x04||C1||C3||C2`、APK `1f8b08000000000000ff` 确定性 gzip 容器、三形态统一解码、SHA-256 与敏感字段日志脱敏（全量使用 BouncyCastle Base64 兼容 Android `minSdk 23`）。
- `route/DeformRouteEngine.kt` & `RouteFenceValidator.kt`：`deform` 二维形变合成引擎（5.5m 重采样 + 法向 OU + 二维漂移 + 泊松跳变 + 长度校准 + 三向自洽）、打表回放预览与 GeoJSON 单环围栏校验。
- `protocol/WirePayloadProjector.kt`：3.6.7 `UpPointModel`（9 字段含 `isRunMock`、`ts`）、`UpPointsModel`（15 字段含 `times` 与显式 `b/c=null`）、点列步数派生、`isStandard/finish` `P1`（`remake="0|{}"`、空 `manageList` 省略）、`passPointNum` 批次阈值及里程上限截断。
- `protocol/ProbeEvaluator.kt` & `YunExceptions.kt`：`:9011` 学校目录解析、`getHomeRunInfo` + `getRlStatus` 准入评估（含 `runFaceStatus=null` 识别）、每日时段窗检查、`isStandard`/`isCheat` 裁决及分层异常定义。
- `face/FaceModels.kt`、`FaceQualityGate.kt`、`FaceWindowScheduler.kt`、`FaceVerifier.kt`：上游兼容检测 JSON 编解码与 `source_sha256`/`bind_apply` 绑定、官方 `K()` 取景质量门、逐点 `randomList` 距离窗口调度与 `faceTime+4s` 超时状态机。
- `AppConfig.kt`、`Masking.kt`、`PcapTextParser.kt`、`SignUtils.kt`、`TaskSummary.kt`：基础配置校验、抓包提取与 JSON 任务摘要解析。

### 3.2 `:app`（`RunLogKotlin/app/src/main/java/com/runlog/`）

Android UI、存储、图像处理与网络执行运行时（`minSdk 23`, `targetSdk 36`, `versionCode 4`, `versionName "2.1"`）：

- `MainActivity.java`：瘦身壳 Activity（底部 4 标签页导航、文件选择器与系统窗口适配）。
- `ui/` & `ui/tabs/` & `ui/view/`：
  - `UiTheme.java`、`TabHostCallbacks.java`、`FaceAnnotatorDialog.java`
  - `RouteWorkbenchTab.java`、`ExecutionConsoleTab.java`、`DataLibraryTab.java`、`SettingsCenterTab.java`
  - `TrajectoryCanvasView.java`、`FaceAnnotatorView.java`
- `domain/RunSessionController.java`：单实例会话控制器，维护 6 阶段进度、遥测与 2,000 行脱敏日志环形缓存。
- `face/FaceImageProcessor.java` & `FaceProfileStore.java`：API 23 安全 EXIF 摆正、镜像、720px/150KB 质量阶梯压缩及 App 私有照片/标注复用缓存。
- `data/`：`AppConfig.java`、`ConfigStore.java`、`RunPlanStore.java` 等。
- `network/`：`ApiTransport.java`、`HttpApiTransport.java`、`FakeApiTransport.java`、`ApiClient.java`、`LoginClient.java`、`SchoolDirectoryClient.java`、`RunProbeClient.java`、`RunClient.java`、`HistoryClient.java`、`NoticeClient.java`。
- `task/`、`capture/`、`crypto/`、`log/`：SQLite 任务仓库（统一 `{"code":200,"data":...}` 规范入库与指纹合并）、PCAPdroid 解析、加密薄委托与脱敏文件日志。

---

## 4. 数据存储与开源红线

App 运行时数据仅保存在设备私有目录（`SharedPreferences`、`SQLite`、文件日志及 `filesDir/face/`），**仓库中不包含也不提交任何以下内容**：

- 真实账号、密码、Token、`deviceId`、`uuid`；
- 抓包原文（`HAR` / `PCAP` / `PCAPNG` / TXT）；
- 真实历史跑步轨迹 JSON（已移除旧 `cleaned_json/`）；
- 个人人像照、人脸 Base64 或标注结果；
- `*.apk` / `*.keystore` / `*.jks` / `local.properties`。

---

## 5. 本地构建

需要完整 **JDK 17**（含 `jlink`）、**Gradle 9.x**（本工程使用 `9.2.1`，仓库不含 `gradlew` wrapper）与 Android SDK `android-36` / `android-36.1`：

```powershell
cd RunLogKotlin
"sdk.dir=D\:\\path\\to\\Android\\sdk" | Set-Content local.properties
gradle :core:runSelfTest :app:assembleDebug
```

输出产物位于：`RunLogKotlin/app/build/outputs/apk/debug/app-debug.apk`。
