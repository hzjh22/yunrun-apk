package com.runlog.ui.tabs;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.runlog.core.protocol.ProbeCheckItem;
import com.runlog.core.protocol.ProbeReport;
import com.runlog.data.AppConfig;
import com.runlog.data.ConfigValidationResult;
import com.runlog.data.ConfigValidator;
import com.runlog.data.RunPlanStore;
import com.runlog.domain.RunSessionController;
import com.runlog.network.ApiClient;
import com.runlog.network.RunClient;
import com.runlog.network.RunProbeClient;
import com.runlog.ui.TabHostCallbacks;
import com.runlog.ui.UiTheme;

import java.util.Locale;

/**
 * Tab 2: Execution Console (Locked plan summary, read-only admission probe, Dry-Run switch,
 * 6-stage progress stepper, live telemetry, and monospace terminal).
 */
public class ExecutionConsoleTab implements RunSessionController.Observer {
    private final TabHostCallbacks host;

    private volatile boolean probing = false;
    private ProgressBar progressBar;
    private TextView stageStatusText;
    private TextView[] stagePills;
    private TextView telPct;
    private TextView telDist;
    private TextView telTime;
    private TextView telSplits;
    private TextView logTextView;
    private ScrollView logScrollView;
    private Button startButton;
    private Button stopButton;

    public ExecutionConsoleTab(TabHostCallbacks host) {
        this.host = host;
    }

    public View build() {
        Context ctx = host.activity();
        AppConfig cfg = host.config();
        RunPlanStore.LockedRunPlan plan = RunPlanStore.get().getLockedPlan();
        ProbeReport probeReport = RunPlanStore.get().getProbeReport();

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);

        // 1. Locked Plan Card
        LinearLayout planCard = UiTheme.card(ctx);
        if (plan == null || plan.preview == null) {
            planCard.addView(UiTheme.sectionHeader(ctx, "发送计划（未锁定）", "执行控制台严格跟随路线工作台的预览", "空", UiTheme.AMBER_SOFT, UiTheme.AMBER_DEEP));
            String err = RunPlanStore.get().getLastPreviewError();
            planCard.addView(UiTheme.bodyText(ctx, err.isEmpty()
                    ? "请先在「路线」页面刷新并生成一次预览，这里会自动锁定只读发送计划。"
                    : "上次预览未通过：" + err));
            Button gotoRoute = UiTheme.primaryBtn(ctx, "前往路线工作台 →", v -> host.switchToTab(TabHostCallbacks.TAB_ROUTE));
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1, -2);
            glp.setMargins(0, UiTheme.dp(ctx, 10), 0, 0);
            planCard.addView(gotoRoute, glp);
        } else {
            planCard.addView(UiTheme.sectionHeader(
                    ctx,
                    "已锁定发送计划（只读）",
                    plan.parameterSummary,
                    "DEFORM".equals(plan.scheme) ? "Deform 合成" : "打表回放",
                    UiTheme.PRIMARY_SOFT, UiTheme.PRIMARY_DEEP
            ));
            GridLayout stats = UiTheme.statGrid(ctx, 4);
            stats.addView(UiTheme.statCell(ctx, "里程", String.format(Locale.US, "%.2f km", plan.preview.sendLengthKm)));
            stats.addView(UiTheme.statCell(ctx, "配速", String.format(Locale.US, "%.2f", plan.preview.sendPaceMinKm)));
            stats.addView(UiTheme.statCell(ctx, "步频", String.format(Locale.US, "%.0f", plan.preview.sendCadenceSpm)));
            stats.addView(UiTheme.statCell(ctx, "点数", String.valueOf(plan.preview.rows.size())));
            planCard.addView(stats);
            planCard.addView(UiTheme.bodyText(ctx, "来源：" + plan.sourceTitle + " ｜ 指纹：" + plan.preview.shortFingerprint()));
        }
        root.addView(planCard);

        // 2. Pre-Run Read-Only Admission Probe Card
        LinearLayout probeCard = UiTheme.card(ctx);
        probeCard.addView(UiTheme.sectionHeader(
                ctx,
                "跑前准入探测（只读不建记录）",
                "查询 /run/getHomeRunInfo + /run/getRlStatus 核对人脸与时段要求",
                probeReport == null ? "未探测" : (probeReport.canProceedStrict ? "允许开跑" : "有阻断"),
                probeReport == null ? 0xFFF1F5F9 : (probeReport.canProceedStrict ? UiTheme.TEAL_SOFT : UiTheme.DANGER_SOFT),
                probeReport == null ? UiTheme.INK_MUTED : (probeReport.canProceedStrict ? UiTheme.TEAL_DEEP : UiTheme.DANGER_DEEP)
        ));

        if (probeReport != null) {
            LinearLayout gateBadges = new LinearLayout(ctx);
            gateBadges.setOrientation(LinearLayout.HORIZONTAL);
            gateBadges.setPadding(0, 0, 0, UiTheme.dp(ctx, 6));
            String taskFace = probeReport.homeRule == null || probeReport.homeRule.runFaceStatus.isEmpty()
                    ? "-" : probeReport.homeRule.runFaceStatus;
            boolean faceBad = "Y".equals(taskFace);
            gateBadges.addView(UiTheme.badge(
                    ctx,
                    "任务人脸: " + taskFace,
                    faceBad ? UiTheme.DANGER_SOFT : UiTheme.TEAL_SOFT,
                    faceBad ? UiTheme.DANGER_DEEP : UiTheme.TEAL_DEEP
            ));
            View sp = new View(ctx);
            gateBadges.addView(sp, new LinearLayout.LayoutParams(UiTheme.dp(ctx, 6), 1));
            String stu = probeReport.faceStudentStatus.isEmpty() ? "-" : probeReport.faceStudentStatus;
            gateBadges.addView(UiTheme.badge(
                    ctx,
                    "学生状态: " + stu,
                    "N1".equals(stu) ? UiTheme.DANGER_SOFT : UiTheme.PRIMARY_SOFT,
                    "N1".equals(stu) ? UiTheme.DANGER_DEEP : UiTheme.PRIMARY_DEEP
            ));
            View sp2 = new View(ctx);
            gateBadges.addView(sp2, new LinearLayout.LayoutParams(UiTheme.dp(ctx, 6), 1));
            gateBadges.addView(UiTheme.badge(
                    ctx,
                    "时段: " + probeReport.timeWindowText,
                    probeReport.inTimeWindow ? UiTheme.TEAL_SOFT : UiTheme.AMBER_SOFT,
                    probeReport.inTimeWindow ? UiTheme.TEAL_DEEP : UiTheme.AMBER_DEEP
            ));
            probeCard.addView(gateBadges);

            for (ProbeCheckItem item : probeReport.checks) {
                int bg = "OK".equals(item.severity) ? UiTheme.TEAL_SOFT
                        : ("WARN".equals(item.severity) ? UiTheme.AMBER_SOFT : UiTheme.DANGER_SOFT);
                int fg = "OK".equals(item.severity) ? UiTheme.TEAL_DEEP
                        : ("WARN".equals(item.severity) ? UiTheme.AMBER_DEEP : UiTheme.DANGER_DEEP);
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, UiTheme.dp(ctx, 3), 0, UiTheme.dp(ctx, 3));
                row.addView(UiTheme.badge(ctx, item.severity, bg, fg));
                TextView txt = UiTheme.bodyText(ctx, "  " + item.label + "：" + item.detail);
                txt.setTextSize(12);
                row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));
                probeCard.addView(row);
            }
        } else {
            probeCard.addView(UiTheme.bodyText(ctx, "建议每次真实开跑前先点一次探测，确认当前账号没有触发人脸核验且处于规定跑步时段内。"));
        }

        Button probeBtn = UiTheme.secondaryBtn(ctx, probing ? "探测中..." : "一键准入探测", v -> runAdmissionProbe());
        probeBtn.setEnabled(!probing);
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, -2);
        pblp.setMargins(0, UiTheme.dp(ctx, 8), 0, 0);
        probeCard.addView(probeBtn, pblp);
        root.addView(probeCard);

        // 3. Execution Controls Card
        LinearLayout ctrlCard = UiTheme.card(ctx);
        ctrlCard.addView(UiTheme.sectionHeader(
                ctx,
                "运行控制",
                cfg.realTimePacing ? "真实模式按实际配速单调时钟推进" : "警告：已关闭真实耗时推进（仅建议测试）",
                cfg.dryRunDefault ? "演练模式" : "真实提交",
                cfg.dryRunDefault ? UiTheme.TEAL_SOFT : UiTheme.DANGER_SOFT,
                cfg.dryRunDefault ? UiTheme.TEAL_DEEP : UiTheme.DANGER_DEEP
        ));

        LinearLayout dryBanner = UiTheme.banner(
                ctx,
                cfg.dryRunDefault ? "Dry-Run 离线演练已开启（安全）" : "⚠ 真实发送模式已开启",
                cfg.dryRunDefault
                        ? "使用内置 FakeApiTransport 完成真实 SM2+SM4+gzip 往返校验与 3.6.7 线上字段断言，零网络请求、不建记录。"
                        : "将连接学校服务器并创建真实跑步记录；开启严格门禁时如遇人脸任务会自动拦截停止。",
                cfg.dryRunDefault ? UiTheme.TEAL_SOFT : UiTheme.DANGER_SOFT,
                cfg.dryRunDefault ? UiTheme.TEAL_DEEP : UiTheme.DANGER_DEEP,
                cfg.dryRunDefault ? 0xFF99F6E4 : 0xFFFCA5A5
        );
        ctrlCard.addView(dryBanner);

        LinearLayout swRow = new LinearLayout(ctx);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        swRow.setGravity(Gravity.CENTER_VERTICAL);
        swRow.setPadding(0, UiTheme.dp(ctx, 2), 0, UiTheme.dp(ctx, 8));
        TextView swLabel = UiTheme.strongText(ctx, "勾选 Dry-Run 演练（取消勾选即真实发送）");
        swLabel.setTextSize(13);
        swRow.addView(swLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch drySwitch = new Switch(ctx);
        drySwitch.setChecked(cfg.dryRunDefault);
        drySwitch.setOnCheckedChangeListener((btn, checked) -> {
            cfg.dryRunDefault = checked;
            host.saveConfig("切换 Dry-Run 开关: " + checked);
            host.refreshTopShell();
            host.refreshCurrentTab();
        });
        swRow.addView(drySwitch);
        ctrlCard.addView(swRow);

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        startButton = cfg.dryRunDefault
                ? UiTheme.tealBtn(ctx, "开始 Dry-Run 演练", v -> handleStartClick())
                : UiTheme.dangerBtn(ctx, "开始真实跑步", v -> handleStartClick());
        stopButton = UiTheme.neutralBtn(ctx, "停止执行", v -> RunSessionController.get().requestStop());
        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, -2, 1.3f);
        b1Lp.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        btnRow.addView(startButton, b1Lp);
        btnRow.addView(stopButton, new LinearLayout.LayoutParams(0, -2, 0.7f));
        ctrlCard.addView(btnRow);
        root.addView(ctrlCard);

        // 4. 6-Stage Stepper & Live Telemetry Card
        LinearLayout progCard = UiTheme.card(ctx);
        progCard.addView(UiTheme.sectionHeader(ctx, "执行阶段与遥测", "探测 → start → 分段 → isStandard → 尾批 → finish", "", 0, 0));

        LinearLayout stepper = new LinearLayout(ctx);
        stepper.setOrientation(LinearLayout.HORIZONTAL);
        String[] stageNames = {"探测", "start", "分段", "预检", "尾批", "finish"};
        stagePills = new TextView[stageNames.length];
        for (int i = 0; i < stageNames.length; i++) {
            TextView pill = UiTheme.badge(ctx, stageNames[i], 0xFFF1F5F9, UiTheme.INK_MUTED);
            pill.setTextSize(10);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i < stageNames.length - 1) plp.setMargins(0, 0, UiTheme.dp(ctx, 4), 0);
            stepper.addView(pill, plp);
            stagePills[i] = pill;
        }
        progCard.addView(stepper);

        stageStatusText = UiTheme.bodyText(ctx, "等待开始");
        stageStatusText.setPadding(0, UiTheme.dp(ctx, 8), 0, UiTheme.dp(ctx, 6));
        progCard.addView(stageStatusText);

        progressBar = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progCard.addView(progressBar, new LinearLayout.LayoutParams(-1, UiTheme.dp(ctx, 8)));

        GridLayout telGrid = UiTheme.statGrid(ctx, 4);
        LinearLayout c1 = UiTheme.statCell(ctx, "进度", "0%");
        LinearLayout c2 = UiTheme.statCell(ctx, "里程", "0.00 km");
        LinearLayout c3 = UiTheme.statCell(ctx, "耗时", "0s");
        LinearLayout c4 = UiTheme.statCell(ctx, "批次", "0");
        telPct = (TextView) c1.getChildAt(1);
        telDist = (TextView) c2.getChildAt(1);
        telTime = (TextView) c3.getChildAt(1);
        telSplits = (TextView) c4.getChildAt(1);
        telGrid.addView(c1);
        telGrid.addView(c2);
        telGrid.addView(c3);
        telGrid.addView(c4);
        progCard.addView(telGrid);
        root.addView(progCard);

        // 5. Dark Monospace Live Terminal Card
        LinearLayout termCard = new LinearLayout(ctx);
        termCard.setOrientation(LinearLayout.VERTICAL);
        termCard.setBackground(UiTheme.rounded(ctx, UiTheme.TERM_BG, UiTheme.TERM_BORDER, 1, 12));
        termCard.setPadding(UiTheme.dp(ctx, 12), UiTheme.dp(ctx, 10), UiTheme.dp(ctx, 12), UiTheme.dp(ctx, 12));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.setMargins(0, UiTheme.dp(ctx, 4), 0, UiTheme.dp(ctx, 8));
        termCard.setLayoutParams(tlp);

        LinearLayout termHead = new LinearLayout(ctx);
        termHead.setOrientation(LinearLayout.HORIZONTAL);
        termHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView termTitle = new TextView(ctx);
        termTitle.setText("● LIVE TERMINAL (已脱敏)");
        termTitle.setTextSize(12);
        termTitle.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        termTitle.setTextColor(0xFFE2E8F0);
        termHead.addView(termTitle, new LinearLayout.LayoutParams(0, -2, 1));

        Button copyBtn = UiTheme.styledBtn(ctx, "复制", 0xFF1E293B, 0xFFE2E8F0, v -> copyTerminalLogs());
        copyBtn.setMinimumHeight(UiTheme.dp(ctx, 30));
        copyBtn.setMinHeight(UiTheme.dp(ctx, 30));
        Button clearBtn = UiTheme.styledBtn(ctx, "清屏", 0xFF1E293B, 0xFF94A3B8, v -> RunSessionController.get().clearLogs());
        clearBtn.setMinimumHeight(UiTheme.dp(ctx, 30));
        clearBtn.setMinHeight(UiTheme.dp(ctx, 30));
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(-2, UiTheme.dp(ctx, 30));
        cblp.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        termHead.addView(copyBtn, cblp);
        termHead.addView(clearBtn, new LinearLayout.LayoutParams(-2, UiTheme.dp(ctx, 30)));
        termCard.addView(termHead);

        logScrollView = new ScrollView(ctx);
        logScrollView.setOnTouchListener((v, e) -> {
            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        logTextView = new TextView(ctx);
        logTextView.setTypeface(Typeface.MONOSPACE);
        logTextView.setTextSize(11);
        logTextView.setTextColor(UiTheme.TERM_FG);
        logTextView.setPadding(0, UiTheme.dp(ctx, 8), 0, 0);
        logScrollView.addView(logTextView);
        termCard.addView(logScrollView, new LinearLayout.LayoutParams(-1, UiTheme.dp(ctx, 250)));
        root.addView(termCard);

        RunSessionController.get().setObserver(this);
        onSessionUpdated();
        return root;
    }

    private void runAdmissionProbe() {
        if (probing) return;
        AppConfig cfg = host.config();
        ConfigValidationResult validation = ConfigValidator.validate(cfg);
        if (!validation.valid || cfg.draft) {
            host.setTopStatus("请先在「配置」页面登录或导入有效抓包配置，再进行准入探测", true);
            return;
        }
        probing = true;
        host.setTopStatus("正在只读探测学校任务与人脸状态...", false);
        host.refreshCurrentTab();

        final AppConfig snapshot = cfg.copy();
        final RunPlanStore.LockedRunPlan locked = RunPlanStore.get().getLockedPlan();
        new Thread(() -> {
            try {
                ProbeReport report = new RunProbeClient(snapshot).probe(locked);
                RunPlanStore.get().setProbeReport(report, false);
                host.fileLog().append("准入探测完成: " + report.summaryText);
                host.activity().runOnUiThread(() -> {
                    probing = false;
                    host.setTopStatus("准入探测完成: " + report.summaryText, !report.canProceedStrict);
                    host.refreshCurrentTab();
                });
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                host.fileLog().append("准入探测失败: " + msg);
                host.activity().runOnUiThread(() -> {
                    probing = false;
                    host.setTopStatus("准入探测失败: " + msg, true);
                    host.refreshCurrentTab();
                });
            }
        }).start();
    }

    private void handleStartClick() {
        RunPlanStore.LockedRunPlan plan = RunPlanStore.get().getLockedPlan();
        if (plan == null || plan.preview == null) {
            host.setTopStatus("请先在「路线」页面刷新并锁定路线", true);
            return;
        }
        AppConfig cfg = host.config();
        boolean dry = cfg.dryRunDefault;
        if (dry) {
            launchSession(cfg.copy(), plan, true);
            return;
        }
        ConfigValidationResult validation = ConfigValidator.validate(cfg);
        if (!validation.valid || cfg.draft) {
            host.setTopStatus("配置未通过校验，无法真实提交：" + validation.summary().replace('\n', ' '), true);
            return;
        }
        ProbeReport probe = RunPlanStore.get().getProbeReport();
        String probeNote = probe == null
                ? "⚠ 尚未点击「一键准入探测」（建议先探测）"
                : probe.summaryText + (probe.canProceedStrict ? "" : "\n⚠ 探测存在阻断项，严格门禁将自动拦截！");

        new AlertDialog.Builder(host.activity())
                .setTitle("确认开始真实跑步提交？")
                .setMessage("即将向学校服务器提交以下锁定轨迹：\n\n"
                        + "• 方案：" + plan.scheme + " (" + plan.sourceTitle + ")\n"
                        + "• 里程：" + String.format(Locale.US, "%.2f km", plan.preview.sendLengthKm) + "\n"
                        + "• 配速 / 步频：" + String.format(Locale.US, "%.2f min/km / %.0f spm",
                        plan.preview.sendPaceMinKm, plan.preview.sendCadenceSpm) + "\n"
                        + "• 指纹：" + plan.preview.shortFingerprint() + "\n"
                        + "• 准入探测：" + probeNote)
                .setPositiveButton("确认真实发送", (d, w) -> launchSession(cfg.copy(), plan, false))
                .setNegativeButton("取消", null)
                .show();
    }

    private void launchSession(AppConfig snapshot, RunPlanStore.LockedRunPlan plan, boolean dry) {
        boolean started = RunSessionController.get().start(
                snapshot,
                plan,
                dry,
                host.fileLog(),
                () -> {
                    String learned = ApiClient.learnedEdition();
                    if (learned != null && !learned.isEmpty() && !learned.equals(host.config().appEdition)) {
                        host.config().appEdition = learned;
                        host.configStore().saveLearnedEdition(learned);
                    }
                    host.refreshTopShell();
                    if (!dry) {
                        host.taskRepository().markUsed(findTaskByName(plan.sourceFileName));
                    }
                    host.refreshCurrentTab();
                }
        );
        if (!started) {
            host.setTopStatus("已有会话正在执行中", true);
        } else {
            host.refreshTopShell();
        }
    }

    private com.runlog.task.TaskSummary findTaskByName(String name) {
        for (com.runlog.task.TaskSummary t : host.tasks()) {
            if (t.fileName.equals(name)) return t;
        }
        return null;
    }

    private void copyTerminalLogs() {
        Context ctx = host.activity();
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("RunLog Terminal", RunSessionController.get().snapshot().logsText));
            host.setTopStatus("终端日志已复制到剪贴板", false);
        }
    }

    @Override
    public void onSessionUpdated() {
        RunSessionController.Snapshot snap = RunSessionController.get().snapshot();
        Context ctx = host.activity();
        if (stageStatusText != null) {
            stageStatusText.setText(snap.stageMessage);
        }
        if (progressBar != null) {
            progressBar.setProgress(Math.max(0, Math.min(100, snap.percent)));
        }
        if (stagePills != null) {
            for (int i = 0; i < stagePills.length; i++) {
                int sNum = i + 1;
                TextView p = stagePills[i];
                if (snap.stage == sNum && snap.running) {
                    p.setBackground(UiTheme.rounded(ctx, UiTheme.PRIMARY, 0, 0, 6));
                    p.setTextColor(0xFFFFFFFF);
                } else if (snap.stage > sNum || (!snap.running && snap.percent == 100)) {
                    p.setBackground(UiTheme.rounded(ctx, UiTheme.TEAL_SOFT, 0, 0, 6));
                    p.setTextColor(UiTheme.TEAL_DEEP);
                } else {
                    p.setBackground(UiTheme.rounded(ctx, 0xFFF1F5F9, 0, 0, 6));
                    p.setTextColor(UiTheme.INK_MUTED);
                }
            }
        }
        if (telPct != null) telPct.setText(snap.percent + "%");
        if (telDist != null) telDist.setText(String.format(Locale.US, "%.2f/%.2f", snap.currentKm, snap.targetKm));
        if (telTime != null) telTime.setText(snap.elapsedSec + "s");
        if (telSplits != null) {
            String shortId = snap.recordId.length() > 6 ? snap.recordId.substring(snap.recordId.length() - 6) : snap.recordId;
            telSplits.setText(snap.splitCount + " / " + shortId);
        }
        if (logTextView != null) {
            logTextView.setText(snap.logsText.isEmpty() ? "等待进程输出…" : snap.logsText);
            if (logScrollView != null) {
                logScrollView.post(() -> logScrollView.fullScroll(View.FOCUS_DOWN));
            }
        }
        if (startButton != null) startButton.setEnabled(!snap.running);
        if (stopButton != null) stopButton.setEnabled(snap.running);
    }
}
