package com.example.mviapp.feature.reader

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import com.example.mviapp.core.ui.AppLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mviapp.core.common.isTxtFile
import com.example.mviapp.core.marks.Bookmark
import com.example.mviapp.core.marks.ParagraphHighlight
import com.example.mviapp.core.md.MarkdownContent
import com.example.mviapp.core.md.MarkdownLink
import com.example.mviapp.core.md.MarkdownLinkResolver
import com.example.mviapp.core.md.MarkdownParser
import com.example.mviapp.core.ui.AppTopBar
import com.example.mviapp.core.ui.config.LocalAppDimens
import com.example.mviapp.core.ui.rememberAppBarScrollController
import com.example.mviapp.core.ui.theme.LocalEInkMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Markdown 解析结果：区分加载中、失败与空内容，避免解析期间闪出“空文档” */
private data class ParseUiState(
    val blocks: List<MarkdownParser.MdBlock> = emptyList(),
    val loading: Boolean = false,
    val error: Boolean = false,
)

/**
 * Markdown 阅读页
 *
 * 根据导航参数 [filePath] 读取文档，成功后将原文交给 [MarkdownContent] 渲染。
 * 行内链接由 [MarkdownLinkResolver] 归一化：锚点在本页内滚动，其余目标交给
 * [onOpenLink]（网页 / 其他文档 / 系统应用）处理。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MdReaderScreen(
    filePath: String,
    fileTitle: String,
    onOpenDrawer: () -> Unit,
    onOpenLink: (MarkdownLink) -> Unit = {},
    viewModel: MdReaderViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val topBarController = rememberAppBarScrollController()
    val dimens = LocalAppDimens.current
    val eInkMode = LocalEInkMode.current
    // 内容与滚动状态提升到页面级：顶栏的“添加书签”需要读取当前滚动位置
    val content = (state as? MdReaderState.Success)?.content
    // 解析放到 Default 线程池并做异常兜底：畸形文档不应让组合线程抛异常导致闪退
    val parseState by produceState(
        initialValue = ParseUiState(loading = content != null),
        key1 = content,
        key2 = filePath,
    ) {
        val source = content
        if (source == null) {
            value = ParseUiState()
        } else {
            value = ParseUiState(loading = true)
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val markdown = if (filePath.isTxtFile()) {
                        source.lines().joinToString("\n\n") { line -> line.trimEnd() }
                    } else {
                        source
                    }
                    MarkdownParser.parse(markdown)
                }
            }
            value = result.fold(
                onSuccess = { ParseUiState(blocks = it) },
                onFailure = { ParseUiState(error = true) },
            )
        }
    }
    val blocks = parseState.blocks
    // 旋转 / 多窗口时保留当前滚动位置，而不是回到打开文档时的磁盘位置
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    var showMarks by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // 行内链接：只有锚点在本页定位，其余目标（含不支持链接的提示）交给统一分发器
    fun handleLink(rawUrl: String) {
        val link = MarkdownLinkResolver.resolve(rawUrl, filePath)
        if (link is MarkdownLink.Anchor) {
            val index = MarkdownParser.anchorBlockIndex(blocks, link.slug)
            if (index >= 0) {
                // 瞬时滚动而非动画：墨水屏上的滚动动画会留下明显残影
                scope.launch { listState.scrollToItem(index) }
            } else {
                Toast.makeText(context, "未找到对应章节", Toast.LENGTH_SHORT).show()
            }
        } else {
            onOpenLink(link)
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(topBarController.nestedScrollConnection),
        topBar = {
            AppTopBar(
                title = fileTitle,
                onOpenDrawer = onOpenDrawer,
                controller = topBarController,
                actions = {
                    val success = state as? MdReaderState.Success
                    if (success != null) {
                        IconButton(
                            onClick = {
                                val index = listState.firstVisibleItemIndex
                                val preview = blocks.getOrNull(index)
                                    ?.let(MarkdownParser::blockPreview)
                                    .orEmpty()
                                viewModel.dispatch(MdReaderIntent.AddBookmark(index, preview))
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Filled.BookmarkAdd,
                                contentDescription = "添加书签",
                            )
                        }
                        IconButton(onClick = { showMarks = true }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.List,
                                contentDescription = "标记列表",
                            )
                        }
                        IconButton(onClick = { viewModel.dispatch(MdReaderIntent.TogglePin) }) {
                            Icon(
                                imageVector = if (success.pinned) {
                                    Icons.Filled.PushPin
                                } else {
                                    Icons.Outlined.PushPin
                                },
                                contentDescription = if (success.pinned) "取消置顶" else "置顶",
                                tint = if (success.pinned) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (val s = state) {
                is MdReaderState.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (eInkMode) {
                        // 无限旋转的进度动画在刷新慢的水墨屏上会持续留残影
                        Text(
                            text = "正在加载…",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        AppLoadingIndicator()
                    }
                }

                is MdReaderState.Success -> {
                    // 页面离开时直接写盘：此刻 viewModelScope 已在取消中，不能再走 Intent 队列
                    DisposableEffect(viewModel, listState) {
                        onDispose {
                            viewModel.savePositionNow(
                                listState.firstVisibleItemIndex,
                                listState.firstVisibleItemScrollOffset,
                            )
                        }
                    }
                    when {
                        parseState.error -> Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "文档解析失败，请检查文件内容",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        parseState.loading -> Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (eInkMode) {
                                Text("正在解析…", style = MaterialTheme.typography.bodyMedium)
                            } else {
                                AppLoadingIndicator()
                            }
                        }

                        blocks.isEmpty() -> Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("文档内容为空", style = MaterialTheme.typography.bodyMedium)
                        }

                        else -> MarkdownContent(
                            blocks = blocks,
                            modifier = Modifier
                                .fillMaxHeight()
                                .widthIn(max = dimens.maxContentWidth)
                                .align(Alignment.TopCenter),
                            contentPadding = PaddingValues(
                                start = dimens.screenPadding,
                                top = dimens.screenPadding,
                                // 进度条已移除，恢复左右对称边距，正文不再贴着屏幕边缘
                                end = dimens.screenPadding,
                                bottom = dimens.screenPadding,
                            ),
                            listState = listState,
                            restoreIndex = s.scrollIndex,
                            restoreOffset = s.scrollOffset,
                            highlights = s.highlights.map { it.blockIndex }.toSet(),
                            onToggleHighlight = { index, preview ->
                                viewModel.dispatch(MdReaderIntent.ToggleHighlight(index, preview))
                            },
                            onLinkClick = { handleLink(it) },
                        )
                    }
                }

                is MdReaderState.Error -> ErrorView(
                    message = s.message,
                    onRetry = { viewModel.dispatch(MdReaderIntent.Retry) },
                )
            }
        }
    }

    val successState = state as? MdReaderState.Success
    if (showMarks && successState != null) {
        MarksDialog(
            highlights = successState.highlights,
            bookmarks = successState.bookmarks,
            onJumpTo = { index ->
                showMarks = false
                scope.launch { listState.scrollToItem(index) }
            },
            onRemoveHighlight = { index ->
                viewModel.dispatch(MdReaderIntent.ToggleHighlight(index, ""))
            },
            onRemoveBookmark = { index ->
                viewModel.dispatch(MdReaderIntent.RemoveBookmark(index))
            },
            onDismiss = { showMarks = false },
        )
    }
}

/** 标记/书签列表对话框：点击跳转，可删除 */
@Composable
private fun MarksDialog(
    highlights: List<ParagraphHighlight>,
    bookmarks: List<Bookmark>,
    onJumpTo: (Int) -> Unit,
    onRemoveHighlight: (Int) -> Unit,
    onRemoveBookmark: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("标记列表") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (highlights.isEmpty() && bookmarks.isEmpty()) {
                    Text(
                        text = "暂无标记。长按段落可添加高亮标记，点右上角书签按钮可添加书签。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (highlights.isNotEmpty()) {
                    Text(
                        text = "段落标记",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    highlights.forEach { highlight ->
                        MarkRow(
                            label = highlight.preview.ifBlank { "段落 ${highlight.blockIndex}" },
                            onJump = { onJumpTo(highlight.blockIndex) },
                            onRemove = { onRemoveHighlight(highlight.blockIndex) },
                        )
                    }
                }
                if (bookmarks.isNotEmpty()) {
                    Text(
                        text = "书签",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    bookmarks.forEach { bookmark ->
                        MarkRow(
                            label = bookmark.preview.ifBlank { "位置 ${bookmark.blockIndex}" },
                            onJump = { onJumpTo(bookmark.blockIndex) },
                            onRemove = { onRemoveBookmark(bookmark.blockIndex) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        },
    )
}

/** 标记列表中的一行：预览 + 跳转 + 删除 */
@Composable
private fun MarkRow(
    label: String,
    onJump: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onJump) {
            Text("跳转")
        }
        IconButton(onClick = onRemove) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "删除",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ErrorView(
    message: String,
    onRetry: () -> Unit,
) {
    val dimens = LocalAppDimens.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(dimens.screenPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
        )
        Spacer(modifier = Modifier.height(dimens.itemSpacing))
        Button(onClick = onRetry) {
            Text("重试")
        }
    }
}
