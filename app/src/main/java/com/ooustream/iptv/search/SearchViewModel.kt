package com.ooustream.iptv.search

import androidx.lifecycle.viewModelScope
import com.ooustream.iptv.common.BaseViewModel
import com.ooustream.iptv.data.local.dao.SearchHistoryDao
import com.ooustream.iptv.data.local.entity.SearchHistoryEntity
import com.ooustream.iptv.data.local.entity.SearchIndexEntity
import com.ooustream.iptv.data.repository.CatalogCache
import com.ooustream.iptv.data.repository.ContentRepository
import com.ooustream.iptv.data.repository.SearchIndexRepository
import com.ooustream.iptv.data.repository.FavoriteRepository
import com.ooustream.iptv.data.repository.SearchResults
import com.ooustream.iptv.parental.ContentFilterManager
import com.ooustream.iptv.data.local.entity.FavoriteEntity
import com.ooustream.iptv.common.PosterItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ooustream.iptv.data.model.VodStream
import javax.inject.Inject

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val contentRepository: ContentRepository,
    private val catalogCache: CatalogCache,
    private val searchHistoryDao: SearchHistoryDao,
    private val searchIndexRepository: SearchIndexRepository,
    private val favoriteRepository: FavoriteRepository,
    private val contentFilterManager: ContentFilterManager
) : BaseViewModel() {

    private val _searchResults = MutableStateFlow<SearchResults?>(null)
    val searchResults: StateFlow<SearchResults?> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _activeFilter = MutableStateFlow("All")
    val activeFilter: StateFlow<String> = _activeFilter.asStateFlow()

    private val _trendingContent = MutableStateFlow<List<VodStream>>(emptyList())
    val trendingContent: StateFlow<List<VodStream>> = _trendingContent.asStateFlow()

    val recentSearches: StateFlow<List<SearchHistoryEntity>> = searchHistoryDao.getRecent()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private var searchJob: Job? = null

    init {
        // Trending first: it loads the shared movie list, which the index rebuild then reuses
        // instead of downloading its own copy alongside it.
        loadTrending()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) { searchIndexRepository.rebuildIndex() }
            } catch (_: Exception) { }
        }
    }

    fun setActiveFilter(filter: String) {
        _activeFilter.value = filter
    }

    private fun loadTrending() {
        viewModelScope.launch {
            try {
                val vod = catalogCache.vod()
                _trendingContent.value = withContext(Dispatchers.Default) {
                    contentFilterManager.filterContent("vod", vod) { it.categoryId }
                        .sortedByDescending { it.added?.toLongOrNull() ?: 0L }
                        .take(15)
                }
            } catch (_: Exception) { }
        }
    }

    fun search(query: String) {
        searchJob?.cancel()

        if (query.isBlank()) {
            _searchResults.value = null
            _isSearching.value = false
            return
        }

        searchJob = viewModelScope.launch {
            delay(300L)
            _isSearching.value = true
            try {
                // The shared catalogue (downloaded once, held 10 min) — not a fresh download per query.
                val results = coroutineScope {
                    val live = async { catalogCache.live() }
                    val vod = async { catalogCache.vod() }
                    val series = async { catalogCache.series() }
                    contentRepository.search(query, live.await(), vod.await(), series.await())
                }
                _searchResults.value = filterSearchResults(results)
                searchHistoryDao.insert(SearchHistoryEntity(query = query.trim()))
            } catch (_: Exception) {
                // Offline fallback: use FTS local search (no images, but functional)
                try {
                    if (searchIndexRepository.isIndexBuilt()) {
                        // The index stores each title's category NAME, not its id. Blocked
                        // categories are dropped by name, and a row with no category is hidden
                        // while filtering is on: this path used to skip the parental filter.
                        val ftsResults = searchIndexRepository.search(query)
                            .groupBy { it.type }
                            .flatMap { (type, rows) ->
                                contentFilterManager.filterByCategoryName(type, rows) { it.categoryName }
                            }
                        if (ftsResults.isNotEmpty()) {
                            _searchResults.value = mapFtsToSearchResults(ftsResults)
                            searchHistoryDao.insert(SearchHistoryEntity(query = query.trim()))
                        }
                    }
                } catch (e: Exception) {
                    _error.emit(e.message ?: "Search failed")
                }
            } finally {
                _isSearching.value = false
            }
        }
    }

    /**
     * Map FTS SearchIndexEntity results back into the SearchResults format.
     * Used as offline fallback — images may be null.
     */
    private fun mapFtsToSearchResults(entries: List<SearchIndexEntity>): SearchResults {
        val live = entries.filter { it.type == "live" }.map { entry ->
            com.ooustream.iptv.data.model.LiveStream(
                num = null,
                name = entry.name,
                streamType = "live",
                streamId = entry.streamId,
                streamIcon = null,
                epgChannelId = entry.extra,
                added = null,
                categoryId = null,
                customSid = null,
                tvArchive = null,
                directSource = null,
                tvArchiveDuration = null
            )
        }

        val vod = entries.filter { it.type == "vod" }.map { entry ->
            com.ooustream.iptv.data.model.VodStream(
                num = null,
                name = entry.name,
                streamType = "movie",
                streamId = entry.streamId,
                streamIcon = null,
                rating = entry.rating,
                rating5based = null,
                added = null,
                categoryId = null,
                containerExtension = entry.extra,
                customSid = null,
                directSource = null
            )
        }

        val series = entries.filter { it.type == "series" }.map { entry ->
            com.ooustream.iptv.data.model.Series(
                num = null,
                name = entry.name,
                seriesId = entry.streamId,
                cover = null,
                plot = null,
                cast = null,
                director = null,
                genre = entry.extra,
                releaseDate = null,
                lastModified = null,
                rating = entry.rating,
                rating5based = null,
                backdropPath = null,
                youtubeTrailer = null,
                episodeRunTime = null,
                categoryId = null
            )
        }

        return SearchResults(live = live, vod = vod, series = series)
    }

    private suspend fun filterSearchResults(results: SearchResults): SearchResults = withContext(Dispatchers.Default) {
        SearchResults(
            live = contentFilterManager.filterContent("live", results.live) { it.categoryId },
            vod = contentFilterManager.filterContent("vod", results.vod) { it.categoryId },
            series = contentFilterManager.filterContent("series", results.series) { it.categoryId },
            castMatches = results.castMatches
        )
    }

    fun buildLiveStreamUrl(streamId: Int): String {
        return contentRepository.buildLiveStreamUrl(streamId)
    }

    fun buildVodStreamUrl(streamId: Int, ext: String): String {
        return contentRepository.buildVodStreamUrl(streamId, ext)
    }

    fun toggleFavorite(item: PosterItem) {
        viewModelScope.launch {
            val id = "${item.type}_${item.id}"
            if (favoriteRepository.isFavorite(id)) {
                favoriteRepository.removeFavorite(id)
                _toastEvent.emit("Removed from Favorites")
            } else {
                // The category goes with the favorite: a saved row with no category cannot be
                // matched against a parental block (it was saved as null before v5.3.3).
                val results = _searchResults.value
                val categoryId = when (item.type) {
                    "vod" -> (results?.vod?.firstOrNull { it.streamId == item.id }
                        ?: _trendingContent.value.firstOrNull { it.streamId == item.id })?.categoryId
                    "series" -> results?.series?.firstOrNull { it.seriesId == item.id }?.categoryId
                    "live" -> results?.live?.firstOrNull { it.streamId == item.id }?.categoryId
                    else -> null
                }
                favoriteRepository.addFavorite(
                    FavoriteEntity(
                        id = id,
                        streamId = item.id,
                        type = item.type,
                        name = item.title,
                        icon = item.imageUrl,
                        categoryId = categoryId,
                        extra = item.extension
                    )
                )
                _toastEvent.emit("Added to Favorites")
            }
        }
    }
}
