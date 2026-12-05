package com.example.assistant.data.reimbursement

import com.example.assistant.invoice.InvoicePreview
import com.example.assistant.reimbursement.ReimbursementRecord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** 不依赖 Room 的写入语义：upsertAll 先查 key，存在就跳过。 */
class ReimbursementDaoTest {
  private class FakeDao : ReimbursementDao() {
    val rows = LinkedHashMap<String, ReimbursementEntity>()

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

  private fun entity(key: String, category: String = "餐饮", note: String = "") =
    ReimbursementEntity(
      key = key,
      invoiceNumber = "26362000000974333356",
      fileName = "a.pdf",
      date = "2026-07-16",
      project = "*生产生活服务*餐饮费",
      amountCents = 4000,
      category = category,
      note = note,
    )

  private fun invoice(index: Int) =
    InvoicePreview(
      stableId = "$index:0",
      contentHash = "hash$index",
      fileName = "invoice-$index.pdf",
      invoiceNumber = "263620000000000000${index.toString().padStart(2, '0')}",
      project = "车票：南昌西-安庆",
      amountCents = 100 * index,
    )

  @Test
  fun `upsertAll 插入新 key 并跳过已存在的 key`() = runBlocking {
    val dao = FakeDao()

    val first = dao.upsertAll(listOf(entity("no:1"), entity("no:2")))
    val second = dao.upsertAll(listOf(entity("no:1", category = "自定义", note = "用户备注")))

    assertEquals(2, first)
    assertEquals(0, second)
    assertEquals(2, dao.rows.size)
    assertEquals("餐饮", dao.rows.getValue("no:1").category)
    assertEquals("", dao.rows.getValue("no:1").note)
  }

  @Test
  fun `同一批重复 key 只保留第一条`() = runBlocking {
    val dao = FakeDao()

    val inserted =
      dao.upsertAll(
        listOf(entity("no:1", category = "餐饮"), entity("no:1", category = "其他"))
      )

    assertEquals(1, inserted)
    assertEquals("餐饮", dao.rows.getValue("no:1").category)
  }

  @Test
  fun `updateCategoryAndNote 只改种类与备注`() = runBlocking {
    val dao = FakeDao()
    dao.upsertAll(listOf(entity("no:1")))

    assertEquals(1, dao.updateCategoryAndNote("no:1", "自定义种类", "用户备注"))
    val updated = dao.rows.getValue("no:1")
    assertEquals("自定义种类", updated.category)
    assertEquals("用户备注", updated.note)
    assertEquals("26362000000974333356", updated.invoiceNumber)
    assertEquals("a.pdf", updated.fileName)
    assertEquals("2026-07-16", updated.date)
    assertEquals("*生产生活服务*餐饮费", updated.project)
    assertEquals(4000, updated.amountCents)
    assertEquals(0, dao.updateCategoryAndNote("no:missing", "其他", ""))
  }

  @Test
  fun `deleteByKeys 一次删除多个`() = runBlocking {
    val dao = FakeDao()
    dao.upsertAll(listOf(entity("no:1"), entity("no:2"), entity("no:3")))

    assertEquals(2, dao.deleteByKeys(listOf("no:1", "no:3", "no:missing")))
    assertEquals(setOf("no:2"), dao.rows.keys)
  }

  @Test
  fun `repository 导入 34 条后重复导入为 0`() = runBlocking {
    val dao = FakeDao()
    val repository = ReimbursementRepository(dao)
    val invoices = (1..34).map { invoice(it) }

    assertEquals(34, repository.importSharedInvoices(invoices))
    assertEquals(34, repository.getAll().size)
    assertEquals(0, repository.importSharedInvoices(invoices))
    assertEquals(34, repository.getAll().size)
  }

  @Test
  fun `再次导入不覆盖用户编辑过的种类和备注`() = runBlocking {
    val dao = FakeDao()
    val repository = ReimbursementRepository(dao)
    val invoices = listOf(invoice(1), invoice(2))
    repository.importSharedInvoices(invoices)

    val key = invoices.first { it.invoiceNumber == "26362000000000000001" }.reimbursementKey()
    dao.rows[key] = dao.rows.getValue(key).copy(category = "自定义种类", note = "用户备注")

    assertEquals(0, repository.importSharedInvoices(invoices))
    val saved = dao.rows.getValue(key)
    assertEquals("自定义种类", saved.category)
    assertEquals("用户备注", saved.note)
  }
}
