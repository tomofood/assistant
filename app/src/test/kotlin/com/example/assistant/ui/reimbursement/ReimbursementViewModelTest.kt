package com.example.assistant.ui.reimbursement

import com.example.assistant.backup.BackupOutcome
import com.example.assistant.backup.ReimbursementBackup
import com.example.assistant.backup.ReimbursementManifest
import com.example.assistant.backup.RestoreOutcome
import com.example.assistant.data.reimbursement.ReimbursementCategoryStore
import com.example.assistant.data.reimbursement.ReimbursementDao
import com.example.assistant.data.reimbursement.ReimbursementEntity
import com.example.assistant.data.reimbursement.ReimbursementFilterStore
import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.data.reimbursement.toEntity
import com.example.assistant.reimbursement.ReimbursementDateMode
import com.example.assistant.reimbursement.ReimbursementExportSink
import com.example.assistant.reimbursement.ReimbursementFilter
import com.example.assistant.reimbursement.ReimbursementRecord
import com.example.assistant.share.ShareCoordinator
import java.io.File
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReimbursementViewModelTest {
  private val dispatcher = StandardTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private class FakeDao(initial: List<ReimbursementEntity> = emptyList()) : ReimbursementDao() {
    val rows = LinkedHashMap<String, ReimbursementEntity>().apply { initial.forEach { put(it.key, it) } }

    override suspend fun allKeys(): List<String> = rows.keys.toList()

    override suspend fun insert(record: ReimbursementEntity) {
      rows[record.key] = record
    }

    override suspend fun getAll(): List<ReimbursementEntity> = rows.values.toList()

    override suspend fun updateCategoryAndNote(key: String, category: String, note: String): Int {
      val existing = rows[key] ?: return 0
      rows[key] = existing.copy(category = category, note = note)
      return 1
    }

    override suspend fun deleteByKey(key: String) {
      rows.remove(key)
    }

    override suspend fun deleteByKeys(keys: List<String>): Int {
      var removed = 0
      keys.forEach { key -> if (rows.remove(key) != null) removed++ }
      return removed
    }

    override suspend fun clear() {
      rows.clear()
    }
  }

  private class FakeCategoryStore(private val initial: Set<String> = emptySet()) :
    ReimbursementCategoryStore {
    var saved: Set<String>? = null

    override suspend fun load(): Set<String> = initial

    override suspend fun save(custom: Set<String>) {
      saved = custom
    }
  }

  private class FakeStore(private val initial: ReimbursementFilter = ReimbursementFilter()) :
    ReimbursementFilterStore {
    var saved: ReimbursementFilter? = null

    override suspend fun load(): ReimbursementFilter = initial

    override suspend fun save(filter: ReimbursementFilter) {
      saved = filter
    }
  }

  private fun record(
    key: String,
    date: LocalDate?,
    project: String?,
    category: String,
    amountCents: Int?,
  ) = ReimbursementRecord(
    key = key,
    invoiceNumber = key.removePrefix("no:"),
    fileName = "a.pdf",
    date = date,
    project = project,
    amountCents = amountCents,
    category = category,
  )

  private val records =
    listOf(
      record("no:1", LocalDate.of(2026, 7, 1), "车票：南昌西-安庆", "交通运输", 1000),
      record("no:2", LocalDate.of(2025, 12, 31), "*生产生活服务*餐饮费", "餐饮", 800),
      record("no:3", null, null, "其他", null),
    )

  private class FakeBackup : ReimbursementBackup {
    var configured = false
    var backupOutcome: BackupOutcome = BackupOutcome.Unconfigured
    var restoreOutcome: RestoreOutcome = RestoreOutcome.Unconfigured

    override suspend fun isConfigured(): Boolean = configured

    override suspend fun backup(): BackupOutcome = backupOutcome

    override suspend fun restore(): RestoreOutcome = restoreOutcome
  }

  private class FakeExporter : ReimbursementExportSink {
    var exported: List<ReimbursementRecord>? = null

    override fun export(records: List<ReimbursementRecord>): File {
      exported = records
      return File("报销统计-${records.size}.xlsx")
    }
  }

  private fun repository() = ReimbursementRepository(FakeDao(records.map { it.toEntity() }))

  private fun viewModel(
    store: ReimbursementFilterStore,
    exporter: ReimbursementExportSink = FakeExporter(),
    shareCoordinator: ShareCoordinator? = null,
    backup: ReimbursementBackup = FakeBackup(),
  ) =
    ReimbursementViewModel(
      repository = repository(),
      filterStore = store,
      categoryStore = FakeCategoryStore(),
      exporter = exporter,
      backup = backup,
      shareCoordinator = shareCoordinator,
      today = { LocalDate.of(2026, 8, 1) },
      ioDispatcher = dispatcher,
    )

  @Test
  fun `加载后列表与合计正确`() = runTest(dispatcher) {
    val vm = viewModel(FakeStore())
    advanceUntilIdle()

    val state = vm.state.value
    assertFalse(state.loading)
    assertEquals(3, state.visible.size)
    assertEquals(1800L, state.totals.totalCents)
    assertEquals(1, state.totals.missingAmountCount)
    assertEquals("全部", state.summary)
    assertFalse(state.filterExpanded)
    assertEquals(listOf("交通运输", "餐饮", "其他"), state.categoryOptions)
  }

  @Test
  fun `恢复上次筛选时自动展开并应用`() = runTest(dispatcher) {
    val vm = viewModel(FakeStore(ReimbursementFilter(dateMode = ReimbursementDateMode.CURRENT_YEAR)))
    advanceUntilIdle()

    val state = vm.state.value
    assertTrue("恢复筛选应自动展开", state.filterExpanded)
    assertTrue(state.filterActive)
    assertEquals("本年", state.summary)
    assertEquals(listOf("no:1"), state.visible.map { it.key })
    assertEquals(1000L, state.totals.totalCents)
  }

  @Test
  fun `切换日期与种类会更新行数合计并持久化`() = runTest(dispatcher) {
    val store = FakeStore()
    val vm = viewModel(store)
    advanceUntilIdle()

    vm.setDateMode(ReimbursementDateMode.CURRENT_YEAR)
    advanceUntilIdle()
    assertEquals(1, vm.state.value.visible.size)
    assertEquals("本年", vm.state.value.summary)

    vm.setCategories(setOf("餐饮"))
    advanceUntilIdle()
    val state = vm.state.value
    assertEquals(0, state.visible.size)
    assertEquals("本年 · 种类：餐饮", state.summary)
    assertEquals(0L, state.totals.totalCents)
    assertEquals(0, state.totals.missingAmountCount)
    assertEquals(ReimbursementFilter(dateMode = ReimbursementDateMode.CURRENT_YEAR, categories = setOf("餐饮")), store.saved)
  }

  @Test
  fun `编辑种类与备注后列表和合计刷新且其他字段不变`() = runTest(dispatcher) {
    val vm = viewModel(FakeStore(ReimbursementFilter(categories = setOf("餐饮"))))
    advanceUntilIdle()
    assertEquals(1, vm.state.value.visible.size)

    vm.updateEditable("no:1", "餐饮", "用户备注")
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals("新种类让车票进入餐饮筛选", 2, state.visible.size)
    assertEquals(1800L, state.totals.totalCents)
    assertEquals(0, state.totals.missingAmountCount)
    val edited = state.records.first { it.key == "no:1" }
    assertEquals("餐饮", edited.category)
    assertEquals("用户备注", edited.note)
    assertEquals("1", edited.invoiceNumber)
    assertEquals("a.pdf", edited.fileName)
    assertEquals(LocalDate.of(2026, 7, 1), edited.date)
    assertEquals("车票：南昌西-安庆", edited.project)
    assertEquals(1000, edited.amountCents)
  }

  @Test
  fun `新增自定义种类进入选项并持久化`() = runTest(dispatcher) {
    val categoryStore = FakeCategoryStore()
    val vm =
      ReimbursementViewModel(
        repository = repository(),
        filterStore = FakeStore(),
        categoryStore = categoryStore,
        exporter = FakeExporter(),
        backup = FakeBackup(),
        today = { LocalDate.of(2026, 8, 1) },
        ioDispatcher = dispatcher,
      )
    advanceUntilIdle()

    val added = vm.addCustomCategory("  会议  ")
    advanceUntilIdle()

    assertEquals("会议", added)
    assertTrue("会议" in vm.state.value.categoryOptions)
    assertEquals(setOf("会议"), categoryStore.saved)
  }

  @Test
  fun `全选只加当前筛选行，全不选清整个集合`() = runTest(dispatcher) {
    val vm = viewModel(FakeStore())
    advanceUntilIdle()
    vm.setBatchMode(true)

    vm.setCategories(setOf("餐饮"))
    vm.selectAllVisible()
    assertEquals(setOf("no:2"), vm.state.value.selectedKeys)

    vm.resetFilters()
    vm.setDateMode(ReimbursementDateMode.CURRENT_YEAR)
    vm.selectAllVisible()
    assertEquals(setOf("no:1", "no:2"), vm.state.value.selectedKeys)
    assertEquals("当前筛选只看得到 no:1", 1, vm.state.value.selectedVisible.size)

    vm.clearSelection()
    assertTrue(vm.state.value.selectedKeys.isEmpty())
  }

  @Test
  fun `导出只导出当前筛选选中的行并按表格顺序`() = runTest(dispatcher) {
    val exporter = FakeExporter()
    val vm = viewModel(FakeStore(ReimbursementFilter(categories = setOf("餐饮"))), exporter)
    advanceUntilIdle()
    vm.setBatchMode(true)

    vm.selectAllVisible()
    vm.toggleSelection("no:1")
    assertEquals(2, vm.state.value.selectedKeys.size)
    assertEquals(1, vm.state.value.selectedVisible.size)

    vm.exportSelected()
    advanceUntilIdle()

    assertEquals(listOf("no:2"), exporter.exported?.map { it.key })
    // 导出成功后不再显示「已导出 N 条」。
    assertNull(vm.state.value.actionMessage)
  }

  @Test
  fun `导出当前筛选结果并拉起系统分享`() = runTest(dispatcher) {
    val exporter = FakeExporter()
    val shared = mutableListOf<File>()
    val titles = mutableListOf<String>()
    val vm =
      viewModel(
        FakeStore(ReimbursementFilter(categories = setOf("餐饮"))),
        exporter,
        ShareCoordinator { file, _, title ->
          shared += file
          titles += title
          true
        },
      )
    advanceUntilIdle()

    vm.exportVisible()
    advanceUntilIdle()

    assertEquals(listOf("no:2"), exporter.exported?.map { it.key })
    assertEquals(1, shared.size)
    assertEquals(listOf("分享报销统计"), titles)
    // 分享成功后不再显示「已导出 N 条」。
    assertNull(vm.state.value.actionMessage)
  }

  @Test
  fun `当前筛选为空时导出不生成文件也不分享`() = runTest(dispatcher) {
    val exporter = FakeExporter()
    var shared = 0
    val vm =
      viewModel(
        FakeStore(ReimbursementFilter(projectQuery = "不存在的项目")),
        exporter,
        ShareCoordinator { _, _, _ ->
          shared++
          true
        },
      )
    advanceUntilIdle()

    vm.exportVisible()
    advanceUntilIdle()

    assertEquals(0, vm.state.value.visible.size)
    assertTrue(exporter.exported == null)
    assertEquals(0, shared)
  }

  @Test
  fun `批量删除只删当前筛选选中的行并刷新列表合计`() = runTest(dispatcher) {
    val dao = FakeDao(records.map { it.toEntity() })
    val vm =
      ReimbursementViewModel(
        repository = ReimbursementRepository(dao),
        filterStore = FakeStore(),
        categoryStore = FakeCategoryStore(),
        exporter = FakeExporter(),
        backup = FakeBackup(),
        today = { LocalDate.of(2026, 8, 1) },
        ioDispatcher = dispatcher,
      )
    advanceUntilIdle()
    vm.setBatchMode(true)
    vm.setCategories(setOf("餐饮"))
    vm.selectAllVisible()
    vm.toggleSelection("no:1")

    vm.deleteSelected()
    advanceUntilIdle()

    assertEquals(2, dao.rows.size)
    assertFalse("no:2" in dao.rows)
    assertTrue("no:1" in dao.rows)
    val state = vm.state.value
    assertEquals(2, state.records.size)
    assertEquals("餐饮筛选下已无行", 0, state.visible.size)
    assertEquals(0L, state.totals.totalCents)
    assertEquals("已删除 1 条", state.actionMessage)
    assertEquals(setOf("no:1"), state.selectedKeys)
  }

  @Test
  fun `未配置 OSS 时提示去设置页填`() = runTest(dispatcher) {
    val vm = viewModel(FakeStore())
    advanceUntilIdle()

    vm.refreshBackupStatus()
    advanceUntilIdle()
    assertEquals(false, vm.state.value.backupConfigured)

    vm.backupNow()
    advanceUntilIdle()
    assertEquals("OSS 未配置，请先在设置页填写", vm.state.value.backupMessage)
  }

  @Test
  fun `备份成功提示与工作记录一致`() = runTest(dispatcher) {
    val backup =
      FakeBackup().apply {
        configured = true
        backupOutcome =
          BackupOutcome.Success(
            keys = listOf("reimbursements.json", "backups/reimbursements-1.json", "manifest.json"),
            count = 3,
            manifest = ReimbursementManifest(),
          )
      }
    val vm = viewModel(FakeStore(), backup = backup)
    advanceUntilIdle()

    vm.refreshBackupStatus()
    advanceUntilIdle()
    vm.backupNow()
    advanceUntilIdle()

    assertEquals("已备份 3 条到云端", vm.state.value.backupMessage)
  }

  @Test
  fun `切到报销 tab 的 refresh 读到新导入行且不置 loading`() = runTest(dispatcher) {
    val dao = FakeDao(records.take(2).map { it.toEntity() })
    val vm =
      ReimbursementViewModel(
        repository = ReimbursementRepository(dao),
        filterStore = FakeStore(),
        categoryStore = FakeCategoryStore(),
        exporter = FakeExporter(),
        backup = FakeBackup(),
        today = { LocalDate.of(2026, 8, 1) },
        ioDispatcher = dispatcher,
      )
    advanceUntilIdle()
    assertEquals(2, vm.state.value.records.size)
    assertFalse(vm.state.value.loading)

    // 模拟发票打包后自动导入第 3 条。
    dao.rows["no:3"] = records[2].toEntity()

    vm.refresh()
    assertFalse("refresh 不应回到 loading=true", vm.state.value.loading)
    advanceUntilIdle()

    val state = vm.state.value
    assertFalse(state.loading)
    assertEquals(3, state.records.size)
    assertEquals(3, state.visible.size)
    assertEquals(1800L, state.totals.totalCents)
    assertEquals(1, state.totals.missingAmountCount)
  }

  @Test
  fun `清除筛选回到全部`() = runTest(dispatcher) {
    val store = FakeStore(ReimbursementFilter(categories = setOf("餐饮")))
    val vm = viewModel(store)
    advanceUntilIdle()
    assertEquals(1, vm.state.value.visible.size)

    vm.resetFilters()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(3, state.visible.size)
    assertEquals("全部", state.summary)
    assertFalse(state.filterActive)
  }
}
