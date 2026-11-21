package com.example.assistant

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object Main : NavKey

/** 发票打包向导：扫描 → 逐张补全 → 列表 → ZIP。 */
@Serializable data object InvoiceReview : NavKey

/** 设置：IMAP 凭据、OSS 配置、微信 AppID（只读）。 */
@Serializable data object Settings : NavKey

/** 工作记录导出模板编辑器。 */
@Serializable data object ExportTemplates : NavKey
