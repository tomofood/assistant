package com.example.assistant.ui.records

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.assistant.common.runCatchingCancellable
import com.example.assistant.data.records.ExportTemplateStore
import com.example.assistant.data.records.createExportTemplateStore
import com.example.assistant.records.ExportTemplate
import com.example.assistant.records.ExportTemplateImporter
import com.example.assistant.records.ExportTemplateValidation
import com.example.assistant.records.ExportTemplates
import com.example.assistant.records.TemplateColumn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ExportTemplateDraft(
  val originalIndex: Int? = null,
  val name: String = "",
  val columns: List<TemplateColumn> = emptyList(),
  val showTotals: Boolean = false,
  val error: String? = null,
)

data class ExportTemplatesUiState(
  val loading: Boolean = true,
  val templates: List<ExportTemplate> = emptyList(),
  val draft: ExportTemplateDraft? = null,
  val message: String? = null,
)

class ExportTemplatesViewModel(
  private val store: ExportTemplateStore,
  private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
  private val _state = MutableStateFlow(ExportTemplatesUiState())
  val state: StateFlow<ExportTemplatesUiState> = _state.asStateFlow()

  init {
    load()
  }

  fun load() {
    viewModelScope.launch {
      val templates =
        runCatchingCancellable { withContext(ioDispatcher) { store.load() } }
          .getOrDefault(listOf(ExportTemplates.DEFAULT))
      _state.update { it.copy(loading = false, templates = templates) }
    }
  }

  fun startNew() {
    _state.update {
      it.copy(
        draft = ExportTemplateDraft(name = "", columns = emptyList()),
        message = null,
      )
    }
  }

  /** 只生成草稿；用户点保存才写 DataStore。 */
  fun importExcel(fileName: String, bytes: ByteArray) {
    viewModelScope.launch {
      val result =
        withContext(ioDispatcher) {
          ExportTemplateImporter.import(fileName, bytes)
        }
      when (result) {
        is ExportTemplateImporter.Result.Success -> {
          val imported = result.template
          val defaultCount =
            imported.columns.count { it.source == com.example.assistant.records.TemplateColumnSource.DEFAULT }
          _state.update {
            it.copy(
              draft =
                ExportTemplateDraft(
                  originalIndex = null,
                  name = imported.name,
                  columns = imported.columns,
                ),
              message =
                "已从 Excel 导入 ${imported.columns.size} 列，保存后生效" +
                  if (defaultCount > 0) "；$defaultCount 个未知表头按空默认值列导入" else "",
            )
          }
        }
        is ExportTemplateImporter.Result.Failure ->
          _state.update { it.copy(message = result.message) }
      }
    }
  }

  fun startEdit(index: Int) {
    val template = _state.value.templates.getOrNull(index) ?: return
    _state.update {
      it.copy(
        draft =
          ExportTemplateDraft(
            originalIndex = index,
            name = template.name,
            columns = template.columns,
            showTotals = template.showTotals,
          ),
        message = null,
      )
    }
  }

  fun updateName(name: String) {
    _state.update { current ->
      current.copy(draft = current.draft?.copy(name = name, error = null))
    }
  }

  fun updateShowTotals(show: Boolean) {
    _state.update { current -> current.copy(draft = current.draft?.copy(showTotals = show)) }
  }

  fun addColumn(column: TemplateColumn) {
    _state.update { current ->
      current.copy(
        draft =
          current.draft?.copy(
            columns = current.draft.columns + column,
            error = null,
          ),
      )
    }
  }

  fun updateColumn(index: Int, column: TemplateColumn) {
    _state.update { current ->
      val draft = current.draft ?: return@update current
      val columns = draft.columns.toMutableList()
      if (index !in columns.indices) return@update current
      columns[index] = column
      current.copy(draft = draft.copy(columns = columns, error = null))
    }
  }

  fun removeColumn(index: Int) {
    _state.update { current ->
      val draft = current.draft ?: return@update current
      if (index !in draft.columns.indices) return@update current
      current.copy(
        draft = draft.copy(columns = draft.columns.filterIndexed { i, _ -> i != index }),
      )
    }
  }

  fun moveColumn(index: Int, delta: Int) {
    _state.update { current ->
      val draft = current.draft ?: return@update current
      val target = index + delta
      if (index !in draft.columns.indices || target !in draft.columns.indices) return@update current
      val columns = draft.columns.toMutableList()
      val item = columns.removeAt(index)
      columns.add(target, item)
      current.copy(draft = draft.copy(columns = columns))
    }
  }

  fun cancel() {
    _state.update { it.copy(draft = null, message = null) }
  }

  /** 保存；[closeAfter] 为 true 时用于“完成”，保存成功后回调。 */
  fun save(closeAfter: Boolean = false, onSuccess: (() -> Unit)? = null) {
    val current = _state.value
    val draft = current.draft ?: return
    val template =
      ExportTemplate(
        name = draft.name.trim(),
        columns = draft.columns,
        showTotals = draft.showTotals,
      )
    val error =
      ExportTemplateValidation.validate(
        template = template,
        templates = current.templates,
        editingIndex = draft.originalIndex,
      )
    if (error != null) {
      _state.update { it.copy(draft = draft.copy(error = error)) }
      return
    }

    _state.update { it.copy(draft = draft.copy(error = null), message = null) }
    viewModelScope.launch {
      runCatchingCancellable {
          withContext(ioDispatcher) {
            val templates = current.templates.toMutableList()
            if (draft.originalIndex == null) {
              templates += template
            } else {
              templates[draft.originalIndex] = template
            }
            store.save(templates)
            templates
          }
        }
        .onSuccess { templates ->
          _state.update {
            it.copy(
              templates = templates,
              draft = if (closeAfter) null else it.draft,
              message = "已保存",
            )
          }
          if (closeAfter) onSuccess?.invoke()
        }
        .onFailure { error ->
          _state.update {
            it.copy(draft = it.draft?.copy(error = "保存失败：${error.javaClass.simpleName}"))
          }
        }
    }
  }

  fun delete(index: Int) {
    if (index == 0) {
      _state.update { it.copy(message = "默认模板不可删除") }
      return
    }
    val templates = _state.value.templates
    if (index !in templates.indices) return
    val next = templates.filterIndexed { i, _ -> i != index }
    viewModelScope.launch {
      runCatchingCancellable { withContext(ioDispatcher) { store.save(next) } }
        .onSuccess {
          _state.update { it.copy(templates = next, message = "已删除「${templates[index].name}」") }
        }
        .onFailure { error ->
          _state.update { it.copy(message = "删除失败：${error.javaClass.simpleName}") }
        }
    }
  }

  companion object {
    fun from(context: Context): ExportTemplatesViewModel =
      ExportTemplatesViewModel(createExportTemplateStore(context.applicationContext))
  }
}
