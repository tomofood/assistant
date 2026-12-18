package com.example.assistant.ui.invoice

import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.mail.ImapCredentials
import com.example.assistant.mail.LocalImportWorkspace
import com.example.assistant.mail.LocalInvoiceItem
import com.example.assistant.mail.LocalInvoiceMail
import com.example.assistant.mail.LocalInvoiceMailer
import com.example.assistant.mail.LocalInvoicePlan
import com.example.assistant.mail.LocalMailAttachment
import com.example.assistant.mail.LocalStagedFile
import com.example.assistant.mail.LocalStagingResult
import com.example.assistant.mail.MailSendOutcome
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocalInvoiceImportViewModelTest {
  private val dispatcher = StandardTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private class ScriptedMailer(vararg initial: MailSendOutcome) : LocalInvoiceMailer {
    val outcomes = ArrayDeque(initial.toList())
    val sent = mutableListOf<String>()

    override suspend fun send(credentials: ImapCredentials, mail: LocalInvoiceMail): MailSendOutcome {
      sent += mail.invoiceFileName
      return outcomes.removeFirstOrNull() ?: MailSendOutcome.Sent
    }
  }

  private fun plan(dir: File, names: List<String>): LocalInvoicePlan =
    LocalInvoicePlan(
      items =
        names.mapIndexed { index, name ->
          val file = File(dir, "fake-$index.pdf").apply { writeBytes(byteArrayOf(1, 2, 3)) }
          val preview =
            InvoicePreview(
              stableId = "id-$index",
              contentHash = "hash-$index",
              fileName = name,
              invoiceNumber = "number-$index",
              amountCents = 100 * (index + 1),
            )
          LocalInvoiceItem(
            preview = preview,
            mail = LocalInvoiceMail(name, preview.invoiceNumber, listOf(LocalMailAttachment(name, file))),
            sizeBytes = file.length(),
          )
        },
      notices = listOf("提示一条"),
    )

  private fun viewModel(
    cacheDir: File,
    plan: LocalInvoicePlan,
    mailer: LocalInvoiceMailer,
    stage: LocalStagingResult =
      LocalStagingResult(files = listOf(LocalStagedFile("input.pdf", File(cacheDir, "dummy.pdf"), 1))),
    credentials: ImapCredentials? = ImapCredentials("me@qq.com", "auth-code"),
  ): LocalInvoiceImportViewModel =
    LocalInvoiceImportViewModel(
      loadCredentials = { credentials },
      stageFiles = { _, _ -> stage },
      buildPlan = { _, _ -> plan },
      mailer = mailer,
      cacheDir = cacheDir,
      ioDispatcher = dispatcher,
    )

  @Test
  fun `确认后逐张发送，重试只补发失败项并清理暂存`() = runTest(dispatcher) {
    val cacheDir = Files.createTempDirectory("import-vm").toFile()
    try {
      val mailer =
        ScriptedMailer(
          MailSendOutcome.Sent,
          MailSendOutcome.Failed("连接超时", retryable = true),
          MailSendOutcome.Sent,
        )
      val vm = viewModel(cacheDir, plan(cacheDir, listOf("a.pdf", "b.pdf")), mailer)

      vm.start(emptyList())
      advanceUntilIdle()
      val confirm = vm.state.value as LocalImportState.Confirm
      assertEquals("me@qq.com", confirm.recipient)
      assertEquals(listOf("a.pdf", "b.pdf"), confirm.items.map { it.fileName })
      assertEquals(listOf("提示一条"), confirm.notices)

      vm.confirm()
      advanceUntilIdle()
      val partial = vm.state.value as LocalImportState.Result
      assertEquals(1, partial.sentCount)
      assertEquals(2, partial.total)
      assertTrue(partial.canRetry)
      assertEquals(LocalImportFailureKind.RETRYABLE, partial.failures.single().kind)
      assertEquals(listOf("a.pdf", "b.pdf"), mailer.sent)
      assertTrue("部分失败时暂存必须保留", hasSessionFiles(cacheDir))

      vm.retry()
      advanceUntilIdle()
      val done = vm.state.value as LocalImportState.Result
      assertEquals(2, done.sentCount)
      assertTrue(done.failures.isEmpty())
      assertFalse(done.canRetry)
      assertEquals(listOf("a.pdf", "b.pdf", "b.pdf"), mailer.sent)
      assertFalse("全部发送成功后必须清理暂存", hasSessionFiles(cacheDir))

      vm.dismiss()
      assertEquals(LocalImportState.Idle, vm.state.value)
      assertTrue(vm.message.value.orEmpty().contains("2 张"))
    } finally {
      cacheDir.deleteRecursively()
    }
  }

  @Test
  fun `结果未知不重试且提示先扫描邮箱`() = runTest(dispatcher) {
    val cacheDir = Files.createTempDirectory("import-vm").toFile()
    try {
      val mailer = ScriptedMailer(MailSendOutcome.Unknown("连接中断"))
      val vm = viewModel(cacheDir, plan(cacheDir, listOf("a.pdf")), mailer)

      vm.start(emptyList())
      advanceUntilIdle()
      vm.confirm()
      advanceUntilIdle()

      val result = vm.state.value as LocalImportState.Result
      assertEquals(0, result.sentCount)
      assertFalse(result.canRetry)
      assertEquals(LocalImportFailureKind.UNKNOWN, result.failures.single().kind)

      vm.retry()
      advanceUntilIdle()
      assertEquals(listOf("a.pdf"), mailer.sent)
      assertTrue("结果未确认前暂存保留", hasSessionFiles(cacheDir))

      vm.dismiss()
      assertEquals(LocalImportState.Idle, vm.state.value)
      assertFalse(hasSessionFiles(cacheDir))
    } finally {
      cacheDir.deleteRecursively()
    }
  }

  @Test
  fun `没有凭据时不创建会话并提示去设置`() = runTest(dispatcher) {
    val cacheDir = Files.createTempDirectory("import-vm").toFile()
    try {
      val vm = viewModel(cacheDir, plan(cacheDir, listOf("a.pdf")), ScriptedMailer(), credentials = null)

      vm.start(emptyList())
      advanceUntilIdle()

      assertTrue(vm.state.value is LocalImportState.NeedsAccount)
      assertFalse(LocalImportWorkspace.root(cacheDir).exists())
      vm.dismiss()
      assertEquals(LocalImportState.Idle, vm.state.value)
    } finally {
      cacheDir.deleteRecursively()
    }
  }

  @Test
  fun `没有可用文件时返回问题并删除暂存`() = runTest(dispatcher) {
    val cacheDir = Files.createTempDirectory("import-vm").toFile()
    try {
      val vm =
        viewModel(
          cacheDir,
          plan(cacheDir, listOf("a.pdf")),
          ScriptedMailer(),
          stage = LocalStagingResult(warnings = listOf("bad.pdf：不是发票文件")),
        )

      vm.start(emptyList())
      advanceUntilIdle()

      val problem = vm.state.value as LocalImportState.Problem
      assertEquals("没有可发送的发票文件", problem.message)
      assertEquals(listOf("bad.pdf：不是发票文件"), problem.details)
      assertFalse(hasSessionFiles(cacheDir))
      vm.dismiss()
      assertEquals(LocalImportState.Idle, vm.state.value)
    } finally {
      cacheDir.deleteRecursively()
    }
  }

  @Test
  fun `取消确认会清掉暂存`() = runTest(dispatcher) {
    val cacheDir = Files.createTempDirectory("import-vm").toFile()
    try {
      val vm = viewModel(cacheDir, plan(cacheDir, listOf("a.pdf")), ScriptedMailer())
      vm.start(emptyList())
      advanceUntilIdle()
      assertTrue(hasSessionFiles(cacheDir))

      vm.cancelConfirm()
      assertEquals(LocalImportState.Idle, vm.state.value)
      assertFalse(hasSessionFiles(cacheDir))
    } finally {
      cacheDir.deleteRecursively()
    }
  }

  private fun hasSessionFiles(cacheDir: File): Boolean {
    val root = LocalImportWorkspace.root(cacheDir)
    return root.exists() && root.listFiles().orEmpty().isNotEmpty()
  }
}
