package com.example.assistant.common

import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CancellationTest {
  @Test
  fun `取消异常继续抛出`() {
    var thrown: Throwable? = null
    try {
      runCatchingCancellable<Unit> { throw CancellationException("cancelled") }
    } catch (error: Throwable) {
      thrown = error
    }

    assertTrue(thrown is CancellationException)
  }

  @Test
  fun `普通异常进入 Result`() {
    val result = runCatchingCancellable<Int> { error("boom") }

    assertTrue(result.isFailure)
    assertEquals("boom", result.exceptionOrNull()?.message)
  }
}
