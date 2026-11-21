package com.example.assistant.data.reimbursement

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.assistant.reimbursement.ReimbursementDateMode
import com.example.assistant.reimbursement.ReimbursementFilter
import java.time.LocalDate
import kotlinx.coroutines.flow.first

/** 筛选条件持久化；接口便于测试替换。 */
interface ReimbursementFilterStore {
  suspend fun load(): ReimbursementFilter

  suspend fun save(filter: ReimbursementFilter)
}

private val Context.reimbursementFilterDataStore by
  preferencesDataStore(name = "reimbursement_filters")

/**
 * DataStore 实现：只存筛选条件（日期模式/起止/项目关键词/种类），不碰报销行。
 *
 * 启动时读到非默认条件 → 页面自动展开筛选栏（README §4.11）。
 */
class DataStoreReimbursementFilterStore(private val context: Context) : ReimbursementFilterStore {
  override suspend fun load(): ReimbursementFilter {
    val prefs = context.reimbursementFilterDataStore.data.first()
    return ReimbursementFilter(
      dateMode =
        prefs[DATE_MODE]?.let { name -> runCatching { ReimbursementDateMode.valueOf(name) }.getOrNull() }
          ?: ReimbursementDateMode.ALL,
      dateFrom = prefs[DATE_FROM]?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
      dateTo = prefs[DATE_TO]?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
      projectQuery = prefs[PROJECT_QUERY].orEmpty(),
      categories = prefs[CATEGORIES].orEmpty(),
    )
  }

  override suspend fun save(filter: ReimbursementFilter) {
    context.reimbursementFilterDataStore.edit { prefs ->
      prefs[DATE_MODE] = filter.dateMode.name
      prefs[DATE_FROM] = filter.dateFrom?.toString().orEmpty()
      prefs[DATE_TO] = filter.dateTo?.toString().orEmpty()
      prefs[PROJECT_QUERY] = filter.projectQuery
      prefs[CATEGORIES] = filter.categories
    }
  }

  private companion object {
    val DATE_MODE = stringPreferencesKey("date_mode")
    val DATE_FROM = stringPreferencesKey("date_from")
    val DATE_TO = stringPreferencesKey("date_to")
    val PROJECT_QUERY = stringPreferencesKey("project_query")
    val CATEGORIES = stringSetPreferencesKey("categories")
  }
}
