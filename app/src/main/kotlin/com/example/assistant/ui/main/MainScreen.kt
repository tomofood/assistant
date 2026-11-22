package com.example.assistant.ui.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.tooling.preview.Preview
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.ui.components.ListHeader
import com.example.assistant.ui.components.TotalBar
import com.example.assistant.ui.invoice.InvoiceReviewViewModel
import com.example.assistant.ui.invoice.ReviewUiState
import com.example.assistant.ui.theme.Theme
import java.math.BigDecimal

/**
 * 发票 tab：扫描状态 + 本次扫描的发票简表 + 「扫描新发票」。
 *
 * 扫描/补全/打包仍由 [InvoiceReviewViewModel] 负责；这里只读它的状态，不新增业务规则。
 */
@Composable
fun MainScreen(
  viewModel: InvoiceReviewViewModel,
  onScan: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val scanned by viewModel.scanned.collectAsStateWithLifecycle()
  InvoiceHomeScreen(
    state = state,
    scanned = scanned,
    onScan = onScan,
    onOpenSettings = onOpenSettings,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InvoiceHomeScreen(
  state: ReviewUiState,
  scanned: List<InvoicePreview>,
  onScan: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  Scaffold(
    topBar = {
      CenterAlignedTopAppBar(
        title = { Text("发票管理") },
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            titleContentColor = MaterialTheme.colorScheme.primary,
          ),
        actions = {
          TextButton(onClick = onOpenSettings) { Text("设置") }
        },
      )
    },
  ) { padding ->
    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
      ScanStatusCard(state = state, scannedCount = scanned.size)

      if (scanned.isEmpty()) {
        Box(
          modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            "还没有扫描记录，点击扫描",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        ListHeader(middleTitle = "项目", amountTitle = "金额")
        LazyColumn(modifier = Modifier.weight(1f)) {
          items(scanned, key = { it.stableId }) { invoice ->
            InvoiceSummaryRow(invoice)
          }
        }
        val totalCents = scanned.sumOf { it.amountCents?.toLong() ?: 0L }
        val missing = scanned.count { it.amountCents == null }
        TotalBar(
          text = "合计 · 共 ${scanned.size} 张 · ${moneyLabel(totalCents)}",
          trailing = if (missing > 0) "$missing 张金额未识别" else null,
          trailingColor = MaterialTheme.colorScheme.error,
        )
      }

      Button(
        onClick = onScan,
        modifier = Modifier.fillMaxWidth().padding(16.dp),
      ) { Text("扫描新发票") }
    }
  }
}

@Composable
private fun ScanStatusCard(state: ReviewUiState, scannedCount: Int) {
  Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
    Column(modifier = Modifier.padding(16.dp)) {
      Text(
        "扫描状态",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        statusTitle(state, scannedCount),
        style = MaterialTheme.typography.titleSmall,
      )
      statusDetail(state)?.let { detail ->
        Text(
          detail,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

private fun statusTitle(state: ReviewUiState, scannedCount: Int): String =
  when (state) {
    ReviewUiState.Idle -> "未扫描"
    is ReviewUiState.Scanning -> "扫描中"
    is ReviewUiState.Editing -> "已扫描 $scannedCount 张"
    is ReviewUiState.Preview -> "已扫描 $scannedCount 张"
    ReviewUiState.Packing -> "正在打包"
    is ReviewUiState.Done -> "最近打包完成"
    is ReviewUiState.Failed -> "扫描未完成"
  }

private fun statusDetail(state: ReviewUiState): String? =
  when (state) {
    ReviewUiState.Idle -> null
    is ReviewUiState.Scanning -> state.stage
    is ReviewUiState.Editing -> "正在补全第 ${state.ordinal}/${state.total} 张：${state.invoice.fileName}"
    is ReviewUiState.Preview -> "待打包：${state.plan.fileName}"
    ReviewUiState.Packing -> "正在生成 ZIP…"
    is ReviewUiState.Done ->
      "${state.result.fileName} · ${state.result.entryNames.size} 张 · ${formatBytes(state.result.sizeBytes)}"
    is ReviewUiState.Failed -> state.message
  }

@Composable
private fun InvoiceSummaryRow(invoice: InvoicePreview) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.Top,
  ) {
    Text(
      invoice.displayDate?.toString() ?: "未识别",
      modifier = Modifier.width(88.dp),
      style = MaterialTheme.typography.bodySmall,
    )
    Text(
      invoice.project ?: "未识别",
      modifier = Modifier.weight(1f),
      style = MaterialTheme.typography.bodyMedium,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.width(8.dp))
    Text(
      invoice.amountCents?.let { moneyLabel(it.toLong()) } ?: "未识别",
      modifier = Modifier.width(88.dp),
      style = MaterialTheme.typography.bodyMedium,
      textAlign = TextAlign.End,
    )
  }
  HorizontalDivider()
}

private fun moneyLabel(cents: Long): String =
  "¥" + BigDecimal.valueOf(cents, 2).toPlainString()

private fun formatBytes(bytes: Long): String =
  when {
    bytes >= 1024L * 1024L ->
      BigDecimal.valueOf(bytes)
        .divide(BigDecimal.valueOf(1024L * 1024L), 2, java.math.RoundingMode.HALF_UP)
        .toPlainString() + " MB"
    bytes >= 1024L ->
      BigDecimal.valueOf(bytes)
        .divide(BigDecimal.valueOf(1024L), 1, java.math.RoundingMode.HALF_UP)
        .toPlainString() + " KB"
    else -> "$bytes B"
  }

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun InvoiceHomePreview() {
  Theme {
    InvoiceHomeScreen(
      state = ReviewUiState.Idle,
      scanned = emptyList(),
      onScan = {},
      onOpenSettings = {},
    )
  }
}
