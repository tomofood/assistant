package com.example.assistant.ui.records

import com.example.assistant.backup.RecordsBackup
import com.example.assistant.backup.RecordsBackupOutcome
import com.example.assistant.backup.RecordsRestoreOutcome
import com.example.assistant.backup.UnconfiguredRecordsBackup
import com.example.assistant.data.records.WorkRecordDao
import com.example.assistant.data.records.WorkRecordEntity
import com.example.assistant.data.records.WorkRecordRepository
import com.example.assistant.data.records.ExportTemplateStore
import com.example.assistant.data.records.ImportSnapshotWriter
import com.example.assistant.data.records.toEntity
import com.example.assistant.export.XlsxCell
import com.example.assistant.export.XlsxWriter
import com.example.assistant.records.ExportTemplate
import com.example.assistant.records.ExportTemplates
import com.example.assistant.records.RecordExporter
import com.example.assistant.records.RecordWorkbookImporter
import com.example.assistant.records.RecordCategory
import com.example.assistant.records.RecordDateMode
import com.example.assistant.records.RecordExportSink
import com.example.assistant.records.RecordReason
import com.example.assistant.records.WorkRecord
import com.example.assistant.share.ShareCoordinator
import java.io.File
import java.math.BigDecimal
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
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecordsViewModelTest {
  private val dispatcher = StandardTestDispatcher()
  private val today = LocalDate.of(2026, 11, 21)

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  /** 按 SQL 的 `(date IS NULL), date DESC, id DESC` 排序的内存 DAO。 */
  private class FakeDao(initial: List<WorkRecordEntity> = emptyList()) : WorkRecordDao {
    val rows = initial.toMutableList()
    var nextId = (initial.maxOfOrNull { it.id } ?: 0L) + 1
    var deleteByIdsCalls = 0

    override suspend fun getAll(): List<WorkRecordEntity> =
      rows.sortedWith(compareByDescending<WorkRecordEntity> { it.date ?: "" }.thenByDescending { it.id })

    override suspend fun getById(id: Long): WorkRecordEntity? = rows.firstOrNull { it.id == id }

    override suspend fun count(): Int = rows.size

    override suspend fun insert(record: WorkRecordEntity): Long {
      val id = nextId++
      rows += record.copy(id = id)
      return id
    }

    override suspend fun insertAll(records: List<WorkRecordEntity>) {
      rows += records
    }

    override suspend fun deleteByIds(ids: List<Long>): Int {
      deleteByIdsCalls++
      val before = rows.size
      rows.removeAll { it.id in ids }
      return before - rows.size
    }

    override suspend fun update(record: WorkRecordEntity): Int {
      val index = rows.indexOfFirst { it.id == record.id }
      if (index < 0) return 0
      rows[index] = record
      return 1
    }

    override suspend fun deleteById(id: Long): Int {
      val removed = rows.removeAll { it.id == id }
      return if (removed) 1 else 0
    }

    override suspend fun clear() {
      rows.clear()
    }
  }

  private class FakeSink : RecordExportSink {
    var exported: List<WorkRecord>? = null
    var template: ExportTemplate? = null

    override fun export(records: List<WorkRecord>): File {
      exported = records
      return File("工作记录-${records.size}.xlsx")
    }

    override fun export(records: List<WorkRecord>, template: ExportTemplate): File {
      this.template = template
      return export(records)
    }
  }

  private class FakeSnapshot : ImportSnapshotWriter {
    var captured: List<WorkRecord>? = null

    override fun write(records: List<WorkRecord>) {
      captured = records
    }
  }

  private class FakeTemplateStore(
    var templates: List<ExportTemplate> = listOf(ExportTemplates.DEFAULT),
  ) : ExportTemplateStore {
    override suspend fun load(): List<ExportTemplate> = templates

    override suspend fun save(templates: List<ExportTemplate>) {
      this.templates = templates
    }
  }

  private fun record(
    id: Long,
    date: LocalDate?,
    company: String = "甲公司",
    feeCents: Int = 10000,
    extras: Map<String, String> = emptyMap(),
  ) = WorkRecord(
    id = id,
    date = date,
    company = company,
    location = "现场",
    category = RecordCategory.REPORT,
    reason = RecordReason.PHOTO,
    feeCents = feeCents,
    extras = extras,
  )

  private class FakeBackup(
    var configured: Boolean = true,
    var backupResult: RecordsBackupOutcome = RecordsBackupOutcome.Success(emptyList(), 0, com.example.assistant.backup.RecordsManifest()),
    var restoreResult: RecordsRestoreOutcome = RecordsRestoreOutcome.Empty,
  ) : RecordsBackup {
    override suspend fun isConfigured(): Boolean = configured

    override suspend fun backup(): RecordsBackupOutcome = backupResult

    override suspend fun restore(): RecordsRestoreOutcome = restoreResult
  }

  private fun viewModel(
    dao: FakeDao,
    sink: FakeSink = FakeSink(),
    backup: RecordsBackup = UnconfiguredRecordsBackup,
    snapshot: ImportSnapshotWriter = FakeSnapshot(),
    share: (File, String, String) -> Boolean = { _, _, _ -> true },
  ) =
    RecordsViewModel(
      repository = WorkRecordRepository(dao),
      exporter = sink,
      shareCoordinator = ShareCoordinator { file, mime, title -> share(file, mime, title) },
      backup = backup,
      templateStore = FakeTemplateStore(),
      snapshotWriter = snapshot,
      today = { today },
      ioDispatcher = dispatcher,
    )

  /** 生成一份和「工作记录」默认导出同样表头的 xlsx。 */
  private fun importFile(vararg companies: String): ByteArray {
    val file = File.createTempFile("record-import", ".xlsx")
    return try {
      val rows =
        companies.map { company ->
          listOf(
            XlsxCell.DateCell(LocalDate.of(2026, 11, 1)),
            XlsxCell.Text(company),
            XlsxCell.Text("现场"),
            XlsxCell.Text(RecordCategory.REPORT),
            XlsxCell.Text(RecordReason.PHOTO),
            XlsxCell.Money(BigDecimal("100.00")),
            XlsxCell.Text(""),
          )
        }
      XlsxWriter().write(file, "工作记录", RecordExporter.HEADERS, rows)
      file.readBytes()
    } finally {
      file.delete()
    }
  }

  @Test
  fun `加载后按日期倒序并给出合计`() = runTest(dispatcher) {
    val dao =
      FakeDao(
        listOf(
          record(1, LocalDate.of(2026, 11, 20), feeCents = 120000).toEntity(),
          record(2, LocalDate.of(2025, 12, 1), feeCents = 5000).toEntity(),
          record(3, null, feeCents = 0).toEntity(),
        )
      )
    val vm = viewModel(dao)
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(listOf(1L, 2L, 3L), state.visible.map { it.id })
    assertEquals(3, state.totals.count)
    assertEquals(125000L, state.totals.feeCents)
    assertEquals("全部", state.summary)
  }

  @Test
  fun `新增时费用留空按 0 并刷新列表`() = runTest(dispatcher) {
    val dao = FakeDao()
    val vm = viewModel(dao)
    advanceUntilIdle()

    vm.openCreate()
    vm.updateDraft { it.copy(company = "乙公司", location = "厂区", feeText = "") }
    vm.saveDraft()
    advanceUntilIdle()

    val state = vm.state.value
    assertNull(state.draft)
    assertEquals(1, state.records.size)
    assertEquals(0, state.records.first().feeCents)
    assertEquals("乙公司", state.records.first().company)
    assertEquals(0L, state.totals.feeCents)
  }

  @Test
  fun `费用非法时拒绝保存并留在弹窗`() = runTest(dispatcher) {
    val dao = FakeDao()
    val vm = viewModel(dao)
    advanceUntilIdle()

    vm.openCreate()
    vm.updateDraft { it.copy(company = "甲公司", feeText = "1.234") }
    vm.saveDraft()
    advanceUntilIdle()

    assertNotNull(vm.state.value.draft?.error)
    assertTrue(dao.rows.isEmpty())
  }

  @Test
  fun `编辑整行写回并保留 extras`() = runTest(dispatcher) {
    val dao =
      FakeDao(listOf(record(7, LocalDate.of(2026, 11, 1), extras = mapOf("cf" to "值")).toEntity()))
    val vm = viewModel(dao)
    advanceUntilIdle()

    vm.openEdit(vm.state.value.records.first())
    vm.updateDraft {
      it.copy(company = "丙公司", reason = "复核", feeText = "1,200.50", note = "改过")
    }
    vm.saveDraft()
    advanceUntilIdle()

    val saved = dao.rows.single()
    assertEquals("丙公司", saved.company)
    assertEquals("复核", saved.reason)
    assertEquals(120050, saved.feeCents)
    assertEquals("改过", saved.note)
    assertTrue("extras 必须原样保留", saved.extras.contains("值"))
    assertNull(vm.state.value.draft)
  }

  @Test
  fun `筛选后列表与合计只算可见行`() = runTest(dispatcher) {
    val dao =
      FakeDao(
        listOf(
          record(1, LocalDate.of(2026, 11, 20), company = "甲公司", feeCents = 100).toEntity(),
          record(2, LocalDate.of(2026, 10, 2), company = "乙公司", feeCents = 200).toEntity(),
          record(3, LocalDate.of(2025, 12, 31), company = "甲公司", feeCents = 400).toEntity(),
        )
      )
    val vm = viewModel(dao)
    advanceUntilIdle()

    vm.setDateMode(RecordDateMode.THIS_MONTH)
    assertEquals(listOf(1L), vm.state.value.visible.map { it.id })
    assertEquals(100L, vm.state.value.totals.feeCents)
    assertEquals("本月", vm.state.value.summary)

    vm.setCompanyQuery("甲")
    vm.setDateMode(RecordDateMode.ALL)
    assertEquals(listOf(1L, 3L), vm.state.value.visible.map { it.id })
    assertEquals(500L, vm.state.value.totals.feeCents)
    assertTrue(vm.state.value.filterActive)

    vm.resetFilters()
    assertEquals(3, vm.state.value.visible.size)
    assertTrue(!vm.state.value.filterActive)
  }

  @Test
  fun `导出当前筛选结果后直接分享`() = runTest(dispatcher) {
    val dao =
      FakeDao(
        listOf(
          record(1, LocalDate.of(2026, 11, 20)).toEntity(),
          record(2, LocalDate.of(2025, 6, 1)).toEntity(),
        )
      )
    val sink = FakeSink()
    val shared = mutableListOf<File>()
    var sharedMime: String? = null
    val vm = viewModel(dao, sink) { file, mime, _ ->
      shared += file
      sharedMime = mime
      true
    }
    advanceUntilIdle()

    vm.setDateMode(RecordDateMode.THIS_YEAR)
    vm.export()
    advanceUntilIdle()

    assertEquals(1, sink.exported?.size)
    assertEquals(1, shared.size)
    assertEquals(
      "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
      sharedMime,
    )
    // 分享成功后不再显示「已导出 N 条」。
    assertNull(vm.state.value.message)
  }

  @Test
  fun `备份状态与成功提示`() = runTest(dispatcher) {
    val backup =
      FakeBackup(
        backupResult =
          RecordsBackupOutcome.Success(
            keys = emptyList(),
            count = 2,
            manifest = com.example.assistant.backup.RecordsManifest(),
          ),
      )
    val dao = FakeDao(listOf(record(1, LocalDate.of(2026, 11, 20)).toEntity()))
    val vm = viewModel(dao, backup = backup)
    advanceUntilIdle()

    vm.refreshBackupStatus()
    advanceUntilIdle()
    assertEquals(true, vm.state.value.backupConfigured)

    vm.backupNow()
    advanceUntilIdle()
    assertEquals("已备份 2 条到云端", vm.state.value.backupMessage)
  }

  @Test
  fun `导出使用当前默认模板`() = runTest(dispatcher) {
    val dao = FakeDao(listOf(record(1, LocalDate.of(2026, 11, 20)).toEntity()))
    val sink = FakeSink()
    val vm = viewModel(dao, sink)
    advanceUntilIdle()

    vm.export()
    advanceUntilIdle()

    assertEquals(listOf(1L), sink.exported?.map { it.id })
    assertEquals("工作记录", sink.template?.name)
  }

  @Test
  fun `批量导出所选使用传入模板`() = runTest(dispatcher) {
    val dao = FakeDao(listOf(record(1, LocalDate.of(2026, 11, 20)).toEntity()))
    val sink = FakeSink()
    val vm = viewModel(dao, sink)
    advanceUntilIdle()
    val custom = ExportTemplates.DEFAULT.copy(name = "自定义模板")

    vm.setBatchMode(true)
    vm.selectAllVisible()
    vm.exportSelected(custom)
    advanceUntilIdle()

    assertEquals("自定义模板", sink.template?.name)
    assertEquals(1, sink.exported?.size)
  }

  @Test
  fun `未配置备份给出提示`() = runTest(dispatcher) {
    val dao = FakeDao()
    val vm = viewModel(dao, backup = FakeBackup(configured = false, backupResult = RecordsBackupOutcome.Unconfigured))
    advanceUntilIdle()

    vm.backupNow()
    advanceUntilIdle()
    assertEquals("OSS 未配置，请先在设置页填写", vm.state.value.backupMessage)
  }

  @Test
  fun `批量全选只加当前筛选且全不选清整个集合`() = runTest(dispatcher) {
    val dao =
      FakeDao(
        listOf(
          record(1, LocalDate.of(2026, 11, 20)).toEntity(),
          record(2, LocalDate.of(2025, 6, 1)).toEntity(),
          record(3, LocalDate.of(2026, 11, 21)).toEntity(),
        )
      )
    val vm = viewModel(dao)
    advanceUntilIdle()

    vm.setDateMode(RecordDateMode.THIS_YEAR)
    vm.setBatchMode(true)
    vm.selectAllVisible()
    assertEquals(setOf(1L, 3L), vm.state.value.selectedIds)
    assertEquals(setOf(1L, 3L), vm.state.value.selectedVisible.map { it.id }.toSet())

    vm.setDateMode(RecordDateMode.ALL)
    assertEquals(setOf(1L, 3L), vm.state.value.selectedIds)
    vm.clearSelection()
    assertTrue(vm.state.value.selectedIds.isEmpty())

    vm.setBatchMode(false)
    assertTrue(vm.state.value.selectedIds.isEmpty())
  }

  @Test
  fun `批量删除只调用一次 deleteByIds 并重读列表`() = runTest(dispatcher) {
    val dao =
      FakeDao(
        listOf(
          record(1, LocalDate.of(2026, 11, 20), feeCents = 100).toEntity(),
          record(2, LocalDate.of(2025, 6, 1), feeCents = 200).toEntity(),
          record(3, LocalDate.of(2026, 11, 21), feeCents = 300).toEntity(),
        )
      )
    val vm = viewModel(dao)
    advanceUntilIdle()

    vm.setBatchMode(true)
    vm.selectAllVisible()
    vm.deleteSelected()
    advanceUntilIdle()

    assertEquals(1, dao.deleteByIdsCalls)
    assertEquals(0, dao.rows.size)
    assertTrue(vm.state.value.records.isEmpty())
    assertEquals("已删除 3 条", vm.state.value.actionMessage)
  }

  @Test
  fun `批量导出只导出当前筛选的选中行并按表格顺序`() = runTest(dispatcher) {
    val dao =
      FakeDao(
        listOf(
          record(1, LocalDate.of(2026, 11, 20), feeCents = 100).toEntity(),
          record(2, LocalDate.of(2025, 6, 1), feeCents = 200).toEntity(),
          record(3, LocalDate.of(2026, 11, 21), feeCents = 300).toEntity(),
        )
      )
    val sink = FakeSink()
    val vm = viewModel(dao, sink)
    advanceUntilIdle()

    vm.setBatchMode(true)
    vm.selectAllVisible()
    vm.setDateMode(RecordDateMode.THIS_YEAR)
    vm.exportSelected()
    advanceUntilIdle()

    assertEquals(listOf(3L, 1L), sink.exported?.map { it.id })
  }

  @Test
  fun `reload 后 selectedIds 与当前记录取交集`() = runTest(dispatcher) {
    val dao =
      FakeDao(
        listOf(
          record(1, LocalDate.of(2026, 11, 20)).toEntity(),
          record(2, LocalDate.of(2026, 11, 21)).toEntity(),
        )
      )
    val vm = viewModel(dao)
    advanceUntilIdle()

    vm.setBatchMode(true)
    vm.selectAllVisible()
    dao.rows.removeAll { it.id == 2L }
    vm.reload()
    advanceUntilIdle()

    assertEquals(setOf(1L), vm.state.value.selectedIds)
  }
  @Test
  fun `替换导入先写快照再清空本地`() = runTest(dispatcher) {
    val dao =
      FakeDao(listOf(record(1, LocalDate.of(2026, 1, 1), company = "旧公司").toEntity()))
    val snapshot = FakeSnapshot()
    val vm = viewModel(dao, snapshot = snapshot)
    advanceUntilIdle()

    vm.importExcel("工作记录.xlsx", importFile("新一", "新二"))
    advanceUntilIdle()
    assertNotNull(vm.state.value.importPreview)

    vm.confirmImport(replace = true)
    advanceUntilIdle()

    assertEquals(listOf("新一", "新二"), dao.rows.map { it.company }.sorted())
    assertEquals(listOf("旧公司"), snapshot.captured?.map { it.company })
    assertEquals("成功 2 条，跳过 0 条", vm.state.value.importReport?.message)
    assertNull(vm.state.value.importPreview)
    assertEquals(2, vm.state.value.records.size)
  }

  @Test
  fun `合并导入追加且不写快照`() = runTest(dispatcher) {
    val dao =
      FakeDao(listOf(record(1, LocalDate.of(2026, 1, 1), company = "旧公司").toEntity()))
    val snapshot = FakeSnapshot()
    val vm = viewModel(dao, snapshot = snapshot)
    advanceUntilIdle()

    vm.importExcel("工作记录.xlsx", importFile("新一"))
    advanceUntilIdle()
    vm.confirmImport(replace = false)
    advanceUntilIdle()

    assertEquals(listOf("新一", "旧公司"), dao.rows.map { it.company }.sorted())
    assertNull(snapshot.captured)
    assertEquals("成功 1 条，跳过 0 条", vm.state.value.importReport?.message)
  }

  @Test
  fun `合并按七字段内容去重并跳过批内重复`() = runTest(dispatcher) {
    val dao =
      FakeDao(
        listOf(
          record(1, LocalDate.of(2026, 11, 1), company = "甲公司", feeCents = 10000).toEntity()
        )
      )
    val vm = viewModel(dao)
    advanceUntilIdle()

    // 第 2 行与已有记录完全相同；第 3、4 行彼此相同但备注不同。
    vm.importExcel("工作记录.xlsx", importFileWithNotes("", "改过备注", "改过备注"))
    advanceUntilIdle()
    vm.confirmImport(replace = false)
    advanceUntilIdle()

    assertEquals(2, dao.rows.size)
    assertEquals(listOf("甲公司", "甲公司"), dao.rows.map { it.company })
    assertEquals(listOf("", "改过备注"), dao.rows.map { it.note }.sorted())
    val report = vm.state.value.importReport!!
    assertEquals("成功 1 条，跳过 2 条", report.message)
    assertTrue(report.details.any { it.contains("七字段完全相同") })
  }

  @Test
  fun `不是工作记录的文件给出明确错误`() = runTest(dispatcher) {
    val dao = FakeDao()
    val vm = viewModel(dao)
    advanceUntilIdle()

    vm.importExcel("随便.xlsx", "not an excel".toByteArray())
    advanceUntilIdle()

    assertEquals(RecordWorkbookImporter.NOT_RECORD_FILE, vm.state.value.importError)
    assertNull(vm.state.value.importPreview)
    assertTrue(dao.rows.isEmpty())
  }

  @Test
  fun `没有可导入行时替换不动本地数据`() = runTest(dispatcher) {
    val dao =
      FakeDao(listOf(record(1, LocalDate.of(2026, 1, 1), company = "旧公司").toEntity()))
    val snapshot = FakeSnapshot()
    val vm = viewModel(dao, snapshot = snapshot)
    advanceUntilIdle()

    vm.importExcel("工作记录.xlsx", brokenDateFile())
    advanceUntilIdle()
    assertEquals(0, vm.state.value.importPreview?.outcome?.rows?.size)

    vm.confirmImport(replace = true)
    advanceUntilIdle()

    assertEquals(1, dao.rows.size)
    assertNull(snapshot.captured)
    assertEquals("成功 0 条，跳过 1 条", vm.state.value.importReport?.message)
  }

  /** 同一企业、仅备注不同的若干行。 */
  private fun importFileWithNotes(vararg notes: String): ByteArray {
    val file = File.createTempFile("record-import-notes", ".xlsx")
    return try {
      val rows =
        notes.map { note ->
          listOf(
            XlsxCell.DateCell(LocalDate.of(2026, 11, 1)),
            XlsxCell.Text("甲公司"),
            XlsxCell.Text("现场"),
            XlsxCell.Text(RecordCategory.REPORT),
            XlsxCell.Text(RecordReason.PHOTO),
            XlsxCell.Money(BigDecimal("100.00")),
            XlsxCell.Text(note),
          )
        }
      XlsxWriter().write(file, "工作记录", RecordExporter.HEADERS, rows)
      file.readBytes()
    } finally {
      file.delete()
    }
  }

  private fun brokenDateFile(): ByteArray {
    val file = File.createTempFile("record-import-bad", ".xlsx")
    return try {
      val row =
        listOf(
          XlsxCell.Text("2026-99-99"),
          XlsxCell.Text("坏日期公司"),
          XlsxCell.Text("现场"),
          XlsxCell.Text(RecordCategory.REPORT),
          XlsxCell.Text(RecordReason.PHOTO),
          XlsxCell.Money(BigDecimal("1.00")),
          XlsxCell.Text(""),
        )
      XlsxWriter().write(file, "工作记录", RecordExporter.HEADERS, listOf(row))
      file.readBytes()
    } finally {
      file.delete()
    }
  }
}