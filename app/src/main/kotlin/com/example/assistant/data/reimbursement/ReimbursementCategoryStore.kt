package com.example.assistant.data.reimbursement

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

/** 自定义种类持久化；内置三项不在这里（常量在 [com.example.assistant.reimbursement.ReimbursementCategory]）。 */
interface ReimbursementCategoryStore {
  suspend fun load(): Set<String>

  suspend fun save(custom: Set<String>)
}

private val Context.reimbursementCategoryDataStore by
  preferencesDataStore(name = "reimbursement_categories")

/**
 * DataStore 实现：只存用户新增的自定义种类，无删除入口。
 *
 * 下拉选项 = 内置三项 + 这里 + 现有行里出现过的种类（三处并集，见 ViewModel）。
 */
class DataStoreReimbursementCategoryStore(private val context: Context) :
  ReimbursementCategoryStore {
  override suspend fun load(): Set<String> =
    context.reimbursementCategoryDataStore.data.first()[CUSTOM].orEmpty()

  override suspend fun save(custom: Set<String>) {
    context.reimbursementCategoryDataStore.edit { it[CUSTOM] = custom }
  }

  private companion object {
    val CUSTOM = stringSetPreferencesKey("custom")
  }
}
