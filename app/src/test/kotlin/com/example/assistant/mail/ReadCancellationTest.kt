package com.example.assistant.mail

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadCancellationTest {
  @Test
  fun `取消后退避等待立即结束`() = runTest {
    val token = ReadCancellation()
    launch {
      delay(10)
      token.cancel()
    }

    var cancelled = false
    try {
      token.awaitDelay(10_000)
    } catch (_: ReadCancelledException) {
      cancelled = true
    }

    assertTrue(cancelled)
  }

  @Test
  fun `取消会触发注册的动作`() {
    val token = ReadCancellation()
    var invoked = 0
    token.onCancel { invoked++ }

    token.cancel()

    assertTrue(token.isCancelled)
    assertEquals(1, invoked)
  }

  @Test
  fun `注销后取消不再触发动作`() {
    val token = ReadCancellation()
    var invoked = 0
    val registration = token.onCancel { invoked++ }

    registration.close()
    token.cancel()

    assertTrue(token.isCancelled)
    assertEquals(0, invoked)
  }

  @Test
  fun `未取消时退避正常返回`() = runTest {
    val token = ReadCancellation()
    token.awaitDelay(1)
    assertFalse(token.isCancelled)
  }
}
