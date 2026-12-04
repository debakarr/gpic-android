package com.gpic.android.ui.navigation

/**
 * Canonical route names and deep-link URIs for GPic's single-NavHost navigation graph.
 * Pure Kotlin so route/deep-link mapping can be unit-tested on the JVM.
 */
object AppRoutes {
    const val SHELL = "shell"
    const val LIBRARY = "library"
    const val CAMERA = "camera"
    const val ACTIVITY = "activity"
    const val SETTINGS = "settings"

    const val AUTH = "auth"
    const val ALBUMS = "albums"
    const val EDITOR = "editor"
    const val VIEWER_SOURCE = "source"
    const val VIEWER_SOURCE_LIBRARY = "library"
    const val VIEWER_SOURCE_CAMERA = "camera"
    const val VIEWER_START_INDEX = "startIndex"
    const val VIEWER = "viewer/{$VIEWER_SOURCE}/{$VIEWER_START_INDEX}"

    fun viewer(startIndex: Int, source: String = VIEWER_SOURCE_LIBRARY): String =
        "viewer/$source/$startIndex"

    const val DEEP_LINK_LIBRARY = "gpic://library"
    const val DEEP_LINK_CAMERA = "gpic://camera"
    const val DEEP_LINK_ACTIVITY = "gpic://activity"
    const val DEEP_LINK_ACTIVITY_EXPAND = "gpic://activity?expand=1"

    val shellTabs: List<String> = listOf(LIBRARY, CAMERA, ACTIVITY, SETTINGS)

    fun isShellTab(route: String?): Boolean = route in shellTabs

    /** Maps an incoming `gpic://` deep-link URI string to its shell destination route, or null. */
    fun routeForDeepLink(uri: String?): String? = when (uri?.substringBefore('?')) {
        DEEP_LINK_LIBRARY -> LIBRARY
        DEEP_LINK_CAMERA -> CAMERA
        DEEP_LINK_ACTIVITY -> ACTIVITY
        else -> null
    }

    /** True when the deep-link targets Activity and requests expanding the upload progress sheet. */
    fun shouldExpandProgressSheet(uri: String?): Boolean {
        if (uri == null || uri.substringBefore('?') != DEEP_LINK_ACTIVITY) return false
        val query = uri.substringAfter('?', "")
        if (query.isEmpty()) return false
        return query.split('&').any { it == "expand=1" || it.equals("expand=true", ignoreCase = true) }
    }
}
