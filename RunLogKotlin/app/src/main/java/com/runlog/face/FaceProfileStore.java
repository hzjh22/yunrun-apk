package com.runlog.face;

import android.content.Context;

import com.runlog.core.crypto.YunCrypto;
import com.runlog.core.face.BindApply;
import com.runlog.core.face.DetectionBundle;
import com.runlog.core.face.FaceBox;
import com.runlog.core.face.FaceBundleCodec;
import com.runlog.core.face.FaceDetection;
import com.runlog.core.face.FacePoint;
import com.runlog.core.face.FaceQualityGate;
import com.runlog.core.face.GateResult;
import com.runlog.core.protocol.YunFaceInputException;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Persistent local storage under app-private filesDir/face for one-time annotated photo reuse.
 */
public class FaceProfileStore {

    public static final class PreparedFaceAsset {
        public final byte[] jpegBytes;
        public final String base64NoWrap;
        public final String sha256;
        public final String displayName;
        public final boolean mirrored;
        public final int orientedWidth;
        public final int orientedHeight;
        public final int finalWidth;
        public final int finalHeight;
        public final GateResult gateResult;
        public final List<String> steps;

        public PreparedFaceAsset(
                byte[] jpegBytes,
                String base64NoWrap,
                String sha256,
                String displayName,
                boolean mirrored,
                int orientedWidth,
                int orientedHeight,
                int finalWidth,
                int finalHeight,
                GateResult gateResult,
                List<String> steps
        ) {
            this.jpegBytes = jpegBytes;
            this.base64NoWrap = base64NoWrap;
            this.sha256 = sha256;
            this.displayName = displayName;
            this.mirrored = mirrored;
            this.orientedWidth = orientedWidth;
            this.orientedHeight = orientedHeight;
            this.finalWidth = finalWidth;
            this.finalHeight = finalHeight;
            this.gateResult = gateResult;
            this.steps = steps == null ? Collections.emptyList() : steps;
        }
    }

    public static final class FaceStatusSummary {
        public final String state; // EMPTY | NEEDS_ANNOTATION | INVALID | READY
        public final boolean ready;
        public final String displayName;
        public final String sha256Short;
        public final boolean mirrored;
        public final int compressedBytes;
        public final String dimensionsText;
        public final String gateSummary;
        public final String errorMessage;

        public FaceStatusSummary(
                String state,
                boolean ready,
                String displayName,
                String sha256Short,
                boolean mirrored,
                int compressedBytes,
                String dimensionsText,
                String gateSummary,
                String errorMessage
        ) {
            this.state = state;
            this.ready = ready;
            this.displayName = displayName;
            this.sha256Short = sha256Short;
            this.mirrored = mirrored;
            this.compressedBytes = compressedBytes;
            this.dimensionsText = dimensionsText;
            this.gateSummary = gateSummary;
            this.errorMessage = errorMessage;
        }
    }

    private final File faceDir;
    private final File photoFile;
    private final File detectionFile;
    private final File metaFile;

    public FaceProfileStore(Context context) {
        this.faceDir = new File(context.getFilesDir(), "face");
        if (!faceDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            faceDir.mkdirs();
        }
        this.photoFile = new File(faceDir, "face_photo.bin");
        this.detectionFile = new File(faceDir, "face_detection.json");
        this.metaFile = new File(faceDir, "face_meta.json");
    }

    public File getPhotoFile() {
        return photoFile;
    }

    public boolean hasPhoto() {
        return photoFile.isFile() && photoFile.length() > 0L;
    }

    public synchronized String getDisplayName() {
        JSONObject meta = readMetaJson();
        String name = meta.optString("displayName", "");
        return name.isEmpty() ? "face_photo.jpg" : name;
    }

    public synchronized boolean isMirrored() {
        return readMetaJson().optBoolean("mirrored", false);
    }

    public synchronized void savePhotoRaw(byte[] rawBytes, String displayName) throws Exception {
        FaceImageProcessor.readOrientedDimensionsFromBytes(rawBytes);
        String newSha = YunCrypto.sha256Hex(rawBytes);
        String cleanName = (displayName == null || displayName.trim().isEmpty()) ? "face_photo.jpg" : displayName.trim();

        writeBytes(photoFile, rawBytes);

        // If annotation already existed for the exact same file hash, keep it; otherwise reset stale annotation.
        DetectionBundle existing = loadBundleOrNull();
        if (existing != null && existing.sourceSha256 != null && !existing.sourceSha256.equalsIgnoreCase(newSha)) {
            if (detectionFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                detectionFile.delete();
            }
        }
        boolean keepMirror = existing != null && existing.sourceSha256 != null
                && existing.sourceSha256.equalsIgnoreCase(newSha) && isMirrored();
        writeMeta(cleanName, keepMirror, 0, "");
    }

    public synchronized PreparedFaceAsset saveManualAnnotation(
            FaceBox box,
            List<FacePoint> points,
            boolean mirrored
    ) throws Exception {
        if (!hasPhoto()) {
            throw new YunFaceInputException("请先从相册选择一张人像照片");
        }
        byte[] rawBytes = readBytes(photoFile);
        String sha = YunCrypto.sha256Hex(rawBytes);
        String name = getDisplayName();
        int[] dims = FaceImageProcessor.readOrientedDimensions(photoFile);

        FaceDetection det = new FaceDetection(box, points, 1.0, "image", null, null);
        GateResult gate = FaceQualityGate.evaluate(det, dims[0], dims[1]);
        if (!gate.ok) {
            throw new YunFaceInputException("取景质量门未通过: " + gate.reason);
        }

        FaceImageProcessor.CompressedFace compressed = FaceImageProcessor.compressForCompare(photoFile, mirrored);
        DetectionBundle bundle = new DetectionBundle(det, sha, name, new BindApply(true, mirrored));
        writeBytes(detectionFile, FaceBundleCodec.toJson(bundle).getBytes(StandardCharsets.UTF_8));
        String dimText = compressed.orientedWidth + "x" + compressed.orientedHeight
                + " -> " + compressed.finalWidth + "x" + compressed.finalHeight;
        writeMeta(name, mirrored, compressed.jpegBytes.length, dimText);

        return new PreparedFaceAsset(
                compressed.jpegBytes,
                compressed.base64NoWrap,
                sha,
                name,
                mirrored,
                compressed.orientedWidth,
                compressed.orientedHeight,
                compressed.finalWidth,
                compressed.finalHeight,
                gate,
                compressed.steps
        );
    }

    public synchronized PreparedFaceAsset importDetectionJson(
            String jsonText,
            boolean allowSyncMirrorFromBundle
    ) throws Exception {
        if (!hasPhoto()) {
            throw new YunFaceInputException("请先选择照片，再导入对应标注 JSON");
        }
        DetectionBundle parsed = FaceBundleCodec.parseBundle(jsonText);
        boolean mirrorToUse = (allowSyncMirrorFromBundle && parsed.bindApply != null)
                ? parsed.bindApply.mirrored
                : isMirrored();

        byte[] rawBytes = readBytes(photoFile);
        FaceBundleCodec.verifyPhotoBinding(parsed, rawBytes, mirrorToUse);
        int[] dims = FaceImageProcessor.readOrientedDimensions(photoFile);
        GateResult gate = FaceQualityGate.evaluate(parsed.staticDetection, dims[0], dims[1]);
        if (!gate.ok) {
            throw new YunFaceInputException("取景质量门未通过: " + gate.reason);
        }

        FaceImageProcessor.CompressedFace compressed = FaceImageProcessor.compressForCompare(photoFile, mirrorToUse);
        String name = getDisplayName();
        String sha = YunCrypto.sha256Hex(rawBytes);
        writeBytes(detectionFile, FaceBundleCodec.toJson(parsed).getBytes(StandardCharsets.UTF_8));
        String dimText = compressed.orientedWidth + "x" + compressed.orientedHeight
                + " -> " + compressed.finalWidth + "x" + compressed.finalHeight;
        writeMeta(name, mirrorToUse, compressed.jpegBytes.length, dimText);

        return new PreparedFaceAsset(
                compressed.jpegBytes,
                compressed.base64NoWrap,
                sha,
                name,
                mirrorToUse,
                compressed.orientedWidth,
                compressed.orientedHeight,
                compressed.finalWidth,
                compressed.finalHeight,
                gate,
                compressed.steps
        );
    }

    public synchronized DetectionBundle loadBundleOrNull() {
        if (!detectionFile.isFile()) return null;
        try {
            String text = new String(readBytes(detectionFile), StandardCharsets.UTF_8);
            return FaceBundleCodec.parseBundle(text);
        } catch (Exception ignored) {
            return null;
        }
    }

    public synchronized String exportDetectionJson() {
        if (!detectionFile.isFile()) return "";
        try {
            return new String(readBytes(detectionFile), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        }
    }

    public synchronized PreparedFaceAsset prepareAndValidate() throws Exception {
        if (!hasPhoto()) {
            throw new YunFaceInputException("尚未选择人脸照片");
        }
        if (!detectionFile.isFile()) {
            throw new YunFaceInputException("已选择照片但尚未完成 5 点/人脸框标注");
        }
        byte[] rawBytes = readBytes(photoFile);
        String jsonText = new String(readBytes(detectionFile), StandardCharsets.UTF_8);
        DetectionBundle bundle = FaceBundleCodec.parseBundle(jsonText);
        boolean mirrored = isMirrored();
        FaceBundleCodec.verifyPhotoBinding(bundle, rawBytes, mirrored);

        int[] dims = FaceImageProcessor.readOrientedDimensions(photoFile);
        GateResult gate = FaceQualityGate.evaluate(bundle.staticDetection, dims[0], dims[1]);
        if (!gate.ok) {
            throw new YunFaceInputException("取景质量门未通过: " + gate.reason);
        }
        FaceImageProcessor.CompressedFace compressed = FaceImageProcessor.compressForCompare(photoFile, mirrored);
        String sha = YunCrypto.sha256Hex(rawBytes);
        String name = getDisplayName();
        String dimText = compressed.orientedWidth + "x" + compressed.orientedHeight
                + " -> " + compressed.finalWidth + "x" + compressed.finalHeight;
        writeMeta(name, mirrored, compressed.jpegBytes.length, dimText);

        return new PreparedFaceAsset(
                compressed.jpegBytes,
                compressed.base64NoWrap,
                sha,
                name,
                mirrored,
                compressed.orientedWidth,
                compressed.orientedHeight,
                compressed.finalWidth,
                compressed.finalHeight,
                gate,
                compressed.steps
        );
    }

    public synchronized FaceStatusSummary inspectStatus() {
        if (!hasPhoto()) {
            return new FaceStatusSummary("EMPTY", false, "", "", false, 0, "", "", "尚未选择照片");
        }
        String name = getDisplayName();
        JSONObject meta = readMetaJson();
        boolean mirrored = meta.optBoolean("mirrored", false);
        byte[] rawBytes;
        String sha;
        int[] dims;
        try {
            rawBytes = readBytes(photoFile);
            sha = YunCrypto.sha256Hex(rawBytes);
            dims = FaceImageProcessor.readOrientedDimensions(photoFile);
        } catch (Exception e) {
            return new FaceStatusSummary("INVALID", false, name, "", mirrored, 0, "", "",
                    "照片读取失败: " + e.getMessage());
        }
        String shaShort = sha.length() > 12 ? sha.substring(0, 12) : sha;

        if (!detectionFile.isFile()) {
            return new FaceStatusSummary(
                    "NEEDS_ANNOTATION", false, name, shaShort, mirrored, 0,
                    dims[0] + "x" + dims[1], "未标注",
                    "请点击「修改标注」在照片上点出 5 个关键点"
            );
        }
        try {
            DetectionBundle bundle = FaceBundleCodec.parseBundle(new String(readBytes(detectionFile), StandardCharsets.UTF_8));
            FaceBundleCodec.verifyPhotoBinding(bundle, rawBytes, mirrored);
            GateResult gate = FaceQualityGate.evaluate(bundle.staticDetection, dims[0], dims[1]);
            if (!gate.ok) {
                return new FaceStatusSummary(
                        "INVALID", false, name, shaShort, mirrored, 0,
                        dims[0] + "x" + dims[1], gate.reason, gate.reason
                );
            }
            int cachedBytes = meta.optInt("compressedBytes", 0);
            String dimText = meta.optString("dimensionsText", "");
            if (cachedBytes <= 0 || dimText.isEmpty()) {
                FaceImageProcessor.CompressedFace compressed = FaceImageProcessor.compressForCompare(photoFile, mirrored);
                cachedBytes = compressed.jpegBytes.length;
                dimText = compressed.orientedWidth + "x" + compressed.orientedHeight
                        + " -> " + compressed.finalWidth + "x" + compressed.finalHeight;
                writeMeta(name, mirrored, cachedBytes, dimText);
            }
            String gateDesc = String.format(
                    Locale.US,
                    "通过 K() | 框宽 %.1f%% | yaw %.2f | pitch %.2f | roll %.1f°",
                    gate.widthRatio * 100.0, gate.yaw, gate.pitch, gate.rollDeg
            );
            return new FaceStatusSummary(
                    "READY", true, name, shaShort, mirrored, cachedBytes, dimText, gateDesc, ""
            );
        } catch (Exception e) {
            return new FaceStatusSummary(
                    "INVALID", false, name, shaShort, mirrored, 0,
                    dims[0] + "x" + dims[1], "校验失败", e.getMessage() == null ? "标注无效" : e.getMessage()
            );
        }
    }

    public synchronized void clear() {
        File[] files = faceDir.listFiles();
        if (files != null) {
            for (File f : files) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private JSONObject readMetaJson() {
        if (!metaFile.isFile()) return new JSONObject();
        try {
            return new JSONObject(new String(readBytes(metaFile), StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }

    private void writeMeta(String displayName, boolean mirrored, int compressedBytes, String dimensionsText) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("displayName", displayName);
            obj.put("mirrored", mirrored);
            obj.put("compressedBytes", compressedBytes);
            obj.put("dimensionsText", dimensionsText);
            obj.put("updatedAt", System.currentTimeMillis());
            writeBytes(metaFile, obj.toString(2).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private static byte[] readBytes(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static void writeBytes(File file, byte[] data) throws Exception {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(data);
        }
    }
}
