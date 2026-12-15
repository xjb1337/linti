package com.xjb.linti.data.prefs

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class QuizPreferencesEyeCareAndActiveBankTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun reset() {
        context.getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun eyeCarePaperModeDefaultsFalseAndPersists() {
        val prefs = QuizPreferences(context)
        assertFalse(prefs.eyeCarePaperMode.value)

        prefs.setEyeCarePaperMode(true)
        assertTrue(prefs.eyeCarePaperMode.value)
        assertTrue(QuizPreferences(context).eyeCarePaperMode.value)

        prefs.setEyeCarePaperMode(false)
        assertFalse(prefs.eyeCarePaperMode.value)
        assertFalse(QuizPreferences(context).eyeCarePaperMode.value)
    }

    @Test
    fun activeBankIdDefaultsNullPersistsClearsAndValidates() {
        val prefs = QuizPreferences(context)
        assertNull(prefs.activeBankId.value)

        prefs.setActiveBankId(42L)
        assertEquals(42L, prefs.activeBankId.value)
        assertEquals(42L, QuizPreferences(context).activeBankId.value)

        prefs.setActiveBankId(null)
        assertNull(prefs.activeBankId.value)
        assertNull(QuizPreferences(context).activeBankId.value)

        assertTrue(runCatching { prefs.setActiveBankId(0L) }.isFailure)
        assertTrue(runCatching { prefs.setActiveBankId(-7L) }.isFailure)

        context.getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE)
            .edit()
            .putLong("active_bank_id", 0L)
            .commit()
        assertNull(QuizPreferences(context).activeBankId.value)
    }
}
