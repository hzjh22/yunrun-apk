package com.runlog.core.protocol

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.annotations.SerializedName
import com.runlog.core.route.DeformRouteEngine
import com.runlog.core.route.ManagePointItem
import com.runlog.core.route.RoutePointRow
import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 3.6.7 UpPointModel exact 9-field declaration order.
 */
data class UpPointModel(
    @SerializedName("isFence") @JvmField val isFence: String,
    @SerializedName("isRunMock") @JvmField val isRunMock: String,
    @SerializedName("point") @JvmField val point: String,
    @SerializedName("runMileage") @JvmField val runMileage: Double,
    @SerializedName("runStatus") @JvmField val runStatus: String,
    @SerializedName("runStep") @JvmField val runStep: Int,
    @SerializedName("runTime") @JvmField val runTime: Long,
    @SerializedName("speed") @JvmField val speed: String,
    @SerializedName("ts") @JvmField val ts: String
)

/**
 * 3.6.7 UpPointsModel exact 15-field declaration order (Gson serializeNulls).
 */
data class UpPointsModel(
    @SerializedName("StepNumber") @JvmField val StepNumber: Int,
    @SerializedName("a") @JvmField val a: Int,
    @SerializedName("b") @JvmField val b: String?,
    @SerializedName("c") @JvmField val c: String?,
    @SerializedName("cardPointList") @JvmField val cardPointList: List<UpPointModel>,
    @SerializedName("crsRunRecordId") @JvmField val crsRunRecordId: String,
    @SerializedName("mileage") @JvmField val mileage: Double,
    @SerializedName("orientationNum") @JvmField val orientationNum: Int,
    @SerializedName("runSteps") @JvmField val runSteps: Double,
    @SerializedName("schoolId") @JvmField val schoolId: String,
    @SerializedName("simulateNum") @JvmField val simulateNum: Int,
    @SerializedName("speeds") @JvmField val speeds: Double,
    @SerializedName("strides") @JvmField val strides: Double,
    @SerializedName("times") @JvmField val times: Long,
    @SerializedName("userName") @JvmField val userName: String
)

data class CapPointResult(
    @JvmField val point: RoutePointRow,
    @JvmField val reachedCap: Boolean
)

/**
 * Projects internal trajectory rows and session metadata to 3.6.7 server-visible JSON payloads.
 */
object WirePayloadProjector {

    private val serializeNullsGson: Gson = GsonBuilder()
        .serializeNulls()
        .disableHtmlEscaping()
        .create()

    private val compactGson: Gson = GsonBuilder()
        .disableHtmlEscaping()
        .create()

    @JvmStatic
    fun projectCardPoint(row: RoutePointRow): UpPointModel {
        if (!row.runMileage.isFinite()) {
            throw IllegalArgumentException("点字段 runMileage 非有限数")
        }
        val mockFlag = when (row.isRunMock.trim()) {
            "1", "true", "Y" -> "1"
            else -> "0"
        }
        return UpPointModel(
            isFence = row.isFence.ifBlank { "Y" },
            isRunMock = mockFlag,
            point = row.point,
            runMileage = row.runMileage,
            runStatus = row.runStatus.ifBlank { "1" },
            runStep = row.runStep,
            runTime = row.runTime,
            speed = row.speed.ifBlank { "0.0" },
            ts = row.ts.ifBlank { "0" }
        )
    }

    @JvmStatic
    @JvmOverloads
    fun buildSplitModel(
        recordId: String,
        userName: String,
        schoolId: String,
        rows: List<RoutePointRow>,
        fallbackStrides: Double = 0.8
    ): UpPointsModel {
        if (rows.size < 2) {
            throw IllegalArgumentException("分段上报至少需要 2 个点")
        }
        var projected = rows.map { projectCardPoint(it) }
        val first = projected.first()
        val last = projected.last()
        val mileage = last.runMileage - first.runMileage
        val times = last.runTime - first.runTime
        if (mileage < 0.0) {
            throw IllegalArgumentException("批内 runMileage 非单调 (${last.runMileage} < ${first.runMileage})")
        }
        if (times < 0L) {
            throw IllegalArgumentException("批内 runTime 非单调 (${last.runTime} < ${first.runTime})")
        }

        val hasNonZeroStep = projected.any { it.runStep != 0 }
        val stepNumber: Int
        if (hasNonZeroStep) {
            stepNumber = last.runStep - first.runStep
            if (stepNumber < 0) {
                throw IllegalArgumentException("cardPointList runStep 回退（末点 < 首点）")
            }
        } else if (fallbackStrides > 0.0) {
            projected = projected.map { p ->
                val synthesizedStep = floor(p.runMileage / fallbackStrides + 0.5).toInt()
                p.copy(runStep = synthesizedStep)
            }
            stepNumber = projected.last().runStep - projected.first().runStep
        } else {
            throw IllegalArgumentException("点列无累计步数且 strides 非法，无法派生 StepNumber")
        }

        val minutes = times / 60.0
        val speeds = if (times > 0L && mileage > 10.0) minutes / (mileage / 1000.0) else 0.0
        val runSteps = if (minutes > 0.0) stepNumber.toDouble() / minutes else 0.0
        val stridesVal = if (stepNumber != 0) mileage / stepNumber.toDouble() else 0.0

        return UpPointsModel(
            StepNumber = stepNumber,
            a = 0,
            b = null,
            c = null,
            cardPointList = projected,
            crsRunRecordId = recordId,
            mileage = mileage,
            orientationNum = 0,
            runSteps = runSteps,
            schoolId = schoolId,
            simulateNum = 0,
            speeds = speeds,
            strides = stridesVal,
            times = times,
            userName = userName
        )
    }

    @JvmStatic
    @JvmOverloads
    fun buildSplitJson(
        recordId: String,
        userName: String,
        schoolId: String,
        rows: List<RoutePointRow>,
        fallbackStrides: Double = 0.8
    ): String {
        val model = buildSplitModel(recordId, userName, schoolId, rows, fallbackStrides)
        return serializeNullsGson.toJson(model)
    }

    @JvmStatic
    fun formatSysEdition(rawVersion: String?): String {
        val v = rawVersion?.trim().orEmpty()
        if (v.isEmpty()) return ""
        return if (v.startsWith("Android_")) v else "Android_$v"
    }

    /**
     * Builds the P1() body shared by run/isStandard and run/finish.
     * Omits manageList when empty; sets remake = "0|{}".
     */
    @JvmStatic
    fun buildFinishJson(
        recordMileageKm: Double,
        recodeCadence: Double,
        recodePace: Double,
        recodeDislikes: Int,
        manageList: List<ManagePointItem>,
        raRunArea: String,
        raId: String,
        raType: String,
        recordId: String,
        durationSeconds: Int,
        recordStartTime: String,
        deviceName: String,
        sysVersion: String,
        appEdition: String
    ): String {
        val body = LinkedHashMap<String, Any>()
        if (manageList.isNotEmpty()) {
            body["manageList"] = manageList.map { item ->
                linkedMapOf<String, Any>(
                    "point" to item.point,
                    "marked" to item.marked.ifBlank { "Y" },
                    "index" to item.index
                )
            }
        }
        body["recordMileage"] = String.format(Locale.US, "%.2f", recordMileageKm)
        body["recodeCadence"] = recodeCadence.roundToInt().toString()
        body["recodePace"] = String.format(Locale.US, "%.2f", recodePace)
        body["deviceName"] = deviceName
        body["sysEdition"] = formatSysEdition(sysVersion)
        body["appEdition"] = appEdition
        body["raIsStartPoint"] = "Y"
        body["raIsEndPoint"] = "Y"
        body["raRunArea"] = raRunArea
        body["recodeDislikes"] = recodeDislikes.toString()
        body["raId"] = raId
        body["raType"] = raType
        body["id"] = recordId
        body["duration"] = durationSeconds.toString()
        body["recordStartTime"] = recordStartTime
        body["remake"] = "0|{}"
        return compactGson.toJson(body)
    }

    @JvmStatic
    fun buildStartJson(raRunArea: String, raType: String, raId: String): String {
        val body = LinkedHashMap<String, String>()
        if (raRunArea.isNotBlank()) body["raRunArea"] = raRunArea.trim()
        if (raType.isNotBlank()) body["raType"] = raType.trim()
        if (raId.isNotBlank()) body["raId"] = raId.trim()
        return compactGson.toJson(body)
    }

    /**
     * Mirrors APK SportRunMapActivity:4345,4351,4189 threshold rule.
     */
    @JvmStatic
    fun computeUploadBatchSize(passPointNum: Int?, configuredSplitCount: Int): Int {
        if (passPointNum == null || passPointNum <= 0) {
            return max(2, configuredSplitCount)
        }
        return (if (passPointNum < 10) 60 else passPointNum) + 1
    }

    /**
     * Interpolates and caps point mileage at server raSingleMileageMax * 1000.
     */
    @JvmStatic
    fun capPointAtMileage(
        point: RoutePointRow,
        previous: RoutePointRow?,
        capMeters: Double
    ): CapPointResult {
        if (capMeters <= 0.0 || point.runMileage < capMeters) {
            return CapPointResult(point, false)
        }
        if (previous == null && point.runMileage > capMeters) {
            throw IllegalArgumentException("首个轨迹点已超过任务里程上限，无法截取有效终点")
        }
        var cappedLon = point.lon
        var cappedLat = point.lat
        var cappedPointStr = point.point
        if (previous != null && previous.runMileage < capMeters && point.runMileage > capMeters) {
            val denom = point.runMileage - previous.runMileage
            val frac = if (denom > 1e-9) (capMeters - previous.runMileage) / denom else 0.0
            cappedLon = previous.lon + (point.lon - previous.lon) * frac
            cappedLat = previous.lat + (point.lat - previous.lat) * frac
            cappedPointStr = String.format(Locale.US, "%.8f,%.8f", cappedLon, cappedLat)
        }
        val cappedSpeed = if (previous != null) {
            DeformRouteEngine.clientSpeed(
                capMeters - previous.runMileage,
                point.runTime - previous.runTime
            )
        } else {
            point.speed
        }
        return CapPointResult(
            point = point.copy(
                point = cappedPointStr,
                lon = cappedLon,
                lat = cappedLat,
                runMileage = capMeters,
                speed = cappedSpeed
            ),
            reachedCap = true
        )
    }
}
