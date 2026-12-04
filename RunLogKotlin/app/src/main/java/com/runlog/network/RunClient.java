package com.runlog.network;

import android.os.SystemClock;

import com.runlog.core.crypto.YunCrypto;
import com.runlog.core.protocol.HomeTaskRule;
import com.runlog.core.protocol.IsStandardVerdict;
import com.runlog.core.protocol.ProbeEvaluator;
import com.runlog.core.protocol.CapPointResult;
import com.runlog.core.protocol.WirePayloadProjector;
import com.runlog.core.protocol.YunFaceRequiredException;
import com.runlog.core.protocol.YunIsStandardRejectedException;
import com.runlog.core.protocol.YunRunNotPermittedException;
import com.runlog.core.route.DeformRouteEngine;
import com.runlog.core.route.ManagePointItem;
import com.runlog.core.route.RoutePointRow;
import com.runlog.data.AppConfig;
import com.runlog.data.RunPlanStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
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

    public interface ProgressCallback {
        void onProgress(int percent, String message);
    }

    public RunResult runTable(String taskJson, ProgressCallback callback, StopCheck stopCheck) throws Exception {
        com.runlog.core.route.RoutePreviewResult preview = DeformRouteEngine.buildReplayRoute(taskJson, "replay.json");
        RunPlanStore.LockedRunPlan plan = new RunPlanStore.LockedRunPlan(
                "REPLAY", "replay.json", "replay.json", preview, "legacy bridge", System.currentTimeMillis()
        );
        return executePlan(plan, false, new RunListener() {
            @Override
            public void onStage(int stage, int percent, String message) {
                if (callback != null) callback.onProgress(percent, message);
            }

            @Override
            public void onTelemetry(double currentKm, double targetKm, long elapsedSec, int splitCount, String recordId) {
            }

            @Override
            public void onLog(String line) {
            }
        }, stopCheck);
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

    public RunClient(AppConfig config) {
        this.baseConfig = config;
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

        AppConfig cfg = baseConfig.copy();
        FakeApiTransport fakeTransport = null;
        ApiClient api;
        if (dryRun) {
            int dislikes = "DEFORM".equals(plan.scheme) ? 0 : plan.preview.managePoints.size();
            fakeTransport = new FakeApiTransport(cfg.cipherKeyEncrypted, cfg.cipherKey, dislikes, "N");
            if (blank(cfg.token)) cfg.token = "DRYRUN_TOKEN_000000";
            if (blank(cfg.deviceId)) cfg.deviceId = "DRYRUN_DEVICE_0000000000";
            if (blank(cfg.deviceName)) cfg.deviceName = "Android(DryRun)";
            if (blank(cfg.uuid)) cfg.uuid = "00000000-0000-4000-8000-000000000000";
            if (blank(cfg.schoolHost)) cfg.schoolHost = AppConfig.DEFAULT_SCHOOL_HOST;
            cfg.publicKey = fakeTransport.getTestPublicKeyB64();
            cfg.fixedEnvelope = false;
            api = new ApiClient(cfg, fakeTransport);
            log(listener, "[Dry-Run] 已启用离线 FakeApiTransport（真实 SM2+SM4+gzip 往返校验，零网络请求）");
        } else {
            api = new ApiClient(cfg, new HttpApiTransport());
        }

        double targetKm = plan.preview.sendLengthKm;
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

        if (cfg.strictFaceGate) {
            if ("Y".equalsIgnoreCase(runFaceStatus)) {
                throw new YunFaceRequiredException(
                        "该任务启用人脸核验 (runFaceStatus=Y)，已按严格门禁阻断，避免产生不合格记录",
                        runFaceStatus, stuStatus);
            }
            if ("N1".equalsIgnoreCase(stuStatus)) {
                throw new YunFaceRequiredException(
                        "账号人脸状态为审核中 (runFaceStudentStatus=N1)，官方客户端同样禁跑",
                        runFaceStatus, stuStatus);
            }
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

        stage(listener, STAGE_SPLITS, 18, dryRun ? "正在执行离线分段推演" : "开始逐点推进与分段上报");

        List<RoutePointRow> sourceRows = plan.preview.rows;
        List<RoutePointRow> emitted = new ArrayList<>(sourceRows.size());
        List<RoutePointRow> buffer = new ArrayList<>(uploadBatchSize);

        long epochSec = System.currentTimeMillis() / 1000L;
        long startMonoMs = SystemClock.elapsedRealtime();
        long prevPlannedTime = 0L;
        int splitCount = 0;
        double lastConfirmedMeters = 0.0;

        for (int i = 0; i < sourceRows.size(); i++) {
            checkStop(stopCheck);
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

            if (buffer.size() >= uploadBatchSize) {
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

            if (capped.reachedCap) {
                log(listener, String.format(Locale.US, "[上限截断] 已达任务上限 %.2f km，提前进入结束链", mileageCapMeters / 1000.0));
                break;
            }
        }

        if (emitted.isEmpty()) {
            throw new IllegalStateException("没有产生任何有效上报轨迹点");
        }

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
