package com.runlog.core.protocol

/**
 * Base class for all typed RunLog protocol and domain exceptions.
 */
open class YunException @JvmOverloads constructor(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

/**
 * Non-200 HTTP response from server; outcome for mutating requests is unknown.
 */
class YunHttpStatusException(
    @JvmField val statusCode: Int,
    @JvmField val url: String,
    @JvmField val safeBody: String
) : YunException("HTTP $statusCode @ $url: $safeBody")

/**
 * Client-side transport/timeout failure; outcome for mutating requests is unknown.
 */
class YunTransportUnknownException @JvmOverloads constructor(
    @JvmField val url: String,
    @JvmField val detail: String,
    cause: Throwable? = null
) : YunException("HTTP -1 @ $url: $detail", cause)

/**
 * Response payload cannot be decoded as plain JSON, SM4, or SM4+gzip.
 */
class YunDecodeException @JvmOverloads constructor(
    message: String,
    cause: Throwable? = null
) : YunException(message, cause)

/**
 * Server returned HTTP 200 with business code != 200.
 */
class YunBusinessException @JvmOverloads constructor(
    @JvmField val code: Int,
    @JvmField val serverMsg: String,
    @JvmField val rawJson: String = ""
) : YunException("业务错误 code=$code msg=$serverMsg")

/**
 * Task or account state requires facial recognition that cannot be automated here.
 */
class YunFaceRequiredException(
    message: String,
    @JvmField val runFaceStatus: String = "",
    @JvmField val studentStatus: String = ""
) : YunException(message)

/**
 * Server returned canSport="N" after run/start; recordId may already exist.
 */
class YunRunNotPermittedException(
    message: String,
    @JvmField val recordId: String = ""
) : YunException(message)

/**
 * Pre-finish run/isStandard check failed or flagged isCheat="Y".
 */
class YunIsStandardRejectedException(
    @JvmField val isStandard: String,
    @JvmField val isCheat: String,
    @JvmField val serverMsg: String
) : YunException(
    "状态检查未通过 (isStandard=$isStandard, isCheat=$isCheat" +
        (if (serverMsg.isNotBlank()) ", msg=$serverMsg" else "") + ")"
)

/**
 * Facial photo, annotation, binding, or framing quality gate validation failed.
 */
open class YunFaceInputException @JvmOverloads constructor(
    message: String,
    cause: Throwable? = null
) : YunException(message, cause)

/**
 * Face JPEG quality ladder exhausted without falling within the 150KB limit.
 */
class YunFaceCompressException(
    message: String
) : YunFaceInputException(message)

/**
 * Facial comparison failed, timed out, or missed a window -> session must stop without finish.
 */
class YunFaceRunStopException @JvmOverloads constructor(
    message: String,
    @JvmField val recordId: String = ""
) : YunException(message)
