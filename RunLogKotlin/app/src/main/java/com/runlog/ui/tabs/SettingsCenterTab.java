package com.runlog.ui.tabs;

import android.app.AlertDialog;
import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.runlog.core.protocol.HomeTaskRule;
import com.runlog.core.protocol.ProbeEvaluator;
import com.runlog.core.protocol.ProbeReport;
import com.runlog.core.protocol.SchoolEntry;
import com.runlog.data.AppConfig;
import com.runlog.data.ConfigValidationResult;
import com.runlog.data.ConfigValidator;
import com.runlog.data.Masking;
import com.runlog.data.RunPlanStore;
import com.runlog.domain.RunSessionController;
import com.runlog.network.ApiClient;
import com.runlog.network.LoginClient;
import com.runlog.network.LoginResult;
import com.runlog.network.NoticeClient;
import com.runlog.network.NoticeInfo;
import com.runlog.network.SchoolDirectoryClient;
import com.runlog.ui.TabHostCallbacks;
import com.runlog.ui.UiTheme;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Tab 4: Settings Center (Config health, Login with live school directory picker,
 * capture import, connectivity check, editable form with secret masking, and policy switches).
 */
public class SettingsCenterTab {
    private final TabHostCallbacks host;

    private EditText schoolHostInput;
    private EditText schoolIdInput;
    private EditText editionInput;
    private EditText deviceNameInput;
    private EditText sysVersionInput;
    private EditText splitCountInput;
    private EditText stridesInput;
    private EditText tokenOverrideInput;

    public SettingsCenterTab(TabHostCallbacks host) {
        this.host = host;
    }

    public View build() {
        Context ctx = host.activity();
        AppConfig cfg = host.config();
        ConfigValidationResult val = ConfigValidator.validate(cfg);
        int healthPct = computeHealthPercent(cfg);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);

        // 1. Account & Config Health Card
        LinearLayout statusCard = UiTheme.card(ctx);
        statusCard.addView(UiTheme.sectionHeader(
                ctx,
                "账号与配置健康度 (" + healthPct + "%)",
                cfg.schoolName.isEmpty() ? "未选择学校" : (cfg.schoolName + " · schoolId=" + cfg.schoolId),
                val.valid && !cfg.draft ? "就绪" : "待配置",
                val.valid && !cfg.draft ? UiTheme.TEAL_SOFT : UiTheme.AMBER_SOFT,
                val.valid && !cfg.draft ? UiTheme.TEAL_DEEP : UiTheme.AMBER_DEEP
        ));
        statusCard.addView(UiTheme.kvRow(ctx, "token", blank(cfg.token) ? "-" : Masking.value(cfg.token)));
        statusCard.addView(UiTheme.kvRow(ctx, "deviceId", blank(cfg.deviceId) ? "-" : Masking.value(cfg.deviceId)));
        statusCard.addView(UiTheme.kvRow(ctx, "uuid", blank(cfg.uuid) ? "-" : Masking.value(cfg.uuid)));
        statusCard.addView(UiTheme.kvRow(ctx, "版本 / 系统", "v" + cfg.appEdition + " · Android " + cfg.sysVersion));

        // 人脸核验需求判断（数据来自最近一次只读探测 run/getHomeRunInfo + run/getRlStatus）
        FaceGateInfo faceInfo = resolveFaceGateInfo();
        statusCard.addView(UiTheme.kvRow(ctx, "任务人脸核验", faceInfo.headline));
        statusCard.addView(UiTheme.kvRow(ctx, "判断依据", faceInfo.detail));
        if (faceInfo.needsProbe) {
            statusCard.addView(UiTheme.banner(
                    ctx,
                    faceInfo.bannerTitle,
                    faceInfo.bannerBody,
                    UiTheme.AMBER_SOFT,
                    UiTheme.AMBER_DEEP,
                    0xFFFCD34D
            ));
        } else if (faceInfo.faceTask) {
            statusCard.addView(UiTheme.banner(
                    ctx,
                    faceInfo.bannerTitle,
                    faceInfo.bannerBody,
                    UiTheme.PRIMARY_SOFT,
                    UiTheme.PRIMARY_DEEP,
                    0xFFBFDBFE
            ));
        }
        if (!val.valid || !val.warnings.isEmpty()) {
            statusCard.addView(UiTheme.banner(
                    ctx,
                    val.valid ? "配置提示" : "缺少必填配置项",
                    val.summary(),
                    val.valid ? UiTheme.PRIMARY_SOFT : UiTheme.AMBER_SOFT,
                    val.valid ? UiTheme.PRIMARY_DEEP : UiTheme.AMBER_DEEP,
                    val.valid ? 0xFFBFDBFE : 0xFFFCD34D
            ));
        }

        LinearLayout acqRow = new LinearLayout(ctx);
        acqRow.setOrientation(LinearLayout.HORIZONTAL);
        acqRow.setPadding(0, UiTheme.dp(ctx, 6), 0, 0);
        Button loginBtn = UiTheme.primaryBtn(ctx, "账号登录", v -> showLoginDialog());
        Button capBtn = UiTheme.secondaryBtn(ctx, "导入抓包", v -> host.requestPickCaptureFile());
        Button checkBtn = UiTheme.tealBtn(ctx, "连通检测", v -> checkConfigAndConnectivity());
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, -2, 1);
        lp1.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, -2, 1);
        lp2.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        acqRow.addView(loginBtn, lp1);
        acqRow.addView(capBtn, lp2);
        acqRow.addView(checkBtn, new LinearLayout.LayoutParams(0, -2, 1));
        statusCard.addView(acqRow);
        root.addView(statusCard);

        // 2. Editable Config Form (masked token protection)
        LinearLayout formCard = UiTheme.card(ctx);
        formCard.addView(UiTheme.sectionHeader(
                ctx,
                "配置编辑 (支持脱敏保护)",
                "留空敏感框会原样保留现有 token；保存前自动创建 JSON 备份",
                "config",
                UiTheme.PRIMARY_SOFT, UiTheme.PRIMARY_DEEP
        ));

        schoolHostInput = addFormField(ctx, formCard, "school_host (学校业务域名)", cfg.schoolHost, InputType.TYPE_CLASS_TEXT);
        schoolIdInput = addFormField(ctx, formCard, "school_id", cfg.schoolId, InputType.TYPE_CLASS_TEXT);
        editionInput = addFormField(ctx, formCard, "app_edition (支持 code=911 自动适配)", cfg.appEdition, InputType.TYPE_CLASS_TEXT);
        deviceNameInput = addFormField(ctx, formCard, "device_name", cfg.deviceName, InputType.TYPE_CLASS_TEXT);
        sysVersionInput = addFormField(ctx, formCard, "sys_version (Android 大版本号)", cfg.sysVersion, InputType.TYPE_CLASS_TEXT);
        splitCountInput = addFormField(ctx, formCard, "split_count 兜底 (服务端无 passPointNum 时)", String.valueOf(cfg.splitCountFallback), InputType.TYPE_CLASS_NUMBER);
        stridesInput = addFormField(ctx, formCard, "strides 步幅兜底 (米)", String.valueOf(cfg.stridesFallback), InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        tokenOverrideInput = addFormField(
                ctx, formCard,
                "token 覆盖 (已脱敏保护，留空则保留原值)",
                "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
        );
        tokenOverrideInput.setHint(blank(cfg.token) ? "未配置 token，可在此输入或使用登录/抓包" : "•••••• 已隐藏；不输入则保留现有 token");

        LinearLayout formBtns = new LinearLayout(ctx);
        formBtns.setOrientation(LinearLayout.HORIZONTAL);
        formBtns.setPadding(0, UiTheme.dp(ctx, 10), 0, 0);
        Button saveBtn = UiTheme.primaryBtn(ctx, "保存配置", v -> saveFormFields());
        Button reloadBtn = UiTheme.neutralBtn(ctx, "重新读取", v -> {
            host.reloadAll();
            host.setTopStatus("已重新读取本地配置", false);
            host.refreshCurrentTab();
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, -2, 1.3f);
        slp.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        formBtns.addView(saveBtn, slp);
        formBtns.addView(reloadBtn, new LinearLayout.LayoutParams(0, -2, 0.7f));
        formCard.addView(formBtns);
        root.addView(formCard);

        // 3. Protocol & Security Switches Card
        LinearLayout policyCard = UiTheme.card(ctx);
        policyCard.addView(UiTheme.sectionHeader(ctx, "3.6.7 协议与安全策略", "默认对齐真机 RetrofitService 行为与防呆保护", "安全", UiTheme.TEAL_SOFT, UiTheme.TEAL_DEEP));
        policyCard.addView(UiTheme.switchRow(
                ctx,
                "每请求随机大写 UUID",
                "开启后每次请求生成新 UUID；关闭则回退固定 UUID (legacy_uuid)",
                !cfg.legacyUuid,
                checked -> {
                    cfg.legacyUuid = !checked;
                    host.saveConfig("每请求随机 UUID=" + checked);
                }
        ));
        policyCard.addView(UiTheme.switchRow(
                ctx,
                "每请求随机 SM4 + SM2 信封",
                "开启后每次请求随机 SM4 密钥并 SM2 封装；关闭则使用固定密钥",
                !cfg.fixedEnvelope,
                checked -> {
                    cfg.fixedEnvelope = !checked;
                    host.saveConfig("随机 SM4+SM2 信封=" + checked);
                }
        ));
        policyCard.addView(UiTheme.switchRow(
                ctx,
                "启用本地照片人脸比对管线",
                "遇到 runFaceStatus=Y 时使用一次标注缓存的照片自动上传比对；关闭则纯拦截",
                cfg.faceCompareEnabled,
                checked -> {
                    cfg.faceCompareEnabled = checked;
                    host.saveConfig("本地人脸比对管线=" + checked);
                }
        ));
        policyCard.addView(UiTheme.switchRow(
                ctx,
                "严格人脸任务拦截 (止损)",
                "未配置有效照片标注或学生状态 N1 时禁止开始，避免提交失败记录",
                cfg.strictFaceGate,
                checked -> {
                    cfg.strictFaceGate = checked;
                    host.saveConfig("严格人脸拦截=" + checked);
                }
        ));
        policyCard.addView(UiTheme.switchRow(
                ctx,
                "严格 isStandard 结束闸门",
                "结束前检查 run/isStandard；isCheat=Y 或非 Y 时不发送尾批与 finish",
                cfg.strictIsStandard,
                checked -> {
                    cfg.strictIsStandard = checked;
                    host.saveConfig("严格 isStandard 闸门=" + checked);
                }
        ));
        policyCard.addView(UiTheme.switchRow(
                ctx,
                "真实耗时单调推进",
                "真实跑步按计划时间隔等待推进（取消勾选则快速发送，仅建议调试）",
                cfg.realTimePacing,
                checked -> {
                    cfg.realTimePacing = checked;
                    host.saveConfig("真实耗时推进=" + checked);
                }
        ));
        policyCard.addView(UiTheme.switchRow(
                ctx,
                "默认开启 Dry-Run 演练",
                "安全侧默认开启假传输演练，防止误触提交",
                cfg.dryRunDefault,
                checked -> {
                    cfg.dryRunDefault = checked;
                    host.saveConfig("默认 Dry-Run=" + checked);
                    host.refreshTopShell();
                }
        ));
        root.addView(policyCard);

        // 4. Maintenance & Open-source Notice Card
        LinearLayout maintCard = UiTheme.card(ctx);
        maintCard.addView(UiTheme.sectionHeader(ctx, "维护与开源声明", "日志路径: " + host.fileLog().file().getName(), "免费开源", UiTheme.PRIMARY_SOFT, UiTheme.PRIMARY_DEEP));
        Button noticeBtn = UiTheme.secondaryBtn(ctx, "查看开源免费声明", v -> showNoticeDialog());
        Button clearTasksBtn = UiTheme.neutralBtn(ctx, "仅清空本地任务库", v -> confirmClearTasksOnly());
        Button resetAllBtn = UiTheme.dangerBtn(ctx, "重置全部配置与数据", v -> confirmResetAll());

        LinearLayout.LayoutParams mlp1 = new LinearLayout.LayoutParams(-1, -2);
        mlp1.setMargins(0, 0, 0, UiTheme.dp(ctx, 6));
        maintCard.addView(noticeBtn, mlp1);
        maintCard.addView(clearTasksBtn, mlp1);
        maintCard.addView(resetAllBtn, new LinearLayout.LayoutParams(-1, -2));
        root.addView(maintCard);

        return root;
    }

    /**
     * 人脸核验需求的展示模型。
     *
     * <p>判断完全来自服务端下发，本地不做任何推断：
     * <ul>
     *   <li>{@code runFaceStatus}（任务级，来自 run/getHomeRunInfo 的 cralist[0]）
     *       —— 该任务是否要求跑步中抽检人脸；官方客户端只认 {@code "Y"}</li>
     *   <li>{@code runFaceStudentStatus}（学生级，来自 run/getRlStatus）
     *       —— 该账号的人脸注册状态</li>
     * </ul>
     */
    private static final class FaceGateInfo {
        boolean probed;
        boolean needsProbe;
        boolean faceTask;
        String headline = "-";
        String detail = "-";
        String bannerTitle = "";
        String bannerBody = "";
    }

    /** 汇总最近一次探测结果，生成「是否需要人脸」的展示文案。 */
    private FaceGateInfo resolveFaceGateInfo() {
        FaceGateInfo info = new FaceGateInfo();
        ProbeReport report = RunPlanStore.get().getProbeReport();
        if (report == null || report.homeRule == null) {
            info.probed = false;
            info.needsProbe = true;
            info.headline = "未知（尚未探测）";
            info.detail = "点击下方「连通检测」读取服务端任务规则";
            info.bannerTitle = "未探测人脸要求";
            info.bannerBody = "任务是否要求人脸由服务端 runFaceStatus 决定，"
                    + "本地无法推断。请先执行一次「连通检测」（只读，不会创建跑步记录）。";
            return info;
        }

        HomeTaskRule rule = report.homeRule;
        String taskFace = rule.runFaceStatus == null ? "" : rule.runFaceStatus.trim().toUpperCase(Locale.US);
        String stu = report.faceStudentStatus == null
                ? "" : report.faceStudentStatus.trim().toUpperCase(Locale.US);
        String gate = report.faceGateLevel == null ? "" : report.faceGateLevel;

        info.probed = true;
        info.faceTask = "Y".equals(taskFace);

        String taskText;
        if (taskFace.isEmpty()) {
            taskText = "runFaceStatus=null（无需人脸抽检）";
        } else if ("N".equals(taskFace)) {
            taskText = "runFaceStatus=N（无需人脸抽检）";
        } else if ("Y".equals(taskFace)) {
            taskText = "runFaceStatus=Y（需要人脸抽检）";
        } else {
            taskText = "runFaceStatus=" + taskFace + "（未知值）";
        }
        String stuText = stu.isEmpty() ? "未返回" : stu;
        info.detail = taskText + " · 账号人脸状态=" + stuText;

        if (info.faceTask) {
            info.headline = "需要人脸";
        } else if ("CLEAR".equals(gate)) {
            info.headline = "不需要人脸";
        } else {
            info.headline = "状态待确认";
        }

        // 只有真正会阻断/需要注意的组合才挂横幅
        if ("BLOCKED_STUDENT_STATUS".equals(gate)) {
            info.needsProbe = false;
            info.bannerTitle = "账号人脸状态受阻";
            info.bannerBody = "N1 表示审核中（官方客户端同样禁跑）；"
                    + "N / N0 表示需先在官方 App 完成人脸采集，本工具不提供自动采集。";
        } else if ("BLOCKED_FACE_REQUIRED".equals(gate)) {
            info.needsProbe = false;
            info.bannerTitle = "本任务需要人脸，但本地未就绪";
            info.bannerBody = "任务 runFaceStatus=Y，需先在「执行」页完成照片与 5 点标注，"
                    + "否则将在创建跑步记录前被拦截。";
        } else if ("FACE_PIPELINE_READY".equals(gate)) {
            info.needsProbe = false;
            info.bannerTitle = "人脸管线已就绪";
            info.bannerBody = "任务要求人脸抽检，已具备可用照片与标注；"
                    + "到达服务端下发的 randomList 窗口时会自动上传比对。";
        } else if ("WARN_UNKNOWN".equals(gate)) {
            info.needsProbe = false;
            info.bannerTitle = "人脸状态未知";
            info.bannerBody = "服务端返回了非预期的人脸状态值，严格模式下建议先核查再开跑。";
        }
        return info;
    }

    private EditText addFormField(Context ctx, LinearLayout card, String label, String value, int inputType) {
        TextView lab = UiTheme.label(ctx, label);
        lab.setPadding(0, UiTheme.dp(ctx, 6), 0, UiTheme.dp(ctx, 3));
        card.addView(lab);
        EditText et = UiTheme.styledInput(ctx, label, value, inputType);
        card.addView(et);
        return et;
    }

    private void saveFormFields() {
        AppConfig cfg = host.config();
        if (schoolHostInput != null) cfg.schoolHost = schoolHostInput.getText().toString().trim();
        if (schoolIdInput != null) cfg.schoolId = schoolIdInput.getText().toString().trim();
        if (editionInput != null) {
            String ed = editionInput.getText().toString().trim();
            if (!ed.isEmpty()) cfg.appEdition = ed;
        }
        if (deviceNameInput != null) cfg.deviceName = deviceNameInput.getText().toString().trim();
        if (sysVersionInput != null) cfg.sysVersion = sysVersionInput.getText().toString().trim();
        if (splitCountInput != null) {
            try {
                int sc = Integer.parseInt(splitCountInput.getText().toString().trim());
                cfg.splitCountFallback = Math.max(2, sc);
            } catch (Exception ignored) {
            }
        }
        if (stridesInput != null) {
            try {
                double st = Double.parseDouble(stridesInput.getText().toString().trim());
                if (st > 0.1 && st <= 3.0) cfg.stridesFallback = st;
            } catch (Exception ignored) {
            }
        }
        if (tokenOverrideInput != null) {
            String newTok = tokenOverrideInput.getText().toString().trim();
            if (!newTok.isEmpty()) cfg.token = newTok;
        }
        ConfigValidationResult val = ConfigValidator.validate(cfg);
        cfg.draft = !val.valid;
        host.saveConfig("保存配置表单 (valid=" + val.valid + ")");
        ApiClient.seedEdition(cfg.appEdition);
        host.refreshTopShell();
        host.setTopStatus(val.valid ? "配置已保存并校验通过" : "配置已保存（仍有缺失项）", !val.valid);
        host.refreshCurrentTab();
    }

    private void showLoginDialog() {
        Context ctx = host.activity();
        AppConfig cfg = host.config();

        LinearLayout form = new LinearLayout(ctx);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(UiTheme.dp(ctx, 18), UiTheme.dp(ctx, 8), UiTheme.dp(ctx, 18), UiTheme.dp(ctx, 4));

        EditText schoolName = UiTheme.styledInput(ctx, "学校全称（中文，如 安徽新华学院）", cfg.schoolName, InputType.TYPE_CLASS_TEXT);
        Button pickSchoolBtn = UiTheme.secondaryBtn(ctx, "🔍 在线查询并选择学校 (9011 目录)", v -> openSchoolPicker(schoolName, cfg));
        EditText username = UiTheme.styledInput(ctx, "学号 / 账号", cfg.username, InputType.TYPE_CLASS_TEXT);
        EditText password = UiTheme.styledInput(ctx, "密码", cfg.password, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(-1, -2);
        p1.setMargins(0, 0, 0, UiTheme.dp(ctx, 6));
        form.addView(schoolName, p1);
        form.addView(pickSchoolBtn, p1);
        form.addView(username, p1);
        form.addView(password);

        new AlertDialog.Builder(ctx)
                .setTitle("账号密码登录（刷新 Token）")
                .setMessage("输入或从在线目录选择学校后输入账号密码。注意：该操作可能使官方手机客户端登录态失效；建议优先支持抓包导入共存。")
                .setView(form)
                .setPositiveButton("登录", (dialog, which) -> {
                    String enteredSchool = schoolName.getText().toString().trim();
                    if (!enteredSchool.equals(cfg.schoolName)) {
                        cfg.schoolId = "";
                    }
                    cfg.schoolName = enteredSchool;
                    cfg.username = username.getText().toString().trim();
                    cfg.password = password.getText().toString();
                    cfg.platform = "android";
                    if (blank(cfg.appEdition)) cfg.appEdition = AppConfig.DEFAULT_APP_EDITION;
                    if (blank(cfg.schoolHost)) cfg.schoolHost = AppConfig.DEFAULT_SCHOOL_HOST;
                    if (blank(cfg.deviceId)) cfg.deviceId = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
                    if (blank(cfg.uuid)) cfg.uuid = UUID.randomUUID().toString().toUpperCase(Locale.US);
                    if (blank(cfg.deviceName)) cfg.deviceName = android.os.Build.MANUFACTURER + "(" + android.os.Build.MODEL + ")";
                    host.saveConfig("保存登录凭据准备登录");
                    performLogin();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void openSchoolPicker(EditText targetSchoolInput, AppConfig cfg) {
        Context ctx = host.activity();
        host.setTopStatus("正在查询学校目录 (:9011/api/app/lisshtcool)...", false);
        final AppConfig snapshot = cfg.copy();
        new Thread(() -> {
            try {
                List<SchoolEntry> entries = new SchoolDirectoryClient().fetchSchools(snapshot, false);
                host.activity().runOnUiThread(() -> {
                    host.setTopStatus("已拉取 " + entries.size() + " 所学校", false);
                    showSchoolSearchDialog(entries, targetSchoolInput, cfg);
                });
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                host.activity().runOnUiThread(() -> host.setTopStatus("查询学校目录失败：" + msg, true));
            }
        }).start();
    }

    private void showSchoolSearchDialog(List<SchoolEntry> all, EditText targetSchoolInput, AppConfig cfg) {
        Context ctx = host.activity();
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiTheme.dp(ctx, 14), UiTheme.dp(ctx, 8), UiTheme.dp(ctx, 14), UiTheme.dp(ctx, 4));

        EditText filter = UiTheme.styledInput(ctx, "输入学校关键字过滤...", "", InputType.TYPE_CLASS_TEXT);
        box.addView(filter);

        ListView lv = new ListView(ctx);
        List<SchoolEntry> visible = new ArrayList<>(all);
        List<String> labels = new ArrayList<>();
        for (SchoolEntry e : visible) labels.add(e.schoolName + " (ID:" + e.schoolId + ")\n" + e.schoolUrl);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(ctx, android.R.layout.simple_list_item_1, labels);
        lv.setAdapter(adapter);
        box.addView(lv, new LinearLayout.LayoutParams(-1, UiTheme.dp(ctx, 320)));

        AlertDialog dlg = new AlertDialog.Builder(ctx)
                .setTitle("选择学校 (" + all.size() + ")")
                .setView(box)
                .setNegativeButton("关闭", null)
                .create();

        filter.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String q = s == null ? "" : s.toString().trim().toLowerCase(Locale.US);
                visible.clear();
                labels.clear();
                for (SchoolEntry e : all) {
                    if (q.isEmpty() || e.schoolName.toLowerCase(Locale.US).contains(q) || e.schoolId.contains(q)) {
                        visible.add(e);
                        labels.add(e.schoolName + " (ID:" + e.schoolId + ")\n" + e.schoolUrl);
                    }
                }
                adapter.notifyDataSetChanged();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        lv.setOnItemClickListener((parent, view, position, id) -> {
            SchoolEntry picked = visible.get(position);
            targetSchoolInput.setText(picked.schoolName);
            cfg.schoolName = picked.schoolName;
            cfg.schoolId = picked.schoolId;
            cfg.schoolHost = LoginClient.normalizeSchoolHost(picked.schoolUrl);
            host.setTopStatus("已选定：" + picked.schoolName + " (ID=" + picked.schoolId + ")", false);
            dlg.dismiss();
        });

        dlg.show();
    }

    private void performLogin() {
        host.setTopStatus("正在登录，请稍候...", false);
        host.fileLog().append("开始账号登录: schoolName=" + host.config().schoolName);
        final AppConfig loginSnapshot = host.config().copy();
        new Thread(() -> {
            try {
                LoginResult res = new LoginClient().login(loginSnapshot);
                host.activity().runOnUiThread(() -> {
                    AppConfig cfg = host.config();
                    cfg.token = res.token;
                    cfg.deviceId = res.deviceId;
                    cfg.deviceName = res.deviceName;
                    cfg.uuid = res.uuid;
                    cfg.sysVersion = res.sysEdition;
                    cfg.schoolId = res.schoolId;
                    cfg.schoolName = res.schoolName;
                    cfg.schoolHost = res.schoolHost;
                    cfg.platform = "android";
                    cfg.draft = !ConfigValidator.validate(cfg).valid;
                    host.saveConfig("账号登录成功并刷新 Token");
                    host.setTopStatus("登录成功，Token 已刷新", false);
                    host.refreshTopShell();
                    host.refreshCurrentTab();
                });
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                host.activity().runOnUiThread(() -> {
                    host.fileLog().append("登录失败: " + msg);
                    host.setTopStatus("登录失败：" + msg, true);
                    host.refreshCurrentTab();
                });
            }
        }).start();
    }

    private void checkConfigAndConnectivity() {
        AppConfig cfg = host.config();
        ConfigValidationResult val = ConfigValidator.validate(cfg);
        if (!val.valid) {
            host.setTopStatus(val.summary().replace('\n', ' '), true);
            return;
        }
        cfg.draft = false;
        host.saveConfig("基础配置校验通过");
        host.setTopStatus("本地字段通过，正在验证 /run/getHomeRunInfo 连通性...", false);

        final AppConfig snapshot = cfg.copy();
        new Thread(() -> {
            try {
                String homeJson = new ApiClient(snapshot).postJsonChecked("run/getHomeRunInfo", "", false, snapshot.fixedEnvelope).toString();
                HomeTaskRule rule = ProbeEvaluator.parseHomeTaskRule(homeJson);

                // 学生级人脸状态：run/getRlStatus（只读）。失败不阻断，按未知处理。
                String stuStatus = "";
                if (rule != null && rule.raRunArea != null && !rule.raRunArea.isEmpty()) {
                    try {
                        String rlJson = new ApiClient(snapshot)
                                .postJsonChecked("run/getRlStatus", "{\"raRunArea\":\"" + rule.raRunArea + "\"}", false, snapshot.fixedEnvelope)
                                .toString();
                        stuStatus = ProbeEvaluator.parseFaceStudentStatus(rlJson);
                    } catch (Exception ignored) {
                        // 保留空值，ProbeEvaluator 会按「未查询」处理
                    }
                }

                // 人脸比对管线是否就绪（照片 + 5 点标注均已通过预检）
                boolean facePipelineReady = false;
                if (host.faceProfileStore() != null) {
                    try {
                        host.faceProfileStore().prepareAndValidate();
                        facePipelineReady = true;
                    } catch (Exception ignored) {
                        facePipelineReady = false;
                    }
                }

                ProbeReport report = ProbeEvaluator.evaluateProbe(
                        rule, stuStatus, null, "", facePipelineReady);
                RunPlanStore.get().setProbeReport(report, false);

                String learned = ApiClient.learnedEdition();
                final String stuFinal = stuStatus;
                host.activity().runOnUiThread(() -> {
                    if (learned != null && !learned.isEmpty() && !learned.equals(host.config().appEdition)) {
                        host.config().appEdition = learned;
                        host.configStore().saveLearnedEdition(learned);
                    }
                    host.refreshTopShell();
                    String detail = rule == null
                            ? "接口返回 code=200（无 cralist）"
                            : "连通正常：" + rule.raName
                              + " | 人脸=" + (rule.runFaceStatus == null || rule.runFaceStatus.isEmpty()
                                      ? "null(无需)" : rule.runFaceStatus)
                              + " | 账号人脸=" + (stuFinal.isEmpty() ? "未返回" : stuFinal);
                    host.setTopStatus(detail, false);
                    host.fileLog().append("连通检测成功: " + detail);
                    host.refreshCurrentTab();
                });
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                host.activity().runOnUiThread(() -> {
                    host.setTopStatus("连通检测失败：" + msg, true);
                    host.fileLog().append("连通检测失败: " + msg);
                });
            }
        }).start();
    }

    private void showNoticeDialog() {
        NoticeInfo notice = new NoticeClient().fetch();
        new AlertDialog.Builder(host.activity())
                .setTitle(notice.title)
                .setMessage(notice.content)
                .setPositiveButton("确定", null)
                .show();
    }

    private void confirmClearTasksOnly() {
        new AlertDialog.Builder(host.activity())
                .setTitle("清空本地任务库")
                .setMessage("仅清除已导入/提取的历史跑步 JSON，保留当前账号配置与 Token。")
                .setPositiveButton("清空", (d, w) -> {
                    host.taskRepository().clearExtracted();
                    RunPlanStore.get().clearPlan("任务库已清空");
                    host.reloadAll();
                    host.setTopStatus("本地任务库已清空", false);
                    host.refreshTopShell();
                    host.refreshCurrentTab();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmResetAll() {
        new AlertDialog.Builder(host.activity())
                .setTitle("重置全部配置与数据")
                .setMessage("将清除所有配置、登录凭据、Token、配置备份、文件日志以及历史跑步数据。")
                .setPositiveButton("重置", (d, w) -> {
                    if (RunSessionController.get().isRunning()) {
                        RunSessionController.get().requestStop();
                    }
                    host.configStore().clearAll();
                    host.faceProfileStore().clear();
                    host.taskRepository().clearExtracted();
                    host.fileLog().clear();
                    RunPlanStore.get().clearPlan("");
                    host.reloadAll();
                    host.fileLog().append("已重置全部配置与数据");
                    host.setTopStatus("全部配置与数据已重置", false);
                    host.refreshTopShell();
                    host.refreshCurrentTab();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static int computeHealthPercent(AppConfig cfg) {
        int score = 0;
        if (!blank(cfg.schoolHost)) score += 15;
        if (!blank(cfg.appEdition)) score += 10;
        if (!blank(cfg.platform)) score += 10;
        if (!blank(cfg.deviceName)) score += 15;
        if (!blank(cfg.deviceId) && cfg.deviceId.trim().length() >= 12) score += 15;
        if (!blank(cfg.uuid) && cfg.uuid.trim().length() >= 8) score += 15;
        if (!blank(cfg.token) && cfg.token.trim().length() >= 10) score += 20;
        return score;
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
