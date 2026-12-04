package com.gpic.android.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppRoutesTest {
    @Test fun shellTabsContainAllFourDestinationsInOrder() {
        assertEquals(
            listOf(AppRoutes.LIBRARY, AppRoutes.CAMERA, AppRoutes.ACTIVITY, AppRoutes.SETTINGS),
            AppRoutes.shellTabs,
        )
        AppRoutes.shellTabs.forEach { assertTrue(AppRoutes.isShellTab(it)) }
    }

    @Test fun pushedRoutesAreOutsideShell() {
        assertFalse(AppRoutes.isShellTab(AppRoutes.AUTH))
        assertFalse(AppRoutes.isShellTab(AppRoutes.ALBUMS))
        assertFalse(AppRoutes.isShellTab(AppRoutes.EDITOR))
        assertFalse(AppRoutes.isShellTab(AppRoutes.VIEWER))
        assertFalse(AppRoutes.isShellTab(AppRoutes.SHELL))
        assertFalse(AppRoutes.isShellTab(null))
        assertEquals("viewer/library/0", AppRoutes.viewer(0))
        assertEquals("viewer/library/42", AppRoutes.viewer(42))
        assertEquals("viewer/camera/7", AppRoutes.viewer(7, AppRoutes.VIEWER_SOURCE_CAMERA))
    }

    @Test fun deepLinksMapToExpectedTabs() {
        assertEquals(AppRoutes.LIBRARY, AppRoutes.routeForDeepLink("gpic://library"))
        assertEquals(AppRoutes.CAMERA, AppRoutes.routeForDeepLink("gpic://camera"))
        assertEquals(AppRoutes.ACTIVITY, AppRoutes.routeForDeepLink("gpic://activity"))
        assertEquals(AppRoutes.ACTIVITY, AppRoutes.routeForDeepLink("gpic://activity?expand=1"))
        assertNull(AppRoutes.routeForDeepLink("gpic://settings"))
        assertNull(AppRoutes.routeForDeepLink("https://example.com"))
        assertNull(AppRoutes.routeForDeepLink(null))
    }

    @Test fun activityExpandQueryControlsSheetExpansion() {
        assertTrue(AppRoutes.shouldExpandProgressSheet("gpic://activity?expand=1"))
        assertTrue(AppRoutes.shouldExpandProgressSheet("gpic://activity?foo=bar&expand=true"))
        assertFalse(AppRoutes.shouldExpandProgressSheet("gpic://activity"))
        assertFalse(AppRoutes.shouldExpandProgressSheet("gpic://activity?expand=0"))
        assertFalse(AppRoutes.shouldExpandProgressSheet("gpic://library?expand=1"))
        assertFalse(AppRoutes.shouldExpandProgressSheet(null))
    }
}
