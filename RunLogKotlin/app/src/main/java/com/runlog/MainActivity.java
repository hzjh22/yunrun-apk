package com.runlog;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.runlog.capture.CaptureParseResult;
import com.runlog.capture.PcapTextParser;
import com.runlog.core.route.RouteFenceValidator;
import com.runlog.data.AppConfig;
import com.runlog.data.ConfigStore;
import com.runlog.data.ConfigValidationResult;
import com.runlog.data.ConfigValidator;
import com.runlog.data.Masking;
import com.runlog.data.RunPlanStore;
import com.runlog.domain.RunSessionController;
import com.runlog.face.FaceProfileStore;
import com.runlog.log.FileLog;
import com.runlog.network.ApiClient;
import com.runlog.task.TaskRepository;
import com.runlog.task.TaskSummary;
import com.runlog.ui.FaceAnnotatorDialog;
import com.runlog.ui.TabHostCallbacks;
import com.runlog.ui.UiTheme;
import com.runlog.ui.tabs.DataLibraryTab;
import com.runlog.ui.tabs.ExecutionConsoleTab;
import com.runlog.ui.tabs.RouteWorkbenchTab;
import com.runlog.ui.tabs.SettingsCenterTab;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/**
 * Slim shell Activity hosting the 4-tab RunLog v2.0 workbench.
 */
public class MainActivity extends Activity implements TabHostCallbacks {
    private static final int REQUEST_IMPORT_CAPTURE = 2101;
    private static final int REQUEST_IMPORT_HISTORY_TASKS = 2102;
    private static final int REQUEST_IMPORT_FENCE = 2103;
    private static final int REQUEST_PICK_FACE_PHOTO = 2104;
    private static final int REQUEST_IMPORT_FACE_JSON = 2105;

    private ConfigStore configStore;
    private TaskRepository taskRepository;
    private FileLog fileLog;
    private FaceProfileStore faceProfileStore;
    private AppConfig config;
    private List<TaskSummary> tasks;

    private TextView topSubtitle;
    private TextView topStatusChip;
    private TextView statusBanner;
    private LinearLayout contentHost;
    private ScrollView mainScroll;
    private final Button[] navButtons = new Button[4];

    private int activeTab = TAB_ROUTE;
    private RouteWorkbenchTab routeTab;
    private ExecutionConsoleTab execTab;
    private DataLibraryTab dataTab;
    private SettingsCenterTab settingsTab;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configStore = new ConfigStore(this);
        fileLog = new FileLog(this);
        faceProfileStore = new FaceProfileStore(this);
        taskRepository = new TaskRepository(this);
        reloadAll();

        routeTab = new RouteWorkbenchTab(this);
        execTab = new ExecutionConsoleTab(this);
        dataTab = new DataLibraryTab(this);
        settingsTab = new SettingsCenterTab(this);

        buildShell();
        fileLog.append("RunLog v2.1 启动，已加载任务 " + tasks.size() + " 条");
        switchToTab(TAB_ROUTE);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        RunSessionController.get().setObserver(null);
    }

    private void buildShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiTheme.BG_PAGE);

        LinearLayout appbar = new LinearLayout(this);
        appbar.setOrientation(LinearLayout.HORIZONTAL);
        appbar.setGravity(Gravity.CENTER_VERTICAL);
        final int padH = UiTheme.dp(this, 16);
        final int padTop = UiTheme.dp(this, 12);
        final int padBot = UiTheme.dp(this, 12);
        appbar.setPadding(padH, padTop, padH, padBot);
        appbar.setBackgroundColor(UiTheme.TOPBAR_BG);
        appbar.setElevation(UiTheme.dp(this, 4));

        TextView brandMark = new TextView(this);
        brandMark.setText("RL");
        brandMark.setTextSize(15);
        brandMark.setTypeface(Typeface.DEFAULT_BOLD);
        brandMark.setTextColor(UiTheme.TOPBAR_BG);
        brandMark.setGravity(Gravity.CENTER);
        brandMark.setBackground(UiTheme.rounded(this, 0xFF5EEAD4, 0, 0, 9));
        LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(UiTheme.dp(this, 36), UiTheme.dp(this, 36));
        markLp.setMargins(0, 0, UiTheme.dp(this, 10), 0);
        appbar.addView(brandMark, markLp);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("RunLog 工作台");
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFFFFFFFF);
        topSubtitle = new TextView(this);
        topSubtitle.setText("v" + config.appEdition + " · 路线工作台");
        topSubtitle.setTextSize(11);
        topSubtitle.setTextColor(0xB8FFFFFF);
        titleBox.addView(title);
        titleBox.addView(topSubtitle);
        appbar.addView(titleBox, new LinearLayout.LayoutParams(0, -2, 1));

        topStatusChip = new TextView(this);
        topStatusChip.setTextSize(11);
        topStatusChip.setTypeface(Typeface.DEFAULT_BOLD);
        topStatusChip.setGravity(Gravity.CENTER);
        topStatusChip.setPadding(UiTheme.dp(this, 10), UiTheme.dp(this, 5), UiTheme.dp(this, 10), UiTheme.dp(this, 5));
        appbar.addView(topStatusChip);
        root.addView(appbar, new LinearLayout.LayoutParams(-1, -2));

        statusBanner = new TextView(this);
        statusBanner.setText("已就绪 · 支持路线合成、离线演练与只读准入探测");
        statusBanner.setTextSize(12);
        statusBanner.setTextColor(UiTheme.PRIMARY_DEEP);
        statusBanner.setBackgroundColor(0xFFEAF2FF);
        statusBanner.setPadding(UiTheme.dp(this, 14), UiTheme.dp(this, 7), UiTheme.dp(this, 14), UiTheme.dp(this, 7));
        root.addView(statusBanner, new LinearLayout.LayoutParams(-1, -2));

        mainScroll = new ScrollView(this);
        contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);
        contentHost.setPadding(UiTheme.dp(this, 12), UiTheme.dp(this, 10), UiTheme.dp(this, 12), UiTheme.dp(this, 16));
        mainScroll.addView(contentHost);
        root.addView(mainScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        final int navPadH = UiTheme.dp(this, 8);
        final int navPadT = UiTheme.dp(this, 6);
        final int navPadB = UiTheme.dp(this, 8);
        nav.setPadding(navPadH, navPadT, navPadH, navPadB);
        nav.setBackgroundColor(UiTheme.SURFACE);
        nav.setElevation(UiTheme.dp(this, 8));

        String[] labels = {"路线", "执行", "数据", "配置"};
        for (int i = 0; i < labels.length; i++) {
            final int tabIdx = i;
            Button btn = new Button(this);
            btn.setText(labels[i]);
            btn.setAllCaps(false);
            btn.setTextSize(13);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setOnClickListener(v -> switchToTab(tabIdx));
            navButtons[i] = btn;
            nav.addView(btn, new LinearLayout.LayoutParams(0, UiTheme.dp(this, 44), 1));
        }
        root.addView(nav, new LinearLayout.LayoutParams(-1, -2));

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            appbar.setPadding(padH, padTop + insets.getSystemWindowInsetTop(), padH, padBot);
            nav.setPadding(navPadH, navPadT, navPadH, navPadB + insets.getSystemWindowInsetBottom());
            return insets;
        });

        setContentView(root);
        root.requestApplyInsets();
        refreshTopShell();
    }

    @Override
    public void switchToTab(int tabIndex) {
        activeTab = tabIndex;
        for (int i = 0; i < navButtons.length; i++) {
            boolean active = i == activeTab;
            Button b = navButtons[i];
            if (b == null) continue;
            b.setTextColor(active ? UiTheme.PRIMARY_DEEP : UiTheme.INK_MUTED);
            b.setBackground(UiTheme.rounded(this, active ? UiTheme.PRIMARY_SOFT : 0x00000000, 0, 0, 9));
        }
        if (activeTab != TAB_EXEC) {
            RunSessionController.get().setObserver(null);
        }
        refreshCurrentTab();
        refreshTopShell();
        if (mainScroll != null) {
            mainScroll.scrollTo(0, 0);
        }
    }

    @Override
    public void refreshCurrentTab() {
        if (contentHost == null) return;
        contentHost.removeAllViews();
        if (activeTab == TAB_ROUTE) {
            contentHost.addView(routeTab.build());
        } else if (activeTab == TAB_EXEC) {
            contentHost.addView(execTab.build());
        } else if (activeTab == TAB_DATA) {
            contentHost.addView(dataTab.build());
        } else {
            contentHost.addView(settingsTab.build());
        }
    }

    @Override
    public void refreshTopShell() {
        String[] titles = {"路线工作台", "执行控制台", "数据仓库", "配置中心"};
        String curEdition = ApiClient.learnedEdition();
        if (curEdition == null || curEdition.isEmpty()) curEdition = config.appEdition;
        if (topSubtitle != null) {
            topSubtitle.setText("v" + curEdition + " · " + titles[activeTab]);
        }
        if (topStatusChip != null) {
            if (RunSessionController.get().isRunning()) {
                topStatusChip.setText("运行中");
                topStatusChip.setTextColor(0xFFFFFFFF);
                topStatusChip.setBackground(UiTheme.rounded(this, UiTheme.PRIMARY, 0, 0, 8));
            } else if (config.dryRunDefault) {
                topStatusChip.setText("演练模式");
                topStatusChip.setTextColor(UiTheme.TEAL_DEEP);
                topStatusChip.setBackground(UiTheme.rounded(this, 0xFFCCFBF1, 0, 0, 8));
            } else if (!ConfigValidator.validate(config).valid || config.draft) {
                topStatusChip.setText("待配置");
                topStatusChip.setTextColor(UiTheme.AMBER_DEEP);
                topStatusChip.setBackground(UiTheme.rounded(this, UiTheme.AMBER_SOFT, 0, 0, 8));
            } else {
                topStatusChip.setText("就绪");
                topStatusChip.setTextColor(0xFFFFFFFF);
                topStatusChip.setBackground(UiTheme.rounded(this, UiTheme.TEAL, 0, 0, 8));
            }
        }
    }

    @Override
    public void openRouteForTask(TaskSummary task) {
        if (task == null) return;
        config.selectedTask = task.fileName;
        config.pickMode = "SPECIFIED";
        saveConfig("数据页指定底图: " + task.fileName);
        RunPlanStore.get().clearPlan("");
        switchToTab(TAB_ROUTE);
    }

    @Override
    public void setTopStatus(String text, boolean isWarning) {
        if (statusBanner == null) return;
        statusBanner.setText(text);
        if (isWarning) {
            statusBanner.setBackgroundColor(UiTheme.AMBER_SOFT);
            statusBanner.setTextColor(UiTheme.AMBER_DEEP);
        } else {
            statusBanner.setBackgroundColor(0xFFEAF2FF);
            statusBanner.setTextColor(UiTheme.PRIMARY_DEEP);
        }
    }

    @Override
    public void reloadAll() {
        config = configStore.load();
        ensureProtocolDefaults(config);
        ApiClient.seedEdition(config.appEdition);
        tasks = taskRepository.loadAll();
    }

    @Override
    public void saveConfig(String eventReason) {
        try {
            File backup = configStore.save(config, true);
            fileLog.append(eventReason + "，备份=" + (backup == null ? "-" : backup.getName()));
        } catch (Exception e) {
            setTopStatus("保存配置失败：" + e.getMessage(), true);
            fileLog.append("保存配置失败：" + e.getMessage());
        }
    }

    @Override
    public void requestPickCaptureFile() {
        launchPicker("text/*", REQUEST_IMPORT_CAPTURE);
    }

    @Override
    public void requestPickHistoryOrGeoJsonFile() {
        launchPicker("*/*", REQUEST_IMPORT_HISTORY_TASKS);
    }

    @Override
    public void requestPickFenceFile() {
        launchPicker("*/*", REQUEST_IMPORT_FENCE);
    }

    @Override
    public void requestPickFacePhoto() {
        launchPicker("image/*", REQUEST_PICK_FACE_PHOTO);
    }

    @Override
    public void requestImportFaceDetectionJson() {
        launchPicker("*/*", REQUEST_IMPORT_FACE_JSON);
    }

    @Override
    public void openFaceAnnotator() {
        FaceAnnotatorDialog.show(this);
    }

    private void launchPicker(String mime, int code) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime);
        try {
            startActivityForResult(intent, code);
        } catch (Exception e) {
            setTopStatus("无法打开文件选择器：" + e.getMessage(), true);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQUEST_IMPORT_CAPTURE) {
            importCapture(uri);
        } else if (requestCode == REQUEST_IMPORT_HISTORY_TASKS) {
            importHistoryOrGeoJson(uri);
        } else if (requestCode == REQUEST_IMPORT_FENCE) {
            importFence(uri);
        } else if (requestCode == REQUEST_PICK_FACE_PHOTO) {
            importFacePhoto(uri);
        } else if (requestCode == REQUEST_IMPORT_FACE_JSON) {
            importFaceDetectionJson(uri);
        }
    }

    private void importCapture(Uri uri) {
        try {
            String text = readUri(uri);
            CaptureParseResult res = PcapTextParser.parse(text);
            AppConfig merged = config.copy();
            merged.merge(res.best);
            ConfigValidationResult val = ConfigValidator.validate(merged);
            String preview = "文件：" + displayName(uri)
                    + "\n候选请求：" + res.candidates.size()
                    + "\nHost：" + res.best.requestHost
                    + "\nschoolId：" + res.best.schoolId
                    + "\nschoolHost：" + res.best.schoolHost
                    + "\ntoken：" + Masking.value(res.best.token)
                    + "\ndeviceId：" + Masking.value(res.best.deviceId)
                    + "\n\n" + val.summary();
            new AlertDialog.Builder(this)
                    .setTitle("抓包配置解析结果")
                    .setMessage(preview)
                    .setPositiveButton(val.valid ? "保存为当前配置" : "保存为草稿", (d, w) -> {
                        config.merge(res.best);
                        config.draft = !val.valid;
                        saveConfig("导入抓包配置 valid=" + val.valid);
                        setTopStatus(val.valid ? "抓包配置已保存" : "字段不完整，已保存为草稿", !val.valid);
                        refreshTopShell();
                        refreshCurrentTab();
                    })
                    .setNegativeButton("取消", null)
                    .show();
        } catch (Exception e) {
            setTopStatus("导入抓包失败：" + e.getMessage(), true);
            fileLog.append("导入抓包失败：" + e.getMessage());
        }
    }

    private void importHistoryOrGeoJson(Uri uri) {
        try {
            String name = displayName(uri);
            String text = readUri(uri);
            TaskRepository.ImportResult res = taskRepository.importHistoryText(name, text);
            reloadAll();
            setTopStatus(res.message, res.saved <= 0 && res.merged <= 0);
            fileLog.append("导入数据(" + name + "): " + res.message);
            refreshCurrentTab();
        } catch (Exception e) {
            setTopStatus("导入数据失败：" + e.getMessage(), true);
            fileLog.append("导入数据失败：" + e.getMessage());
        }
    }

    private void importFence(Uri uri) {
        try {
            String name = displayName(uri);
            String text = readUri(uri);
            int vertexCount = RouteFenceValidator.parsePolygonRing(text).size();
            config.fenceGeoJson = text;
            config.fenceName = name + " (" + vertexCount + "点)";
            saveConfig("导入围栏: " + config.fenceName);
            RunPlanStore.get().clearPlan("已更换围栏，请刷新预览");
            setTopStatus("围栏已加载：" + config.fenceName, false);
            switchToTab(TAB_ROUTE);
        } catch (Exception e) {
            setTopStatus("围栏 GeoJSON 校验失败：" + e.getMessage(), true);
            fileLog.append("导入围栏失败：" + e.getMessage());
        }
    }

    private void importFacePhoto(Uri uri) {
        try {
            String name = displayName(uri);
            byte[] raw = readUriBytes(uri);
            faceProfileStore.savePhotoRaw(raw, name);
            setTopStatus("已载入人像照片：" + name + "，请在画面轻点 5 个关键点", false);
            fileLog.append("载入人脸照片: " + name + " (" + raw.length + "B)");
            refreshCurrentTab();
            openFaceAnnotator();
        } catch (Exception e) {
            setTopStatus("载入人脸照片失败：" + e.getMessage(), true);
            fileLog.append("载入人脸照片失败: " + e.getMessage());
        }
    }

    private void importFaceDetectionJson(Uri uri) {
        try {
            String name = displayName(uri);
            String text = readUri(uri);
            FaceProfileStore.PreparedFaceAsset asset = faceProfileStore.importDetectionJson(text, true);
            setTopStatus(String.format(
                    java.util.Locale.US,
                    "已导入并验证标注 (%s)：压缩 %.1f KB，框宽 %.1f%%",
                    name, asset.jpegBytes.length / 1024.0, asset.gateResult.widthRatio * 100.0
            ), false);
            fileLog.append("导入人脸标注 JSON 成功: " + name + ", compressed=" + asset.jpegBytes.length + "B");
            refreshCurrentTab();
        } catch (Exception e) {
            setTopStatus("导入人脸标注 JSON 失败：" + e.getMessage(), true);
            fileLog.append("导入人脸标注 JSON 失败: " + e.getMessage());
        }
    }

    private void ensureProtocolDefaults(AppConfig target) {
        if (blank(target.publicKey)) target.publicKey = AppConfig.DEFAULT_PUBLIC_KEY;
        if (blank(target.cipherKey)) target.cipherKey = AppConfig.DEFAULT_CIPHER_KEY;
        if (blank(target.cipherKeyEncrypted)) target.cipherKeyEncrypted = AppConfig.DEFAULT_CIPHER_KEY_ENCRYPTED;
        if (blank(target.md5Key)) target.md5Key = AppConfig.DEFAULT_MD5_KEY;
        if (blank(target.sysVersion)) {
            target.sysVersion = Build.VERSION.RELEASE == null ? "14" : Build.VERSION.RELEASE;
        }
    }

    private byte[] readUriBytes(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalArgumentException("无法读取所选文件");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) >= 0) out.write(buf, 0, r);
            return out.toByteArray();
        }
    }

    private String readUri(Uri uri) throws Exception {
        return new String(readUriBytes(uri), StandardCharsets.UTF_8);
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {
        }
        return Objects.toString(uri, "imported.json");
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    @Override public Activity activity() { return this; }
    @Override public AppConfig config() { return config; }
    @Override public List<TaskSummary> tasks() { return tasks; }
    @Override public TaskRepository taskRepository() { return taskRepository; }
    @Override public ConfigStore configStore() { return configStore; }
    @Override public FileLog fileLog() { return fileLog; }
    @Override public FaceProfileStore faceProfileStore() { return faceProfileStore; }
}
