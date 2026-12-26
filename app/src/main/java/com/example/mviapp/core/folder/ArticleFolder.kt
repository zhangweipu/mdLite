package com.example.mviapp.core.folder

import kotlinx.serialization.Serializable

/**
 * 分类文件夹中的一篇文章。
 *
 * @param source  文档来源，与 ReadingRecord.source / MdFile.filePath 一致
 *                （assets 相对路径如 `md/README.md`，或 content:// / file:// URI）
 * @param title   加入分类时的显示标题，便于文件夹内直接展示与打开
 * @param addedAt 加入时间（毫秒时间戳）
 */
@Serializable
data class FolderItem(
    val source: String,
    val title: String,
    val addedAt: Long = 0L,
)

/**
 * 用户手动创建的文章分类文件夹。
 *
 * 文章条目内嵌在文件夹里，因此「删除文件夹」「重命名文件夹」「加入/移出文章」
 * 都能在同一次 [com.example.mviapp.core.storage.JsonListStore.mutate] 中原子完成，
 * 不会出现文件夹与成员表不一致的情况。同一篇文章允许放入多个文件夹。
 */
@Serializable
data class ArticleFolder(
    val id: Long,
    val name: String,
    val createdAt: Long = 0L,
    val items: List<FolderItem> = emptyList(),
) {
    fun contains(source: String): Boolean = items.any { it.source == source }
}
