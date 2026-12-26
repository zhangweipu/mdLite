package com.example.mviapp.core.download

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.mviapp.core.folder.ArticleFolderRepository
import com.example.mviapp.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** 批量下载进度 */
data class BatchDownloadProgress(
    val total: Int = 0,
    val completed: Int = 0,
    val failed: Int = 0,
    val currentName: String = "",
    val running: Boolean = false,
) {
    val finished: Int get() = completed + failed
}

/** 批量下载入口契约，便于 ViewModel 在 JVM 单测中替换 */
interface BatchDownloadLauncher {
    val progress: StateFlow<BatchDownloadProgress>

    fun startBatch(
        candidates: List<WebFileCandidate>,
        targetDirUri: Uri?,
        folderId: Long?,
        referer: String?,
    ): Boolean
}

/**
 * 一键批量下载网页文件并自动归档到所选分类文件夹。
 *
 * 关键点：
 * - 整个批次运行在 [ApplicationScope]，离开浏览器页或旋转屏幕不会中断；
 * - 用户只需要选一次保存目录，之后用 [DocumentsContract.createDocument] 在该目录下
 *   逐个创建目标文件，无需为每个文件弹一次 SAF 选择器；
 * - 顺序下载而非全量并发，避免几十个连接同时打满弱网/服务器；
 * - 每个文件成功后把 `localPath` 归档到所选分类文件夹，与首页/下载管理的分类共用一套数据。
 */
@Singleton
class DownloadBatchUseCase @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadRepository: DownloadRepository,
    private val folderRepository: ArticleFolderRepository,
    @ApplicationScope private val appScope: CoroutineScope,
) : BatchDownloadLauncher {

    private val _progress = MutableStateFlow(BatchDownloadProgress())
    override val progress: StateFlow<BatchDownloadProgress> = _progress.asStateFlow()

    private val running = AtomicBoolean(false)

    /** 已有批次在跑时返回 false，避免用户重复点击叠加任务 */
    override fun startBatch(
        candidates: List<WebFileCandidate>,
        targetDirUri: Uri?,
        folderId: Long?,
        referer: String?,
    ): Boolean {
        if (candidates.isEmpty() || !running.compareAndSet(false, true)) return false
        _progress.value = BatchDownloadProgress(total = candidates.size, running = true)

        appScope.launch {
            var completed = 0
            var failed = 0
            try {
                for (candidate in candidates) {
                    _progress.value = _progress.value.copy(currentName = candidate.name)
                    val ok = runCatching {
                        // OpenDocumentTree 返回的是 tree Uri，createDocument 需要 document Uri
                        val parentUri = targetDirUri?.let { uri ->
                            runCatching {
                                val treeId = DocumentsContract.getTreeDocumentId(uri)
                                DocumentsContract.buildDocumentUriUsingTree(uri, treeId)
                            }.getOrDefault(uri)
                        } ?: error("未选择保存目录")
                        val destinationUri = DocumentsContract.createDocument(
                            context.contentResolver,
                            parentUri,
                            "application/octet-stream",
                            candidate.name,
                        ) ?: error("无法在目标文件夹创建文件：${candidate.name}")

                        val item = downloadRepository.startDownload(
                            url = candidate.url,
                            fileName = candidate.name,
                            destinationUri = destinationUri,
                            referer = referer,
                        )
                        val finished = awaitFinished(item.id)
                        if (finished?.status != DownloadStatus.Completed) {
                            throw IllegalStateException(finished?.errorMessage ?: "下载失败")
                        }
                        if (folderId != null && finished.localPath.isNotBlank()) {
                            // 归档失败不应影响已经下载成功的文件
                            runCatching {
                                folderRepository.setArticleFolders(
                                    finished.localPath,
                                    finished.fileName,
                                    setOf(folderId),
                                )
                            }
                        }
                    }.isSuccess

                    if (ok) completed++ else failed++
                    _progress.value = _progress.value.copy(completed = completed, failed = failed)
                }
            } finally {
                _progress.value = _progress.value.copy(
                    currentName = "",
                    completed = completed,
                    failed = failed,
                    running = false,
                )
                running.set(false)
            }
        }
        return true
    }

    private suspend fun awaitFinished(id: String): DownloadItem? = downloadRepository.downloads
        .first { list ->
            list.firstOrNull { it.id == id }?.status?.let { status ->
                status == DownloadStatus.Completed || status == DownloadStatus.Failed
            } == true
        }
        .firstOrNull { it.id == id }
}
