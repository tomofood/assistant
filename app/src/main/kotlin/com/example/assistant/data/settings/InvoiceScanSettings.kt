package com.example.assistant.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.assistant.invoice.InvoiceScanRange
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 发票扫描的默认参数（设置页写入，扫描页读取后再可临时覆盖）。
 *
 * [range] 为 “不限 / 近 5 天 / 近 7 天 / 起止日期”，[limit] 是收件箱里最多查看的邮件数。
 * 两者都只影响第一阶段取哪批邮件，不改变 [com.example.assistant.mail.InvoiceScanner] 的后续解析。
 */
data class InvoiceScanSettings(
  val range: InvoiceScanRange = InvoiceScanRange.All,
  val limit: Int = DEFAULT_LIMIT,
) {
  /** 扫描页传了临时值就以临时值为准，null 表示沿用这里的默认值；N 统一收敛到 50–1000。 */
  fun withOverrides(limit: Int?, range: InvoiceScanRange?): InvoiceScanSettings =
    InvoiceScanSettings(
      range = range ?: this.range,
      limit = (limit ?: this.limit).coerceIn(MIN_LIMIT, MAX_LIMIT),
    )

  companion object {
    const val DEFAULT_LIMIT = 200
    const val MIN_LIMIT = 50
    const val MAX_LIMIT = 1000
  }
}

interface InvoiceScanSettingsStore {
  suspend fun read(): InvoiceScanSettings

  suspend fun save(settings: InvoiceScanSettings)
}

/**
 * Preferences 里的两种键：`invoice_scan_range` 存字符串，`invoice_scan_limit` 存整数。
 *
 * 编码保持稳定，未知/损坏值一律回退「不限」——宁可多扫，不能因为存储坏了就静默缩小范围。
 */
internal object InvoiceScanRangeCodec {
  private const val ALL = "all"
  private const val LAST_5 = "last5"
  private const val LAST_7 = "last7"
  private const val BETWEEN_PREFIX = "between:"

  fun encode(range: InvoiceScanRange): String =
    when (range) {
      InvoiceScanRange.All -> ALL
      InvoiceScanRange.Last5Days -> LAST_5
      InvoiceScanRange.Last7Days -> LAST_7
      is InvoiceScanRange.Between -> "$BETWEEN_PREFIX${range.start}:${range.end}"
    }

  fun decode(raw: String?): InvoiceScanRange {
    val value = raw?.trim().orEmpty()
    return when {
      value == LAST_5 -> InvoiceScanRange.Last5Days
      value == LAST_7 -> InvoiceScanRange.Last7Days
      value.startsWith(BETWEEN_PREFIX) -> decodeBetween(value.removePrefix(BETWEEN_PREFIX))
      else -> InvoiceScanRange.All
    }
  }

  private fun decodeBetween(body: String): InvoiceScanRange {
    val parts = body.split(":")
    if (parts.size != 2) return InvoiceScanRange.All
    val start = runCatching { LocalDate.parse(parts[0]) }.getOrNull()
    val end = runCatching { LocalDate.parse(parts[1]) }.getOrNull()
    return if (start != null && end != null && !start.isAfter(end)) {
      InvoiceScanRange.Between(start, end)
    } else {
      InvoiceScanRange.All
    }
  }
}

private val RANGE_KEY = stringPreferencesKey("invoice_scan_range")
private val LIMIT_KEY = intPreferencesKey("invoice_scan_limit")

internal class DataStoreInvoiceScanSettingsStore(
  private val dataStore: DataStore<Preferences>,
) : InvoiceScanSettingsStore {
  override suspend fun read(): InvoiceScanSettings =
    withContext(Dispatchers.IO) {
      val preferences = dataStore.data.first()
      InvoiceScanSettings(
        range = InvoiceScanRangeCodec.decode(preferences[RANGE_KEY]),
        limit =
          (preferences[LIMIT_KEY] ?: InvoiceScanSettings.DEFAULT_LIMIT)
            .coerceIn(InvoiceScanSettings.MIN_LIMIT, InvoiceScanSettings.MAX_LIMIT),
      )
    }

  override suspend fun save(settings: InvoiceScanSettings) {
    withContext(Dispatchers.IO) {
      dataStore.edit { preferences ->
        preferences[RANGE_KEY] = InvoiceScanRangeCodec.encode(settings.range)
        preferences[LIMIT_KEY] =
          settings.limit.coerceIn(InvoiceScanSettings.MIN_LIMIT, InvoiceScanSettings.MAX_LIMIT)
      }
    }
  }
}

private val Context.invoiceScanDataStore by preferencesDataStore(name = "invoice_scan_settings")

/** 应用进程内共享同一个 DataStore 实例。 */
fun createInvoiceScanSettingsStore(context: Context): InvoiceScanSettingsStore =
  DataStoreInvoiceScanSettingsStore(context.applicationContext.invoiceScanDataStore)
