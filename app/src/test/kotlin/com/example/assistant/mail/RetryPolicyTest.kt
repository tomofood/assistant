package com.example.assistant.mail

import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {
  @Test
  fun `首档退避落在800ms正负25百分比`() {
    val policy = RetryPolicy(random = Random(0))
    repeat(100) {
      val delay = policy.delayForAttempt(0)
      assertTrue("delay=$delay", delay in 600..1000)
    }
  }

  @Test
  fun `指数退避上限为15秒`() {
    val policy = RetryPolicy(random = Random(1))
    repeat(100) {
      val delay = policy.delayForAttempt(10)
      assertTrue("delay=$delay", delay in 11_250..15_000)
    }
  }
}
