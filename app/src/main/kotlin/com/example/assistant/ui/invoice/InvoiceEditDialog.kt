package com.example.assistant.ui.invoice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.assistant.invoice.AmountInput
import com.example.assistant.invoice.AmountParse
import com.example.assistant.invoice.InvoiceEditDraft
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.ui.components.AppEditDialog
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 打包前的强制补全弹窗：五字段任一为空就出现，关不掉，必须保存或放弃。
 *
 * 规则见 README §4.5.4；编辑只改内存，不写回 PDF/OFD/XML。
 * 样式走统一的 [AppEditDialog]（大圆角、16dp 内边距、12dp 字段间距）。
 */
@Composable
internal fun InvoiceEditDialog(
  invoice: InvoicePreview,
  ordinal: Int,
  total: Int,
  message: String?,
  onSave: (InvoiceEditDraft) -> Unit,
  onAbandon: () -> Unit,
  onCancelPack: () -> Unit,
) {
  var number by remember(invoice.stableId) { mutableStateOf(invoice.invoiceNumber.orEmpty()) }
  var project by remember(invoice.stableId) { mutableStateOf(invoice.project.orEmpty()) }
  var seller by remember(invoice.stableId) { mutableStateOf(invoice.seller.orEmpty()) }
  var amountText by remember(invoice.stableId) { mutableStateOf(AmountInput.format(invoice.amountCents)) }
  var date by remember(invoice.stableId) { mutableStateOf(invoice.displayDate) }
  var amountError by remember(invoice.stableId) { mutableStateOf<String?>(null) }
  var showPicker by remember(invoice.stableId) { mutableStateOf(false) }

  val amountParse = AmountInput.parse(amountText)

  // 换下一张时要收掉键盘与焦点：否则光标留在上一个字段，输入法浮层会盖住底部按钮。
  val focusManager = LocalFocusManager.current
  LaunchedEffect(invoice.stableId) { focusManager.clearFocus() }

  AppEditDialog(
    // 返回键等同「取消打包」：结束本轮打包，已扫描列表保留。
    onDismiss = onCancelPack,
    properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
    header = {
      Text(
        "补全发票信息（$ordinal/$total）",
        modifier = Modifier.weight(1f),
        style = MaterialTheme.typography.titleMedium,
      )
      TextButton(onClick = onCancelPack) { Text("取消打包") }
    },
  ) {
    Text(
      "有字段为空，这张票必须填写完整或放弃后才能继续。",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    OutlinedTextField(
      value = invoice.fileName,
      onValueChange = {},
      readOnly = true,
      singleLine = false,
      label = { Text("文件名（只读）") },
      modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
      value = number,
      onValueChange = { number = it },
      singleLine = true,
      label = { Text("发票号码") },
      modifier = Modifier.fillMaxWidth(),
    )

    Row(verticalAlignment = Alignment.CenterVertically) {
      OutlinedTextField(
        value = date?.toString().orEmpty(),
        onValueChange = {},
        readOnly = true,
        singleLine = true,
        label = { Text("日期") },
        placeholder = { Text("未设置") },
        modifier = Modifier.weight(1f),
      )
      Spacer(Modifier.width(8.dp))
      TextButton(onClick = { showPicker = true }) { Text("选择") }
      TextButton(onClick = { date = null }) { Text("清空") }
    }

    OutlinedTextField(
      value = project,
      onValueChange = { project = it },
      singleLine = true,
      label = { Text("项目") },
      modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
      value = amountText,
      onValueChange = {
        amountText = it
        amountError =
          if (AmountInput.parse(it) is AmountParse.Invalid) "金额格式不对，最多两位小数" else null
      },
      singleLine = true,
      isError = amountError != null,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
      label = { Text("金额（元）") },
      supportingText = { Text(amountError ?: "可填 500 或 500.50，留空表示未识别") },
      modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
      value = seller,
      onValueChange = { seller = it },
      singleLine = true,
      label = { Text("销售方") },
      modifier = Modifier.fillMaxWidth(),
    )

    if (message != null) {
      Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(modifier = Modifier.weight(1f)) {
        Button(
          onClick = {
            if (amountParse is AmountParse.Invalid) {
              amountError = "金额格式不对，最多两位小数"
              return@Button
            }
            onSave(
              InvoiceEditDraft(
                invoiceNumber = number,
                displayDate = date,
                project = project,
                amountCents = (amountParse as? AmountParse.Cents)?.value,
                seller = seller,
              )
            )
          },
          modifier = Modifier.fillMaxWidth(),
        ) { Text("保存") }
        Text(
          "保存后会继续处理下一张；仍有空字段时不能退出。",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Column(modifier = Modifier.weight(1f)) {
        OutlinedButton(onClick = onAbandon, modifier = Modifier.fillMaxWidth()) { Text("放弃") }
        Text(
          "放弃这张发票，不进入打包列表。",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }

  if (showPicker) {
    InvoiceDatePickerDialog(
      initial = date,
      onDismiss = { showPicker = false },
      onConfirm = {
        date = it
        showPicker = false
      },
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InvoiceDatePickerDialog(
  initial: LocalDate?,
  onDismiss: () -> Unit,
  onConfirm: (LocalDate) -> Unit,
) {
  val pickerState =
    rememberDatePickerState(
      initialSelectedDateMillis = initial?.toUtcMillis(),
    )
  DatePickerDialog(
    onDismissRequest = onDismiss,
    confirmButton = {
      TextButton(
        onClick = {
          val millis = pickerState.selectedDateMillis ?: return@TextButton
          onConfirm(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
        }
      ) { Text("确定") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
  ) {
    DatePicker(state = pickerState)
  }
}

private fun LocalDate.toUtcMillis(): Long =
  atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
