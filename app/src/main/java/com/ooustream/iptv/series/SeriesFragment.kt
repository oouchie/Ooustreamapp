package com.ooustream.iptv.series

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
import com.ooustream.iptv.common.PosterItem
import com.ooustream.iptv.common.PosterPresenter
import com.ooustream.iptv.common.PosterSkeletonPresenter
import com.ooustream.iptv.data.repository.ContentRepository
import android.widget.Toast
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class SeriesFragment : Fragment(), KeyEventHandler {

    @Inject lateinit var contentRepository: ContentRepository

    private val viewModel: SeriesViewModel by viewModels()
    private var contentInfoHelper: ContentInfoHelper? = null
    private var searchFilter = ""
    private var searchOpen = false
    private var filteredSeries: List<com.ooustream.iptv.data.model.Series> = emptyList()
    private var categoryAdapter: CategoryListAdapter? = null
    private var updatePending = false
    /** How much of the category the grid shows; grows as the viewer nears the end. */
    private val pager = com.ooustream.iptv.common.GridPager()
    private var matchingSeries: List<com.ooustream.iptv.data.model.Series> = emptyList()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_series, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Set branded header title and color
        view.findViewById<TextView>(R.id.header_title)?.let {
            it.text = getString(R.string.series)
            it.setTextColor(resources.getColor(R.color.series_amber, null))
        }

        val categoriesList = view.findViewById<RecyclerView>(R.id.series_categories_list)
        val posterGrid = view.findViewById<RecyclerView>(R.id.series_grid)
        val navHints = view.findViewById<TextView>(R.id.series_nav_hints)

        // Header search
        val headerTitle = view.findViewById<TextView>(R.id.header_title)
        val headerClock = view.findViewById<TextClock>(R.id.header_clock)
        val headerSearchIcon = view.findViewById<ImageView>(R.id.header_search_icon)
        val headerSearchInput = view.findViewById<EditText>(R.id.header_search_input)

        navHints.text = NAV_HINTS

        // Mobile: keep the header visible — its search icon is the ONLY in-screen series filter
        // (the bottom nav's Search tab is a different global search). Hide just the decorative
        // branding. Touch passthrough on the Leanback grid (intercepts first tap for focus).
        if (!DeviceUtils.isTV(requireContext())) {
            navHints.visibility = View.GONE
            view.findViewById<View>(R.id.header_center_logo)?.visibility = View.GONE
            view.findViewById<View>(R.id.header_title)?.visibility = View.GONE
            posterGrid.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
            posterGrid.isFocusableInTouchMode = false
        }

        // Content info overlay for long-press
        val infoHelper = ContentInfoHelper(this, contentRepository) { item ->
            val series = filteredSeries.find { it.seriesId == item.id } ?: return@ContentInfoHelper
            val fragment = SeriesDetailFragment.newInstance(series.seriesId, series.name)
            requireActivity().supportFragmentManager.beginTransaction()
                .replace(R.id.main_container, fragment)
                .addToBackStack(null)
                .commit()
        }
        infoHelper.attach(view as ViewGroup)
        infoHelper.setOnFavorite { item ->
            val series = filteredSeries.find { it.seriesId == item.id }
            if (series != null) viewModel.toggleFavorite(series)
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

        // Force 4 columns on TV — a Fire TV's smallestWidth (~540dp) matches the
        // values-sw320dp bucket (2 cols), which outranks the -television qualifier.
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
                // Phone: strip focusability so a finger-tap clicks on the FIRST tap (the XML
                // focusableInTouchMode is for D-pad on TV; on touch it makes the first tap only focus).
                if (isPhone) {
                    viewHolder.itemView.isFocusable = false
                    viewHolder.itemView.isFocusableInTouchMode = false
                }
                viewHolder.itemView.setOnClickListener {
                    val pos = viewHolder.bindingAdapterPosition
                    if (pos < 0) return@setOnClickListener
                    if (pos >= filteredSeries.size) return@setOnClickListener
                    val series = filteredSeries[pos]
                    val fragment = SeriesDetailFragment.newInstance(series.seriesId, series.name)
                    requireActivity().supportFragmentManager.beginTransaction()
                        .replace(R.id.main_container, fragment)
                        .addToBackStack(null)
                        .commit()
                }
                viewHolder.itemView.setOnLongClickListener {
                    val pos = viewHolder.bindingAdapterPosition
                    if (pos >= 0 && pos < filteredSeries.size) {
                        val s = filteredSeries[pos]
                        contentInfoHelper?.onLongPress?.invoke(PosterItem(
                            id = s.seriesId,
                            title = s.name,
                            imageUrl = s.cover,
                            rating = s.rating,
                            extension = null,
                            type = "series"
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
                updateSeriesList(posterAdapter)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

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

        var emptyStateJob: kotlinx.coroutines.Job? = null
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.seriesList.collect { series ->
                    updateSeriesList(posterAdapter)
                    // Swap from skeleton to real adapter on first data arrival
                    if (!skeletonSwapped && series.isNotEmpty()) {
                        posterGrid.adapter = posterBridgeAdapter
                        skeletonSwapped = true
                        val restorePos = viewModel.savedGridPosition
                        posterGrid.post {
                            val maxPos = (posterAdapter.size() - 1).coerceAtLeast(0)
                            TouchGridSetup.setSelected(posterGrid, if (restorePos >= 0) restorePos else 0, posterAdapter.size())
                            viewModel.savedGridPosition = -1
                            // Restore the CURSOR (TV only). On a phone there's no cursor and
                            // requestFocus would pop the soft keyboard / steal scroll on entry.
                            if (restorePos >= 0 && DeviceUtils.isTV(requireContext())) posterGrid.requestFocus()
                        }
                    }
                    // Empty-state (watch-audit): a category that resolves empty used to leave the
                    // shimmer skeletons up forever (or a blank grid). The StateFlow's initial
                    // emission is also empty, so confirm it STAYS empty before declaring it.
                    val emptyView = view.findViewById<View>(R.id.series_empty_state)
                    emptyStateJob?.cancel()
                    if (series.isEmpty()) {
                        emptyStateJob = viewLifecycleOwner.lifecycleScope.launch {
                            kotlinx.coroutines.delay(2_500)
                            if (viewModel.seriesList.value.isEmpty()) {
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

    private fun updateSeriesList(posterAdapter: ArrayObjectAdapter) {
        val grid = view?.findViewById<RecyclerView>(R.id.series_grid) ?: return
        if (grid.isComputingLayout) {
            if (!updatePending) {
                updatePending = true
                grid.post {
                    updatePending = false
                    if (isAdded) updateSeriesListInternal(posterAdapter, grid)
                }
            }
            return
        }
        updateSeriesListInternal(posterAdapter, grid)
    }

    private fun updateSeriesListInternal(posterAdapter: ArrayObjectAdapter, grid: RecyclerView) {
        val series = viewModel.seriesList.value
        val matching = if (searchFilter.isEmpty()) {
            series
        } else {
            series.filter { it.name.contains(searchFilter, ignoreCase = true) }
        }
        // Same paging as the Movies grid ("Recently Added" held 34,533 series on 2026-11-04):
        // one page of cards now, the next when the viewer nears the end (loadMoreIfNearEnd).
        pager.sync(series, searchFilter)
        matchingSeries = matching
        filteredSeries = if (matching.size > pager.limit) matching.subList(0, pager.limit) else matching
        updateCapNote(filteredSeries.size, matching.size)
        val savedPos = TouchGridSetup.currentPosition(grid)
        val newItems = filteredSeries.map { toPosterItem(it) }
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

    private fun toPosterItem(s: com.ooustream.iptv.data.model.Series) = PosterItem(
        id = s.seriesId,
        title = s.name,
        imageUrl = s.cover,
        rating = s.rating,
        extension = null,
        type = "series",
        tmdbId = s.tmdbId
    )

    /** Appends the next page of cards when the cursor / scroll position is near the last one. */
    private fun loadMoreIfNearEnd(posterAdapter: ArrayObjectAdapter, grid: RecyclerView, position: Int) {
        if (!isAdded || view == null || grid.isComputingLayout) return
        val all = matchingSeries
        val shown = posterAdapter.size()
        // The adapter and the list must describe the same thing (a category switch is in flight otherwise).
        if (shown != filteredSeries.size || !pager.shouldGrow(position, shown, all.size)) return
        val range = pager.grow(shown, all.size) ?: return
        filteredSeries = all.subList(0, pager.limit)
        posterAdapter.addAll(shown, all.subList(range.first, range.last + 1).map { toPosterItem(it) })
        updateCapNote(filteredSeries.size, all.size)
    }

    /** Says how far into a long list the grid is, while more series are still to come. */
    private fun updateCapNote(shown: Int, total: Int) {
        val hints = view?.findViewById<TextView>(R.id.series_nav_hints) ?: return
        val isTv = DeviceUtils.isTV(requireContext())
        if (shown < total) {
            hints.text = String.format(
                java.util.Locale.US,
                "Showing %,d of %,d series. Keep scrolling for more, or use the search icon to jump to a name.",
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

        // Pseudo-rows test whether their OWN label contains the query — see VodFragment.
        val fixedTop = mutableListOf<CategoryItem>()
        if (searchFilter.isEmpty() || "favorites".contains(searchFilter)) {
            fixedTop += CategoryItem(SeriesViewModel.FAVORITES_ID, "Favorites")
        }
        val recentKnownEmpty = index != null && index.recentCount == 0 &&
            selectedId != SeriesViewModel.RECENTLY_ADDED_ID
        if (!recentKnownEmpty && (searchFilter.isEmpty() || "recently added".contains(searchFilter))) {
            fixedTop += CategoryItem(SeriesViewModel.RECENTLY_ADDED_ID, "Recently Added", count = index?.recentCount ?: 0)
        }

        val cats = BrowseSidebar.build(
            fixedTop = fixedTop,
            apiCats = viewModel.categories.value,
            index = index,
            expanded = viewModel.expandedGroups.value,
            selectedId = selectedId,
            search = searchFilter,
            section = "series"
        )
        val emojiColors = mapOf(
            SeriesViewModel.FAVORITES_ID to 0xFFEF4444.toInt(),
            SeriesViewModel.RECENTLY_ADDED_ID to 0xFF10B981.toInt()
        )
        categoryAdapter?.updateData(cats, selectedId, emojiColors)
    }

    override fun onDestroyView() {
        // Save focus positions for restoration on back navigation
        view?.findViewById<RecyclerView>(R.id.series_grid)?.let {
            viewModel.savedGridPosition = TouchGridSetup.currentPosition(it)
        }
        view?.findViewById<RecyclerView>(R.id.series_categories_list)?.let {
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
        private const val NAV_HINTS = "OK: Series Detail \u2022 Long-press: More Info \u2022 Back: Home"

        fun newInstance(categoryId: String?): SeriesFragment = SeriesFragment().apply {
            arguments = Bundle().apply { putString(ARG_CATEGORY_ID, categoryId) }
        }
    }
}
