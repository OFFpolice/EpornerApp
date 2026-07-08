package com.offpolice.eporner

import java.io.File
import android.content.ClipboardManager
import android.content.ClipData
import android.widget.Toast
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import android.graphics.Color
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.offpolice.eporner.adapter.VideoAdapter
import com.offpolice.eporner.databinding.ActivityMainBinding
import com.offpolice.eporner.network.EpornerClient
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import android.app.Dialog
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.WindowInsetsControllerCompat
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.view.GestureDetector
import android.view.MotionEvent
import android.os.Build

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var videoAdapter: VideoAdapter
    private lateinit var favoritesAdapter: VideoAdapter
    private var isHeaderVisible: Boolean = true
    private var isScrollToTopVisible = false
    private var currentLangCode = "system"
    private var currentTabName: String? = null
    private var dismissBannerRunnable: Runnable? = null
    private val bannerHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val moshiLocal by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    private var currentQuery: String = ""
    private var currentPage: Int = 1
    private var isLoading: Boolean = false
    private var reachedEnd: Boolean = false

    private var activeVideo: com.offpolice.eporner.model.Video? = null
    private var exoPlayer: ExoPlayer? = null
    private var fullscreenDialog: Dialog? = null
    private var fullscreenBackButton: View? = null
    private var activeVideoQualities: Map<String, String> = emptyMap()
    private var selectedQuality: String? = null

    private var lastTapTime = 0L
    private var seekAccumulation = 0
    private var isSeekingLeft = false
    private val seekResetHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var seekResetRunnable: Runnable? = null
    private var singleTapRunnable: Runnable? = null

    private val backPressedCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (binding.splashContainer.visibility == View.VISIBLE) {
                // Do nothing, consume back press during splash
            } else if (binding.languageSelectionScreenContainer.visibility == View.VISIBLE) {
                closeLanguageSelection()
            } else if (binding.modalOverlay.visibility == View.VISIBLE) {
                closePlayer()
            } else if (binding.searchHistoryContainer.visibility == View.VISIBLE) {
                hideSearchHistory()
            } else if (getSavedTab() != "home") {
                switchTab("home")
            } else if (binding.searchInput.text?.isNotEmpty() == true) {
                clearSearchInput()
            }
        }
    }

    private fun updateBackCallbackState() {
        val isLangScreenActive = binding.languageSelectionScreenContainer.visibility == View.VISIBLE
        val isSplashActive = binding.splashContainer.visibility == View.VISIBLE
        val isPlayerActive = binding.modalOverlay.visibility == View.VISIBLE && activeVideo != null
        val isSearchActive = binding.searchHistoryContainer.visibility == View.VISIBLE
        val isNotHomeTab = getSavedTab() != "home"
        backPressedCallback.isEnabled = isLangScreenActive || isSplashActive || isPlayerActive || isSearchActive || isNotHomeTab || (binding.searchInput.text?.isNotEmpty() == true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Enforce dark mode
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        
        // Ensure WebView wasm cache directory exists to prevent Chromium opendir error logs
        try {
            val wasmDir = File(cacheDir, "WebView/Default/HTTP Cache/Code Cache/wasm")
            if (!wasmDir.exists()) {
                wasmDir.mkdirs()
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Failed to pre-create WebView wasm directory", e)
        }

        // Initialize View Binding
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Ensure status bar and navigation bar icons are styled for a dark themed environment
        val windowInsetsController = WindowCompat.getInsetsController(window, window.decorView)
        windowInsetsController.isAppearanceLightStatusBars = false
        windowInsetsController.isAppearanceLightNavigationBars = false

        // Setup Dynamic Safe Area handling
        setupSafeAreas()

        // Setup OnBackPressedCallback
        onBackPressedDispatcher.addCallback(this, backPressedCallback)

        // Setup WebView properties
        setupWebView()

        // Setup RecyclerView
        setupRecyclerView()

        // Setup Search Views
        setupSearchListeners()

        // Initialize display state
        hideAllStatusMessages()
        updateClearButtonVisibility()

        // Initialize user preferred language localization
        val savedLang = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).getString("lang_code", "system") ?: "system"
        applyLocalization(savedLang)

        // Setup dynamic bottom navigation bar
        setupBottomNavBar()

        // Setup preferences listeners (languages and themes)
        setupSettingsListeners()

        // Setup Scroll To Top Listener
        binding.btnScrollToTop.setOnClickListener {
            scrollToTop()
        }

        // Initialize Telegram Search Button
        binding.btnTelegramSearch.translationY = 150f * resources.displayMetrics.density
        binding.btnTelegramSearch.alpha = 0f
        binding.btnTelegramSearch.setOnClickListener {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/jisou?start=a_1741564693"))
                startActivity(intent)
            } catch (e: Exception) {
                android.widget.Toast.makeText(this, "Could not open link", android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        // Initialize Chinese Search Chat Button
        binding.btnChineseSearchChat.translationY = 150f * resources.displayMetrics.density
        binding.btnChineseSearchChat.alpha = 0f
        binding.btnChineseSearchChat.setOnClickListener {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/ChineseSearchChat"))
                startActivity(intent)
            } catch (e: Exception) {
                android.widget.Toast.makeText(this, "Could not open link", android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        // Setup Favorites toggle click listeners in active player
        setupFavoriteToggleButton()

        // Setup Player controls and listeners
        setupPlayerListeners()

        // Start premium Netflix-themed splash animation
        runSplashAnimation()
    }

    private fun setupSafeAreas() {
        val initialHeaderTop = binding.headerSection.paddingTop
        val initialRvBottom = binding.videosRecyclerView.paddingBottom
        val initialModalHeaderTop = binding.modalHeader.paddingTop
        val initialModalScrollBottom = binding.modalScrollView.paddingBottom
        val initialLanguageHeaderTop = binding.languageHeader.paddingTop
        val initialLanguageScrollBottom = binding.languageSelectionScrollView.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())

            binding.headerSection.setPadding(
                binding.headerSection.paddingLeft,
                initialHeaderTop + systemBars.top,
                binding.headerSection.paddingRight,
                binding.headerSection.paddingBottom
            )

            binding.bottomNavBar.setPadding(
                binding.bottomNavBar.paddingLeft,
                binding.bottomNavBar.paddingTop,
                binding.bottomNavBar.paddingRight,
                systemBars.bottom
            )

            binding.headerSection.post {
                if (isDestroyed || isFinishing) return@post
                val headerHeight = binding.headerSection.height
                val bottomHeight = binding.bottomNavBar.height

                binding.videosRecyclerView.setPadding(
                    binding.videosRecyclerView.paddingLeft,
                    headerHeight,
                    binding.videosRecyclerView.paddingRight,
                    bottomHeight
                )
                binding.videosRecyclerView.clipToPadding = false

                binding.favoritesRecyclerView.setPadding(
                    binding.favoritesRecyclerView.paddingLeft,
                    headerHeight,
                    binding.favoritesRecyclerView.paddingRight,
                    bottomHeight
                )
                binding.favoritesRecyclerView.clipToPadding = false

                binding.aboutContainer.setPadding(
                    binding.aboutContainer.paddingLeft,
                    headerHeight,
                    binding.aboutContainer.paddingRight,
                    bottomHeight
                )
                binding.aboutContainer.clipToPadding = false

                binding.settingsContainer.setPadding(
                    binding.settingsContainer.paddingLeft,
                    headerHeight,
                    binding.settingsContainer.paddingRight,
                    bottomHeight
                )
                binding.settingsContainer.clipToPadding = false

                binding.searchHistoryContainer.setPadding(
                    binding.searchHistoryContainer.paddingLeft,
                    headerHeight,
                    binding.searchHistoryContainer.paddingRight,
                    bottomHeight
                )
                binding.searchHistoryContainer.clipToPadding = false
            }

            binding.modalHeader.setPadding(
                binding.modalHeader.paddingLeft,
                initialModalHeaderTop + systemBars.top,
                binding.modalHeader.paddingRight,
                binding.modalHeader.paddingBottom
            )

            binding.modalScrollView.setPadding(
                binding.modalScrollView.paddingLeft,
                binding.modalScrollView.paddingTop,
                binding.modalScrollView.paddingRight,
                initialModalScrollBottom + systemBars.bottom
            )

            binding.languageHeader.setPadding(
                binding.languageHeader.paddingLeft,
                initialLanguageHeaderTop + systemBars.top,
                binding.languageHeader.paddingRight,
                binding.languageHeader.paddingBottom
            )

            binding.languageSelectionScrollView.setPadding(
                binding.languageSelectionScrollView.paddingLeft,
                binding.languageSelectionScrollView.paddingTop,
                binding.languageSelectionScrollView.paddingRight,
                initialLanguageScrollBottom + systemBars.bottom
            )
            binding.languageSelectionScrollView.clipToPadding = false

            insets
        }
    }

    private fun setupWebView() {
        binding.modalWebView.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    return false // Let WebView load pages internally
                }
            }
            webChromeClient = object : WebChromeClient() {
                private var customView: View? = null
                private var customViewCallback: CustomViewCallback? = null
                private var originalOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (customView != null) {
                        onHideCustomView()
                        return
                    }

                    customView = view
                    customViewCallback = callback
                    originalOrientation = requestedOrientation

                    // Rotate screen to landscape
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

                    // Hide system UI (StatusBar and NavigationBar)
                    window?.let { win ->
                        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(win, false)
                        androidx.core.view.WindowInsetsControllerCompat(win, win.decorView).let { controller ->
                            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        }
                    }

                    // Add custom view to decorView
                    val decorView = window?.decorView as? FrameLayout
                    customView?.let { cv ->
                        cv.setBackgroundColor(android.graphics.Color.BLACK)
                        decorView?.addView(cv, FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        ))
                    }
                }

                override fun onHideCustomView() {
                    val decorView = window?.decorView as? FrameLayout ?: return
                    customView?.let { cv ->
                        decorView.removeView(cv)
                    }
                    customView = null
                    customViewCallback?.onCustomViewHidden()
                    customViewCallback = null

                    // Restore orientation
                    requestedOrientation = originalOrientation

                    // Restore system UI
                    window?.let { win ->
                        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(win, true)
                        androidx.core.view.WindowInsetsControllerCompat(win, win.decorView).let { controller ->
                            controller.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                        }
                    }
                }
            }
        }
    }

    private fun setupRecyclerView() {
        videoAdapter = VideoAdapter(
            isFavoriteCheck = { video -> isFavorite(video) },
            onFavoriteClick = { video ->
                toggleFavoriteState(video)
            },
            onPlayClick = { video -> openPlayer(video) }
        )

        binding.videosRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = videoAdapter

            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    
                    val scrollOffset = recyclerView.computeVerticalScrollOffset()
                    if (getSavedTab() == "home") {
                        updateScrollToTopButtonVisibility(scrollOffset)
                    }

                    val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return

                    // Header sliding animation on scroll
                    if (!recyclerView.canScrollVertically(-1)) {
                        showHeader()
                    } else if (dy > 15) {
                        hideHeader()
                    } else if (dy < -15) {
                        showHeader()
                    }

                    if (isLoading || reachedEnd || currentQuery.isEmpty()) return

                    val totalItemCount = layoutManager.itemCount
                    val lastVisibleItemPosition = layoutManager.findLastVisibleItemPosition()

                    // Request next page when scrolling near the bottom (5 items remaining threshold)
                    if (lastVisibleItemPosition >= totalItemCount - 5) {
                        loadVideos(isNewSearch = false)
                    }
                }
            })
        }

        // Initialize Favorites Recycler List
        favoritesAdapter = VideoAdapter(
            isFavoriteCheck = { video -> isFavorite(video) },
            onFavoriteClick = { video ->
                toggleFavoriteState(video)
            },
            onPlayClick = { video -> openPlayer(video) }
        )

        binding.favoritesRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = favoritesAdapter

            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    
                    val scrollOffset = recyclerView.computeVerticalScrollOffset()
                    if (getSavedTab() == "favorites") {
                        updateScrollToTopButtonVisibility(scrollOffset)
                    }

                    if (!recyclerView.canScrollVertically(-1)) {
                        showHeader()
                    } else if (dy > 15) {
                        hideHeader()
                    } else if (dy < -15) {
                        showHeader()
                    }
                }
            })
        }

        // Initialize scroll change listeners for simple container ScrollViews
        binding.aboutContainer.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            val dy = scrollY - oldScrollY
            if (getSavedTab() == "about") {
                updateScrollToTopButtonVisibility(scrollY)
            }
            if (scrollY == 0) {
                showHeader()
            } else if (dy > 15) {
                hideHeader()
            } else if (dy < -15) {
                showHeader()
            }
        }

        binding.settingsContainer.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            val dy = scrollY - oldScrollY
            if (getSavedTab() == "settings") {
                updateScrollToTopButtonVisibility(scrollY)
            }
            if (scrollY == 0) {
                showHeader()
            } else if (dy > 15) {
                hideHeader()
            } else if (dy < -15) {
                showHeader()
            }
        }
    }

    private fun setupSearchListeners() {
        // Text watcher for clear input indicator (X)
        binding.searchInput.doAfterTextChanged { text ->
            updateClearButtonVisibility()
            updateBackCallbackState()
        }

        // Action actionSearch key handler (Keyboard enter key)
        binding.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch()
                true
            } else {
                false
            }
        }

        // Click listeners
        binding.clearBtn.setOnClickListener {
            clearSearchInput()
        }

        binding.searchBtn.setOnClickListener {
            performSearch()
        }

        binding.modalBack.setOnClickListener {
            closePlayer()
        }

        binding.copyLinksBtn.setOnClickListener {
            val video = activeVideo
            if (video != null) {
                val pageLink = video.url ?: ""
                if (pageLink.isNotEmpty()) {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newPlainText("Video Link", pageLink)
                    clipboard.setPrimaryClip(clip)
                    Toast.makeText(this, "Ссылка скопирована в буфер обмена!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Ссылка не найдена", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, "Видео не выбрано", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnModalTelegramSearch.setOnClickListener {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/jisou?start=a_1741564693"))
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(this, "Could not open link", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnModalChineseSearchChat.setOnClickListener {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/ChineseSearchChat"))
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(this, "Could not open link", Toast.LENGTH_SHORT).show()
            }
        }

        // Show search history list on search input focus or click
        binding.searchInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && getSavedTab() == "home") {
                showSearchHistory()
            }
        }
        binding.searchInput.setOnClickListener {
            if (getSavedTab() == "home") {
                showSearchHistory()
            }
        }

        // Setup clear history click listener
        binding.btnClearHistory.setOnClickListener {
            clearSearchHistory()
        }
    }

    private fun showFloatingPopupBanner(message: String) {
        dismissBannerRunnable?.let { bannerHandler.removeCallbacks(it) }

        binding.floatingPopupText.text = message
        
        binding.floatingPopupBanner.visibility = View.VISIBLE
        binding.floatingPopupBanner.alpha = 0f
        binding.floatingPopupBanner.translationY = -50f
        
        binding.floatingPopupBanner.animate()
            .alpha(1.0f)
            .translationY(0f)
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()

        dismissBannerRunnable = Runnable {
            binding.floatingPopupBanner.animate()
                .alpha(0f)
                .translationY(-30f)
                .setDuration(300)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction {
                    binding.floatingPopupBanner.visibility = View.GONE
                }
                .start()
        }
        bannerHandler.postDelayed(dismissBannerRunnable!!, 3500)
    }

    private fun performSearch() {
        val query = binding.searchInput.text.toString().trim()
        hideAllStatusMessages()
        showHeader()
        hideSearchHistory()
        
        // Hide soft keyboard
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)

        if (query.isEmpty()) {
            val resolvedCode = getResolvedLangCode()
            showFloatingPopupBanner(getLocalizedText("enter_query", resolvedCode))
            videoAdapter.clear()
            currentQuery = ""
            currentPage = 1
            reachedEnd = false
            return
        }

        saveSearchQuery(query)
        currentQuery = query
        loadVideos(isNewSearch = true)
    }

    private fun loadVideos(isNewSearch: Boolean) {
        if (isLoading) return
        if (currentQuery.isEmpty()) return
        if (reachedEnd && !isNewSearch) return

        if (isNewSearch) {
            currentPage = 1
            reachedEnd = false
            videoAdapter.clear()
            hideAllStatusMessages()
        }

        isLoading = true
        binding.searchBtn.isEnabled = false
        if (isNewSearch) {
            binding.mainLoadingLayout.visibility = View.VISIBLE
            videoAdapter.showLoader(false)
        } else {
            binding.mainLoadingLayout.visibility = View.GONE
            videoAdapter.showLoader(true)
        }

        lifecycleScope.launch {
            try {
                val response = EpornerClient.apiService.searchVideos(
                    query = currentQuery,
                    page = currentPage
                )
                
                val totalPages = response.totalPages ?: 0
                val videos = response.videos ?: emptyList()

                if (isNewSearch && videos.isEmpty()) {
                    hideAllStatusMessages()
                    binding.noResultsMessage.visibility = View.VISIBLE
                    reachedEnd = true
                    return@launch
                }

                if (isNewSearch) {
                    videoAdapter.setVideos(videos)
                } else {
                    videoAdapter.addVideos(videos)
                }

                currentPage++

                if (currentPage > totalPages) {
                    reachedEnd = true
                    hideAllStatusMessages()
                    if (videoAdapter.itemCount > 0) {
                        videoAdapter.showEndMessage(true, getLocalizedText("reached_end", getResolvedLangCode()))
                    }
                } else {
                    hideAllStatusMessages()
                }

            } catch (e: Exception) {
                Log.e("MainActivity", "API Connection error occurred", e)
                hideAllStatusMessages()
                binding.errorMessage.visibility = View.VISIBLE
                reachedEnd = false
            } finally {
                isLoading = false
                binding.searchBtn.isEnabled = true
                binding.mainLoadingLayout.visibility = View.GONE
                videoAdapter.showLoader(false)
            }
        }
    }

    private fun openPlayer(video: com.offpolice.eporner.model.Video) {
        val embedUrl = video.embed
        val pageUrl = video.url ?: ""
        if (embedUrl.isNullOrEmpty() && pageUrl.isEmpty()) return

        activeVideo = video
        binding.modalTitle.text = video.title ?: "Untitled"

        // Reset qualities
        activeVideoQualities = emptyMap()
        selectedQuality = null

        val fav = isFavorite(video)
        binding.btnToggleFavorite.text = if (fav) {
            getLocalizedText("remove_favorites", getResolvedLangCode())
        } else {
            getLocalizedText("add_favorites", getResolvedLangCode())
        }

        // Slide in from right to left
        binding.modalOverlay.translationX = resources.displayMetrics.widthPixels.toFloat()
        binding.modalOverlay.visibility = View.VISIBLE
        binding.modalOverlay.animate()
            .translationX(0f)
            .setDuration(350)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                updateBackCallbackState()
            }
            .start()

        updateBackCallbackState()

        // Handle URL extraction and custom native media player integration
        if (pageUrl.isNotEmpty()) {
            binding.playerLoadingLayout.visibility = View.VISIBLE
            binding.modalPlayerView.visibility = View.GONE
            binding.modalWebView.visibility = View.GONE

            lifecycleScope.launch {
                val formatsResult = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        if (!Python.isStarted()) {
                            Python.start(AndroidPlatform(applicationContext))
                        }
                        val py = Python.getInstance()
                        val module = py.getModule("ytdlp_helper")
                        module.callAttr("get_video_formats", pageUrl).toString()
                    } catch (e: Exception) {
                        Log.e("MainActivity", "Failed to extract video formats via yt-dlp", e)
                        ""
                    }
                }

                if (isDestroyed || isFinishing) return@launch
                binding.playerLoadingLayout.visibility = View.GONE

                val formatsMap = mutableMapOf<String, String>()
                if (formatsResult.isNotEmpty() && !formatsResult.startsWith("ERROR")) {
                    val formatsList = formatsResult.split("&&")
                    for (formatItem in formatsList) {
                        val parts = formatItem.split("||")
                        if (parts.size == 2) {
                            formatsMap[parts[0]] = parts[1]
                        }
                    }
                }

                activeVideoQualities = formatsMap

                if (formatsMap.isNotEmpty()) {
                    binding.modalPlayerView.visibility = View.VISIBLE
                    binding.modalWebView.visibility = View.GONE
                    
                    val sortedQualities = formatsMap.keys.sortedWith(Comparator { q1, q2 ->
                        val h1 = q1.replace("p", "").toIntOrNull() ?: 0
                        val h2 = q2.replace("p", "").toIntOrNull() ?: 0
                        h1.compareTo(h2)
                    })
                    
                    val defaultQuality = if (formatsMap.containsKey("720p")) "720p" else sortedQualities.last()
                    selectedQuality = defaultQuality
                    
                    val directUrl = formatsMap[defaultQuality] ?: formatsMap.values.first()
                    playDirectUrl(directUrl)
                } else {
                    // Fallback to webview embed player
                    binding.modalPlayerView.visibility = View.GONE
                    binding.modalWebView.visibility = View.VISIBLE
                    binding.modalWebView.loadUrl(embedUrl ?: "")
                    Toast.makeText(this@MainActivity, "Ошибка получения ссылки, загружен стандартный плеер", Toast.LENGTH_LONG).show()
                }
            }
        } else {
            binding.playerLoadingLayout.visibility = View.GONE
            binding.modalPlayerView.visibility = View.GONE
            binding.modalWebView.visibility = View.VISIBLE
            binding.modalWebView.loadUrl(embedUrl ?: "")
        }
    }

    private fun injectGearButton() {
        val playerView = binding.modalPlayerView
        
        // Try to find and use the built-in settings button
        val builtInSettings = playerView.findViewById<ImageButton>(androidx.media3.ui.R.id.exo_settings)
        if (builtInSettings != null) {
            builtInSettings.visibility = View.VISIBLE
            builtInSettings.setOnClickListener {
                showQualitySelectionInPlayer()
            }
            
            // If the built-in one is present, remove any custom gear button to avoid duplicates
            val fullscreenBtn = playerView.findViewById<ImageButton>(androidx.media3.ui.R.id.exo_fullscreen)
            if (fullscreenBtn != null) {
                val parent = fullscreenBtn.parent as? ViewGroup
                val customGear = parent?.findViewWithTag<View>("exo_gear_settings")
                if (customGear != null) {
                    parent.removeView(customGear)
                }
            }
            return
        }

        // Fallback: inject custom gear button if built-in settings button is not available
        val fullscreenBtn = playerView.findViewById<ImageButton>(androidx.media3.ui.R.id.exo_fullscreen)
        if (fullscreenBtn != null) {
            val parent = fullscreenBtn.parent as? ViewGroup
            if (parent != null) {
                if (parent.findViewWithTag<View>("exo_gear_settings") != null) {
                    return
                }
                
                val density = resources.displayMetrics.density
                val buttonSize = (32 * density).toInt()
                val margin = (4 * density).toInt()
                
                val gearButton = ImageButton(this).apply {
                    tag = "exo_gear_settings"
                    setImageResource(R.drawable.ic_settings)
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(Color.TRANSPARENT)
                    }
                    imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                    scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
                    setPadding((6 * density).toInt(), (6 * density).toInt(), (6 * density).toInt(), (6 * density).toInt())
                    contentDescription = "Change Quality"
                    
                    val outValue = android.util.TypedValue()
                    context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
                    setBackgroundResource(outValue.resourceId)
                    
                    setOnClickListener {
                        showQualitySelectionInPlayer()
                    }
                }
                
                val index = parent.indexOfChild(fullscreenBtn)
                val lp = LinearLayout.LayoutParams(buttonSize, buttonSize).apply {
                    setMargins(margin, margin, margin, margin)
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }
                parent.addView(gearButton, index, lp)
            }
        }
    }

    private fun setupPlayerListeners() {
        binding.modalPlayerView.setFullscreenButtonClickListener { isFullscreen ->
            if (isFullscreen) {
                openFullscreenPlayer()
            } else {
                fullscreenDialog?.dismiss()
            }
        }
        
        binding.modalPlayerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            if (visibility == View.VISIBLE) {
                binding.modalPlayerView.findViewById<View>(androidx.media3.ui.R.id.exo_next)?.visibility = View.GONE
                binding.modalPlayerView.findViewById<View>(androidx.media3.ui.R.id.exo_prev)?.visibility = View.GONE
                injectGearButton()
            }
            fullscreenBackButton?.let { backBtn ->
                backBtn.animate().cancel()
                if (visibility == View.VISIBLE) {
                    backBtn.visibility = View.VISIBLE
                    backBtn.animate().alpha(1f).setDuration(250).start()
                } else {
                    backBtn.animate().alpha(0f).setDuration(250).withEndAction {
                        backBtn.visibility = View.GONE
                    }.start()
                }
            }
        })

        injectGearButton()
        setupDoubleTapToSeek()
    }

    private fun openFullscreenPlayer() {
        val playerView = binding.modalPlayerView
        
        // Dismiss quality menu if showing
        val existingMenu = playerView.findViewWithTag<View>("player_quality_menu_container")
        if (existingMenu != null) {
            playerView.removeView(existingMenu)
        }

        val parentLayout = playerView.parent as? ViewGroup ?: return
        val originalIndex = parentLayout.indexOfChild(playerView)
        val originalParams = playerView.layoutParams

        // Detach playerView
        parentLayout.removeView(playerView)

        // Create fullscreen dialog
        val dialog = object : Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            override fun onBackPressed() {
                exitFullscreen()
            }
        }

        val dialogLayout = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        dialogLayout.addView(playerView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // Create overlay back button
        val density = resources.displayMetrics.density
        val buttonSize = (44 * density).toInt()
        val margin = (16 * density).toInt()

        // 1. Back button (top left)
        val backButton = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back_arrow)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.parseColor("#80000000")) // Semi-transparent black background
            }
            imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
            contentDescription = "Exit Fullscreen"
            
            setOnClickListener {
                exitFullscreen()
            }
        }

        val backLp = FrameLayout.LayoutParams(buttonSize, buttonSize).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            setMargins(margin, margin, margin, margin)
        }
        dialogLayout.addView(backButton, backLp)
        fullscreenBackButton = backButton

        // Sync initial visibility of the back button with the player's controller state
        val isControllerVisible = try {
            playerView.isControllerFullyVisible
        } catch (e: Exception) {
            true
        }
        backButton.visibility = if (isControllerVisible) View.VISIBLE else View.GONE
        backButton.alpha = if (isControllerVisible) 1f else 0f

        dialog.setContentView(dialogLayout)

        // Hide system UI (StatusBar, NavigationBar) for dialog
        dialog.window?.let { window ->
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
            androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).let { controller ->
                controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }

        fullscreenDialog = dialog

        // Change orientation to landscape
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

        // Sync the fullscreen button icon (shows exit icon)
        playerView.findViewById<ImageButton>(androidx.media3.ui.R.id.exo_fullscreen)?.isSelected = true

        dialog.setOnDismissListener {
            if (playerView.parent == dialogLayout) {
                closeFullscreenPlayer(playerView, parentLayout, originalIndex, originalParams)
            }
        }

        dialog.show()
    }

    private fun closeFullscreenPlayer(playerView: View, parentLayout: ViewGroup, originalIndex: Int, originalParams: ViewGroup.LayoutParams) {
        fullscreenDialog?.dismiss()
        fullscreenDialog = null
        fullscreenBackButton = null

        // Dismiss quality menu if showing
        val existingMenu = (playerView as? ViewGroup)?.findViewWithTag<View>("player_quality_menu_container")
        if (existingMenu != null) {
            (playerView as ViewGroup).removeView(existingMenu)
        }

        // Restore screen orientation
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

        // Detach from dialog
        (playerView.parent as? ViewGroup)?.removeView(playerView)

        // Reattach to original layout using original parameters
        parentLayout.addView(playerView, originalIndex, originalParams)

        // Sync the fullscreen button icon (shows enter icon)
        playerView.findViewById<ImageButton>(androidx.media3.ui.R.id.exo_fullscreen)?.isSelected = false
    }

    private fun exitFullscreen() {
        val fsBtn = binding.modalPlayerView.findViewById<ImageButton>(androidx.media3.ui.R.id.exo_fullscreen)
        if (fsBtn != null && fsBtn.isSelected) {
            fsBtn.performClick()
        } else {
            fullscreenDialog?.dismiss()
        }
    }

    private fun setupDoubleTapToSeek() {
        val touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0f
        var startY = 0f
        var isDrag = false

        binding.modalPlayerView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    isDrag = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(event.x - startX) > touchSlop || Math.abs(event.y - startY) > touchSlop) {
                        isDrag = true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDrag) {
                        val playerView = binding.modalPlayerView
                        val width = playerView.width
                        if (width > 0) {
                            val isLeft = event.x < width / 2
                            val now = System.currentTimeMillis()

                            // Check if this is a consecutive tap (either double, triple, or more) within 350ms
                            if (now - lastTapTime < 350) {
                                // If it's on the same side, accumulate!
                                if (isLeft == isSeekingLeft) {
                                    // Cancel single tap action
                                    singleTapRunnable?.let { seekResetHandler.removeCallbacks(it) }
                                    singleTapRunnable = null

                                    // Cancel previous reset runnable
                                    seekResetRunnable?.let { seekResetHandler.removeCallbacks(it) }

                                    // Increment seek accumulation correctly (10, 20, 30, etc.)
                                    if (seekAccumulation == 0) {
                                        seekAccumulation = 10
                                    } else {
                                        seekAccumulation += 10
                                    }
                                    lastTapTime = now

                                    // Seek the player
                                    val player = exoPlayer
                                    if (player != null) {
                                        val currentPos = player.currentPosition
                                        val duration = player.duration
                                        if (isLeft) {
                                            val newPos = (currentPos - 10000).coerceAtLeast(0)
                                            player.seekTo(newPos)
                                        } else {
                                            val newPos = (currentPos + 10000).coerceAtMost(if (duration > 0) duration else Long.MAX_VALUE)
                                            player.seekTo(newPos)
                                        }
                                    }

                                    // Display overlay
                                    showSeekOverlay(isLeft, seekAccumulation)

                                    // Reset accumulation after 650ms of inactivity
                                    val resetRunnable = Runnable {
                                        seekAccumulation = 0
                                    }
                                    seekResetRunnable = resetRunnable
                                    seekResetHandler.postDelayed(resetRunnable, 650)
                                } else {
                                    // Different side, trigger single tap action immediately on the old side
                                    singleTapRunnable?.let { seekResetHandler.removeCallbacks(it) }
                                    
                                    if (playerView.isControllerFullyVisible) {
                                        playerView.hideController()
                                    } else {
                                        playerView.showController()
                                    }
                                    singleTapRunnable = null

                                    lastTapTime = now
                                    isSeekingLeft = isLeft
                                    seekAccumulation = 0
                                }
                            } else {
                                // First tap: schedule a potential single tap action with 350ms delay
                                singleTapRunnable?.let { seekResetHandler.removeCallbacks(it) }

                                val tapRunnable = Runnable {
                                    if (playerView.isControllerFullyVisible) {
                                        playerView.hideController()
                                    } else {
                                        playerView.showController()
                                    }
                                    singleTapRunnable = null
                                }
                                singleTapRunnable = tapRunnable
                                seekResetHandler.postDelayed(tapRunnable, 350)

                                lastTapTime = now
                                isSeekingLeft = isLeft
                            }
                        }
                    }
                }
            }
            true
        }
    }

    private fun showSeekOverlay(isLeft: Boolean, seconds: Int = 10) {
        val overlay = if (isLeft) {
            binding.modalPlayerView.findViewById<View>(R.id.seekLeftOverlay)
        } else {
            binding.modalPlayerView.findViewById<View>(R.id.seekRightOverlay)
        } ?: return

        val textView = if (isLeft) {
            binding.modalPlayerView.findViewById<TextView>(R.id.seekLeftText)
        } else {
            binding.modalPlayerView.findViewById<TextView>(R.id.seekRightText)
        }

        if (textView != null) {
            textView.text = if (isLeft) "-$seconds сек" else "+$seconds сек"
        }

        overlay.animate().cancel()
        overlay.visibility = View.VISIBLE
        overlay.alpha = 1f
        overlay.animate()
            .alpha(0f)
            .setDuration(400)
            .setStartDelay(150)
            .withEndAction {
                overlay.visibility = View.GONE
            }
            .start()
    }

    private fun switchVideoQuality(qualityLabel: String) {
        if (selectedQuality == qualityLabel) return
        val url = activeVideoQualities[qualityLabel] ?: return
        
        val currentPos = exoPlayer?.currentPosition ?: 0L
        val playWhenReady = exoPlayer?.playWhenReady ?: true
        
        selectedQuality = qualityLabel
        
        try {
            exoPlayer?.let { player ->
                val mediaItem = MediaItem.fromUri(url)
                player.setMediaItem(mediaItem)
                player.prepare()
                player.seekTo(currentPos)
                player.playWhenReady = playWhenReady
                
                Toast.makeText(this, "Качество изменено на $qualityLabel", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Error switching quality", e)
            Toast.makeText(this, "Ошибка смены качества", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showQualitySelectionInPlayer() {
        val playerView = binding.modalPlayerView
        if (activeVideoQualities.isEmpty()) {
            Toast.makeText(this, "Качество недоступно", Toast.LENGTH_SHORT).show()
            return
        }

        // 1. Remove existing menu if any (toggle off behavior)
        val existingMenu = playerView.findViewWithTag<View>("player_quality_menu_container")
        if (existingMenu != null) {
            playerView.removeView(existingMenu)
            return
        }

        val density = resources.displayMetrics.density

        // 2. Create the full-screen transparent container to detect tap outside to dismiss
        val menuContainer = FrameLayout(this).apply {
            tag = "player_quality_menu_container"
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            // Click outside the card dismisses the menu
            setOnClickListener {
                playerView.removeView(this)
            }
        }

        val sortedQualities = activeVideoQualities.keys.sortedWith(Comparator { q1, q2 ->
            val h1 = q1.replace("p", "").toIntOrNull() ?: 0
            val h2 = q2.replace("p", "").toIntOrNull() ?: 0
            h1.compareTo(h2)
        }).toTypedArray()

        // 3. CardView for the menu itself
        val cardView = androidx.cardview.widget.CardView(this).apply {
            radius = 12 * density
            cardElevation = 8 * density
            setCardBackgroundColor(Color.parseColor("#E61C1C1E")) // Semi-transparent elegant dark gray
            
            // Prevent clicks inside the card from dismissing the menu
            setOnClickListener { /* do nothing */ }
        }

        // Layout inside the Card
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((6 * density).toInt(), (6 * density).toInt(), (6 * density).toInt(), (6 * density).toInt())
        }

        // Scrollable area for item options so they never get cut off
        val scrollView = android.widget.ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            isVerticalScrollBarEnabled = true
        }

        val itemsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        for (quality in sortedQualities) {
            val isSelected = quality == selectedQuality

            val itemView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())

                // Set ripple background
                val outValue = android.util.TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                setBackgroundResource(outValue.resourceId)

                isClickable = true
                isFocusable = true

                setOnClickListener {
                    switchVideoQuality(quality)
                    playerView.removeView(menuContainer)
                }
            }

            // Checkmark Icon
            val checkIcon = android.widget.ImageView(this).apply {
                setImageResource(R.drawable.ic_check)
                layoutParams = LinearLayout.LayoutParams((16 * density).toInt(), (16 * density).toInt()).apply {
                    marginEnd = (8 * density).toInt()
                }
                if (isSelected) {
                    imageTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#00FF88")) // Neon green
                    visibility = View.VISIBLE
                } else {
                    visibility = View.INVISIBLE
                }
            }
            itemView.addView(checkIcon)

            // Quality Label
            val labelView = TextView(this).apply {
                text = quality
                textSize = 14f
                if (isSelected) {
                    setTextColor(Color.parseColor("#00FF88"))
                    setTypeface(null, android.graphics.Typeface.BOLD)
                } else {
                    setTextColor(Color.WHITE)
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            itemView.addView(labelView)

            itemsContainer.addView(itemView)
        }

        scrollView.addView(itemsContainer)
        layout.addView(scrollView)
        cardView.addView(layout)

        // Position the card elegantly in the player view!
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        
        // Use wrap content for height but a fixed elegant width (e.g., 200dp in portrait, 220dp in landscape)
        val cardWidth = if (isLandscape) (220 * density).toInt() else (200 * density).toInt()
        
        val cardLp = FrameLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            if (isLandscape) {
                // In landscape, align to center-right, matching the gear button's general side
                gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.END
                setMargins(0, (16 * density).toInt(), (48 * density).toInt(), (16 * density).toInt())
            } else {
                // In portrait, center the overlay beautifully inside the player so it fits perfectly
                gravity = android.view.Gravity.CENTER
                setMargins((16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt())
            }
        }

        menuContainer.addView(cardView, cardLp)

        // 4. Add the overlay container directly to playerView so it is strictly inside the player!
        playerView.addView(menuContainer)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        
        // Auto fullscreen on physical rotation if player is active
        val isPlayerVisible = binding.modalOverlay.visibility == View.VISIBLE && activeVideo != null
        if (isPlayerVisible && binding.modalPlayerView.visibility == View.VISIBLE) {
            if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                if (fullscreenDialog == null) {
                    openFullscreenPlayer()
                }
            } else if (newConfig.orientation == Configuration.ORIENTATION_PORTRAIT) {
                if (fullscreenDialog != null) {
                    exitFullscreen()
                }
            }
        }
    }

    private fun playDirectUrl(url: String) {
        releasePlayer()
        try {
            val player = ExoPlayer.Builder(this).build().apply {
                playWhenReady = true
                setMediaItem(MediaItem.fromUri(url))
                prepare()
            }
            exoPlayer = player
            binding.modalPlayerView.player = player
            
            // Hide next/prev buttons on start
            binding.modalPlayerView.findViewById<View>(androidx.media3.ui.R.id.exo_next)?.visibility = View.GONE
            binding.modalPlayerView.findViewById<View>(androidx.media3.ui.R.id.exo_prev)?.visibility = View.GONE
        } catch (e: Exception) {
            Log.e("MainActivity", "Error starting ExoPlayer", e)
            Toast.makeText(this, "Ошибка воспроизведения", Toast.LENGTH_SHORT).show()
        }
    }

    private fun releasePlayer() {
        fullscreenDialog?.dismiss()
        fullscreenDialog = null
        exoPlayer?.let { player ->
            player.stop()
            player.release()
        }
        exoPlayer = null
        binding.modalPlayerView.player = null
    }

    private fun closePlayer() {
        releasePlayer()
        // Slide out from left to right
        binding.modalOverlay.animate()
            .translationX(resources.displayMetrics.widthPixels.toFloat())
            .setDuration(300)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction {
                binding.modalOverlay.visibility = View.GONE
                binding.modalWebView.loadUrl("about:blank") // stops video/audio playback
                updateBackCallbackState()
            }
            .start()
        activeVideo = null
        updateBackCallbackState()
    }

    private fun clearSearchInput() {
        showHeader()
        binding.searchInput.setText("")
        currentQuery = ""
        currentPage = 1
        reachedEnd = false
        videoAdapter.clear()
        hideAllStatusMessages()
        updateClearButtonVisibility()
        
        // Hide soft keyboard and clear focus
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)
        binding.searchInput.clearFocus()

        updateBackCallbackState()
    }

    private fun updateClearButtonVisibility() {
        val queryText = binding.searchInput.text?.toString() ?: ""
        binding.clearBtn.visibility = if (queryText.trim().isNotEmpty()) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun hideAllStatusMessages() {
        binding.noResultsMessage.visibility = View.GONE
        binding.errorMessage.visibility = View.GONE
        binding.mainLoadingLayout.visibility = View.GONE
        videoAdapter.showEndMessage(false)
    }

    private fun showHeader() {
        if (isHeaderVisible) return
        isHeaderVisible = true
        binding.headerSection.animate()
            .translationY(0f)
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()

        binding.bottomNavBar.animate()
            .translationY(0f)
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()

        val translationDistance = 150f * resources.displayMetrics.density
        binding.btnTelegramSearch.animate()
            .translationY(translationDistance)
            .alpha(0f)
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                binding.btnTelegramSearch.visibility = View.GONE
            }
            .start()

        binding.btnChineseSearchChat.animate()
            .translationY(translationDistance)
            .alpha(0f)
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                binding.btnChineseSearchChat.visibility = View.GONE
            }
            .start()
    }

    private fun hideHeader() {
        if (!isHeaderVisible) return
        if (binding.headerSection.height == 0) return // Skip if not measured yet
        isHeaderVisible = false
        binding.headerSection.animate()
            .translationY(-binding.headerSection.height.toFloat())
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()

        val bottomHeight = if (binding.bottomNavBar.height > 0) binding.bottomNavBar.height.toFloat() else 180f
        binding.bottomNavBar.animate()
            .translationY(bottomHeight)
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()

        val currentTab = getSavedTab()
        if (currentTab == "home" || currentTab == "favorites") {
            binding.btnTelegramSearch.visibility = View.VISIBLE
            binding.btnTelegramSearch.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(300)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .start()

            binding.btnChineseSearchChat.visibility = View.VISIBLE
            binding.btnChineseSearchChat.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(300)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .start()
        }
    }

    // --- LOCALIZATION ENGINE ---

    private fun setLocale(langCode: String) {
        val locale = if (langCode == "system") {
            val systemConfiguration = android.content.res.Resources.getSystem().configuration
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                systemConfiguration.locales.get(0) ?: java.util.Locale.getDefault()
            } else {
                @Suppress("DEPRECATION")
                systemConfiguration.locale ?: java.util.Locale.getDefault()
            }
        } else {
            java.util.Locale(langCode)
        }
        java.util.Locale.setDefault(locale)
        val config = android.content.res.Configuration(resources.configuration)
        config.setLocale(locale)
        resources.updateConfiguration(config, resources.displayMetrics)
        applicationContext.resources.updateConfiguration(config, applicationContext.resources.displayMetrics)
    }

    private fun getLocalizedText(key: String, lang: String): String {
        return when (lang) {
            "en" -> when (key) {
                "search_hint" -> "Search videos..."
                "loading_content" -> "Loading content..."
                "please_wait" -> "Please wait..."
                "enter_query" -> "🔍 Enter a keyword above to start searching"
                "no_results" -> "No videos found"
                "error_msg" -> "Something went wrong. Try again."
                "reached_end" -> "✨ That's all! You have reached the end of the content"
                "copy_link" -> "Copy link"
                "add_favorites" -> "Add to favorites"
                "remove_favorites" -> "Remove from favorites"
                "favorites_empty" -> "Your favorites are empty"
                "favorites_loading" -> "Loading favorites..."
                "loading_indicator_text" -> "Loading..."
                "tab_home" -> "Home"
                "tab_favorites" -> "Favorites"
                "tab_about" -> "About us"
                "tab_settings" -> "Settings"
                "about_info_header" -> "About EPORNER"
                "about_info_text" -> "This app provides easy searching and viewing of adult content from the EPORNER platform. Features include a fully smooth full-screen modal player, bookmarks system, dynamic language switching, and light/dark theme toggles.\n\nCrafted with high-end UI design guidelines."
                "about_disclaimer_header" -> "Disclaimer"
                "about_disclaimer_text" -> "All videos are served directly from the open EPORNER API. We do not store, host or upload any media content. Users must comply with local adult content laws (18+)."
                "settings_language_header" -> "Interface Language"
                "settings_language_system" -> "System Default"
                "settings_theme_header" -> "Interface Theme"
                "settings_theme_dark" -> "Dark Mode"
                "settings_theme_light" -> "Light Mode"
                "search_history_title" -> "Search History"
                "clear_history" -> "Clear all"
                else -> ""
            }
            "uk" -> when (key) {
                "search_hint" -> "Пошук відео..."
                "loading_content" -> "Завантаження контенту..."
                "please_wait" -> "Будь ласка, зачекайте"
                "enter_query" -> "🔍 Введіть ключове слово вище, щоб розпочати пошук"
                "no_results" -> "Відео не знайдено"
                "error_msg" -> "Щось пішло не так. Спробуйте ще раз."
                "reached_end" -> "✨ Ви дійшли до кінця — весь доступний контент завантажено"
                "copy_link" -> "Скопіювати посилання"
                "add_favorites" -> "Додати до обраного"
                "remove_favorites" -> "Видалити з обраного"
                "favorites_empty" -> "В обраному поки нічого немає"
                "favorites_loading" -> "Завантаження обраного..."
                "loading_indicator_text" -> "Завантаження..."
                "tab_home" -> "Головна"
                "tab_favorites" -> "Обране"
                "tab_about" -> "Про нас"
                "tab_settings" -> "Налаштування"
                "about_info_header" -> "Про додаток"
                "about_info_text" -> "Цей додаток надає зручний пошук та перегляд дорослого контенту з платформи EPORNER. Особливості додатку включають плавний повноекранний відеоплеєр, систему обраного, швидку зміну мов та перемикання світлої і темної тем.\n\nРозроблено за високими стандартами інтерфейсу."
                "about_disclaimer_header" -> "Відмова від відповідальності"
                "about_disclaimer_text" -> "Усі матеріали надані за допомогою відкритого інтерфейсу EPORNER API. Додаток не зберігає і не завантажує сторонні ресурси. Користувачі несуть відповідальність за дотримання законодавства щодо контенту (18+)."
                "settings_language_header" -> "Мова інтерфейсу"
                "settings_language_system" -> "Системна"
                "settings_theme_header" -> "Кольорова тема"
                "settings_theme_dark" -> "Чорна"
                "settings_theme_light" -> "Біла"
                "search_history_title" -> "Історія пошуку"
                "clear_history" -> "Очистити все"
                else -> ""
            }
            else -> when (key) { // Default Russian "ru"
                "search_hint" -> "Поиск видео..."
                "loading_content" -> "Загрузка контента..."
                "please_wait" -> "Пожалуйста, подождите"
                "enter_query" -> "🔍 Введите ключевое слово в строку поиска выше"
                "no_results" -> "Видео не найдено"
                "error_msg" -> "Что-то пошло не так. Попробуйте еще раз."
                "reached_end" -> "✨ Вы дошли до конца — весь доступный контент прогружен"
                "copy_link" -> "Скопировать ссылку"
                "add_favorites" -> "Добавить в избранное"
                "remove_favorites" -> "Удалить из избранного"
                "favorites_empty" -> "В избранном пока ничего нет"
                "favorites_loading" -> "Загрузка избранного..."
                "loading_indicator_text" -> "Загрузка..."
                "tab_home" -> "Главная"
                "tab_favorites" -> "Избранное"
                "tab_about" -> "О нас"
                "tab_settings" -> "Настройки"
                "about_info_header" -> "О приложении"
                "about_info_text" -> "Данное приложение предоставляет удобный поиск и просмотр легального взрослого контента с платформы EPORNER. Приложение поддерживает плавный полноэкранный плеер, сохранение видео в избранное, гибкую настройку тем и языков интерфейса.\n\nРазработано с акцентом на дизайн, быстродействие и конфиденциальность пользователя."
                "about_disclaimer_header" -> "Отказ от ответственности"
                "about_disclaimer_text" -> "Все видео материалы предоставлены платформой EPORNER через открытый API. Приложение не хранит, не хостит и не передает защищенные авторским правом материалы. Пользователи должны соблюдать местное законодательство относительно доступа к совершеннолетнему контенту (18+)."
                "settings_language_header" -> "Язык интерфейса"
                "settings_language_system" -> "Системный"
                "settings_theme_header" -> "Цветовая тема"
                "settings_theme_dark" -> "Черная"
                "settings_theme_light" -> "Белая"
                "search_history_title" -> "История поиска"
                "clear_history" -> "Очистить всё"
                else -> ""
            }
        }
    }

    private fun getResolvedLangCode(): String {
        return if (currentLangCode == "system") {
            val systemConfiguration = android.content.res.Resources.getSystem().configuration
            val sysLocaleObj = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                systemConfiguration.locales.get(0)
            } else {
                @Suppress("DEPRECATION")
                systemConfiguration.locale
            }
            val sysLocale = sysLocaleObj?.language ?: "en"
            if (sysLocale == "ru" || sysLocale == "uk" || sysLocale == "ua") {
                if (sysLocale == "ua") "uk" else sysLocale
            } else {
                "en"
            }
        } else {
            currentLangCode
        }
    }

    private fun applyLocalization(langCode: String) {
        currentLangCode = langCode
        val resolvedCode = getResolvedLangCode()

        setLocale(langCode)

        binding.searchInput.hint = getLocalizedText("search_hint", resolvedCode)
        binding.noResultsMessage.text = getLocalizedText("no_results", resolvedCode)
        binding.errorMessage.text = getLocalizedText("error_msg", resolvedCode)
        
        if (reachedEnd && videoAdapter.itemCount > 0) {
            videoAdapter.showEndMessage(true, getLocalizedText("reached_end", resolvedCode))
        }
        
        binding.tvTabHome.text = getLocalizedText("tab_home", resolvedCode)
        binding.tvTabFavorites.text = getLocalizedText("tab_favorites", resolvedCode)
        binding.tvTabAbout.text = getLocalizedText("tab_about", resolvedCode)
        binding.tvTabSettings.text = getLocalizedText("tab_settings", resolvedCode)

        // Set localized header title dynamically according to active tab
        val activeTab = getSavedTab()
        if (activeTab == "home") {
            binding.headerTitle.text = "EPORNER"
        } else {
            binding.headerTitle.text = getLocalizedText("tab_$activeTab", resolvedCode)
        }

        binding.settingsLanguageHeader.text = getLocalizedText("settings_language_header", resolvedCode)
        binding.languageSelectionScreenTitle.text = getLocalizedText("settings_language_header", resolvedCode)
        binding.sepLangTextSystem.text = getLocalizedText("settings_language_system", resolvedCode)

        binding.noFavoritesMessage.text = getLocalizedText("favorites_empty", resolvedCode)

        binding.aboutInfoHeader.text = getLocalizedText("about_info_header", resolvedCode)
        binding.aboutInfoText.text = getLocalizedText("about_info_text", resolvedCode)
        binding.aboutDisclaimerHeader.text = getLocalizedText("about_disclaimer_header", resolvedCode)
        binding.aboutDisclaimerText.text = getLocalizedText("about_disclaimer_text", resolvedCode)

        binding.copyLinksBtn.text = getLocalizedText("copy_link", resolvedCode)
        
        activeVideo?.let {
            val fav = isFavorite(it)
            binding.btnToggleFavorite.text = if (fav) {
                getLocalizedText("remove_favorites", resolvedCode)
            } else {
                getLocalizedText("add_favorites", resolvedCode)
            }
        }
    }

    // --- FAVORITES ENGINE ---

    private fun getFavorites(): List<com.offpolice.eporner.model.Video> {
        val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
        val json = prefs.getString("favorites_list", null) ?: return emptyList()
        return try {
            val type = Types.newParameterizedType(List::class.java, com.offpolice.eporner.model.Video::class.java)
            val adapter = moshiLocal.adapter<List<com.offpolice.eporner.model.Video>>(type)
            adapter.fromJson(json) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveFavorites(list: List<com.offpolice.eporner.model.Video>) {
        val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
        val type = Types.newParameterizedType(List::class.java, com.offpolice.eporner.model.Video::class.java)
        val adapter = moshiLocal.adapter<List<com.offpolice.eporner.model.Video>>(type)
        val json = adapter.toJson(list)
        prefs.edit().putString("favorites_list", json).apply()
    }

    private fun addFavorite(video: com.offpolice.eporner.model.Video) {
        val list = getFavorites().toMutableList()
        if (!list.any { it.url == video.url }) {
            list.add(video)
            saveFavorites(list)
            Toast.makeText(this, "Добавлено в избранное!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun removeFavorite(video: com.offpolice.eporner.model.Video) {
        val list = getFavorites().toMutableList()
        list.removeAll { it.url == video.url }
        saveFavorites(list)
        Toast.makeText(this, "Удалено из избранного", Toast.LENGTH_SHORT).show()
    }

    private fun isFavorite(video: com.offpolice.eporner.model.Video): Boolean {
        return getFavorites().any { it.url == video.url }
    }

    private fun refreshFavoritesList(showLoader: Boolean = false) {
        if (showLoader) {
            lifecycleScope.launch {
                binding.favoritesLoadingLayout.visibility = View.VISIBLE
                binding.favoritesRecyclerView.visibility = View.INVISIBLE
                binding.noFavoritesMessage.visibility = View.GONE
                
                kotlinx.coroutines.delay(400) // Beautiful smooth transition delay
                
                val list = getFavorites()
                binding.favoritesLoadingLayout.visibility = View.GONE
                binding.favoritesRecyclerView.visibility = View.VISIBLE
                if (list.isEmpty()) {
                    binding.noFavoritesMessage.visibility = View.VISIBLE
                    favoritesAdapter.clear()
                } else {
                    binding.noFavoritesMessage.visibility = View.GONE
                    favoritesAdapter.clear()
                    favoritesAdapter.addVideos(list)
                }
            }
        } else {
            val list = getFavorites()
            binding.favoritesLoadingLayout.visibility = View.GONE
            binding.favoritesRecyclerView.visibility = View.VISIBLE
            if (list.isEmpty()) {
                binding.noFavoritesMessage.visibility = View.VISIBLE
                favoritesAdapter.clear()
            } else {
                binding.noFavoritesMessage.visibility = View.GONE
                favoritesAdapter.clear()
                favoritesAdapter.addVideos(list)
            }
        }
    }

    private fun toggleFavoriteState(video: com.offpolice.eporner.model.Video) {
        if (isFavorite(video)) {
            removeFavorite(video)
        } else {
            addFavorite(video)
        }
        refreshFavoritesList()
        videoAdapter.notifyDataSetChanged()
    }

    private fun setupFavoriteToggleButton() {
        binding.btnToggleFavorite.setOnClickListener {
            val video = activeVideo ?: return@setOnClickListener
            toggleFavoriteState(video)
            val isNowFav = isFavorite(video)
            binding.btnToggleFavorite.text = if (isNowFav) {
                getLocalizedText("remove_favorites", getResolvedLangCode())
            } else {
                getLocalizedText("add_favorites", getResolvedLangCode())
            }
        }
    }

    // --- NAVIGATION ENGINE ---

    private fun getSavedTab(): String {
        return getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).getString("active_tab", "home") ?: "home"
    }

    private fun saveActiveTab(tab: String) {
        getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).edit()
            .putString("active_tab", tab)
            .apply()
    }

    private fun setupBottomNavBar() {
        binding.tabHome.setOnClickListener { switchTab("home") }
        binding.tabFavorites.setOnClickListener { switchTab("favorites") }
        binding.tabAbout.setOnClickListener { switchTab("about") }
        binding.tabSettings.setOnClickListener { switchTab("settings") }
        
        switchTab(getSavedTab(), isInitialLoad = true)
    }

    private fun switchTab(tab: String, isInitialLoad: Boolean = false) {
        if (!isInitialLoad && tab == currentTabName) {
            return
        }
        currentTabName = tab
        saveActiveTab(tab)
        updateBackCallbackState()
        
        binding.scrollableListContainer.visibility = if (tab == "home") View.VISIBLE else View.GONE
        binding.favoritesContainer.visibility = if (tab == "favorites") View.VISIBLE else View.GONE
        binding.aboutContainer.visibility = if (tab == "about") View.VISIBLE else View.GONE
        binding.settingsContainer.visibility = if (tab == "settings") View.VISIBLE else View.GONE
        binding.languageSelectionScreenContainer.visibility = View.GONE
        binding.headerSection.visibility = View.VISIBLE
        
        showHeader()
        
        if (tab == "favorites") {
            refreshFavoritesList(showLoader = true)
        }

        // Toggle search container visibility relative to selected tab
        binding.searchContainer.visibility = if (tab == "home") View.VISIBLE else View.GONE

        // Update header application title dynamically
        val resolvedCode = getResolvedLangCode()

        if (tab == "home") {
            binding.headerTitle.text = "EPORNER"
        } else {
            binding.headerTitle.text = getLocalizedText("tab_$tab", resolvedCode)
        }
        
        val activeColor = resources.getColor(R.color.brand_red, theme)
        val inactiveColor = resources.getColor(com.google.android.material.R.color.material_grey_600, theme)
        
        binding.ivTabHome.imageTintList = android.content.res.ColorStateList.valueOf(if (tab == "home") activeColor else inactiveColor)
        binding.tvTabHome.setTextColor(if (tab == "home") activeColor else inactiveColor)
        
        binding.ivTabFavorites.imageTintList = android.content.res.ColorStateList.valueOf(if (tab == "favorites") activeColor else inactiveColor)
        binding.tvTabFavorites.setTextColor(if (tab == "favorites") activeColor else inactiveColor)
        
        binding.ivTabAbout.imageTintList = android.content.res.ColorStateList.valueOf(if (tab == "about") activeColor else inactiveColor)
        binding.tvTabAbout.setTextColor(if (tab == "about") activeColor else inactiveColor)
        
        binding.ivTabSettings.imageTintList = android.content.res.ColorStateList.valueOf(if (tab == "settings") activeColor else inactiveColor)
        binding.tvTabSettings.setTextColor(if (tab == "settings") activeColor else inactiveColor)

        if (tab == "home") {
            updateScrollToTopButtonVisibility(binding.videosRecyclerView.computeVerticalScrollOffset())
        } else if (tab == "favorites") {
            updateScrollToTopButtonVisibility(binding.favoritesRecyclerView.computeVerticalScrollOffset())
        } else {
            updateScrollToTopButtonVisibility(0)
        }

        if (tab != "home") {
            hideSearchHistory()
        }

        // Recalculate component paddings as header height values vary on layout transitions
        binding.headerSection.post {
            if (isDestroyed || isFinishing) return@post
            val headerHeight = binding.headerSection.height
            val bottomHeight = binding.bottomNavBar.height

            binding.videosRecyclerView.setPadding(
                binding.videosRecyclerView.paddingLeft,
                headerHeight,
                binding.videosRecyclerView.paddingRight,
                bottomHeight
            )
            binding.favoritesRecyclerView.setPadding(
                binding.favoritesRecyclerView.paddingLeft,
                headerHeight,
                binding.favoritesRecyclerView.paddingRight,
                bottomHeight
            )
            binding.aboutContainer.setPadding(
                binding.aboutContainer.paddingLeft,
                headerHeight,
                binding.aboutContainer.paddingRight,
                bottomHeight
            )
            binding.settingsContainer.setPadding(
                binding.settingsContainer.paddingLeft,
                headerHeight,
                binding.settingsContainer.paddingRight,
                bottomHeight
            )
            binding.searchHistoryContainer.setPadding(
                binding.searchHistoryContainer.paddingLeft,
                headerHeight,
                binding.searchHistoryContainer.paddingRight,
                bottomHeight
            )
        }
    }

    private fun updateLanguageSelectorUI(lang: String) {
        // Update new screen selectors
        binding.sepLangItemSystem.setBackgroundResource(if (lang == "system") R.drawable.bg_language_item_selected else R.drawable.bg_language_item_unselected)
        binding.sepLangCheckSystem.visibility = if (lang == "system") View.VISIBLE else View.GONE

        binding.sepLangItemEnglish.setBackgroundResource(if (lang == "en") R.drawable.bg_language_item_selected else R.drawable.bg_language_item_unselected)
        binding.sepLangCheckEnglish.visibility = if (lang == "en") View.VISIBLE else View.GONE

        binding.sepLangItemRussian.setBackgroundResource(if (lang == "ru") R.drawable.bg_language_item_selected else R.drawable.bg_language_item_unselected)
        binding.sepLangCheckRussian.visibility = if (lang == "ru") View.VISIBLE else View.GONE

        binding.sepLangItemUkrainian.setBackgroundResource(if (lang == "uk") R.drawable.bg_language_item_selected else R.drawable.bg_language_item_unselected)
        binding.sepLangCheckUkrainian.visibility = if (lang == "uk") View.VISIBLE else View.GONE

        // Update readable string on settings row
        val resolvedCode = getResolvedLangCode()
        binding.settingsCurrentLanguageText.text = when (lang) {
            "system" -> getLocalizedText("settings_language_system", resolvedCode)
            "en" -> "English"
            "ru" -> "Русский"
            "uk" -> "Українська"
            else -> getLocalizedText("settings_language_system", resolvedCode)
        }
    }

    private fun openLanguageSelection() {
        // Hide bottom nav bar immediately on language selection enter
        binding.bottomNavBar.visibility = View.GONE
        
        // Slide in from right to left
        binding.languageSelectionScreenContainer.translationX = resources.displayMetrics.widthPixels.toFloat()
        binding.languageSelectionScreenContainer.visibility = View.VISIBLE
        binding.languageSelectionScreenContainer.animate()
            .translationX(0f)
            .setDuration(350)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                binding.headerSection.visibility = View.GONE
                binding.settingsContainer.visibility = View.GONE
                updateBackCallbackState()
            }
            .start()
        
        updateBackCallbackState()
    }

    private fun closeLanguageSelection() {
        // Restore visibility of settings components so slide-out reveals them smoothly
        binding.headerSection.visibility = View.VISIBLE
        binding.settingsContainer.visibility = View.VISIBLE
        
        // Slide out from left to right
        binding.languageSelectionScreenContainer.animate()
            .translationX(resources.displayMetrics.widthPixels.toFloat())
            .setDuration(300)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction {
                binding.languageSelectionScreenContainer.visibility = View.GONE
                binding.bottomNavBar.visibility = View.VISIBLE
                updateBackCallbackState()
            }
            .start()
        
        updateBackCallbackState()
    }

    private fun setupSettingsListeners() {
        val savedLang = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).getString("lang_code", "system") ?: "system"
        updateLanguageSelectorUI(savedLang)

        // Row click to open language screen
        binding.languageSettingRow.setOnClickListener {
            openLanguageSelection()
        }

        // Back button on language screen
        binding.btnLanguageSelectionBack.setOnClickListener {
            closeLanguageSelection()
        }

        val clickListener = View.OnClickListener { v ->
            val selectedLang = when (v.id) {
                R.id.sepLangItemSystem -> "system"
                R.id.sepLangItemEnglish -> "en"
                R.id.sepLangItemRussian -> "ru"
                R.id.sepLangItemUkrainian -> "uk"
                else -> "system"
            }
            val oldLang = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).getString("lang_code", "system") ?: "system"
            if (selectedLang != oldLang) {
                getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).edit()
                    .putString("lang_code", selectedLang)
                    .apply()
                updateLanguageSelectorUI(selectedLang)
                applyLocalization(selectedLang)
            }
        }

        binding.sepLangItemSystem.setOnClickListener(clickListener)
        binding.sepLangItemEnglish.setOnClickListener(clickListener)
        binding.sepLangItemRussian.setOnClickListener(clickListener)
        binding.sepLangItemUkrainian.setOnClickListener(clickListener)
    }

    // --- SCROLL TO TOP ENGINE ---

    private fun scrollToTop() {
        showHeader()
        val activeTab = getSavedTab()
        when (activeTab) {
            "home" -> {
                binding.videosRecyclerView.smoothScrollToPosition(0)
            }
            "favorites" -> {
                binding.favoritesRecyclerView.smoothScrollToPosition(0)
            }
            "about" -> {
                binding.aboutContainer.fullScroll(View.FOCUS_UP)
            }
            "settings" -> {
                binding.settingsContainer.fullScroll(View.FOCUS_UP)
            }
        }
    }

    private fun updateScrollToTopButtonVisibility(offset: Int) {
        val shouldBeVisible = offset > 800
        if (shouldBeVisible != isScrollToTopVisible) {
            isScrollToTopVisible = shouldBeVisible
            if (shouldBeVisible) {
                binding.btnScrollToTop.visibility = View.VISIBLE
                binding.btnScrollToTop.alpha = 0f
                binding.btnScrollToTop.scaleX = 0f
                binding.btnScrollToTop.scaleY = 0f
                binding.btnScrollToTop.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(300)
                    .setInterpolator(android.view.animation.OvershootInterpolator())
                    .start()
            } else {
                binding.btnScrollToTop.animate()
                    .alpha(0f)
                    .scaleX(0f)
                    .scaleY(0f)
                    .setDuration(250)
                    .setInterpolator(android.view.animation.AnticipateInterpolator())
                    .withEndAction {
                        binding.btnScrollToTop.visibility = View.GONE
                    }
                    .start()
            }
        }
    }

    private fun getSearchHistory(): List<String> {
        val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
        val json = prefs.getString("search_history", null) ?: return emptyList()
        return try {
            val listType = Types.newParameterizedType(List::class.java, java.lang.String::class.java)
            val adapter = moshiLocal.adapter<List<String>>(listType)
            adapter.fromJson(json) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveSearchQuery(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        val currentHistory = getSearchHistory().toMutableList()
        currentHistory.remove(trimmed) // remove duplicates
        currentHistory.add(0, trimmed) // add to front
        if (currentHistory.size > 15) {
            currentHistory.removeAt(currentHistory.size - 1) // limit to 15
        }
        val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
        try {
            val listType = Types.newParameterizedType(List::class.java, java.lang.String::class.java)
            val adapter = moshiLocal.adapter<List<String>>(listType)
            val json = adapter.toJson(currentHistory)
            prefs.edit().putString("search_history", json).apply()
        } catch (_: Exception) {}
    }

    private fun removeSearchQuery(query: String) {
        val currentHistory = getSearchHistory().toMutableList()
        if (currentHistory.remove(query)) {
            val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
            try {
                val listType = Types.newParameterizedType(List::class.java, java.lang.String::class.java)
                val adapter = moshiLocal.adapter<List<String>>(listType)
                val json = adapter.toJson(currentHistory)
                prefs.edit().putString("search_history", json).apply()
            } catch (_: Exception) {}
            updateSearchHistoryUI()
        }
    }

    private fun clearSearchHistory() {
        val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
        prefs.edit().remove("search_history").apply()
        updateSearchHistoryUI()
    }

    private fun showSearchHistory() {
        if (getSavedTab() != "home") return
        updateSearchHistoryUI()
        binding.searchHistoryContainer.visibility = View.VISIBLE
        updateBackCallbackState()
    }

    private fun hideSearchHistory() {
        binding.searchHistoryContainer.visibility = View.GONE
        binding.searchInput.clearFocus()
        // Hide soft keyboard
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)
        updateBackCallbackState()
    }

    private fun dpToPx(dp: Int): Int {
        val density = resources.displayMetrics.density
        return (dp * density).toInt()
    }

    private fun updateSearchHistoryUI() {
        binding.searchHistoryItemsContainer.removeAllViews()
        val history = getSearchHistory()
        
        val resolvedCode = getResolvedLangCode()

        // Set translated text values
        binding.searchHistoryTitle.text = getLocalizedText("search_history_title", resolvedCode)
        binding.btnClearHistory.text = getLocalizedText("clear_history", resolvedCode)

        if (history.isEmpty()) {
            binding.btnClearHistory.visibility = View.GONE
            
            // Add a simple "history is empty" label
            val emptyTv = android.widget.TextView(this).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(0, dpToPx(48), 0, 0)
                }
                text = if (resolvedCode == "ru") "История поиска пуста" else if (resolvedCode == "uk") "Історія пошуку порожня" else "Search history is empty"
                setTextColor(resources.getColor(R.color.text_grey, theme))
                textSize = 14f
                gravity = android.view.Gravity.CENTER
            }
            binding.searchHistoryItemsContainer.addView(emptyTv)
            return
        }

        binding.btnClearHistory.visibility = View.VISIBLE

        for (query in history) {
            val row = android.widget.LinearLayout(this).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                )
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dpToPx(12), dpToPx(16), dpToPx(12), dpToPx(16))
                isClickable = true
                isFocusable = true
                val typedValue = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, typedValue, true)
                setBackgroundResource(typedValue.resourceId)
                
                // Clicking the row performs the search
                setOnClickListener {
                    binding.searchInput.setText(query)
                    binding.searchInput.setSelection(query.length)
                    performSearch()
                }
            }

            // Search Icon on left
            val searchIcon = android.widget.ImageView(this).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(dpToPx(20), dpToPx(20)).apply {
                    marginEnd = dpToPx(12)
                }
                setImageResource(R.drawable.ic_search) // existing search drawable!
                setColorFilter(resources.getColor(R.color.text_grey, theme))
            }
            row.addView(searchIcon)

            // Query text
            val queryTv = android.widget.TextView(this).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = query
                setTextColor(resources.getColor(R.color.text_white, theme))
                textSize = 15f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            row.addView(queryTv)

            // Delete (X) button on right
            val deleteBtn = android.widget.TextView(this).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(dpToPx(36), dpToPx(36))
                gravity = android.view.Gravity.CENTER
                text = "✕"
                setTextColor(resources.getColor(R.color.text_grey, theme))
                textSize = 14f
                isClickable = true
                isFocusable = true
                
                setOnClickListener {
                    removeSearchQuery(query)
                }
            }
            row.addView(deleteBtn)

            binding.searchHistoryItemsContainer.addView(row)
            
            // Subtle divider line
            val divider = android.view.View(this).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    1
                )
                setBackgroundColor(resources.getColor(R.color.divider, theme))
            }
            binding.searchHistoryItemsContainer.addView(divider)
        }
    }

    override fun onPause() {
        super.onPause()
        exoPlayer?.let { player ->
            player.playWhenReady = false
        }
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
        binding.modalWebView.destroy()
    }

    private fun runSplashAnimation() {
        val splash = binding.splashContainer
        val logo = binding.splashLogoText
        val subtitle = binding.splashSubtitleText

        // Set initial state for the animated views to be clean and flat
        splash.visibility = View.VISIBLE
        logo.alpha = 0f
        logo.scaleX = 0.95f
        logo.scaleY = 0.95f
        subtitle.alpha = 0f
        subtitle.translationY = 15f

        updateBackCallbackState()

        // 1. Cinematic and smooth fade-in with minor scaling to make it clean and professional
        logo.animate()
            .alpha(1f)
            .scaleX(1.0f)
            .scaleY(1.0f)
            .setDuration(1000)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()

        // 2. Subtitle floats up and fades in with dynamic entry timing
        subtitle.animate()
            .alpha(0.85f)
            .translationY(0f)
            .setDuration(800)
            .setStartDelay(400)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()

        // 3. Fade out splash screen container to seamlessly reveal main content
        splash.postDelayed({
            if (isDestroyed || isFinishing) return@postDelayed
            splash.animate()
                .alpha(0f)
                .setDuration(500)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction {
                    splash.visibility = View.GONE
                    updateBackCallbackState()
                }
                .start()
        }, 2200)
    }
}
