package com.ooustream.iptv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import android.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ooustream.iptv.auth.LoginFragment
import com.ooustream.iptv.common.DeviceUtils
import com.ooustream.iptv.common.FragmentTransitions
import com.ooustream.iptv.common.NetworkMonitor
import com.ooustream.iptv.common.QuickSidebar
import com.ooustream.iptv.common.TransitionDirection
import com.ooustream.iptv.data.model.ContentType
import com.ooustream.iptv.data.repository.ContentRepository
import com.ooustream.iptv.data.repository.CredentialStore
import com.ooustream.iptv.data.UserPlanManager
import com.ooustream.iptv.deeplink.DeepLinkRouter
import com.ooustream.iptv.deeplink.DeepLinkTarget
import com.ooustream.iptv.favorites.FavoritesFragment
import com.ooustream.iptv.data.model.LiveStream
import com.ooustream.iptv.home.HomeFragment
import com.ooustream.iptv.livetv.LiveTvFragment
import com.ooustream.iptv.multiview.MultiViewFragment
import com.ooustream.iptv.player.OoustreamPlaybackFragment
import com.ooustream.iptv.search.SearchFragment
import com.ooustream.iptv.series.SeriesFragment
import com.ooustream.iptv.settings.SettingsFragment
import com.ooustream.iptv.splash.IntroSplashFragment
import com.ooustream.iptv.vod.VodFragment
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

interface KeyEventHandler {
    fun onKeyEvent(keyCode: Int): Boolean
    /** Override for full KeyEvent access (ACTION_DOWN + ACTION_UP). Return true to consume. */
    fun onFullKeyEvent(event: KeyEvent): Boolean = false
}

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var networkMonitor: NetworkMonitor
    @Inject lateinit var credentialStore: CredentialStore
    @Inject lateinit var contentRepository: ContentRepository
    @Inject lateinit var userPlanManager: UserPlanManager
    @Inject lateinit var contentFilterManager: com.ooustream.iptv.parental.ContentFilterManager
    @Inject lateinit var parentalControlManager: com.ooustream.iptv.parental.ParentalControlManager
    @Inject lateinit var catalogCache: com.ooustream.iptv.data.repository.CatalogCache
    @Inject lateinit var streamDiagnosticLogger: com.ooustream.iptv.common.StreamDiagnosticLogger

    private var sidebar: QuickSidebar? = null
    private var bottomNav: BottomNavigationView? = null
    private var pendingDeepLink: DeepLinkTarget? = null
    private var lastLeftEdgeTime: Long = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        // Mobile gets Material theme; TV keeps Leanback theme from manifest
        if (!DeviceUtils.isTV(this)) {
            setTheme(R.style.Theme_Ooustream_Mobile)
        }
        super.onCreate(savedInstanceState)
        // Pick the layout by the SAME signal that picked the theme above, rather than by the
        // -television resource qualifier. Generic boxes (Ooustick/Allwinner) report
        // UI_MODE_TYPE_NORMAL, so the qualifier hands them the phone layout — whose
        // BottomNavigationView is a Material widget that cannot inflate under the Leanback theme
        // and hard-crashes setContentView. Runtime selection keeps theme and layout in agreement.
        setContentView(
            if (DeviceUtils.isTV(this)) R.layout.activity_main_tv else R.layout.activity_main
        )

        // Phone: resize the window when the soft keyboard appears so scrollable forms (Login,
        // search inputs) can pan their focused field above the IME. TV has no soft keyboard.
        if (!DeviceUtils.isTV(this)) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        setupSidebar()
        setupBottomNavigation()
        // Fresh creation runs the splash flow, whose replace(main_container, splash) +
        // navigateToHome() used to clobber an immediate deep-link navigation — defer the
        // target via pendingDeepLink so navigateToHome() consumes it after startup.
        handleDeepLink(intent, deferToStartupFlow = savedInstanceState == null)

        if (savedInstanceState == null) {
            // Start with intro splash
            val splash = IntroSplashFragment()
            splash.onFinished = {
                // Skip login if already authenticated
                if (credentialStore.load() != null) {
                    // Refresh plan state (Pro/Basic) from server
                    lifecycleScope.launch { userPlanManager.refreshPlan() }
                    navigateToHome()
                } else {
                    supportFragmentManager.beginTransaction()
                        .replace(R.id.main_container, LoginFragment())
                        .commitAllowingStateLoss()
                }
            }
            supportFragmentManager.beginTransaction()
                .replace(R.id.main_container, splash)
                .commit()
        }

    }

    private fun setupSidebar() {
        sidebar = QuickSidebar(this).also { sb ->
            // Add sidebar to the dedicated overlay container above the fragment container
            val sidebarContainer = findViewById<FrameLayout>(R.id.sidebar_container)
            sidebarContainer.addView(
                sb,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )

            sb.onItemSelected = { itemId ->
                navigateFromSidebar(itemId)
            }
        }

        // Observe network state for connection status indicator + user toast
        var wasConnected = true
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                networkMonitor.state.collect { networkState ->
                    sidebar?.updateConnectionStatus(
                        isConnected = networkState.isConnected,
                        isWifi = networkState.isWifi
                    )
                    // Toast on connectivity change (skip player — it has its own handling)
                    val currentFragment = supportFragmentManager.findFragmentById(R.id.main_container)
                    val isPlayerActive = com.ooustream.iptv.player.PlayerLauncher.isPlayer(currentFragment)
                    if (!networkState.isConnected && wasConnected && !isPlayerActive) {
                        Toast.makeText(this@MainActivity, R.string.error_network, Toast.LENGTH_LONG).show()
                    } else if (networkState.isConnected && !wasConnected && !isPlayerActive) {
                        Toast.makeText(this@MainActivity, "Connection restored", Toast.LENGTH_SHORT).show()
                    }
                    wasConnected = networkState.isConnected
                }
            }
        }
    }

    private fun setupBottomNavigation() {
        // bottomNav is null on TV (layout/activity_main_tv.xml has no BottomNavigationView)
        bottomNav = findViewById(R.id.bottom_navigation) ?: return

        bottomNav?.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> { navigateFromSidebar("home"); true }
                R.id.nav_live -> { navigateFromSidebar("live"); true }
                R.id.nav_movies -> { navigateFromSidebar("vod"); true }
                R.id.nav_series -> { navigateFromSidebar("series"); true }
                R.id.nav_search -> { navigateFromSidebar("search"); true }
                else -> false
            }
        }

        // Sync bottom nav highlight when fragments change
        supportFragmentManager.addOnBackStackChangedListener { syncBottomNav() }
    }

    /** Update bottom nav selected item to match the currently visible fragment. */
    private fun syncBottomNav() {
        val nav = bottomNav ?: return
        val fragment = supportFragmentManager.findFragmentById(R.id.main_container)
        val itemId = when (fragment) {
            is HomeFragment, is com.ooustream.iptv.home.hub.HomeHubFragment -> R.id.nav_home
            is LiveTvFragment, is com.ooustream.iptv.livetv.bleed.LiveFullBleedFragment -> R.id.nav_live
            is VodFragment, is com.ooustream.iptv.vod.spotlight.MoviesSpotlightFragment -> R.id.nav_movies
            is SeriesFragment, is com.ooustream.iptv.series.spotlight.SeriesSpotlightFragment -> R.id.nav_series
            is SearchFragment -> R.id.nav_search
            else -> null
        }

        // Hide bottom nav during player / multiview, show otherwise
        val hideNav = com.ooustream.iptv.player.PlayerLauncher.isPlayer(fragment) || fragment is MultiViewFragment
                || fragment is IntroSplashFragment || fragment is LoginFragment
        nav.visibility = if (hideNav) View.GONE else View.VISIBLE

        // Reclaim the reserved nav strip when the bar is hidden — otherwise main_container keeps
        // its 56dp bottom margin and a dead black bar sits under the fullscreen player / MultiView
        // / Login. Mirror the margin to the bar's visibility.
        findViewById<View>(R.id.main_container)?.let { container ->
            (container.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                val target = if (hideNav) 0
                    else resources.getDimensionPixelSize(R.dimen.bottom_nav_height)
                if (lp.bottomMargin != target) {
                    lp.bottomMargin = target
                    container.layoutParams = lp
                }
            }
        }

        // Silently update the selected item (don't re-trigger listener)
        if (itemId != null && nav.selectedItemId != itemId) {
            nav.setOnItemSelectedListener(null)
            nav.selectedItemId = itemId
            nav.setOnItemSelectedListener { item ->
                when (item.itemId) {
                    R.id.nav_home -> { navigateFromSidebar("home"); true }
                    R.id.nav_live -> { navigateFromSidebar("live"); true }
                    R.id.nav_movies -> { navigateFromSidebar("vod"); true }
                    R.id.nav_series -> { navigateFromSidebar("series"); true }
                    R.id.nav_search -> { navigateFromSidebar("search"); true }
                    else -> false
                }
            }
        }
    }

    /**
     * Determines if the quick sidebar is allowed to open for the current fragment.
     * Sidebar is TV-only — mobile uses bottom navigation.
     */
    private fun isSidebarAllowedForCurrentFragment(): Boolean {
        if (!DeviceUtils.isTV(this)) return false
        val fragment = supportFragmentManager.findFragmentById(R.id.main_container)
        return when (fragment) {
            is HomeFragment,
            is com.ooustream.iptv.home.hub.HomeHubFragment,
            is com.ooustream.iptv.livetv.bleed.LiveFullBleedFragment,
            is VodFragment,
            is SeriesFragment,
            is FavoritesFragment,
            is SearchFragment,
            is SettingsFragment -> true
            else -> false
        }
    }

    /** Full-bleed Live TV on TV (trial); phones keep the Leanback screen, built for touch. */
    fun liveTvScreen(): androidx.fragment.app.Fragment =
        if (DeviceUtils.isTV(this)) com.ooustream.iptv.livetv.bleed.LiveFullBleedFragment() else LiveTvFragment()

    fun navigateFromSidebar(itemId: String) {
        val currentFragment = supportFragmentManager.findFragmentById(R.id.main_container)

        // Don't navigate to the same section
        val isSameSection = when (itemId) {
            "home" -> currentFragment is HomeFragment ||
                currentFragment is com.ooustream.iptv.home.hub.HomeHubFragment
            "live" -> currentFragment is LiveTvFragment || currentFragment is com.ooustream.iptv.livetv.bleed.LiveFullBleedFragment
            "vod" -> currentFragment is VodFragment ||
                currentFragment is com.ooustream.iptv.vod.spotlight.MoviesSpotlightFragment
            "series" -> currentFragment is SeriesFragment || currentFragment is com.ooustream.iptv.series.spotlight.SeriesSpotlightFragment
            "favorites" -> currentFragment is FavoritesFragment
            "search" -> currentFragment is SearchFragment
            "settings" -> currentFragment is SettingsFragment
            else -> false
        }
        if (isSameSection) return

        when (itemId) {
            "home" -> navigateToHome()
            else -> {
                val fragment = when (itemId) {
                    "live" -> liveTvScreen()
                    "vod" -> com.ooustream.iptv.vod.spotlight.MoviesSpotlightFragment()
                    "series" -> if (DeviceUtils.isTV(this)) com.ooustream.iptv.series.spotlight.SeriesSpotlightFragment() else SeriesFragment()
                    "favorites" -> FavoritesFragment()
                    "search" -> SearchFragment()
                    "settings" -> SettingsFragment()
                    else -> return
                }
                // Pop back to home first so we don't pile up sidebar navigations
                supportFragmentManager.popBackStackImmediate(null,
                    androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
                val tx = supportFragmentManager.beginTransaction()
                FragmentTransitions.apply(tx, TransitionDirection.FORWARD)
                tx.replace(R.id.main_container, fragment)
                    .addToBackStack(null)
                    .commit()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val fragment = supportFragmentManager.findFragmentById(R.id.main_container)

        // Never let Back exit during intro splash
        if (fragment is IntroSplashFragment) return

        // Exit confirmation on Home screen
        if ((fragment is HomeFragment || fragment is com.ooustream.iptv.home.hub.HomeHubFragment) &&
            supportFragmentManager.backStackEntryCount == 0
        ) {
            AlertDialog.Builder(this)
                .setTitle(R.string.exit_title)
                .setMessage(R.string.exit_message)
                .setPositiveButton(R.string.exit) { _, _ -> finish() }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }

        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Forward full key events (ACTION_DOWN + ACTION_UP) for long-press detection
        val fragment = supportFragmentManager.findFragmentById(R.id.main_container)
        if (fragment is KeyEventHandler) {
            if (fragment.onFullKeyEvent(event)) return true
        }

        // Guard against Android framework focus crash during fragment transitions.
        // ViewGroup.offsetRectBetweenParentAndChild throws IllegalArgumentException
        // when a detached view is still referenced by the focus navigation system.
        try {
            if (event.action == KeyEvent.ACTION_DOWN) {
                // If sidebar is open, let it handle the key event first
                if (sidebar?.isOpen == true) {
                    if (sidebar?.handleKeyEvent(event.keyCode) == true) return true
                    // While sidebar is open, DPAD_UP/DOWN navigation within
                    // the sidebar is handled by the Android focus system
                    return super.dispatchKeyEvent(event)
                }

                // Route to fragment's key event handler
                if (fragment is KeyEventHandler) {
                    if (fragment.onKeyEvent(event.keyCode)) return true
                }

                // For DPAD_LEFT on allowed fragments: double-tap at the left edge opens sidebar.
                // Normal left navigation is never blocked.
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && isSidebarAllowedForCurrentFragment()) {
                    val focused = currentFocus
                    // A Compose screen is one View, so focusSearch can't see its edges; the Hub
                    // says itself when it allows the menu (only from the hero's Play button).
                    val atLeftEdge = if (fragment is com.ooustream.iptv.common.compose.SidebarGate) {
                        fragment.allowsSidebar()
                    } else {
                        focused != null && focused.focusSearch(View.FOCUS_LEFT) == null
                    }
                    if (atLeftEdge) {
                        val now = System.currentTimeMillis()
                        if (now - lastLeftEdgeTime < 500) {
                            lastLeftEdgeTime = 0
                            sidebar?.show()
                            return true
                        }
                        lastLeftEdgeTime = now
                    } else {
                        lastLeftEdgeTime = 0
                    }
                }
            }
            return super.dispatchKeyEvent(event)
        } catch (_: IllegalArgumentException) {
            // Swallow — view hierarchy is mid-transition, focus target detached
            return true
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.let { handleDeepLink(it) }
    }

    private fun handleDeepLink(intent: Intent, deferToStartupFlow: Boolean = false) {
        val target = searchRequestTarget(intent) ?: DeepLinkRouter.parse(intent.data) ?: return

        // Defer when not authenticated (consumed after login) OR when the splash/auto-login
        // startup flow is about to run (it replaces main_container and would wipe an
        // immediate navigation) — navigateToHome() consumes pendingDeepLink either way.
        val hasCredentials = credentialStore.load() != null
        if (!hasCredentials || deferToStartupFlow) {
            pendingDeepLink = target
            return
        }

        navigateToDeepLink(target)
    }

    /**
     * A system search request (ACTION_SEARCH — Fire TV / Android TV voice or global search
     * handing us a query). The manifest has registered for it since v1, but nothing read the
     * query until v5.2.2, so it opened nothing.
     */
    private fun searchRequestTarget(intent: Intent): DeepLinkTarget? {
        if (intent.action != Intent.ACTION_SEARCH) return null
        val query = intent.getStringExtra(android.app.SearchManager.QUERY)?.trim()?.take(200)
        if (query.isNullOrBlank()) return null
        streamDiagnosticLogger.logAppEvent("VOICE_SEARCH_REQUEST", "len=${query.length}")
        return DeepLinkTarget.Search(query)
    }

    /**
     * `ooustream://playtest/...` — the same stream in the VLC player or the Classic player, built
     * the same way for both, so the two engines can be compared title for title.
     */
    /**
     * A link to a movie opens only when parental filtering would show that movie. With filtering
     * on, a title the catalogue does not list (adult titles are left out of it) is refused: an
     * unknown category is never treated as allowed.
     */
    private suspend fun vodLinkAllowed(streamId: Int): Boolean {
        contentFilterManager.awaitLoaded()
        if (!contentFilterManager.isFilteringActive) return true
        val categoryId = try {
            catalogCache.vod().firstOrNull { it.streamId == streamId }?.categoryId
        } catch (_: Exception) {
            null
        }
        return contentFilterManager.isSavedVisible("vod", categoryId)
    }

    private fun refuseBlockedLink(type: String, id: Int) {
        streamDiagnosticLogger.logAppEvent("DEEP_LINK_BLOCKED", "type=$type id=$id reason=parental")
        android.widget.Toast.makeText(
            this, "That isn't available with parental controls on.", android.widget.Toast.LENGTH_LONG
        ).show()
    }

    /** The PIN is asked again once the app has been left: see ParentalControlManager.relock. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) parentalControlManager.relock()
    }

    private fun openPlayTest(requested: DeepLinkTarget.PlayTest) {
        lifecycleScope.launch {
            val target = if (requested.query != null) {
                resolvePlayTestByName(requested) ?: run {
                    android.util.Log.w("OOUSTREAM_PLAYTEST", "NOT_FOUND kind=${requested.kind} q=${requested.query} " +
                        "s=${requested.season} e=${requested.episode}")
                    return@launch
                }
            } else requested
            var name = target.query ?: "${target.kind} ${target.id}"
            var icon = ""
            val type: ContentType
            val url: String
            when (target.kind) {
                "live" -> {
                    type = ContentType.LIVE
                    url = contentRepository.buildLiveStreamUrl(target.id)
                    contentFilterManager.awaitLoaded()
                    val all = contentFilterManager.filterContent(
                        "live",
                        try { contentRepository.getLiveStreams() } catch (_: Exception) { emptyList() }
                    ) { it.categoryId }
                    val idx = all.indexOfFirst { it.streamId == target.id }
                    if (idx < 0 && contentFilterManager.isFilteringActive) {
                        refuseBlockedLink("live", target.id)
                        return@launch
                    }
                    all.getOrNull(idx)?.let { ch ->
                        com.ooustream.iptv.player.ChannelListHolder.channels = all
                        com.ooustream.iptv.player.ChannelListHolder.currentIndex = idx
                        name = ch.name
                        icon = ch.streamIcon ?: ""
                    }
                }
                "vod" -> {
                    if (!vodLinkAllowed(target.id)) {
                        refuseBlockedLink("vod", target.id)
                        return@launch
                    }
                    type = ContentType.VOD
                    val info = try { contentRepository.getVodInfo(target.id) } catch (_: Exception) { null }
                    val ext = target.ext
                        ?: info?.movieData?.containerExtension?.takeIf { it.isNotBlank() }
                        ?: "mp4"
                    info?.movieData?.name?.takeIf { it.isNotBlank() }?.let { name = it }
                    url = contentRepository.buildVodStreamUrl(target.id, ext)
                }
                else -> {
                    type = ContentType.SERIES
                    url = contentRepository.buildSeriesStreamUrl(target.id, target.ext ?: "mkv")
                }
            }
            val fragment: androidx.fragment.app.Fragment = if (target.vlc) {
                com.ooustream.iptv.player.vlc.VlcPlaybackFragment.newInstance(
                    streamUrl = url, contentType = type, streamId = target.id.toString(),
                    streamName = name, streamIcon = icon, forceStartFromBeginning = target.startMs < 0,
                    startPositionMs = target.startMs, verbose = target.verbose,
                )
            } else {
                OoustreamPlaybackFragment.newInstance(
                    streamUrl = url, contentType = type, streamId = target.id.toString(),
                    streamName = name, streamIcon = icon, forceStartFromBeginning = target.startMs < 0,
                    startPositionMs = target.startMs,
                )
            }
            streamDiagnosticLogger.logAppEvent(
                "PLAYTEST", "engine=${if (target.vlc) "vlc" else "classic"} kind=${target.kind} id=${target.id}"
            )
            if (supportFragmentManager.isStateSaved) return@launch
            val tx = supportFragmentManager.beginTransaction()
            FragmentTransitions.apply(tx, TransitionDirection.PLAYER)
            tx.replace(R.id.main_container, fragment).addToBackStack(null).commit()
        }
    }

    /** `playtest/find/...`: best title match in the catalogue, then the episode's id and file type. */
    private suspend fun resolvePlayTestByName(t: DeepLinkTarget.PlayTest): DeepLinkTarget.PlayTest? {
        val ranker = com.ooustream.iptv.search.SearchRanker
        val q = ranker.parseQuery(t.query ?: return null)
        return try {
            if (t.kind == "vod") {
                val prefix = t.namePrefix
                val best = contentRepository.getVodStreams()
                    .filter { prefix == null || it.name.startsWith(prefix, ignoreCase = true) }
                    .maxByOrNull { ranker.titleScore(it.name, q) }
                    ?.takeIf { ranker.titleScore(it.name, q) > 0 } ?: return null
                android.util.Log.w("OOUSTREAM_PLAYTEST", "RESOLVED vod id=${best.streamId} " +
                    "ext=${best.containerExtension} name=${best.name}")
                t.copy(id = best.streamId, ext = t.ext ?: best.containerExtension, query = best.name)
            } else {
                val series = contentRepository.getSeries()
                    .maxByOrNull { ranker.titleScore(it.name, q) }
                    ?.takeIf { ranker.titleScore(it.name, q) > 0 } ?: return null
                val info = contentRepository.getSeriesInfo(series.seriesId)
                val ep = info.episodes?.get(t.season.toString())?.firstOrNull { it.episodeNum == t.episode }
                val epId = ep?.id?.toIntOrNull()
                android.util.Log.w("OOUSTREAM_PLAYTEST", "RESOLVED series=${series.seriesId} name=${series.name} " +
                    "s=${t.season} e=${t.episode} episodeId=$epId ext=${ep?.containerExtension} title=${ep?.title} " +
                    "listed=${ep?.info?.video?.codecName} ${ep?.info?.video?.width}x${ep?.info?.video?.height} " +
                    "audio=${ep?.info?.audio?.codecName} ${ep?.info?.audio?.channels}ch bitrate=${ep?.info?.bitrate} " +
                    "seasons=${info.episodes?.keys}")
                if (epId == null || epId <= 0) return null
                t.copy(id = epId, ext = t.ext ?: ep.containerExtension,
                    query = "${series.name} S${t.season} E${t.episode}")
            }
        } catch (e: Exception) {
            android.util.Log.w("OOUSTREAM_PLAYTEST", "RESOLVE_FAILED $e")
            null
        }
    }

    private fun navigateToDeepLink(target: DeepLinkTarget) {
        when (target) {
            is DeepLinkTarget.Home -> navigateToHome()
            is DeepLinkTarget.LiveTv -> {
                supportFragmentManager.popBackStackImmediate(null,
                    androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
                val tx = supportFragmentManager.beginTransaction()
                FragmentTransitions.apply(tx, TransitionDirection.FORWARD)
                tx.replace(R.id.main_container, liveTvScreen())
                    .addToBackStack(null)
                    .commit()
            }
            is DeepLinkTarget.OldLive -> supportFragmentManager.beginTransaction()
                .replace(R.id.main_container, LiveTvFragment()).addToBackStack(null).commit()
            is DeepLinkTarget.Movies -> navigateFromSidebar("vod")
            is DeepLinkTarget.OldHome -> supportFragmentManager.beginTransaction()
                .replace(R.id.main_container, HomeFragment()).addToBackStack(null).commit()
            is DeepLinkTarget.Favorites -> {
                supportFragmentManager.popBackStackImmediate(null,
                    androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
                val tx = supportFragmentManager.beginTransaction()
                FragmentTransitions.apply(tx, TransitionDirection.FORWARD)
                tx.replace(R.id.main_container, FavoritesFragment())
                    .addToBackStack(null)
                    .commit()
            }
            is DeepLinkTarget.Guide -> navigateToEpgGuide(null, null)
            is DeepLinkTarget.CatchUp -> supportFragmentManager.beginTransaction()
                .replace(R.id.main_container, com.ooustream.iptv.catchup.CatchUpFragment())
                .addToBackStack(null)
                .commit()
            is DeepLinkTarget.Live -> {
                val streamId = target.streamId.toIntOrNull() ?: return
                val streamUrl = contentRepository.buildLiveStreamUrl(streamId)
                // Resolve the real channel name/logo and seed the full channel list so
                // CH+/- zapping works after a deep-link tune-in (previously a placeholder
                // "Channel 1234" with a dead zap list).
                lifecycleScope.launch {
                    val allChannels = try {
                        contentRepository.getLiveStreams()
                    } catch (_: Exception) {
                        emptyList()
                    }
                    // A link plays only what the Live TV screen would show: the zap list is the
                    // FILTERED list, and a channel that is not in it does not open.
                    contentFilterManager.awaitLoaded()
                    val visible = contentFilterManager.filterContent("live", allChannels) { it.categoryId }
                    val idx = visible.indexOfFirst { it.streamId == streamId }
                    val channel = visible.getOrNull(idx)
                    if (channel == null && contentFilterManager.isFilteringActive) {
                        refuseBlockedLink("live", streamId)
                        return@launch
                    }
                    if (channel != null) {
                        com.ooustream.iptv.player.ChannelListHolder.channels = visible
                        com.ooustream.iptv.player.ChannelListHolder.currentIndex = idx
                    }
                    val fragment = com.ooustream.iptv.player.PlayerLauncher.newInstance(
                        streamUrl = streamUrl,
                        contentType = ContentType.LIVE,
                        streamId = target.streamId,
                        streamName = channel?.name ?: "Channel ${target.streamId}",
                        streamIcon = channel?.streamIcon ?: ""
                    )
                    if (supportFragmentManager.isStateSaved) return@launch
                    val tx = supportFragmentManager.beginTransaction()
                    FragmentTransitions.apply(tx, TransitionDirection.PLAYER)
                    tx.replace(R.id.main_container, fragment)
                        .addToBackStack(null)
                        .commit()
                }
            }
            is DeepLinkTarget.Vod -> {
                val streamId = target.streamId.toIntOrNull() ?: return
                val streamUrl = contentRepository.buildVodStreamUrl(streamId, "mp4")
                lifecycleScope.launch {
                    if (!vodLinkAllowed(streamId)) {
                        refuseBlockedLink("vod", streamId)
                        return@launch
                    }
                    val fragment = com.ooustream.iptv.player.PlayerLauncher.newInstance(
                        streamUrl = streamUrl,
                        contentType = ContentType.VOD,
                        streamId = target.streamId,
                        streamName = "Movie ${target.streamId}"
                    )
                    if (supportFragmentManager.isStateSaved) return@launch
                    val tx = supportFragmentManager.beginTransaction()
                    FragmentTransitions.apply(tx, TransitionDirection.PLAYER)
                    tx.replace(R.id.main_container, fragment)
                        .addToBackStack(null)
                        .commit()
                }
            }
            is DeepLinkTarget.PlayTest -> openPlayTest(target)
            is DeepLinkTarget.Series -> {
                supportFragmentManager.popBackStackImmediate(null,
                    androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
                val tx = supportFragmentManager.beginTransaction()
                FragmentTransitions.apply(tx, TransitionDirection.FORWARD)
                tx.replace(R.id.main_container, SeriesFragment())
                    .addToBackStack(null)
                    .commit()
            }
            is DeepLinkTarget.Search -> {
                supportFragmentManager.popBackStackImmediate(null,
                    androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
                val tx = supportFragmentManager.beginTransaction()
                FragmentTransitions.apply(tx, TransitionDirection.FORWARD)
                tx.replace(R.id.main_container, SearchFragment.newInstance(target.query))
                    .addToBackStack(null)
                    .commit()
            }
        }
    }

    fun navigateToHome() {
        // If there's a pending deep link from before auth, navigate there instead
        val pending = pendingDeepLink
        pendingDeepLink = null
        if (pending != null) {
            navigateToDeepLink(pending)
            return
        }

        // Clear back stack so Home is the root.
        // Skip the pop entirely if state is already saved (splash animation finishing while
        // app backgrounded) — commitAllowingStateLoss below handles the replace safely.
        if (!supportFragmentManager.isStateSaved) {
            try {
                supportFragmentManager.popBackStackImmediate(null,
                    androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
            } catch (_: IllegalStateException) {
                // Race condition: state saved between check and call — proceed anyway
            }
        }
        val tx = supportFragmentManager.beginTransaction()
        FragmentTransitions.apply(tx, TransitionDirection.HOME)
        // Trial (Kotlin 2 branch): design 3 "Hub" in Compose replaces the Leanback HomeFragment.
        tx.replace(R.id.main_container, com.ooustream.iptv.home.hub.HomeHubFragment())
            .commitAllowingStateLoss()
        syncBottomNav()
    }

    fun navigateToMultiView(seedChannel: LiveStream? = null, streamUrl: String? = null) {
        val tx = supportFragmentManager.beginTransaction()
        FragmentTransitions.apply(tx, TransitionDirection.FORWARD)
        tx.replace(R.id.main_container, MultiViewFragment.newInstance(seedChannel, streamUrl))
            .addToBackStack(null)
            .commit()
    }

    /** Open the EPG grid guide, scoped to [categoryId] (null → favorites/first category). */
    fun navigateToEpgGuide(categoryId: String?, categoryName: String?) {
        val tx = supportFragmentManager.beginTransaction()
        FragmentTransitions.apply(tx, TransitionDirection.FORWARD)
        tx.replace(
            R.id.main_container,
            com.ooustream.iptv.epg.guide.EpgGridFragment.newInstance(categoryId, categoryName)
        )
            .addToBackStack(null)
            .commit()
    }

    fun navigateToLogin() {
        // Clear back stack so Login is the root
        supportFragmentManager.popBackStackImmediate(null,
            androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        supportFragmentManager.beginTransaction()
            .replace(R.id.main_container, LoginFragment())
            .commit()
        // Login commits don't hit the back-stack listener, so hide the nav chrome deterministically
        // (logout arrives here from Home where the bar is visible).
        bottomNav?.visibility = View.GONE
        findViewById<View>(R.id.main_container)?.let { container ->
            (container.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                if (lp.bottomMargin != 0) {
                    lp.bottomMargin = 0
                    container.layoutParams = lp
                }
            }
        }
    }
}
