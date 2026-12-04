package com.runlog.ui.view;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import com.runlog.core.face.FaceBox;
import com.runlog.core.face.FaceDetection;
import com.runlog.core.face.FacePoint;
import com.runlog.core.face.FaceQualityGate;
import com.runlog.core.face.GateResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Interactive 5-landmark tap + draggable bounding box canvas operating in
 * EXIF-oriented original pixel coordinates.
 */
public class FaceAnnotatorView extends View {

    public interface OnAnnotationChangedListener {
        void onChanged(FaceBox box, List<FacePoint> points, GateResult gate);
    }

    private static final String[] LANDMARK_LABELS = {"1左眼", "2右眼", "3鼻尖", "4左嘴", "5右嘴"};
    private static final int[] LANDMARK_COLORS = {
            0xFF2563EB, // left eye blue
            0xFF1D4ED8, // right eye deep blue
            0xFF0D9488, // nose teal
            0xFFD97706, // left mouth amber
            0xFFB45309  // right mouth deep amber
    };

    private static final int MODE_NONE = 0;
    private static final int MODE_POINT = 1;
    private static final int MODE_CORNER = 2;
    private static final int MODE_BOX_MOVE = 3;

    private final float density;
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint safePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint safeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handleFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tagBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tagTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Bitmap displayBitmap;
    private int origW = 0;
    private int origH = 0;
    private final RectF imageRect = new RectF();

    private final List<FacePoint> points = new ArrayList<>(5);
    private FaceBox faceBox = null;
    private GateResult latestGate = null;

    private int dragMode = MODE_NONE;
    private int activeIdx = -1;
    private float lastTouchOrigX = 0f;
    private float lastTouchOrigY = 0f;

    private OnAnnotationChangedListener listener;

    public FaceAnnotatorView(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;

        bgPaint.setColor(0xFF0F172A);
        bgPaint.setStyle(Paint.Style.FILL);

        safePaint.setColor(0x99CBD5E1);
        safePaint.setStyle(Paint.Style.STROKE);
        safePaint.setStrokeWidth(1.5f * density);
        safePaint.setPathEffect(new DashPathEffect(new float[]{6f * density, 5f * density}, 0f));

        safeTextPaint.setColor(0xCCE2E8F0);
        safeTextPaint.setTextSize(10f * density);

        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(2.6f * density);

        handleFillPaint.setColor(0xFFFFFFFF);
        handleFillPaint.setStyle(Paint.Style.FILL);

        dotFillPaint.setStyle(Paint.Style.FILL);
        dotStrokePaint.setColor(0xFFFFFFFF);
        dotStrokePaint.setStyle(Paint.Style.STROKE);
        dotStrokePaint.setStrokeWidth(1.8f * density);

        tagBgPaint.setColor(0xB80F172A);
        tagBgPaint.setStyle(Paint.Style.FILL);

        tagTextPaint.setColor(0xFFFFFFFF);
        tagTextPaint.setTextSize(9.5f * density);
        tagTextPaint.setFakeBoldText(true);

        emptyTextPaint.setColor(0xFF94A3B8);
        emptyTextPaint.setTextSize(13f * density);
        emptyTextPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setOnAnnotationChangedListener(OnAnnotationChangedListener listener) {
        this.listener = listener;
    }

    public void setImage(Bitmap bitmap, int orientedOrigW, int orientedOrigH) {
        this.displayBitmap = bitmap;
        this.origW = Math.max(1, orientedOrigW);
        this.origH = Math.max(1, orientedOrigH);
        recomputeImageRect();
        notifyChanged();
        invalidate();
    }

    public void setBitmapOnly(Bitmap bitmap) {
        this.displayBitmap = bitmap;
        invalidate();
    }

    public void setAnnotation(FaceBox box, List<FacePoint> pts) {
        points.clear();
        if (pts != null) {
            for (int i = 0; i < Math.min(5, pts.size()); i++) {
                points.add(clampPoint(pts.get(i)));
            }
        }
        faceBox = box == null ? null : clampBox(box);
        if (points.size() == 5 && faceBox == null && origW > 0 && origH > 0) {
            faceBox = FaceQualityGate.suggestBoxFromLandmarks(points, origW, origH);
        }
        notifyChanged();
        invalidate();
    }

    public void applyMirrorFlip(Bitmap newMirroredBitmap) {
        if (origW > 0) {
            List<FacePoint> flipped = new ArrayList<>(points.size());
            for (FacePoint p : points) {
                flipped.add(new FacePoint(clampX(origW - p.x), p.y));
            }
            if (flipped.size() == 5) {
                Collections.swap(flipped, 0, 1);
                Collections.swap(flipped, 3, 4);
            }
            points.clear();
            points.addAll(flipped);
            if (faceBox != null) {
                faceBox = clampBox(new FaceBox(origW - faceBox.x2, faceBox.y1, origW - faceBox.x1, faceBox.y2));
            }
        }
        this.displayBitmap = newMirroredBitmap;
        notifyChanged();
        invalidate();
    }

    public void undoLastPoint() {
        if (!points.isEmpty()) {
            points.remove(points.size() - 1);
            if (points.size() < 5) {
                faceBox = null;
            }
            notifyChanged();
            invalidate();
        }
    }

    public void resetAll() {
        points.clear();
        faceBox = null;
        notifyChanged();
        invalidate();
    }

    public void recomputeAutoBox() {
        if (points.size() == 5 && origW > 0 && origH > 0) {
            List<FacePoint> norm = FaceQualityGate.normalizeManualLandmarks(points);
            points.clear();
            points.addAll(norm);
            faceBox = FaceQualityGate.suggestBoxFromLandmarks(points, origW, origH);
            notifyChanged();
            invalidate();
        }
    }

    public FaceBox getCurrentBox() {
        return faceBox;
    }

    public List<FacePoint> getCurrentPoints() {
        return new ArrayList<>(points);
    }

    public GateResult getLatestGate() {
        return latestGate;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        recomputeImageRect();
    }

    private void recomputeImageRect() {
        int vw = getWidth();
        int vh = getHeight();
        if (vw <= 0 || vh <= 0 || origW <= 0 || origH <= 0) {
            imageRect.setEmpty();
            return;
        }
        float pad = 8f * density;
        float availW = Math.max(1f, vw - pad * 2f);
        float availH = Math.max(1f, vh - pad * 2f);
        float scale = Math.min(availW / origW, availH / origH);
        float drawW = origW * scale;
        float drawH = origH * scale;
        float left = (vw - drawW) / 2f;
        float top = (vh - drawH) / 2f;
        imageRect.set(left, top, left + drawW, top + drawH);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawRect(0, 0, getWidth(), getHeight(), bgPaint);
        if (displayBitmap == null || displayBitmap.isRecycled() || imageRect.isEmpty()) {
            canvas.drawText("正在载入照片…", getWidth() / 2f, getHeight() / 2f, emptyTextPaint);
            return;
        }
        canvas.drawBitmap(displayBitmap, null, imageRect, null);

        // Draw official K() safe framing zone: X in [10%, 90%], Y in [20%, 80%]
        float sl = imageRect.left + imageRect.width() * 0.10f;
        float st = imageRect.top + imageRect.height() * 0.20f;
        float sr = imageRect.left + imageRect.width() * 0.90f;
        float sb = imageRect.top + imageRect.height() * 0.80f;
        canvas.drawRect(sl, st, sr, sb, safePaint);
        canvas.drawText("安全框 (宽 40%~65%)", sl + 6f * density, st + 13f * density, safeTextPaint);

        // Draw face bounding box & corner handles
        if (faceBox != null) {
            float vx1 = origToViewX(faceBox.x1);
            float vy1 = origToViewY(faceBox.y1);
            float vx2 = origToViewX(faceBox.x2);
            float vy2 = origToViewY(faceBox.y2);
            boolean ok = latestGate != null && latestGate.ok;
            int strokeColor = ok ? 0xFF10B981 : 0xFFF43F5E;
            boxPaint.setColor(strokeColor);
            canvas.drawRect(vx1, vy1, vx2, vy2, boxPaint);

            float hr = 6.5f * density;
            float[][] corners = {{vx1, vy1}, {vx2, vy1}, {vx2, vy2}, {vx1, vy2}};
            for (float[] c : corners) {
                canvas.drawCircle(c[0], c[1], hr, handleFillPaint);
                canvas.drawCircle(c[0], c[1], hr, boxPaint);
            }
        }

        // Draw 5 landmark points
        float dotR = 7.5f * density;
        for (int i = 0; i < points.size(); i++) {
            FacePoint pt = points.get(i);
            float vx = origToViewX(pt.x);
            float vy = origToViewY(pt.y);
            int color = LANDMARK_COLORS[i % LANDMARK_COLORS.length];

            dotFillPaint.setColor(color);
            canvas.drawCircle(vx, vy, dotR, dotFillPaint);
            canvas.drawCircle(vx, vy, dotR, dotStrokePaint);

            String tag = LANDMARK_LABELS[i];
            float tw = tagTextPaint.measureText(tag);
            float tx = vx + 10f * density;
            if (tx + tw + 6f * density > getWidth()) {
                tx = vx - tw - 14f * density;
            }
            float ty = vy - 4f * density;
            if (ty - 11f * density < 0) {
                ty = vy + 14f * density;
            }
            canvas.drawRoundRect(
                    tx - 3f * density, ty - 10f * density,
                    tx + tw + 3f * density, ty + 3f * density,
                    4f * density, 4f * density, tagBgPaint
            );
            canvas.drawText(tag, tx, ty, tagTextPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (imageRect.isEmpty() || origW <= 0 || origH <= 0) return false;
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }

        float vx = event.getX();
        float vy = event.getY();
        float ox = viewToOrigX(vx);
        float oy = viewToOrigY(vy);
        float hitRadiusPx = 24f * density;

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragMode = MODE_NONE;
                activeIdx = -1;

                // 1. Existing landmark dot hit check
                int hitDot = findNearestDot(vx, vy, hitRadiusPx);
                if (hitDot >= 0) {
                    dragMode = MODE_POINT;
                    activeIdx = hitDot;
                    return true;
                }

                // 2. If < 5 points yet, tap places next point (supports hold & adjust!)
                if (points.size() < 5) {
                    float slack = 12f * density;
                    if (vx >= imageRect.left - slack && vx <= imageRect.right + slack
                            && vy >= imageRect.top - slack && vy <= imageRect.bottom + slack) {
                        points.add(new FacePoint(ox, oy));
                        dragMode = MODE_POINT;
                        activeIdx = points.size() - 1;
                        if (points.size() == 5 && faceBox == null) {
                            faceBox = FaceQualityGate.suggestBoxFromLandmarks(
                                    FaceQualityGate.normalizeManualLandmarks(points), origW, origH);
                        }
                        notifyChanged();
                        invalidate();
                        return true;
                    }
                    return false;
                }

                // 3. Corner handle hit check
                if (faceBox != null) {
                    int corner = findNearestCorner(vx, vy, hitRadiusPx);
                    if (corner >= 0) {
                        dragMode = MODE_CORNER;
                        activeIdx = corner;
                        return true;
                    }
                    // 4. Inside faceBox drag
                    float bx1 = origToViewX(faceBox.x1);
                    float by1 = origToViewY(faceBox.y1);
                    float bx2 = origToViewX(faceBox.x2);
                    float by2 = origToViewY(faceBox.y2);
                    if (vx >= bx1 && vx <= bx2 && vy >= by1 && vy <= by2) {
                        dragMode = MODE_BOX_MOVE;
                        lastTouchOrigX = ox;
                        lastTouchOrigY = oy;
                        return true;
                    }
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (dragMode == MODE_POINT && activeIdx >= 0 && activeIdx < points.size()) {
                    points.set(activeIdx, new FacePoint(ox, oy));
                    notifyChanged();
                    invalidate();
                    return true;
                } else if (dragMode == MODE_CORNER && faceBox != null) {
                    resizeCorner(activeIdx, ox, oy);
                    notifyChanged();
                    invalidate();
                    return true;
                } else if (dragMode == MODE_BOX_MOVE && faceBox != null) {
                    double dx = ox - lastTouchOrigX;
                    double dy = oy - lastTouchOrigY;
                    lastTouchOrigX = ox;
                    lastTouchOrigY = oy;
                    moveBox(dx, dy);
                    notifyChanged();
                    invalidate();
                    return true;
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragMode == MODE_POINT && points.size() == 5) {
                    // Ensure left/right eyes & mouth X-order on release after placing/adjusting dots
                    List<FacePoint> normalized = FaceQualityGate.normalizeManualLandmarks(points);
                    points.clear();
                    points.addAll(normalized);
                    if (faceBox == null) {
                        faceBox = FaceQualityGate.suggestBoxFromLandmarks(points, origW, origH);
                    }
                    notifyChanged();
                    invalidate();
                }
                dragMode = MODE_NONE;
                activeIdx = -1;
                return true;
        }
        return super.onTouchEvent(event);
    }

    private int findNearestDot(float vx, float vy, float radiusPx) {
        float best = radiusPx * radiusPx;
        int bestIdx = -1;
        for (int i = 0; i < points.size(); i++) {
            float dx = origToViewX(points.get(i).x) - vx;
            float dy = origToViewY(points.get(i).y) - vy;
            float d2 = dx * dx + dy * dy;
            if (d2 <= best) {
                best = d2;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private int findNearestCorner(float vx, float vy, float radiusPx) {
        if (faceBox == null) return -1;
        float vx1 = origToViewX(faceBox.x1);
        float vy1 = origToViewY(faceBox.y1);
        float vx2 = origToViewX(faceBox.x2);
        float vy2 = origToViewY(faceBox.y2);
        float[][] corners = {{vx1, vy1}, {vx2, vy1}, {vx2, vy2}, {vx1, vy2}};
        float best = radiusPx * radiusPx;
        int bestIdx = -1;
        for (int i = 0; i < 4; i++) {
            float dx = corners[i][0] - vx;
            float dy = corners[i][1] - vy;
            float d2 = dx * dx + dy * dy;
            if (d2 <= best) {
                best = d2;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private void resizeCorner(int cornerIdx, double ox, double oy) {
        double minSpan = Math.max(24.0, Math.min(origW, origH) * 0.08);
        double x1 = faceBox.x1;
        double y1 = faceBox.y1;
        double x2 = faceBox.x2;
        double y2 = faceBox.y2;
        if (cornerIdx == 0) {
            x1 = Math.min(ox, x2 - minSpan);
            y1 = Math.min(oy, y2 - minSpan);
        } else if (cornerIdx == 1) {
            x2 = Math.max(ox, x1 + minSpan);
            y1 = Math.min(oy, y2 - minSpan);
        } else if (cornerIdx == 2) {
            x2 = Math.max(ox, x1 + minSpan);
            y2 = Math.max(oy, y1 + minSpan);
        } else if (cornerIdx == 3) {
            x1 = Math.min(ox, x2 - minSpan);
            y2 = Math.max(oy, y1 + minSpan);
        }
        faceBox = clampBox(new FaceBox(x1, y1, x2, y2));
    }

    private void moveBox(double dx, double dy) {
        double bw = faceBox.width();
        double bh = faceBox.height();
        double nx1 = Math.max(0.0, Math.min(origW - bw, faceBox.x1 + dx));
        double ny1 = Math.max(0.0, Math.min(origH - bh, faceBox.y1 + dy));
        faceBox = new FaceBox(nx1, ny1, nx1 + bw, ny1 + bh);
    }

    private void notifyChanged() {
        if (points.size() == 5 && faceBox != null && origW > 0 && origH > 0) {
            FaceDetection det = new FaceDetection(faceBox, new ArrayList<>(points), 1.0, "image", null, null);
            latestGate = FaceQualityGate.evaluate(det, origW, origH);
        } else {
            latestGate = null;
        }
        if (listener != null) {
            listener.onChanged(faceBox, new ArrayList<>(points), latestGate);
        }
    }

    private float origToViewX(double ox) {
        return imageRect.left + (float) ((ox / origW) * imageRect.width());
    }

    private float origToViewY(double oy) {
        return imageRect.top + (float) ((oy / origH) * imageRect.height());
    }

    private float viewToOrigX(float vx) {
        if (imageRect.width() <= 0f) return 0f;
        return (float) clampX(((vx - imageRect.left) / imageRect.width()) * origW);
    }

    private float viewToOrigY(float vy) {
        if (imageRect.height() <= 0f) return 0f;
        return (float) clampY(((vy - imageRect.top) / imageRect.height()) * origH);
    }

    private double clampX(double x) {
        return Math.max(0.0, Math.min(origW, x));
    }

    private double clampY(double y) {
        return Math.max(0.0, Math.min(origH, y));
    }

    private FacePoint clampPoint(FacePoint p) {
        return new FacePoint(clampX(p.x), clampY(p.y));
    }

    private FaceBox clampBox(FaceBox b) {
        double x1 = clampX(Math.min(b.x1, b.x2));
        double x2 = clampX(Math.max(b.x1, b.x2));
        double y1 = clampY(Math.min(b.y1, b.y2));
        double y2 = clampY(Math.max(b.y1, b.y2));
        return new FaceBox(x1, y1, x2, y2);
    }
}
