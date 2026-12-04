package com.runlog.core.face

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.runlog.core.crypto.YunCrypto
import com.runlog.core.protocol.YunFaceInputException
import kotlin.math.min

/**
 * Protocol and image-processing constants matching upstream yun_face.py & APK 3.6.6/3.6.7.
 */
object FaceConstants {
    const val COMPARE_PATH = "run/appFace/runFaceInfoComparison"
    const val MAX_WIDTH = 720
    const val MAX_BYTES = 153600
    @JvmField
    val QUALITY_LADDER = intArrayOf(80, 75, 70, 65, 60, 55, 50, 45, 40, 35, 30, 25, 20)
    const val DETECT_SPACE = 640
    const val MANUAL_SHOT_MIN_SCORE = 0.6
    const val FACE_TIME_FLOOR = 10
    const val WINDOW_LEAD_SECONDS = 4
    const val VOICE_LEAD_MS = 4000L
    const val REQ_SEND_MIN_MS = 50L
}

data class FacePoint(
    @JvmField val x: Double,
    @JvmField val y: Double
)

data class FaceBox(
    @JvmField val x1: Double,
    @JvmField val y1: Double,
    @JvmField val x2: Double,
    @JvmField val y2: Double
) {
    fun width(): Double = x2 - x1
    fun height(): Double = y2 - y1
}

data class FaceDetection(
    @JvmField val box: FaceBox,
    @JvmField val points: List<FacePoint>,
    @JvmField val score: Double = 1.0,
    @JvmField val space: String = "image",
    @JvmField val letterboxX: Double? = null,
    @JvmField val letterboxY: Double? = null
) {
    init {
        if (points.size != 5) {
            throw YunFaceInputException("检测地标必须 5 点，实得 ${points.size}")
        }
        if (space == "model640" && (letterboxX == null || letterboxY == null)) {
            throw YunFaceInputException("space=model640 需要 letterbox 偏移 (xOff, yOff)")
        }
    }
}

data class BindApply(
    @JvmField val afterExif: Boolean = true,
    @JvmField val mirrored: Boolean = false
)

data class DetectionBundle(
    @JvmField val staticDetection: FaceDetection?,
    @JvmField val sourceSha256: String?,
    @JvmField val sourcePath: String?,
    @JvmField val bindApply: BindApply?
)

data class GateResult(
    @JvmField val ok: Boolean,
    @JvmField val reason: String,
    @JvmField val widthRatio: Double = Double.NaN,
    @JvmField val yaw: Double = Double.NaN,
    @JvmField val pitch: Double = Double.NaN,
    @JvmField val rollDeg: Double = Double.NaN
)

/**
 * Parses, serializes, and verifies upstream-compatible face detection annotation bundles.
 */
object FaceBundleCodec {
    private val prettyGson: Gson = GsonBuilder()
        .disableHtmlEscaping()
        .setPrettyPrinting()
        .create()

    @JvmStatic
    fun parseBundle(jsonText: String): DetectionBundle {
        val trimmed = jsonText.trimStart('\uFEFF').trim()
        if (trimmed.isEmpty()) {
            throw YunFaceInputException("标注 JSON 为空")
        }
        val root = try {
            val el = JsonParser.parseString(trimmed)
            if (!el.isJsonObject) throw YunFaceInputException("标注 JSON 根节点必须是对象")
            el.asJsonObject
        } catch (e: YunFaceInputException) {
            throw e
        } catch (e: Exception) {
            throw YunFaceInputException("标注 JSON 解析失败: ${e.message}", e)
        }

        val staticObj = when {
            root.has("static") && root.get("static").isJsonObject -> root.getAsJsonObject("static")
            root.has("box") -> root
            else -> null
        }
        val staticDet = staticObj?.let { parseDetection(it) }

        val sha = if (root.has("source_sha256") && !root.get("source_sha256").isJsonNull) {
            root.get("source_sha256").asString.trim()
        } else {
            null
        }
        val path = if (root.has("source_path") && !root.get("source_path").isJsonNull) {
            root.get("source_path").asString
        } else {
            null
        }
        val bindApply = if (root.has("bind_apply") && root.get("bind_apply").isJsonObject) {
            val ba = root.getAsJsonObject("bind_apply")
            if (!ba.has("after_exif") || !ba.has("mirrored")) {
                throw YunFaceInputException("bind_apply 必须同时包含 after_exif 与 mirrored 布尔字段")
            }
            BindApply(
                afterExif = ba.get("after_exif").asBoolean,
                mirrored = ba.get("mirrored").asBoolean
            )
        } else {
            null
        }
        return DetectionBundle(
            staticDetection = staticDet,
            sourceSha256 = sha,
            sourcePath = path,
            bindApply = bindApply
        )
    }

    @JvmStatic
    fun toJson(bundle: DetectionBundle): String {
        val root = JsonObject()
        val det = bundle.staticDetection
        if (det != null) {
            val s = JsonObject()
            val boxArr = JsonArray()
            boxArr.add(det.box.x1)
            boxArr.add(det.box.y1)
            boxArr.add(det.box.x2)
            boxArr.add(det.box.y2)
            s.add("box", boxArr)

            val ptsArr = JsonArray()
            for (pt in det.points) {
                val pair = JsonArray()
                pair.add(pt.x)
                pair.add(pt.y)
                ptsArr.add(pair)
            }
            s.add("points", ptsArr)
            s.addProperty("score", det.score)
            s.addProperty("space", det.space)
            if (det.letterboxX != null && det.letterboxY != null) {
                val lb = JsonArray()
                lb.add(det.letterboxX)
                lb.add(det.letterboxY)
                s.add("letterbox", lb)
            }
            root.add("static", s)
        }
        if (!bundle.sourceSha256.isNullOrBlank()) {
            root.addProperty("source_sha256", bundle.sourceSha256)
        }
        if (!bundle.sourcePath.isNullOrBlank()) {
            root.addProperty("source_path", bundle.sourcePath)
        }
        if (bundle.bindApply != null) {
            val ba = JsonObject()
            ba.addProperty("after_exif", bundle.bindApply.afterExif)
            ba.addProperty("mirrored", bundle.bindApply.mirrored)
            root.add("bind_apply", ba)
        }
        return prettyGson.toJson(root)
    }

    @JvmStatic
    fun verifyPhotoBinding(bundle: DetectionBundle, rawBytes: ByteArray, mirrored: Boolean) {
        if (bundle.staticDetection == null) {
            throw YunFaceInputException("照片源需要静态检测标注（static 或旧版单标注格式）")
        }
        val expectedSha = bundle.sourceSha256?.trim().orEmpty()
        if (expectedSha.isEmpty()) {
            throw YunFaceInputException("照片标注缺少 source_sha256（内容哈希）绑定，拒绝无主标注")
        }
        val actualSha = YunCrypto.sha256Hex(rawBytes)
        if (!actualSha.equals(expectedSha, ignoreCase = true)) {
            val aHead = actualSha.substring(0, min(12, actualSha.length))
            val eHead = expectedSha.substring(0, min(12, expectedSha.length))
            throw YunFaceInputException("照片标注 source_sha256 与实际照片不符（$aHead… != $eHead…）")
        }
        val ba = bundle.bindApply
            ?: throw YunFaceInputException("标注缺少 bind_apply 坐标约定声明（需 {\"after_exif\":bool,\"mirrored\":bool}）")
        if (!ba.afterExif) {
            throw YunFaceInputException("标注 bind_apply.after_exif=false：管线始终按 EXIF 摆正后处理，无法安全换算")
        }
        if (ba.mirrored != mirrored) {
            throw YunFaceInputException(
                "标注 bind_apply.mirrored=${ba.mirrored} 与当前镜像设置=$mirrored 不一致：坐标系矛盾，拒绝"
            )
        }
    }

    private fun parseDetection(obj: JsonObject): FaceDetection {
        val boxArr = obj.getAsJsonArray("box")
            ?: throw YunFaceInputException("检测标注缺少 box 数组")
        if (boxArr.size() != 4) {
            throw YunFaceInputException("box 必须包含 4 个坐标 [x1,y1,x2,y2]")
        }
        val box = FaceBox(
            finiteCoord(boxArr[0].asDouble, "box[0]"),
            finiteCoord(boxArr[1].asDouble, "box[1]"),
            finiteCoord(boxArr[2].asDouble, "box[2]"),
            finiteCoord(boxArr[3].asDouble, "box[3]")
        )
        val ptsArr = obj.getAsJsonArray("points")
            ?: throw YunFaceInputException("检测标注缺少 points 关键点数组")
        if (ptsArr.size() != 5) {
            throw YunFaceInputException("检测地标必须 5 点，实得 ${ptsArr.size()}")
        }
        val pts = ArrayList<FacePoint>(5)
        for (i in 0 until 5) {
            val pair = ptsArr[i].asJsonArray
            if (pair.size() != 2) {
                throw YunFaceInputException("points[$i] 必须是 [x,y]")
            }
            pts.add(
                FacePoint(
                    finiteCoord(pair[0].asDouble, "points[$i][0]"),
                    finiteCoord(pair[1].asDouble, "points[$i][1]")
                )
            )
        }
        val score = if (obj.has("score") && !obj.get("score").isJsonNull) {
            finiteCoord(obj.get("score").asDouble, "score")
        } else {
            1.0
        }
        val space = if (obj.has("space") && !obj.get("space").isJsonNull) {
            obj.get("space").asString.trim().ifEmpty { "image" }
        } else {
            "image"
        }
        var lbX: Double? = null
        var lbY: Double? = null
        if (obj.has("letterbox") && !obj.get("letterbox").isJsonNull) {
            val lb = obj.getAsJsonArray("letterbox")
            if (lb.size() != 2) {
                throw YunFaceInputException("letterbox 必须为 [xOff, yOff]")
            }
            lbX = finiteCoord(lb[0].asDouble, "letterbox[0]")
            lbY = finiteCoord(lb[1].asDouble, "letterbox[1]")
        }
        return FaceDetection(box = box, points = pts, score = score, space = space, letterboxX = lbX, letterboxY = lbY)
    }

    private fun finiteCoord(value: Double, label: String): Double {
        if (!value.isFinite()) {
            throw YunFaceInputException("标注字段 $label 非有限数")
        }
        return value
    }
}
