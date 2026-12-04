package com.runlog.core.face

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.math.max
import kotlin.math.min

data class FaceOutcome(
    @JvmField val state: String, // success | compare_failed | transport_failed | session_terminated | expired
    @JvmField val code: Int? = null,
    @JvmField val msg: String = "",
    @JvmField val detail: String = "",
    @JvmField var attempts: Int = 0
) {
    val isSuccess: Boolean get() = state == "success"
    val isRetryable: Boolean get() = state == "transport_failed"
}

data class VerifierConfig @JvmOverloads constructor(
    @JvmField val immediateRetries: Int = 3,
    @JvmField val immediateDelayMs: Long = 1000L,
    @JvmField val pendingMs: Long = 30000L,
    @JvmField val resendEveryMs: Long = 3000L
)

/**
 * Exact port of JTFaceCompareActivity retry + 30s pending poll + monotonic deadline state machine.
 */
class FaceVerifier(
    private val cfg: VerifierConfig = VerifierConfig(),
    private val attemptFn: AttemptFn,
    private val clockMs: ClockMs,
    private val sleepMs: SleepMs,
    private val stopSignal: StopSignal = StopSignal { false },
    private val logSink: LogSink = LogSink { },
    private val deadlineMs: Long? = null
) {
    fun interface AttemptFn {
        fun attempt(faceBytes: ByteArray, budgetRemainingMs: Long?): FaceOutcome
    }

    fun interface ClockMs {
        fun nowMs(): Long
    }

    fun interface SleepMs {
        fun sleep(ms: Long)
    }

    fun interface StopSignal {
        fun isTerminated(): Boolean
    }

    fun interface LogSink {
        fun log(line: String)
    }

    @JvmField
    val trace: MutableList<String> = ArrayList()

    private var vnowMs: Long = clockMs.nowMs()

    private fun nowMs(): Long {
        return max(clockMs.nowMs(), vnowMs)
    }

    fun remainingMs(): Long? {
        val dl = deadlineMs ?: return null
        return max(0L, dl - nowMs())
    }

    fun isExpired(): Boolean {
        val dl = deadlineMs ?: return false
        return nowMs() >= dl
    }

    private fun pause(ms: Long) {
        if (ms <= 0L) return
        vnowMs = nowMs() + ms
        sleepMs.sleep(ms)
    }

    private fun expiredOutcome(): FaceOutcome {
        return FaceOutcome(
            state = "expired",
            msg = "人脸窗口截止时间已过（单调时钟预算耗尽）",
            detail = "expired：结果一律不采信"
        )
    }

    private fun attempt(faceBytes: ByteArray, phaseDeadlineMs: Long? = null): FaceOutcome {
        if (stopSignal.isTerminated()) {
            trace.add("attempt skipped: session terminated")
            return FaceOutcome("session_terminated")
        }
        if (isExpired()) {
            trace.add("attempt skipped: window deadline exceeded")
            return expiredOutcome()
        }
        var rem = remainingMs()
        if (phaseDeadlineMs != null) {
            val phaseRem = max(0L, phaseDeadlineMs - nowMs())
            rem = if (rem == null) phaseRem else min(rem, phaseRem)
        }
        if (rem != null && rem < FaceConstants.REQ_SEND_MIN_MS) {
            trace.add("attempt skipped: remaining ${rem}ms below send floor")
            return expiredOutcome()
        }
        return attemptFn.attempt(faceBytes, rem)
    }

    private fun applyResult(rawOut: FaceOutcome): FaceOutcome {
        if (rawOut.state == "session_terminated") return rawOut
        if (stopSignal.isTerminated()) {
            trace.add("late callback dropped (${rawOut.state})")
            return FaceOutcome("session_terminated")
        }
        if (rawOut.state == "success" && isExpired()) {
            trace.add("late success dropped: deadline passed during request")
            return expiredOutcome()
        }
        return rawOut
    }

    fun run(faceBytes: ByteArray): FaceOutcome {
        var attempts = 0

        fun wrap(o: FaceOutcome): FaceOutcome {
            attempts += 1
            o.attempts = attempts
            return applyResult(o)
        }

        // Initial attempt
        var outcome = wrap(attempt(faceBytes))
        if (outcome.state == "success" || outcome.state == "session_terminated" || outcome.state == "expired") {
            return outcome
        }
        if (outcome.state == "compare_failed") {
            return outcome
        }

        // L(): up to immediateRetries retries
        for (i in 1..cfg.immediateRetries) {
            if (isExpired()) return expiredOutcome()
            trace.add("immediate retry $i/${cfg.immediateRetries}")
            logSink.log("[人脸] 第 $i/${cfg.immediateRetries} 次立即重试")
            val rem = remainingMs()
            val delay = if (rem == null) cfg.immediateDelayMs else min(cfg.immediateDelayMs, rem)
            pause(delay)
            outcome = wrap(attempt(faceBytes))
            if (outcome.state != "transport_failed") {
                return outcome
            }
        }

        // Z()+f: pending wait phase polling every resendEveryMs up to min(start + pendingMs, deadline)
        val start = nowMs()
        var end = start + cfg.pendingMs
        val dl = deadlineMs
        if (dl != null) {
            end = min(end, dl)
        }
        var nextFire = start + cfg.resendEveryMs
        while (true) {
            val cur = nowMs()
            if (cur >= end) break
            val wait = min(max(0L, nextFire - cur), max(0L, end - cur))
            pause(wait)
            if (isExpired() || nowMs() >= end) break
            trace.add("pending resend elapsed=${nowMs() - start}ms")
            logSink.log("[人脸] 30s 等待态重传（已等待 ${(nowMs() - start) / 1000L}s）")
            outcome = wrap(attempt(faceBytes, phaseDeadlineMs = end))
            if (outcome.state == "success" && nowMs() >= end) {
                trace.add("success beyond pending-phase budget dropped")
                return expiredOutcome()
            }
            if (outcome.state != "transport_failed") {
                return outcome
            }
            nextFire += cfg.resendEveryMs
        }

        if (isExpired()) return expiredOutcome()
        return FaceOutcome(
            state = "transport_failed",
            msg = "识别超时(3004)",
            detail = "30s 等待态耗尽",
            attempts = attempts
        )
    }

    companion object {
        private val gson: Gson = GsonBuilder().disableHtmlEscaping().create()

        @JvmStatic
        fun buildCompareBody(recordId: String, faceBase64NoWrap: String): String {
            val obj = JsonObject()
            obj.addProperty("faceBaseData", faceBase64NoWrap)
            obj.addProperty("recordId", recordId)
            return gson.toJson(obj)
        }

        @JvmStatic
        fun parseCompareResponse(rawJson: String): FaceOutcome {
            val root = try {
                val el = JsonParser.parseString(rawJson.trimStart('\uFEFF'))
                if (!el.isJsonObject) {
                    return FaceOutcome("transport_failed", detail = "比对响应不是 JSON 对象")
                }
                el.asJsonObject
            } catch (e: Exception) {
                return FaceOutcome("transport_failed", detail = "比对响应解码失败: ${e.message}")
            }
            val codeEl = root.get("code")
            val code = if (codeEl != null && !codeEl.isJsonNull) {
                try {
                    codeEl.asInt
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            val outerMsg = if (root.has("msg") && !root.get("msg").isJsonNull) root.get("msg").asString else ""
            if (code != 200) {
                return FaceOutcome(
                    state = "transport_failed",
                    code = code,
                    msg = outerMsg,
                    detail = "外层业务 code!=200（走重试路径 L()）"
                )
            }
            val dataEl = root.get("data")
            if (dataEl == null || !dataEl.isJsonObject) {
                return FaceOutcome(
                    state = "transport_failed",
                    code = code,
                    msg = outerMsg,
                    detail = "code=200 但 data 缺失（进入重试）"
                )
            }
            val data = dataEl.asJsonObject
            val status = if (data.has("status") && !data.get("status").isJsonNull) {
                data.get("status").asString
            } else {
                ""
            }
            val dataMsg = if (data.has("msg") && !data.get("msg").isJsonNull) {
                data.get("msg").asString
            } else {
                ""
            }
            if (status == "Y") {
                return FaceOutcome(state = "success", code = code, msg = dataMsg)
            }
            return FaceOutcome(
                state = "compare_failed",
                code = code,
                msg = dataMsg,
                detail = "data.status=$status（终端失败，不重试）"
            )
        }
    }
}
