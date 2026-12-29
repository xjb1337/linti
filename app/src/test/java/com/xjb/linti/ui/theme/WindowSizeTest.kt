package com.xjb.linti.ui.theme

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowSizeTest {
    @Test
    fun mapsCompactMediumAndExpandedAtExactBoundaries() {
        assertEquals(LintiWindowSize.Compact, lintiWindowSizeFor(320.dp))
        assertEquals(LintiWindowSize.Compact, lintiWindowSizeFor(599.dp))
        assertEquals(LintiWindowSize.Medium, lintiWindowSizeFor(600.dp))
        assertEquals(LintiWindowSize.Medium, lintiWindowSizeFor(720.dp))
        assertEquals(LintiWindowSize.Medium, lintiWindowSizeFor(839.dp))
        assertEquals(LintiWindowSize.Expanded, lintiWindowSizeFor(840.dp))
        assertEquals(LintiWindowSize.Expanded, lintiWindowSizeFor(1280.dp))
    }

    @Test
    fun sizeHelpersStayConsistent() {
        assertTrue(LintiWindowSize.Compact.isCompact)
        assertFalse(LintiWindowSize.Compact.isExpanded)
        assertFalse(LintiWindowSize.Compact.isAtLeastMedium)
        assertTrue(LintiWindowSize.Medium.isAtLeastMedium)
        assertFalse(LintiWindowSize.Medium.isExpanded)
        assertTrue(LintiWindowSize.Expanded.isExpanded)
        assertTrue(LintiWindowSize.Expanded.isAtLeastMedium)
    }
}
