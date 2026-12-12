package com.example.assistant.ui.main

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import com.example.assistant.invoice.MissingAttachmentMail
import com.example.assistant.ui.theme.Dimens

/**
 * 「发票邮件没有附件」提示条。
 *
 * 诺诺网这类平台只在正文里放下载链接，附件为空，扫描拿不到原件；这里只做提示，
 * 不产票、不抓链接。默认一行，点「查看」展开每封邮件的标题与日期。
 */
@Composable
internal fun MissingAttachmentBanner(
  mails: List<MissingAttachmentMail>,
  modifier: Modifier = Modifier,
) {
  if (mails.isEmpty()) return
  var expanded by remember(mails) { mutableStateOf(false) }

  Card(
    modifier = modifier.fillMaxWidth(),
    colors =
      CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(Dimens.sm)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          "另有 ${mails.size} 封发票邮件没有附件",
          style = MaterialTheme.typography.titleSmall,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "查看") }
      }
      Text(
        "请到邮箱点开链接下载后再扫描",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (expanded) {
        mails.forEach { mail ->
          Text(
            "· ${mail.subject}",
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = Dimens.xs),
          )
          mail.date?.let { date ->
            Text(
              "  $date",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}
