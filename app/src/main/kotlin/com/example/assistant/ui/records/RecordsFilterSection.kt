package com.example.assistant.ui.records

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
import com.example.assistant.records.RecordCategory
import com.example.assistant.records.RecordDateMode
import com.example.assistant.records.RecordFilter

@Composable
internal fun RecordFilterFields(
  state: RecordsUiState,
  onDateMode: (RecordDateMode) -> Unit,
  onPickRange: () -> Unit,
  onCompanyQuery: (String) -> Unit,
  onLocationQuery: (String) -> Unit,
  onToggleCategory: (String) -> Unit,
  onToggleReason: (String) -> Unit,
) {
  GroupLabel("日期")
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    DateChip("全部", RecordDateMode.ALL, state.filter, onDateMode)
    DateChip("本月", RecordDateMode.THIS_MONTH, state.filter, onDateMode)
    DateChip("上月", RecordDateMode.LAST_MONTH, state.filter, onDateMode)
    DateChip("本年", RecordDateMode.THIS_YEAR, state.filter, onDateMode)
    DateChip("上年", RecordDateMode.LAST_YEAR, state.filter, onDateMode)
    FilterChip(
      selected = state.filter.dateMode == RecordDateMode.RANGE,
      onClick = onPickRange,
      label = { Text(rangeChipLabel(state.filter)) },
    )
  }

  GroupLabel("企业名称")
  OutlinedTextField(
    value = state.filter.companyQuery,
    onValueChange = onCompanyQuery,
    singleLine = true,
    placeholder = { Text("包含…") },
    modifier = Modifier.fillMaxWidth(),
  )

  GroupLabel("地点")
  OutlinedTextField(
    value = state.filter.locationQuery,
    onValueChange = onLocationQuery,
    singleLine = true,
    placeholder = { Text("包含…") },
    modifier = Modifier.fillMaxWidth(),
  )

  GroupLabel("报告类别")
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    RecordCategory.BUILT_IN.forEach { category ->
      FilterChip(
        selected = category in state.filter.categories,
        onClick = { onToggleCategory(category) },
        label = { Text(category) },
      )
    }
  }

  GroupLabel("事由")
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    state.reasonOptions.forEach { reason ->
      FilterChip(
        selected = reason in state.filter.reasons,
        onClick = { onToggleReason(reason) },
        label = { Text(reason) },
      )
    }
  }

}

@Composable
private fun DateChip(
  label: String,
  mode: RecordDateMode,
  filter: RecordFilter,
  onDateMode: (RecordDateMode) -> Unit,
) {
  FilterChip(
    selected = filter.dateMode == mode,
    onClick = { onDateMode(mode) },
    label = { Text(label) },
  )
}

private fun rangeChipLabel(filter: RecordFilter): String =
  if (filter.dateMode == RecordDateMode.RANGE && filter.dateFrom != null && filter.dateTo != null) {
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