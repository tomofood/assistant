package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.security.createImapCredentialStore
import jakarta.mail.FetchProfile
import jakarta.mail.Folder
import jakarta.mail.Message
import jakarta.mail.Multipart
import jakarta.mail.Part
import jakarta.mail.Session
import jakarta.mail.UIDFolder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Properties
import kotlinx.coroutines.runBlocking
import org.eclipse.angus.mail.imap.IMAPFolder
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 只读诊断：把 INBOX 候选邮件的 UID、附件名、Content-Type、分组类型原样打出来。
 *
 * 不做任何下载、落盘、改标志位；运行方式：
 *
 * adb shell am instrument -w \
 *   -e class com.example.assistant.invoice.InboxStructureDumpTest \
 *   -e assistant.dump true -e limit 100 \
 *   -e from 2026-06-01 -e to 2026-07-31 \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class InboxStructureDumpTest {
  @Test
  fun dump() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("仅手动诊断时运行", args.getString("assistant.dump") == "true")
    val limit = args.getString("limit")?.toIntOrNull() ?: 100
    val from = args.getString("from")?.let(LocalDate::parse)
    val to = args.getString("to")?.let(LocalDate::parse)

    val context = ApplicationProvider.getApplicationContext<Context>()
    val account = createImapCredentialStore(context).read() ?: error("凭据缺失")

    val session =
      Session.getInstance(
        Properties().apply {
          put("mail.store.protocol", "imaps")
          put("mail.imaps.host", "imap.qq.com")
          put("mail.imaps.port", "993")
          put("mail.imaps.ssl.enable", "true")
          put("mail.imaps.connectiontimeout", "15000")
          put("mail.imaps.timeout", "20000")
        }
      )
    val store = session.getStore("imaps")
    store.connect("imap.qq.com", 993, account.user, account.authCode)
    val folder = store.getFolder("INBOX")
    folder.open(Folder.READ_ONLY)
    try {
      val total = folder.messageCount
      val start = maxOf(1, total - limit + 1)
      val messages = folder.getMessages(start, total)
      val imap = folder as IMAPFolder
      imap.fetch(
        messages,
        FetchProfile().apply {
          add(FetchProfile.Item.FLAGS)
          add(UIDFolder.FetchProfileItem.UID)
          add(IMAPFolder.FetchProfileItem.HEADERS)
        },
      )
      Log.i(TAG, "total=$total start=$start fetched=${messages.size}")

      val candidates = mutableListOf<Pair<Long, Message>>()
      messages.forEach { message ->
        val uid = runCatching { imap.getUID(message) }.getOrElse { error ->
          Log.w(TAG, "phase1 getUID 失败: ${error.javaClass.name}: ${error.message}")
          -1L
        }
        val sent =
          runCatching { message.sentDate }.getOrNull()
            ?: runCatching { message.receivedDate }.getOrNull()
        val date =
          sent?.let { Instant.ofEpochMilli(it.time).atZone(ZoneId.systemDefault()).toLocalDate() }
        val subject = runCatching { message.subject }.getOrNull()
        val inRange =
          from == null || to == null || (date != null && !date.isBefore(from) && !date.isAfter(to))
        Log.i(TAG, "mail uid=$uid date=$date inRange=$inRange subject=$subject")
        if (inRange && uid > 0L) candidates += uid to message
      }

      Log.i(TAG, "candidates=${candidates.size} uids=${candidates.map { it.first }}")

      candidates.forEach { (uid, message) ->
        dumpMessage(imap, message, uid)
      }
    } finally {
      runCatching { folder.close(false) }
      runCatching { store.close() }
    }
  }

  private fun dumpMessage(imap: IMAPFolder, message: Message, uid: Long) {
    val direct =
      runCatching { imap.getUID(message) }
        .fold({ "ok=$it" }, { "EX ${it.javaClass.name}: ${it.message}" })
    Log.i(TAG, "--- uid=$uid directGetUID $direct")

    val again =
      runCatching { (imap as UIDFolder).getUID(message) }.getOrElse { error ->
        Log.w(TAG, "uid=$uid UIDFolder.getUID 抛异常: ${error.javaClass.name}: ${error.message}")
        -1L
      }
    Log.i(TAG, "uid=$uid viaUIDFolder=$again")

    // 复现第二阶段路径：getMessagesByUID 拿到的对象再取 UID
    val fromUid =
      runCatching { imap.getMessagesByUID(longArrayOf(uid)).firstOrNull() }.getOrElse { error ->
        Log.w(TAG, "uid=$uid getMessagesByUID 抛异常: ${error.javaClass.name}: ${error.message}")
        null
      }
    if (fromUid == null) {
      Log.w(TAG, "uid=$uid getMessagesByUID 返回 null")
    } else {
      val back =
        runCatching { imap.getUID(fromUid) }
          .fold({ "ok=$it" }, { "EX ${it.javaClass.name}: ${it.message}" })
      Log.i(
        TAG,
        "uid=$uid getMessagesByUID→class=${fromUid.javaClass.name} sameInstance=${fromUid === message} backUID=$back",
      )
    }

    val content =
      runCatching { message.content }.getOrElse { error ->
        Log.w(TAG, "uid=$uid content 读取失败: ${error.javaClass.name}: ${error.message}")
        null
      }
    Log.i(TAG, "uid=$uid rootContent=${content?.javaClass?.name}")

    var index = 0
    fun visit(part: Part, depth: Int) {
      val fileName = runCatching { part.fileName }.getOrNull()
      val type = runCatching { part.contentType }.getOrNull()
      val disposition = runCatching { part.disposition }.getOrNull()
      val size = runCatching { part.size }.getOrElse { -1 }
      Log.i(
        TAG,
        "uid=$uid part#$index depth=$depth name=$fileName type=$type dispo=$disposition size=$size",
      )
      if (!fileName.isNullOrBlank()) {
        val decoded = AttachmentFileName.decode(fileName)
        val ext = AttachmentFileName.extension(decoded)
        val accepted = ext in setOf("pdf", "zip", "ofd", "xml")
        Log.i(TAG, "uid=$uid part#$index decoded=$decoded ext=$ext accepted=$accepted")
        index++
        return
      }
      when (val child = runCatching { part.content }.getOrElse { error ->
        Log.w(TAG, "uid=$uid part#$index content 抛异常: ${error.javaClass.name}: ${error.message}")
        null
      }) {
        is Multipart -> for (i in 0 until child.count) {
          runCatching { child.getBodyPart(i) }.getOrNull()?.let { visit(it, depth + 1) }
        }
        is Part -> visit(child, depth + 1)
        else -> Unit
      }
    }

    runCatching { visit(message, 0) }.onFailure {
      Log.w(TAG, "uid=$uid 遍历失败: ${it.javaClass.name}: ${it.message}")
    }
  }

  private companion object {
    const val TAG = "InboxDump"
  }
}
