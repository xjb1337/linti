package com.xjb.linti.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Quiz
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.xjb.linti.ui.theme.LintiPalette

/**
 * 全站高频学习与复习入口的统一图标与语义配色定义。
 */
enum class StudyFeature(val icon: ImageVector) {
    SEQUENCE(Icons.AutoMirrored.Outlined.FactCheck),
    EXAM(Icons.Outlined.Quiz),
    WRONG_BOOK(Icons.Outlined.ErrorOutline),
    FAVORITES(Icons.Outlined.BookmarkBorder),
    FLASHCARDS(Icons.Outlined.Style),
    RECITE(Icons.Outlined.AutoStories),
    TOPIC(Icons.Outlined.Tune),
    EXAM_HISTORY(Icons.Outlined.History),
    AI_QUESTIONS(Icons.Outlined.AutoAwesome),
    ;

    fun iconColor(palette: LintiPalette): Color = when (this) {
        SEQUENCE, EXAM, TOPIC -> palette.primary
        WRONG_BOOK -> palette.error
        FAVORITES -> palette.warning
        FLASHCARDS, AI_QUESTIONS -> palette.aiAccent
        RECITE -> palette.success
        EXAM_HISTORY -> palette.textSecondary
    }

    fun iconBackground(palette: LintiPalette): Color = when (this) {
        SEQUENCE, EXAM, TOPIC -> palette.primaryPale
        WRONG_BOOK -> palette.errorSoft
        FAVORITES -> palette.warningSoft
        FLASHCARDS, AI_QUESTIONS -> palette.aiSoft
        RECITE -> palette.successSoft
        EXAM_HISTORY -> palette.surfaceContainer
    }
}
