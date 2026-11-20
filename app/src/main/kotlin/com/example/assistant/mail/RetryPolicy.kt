package com.example.assistant.mail

import kotlin.math.pow
import kotlin.random.Random

/**
 * 网络失败退避：800ms 起、指数增长、上限 15s，带 ±25% 抖动。
 *
 * 本轮实际只重试一次，因此通常使用 [delayForAttempt] 的第 0 档。
 */
class RetryPolicy(
  private val initialDelayMs: Long = 800L,
  private val maxDelayMs: Long = 15_000L,
  private val jitterRatio: Double = 0.25,
  private val random: Random = Random.Default,
) {
  fun delayForAttempt(attempt: Int): Long {
    require(attempt >= 0) { "attempt 不能为负" }
    val exponential = (initialDelayMs * 2.0.pow(attempt)).toLong().coerceAtMost(maxDelayMs)
    val jitter = (exponential * jitterRatio).toLong()
    if (jitter <= 0L) return exponential
    val offset = random.nextLong(-jitter, jitter + 1)
    return (exponential + offset).coerceIn(0L, maxDelayMs)
  }
}
