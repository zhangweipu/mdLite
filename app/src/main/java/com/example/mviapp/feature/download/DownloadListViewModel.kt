package com.example.mviapp.feature.download

import androidx.lifecycle.viewModelScope
import com.example.mviapp.core.download.DownloadRepository
import com.example.mviapp.core.folder.ArticleFolderRepository
import com.example.mviapp.core.folder.FolderActions
import com.example.mviapp.core.mvi.MviViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 下载管理 ViewModel
 *
 * 观察 DownloadRepository 的 Flow，实时更新下载列表；
 * 分类与首页共用 [ArticleFolderRepository]，已完成且有本地路径的下载项可归档。
 */
@HiltViewModel
class DownloadListViewModel @Inject constructor(
    private val repository: DownloadRepository,
    private val folderRepository: ArticleFolderRepository,
) : MviViewModel<DownloadListIntent, DownloadListState, DownloadListEffect>(
    initialState = DownloadListState(isLoading = true)
) {

    private val folderActions = FolderActions(
        repository = folderRepository,
        currentFolders = { currentState.folders },
        onFolders = { folders -> updateState { it.copy(folders = folders) } },
        onMessage = { emitEffect(DownloadListEffect.ShowToast(it)) },
    )

    init {
        // 订阅下载列表变化，实时更新 UI
        viewModelScope.launch {
            repository.downloads.collectLatest { items ->
                updateState { it.copy(items = items, isLoading = false) }
            }
        }
        // 文件夹单独加载，读取失败不应拖垮下载列表
        dispatch(DownloadListIntent.RefreshFolders)
        dispatch(DownloadListIntent.Load)
    }

    override suspend fun handleIntent(intent: DownloadListIntent) {
        when (intent) {
            is DownloadListIntent.Load -> loadList()
            is DownloadListIntent.RefreshFolders -> refreshFolders()
            is DownloadListIntent.Remove -> remove(intent.id)
            is DownloadListIntent.ClearAll -> clearAll()
            is DownloadListIntent.ToggleFoldersView -> toggleFoldersView()
            is DownloadListIntent.OpenFolder -> openFolder(intent.folderId)
            is DownloadListIntent.CreateFolder ->
                folderActions.create(intent.name, intent.source, intent.title)
            is DownloadListIntent.RenameFolder ->
                folderActions.rename(intent.folderId, intent.newName)
            is DownloadListIntent.DeleteFolder -> deleteFolder(intent.folderId)
            is DownloadListIntent.SetArticleFolders ->
                folderActions.setArticleFolders(intent.source, intent.title, intent.folderIds)
            is DownloadListIntent.RemoveArticleFromFolder ->
                folderActions.removeArticle(intent.folderId, intent.source)
        }
    }

    private suspend fun loadList() {
        updateState { it.copy(isLoading = true) }
        val items = repository.getAll()
        updateState { it.copy(items = items, isLoading = false) }
    }

    /** 静默刷新文件夹：失败时保持当前列表，不打扰用户 */
    private suspend fun refreshFolders() {
        runCatching { folderRepository.getFolders() }
            .onSuccess { folders -> updateState { it.copy(folders = folders) } }
    }

    private fun remove(id: String) {
        viewModelScope.launch {
            repository.remove(id)
            emitEffect(DownloadListEffect.ShowToast("已删除"))
        }
    }

    private fun clearAll() {
        viewModelScope.launch {
            repository.clear()
            emitEffect(DownloadListEffect.ShowToast("已清空下载记录"))
        }
    }

    private fun toggleFoldersView() {
        updateState { state ->
            state.copy(
                viewMode = if (state.viewMode == DownloadListViewMode.All) {
                    DownloadListViewMode.Folders
                } else {
                    DownloadListViewMode.All
                },
                selectedFolderId = null,
            )
        }
    }

    private fun openFolder(folderId: Long?) {
        updateState { it.copy(viewMode = DownloadListViewMode.Folders, selectedFolderId = folderId) }
    }

    private suspend fun deleteFolder(folderId: Long) {
        val deleted = folderActions.delete(folderId)
        if (deleted) {
            updateState { state ->
                state.copy(selectedFolderId = state.selectedFolderId?.takeIf { it != folderId })
            }
        }
    }
}
