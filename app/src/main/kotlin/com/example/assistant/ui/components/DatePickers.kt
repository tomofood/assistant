package com.example.assistant.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.assistant.ui.theme.Dimens
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * 单日期选择弹窗：大圆角、与编辑弹窗同一套视觉，日历占满可用宽度。
 *
 * 日历为自绘的 [AppMonthCalendar]（不用 M3 DatePicker），头部统一展示「标题 + 已选日期」。
 */
@Composable
fun AppDatePickerDialog(
  initial: LocalDate?,
  onDismiss: () -> Unit,
  onConfirm: (LocalDate) -> Unit,
  title: String = "选择日期",
) {
  var selected by remember(initial) { mutableStateOf(initial) }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Box(
      modifier = Modifier.fillMaxSize().padding(horizontal = Dimens.md, vertical = Dimens.lg),
      contentAlignment = Alignment.Center,
    ) {
      Surface(
        modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 6.dp,
      ) {
        Column(modifier = Modifier.padding(bottom = Dimens.xs)) {
          PickerHeader(
            title = title,
            subtitle = selected?.let(::formatDate) ?: "请选择日期",
            onClose = onDismiss,
          )
          AppMonthCalendar(
            selected = selected,
            onSelect = { selected = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.xs),
          )
          PickerActions(
            confirmEnabled = selected != null,
            onDismiss = onDismiss,
            onConfirm = { selected?.let(onConfirm) },
          )
        }
      }
    }
  }
}

/**
 * 起止日期选择弹窗：全屏卡片式布局，单月日历 + 「开始 / 结束」两个端点。
 *
 * 先点端点再点日历写入该端点；选择后自动保证开始 ≤ 结束，不再把两个月份并排塞进小弹窗
 * （旧实现写死 520dp、右侧月份被裁切）。
 */
@Composable
fun AppDateRangePickerDialog(
  initialFrom: LocalDate?,
  initialTo: LocalDate?,
  onDismiss: () -> Unit,
  onConfirm: (LocalDate, LocalDate) -> Unit,
  title: String = "选择起止日期",
) {
  var from by remember { mutableStateOf(initialFrom) }
  var to by remember { mutableStateOf(initialTo) }
  var editingStart by remember { mutableStateOf(initialTo == null) }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
      Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        PickerHeader(
          title = title,
          subtitle = "先选一端，再选另一端；开始日期不会晚于结束日期",
          onClose = onDismiss,
        )
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md),
          horizontalArrangement = Arrangement.spacedBy(Dimens.sm),
        ) {
          RangeEndpoint(
            label = "开始日期",
            value = from?.let(::formatDate) ?: "未选择",
            selected = editingStart,
            onClick = { editingStart = true },
            modifier = Modifier.weight(1f),
          )
          RangeEndpoint(
            label = "结束日期",
            value = to?.let(::formatDate) ?: "未选择",
            selected = !editingStart,
            onClick = { editingStart = false },
            modifier = Modifier.weight(1f),
          )
        }
        Column(
          modifier =
            Modifier.weight(1f)
              .fillMaxWidth()
              .verticalScroll(rememberScrollState())
              .padding(horizontal = Dimens.xs),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          AppMonthCalendar(
            selected = if (editingStart) from else to,
            initialMonth =
              YearMonth.from(
                (if (editingStart) from ?: to else to ?: from) ?: LocalDate.now()
              ),
            onSelect = { picked ->
              if (editingStart) {
                from = picked
                if (to != null && picked.isAfter(to)) to = picked
              } else {
                to = picked
                if (from != null && picked.isBefore(from)) from = picked
              }
            },
            modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
          )
        }
        Surface(tonalElevation = 3.dp) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md, vertical = Dimens.xs),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = rangeSummary(from, to),
              modifier = Modifier.weight(1f),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 2,
            )
            Spacer(Modifier.width(Dimens.xs))
            TextButton(onClick = onDismiss) { Text("取消") }
            Spacer(Modifier.width(Dimens.xs))
            Button(
              onClick = {
                val start = from
                val end = to
                if (start != null && end != null) onConfirm(start, end)
              },
              enabled = from != null && to != null,
            ) { Text("确定") }
          }
        }
      }
    }
  }
}

@Composable
private fun PickerHeader(title: String, subtitle: String, onClose: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(start = Dimens.md, end = Dimens.xs, top = Dimens.sm),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      Text(
        subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
    IconButton(onClick = onClose) {
      Icon(Icons.Filled.Close, contentDescription = "关闭")
    }
  }
}

@Composable
private fun PickerActions(
  confirmEnabled: Boolean,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md),
    horizontalArrangement = Arrangement.End,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    TextButton(onClick = onDismiss) { Text("取消") }
    Spacer(Modifier.width(Dimens.xs))
    Button(onClick = onConfirm, enabled = confirmEnabled) { Text("确定") }
  }
}

@Composable
private fun RangeEndpoint(
  label: String,
  value: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.heightIn(min = 56.dp).clickable(onClick = onClick),
    shape = MaterialTheme.shapes.medium,
    color =
      if (selected) MaterialTheme.colorScheme.primaryContainer
      else MaterialTheme.colorScheme.surface,
    tonalElevation = if (selected) 0.dp else 2.dp,
    border =
      if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(modifier = Modifier.padding(horizontal = Dimens.sm, vertical = Dimens.xs)) {
      Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        value,
        style = MaterialTheme.typography.titleSmall,
        color =
          if (selected) MaterialTheme.colorScheme.onPrimaryContainer
          else MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Start,
      )
    }
  }
}

private fun rangeSummary(from: LocalDate?, to: LocalDate?): String =
  when {
    from == null && to == null -> "还没有选择日期"
    from == null -> "请选择开始日期"
    to == null -> "请选择结束日期"
    else -> formatDate(from) + " ~ " + formatDate(to)
  }

private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

private fun formatDate(date: LocalDate): String = date.format(DATE_FORMAT)

