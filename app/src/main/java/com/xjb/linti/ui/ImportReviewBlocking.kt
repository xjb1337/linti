package com.xjb.linti.ui

import com.xjb.linti.data.import.DraftValidator
import com.xjb.linti.data.import.SplitDraftProblem
import com.xjb.linti.data.import.reason
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.ui.components.DraftEditorFocusTarget

internal data class ImportBlockingIssue(
    val index: Int,
    val reason: String,
)

internal data class ImportBlockingAnalysis(
    val issues: List<ImportBlockingIssue>,
) {
    val count: Int get() = issues.size
}

internal fun analyzeImportBlocking(
    drafts: List<DraftQuestion>,
    splitProblems: Map<Int, SplitDraftProblem>,
    isSplitFile: Boolean,
    requiresValidAnswers: Boolean,
): ImportBlockingAnalysis {
    val strictValidation = isSplitFile || requiresValidAnswers
    val issues = drafts.mapIndexedNotNull { index, draft ->
        val reasons = DraftValidator.validate(draft).reasons.toMutableList()
        splitProblems[index]?.let { problem -> reasons += problem.reason() }
        if (strictValidation && draft.needsReview && reasons.isEmpty()) {
            reasons += draft.reviewReasons.firstOrNull() ?: "需要核对后才能入库"
        }
        reasons.firstOrNull()?.let { ImportBlockingIssue(index, it) }
    }
    return ImportBlockingAnalysis(issues)
}

internal fun importBlockingFocusTarget(reason: String): DraftEditorFocusTarget = when {
    reason.contains("答案") -> DraftEditorFocusTarget.ANSWER
    reason.contains("选项") -> DraftEditorFocusTarget.OPTIONS
    else -> DraftEditorFocusTarget.STEM
}
