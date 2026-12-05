package com.example.assistant.common

import kotlin.coroutines.cancellation.CancellationException

/**
 * 与 [runCatching] 类似，但不会吞掉协程取消。
 *
 * ViewModel 里包 suspend 调用时用这个：取消仍向上传播，普通异常照常进 [Result]。
 */
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
  try {
    Result.success(block())
  } catch (cancelled: CancellationException) {
    throw cancelled
  } catch (error: Exception) {
    Result.failure(error)
  }
