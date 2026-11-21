package com.example.assistant.data.records

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/** 工作记录的本地库（README §4.10.1 的 `workbench.db`），与报销的 `assistant.db` 分开。 */
@Database(entities = [WorkRecordEntity::class], version = 1, exportSchema = false)
abstract class WorkbenchDatabase : RoomDatabase() {
  abstract fun workRecordDao(): WorkRecordDao

  companion object {
    private const val NAME = "workbench.db"

    @Volatile private var instance: WorkbenchDatabase? = null

    /** 进程级单例；避免多实例并发写同一个文件。 */
    fun get(context: Context): WorkbenchDatabase =
      instance
        ?: synchronized(this) {
          instance ?: create(context).also { instance = it }
        }

    /** 每次新建实例；设备测试用它验证「关掉再开，数据还在」。 */
    fun create(context: Context): WorkbenchDatabase =
      Room.databaseBuilder(context.applicationContext, WorkbenchDatabase::class.java, NAME).build()
  }
}
