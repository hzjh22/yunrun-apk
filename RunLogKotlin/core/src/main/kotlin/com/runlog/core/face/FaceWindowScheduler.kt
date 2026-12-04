package com.runlog.core.face

import com.runlog.core.protocol.YunFaceInputException

data class FaceWindow(
    @JvmField val idStr: String,
    @JvmField val windowM: Double,
    @JvmField var isShow: Boolean = false,
    @JvmField var distanceKm: Double? = null,
    @JvmField var voiceSecond: Double? = null,
    @JvmField var uploadSuccess: String = "",
    @JvmField var compareSuccess: String = "",
    @JvmField var reason: String = ""
)

/**
 * Per-point distance-crossing window scheduler matching SportRunMapActivity.W1 (:2854-2900).
 */
object FaceWindowScheduler {
    @JvmStatic
    fun windowsFromRandomList(recordId: String, randomKmList: List<Double>): List<FaceWindow> {
        val out = ArrayList<FaceWindow>(randomKmList.size)
        for (i in randomKmList.indices) {
            out.add(FaceWindow(idStr = "$recordId$i", windowM = randomKmList[i] * 1000.0))
        }
        return out
    }
}

class WindowTrigger(
    @JvmField val windows: List<FaceWindow>
) {
    @JvmField var prevM: Int? = null
    @JvmField var inFlight: Boolean = false
    @JvmField var current: FaceWindow? = null

    fun onDistance(km: Double): FaceWindow? {
        if (km < 0.0 || !km.isFinite()) {
            throw YunFaceInputException("距离事件非法（负里程或非有限数）: $km")
        }
        val curM = (km * 1000.0).toInt()
        val prev = prevM
        if (prev != null && curM < prev) {
            return null
        }
        val base = prev ?: 0
        if (inFlight) {
            prevM = curM
            return null
        }
        var triggered: FaceWindow? = null
        for (w in windows) {
            val wm = w.windowM.toInt()
            if (!w.isShow && wm > base && wm <= curM) {
                w.isShow = true
                w.distanceKm = km
                current = w
                triggered = w
                break
            }
        }
        prevM = curM
        if (triggered != null) {
            inFlight = true
        }
        return triggered
    }

    fun requiredWithin(maxM: Int): List<FaceWindow> {
        return windows.filter { it.windowM.toInt() <= maxM }
    }

    fun incompleteWithin(maxM: Int): List<FaceWindow> {
        return requiredWithin(maxM).filter { !it.isShow || it.compareSuccess != "Y" }
    }
}
