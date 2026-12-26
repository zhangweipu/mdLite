package com.example.mviapp.feature.download

import com.example.mviapp.core.mvi.MviIntent

/** 下载管理 Intent */
sealed interface DownloadListIntent : MviIntent {

    /** 加载下载列表 */
    data object Load : DownloadListIntent

    /** 刷新分类文件夹（与首页共享，切回本页时同步最新文件夹） */
    data object RefreshFolders : DownloadListIntent

    /** 删除一条记录 */
    data class Remove(val id: String) : DownloadListIntent

    /** 清空所有记录 */
    data object ClearAll : DownloadListIntent

    /** 切换下载列表 / 我的分类 */
    data object ToggleFoldersView : DownloadListIntent

    /** 打开指定文件夹（null 表示返回文件夹列表） */
    data class OpenFolder(val folderId: Long?) : DownloadListIntent

    /** 新建文件夹；source/title 非空时同时归档该下载项 */
    data class CreateFolder(
        val name: String,
        val source: String? = null,
        val title: String? = null,
    ) : DownloadListIntent

    /** 重命名文件夹 */
    data class RenameFolder(val folderId: Long, val newName: String) : DownloadListIntent

    /** 删除文件夹（不删除本地文件） */
    data class DeleteFolder(val folderId: Long) : DownloadListIntent

    /** 按勾选结果同步某下载项所在的文件夹集合 */
    data class SetArticleFolders(
        val source: String,
        val title: String,
        val folderIds: Set<Long>,
    ) : DownloadListIntent

    /** 将下载项从指定文件夹移出 */
    data class RemoveArticleFromFolder(val folderId: Long, val source: String) : DownloadListIntent
}
