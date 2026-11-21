package com.example.assistant.ui.invoice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.assistant.invoice.AmountInput
import com.example.assistant.invoice.AmountParse
import com.example.assistant.invoice.BundleResult
import com.example.assistant.invoice.InvoiceEditDraft
import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.share.ShareChannel
import com.example.assistant.share.ShareOutcome
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 发票打包向导：扫描 → 逐张补全 null 字段 → 打包前列表 → ZIP。
 *
 * 前三步 + 打包结果；ZIP 落在私有目录 `archives/`，结果页可分享到微信会话或系统面板。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvoiceReviewScreen(
  onBack: () -> Unit,
  viewModel: InvoiceReviewViewModel,
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val shareOutcome by viewModel.shareOutcome.collectAsStateWithLifecycle()
  val sharing by viewModel.sharing.collectAsStateWithLifecycle()

  Scaffold(
    topBar = {
      CenterAlignedTopAppBar(
        title = { Text("发票打包") },
        navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
      )
    }
  ) { padding ->
    Box(modifier = Modifier.fillMaxSize().padding(padding)) {
      when (val current = state) {
        ReviewUiState.Idle ->
          CenteredColumn {
            Text("扫描邮箱里的发票，逐张补全缺失字段后打包成一个 ZIP。")
            Spacer(Modifier.height(16.dp))
            Button(onClick = { viewModel.start() }) { Text("开始扫描") }
          }

        is ReviewUiState.Scanning ->
          CenteredColumn {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text(current.stage)
          }

        is ReviewUiState.Editing ->
          InvoiceEditDialog(
            invoice = current.invoice,
            ordinal = current.ordinal,
            total = current.total,
            message = current.message,
            onSave = viewModel::save,
            onAbandon = viewModel::abandon,
          )

        is ReviewUiState.Preview ->
          BundlePreview(
            rows = current.rows,
            totalYuan = current.plan.totalYuan,
            onPack = viewModel::pack,
          )

        ReviewUiState.Packing ->
          CenteredColumn {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text("正在打包…")
          }

        is ReviewUiState.Done ->
          BundleDone(
            result = current.result,
            shareOutcome = shareOutcome,
            sharing = sharing,
            onShare = viewModel::share,
            onRestart = viewModel::reset,
          )

        is ReviewUiState.Failed ->
          CenteredColumn {
            Text(current.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Button(onClick = viewModel::reset) { Text("重新开始") }
          }
      }
    }
  }
}

@Composable
private fun CenteredColumn(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
  Column(
    modifier = Modifier.fillMaxSize().padding(24.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
    content = content,
  )
}

// ------------------------------------------------------------------ 一、逐张补全

@Composable
private fun InvoiceEditDialog(
  invoice: InvoicePreview,
  ordinal: Int,
  total: Int,
  message: String?,
  onSave: (InvoiceEditDraft) -> Unit,
  onAbandon: () -> Unit,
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

  // 关不掉：点外部/返回键都不退出，必须保存或放弃（README §4.5.4 的强制补全）。
  Dialog(
    onDismissRequest = {},
    properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
  ) {
    Surface(shape = MaterialTheme.shapes.large) {
      Column(
        modifier = Modifier
          .padding(20.dp)
          .fillMaxWidth()
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text("补全发票信息（$ordinal/$total）", style = MaterialTheme.typography.titleMedium)
        Text(
          "有字段为空，这张票必须填写完整或放弃后才能继续。",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // 文件名只读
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
            amountError = if (AmountInput.parse(it) is AmountParse.Invalid) "金额格式不对，最多两位小数" else null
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

        Spacer(Modifier.height(4.dp))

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

// ------------------------------------------------------------------ 二、打包前列表

@Composable
private fun BundlePreview(
  rows: List<InvoicePreview>,
  totalYuan: String?,
  onPack: () -> Unit,
) {
  Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
    Text("打包前确认（${rows.size} 张）", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(8.dp))
    Row(modifier = Modifier.fillMaxWidth()) {
      Text("日期", modifier = Modifier.width(96.dp), style = MaterialTheme.typography.labelLarge)
      Text("项目", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
      Text("金额", modifier = Modifier.width(84.dp), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
    }
    HorizontalDivider(Modifier.padding(vertical = 4.dp))

    LazyColumn(modifier = Modifier.weight(1f)) {
      items(rows, key = { it.stableId }) { invoice ->
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
          Text(
            invoice.displayDate?.toString() ?: "未识别",
            modifier = Modifier.width(96.dp),
            style = MaterialTheme.typography.bodyMedium,
          )
          Text(
            invoice.project ?: "未识别",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            invoice.amountCents?.let { "¥" + BigDecimal.valueOf(it.toLong(), 2).toPlainString() } ?: "未识别",
            modifier = Modifier.width(84.dp),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
          )
        }
        HorizontalDivider()
      }
    }

    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Row(modifier = Modifier.fillMaxWidth()) {
      Text("合计 ${rows.size} 张", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
      Text(
        totalYuan?.let { "¥$it" } ?: "金额未识别",
        style = MaterialTheme.typography.titleSmall,
      )
    }
    Spacer(Modifier.height(12.dp))
    Button(onClick = onPack, modifier = Modifier.fillMaxWidth()) { Text("继续打包") }
  }
}

// ------------------------------------------------------------------ 三、结果

@Composable
private fun BundleDone(
  result: BundleResult,
  shareOutcome: ShareOutcome?,
  sharing: Boolean,
  onShare: () -> Unit,
  onRestart: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text("打包完成", style = MaterialTheme.typography.titleMedium)
    Text(result.fileName, style = MaterialTheme.typography.bodyLarge)
    Text("目录：${result.file.parentFile?.absolutePath}", style = MaterialTheme.typography.bodySmall)
    Text("张数：${result.entryNames.size}（只数 PDF）")
    Text("大小：${formatBytes(result.sizeBytes)}")
    Text("头探测 PK\\x03\\x04：${if (result.headerOk) "通过" else "失败"}")
    Text("尾探测 PK\\x05\\x06：${if (result.tailOk) "通过" else "失败"}")
    if (result.skipped.isNotEmpty()) {
      Text("跳过 ${result.skipped.size} 项：", color = MaterialTheme.colorScheme.error)
      result.skipped.forEach { Text("· $it", style = MaterialTheme.typography.bodySmall) }
    }
    Spacer(Modifier.height(8.dp))
    Text("ZIP 内文件：", style = MaterialTheme.typography.titleSmall)
    result.entryNames.forEach { Text("· $it", style = MaterialTheme.typography.bodySmall) }
    Spacer(Modifier.height(16.dp))
    HorizontalDivider()
    Spacer(Modifier.height(8.dp))
    Text("分享", style = MaterialTheme.typography.titleSmall)
    Button(
      onClick = onShare,
      enabled = !sharing,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(if (sharing) "正在分享…" else "分享 ZIP")
    }
    shareOutcome?.let { outcome ->
      Spacer(Modifier.height(4.dp))
      Text(
        outcome.message,
        style = MaterialTheme.typography.bodySmall,
        color =
          if (outcome.accepted) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.error,
      )
      val channelText =
        when (outcome.channel) {
          ShareChannel.WECHAT_SESSION -> "微信会话"
          ShareChannel.SYSTEM -> "系统分享"
        }
      Text("通道：$channelText", style = MaterialTheme.typography.bodySmall)
      outcome.reason?.let { reason ->
        Text(
          "回退原因：$reason",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
      }
    }
    Spacer(Modifier.height(16.dp))
    Button(onClick = onRestart, modifier = Modifier.fillMaxWidth()) { Text("重新开始") }
  }
}

private fun formatBytes(bytes: Long): String =
  when {
    bytes >= 1024L * 1024L ->
      BigDecimal.valueOf(bytes).divide(BigDecimal.valueOf(1024L * 1024L), 2, java.math.RoundingMode.HALF_UP)
        .toPlainString() + " MB"
    bytes >= 1024L ->
      BigDecimal.valueOf(bytes).divide(BigDecimal.valueOf(1024L), 1, java.math.RoundingMode.HALF_UP)
        .toPlainString() + " KB"
    else -> "$bytes B"
  }
