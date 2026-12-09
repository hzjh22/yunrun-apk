package com.runlog.network;

import android.os.SystemClock;

import com.runlog.core.crypto.YunCrypto;
import com.runlog.core.face.FaceConstants;
import com.runlog.core.face.FaceOutcome;
import com.runlog.core.face.FaceVerifier;
import com.runlog.core.face.FaceWindow;
import com.runlog.core.face.FaceWindowScheduler;
import com.runlog.core.face.VerifierConfig;
import com.runlog.core.face.WindowTrigger;
import com.runlog.core.protocol.HomeTaskRule;
import com.runlog.core.protocol.IsStandardVerdict;
import com.runlog.core.protocol.ProbeEvaluator;
import com.runlog.core.protocol.CapPointResult;
import com.runlog.core.protocol.WirePayloadProjector;
import com.runlog.core.protocol.YunFaceRequiredException;
import com.runlog.core.protocol.YunFaceRunStopException;
import com.runlog.core.protocol.YunIsStandardRejectedException;
import com.runlog.core.protocol.YunRunNotPermittedException;
import com.runlog.core.route.DeformRouteEngine;
import com.runlog.core.route.ManagePointItem;
import com.runlog.core.route.RoutePointRow;
import com.runlog.data.AppConfig;
import com.runlog.data.RunPlanStore;
import com.runlog.face.FaceProfileStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 3.6.7 protocol-aligned 6-stage run session executor supporting both real transport and offline Dry-Run.
 */
public class RunClient {
    public static final int STAGE_PROBE = 1;
    public static final int STAGE_START = 2;
    public static final int STAGE_SPLITS = 3;
    public static final int STAGE_IS_STANDARD = 4;
    public static final int STAGE_TAIL = 5;
    public static final int STAGE_FINISH = 6;

    public interface RunListener {
        void onStage(int stage, int percent, String message);
        void onTelemetry(double currentKm, double targetKm, long elapsedSec, int splitCount, String recordId);
        void onLog(String line);
    }

    public interface StopCheck {
        boolean shouldStop();
    }

    public static final class RunResult {
        public final String recordId;
        public final int splitCount;
        public final double sentKm;
        public final long elapsedSec;
        public final String responsePreview;
        public final boolean dryRun;

        public RunResult(
                String recordId,
                int splitCount,
                double sentKm,
                long elapsedSec,
                String responsePreview,
                boolean dryRun
        ) {
            this.recordId = recordId;
            this.splitCount = splitCount;
            this.sentKm = sentKm;
            this.elapsedSec = elapsedSec;
            this.responsePreview = responsePreview;
            this.dryRun = dryRun;
        }
    }

    private final AppConfig baseConfig;
    private final FaceProfileStore faceProfileStore;

    public RunClient(AppConfig config) {
        this(config, null);
    }

    public RunClient(AppConfig config, FaceProfileStore faceProfileStore) {
        this.baseConfig = config;
        this.faceProfileStore = faceProfileStore;
    }

    public RunResult executePlan(
            RunPlanStore.LockedRunPlan plan,
            boolean dryRun,
            RunListener listener,
            StopCheck stopCheck
    ) throws Exception {
        if (plan == null || plan.preview == null || plan.preview.rows.size() < 2) {
            throw new IllegalArgumentException("没有可执行的锁定路线，请先在「路线」页面刷新预览");
        }

        double targetKm = plan.preview.sendLengthKm;
        AppConfig cfg = baseConfig.copy();
        FakeApiTransport fakeTransport = null;
        ApiClient api;
        if (dryRun) {
            int dislikes = "DEFORM".equals(plan.scheme) ? 0 : plan.preview.managePoints.size();
            boolean simFace = cfg.dryRunSimulateFace;
            List<Double> dryWindows = simFace ? buildDryRunFaceWindowsKm(targetKm) : Collections.emptyList();
            fakeTransport = new FakeApiTransport(
                    cfg.cipherKeyEncrypted,
                    cfg.cipherKey,
                    dislikes,
                    simFace ? "Y" : "N",
                    dryWindows,
                    "Y"
            );
            if (blank(cfg.token)) cfg.token = "DRYRUN_TOKEN_000000";
            if (blank(cfg.deviceId)) cfg.deviceId = "DRYRUN_DEVICE_0000000000";
            if (blank(cfg.deviceName)) cfg.deviceName = "Android(DryRun)";
            if (blank(cfg.uuid)) cfg.uuid = "00000000-0000-4000-8000-000000000000";
            if (blank(cfg.schoolHost)) cfg.schoolHost = AppConfig.DEFAULT_SCHOOL_HOST;
            cfg.publicKey = fakeTransport.getTestPublicKeyB64();
            cfg.fixedEnvelope = false;
            api = new ApiClient(cfg, fakeTransport);
            log(listener, "[Dry-Run] 已启用离线 FakeApiTransport（真实 SM2+SM4+gzip 往返校验，零网络请求）");
            if (simFace) {
                log(listener, "[Dry-Run] 已启用模拟人脸抽检窗口 randomList=" + dryWindows + " km, faceTime=15s");
            }
        } else {
            api = new ApiClient(cfg, new HttpApiTransport());
        }

        stage(listener, STAGE_PROBE, 6, "正在探测学校任务规则与人脸准入");
        checkStop(stopCheck);

        JSONObject homeObj = api.postJsonChecked("run/getHomeRunInfo", "", false, cfg.fixedEnvelope);
        HomeTaskRule rule = ProbeEvaluator.parseHomeTaskRule(homeObj.toString());

        String raRunArea = "";
        String raType = "";
        String raId = "";
        String schoolId = cfg.schoolId;
        String runFaceStatus = "";
        int raDislikes = 0;
        Integer passPointNum = null;
        double mileageCapMeters = Double.MAX_VALUE;

        if (rule != null) {
            raRunArea = rule.raRunArea;
            raType = rule.raType;
            raId = rule.id;
            if (!blank(rule.schoolId)) schoolId = rule.schoolId;
            runFaceStatus = rule.runFaceStatus;
            raDislikes = rule.raDislikes;
            passPointNum = rule.passPointNum;
            if (rule.raSingleMileageMax > 0.0) {
                mileageCapMeters = rule.raSingleMileageMax * 1000.0;
            }
            log(listener, String.format(
                    Locale.US,
                    "[探测] 任务=%s (%s) 里程=%.1f~%.1fkm 步频=%d~%d 人脸=%s 打卡=%d passPointNum=%s",
                    rule.raName, rule.raType,
                    rule.raSingleMileageMin, rule.raSingleMileageMax,
                    rule.raCadenceMin, rule.raCadenceMax,
                    runFaceStatus.isEmpty() ? "-" : runFaceStatus,
                    raDislikes,
                    passPointNum == null ? "null" : String.valueOf(passPointNum)
            ));
        } else {
            JSONObject taskData = extractTaskData(plan.preview.taskJson);
            raRunArea = firstNonBlank(optStr(taskData, "raRunArea"), optStr(taskData, "runArea"), optStr(taskData, "recordRunArea"));
            raType = firstNonBlank(optStr(taskData, "raType"), optStr(taskData, "recordRaType"));
            raId = firstNonBlank(optStr(taskData, "raId"), optStr(taskData, "runAreaId"), optStr(taskData, "recordRaId"));
            if (blank(schoolId)) schoolId = optStr(taskData, "schoolId");
            log(listener, "[探测] getHomeRunInfo 未返回 cralist，已回退历史任务元数据");
        }

        String stuStatus = "";
        if (!blank(raRunArea)) {
            try {
                String rlReq = new JSONObject().put("raRunArea", raRunArea).toString();
                JSONObject rlObj = api.postJsonChecked("run/getRlStatus", rlReq, false, cfg.fixedEnvelope);
                stuStatus = ProbeEvaluator.parseFaceStudentStatus(rlObj.toString());
                log(listener, "[探测] runFaceStudentStatus=" + (stuStatus.isEmpty() ? "-" : stuStatus)
                        + " (" + ProbeEvaluator.interpretFaceStudentStatus(stuStatus) + ")");
            } catch (Exception e) {
                log(listener, "[探测] getRlStatus 跳过或失败: " + e.getMessage());
            }
        }

        FaceProfileStore.PreparedFaceAsset preparedFace = null;
        boolean isFaceTask = "Y".equalsIgnoreCase(runFaceStatus);
        if (isFaceTask) {
            if ("N1".equalsIgnoreCase(stuStatus)) {
                throw new YunFaceRequiredException(
                        "账号人脸状态为审核中 (runFaceStudentStatus=N1)，官方客户端同样禁跑",
                        runFaceStatus, stuStatus);
            }
            if ("N".equalsIgnoreCase(stuStatus) || "N0".equalsIgnoreCase(stuStatus)) {
                throw new YunFaceRequiredException(
                        "账号学生人脸状态为 " + stuStatus + "（需先在官方 App 完成人脸采集，本工具不提供自动采集）",
                        runFaceStatus, stuStatus);
            }
            if (!cfg.faceCompareEnabled) {
                if (cfg.strictFaceGate) {
                    throw new YunFaceRequiredException(
                            "任务要求人脸核验 (runFaceStatus=Y)，当前已在配置中心关闭本地照片比对管线",
                            runFaceStatus, stuStatus);
                }
                log(listener, "[人脸门禁] 警告：任务要求人脸且本地比对管线已关闭（非严格模式继续）");
            } else {
                if (faceProfileStore == null) {
                    throw new YunFaceRequiredException(
                            "任务要求人脸核验 (runFaceStatus=Y)，未提供人脸照片存储实例（未创建任何跑步记录）",
                            runFaceStatus, stuStatus);
                }
                try {
                    stage(listener, STAGE_PROBE, 10, "正在预检人脸照片与标注（质量门/压缩）");
                    preparedFace = faceProfileStore.prepareAndValidate();
                    String shaHead = preparedFace.sha256.length() > 12
                            ? preparedFace.sha256.substring(0, 12) : preparedFace.sha256;
                    log(listener, String.format(
                            Locale.US,
                            "[人脸预检] 照片+标注预检通过 (压缩 %.1f KB, sha256=%s..., 框宽 %.1f%%, 尺寸=%dx%d)，将在窗口复用缓存",
                            preparedFace.jpegBytes.length / 1024.0,
                            shaHead,
                            preparedFace.gateResult.widthRatio * 100.0,
                            preparedFace.finalWidth,
                            preparedFace.finalHeight
                    ));
                } catch (Exception faceEx) {
                    throw new YunFaceRequiredException(
                            "任务要求人脸核验 (runFaceStatus=Y)，本地照片预检未通过："
                                    + faceEx.getMessage() + "（未创建任何跑步记录）",
                            runFaceStatus, stuStatus);
                }
            }
        } else if (cfg.strictFaceGate && "N1".equalsIgnoreCase(stuStatus)) {
            throw new YunFaceRequiredException(
                    "账号人脸状态为审核中 (runFaceStudentStatus=N1)，官方客户端同样禁跑",
                    runFaceStatus, stuStatus);
        }

        if ("DEFORM".equals(plan.scheme) && raDislikes > 0) {
            throw new IllegalStateException("该任务要求踩点 (raDislikes=" + raDislikes + ")，合成路线暂不支持踩点，请改用打表回放");
        }

        int uploadBatchSize = WirePayloadProjector.computeUploadBatchSize(passPointNum, cfg.splitCountFallback);
        log(listener, "[批次] uploadBatchSize=" + uploadBatchSize + " (passPointNum=" + passPointNum + ", fallback=" + cfg.splitCountFallback + ")");

        checkStop(stopCheck);
        stage(listener, STAGE_START, 14, "正在请求 /run/start 创建会话");
        String startPayload = WirePayloadProjector.buildStartJson(raRunArea, raType, raId);
        JSONObject startRoot = api.postJsonChecked("run/start", startPayload, false, cfg.fixedEnvelope);
        JSONObject startData = startRoot.optJSONObject("data");
        if (startData == null) {
            throw new IllegalStateException("run/start 缺少 data 对象");
        }
        String recordId = startData.optString("id", "").trim();
        String recordStartTime = startData.optString("recordStartTime", "").trim();
        String userName = startData.optString("studentId", "").trim();
        String canSport = startData.optString("canSport", "").trim().toUpperCase(Locale.US);

        log(listener, "[start] recordId=" + recordId + " recordStartTime=" + recordStartTime
                + " canSport=" + (canSport.isEmpty() ? "-" : canSport));
        telemetry(listener, 0.0, targetKm, 0L, 0, recordId);

        if ("N".equals(canSport)) {
            String warn = startData.optString("warnContent", "");
            throw new YunRunNotPermittedException("服务端拒绝开始跑步 (canSport=N): " + warn, recordId);
        }

        Integer parsedFaceTime = null;
        if (startData.has("faceTime") && !startData.isNull("faceTime")) {
            double ftRaw = startData.optDouble("faceTime", Double.NaN);
            if (!Double.isNaN(ftRaw) && Double.isFinite(ftRaw)) {
                parsedFaceTime = Math.max(FaceConstants.FACE_TIME_FLOOR, (int) Math.round(ftRaw));
            }
        }
        List<Double> randomKmList = new ArrayList<>();
        JSONArray rndArr = startData.optJSONArray("randomList");
        if (rndArr != null) {
            for (int idx = 0; idx < rndArr.length(); idx++) {
                double kmVal = rndArr.optDouble(idx, Double.NaN);
                if (!Double.isNaN(kmVal) && Double.isFinite(kmVal)) {
                    randomKmList.add(kmVal);
                }
            }
        }

        WindowTrigger faceTrigger = null;
        int effectiveFaceTime = parsedFaceTime == null ? FaceConstants.FACE_TIME_FLOOR : parsedFaceTime;
        if (isFaceTask && cfg.faceCompareEnabled) {
            if (randomKmList.isEmpty()) {
                throw new YunFaceRequiredException(
                        "runFaceStatus=Y 但 /run/start 响应缺少 randomList 人脸窗口参数，不默认放行，自动流程已停止",
                        runFaceStatus, stuStatus);
            }
            if (parsedFaceTime == null) {
                throw new YunFaceRequiredException(
                        "runFaceStatus=Y 但 /run/start 响应缺少或非法 faceTime 参数，窗口时长无法设定，自动流程已停止",
                        runFaceStatus, stuStatus);
            }
            faceTrigger = new WindowTrigger(FaceWindowScheduler.windowsFromRandomList(recordId, randomKmList));
            log(listener, "[start] 已装载 " + randomKmList.size() + " 个人脸抽检窗口: " + randomKmList
                    + " km，faceTime=" + effectiveFaceTime + "s (单窗口预算 "
                    + (effectiveFaceTime + FaceConstants.WINDOW_LEAD_SECONDS) + "s)");
        } else if (!isFaceTask && ((parsedFaceTime != null && parsedFaceTime > 0) || !randomKmList.isEmpty())) {
            log(listener, "[start] 提示：响应含 faceTime/randomList 但任务 runFaceStatus="
                    + (runFaceStatus.isEmpty() ? "N" : runFaceStatus) + "，不会发送人脸比对请求");
        }

        stage(listener, STAGE_SPLITS, 18, dryRun ? "正在执行离线分段推演" : "开始逐点推进与分段上报");

        List<RoutePointRow> sourceRows = plan.preview.rows;
        List<RoutePointRow> emitted = new ArrayList<>(sourceRows.size());
        List<RoutePointRow> buffer = new ArrayList<>(uploadBatchSize);

        long epochSec = System.currentTimeMillis() / 1000L;
        long startMonoMs = SystemClock.elapsedRealtime();
        long prevPlannedTime = 0L;
        int splitCount = 0;
        double lastConfirmedMeters = 0.0;
        int maxMileageMeters = 0;
        final String[] faceBlockHolder = new String[1];

        for (int i = 0; i < sourceRows.size(); i++) {
            checkStop(stopCheck);
            if (faceBlockHolder[0] != null) {
                throw new YunFaceRunStopException(faceBlockHolder[0], recordId);
            }
            RoutePointRow src = sourceRows.get(i);
            long deltaSec = Math.max(0L, src.runTime - prevPlannedTime);
            prevPlannedTime = src.runTime;

            if (!dryRun && i > 0) {
                if (cfg.realTimePacing) {
                    sleepMonotonicInterruptible(deltaSec * 1000L, stopCheck);
                } else {
                    sleepMonotonicInterruptible(120L, stopCheck);
                }
            }

            long elapsedSec;
            if (dryRun || !cfg.realTimePacing) {
                elapsedSec = src.runTime;
            } else {
                long monoElapsed = Math.round((SystemClock.elapsedRealtime() - startMonoMs) / 1000.0);
                elapsedSec = Math.max(src.runTime, monoElapsed);
                if (!emitted.isEmpty()) {
                    RoutePointRow prev = emitted.get(emitted.size() - 1);
                    elapsedSec = Math.max(elapsedSec, prev.runTime + Math.max(1L, deltaSec));
                }
            }

            int runStep = src.runStep;
            if ("DEFORM".equals(plan.scheme)) {
                runStep = (int) Math.floor(elapsedSec * plan.preview.sendCadenceSpm / 60.0);
            }

            String speed = src.speed;
            RoutePointRow prevEmitted = emitted.isEmpty() ? null : emitted.get(emitted.size() - 1);
            if (prevEmitted != null) {
                speed = DeformRouteEngine.clientSpeed(
                        src.runMileage - prevEmitted.runMileage,
                        elapsedSec - prevEmitted.runTime
                );
            }

            RoutePointRow liveRow = new RoutePointRow(
                    src.point,
                    src.lon,
                    src.lat,
                    src.runMileage,
                    elapsedSec,
                    runStep,
                    speed,
                    "1",
                    src.isFence,
                    "0",
                    String.valueOf(epochSec + elapsedSec)
            );

            CapPointResult capped = WirePayloadProjector.capPointAtMileage(liveRow, prevEmitted, mileageCapMeters);
            RoutePointRow finalRow = capped.point;
            emitted.add(finalRow);
            buffer.add(finalRow);
            maxMileageMeters = Math.max(maxMileageMeters, (int) finalRow.runMileage);

            if (buffer.size() >= uploadBatchSize) {
                if (faceBlockHolder[0] != null) {
                    throw new YunFaceRunStopException(faceBlockHolder[0], recordId);
                }
                String splitJson = WirePayloadProjector.buildSplitJson(
                        recordId, userName, schoolId, buffer, cfg.stridesFallback
                );
                JSONObject splitResp = api.postJsonChecked("run/splitPointCheating", splitJson, true, cfg.fixedEnvelope);
                splitCount++;
                lastConfirmedMeters = finalRow.runMileage;
                buffer.clear();
                int pct = 18 + (int) Math.round(64.0 * (i + 1) / sourceRows.size());
                String msg = "已上传分段 #" + splitCount + " (" + (i + 1) + "/" + sourceRows.size() + " 点, "
                        + String.format(Locale.US, "%.2f km", lastConfirmedMeters / 1000.0) + ")";
                stage(listener, STAGE_SPLITS, Math.min(82, pct), msg);
                telemetry(listener, lastConfirmedMeters / 1000.0, targetKm, elapsedSec, splitCount, recordId);
                log(listener, "[split#" + splitCount + "] code=" + splitResp.optInt("code") + " msg=" + splitResp.optString("msg"));
            } else if (i % 15 == 0 || capped.reachedCap) {
                int pct = 18 + (int) Math.round(64.0 * (i + 1) / sourceRows.size());
                telemetry(listener, finalRow.runMileage / 1000.0, targetKm, elapsedSec, splitCount, recordId);
                stage(listener, STAGE_SPLITS, Math.min(82, pct),
                        String.format(Locale.US, "推进中 %.2f / %.2f km", finalRow.runMileage / 1000.0, targetKm));
            }

            handleFaceMileage(
                    finalRow.runMileage,
                    dryRun,
                    cfg,
                    api,
                    recordId,
                    effectiveFaceTime,
                    faceTrigger,
                    preparedFace,
                    faceBlockHolder,
                    listener,
                    stopCheck,
                    i,
                    sourceRows.size()
            );

            if (capped.reachedCap) {
                log(listener, String.format(Locale.US, "[上限截断] 已达任务上限 %.2f km，提前进入结束链", mileageCapMeters / 1000.0));
                break;
            }
        }

        if (emitted.isEmpty()) {
            throw new IllegalStateException("没有产生任何有效上报轨迹点");
        }
        assertFaceWindowsReadyForFinish(faceTrigger, faceBlockHolder[0], maxMileageMeters, recordId);

        RoutePointRow lastEmitted = emitted.get(emitted.size() - 1);
        int finalDuration = Math.max(1, (int) lastEmitted.runTime);
        double finalMileageKm = lastEmitted.runMileage / 1000.0;
        double finalPace = finalMileageKm > 0.0 ? (finalDuration / 60.0) / finalMileageKm : plan.preview.sendPaceMinKm;
        double finalCadence = lastEmitted.runStep > 0
                ? lastEmitted.runStep * 60.0 / finalDuration
                : plan.preview.sendCadenceSpm;
        List<ManagePointItem> manageList = plan.preview.managePoints;

        String p1Json = WirePayloadProjector.buildFinishJson(
                finalMileageKm,
                finalCadence,
                finalPace,
                manageList.size(),
                manageList,
                raRunArea,
                raId,
                raType,
                recordId,
                finalDuration,
                recordStartTime,
                cfg.deviceName,
                cfg.sysVersion,
                cfg.appEdition
        );

        checkStop(stopCheck);
        stage(listener, STAGE_IS_STANDARD, 86, "正在执行 /run/isStandard 结束前预检");
        JSONObject stdObj = api.postJsonChecked("run/isStandard", p1Json, false, cfg.fixedEnvelope);
        IsStandardVerdict verdict = ProbeEvaluator.evaluateIsStandard(stdObj.toString());
        log(listener, "[isStandard] isStandard=" + verdict.isStandard
                + " isCheat=" + verdict.isCheat
                + " msg=" + verdict.msg
                + " listCount=" + verdict.listCount);
        // 逐条打印未达标原因：不打印的话只能看到数量，无从判断是哪项指标出问题
        if (verdict.listItems != null && !verdict.listItems.isEmpty()) {
            for (int li = 0; li < verdict.listItems.size(); li++) {
                log(listener, "[isStandard] 未达标原因#" + (li + 1) + ": " + verdict.listItems.get(li));
            }
        }

        if ("Y".equals(verdict.isCheat) || (cfg.strictIsStandard && !verdict.approved)) {
            throw new YunIsStandardRejectedException(verdict.isStandard, verdict.isCheat, verdict.msg);
        }

        if (!buffer.isEmpty()) {
            checkStop(stopCheck);
            stage(listener, STAGE_TAIL, 92, "正在补传尾批 " + buffer.size() + " 点");
            if (buffer.size() == 1 && emitted.size() >= 2) {
                buffer.add(0, emitted.get(emitted.size() - 2));
            }
            if (buffer.size() >= 2) {
                String tailJson = WirePayloadProjector.buildSplitJson(
                        recordId, userName, schoolId, buffer, cfg.stridesFallback
                );
                JSONObject tailResp = api.postJsonChecked("run/splitPointCheating", tailJson, true, cfg.fixedEnvelope);
                splitCount++;
                lastConfirmedMeters = lastEmitted.runMileage;
                log(listener, "[尾批#" + splitCount + "] code=" + tailResp.optInt("code") + " msg=" + tailResp.optString("msg"));
            }
            buffer.clear();
        }

        checkStop(stopCheck);
        assertFaceWindowsReadyForFinish(faceTrigger, faceBlockHolder[0], maxMileageMeters, recordId);
        stage(listener, STAGE_FINISH, 96, "正在提交 /run/finish");
        JSONObject finishResp = api.postJsonChecked("run/finish", p1Json, false, cfg.fixedEnvelope);
        String finishPreview = YunCrypto.redactJson(finishResp.toString());
        log(listener, "[finish] " + finishPreview);

        if (fakeTransport != null) {
            List<FakeApiTransport.CallRecord> calls = fakeTransport.getRecords();
            log(listener, "[Dry-Run] 假传输共验证 " + calls.size() + " 次加密请求信封，全部通过 3.6.7 线上字段断言");
        }

        telemetry(listener, finalMileageKm, targetKm, finalDuration, splitCount, recordId);
        stage(listener, STAGE_FINISH, 100, (dryRun ? "[演练完成] " : "[跑步完成] ") + "recordId=" + recordId);
        return new RunResult(recordId, splitCount, finalMileageKm, finalDuration, finishPreview, dryRun);
    }

    private static void sleepMonotonicInterruptible(long delayMs, StopCheck stopCheck) throws InterruptedException {
        if (delayMs <= 0L) return;
        long deadline = SystemClock.elapsedRealtime() + delayMs;
        while (true) {
            checkStop(stopCheck);
            long remain = deadline - SystemClock.elapsedRealtime();
            if (remain <= 0L) break;
            Thread.sleep(Math.min(200L, remain));
        }
    }

    private static void checkStop(StopCheck stopCheck) throws InterruptedException {
        if (stopCheck != null && stopCheck.shouldStop()) {
            throw new InterruptedException("用户已请求停止运行");
        }
    }

    private static List<Double> buildDryRunFaceWindowsKm(double targetKm) {
        List<Double> out = new ArrayList<>();
        if (targetKm >= 0.6) {
            double w1 = Math.max(0.05, Math.round(targetKm * 0.35 * 100.0) / 100.0);
            double w2 = Math.round(targetKm * 0.72 * 100.0) / 100.0;
            out.add(w1);
            if (w2 > w1 + 0.02 && w2 <= targetKm - 0.02) {
                out.add(w2);
            }
        } else if (targetKm > 0.05) {
            double w = Math.max(0.02, Math.min(targetKm - 0.01, Math.round(targetKm * 0.5 * 100.0) / 100.0));
            out.add(w);
        }
        return out;
    }

    private static void handleFaceMileage(
            double meters,
            boolean dryRun,
            AppConfig cfg,
            ApiClient api,
            String recordId,
            int faceTimeSec,
            WindowTrigger faceTrigger,
            FaceProfileStore.PreparedFaceAsset preparedFace,
            String[] faceBlockHolder,
            RunListener listener,
            StopCheck stopCheck,
            int pointIdx,
            int totalPoints
    ) throws Exception {
        if (faceTrigger == null || faceBlockHolder[0] != null || preparedFace == null) return;
        FaceWindow triggered = faceTrigger.onDistance(meters / 1000.0);
        if (triggered == null) return;

        triggered.voiceSecond = SystemClock.elapsedRealtime() / 1000.0;
        double kmNow = meters / 1000.0;
        int pct = Math.min(82, 18 + (int) Math.round(64.0 * (pointIdx + 1) / Math.max(1, totalPoints)));
        stage(listener, STAGE_SPLITS, pct, String.format(
                Locale.US, "人脸窗口 %s 触发 @ %.2f km，正在比对...", triggered.idStr, kmNow));
        log(listener, String.format(
                Locale.US, "[人脸] 窗口 %s 触发 @ %.3f km (目标 %.3f km)",
                triggered.idStr, kmNow, triggered.windowM / 1000.0));

        long totalWindowMs = (faceTimeSec + FaceConstants.WINDOW_LEAD_SECONDS) * 1000L;
        long deadlineMs = SystemClock.elapsedRealtime() + totalWindowMs;

        long voiceLeadMs = dryRun ? 0L : Math.min(
                FaceConstants.VOICE_LEAD_MS,
                Math.max(0L, deadlineMs - SystemClock.elapsedRealtime())
        );
        if (voiceLeadMs > 0L) {
            sleepMonotonicInterruptible(voiceLeadMs, stopCheck);
        }
        if (SystemClock.elapsedRealtime() >= deadlineMs) {
            faceTrigger.inFlight = false;
            triggered.uploadSuccess = "N";
            triggered.compareSuccess = "";
            triggered.reason = "语音引导阶段截止已到";
            faceBlockHolder[0] = "人脸窗口 " + triggered.idStr + " 语音引导阶段截止已到（faceTime+4s 耗尽）";
            log(listener, "[人脸] " + faceBlockHolder[0]);
            return;
        }

        VerifierConfig vcfg = dryRun
                ? new VerifierConfig(3, 10L, 200L, 30L)
                : new VerifierConfig(3, 1000L, 30000L, 3000L);
        final String reqBody = FaceVerifier.buildCompareBody(recordId, preparedFace.base64NoWrap);

        FaceVerifier verifier = new FaceVerifier(
                vcfg,
                (bytes, budgetRemMs) -> {
                    try {
                        int timeoutMs = budgetRemMs == null
                                ? 20000
                                : (int) Math.max(100L, Math.min(20000L, budgetRemMs));
                        JSONObject resp = api.postJsonUnchecked(
                                FaceConstants.COMPARE_PATH,
                                reqBody,
                                false,
                                cfg.fixedEnvelope,
                                timeoutMs,
                                timeoutMs
                        );
                        return FaceVerifier.parseCompareResponse(resp.toString());
                    } catch (Exception ex) {
                        String detail = ex.getClass().getSimpleName() + ": "
                                + (ex.getMessage() == null ? "" : ex.getMessage());
                        return new FaceOutcome("transport_failed", null, "", detail, 0);
                    }
                },
                SystemClock::elapsedRealtime,
                ms -> {
                    try {
                        sleepMonotonicInterruptible(ms, stopCheck);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                },
                () -> (stopCheck != null && stopCheck.shouldStop())
                        || faceBlockHolder[0] != null
                        || Thread.currentThread().isInterrupted(),
                line -> log(listener, line),
                deadlineMs
        );

        FaceOutcome outcome = verifier.run(preparedFace.jpegBytes);
        faceTrigger.inFlight = false;
        checkStop(stopCheck);

        if ("success".equals(outcome.state)) {
            triggered.uploadSuccess = "Y";
            triggered.compareSuccess = "Y";
            triggered.reason = outcome.msg;
            log(listener, "[人脸比对] 窗口 " + triggered.idStr + " 通过 (data.status=Y, 尝试 "
                    + outcome.attempts + " 次)，跑步继续");
        } else if ("compare_failed".equals(outcome.state)) {
            triggered.uploadSuccess = "Y";
            triggered.compareSuccess = "N";
            triggered.reason = outcome.msg.isEmpty() ? outcome.detail : outcome.msg;
            throw new YunFaceRunStopException(
                    "人脸比对未通过（" + triggered.reason + "），不自动提交 finish，保留现场 recordId=" + recordId,
                    recordId
            );
        } else if ("expired".equals(outcome.state)) {
            if (triggered.uploadSuccess.isEmpty()) triggered.uploadSuccess = "N";
            triggered.compareSuccess = "";
            triggered.reason = outcome.msg;
            faceBlockHolder[0] = outcome.msg + "（窗口预算 faceTime+4s 耗尽，不再发送 split/finish）";
            log(listener, "[人脸比对] " + faceBlockHolder[0]);
        } else if ("session_terminated".equals(outcome.state)) {
            triggered.uploadSuccess = "N";
            triggered.compareSuccess = "";
            triggered.reason = "会话终止";
            faceBlockHolder[0] = "人脸会话已终止（丢弃迟到回调）";
            log(listener, "[人脸比对] " + faceBlockHolder[0]);
        } else {
            triggered.uploadSuccess = "N";
            triggered.compareSuccess = "";
            triggered.reason = outcome.msg.isEmpty() ? outcome.detail : outcome.msg;
            throw new YunFaceRunStopException(
                    "人脸上传未确认成功（" + triggered.reason + "），结果未知，已停止后续流程 recordId=" + recordId,
                    recordId
            );
        }
    }

    private static void assertFaceWindowsReadyForFinish(
            WindowTrigger faceTrigger,
            String faceBlockReason,
            int maxMileageMeters,
            String recordId
    ) {
        if (faceBlockReason != null) {
            throw new YunFaceRunStopException(faceBlockReason, recordId);
        }
        if (faceTrigger == null) return;
        List<FaceWindow> incomplete = faceTrigger.incompleteWithin(maxMileageMeters);
        if (!incomplete.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < incomplete.size(); k++) {
                FaceWindow w = incomplete.get(k);
                if (k > 0) sb.append("; ");
                sb.append(w.idStr).append("(").append((int) w.windowM).append("m, show=").append(w.isShow)
                        .append(", cmp=").append(w.compareSuccess.isEmpty() ? "-" : w.compareSuccess).append(")");
            }
            throw new YunFaceRunStopException(
                    String.format(Locale.US, "经过范围 %.3f km 内存在 %d 个未完成人脸窗口 [%s]，拒绝提交 finish",
                            maxMileageMeters / 1000.0, incomplete.size(), sb),
                    recordId
            );
        }
    }

    private static void stage(RunListener listener, int stage, int pct, String msg) {
        if (listener != null) listener.onStage(stage, pct, msg);
    }

    private static void telemetry(RunListener listener, double curKm, double tgtKm, long elapsedSec, int splits, String recId) {
        if (listener != null) listener.onTelemetry(curKm, tgtKm, elapsedSec, splits, recId);
    }

    private static void log(RunListener listener, String line) {
        if (listener != null) listener.onLog(line);
    }

    private static JSONObject extractTaskData(String json) {
        try {
            JSONObject root = new JSONObject(json);
            JSONObject data = root.optJSONObject("data");
            return data == null ? root : data;
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }

    private static String optStr(JSONObject obj, String key) {
        if (obj == null || key == null || !obj.has(key)) return "";
        Object v = obj.opt(key);
        return v == null || v == JSONObject.NULL ? "" : String.valueOf(v).trim();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (!blank(v)) return v.trim();
        }
        return "";
    }

    private static boolean blank(String v) {
        return v == null || v.trim().isEmpty();
    }
}
