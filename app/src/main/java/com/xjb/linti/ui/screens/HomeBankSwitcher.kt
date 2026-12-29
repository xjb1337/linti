package com.xjb.linti.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.ui.components.LintiSearchField
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalLintiPalette

internal data class BankSwitcherGroup(
    val title: String,
    val banks: List<BankSummary>,
)

internal fun buildBankSwitcherGroups(
    banks: List<BankSummary>,
    pinnedIds: Set<Long>,
    query: String,
): List<BankSwitcherGroup> {
    val trimmed = query.trim()
    val matched = if (trimmed.isEmpty()) {
        banks
    } else {
        banks.filter { it.name.contains(trimmed, ignoreCase = true) }
    }
    val comparator = compareBy<BankSummary>({ it.name.lowercase() }, { it.id })
    val pinned = matched.filter { it.id in pinnedIds }.sortedWith(comparator)
    val regular = matched.filter { it.id !in pinnedIds }.sortedWith(comparator)
    return buildList {
        if (pinned.isNotEmpty()) add(BankSwitcherGroup("置顶", pinned))
        if (regular.isNotEmpty()) add(BankSwitcherGroup(if (pinned.isEmpty()) "题库" else "全部题库", regular))
    }
}

@Composable
internal fun BankSwitcherSheet(
    banks: List<BankSummary>,
    activeBankId: Long?,
    pinnedIds: Set<Long>,
    onSelect: (BankSummary) -> Unit,
    onManageBanks: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    var query by rememberSaveable { mutableStateOf("") }
    val groups = buildBankSwitcherGroups(banks, pinnedIds, query)
    LintiSheet(title = "切换题库", onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
            LintiSearchField(
                query = query,
                onQueryChange = { query = it },
                placeholder = "搜索题库",
                modifier = Modifier.testTag("bank-switcher-search"),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
            ) {
                if (groups.isEmpty()) {
                    Text(
                        text = "未找到题库",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                        modifier = Modifier.padding(vertical = LintiSpacing.lg),
                    )
                }
                groups.forEach { group ->
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textTertiary,
                        modifier = Modifier.padding(vertical = LintiSpacing.xxs),
                    )
                    group.banks.forEach { bank ->
                        val isSelected = bank.id == activeBankId
                        val shape = RoundedCornerShape(LintiRadius.md)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(shape)
                                .background(if (isSelected) palette.primaryPale else palette.surface)
                                .border(
                                    LintiBorders.hairline,
                                    if (isSelected) {
                                        palette.primary.copy(alpha = 0.38f)
                                    } else {
                                        (if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.7f)
                                    },
                                    shape,
                                )
                                .clickable(role = Role.Button) { onSelect(bank) }
                                .padding(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xxs)
                                .testTag("switch-bank-${bank.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                        ) {
                            if (bank.id in pinnedIds) {
                                Icon(
                                    Icons.Outlined.Bookmark,
                                    contentDescription = "已置顶",
                                    tint = palette.primary,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                            Text(
                                text = bank.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${bank.sequenceAnsweredCount}/${bank.questionCount}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = if (isSelected) palette.primary else palette.textSecondary,
                                maxLines = 1,
                            )
                            if (isSelected) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = "当前题库",
                                    tint = palette.primary,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }
            OutlinedActionButton(
                text = "题库中心",
                modifier = Modifier.fillMaxWidth(),
                onClick = onManageBanks,
            )
        }
    }
}
