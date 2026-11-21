package com.example.assistant.data.reimbursement

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/** 报销统计的本地库；与其他模块共用一个 `assistant.db`。 */
@Database(entities = [ReimbursementEntity::class], version = 1, exportSchema = false)
abstract class ReimbursementDatabase : RoomDatabase() {
  abstract fun reimbursementDao(): ReimbursementDao

  companion object {
    private const val NAME = "assistant.db"

    @Volatile private var instance: ReimbursementDatabase? = null

    /** 进程级单例；ViewModel/Repository 都从这里拿，避免多实例并发写同一个文件。 */
    fun get(context: Context): ReimbursementDatabase =
      instance
        ?: synchronized(this) {
          instance ?: create(context).also { instance = it }
        }

    /** 每次新建实例；设备测试用它验证「关掉再开，数据还在」。 */
    fun create(context: Context): ReimbursementDatabase =
      Room.databaseBuilder(
          context.applicationContext,
          ReimbursementDatabase::class.java,
          NAME,
        )
        .build()
  }
}
