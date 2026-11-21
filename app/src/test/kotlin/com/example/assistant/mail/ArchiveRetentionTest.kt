package com.example.assistant.mail

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** README §4.5.5 的 ZIP 保留策略：成功延迟删、失败保留、取消立即删。 */
class ArchiveRetentionTest {
  @get:Rule val temp = TemporaryFolder()

  private fun archive(): File =
    temp.newFile("发票-共1张.zip").apply { writeBytes(ByteArray(4)) }

  private fun retention(ttlMillis: Long = 80L) =
    ArchiveRetention(CoroutineScope(Dispatchers.Default), ttlMillis = ttlMillis)

  @Test
  fun `分享成功后到点自动删除`() = runBlocking {
    val file = archive()
    val retention = retention()

    retention.scheduleDeleteAfterShare(file)

    assertTrue(retention.isPending(file))
    assertTrue("倒计时未到不能删", file.exists())
    delay(400)
    assertFalse("到点必须删除", file.exists())
    assertFalse(retention.isPending(file))
  }

  @Test
  fun `分享失败保留文件供再次分享`() = runBlocking {
    val file = archive()
    val retention = retention()

    retention.scheduleDeleteAfterShare(file)
    retention.keep(file)

    delay(200)
    assertTrue("失败要留文件", file.exists())
    assertFalse(retention.isPending(file))
  }

  @Test
  fun `取消立即删除并撤销定时器`() = runBlocking {
    val file = archive()
    val retention = retention(ttlMillis = 5_000L)

    retention.scheduleDeleteAfterShare(file)
    retention.deleteNow(file)

    assertFalse(file.exists())
    assertFalse(retention.isPending(file))
  }

  @Test
  fun `重复分享按最后一次倒计时`() = runBlocking {
    val file = archive()
    val retention = retention(ttlMillis = 300L)

    retention.scheduleDeleteAfterShare(file)
    delay(60)
    retention.scheduleDeleteAfterShare(file)
    delay(150)

    assertTrue("旧定时器不能提前删", file.exists())
    delay(400)
    assertFalse(file.exists())
  }
}
