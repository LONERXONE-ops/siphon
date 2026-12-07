package com.lonerxone.siphon.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lonerxone.siphon.data.db.entity.DownloadItem
import com.lonerxone.siphon.data.repository.DownloadRepository
import com.lonerxone.siphon.ui.components.isGifMedia
import com.lonerxone.siphon.ui.components.mediaKindOf
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class LibraryFilter {
    ALL,
    VIDEO,
    GIFS,
    AUDIO,
    IMAGES,
    FILES
}

enum class LibrarySort {
    DATE_DESC,
    SIZE_DESC,
    NAME_ASC
}

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val repository: DownloadRepository
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    private val _selectedFilter = MutableStateFlow(LibraryFilter.ALL)
    val selectedFilter: StateFlow<LibraryFilter> = _selectedFilter

    private val _selectedSort = MutableStateFlow(LibrarySort.DATE_DESC)
    val selectedSort: StateFlow<LibrarySort> = _selectedSort

    val completedDownloads: StateFlow<List<DownloadItem>> = combine(
        repository.allCompleted,
        _searchQuery,
        _selectedFilter,
        _selectedSort
    ) { items, query, filter, sort ->
        val tokens = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        items
            .filter { item ->
                if (tokens.isEmpty()) true
                else {
                    val haystack = "${item.title} ${item.site} ${item.formatLabel.orEmpty()} ${item.url}"
                    tokens.all { token -> haystack.contains(token, ignoreCase = true) }
                }
            }
            .filter { item ->
                val kind = mediaKindOf(item.formatLabel, item.title)
                val gif = isGifMedia(item.formatLabel, item.title)
                when (filter) {
                    LibraryFilter.ALL -> true
                    LibraryFilter.VIDEO -> kind == "VIDEO"
                    LibraryFilter.GIFS -> gif
                    LibraryFilter.AUDIO -> kind == "AUDIO"
                    LibraryFilter.IMAGES -> kind == "IMAGE" && !gif
                    LibraryFilter.FILES -> kind == "FILE"
                }
            }
            .sortedWith { a, b ->
                when (sort) {
                    LibrarySort.DATE_DESC -> (b.completedAt ?: 0L).compareTo(a.completedAt ?: 0L)
                    LibrarySort.SIZE_DESC -> maxOf(b.totalBytes, b.bytesDownloaded).compareTo(maxOf(a.totalBytes, a.bytesDownloaded))
                    LibrarySort.NAME_ASC -> a.title.compareTo(b.title, ignoreCase = true)
                }
            }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        syncLibraryWithStorage()
    }

    fun syncLibraryWithStorage(force: Boolean = false) {
        viewModelScope.launch {
            repository.pruneMissingCompletedFiles(force = force)
        }
    }

    fun verifyOrPrune(id: String, onPresent: () -> Unit, onMissing: () -> Unit) {
        viewModelScope.launch {
            if (repository.verifyFileExistsOrPrune(id)) {
                onPresent()
            } else {
                onMissing()
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun setFilter(filter: LibraryFilter) {
        _selectedFilter.value = filter
    }

    fun setSort(sort: LibrarySort) {
        _selectedSort.value = sort
    }

    /** [deleteFile] true also removes the real file (gallery, phone storage or SD card). */
    fun deleteItem(id: String, deleteFile: Boolean = true) {
        viewModelScope.launch {
            repository.deleteDownload(id, deleteFile = deleteFile)
        }
    }

    fun renameItem(id: String, newTitle: String) {
        viewModelScope.launch {
            repository.renameDownload(id, newTitle)
        }
    }
}