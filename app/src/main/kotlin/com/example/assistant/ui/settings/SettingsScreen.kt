package com.example.assistant.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.assistant.invoice.InvoiceScanRange
import com.example.assistant.ui.components.AppScaffold
import com.example.assistant.ui.components.DateRangePickerDialog
import com.example.assistant.ui.components.LoadingButton
import com.example.assistant.ui.theme.Dimens

/**
 * 设置页：发票扫描默认参数、IMAP 凭据、OSS 配置、微信 AppID（只读）。
 *
 * 保存按钮都先做服务器/OSS 探测，成功后才落库；Secret 与授权码使用密码输入框。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  var showScanRangePicker by remember { mutableStateOf(false) }

  AppScaffold(title = "设置", onBack = onBack) { padding ->
    if (state.loading) {
      Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
      }
      return@AppScaffold
    }

    Column(
      modifier =
        Modifier.fillMaxSize()
          .padding(padding)
          .verticalScroll(rememberScrollState())
          .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      SectionTitle("邮箱（IMAP）")
      OutlinedTextField(
        value = state.imapUser,
        onValueChange = viewModel::setImapUser,
        label = { Text("QQ 邮箱") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        modifier = Modifier.fillMaxWidth(),
      )
      OutlinedTextField(
        value = state.imapAuthCode,
        onValueChange = viewModel::setImapAuthCode,
        label = { Text("授权码") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        supportingText = { Text("保存前会先登录 imap.qq.com:993 验证") },
        modifier = Modifier.fillMaxWidth(),
      )
      LoadingButton(
        text = "验证并保存",
        loadingText = "正在验证…",
        loading = state.imapBusy,
        onClick = viewModel::saveImap,
      )
      state.imapMessage?.let { Message(it, isError = state.imapMessageIsError) }

      HorizontalDivider()

      SectionTitle("发票扫描")
      Text(
        "默认扫描时间范围",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      ScanRangeChips(
        selected = state.scanRange,
        onSelectPreset = viewModel::setScanRange,
        onPickBetween = { showScanRangePicker = true },
      )
      (state.scanRange as? InvoiceScanRange.Between)?.let { between ->
        OutlinedButton(onClick = { showScanRangePicker = true }) {
          Text("${between.start} 至 ${between.end}")
        }
      }
      Text(
        "扫描收件箱最近 ${state.scanLimitText.ifBlank { "N" }} 封邮件",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      OutlinedTextField(
        value = state.scanLimitText,
        onValueChange = viewModel::setScanLimit,
        label = { Text("扫描最近 N 封") },
        singleLine = true,
        isError = state.scanLimitError,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        supportingText = {
          Text(
            if (state.scanLimitError) "请输入 50–1000"
            else "范围 50–1000，默认 200"
          )
        },
        modifier = Modifier.fillMaxWidth(),
      )
      state.scanMessage?.let { Message(it, isError = state.scanMessageIsError) }

      HorizontalDivider()

      SectionTitle("OSS 备份")
      OutlinedTextField(
        value = state.ossEndpoint,
        onValueChange = viewModel::setOssEndpoint,
        label = { Text("Endpoint") },
        singleLine = true,
        placeholder = { Text("https://oss-cn-hangzhou.aliyuncs.com") },
        modifier = Modifier.fillMaxWidth(),
      )
      OutlinedTextField(
        value = state.ossBucket,
        onValueChange = viewModel::setOssBucket,
        label = { Text("Bucket") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      OutlinedTextField(
        value = state.ossPrefix,
        onValueChange = viewModel::setOssPrefix,
        label = { Text("Prefix（可空）") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      OutlinedTextField(
        value = state.ossKeyId,
        onValueChange = viewModel::setOssKeyId,
        label = { Text("AccessKey ID") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      OutlinedTextField(
        value = state.ossSecret,
        onValueChange = viewModel::setOssSecret,
        label = { Text("AccessKey Secret") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        placeholder = {
          Text(if (state.ossSecretSaved) "已保存，留空沿用" else "必填")
        },
        supportingText = { Text("保存前会在 Bucket 写 1 字节探针并删除") },
        modifier = Modifier.fillMaxWidth(),
      )
      LoadingButton(
        text = "测试连接并保存",
        loadingText = "正在测试连接…",
        loading = state.ossBusy,
        onClick = viewModel::saveOss,
      )
      state.ossMessage?.let { Message(it, isError = state.ossMessageIsError) }

      HorizontalDivider()

      SectionTitle("微信")
      Text(
        if (state.wechatAppId.isBlank()) "AppID：未配置（分享直接走系统面板）"
        else "AppID：${state.wechatAppId}",
        style = MaterialTheme.typography.bodyMedium,
      )
      Text(
        "AppID 来自构建配置，不可在应用内修改。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }

  if (showScanRangePicker) {
    val between = state.scanRange as? InvoiceScanRange.Between
    DateRangePickerDialog(
      initialFrom = between?.start,
      initialTo = between?.end,
      onDismiss = { showScanRangePicker = false },
      onConfirm = { from, to ->
        viewModel.setScanBetween(from, to)
        showScanRangePicker = false
      },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScanRangeChips(
  selected: InvoiceScanRange,
  onSelectPreset: (InvoiceScanRange) -> Unit,
  onPickBetween: () -> Unit,
) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    FilterChip(
      selected = selected == InvoiceScanRange.All,
      onClick = { onSelectPreset(InvoiceScanRange.All) },
      label = { Text("不限") },
    )
    FilterChip(
      selected = selected == InvoiceScanRange.Last5Days,
      onClick = { onSelectPreset(InvoiceScanRange.Last5Days) },
      label = { Text("近 5 天") },
    )
    FilterChip(
      selected = selected == InvoiceScanRange.Last7Days,
      onClick = { onSelectPreset(InvoiceScanRange.Last7Days) },
      label = { Text("近 7 天") },
    )
    FilterChip(
      selected = selected is InvoiceScanRange.Between,
      onClick = onPickBetween,
      label = { Text("起止日期") },
    )
  }
}

@Composable
private fun SectionTitle(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.titleMedium,
    color = MaterialTheme.colorScheme.primary,
  )
}

@Composable
private fun Message(text: String, isError: Boolean) {
  Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color =
      if (isError) MaterialTheme.colorScheme.error
      else MaterialTheme.colorScheme.primary,
  )
}
