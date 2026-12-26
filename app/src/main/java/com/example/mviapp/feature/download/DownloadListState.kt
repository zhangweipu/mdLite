package com.example.mviapp.feature.download

import com.example.mviapp.core.download.DownloadItem
import com.example.mviapp.core.folder.ArticleFolder
import com.example.mviapp.core.mvi.MviState

/** 下载管理 UI 状态 */
data class DownloadListState(
    val items: List<DownloadItem> = emptyList(),
    val folders: List<ArticleFolder> = emptyList(),
    val viewMode: DownloadListViewMode = DownloadListViewMode.All,
    /** 分类视图中当前展开的文件夹；null 表示显示文件夹列表 */
    val selectedFolderId: Long? = null,
    val isLoading: Boolean = false,
) : MviState {
    val isEmpty: Boolean get() = items.isEmpty()
}

/** 下载管理展示模式：全部下载记录 / 我的分类 */
enum class DownloadListViewMode { All, Folders }
