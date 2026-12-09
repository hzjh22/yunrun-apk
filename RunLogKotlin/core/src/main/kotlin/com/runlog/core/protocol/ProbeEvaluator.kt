package com.runlog.core.protocol

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.runlog.core.route.RoutePreviewResult
import java.util.Locale

data class SchoolEntry(
    @JvmField val schoolId: String,
    @JvmField val schoolName: String,
    @JvmField val schoolUrl: String
)

data class HomeTaskRule(
    @JvmField val id: String,
    @JvmField val raName: String,
    @JvmField val raType: String,
    @JvmField val raRunArea: String,
    @JvmField val schoolId: String,
    @JvmField val raSingleMileageMin: Double,
    @JvmField val raSingleMileageMax: Double,
    @JvmField val raCadenceMin: Int,
    @JvmField val raCadenceMax: Int,
    @JvmField val raDislikes: Int,
    @JvmField val passPointNum: Int?,
    @JvmField val runFaceStatus: String,
    @JvmField val dayStartTime: String,
    @JvmField val dayEndTime: String,
    @JvmField val raTargetNum: Int,
    @JvmField val pointsRaw: String
)

data class ProbeCheckItem(
    @JvmField val label: String,
    @JvmField val severity: String, // "OK" | "WARN" | "BLOCK"
    @JvmField val detail: String
)

data class ProbeReport(
    @JvmField val homeRule: HomeTaskRule?,
    @JvmField val faceStudentStatus: String,
    @JvmField val faceStudentMeaning: String,
    @JvmField val faceGateLevel: String, // "CLEAR" | "FACE_PIPELINE_READY" | "BLOCKED_FACE_REQUIRED" | "BLOCKED_STUDENT_STATUS" | "WARN_UNKNOWN"
    @JvmField val timeWindowText: String,
    @JvmField val inTimeWindow: Boolean,
    @JvmField val checks: List<ProbeCheckItem>,
    @JvmField val canProceedStrict: Boolean,
    @JvmField val summaryText: String
)

data class IsStandardVerdict(
    @JvmField val isStandard: String,
    @JvmField val isCheat: String,
    @JvmField val msg: String,
    @JvmField val url: String,
    @JvmField val listCount: Int,
    @JvmField val approved: Boolean,
    @JvmField val reason: String,
    /**
     * 服务端 `data.list` 的原始条目（每条一项未达标原因）。
     *
     * 之前只保留 {@link #listCount}，导致失败时日志里只有「listCount=4」这种数量，
     * 看不到具体是配速、里程还是步频不达标，只能靠猜。这里原样保留。
     */
    @JvmField val listItems: List<String> = emptyList()
)

/**
 * Evaluates school directory, pre-run home/face admission probes, and pre-finish isStandard verdicts.
 */
object ProbeEvaluator {

    @JvmStatic
    fun parseSchoolDirectory(json: String): List<SchoolEntry> {
        val el = try {
            JsonParser.parseString(json.trimStart('\uFEFF'))
        } catch (e: Exception) {
            throw YunDecodeException("学校目录不是合法 JSON: ${e.message}", e)
        }
        val rows: JsonArray = when {
            el.isJsonArray -> el.asJsonArray
            el.isJsonObject -> {
                val obj = el.asJsonObject
                val code = obj.get("code")?.takeIf { !it.isJsonNull }?.asInt ?: 200
                if (code != 200) {
                    val msg = obj.get("msg")?.takeIf { !it.isJsonNull }?.asString ?: ""
                    throw YunBusinessException(code, msg, json)
                }
                obj.getAsJsonArray("data")
                    ?: throw YunDecodeException("学校目录响应缺少 data 数组")
            }
            else -> throw YunDecodeException("学校目录响应格式非法")
        }
        val out = ArrayList<SchoolEntry>(rows.size())
        for (item in rows) {
            if (!item.isJsonObject) continue
            val o = item.asJsonObject
            val id = strField(o, "schoolId", "id")
            val name = strField(o, "schoolName", "name")
            val url = strField(o, "schoolUrl", "schoolHost", "url").trimEnd('/')
            if (name.isNotBlank() && id.isNotBlank()) {
                out.add(SchoolEntry(id, name, url))
            }
        }
        return out.sortedBy { it.schoolName }
    }

    @JvmStatic
    fun parseHomeTaskRule(homeJson: String): HomeTaskRule? {
        val el = JsonParser.parseString(homeJson.trimStart('\uFEFF'))
        if (!el.isJsonObject) return null
        val root = el.asJsonObject
        val code = root.get("code")?.takeIf { !it.isJsonNull }?.asInt ?: 200
        if (code != 200) {
            throw YunBusinessException(code, strField(root, "msg"), homeJson)
        }
        val data = root.getAsJsonObject("data") ?: return null
        val cralist = data.getAsJsonArray("cralist")
        if (cralist == null || cralist.size() == 0) return null
        val item = cralist[0].asJsonObject
        val topTarget = intField(data, "raTargetNum", 0)
        val itemTarget = intField(item, "raTargetNum", 0)
        val passEl = item.get("passPointNum")
        val passPointNum = if (passEl != null && !passEl.isJsonNull) {
            passEl.asString.trim().toIntOrNull()
        } else {
            null
        }
        return HomeTaskRule(
            id = strField(item, "id"),
            raName = strField(item, "raName"),
            raType = strField(item, "raType"),
            raRunArea = strField(item, "raRunArea"),
            schoolId = strField(item, "schoolId"),
            raSingleMileageMin = doubleField(item, "raSingleMileageMin", 0.0),
            raSingleMileageMax = doubleField(item, "raSingleMileageMax", 0.0),
            raCadenceMin = intField(item, "raCadenceMin", 0),
            raCadenceMax = intField(item, "raCadenceMax", 0),
            raDislikes = intField(item, "raDislikes", 0),
            passPointNum = passPointNum,
            runFaceStatus = strField(item, "runFaceStatus").uppercase(Locale.US),
            dayStartTime = firstNonEmpty(
                strField(item, "dayStartTime"),
                strField(item, "raDayStartTime"),
                strField(item, "startTime")
            ),
            dayEndTime = firstNonEmpty(
                strField(item, "dayEndTime"),
                strField(item, "raDayEndTime"),
                strField(item, "endTime")
            ),
            raTargetNum = if (itemTarget > 0) itemTarget else topTarget,
            pointsRaw = strField(item, "points")
        )
    }

    @JvmStatic
    fun interpretFaceStudentStatus(status: String?): String {
        return when (status?.trim()?.uppercase(Locale.US)) {
            "Y" -> "GO：人脸准入正常，官方客户端可直接开跑"
            "N" -> "需采集：APP 会先强制人脸采集（runFaceInfo），本工具不提供采集"
            "N0" -> "认证失败：需在官方 APP 重新人脸采集"
            "N1" -> "审核中：官方 APP 自身拒绝开跑"
            "", null -> "未查询或服务端未返回学生级人脸状态"
            else -> "未知状态 ($status)：谨慎处理"
        }
    }

    @JvmStatic
    fun parseFaceStudentStatus(rlStatusJson: String?): String {
        if (rlStatusJson.isNullOrBlank()) return ""
        return try {
            val root = JsonParser.parseString(rlStatusJson.trimStart('\uFEFF')).asJsonObject
            if (root.get("code")?.asInt != 200) return ""
            val data = root.getAsJsonObject("data") ?: return ""
            strField(data, "runFaceStudentStatus").uppercase(Locale.US)
        } catch (_: Exception) {
            ""
        }
    }

    @JvmStatic
    @JvmOverloads
    fun evaluateProbe(
        homeRule: HomeTaskRule?,
        faceStudentStatus: String?,
        plan: RoutePreviewResult?,
        nowHHmm: String = "",
        facePipelineReady: Boolean = false
    ): ProbeReport {
        val checks = ArrayList<ProbeCheckItem>()
        val stu = faceStudentStatus?.trim()?.uppercase(Locale.US).orEmpty()
        val stuMeaning = interpretFaceStudentStatus(stu)

        if (homeRule == null) {
            checks.add(ProbeCheckItem("学校任务", "WARN", "getHomeRunInfo 未返回 cralist（可能是免跑或接口仅返回局部字段）"))
            return ProbeReport(
                homeRule = null,
                faceStudentStatus = stu,
                faceStudentMeaning = stuMeaning,
                faceGateLevel = if (stu == "N1") "BLOCKED_STUDENT_STATUS" else "WARN_UNKNOWN",
                timeWindowText = "未下发",
                inTimeWindow = true,
                checks = checks,
                canProceedStrict = stu != "N1",
                summaryText = "未下发 cralist 任务规则"
            )
        }

        val taskFace = homeRule.runFaceStatus.uppercase(Locale.US)
        val faceGateLevel = when {
            stu == "N1" -> "BLOCKED_STUDENT_STATUS"
            taskFace == "Y" && (stu == "N" || stu == "N0") -> "BLOCKED_STUDENT_STATUS"
            taskFace == "Y" && facePipelineReady -> "FACE_PIPELINE_READY"
            taskFace == "Y" -> "BLOCKED_FACE_REQUIRED"
            taskFace == "N" || taskFace.isEmpty() -> "CLEAR"
            else -> "WARN_UNKNOWN"
        }

        when (faceGateLevel) {
            "CLEAR" -> checks.add(
                ProbeCheckItem(
                    "人脸门禁",
                    "OK",
                    if (taskFace.isEmpty()) {
                        "runFaceStatus=null/空（官方客户端仅 'Y' 启用人脸，本任务无需人脸抽检）"
                    } else {
                        "runFaceStatus=N（本任务无需人脸抽检）"
                    }
                )
            )
            "FACE_PIPELINE_READY" -> checks.add(
                ProbeCheckItem(
                    "人脸门禁",
                    "WARN",
                    "runFaceStatus=Y，已就绪本地照片+标注比对管线（将在 randomList 窗口自动上传，实际通过率需真机实测）"
                )
            )
            "BLOCKED_FACE_REQUIRED" -> checks.add(
                ProbeCheckItem(
                    "人脸门禁",
                    "BLOCK",
                    "任务启用人脸核验 (runFaceStatus=Y)，尚未配置通过质量门的照片与标注，请先在「执行」页完成照片标注"
                )
            )
            "BLOCKED_STUDENT_STATUS" -> {
                val msg = if (stu == "N1") {
                    "runFaceStudentStatus=N1（审核中，官方客户端同样禁跑）"
                } else {
                    "runFaceStudentStatus=$stu（账号需先在官方 App 完成人脸采集，本工具不提供自动采集）"
                }
                checks.add(ProbeCheckItem("学生准入", "BLOCK", msg))
            }
            else -> checks.add(
                ProbeCheckItem(
                    "人脸门禁",
                    "WARN",
                    "runFaceStatus='${homeRule.runFaceStatus.ifEmpty { "空" }}' 未知，严格模式下建议先核查"
                )
            )
        }

        var inWindow = true
        val windowText: String
        if (homeRule.dayStartTime.isNotEmpty() && homeRule.dayEndTime.isNotEmpty()) {
            windowText = "${homeRule.dayStartTime} ~ ${homeRule.dayEndTime}"
            if (nowHHmm.isNotBlank()) {
                inWindow = isTimeWithinWindow(nowHHmm, homeRule.dayStartTime, homeRule.dayEndTime)
                checks.add(
                    if (inWindow) {
                        ProbeCheckItem("每日时段", "OK", "当前时间 $nowHHmm 在允许时段 $windowText 内")
                    } else {
                        ProbeCheckItem("每日时段", "WARN", "当前时间 $nowHHmm 不在规定时段 $windowText 内，提交会被判不合格")
                    }
                )
            }
        } else {
            windowText = "未限制/未返回"
        }

        if (plan != null) {
            val km = plan.sendLengthKm
            val minKm = homeRule.raSingleMileageMin
            val maxKm = homeRule.raSingleMileageMax
            if (minKm > 0.0 || maxKm > 0.0) {
                val withinKm = (minKm <= 0.0 || km >= minKm - 1e-6) && (maxKm <= 0.0 || km <= maxKm + 1e-6)
                checks.add(
                    if (withinKm) {
                        ProbeCheckItem("单次里程", "OK", String.format(Locale.US, "%.2f km 在规定 [%.2f, %.2f] km 内", km, minKm, maxKm))
                    } else if (maxKm > 0.0 && km > maxKm && minKm <= maxKm) {
                        ProbeCheckItem("单次里程", "WARN", String.format(Locale.US, "%.2f km 超过上限 %.2f km，运行至上限将自动截断结束", km, maxKm))
                    } else {
                        ProbeCheckItem("单次里程", "BLOCK", String.format(Locale.US, "%.2f km 低于下限 %.2f km", km, minKm))
                    }
                )
            }

            if (homeRule.raCadenceMin > 0 && homeRule.raCadenceMax > 0) {
                val cad = plan.sendCadenceSpm
                val okCad = cad >= homeRule.raCadenceMin && cad <= homeRule.raCadenceMax
                checks.add(
                    if (okCad) {
                        ProbeCheckItem(
                            "步频范围",
                            "OK",
                            String.format(Locale.US, "%.1f spm 在学校允许 [%d, %d] spm 内", cad, homeRule.raCadenceMin, homeRule.raCadenceMax)
                        )
                    } else {
                        ProbeCheckItem(
                            "步频范围",
                            "BLOCK",
                            String.format(Locale.US, "%.1f spm 超出学校区间 [%d, %d] spm", cad, homeRule.raCadenceMin, homeRule.raCadenceMax)
                        )
                    }
                )
            }

            if (plan.scheme == "DEFORM" && homeRule.raDislikes > 0) {
                checks.add(
                    ProbeCheckItem(
                        "打卡点要求",
                        "BLOCK",
                        "该任务要求至少打卡 ${homeRule.raDislikes} 个点，合成路线暂不构造踩点列表，请改用打表回放"
                    )
                )
            } else if (plan.scheme == "REPLAY" && homeRule.raDislikes > 0) {
                val okMarks = plan.managePoints.size >= homeRule.raDislikes
                checks.add(
                    if (okMarks) {
                        ProbeCheckItem("打卡点要求", "OK", "任务表自带 ${plan.managePoints.size} 个打卡点 ≥ 要求 ${homeRule.raDislikes}")
                    } else {
                        ProbeCheckItem("打卡点要求", "WARN", "任务表打卡点 ${plan.managePoints.size} 少于要求 ${homeRule.raDislikes}")
                    }
                )
            }
        }

        val hasBlock = checks.any { it.severity == "BLOCK" }
        val summary = buildString {
            append(homeRule.raName.ifEmpty { "任务#${homeRule.id}" })
            append(" | 人脸=").append(homeRule.runFaceStatus.ifEmpty { "null" })
            if (stu.isNotEmpty()) append(" / 学生=").append(stu)
            append(" | 里程=").append(String.format(Locale.US, "%.1f~%.1fkm", homeRule.raSingleMileageMin, homeRule.raSingleMileageMax))
        }
        return ProbeReport(
            homeRule = homeRule,
            faceStudentStatus = stu,
            faceStudentMeaning = stuMeaning,
            faceGateLevel = faceGateLevel,
            timeWindowText = windowText,
            inTimeWindow = inWindow,
            checks = checks,
            canProceedStrict = !hasBlock,
            summaryText = summary
        )
    }

    @JvmStatic
    fun evaluateIsStandard(json: String): IsStandardVerdict {
        val el = try {
            JsonParser.parseString(json.trimStart('\uFEFF'))
        } catch (e: Exception) {
            throw YunDecodeException("run/isStandard 响应不是合法 JSON", e)
        }
        if (!el.isJsonObject) {
            throw YunDecodeException("run/isStandard 响应不是 JSON 对象")
        }
        val root = el.asJsonObject
        val code = root.get("code")?.takeIf { !it.isJsonNull }?.asInt ?: -1
        if (code != 200) {
            throw YunBusinessException(code, strField(root, "msg"), json)
        }
        val data = root.getAsJsonObject("data")
            ?: throw YunDecodeException("run/isStandard 缺少 data 对象")
        val isStandard = strField(data, "isStandard").uppercase(Locale.US)
        val isCheat = strField(data, "isCheat").uppercase(Locale.US)
        val msg = strField(data, "msg")
        val url = strField(data, "url")
        val listCount = data.getAsJsonArray("list")?.size() ?: 0
        // 保留每条未达标原因的可读文本：元素可能是字符串，也可能是带 name/msg 的对象。
        val listItems = ArrayList<String>()
        data.getAsJsonArray("list")?.forEach { item ->
            when {
                item == null || item.isJsonNull -> Unit
                item.isJsonPrimitive -> listItems.add(item.asString)
                item.isJsonObject -> {
                    val o = item.asJsonObject
                    val text = listOf("msg", "name", "reason", "desc")
                        .mapNotNull { k -> o.get(k)?.takeIf { !it.isJsonNull }?.asString }
                        .firstOrNull { it.isNotBlank() }
                        ?: o.toString()
                    listItems.add(text)
                }
                else -> listItems.add(item.toString())
            }
        }

        if (isCheat == "Y") {
            return IsStandardVerdict(
                isStandard = isStandard,
                isCheat = isCheat,
                msg = msg,
                url = url,
                listCount = listCount,
                approved = false,
                reason = "服务端标记 isCheat=Y，已阻止尾批与 finish",
                listItems = listItems
            )
        }
        if (isStandard != "Y") {
            return IsStandardVerdict(
                isStandard = isStandard,
                isCheat = isCheat,
                msg = msg,
                url = url,
                listCount = listCount,
                approved = false,
                reason = "isStandard=${isStandard.ifEmpty { "空" }}，未确认达标",
                listItems = listItems
            )
        }
        return IsStandardVerdict(
            isStandard = isStandard,
            isCheat = isCheat,
            msg = msg,
            url = url,
            listCount = listCount,
            approved = true,
            reason = "isStandard=Y，状态预检通过",
            listItems = listItems
        )
    }

    @JvmStatic
    fun isTimeWithinWindow(nowHHmm: String, startHHmm: String, endHHmm: String): Boolean {
        val nowMin = parseHHmmMinutes(nowHHmm) ?: return true
        val startMin = parseHHmmMinutes(startHHmm) ?: return true
        val endMin = parseHHmmMinutes(endHHmm) ?: return true
        return if (startMin <= endMin) {
            nowMin in startMin..endMin
        } else {
            nowMin >= startMin || nowMin <= endMin
        }
    }

    private fun parseHHmmMinutes(hhmm: String): Int? {
        val parts = hhmm.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    private fun strField(obj: JsonObject, vararg keys: String): String {
        for (k in keys) {
            val el: JsonElement? = obj.get(k)
            if (el != null && !el.isJsonNull && el.isJsonPrimitive) {
                return el.asString.trim()
            }
        }
        return ""
    }

    private fun intField(obj: JsonObject, key: String, fallback: Int): Int {
        val el = obj.get(key) ?: return fallback
        if (el.isJsonNull) return fallback
        return try {
            el.asString.trim().toDouble().toInt()
        } catch (_: Exception) {
            fallback
        }
    }

    private fun doubleField(obj: JsonObject, key: String, fallback: Double): Double {
        val el = obj.get(key) ?: return fallback
        if (el.isJsonNull) return fallback
        return try {
            el.asString.trim().toDouble()
        } catch (_: Exception) {
            fallback
        }
    }

    private fun firstNonEmpty(vararg values: String): String {
        for (v in values) {
            if (v.isNotBlank()) return v.trim()
        }
        return ""
    }
}
