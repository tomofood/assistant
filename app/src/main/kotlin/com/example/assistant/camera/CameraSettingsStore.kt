package com.example.assistant.camera

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 现场拍照的水印配置：DataStore Preferences 文件 `camera_settings`。
 *
 * 与发票扫描设置同一套做法：字符串键 + 枚举名，读到未知值就逐项回退默认值，
 * 不因为存储损坏让拍照页打不开。
 *
 * 旧版的九宫格位置由 [WatermarkPosition.fromStored] 迁移到四角；
 * 旧版的日期模式/格式不再读写，统一成「一个日期 + 固定格式」。
 */
class CameraSettingsStore(
  private val dataStore: DataStore<Preferences>,
) {
  val settings: Flow<WatermarkSettings> = dataStore.data.map { preferences -> preferences.toSettings() }

  suspend fun save(settings: WatermarkSettings) {
    val normalized = settings.normalizedTitle()
    dataStore.edit { preferences ->
      preferences[SHOW_TITLE] = normalized.showTitle
      preferences[TITLE] = normalized.title
      preferences[SHOW_DATE] = normalized.showDate
      preferences[DATE] = normalized.date?.toString().orEmpty()
      preferences[SHOW_LOCATION] = normalized.showLocation
      preferences[LOCATION] = normalized.location
      preferences[SHOW_COORDINATES] = normalized.showCoordinates
      preferences[POSITION] = normalized.position.name
      preferences[FONT_SIZE] = normalized.fontSize.name
      preferences[COLOR] = normalized.color.name
      preferences[BACKDROP] = normalized.backdrop.name
      // 旧版「当天 / 指定日期」开关只用于迁移：写一次就删掉，以后以 DATE 为准。
      preferences.remove(LEGACY_DATE_MODE)
    }
  }

  private fun Preferences.toSettings(): WatermarkSettings {
    val defaults = WatermarkSettings()
    return WatermarkSettings(
      showTitle = this[SHOW_TITLE] ?: defaults.showTitle,
      title = this[TITLE]?.takeIf { it.isNotBlank() } ?: WatermarkSettings.DEFAULT_TITLE,
      showDate = this[SHOW_DATE] ?: defaults.showDate,
      // 旧版选「当天」时 DATE 可能是更早留下的值，迁移时不能拿来当水印日期。
      date =
        if (this[LEGACY_DATE_MODE] == "TODAY") null
        else this[DATE]?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
      showLocation = this[SHOW_LOCATION] ?: defaults.showLocation,
      location = this[LOCATION] ?: defaults.location,
      showCoordinates = this[SHOW_COORDINATES] ?: defaults.showCoordinates,
      position = WatermarkPosition.fromStored(this[POSITION]),
      fontSize = enumOf(this[FONT_SIZE], defaults.fontSize),
      color = enumOf(this[COLOR], defaults.color),
      backdrop = enumOf(this[BACKDROP], defaults.backdrop),
    )
  }

  /** 标题留空时落盘成默认值，避免下次打开弹窗是一个空框。 */
  private fun WatermarkSettings.normalizedTitle(): WatermarkSettings =
    if (title.isBlank()) copy(title = WatermarkSettings.DEFAULT_TITLE) else this

  private inline fun <reified T : Enum<T>> enumOf(raw: String?, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == raw } ?: fallback

  private companion object {
    val SHOW_TITLE = booleanPreferencesKey("watermark_show_title")
    val TITLE = stringPreferencesKey("watermark_title")
    val SHOW_DATE = booleanPreferencesKey("watermark_show_date")
    /** 旧键名 `watermark_fixed_date` 沿用，避免升级后丢用户选过的日期。 */
    val DATE = stringPreferencesKey("watermark_fixed_date")
    val LEGACY_DATE_MODE = stringPreferencesKey("watermark_date_mode")
    val SHOW_LOCATION = booleanPreferencesKey("watermark_show_location")
    val LOCATION = stringPreferencesKey("watermark_location")
    val SHOW_COORDINATES = booleanPreferencesKey("watermark_show_coordinates")
    val POSITION = stringPreferencesKey("watermark_position")
    val FONT_SIZE = stringPreferencesKey("watermark_font_size")
    val COLOR = stringPreferencesKey("watermark_color")
    val BACKDROP = stringPreferencesKey("watermark_backdrop")
  }
}

private val Context.cameraDataStore by preferencesDataStore(name = "camera_settings")

fun createCameraSettingsStore(context: Context): CameraSettingsStore =
  CameraSettingsStore(context.applicationContext.cameraDataStore)
