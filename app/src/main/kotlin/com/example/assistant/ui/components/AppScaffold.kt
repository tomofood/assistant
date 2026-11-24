package com.example.assistant.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow

/**
 * 统一页面骨架：CenterAlignedTopAppBar + surface 背景 + 可选 snackbar。
 *
 * 六个页面（发票 / 报销 / 记录 / 模板 / 设置 / 主框架）共用，标题单行省略，避免被 action 挤换行。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScaffold(
  title: String?,
  modifier: Modifier = Modifier,
  leadingTitle: Boolean = false,
  onBack: (() -> Unit)? = null,
  backLabel: String = "返回",
  actions: @Composable RowScope.() -> Unit = {},
  bottomBar: @Composable () -> Unit = {},
  snackbarHostState: SnackbarHostState? = null,
  contentWindowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
  content: @Composable (PaddingValues) -> Unit,
) {
  Scaffold(
    modifier = modifier,
    containerColor = MaterialTheme.colorScheme.surface,
    contentWindowInsets = contentWindowInsets,
    topBar = {
      if (title != null) {
        val colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
          )
        val titleContent: @Composable () -> Unit = {
          Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val navigationIcon: @Composable () -> Unit = {
          if (onBack != null) {
            IconButton(onClick = onBack) {
              Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = backLabel,
              )
            }
          }
        }
        // 标题左对齐用于「标题 + 多个操作按钮」的页面（工作记录 / 报销统计），
        // 居中标题会被三个按钮挤成省略号。
        if (leadingTitle) {
          TopAppBar(
            title = titleContent,
            navigationIcon = navigationIcon,
            actions = actions,
            colors = colors,
          )
        } else {
          CenterAlignedTopAppBar(
            title = titleContent,
            navigationIcon = navigationIcon,
            actions = actions,
            colors = colors,
          )
        }
      }
    },
    bottomBar = bottomBar,
    snackbarHost = { snackbarHostState?.let { SnackbarHost(it) } },
    content = content,
  )
}
