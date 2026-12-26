package com.example.mviapp.feature.browser

import com.example.mviapp.core.download.BatchDownloadProgress
import com.example.mviapp.core.download.ExtensionCount
import com.example.mviapp.core.download.WebFileCandidate
import com.example.mviapp.core.folder.ArticleFolder
import com.example.mviapp.core.mvi.MviState

/** 一键下载网页文件的配置状态 */
data class BatchDownloadState(
    val candidates: List<WebFileCandidate> = emptyList(),
    val selectedExtensions: Set<String> = emptySet(),
    val extensionCounts: List<ExtensionCount> = emptyList(),
    val folders: List<ArticleFolder> = emptyList(),
    val selectedFolderId: Long? = null,
    val available: List<WebFileCandidate> = emptyList(),
    val skippedByExtension: Int = 0,
    val skippedByDuplicate: Int = 0,
)

/** 网页浏览器 UI 状态 */
data class BrowserState(
    val currentUrl: String = "",
    val title: String = "",
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val addressInput: String = "",
    val errorMessage: String? = null,
    val isBookmarked: Boolean = false,
    val lastVisitedUrl: String? = null,
    val batchState: BatchDownloadState? = null,
    val batchProgress: BatchDownloadProgress = BatchDownloadProgress(),
) : MviState
