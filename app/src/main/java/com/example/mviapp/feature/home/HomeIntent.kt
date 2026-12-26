package com.example.mviapp.feature.home

import com.example.mviapp.core.mvi.MviIntent

/**
 * 首页 Intent —— 用户意图
 *
 * sealed interface 确保编译器在 when 分支中做穷尽性检查，
 * 新增意图时所有 when 分支会提示补全。
 */
sealed interface HomeIntent : MviIntent {

    /** 进入页面时加载数据 */
    data object LoadItems : HomeIntent

    /** 下拉刷新 */
    data object Refresh : HomeIntent

    /** 页面回到前台时静默刷新（不显示 Loading / Toast） */
    data object RefreshSilent : HomeIntent

    /** 点击某条目 */
    data class ClickFile(val filePath: String, val title: String) : HomeIntent

    /** 删除一条阅读记录 */
    data class DeleteRecent(val source: String) : HomeIntent

    /** 置顶/取消置顶一条阅读记录 */
    data class TogglePin(val source: String) : HomeIntent

    /** 重命名显示名称（只改历史记录里的标题，不修改磁盘文件） */
    data class RenameTitle(
        val source: String,
        val currentTitle: String,
        val newName: String,
    ) : HomeIntent

    /** 清空全部阅读记录 */
    data object ClearRecent : HomeIntent

    /** 切换「全部文档 / 我的分类」视图 */
    data object ToggleFoldersView : HomeIntent

    /** 在分类视图中展开某个文件夹；null 表示返回文件夹列表 */
    data class OpenFolder(val folderId: Long?) : HomeIntent

    /** 新建分类文件夹；带 source/title 时创建后立刻把文章加入该文件夹 */
    data class CreateFolder(
        val name: String,
        val source: String? = null,
        val title: String? = null,
    ) : HomeIntent

    /** 重命名分类文件夹 */
    data class RenameFolder(val folderId: Long, val newName: String) : HomeIntent

    /** 删除分类文件夹（不删除文章本身） */
    data class DeleteFolder(val folderId: Long) : HomeIntent

    /** 按勾选结果同步某篇文章所在的文件夹集合 */
    data class SetArticleFolders(
        val source: String,
        val title: String,
        val folderIds: Set<Long>,
    ) : HomeIntent

    /** 把文章从某个文件夹移出 */
    data class RemoveArticleFromFolder(val folderId: Long, val source: String) : HomeIntent

    /** 点击重试按钮（加载失败后） */
    data object Retry : HomeIntent
}
