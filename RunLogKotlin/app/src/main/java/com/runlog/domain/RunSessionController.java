package com.runlog.domain;

import android.os.Handler;
import android.os.Looper;

import com.runlog.core.crypto.YunCrypto;
import com.runlog.data.AppConfig;
import com.runlog.data.RunPlanStore;
import com.runlog.face.FaceProfileStore;
import com.runlog.log.FileLog;
import com.runlog.network.ApiClient;
import com.runlog.network.RunClient;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;

/**
 * Single-instance execution controller holding live stage, telemetry, and a 2,000-line
 * redacted log ring buffer so switching UI tabs never loses progress or logs.
 */
public final class RunSessionController {

    public interface Observer {
        void onSessionUpdated();
    }

    public static final class Snapshot {
        public final boolean running;
        public final boolean dryRun;
        public final int stage;
        public final int percent;
        public final String stageMessage;
        public final double currentKm;
        public final double targetKm;
        public final long elapsedSec;
        public final int splitCount;
        public final String recordId;
        public final String logsText;

        public Snapshot(
                boolean running,
                boolean dryRun,
                int stage,
                int percent,
                String stageMessage,
                double currentKm,
                double targetKm,
                long elapsedSec,
                int splitCount,
                String recordId,
                String logsText
        ) {
            this.running = running;
            this.dryRun = dryRun;
            this.stage = stage;
            this.percent = percent;
            this.stageMessage = stageMessage;
            this.currentKm = currentKm;
            this.targetKm = targetKm;
            this.elapsedSec = elapsedSec;
            this.splitCount = splitCount;
            this.recordId = recordId;
            this.logsText = logsText;
        }
    }

    private static final int MAX_LOG_LINES = 2000;
    private static final RunSessionController INSTANCE = new RunSessionController();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Deque<String> logLines = new ArrayDeque<>();
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private volatile boolean running = false;
    private volatile boolean stopRequested = false;
    private volatile boolean dryRun = true;
    private volatile int stage = 0;
    private volatile int percent = 0;
    private volatile String stageMessage = "等待锁定路线并开始";
    private volatile double currentKm = 0.0;
    private volatile double targetKm = 0.0;
    private volatile long elapsedSec = 0L;
    private volatile int splitCount = 0;
    private volatile String recordId = "-";
    private Observer observer;

    private RunSessionController() {
    }

    public static RunSessionController get() {
        return INSTANCE;
    }

    public synchronized void setObserver(Observer observer) {
        this.observer = observer;
    }

    public synchronized void appendLog(String rawLine) {
        String safe = YunCrypto.redactJson(rawLine == null ? "" : rawLine);
        String formatted = "[" + timeFmt.format(new Date()) + "] " + safe;
        logLines.addLast(formatted);
        while (logLines.size() > MAX_LOG_LINES) {
            logLines.removeFirst();
        }
        notifyObserver();
    }

    public synchronized void clearLogs() {
        logLines.clear();
        notifyObserver();
    }

    public synchronized Snapshot snapshot() {
        StringBuilder sb = new StringBuilder();
        for (String line : logLines) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        return new Snapshot(
                running,
                dryRun,
                stage,
                percent,
                stageMessage,
                currentKm,
                targetKm,
                elapsedSec,
                splitCount,
                recordId,
                sb.toString()
        );
    }

    public boolean isRunning() {
        return running;
    }

    public void requestStop() {
        if (!running) return;
        stopRequested = true;
        stageMessage = "正在停止执行...";
        appendLog("[控制] 用户请求停止当前会话");
    }

    public synchronized boolean start(
            AppConfig configSnapshot,
            RunPlanStore.LockedRunPlan plan,
            boolean isDryRun,
            FileLog fileLog,
            FaceProfileStore faceProfileStore,
            Runnable onCompleteUi
    ) {
        if (running) return false;
        if (plan == null || plan.preview == null) return false;

        running = true;
        stopRequested = false;
        dryRun = isDryRun;
        stage = RunClient.STAGE_PROBE;
        percent = 2;
        stageMessage = isDryRun ? "初始化离线 Dry-Run 演练..." : "初始化真实跑步会话...";
        currentKm = 0.0;
        targetKm = plan.preview.sendLengthKm;
        elapsedSec = 0L;
        splitCount = 0;
        recordId = "-";
        appendLog("=== 启动会话 (" + (isDryRun ? "Dry-Run 演练" : "真实提交") + ") | " + plan.sourceTitle + " [" + plan.preview.shortFingerprint() + "] ===");
        if (fileLog != null) {
            fileLog.append("启动会话: dryRun=" + isDryRun + ", scheme=" + plan.scheme + ", title=" + plan.sourceTitle);
        }
        // 真实提交挂前台服务 + 唤醒锁，避免息屏进入 Doze 后批间隔被拉长导致时间轴失真；
        // dry-run 不联网且很快就结束，不占用保活。
        if (!isDryRun) {
            try {
                android.content.Context appCtx = com.runlog.app.AppContext.get();
                if (appCtx != null) {
                    com.runlog.service.RunForegroundService.start(appCtx, "跑步会话进行中 · " + plan.sourceTitle);
                    appendLog("[保活] 已启动前台服务与唤醒锁，防止息屏中断计时");
                    if (fileLog != null) fileLog.append("保活: 前台服务已启动");
                }
            } catch (Exception keepAliveEx) {
                String kmsg = keepAliveEx.getMessage() == null
                        ? keepAliveEx.getClass().getSimpleName() : keepAliveEx.getMessage();
                appendLog("[保活] 启动失败（继续执行）: " + kmsg);
                if (fileLog != null) fileLog.append("保活启动失败: " + kmsg);
            }
        }
        notifyObserver();

        new Thread(() -> {
            try {
                RunClient client = new RunClient(configSnapshot, faceProfileStore);
                RunClient.RunResult res = client.executePlan(
                        plan,
                        isDryRun,
                        new RunClient.RunListener() {
                            @Override
                            public void onStage(int s, int pct, String msg) {
                                stage = s;
                                percent = pct;
                                stageMessage = msg;
                                notifyObserver();
                            }

                            @Override
                            public void onTelemetry(double curKm, double tgtKm, long elSec, int splits, String recId) {
                                currentKm = curKm;
                                targetKm = tgtKm;
                                elapsedSec = elSec;
                                splitCount = splits;
                                if (recId != null && !recId.isEmpty()) recordId = recId;
                                notifyObserver();
                            }

                            @Override
                            public void onLog(String line) {
                                appendLog(line);
                                if (fileLog != null) fileLog.append(line);
                            }
                        },
                        () -> stopRequested
                );
                if (fileLog != null) {
                    String learned = ApiClient.learnedEdition();
                    fileLog.append("会话结束: recordId=" + res.recordId + ", splits=" + res.splitCount
                            + ", dryRun=" + res.dryRun + (learned != null ? ", learnedEdition=" + learned : ""));
                }
                appendLog("=== 会话完成：recordId=" + res.recordId + "，已上传 " + res.splitCount + " 批，"
                        + String.format(Locale.US, "%.2f km", res.sentKm) + " ===");
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                stageMessage = "失败/终止: " + msg;
                percent = 0;
                appendLog("[错误] " + msg);
                if (fileLog != null) fileLog.append("会话异常: " + msg);
            } finally {
                running = false;
                stopRequested = false;
                // 无论成功、失败还是被用户停止，都要撤下前台服务并释放唤醒锁
                try {
                    android.content.Context appCtx = com.runlog.app.AppContext.get();
                    if (appCtx != null) {
                        com.runlog.service.RunForegroundService.stop(appCtx);
                    }
                } catch (Exception ignored) {
                    // 停止保活失败不影响会话结果
                }
                notifyObserver();
                if (onCompleteUi != null) {
                    mainHandler.post(onCompleteUi);
                }
            }
        }).start();
        return true;
    }

    private void notifyObserver() {
        final Observer obs = this.observer;
        if (obs != null) {
            mainHandler.post(obs::onSessionUpdated);
        }
    }
}
