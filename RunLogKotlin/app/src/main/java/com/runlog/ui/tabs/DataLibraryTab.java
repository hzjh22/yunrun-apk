package com.runlog.ui.tabs;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.runlog.data.AppConfig;
import com.runlog.data.ConfigValidationResult;
import com.runlog.data.ConfigValidator;
import com.runlog.network.ApiClient;
import com.runlog.network.HistoryClient;
import com.runlog.network.HistoryExtractionResult;
import com.runlog.task.TaskRepository;
import com.runlog.task.TaskSummary;
import com.runlog.ui.TabHostCallbacks;
import com.runlog.ui.UiTheme;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Tab 3: Data Library (live semester stats, online extraction, GeoJSON/tasklist import,
 * searchable/sortable full task list with preview, detail, and delete).
 */
public class DataLibraryTab {
    private static final String STATS_PREFS = "runlog_account_stats";
    private static final long TERM_STATS_MIN_INTERVAL_MS = 20_000L;

    private final TabHostCallbacks host;

    private String searchQuery = "";
    private String sortBy = "RECENT"; // RECENT | DIST | PACE | USES

    private boolean extractingHistory = false;
    private String historyProgressText = "等待提取";
    private int historyProgressPct = 0;
    private TextView historyProgressCopy;
    private ProgressBar historyProgressBar;

    private int accountTermRuns = -1;
    private double accountTermKm = 0d;
    private int accountTermTarget = 0;
    private String accountTermLabel = "";
    private volatile boolean termStatsRefreshing = false;
    private String termStatsState = "";
    private volatile long lastTermStatsSync = 0L;

    private LinearLayout listContainer;
    private TextView listCountLabel;

    public DataLibraryTab(TabHostCallbacks host) {
        this.host = host;
    }

    public View build() {
        Context ctx = host.activity();
        loadAccountStats();

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);

        // 1. Semester stats card
        root.addView(buildTermStatsCard(ctx));

        // 2. Import / Extract / Refresh card
        LinearLayout opsCard = UiTheme.card(ctx);
        opsCard.addView(UiTheme.sectionHeader(
                ctx,
                "数据导入与在线同步",
                "支持导入 tasklist JSON、抓包文本或 GeoJSON LineString",
                "去重后 " + host.tasks().size() + " 条",
                UiTheme.PRIMARY_SOFT, UiTheme.PRIMARY_DEEP
        ));

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button extractBtn = UiTheme.primaryBtn(ctx, extractingHistory ? "提取中..." : "在线提取", v -> extractHistoryOnline());
        extractBtn.setEnabled(!extractingHistory);
        Button importBtn = UiTheme.secondaryBtn(ctx, "导入 JSON/GeoJSON", v -> host.requestPickHistoryOrGeoJsonFile());
        Button refreshBtn = UiTheme.neutralBtn(ctx, "刷新", v -> {
            host.reloadAll();
            host.setTopStatus("数据仓库已刷新，共 " + host.tasks().size() + " 条", false);
            host.refreshCurrentTab();
        });

        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, -2, 1);
        lp1.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, -2, 1.2f);
        lp2.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        btnRow.addView(extractBtn, lp1);
        btnRow.addView(importBtn, lp2);
        btnRow.addView(refreshBtn, new LinearLayout.LayoutParams(0, -2, 0.7f));
        opsCard.addView(btnRow);

        historyProgressCopy = UiTheme.bodyText(ctx, historyProgressText);
        historyProgressCopy.setTextSize(12);
        historyProgressCopy.setPadding(0, UiTheme.dp(ctx, 8), 0, UiTheme.dp(ctx, 4));
        opsCard.addView(historyProgressCopy);

        historyProgressBar = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        historyProgressBar.setMax(100);
        historyProgressBar.setProgress(historyProgressPct);
        opsCard.addView(historyProgressBar, new LinearLayout.LayoutParams(-1, UiTheme.dp(ctx, 6)));
        root.addView(opsCard);

        // 3. Search & Sort card
        LinearLayout filterCard = UiTheme.card(ctx);
        LinearLayout fHead = new LinearLayout(ctx);
        fHead.setOrientation(LinearLayout.HORIZONTAL);
        fHead.setGravity(Gravity.CENTER_VERTICAL);
        fHead.addView(UiTheme.strongText(ctx, "全部本地任务"), new LinearLayout.LayoutParams(0, -2, 1));
        listCountLabel = UiTheme.badge(ctx, host.tasks().size() + " 条", UiTheme.TEAL_SOFT, UiTheme.TEAL_DEEP);
        fHead.addView(listCountLabel);
        filterCard.addView(fHead);

        EditText searchBox = UiTheme.styledInput(ctx, "按文件名 / 来源 / 里程搜索...", searchQuery, InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.setMargins(0, UiTheme.dp(ctx, 8), 0, UiTheme.dp(ctx, 8));
        filterCard.addView(searchBox, slp);
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s == null ? "" : s.toString().trim();
                renderTaskList();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        LinearLayout sortRow = new LinearLayout(ctx);
        sortRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] sorts = {{"RECENT", "最近"}, {"DIST", "里程"}, {"PACE", "配速"}, {"USES", "使用次数"}};
        for (String[] s : sorts) {
            final String code = s[0];
            sortRow.addView(UiTheme.chip(ctx, s[1], code.equals(sortBy), v -> {
                sortBy = code;
                host.refreshCurrentTab();
            }));
        }
        filterCard.addView(sortRow);
        root.addView(filterCard);

        // 4. Task items container
        listContainer = new LinearLayout(ctx);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(listContainer);
        renderTaskList();

        refreshTermStatsAsync(true);
        return root;
    }

    private LinearLayout buildTermStatsCard(Context ctx) {
        LinearLayout card = UiTheme.card(ctx);
        String badgeText;
        int badgeBg;
        int badgeFg;
        if (termStatsRefreshing) {
            badgeText = "同步中";
            badgeBg = UiTheme.PRIMARY_SOFT;
            badgeFg = UiTheme.PRIMARY_DEEP;
        } else if (accountTermRuns < 0) {
            badgeText = termStatsState.isEmpty() ? "待同步" : termStatsState;
            badgeBg = UiTheme.AMBER_SOFT;
            badgeFg = UiTheme.AMBER_DEEP;
        } else {
            badgeText = termBadge();
            badgeBg = UiTheme.TEAL_SOFT;
            badgeFg = UiTheme.TEAL_DEEP;
        }

        card.addView(UiTheme.sectionHeader(
                ctx,
                accountTermRuns < 0 ? "本学期跑步次数：尚未同步" : "本学期跑步：" + termRunText(),
                accountTermLabel.isEmpty() ? "数据实时来自学校接口" : accountTermLabel,
                badgeText,
                badgeBg,
                badgeFg
        ));

        if (accountTermRuns >= 0) {
            GridLayout grid = UiTheme.statGrid(ctx, 3);
            grid.addView(UiTheme.statCell(ctx, "有效次数", termRunText()));
            grid.addView(UiTheme.statCell(ctx, "学期里程", HistoryExtractionResult.formatKm(accountTermKm) + " km"));
            grid.addView(UiTheme.statCell(ctx, "本地入库", host.tasks().size() + " 条"));
            card.addView(grid);
        } else {
            card.addView(UiTheme.bodyText(ctx, termStatsState.isEmpty()
                    ? "登录或导入抓包配置后，进入此页将自动刷新本学期累计次数。"
                    : "同步提示：" + termStatsState));
        }

        Button refresh = UiTheme.secondaryBtn(ctx, termStatsRefreshing ? "同步中…" : "刷新本学期次数", v -> refreshTermStatsAsync(false));
        refresh.setEnabled(!termStatsRefreshing);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.setMargins(0, UiTheme.dp(ctx, 8), 0, 0);
        card.addView(refresh, rlp);
        return card;
    }

    private void renderTaskList() {
        if (listContainer == null) return;
        Context ctx = host.activity();
        listContainer.removeAllViews();

        List<TaskSummary> filtered = new ArrayList<>();
        String q = searchQuery.toLowerCase(Locale.US);
        for (TaskSummary t : host.tasks()) {
            if (q.isEmpty()
                    || (t.fileName != null && t.fileName.toLowerCase(Locale.US).contains(q))
                    || (t.sourceDir != null && t.sourceDir.toLowerCase(Locale.US).contains(q))
                    || t.distanceText().toLowerCase(Locale.US).contains(q)) {
                filtered.add(t);
            }
        }

        Collections.sort(filtered, (a, b) -> {
            if ("DIST".equals(sortBy)) return Double.compare(b.distanceKm, a.distanceKm);
            if ("PACE".equals(sortBy)) return Double.compare(a.pace, b.pace);
            if ("USES".equals(sortBy)) return Integer.compare(b.useCount, a.useCount);
            return Long.compare(b.updatedAt, a.updatedAt);
        });

        if (listCountLabel != null) {
            listCountLabel.setText("显示 " + filtered.size() + " / " + host.tasks().size() + " 条");
        }

        if (filtered.isEmpty()) {
            listContainer.addView(UiTheme.banner(
                    ctx,
                    host.tasks().isEmpty() ? "任务仓库为空" : "没有匹配 \"" + searchQuery + "\" 的任务",
                    host.tasks().isEmpty()
                            ? "请点击上方「在线提取」或「导入 JSON/GeoJSON」添加跑步数据。"
                            : "尝试清空搜索关键字。",
                    0xFFF8FAFC, UiTheme.INK_MUTED, UiTheme.BORDER
            ));
            return;
        }

        for (TaskSummary task : filtered) {
            listContainer.addView(buildTaskCard(ctx, task));
        }
    }

    private View buildTaskCard(Context ctx, TaskSummary task) {
        LinearLayout card = UiTheme.card(ctx);
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = UiTheme.strongText(ctx, task.fileName);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        boolean isOnline = task.sourceDir != null && task.sourceDir.contains("在线");
        head.addView(UiTheme.badge(
                ctx,
                task.sourceDir == null || task.sourceDir.isEmpty() ? "本地" : task.sourceDir,
                isOnline ? UiTheme.PRIMARY_SOFT : UiTheme.TEAL_SOFT,
                isOnline ? UiTheme.PRIMARY_DEEP : UiTheme.TEAL_DEEP
        ));
        card.addView(head);

        GridLayout grid = UiTheme.statGrid(ctx, 4);
        grid.addView(UiTheme.statCell(ctx, "长度", task.distanceText()));
        grid.addView(UiTheme.statCell(ctx, "时长", task.durationText()));
        grid.addView(UiTheme.statCell(ctx, "配速", task.paceText()));
        grid.addView(UiTheme.statCell(ctx, "使用", task.useCount + " 次"));
        card.addView(grid);

        TextView meta = UiTheme.bodyText(
                ctx,
                "出现 " + task.duplicateCount + " 次 · 轨迹点 " + task.pointsCount
                        + " · 打卡点 " + task.manageCount + " · 估算步频 " + task.estimatedCadenceText()
        );
        meta.setTextSize(11);
        meta.setPadding(0, UiTheme.dp(ctx, 2), 0, UiTheme.dp(ctx, 8));
        card.addView(meta);

        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button useBtn = UiTheme.primaryBtn(ctx, "预览 / 合成", v -> host.openRouteForTask(task));
        Button detailBtn = UiTheme.secondaryBtn(ctx, "详情", v -> showTaskDetail(task));
        Button delBtn = UiTheme.neutralBtn(ctx, "删除", v -> confirmDeleteTask(task));

        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, UiTheme.dp(ctx, 38), 1.3f);
        lp1.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, UiTheme.dp(ctx, 38), 0.8f);
        lp2.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        actions.addView(useBtn, lp1);
        actions.addView(detailBtn, lp2);
        actions.addView(delBtn, new LinearLayout.LayoutParams(0, UiTheme.dp(ctx, 38), 0.7f));
        card.addView(actions);
        return card;
    }

    private void showTaskDetail(TaskSummary task) {
        Context ctx = host.activity();
        String snippet = "";
        try {
            String raw = host.taskRepository().readTaskJson(task);
            snippet = raw.length() > 600 ? raw.substring(0, 600) + "\n...(省略后续字节)" : raw;
        } catch (Exception e) {
            snippet = "读取详情失败: " + e.getMessage();
        }
        new AlertDialog.Builder(ctx)
                .setTitle("任务详情: " + task.fileName)
                .setMessage("来源：" + task.sourceDir
                        + "\n里程：" + task.distanceText()
                        + "\n时长：" + task.durationText()
                        + "\n配速：" + task.paceText()
                        + "\n轨迹点：" + task.pointsCount + " · 打卡点：" + task.manageCount
                        + "\n指纹：" + task.fingerprint
                        + "\n\nJSON 预览：\n" + snippet)
                .setPositiveButton("带入路线工作台", (d, w) -> host.openRouteForTask(task))
                .setNegativeButton("关闭", null)
                .show();
    }

    private void confirmDeleteTask(TaskSummary task) {
        new AlertDialog.Builder(host.activity())
                .setTitle("删除该条任务？")
                .setMessage("确定从本地 SQLite 数据库删除 " + task.fileName + " (" + task.distanceText() + ")？")
                .setPositiveButton("删除", (d, w) -> {
                    boolean ok = host.taskRepository().deleteTask(task);
                    host.reloadAll();
                    host.setTopStatus(ok ? "已删除 " + task.fileName : "删除失败", !ok);
                    host.refreshCurrentTab();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void extractHistoryOnline() {
        if (extractingHistory) {
            host.setTopStatus("历史数据正在提取中", true);
            return;
        }
        host.reloadAll();
        AppConfig cfg = host.config();
        ConfigValidationResult validation = ConfigValidator.validate(cfg);
        if (!validation.valid || cfg.draft) {
            historyProgressText = "配置校验失败：" + validation.summary().replace('\n', ' ');
            host.setTopStatus("配置未通过，不能在线提取", true);
            host.refreshCurrentTab();
            return;
        }
        extractingHistory = true;
        historyProgressPct = 10;
        historyProgressText = "准备连接历史接口...";
        host.setTopStatus("正在在线提取历史数据...", false);
        host.refreshCurrentTab();

        final AppConfig snapshot = cfg.copy();
        new Thread(() -> {
            try {
                HistoryExtractionResult extracted = new HistoryClient(snapshot).extract(msg -> {
                    historyProgressText = msg;
                    historyProgressPct = Math.min(90, historyProgressPct + 5);
                    host.activity().runOnUiThread(() -> {
                        if (historyProgressCopy != null) historyProgressCopy.setText(historyProgressText);
                        if (historyProgressBar != null) historyProgressBar.setProgress(historyProgressPct);
                    });
                });
                TaskRepository.ImportResult saved = host.taskRepository().saveExtractedTasks("在线历史接口", extracted.taskJsons);
                host.activity().runOnUiThread(() -> {
                    persistLearnedEdition();
                    saveAccountStats(extracted);
                    host.reloadAll();
                    extractingHistory = false;
                    historyProgressPct = 100;
                    historyProgressText = "完成：学期 " + extracted.terms
                            + "，列表 " + extracted.listRecords
                            + "，详情 " + extracted.detailRecords
                            + "，新增保存 " + saved.saved;
                    host.setTopStatus(saved.saved > 0 ? "在线历史提取完成" : "提取完成（无新增数据）", false);
                    host.fileLog().append("在线提取: " + historyProgressText);
                    host.refreshCurrentTab();
                });
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                host.activity().runOnUiThread(() -> {
                    extractingHistory = false;
                    historyProgressPct = 0;
                    historyProgressText = "提取失败：" + msg;
                    host.setTopStatus("在线提取失败：" + msg, true);
                    host.fileLog().append("在线提取失败: " + msg);
                    host.refreshCurrentTab();
                });
            }
        }).start();
    }

    private void refreshTermStatsAsync(boolean silent) {
        if (termStatsRefreshing) return;
        long now = System.currentTimeMillis();
        if (silent && now - lastTermStatsSync < TERM_STATS_MIN_INTERVAL_MS) return;

        AppConfig cfg = host.config();
        ConfigValidationResult validation = ConfigValidator.validate(cfg);
        if (!validation.valid || cfg.draft) {
            if (!silent) host.setTopStatus("配置未通过，无法刷新本学期次数", true);
            return;
        }
        termStatsRefreshing = true;
        lastTermStatsSync = now;
        termStatsState = "同步中";
        final AppConfig snapshot = cfg.copy();
        new Thread(() -> {
            String error = null;
            HistoryExtractionResult fetched = null;
            try {
                fetched = new HistoryClient(snapshot).fetchTermStats();
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final HistoryExtractionResult stats = fetched;
            final String failure = error;
            host.activity().runOnUiThread(() -> {
                termStatsRefreshing = false;
                if (stats != null) {
                    persistLearnedEdition();
                    saveAccountStats(stats);
                    termStatsState = "";
                    if (!silent) host.setTopStatus("本学期跑步 " + stats.currentRuns + " 次", false);
                } else {
                    termStatsState = "同步失败：" + failure;
                    if (!silent) host.setTopStatus("刷新本学期次数失败：" + failure, true);
                }
                host.refreshCurrentTab();
            });
        }).start();
    }

    private void persistLearnedEdition() {
        String learned = ApiClient.learnedEdition();
        AppConfig cfg = host.config();
        if (learned == null || learned.trim().isEmpty() || learned.equals(cfg.appEdition)) return;
        String prev = cfg.appEdition;
        cfg.appEdition = learned;
        host.configStore().saveLearnedEdition(learned);
        host.fileLog().append("已自动适配服务端要求版本: " + prev + " -> " + learned);
        host.refreshTopShell();
    }

    private void saveAccountStats(HistoryExtractionResult extracted) {
        accountTermRuns = extracted.currentRuns;
        accountTermKm = extracted.currentKm;
        accountTermTarget = extracted.targetRuns;
        accountTermLabel = extracted.currentTermLabel;
        try {
            host.activity().getSharedPreferences(STATS_PREFS, Context.MODE_PRIVATE).edit()
                    .putInt("term_runs", accountTermRuns)
                    .putLong("term_km_milli", Math.round(accountTermKm * 1000d))
                    .putInt("term_target", accountTermTarget)
                    .putString("term_label", accountTermLabel)
                    .putString("account", host.config().username == null ? "" : host.config().username)
                    .putLong("synced_at", System.currentTimeMillis())
                    .apply();
        } catch (Exception ignored) {
        }
    }

    private void loadAccountStats() {
        try {
            SharedPreferences prefs = host.activity().getSharedPreferences(STATS_PREFS, Context.MODE_PRIVATE);
            if (!prefs.contains("term_runs")) {
                accountTermRuns = -1;
                return;
            }
            String savedAcc = prefs.getString("account", "");
            String curUser = host.config().username == null ? "" : host.config().username;
            if (!curUser.isEmpty() && !savedAcc.isEmpty() && !savedAcc.equals(curUser)) {
                accountTermRuns = -1;
                return;
            }
            accountTermRuns = prefs.getInt("term_runs", -1);
            accountTermKm = prefs.getLong("term_km_milli", 0L) / 1000d;
            accountTermTarget = prefs.getInt("term_target", 0);
            accountTermLabel = prefs.getString("term_label", "");
        } catch (Exception e) {
            accountTermRuns = -1;
        }
    }

    private String termRunText() {
        return accountTermTarget > 0 ? (accountTermRuns + " / " + accountTermTarget + " 次") : (accountTermRuns + " 次");
    }

    private String termBadge() {
        if (accountTermTarget > 0) {
            return Math.round(accountTermRuns * 100d / accountTermTarget) + "%";
        }
        if (accountTermRuns <= 0) return "无记录";
        if (accountTermRuns >= 30) return "优秀";
        if (accountTermRuns >= 20) return "良好";
        if (accountTermRuns >= 10) return "达标";
        return "进行中";
    }
}
