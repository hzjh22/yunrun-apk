package com.runlog.core.route

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class GeoPoint(
    @JvmField val lon: Double,
    @JvmField val lat: Double
)

/**
 * Single-ring GeoJSON Polygon fence parser and segment-level route validator.
 * Matches _repo_develop/yun_route.py polygon fence rules.
 */
object RouteFenceValidator {

    @JvmStatic
    fun parsePolygonRing(geoJsonText: String): List<GeoPoint> {
        val rootEl: JsonElement = try {
            JsonParser.parseString(geoJsonText.trimStart('\uFEFF'))
        } catch (e: Exception) {
            throw IllegalArgumentException("可跑区域不是合法 JSON: ${e.message}")
        }
        if (!rootEl.isJsonObject) {
            throw IllegalArgumentException("可跑区域必须是 GeoJSON 对象")
        }
        var obj: JsonObject = rootEl.asJsonObject
        val rootType = obj.get("type")?.asString ?: ""
        if (rootType == "FeatureCollection") {
            val features = obj.getAsJsonArray("features")
                ?: throw IllegalArgumentException("可跑区域文件缺少 features")
            if (features.size() != 1 || !features[0].isJsonObject) {
                throw IllegalArgumentException("可跑区域文件只能包含一个 Polygon")
            }
            val geom = features[0].asJsonObject.get("geometry")
            if (geom == null || !geom.isJsonObject) {
                throw IllegalArgumentException("可跑区域文件只能包含一个 Polygon")
            }
            obj = geom.asJsonObject
        } else if (rootType == "Feature") {
            val geom = obj.get("geometry")
            if (geom == null || !geom.isJsonObject) {
                throw IllegalArgumentException("可跑区域 Feature 缺少 geometry")
            }
            obj = geom.asJsonObject
        }

        val geomType = obj.get("type")?.asString ?: ""
        val coords = obj.getAsJsonArray("coordinates")
        if (geomType != "Polygon" || coords == null || coords.size() != 1) {
            throw IllegalArgumentException("可跑区域必须是单环 Polygon；带洞或多区域暂不支持")
        }
        val rawRing = coords[0]
        if (!rawRing.isJsonArray) {
            throw IllegalArgumentException("可跑区域坐标必须是列表")
        }
        val ring = ArrayList<GeoPoint>()
        for (item in rawRing.asJsonArray) {
            if (!item.isJsonArray || item.asJsonArray.size() != 2) {
                throw IllegalArgumentException("可跑区域坐标必须是有限经纬度")
            }
            val arr = item.asJsonArray
            val xEl = arr[0]
            val yEl = arr[1]
            if (!xEl.isJsonPrimitive || !yEl.isJsonPrimitive ||
                xEl.asJsonPrimitive.isBoolean || yEl.asJsonPrimitive.isBoolean ||
                !xEl.asJsonPrimitive.isNumber || !yEl.asJsonPrimitive.isNumber
            ) {
                throw IllegalArgumentException("可跑区域坐标必须是有限经纬度")
            }
            val lon = xEl.asDouble
            val lat = yEl.asDouble
            if (!lon.isFinite() || !lat.isFinite()) {
                throw IllegalArgumentException("可跑区域坐标必须是有限经纬度")
            }
            if (lon < -180.0 || lon > 180.0 || lat < -85.0 || lat > 85.0) {
                throw IllegalArgumentException("可跑区域经纬度超出支持范围")
            }
            val pt = GeoPoint(lon, lat)
            if (ring.isEmpty() || ring.last() != pt) {
                ring.add(pt)
            }
        }
        if (ring.isNotEmpty() && ring.first() == ring.last()) {
            ring.removeAt(ring.size - 1)
        }
        if (ring.size < 3) {
            throw IllegalArgumentException("可跑区域至少需要三个不同顶点")
        }
        if (ring.size > 10000) {
            throw IllegalArgumentException("可跑区域顶点超过 10000 个")
        }

        val x0 = ring[0].lon
        val y0 = ring[0].lat
        var area = 0.0
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            area += (a.lon - x0) * (b.lat - y0) - (b.lon - x0) * (a.lat - y0)
        }
        if (abs(area) < 1e-18) {
            throw IllegalArgumentException("可跑区域多边形面积为零")
        }

        val edges = ArrayList<Pair<GeoPoint, GeoPoint>>(ring.size)
        for (i in ring.indices) {
            edges.add(ring[i] to ring[(i + 1) % ring.size])
        }
        for (i in edges.indices) {
            val (a, b) = edges[i]
            for (j in i + 1 until edges.size) {
                if (j == i + 1 || (i == 0 && j == edges.size - 1)) continue
                val (c, d) = edges[j]
                if (segmentIntersections(a, b, c, d).isNotEmpty()) {
                    throw IllegalArgumentException("可跑区域多边形自交")
                }
            }
        }
        return ring
    }

    @JvmStatic
    fun validateRouteInside(route: List<GeoPoint>, ring: List<GeoPoint>) {
        if (route.isEmpty()) return
        if (route.size == 1) {
            if (!inside(route[0], ring)) {
                throw IllegalArgumentException("生成路线有点或线段超出配置的可跑区域")
            }
            return
        }
        val edges = ArrayList<Pair<GeoPoint, GeoPoint>>(ring.size)
        for (i in ring.indices) {
            edges.add(ring[i] to ring[(i + 1) % ring.size])
        }
        for (idx in 0 until route.size - 1) {
            val a = route[idx]
            val b = route[idx + 1]
            val cuts = sortedSetOf(0.0, 1.0)
            for ((c, d) in edges) {
                cuts.addAll(segmentIntersections(a, b, c, d))
            }
            val cutList = cuts.toList()
            val samples = ArrayList<Double>(cutList.size + 2)
            samples.add(cutList.first())
            for (k in 0 until cutList.size - 1) {
                samples.add((cutList[k] + cutList[k + 1]) / 2.0)
            }
            samples.add(cutList.last())
            for (f in samples) {
                val p = GeoPoint(a.lon + (b.lon - a.lon) * f, a.lat + (b.lat - a.lat) * f)
                if (!inside(p, ring)) {
                    throw IllegalArgumentException("生成路线有点或线段超出配置的可跑区域")
                }
            }
        }
    }

    @JvmStatic
    fun inside(point: GeoPoint, ring: List<GeoPoint>): Boolean {
        val x = point.lon
        val y = point.lat
        var result = false
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            if (onSegment(point, a, b)) return true
            if ((a.lat > y) != (b.lat > y)) {
                val edgeX = a.lon + (y - a.lat) * (b.lon - a.lon) / (b.lat - a.lat)
                if (x < edgeX) {
                    result = !result
                }
            }
        }
        return result
    }

    private fun cross(ax: Double, ay: Double, bx: Double, by: Double): Double {
        return ax * by - ay * bx
    }

    private fun onSegment(p: GeoPoint, a: GeoPoint, b: GeoPoint): Boolean {
        val abx = b.lon - a.lon
        val aby = b.lat - a.lat
        val apx = p.lon - a.lon
        val apy = p.lat - a.lat
        val scale = max(max(abs(abx), abs(aby)), 1e-12)
        return abs(cross(abx, aby, apx, apy)) <= 1e-13 * scale &&
            p.lon >= min(a.lon, b.lon) - 1e-12 &&
            p.lon <= max(a.lon, b.lon) + 1e-12 &&
            p.lat >= min(a.lat, b.lat) - 1e-12 &&
            p.lat <= max(a.lat, b.lat) + 1e-12
    }

    @JvmStatic
    fun segmentIntersections(a: GeoPoint, b: GeoPoint, c: GeoPoint, d: GeoPoint): List<Double> {
        val rx = b.lon - a.lon
        val ry = b.lat - a.lat
        val sx = d.lon - c.lon
        val sy = d.lat - c.lat
        val qax = c.lon - a.lon
        val qay = c.lat - a.lat
        val det = cross(rx, ry, sx, sy)
        if (abs(det) < 1e-20) {
            if (abs(cross(qax, qay, rx, ry)) > 1e-20) {
                return emptyList()
            }
            val rr = rx * rx + ry * ry
            if (rr == 0.0) {
                return if (onSegment(a, c, d)) listOf(0.0) else emptyList()
            }
            val out = ArrayList<Double>()
            for (p in arrayOf(c, d)) {
                if (onSegment(p, a, b)) {
                    val t = ((p.lon - a.lon) * rx + (p.lat - a.lat) * ry) / rr
                    out.add(max(0.0, min(1.0, t)))
                }
            }
            if (out.isNotEmpty()) return out
            for (p in arrayOf(a, b)) {
                if (onSegment(p, c, d)) {
                    out.add(if (onSegment(a, c, d)) 0.0 else 1.0)
                }
            }
            return out
        }
        val t = cross(qax, qay, sx, sy) / det
        val u = cross(qax, qay, rx, ry) / det
        return if (t >= -1e-12 && t <= 1.0 + 1e-12 && u >= -1e-12 && u <= 1.0 + 1e-12) {
            listOf(max(0.0, min(1.0, t)))
        } else {
            emptyList()
        }
    }
}
