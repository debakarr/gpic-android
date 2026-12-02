package com.gpic.android.data.api

/**
 * Canonical error taxonomy shared across `gpic-android` and `gpic-desktop` via
 * `debakarr/gpic-core` (`core.version` = `core-v1`, see `spec/PROTOCOL.md` §6).
 *
 * Keeps Android's existing user-facing messages intact while exposing stable machine-readable
 * [wireName] codes and retry classification.
 */
enum class CoreErrorCode(
    val wireName: String,
    val retryable: Boolean,
) {
    AUTH_INVALID("auth_invalid", false),
    AUTH_SCOPE("auth_scope", false),
    RATE_LIMITED("rate_limited", true),
    UPLOAD_EXPIRED("upload_expired", true),
    MEDIA_REJECTED("media_rejected", false),
    NO_MEDIA_KEY("no_media_key", false),
    NETWORK("network", true),
    CANCELLED("cancelled", false),
    PARTIAL("partial", false),
    ;

    companion object {
        fun fromWireName(name: String): CoreErrorCode? = entries.firstOrNull { it.wireName == name }
    }
}

/**
 * Protocol or transport failure carrying a canonical [CoreErrorCode] alongside an actionable
 * Android-facing [message].
 */
open class GpicApiException(
    val code: CoreErrorCode,
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * Maps an HTTP error response from the Photos/Auth endpoints to its canonical [CoreErrorCode].
 *
 * - `401`, `400` with `UNREGISTERED_ON_API_CONSOLE`, or `400` on `auth` -> [CoreErrorCode.AUTH_INVALID]
 * - `403` -> [CoreErrorCode.AUTH_SCOPE]
 * - `429` -> [CoreErrorCode.RATE_LIMITED]
 * - `404` / `410` on resume/upload-session probes -> [CoreErrorCode.UPLOAD_EXPIRED]
 * - Other `4xx` -> [CoreErrorCode.MEDIA_REJECTED]
 * - `5xx` (and unexpected non-4xx failures) -> [CoreErrorCode.NETWORK]
 */
fun classifyHttpError(
    statusCode: Int,
    body: String = "",
    endpoint: String = "",
): CoreErrorCode {
    val isResume = endpoint.equals("resume", ignoreCase = true) ||
        endpoint.contains("resume", ignoreCase = true)
    return when (statusCode) {
        401 -> CoreErrorCode.AUTH_INVALID
        403 -> CoreErrorCode.AUTH_SCOPE
        429 -> CoreErrorCode.RATE_LIMITED
        404, 410 -> if (isResume) CoreErrorCode.UPLOAD_EXPIRED else CoreErrorCode.MEDIA_REJECTED
        400 -> if (
            body.contains("UNREGISTERED_ON_API_CONSOLE", ignoreCase = true) ||
            body.contains("UNREFISTERED_ON_API_CONSOLE", ignoreCase = true) ||
            endpoint.equals("auth", ignoreCase = true)
        ) {
            CoreErrorCode.AUTH_INVALID
        } else {
            CoreErrorCode.MEDIA_REJECTED
        }
        in 400..499 -> CoreErrorCode.MEDIA_REJECTED
        in 500..599 -> CoreErrorCode.NETWORK
        else -> CoreErrorCode.NETWORK
    }
}
