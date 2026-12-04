package com.runlog.ui;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.runlog.core.crypto.YunCrypto;
import com.runlog.core.face.BindApply;
import com.runlog.core.face.DetectionBundle;
import com.runlog.core.face.FaceBox;
import com.runlog.core.face.FaceBundleCodec;
import com.runlog.core.face.FaceDetection;
import com.runlog.core.face.FacePoint;
import com.runlog.core.face.GateResult;
import com.runlog.face.FaceImageProcessor;
import com.runlog.face.FaceProfileStore;
import com.runlog.ui.view.FaceAnnotatorView;

import java.io.File;
import java.io.FileInputStream;
import java.util.List;
import java.util.Locale;

/**
 * Interactive 5-point visual annotator modal dialog with live K() quality gate
 * feedback, mirror toggle, upstream JSON clipboard export/import, and persistent save.
 */
public final class FaceAnnotatorDialog {
    private static final String[] STEP_NAMES = {
            "1/5 请轻点【画面左眼】（点一下即可，无需画圈）",
            "2/5 请轻点【画面右眼】",
            "3/5 请轻点【鼻尖】",
            "4/5 请轻点【画面左嘴角】",
            "5/5 请轻点【画面右嘴角】"
    };

    private FaceAnnotatorDialog() {
    }

    public static void show(TabHostCallbacks host) {
        Context ctx = host.activity();
        FaceProfileStore store = host.faceProfileStore();
        if (store == null || !store.hasPhoto()) {
            host.setTopStatus("请先选择一张人像照片", true);
            return;
        }

        final File photoFile = store.getPhotoFile();
        final int[] dims;
        try {
            dims = FaceImageProcessor.readOrientedDimensions(photoFile);
        } catch (Exception e) {
            host.setTopStatus("照片尺寸解析失败：" + e.getMessage(), true);
            return;
        }

        final DetectionBundle existing = store.loadBundleOrNull();
        final boolean[] mirroredState = {
                existing != null && existing.bindApply != null
                        ? existing.bindApply.mirrored
                        : store.isMirrored()
        };

        final Bitmap[] activeBitmap = new Bitmap[1];
        try {
            activeBitmap[0] = FaceImageProcessor.decodeDisplayBitmap(photoFile, mirroredState[0], 1440);
        } catch (Exception e) {
            host.setTopStatus("加载照片预览失败：" + e.getMessage(), true);
            return;
        }

        ScrollView scroll = new ScrollView(ctx);
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(UiTheme.dp(ctx, 14), UiTheme.dp(ctx, 10), UiTheme.dp(ctx, 14), UiTheme.dp(ctx, 8));
        scroll.addView(container);

        final TextView stepBanner = UiTheme.badge(ctx, STEP_NAMES[0], UiTheme.PRIMARY_SOFT, UiTheme.PRIMARY_DEEP);
        LinearLayout.LayoutParams stepLp = new LinearLayout.LayoutParams(-1, -2);
        stepLp.setMargins(0, 0, 0, UiTheme.dp(ctx, 8));
        container.addView(stepBanner, stepLp);

        final FaceAnnotatorView canvas = new FaceAnnotatorView(ctx);
        LinearLayout.LayoutParams canvasLp = new LinearLayout.LayoutParams(-1, UiTheme.dp(ctx, 340));
        canvasLp.setMargins(0, 0, 0, UiTheme.dp(ctx, 8));
        container.addView(canvas, canvasLp);

        final TextView gateBanner = UiTheme.badge(ctx, "请按上方提示完成 5 点标注", 0xFFF1F5F9, UiTheme.INK_MUTED);
        LinearLayout.LayoutParams gateLp = new LinearLayout.LayoutParams(-1, -2);
        gateLp.setMargins(0, 0, 0, UiTheme.dp(ctx, 6));
        container.addView(gateBanner, gateLp);

        GridLayout metricGrid = UiTheme.statGrid(ctx, 4);
        LinearLayout cWidth = UiTheme.statCell(ctx, "框宽(40~65%)", "-");
        LinearLayout cYaw = UiTheme.statCell(ctx, "偏航(≤0.15)", "-");
        LinearLayout cPitch = UiTheme.statCell(ctx, "俯仰(.3~.8)", "-");
        LinearLayout cRoll = UiTheme.statCell(ctx, "翻滚(≤15°)", "-");
        final TextView tvWidth = (TextView) cWidth.getChildAt(1);
        final TextView tvYaw = (TextView) cYaw.getChildAt(1);
        final TextView tvPitch = (TextView) cPitch.getChildAt(1);
        final TextView tvRoll = (TextView) cRoll.getChildAt(1);
        metricGrid.addView(cWidth);
        metricGrid.addView(cYaw);
        metricGrid.addView(cPitch);
        metricGrid.addView(cRoll);
        container.addView(metricGrid);

        // Mirror switch row
        LinearLayout mirrorRow = new LinearLayout(ctx);
        mirrorRow.setOrientation(LinearLayout.HORIZONTAL);
        mirrorRow.setPadding(0, UiTheme.dp(ctx, 4), 0, UiTheme.dp(ctx, 4));
        TextView mirrorLabel = UiTheme.strongText(ctx, "水平镜像翻转 (同步 bind_apply.mirrored)");
        mirrorLabel.setTextSize(12);
        mirrorRow.addView(mirrorLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch mirrorSwitch = new Switch(ctx);
        mirrorSwitch.setChecked(mirroredState[0]);
        mirrorRow.addView(mirrorSwitch);
        container.addView(mirrorRow);

        // Toolbar Row 1
        LinearLayout bar1 = new LinearLayout(ctx);
        bar1.setOrientation(LinearLayout.HORIZONTAL);
        bar1.setPadding(0, UiTheme.dp(ctx, 4), 0, UiTheme.dp(ctx, 4));
        Button undoBtn = UiTheme.neutralBtn(ctx, "撤销一点", v -> canvas.undoLastPoint());
        Button reboxBtn = UiTheme.secondaryBtn(ctx, "重算人脸框", v -> canvas.recomputeAutoBox());
        Button resetBtn = UiTheme.neutralBtn(ctx, "清空重标", v -> canvas.resetAll());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -2, 1);
        blp.setMargins(0, 0, UiTheme.dp(ctx, 6), 0);
        bar1.addView(undoBtn, blp);
        bar1.addView(reboxBtn, blp);
        bar1.addView(resetBtn, new LinearLayout.LayoutParams(0, -2, 1));
        container.addView(bar1);

        // Toolbar Row 2
        LinearLayout bar2 = new LinearLayout(ctx);
        bar2.setOrientation(LinearLayout.HORIZONTAL);
        bar2.setPadding(0, UiTheme.dp(ctx, 2), 0, UiTheme.dp(ctx, 2));
        Button importBtn = UiTheme.secondaryBtn(ctx, "导入上游 JSON", null);
        Button copyBtn = UiTheme.neutralBtn(ctx, "复制上游 JSON", null);
        bar2.addView(importBtn, blp);
        bar2.addView(copyBtn, new LinearLayout.LayoutParams(0, -2, 1));
        container.addView(bar2);

        canvas.setOnAnnotationChangedListener((box, pts, gate) -> {
            int n = pts.size();
            if (n < 5) {
                stepBanner.setText(STEP_NAMES[n]);
                stepBanner.setBackground(UiTheme.rounded(ctx, UiTheme.PRIMARY_SOFT, 0, 0, 8));
                stepBanner.setTextColor(UiTheme.PRIMARY_DEEP);
            } else {
                stepBanner.setText("5 点已就绪 · 可直接拖动圆点或框的四角/框内微调");
                stepBanner.setBackground(UiTheme.rounded(ctx, UiTheme.TEAL_SOFT, 0, 0, 8));
                stepBanner.setTextColor(UiTheme.TEAL_DEEP);
            }

            if (gate == null) {
                gateBanner.setText("还需点选 " + (5 - n) + " 个关键点后自动运行官方 K() 取景质量门");
                gateBanner.setBackground(UiTheme.rounded(ctx, 0xFFF1F5F9, 0, 0, 8));
                gateBanner.setTextColor(UiTheme.INK_MUTED);
                tvWidth.setText("-");
                tvYaw.setText("-");
                tvPitch.setText("-");
                tvRoll.setText("-");
            } else {
                if (gate.ok) {
                    gateBanner.setText("✓ 通过 K() 取景质量门（准备就绪）");
                    gateBanner.setBackground(UiTheme.rounded(ctx, UiTheme.TEAL_SOFT, 0, 0, 8));
                    gateBanner.setTextColor(UiTheme.TEAL_DEEP);
                } else {
                    gateBanner.setText("✕ " + gate.reason);
                    gateBanner.setBackground(UiTheme.rounded(ctx, UiTheme.DANGER_SOFT, 0, 0, 8));
                    gateBanner.setTextColor(UiTheme.DANGER_DEEP);
                }
                tvWidth.setText(Double.isFinite(gate.widthRatio)
                        ? String.format(Locale.US, "%.1f%%", gate.widthRatio * 100.0) : "-");
                tvYaw.setText(Double.isFinite(gate.yaw)
                        ? String.format(Locale.US, "%.2f", gate.yaw) : "NaN");
                tvPitch.setText(Double.isFinite(gate.pitch)
                        ? String.format(Locale.US, "%.2f", gate.pitch) : "NaN");
                tvRoll.setText(Double.isFinite(gate.rollDeg)
                        ? String.format(Locale.US, "%.1f°", gate.rollDeg) : "-");
            }
        });

        canvas.setImage(activeBitmap[0], dims[0], dims[1]);
        if (existing != null && existing.staticDetection != null) {
            canvas.setAnnotation(existing.staticDetection.box, existing.staticDetection.points);
        }

        mirrorSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (checked == mirroredState[0]) return;
            try {
                Bitmap flippedBmp = FaceImageProcessor.decodeDisplayBitmap(photoFile, checked, 1440);
                Bitmap old = activeBitmap[0];
                activeBitmap[0] = flippedBmp;
                mirroredState[0] = checked;
                canvas.applyMirrorFlip(flippedBmp);
                if (old != null && !old.isRecycled()) old.recycle();
            } catch (Exception e) {
                host.setTopStatus("镜像预览切换失败：" + e.getMessage(), true);
                btn.setChecked(mirroredState[0]);
            }
        });

        AlertDialog dlg = new AlertDialog.Builder(ctx)
                .setTitle("人脸关键点标注 · " + store.getDisplayName())
                .setView(scroll)
                .setPositiveButton("保存并校验复用", null)
                .setNegativeButton("关闭", null)
                .create();

        importBtn.setOnClickListener(v -> {
            dlg.dismiss();
            host.requestImportFaceDetectionJson();
        });

        copyBtn.setOnClickListener(v -> {
            List<FacePoint> pts = canvas.getCurrentPoints();
            FaceBox box = canvas.getCurrentBox();
            if (pts.size() != 5 || box == null) {
                gateBanner.setText("✕ 请先完成 5 点标注后再复制 JSON");
                gateBanner.setBackground(UiTheme.rounded(ctx, UiTheme.AMBER_SOFT, 0, 0, 8));
                gateBanner.setTextColor(UiTheme.AMBER_DEEP);
                return;
            }
            try {
                byte[] raw = readFileBytes(photoFile);
                String sha = YunCrypto.sha256Hex(raw);
                DetectionBundle bundle = new DetectionBundle(
                        new FaceDetection(box, pts, 1.0, "image", null, null),
                        sha,
                        store.getDisplayName(),
                        new BindApply(true, mirroredState[0])
                );
                String json = FaceBundleCodec.toJson(bundle);
                ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("RunLog Face Detection", json));
                    gateBanner.setText("✓ 已复制上游兼容 Detection JSON（含 source_sha256）");
                    gateBanner.setBackground(UiTheme.rounded(ctx, UiTheme.PRIMARY_SOFT, 0, 0, 8));
                    gateBanner.setTextColor(UiTheme.PRIMARY_DEEP);
                }
            } catch (Exception e) {
                gateBanner.setText("✕ 导出 JSON 失败：" + e.getMessage());
            }
        });

        dlg.setOnShowListener(dialogInterface -> {
            Button posBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
            posBtn.setOnClickListener(v -> {
                List<FacePoint> pts = canvas.getCurrentPoints();
                FaceBox box = canvas.getCurrentBox();
                if (pts.size() != 5 || box == null) {
                    gateBanner.setText("✕ 请先完成 5 个关键点标定");
                    gateBanner.setBackground(UiTheme.rounded(ctx, UiTheme.DANGER_SOFT, 0, 0, 8));
                    gateBanner.setTextColor(UiTheme.DANGER_DEEP);
                    return;
                }
                GateResult gate = canvas.getLatestGate();
                if (gate != null && !gate.ok) {
                    gateBanner.setText("✕ 取景质量门未通过：" + gate.reason + "（请微调框或关键点）");
                    gateBanner.setBackground(UiTheme.rounded(ctx, UiTheme.DANGER_SOFT, 0, 0, 8));
                    gateBanner.setTextColor(UiTheme.DANGER_DEEP);
                    return;
                }
                posBtn.setEnabled(false);
                posBtn.setText("压缩校验中...");
                new Thread(() -> {
                    try {
                        FaceProfileStore.PreparedFaceAsset asset =
                                store.saveManualAnnotation(box, pts, mirroredState[0]);
                        host.fileLog().append(String.format(
                                Locale.US,
                                "人脸标注已保存并校验复用: %s, 压缩=%.1fKB, 像素=%dx%d",
                                asset.displayName, asset.jpegBytes.length / 1024.0, asset.finalWidth, asset.finalHeight
                        ));
                        host.activity().runOnUiThread(() -> {
                            host.setTopStatus(String.format(
                                    Locale.US,
                                    "人脸已保存复用（%dx%d，%.1f KB，框宽 %.1f%%）",
                                    asset.finalWidth, asset.finalHeight,
                                    asset.jpegBytes.length / 1024.0,
                                    asset.gateResult.widthRatio * 100.0
                            ), false);
                            dlg.dismiss();
                            host.refreshCurrentTab();
                        });
                    } catch (Exception e) {
                        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        host.activity().runOnUiThread(() -> {
                            posBtn.setEnabled(true);
                            posBtn.setText("保存并校验复用");
                            gateBanner.setText("✕ 保存失败：" + msg);
                            gateBanner.setBackground(UiTheme.rounded(ctx, UiTheme.DANGER_SOFT, 0, 0, 8));
                            gateBanner.setTextColor(UiTheme.DANGER_DEEP);
                        });
                    }
                }).start();
            });
        });

        dlg.setOnDismissListener(d -> {
            canvas.setBitmapOnly(null);
            if (activeBitmap[0] != null && !activeBitmap[0].isRecycled()) {
                activeBitmap[0].recycle();
                activeBitmap[0] = null;
            }
        });

        dlg.show();
    }

    private static byte[] readFileBytes(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0;
            while (off < buf.length) {
                int r = in.read(buf, off, buf.length - off);
                if (r < 0) break;
                off += r;
            }
            return buf;
        }
    }
}
