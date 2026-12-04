package com.runlog.core.face

import com.runlog.core.protocol.YunFaceInputException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/**
 * Exact port of official JTFaceCompareActivity.K() / DrawResult.b() framing & pose quality gate.
 */
object FaceQualityGate {

    @JvmStatic
    fun javaDiv(a: Double, b: Double): Double {
        if (b == 0.0) {
            if (a == 0.0) return Double.NaN
            return if (a > 0.0) Double.POSITIVE_INFINITY else Double.NEGATIVE_INFINITY
        }
        return a / b
    }

    @JvmStatic
    fun mapPointModel640ToPreview(
        x: Double,
        y: Double,
        offX: Double,
        offY: Double,
        previewW: Int,
        previewH: Int
    ): FacePoint {
        val px = javaDiv((x - offX) * previewW, FaceConstants.DETECT_SPACE.toDouble() - offX * 2.0)
        val py = javaDiv((y - offY) * previewH, FaceConstants.DETECT_SPACE.toDouble() - offY * 2.0)
        return FacePoint(px, py)
    }

    @JvmStatic
    fun detectionToPreview(
        det: FaceDetection,
        imgW: Int,
        imgH: Int,
        previewW: Int,
        previewH: Int
    ): Pair<FaceBox, List<FacePoint>> {
        if (imgW <= 0 || imgH <= 0) {
            throw YunFaceInputException("图像尺寸非法: ${imgW}x${imgH}")
        }
        if (previewW <= 0 || previewH <= 0) {
            throw YunFaceInputException("预览尺寸非法: ${previewW}x${previewH}")
        }
        if (det.space == "model640") {
            val ox = det.letterboxX ?: throw YunFaceInputException("model640 缺少 letterboxX")
            val oy = det.letterboxY ?: throw YunFaceInputException("model640 缺少 letterboxY")
            val p1 = mapPointModel640ToPreview(det.box.x1, det.box.y1, ox, oy, previewW, previewH)
            val p2 = mapPointModel640ToPreview(det.box.x2, det.box.y2, ox, oy, previewW, previewH)
            val pts = det.points.map { mapPointModel640ToPreview(it.x, it.y, ox, oy, previewW, previewH) }
            return FaceBox(p1.x, p1.y, p2.x, p2.y) to pts
        }
        val sx = previewW.toDouble() / imgW.toDouble()
        val sy = previewH.toDouble() / imgH.toDouble()
        val box = FaceBox(det.box.x1 * sx, det.box.y1 * sy, det.box.x2 * sx, det.box.y2 * sy)
        val pts = det.points.map { FacePoint(it.x * sx, it.y * sy) }
        return box to pts
    }

    @JvmStatic
    fun checkFraming(
        rect: FaceBox,
        points: List<FacePoint>,
        previewW: Int,
        previewH: Int
    ): GateResult {
        if (points.size != 5) {
            return GateResult(false, "无检测结果或地标不是 5 点（K() 直接拒绝）")
        }
        if (previewW <= 0 || previewH <= 0) {
            throw YunFaceInputException("预览尺寸非法（零/负分母）")
        }
        val x1 = rect.x1
        val y1 = rect.y1
        val x2 = rect.x2
        val y2 = rect.y2
        val p0 = points[0]
        val p1 = points[1]
        val p2 = points[2]
        val p3 = points[3]
        val p4 = points[4]

        val w = x2 - x1
        val ratio = w / previewW.toDouble()
        val yaw = abs(javaDiv(p2.x - (p0.x + p1.x) / 2.0, p1.x - p0.x))
        val eyeMidY = (p0.y + p1.y) / 2.0
        val pitch = javaDiv(p2.y - eyeMidY, ((p3.y + p4.y) / 2.0) - eyeMidY)
        val roll = abs(Math.toDegrees(atan2(p1.y - p0.y, p1.x - p0.x)))

        fun fail(msg: String) = GateResult(false, msg, ratio, yaw, pitch, roll)

        if (!(x1 >= 0.0 && x2 <= previewW && y1 >= 0.0 && y2 <= previewH)) {
            return fail("请将正脸调整到识别框内")
        }
        if (w < 0.4 * previewW) {
            return fail("距离摄像头过远，请调整距离")
        }
        if (w > 0.65 * previewW) {
            return fail("距离摄像头过近，请调整距离")
        }
        if (y1 < 0.2 * previewH) {
            return fail("请将正脸调整到识别框内（上沿过靠上）")
        }
        if (y2 > previewH * 0.8) {
            return fail("请将正脸调整到识别框内（下沿过靠下）")
        }
        if (x1 < 0.1 * previewW) {
            return fail("请将正脸调整到识别框内（左沿过靠左）")
        }
        if (x2 > previewW * 0.9) {
            return fail("请将正脸调整到识别框内（右沿过靠右）")
        }
        if (yaw > 0.15) {
            return fail("请将正脸调整到识别框内（左右偏航过大）")
        }
        if (pitch < 0.3) {
            return fail("请将正脸调整到识别框内（仰角/鼻眼比例偏小）")
        }
        if (pitch > 0.8) {
            return fail("请将正脸调整到识别框内（俯角/鼻嘴比例偏大）")
        }
        if (roll > 15.0) {
            return fail("请将正脸调整到识别框内（头部倾斜超 15°）")
        }
        return GateResult(true, "准备就绪", ratio, yaw, pitch, roll)
    }

    @JvmStatic
    @JvmOverloads
    fun evaluate(
        det: FaceDetection,
        imgW: Int,
        imgH: Int,
        previewW: Int = imgW,
        previewH: Int = imgH
    ): GateResult {
        val (rect, pts) = detectionToPreview(det, imgW, imgH, previewW, previewH)
        val res = checkFraming(rect, pts, previewW, previewH)
        if (!res.ok) return res
        if (!(det.score >= FaceConstants.MANUAL_SHOT_MIN_SCORE)) {
            return GateResult(
                ok = false,
                reason = String.format(
                    Locale.US,
                    "检测分数 %.2f < %.1f（手动拍摄分数门）",
                    det.score,
                    FaceConstants.MANUAL_SHOT_MIN_SCORE
                ),
                widthRatio = res.widthRatio,
                yaw = res.yaw,
                pitch = res.pitch,
                rollDeg = res.rollDeg
            )
        }
        return res
    }

    /**
     * Manual annotator helper only: sorts left/right eye and left/right mouth by X coordinate
     * so viewer-left vs anatomical-left tapping order cannot cause a 180-degree roll inversion.
     */
    @JvmStatic
    fun normalizeManualLandmarks(points: List<FacePoint>): List<FacePoint> {
        if (points.size != 5) {
            throw YunFaceInputException("需要 5 个关键点，实得 ${points.size}")
        }
        val e0 = if (points[0].x <= points[1].x) points[0] else points[1]
        val e1 = if (points[0].x <= points[1].x) points[1] else points[0]
        val nose = points[2]
        val m0 = if (points[3].x <= points[4].x) points[3] else points[4]
        val m1 = if (points[3].x <= points[4].x) points[4] else points[3]
        return listOf(e0, e1, nose, m0, m1)
    }

    /**
     * Suggests an initial face box from 5 manual landmarks, clamped into the image safe margins.
     */
    @JvmStatic
    fun suggestBoxFromLandmarks(points: List<FacePoint>, imgW: Int, imgH: Int): FaceBox {
        if (points.size != 5) {
            throw YunFaceInputException("需要 5 个关键点，实得 ${points.size}")
        }
        val norm = normalizeManualLandmarks(points)
        val leftEye = norm[0]
        val rightEye = norm[1]
        val nose = norm[2]
        val mouthY = (norm[3].y + norm[4].y) / 2.0
        val eyeY = (leftEye.y + rightEye.y) / 2.0
        val eyeDist = max(20.0, rightEye.x - leftEye.x)
        val faceSpanY = max(20.0, mouthY - eyeY)

        val cx = nose.x
        var w = max(eyeDist * 2.25, imgW * 0.48)
        w = w.coerceIn(imgW * 0.42, imgW * 0.62)
        val h = max(w * 1.32, faceSpanY * 2.5)

        var x1 = cx - w / 2.0
        var x2 = cx + w / 2.0
        if (x1 < imgW * 0.11) {
            val shift = imgW * 0.11 - x1
            x1 += shift
            x2 += shift
        }
        if (x2 > imgW * 0.89) {
            val shift = x2 - imgW * 0.89
            x1 -= shift
            x2 -= shift
        }
        x1 = max(imgW * 0.105, x1)
        x2 = min(imgW * 0.895, x2)

        var y1 = eyeY - h * 0.36
        var y2 = y1 + h
        if (y1 < imgH * 0.205) {
            val shift = imgH * 0.205 - y1
            y1 += shift
            y2 += shift
        }
        if (y2 > imgH * 0.795) {
            y2 = imgH * 0.795
            y1 = max(imgH * 0.205, y2 - h)
        }
        return FaceBox(x1, y1, x2, y2)
    }
}
