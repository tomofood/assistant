package com.example.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.assistant.ui.theme.Dimens
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/**
 * 自绘月历：替代 Material3 的 DatePicker。
 *
 * M3 1.4.0 的星期栏文案取自系统 Locale（中文会得到「星期日」这类多字标签），
 * 且组件没有公开参数可以改文案，窄屏/大字号下会被裁成同一个「星」。
 * 这里固定单字 日 一 二 三 四 五 六，宽度固定为 7 等分，任何字号都不会被误裁。
 *
 * [initialMonth] 变化时（例如起止日期在「开始/结束」之间切换）会把显示月份重置到该月。
 */
@Composable
fun AppMonthCalendar(
  selected: LocalDate?,
  onSelect: (LocalDate) -> Unit,
  modifier: Modifier = Modifier,
  initialMonth: YearMonth = YearMonth.from(selected ?: LocalDate.now()),
) {
  var month by remember(initialMonth) { mutableStateOf(initialMonth) }
  val today = remember { LocalDate.now() }

  Column(modifier = modifier) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TextButton(
        onClick = { month = month.minusYears(1) },
        contentPadding = PaddingValues(horizontal = Dimens.xs),
      ) {
        Text("«")
      }
      IconButton(onClick = { month = month.minusMonths(1) }) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上个月")
      }
      Text(
        text = "${month.year}年${month.monthValue}月",
        modifier = Modifier.weight(1f),
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.titleSmall,
      )
      IconButton(onClick = { month = month.plusMonths(1) }) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下个月")
      }
      TextButton(
        onClick = { month = month.plusYears(1) },
        contentPadding = PaddingValues(horizontal = Dimens.xs),
      ) {
        Text("»")
      }
    }

    Row(modifier = Modifier.fillMaxWidth().padding(top = Dimens.xs)) {
      WEEKDAY_LABELS.forEach { label ->
        Text(
          text = label,
          modifier = Modifier.weight(1f),
          textAlign = TextAlign.Center,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    monthCellDates(month).chunked(7).forEach { week ->
      Row(modifier = Modifier.fillMaxWidth()) {
        week.forEach { date ->
          Box(
            modifier = Modifier.weight(1f).aspectRatio(1f).padding(2.dp),
            contentAlignment = Alignment.Center,
          ) {
            if (date != null) {
              DayCell(
                date = date,
                selected = date == selected,
                today = date == today,
                onClick = { onSelect(date) },
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun DayCell(
  date: LocalDate,
  selected: Boolean,
  today: Boolean,
  onClick: () -> Unit,
) {
  val shape = CircleShape
  val background =
    when {
      selected -> MaterialTheme.colorScheme.primary
      else -> Color.Transparent
    }
  val textColor =
    when {
      selected -> MaterialTheme.colorScheme.onPrimary
      today -> MaterialTheme.colorScheme.primary
      else -> MaterialTheme.colorScheme.onSurface
    }
  Box(
    modifier =
      Modifier.fillMaxSize()
        .clip(shape)
        .background(background)
        .then(
          if (today && !selected) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, shape)
          else Modifier
        )
        .clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = date.dayOfMonth.toString(),
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = if (selected || today) FontWeight.Medium else FontWeight.Normal,
      color = textColor,
    )
  }
}

/**
 * 一个月的 42 个格子（6 行 × 7 列），前后用 null 补齐。
 *
 * 纯函数，供 JVM 单测固定格数与首日偏移。
 */
internal fun monthCellDates(
  month: YearMonth,
  firstDayOfWeek: DayOfWeek = DayOfWeek.SUNDAY,
): List<LocalDate?> {
  val offset = (month.atDay(1).dayOfWeek.value - firstDayOfWeek.value + 7) % 7
  val cells = MutableList<LocalDate?>(42) { null }
  for (day in 1..month.lengthOfMonth()) {
    cells[offset + day - 1] = month.atDay(day)
  }
  return cells
}

private val WEEKDAY_LABELS = listOf("日", "一", "二", "三", "四", "五", "六")
