package com.example.mviapp.core.ui

import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.mviapp.core.ui.theme.LocalEInkMode

/**
 * 全应用统一的加载指示。
 *
 * 电子墨水屏刷新慢，无限旋转的进度圈会在每一帧留下残影、持续触发整屏刷新；
 * 这里改为静态文字，普通模式仍保留 Material3 进度圈。
 * 调用点通常位于 `Box(contentAlignment = Center)` 内，居中由外层负责。
 */
@Composable
fun AppLoadingIndicator(modifier: Modifier = Modifier) {
    if (LocalEInkMode.current) {
        Text(
            text = "正在加载…",
            modifier = modifier,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        CircularProgressIndicator(modifier = modifier)
    }
}
