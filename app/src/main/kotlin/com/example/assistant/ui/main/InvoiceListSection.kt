package com.example.assistant.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.ui.components.ButtonIcon
import com.example.assistant.ui.components.RecordRow
import com.example.assistant.ui.format.amountLabel
import com.example.assistant.ui.format.dateLabel
import com.example.assistant.ui.invoice.InvoiceSelection
import com.example.assistant.ui.theme.Dimens

@Composable
internal fun ListHeaderSection(
  batchMode: Boolean,
  showClear: Boolean,
  clearEnabled: Boolean,
  onClearTemporaryFiles: () -> Unit,
  onBatchModeChange: (Boolean) -> Unit,
  onSelectAll: () -> Unit,
  onClearSelection: () -> Unit,
) {
  Surface(
    color = CardDefaults.cardColors().containerColor,
    shape = RoundedCornerShape(topStart = Dimens.sm, topEnd = Dimens.sm),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .padding(start = Dimens.md, end = Dimens.sm, top = Dimens.xs),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          "发票列表",
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.titleMedium,
        )
        if (showClear) {
          IconButton(
            onClick = onClearTemporaryFiles,
            enabled = clearEnabled,
            modifier = Modifier.size(40.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.Delete,
              contentDescription = "清理临时文件",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      Row(
        modifier =
          Modifier.fillMaxWidth()
            .clickable { onBatchModeChange(!batchMode) }
            .padding(horizontal = Dimens.md, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("批量选择", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (batchMode) {
          TextButton(onClick = onSelectAll) { Text("全选") }
          TextButton(onClick = onClearSelection) { Text("全不选") }
        }
        Switch(
          checked = batchMode,
          onCheckedChange = onBatchModeChange,
        )
      }
    }
  }
}

@Composable
internal fun EmptyInvoiceList(
  modifier: Modifier,
  clearEnabled: Boolean,
  onClearTemporaryFiles: () -> Unit,
) {
  Surface(
    color = CardDefaults.cardColors().containerColor,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(Dimens.lg),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(Dimens.xs),
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Outlined.List,
        contentDescription = null,
        modifier = Modifier.size(64.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.height(Dimens.xs))
      Text(
        "还没有扫描到发票。",
        style = MaterialTheme.typography.titleSmall,
        textAlign = TextAlign.Center,
      )
      Text(
        "点击上面的 扫描邮箱 按钮开始扫描，或在设置里放宽筛选条件",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      TextButton(onClick = onClearTemporaryFiles, enabled = clearEnabled) {
        Text("清理临时文件")
      }
    }
  }
}

@Composable
internal fun InvoiceListHeader(showCheckbox: Boolean, containerColor: androidx.compose.ui.graphics.Color) {
  Surface(color = containerColor, modifier = Modifier.fillMaxWidth()) {
    Column {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.rowHorizontal, vertical = Dimens.rowVertical),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (showCheckbox) Spacer(Modifier.width(Dimens.checkboxSlot + 4.dp))
        Text(
          "日期",
          modifier = Modifier.width(Dimens.dateColumn),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          "项目",
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          "金额",
          modifier = Modifier.width(Dimens.amountColumn),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.End,
        )
      }
      HorizontalDivider()
    }
  }
}

@Composable
internal fun InvoiceRow(
  invoice: InvoicePreview,
  showCheckbox: Boolean,
  checked: Boolean,
  onToggle: () -> Unit,
  containerColor: androidx.compose.ui.graphics.Color,
) {
  RecordRow(
    date = dateLabel(invoice.displayDate),
    amountText = amountLabel(invoice.amountCents),
    selected = checked,
    batchMode = showCheckbox,
    onToggle = onToggle,
    modifier = Modifier.background(containerColor),
    rowClick = if (showCheckbox) onToggle else null,
  ) {
    Text(
      invoice.project ?: "未识别",
      style = MaterialTheme.typography.bodyMedium,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
internal fun ListFooter(
  scanned: List<InvoicePreview>,
  selectedIds: Set<String>,
  batchMode: Boolean,
  packing: Boolean,
  canPack: Boolean,
  onPackAndShare: () -> Unit,
  onCancelPack: () -> Unit,
) {
  Surface(
    color = CardDefaults.cardColors().containerColor,
    shape = RoundedCornerShape(bottomStart = Dimens.sm, bottomEnd = Dimens.sm),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = Dimens.md)) {
      if (scanned.isNotEmpty()) {
        Text(
          InvoiceSelection.summaryText(scanned, selectedIds, batchMode),
          modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md, vertical = Dimens.xs),
          style = MaterialTheme.typography.titleSmall,
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.md),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Button(
          onClick = onPackAndShare,
          enabled = canPack,
          modifier = Modifier.weight(1f),
        ) {
          ButtonIcon(Icons.Outlined.Share)
          Text(if (packing) "正在打包…" else "打包并分享")
        }
        if (packing) {
          Spacer(Modifier.width(Dimens.xs))
          TextButton(onClick = onCancelPack) { Text("取消打包") }
        }
      }
    }
  }
}