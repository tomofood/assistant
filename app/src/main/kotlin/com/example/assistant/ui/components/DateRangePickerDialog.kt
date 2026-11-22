package com.example.assistant.ui.components

import androidx.compose.foundation.layout.height
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** 起止日期选择弹窗；DatePicker 的毫秒值按 UTC 零点与 [LocalDate] 互转。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateRangePickerDialog(
  initialFrom: LocalDate?,
  initialTo: LocalDate?,
  onDismiss: () -> Unit,
  onConfirm: (LocalDate, LocalDate) -> Unit,
) {
  val pickerState =
    rememberDateRangePickerState(
      initialSelectedStartDateMillis = initialFrom?.toUtcMillis(),
      initialSelectedEndDateMillis = initialTo?.toUtcMillis(),
    )
  DatePickerDialog(
    onDismissRequest = onDismiss,
    confirmButton = {
      TextButton(
        onClick = {
          val start = pickerState.selectedStartDateMillis?.toUtcDate()
          val end = pickerState.selectedEndDateMillis?.toUtcDate()
          if (start != null && end != null) onConfirm(start, end)
        }
      ) { Text("确定") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
  ) {
    DateRangePicker(state = pickerState, modifier = Modifier.height(520.dp))
  }
}

private fun LocalDate.toUtcMillis(): Long =
  atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcDate(): LocalDate =
  Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
