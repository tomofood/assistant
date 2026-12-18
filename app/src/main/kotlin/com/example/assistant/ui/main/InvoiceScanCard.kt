package com.example.assistant.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.example.assistant.ui.components.ButtonIcon
import com.example.assistant.ui.invoice.ReviewUiState
import com.example.assistant.ui.theme.Dimens

@Composable
internal fun ScanCard(
  state: ReviewUiState,
  onScan: () -> Unit,
  onCancelScan: () -> Unit,
  onCancelPack: () -> Unit,
  onImportLocal: () -> Unit = {},
  scanEnabled: Boolean = true,
  importEnabled: Boolean = true,
) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(Dimens.md), verticalArrangement = Arrangement.spacedBy(Dimens.xs)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("收取发票", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.weight(1f))
        if (state is ReviewUiState.Scanning) {
          Text(
            "扫描中…",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      when (state) {
        is ReviewUiState.Scanning -> {
          Text(state.stage, style = MaterialTheme.typography.bodyMedium)
          Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.total > 0) {
              LinearProgressIndicator(
                progress = { state.done.toFloat() / state.total },
                modifier = Modifier.weight(1f),
              )
            } else {
              LinearProgressIndicator(modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.width(Dimens.xs))
            TextButton(onClick = onCancelScan) {
              ButtonIcon(Icons.Outlined.Clear)
              Text("取消扫描")
            }
          }
        }

        ReviewUiState.Packing -> {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              "正在打包并准备分享…",
              modifier = Modifier.weight(1f),
              style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onCancelPack) { Text("取消打包") }
          }
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        is ReviewUiState.Failed -> {
          Text(
            state.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
          Button(onClick = onScan, enabled = scanEnabled, modifier = Modifier.fillMaxWidth()) {
            ButtonIcon(Icons.Outlined.Search)
            Text("扫描邮箱")
          }
          OutlinedButton(
            onClick = onImportLocal,
            enabled = importEnabled,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text("从微信/手机导入文件")
          }
        }

        else -> {
          Button(onClick = onScan, enabled = scanEnabled, modifier = Modifier.fillMaxWidth()) {
            ButtonIcon(Icons.Outlined.Search)
            Text("扫描邮箱")
          }
          OutlinedButton(
            onClick = onImportLocal,
            enabled = importEnabled,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text("从微信/手机导入文件")
          }
        }
      }
    }
  }
}

// ------------------------------------------------------------------ 发票列表