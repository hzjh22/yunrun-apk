package com.runlog.face;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;

import com.runlog.core.crypto.YunCrypto;
import com.runlog.core.face.FaceConstants;
import com.runlog.core.protocol.YunFaceCompressException;
import com.runlog.core.protocol.YunFaceInputException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Android Bitmap & ExifInterface (minSdk 23 file-path) pipeline matching
 * official JTFaceCompareActivity.W() and FaceImageCompressor.
 */
public final class FaceImageProcessor {

    public static final class CompressedFace {
        public final byte[] jpegBytes;
        public final String base64NoWrap;
        public final int orientedWidth;
        public final int orientedHeight;
        public final int finalWidth;
        public final int finalHeight;
        public final int exifRotationDeg;
        public final List<String> steps;

        public CompressedFace(
                byte[] jpegBytes,
                String base64NoWrap,
                int orientedWidth,
                int orientedHeight,
                int finalWidth,
                int finalHeight,
                int exifRotationDeg,
                List<String> steps
        ) {
            this.jpegBytes = jpegBytes;
            this.base64NoWrap = base64NoWrap;
            this.orientedWidth = orientedWidth;
            this.orientedHeight = orientedHeight;
            this.finalWidth = finalWidth;
            this.finalHeight = finalHeight;
            this.exifRotationDeg = exifRotationDeg;
            this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
        }
    }

    private FaceImageProcessor() {
    }

    /**
     * Exact match to J()/s() (:510-528): only EXIF Orientation 3->180, 6->90, 8->270, else 0.
     * Uses file path constructor for Android API 23 compatibility.
     */
    public static int readExifRotation(File photoFile) {
        if (photoFile == null || !photoFile.isFile()) return 0;
        try {
            ExifInterface exif = new ExifInterface(photoFile.getAbsolutePath());
            int orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
            );
            switch (orientation) {
                case ExifInterface.ORIENTATION_ROTATE_180:
                    return 180;
                case ExifInterface.ORIENTATION_ROTATE_90:
                    return 90;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    return 270;
                default:
                    return 0;
            }
        } catch (Exception ignored) {
            return 0;
        }
    }

    public static int[] readOrientedDimensions(File photoFile) {
        if (photoFile == null || !photoFile.isFile()) {
            throw new YunFaceInputException("人脸照片文件不存在");
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(photoFile.getAbsolutePath(), opts);
        int rawW = opts.outWidth;
        int rawH = opts.outHeight;
        if (rawW <= 0 || rawH <= 0) {
            throw new YunFaceInputException("照片无法解码为有效位图");
        }
        int deg = readExifRotation(photoFile);
        if (deg == 90 || deg == 270) {
            return new int[]{rawH, rawW};
        }
        return new int[]{rawW, rawH};
    }

    public static int[] readOrientedDimensionsFromBytes(byte[] rawBytes) {
        if (rawBytes == null || rawBytes.length == 0) {
            throw new YunFaceInputException("照片内容为空");
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.length, opts);
        if (opts.outWidth <= 0 || opts.outHeight <= 0) {
            throw new YunFaceInputException("所选文件不是有效的图片格式");
        }
        return new int[]{opts.outWidth, opts.outHeight};
    }

    public static Bitmap decodeDisplayBitmap(File photoFile, boolean mirror, int maxDisplaySide) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(photoFile.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new YunFaceInputException("照片无法解码");
        }
        int sample = 1;
        int targetSide = Math.max(480, maxDisplaySide);
        while ((bounds.outWidth / sample) > targetSide * 2 || (bounds.outHeight / sample) > targetSide * 2) {
            sample *= 2;
        }
        BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
        decodeOpts.inSampleSize = sample;
        decodeOpts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap raw = BitmapFactory.decodeFile(photoFile.getAbsolutePath(), decodeOpts);
        if (raw == null) {
            throw new YunFaceInputException("读取展示位图失败");
        }
        int deg = readExifRotation(photoFile);
        return orientBitmap(raw, deg, mirror);
    }

    public static CompressedFace compressForCompare(File photoFile, boolean mirror) {
        if (photoFile == null || !photoFile.isFile()) {
            throw new YunFaceInputException("人脸照片文件不存在");
        }
        List<String> steps = new ArrayList<>();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(photoFile.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new YunFaceInputException("照片损坏或不是有效图片");
        }
        int deg = readExifRotation(photoFile);
        int orientedW = (deg == 90 || deg == 270) ? bounds.outHeight : bounds.outWidth;
        int orientedH = (deg == 90 || deg == 270) ? bounds.outWidth : bounds.outHeight;

        int sample = 1;
        while ((Math.max(bounds.outWidth, bounds.outHeight) / sample) > 4096
                && (orientedW / sample) >= (FaceConstants.MAX_WIDTH * 2)) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded = BitmapFactory.decodeFile(photoFile.getAbsolutePath(), opts);
        if (decoded == null) {
            throw new YunFaceInputException("照片解码失败（内存不足或格式损坏）");
        }

        Bitmap oriented = null;
        Bitmap cur = null;
        try {
            oriented = orientBitmap(decoded, deg, mirror);
            if (deg != 0) steps.add("exif rotate " + deg);
            if (mirror) steps.add("mirror=true");

            cur = oriented;
            int w = cur.getWidth();
            int h = cur.getHeight();
            byte[] jpeg;
            if (w > FaceConstants.MAX_WIDTH) {
                int newH = Math.max(1, Math.round(h * (FaceConstants.MAX_WIDTH / (float) w)));
                Bitmap scaled = Bitmap.createScaledBitmap(cur, FaceConstants.MAX_WIDTH, newH, true);
                if (scaled != cur) {
                    cur.recycle();
                    cur = scaled;
                }
                jpeg = encodeJpeg(cur, 90);
                steps.add(String.format(Locale.US, "resize w>%d -> %dx%d, q=90 -> %dB",
                        FaceConstants.MAX_WIDTH, cur.getWidth(), cur.getHeight(), jpeg.length));
            } else {
                jpeg = encodeJpeg(cur, 100);
                steps.add(String.format(Locale.US, "keep %dx%d (w<=%d), q=100 -> %dB",
                        w, h, FaceConstants.MAX_WIDTH, jpeg.length));
            }

            if (jpeg.length > FaceConstants.MAX_BYTES) {
                byte[] ladderBytes = null;
                for (int q : FaceConstants.QUALITY_LADDER) {
                    byte[] candidate = encodeJpeg(cur, q);
                    steps.add(String.format(Locale.US, "ladder q=%d -> %dB", q, candidate.length));
                    if (candidate.length <= FaceConstants.MAX_BYTES) {
                        ladderBytes = candidate;
                        break;
                    }
                }
                if (ladderBytes == null) {
                    throw new YunFaceCompressException(
                            "质量阶梯 80..20 全部超过 " + FaceConstants.MAX_BYTES + "B，请更换分辨率或简洁背景的人像照"
                    );
                }
                jpeg = ladderBytes;
            }

            String b64 = YunCrypto.base64NoWrap(jpeg);
            return new CompressedFace(
                    jpeg,
                    b64,
                    orientedW,
                    orientedH,
                    cur.getWidth(),
                    cur.getHeight(),
                    deg,
                    steps
            );
        } finally {
            if (cur != null && !cur.isRecycled()) {
                cur.recycle();
            } else if (oriented != null && !oriented.isRecycled()) {
                oriented.recycle();
            }
        }
    }

    private static Bitmap orientBitmap(Bitmap src, int deg, boolean mirror) {
        Bitmap cur = src;
        if (deg != 0) {
            Matrix rot = new Matrix();
            rot.postRotate(deg);
            Bitmap rotated = Bitmap.createBitmap(cur, 0, 0, cur.getWidth(), cur.getHeight(), rot, true);
            if (rotated != cur) {
                cur.recycle();
                cur = rotated;
            }
        }
        if (mirror) {
            Matrix flip = new Matrix();
            flip.postScale(-1f, 1f);
            Bitmap flipped = Bitmap.createBitmap(cur, 0, 0, cur.getWidth(), cur.getHeight(), flip, true);
            if (flipped != cur) {
                cur.recycle();
                cur = flipped;
            }
        }
        return cur;
    }

    private static byte[] encodeJpeg(Bitmap bmp, int quality) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
            throw new YunFaceInputException("JPEG 编码失败 (q=" + quality + ")");
        }
        return out.toByteArray();
    }
}
