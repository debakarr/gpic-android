package com.gpic.android.data.auth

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
)
