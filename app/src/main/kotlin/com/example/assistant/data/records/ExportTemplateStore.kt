package com.example.assistant.data.records

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.assistant.records.ExportTemplate
import com.example.assistant.records.ExportTemplateDocument
import com.example.assistant.records.ExportTemplates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

interface ExportTemplateStore {
  suspend fun load(): List<ExportTemplate>

  suspend fun save(templates: List<ExportTemplate>)
}

internal class DataStoreExportTemplateStore(
  private val dataStore: DataStore<Preferences>,
) : ExportTemplateStore {
  override suspend fun load(): List<ExportTemplate> =
    withContext(Dispatchers.IO) {
      val raw = dataStore.data.first()[TEMPLATES_KEY]
      val document =
        raw?.let {
          runCatching { JSON.decodeFromString(ExportTemplateDocument.serializer(), it) }.getOrNull()
        }
      val templates =
        document?.templates?.takeIf { it.isNotEmpty() } ?: listOf(ExportTemplates.DEFAULT)
      if (raw == null || document?.templates.isNullOrEmpty()) {
        write(templates)
      }
      templates
    }

  override suspend fun save(templates: List<ExportTemplate>) {
    withContext(Dispatchers.IO) {
      require(templates.isNotEmpty()) { "模板列表不能为空" }
      write(templates)
    }
  }

  private suspend fun write(templates: List<ExportTemplate>) {
    val body =
      JSON.encodeToString(
        ExportTemplateDocument.serializer(),
        ExportTemplateDocument(version = 1, templates = templates),
      )
    dataStore.edit { preferences -> preferences[TEMPLATES_KEY] = body }
  }

  private companion object {
    val TEMPLATES_KEY = stringPreferencesKey("record_export_templates")
    val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }
  }
}

private val Context.exportTemplateDataStore by preferencesDataStore(name = "record_export_templates")

/** 应用进程内共享的模板 DataStore。 */
fun createExportTemplateStore(context: Context): ExportTemplateStore {
  val appContext = context.applicationContext
  return DataStoreExportTemplateStore(appContext.exportTemplateDataStore)
}
