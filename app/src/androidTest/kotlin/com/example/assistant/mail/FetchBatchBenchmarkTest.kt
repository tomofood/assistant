package com.example.assistant.mail

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.security.createImapCredentialStore
import jakarta.mail.FetchProfile
import jakarta.mail.UIDFolder
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 只读诊断：比较「每个 UID 单独 FETCH」与「每 5 个 UID 一批 FETCH」的往返成本。
 *
 * 不下载附件、不落盘，只取 FLAGS + UID，把命令往返从字节传输里隔离出来。
 *
 * ```bash
 * adb shell am instrument -w -e class com.example.assistant.mail.FetchBatchBenchmarkTest \
 *   -e assistant.bench true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class FetchBatchBenchmarkTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun compareFetchModes() = runBlocking {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("需要 -e assistant.bench true", args.getString("assistant.bench") == "true")

    val account = createImapCredentialStore(context).read() ?: error("IMAP 凭据未配置")
    val cancellation = ReadCancellation()
    val session = ImapSession(account, cancellation)
    try {
      val folder = session.ensureInboxSelected()
      val total = folder.messageCount
      val firstName = maxOf(1, total - BENCHMARK_UID_COUNT + 1)
      val messages = folder.getMessages(firstName, total)
      val uidFolder = folder as UIDFolder
      val uids =
        messages.mapNotNull { runCatching { uidFolder.getUID(it) }.getOrNull() }.filter { it > 0L }
      Log.i(TAG, "benchmark uids=${uids.size} total=$total")

      // 预热一次，排除首轮连接/文件夹初始化的固定成本。
      runCatching { fetchEach(session, uids.take(1), cancellation) }

      repeat(ROUNDS) { round ->
        val eachResult = runCatching { measure { fetchEach(session, uids, cancellation) } }
        val batchResult = runCatching { measure { fetchBatched(session, uids, BATCH_SIZE, cancellation) } }
        val each = eachResult.getOrNull()
        val batch = batchResult.getOrNull()
        if (each == null || batch == null) {
          Log.w(
            TAG,
            "round=$round aborted eachErr=${eachResult.exceptionOrNull()?.javaClass?.simpleName} " +
              "batchErr=${batchResult.exceptionOrNull()?.javaClass?.simpleName}",
          )
          session.close()
        } else {
          Log.i(
            TAG,
            "round=$round uids=${uids.size} each=${each}ms batch$BATCH_SIZE=${batch}ms " +
              "delta=${each - batch}ms perUid=${each.toDouble() / uids.size}ms",
          )
        }
      }
    } finally {
      session.close()
    }
  }

  /** 生产路径的形态：每个 UID 前 ensureInboxSelected，再单独 getMessagesByUID + fetch。 */
  private suspend fun fetchEach(
    session: ImapSession,
    uids: List<Long>,
    cancellation: ReadCancellation,
  ) {
    uids.forEach { uid ->
      cancellation.throwIfCancelled()
      val folder = session.ensureInboxSelected()
      val message =
        folder.getMessagesByUID(longArrayOf(uid)).filterNotNull().firstOrNull() ?: return@forEach
      folder.fetch(arrayOf(message), PROFILE)
    }
  }

  /** 折中方案：每批 5 个 UID，批前 ensureInboxSelected，一次 getMessagesByUID + fetch。 */
  private suspend fun fetchBatched(
    session: ImapSession,
    uids: List<Long>,
    batchSize: Int,
    cancellation: ReadCancellation,
  ) {
    uids.chunked(batchSize).forEach { chunk ->
      cancellation.throwIfCancelled()
      val folder = session.ensureInboxSelected()
      val messages = folder.getMessagesByUID(chunk.toLongArray()).filterNotNull()
      if (messages.isNotEmpty()) folder.fetch(messages.toTypedArray(), PROFILE)
    }
  }

  private suspend fun measure(block: suspend () -> Unit): Long {
    val startedAt = System.currentTimeMillis()
    block()
    return System.currentTimeMillis() - startedAt
  }

  private companion object {
    const val TAG = "FetchBatchBenchmark"
    const val BENCHMARK_UID_COUNT = 19
    const val BATCH_SIZE = 5
    const val ROUNDS = 2

    val PROFILE =
      FetchProfile().apply {
        add(FetchProfile.Item.FLAGS)
        add(UIDFolder.FetchProfileItem.UID)
      }
  }
}
