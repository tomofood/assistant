package com.example.assistant.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * 设置页：IMAP 凭据、OSS 配置、微信 AppID（只读）。
 *
 * 保存按钮都先做服务器/OSS 探测，成功后才落库；Secret 与授权码使用密码输入框。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel) {
  val state by viewModel.state.collectAsStateWithLifecycle()

  Scaffold(
    topBar = {
      CenterAlignedTopAppBar(
        title = { Text("设置") },
        navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
      )
    }
  ) { padding ->
    if (state.loading) {
      Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
      }
      return@Scaffold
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
      Button(
        onClick = viewModel::saveImap,
        enabled = !state.imapBusy,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(if (state.imapBusy) "正在验证…" else "验证并保存")
      }
      state.imapMessage?.let { Message(it, isError = state.imapMessageIsError) }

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
      Button(
        onClick = viewModel::saveOss,
        enabled = !state.ossBusy,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(if (state.ossBusy) "正在测试连接…" else "测试连接并保存")
      }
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
