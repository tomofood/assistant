package com.example.assistant.records

import com.example.assistant.data.records.ExportTemplateStore

/** instrumentation 测试用的内存模板库，不碰设备 DataStore。 */
class MemoryExportTemplateStore(
  initial: List<ExportTemplate> = listOf(ExportTemplates.DEFAULT),
) : ExportTemplateStore {
  var templates: List<ExportTemplate> = initial
    private set

  override suspend fun load(): List<ExportTemplate> = templates

  override suspend fun save(templates: List<ExportTemplate>) {
    require(templates.isNotEmpty())
    this.templates = templates
  }
}
