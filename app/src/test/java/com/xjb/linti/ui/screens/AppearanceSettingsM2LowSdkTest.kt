package com.xjb.linti.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceSettingsM2LowSdkTest {
    @Test
    fun sheetBackdropBlurIsOnlySupportedFromAndroid12() {
        assertFalse(isSheetBackdropBlurSupported(30))
        assertTrue(isSheetBackdropBlurSupported(31))
        assertTrue(isSheetBackdropBlurSupported(34))
    }
}
