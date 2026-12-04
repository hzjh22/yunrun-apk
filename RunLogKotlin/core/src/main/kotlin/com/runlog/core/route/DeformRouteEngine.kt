package com.runlog.core.route

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

data class DeformProfile @JvmOverloads constructor(
    @JvmField val spacingM: Double = 5.5,
    @JvmField val laneSigmaM: Double = 2.8,
    @JvmField val laneTauM: Double = 280.0,
    @JvmField val maxLaneM: Double = 5.0,
    @JvmField val driftSigmaM: Double = 4.2,
    @JvmField val driftTauM: Double = 200.0,
    @JvmField val jumpSigmaM: Double = 14.0,
    @JvmField val jumpRatePerKm: Double = 1.2,
    @JvmField val jumpDecay: Double = 0.90,
    @JvmField val lengthGainPct: Double = 0.03,
    @JvmField val startTrimM: Double = 0.0,
    @JvmField val endTrimM: Double = 0.0
) {
    fun validated(): DeformProfile {
        checkRange("spacing_m", spacingM, 1.0, 50.0)
        checkRange("lane_sigma_m", laneSigmaM, 0.0, 20.0)
        checkRange("lane_tau_m", laneTauM, 10.0, 5000.0)
        checkRange("max_lane_m", maxLaneM, 0.0, 20.0)
        checkRange("drift_sigma_m", driftSigmaM, 0.0, 20.0)
        checkRange("drift_tau_m", driftTauM, 10.0, 5000.0)
        checkRange("jump_sigma_m", jumpSigmaM, 0.0, 60.0)
        checkRange("jump_rate_per_km", jumpRatePerKm, 0.0, 20.0)
        checkRange("jump_decay", jumpDecay, 0.50, 1.0)
        checkRange("length_gain_pct", lengthGainPct, 0.0, 0.5)
        checkRange("start_trim_m", startTrimM, 0.0, 20000.0)
        checkRange("end_trim_m", endTrimM, 0.0, 20000.0)
        return this
    }

    companion object {
        @JvmField
        val STANDARD = DeformProfile()

        @JvmField
        val GENTLE = DeformProfile(
            spacingM = 5.5,
            laneSigmaM = 1.6,
            laneTauM = 280.0,
            maxLaneM = 3.0,
            driftSigmaM = 2.2,
            driftTauM = 220.0,
            jumpSigmaM = 6.0,
            jumpRatePerKm = 0.5,
            jumpDecay = 0.90,
            lengthGainPct = 0.02
        )

        @JvmField
        val BOLD = DeformProfile(
            spacingM = 5.5,
            laneSigmaM = 4.2,
            laneTauM = 260.0,
            maxLaneM = 8.0,
            driftSigmaM = 6.0,
            driftTauM = 180.0,
            jumpSigmaM = 20.0,
            jumpRatePerKm = 2.0,
            jumpDecay = 0.90,
            lengthGainPct = 0.05
        )

        @JvmStatic
        fun byPresetName(name: String?): DeformProfile {
            return when (name?.trim()?.uppercase(Locale.US)) {
                "GENTLE" -> GENTLE
                "BOLD" -> BOLD
                else -> STANDARD
            }
        }

        private fun checkRange(name: String, v: Double, low: Double, high: Double) {
            if (!v.isFinite() || v < low || v > high) {
                throw IllegalArgumentException("$name 必须在 $low～$high 之间")
            }
        }
    }
}

data class DeformConfig @JvmOverloads constructor(
    @JvmField val seed: Long = 31337L,
    @JvmField val sampleSeconds: Int = 2,
    @JvmField val exactDistanceM: Double? = null,
    @JvmField val minDistanceM: Double? = null,
    @JvmField val maxDistanceM: Double? = null,
    @JvmField val basePaceMinKm: Double? = null,
    @JvmField val baseCadenceSpm: Double? = null,
    @JvmField val paceOffsetPct: Double = 0.10,
    @JvmField val cadenceOffsetPct: Double = 0.10,
    @JvmField val lengthOffsetPct: Double = 0.10,
    @JvmField val profile: DeformProfile = DeformProfile.STANDARD,
    @JvmField val coordinateSystem: String = "GCJ-02"
)

data class ManagePointItem(
    @JvmField val point: String,
    @JvmField val marked: String = "Y",
    @JvmField val index: Int = 0
)

data class SourceRouteData(
    @JvmField val points: List<GeoPoint>,
    @JvmField val lengthM: Double,
    @JvmField val paceMinKm: Double?,
    @JvmField val cadenceSpm: Double?,
    @JvmField val manageList: List<ManagePointItem>,
    @JvmField val raId: String = "",
    @JvmField val raType: String = "",
    @JvmField val raRunArea: String = "",
    @JvmField val schoolId: String = ""
)

data class RoutePointRow(
    @JvmField val point: String,
    @JvmField val lon: Double,
    @JvmField val lat: Double,
    @JvmField val runMileage: Double,
    @JvmField val runTime: Long,
    @JvmField val runStep: Int,
    @JvmField val speed: String,
    @JvmField val runStatus: String = "1",
    @JvmField val isFence: String = "Y",
    @JvmField val isRunMock: String = "0",
    @JvmField val ts: String = "0"
)

data class RoutePreviewResult(
    @JvmField val scheme: String,
    @JvmField val sourceTitle: String,
    @JvmField val coordinateSystem: String,
    @JvmField val refPoints: List<GeoPoint>,
    @JvmField val sendPoints: List<GeoPoint>,
    @JvmField val managePoints: List<ManagePointItem>,
    @JvmField val fencePoints: List<GeoPoint>,
    @JvmField val rows: List<RoutePointRow>,
    @JvmField val refLengthKm: Double,
    @JvmField val refPaceMinKm: Double?,
    @JvmField val refCadenceSpm: Double?,
    @JvmField val sendLengthKm: Double,
    @JvmField val sendPaceMinKm: Double,
    @JvmField val sendCadenceSpm: Double,
    @JvmField val durationSeconds: Int,
    @JvmField val intervalSeconds: Int,
    @JvmField val stepMeters: Double,
    @JvmField val geometryChordKm: Double,
    @JvmField val seedUsed: Long,
    @JvmField val attempt: Int,
    @JvmField val attemptsLimit: Int,
    @JvmField val minDistanceM: Double?,
    @JvmField val maxDistanceM: Double?,
    @JvmField val taskJson: String,
    @JvmField val fingerprint: String
) {
    fun shortFingerprint(): String = if (fingerprint.length > 8) fingerprint.take(8) else fingerprint
}

/**
 * Pure Kotlin port of _repo_develop/yun_route.py (deform synthesis + replay preview).
 */
object DeformRouteEngine {
    const val EARTH_M = 111320.0
    const val MAX_ATTEMPTS = 5
    const val SANE_CADENCE_MIN = 110.0
    const val SANE_CADENCE_MAX = 220.0

    private val gson = GsonBuilder().disableHtmlEscaping().create()

    @JvmStatic
    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val lon1 = Math.toRadians(a.lon)
        val lat1 = Math.toRadians(a.lat)
        val lon2 = Math.toRadians(b.lon)
        val lat2 = Math.toRadians(b.lat)
        val dLat = (lat2 - lat1) / 2.0
        val dLon = (lon2 - lon1) / 2.0
        val h = sin(dLat) * sin(dLat) + cos(lat1) * cos(lat2) * sin(dLon) * sin(dLon)
        return 12742000.0 * asin(min(1.0, sqrt(max(0.0, h))))
    }

    @JvmStatic
    fun cumulativeMeters(points: List<GeoPoint>): DoubleArray {
        val out = DoubleArray(points.size)
        for (i in 1 until points.size) {
            out[i] = out[i - 1] + distanceMeters(points[i - 1], points[i])
        }
        return out
    }

    @JvmStatic
    fun clientSpeed(meters: Double, seconds: Long): String {
        if (meters <= 0.0 || seconds <= 0L) return "0.0"
        val pace = (seconds / 60.0) / (meters / 1000.0)
        val clamped = min(900.0, max(1.0, pace))
        return String.format(Locale.US, "%.2f", clamped)
    }

    @JvmStatic
    fun extractSource(rawJson: String): SourceRouteData {
        val el: JsonElement = try {
            JsonParser.parseString(rawJson.trimStart('\uFEFF'))
        } catch (e: Exception) {
            throw IllegalArgumentException("来源文件不是合法 JSON: ${e.message}")
        }

        val rawCoords = ArrayList<Pair<Double, Double>>()
        var rowsArray: JsonArray? = null
        var dataObj: JsonObject? = null

        if (el.isJsonArray) {
            readCoordArray(el.asJsonArray, rawCoords)
        } else if (el.isJsonObject) {
            val obj = el.asJsonObject
            val dataEl = obj.get("data")
            val topPts = obj.get("pointsList")
            if (dataEl != null && dataEl.isJsonObject && dataEl.asJsonObject.get("pointsList")?.isJsonArray == true) {
                dataObj = dataEl.asJsonObject
                rowsArray = dataObj.getAsJsonArray("pointsList")
            } else if (topPts != null && topPts.isJsonArray) {
                dataObj = obj
                rowsArray = topPts.asJsonArray
            }
            if (rowsArray != null) {
                for (item in rowsArray) {
                    if (!item.isJsonObject) throw IllegalArgumentException("tasklist pointsList 中存在非法 point")
                    val text = item.asJsonObject.get("point")?.asString
                        ?: throw IllegalArgumentException("tasklist pointsList 中存在非法 point")
                    val parts = text.split(",")
                    if (parts.size != 2) throw IllegalArgumentException("tasklist pointsList 中存在非法 point")
                    val lon = parts[0].trim().toDoubleOrNull()
                        ?: throw IllegalArgumentException("存在非法经纬度")
                    val lat = parts[1].trim().toDoubleOrNull()
                        ?: throw IllegalArgumentException("存在非法经纬度")
                    rawCoords.add(lon to lat)
                }
            } else {
                var geo: JsonObject = obj
                val t = obj.get("type")?.asString ?: ""
                if (t == "FeatureCollection") {
                    val features = obj.getAsJsonArray("features")
                    if (features == null || features.size() != 1 || !features[0].isJsonObject) {
                        throw IllegalArgumentException("GeoJSON FeatureCollection 必须只有一条线")
                    }
                    val g = features[0].asJsonObject.get("geometry")
                    geo = if (g != null && g.isJsonObject) g.asJsonObject else JsonObject()
                } else if (t == "Feature") {
                    val g = obj.get("geometry")
                    geo = if (g != null && g.isJsonObject) g.asJsonObject else JsonObject()
                }
                if (geo.get("type")?.asString != "LineString") {
                    throw IllegalArgumentException("无法识别输入：需要 tasklist、GeoJSON LineString 或坐标列表")
                }
                val coords = geo.getAsJsonArray("coordinates")
                    ?: throw IllegalArgumentException("GeoJSON LineString 缺少 coordinates")
                readCoordArray(coords, rawCoords)
            }
        } else {
            throw IllegalArgumentException("输入必须是 JSON 对象或坐标列表")
        }

        val deduped = ArrayList<GeoPoint>(rawCoords.size)
        for ((lon, lat) in rawCoords) {
            if (!lon.isFinite() || !lat.isFinite() || lon < -180.0 || lon > 180.0 || lat < -85.0 || lat > 85.0) {
                throw IllegalArgumentException("存在非法经纬度")
            }
            val pt = GeoPoint(lon, lat)
            if (deduped.isEmpty() || distanceMeters(deduped.last(), pt) > 0.01) {
                deduped.add(pt)
            }
        }
        if (deduped.size < 8) {
            throw IllegalArgumentException("有效轨迹点少于 8 个")
        }
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        for (p in deduped) {
            minLon = min(minLon, p.lon)
            maxLon = max(maxLon, p.lon)
            minLat = min(minLat, p.lat)
            maxLat = max(maxLat, p.lat)
        }
        if (maxLon - minLon > 0.5 || maxLat - minLat > 0.5) {
            throw IllegalArgumentException("仅支持局部校园几何，经纬度跨度不能超过 0.5 度")
        }

        var lengthM: Double? = null
        var paceMinKm: Double? = null
        var cadenceSpm: Double? = null

        if (rowsArray != null && rowsArray.size() >= 2) {
            try {
                val first = rowsArray[0].asJsonObject
                val last = rowsArray[rowsArray.size() - 1].asJsonObject
                val m0 = first.get("runMileage")?.asDouble
                val m1 = last.get("runMileage")?.asDouble
                val t0 = first.get("runTime")?.asDouble
                val t1 = last.get("runTime")?.asDouble
                val s0 = first.get("runStep")?.asDouble ?: 0.0
                val s1 = last.get("runStep")?.asDouble ?: 0.0
                if (m0 != null && m1 != null && t0 != null && t1 != null) {
                    val spanM = m1 - m0
                    val spanS = t1 - t0
                    if (spanM > 0.0) {
                        lengthM = spanM
                        if (spanS > 0.0) {
                            val pace = (spanS / 60.0) / (spanM / 1000.0)
                            if (pace in 2.0..30.0) {
                                paceMinKm = pace
                            }
                            val stepSpan = s1 - s0
                            val cad = if (stepSpan > 0.0) stepSpan * 60.0 / spanS else 0.0
                            if (cad in SANE_CADENCE_MIN..SANE_CADENCE_MAX) {
                                cadenceSpm = cad
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // fall back to geometric length
            }
        }
        if (lengthM == null) {
            lengthM = cumulativeMeters(deduped).last()
        }

        val manageList = ArrayList<ManagePointItem>()
        val manageArr = dataObj?.getAsJsonArray("manageList")
        if (manageArr != null) {
            for (item in manageArr) {
                if (!item.isJsonObject) continue
                val mo = item.asJsonObject
                val pt = mo.get("point")?.asString?.trim().orEmpty()
                if (pt.isEmpty()) continue
                val marked = mo.get("marked")?.asString?.trim().orEmpty().ifEmpty { "Y" }
                val idx = mo.get("index")?.asInt ?: manageList.size
                manageList.add(ManagePointItem(pt, marked, idx))
            }
        }

        val raId = firstNonBlank(dataObj, "raId", "runAreaId", "recordRaId")
        val raType = firstNonBlank(dataObj, "raType", "recordRaType")
        val raRunArea = firstNonBlank(dataObj, "raRunArea", "runArea", "recordRunArea")
        val schoolId = firstNonBlank(dataObj, "schoolId")

        return SourceRouteData(
            points = deduped,
            lengthM = lengthM,
            paceMinKm = paceMinKm,
            cadenceSpm = cadenceSpm,
            manageList = manageList,
            raId = raId,
            raType = raType,
            raRunArea = raRunArea,
            schoolId = schoolId
        )
    }

    @JvmStatic
    @JvmOverloads
    fun deformPoints(
        points: List<GeoPoint>,
        seed: Long = 31337L,
        profile: DeformProfile = DeformProfile.STANDARD
    ): List<GeoPoint> {
        val cfg = profile.validated()
        val base = resample(points, cfg.spacingM, cfg.startTrimM, cfg.endTrimM)
        val (fwd, inv) = localProjection(base)
        val xy = base.map(fwd)
        val ss = cumulativeXY(xy)

        val rng = Random(seed xor 0x8FFFL)
        val lane = ouDistance(rng, ss, cfg.laneTauM, cfg.laneSigmaM)
        val dx = ouDistance(rng, ss, cfg.driftTauM, cfg.driftSigmaM)
        val dy = ouDistance(rng, ss, cfg.driftTauM, cfg.driftSigmaM)

        val jumpPPerM = max(0.0, cfg.jumpRatePerKm) / 1000.0
        var jx = 0.0
        var jy = 0.0
        val compX = DoubleArray(xy.size)
        val compY = DoubleArray(xy.size)
        var prevS = ss[0]

        for (i in xy.indices) {
            val (_, nrm) = tangentNormal(xy, i)
            val laneI = max(-cfg.maxLaneM, min(cfg.maxLaneM, lane[i]))
            val s = ss[i]
            val ds = max(0.0, s - prevS)
            prevS = s
            if (cfg.jumpSigmaM > 0.0 && rng.nextDouble() < (1.0 - exp(-jumpPPerM * ds))) {
                val ang = rng.nextDouble() * 2.0 * PI
                val mag = abs(rng.nextGaussian() * cfg.jumpSigmaM)
                jx += mag * cos(ang)
                jy += mag * sin(ang)
            }
            jx *= cfg.jumpDecay
            jy *= cfg.jumpDecay
            compX[i] = nrm.first * laneI + dx[i] + jx
            compY[i] = nrm.second * laneI + dy[i] + jy
        }

        fun candidate(scale: Double): List<Pair<Double, Double>> {
            return xy.indices.map { idx ->
                (xy[idx].first + compX[idx] * scale) to (xy[idx].second + compY[idx] * scale)
            }
        }

        val gain = max(0.0, cfg.lengthGainPct)
        var scale = 1.0
        if (gain > 0.0 && xy.size > 2) {
            val sourceXy = points.map(fwd)
            var originalLen = 0.0
            for (i in 1 until sourceXy.size) {
                originalLen += hypot(sourceXy[i].first - sourceXy[i - 1].first, sourceXy[i].second - sourceXy[i - 1].second)
            }
            val targetLen = originalLen * (1.0 + gain)
            var lo = 0.0
            var hi = 3.0
            for (iter in 0 until 24) {
                val mid = (lo + hi) / 2.0
                val test = candidate(mid)
                var length = 0.0
                for (i in 1 until test.size) {
                    length += hypot(test[i].first - test[i - 1].first, test[i].second - test[i - 1].second)
                }
                if (length < targetLen) {
                    lo = mid
                } else {
                    hi = mid
                }
            }
            scale = (lo + hi) / 2.0
        }

        return candidate(scale).map { q ->
            val p = inv(q)
            GeoPoint(round8(p.lon), round8(p.lat))
        }
    }

    @JvmStatic
    @JvmOverloads
    fun generateDeformRoute(
        sourceJson: String,
        sourceTitle: String,
        config: DeformConfig,
        fenceGeoJson: String? = null
    ): RoutePreviewResult {
        if (config.coordinateSystem != "GCJ-02" && config.coordinateSystem != "WGS84") {
            throw IllegalArgumentException("必须明确 coordinate_system 为 GCJ-02 或 WGS84；本工具不转换坐标系")
        }
        if (config.sampleSeconds !in 1..5) {
            throw IllegalArgumentException("sample_seconds 必须在 1～5 之间且为整数")
        }
        checkFiniteRange("pace_offset_pct", config.paceOffsetPct, 0.0, 0.5)
        checkFiniteRange("cadence_offset_pct", config.cadenceOffsetPct, 0.0, 0.5)
        checkFiniteRange("length_offset_pct", config.lengthOffsetPct, 0.0, 0.5)
        val profile = config.profile.validated()

        val exact = config.exactDistanceM?.also { checkFiniteRange("distance_m", it, 10.0, 50000.0) }
        val low = config.minDistanceM?.also { checkFiniteRange("min_distance_m", it, 10.0, 50000.0) }
        val high = config.maxDistanceM?.also { checkFiniteRange("max_distance_m", it, 10.0, 50000.0) }
        if (low != null && high != null && low > high) {
            throw IllegalArgumentException("min_distance_m 不能大于 max_distance_m")
        }
        if (exact != null && ((low != null && exact < low) || (high != null && exact > high))) {
            throw IllegalArgumentException("distance_m=${exact.roundToInt()} 不在给定里程区间 [${low ?: "-"}, ${high ?: "-"}] 内")
        }

        val ring: List<GeoPoint>? = if (!fenceGeoJson.isNullOrBlank()) {
            RouteFenceValidator.parsePolygonRing(fenceGeoJson)
        } else {
            null
        }

        val source = extractSource(sourceJson)
        val basePace = (config.basePaceMinKm ?: source.paceMinKm ?: 6.0).also {
            checkFiniteRange("pace_min_km", it, 2.0, 30.0)
        }
        val baseCadence = (config.baseCadenceSpm ?: source.cadenceSpm ?: 160.0).also {
            checkFiniteRange("cadence_spm", it, 1.0, 350.0)
        }

        val drawing = exact == null && (config.lengthOffsetPct > 0.0 || low != null || high != null)
        val attempts = if (drawing) MAX_ATTEMPTS else 1
        var lastError = ""

        for (attempt in 1..attempts) {
            val seed = config.seed + (attempt - 1).toLong() * 1000003L
            val mix = config.seed xor (attempt.toLong() * -7046029254386353131L)
            val drawRng = Random(mix)

            val factor = if (exact != null) {
                1.0
            } else {
                1.0 + uniform(drawRng, -config.lengthOffsetPct, config.lengthOffsetPct)
            }
            val target = exact ?: (floor((source.lengthM * factor) * 1000.0 + 0.5) / 1000.0)
            val pace = basePace * (1.0 + uniform(drawRng, -config.paceOffsetPct, config.paceOffsetPct))
            val cadence = baseCadence * (1.0 + uniform(drawRng, -config.cadenceOffsetPct, config.cadenceOffsetPct))

            val gain = min(0.5, max(0.0, factor - 1.0) + (if (factor > 1.0) 0.01 else 0.0))
            val attemptProfile = profile.copy(lengthGainPct = gain)
            val route = deformPoints(source.points, seed, attemptProfile)
            val lengths = cumulativeMeters(route)
            val available = lengths.last()

            if (target > available) {
                lastError = String.format(
                    Locale.US,
                    "目标 %.1f 米超过生成几何可用长度 %.1f 米（形变后可用长度）",
                    target, available
                )
                continue
            }
            if (low != null && target < low) {
                lastError = String.format(Locale.US, "抽到总里程 %.1f 米低于下限 %.0f 米", target, low)
                continue
            }
            if (high != null && target > high) {
                lastError = String.format(Locale.US, "抽到总里程 %.1f 米高于上限 %.0f 米", target, high)
                continue
            }

            val interval = config.sampleSeconds
            val speedMps = 1000.0 / (pace * 60.0)
            val n = max(1, (target / (interval * speedMps)).roundToInt())
            val stepM = target / n.toDouble()
            val duration = n * interval
            val sampled = ArrayList<GeoPoint>(n + 1)
            val mileage = DoubleArray(n + 1)
            for (i in 0..n) {
                val m = i * stepM
                mileage[i] = m
                sampled.add(positionAt(route, lengths, m))
            }
            if (ring != null) {
                RouteFenceValidator.validateRouteInside(sampled, ring)
            }

            val effectivePace = (duration / 60.0) / (target / 1000.0)
            val speedText = clientSpeed(stepM, interval.toLong())
            val rows = ArrayList<RoutePointRow>(n + 1)
            for (i in 0..n) {
                val t = (i * interval).toLong()
                val p = sampled[i]
                val step = (t * cadence / 60.0).roundToInt()
                rows.add(
                    RoutePointRow(
                        point = String.format(Locale.US, "%.8f,%.8f", p.lon, p.lat),
                        lon = p.lon,
                        lat = p.lat,
                        runMileage = mileage[i],
                        runTime = t,
                        runStep = step,
                        speed = if (i > 0) speedText else "0.0",
                        runStatus = "1",
                        isFence = "Y",
                        isRunMock = "0",
                        ts = "0"
                    )
                )
            }
            val effectiveCadence = rows.last().runStep * 60.0 / duration.toDouble()
            val chordM = cumulativeMeters(sampled).last()
            val taskJson = serializeTaskJson(
                rows = rows,
                duration = duration,
                recordMileageKm = target / 1000.0,
                recodeCadence = effectiveCadence,
                recodePace = effectivePace,
                manageList = emptyList(),
                source = source,
                metadata = buildMetadataMap(
                    sourceTitle = sourceTitle,
                    coordinateSystem = config.coordinateSystem,
                    seed = seed,
                    sourceLengthM = source.lengthM,
                    sourcePace = source.paceMinKm,
                    sourceCadence = source.cadenceSpm,
                    effectivePace = effectivePace,
                    cadenceSpm = cadence,
                    interval = interval,
                    stepM = stepM,
                    targetM = target,
                    chordM = chordM,
                    attempt = attempt,
                    low = low,
                    high = high,
                    profile = profile
                )
            )
            return RoutePreviewResult(
                scheme = "DEFORM",
                sourceTitle = sourceTitle,
                coordinateSystem = config.coordinateSystem,
                refPoints = source.points,
                sendPoints = sampled,
                managePoints = emptyList(),
                fencePoints = ring ?: emptyList(),
                rows = rows,
                refLengthKm = source.lengthM / 1000.0,
                refPaceMinKm = source.paceMinKm,
                refCadenceSpm = source.cadenceSpm,
                sendLengthKm = target / 1000.0,
                sendPaceMinKm = effectivePace,
                sendCadenceSpm = effectiveCadence,
                durationSeconds = duration,
                intervalSeconds = interval,
                stepMeters = stepM,
                geometryChordKm = chordM / 1000.0,
                seedUsed = seed,
                attempt = attempt,
                attemptsLimit = MAX_ATTEMPTS,
                minDistanceM = low,
                maxDistanceM = high,
                taskJson = taskJson,
                fingerprint = sha256(taskJson)
            )
        }

        if (attempts == 1) {
            throw IllegalArgumentException(lastError.ifEmpty { "目标里程无法生成" })
        }
        val span = source.lengthM * config.lengthOffsetPct
        val minReach = source.lengthM - span
        val maxReach = source.lengthM + span
        val hint = StringBuilder()
        hint.append(
            String.format(
                Locale.US,
                "来源总里程 %.0f 米 ±%.0f%% = [%.0f, %.0f] 米",
                source.lengthM, config.lengthOffsetPct * 100.0, minReach, maxReach
            )
        )
        if (low != null && high != null && span > 0.0) {
            val overlap = max(0.0, min(high, maxReach) - max(low, minReach))
            val pct = overlap / (2.0 * span) * 100.0
            hint.append(String.format(Locale.US, "，与区间交集约占 %.0f%%", pct))
        }
        if (low == null && high == null) {
            throw IllegalArgumentException("连续 $attempts 次尝试均未生成足够长度的轨迹（最后一次：$lastError）。$hint；可调大长度抽签或改 seed")
        }
        throw IllegalArgumentException(
            "连续 $attempts 次重抽都没能落在给定里程区间 [${low?.roundToInt() ?: "-"}, ${high?.roundToInt() ?: "-"}] 内（最后一次：$lastError）。$hint；可放宽区间、换来源表、改 seed，或用精确里程指定"
        )
    }

    @JvmStatic
    @JvmOverloads
    fun buildReplayRoute(
        sourceJson: String,
        sourceTitle: String,
        fenceGeoJson: String? = null
    ): RoutePreviewResult {
        val el = JsonParser.parseString(sourceJson.trimStart('\uFEFF'))
        if (!el.isJsonObject) {
            throw IllegalArgumentException("打表回放仅支持 tasklist JSON 对象")
        }
        val rootObj = el.asJsonObject
        val dataObj = if (rootObj.get("data")?.isJsonObject == true) rootObj.getAsJsonObject("data") else rootObj
        val rawRows = dataObj.getAsJsonArray("pointsList")
            ?: throw IllegalArgumentException("tasklist 缺少 pointsList")
        if (rawRows.size() < 2) {
            throw IllegalArgumentException("打表任务至少需要两个轨迹点")
        }

        val source = extractSource(sourceJson)
        val rows = ArrayList<RoutePointRow>(rawRows.size())
        val pts = ArrayList<GeoPoint>(rawRows.size())
        for (item in rawRows) {
            val ro = item.asJsonObject
            val ptStr = ro.get("point")?.asString?.trim().orEmpty()
            val parts = ptStr.split(",")
            if (parts.size != 2) throw IllegalArgumentException("非法轨迹点: $ptStr")
            val lon = parts[0].trim().toDouble()
            val lat = parts[1].trim().toDouble()
            val gp = GeoPoint(lon, lat)
            pts.add(gp)
            rows.add(
                RoutePointRow(
                    point = ptStr,
                    lon = lon,
                    lat = lat,
                    runMileage = ro.get("runMileage")?.asDouble ?: 0.0,
                    runTime = ro.get("runTime")?.asLong ?: 0L,
                    runStep = ro.get("runStep")?.asInt ?: 0,
                    speed = ro.get("speed")?.asString ?: "0.0",
                    runStatus = ro.get("runStatus")?.asString ?: "1",
                    isFence = ro.get("isFence")?.asString ?: "Y",
                    isRunMock = ro.get("isRunMock")?.asString ?: if (ro.get("isMock")?.asBoolean == true) "1" else "0",
                    ts = ro.get("ts")?.asString ?: "0"
                )
            )
        }
        val duration = dataObj.get("duration")?.asInt
            ?: rows.last().runTime.toInt().coerceAtLeast(1)
        val mileageKmRaw = dataObj.get("recordMileage")?.asDouble ?: (rows.last().runMileage / 1000.0)
        val mileageKm = if (mileageKmRaw > 100.0) mileageKmRaw / 1000.0 else mileageKmRaw
        val pace = dataObj.get("recodePace")?.asDouble
            ?: if (mileageKm > 0.0) (duration / 60.0) / mileageKm else 6.0
        val cadence = dataObj.get("recodeCadence")?.asDouble
            ?: if (rows.last().runStep > 0 && duration > 0) rows.last().runStep * 60.0 / duration else 160.0
        val chordKm = cumulativeMeters(pts).last() / 1000.0
        val avgInterval = if (rows.size > 1) max(1, (duration.toDouble() / (rows.size - 1)).roundToInt()) else 1
        val avgStepM = if (rows.size > 1) (mileageKm * 1000.0) / (rows.size - 1) else 0.0

        val ring = if (!fenceGeoJson.isNullOrBlank()) {
            RouteFenceValidator.parsePolygonRing(fenceGeoJson)
        } else {
            emptyList()
        }

        return RoutePreviewResult(
            scheme = "REPLAY",
            sourceTitle = sourceTitle,
            coordinateSystem = "GCJ-02",
            refPoints = source.points,
            sendPoints = pts,
            managePoints = source.manageList,
            fencePoints = ring,
            rows = rows,
            refLengthKm = mileageKm,
            refPaceMinKm = pace,
            refCadenceSpm = cadence,
            sendLengthKm = mileageKm,
            sendPaceMinKm = pace,
            sendCadenceSpm = cadence,
            durationSeconds = duration,
            intervalSeconds = avgInterval,
            stepMeters = avgStepM,
            geometryChordKm = chordKm,
            seedUsed = 0L,
            attempt = 1,
            attemptsLimit = 1,
            minDistanceM = null,
            maxDistanceM = null,
            taskJson = sourceJson,
            fingerprint = sha256(sourceJson)
        )
    }

    private fun readCoordArray(arr: JsonArray, out: MutableList<Pair<Double, Double>>) {
        for (item in arr) {
            if (!item.isJsonArray || item.asJsonArray.size() < 2) {
                throw IllegalArgumentException("坐标必须为 [经度, 纬度]")
            }
            val pair = item.asJsonArray
            val lon = pair[0].asDouble
            val lat = pair[1].asDouble
            out.add(lon to lat)
        }
    }

    private fun localProjection(
        points: List<GeoPoint>
    ): Pair<(GeoPoint) -> Pair<Double, Double>, (Pair<Double, Double>) -> GeoPoint> {
        val lat0 = points.sumOf { it.lat } / points.size.toDouble()
        val origin = points[0]
        val sx = EARTH_M * cos(Math.toRadians(lat0))
        val sy = EARTH_M
        val fwd: (GeoPoint) -> Pair<Double, Double> = { p ->
            ((p.lon - origin.lon) * sx) to ((p.lat - origin.lat) * sy)
        }
        val inv: (Pair<Double, Double>) -> GeoPoint = { p ->
            GeoPoint(p.first / sx + origin.lon, p.second / sy + origin.lat)
        }
        return fwd to inv
    }

    private fun cumulativeXY(points: List<Pair<Double, Double>>): DoubleArray {
        val out = DoubleArray(points.size)
        for (i in 1 until points.size) {
            out[i] = out[i - 1] + hypot(points[i].first - points[i - 1].first, points[i].second - points[i - 1].second)
        }
        return out
    }

    private fun pointAtXY(points: List<Pair<Double, Double>>, lengths: DoubleArray, s: Double): Pair<Double, Double> {
        if (s <= 0.0) return points.first()
        if (s >= lengths.last()) return points.last()
        var lo = 1
        var hi = lengths.size - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (lengths[mid] < s) lo = mid + 1 else hi = mid
        }
        val j = max(1, min(points.size - 1, lo))
        val a = points[j - 1]
        val b = points[j]
        val den = lengths[j] - lengths[j - 1]
        val f = if (den <= 1e-12) 0.0 else (s - lengths[j - 1]) / den
        return (a.first + (b.first - a.first) * f) to (a.second + (b.second - a.second) * f)
    }

    private fun resample(
        points: List<GeoPoint>,
        spacingM: Double,
        startTrimM: Double,
        endTrimM: Double
    ): List<GeoPoint> {
        val (fwd, inv) = localProjection(points)
        val xy = points.map(fwd)
        val lengths = cumulativeXY(xy)
        val lo = max(0.0, startTrimM)
        val hi = max(lo, lengths.last() - max(0.0, endTrimM))
        if (hi - lo < max(20.0, spacingM * 4.0)) {
            throw IllegalArgumentException("裁剪后轨迹过短")
        }
        val n = max(8, floor((hi - lo) / spacingM).toInt() + 1)
        return (0 until n).map { i ->
            val s = lo + (hi - lo) * i.toDouble() / (n - 1).toDouble()
            inv(pointAtXY(xy, lengths, s))
        }
    }

    private fun tangentNormal(
        xy: List<Pair<Double, Double>>,
        i: Int
    ): Pair<Pair<Double, Double>, Pair<Double, Double>> {
        var a = xy[max(0, i - 2)]
        var b = xy[min(xy.size - 1, i + 2)]
        var dx = b.first - a.first
        var dy = b.second - a.second
        var n = hypot(dx, dy)
        if (n < 1e-9) {
            a = xy[max(0, i - 1)]
            b = xy[min(xy.size - 1, i + 1)]
            dx = b.first - a.first
            dy = b.second - a.second
            n = hypot(dx, dy)
        }
        if (n < 1e-9) {
            return (1.0 to 0.0) to (0.0 to 1.0)
        }
        val tx = dx / n
        val ty = dy / n
        return (tx to ty) to (-ty to tx)
    }

    private fun ouDistance(rng: Random, sValues: DoubleArray, tauM: Double, sigmaM: Double): DoubleArray {
        val out = DoubleArray(sValues.size)
        if (sigmaM <= 0.0) return out
        var x = 0.0
        var prev = sValues[0]
        for (i in sValues.indices) {
            val s = sValues[i]
            val ds = max(0.0, s - prev)
            prev = s
            val phi = exp(-ds / max(tauM, 1e-6))
            val step = sigmaM * sqrt(max(0.0, 1.0 - phi * phi))
            x = phi * x + rng.nextGaussian() * step
            out[i] = x
        }
        return out
    }

    private fun positionAt(route: List<GeoPoint>, lengths: DoubleArray, meters: Double): GeoPoint {
        if (meters <= 0.0) return route.first()
        if (meters >= lengths.last()) return route.last()
        var lo = 1
        var hi = lengths.size - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (lengths[mid] < meters) lo = mid + 1 else hi = mid
        }
        val j = min(route.size - 1, max(1, lo))
        val a = route[j - 1]
        val b = route[j]
        val den = lengths[j] - lengths[j - 1]
        val f = if (den <= 1e-12) 0.0 else (meters - lengths[j - 1]) / den
        return GeoPoint(round8(a.lon + (b.lon - a.lon) * f), round8(a.lat + (b.lat - a.lat) * f))
    }

    private fun buildMetadataMap(
        sourceTitle: String,
        coordinateSystem: String,
        seed: Long,
        sourceLengthM: Double,
        sourcePace: Double?,
        sourceCadence: Double?,
        effectivePace: Double,
        cadenceSpm: Double,
        interval: Int,
        stepM: Double,
        targetM: Double,
        chordM: Double,
        attempt: Int,
        low: Double?,
        high: Double?,
        profile: DeformProfile
    ): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["synthetic"] = true
        m["engine"] = "deform"
        m["coordinate_system"] = coordinateSystem
        m["seed"] = seed
        m["source"] = sourceTitle
        m["source_length_m"] = round3(sourceLengthM)
        m["source_pace_min_km"] = sourcePace?.let { round3(it) }
        m["source_cadence_spm"] = sourceCadence?.let { round3(it) }
        m["pace_min_km"] = round3(effectivePace)
        m["cadence_spm"] = cadenceSpm
        m["interval_s"] = interval
        m["step_m"] = round6(stepM)
        m["target_m"] = targetM
        m["geometry_chord_m"] = round3(chordM)
        m["attempt"] = attempt
        m["attempts_limit"] = MAX_ATTEMPTS
        m["distance_window_m"] = if (low != null || high != null) listOf(low, high) else null
        m["geometry_spacing_m"] = profile.spacingM
        m["server_verified"] = false
        return m
    }

    private fun serializeTaskJson(
        rows: List<RoutePointRow>,
        duration: Int,
        recordMileageKm: Double,
        recodeCadence: Double,
        recodePace: Double,
        manageList: List<ManagePointItem>,
        source: SourceRouteData,
        metadata: Map<String, Any?>
    ): String {
        val data = LinkedHashMap<String, Any?>()
        data["pointsList"] = rows.map { r ->
            linkedMapOf<String, Any>(
                "point" to r.point,
                "runMileage" to r.runMileage,
                "runTime" to r.runTime,
                "runStep" to r.runStep,
                "speed" to r.speed,
                "runStatus" to r.runStatus,
                "isFence" to r.isFence,
                "isRunMock" to r.isRunMock,
                "ts" to r.ts
            )
        }
        data["duration"] = duration
        data["recordMileage"] = recordMileageKm
        data["recodeCadence"] = recodeCadence
        data["recodePace"] = recodePace
        data["recodeDislikes"] = manageList.size
        data["manageList"] = manageList.map {
            linkedMapOf("point" to it.point, "marked" to it.marked, "index" to it.index)
        }
        if (source.raId.isNotEmpty()) data["raId"] = source.raId
        if (source.raType.isNotEmpty()) data["raType"] = source.raType
        if (source.raRunArea.isNotEmpty()) data["raRunArea"] = source.raRunArea
        if (source.schoolId.isNotEmpty()) data["schoolId"] = source.schoolId

        val root = linkedMapOf<String, Any>(
            "code" to 200,
            "metadata" to metadata,
            "data" to data
        )
        return gson.toJson(root)
    }

    private fun firstNonBlank(obj: JsonObject?, vararg keys: String): String {
        if (obj == null) return ""
        for (k in keys) {
            val el = obj.get(k)
            if (el != null && !el.isJsonNull) {
                val s = el.asString.trim()
                if (s.isNotEmpty()) return s
            }
        }
        return ""
    }

    private fun checkFiniteRange(name: String, value: Double, low: Double, high: Double) {
        if (!value.isFinite() || value < low || value > high) {
            throw IllegalArgumentException("$name 必须在 $low～$high 之间")
        }
    }

    private fun uniform(rng: Random, low: Double, high: Double): Double {
        return low + (high - low) * rng.nextDouble()
    }

    private fun round3(v: Double): Double = (v * 1000.0).roundToLong() / 1000.0
    private fun round6(v: Double): Double = (v * 1000000.0).roundToLong() / 1000000.0
    private fun round8(v: Double): Double = (v * 100000000.0).roundToLong() / 100000000.0

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xff))
        return sb.toString()
    }
}
