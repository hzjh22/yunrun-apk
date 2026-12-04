# RunLog v2.0 改进架构书（对齐 `Zirconium233/yunForNewVersion@develop` + 3.6.7 协议 + UI 重构）

- **基准基线**：`yunrun-apk` (`main @ 5197c32`, tag: `backup/v1.1-pre-v2-upgrade`)
- **上游参考**：`Zirconium233/yunForNewVersion@develop` (`15aed08`, 2026-10-08) + 官方客户端 `com.yunzhi.tiyu` `3.6.7` (`versionCode 65`) 反编译分析
- **目标分支**：`feat/v2-develop-sync-ui-overhaul`
- **版本目标**：RunLog Android `2.0` (`versionCode 3`, `versionName "2.0"`)

---

## 1. 现状诊断与上游差距矩阵

原 `RunLog v1.1` 虽然已经打通了“本地配置 + `code=911` 自动适配 + 登录/抓包导入 + 历史提取 + 打表发送”，但在**协议合规性、轨迹多样性、安全防误提交、UI 实用性**上与上游 `develop` 及官方 `3.6.7` APK 存在显著差距：

| 维度 | v1.1 现状（`5197c32`） | 上游 `develop (15aed08)` + `3.6.7 APK` 要求 | v2.0 改进策略 |
|---|---|---|---|
| **请求信封 & 身份** | 固定 `uuid`、固定 `cipherKey/cipherKeyEncrypted`、缺少 `sysVersion` 请求头、无 CookieJar | 每请求生成随机大写 `uuid`、随机 16B SM4 密钥并用 SM2 (`0x04\|\|C1\|\|C3\|\|C2`) 封装、携带 `sysVersion` 头、维护持久化 CookieJar | 默认开启每请求随机 UUID + 随机 SM4/SM2 信封（兼容老路线开关）；对齐 3.6.7 11 项请求头；保留 `code=911` 自动版本适配 |
| **响应解码 & 错误处理** | 仅看 `code=200` 或抛一般异常；未做业务 code 分层与全局脱敏 | 明文 / SM4 / SM4+gzip 三形态统一解码；业务 `code != 200` 立即抛出 `BusinessException` 并停止后续上传；错误摘要统一脱敏 | `:core` 统一三形态解码与 JSON/字段脱敏；任何 split/isStandard/finish 非 200 立即中止，保留 `recordId` 与已确认里程 |
| **分段上报载荷** | 字段名错写成 `time`（单数）；`StepNumber = ((int)mileage)/0.8` 严重失真；`runSteps` 随机生成；点缺 `isRunMock`；未按 `Gson serializeNulls` 序 | `UpPointsModel` 15 字段声明序、`times`（long 复数）、`StepNumber` 由点列 `runStep` 差值派生、`runSteps/speeds/strides` 统一衍生公式；3.6.7 `UpPointModel` 9 字段（含 `isRunMock: "0"`/`"1"`）；`b/c` 显式保留 `null` | `WirePayloadProjector` 使用 Gson `serializeNulls` + 精确字段声明序；完全修复 `times`、`StepNumber`、`isRunMock`、`b/c=null` |
| **结束链与截断** | 直接调用 `run/finish`，`remake="1"`，空 `manageList` 仍写 `[]`；未遵循 `passPointNum` 与 `raSingleMileageMax` | 先按 P1 构造（`remake="0\|{}"`、空 `manageList` 省略键）调 `run/isStandard`，`isCheat=Y` 或未达标则拒绝提交尾批与 `finish`；支持里程上限插值截断及 `passPointNum` 动态批次 | 完整落地 `getHomeRunInfo/getRlStatus → start → 逐点(截断/分批) → isStandard → 尾批 → finish`；支持 `strictIsStandard` 与 `strictFaceGate` 保护 |
| **人脸门禁保护** | 完全忽略 `runFaceStatus` 与 `run/getRlStatus`，存在刷废记录风险 | 跑前只读 `run/getRlStatus` + 检查任务 `runFaceStatus`，明确识别 `Y/N/N0/N1`；识别到人脸任务与审核中状态时阻止或告警 | 新增只读「一键准入探测」卡片与跑前硬/软闸门；明确解释 `Y/N/N0/N1` 与每日时间窗 |
| **轨迹合成与预览** | `driftEnabled` 是死开关，实际毫无作用；无预览地图；仅支持原样打表 | `deform` 二维形变合成引擎（5.5m 重采样 + 法向 OU + 二维漂移 + 衰减跳变 + 长度校准 + 三参数 ±10% 抽签 + 围栏校验）+ 本地 Web 地图预览 | `:core` 纯 Kotlin 移植完整 `DeformRouteEngine` + `RouteFenceValidator`；自绘离线双指缩放 `TrajectoryCanvasView` 实时对照参考线/合成线/围栏 |
| **预览-发送一致性** | 首页与数据页割裂，随机模式下运行前无法确认真实发哪条 | 「预览锁定发送」：②预览直接生成唯一只读执行计划，预览失败即撤销计划；提供 `--dry-run` 假传输演练 | 引入 `RunPlanStore` 唯一事实源：路线工作台预览成功才锁定计划；执行控制台只运行锁定计划，默认开启离线 `FakeApiTransport` Dry-Run 演练 |
| **UI 与代码架构** | 1,676 行巨石 `MainActivity.java`；顶栏假 `5G 89%`；首页假 `72%`；数据页强行随机限看 5 条；配置不可直接编辑 | 清晰的三步工作台（配置 / 预览+对照表 / 执行终端）与学校目录查询 `tools/getUrl_Id.py` | 拆分 `MainActivity` 至 ~250 行；重构为 4 标签页专业工作台（`路线` / `执行` / `数据` / `配置`）；接入 `/api/app/lisshtcool` 学校选择器与可搜索全量任务库 |

---

## 2. 总体分层架构与模块依赖

```text
+---------------------------------------------------------------------------+
|                          :app (Android UI & Runtime)                       |
|                                                                           |
|  MainActivity (Shell / BottomNav / ActivityResult / Lifecycle)            |
|   ├── ui/UiTheme.java                 (统一设计令牌、圆角卡片、语义徽章/按钮) |
|   ├── ui/view/TrajectoryCanvasView    (离线 Canvas 轨迹画布：缩放/平移/围栏) |
|   └── ui/tabs/                                                            |
|        ├── RouteWorkbenchTab          (Tab 1: 打表/Deform 合成/参数/画布)    |
|        ├── ExecutionConsoleTab        (Tab 2: 锁定计划/准入探测/DryRun/终端) |
|        ├── DataLibraryTab             (Tab 3: 学期统计/搜索排序/详情/删除)    |
|        └── SettingsCenterTab          (Tab 4: 学校选择器/抓包/表单/开关)      |
|                                                                           |
|  domain/RunSessionController          (单实例运行状态机、6阶段进度、环形日志)  |
|  data/                                                                    |
|   ├── AppConfig + ConfigStore         (向后兼容配置 + v2 协议/合成参数持久化) |
|   └── RunPlanStore                    (Preview-Locks-Send 唯一执行计划持有) |
|  network/                                                                 |
|   ├── ApiTransport (HttpApiTransport + FakeApiTransport)                  |
|   ├── ApiClient                       (11项3.6.7头 + code=911自适应 + 统一解码)|
|   ├── SchoolDirectoryClient           (POST :9011/api/app/lisshtcool 查询) |
|   ├── LoginClient / HistoryClient     (学校自动解析 / 学期统计与历史提取)     |
|   ├── RunProbeClient                  (只读准入探测：getHomeRunInfo+getRlStatus)|
|   └── RunClient                       (6阶段会话执行、单调节拍、isStandard链)  |
|  task/TaskRepository + TaskDbHelper   (SQLite任务库、GeoJSON导入、单条删除)    |
|  log/FileLog + capture/PcapTextParser (全脱敏文件日志 + 抓包文本解析)         |
+-------------------------------------+-------------------------------------+
                                      | depends on
                                      v
+---------------------------------------------------------------------------+
|                    :core (Pure Kotlin JVM 17 Library)                     |
|                                                                           |
|  crypto/YunCrypto.kt        (MD5 sign, SM4 ECB, SM2 C1C3C2, gzipApk, 脱敏) |
|  protocol/YunExceptions.kt  (HttpStatus / TransportUnknown / Business 等) |
|  protocol/WirePayloadProjector.kt  (3.6.7 UpPointModel/UpPointsModel/P1)  |
|  protocol/ProbeEvaluator.kt        (学校目录/人脸门禁/时间窗/isStandard)   |
|  route/RouteFenceValidator.kt      (GeoJSON 单环 Polygon 校验与线段切分)    |
|  route/DeformRouteEngine.kt        (5.5m重采样/OU游走/漂移/跳变/三向自洽)    |
|  AppConfig.kt / Masking.kt / PcapTextParser.kt / SignUtils.kt / TaskSummary|
|  selftest/SelfTest.kt              (全量离线单元测试 + Dry-Run 载荷验证)    |
+---------------------------------------------------------------------------+
```

### 数据流与核心不变式

1. **Preview-Locks-Send 不变式**：
   `Tab 1 路线工作台` 预览成功 → `RunPlanStore.lockPlan(plan)` 锁定不可变点列、基准指标、指纹 → `Tab 2 执行控制台` 仅展示与运行 `RunPlanStore.getLockedPlan()`；任何参数变更未重刷预览或预览失败（例如围栏越界 / 里程区间连续 5 次未命中），立即清空画布并调用 `RunPlanStore.clearPlan()`，从结构上杜绝“预览 A 却发送 B”。
2. **协议与安全不变式**：
   - `minSdkVersion = 23` 约束下，`:core` 内全量使用 `org.bouncycastle.util.encoders.Base64`，绝不引用 API 26+ 的 `java.util.Base64`。
   - 所有网络日志、异常片段、文件日志均经过敏感字段脱敏（`token` / `password` / `cipherKey` / `md5Key` / `sign` 等）。
   - `FakeApiTransport` 真正使用本地测试 SM2 私钥解开客户端封装的随机 SM4 密钥，并解密验证业务明文体后再按同一 SM4 密钥加密回包，确保 Dry-Run 测试的是完整加解密与线上字段投影链，而不只是跳过加密的空壳。

---

## 3. 阶段划分与验证矩阵

| 阶段 | 核心交付物 | 验收标准 | 回滚点 |
|---|---|---|---|
| **Phase 0** | Git 保护标签 + `UPGRADE_ARCHITECTURE_V2.md` + `UPGRADE_PROGRESS_LOG.md` | 标签 `backup/v1.1-pre-v2-upgrade` 存在；工作分支干净提交 | `git checkout main` |
| **Phase 1** | `:core` 加密/异常/围栏/Deform引擎/3.6.7载荷投影/准入评估 + `SelfTest.kt` | `:core:runSelfTest` 全部通过；Python ↔ Kotlin SM2 线格式跨语言互解通过 | `git revert` / reset |
| **Phase 2** | `:app` 升级 `AppConfig`、`ConfigStore`、`RunPlanStore`、`ApiClient`、`FakeApiTransport`、`SchoolDirectoryClient`、`RunProbeClient`、`RunClient`、`RunSessionController`、`TaskRepository`、`FileLog` | 编译检查与 `:core:runSelfTest` 通过 | — |
| **Phase 3** | `UiTheme`、`TrajectoryCanvasView`、4 个标签页实现、瘦身 `MainActivity` (`~250行`) | `:core:runSelfTest` 与 `:app:assembleDebug` 成功产出 APK | — |
| **Phase 4** | 全量回归验证、开源敏感信息扫描、文档同步 (`README.md`, `APK_KOTLIN_PROGRESS_AND_BUGFIX_LOG.md`, `UPGRADE_PROGRESS_LOG.md`)、归档外置 APK | 零敏感信息泄漏；所有文档与 commit 记录完整；`APK_输出/RunLog-v2.0-develop-sync.apk` 生成 | — |

---

## 4. 开源合规与回滚方案

### 开源合规底线
- 严禁向 `yunrun-apk` 仓库提交：`config.ini` 含凭据副本、真实 token/password/deviceId、抓包原文、真实历史轨迹 JSON、签名 keystore、`*.apk` 产物或 `local.properties`。
- 默认校内服务端点与公共协议密钥仅使用既有的公开常量，不写死任何个人学校 ID 或账号信息。

### 一键回滚方案
若升级过程中或发布后需退回 v1.1 基线：
```powershell
git checkout main
# 或基于基线标签恢复工作分支
git reset --hard backup/v1.1-pre-v2-upgrade
```

---

## 5. v2.1 增量架构：轻量化人脸比对子系统（方案 1）

为补全上游 `Zirconium233/yunForNewVersion@develop` `yun_face.py` 的人脸核验链路，同时避免引入十余 MB 的离线检测模型，v2.1 (`versionCode 4`, `versionName "2.1"`) 采用 **方案 1：App 内轻量化手动 5 点/框一次标注复用 + 兼容上游 JSON 导入导出**：

### 分层设计

1. **`:core` (`com.runlog.core.face.*`) 纯 Kotlin 域逻辑与状态机**：
   - `FaceModels.kt` / `FaceBundleCodec`：定义上游兼容结构（`static.box`、`points[5]`、`score`、`space`、`source_sha256`、`bind_apply{after_exif, mirrored}`），强制内容哈希校验与坐标系声明验证；兼容旧版单标注 JSON。
   - `FaceQualityGate.kt`：完整移植官方 `JTFaceCompareActivity.K()` 与 `DrawResult.b()`（框占宽 40%–65%、上下边距 20%–80%、左右边距 10%–90%、yaw `≤ 0.15`、pitch `0.3..0.8`、roll `≤ 15°`、`score ≥ 0.6`、IEEE-754 除零语义）；提供手动标注左右对称归位与初始人脸框推荐算法。
   - `FaceWindowScheduler.kt`：`windowsFromRandomList` 与逐点 `WindowTrigger`（非单调/负值保护、在途窗口互斥与基线推进、`incompleteWithin` 结束前防漏守卫）。
   - `FaceVerifier.kt`：移植 `JTFaceCompareActivity` 重试与超时预算状态机——立即重试 ≤3 次（间隔 1s）→ 30s 等待态每 3s 轮询，单调时钟 `faceTime + 4s` 严格截止、`REQ_SEND_MIN_MS = 50ms` 下限裁剪、迟到回调丢弃、`code != 200` 进重试、`data.status != "Y"` 终端失败。
2. **`:app` (`com.runlog.face.*` & `com.runlog.ui.*`) Android 图像管线、复用缓存与交互标定**：
   - `FaceImageProcessor.java`：API 23 安全 `ExifInterface(filePath)`（仅处理 tag 3/6/8 → 180/90/270°）+ 可选水平镜像 + 宽 `> 720` 等比缩放 q90（`≤ 720` 保留原寸 q100）+ JPEG 质量阶梯 `80..20` 压至 `≤ 153,600` 字节 + Base64 `NO_WRAP`。
   - `FaceProfileStore.java`：保存原始照片 `face_photo.bin`、`face_detection.json` 与 `face_meta.json` 至 App 私有目录，一次标定校验通过后持久复用；跑前强制执行 S2 全量预检（解码/哈希/取景门/压缩）。
   - `FaceAnnotatorView.java` + `FaceAnnotatorDialog.java`：点击 5 个关键点（点一下落圆点，点完自动套框并支持拖拽微调框与圆点），底部实时刷新 `K()` 四项量化指标，支持镜像预览、撤销/重算/清空以及上游 JSON 双向导入导出。
   - `RunClient.java` + `FakeApiTransport.java`：S2 预检置前于 `/run/start`；仅在任务 `runFaceStatus="Y"` 且账号 `runFaceStudentStatus` 非 `N`/`N0`/`N1` 时按点推进触发 `run/appFace/runFaceInfoComparison`（不额外 gzip，精确 2 键 JSON `faceBaseData`/`recordId`）；Dry-Run 开关支持模拟 `randomList` 抽检窗口并解包校验 JPEG 头 `0xFF 0xD8` 与体积 `≤ 150 KB`。

### 客观限制声明
- 账号必须在官方 App 完成首次注册与审核（`runFaceStudentStatus == "Y"`）；本工具严格**不提供** `run/appFace/runFaceInfo` 自动注册。
- 服务端比对阈值与静态照片活体风控位于云端，离线测试可严格对齐客户端取景门、缩放压缩规则、加密报文结构与超时状态机，最终通过率需由用户真机实测确认。
