# RunLog v2.0 升级进度追踪日志

- **工作仓库**：`yunrun-apk` (`feat/v2-develop-sync-ui-overhaul`)
- **基线提交**：`5197c32`（安全回滚标签：`backup/v1.1-pre-v2-upgrade`）
- **上游基准**：`Zirconium233/yunForNewVersion@develop` (`15aed08`) + `com.yunzhi.tiyu` `3.6.7`

---

## 总览看板

| 阶段 | 内容 | 状态 | Git Commit | 验证状态 |
|---|---|---|---|---|
| **Phase 0** | Git 基线保护 + 架构书 + 进度日志 | ✅ 已完成 | `0bc184b` | 已建标签 `backup/v1.1-pre-v2-upgrade` 与分支 `feat/v2-develop-sync-ui-overhaul` |
| **Phase 1** | `:core` 加密/异常/围栏/Deform/3.6.7投影/准入评估 + 自测 | ✅ 已完成 | `0cb5db6` | `:core:runSelfTest` 全通过；Python↔Kotlin SM2/SM4/gzip 双向互解通过 |
| **Phase 2** | `:app` 协议/传输/配置/Dry-Run/探测/会话控制器/仓库升级 | ✅ 已完成 | `0a9185b` | `:core:runSelfTest` 与 `:app:compileDebugJavaWithJavac` 编译通过 |
| **Phase 3** | 4 标签页专业工作台 UI 重构 + 离线轨迹画布 + 瘦身 `MainActivity` | ✅ 已完成 | `a4a7175` | `:core:runSelfTest` + `:app:assembleDebug` 成功生成 `app-debug.apk` |
| **Phase 4** | 全量验证、跨语言检验、合规扫描、文档同步与产物归档 | ✅ 已完成 | `f6bc403` | 6 阶段端到端测试通过；开源合规扫描 0 命中；外置 APK 归档校验完成 |
| **Phase 5A** | v2.1 `:core` 人脸质量门 `K()` / 窗口调度 / `FaceVerifier` 状态机 / JSON 编解码 | ✅ 已完成 | `2bc4b8d` | `:core:runSelfTest`（含 6 组人脸单测与端到端人脸链路测试）全通过 |
| **Phase 5B** | v2.1 `:app` EXIF/150KB 压缩、`FaceProfileStore`、可视 5 点标注弹窗与 Dry-Run 模拟 | ✅ 已完成 | `2d443d1` | `:core:runSelfTest` + `:app:assembleDebug` 成功打包 v2.1 APK |
| **Phase 5C** | v2.1 架构与进度文档同步、开源合规扫描、产物归档 (`RunLog-v2.1-face-compare.apk`) | ✅ 已完成 | `4eef1ee` | 开源扫描 0 命中；外置 v2.1 APK 归档 SHA-256 校验完成 |
| **Phase 5D** | 历史数据 `data` 包装与解析修复、`runFaceStatus=null` 探测修正、清除 `cleaned_json/` | ✅ 已完成 | Phase 5D 提交 | `:core:runSelfTest` + `:app:assembleDebug` 通过；`cleaned_json` 已清空；APK 刷新归档 |

---

## 阶段详细记录

### Phase 0：Git 基线保护与架构文档（2026-12-04）
- **执行操作**：
  1. 确认 `yunrun-apk` 仓库处于干净的 `main @ 5197c32`。
  2. 创建带注释标签 `backup/v1.1-pre-v2-upgrade`。
  3. 切出开发分支 `feat/v2-develop-sync-ui-overhaul`。
  4. 核对本地工具链（JDK 17、Gradle 9.2.1、Android SDK 36.1、本地缓存依赖 `bcprov-jdk18on:1.79`、`gson:2.11.0`、`kotlin-stdlib:2.2.10`），确认基线 `:core:runSelfTest` 通过。
  5. 编写 [UPGRADE_ARCHITECTURE_V2.md](UPGRADE_ARCHITECTURE_V2.md) 与本进度日志 [UPGRADE_PROGRESS_LOG.md](UPGRADE_PROGRESS_LOG.md)。
- **变更文件**：
  - `UPGRADE_ARCHITECTURE_V2.md`（新增）
  - `UPGRADE_PROGRESS_LOG.md`（新增）

### Phase 1：`:core` 核心引擎、加密与 3.6.7 载荷投影（2026-12-04）
- **执行操作**：
  1. 在 `RunLogKotlin/core/build.gradle` 引入已缓存的 `bcprov-jdk18on:1.79` 与 `gson:2.11.0`。
  2. 实现 `crypto/YunCrypto.kt`（MD5 sign、随机 16B SM4、SM2 `0x04||C1||C3||C2`、APK `1f8b08000000000000ff` gzip 容器、三形态统一解码、敏感字段脱敏；严格使用 BouncyCastle Base64 兼容 Android minSdk 23）。
  3. 实现 `protocol/YunExceptions.kt`（HTTP/传输未知/解码/业务code/人脸/禁跑/isStandard 分层异常）。
  4. 实现 `route/RouteFenceValidator.kt`（GeoJSON 单环 Polygon 解析、面积/自交校验、线段切分围栏检查）。
  5. 实现 `route/DeformRouteEngine.kt`（5.5m 重采样、法向 OU 游走、二维漂移、泊松衰减跳变、二分长度校准、三参数 ±10% 抽签、等时间/等里程三向自洽、110~220 步频合理性闸门、5 次区间重抽、打表回放预览）。
  6. 实现 `protocol/WirePayloadProjector.kt`（3.6.7 `UpPointModel` 9 字段含 `isRunMock`、`UpPointsModel` 15 字段含 `times` 与显式 `b/c=null`、点列步数派生、`P1` `remake="0|{}"` 与空 `manageList` 省略、`passPointNum` 阈值、里程上限插值截断）。
  7. 实现 `protocol/ProbeEvaluator.kt`（学校目录解析、`getHomeRunInfo` + `getRlStatus` 准入评估、每日时间窗校验、`isStandard`/`isCheat` 判定）。
  8. 扩展 `SelfTest.kt` 并通过 `:core:runSelfTest`；同时完成 Python `_repo_develop/yun_http.py` 与 Kotlin `YunCrypto` 双向 SM2+SM4+gzip 互解验证。
- **坑点与处理**：
  - 修复 `SelfTest.kt` 跨源码集 `@JvmField` 属性的智能转换报错；
  - 修正测试合成椭圆周长与 `recordMileage` 不匹配导致的几何超限失败，同时优化未设区间但几何不足时的报错文案；
  - 执行 `minSdk 23` 兼容性约束，全 `:core` 未使用 `java.util.Base64`。

### Phase 2：`:app` 协议、传输、配置与会话控制层升级（2026-12-04）
- **执行操作**：
  1. `app/build.gradle` 接入 `project(':core')` 与 `gson:2.11.0`，版本升级至 `versionCode 3 / versionName "2.0"`。
  2. `CryptoUtils.java` 重构为对 `:core` `YunCrypto` 的薄委托，消除重复密码学代码。
  3. 升级 `AppConfig.java` / `ConfigStore.java` 并新增 `RunPlanStore.java`（持久化 `sysVersion`、`legacyUuid`、`fixedEnvelope`、安全门禁开关及合成路线参数；实现 Preview-Locks-Send 锁定计划存储）。
  4. 新增 `ApiTransport.java`、`HttpApiTransport.java`（全局 CookieManager + 传输未知异常分类）、`FakeApiTransport.java`（离线 SM2+SM4+gzip 真实加解密与 3.6.7 线上字段不变量自检）。
  5. 重写 `ApiClient.java`（对齐 3.6.7 11 项请求头、每请求随机 UUID 与随机信封、业务 `code != 200` 抛异常、保留 `code=911` 自动版本适配）。
  6. 新增 `SchoolDirectoryClient.java`（`POST :9011/api/app/lisshtcool` 学校目录直查与缓存）、`RunProbeClient.java`（只读 `getHomeRunInfo + getRlStatus` 准入探测），升级 `LoginClient.java`。
  7. 重写 `RunClient.java`（6 阶段执行、`passPointNum` 动态分批、`raSingleMileageMax` 截断、单调时钟真实耗时推进、`isStandard → 尾批 → finish` 结束链）并新增 `RunSessionController.java`。
  8. 增强 `TaskRepository.java` / `TaskSummary.java` / `FileLog.java`（支持 GeoJSON 导入、单条删除、80 行缓存与全局脱敏）。
- **验证**：`:core:runSelfTest` 通过，`:app:compileDebugJavaWithJavac` `BUILD SUCCESSFUL`。

### Phase 3：Android 4 标签页专业工作台 UI 重构（2026-12-04）
- **执行操作**：
  1. 新建 `ui/UiTheme.java` 与 `ui/TabHostCallbacks.java`，统一设计令牌（深海蓝青顶栏 `#0F2933`、科技蓝 `#2563EB`、翡翠青 `#0D9488`、琥珀/珊瑚语义色板及暗色终端 `#0F172A`）。
  2. 新建 `ui/view/TrajectoryCanvasView.java` 离线硬件加速轨迹画布，支持单指拖动、双指缩放、双击重置视角、自适应比例尺、参考灰虚线、发送蓝实线、围栏半透明绿区及起点/终点/打卡点标记。
  3. 拆解原 1,676 行巨石 `MainActivity.java`（清除假 `5G 89%`、假 `72%` 环、无效漂移复选框与数据页 5 条限制），重构为 4 个模块化标签页：
     - `ui/tabs/RouteWorkbenchTab.java`：打表回放 / Deform 合成切换、随机种子/间隔/抽签幅度/里程策略/强度预设/可折叠高级参数、围栏导入、画布预览及 3 行对照表。
     - `ui/tabs/ExecutionConsoleTab.java`：只读锁定计划卡、一键只读准入探测卡、Dry-Run 演练开关与真实发送二次确认、6 阶段步进与遥测、支持嵌套滑动的暗色实时日志终端。
     - `ui/tabs/DataLibraryTab.java`：本学期跑步次数实时卡、在线提取/导入/GeoJSON 转换、关键字搜索与 4 维度排序、全量列表展示、单条预览/详情/删除。
     - `ui/tabs/SettingsCenterTab.java`：配置健康度、登录弹窗内置在线学校目录搜索选择器 (`:9011/api/app/lisshtcool`)、抓包导入、连通性检测、带 token 脱敏保护的编辑表单、6 项协议与安全门禁开关、数据清理及开源声明。
  4. 同步 `styles.xml` 状态栏色值并移除 `RunClient.java` 过渡兼容桥。
- **验证**：`:core:runSelfTest` 通过，`:app:assembleDebug` `BUILD SUCCESSFUL`，产出 `app-debug.apk`（4,675,823 字节）。

### Phase 4：全量回归验证、开源合规扫描与产物归档（2026-12-04）
- **执行操作**：
  1. 在 `SelfTest.kt` 增补 `testEndToEndDryRunWireChain()`，完成 Deform 生成 → 6 阶段（`getHomeRunInfo` → `getRlStatus` → `start` → `splitPointCheating` gzip/SM4/SM2 往返 → `isStandard` → 尾批 → `finish`）全链路离线端到端检验。
  2. 执行 `:core:runSelfTest`（输出 `RunLog Kotlin selftest passed`）与 `:app:assembleDebug`（`BUILD SUCCESSFUL`, `GRADLE_EXIT=0`）。
  3. 对 `yunrun-apk` 执行开源敏感信息与仓库卫生扫描：`SENSITIVE_HITS=0`，`main` 分支保持在 `5197c32`，`backup/v1.1-pre-v2-upgrade` 指向 `5197c32`，无 `.apk` / `local.properties` / `config.ini` 进入跟踪。
  4. 同步更新 `README.md` 与 `APK_KOTLIN_PROGRESS_AND_BUGFIX_LOG.md`。
  5. 归档产物至仓库外目录 `E:\yunForNewVersion-master\yunForNewVersion-master\APK_输出\RunLog-v2.0-develop-sync.apk`：
     - **大小**：`4,675,823` 字节
     - **SHA-256**：`809BF1D42FB16ABBA3C1592A0D8AD2A678DFD7B1A0D6E01C199B458B370C1BE0`

### Phase 5A / 5B / 5C：v2.1 轻量化人脸比对子系统（2026-12-04）
- **Phase 5A（`:core`，`2bc4b8d`）**：
  1. 扩展 `YunExceptions`（`YunFaceInputException`、`YunFaceCompressException`、`YunFaceRunStopException`）与 `YunCrypto`（`sha256Hex`、`base64NoWrap`、`faceBaseData` 脱敏）。
  2. 新增 `core/face/` 包：`FaceModels.kt`（上游 JSON 编解码与 `source_sha256` + `bind_apply` 校验）、`FaceQualityGate.kt`（官方 `K()` / `DrawResult.b()` 质量门与手动点序归一化）、`FaceWindowScheduler.kt`（`randomList` 窗口与 `incompleteWithin`）、`FaceVerifier.kt`（`faceTime+4s` 单调时钟预算状态机）。
  3. 扩展 `ProbeEvaluator.evaluateProbe(..., facePipelineReady)`：保留 `N`/`N0`/`N1` 阻断，并在备照就绪时将 `runFaceStatus=Y` 从红牌阻断切换为可继续状态。
  4. `SelfTest.kt` 增补 6 组人脸单元测试与完整人脸干跑端到端验证，`:core:runSelfTest` 全通过。
- **Phase 5B（`:app`，`2d443d1`）**：
  1. 新增 `face/FaceImageProcessor.java`（API 23 安全 `ExifInterface(filePath)` + 镜像 + `720px` / `80..20` 阶梯压至 `≤150KB`）与 `face/FaceProfileStore.java`（私有目录一次标注复用与 S2 全量预检）。
  2. 升级 `ApiClient`（支持超时上限感知的非抛出 JSON 调用 `postJsonUnchecked`）、`FakeApiTransport`（解包校验 `run/appFace/runFaceInfoComparison` 2 键报文、NO_WRAP Base64、JPEG 头及 `≤150KB` 上限）、`RunProbeClient`、`RunClient`、`RunSessionController`、`AppConfig`/`ConfigStore`；版本号升至 `versionCode 4 / versionName "2.1"`。
  3. 新增 `FaceAnnotatorView` + `FaceAnnotatorDialog`：轻点 5 下标定关键点（左眼/右眼/鼻尖/左嘴/右嘴）并支持拖拽框与圆点微调、实时 `K()` 指标、镜像切换与上游 JSON 导入导出，接入 `ExecutionConsoleTab` 与 `SettingsCenterTab`。
- **Phase 5C（验证、文档与归档）**：
  1. `:core:runSelfTest`（`RunLog Kotlin selftest passed`）与 `:app:assembleDebug`（`BUILD SUCCESSFUL`）全部通过。
  2. 同步 `UPGRADE_ARCHITECTURE_V2.md`、`UPGRADE_PROGRESS_LOG.md`、`README.md`、`APK_KOTLIN_PROGRESS_AND_BUGFIX_LOG.md`。
  3. 归档产物至 `E:\yunForNewVersion-master\yunForNewVersion-master\APK_输出\RunLog-v2.1-face-compare.apk`：
     - **大小**：`4,738,702` 字节（较 v2.0 仅增 62,879 字节，零额外第三方依赖）
     - **SHA-256**：`1542EA2EF88D537B9159DB02E5941A7B1E7FAEE21D89201BECDCE6C58CCC5571`
- **Phase 5D（收尾缺陷清理与归档刷新）**：
  1. 历史数据归一化与解析修复：`HistoryClient` 切换至 `postJsonChecked`、过滤 `remake="1"` 或 `isQualified!=1` 的不合格记录并统一保留 `{"code":200,"data":...}` 包装；`TaskRepository` 与 `TaskSummaryParser` 改用标准 JSON 解析，彻底修复 `manageList` 排前与引号数字失效问题，入库前统一规范 `data` 外层。
  2. `ProbeEvaluator` 将 `runFaceStatus=null`/空值显式识别为 `CLEAR (OK)`（与 `RunClient` 行为一致）。
  3. 通过 `git rm -r cleaned_json` 移除仓库中残留的 20 份历史轨迹 JSON，对齐 README 开源声明。
  4. 重跑 `:core:runSelfTest` 与 `:app:assembleDebug` 全通过，刷新外置 APK `E:\yunForNewVersion-master\yunForNewVersion-master\APK_输出\RunLog-v2.1-face-compare.apk`：
     - **大小**：`4,853,107` 字节
     - **SHA-256**：`4FCAE734C756409346E6D626B811326B373BD319219D6595F9DF8F0308675B9F`
- **回滚命令**：`git checkout main` 或 `git reset --hard backup/v1.1-pre-v2-upgrade`。
