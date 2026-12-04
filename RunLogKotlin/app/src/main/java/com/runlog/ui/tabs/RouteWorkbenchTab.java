package com.runlog.ui.tabs;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;

import com.google.gson.Gson;
import com.runlog.core.route.DeformConfig;
import com.runlog.core.route.DeformProfile;
import com.runlog.core.route.DeformRouteEngine;
import com.runlog.core.route.RoutePreviewResult;
import com.runlog.data.AppConfig;
import com.runlog.data.RunPlanStore;
import com.runlog.task.TaskSummary;
import com.runlog.ui.TabHostCallbacks;
import com.runlog.ui.UiTheme;
import com.runlog.ui.view.TrajectoryCanvasView;

import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Tab 1: Route Workbench (Replay & Deform synthesis + offline interactive vector canvas).
 */
public class RouteWorkbenchTab {
    private final TabHostCallbacks host;
    private final Gson gson = new Gson();
    private boolean showAdvanced = false;
    private volatile boolean generating = false;

    private TrajectoryCanvasView canvasView;
    private LinearLayout metricsHost;
    private TextView lockBadge;
    private EditText seedInput;
    private EditText minDistInput;
    private EditText maxDistInput;
    private EditText exactDistInput;

    // Advanced deform inputs
    private EditText advSpacingInput;
    private EditText advLaneSigmaInput;
    private EditText advMaxLaneInput;
    private EditText advDriftSigmaInput;
    private EditText advJumpSigmaInput;
    private EditText advJumpRateInput;
    private EditText advStartTrimInput;
    private EditText advEndTrimInput;

    public RouteWorkbenchTab(TabHostCallbacks host) {
        this.host = host;
    }

    public View build() {
        Context ctx = host.activity();
        AppConfig cfg = host.config();
        List<TaskSummary> tasks = host.tasks();

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);

        if (tasks.isEmpty()) {
            root.addView(UiTheme.banner(
                    ctx,
                    "尚无可用跑步轨迹 / 底图",
                    "请先导入本地历史 JSON / GeoJSON 文件，或前往「数据」页面从学校接口在线提取历史轨迹。",
                    UiTheme.AMBER_SOFT, UiTheme.AMBER_DEEP, 0xFFFCD34D
            ));
            LinearLayout btnRow = new LinearLayout(ctx);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            Button importBtn = UiTheme.primaryBtn(ctx, "导入 JSON / GeoJSON", v -> host.requestPickHistoryOrGeoJsonFile());
            Button gotoData = UiTheme.secondaryBtn(ctx, "前往在线提取 →", v -> host.switchToTab(TabHostCallbacks.TAB_DATA));
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, -2, 1);
            lp1.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
            btnRow.addView(importBtn, lp1);
            btnRow.addView(gotoData, new LinearLayout.LayoutParams(0, -2, 1));
            root.addView(btnRow);
            return root;
        }

        TaskSummary chosen = resolveSelectedTask(cfg, tasks);

        // 1. Control & Parameters Card
        LinearLayout ctrlCard = UiTheme.card(ctx);
        ctrlCard.addView(UiTheme.sectionHeader(
                ctx,
                "路线方案与参数",
                "预览锁定后，执行页将严格发送当前蓝线",
                RunPlanStore.get().getLockedPlan() != null ? "已锁定" : "待刷新",
                RunPlanStore.get().getLockedPlan() != null ? UiTheme.TEAL_SOFT : UiTheme.AMBER_SOFT,
                RunPlanStore.get().getLockedPlan() != null ? UiTheme.TEAL_DEEP : UiTheme.AMBER_DEEP
        ));
        lockBadge = (TextView) ((LinearLayout) ctrlCard.getChildAt(0)).getChildAt(1);

        // Scheme toggle
        LinearLayout schemeRow = new LinearLayout(ctx);
        schemeRow.setOrientation(LinearLayout.HORIZONTAL);
        schemeRow.setPadding(0, 0, 0, UiTheme.dp(ctx, 8));
        boolean isDeform = !"REPLAY".equalsIgnoreCase(cfg.routeScheme);
        Button replayBtn = isDeform
                ? UiTheme.neutralBtn(ctx, "方案 1 · 打表回放", v -> {
                    cfg.routeScheme = "REPLAY";
                    host.saveConfig("切换路线方案: REPLAY");
                    RunPlanStore.get().clearPlan("方案已切换，请刷新预览");
                    host.refreshCurrentTab();
                })
                : UiTheme.primaryBtn(ctx, "方案 1 · 打表回放", v -> {
                });
        Button deformBtn = isDeform
                ? UiTheme.primaryBtn(ctx, "方案 2 · Deform 合成", v -> {
                })
                : UiTheme.neutralBtn(ctx, "方案 2 · Deform 合成", v -> {
                    cfg.routeScheme = "DEFORM";
                    host.saveConfig("切换路线方案: DEFORM");
                    RunPlanStore.get().clearPlan("方案已切换，请刷新预览");
                    host.refreshCurrentTab();
                });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, UiTheme.dp(ctx, 40), 1);
        slp.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        schemeRow.addView(replayBtn, slp);
        schemeRow.addView(deformBtn, new LinearLayout.LayoutParams(0, UiTheme.dp(ctx, 40), 1));
        ctrlCard.addView(schemeRow);

        // Source selector row
        LinearLayout sourceBox = new LinearLayout(ctx);
        sourceBox.setOrientation(LinearLayout.HORIZONTAL);
        sourceBox.setGravity(Gravity.CENTER_VERTICAL);
        sourceBox.setPadding(UiTheme.dp(ctx, 10), UiTheme.dp(ctx, 9), UiTheme.dp(ctx, 10), UiTheme.dp(ctx, 9));
        sourceBox.setBackground(UiTheme.rounded(ctx, UiTheme.SOFT, UiTheme.BORDER, 1, 9));
        LinearLayout sourceInfo = new LinearLayout(ctx);
        sourceInfo.setOrientation(LinearLayout.VERTICAL);
        sourceInfo.addView(UiTheme.label(ctx, isDeform ? "参考底图 JSON" : "回放任务表（单表锁定）"));
        sourceInfo.addView(UiTheme.strongText(ctx, chosen.fileName));
        sourceInfo.addView(UiTheme.bodyText(ctx, chosen.distanceText() + " · " + chosen.durationText()
                + " · 配速 " + chosen.paceText() + " · " + chosen.pointsCount + " 点"));
        sourceBox.addView(sourceInfo, new LinearLayout.LayoutParams(0, -2, 1));
        Button pickBtn = UiTheme.secondaryBtn(ctx, "更换", v -> showTaskPickerDialog(tasks, cfg));
        sourceBox.addView(pickBtn);
        ctrlCard.addView(sourceBox);

        if (isDeform) {
            buildDeformControls(ctx, ctrlCard, cfg);
        } else {
            TextView tip = UiTheme.bodyText(ctx, "打表模式将按所选单表原轨迹逐点上传，并保留自带打卡点列表 (" + chosen.manageCount + " 点)。");
            tip.setPadding(0, UiTheme.dp(ctx, 8), 0, 0);
            ctrlCard.addView(tip);
        }

        // Primary action row: Refresh preview + Go to Execution
        LinearLayout actionRow = new LinearLayout(ctx);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setPadding(0, UiTheme.dp(ctx, 10), 0, 0);
        Button refreshBtn = UiTheme.primaryBtn(ctx, "刷新预览并锁定", v -> generateAndLockPreview());
        Button goExecBtn = UiTheme.tealBtn(ctx, "前往执行 →", v -> {
            if (RunPlanStore.get().getLockedPlan() == null) {
                host.setTopStatus("请先刷新并生成一条有效预览路线", true);
                return;
            }
            host.switchToTab(TabHostCallbacks.TAB_EXEC);
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, -2, 1);
        alp.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        actionRow.addView(refreshBtn, alp);
        actionRow.addView(goExecBtn, new LinearLayout.LayoutParams(0, -2, 1));
        ctrlCard.addView(actionRow);
        root.addView(ctrlCard);

        // 2. Interactive Trajectory Canvas Card
        LinearLayout mapCard = UiTheme.card(ctx);
        LinearLayout mapHead = UiTheme.sectionHeader(ctx, "离线交互轨迹画布", "支持单指拖拽、双指缩放、双击重置视角", "", 0, 0);
        Button resetViewBtn = UiTheme.neutralBtn(ctx, "重置视角", v -> {
            if (canvasView != null) canvasView.resetViewport();
        });
        resetViewBtn.setMinimumHeight(UiTheme.dp(ctx, 32));
        resetViewBtn.setMinHeight(UiTheme.dp(ctx, 32));
        mapHead.addView(resetViewBtn);
        mapCard.addView(mapHead);

        canvasView = new TrajectoryCanvasView(ctx);
        canvasView.setBackground(UiTheme.rounded(ctx, 0xFFF8FBFF, UiTheme.BORDER, 1, 10));
        LinearLayout.LayoutParams cvLp = new LinearLayout.LayoutParams(-1, UiTheme.dp(ctx, 275));
        mapCard.addView(canvasView, cvLp);

        LinearLayout legend = new LinearLayout(ctx);
        legend.setOrientation(LinearLayout.HORIZONTAL);
        legend.setPadding(0, UiTheme.dp(ctx, 8), 0, 0);
        legend.addView(UiTheme.badge(ctx, "┄ 参考轨迹", 0xFFF1F5F9, UiTheme.INK_MUTED));
        View sp1 = new View(ctx);
        legend.addView(sp1, new LinearLayout.LayoutParams(UiTheme.dp(ctx, 6), 1));
        legend.addView(UiTheme.badge(ctx, "━ 即将发送", UiTheme.PRIMARY_SOFT, UiTheme.PRIMARY_DEEP));
        View sp2 = new View(ctx);
        legend.addView(sp2, new LinearLayout.LayoutParams(UiTheme.dp(ctx, 6), 1));
        legend.addView(UiTheme.badge(ctx, "▢ 围栏", UiTheme.TEAL_SOFT, UiTheme.TEAL_DEEP));
        mapCard.addView(legend);
        root.addView(mapCard);

        // 3. Metrics Comparison Card
        metricsHost = UiTheme.card(ctx);
        root.addView(metricsHost);

        RunPlanStore.LockedRunPlan existing = RunPlanStore.get().getLockedPlan();
        if (existing != null && existing.preview != null) {
            canvasView.setPreview(existing.preview);
            renderMetrics(existing.preview);
        } else {
            String prevErr = RunPlanStore.get().getLastPreviewError();
            if (!prevErr.isEmpty()) {
                canvasView.showError(prevErr);
                renderErrorMetrics(prevErr);
            } else {
                generateAndLockPreview();
            }
        }
        return root;
    }

    private void buildDeformControls(Context ctx, LinearLayout card, AppConfig cfg) {
        // Seed + Random + Interval
        LinearLayout seedRow = new LinearLayout(ctx);
        seedRow.setOrientation(LinearLayout.HORIZONTAL);
        seedRow.setGravity(Gravity.CENTER_VERTICAL);
        seedRow.setPadding(0, UiTheme.dp(ctx, 8), 0, 0);

        LinearLayout seedCol = new LinearLayout(ctx);
        seedCol.setOrientation(LinearLayout.VERTICAL);
        seedCol.addView(UiTheme.label(ctx, "随机种子"));
        seedInput = UiTheme.numberInput(ctx, "31337", String.valueOf(cfg.deformSeed), false);
        seedCol.addView(seedInput);
        seedRow.addView(seedCol, new LinearLayout.LayoutParams(0, -2, 1));

        Button randSeedBtn = UiTheme.secondaryBtn(ctx, "随机种子", v -> {
            long nextSeed = 10000L + new Random().nextInt(900000);
            cfg.deformSeed = nextSeed;
            if (seedInput != null) seedInput.setText(String.valueOf(nextSeed));
            markDirty();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
        rlp.setMargins(UiTheme.dp(ctx, 8), UiTheme.dp(ctx, 16), 0, 0);
        seedRow.addView(randSeedBtn, rlp);
        card.addView(seedRow);

        // Sample interval chips
        TextView intLab = UiTheme.label(ctx, "采样间隔");
        intLab.setPadding(0, UiTheme.dp(ctx, 8), 0, UiTheme.dp(ctx, 4));
        card.addView(intLab);
        LinearLayout intChips = new LinearLayout(ctx);
        intChips.setOrientation(LinearLayout.HORIZONTAL);
        for (int sec = 1; sec <= 5; sec++) {
            final int sVal = sec;
            intChips.addView(UiTheme.chip(ctx, sec + "s", cfg.sampleSeconds == sec, v -> {
                cfg.sampleSeconds = sVal;
                markDirty();
                host.saveConfig("调整采样间隔: " + sVal + "s");
                host.refreshCurrentTab();
            }));
        }
        card.addView(intChips);

        // Offset amplitude chips
        TextView offLab = UiTheme.label(ctx, "里程/配速/步频随机抽签幅度");
        offLab.setPadding(0, UiTheme.dp(ctx, 8), 0, UiTheme.dp(ctx, 4));
        card.addView(offLab);
        LinearLayout offChips = new LinearLayout(ctx);
        offChips.setOrientation(LinearLayout.HORIZONTAL);
        for (int pct : new int[]{0, 5, 10, 15}) {
            final int pVal = pct;
            offChips.addView(UiTheme.chip(ctx, "±" + pct + "%", cfg.offsetPct == pct, v -> {
                cfg.offsetPct = pVal;
                markDirty();
                host.saveConfig("调整抽签幅度: " + pVal + "%");
                host.refreshCurrentTab();
            }));
        }
        card.addView(offChips);

        // Distance strategy: WINDOW vs EXACT
        TextView distLab = UiTheme.label(ctx, "里程约束策略");
        distLab.setPadding(0, UiTheme.dp(ctx, 8), 0, UiTheme.dp(ctx, 4));
        card.addView(distLab);
        boolean isExact = "EXACT".equalsIgnoreCase(cfg.distanceMode);
        LinearLayout modeChips = new LinearLayout(ctx);
        modeChips.setOrientation(LinearLayout.HORIZONTAL);
        modeChips.addView(UiTheme.chip(ctx, "区间抽签 (最多5次)", !isExact, v -> {
            cfg.distanceMode = "WINDOW";
            markDirty();
            host.saveConfig("切换里程策略: WINDOW");
            host.refreshCurrentTab();
        }));
        modeChips.addView(UiTheme.chip(ctx, "精确里程锁定", isExact, v -> {
            cfg.distanceMode = "EXACT";
            markDirty();
            host.saveConfig("切换里程策略: EXACT");
            host.refreshCurrentTab();
        }));
        card.addView(modeChips);

        LinearLayout distInputs = new LinearLayout(ctx);
        distInputs.setOrientation(LinearLayout.HORIZONTAL);
        distInputs.setPadding(0, UiTheme.dp(ctx, 6), 0, 0);
        if (isExact) {
            exactDistInput = UiTheme.numberInput(ctx, "精确总里程 (米，如 3000)", cfg.exactDistanceM, true);
            distInputs.addView(exactDistInput, new LinearLayout.LayoutParams(-1, -2));
        } else {
            minDistInput = UiTheme.numberInput(ctx, "最短/m (留空不限)", cfg.minDistanceM, true);
            maxDistInput = UiTheme.numberInput(ctx, "最长/m (留空不限)", cfg.maxDistanceM, true);
            LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, -2, 1);
            lpL.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
            distInputs.addView(minDistInput, lpL);
            distInputs.addView(maxDistInput, new LinearLayout.LayoutParams(0, -2, 1));
        }
        card.addView(distInputs);

        // Intensity preset chips
        TextView presetLab = UiTheme.label(ctx, "形变强度预设");
        presetLab.setPadding(0, UiTheme.dp(ctx, 8), 0, UiTheme.dp(ctx, 4));
        card.addView(presetLab);
        LinearLayout presetRow = new LinearLayout(ctx);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] presets = {{"GENTLE", "轻度贴线"}, {"STANDARD", "标准演示"}, {"BOLD", "激进穿插"}, {"CUSTOM", "自定义"}};
        for (String[] p : presets) {
            final String code = p[0];
            presetRow.addView(UiTheme.chip(ctx, p[1], code.equalsIgnoreCase(cfg.deformPreset), v -> {
                cfg.deformPreset = code;
                if ("CUSTOM".equals(code)) showAdvanced = true;
                markDirty();
                host.saveConfig("切换形变预设: " + code);
                host.refreshCurrentTab();
            }));
        }
        card.addView(presetRow);

        // Collapsible advanced deform parameters
        Button advToggle = UiTheme.neutralBtn(
                ctx,
                showAdvanced ? "▲ 收起高级形变参数" : "▼ 展开高级形变参数 (OU / 漂移 / 跳变 / 裁剪)",
                v -> {
                    syncInputsToConfig(cfg);
                    showAdvanced = !showAdvanced;
                    host.refreshCurrentTab();
                }
        );
        LinearLayout.LayoutParams advLp = new LinearLayout.LayoutParams(-1, UiTheme.dp(ctx, 36));
        advLp.setMargins(0, UiTheme.dp(ctx, 8), 0, 0);
        card.addView(advToggle, advLp);

        if (showAdvanced) {
            DeformProfile prof = currentProfileFromConfig(cfg);
            LinearLayout advBox = new LinearLayout(ctx);
            advBox.setOrientation(LinearLayout.VERTICAL);
            advBox.setPadding(UiTheme.dp(ctx, 10), UiTheme.dp(ctx, 8), UiTheme.dp(ctx, 10), UiTheme.dp(ctx, 8));
            advBox.setBackground(UiTheme.rounded(ctx, UiTheme.SOFT, UiTheme.BORDER, 1, 8));
            GridLayout grid = UiTheme.statGrid(ctx, 2);
            advSpacingInput = addAdvField(ctx, grid, "重采样间距 (1~50m)", String.valueOf(prof.spacingM));
            advLaneSigmaInput = addAdvField(ctx, grid, "法向 OU 强度 (0~20)", String.valueOf(prof.laneSigmaM));
            advMaxLaneInput = addAdvField(ctx, grid, "法向限幅 (0~20m)", String.valueOf(prof.maxLaneM));
            advDriftSigmaInput = addAdvField(ctx, grid, "二维漂移强度 (0~20)", String.valueOf(prof.driftSigmaM));
            advJumpSigmaInput = addAdvField(ctx, grid, "偶发跳变幅值 (0~60)", String.valueOf(prof.jumpSigmaM));
            advJumpRateInput = addAdvField(ctx, grid, "跳变频次 (/km)", String.valueOf(prof.jumpRatePerKm));
            advStartTrimInput = addAdvField(ctx, grid, "起点裁剪 (m)", String.valueOf(prof.startTrimM));
            advEndTrimInput = addAdvField(ctx, grid, "终点裁剪 (m)", String.valueOf(prof.endTrimM));
            advBox.addView(grid);
            card.addView(advBox);
        }

        // Fence row
        LinearLayout fenceRow = new LinearLayout(ctx);
        fenceRow.setOrientation(LinearLayout.HORIZONTAL);
        fenceRow.setGravity(Gravity.CENTER_VERTICAL);
        fenceRow.setPadding(0, UiTheme.dp(ctx, 8), 0, 0);
        String fenceDesc = cfg.fenceGeoJson == null || cfg.fenceGeoJson.trim().isEmpty()
                ? "未设置围栏 (可选)"
                : "围栏: " + (cfg.fenceName == null || cfg.fenceName.isEmpty() ? "已导入 GeoJSON" : cfg.fenceName);
        TextView fenceLabel = UiTheme.bodyText(ctx, fenceDesc);
        fenceRow.addView(fenceLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Button pickFence = UiTheme.secondaryBtn(ctx, "导入围栏", v -> host.requestPickFenceFile());
        pickFence.setMinimumHeight(UiTheme.dp(ctx, 34));
        pickFence.setMinHeight(UiTheme.dp(ctx, 34));
        fenceRow.addView(pickFence);
        if (cfg.fenceGeoJson != null && !cfg.fenceGeoJson.trim().isEmpty()) {
            Button clearFence = UiTheme.neutralBtn(ctx, "清除", v -> {
                cfg.fenceGeoJson = "";
                cfg.fenceName = "";
                markDirty();
                host.saveConfig("清除围栏文件");
                host.refreshCurrentTab();
            });
            LinearLayout.LayoutParams cflp = new LinearLayout.LayoutParams(-2, UiTheme.dp(ctx, 34));
            cflp.setMargins(UiTheme.dp(ctx, 6), 0, 0, 0);
            fenceRow.addView(clearFence, cflp);
        }
        card.addView(fenceRow);
    }

    private EditText addAdvField(Context ctx, GridLayout grid, String label, String val) {
        LinearLayout cell = new LinearLayout(ctx);
        cell.setOrientation(LinearLayout.VERTICAL);
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = 0;
        lp.height = -2;
        lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        lp.setMargins(UiTheme.dp(ctx, 3), UiTheme.dp(ctx, 3), UiTheme.dp(ctx, 3), UiTheme.dp(ctx, 3));
        cell.setLayoutParams(lp);
        cell.addView(UiTheme.label(ctx, label));
        EditText et = UiTheme.numberInput(ctx, label, val, true);
        cell.addView(et);
        grid.addView(cell);
        return et;
    }

    private void generateAndLockPreview() {
        if (generating) return;
        AppConfig cfg = host.config();
        List<TaskSummary> tasks = host.tasks();
        if (tasks.isEmpty()) return;

        syncInputsToConfig(cfg);
        TaskSummary selected = resolveSelectedTask(cfg, tasks);
        cfg.selectedTask = selected.fileName;
        cfg.pickMode = "SPECIFIED";
        host.saveConfig("刷新路线预览并保存参数");

        generating = true;
        host.setTopStatus("正在计算路线预览...", false);

        final AppConfig snapshot = cfg.copy();
        final TaskSummary targetTask = selected;
        new Thread(() -> {
            try {
                String rawJson = host.taskRepository().readTaskJson(targetTask);
                String fence = snapshot.fenceGeoJson == null || snapshot.fenceGeoJson.trim().isEmpty()
                        ? null
                        : snapshot.fenceGeoJson;

                RoutePreviewResult preview;
                String paramSummary;
                if ("REPLAY".equalsIgnoreCase(snapshot.routeScheme)) {
                    preview = DeformRouteEngine.buildReplayRoute(rawJson, targetTask.fileName, fence);
                    paramSummary = "方案1打表回放 | 单表锁定=" + targetTask.fileName;
                } else {
                    DeformProfile profile = currentProfileFromConfig(snapshot);
                    double pct = snapshot.offsetPct / 100.0;
                    Double exactM = null, minM = null, maxM = null;
                    if ("EXACT".equalsIgnoreCase(snapshot.distanceMode)) {
                        exactM = parseNullableDouble(snapshot.exactDistanceM, "精确里程");
                        if (exactM == null) {
                            throw new IllegalArgumentException("精确里程模式下请输入目标总里程 (米)");
                        }
                    } else {
                        minM = parseNullableDouble(snapshot.minDistanceM, "最短里程");
                        maxM = parseNullableDouble(snapshot.maxDistanceM, "最长里程");
                    }
                    DeformConfig dcfg = new DeformConfig(
                            snapshot.deformSeed,
                            snapshot.sampleSeconds,
                            exactM,
                            minM,
                            maxM,
                            null,
                            null,
                            pct,
                            pct,
                            pct,
                            profile,
                            "GCJ-02"
                    );
                    preview = DeformRouteEngine.generateDeformRoute(rawJson, targetTask.fileName, dcfg, fence);
                    paramSummary = String.format(
                            Locale.US,
                            "方案2 Deform | 预设=%s | seed=%d | 间隔=%ds | 抽签±%d%% | 第%d/%d次",
                            snapshot.deformPreset, preview.seedUsed, preview.intervalSeconds,
                            snapshot.offsetPct, preview.attempt, preview.attemptsLimit
                    );
                }

                RunPlanStore.LockedRunPlan locked = new RunPlanStore.LockedRunPlan(
                        preview.scheme,
                        targetTask.fileName,
                        targetTask.fileName,
                        preview,
                        paramSummary,
                        System.currentTimeMillis()
                );
                RunPlanStore.get().lockPlan(locked);

                host.activity().runOnUiThread(() -> {
                    generating = false;
                    if (canvasView != null) canvasView.setPreview(preview);
                    renderMetrics(preview);
                    updateLockBadge(true);
                    host.refreshTopShell();
                    host.setTopStatus("预览已锁定：" + String.format(Locale.US, "%.2f km", preview.sendLengthKm)
                            + " · 指纹 " + preview.shortFingerprint(), false);
                });
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                RunPlanStore.get().clearPlan(msg);
                host.activity().runOnUiThread(() -> {
                    generating = false;
                    if (canvasView != null) canvasView.showError(msg);
                    renderErrorMetrics(msg);
                    updateLockBadge(false);
                    host.refreshTopShell();
                    host.setTopStatus("预览失败（已撤销发送计划）：" + msg, true);
                });
            }
        }).start();
    }

    private void renderMetrics(RoutePreviewResult p) {
        if (metricsHost == null) return;
        Context ctx = host.activity();
        metricsHost.removeAllViews();
        metricsHost.addView(UiTheme.sectionHeader(
                ctx,
                "参考 vs 即将发送对比",
                p.scheme.equals("REPLAY") ? "打表回放原轨迹" : "Deform 形变合成（" + p.rows.size() + " 点）",
                "指纹 " + p.shortFingerprint(),
                UiTheme.PRIMARY_SOFT, UiTheme.PRIMARY_DEEP
        ));

        TableLayout table = new TableLayout(ctx);
        table.setStretchAllColumns(true);
        table.setBackground(UiTheme.rounded(ctx, UiTheme.SOFT, UiTheme.BORDER, 1, 9));
        table.setPadding(UiTheme.dp(ctx, 10), UiTheme.dp(ctx, 8), UiTheme.dp(ctx, 10), UiTheme.dp(ctx, 8));

        addTableRow(ctx, table, true, "指标", "参考原轨迹", "即将发送");
        addTableRow(
                ctx, table, false,
                "总里程",
                String.format(Locale.US, "%.3f km", p.refLengthKm),
                String.format(Locale.US, "%.3f km", p.sendLengthKm)
        );
        addTableRow(
                ctx, table, false,
                "配速",
                p.refPaceMinKm == null ? "—" : String.format(Locale.US, "%.2f min/km", p.refPaceMinKm),
                String.format(Locale.US, "%.2f min/km", p.sendPaceMinKm)
        );
        addTableRow(
                ctx, table, false,
                "步频",
                p.refCadenceSpm == null ? "—" : String.format(Locale.US, "%.1f spm", p.refCadenceSpm),
                String.format(Locale.US, "%.1f spm", p.sendCadenceSpm)
        );
        metricsHost.addView(table);

        TextView detail = UiTheme.bodyText(
                ctx,
                String.format(
                        Locale.US,
                        "%d 点 ｜ 间隔 %ds ｜ 每点 %.2fm ｜ 几何弦长 %.3f km ｜ 时长 %d分%d秒%s",
                        p.rows.size(), p.intervalSeconds, p.stepMeters, p.geometryChordKm,
                        p.durationSeconds / 60, p.durationSeconds % 60,
                        "DEFORM".equals(p.scheme)
                                ? String.format(Locale.US, " ｜ seed=%d (第%d/%d次)", p.seedUsed, p.attempt, p.attemptsLimit)
                                : " ｜ 打卡点 " + p.managePoints.size() + " 个"
                )
        );
        detail.setTextSize(12);
        detail.setPadding(0, UiTheme.dp(ctx, 8), 0, 0);
        metricsHost.addView(detail);
    }

    private void renderErrorMetrics(String error) {
        if (metricsHost == null) return;
        Context ctx = host.activity();
        metricsHost.removeAllViews();
        metricsHost.addView(UiTheme.banner(
                ctx,
                "预览失败 · 发送计划已清空",
                error,
                UiTheme.DANGER_SOFT, UiTheme.DANGER_DEEP, 0xFFFCA5A5
        ));
    }

    private void addTableRow(Context ctx, TableLayout table, boolean header, String c1, String c2, String c3) {
        TableRow row = new TableRow(ctx);
        row.setPadding(0, UiTheme.dp(ctx, 4), 0, UiTheme.dp(ctx, 4));
        for (int i = 0; i < 3; i++) {
            TextView tv = new TextView(ctx);
            tv.setText(i == 0 ? c1 : (i == 1 ? c2 : c3));
            tv.setTextSize(header ? 12 : 13);
            tv.setTypeface(header || i == 2 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tv.setTextColor(header ? UiTheme.INK_MUTED : (i == 2 ? UiTheme.PRIMARY_DEEP : UiTheme.INK));
            row.addView(tv);
        }
        table.addView(row);
    }

    private void showTaskPickerDialog(List<TaskSummary> tasks, AppConfig cfg) {
        Context ctx = host.activity();
        String[] labels = new String[tasks.size()];
        for (int i = 0; i < tasks.size(); i++) {
            TaskSummary t = tasks.get(i);
            labels[i] = t.fileName + "\n" + t.distanceText() + " · " + t.durationText()
                    + " · 配速 " + t.paceText() + " · " + t.pointsCount + " 点 (" + t.sourceDir + ")";
        }
        new AlertDialog.Builder(ctx)
                .setTitle("选择底图 / 任务表 (" + tasks.size() + " 条)")
                .setItems(labels, (d, idx) -> {
                    cfg.selectedTask = tasks.get(idx).fileName;
                    cfg.pickMode = "SPECIFIED";
                    host.saveConfig("选择底图: " + cfg.selectedTask);
                    RunPlanStore.get().clearPlan("底图已变更，请刷新预览");
                    host.refreshCurrentTab();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private TaskSummary resolveSelectedTask(AppConfig cfg, List<TaskSummary> tasks) {
        if (cfg.selectedTask != null && !cfg.selectedTask.isEmpty()) {
            for (TaskSummary t : tasks) {
                if (t.fileName.equals(cfg.selectedTask)) return t;
            }
        }
        return tasks.get(0);
    }

    private void syncInputsToConfig(AppConfig cfg) {
        if (seedInput != null) {
            try {
                long s = Long.parseLong(seedInput.getText().toString().trim());
                if (s >= 0L) cfg.deformSeed = s;
            } catch (Exception ignored) {
            }
        }
        if (minDistInput != null) cfg.minDistanceM = minDistInput.getText().toString().trim();
        if (maxDistInput != null) cfg.maxDistanceM = maxDistInput.getText().toString().trim();
        if (exactDistInput != null) cfg.exactDistanceM = exactDistInput.getText().toString().trim();

        if (showAdvanced && advSpacingInput != null) {
            DeformProfile base = currentProfileFromConfig(cfg);
            DeformProfile updated = new DeformProfile(
                    parseDoubleOr(advSpacingInput, base.spacingM),
                    parseDoubleOr(advLaneSigmaInput, base.laneSigmaM),
                    base.laneTauM,
                    parseDoubleOr(advMaxLaneInput, base.maxLaneM),
                    parseDoubleOr(advDriftSigmaInput, base.driftSigmaM),
                    base.driftTauM,
                    parseDoubleOr(advJumpSigmaInput, base.jumpSigmaM),
                    parseDoubleOr(advJumpRateInput, base.jumpRatePerKm),
                    base.jumpDecay,
                    base.lengthGainPct,
                    parseDoubleOr(advStartTrimInput, base.startTrimM),
                    parseDoubleOr(advEndTrimInput, base.endTrimM)
            );
            cfg.customProfileJson = gson.toJson(updated);
            cfg.deformPreset = "CUSTOM";
        }
    }

    private DeformProfile currentProfileFromConfig(AppConfig cfg) {
        if ("CUSTOM".equalsIgnoreCase(cfg.deformPreset) && cfg.customProfileJson != null && !cfg.customProfileJson.isEmpty()) {
            try {
                DeformProfile p = gson.fromJson(cfg.customProfileJson, DeformProfile.class);
                if (p != null) return p;
            } catch (Exception ignored) {
            }
        }
        return DeformProfile.byPresetName(cfg.deformPreset);
    }

    private void markDirty() {
        RunPlanStore.get().clearPlan("参数已调整，请点击「刷新预览并锁定」");
        updateLockBadge(false);
    }

    private void updateLockBadge(boolean locked) {
        if (lockBadge == null) return;
        lockBadge.setText(locked ? "已锁定" : "待刷新");
        lockBadge.setBackground(UiTheme.rounded(host.activity(), locked ? UiTheme.TEAL_SOFT : UiTheme.AMBER_SOFT, 0, 0, 8));
        lockBadge.setTextColor(locked ? UiTheme.TEAL_DEEP : UiTheme.AMBER_DEEP);
    }

    private static Double parseNullableDouble(String text, String label) {
        if (text == null || text.trim().isEmpty()) return null;
        try {
            return Double.parseDouble(text.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + "必须是有效数字");
        }
    }

    private static double parseDoubleOr(EditText et, double fallback) {
        if (et == null) return fallback;
        try {
            return Double.parseDouble(et.getText().toString().trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
