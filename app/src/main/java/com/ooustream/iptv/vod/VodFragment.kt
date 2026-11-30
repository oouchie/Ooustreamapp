package com.ooustream.iptv.vod

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextClock
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.leanback.widget.ArrayObjectAdapter

import com.ooustream.iptv.common.DeviceUtils
import androidx.leanback.widget.ItemBridgeAdapter
import com.ooustream.iptv.common.TouchGridSetup
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ooustream.iptv.KeyEventHandler
import com.ooustream.iptv.R
import com.ooustream.iptv.catalog.BrowseSidebar
import com.ooustream.iptv.common.CategoryEmoji
import com.ooustream.iptv.common.CategoryItem
import com.ooustream.iptv.common.CategoryListAdapter
import com.ooustream.iptv.common.ContentInfoHelper
import com.ooustream.iptv.common.FragmentTransitions
import com.ooustream.iptv.common.PosterItem
import com.ooustream.iptv.common.PosterPresenter
import com.ooustream.iptv.common.PosterSkeletonPresenter
import com.ooustream.iptv.common.TransitionDirection
import com.ooustream.iptv.data.repository.ContentRepository
import android.widget.Toast
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class VodFragment : Fragment(), KeyEventHandler {

    @Inject lateinit var contentRepository: ContentRepository

    private val viewModel: VodViewModel by viewModels()
    private var contentInfoHelper: ContentInfoHelper? = null
    private var searchFilter = ""
    private var searchOpen = false
    private var filteredMovies: List<com.ooustream.iptv.data.model.VodStream> = emptyList()
    private var categoryAdapter: CategoryListAdapter? = null
    private var updatePending = false
    /** How much of the category the grid shows; grows as the viewer nears the end. */
    private val pager = com.ooustream.iptv.common.GridPager()
    private var matchingMovies: List<com.ooustream.iptv.data.model.VodStream> = emptyList()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_vod, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Set branded header title and color
        view.findViewById<TextView>(R.id.header_title)?.let {
            it.text = getString(R.string.movies)
            it.setTextColor(resources.getColor(R.color.movies_purple, null))
        }

        val categoriesList = view.findViewById<RecyclerView>(R.id.vod_categories_list)
        // RecyclerView base type covers both the phone (plain RecyclerView, touch-scrolls) and TV
        // (Leanback VerticalGridView). Leanback-specific config goes through TouchGridSetup.
        val posterGrid = view.findViewById<RecyclerView>(R.id.vod_grid)
        val navHints = view.findViewById<TextView>(R.id.vod_nav_hints)

        // Header search
        val headerTitle = view.findViewById<TextView>(R.id.header_title)
        val headerClock = view.findViewById<TextClock>(R.id.header_clock)
        val headerSearchIcon = view.findViewById<ImageView>(R.id.header_search_icon)
        val headerSearchInput = view.findViewById<EditText>(R.id.header_search_input)

        navHints.text = NAV_HINTS

        // Mobile: keep the header visible — its search icon is the ONLY in-screen movie filter,
        // and the bottom nav's Search tab is a different (global) search. Hide just the decorative
        // branding so the bar reads as a phone toolbar (logo + clock + search). Touch passthrough
        // on the Leanback grid (it intercepts the first tap for focus otherwise).
        if (!DeviceUtils.isTV(requireContext())) {
            navHints.visibility = View.GONE
            view.findViewById<View>(R.id.header_center_logo)?.visibility = View.GONE
            view.findViewById<View>(R.id.header_title)?.visibility = View.GONE
            posterGrid.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
            posterGrid.isFocusableInTouchMode = false
        }

        // Content info overlay for long-press
        val infoHelper = ContentInfoHelper(this, contentRepository) { item ->
            val movie = filteredMovies.find { it.streamId == item.id } ?: return@ContentInfoHelper
            val fragment = VodDetailFragment.newInstance(
                vodId = movie.streamId,
                vodName = movie.name,
                coverUrl = movie.streamIcon,
                containerExtension = movie.containerExtension
            )
            requireActivity().supportFragmentManager.beginTransaction()
                .also { tx -> FragmentTransitions.apply(tx, TransitionDirection.FORWARD) }
                .replace(R.id.main_container, fragment)
                .addToBackStack(null)
                .commit()
        }
        infoHelper.attach(view as ViewGroup)
        infoHelper.setOnFavorite { item ->
            val movie = filteredMovies.find { it.streamId == item.id }
            if (movie != null) viewModel.toggleFavorite(movie)
        }
        contentInfoHelper = infoHelper

        categoriesList.layoutManager = LinearLayoutManager(requireContext())
        categoriesList.setHasFixedSize(true)
        categoriesList.setItemViewCacheSize(20)
        categoryAdapter = CategoryListAdapter { cat ->
            if (cat.kind == CategoryItem.Kind.GROUP) {
                viewModel.toggleGroup(cat.id)   // expand/collapse only — never a selection
                updateCategoryList(categoriesList)
                // A group at the bottom of the list expands below the fold; bring its first
                // children into view so the expansion is visible without another key press.
                if (cat.id in viewModel.expandedGroups.value) {
                    val pos = categoryAdapter?.positionOf(cat.id) ?: -1
                    val last = (categoryAdapter?.itemCount ?: 0) - 1
                    if (pos >= 0) categoriesList.post {
                        categoriesList.smoothScrollToPosition(minOf(pos + 3, last))
                    }
                }
            } else {
                viewModel.selectCategory(cat.id)
                updateCategoryList(categoriesList)
            }
        }
        categoriesList.adapter = categoryAdapter

        // Poster grid: force 4 columns on TV. We can't rely on the values-television
        // integer here — a Fire TV's smallestWidth (~540dp on AFTKRT) matches the
        // values-sw320dp bucket, and smallestWidth qualifiers outrank the -television
        // UI-mode qualifier, so the phone value (2) would win on the TV otherwise.
        val posterColumns = if (DeviceUtils.isTV(requireContext())) 4
                            else resources.getInteger(R.integer.poster_columns)
        TouchGridSetup.configure(
            posterGrid, posterColumns,
            resources.getDimensionPixelSize(R.dimen.poster_grid_h_spacing),
            resources.getDimensionPixelSize(R.dimen.poster_grid_v_spacing)
        )
        val posterAdapter = ArrayObjectAdapter(PosterPresenter())
        TouchGridSetup.onPositionChanged(posterGrid) { pos -> loadMoreIfNearEnd(posterAdapter, posterGrid, pos) }

        // Show shimmer skeletons while loading
        val skeletonAdapter = ArrayObjectAdapter(PosterSkeletonPresenter())
        repeat(10) { skeletonAdapter.add(Unit) }
        posterGrid.adapter = ItemBridgeAdapter(skeletonAdapter)

        // Build real poster bridge adapter with click listeners
        val posterBridgeAdapter = ItemBridgeAdapter(posterAdapter)
        val isPhone = !DeviceUtils.isTV(requireContext())
        posterBridgeAdapter.setAdapterListener(object : ItemBridgeAdapter.AdapterListener() {
            override fun onBind(viewHolder: ItemBridgeAdapter.ViewHolder) {
                // Phone: item cards are focusableInTouchMode=true in XML (for D-pad on TV). On a
                // touchscreen that makes a finger-down grab FOCUS instead of starting a scroll —
                // which both blocks the Leanback grid from scrolling AND turns every tap into
                // "first tap focuses, second tap clicks". Stripping focusability (keeping clickable)
                // lets the grid scroll like a normal RecyclerView and fires clicks on the first tap.
                if (isPhone) {
                    viewHolder.itemView.isFocusable = false
                    viewHolder.itemView.isFocusableInTouchMode = false
                }
                viewHolder.itemView.setOnClickListener {
                    val pos = viewHolder.bindingAdapterPosition
                    if (pos < 0) return@setOnClickListener
                    if (pos >= filteredMovies.size) return@setOnClickListener
                    val movie = filteredMovies[pos]
                    val fragment = VodDetailFragment.newInstance(
                        vodId = movie.streamId,
                        vodName = movie.name,
                        coverUrl = movie.streamIcon,
                        containerExtension = movie.containerExtension
                    )
                    requireActivity().supportFragmentManager.beginTransaction()
                        .also { tx -> FragmentTransitions.apply(tx, TransitionDirection.FORWARD) }
                        .replace(R.id.main_container, fragment)
                        .addToBackStack(null)
                        .commit()
                }
                viewHolder.itemView.setOnLongClickListener {
                    val pos = viewHolder.bindingAdapterPosition
                    if (pos >= 0 && pos < filteredMovies.size) {
                        val movie = filteredMovies[pos]
                        contentInfoHelper?.onLongPress?.invoke(PosterItem(
                            id = movie.streamId,
                            title = movie.name,
                            imageUrl = movie.streamIcon,
                            rating = movie.rating,
                            extension = movie.containerExtension,
                            type = "vod"
                        ))
                    }
                    true
                }
            }
        })
        var skeletonSwapped = false

        // Search icon focus highlight
        val centerLogo = view.findViewById<ImageView>(R.id.header_center_logo)
        headerSearchIcon.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                v.animate().scaleX(1.3f).scaleY(1.3f).setDuration(200).start()
                v.background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setStroke(2, 0xFFFFC107.toInt())
                    setColor(0x33FFC107)
                }
            } else {
                v.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
                v.background = null
            }
        }

        // Header search icon toggle
        headerSearchIcon.setOnClickListener {
            searchOpen = !searchOpen
            if (searchOpen) {
                headerTitle?.visibility = View.GONE
                headerClock?.visibility = View.GONE
                centerLogo?.visibility = View.GONE
                headerSearchInput.visibility = View.VISIBLE
                headerSearchInput.requestFocus()
            } else {
                headerSearchInput.setText("")
                headerSearchInput.visibility = View.GONE
                headerTitle?.visibility = View.VISIBLE
                headerClock?.visibility = View.VISIBLE
                centerLogo?.visibility = View.VISIBLE
            }
        }

        // Header search filter
        headerSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchFilter = s?.toString()?.lowercase() ?: ""
                updateCategoryList(categoriesList)
                updateMovieList(posterAdapter)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        // Observe categories
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.categories.collect {
                    updateCategoryList(categoriesList)
                    if (viewModel.savedCategoryPosition >= 0) {
                        categoriesList.scrollToPosition(viewModel.savedCategoryPosition)
                        viewModel.savedCategoryPosition = -1
                    }
                }
            }
        }

        // Observe movies
        var emptyStateJob: kotlinx.coroutines.Job? = null
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.movies.collect { movies ->
                    updateMovieList(posterAdapter)
                    // Watch progress for the titles actually on screen (one page at first).
                    // updateMovieList can defer itself mid-layout; then the deferred pass shows
                    // the new list and onResume / the next emission loads its progress.
                    viewModel.loadWatchProgress(filteredMovies.map { it.streamId })
                    // Swap from skeleton to real adapter on first data arrival
                    if (!skeletonSwapped && movies.isNotEmpty()) {
                        posterGrid.adapter = posterBridgeAdapter
                        skeletonSwapped = true
                        if (viewModel.savedGridPosition >= 0) {
                            posterGrid.post {
                                TouchGridSetup.setSelected(posterGrid, viewModel.savedGridPosition, posterAdapter.size())
                                viewModel.savedGridPosition = -1
                                // Restore the CURSOR (TV only). On a phone there's no cursor and
                                // requestFocus would pop the soft keyboard / steal scroll on entry.
                                if (DeviceUtils.isTV(requireContext())) posterGrid.requestFocus()
                            }
                        }
                    }
                    // Empty-state (watch-audit): a category that resolves empty used to leave the
                    // shimmer skeletons up forever (or a blank grid). The StateFlow's initial
                    // emission is also empty, so confirm it STAYS empty before declaring it.
                    val emptyView = view.findViewById<View>(R.id.vod_empty_state)
                    emptyStateJob?.cancel()
                    if (movies.isEmpty()) {
                        emptyStateJob = viewLifecycleOwner.lifecycleScope.launch {
                            kotlinx.coroutines.delay(2_500)
                            if (viewModel.movies.value.isEmpty()) {
                                if (!skeletonSwapped) {
                                    posterGrid.adapter = posterBridgeAdapter
                                    skeletonSwapped = true
                                }
                                emptyView?.visibility = View.VISIBLE
                            }
                        }
                    } else {
                        emptyView?.visibility = View.GONE
                    }
                }
            }
        }

        // Observe watch progress changes → rebind posters with updated state
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.watchProgressMap.collect {
                    if (filteredMovies.isNotEmpty()) {
                        updateMovieList(posterAdapter)
                    }
                }
            }
        }

        // Observe toast events (favorites toggle)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.toastEvent.collect { msg ->
                    Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
                }
            }
        }

        // Sidebar groups: rebuild when the browse index lands or a group is toggled.
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.browseIndex.collect { updateCategoryList(categoriesList) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.expandedGroups.collect { updateCategoryList(categoriesList) }
            }
        }

        // Opened from a Spotlight "See all" card: start on that row's category instead of Favorites.
        arguments?.getString(ARG_CATEGORY_ID)?.let { id ->
            arguments?.remove(ARG_CATEGORY_ID)
            viewModel.selectCategory(id)
        }
        viewModel.loadCategories()
    }

    private fun updateMovieList(posterAdapter: ArrayObjectAdapter) {
        val grid = view?.findViewById<RecyclerView>(R.id.vod_grid) ?: return
        if (grid.isComputingLayout) {
            // Defer if grid is mid-layout to prevent IndexOutOfBoundsException
            if (!updatePending) {
                updatePending = true
                grid.post {
                    updatePending = false
                    if (isAdded) updateMovieListInternal(posterAdapter, grid)
                }
            }
            return
        }
        updateMovieListInternal(posterAdapter, grid)
    }

    private fun updateMovieListInternal(posterAdapter: ArrayObjectAdapter, grid: RecyclerView) {
        val movies = viewModel.movies.value
        val progressMap = viewModel.watchProgressMap.value
        val matching = if (searchFilter.isEmpty()) {
            movies
        } else {
            movies.filter { it.name.contains(searchFilter, ignoreCase = true) }
        }
        // A category can hold over 100k titles (bp-v2's adult categories, 2026-11-04). Building
        // a card for each at once filled the heap and froze the screen, so cards are built a page
        // at a time: one page now, the next when the viewer nears the end (loadMoreIfNearEnd).
        pager.sync(movies, searchFilter)
        matchingMovies = matching
        filteredMovies = if (matching.size > pager.limit) matching.subList(0, pager.limit) else matching
        updateCapNote(filteredMovies.size, matching.size)
        val savedPos = TouchGridSetup.currentPosition(grid)
        val newItems = filteredMovies.map { toPosterItem(it, progressMap) }
        posterAdapter.setItems(newItems, null)
        // Leanback GridLayoutManager crash guard (IndexOutOfBoundsException: Invalid item position -1).
        // setItems(..., null) calls notifyDataSetChanged(), which schedules a DEFERRED layout pass.
        // On the empty -> populated transition (common on slow devices that emit a loading-empty list
        // mid category switch) leanback's mFocusPosition is left at NO_POSITION (-1); the deferred
        // layout then calls createItem(-1) -> IOOBE. Force a valid, in-bounds focus index SYNCHRONOUSLY
        // here so leanback always lays out from a real position. Must be synchronous (not grid.post{})
        // or the posted/parent layout can win the race and still observe -1.
        if (newItems.isNotEmpty()) {
            val target = (if (savedPos >= 0) savedPos else 0).coerceIn(0, newItems.size - 1)
            try { TouchGridSetup.setSelected(grid, target, newItems.size) } catch (_: Exception) { }
        }
    }

    private fun toPosterItem(
        movie: com.ooustream.iptv.data.model.VodStream,
        progressMap: Map<String, com.ooustream.iptv.data.local.entity.WatchProgressEntity>,
    ): PosterItem {
        val progress = progressMap[movie.streamId.toString()]
        return PosterItem(
            id = movie.streamId,
            title = movie.name,
            imageUrl = movie.streamIcon,
            rating = movie.rating,
            extension = movie.containerExtension,
            type = "vod",
            watchCompleted = progress?.completed == true,
            watchProgress = progress?.progressPercent ?: 0f,
            tmdbId = movie.tmdbId
        )
    }

    /** Appends the next page of cards when the cursor / scroll position is near the last one. */
    private fun loadMoreIfNearEnd(posterAdapter: ArrayObjectAdapter, grid: RecyclerView, position: Int) {
        if (!isAdded || view == null || grid.isComputingLayout) return
        val all = matchingMovies
        val shown = posterAdapter.size()
        // The adapter and the list must describe the same thing (a category switch is in flight otherwise).
        if (shown != filteredMovies.size || !pager.shouldGrow(position, shown, all.size)) return
        val range = pager.grow(shown, all.size) ?: return
        val more = all.subList(range.first, range.last + 1)
        filteredMovies = all.subList(0, pager.limit)
        val progressMap = viewModel.watchProgressMap.value
        posterAdapter.addAll(shown, more.map { toPosterItem(it, progressMap) })
        updateCapNote(filteredMovies.size, all.size)
        viewModel.loadMoreWatchProgress(more.map { it.streamId })
    }

    /** Says how far into a long list the grid is, while more titles are still to come. */
    private fun updateCapNote(shown: Int, total: Int) {
        val hints = view?.findViewById<TextView>(R.id.vod_nav_hints) ?: return
        val isTv = DeviceUtils.isTV(requireContext())
        if (shown < total) {
            hints.text = String.format(
                java.util.Locale.US,
                "Showing %,d of %,d titles. Keep scrolling for more, or use the search icon to jump to a name.",
                shown, total
            )
            hints.visibility = View.VISIBLE
        } else {
            hints.text = NAV_HINTS
            hints.visibility = if (isTv) View.VISIBLE else View.GONE
        }
    }

    private fun updateCategoryList(recyclerView: RecyclerView) {
        val index = viewModel.browseIndex.value
        val selectedId = viewModel.selectedCategoryId.value

        // Pseudo-rows test whether their OWN label contains the query (reversed containment vs
        // the API filter) — same guard Live TV uses, or they vanish as soon as anything is typed.
        val fixedTop = mutableListOf<CategoryItem>()
        if (searchFilter.isEmpty() || "favorites".contains(searchFilter)) {
            fixedTop += CategoryItem(VodViewModel.FAVORITES_ID, "Favorites")
        }
        if (searchFilter.isEmpty() || "new releases".contains(searchFilter)) {
            fixedTop += CategoryItem(VodViewModel.NEW_RELEASES_ID, "New Releases")
        }
        // Recently Added is a real 14-day window now: hide it when nothing landed, unless it is the
        // selected row (never yank the highlighted row out from under the cursor).
        val recentKnownEmpty = index != null && index.recentCount == 0 &&
            selectedId != VodViewModel.RECENTLY_ADDED_ID
        if (!recentKnownEmpty && (searchFilter.isEmpty() || "recently added".contains(searchFilter))) {
            fixedTop += CategoryItem(VodViewModel.RECENTLY_ADDED_ID, "Recently Added", count = index?.recentCount ?: 0)
        }

        val cats = BrowseSidebar.build(
            fixedTop = fixedTop,
            apiCats = viewModel.categories.value,
            index = index,
            expanded = viewModel.expandedGroups.value,
            selectedId = selectedId,
            search = searchFilter,
            section = "vod"
        )
        val emojiColors = mapOf(
            VodViewModel.FAVORITES_ID to 0xFFEF4444.toInt(),
            VodViewModel.NEW_RELEASES_ID to 0xFF3B82F6.toInt(),
            VodViewModel.RECENTLY_ADDED_ID to 0xFF10B981.toInt()
        )
        categoryAdapter?.updateData(cats, selectedId, emojiColors)
    }

    override fun onResume() {
        super.onResume()
        // Refresh watch progress when returning from player
        val movieIds = filteredMovies.map { it.streamId }
        if (movieIds.isNotEmpty()) {
            viewModel.loadWatchProgress(movieIds)
        }
    }

    override fun onDestroyView() {
        // Save focus positions for restoration on back navigation
        view?.findViewById<RecyclerView>(R.id.vod_grid)?.let {
            viewModel.savedGridPosition = TouchGridSetup.currentPosition(it)
        }
        view?.findViewById<RecyclerView>(R.id.vod_categories_list)?.let {
            viewModel.savedCategoryPosition =
                (it.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: -1
        }
        contentInfoHelper?.cleanup()
        contentInfoHelper = null
        super.onDestroyView()
    }

    override fun onKeyEvent(keyCode: Int): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            if (contentInfoHelper?.dismiss() == true) return true
            if (searchOpen) {
                closeSearch()
                return true
            }
        }
        return false
    }

    private fun closeSearch() {
        searchOpen = false
        val v = view ?: return
        v.findViewById<EditText>(R.id.header_search_input)?.let {
            it.setText("")
            it.visibility = View.GONE
        }
        v.findViewById<TextView>(R.id.header_title)?.visibility = View.VISIBLE
        v.findViewById<android.widget.TextClock>(R.id.header_clock)?.visibility = View.VISIBLE
        v.findViewById<ImageView>(R.id.header_center_logo)?.visibility = View.VISIBLE
    }

    companion object {
        private const val ARG_CATEGORY_ID = "category_id"
        private const val NAV_HINTS = "OK: Play Movie \u2022 Long-press: More Info \u2022 Back: Home"

        fun newInstance(categoryId: String?): VodFragment = VodFragment().apply {
            arguments = Bundle().apply { putString(ARG_CATEGORY_ID, categoryId) }
        }
    }
}
