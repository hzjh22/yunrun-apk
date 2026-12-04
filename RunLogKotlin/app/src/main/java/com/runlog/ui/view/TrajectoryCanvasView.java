package com.runlog.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import com.runlog.core.route.DeformRouteEngine;
import com.runlog.core.route.GeoPoint;
import com.runlog.core.route.ManagePointItem;
import com.runlog.core.route.RoutePreviewResult;
import com.runlog.ui.UiTheme;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Hardware-accelerated offline vector canvas rendering reference route, deformed route,
 * checkpoints, and optional polygon fence with pinch-to-zoom and drag-to-pan.
 */
public class TrajectoryCanvasView extends View {
    private static final double EARTH_M = DeformRouteEngine.EARTH_M;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fenceFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fenceStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint refPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sendPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scalePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final List<float[]> refXY = new ArrayList<>();
    private final List<float[]> sendXY = new ArrayList<>();
    private final List<float[]> fenceXY = new ArrayList<>();
    private final List<float[]> manageXY = new ArrayList<>();

    private float baseMinX = 0f, baseMaxX = 100f, baseMinY = 0f, baseMaxY = 100f;
    private float userZoom = 1.0f;
    private float panX = 0f;
    private float panY = 0f;
    private float lastTouchX = 0f;
    private float lastTouchY = 0f;
    private boolean dragging = false;

    private String emptyMessage = "请选择底图或任务表并点击「刷新预览」";
    private boolean hasGeometry = false;

    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;

    public TrajectoryCanvasView(Context context) {
        super(context);
        float d = context.getResources().getDisplayMetrics().density;

        gridPaint.setColor(0xFFE6EDF5);
        gridPaint.setStrokeWidth(1f * d);

        fenceFillPaint.setColor(0x2210B981);
        fenceFillPaint.setStyle(Paint.Style.FILL);

        fenceStrokePaint.setColor(0xFF059669);
        fenceStrokePaint.setStyle(Paint.Style.STROKE);
        fenceStrokePaint.setStrokeWidth(1.6f * d);
        fenceStrokePaint.setPathEffect(new DashPathEffect(new float[]{6f * d, 4f * d}, 0f));

        refPaint.setColor(0xFF94A3B8);
        refPaint.setStyle(Paint.Style.STROKE);
        refPaint.setStrokeWidth(2.2f * d);
        refPaint.setStrokeCap(Paint.Cap.ROUND);
        refPaint.setStrokeJoin(Paint.Join.ROUND);
        refPaint.setPathEffect(new DashPathEffect(new float[]{7f * d, 5f * d}, 0f));

        sendPaint.setColor(0xFF2563EB);
        sendPaint.setStyle(Paint.Style.STROKE);
        sendPaint.setStrokeWidth(3.2f * d);
        sendPaint.setStrokeCap(Paint.Cap.ROUND);
        sendPaint.setStrokeJoin(Paint.Join.ROUND);

        markerPaint.setStyle(Paint.Style.FILL);
        markerTextPaint.setColor(0xFFFFFFFF);
        markerTextPaint.setTextSize(9.5f * d);
        markerTextPaint.setTextAlign(Paint.Align.CENTER);
        markerTextPaint.setFakeBoldText(true);

        labelPaint.setColor(UiTheme.INK);
        labelPaint.setTextSize(11f * d);

        labelBgPaint.setColor(0xE8FFFFFF);
        labelBgPaint.setStyle(Paint.Style.FILL);

        scalePaint.setColor(UiTheme.INK_MUTED);
        scalePaint.setStrokeWidth(1.8f * d);
        scalePaint.setTextSize(10f * d);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float next = userZoom * detector.getScaleFactor();
                userZoom = Math.max(0.6f, Math.min(20.0f, next));
                invalidate();
                return true;
            }
        });
        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                resetViewport();
                return true;
            }
        });
    }

    public void setPreview(RoutePreviewResult preview) {
        refXY.clear();
        sendXY.clear();
        fenceXY.clear();
        manageXY.clear();
        hasGeometry = false;
        if (preview == null || preview.sendPoints.isEmpty()) {
            emptyMessage = "请选择底图或任务表并点击「刷新预览」";
            invalidate();
            return;
        }

        List<GeoPoint> all = new ArrayList<>();
        all.addAll(preview.refPoints);
        all.addAll(preview.sendPoints);
        all.addAll(preview.fencePoints);

        double avgLat = 0.0;
        double originLon = all.get(0).lon;
        double originLat = all.get(0).lat;
        for (GeoPoint gp : all) avgLat += gp.lat;
        avgLat /= all.size();
        double sx = EARTH_M * Math.cos(Math.toRadians(avgLat));
        double sy = EARTH_M;

        projectList(preview.refPoints, originLon, originLat, sx, sy, refXY);
        projectList(preview.sendPoints, originLon, originLat, sx, sy, sendXY);
        projectList(preview.fencePoints, originLon, originLat, sx, sy, fenceXY);

        for (ManagePointItem mp : preview.managePoints) {
            String[] parts = mp.point.split(",");
            if (parts.length >= 2) {
                try {
                    double lon = Double.parseDouble(parts[0].trim());
                    double lat = Double.parseDouble(parts[1].trim());
                    manageXY.add(new float[]{
                            (float) ((lon - originLon) * sx),
                            (float) ((lat - originLat) * sy)
                    });
                } catch (Exception ignored) {
                }
            }
        }

        computeBounds();
        hasGeometry = true;
        emptyMessage = "";
        resetViewport();
    }

    public void showError(String message) {
        refXY.clear();
        sendXY.clear();
        fenceXY.clear();
        manageXY.clear();
        hasGeometry = false;
        emptyMessage = (message == null || message.trim().isEmpty()) ? "预览失败" : message.trim();
        invalidate();
    }

    public void resetViewport() {
        userZoom = 1.0f;
        panX = 0f;
        panY = 0f;
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!hasGeometry) return super.onTouchEvent(event);
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        gestureDetector.onTouchEvent(event);
        scaleDetector.onTouchEvent(event);

        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            lastTouchX = event.getX();
            lastTouchY = event.getY();
            dragging = true;
        } else if (action == MotionEvent.ACTION_MOVE && !scaleDetector.isInProgress() && dragging) {
            float dx = event.getX() - lastTouchX;
            float dy = event.getY() - lastTouchY;
            panX += dx;
            panY += dy;
            lastTouchX = event.getX();
            lastTouchY = event.getY();
            invalidate();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            dragging = false;
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(false);
            }
        }
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float d = getResources().getDisplayMetrics().density;

        canvas.drawColor(0xFFF8FBFF);
        drawGrid(canvas, w, h, 28f * d);

        if (!hasGeometry) {
            Paint textP = new Paint(labelPaint);
            textP.setColor(UiTheme.INK_MUTED);
            textP.setTextAlign(Paint.Align.CENTER);
            textP.setTextSize(13f * d);
            drawMultilineCentered(canvas, emptyMessage, w / 2f, h / 2f, textP, w - 36f * d);
            return;
        }

        float pad = 22f * d;
        float spanX = Math.max(10f, baseMaxX - baseMinX);
        float spanY = Math.max(10f, baseMaxY - baseMinY);
        float availW = Math.max(20f, w - pad * 2f);
        float availH = Math.max(20f, h - pad * 2f);
        float baseScale = Math.min(availW / spanX, availH / spanY);
        float scale = baseScale * userZoom;

        float centerWorldX = (baseMinX + baseMaxX) / 2f;
        float centerWorldY = (baseMinY + baseMaxY) / 2f;
        float cx = w / 2f + panX;
        float cy = h / 2f + panY;

        if (fenceXY.size() >= 3) {
            Path fp = buildPath(fenceXY, centerWorldX, centerWorldY, scale, cx, cy, true);
            canvas.drawPath(fp, fenceFillPaint);
            canvas.drawPath(fp, fenceStrokePaint);
        }

        if (refXY.size() >= 2) {
            Path rp = buildPath(refXY, centerWorldX, centerWorldY, scale, cx, cy, false);
            canvas.drawPath(rp, refPaint);
        }

        if (sendXY.size() >= 2) {
            Path sp = buildPath(sendXY, centerWorldX, centerWorldY, scale, cx, cy, false);
            canvas.drawPath(sp, sendPaint);
        }

        for (float[] mp : manageXY) {
            float sx = toScreenX(mp[0], centerWorldX, scale, cx);
            float sy = toScreenY(mp[1], centerWorldY, scale, cy);
            markerPaint.setColor(UiTheme.AMBER);
            canvas.drawCircle(sx, sy, 6.5f * d, markerPaint);
            canvas.drawText("C", sx, sy + 3.2f * d, markerTextPaint);
        }

        if (!sendXY.isEmpty()) {
            float[] first = sendXY.get(0);
            float[] last = sendXY.get(sendXY.size() - 1);
            float sx0 = toScreenX(first[0], centerWorldX, scale, cx);
            float sy0 = toScreenY(first[1], centerWorldY, scale, cy);
            float sx1 = toScreenX(last[0], centerWorldX, scale, cx);
            float sy1 = toScreenY(last[1], centerWorldY, scale, cy);

            markerPaint.setColor(0xFF10B981);
            canvas.drawCircle(sx0, sy0, 8f * d, markerPaint);
            canvas.drawText("S", sx0, sy0 + 3.4f * d, markerTextPaint);

            markerPaint.setColor(0xFFEF4444);
            canvas.drawCircle(sx1, sy1, 8f * d, markerPaint);
            canvas.drawText("E", sx1, sy1 + 3.4f * d, markerTextPaint);
        }

        drawScaleBar(canvas, w, h, d, scale);
        drawSpanBadge(canvas, w, d, spanX, spanY);
    }

    private void drawGrid(Canvas canvas, float w, float h, float step) {
        for (float x = step; x < w; x += step) {
            canvas.drawLine(x, 0, x, h, gridPaint);
        }
        for (float y = step; y < h; y += step) {
            canvas.drawLine(0, y, w, y, gridPaint);
        }
    }

    private void drawScaleBar(Canvas canvas, float w, float h, float d, float pxPerMeter) {
        int[] candidates = {20, 50, 100, 200, 500, 1000, 2000};
        int chosen = 100;
        for (int c : candidates) {
            float px = c * pxPerMeter;
            if (px >= 38f * d && px <= 120f * d) {
                chosen = c;
                break;
            }
        }
        float barPx = chosen * pxPerMeter;
        float x1 = 12f * d;
        float y = h - 14f * d;
        float x2 = Math.min(w - 16f * d, x1 + barPx);
        canvas.drawRoundRect(x1 - 5f * d, y - 16f * d, x2 + 6f * d, y + 6f * d, 4f * d, 4f * d, labelBgPaint);
        canvas.drawLine(x1, y, x2, y, scalePaint);
        canvas.drawLine(x1, y - 4f * d, x1, y + 1f * d, scalePaint);
        canvas.drawLine(x2, y - 4f * d, x2, y + 1f * d, scalePaint);
        canvas.drawText(chosen + " m", x1 + 2f * d, y - 4f * d, scalePaint);
    }

    private void drawSpanBadge(Canvas canvas, float w, float d, float spanX, float spanY) {
        String text = String.format(Locale.US, "跨度 %.0f×%.0fm · %.1fx", spanX, spanY, userZoom);
        float tw = labelPaint.measureText(text);
        float right = w - 10f * d;
        float top = 10f * d;
        canvas.drawRoundRect(right - tw - 14f * d, top, right, top + 20f * d, 6f * d, 6f * d, labelBgPaint);
        canvas.drawText(text, right - tw - 7f * d, top + 14f * d, labelPaint);
    }

    private void drawMultilineCentered(Canvas canvas, String text, float cx, float cy, Paint p, float maxWidth) {
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\n') {
                lines.add(cur.toString());
                cur.setLength(0);
                continue;
            }
            cur.append(ch);
            if (p.measureText(cur.toString()) > maxWidth) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        float lineH = p.getTextSize() * 1.45f;
        float startY = cy - ((lines.size() - 1) * lineH) / 2f;
        for (int i = 0; i < lines.size(); i++) {
            canvas.drawText(lines.get(i), cx, startY + i * lineH, p);
        }
    }

    private Path buildPath(
            List<float[]> pts,
            float centerX,
            float centerY,
            float scale,
            float cx,
            float cy,
            boolean close
    ) {
        Path p = new Path();
        for (int i = 0; i < pts.size(); i++) {
            float sx = toScreenX(pts.get(i)[0], centerX, scale, cx);
            float sy = toScreenY(pts.get(i)[1], centerY, scale, cy);
            if (i == 0) p.moveTo(sx, sy);
            else p.lineTo(sx, sy);
        }
        if (close) p.close();
        return p;
    }

    private float toScreenX(float worldX, float centerWorldX, float scale, float cx) {
        return cx + (worldX - centerWorldX) * scale;
    }

    private float toScreenY(float worldY, float centerWorldY, float scale, float cy) {
        return cy - (worldY - centerWorldY) * scale;
    }

    private void projectList(
            List<GeoPoint> src,
            double originLon,
            double originLat,
            double sx,
            double sy,
            List<float[]> out
    ) {
        for (GeoPoint gp : src) {
            out.add(new float[]{
                    (float) ((gp.lon - originLon) * sx),
                    (float) ((gp.lat - originLat) * sy)
            });
        }
    }

    private void computeBounds() {
        float minX = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        List<List<float[]>> groups = new ArrayList<>();
        groups.add(refXY);
        groups.add(sendXY);
        groups.add(fenceXY);
        for (List<float[]> g : groups) {
            for (float[] pt : g) {
                minX = Math.min(minX, pt[0]);
                maxX = Math.max(maxX, pt[0]);
                minY = Math.min(minY, pt[1]);
                maxY = Math.max(maxY, pt[1]);
            }
        }
        if (!Float.isFinite(minX)) {
            baseMinX = 0f;
            baseMaxX = 100f;
            baseMinY = 0f;
            baseMaxY = 100f;
        } else {
            baseMinX = minX;
            baseMaxX = maxX;
            baseMinY = minY;
            baseMaxY = maxY;
        }
    }
}
