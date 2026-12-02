package com.gpic.android.data.auth

import com.gpic.android.data.api.CoreErrorCode
import com.gpic.android.data.api.GpicApiException
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * Port of gphotos/config.py Credential
 * authString format: "androidId=...&Email=...&Token=..." extracted via adb logcat from Google Photos
 * Example extraction:
 *   adb logcat -c; adb logcat | grep -i "photos.native"   (make auth-log)
 *   then open Google Photos app on phone, copy the line containing androidId & Token
 */
data class Credential(
    val email: String = "",
    val authString: String = "",
    val language: String = "en",
) {
    /** Stable identifier across token rotations; never contains the master token. */
    val accountId: String
        get() = accountIdFor(authString, email)
}

fun parseAuthParams(authString: String): Map<String, String> {
    val map = mutableMapOf<String, String>()
    for (pair in authString.split("&")) {
        val idx = pair.indexOf("=")
        if (idx > 0) {
            val k = pair.substring(0, idx).trim()
            val v = pair.substring(idx + 1).trim()
            map[k] = try {
                URLDecoder.decode(v, "UTF-8")
            } catch (_: Exception) {
                v
            }
        }
    }
    return map
}

/** Validated fields extracted from a pasted `photos.native` logcat auth string (`gpic-core` §3.1). */
data class ValidatedAuth(
    val androidId: String,
    val email: String,
    val token: String,
    val service: String,
    val language: String,
    val params: Map<String, String>,
)

/**
 * Pure validation of a `photos.native` auth string against the `gpic-core` (`core-v1`) contract.
 * Throws [GpicApiException] with [CoreErrorCode.AUTH_INVALID] when required fields are missing
 * or [CoreErrorCode.AUTH_SCOPE] when `service` is not `photos.native`.
 */
fun validateAuthString(authString: String): ValidatedAuth {
    val params = parseAuthParams(authString)
    val androidId = (params["androidId"] ?: params["android_id"] ?: "").trim()
    if (androidId.isEmpty()) {
        throw GpicApiException(CoreErrorCode.AUTH_INVALID, "Auth string missing required field: androidId")
    }
    val email = (params["Email"] ?: params["email"] ?: "").trim()
    if (email.isEmpty()) {
        throw GpicApiException(CoreErrorCode.AUTH_INVALID, "Auth string missing required field: Email")
    }
    val token = (params["Token"] ?: params["token"] ?: "").trim()
    if (token.isEmpty()) {
        throw GpicApiException(CoreErrorCode.AUTH_INVALID, "Auth string missing required field: Token")
    }
    val service = (params["service"] ?: "").trim()
    if (service.isEmpty()) {
        throw GpicApiException(CoreErrorCode.AUTH_INVALID, "Auth string missing required field: service")
    }
    if (service.contains("userinfo")) {
        throw GpicApiException(
            CoreErrorCode.AUTH_SCOPE,
            "Wrong service ($service): this is the Google sign-in line (userinfo.profile), not photos.native",
        )
    }
    if (!service.contains("photos.native")) {
        throw GpicApiException(
            CoreErrorCode.AUTH_SCOPE,
            "Wrong service ($service): expected photos.native",
        )
    }
    val language = params["lang"]?.trim()?.takeIf { it.isNotEmpty() } ?: "en"
    return ValidatedAuth(
        androidId = androidId,
        email = email,
        token = token,
        service = service,
        language = language,
        params = params,
    )
}

/**
 * Why this auth line can't upload, or null if it looks right. The Photos API only accepts a
 * token minted for the `photos.native` service; the `userinfo.profile` line (Google sign-in) that
 * sits next to it in logcat yields a token every Photos call rejects with 403.
 */
fun serviceProblemForAuth(authString: String): String? {
    val svc = parseAuthParams(authString)["service"]
        ?: return "This line has no service= field. Copy the whole line that ends in service=…photos.native."
    if (svc.contains("photos.native")) return null
    if (svc.contains("userinfo")) return "This is the Google sign-in line (userinfo.profile), not the Photos one. Every upload would fail with 403. Copy the line containing photos.native instead."
    return "service=$svc isn't the Photos service. Copy the line containing photos.native."
}

fun accountIdFor(authString: String, email: String): String {
    val params = parseAuthParams(authString)
    val androidId = (params["androidId"] ?: params["android_id"] ?: "").trim()
    val normalizedEmail = email.trim().lowercase()
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("$androidId|$normalizedEmail".toByteArray(Charsets.UTF_8))
    return digest.take(16).joinToString("") { "%02x".format(it) }
}

fun accountIdFromAuth(authString: String): String {
    val params = parseAuthParams(authString)
    val email = params["Email"] ?: params["email"] ?: ""
    return accountIdFor(authString, email)
}

data class AppConfig(
    val selectedEmail: String = "",
    val credentials: List<Credential> = emptyList(),
    /** 0 = Auto (picked from the batch's file sizes and count). */
    val uploadThreads: Int = 0,
    val forceUpload: Boolean = false,
    val deleteAfterUpload: Boolean = false,
    val saverMode: Boolean = false,
    val useQuota: Boolean = false,
    /** Camera over WiFi: true = upload straight from the camera, false = download to the phone first. */
    val cameraStream: Boolean = false,
) {
    /** Exact case-insensitive email lookup (never substring-matched; `gpic-core` §3.1). */
    fun findCredential(email: String): Credential? =
        credentials.firstOrNull { it.email.equals(email, ignoreCase = true) }
}
