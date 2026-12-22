package com.xjb.linti.data.prefs

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class CustomFontStoreTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store get() = CustomFontStore(context)
    private val fontDir get() = File(context.filesDir, "fonts")

    @Before
    fun clear() {
        store.clearCustomFonts()
    }

    private fun validFontFile(): File {
        val url = javaClass.classLoader!!.getResource("testdata/valid-font.ttf")
        assertNotNull("test-valid.ttf test resource missing", url)
        return File(url!!.toURI())
    }

    private fun fileUri(file: File): Uri = Uri.fromFile(file)

    @Test
    fun importsValidFontIntoPrivateFontsDirectoryAndLoadsIt() {
        val result = store.importFont(fileUri(validFontFile()))
        assertTrue(result.isSuccess)
        val imported = result.getOrThrow()
        assertEquals("valid-font", imported.name)
        assertTrue(Regex("[0-9a-f]{64}\\.ttf").matches(imported.fileName))
        assertTrue(File(fontDir, imported.fileName).isFile)
        assertFalse(File(context.filesDir, "question_images").exists())
        assertNotNull(store.loadCustomFontFamily(imported.fileName))
    }

    @Test
    fun importRejectsInvalidMagicDeletesTempAndReturnsClearError() {
        val broken = File(context.cacheDir, "broken.ttf").apply { writeText("not a font") }
        val result = store.importFont(fileUri(broken))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("字体文件格式无效"))
        assertTrue(fontDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun importRejectsCorruptedFontWithValidMagic() {
        val broken = File(context.cacheDir, "broken-magic.ttf")
        val bytes = ByteArray(128)
        bytes[1] = 1
        broken.writeBytes(bytes)
        val result = store.importFont(fileUri(broken))
        assertTrue(result.isFailure)
        assertTrue(fontDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun importRejectsOversizedFileAndCleansTemp() {
        val huge = File(context.cacheDir, "huge.ttf")
        java.io.RandomAccessFile(huge, "rw").use { it.setLength(CustomFontStore.MAX_FONT_BYTES + 1) }
        val result = store.importFont(fileUri(huge))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("20 MB"))
        assertTrue(fontDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun loadMissingOrUnsafeFileNameReturnsNull() {
        assertNull(store.loadCustomFontFamily(null))
        assertNull(store.loadCustomFontFamily(""))
        assertNull(store.loadCustomFontFamily("missing.ttf"))
        assertNull(store.loadCustomFontFamily("../escape.ttf"))
    }

    @Test
    fun clearCustomFontsRemovesImportedFilesAndResetAppearanceClearsThem() {
        val imported = store.importFont(fileUri(validFontFile())).getOrThrow()
        assertTrue(File(fontDir, imported.fileName).isFile)
        store.clearCustomFonts()
        assertFalse(File(fontDir, imported.fileName).exists())

        val imported2 = store.importFont(fileUri(validFontFile())).getOrThrow()
        assertTrue(File(fontDir, imported2.fileName).isFile)
        QuizPreferences(context) { it.run() }.resetAppearanceDefaults()
        assertFalse(File(fontDir, imported2.fileName).exists())
    }

    @Test
    fun asyncLoaderCachesFontFamilyAndInvalidatesOnClear() = kotlinx.coroutines.runBlocking {
        val imported = store.importFont(fileUri(validFontFile())).getOrThrow()
        val first = store.loadCustomFontFamilyAsync(imported.fileName)
        val second = store.loadCustomFontFamilyAsync(imported.fileName)
        assertNotNull(first)
        assertTrue(first === second)

        store.clearCustomFonts()
        assertNull(store.loadCustomFontFamilyAsync(imported.fileName))
    }
}
