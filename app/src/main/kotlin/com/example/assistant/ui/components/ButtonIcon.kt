package com.example.assistant.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.assistant.ui.theme.Dimens

/** 按钮内前置图标：默认 18dp，颜色继承 LocalContentColor。 */
@Composable
fun ButtonIcon(icon: ImageVector, size: Dp = 18.dp, tint: Color? = null) {
  Icon(
    icon,
    contentDescription = null,
    modifier = Modifier.size(size),
    tint = tint ?: LocalContentColor.current,
  )
  Spacer(Modifier.width(4.dp))
}
