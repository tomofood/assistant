package com.example.assistant.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.assistant.data.settings.InvoiceScanSettings
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.ui.components.ButtonIcon
import com.example.assistant.ui.theme.Dimens

@Composable
internal fun InvoiceFilterCard(settings: InvoiceScanSettings, onAdjust: () -> Unit) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(Dimens.md), verticalArrangement = Arrangement.spacedBy(Dimens.xs)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("当前筛选条件", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onAdjust) {
          ButtonIcon(Icons.Outlined.Settings)
          Text("调整")
        }
      }
      InfoLine("日期", rangeLabel(settings.range))
      InfoLine("扫描范围", "最新 ${settings.limit} 封邮件")
    }
  }
}

@Composable
private fun InfoLine(label: String, value: String) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(
      label,
      modifier = Modifier.width(72.dp),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(value, style = MaterialTheme.typography.bodyMedium)
  }
}

internal fun rangeLabel(range: InvoiceScanRange): String =
  when (range) {
    InvoiceScanRange.All -> "不限"
    InvoiceScanRange.Last5Days -> "最近 5 天"
    InvoiceScanRange.Last7Days -> "最近 7 天"
    is InvoiceScanRange.Between -> "${range.start} ~ ${range.end}"
  }

// ------------------------------------------------------------------ 收取发票