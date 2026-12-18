package com.example.assistant

import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/** 微信等应用通过系统分享发来的本地文件；进程级缓冲，冷启动/热启动都可被消费一次。 */
internal object LocalImportRequests {
  private val channel = Channel<List<Uri>>(Channel.UNLIMITED)
  val flow: Flow<List<Uri>> = channel.receiveAsFlow()

  fun submit(uris: List<Uri>) {
    if (uris.isNotEmpty()) channel.trySend(uris)
  }
}

/** 只接系统分享（ACTION_SEND / ACTION_SEND_MULTIPLE）里的 URI，不读发送方私有目录。 */
internal object LocalImportIntentParser {
  fun parse(intent: Intent?): List<Uri> {
    if (intent == null) return emptyList()
    if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) {
      return emptyList()
    }
    val result = mutableListOf<Uri>()
    val clip = intent.clipData
    if (clip != null) {
      for (index in 0 until clip.itemCount) {
        clip.getItemAt(index).uri?.let(result::add)
      }
    }
    if (result.isEmpty()) {
      if (intent.action == Intent.ACTION_SEND) {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(result::add)
      } else {
        @Suppress("DEPRECATION")
        intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let(result::addAll)
      }
    }
    return result
      .filter { it.scheme == "content" || it.scheme == "file" }
      .distinctBy { it.toString() }
  }
}
