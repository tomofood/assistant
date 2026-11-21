package com.example.assistant.invoice

import android.content.Context
import android.util.Log
import com.example.assistant.data.reimbursement.ReimbursementDatabase
import com.example.assistant.data.reimbursement.ReimbursementRepository
import com.example.assistant.data.reimbursement.toRecord
import com.example.assistant.reimbursement.importSharedInvoices
import org.junit.Assert.assertEquals

/**
 * Room 语义验收：首次导入 → 内容一致 → 关库重开 → 重复导入 → 用户编辑保留 → 删除/清空。
 *
 * 真机测试传入真实扫描的 34 张；模拟器冒烟测试传入同构的 34 张合成数据。
 */
internal object ReimbursementRoomChecks {
  const val TAG = "ReimbursementRoomChecks"

  suspend fun verify(context: Context, rows: List<InvoicePreview>) {
    assertEquals("输入应为 34 张", 34, rows.size)

    var db = ReimbursementDatabase.create(context)
    var dao = db.reimbursementDao()
    dao.clear()
    try {
      // ① 首次导入：34 条全部入库。
      val firstInserted = ReimbursementRepository(dao).importSharedInvoices(rows)
      val firstStored = ReimbursementRepository(dao).getAll()
      Log.i(TAG, "import1 input=${rows.size} inserted=$firstInserted stored=${firstStored.size}")
      assertEquals("首次应全部插入", 34, firstInserted)
      assertEquals("Room 里应有 34 条", 34, firstStored.size)

      // ② 内容一致：逐字段与领域层转换结果比对（按 key 对齐，DB 按日期排序）。
      val expected = importSharedInvoices(rows)
      assertEquals(expected.size, firstStored.size)
      expected.forEach { source ->
        val stored = firstStored.firstOrNull { it.key == source.key }
        checkNotNull(stored) { "Room 缺少 key=${source.key}" }
        assertEquals(source.invoiceNumber, stored.invoiceNumber)
        assertEquals(source.fileName, stored.fileName)
        assertEquals(source.date, stored.date)
        assertEquals(source.project, stored.project)
        assertEquals(source.amountCents, stored.amountCents)
        assertEquals(source.category, stored.category)
        assertEquals(source.note, stored.note)
      }
      Log.i(
        TAG,
        "content verified records=${expected.size} sample key=${firstStored.first().key} " +
          "category=${firstStored.first().category} date=${firstStored.first().date}",
      )

      // ③ 关库重开：数据仍在（真实文件持久化，不是内存库）。
      db.close()
      db = ReimbursementDatabase.create(context)
      dao = db.reimbursementDao()
      val reopened = ReimbursementRepository(dao).getAll()
      Log.i(TAG, "reopen stored=${reopened.size}")
      assertEquals("关库重开后仍应有 34 条", 34, reopened.size)

      // ④ 重复导入：key 已存在 → 一条都不插。
      val secondInserted = ReimbursementRepository(dao).importSharedInvoices(rows)
      val secondStored = dao.getAll()
      Log.i(TAG, "import2 inserted=$secondInserted stored=${secondStored.size}")
      assertEquals("重复导入不应插入", 0, secondInserted)
      assertEquals("重复导入后仍是 34 条", 34, secondStored.size)

      // ⑤ 模拟用户编辑种类/备注，再次导入同一张票：必须保留用户值。
      val target = firstStored.first()
      db.openHelper.writableDatabase.execSQL(
        "UPDATE reimbursements SET category = ?, note = ? WHERE key = ?",
        arrayOf<Any?>("自定义种类", "用户备注", target.key),
      )
      val thirdInserted = ReimbursementRepository(dao).importSharedInvoices(rows)
      val edited = dao.getAll().first { it.key == target.key }.toRecord()
      Log.i(
        TAG,
        "preserve key=${target.key} inserted=$thirdInserted " +
          "category=${edited.category} note='${edited.note}'",
      )
      assertEquals("已存在的 key 不能再插入", 0, thirdInserted)
      assertEquals("用户改过的种类不能被覆盖", "自定义种类", edited.category)
      assertEquals("用户改过的备注不能被覆盖", "用户备注", edited.note)

      // ⑥ deleteByKey / clear。
      dao.deleteByKey(target.key)
      assertEquals(33, dao.getAll().size)
      dao.clear()
      assertEquals(0, dao.getAll().size)
      Log.i(TAG, "deleteByKey + clear OK")
    } finally {
      runCatching { db.close() }
    }
  }
}
