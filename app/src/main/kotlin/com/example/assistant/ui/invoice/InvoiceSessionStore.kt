package com.example.assistant.ui.invoice

import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.invoice.MissingAttachmentMail
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 进程级发票会话：Activity 重建（后台回来但进程还活着）时列表与勾选仍在。
 *
 * 只活在内存里；进程被杀后随进程一起消失。ViewModel 销毁不能清这里。
 */
internal object InvoiceSessionStore {
  val scanned = MutableStateFlow<List<InvoicePreview>>(emptyList())
  val selectedIds = MutableStateFlow<Set<String>>(emptySet())

  /** 「像发票邮件却没有附件」的提示；只给首页提示条用，不产票。 */
  val missingAttachmentMails = MutableStateFlow<List<MissingAttachmentMail>>(emptyList())

  fun clear() {
    scanned.value = emptyList()
    selectedIds.value = emptySet()
    missingAttachmentMails.value = emptyList()
  }
}
