package com.xjb.linti.data.lanweb

import com.xjb.linti.data.import.DocumentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LanImportUploadValidatorTest {
    private fun valid(result: LanImportUploadValidator.Result): LanImportUploadValidator.Result.Valid =
        result as LanImportUploadValidator.Result.Valid

    private fun invalid(result: LanImportUploadValidator.Result): LanImportUploadValidator.Result.Invalid =
        result as LanImportUploadValidator.Result.Invalid

    @Test
    fun validatesSupportedExtensionsAndRejectsUnknown() {
        assertEquals("试卷.pdf", valid(LanImportUploadValidator.validateFileName(" 试卷.pdf ")).safeFileName)
        assertEquals(DocumentKind.DOCX, valid(LanImportUploadValidator.validateFileName("题库.DOCX")).kind)
        assertEquals(DocumentKind.XLSX, valid(LanImportUploadValidator.validateFileName("答案.xlsx")).kind)
        assertEquals(DocumentKind.IMAGE, valid(LanImportUploadValidator.validateFileName("拍照.JPEG")).kind)

        assertEquals("UNSUPPORTED_FILE_TYPE", invalid(LanImportUploadValidator.validateFileName("evil.exe")).code)
        assertEquals("INVALID_FILE_NAME", invalid(LanImportUploadValidator.validateFileName("../secret.pdf")).code)
        assertEquals("INVALID_FILE_NAME", invalid(LanImportUploadValidator.validateFileName(".hidden.pdf")).code)
        assertEquals("MISSING_FILE_NAME", invalid(LanImportUploadValidator.validateFileName("   ")).code)
    }

    @Test
    fun validatesMagicBytesAndMimeConsistency() {
        val pdfBytes = "%PDF-1.7\n1 0 obj".toByteArray()
        assertTrue(LanImportUploadValidator.validateUpload("paper.pdf", "application/pdf", pdfBytes)
            is LanImportUploadValidator.Result.Valid)
        assertEquals(
            "CONTENT_MISMATCH",
            invalid(LanImportUploadValidator.validateUpload("fake.pdf", "application/pdf", "hello".toByteArray())).code,
        )
        assertEquals(
            "MIME_MISMATCH",
            invalid(LanImportUploadValidator.validateUpload("image.png", "application/pdf", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 13, 10, 26, 10))).code,
        )
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 13, 10, 26, 10, 0, 0)
        assertEquals(
            DocumentKind.IMAGE,
            valid(LanImportUploadValidator.validateUpload("sheet.png", "image/png", pngBytes)).kind,
        )
        val docxBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0, 0)
        assertEquals(
            DocumentKind.DOCX,
            valid(LanImportUploadValidator.validateUpload("doc.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", docxBytes)).kind,
        )
        val txtBytes = "1. 下列哪项正确\nA. 甲\nB. 乙\n答案：A".toByteArray(Charsets.UTF_8)
        assertEquals(
            DocumentKind.TXT,
            valid(LanImportUploadValidator.validateUpload("questions.txt", "text/plain", txtBytes)).kind,
        )
        assertEquals(
            "CONTENT_MISMATCH",
            invalid(LanImportUploadValidator.validateUpload("binary.txt", "text/plain", byteArrayOf(0, 1, 2))).code,
        )
    }

    @Test
    fun enforcesSizeLimitsAndPasteBoundaries() {
        val hugeText = ByteArray(LanImportUploadValidator.MAX_TEXT_BYTES + 1) { 'a'.code.toByte() }
        assertEquals(
            "FILE_TOO_LARGE",
            invalid(LanImportUploadValidator.validateUpload("huge.txt", "text/plain", hugeText)).code,
        )
        val empty = invalid(LanImportUploadValidator.validateUpload("empty.txt", "text/plain", ByteArray(0)))
        assertEquals("EMPTY_FILE", empty.code)

        assertEquals("EMPTY_TEXT", invalid(LanImportUploadValidator.validatePaste("   \n")).code)
        val longPaste = "题".repeat(LanImportUploadValidator.MAX_PASTE_CHARS + 1)
        assertEquals("TEXT_TOO_LARGE", invalid(LanImportUploadValidator.validatePaste(longPaste)).code)
        assertEquals(
            DocumentKind.TXT,
            valid(LanImportUploadValidator.validatePaste("1. 有效题目\n答案：A")).kind,
        )
    }
}
