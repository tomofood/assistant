package com.example.assistant.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 一次性读取取消令牌。
 *
 * - 慢 FETCH 通过 [onCancel] 注册关闭 IMAP socket 的动作，取消后阻塞的 fetch 会尽快返回；
 * - 退避等待用 [awaitDelay]，取消时立即抛出而不等满延时。
 *
 * 取消后不可复用。
 */
class ReadCancellation {
  private val lock = Any()
  private val cancelled = CompletableDeferred<Unit>()
  private val onCancelActions = mutableListOf<() -> Unit>()

  val isCancelled: Boolean
    get() = cancelled.isCompleted

  fun cancel() {
    val actions: List<() -> Unit>
    synchronized(lock) {
      if (cancelled.isCompleted) return
      cancelled.complete(Unit)
      actions = onCancelActions.toList()
      onCancelActions.clear()
    }
    actions.forEach { action -> runCatching(action) }
  }

  /**
   * 注册取消时要执行的动作（例如关闭 store）。
   *
   * 若令牌已取消，会立即执行 action；返回的句柄可关闭以注销。
   */
  fun onCancel(action: () -> Unit): AutoCloseable {
    synchronized(lock) {
      if (cancelled.isCompleted) {
        runCatching(action)
        return object : AutoCloseable {
          override fun close() = Unit
        }
      }
      onCancelActions += action
    }
    return object : AutoCloseable {
      override fun close() {
        synchronized(lock) { onCancelActions.remove(action) }
      }
    }
  }

  fun throwIfCancelled() {
    if (isCancelled) throw ReadCancelledException()
  }

  /** 可取消的退避等待；正常等满返回，取消时抛 [ReadCancelledException]。 */
  suspend fun awaitDelay(millis: Long) {
    throwIfCancelled()
    if (millis <= 0L) return

    val cancelledBeforeTimeout =
      withTimeoutOrNull(millis) {
        cancelled.await()
        true
      } ?: false
    if (cancelledBeforeTimeout) throw ReadCancelledException()
    throwIfCancelled()
  }
}

/** 用户取消读取，不是错误。 */
class ReadCancelledException : CancellationException("读取已取消")
