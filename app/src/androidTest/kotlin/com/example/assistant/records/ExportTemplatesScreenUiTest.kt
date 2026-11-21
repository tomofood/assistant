package com.example.assistant.records

import android.util.Log
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.assistant.ui.records.ExportTemplatesScreen
import com.example.assistant.ui.records.ExportTemplatesViewModel
import com.example.assistant.ui.theme.Theme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 模板编辑器 Compose 冒烟：列表 → 新建 → 打开新增列弹窗。
 *
 * adb shell am instrument -w \
 *   -e class com.example.assistant.records.ExportTemplatesScreenUiTest \
 *   -e assistant.templates.ui true \
 *   com.example.assistant.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class ExportTemplatesScreenUiTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun listAndColumnDialog() {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue(
      "需要 -e assistant.templates.ui true",
      args.getString("assistant.templates.ui") == "true",
    )

    val viewModel = ExportTemplatesViewModel(MemoryExportTemplateStore())
    compose.setContent { Theme { ExportTemplatesScreen(viewModel = viewModel, onBack = {}) } }
    compose.waitUntil(timeoutMillis = 10_000) { !viewModel.state.value.loading }
    compose.waitForIdle()

    compose.onNodeWithText("工作记录").assertIsDisplayed()
    compose.onNodeWithText("7 列").assertIsDisplayed()
    Log.i(TAG, "template list rendered count=${viewModel.state.value.templates.size}")

    compose.onNodeWithText("新建").performClick()
    compose.waitUntil(timeoutMillis = 10_000) { viewModel.state.value.draft != null }
    compose.waitForIdle()
    compose.onNodeWithText("模板名（即导出文件名，不含 .xlsx）").assertExists()
    compose.onNodeWithText("新增列").assertIsDisplayed()
    Log.i(TAG, "new template editor rendered")

    compose.onNodeWithText("新增列").performClick()
    compose.waitForIdle()
    compose.onNodeWithText("列标题").assertExists()
    compose.onNodeWithText("引用字段").assertExists()
    Log.i(TAG, "column dialog opened")
  }

  private companion object {
    const val TAG = "ExportTemplatesScreenUiTest"
  }
}
