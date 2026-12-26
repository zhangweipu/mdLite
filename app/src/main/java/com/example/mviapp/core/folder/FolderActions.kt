package com.example.mviapp.core.folder

/**
 * 首页与下载管理共用的分类操作处理器。
 *
 * 两个页面共享同一套文件夹数据，因此新建/重命名/删除/归档的校验与提示
 * 集中在同一个地方，避免交互或文案出现分叉。
 *
 * @param currentFolders 读取当前页面已展示的文件夹列表（用于重名校验）
 * @param onFolders      文件夹列表变更后回调，由页面写入自身 State
 * @param onMessage      面向用户的提示文案（页面转成 Toast/Effect）
 */
class FolderActions(
    private val repository: ArticleFolderRepository,
    private val currentFolders: () -> List<ArticleFolder>,
    private val onFolders: (List<ArticleFolder>) -> Unit,
    private val onMessage: (String) -> Unit,
) {

    suspend fun create(name: String, source: String? = null, title: String? = null) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            onMessage("文件夹名称不能为空")
            return
        }
        if (currentFolders().any { it.name == trimmed }) {
            onMessage("已存在同名文件夹")
            return
        }
        runCatching {
            val created = repository.createFolder(trimmed)
                ?: error("已存在同名文件夹")
            if (source != null) {
                repository.setArticleFolders(source, title.orEmpty(), setOf(created.id))
            }
            repository.getFolders()
        }
            .onSuccess { folders ->
                onFolders(folders)
                onMessage(if (source != null) "已创建并加入分类" else "已创建文件夹")
            }
            .onFailure { error ->
                onMessage(error.message ?: "创建文件夹失败")
            }
    }

    suspend fun rename(folderId: Long, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) {
            onMessage("文件夹名称不能为空")
            return
        }
        if (currentFolders().any { it.id != folderId && it.name == trimmed }) {
            onMessage("已存在同名文件夹")
            return
        }
        runCatching {
            if (!repository.renameFolder(folderId, trimmed)) error("文件夹不存在")
            repository.getFolders()
        }
            .onSuccess { folders ->
                onFolders(folders)
                onMessage("重命名成功")
            }
            .onFailure { error ->
                onMessage(error.message ?: "重命名失败")
            }
    }

    /** @return 是否删除成功；调用方可据此清理当前选中的文件夹 */
    suspend fun delete(folderId: Long): Boolean {
        return runCatching {
            val folders = run {
                repository.deleteFolder(folderId)
                repository.getFolders()
            }
            onFolders(folders)
            onMessage("已删除文件夹")
            true
        }.getOrElse { error ->
            onMessage(error.message ?: "删除文件夹失败")
            false
        }
    }

    suspend fun setArticleFolders(source: String, title: String, folderIds: Set<Long>) {
        runCatching {
            repository.setArticleFolders(source, title, folderIds)
            repository.getFolders()
        }
            .onSuccess { folders ->
                onFolders(folders)
                onMessage("分类已保存")
            }
            .onFailure { error ->
                onMessage(error.message ?: "保存分类失败")
            }
    }

    suspend fun removeArticle(folderId: Long, source: String) {
        runCatching {
            repository.removeArticle(folderId, source)
            repository.getFolders()
        }
            .onSuccess { folders ->
                onFolders(folders)
                onMessage("已移出文件夹")
            }
            .onFailure { error ->
                onMessage(error.message ?: "移出失败")
            }
    }
}
