package com.xjb.linti.data.db

data class BankStatsRow(
    val id: Long,
    val name: String,
    val note: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val questionCount: Int,
    val wrongCount: Int,
    val pendingWrongCount: Int,
    val correctedWrongCount: Int,
    val favoriteCount: Int,
    val noteCount: Int,
    val sequenceIndex: Int,
    val sequenceAnsweredCount: Int,
    val lastOpenedAt: Long?,
    val answeredCount: Int = sequenceAnsweredCount,
    val lastPracticedAt: Long? = lastOpenedAt,
)

data class WrongQuestionRow(
    val questionId: Long,
    val bankId: Long,
    val bankName: String,
    val wrongCount: Int,
    val lastWrongAt: Long,
    val corrected: Boolean,
    val pendingReview: Boolean,
    val correctStreak: Int,
    val masteredAt: Long?,
    val sourceNumber: String,
    val type: String,
    val stem: String,
    val tags: String? = null,
    val knowledgePoint: String? = null,
    val mistakeReason: String? = null,
)

data class FavoriteQuestionRow(
    val questionId: Long,
    val bankId: Long,
    val bankName: String,
    val type: String,
    val stem: String,
    val answer: String,
    val createdAt: Long,
)

data class NoteQuestionRow(
    val questionId: Long,
    val bankId: Long,
    val bankName: String,
    val type: String,
    val stem: String,
    val content: String,
    val createdAt: Long,
    val updatedAt: Long,
)

data class AttemptStatRow(
    val questionId: Long,
    val totalCount: Int,
    val correctCount: Int,
)

data class WrongMistakeReasonRow(
    val questionId: Long,
    val mistakeReason: String?,
)
