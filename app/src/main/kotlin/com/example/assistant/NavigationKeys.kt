package com.example.assistant

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object Main : NavKey

/** 设置：发票扫描默认参数、IMAP 凭据、OSS 配置、微信 AppID（只读）。 */
@Serializable data object Settings : NavKey

/** 工作记录导出模板编辑器。 */
@Serializable data object ExportTemplates : NavKey
