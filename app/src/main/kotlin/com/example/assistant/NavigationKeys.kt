package com.example.assistant

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object Main : NavKey

/** 发票打包向导：扫描 → 逐张补全 → 列表 → ZIP。 */
@Serializable data object InvoiceReview : NavKey
