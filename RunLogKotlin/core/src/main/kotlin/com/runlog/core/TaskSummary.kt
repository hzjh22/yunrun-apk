package com.runlog.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

data class TaskSummary(
    val fileName: String,
    val sourceDir: String,
    val distanceKm: Double,
    val durationSeconds: Int,
    val pace: Double,
    val pointsCount: Int,
    val manageCount: Int
) {
    val distanceText: String get() = "%.2f km".format(distanceKm)
    val durationText: String get() = "${durationSeconds / 60}分${durationSeconds % 60}秒"
    val paceText: String get() = if (pace > 0) "%.2f".format(pace) else "-"
}

object TaskSummaryParser {
    private val mileageRegex = Regex("\"recordMileage\"\\s*:\\s*\"?([0-9.]+)\"?")
    private val durationRegex = Regex("\"duration\"\\s*:\\s*\"?(\\d+)\"?")
    private val paceRegex = Regex("\"recodePace\"\\s*:\\s*\"?([0-9.]+)\"?")
    private val pointRegex = Regex("\"point\"\\s*:")
    private val manageListRegex = Regex("\"manageList\"\\s*:\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL)

    fun parse(fileName: String, sourceDir: String, json: String): TaskSummary {
        try {
            val el = JsonParser.parseString(json.trimStart('\uFEFF'))
            if (el.isJsonObject) {
                val root = el.asJsonObject
                val data = if (root.get("data")?.isJsonObject == true) root.getAsJsonObject("data") else root
                val distance = optDouble(data, "recordMileage")
                val duration = optDouble(data, "duration").toInt()
                val pace = optDouble(data, "recodePace")
                val ptsArr = data.get("pointsList")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?: data.get("pointsArrayList")?.takeIf { it.isJsonArray }?.asJsonArray
                val points = ptsArr?.size() ?: 0
                val manages = data.get("manageList")?.takeIf { it.isJsonArray }?.asJsonArray?.size() ?: 0
                return TaskSummary(fileName, sourceDir, distance, duration, pace, points, manages)
            }
        } catch (_: Exception) {
            // Fall back to regex extraction for truncated/malformed text
        }
        val distance = mileageRegex.find(json)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val duration = durationRegex.find(json)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val pace = paceRegex.find(json)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val points = pointRegex.findAll(json.substringBefore("\"manageList\"")).count()
        val manageBlock = manageListRegex.find(json)?.groupValues?.get(1).orEmpty()
        val manages = pointRegex.findAll(manageBlock).count()
        return TaskSummary(fileName, sourceDir, distance, duration, pace, points, manages)
    }

    private fun optDouble(obj: JsonObject, key: String): Double {
        val el: JsonElement = obj.get(key) ?: return 0.0
        if (el.isJsonNull || !el.isJsonPrimitive) return 0.0
        return el.asString.trim().toDoubleOrNull() ?: 0.0
    }
}
