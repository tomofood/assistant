package com.example.assistant.ui.records

import com.example.assistant.data.records.ExportTemplateStore
import com.example.assistant.records.ExportTemplate
import com.example.assistant.records.ExportTemplates
import com.example.assistant.records.RecordCategory
import com.example.assistant.records.RecordFields
import com.example.assistant.records.RecordReason
import com.example.assistant.records.RecordExporter
import com.example.assistant.records.TemplateColumn
import com.example.assistant.records.TemplateColumnSource
import com.example.assistant.records.WorkRecord
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ExportTemplatesViewModelTest {
  private val dispatcher = StandardTestDispatcher()

  @get:Rule val temp = TemporaryFolder()

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private class FakeStore(
    var templates: List<ExportTemplate> = listOf(ExportTemplates.DEFAULT),
  ) : ExportTemplateStore {
    var saves = 0

    override suspend fun load(): List<ExportTemplate> = templates

    override suspend fun save(templates: List<ExportTemplate>) {
      saves++
      this.templates = templates
    }
  }

  private fun vm(store: FakeStore = FakeStore()) =
    ExportTemplatesViewModel(store = store, ioDispatcher = dispatcher)

  @Test
  fun `默认模板加载`() = runTest(dispatcher) {
    val store = FakeStore()
    val vm = vm(store)
    advanceUntilIdle()

    assertEquals(false, vm.state.value.loading)
    assertEquals(listOf("工作记录"), vm.state.value.templates.map { it.name })
    assertEquals(7, vm.state.value.templates.first().columns.size)
    assertEquals(false, vm.state.value.templates.first().showTotals)
  }

  @Test
  fun `新建模板校验并写入 DataStore`() = runTest(dispatcher) {
    val store = FakeStore()
    val vm = vm(store)
    advanceUntilIdle()

    vm.startNew()
    vm.updateName("测试模板")
    vm.updateShowTotals(true)
    vm.addColumn(
      TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = "序号")
    )
    vm.addColumn(
      TemplateColumn(
        source = TemplateColumnSource.FIELD,
        fieldId = RecordFields.COMPANY,
        title = "企业名称",
      )
    )
    vm.addColumn(
      TemplateColumn(
        source = TemplateColumnSource.DEFAULT,
        title = "备注列",
        defaultValue = "无",
      )
    )
    var saved = false
    vm.save(closeAfter = true) { saved = true }
    advanceUntilIdle()

    assertTrue(saved)
    assertNull(vm.state.value.draft)
    assertEquals(2, store.templates.size)
    assertEquals("测试模板", store.templates[1].name)
    assertEquals(3, store.templates[1].columns.size)
    assertTrue(store.templates[1].showTotals)
    assertEquals("已保存", vm.state.value.message)
  }

  @Test
  fun `重名不写入`() = runTest(dispatcher) {
    val store = FakeStore()
    val vm = vm(store)
    advanceUntilIdle()

    vm.startNew()
    vm.updateName("工作记录")
    vm.addColumn(TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = "序号"))
    vm.save()
    advanceUntilIdle()

    assertEquals(0, store.saves)
    assertNotNull(vm.state.value.draft?.error)
    assertEquals(1, store.templates.size)
  }

  @Test
  fun `默认模板不可删`() = runTest(dispatcher) {
    val store = FakeStore()
    val vm = vm(store)
    advanceUntilIdle()

    vm.delete(0)
    advanceUntilIdle()

    assertEquals(1, store.templates.size)
    assertEquals("默认模板不可删除", vm.state.value.message)
  }

  @Test
  fun `编辑默认模板日期格式并删除测试模板`() = runTest(dispatcher) {
    val store =
      FakeStore(
        listOf(
          ExportTemplates.DEFAULT,
          ExportTemplate(
            name = "测试模板",
            columns = listOf(TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = "序号")),
          ),
        )
      )
    val vm = vm(store)
    advanceUntilIdle()

    vm.startEdit(0)
    val date = vm.state.value.draft!!.columns[0].copy(datePattern = "m月d日")
    vm.updateColumn(0, date)
    vm.save(closeAfter = true)
    advanceUntilIdle()
    assertEquals("m月d日", store.templates[0].columns[0].datePattern)
    assertEquals("m月d日", vm.state.value.templates[0].columns[0].datePattern)

    vm.delete(1)
    advanceUntilIdle()
    assertEquals(listOf("工作记录"), store.templates.map { it.name })
    assertEquals("已删除「测试模板」", vm.state.value.message)
  }

  @Test
  fun `Excel 导入只生成草稿不写 DataStore`() = runTest(dispatcher) {
    val bytes =
      RecordExporter(temp.root)
        .export(
          listOf(
            WorkRecord(
              date = LocalDate.of(2026, 11, 21),
              company = "甲公司",
              category = RecordCategory.REPORT,
              reason = RecordReason.PHOTO,
              feeCents = 120000,
            )
          ),
          ExportTemplate(
            name = "导入模板",
            columns =
              listOf(
                TemplateColumn(source = TemplateColumnSource.AUTO_NUMBER, title = "序号"),
                TemplateColumn(
                  source = TemplateColumnSource.FIELD,
                  fieldId = RecordFields.COMPANY,
                  title = "企业名称",
                ),
              ),
          ),
        )
        .readBytes()
    val store = FakeStore()
    val vm = vm(store)
    advanceUntilIdle()

    vm.importExcel("导入模板.xlsx", bytes)
    advanceUntilIdle()

    assertEquals("导入模板", vm.state.value.draft?.name)
    assertEquals(2, vm.state.value.draft?.columns?.size)
    assertEquals(0, store.saves)
    assertTrue(vm.state.value.message.orEmpty().contains("保存后生效"))
  }

  @Test
  fun `取消不写`() = runTest(dispatcher) {
    val store = FakeStore()
    val vm = vm(store)
    advanceUntilIdle()

    vm.startNew()
    vm.updateName("临时")
    vm.cancel()
    advanceUntilIdle()

    assertEquals(0, store.saves)
    assertNull(vm.state.value.draft)
  }
}
