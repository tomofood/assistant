package com.example.assistant.ui.reimbursement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.assistant.reimbursement.ReimbursementDateMode
import com.example.assistant.reimbursement.ReimbursementFilter

@Composable
internal fun ReimbursementFilterFields(
  state: ReimbursementListUiState,
  onDateMode: (ReimbursementDateMode) -> Unit,
  onPickRange: () -> Unit,
  onProjectQuery: (String) -> Unit,
  onToggleCategory: (String) -> Unit,
) {
  GroupLabel("日期")
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    DateChip("全部", ReimbursementDateMode.ALL, state.filter, onDateMode)
    DateChip("本年", ReimbursementDateMode.CURRENT_YEAR, state.filter, onDateMode)
    DateChip("上年", ReimbursementDateMode.LAST_YEAR, state.filter, onDateMode)
    FilterChip(
      selected = state.filter.dateMode == ReimbursementDateMode.RANGE,
      onClick = onPickRange,
      label = { Text(rangeChipLabel(state.filter)) },
    )
  }
  if (state.filter.dateMode == ReimbursementDateMode.RANGE &&
    state.filter.dateFrom != null &&
    state.filter.dateTo != null
  ) {
    Text(
      "${state.filter.dateFrom} ~ ${state.filter.dateTo}",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }

  GroupLabel("项目名称")
  OutlinedTextField(
    value = state.filter.projectQuery,
    onValueChange = onProjectQuery,
    singleLine = true,
    placeholder = { Text("包含…") },
    modifier = Modifier.fillMaxWidth(),
  )

  GroupLabel("种类")
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    state.categoryOptions.forEach { category ->
      FilterChip(
        selected = category in state.filter.categories,
        onClick = { onToggleCategory(category) },
        label = { Text(category) },
      )
    }
  }

}

@Composable
private fun DateChip(
  label: String,
  mode: ReimbursementDateMode,
  filter: ReimbursementFilter,
  onDateMode: (ReimbursementDateMode) -> Unit,
) {
  FilterChip(
    selected = filter.dateMode == mode,
    onClick = { onDateMode(mode) },
    label = { Text(label) },
  )
}

private fun rangeChipLabel(filter: ReimbursementFilter): String =
  if (filter.dateMode == ReimbursementDateMode.RANGE &&
    filter.dateFrom != null &&
    filter.dateTo != null
  ) {
    "${filter.dateFrom} ~ ${filter.dateTo}"
  } else {
    "起止日期"
  }

@Composable
private fun GroupLabel(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}