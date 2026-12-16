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
import android.app.DownloadManager
import android.net.Uri
import android.os.Environment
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
import coil.load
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
import android.widget.ImageView
import android.media.AudioManager
import android.view.WindowManager
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import com.offpolice.eporner.databinding.DialogAppUpdateBinding
import com.offpolice.eporner.update.AppUpdateManager
import com.offpolice.eporner.update.UpdateCheckResult
import kotlinx.coroutines.Job

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var videoAdapter: VideoAdapter
    private lateinit var searchAdapter: VideoAdapter
    private lateinit var favoritesAdapter: VideoAdapter
    private var searchQuery: String = ""
    private var searchPage: Int = 1
    private var isSearchLoading: Boolean = false
    private var searchReachedEnd: Boolean = false
    private var isHeaderVisible: Boolean = true
    private var isBottomNavVisible: Boolean = true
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
    private var recommendationCycleIndex: Int = 0
    private var searchCycleIndex: Int = 0

    private var activeVideo: com.offpolice.eporner.model.Video? = null
    private var exoPlayer: ExoPlayer? = null
    private var fullscreenDialog: Dialog? = null
    private var fullscreenBackButton: View? = null
    private var activeVideoQualities: Map<String, String> = emptyMap()
    private var selectedQuality: String? = null
    private var modalWebView: WebView? = null

    private var availableUpdate: UpdateCheckResult.UpdateAvailable? = null
    private var pendingInstallApkFile: File? = null
    private var updateDownloadJob: Job? = null
    private var isCheckingUpdates: Boolean = false
    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val apkFile = pendingInstallApkFile
        if (apkFile != null && apkFile.exists() && AppUpdateManager.canInstallPackages(this)) {
            launchApkInstaller(apkFile)
        }
    }

    private var lastTapTime = 0L
    private var seekAccumulation = 0
    private var isSeekingLeft = false
    private val seekResetHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var seekResetRunnable: Runnable? = null
    private var singleTapRunnable: Runnable? = null

    private var isPlayerLocked = false
    private val lockHideHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lockHideRunnable: Runnable? = null

    private var isGestureDragging = false
    private var dragMode = 0 // 0: NONE, 1: BRIGHTNESS, 2: VOLUME
    private var startTouchX = 0f
    private var startTouchY = 0f
    private var initialGestureValue = 0f
    private val feedbackHideHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var feedbackHideRunnable: Runnable? = null

    private val backPressedCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (binding.splashContainer.visibility == View.VISIBLE) {
                // Do nothing, consume back press during splash
            } else if (binding.languageSelectionScreenContainer.visibility == View.VISIBLE) {
                closeLanguageSelection()
            } else if (binding.modalOverlay.visibility == View.VISIBLE) {
                if (isPlayerLocked) {
                    scheduleHideLockButton()
                    val resolvedCode = getResolvedLangCode()
                    Toast.makeText(this@MainActivity, getLocalizedText("player_screen_locked", resolvedCode), Toast.LENGTH_SHORT).show()
                } else {
                    closePlayer()
                }
            } else if (binding.searchHistoryContainer.visibility == View.VISIBLE) {
                hideSearchHistory()
            } else if (getSavedTab() == "search" && binding.searchInput.text?.isNotEmpty() == true) {
                clearSearchInput()
            } else if (getSavedTab() != "home") {
                switchTab("home")
            }
        }
    }

    private fun updateBackCallbackState() {
        val isLangScreenActive = binding.languageSelectionScreenContainer.visibility == View.VISIBLE
        val isSplashActive = binding.splashContainer.visibility == View.VISIBLE
        val isPlayerActive = binding.modalOverlay.visibility == View.VISIBLE && activeVideo != null
        val isSearchActive = binding.searchHistoryContainer.visibility == View.VISIBLE
        val isNotHomeTab = getSavedTab() != "home"
        val hasSearchText = getSavedTab() == "search" && (binding.searchInput.text?.isNotEmpty() == true)
        backPressedCallback.isEnabled = isLangScreenActive || isSplashActive || isPlayerActive || isSearchActive || isNotHomeTab || hasSearchText
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Enforce dark mode
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        
        // Ensure WebView cache directories exist with proper read, write, and execute permissions to prevent Chromium opendir and accessibility errors
        try {
            val webViewCacheDir = File(cacheDir, "WebView")
            val defaultDir = File(webViewCacheDir, "Default")
            val httpCacheDir = File(defaultDir, "HTTP Cache")
            val codeCacheDir = File(httpCacheDir, "Code Cache")
            val wasmDir = File(codeCacheDir, "wasm")
            val jsDir = File(codeCacheDir, "js")
            
            val dirs = listOf(webViewCacheDir, defaultDir, httpCacheDir, codeCacheDir, wasmDir, jsDir)
            for (dir in dirs) {
                if (!dir.exists()) {
                    dir.mkdirs()
                }
                dir.setReadable(true, false)
                dir.setWritable(true, false)
                dir.setExecutable(true, false)
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Failed to pre-create WebView cache directories", e)
        }

        // Initialize View Binding
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Ensure status bar and navigation bar icons are styled for a dark themed environment
        val windowInsetsController = WindowCompat.getInsetsController(window, window.decorView)
        windowInsetsController.isAppearanceLightStatusBars = false
        windowInsetsController.isAppearanceLightNavigationBars = false

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        // Setup Dynamic Safe Area handling
        setupSafeAreas()

        // Setup OnBackPressedCallback
        onBackPressedDispatcher.addCallback(this, backPressedCallback)

        // Setup RecyclerView
        setupRecyclerView()

        // Setup Search Views
        setupSearchListeners()

        // Pre-warm caches in background Dispatchers.IO to relieve the main thread
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            initFavoritesCache()
            initSearchHistoryCache()
        }

        // Initialize display state
        hideAllStatusMessages()
        hideAllSearchStatusMessages()
        updateClearButtonVisibility()

        // Initialize user preferred language localization
        val savedLang = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).getString("lang_code", "system") ?: "system"
        applyLocalization(savedLang)

        // Setup dynamic bottom navigation bar
        setupBottomNavBar()

        // Setup preferences listeners (languages and themes)
        setupSettingsListeners()

        // Setup app update checker in Settings
        setupUpdateChecker()

        // Setup click listeners for link buttons under the About screen
        setupAboutLinksClickListeners()

        // Setup Scroll To Top Listener
        binding.btnScrollToTop.setOnClickListener {
            scrollToTop()
        }

        // Initialize Telegram Search Buttons
        binding.telegramButtonsContainer.translationY = 150f * resources.displayMetrics.density
        binding.telegramButtonsContainer.alpha = 0f
        binding.btnTelegramSearch.setOnClickListener {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/soso?start=a_1741564693"))
                startActivity(intent)
            } catch (e: Exception) {
                android.widget.Toast.makeText(this, getLocalizedText("could_not_open_link", getResolvedLangCode()), android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnChineseSearchChat.setOnClickListener {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/ChineseSearchChat"))
                startActivity(intent)
            } catch (e: Exception) {
                android.widget.Toast.makeText(this, getLocalizedText("could_not_open_link", getResolvedLangCode()), android.widget.Toast.LENGTH_SHORT).show()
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
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val displayCutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())

            val topInset = maxOf(systemBars.top, displayCutout.top)
            val bottomInset = maxOf(systemBars.bottom, navBars.bottom, displayCutout.bottom)
            val leftInset = maxOf(systemBars.left, displayCutout.left)
            val rightInset = maxOf(systemBars.right, displayCutout.right)

            binding.headerSection.setPadding(
                binding.headerSection.paddingLeft,
                initialHeaderTop + topInset,
                binding.headerSection.paddingRight,
                binding.headerSection.paddingBottom
            )

            // Safe floating bottom margin: full navigation/system inset + floating gap (10dp)
            val floatingMargin = dpToPx(10)
            val bottomMarginPx = bottomInset + floatingMargin

            val navBarParams = binding.bottomNavBar.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            if (navBarParams != null) {
                navBarParams.bottomMargin = bottomMarginPx
                navBarParams.leftMargin = dpToPx(16) + leftInset
                navBarParams.rightMargin = dpToPx(16) + rightInset
                binding.bottomNavBar.layoutParams = navBarParams
            }

            val tgContainerParams = binding.telegramButtonsContainer.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            if (tgContainerParams != null) {
                tgContainerParams.bottomMargin = bottomMarginPx
                tgContainerParams.leftMargin = dpToPx(16) + leftInset
                tgContainerParams.rightMargin = dpToPx(16) + rightInset
                binding.telegramButtonsContainer.layoutParams = tgContainerParams
            }

            val scrollParams = binding.btnScrollToTop.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            if (scrollParams != null) {
                scrollParams.bottomMargin = bottomMarginPx + dpToPx(64)
                scrollParams.rightMargin = dpToPx(16) + rightInset
                binding.btnScrollToTop.layoutParams = scrollParams
            }

            // Frosted blur backdrop for navigation bar (occupies exact height of the navigation bar)
            if (bottomInset > 0) {
                binding.systemNavBarBlur.visibility = View.VISIBLE
                val blurHeight = bottomInset
                val blurLp = binding.systemNavBarBlur.layoutParams
                if (blurLp.height != blurHeight) {
                    blurLp.height = blurHeight
                    binding.systemNavBarBlur.layoutParams = blurLp
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    try {
                        binding.systemNavBarBlur.setRenderEffect(
                            android.graphics.RenderEffect.createBlurEffect(
                                20f,
                                20f,
                                android.graphics.Shader.TileMode.CLAMP
                            )
                        )
                    } catch (e: Throwable) {
                        // Fallback gracefully
                    }
                }
            } else {
                binding.systemNavBarBlur.visibility = View.GONE
            }

            updateContentPaddings()

            binding.modalHeader.setPadding(
                binding.modalHeader.paddingLeft,
                initialModalHeaderTop + topInset,
                binding.modalHeader.paddingRight,
                binding.modalHeader.paddingBottom
            )

            binding.modalScrollView.setPadding(
                binding.modalScrollView.paddingLeft,
                binding.modalScrollView.paddingTop,
                binding.modalScrollView.paddingRight,
                initialModalScrollBottom + bottomInset
            )

            binding.languageHeader.setPadding(
                binding.languageHeader.paddingLeft,
                initialLanguageHeaderTop + topInset,
                binding.languageHeader.paddingRight,
                binding.languageHeader.paddingBottom
            )

            binding.languageSelectionScrollView.setPadding(
                binding.languageSelectionScrollView.paddingLeft,
                binding.languageSelectionScrollView.paddingTop,
                binding.languageSelectionScrollView.paddingRight,
                initialLanguageScrollBottom + bottomInset
            )
            binding.languageSelectionScrollView.clipToPadding = false

            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun updateContentPaddings() {
        binding.headerSection.post {
            if (isDestroyed || isFinishing) return@post
            val headerHeight = binding.headerSection.height
            val bottomMargin = (binding.bottomNavBar.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.bottomMargin ?: dpToPx(16)
            val navBarHeight = if (binding.bottomNavBar.height > 0) binding.bottomNavBar.height else dpToPx(58)
            val bottomHeight = navBarHeight + bottomMargin + dpToPx(12)

            binding.videosRecyclerView.setPadding(
                binding.videosRecyclerView.paddingLeft,
                headerHeight,
                binding.videosRecyclerView.paddingRight,
                bottomHeight
            )
            binding.videosRecyclerView.clipToPadding = false

            binding.searchContentLayout.setPadding(
                0,
                headerHeight,
                0,
                0
            )

            binding.searchRecyclerView.setPadding(
                binding.searchRecyclerView.paddingLeft,
                0,
                binding.searchRecyclerView.paddingRight,
                bottomHeight
            )
            binding.searchRecyclerView.clipToPadding = false

            binding.favoritesRecyclerView.setPadding(
                binding.favoritesRecyclerView.paddingLeft,
                headerHeight,
                binding.favoritesRecyclerView.paddingRight,
                bottomHeight
            )
            binding.favoritesRecyclerView.clipToPadding = false

            binding.settingsContainer.setPadding(
                binding.settingsContainer.paddingLeft,
                headerHeight,
                binding.settingsContainer.paddingRight,
                bottomHeight
            )
            binding.settingsContainer.clipToPadding = false

            binding.searchHistoryContainer.setPadding(
                binding.searchHistoryContainer.paddingLeft,
                0,
                binding.searchHistoryContainer.paddingRight,
                bottomHeight
            )
            binding.searchHistoryContainer.clipToPadding = false
        }
    }

    private fun getOrCreateWebView(): WebView {
        modalWebView?.let { return it }
        try {
            val appWebViewDir = File(applicationInfo.dataDir, "app_webview")
            if (appWebViewDir.exists()) {
                appWebViewDir.listFiles()?.forEach { file ->
                    if (file.name.startsWith("variations_seed")) {
                        file.delete()
                    }
                }
            }
        } catch (_: Exception) {}

        val webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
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
        binding.modalWebViewContainer.removeAllViews()
        binding.modalWebViewContainer.addView(
            webView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        modalWebView = webView
        return webView
    }

    private val sharedViewPool by lazy {
        RecyclerView.RecycledViewPool().apply {
            setMaxRecycledViews(VideoAdapter.TYPE_ITEM, 25)
            setMaxRecycledViews(VideoAdapter.TYPE_SKELETON, 10)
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
            setRecycledViewPool(sharedViewPool)
            setHasFixedSize(true)
            setItemViewCacheSize(10)
            (itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = videoAdapter

            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    
                    val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return

                    val firstVisible = layoutManager.findFirstVisibleItemPosition()
                    if (getSavedTab() == "home") {
                        updateScrollToTopButtonVisibility(firstVisible > 1)
                    }

                    // Bottom nav sliding animation and action buttons on scroll
                    if (!recyclerView.canScrollVertically(-1)) {
                        showBottomNav()
                    } else if (dy > 15) {
                        hideBottomNav()
                    } else if (dy < -15) {
                        showBottomNav()
                    }

                    if (isLoading || reachedEnd) return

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
            setRecycledViewPool(sharedViewPool)
            setHasFixedSize(true)
            setItemViewCacheSize(10)
            (itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = favoritesAdapter

            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    
                    val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return

                    if (getSavedTab() == "favorites") {
                        val firstVisible = layoutManager.findFirstVisibleItemPosition()
                        updateScrollToTopButtonVisibility(firstVisible > 1)
                        if (!recyclerView.canScrollVertically(-1)) {
                            showBottomNav()
                        } else if (dy > 15) {
                            hideBottomNav()
                        } else if (dy < -15) {
                            showBottomNav()
                        }
                    }
                }
            })
        }

        // Initialize Search Recycler List
        searchAdapter = VideoAdapter(
            isFavoriteCheck = { video -> isFavorite(video) },
            onFavoriteClick = { video ->
                toggleFavoriteState(video)
            },
            onPlayClick = { video -> openPlayer(video) }
        )

        binding.searchRecyclerView.apply {
            setRecycledViewPool(sharedViewPool)
            setHasFixedSize(true)
            setItemViewCacheSize(10)
            (itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = searchAdapter

            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)

                    val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return

                    if (getSavedTab() == "search") {
                        val firstVisible = layoutManager.findFirstVisibleItemPosition()
                        updateScrollToTopButtonVisibility(firstVisible > 1)
                    }

                    if (!recyclerView.canScrollVertically(-1)) {
                        showBottomNav()
                    } else if (dy > 15) {
                        hideBottomNav()
                    } else if (dy < -15) {
                        showBottomNav()
                    }

                    if (isSearchLoading || searchReachedEnd || searchQuery.isEmpty()) return

                    val totalItemCount = layoutManager.itemCount
                    val lastVisibleItemPosition = layoutManager.findLastVisibleItemPosition()

                    if (lastVisibleItemPosition >= totalItemCount - 5) {
                        loadSearchResults(isNewSearch = false)
                    }
                }
            })
        }

        // On settings tab: bottom nav stays visible, telegram buttons and scroll to top button are disabled
        binding.settingsContainer.setOnScrollChangeListener(null)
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
                    Toast.makeText(this, getLocalizedText("link_copied", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, getLocalizedText("link_not_found", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, getLocalizedText("video_not_selected", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnModalTelegramSearch.setOnClickListener {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/soso?start=a_1741564693"))
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(this, getLocalizedText("could_not_open_link", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnModalChineseSearchChat.setOnClickListener {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/ChineseSearchChat"))
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(this, getLocalizedText("could_not_open_link", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnModalDownloadVideo.setOnClickListener {
            val video = activeVideo
            if (video == null) {
                Toast.makeText(this, getLocalizedText("video_not_selected", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            
            if (activeVideoQualities.isEmpty()) {
                Toast.makeText(this, getLocalizedText("quality_unavailable", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            
            val sortedQualities = activeVideoQualities.keys.sortedWith(Comparator { q1, q2 ->
                val h1 = q1.replace("p", "").toIntOrNull() ?: 0
                val h2 = q2.replace("p", "").toIntOrNull() ?: 0
                h1.compareTo(h2)
            }).reversed()
            
            val qualityArray = sortedQualities.toTypedArray()
            
            android.app.AlertDialog.Builder(this)
                .setTitle(getLocalizedText("select_quality_title", getResolvedLangCode()))
                .setItems(qualityArray) { dialog, which ->
                    val selected = qualityArray[which]
                    val url = activeVideoQualities[selected]
                    if (!url.isNullOrEmpty()) {
                        val rawTitle = video.getFormattedTitle()
                        val sanitized = sanitizeFilename(rawTitle)
                        val fileName = if (sanitized.isNotEmpty()) "$sanitized.mp4" else "video_$selected.mp4"
                        
                        downloadFile(url, "video", fileName)
                    } else {
                        Toast.makeText(this, getLocalizedText("link_not_found", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        binding.btnModalDownloadCover.setOnClickListener {
            val video = activeVideo
            if (video == null) {
                Toast.makeText(this, getLocalizedText("video_not_selected", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            
            val thumbSrc = video.thumbs?.firstOrNull()?.src
            if (thumbSrc.isNullOrEmpty()) {
                Toast.makeText(this, getLocalizedText("cover_unavailable", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            
            val extension = if (thumbSrc.contains(".png", ignoreCase = true)) "png" else "jpg"
            val rawTitle = video.getFormattedTitle()
            val sanitized = sanitizeFilename(rawTitle)
            val fileName = if (sanitized.isNotEmpty()) "$sanitized.$extension" else "cover.$extension"
            
            downloadFile(thumbSrc, "image", fileName)
        }

        // Show search history list on search input focus or click
        binding.searchInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && getSavedTab() == "search") {
                showSearchHistory()
            }
        }
        binding.searchInput.setOnClickListener {
            if (getSavedTab() == "search") {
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

    private fun recordUserPreference(text: String, weight: Int) {
        if (text.isBlank()) return
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val stopWords = setOf(
                "video", "eporner", "hd", "4k", "full", "free", "the", "and", "a", "an",
                "for", "with", "is", "in", "on", "at", "to", "from", "by", "of", "or",
                "com", "www", "http", "https", "1080p", "720p", "mp4", "best", "new", "top",
                "latest", "watch", "online", "porno", "porn", "xxx", "videos"
            )
            val tokens = text.lowercase(java.util.Locale.ROOT)
                .replace(Regex("[^a-z0-9\\s]"), " ")
                .split(Regex("\\s+"))
                .filter { it.length >= 3 && !stopWords.contains(it) && it.toIntOrNull() == null }

            if (tokens.isEmpty()) return@launch

            val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
            val json = prefs.getString("user_pref_scores", null)
            val scoreMap = mutableMapOf<String, Int>()

            if (!json.isNullOrEmpty()) {
                try {
                    val type = com.squareup.moshi.Types.newParameterizedType(Map::class.java, String::class.java, java.lang.Integer::class.java)
                    val adapter = moshiLocal.adapter<Map<String, Int>>(type)
                    adapter.fromJson(json)?.let { scoreMap.putAll(it) }
                } catch (_: Exception) {}
            }

            for (token in tokens) {
                val current = scoreMap[token] ?: 0
                scoreMap[token] = current + weight
            }

            try {
                val type = com.squareup.moshi.Types.newParameterizedType(Map::class.java, String::class.java, java.lang.Integer::class.java)
                val adapter = moshiLocal.adapter<Map<String, Int>>(type)
                val updatedJson = adapter.toJson(scoreMap)
                prefs.edit().putString("user_pref_scores", updatedJson).apply()
            } catch (_: Exception) {}
        }
    }

    private fun getTopUserPreferences(): List<String> {
        val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
        val json = prefs.getString("user_pref_scores", null)
        val defaultKeywords = listOf(
            "popular", "top-weekly", "amateur", "asian", "hd", "4k",
            "milf", "blonde", "lesbian", "hardcore", "teen", "pov", "reality"
        )

        if (json.isNullOrEmpty()) {
            return defaultKeywords
        }

        return try {
            val type = com.squareup.moshi.Types.newParameterizedType(Map::class.java, String::class.java, java.lang.Integer::class.java)
            val adapter = moshiLocal.adapter<Map<String, Int>>(type)
            val scoreMap = adapter.fromJson(json) ?: emptyMap()

            val sorted = scoreMap.entries.sortedByDescending { it.value }.map { it.key }
            if (sorted.isEmpty()) {
                defaultKeywords
            } else {
                (sorted + defaultKeywords).distinct().take(12)
            }
        } catch (_: Exception) {
            defaultKeywords
        }
    }

    private fun performSearch() {
        val query = binding.searchInput.text.toString().trim()
        hideAllSearchStatusMessages()
        showHeader()
        showBottomNav()
        hideSearchHistory()
        
        // Hide soft keyboard
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)

        if (query.isEmpty()) {
            searchQuery = ""
            searchPage = 1
            searchReachedEnd = false
            searchAdapter.clear()
            showSearchHistory()
            return
        }

        saveSearchQuery(query)
        recordUserPreference(query, 4)
        searchQuery = query
        loadSearchResults(isNewSearch = true)
    }

    private fun loadSearchResults(isNewSearch: Boolean) {
        if (isSearchLoading || searchQuery.isEmpty()) return

        if (isNewSearch) {
            searchPage = 1
            searchReachedEnd = false
            hideAllSearchStatusMessages()
            searchAdapter.showSkeleton(4)
            binding.searchLoadingLayout.visibility = View.GONE
        } else {
            searchAdapter.showLoader(true)
        }

        isSearchLoading = true
        binding.searchBtn.isEnabled = false

        lifecycleScope.launch {
            try {
                val response = EpornerClient.apiService.searchVideos(
                    query = searchQuery,
                    page = searchPage,
                    order = "top-weekly"
                )

                val fetchedVideos = response.videos ?: emptyList()

                if (isNewSearch && fetchedVideos.isEmpty()) {
                    searchAdapter.clear()
                    hideAllSearchStatusMessages()
                    binding.searchNoResultsMessage.visibility = View.VISIBLE
                    searchReachedEnd = true
                    return@launch
                }

                val existingUrls = searchAdapter.getAllUrls()
                val uniqueVideos = fetchedVideos.filter { v ->
                    val u = v.url
                    !u.isNullOrEmpty() && !existingUrls.contains(u)
                }

                if (uniqueVideos.isNotEmpty()) {
                    if (isNewSearch) {
                        searchAdapter.setVideos(uniqueVideos)
                    } else {
                        searchAdapter.addVideos(uniqueVideos)
                    }
                    searchPage++
                    hideAllSearchStatusMessages()
                } else if (fetchedVideos.isNotEmpty() && !isNewSearch) {
                    searchPage++
                    isSearchLoading = false
                    loadSearchResults(isNewSearch = false)
                    return@launch
                } else if (isNewSearch) {
                    searchAdapter.clear()
                    hideAllSearchStatusMessages()
                    binding.searchNoResultsMessage.visibility = View.VISIBLE
                    searchReachedEnd = true
                } else {
                    searchReachedEnd = true
                    searchAdapter.showEndMessage(true, getLocalizedText("reached_end", getResolvedLangCode()))
                }

            } catch (e: Exception) {
                Log.e("MainActivity", "Search API Connection error occurred", e)
                if (isNewSearch && (searchAdapter.itemCount == 0 || searchAdapter.isShowingSkeleton())) {
                    searchAdapter.clear()
                    hideAllSearchStatusMessages()
                    binding.searchErrorMessage.visibility = View.VISIBLE
                }
            } finally {
                isSearchLoading = false
                binding.searchBtn.isEnabled = true
                binding.searchLoadingLayout.visibility = View.GONE
                searchAdapter.showLoader(false)
            }
        }
    }

    private fun loadVideos(isNewSearch: Boolean) {
        if (isLoading) return

        if (isNewSearch) {
            currentPage = 1
            recommendationCycleIndex = 0
            searchCycleIndex = 0
            reachedEnd = false
            hideAllStatusMessages()
            videoAdapter.showSkeleton(4)
            binding.mainLoadingLayout.visibility = View.GONE
            videoAdapter.showLoader(false)
        } else {
            binding.mainLoadingLayout.visibility = View.GONE
            videoAdapter.showLoader(true)
        }

        isLoading = true
        binding.searchBtn.isEnabled = false

        val topPrefs = getTopUserPreferences()
        val isRecommendationMode = currentQuery.isEmpty()

        val actualQuery: String
        val actualOrder: String
        val apiPage: Int

        if (isRecommendationMode) {
            val prefKeyword = topPrefs[recommendationCycleIndex % topPrefs.size]
            val orderOptions = listOf("top-weekly", "latest", "top-monthly", "top-rated")
            actualOrder = orderOptions[(recommendationCycleIndex / topPrefs.size) % orderOptions.size]
            apiPage = (recommendationCycleIndex / (topPrefs.size * orderOptions.size)) + 1
            actualQuery = prefKeyword
        } else {
            actualQuery = currentQuery
            val fallbackOrders = listOf("top-weekly", "latest", "top-monthly", "top-rated")
            if (currentPage <= 10) {
                actualOrder = "top-weekly"
                apiPage = currentPage
            } else {
                actualOrder = fallbackOrders[searchCycleIndex % fallbackOrders.size]
                apiPage = (searchCycleIndex / fallbackOrders.size) + 1
            }
        }

        lifecycleScope.launch {
            try {
                val response = EpornerClient.apiService.searchVideos(
                    query = actualQuery,
                    page = apiPage,
                    order = actualOrder
                )
                
                val fetchedVideos = response.videos ?: emptyList()

                if (isNewSearch && fetchedVideos.isEmpty()) {
                    videoAdapter.clear()
                    hideAllStatusMessages()
                    binding.noResultsMessage.visibility = View.VISIBLE
                    reachedEnd = true
                    return@launch
                }

                val existingUrls = videoAdapter.getAllUrls()
                val uniqueVideos = fetchedVideos.filter { v ->
                    val u = v.url
                    !u.isNullOrEmpty() && !existingUrls.contains(u)
                }

                if (uniqueVideos.isNotEmpty()) {
                    if (isNewSearch) {
                        videoAdapter.setVideos(uniqueVideos)
                    } else {
                        videoAdapter.addVideos(uniqueVideos)
                    }
                    recommendationCycleIndex++
                    searchCycleIndex++
                    currentPage++
                    hideAllStatusMessages()
                } else if (fetchedVideos.isNotEmpty() && !isNewSearch) {
                    recommendationCycleIndex++
                    searchCycleIndex++
                    currentPage++
                    isLoading = false
                    loadVideos(isNewSearch = false)
                    return@launch
                } else if (isNewSearch) {
                    videoAdapter.clear()
                    hideAllStatusMessages()
                    binding.noResultsMessage.visibility = View.VISIBLE
                    reachedEnd = true
                }

            } catch (e: Exception) {
                Log.e("MainActivity", "API Connection error occurred", e)
                if (isNewSearch && (videoAdapter.itemCount == 0 || videoAdapter.isShowingSkeleton())) {
                    videoAdapter.clear()
                    hideAllStatusMessages()
                    binding.errorMessage.visibility = View.VISIBLE
                }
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

        recordUserPreference(video.title ?: "", 3)

        activeVideo = video
        binding.modalTitle.text = video.getFormattedTitle()

        // Reset qualities
        activeVideoQualities = emptyMap()
        selectedQuality = null

        val fav = isFavorite(video)
        binding.btnToggleFavorite.text = if (fav) {
            getLocalizedText("remove_favorites", getResolvedLangCode())
        } else {
            getLocalizedText("add_favorites", getResolvedLangCode())
        }
        binding.btnToggleFavorite.setIconResource(if (fav) R.drawable.ic_heart else R.drawable.ic_heart_outline)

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

        // Reset player state and show video preview thumbnail from API
        releasePlayer()
        binding.modalPlayerView.visibility = View.GONE
        binding.modalWebViewContainer.visibility = View.GONE
        binding.playerLoadingLayout.visibility = View.GONE
        binding.playerPreviewContainer.visibility = View.VISIBLE

        // Load preview thumbnail image from API
        val thumbUrl = video.thumbs?.lastOrNull()?.src ?: video.defaultThumb?.src ?: ""
        if (thumbUrl.isNotEmpty()) {
            binding.playerPreviewImage.load(thumbUrl) {
                crossfade(true)
            }
        } else {
            binding.playerPreviewImage.setImageDrawable(null)
        }

        // Click on preview container/play icon starts playback
        binding.playerPreviewContainer.setOnClickListener {
            binding.playerPreviewContainer.visibility = View.GONE
            startVideoPlayback(video)
        }
    }

    private fun startVideoPlayback(video: com.offpolice.eporner.model.Video) {
        val embedUrl = video.embed
        val pageUrl = video.url ?: ""

        if (pageUrl.isNotEmpty()) {
            binding.playerLoadingLayout.visibility = View.VISIBLE
            binding.modalPlayerView.visibility = View.GONE
            binding.modalWebViewContainer.visibility = View.GONE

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
                    binding.modalWebViewContainer.visibility = View.GONE
                    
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
                    binding.modalWebViewContainer.visibility = View.VISIBLE
                    getOrCreateWebView().loadUrl(embedUrl ?: "")
                    Toast.makeText(this@MainActivity, getLocalizedText("error_fetching_link_fallback", getResolvedLangCode()), Toast.LENGTH_LONG).show()
                }
            }
        } else {
            binding.playerLoadingLayout.visibility = View.GONE
            binding.modalPlayerView.visibility = View.GONE
            binding.modalWebViewContainer.visibility = View.VISIBLE
            getOrCreateWebView().loadUrl(embedUrl ?: "")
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

                if (!isPlayerLocked) {
                    val lockContainer = binding.modalPlayerView.findViewById<View>(R.id.playerLockButtonContainer)
                    if (lockContainer != null) {
                        lockContainer.animate().cancel()
                        lockContainer.visibility = View.VISIBLE
                        lockContainer.alpha = 1f
                        scheduleHideLockButton()
                    }
                }
            } else {
                if (!isPlayerLocked) {
                    val lockContainer = binding.modalPlayerView.findViewById<View>(R.id.playerLockButtonContainer)
                    lockContainer?.visibility = View.GONE
                }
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

        val lockContainer = binding.modalPlayerView.findViewById<View>(R.id.playerLockButtonContainer)
        val lockIcon = binding.modalPlayerView.findViewById<ImageView>(R.id.playerLockIcon)
        lockContainer?.setOnClickListener {
            isPlayerLocked = !isPlayerLocked
            val playerView = binding.modalPlayerView
            val resolvedCode = getResolvedLangCode()
            if (isPlayerLocked) {
                lockIcon?.setImageResource(R.drawable.ic_lock)
                playerView.hideController()
                playerView.useController = false
                Toast.makeText(this@MainActivity, getLocalizedText("player_screen_locked", resolvedCode), Toast.LENGTH_SHORT).show()
                scheduleHideLockButton()
            } else {
                lockIcon?.setImageResource(R.drawable.ic_lock_open)
                playerView.useController = true
                playerView.showController()
                Toast.makeText(this@MainActivity, getLocalizedText("player_screen_unlocked", resolvedCode), Toast.LENGTH_SHORT).show()
                scheduleHideLockButton()
            }
        }

        injectGearButton()
        setupDoubleTapToSeek()
    }

    private fun scheduleHideLockButton() {
        lockHideRunnable?.let { lockHideHandler.removeCallbacks(it) }
        val lockContainer = binding.modalPlayerView.findViewById<View>(R.id.playerLockButtonContainer) ?: return
        lockContainer.animate().cancel()
        lockContainer.visibility = View.VISIBLE
        lockContainer.alpha = 1f

        val runnable = Runnable {
            lockContainer.animate().alpha(0f).setDuration(300).withEndAction {
                lockContainer.visibility = View.GONE
            }.start()
        }
        lockHideRunnable = runnable
        lockHideHandler.postDelayed(runnable, 2500)
    }

    private fun updatePlayerBrightness(brightness: Float) {
        val lp = window.attributes
        lp.screenBrightness = brightness
        window.attributes = lp

        fullscreenDialog?.window?.let { fw ->
            val flp = fw.attributes
            flp.screenBrightness = brightness
            fw.attributes = flp
        }
    }

    private fun showGestureFeedback(isBrightness: Boolean, percent: Int) {
        val feedbackOverlay = binding.modalPlayerView.findViewById<View>(R.id.gestureFeedbackOverlay) ?: return
        val feedbackIcon = binding.modalPlayerView.findViewById<ImageView>(R.id.gestureFeedbackIcon) ?: return
        val feedbackText = binding.modalPlayerView.findViewById<TextView>(R.id.gestureFeedbackText) ?: return

        feedbackHideRunnable?.let { feedbackHideHandler.removeCallbacks(it) }
        feedbackOverlay.visibility = View.VISIBLE
        feedbackOverlay.alpha = 1f

        if (isBrightness) {
            feedbackIcon.setImageResource(R.drawable.ic_brightness)
        } else {
            feedbackIcon.setImageResource(if (percent == 0) R.drawable.ic_volume_off else R.drawable.ic_volume)
        }
        feedbackText.text = "$percent%"
    }

    private fun scheduleHideGestureFeedback() {
        feedbackHideRunnable?.let { feedbackHideHandler.removeCallbacks(it) }
        val feedbackOverlay = binding.modalPlayerView.findViewById<View>(R.id.gestureFeedbackOverlay) ?: return

        val runnable = Runnable {
            feedbackOverlay.animate().alpha(0f).setDuration(250).withEndAction {
                feedbackOverlay.visibility = View.GONE
            }.start()
        }
        feedbackHideRunnable = runnable
        feedbackHideHandler.postDelayed(runnable, 600)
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
                if (isPlayerLocked) {
                    scheduleHideLockButton()
                    val resolvedCode = getResolvedLangCode()
                    Toast.makeText(this@MainActivity, getLocalizedText("player_screen_locked", resolvedCode), Toast.LENGTH_SHORT).show()
                } else {
                    exitFullscreen()
                }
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

        val density = resources.displayMetrics.density
        val buttonSize = (44 * density).toInt()
        val margin = (16 * density).toInt()

        val backButton = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back_arrow)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.parseColor("#80000000"))
            }
            imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
            contentDescription = "Exit Fullscreen"
            setOnClickListener {
                if (isPlayerLocked) {
                    scheduleHideLockButton()
                    val resolvedCode = getResolvedLangCode()
                    Toast.makeText(this@MainActivity, getLocalizedText("player_screen_locked", resolvedCode), Toast.LENGTH_SHORT).show()
                } else {
                    exitFullscreen()
                }
            }
        }
        val backLp = FrameLayout.LayoutParams(buttonSize, buttonSize).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            setMargins(margin, margin, margin, margin)
        }
        dialogLayout.addView(backButton, backLp)
        fullscreenBackButton = backButton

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
        playerView.findViewById<ImageButton>(androidx.media3.ui.R.id.exo_fullscreen)?.apply {
            isSelected = true
            setImageResource(R.drawable.ic_fullscreen_exit)
        }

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

        // Restore screen orientation to portrait
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

        // Detach from dialog
        (playerView.parent as? ViewGroup)?.removeView(playerView)

        // Reattach to original layout using original parameters
        parentLayout.addView(playerView, originalIndex, originalParams)

        // Sync the fullscreen button icon (shows enter icon)
        playerView.findViewById<ImageButton>(androidx.media3.ui.R.id.exo_fullscreen)?.apply {
            isSelected = false
            setImageResource(R.drawable.ic_fullscreen)
        }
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
        val playerView = binding.modalPlayerView

        playerView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startTouchX = event.x
                    startTouchY = event.y
                    isGestureDragging = false
                    dragMode = 0

                    val width = playerView.width
                    if (width > 0 && !isPlayerLocked) {
                        if (startTouchX < width / 2f) {
                            // Left side: Brightness
                            var curBrightness = window.attributes.screenBrightness
                            fullscreenDialog?.window?.let { fw ->
                                val b = fw.attributes.screenBrightness
                                if (b >= 0f) curBrightness = b
                            }
                            if (curBrightness < 0f) {
                                try {
                                    val sysB = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
                                    curBrightness = sysB / 255f
                                } catch (e: Exception) {
                                    curBrightness = 0.5f
                                }
                            }
                            initialGestureValue = curBrightness
                        } else {
                            // Right side: Volume
                            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                            val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                            val curV = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                            initialGestureValue = if (maxV > 0) curV.toFloat() / maxV else 0.5f
                        }
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - startTouchX
                    val dy = startTouchY - event.y // Drag up is positive
                    val absDx = Math.abs(dx)
                    val absDy = Math.abs(dy)

                    if (!isPlayerLocked) {
                        if (!isGestureDragging && absDy > touchSlop && absDy > absDx * 1.2f) {
                            isGestureDragging = true
                            val width = playerView.width
                            dragMode = if (startTouchX < width / 2f) 1 else 2
                        }

                        if (isGestureDragging) {
                            val height = playerView.height.toFloat()
                            if (height > 0) {
                                val deltaFraction = dy / (height * 0.75f)
                                if (dragMode == 1) {
                                    // Brightness adjustment
                                    val newBrightness = (initialGestureValue + deltaFraction).coerceIn(0.01f, 1.0f)
                                    updatePlayerBrightness(newBrightness)
                                    showGestureFeedback(true, (newBrightness * 100).toInt())
                                } else if (dragMode == 2) {
                                    // Volume adjustment
                                    val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                                    val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                    val newVolFrac = (initialGestureValue + deltaFraction).coerceIn(0f, 1f)
                                    val targetVol = (newVolFrac * maxV).toInt().coerceIn(0, maxV)
                                    am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                    val volPercent = if (maxV > 0) ((targetVol.toFloat() / maxV) * 100).toInt() else 0
                                    showGestureFeedback(false, volPercent)
                                }
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isGestureDragging) {
                        scheduleHideGestureFeedback()
                    } else {
                        if (isPlayerLocked) {
                            scheduleHideLockButton()
                        } else {
                            handlePlayerTap(event.x)
                        }
                    }
                    isGestureDragging = false
                    dragMode = 0
                }
            }
            true
        }
    }

    private fun handlePlayerTap(tapX: Float) {
        val playerView = binding.modalPlayerView
        val width = playerView.width
        if (width <= 0) return

        val isLeft = tapX < width / 2
        val now = System.currentTimeMillis()

        if (now - lastTapTime < 350) {
            if (isLeft == isSeekingLeft) {
                singleTapRunnable?.let { seekResetHandler.removeCallbacks(it) }
                singleTapRunnable = null

                seekResetRunnable?.let { seekResetHandler.removeCallbacks(it) }

                if (seekAccumulation == 0) {
                    seekAccumulation = 10
                } else {
                    seekAccumulation += 10
                }
                lastTapTime = now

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

                showSeekOverlay(isLeft, seekAccumulation)

                val resetRunnable = Runnable {
                    seekAccumulation = 0
                }
                seekResetRunnable = resetRunnable
                seekResetHandler.postDelayed(resetRunnable, 650)
            } else {
                singleTapRunnable?.let { seekResetHandler.removeCallbacks(it) }

                if (playerView.isControllerFullyVisible) {
                    playerView.hideController()
                } else {
                    playerView.showController()
                    scheduleHideLockButton()
                }
                singleTapRunnable = null

                lastTapTime = now
                isSeekingLeft = isLeft
                seekAccumulation = 0
            }
        } else {
            singleTapRunnable?.let { seekResetHandler.removeCallbacks(it) }

            val tapRunnable = Runnable {
                if (playerView.isControllerFullyVisible) {
                    playerView.hideController()
                } else {
                    playerView.showController()
                    scheduleHideLockButton()
                }
                singleTapRunnable = null
            }
            singleTapRunnable = tapRunnable
            seekResetHandler.postDelayed(tapRunnable, 350)

            lastTapTime = now
            isSeekingLeft = isLeft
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
            val resolvedCode = getResolvedLangCode()
            textView.text = if (isLeft) {
                String.format(getLocalizedText("seek_seconds_left", resolvedCode), seconds)
            } else {
                String.format(getLocalizedText("seek_seconds_right", resolvedCode), seconds)
            }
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
                
                Toast.makeText(this, String.format(getLocalizedText("quality_changed_to", getResolvedLangCode()), qualityLabel), Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Error switching quality", e)
            Toast.makeText(this, getLocalizedText("error_changing_quality", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
        }
    }

    private fun showQualitySelectionInPlayer() {
        val playerView = binding.modalPlayerView
        if (activeVideoQualities.isEmpty()) {
            Toast.makeText(this, getLocalizedText("quality_unavailable_playback", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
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
            Toast.makeText(this, getLocalizedText("playback_error", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
        }
    }

    private fun releasePlayer() {
        fullscreenDialog?.dismiss()
        fullscreenDialog = null
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

        // Reset lock state & UI
        isPlayerLocked = false
        val lockIcon = binding.modalPlayerView.findViewById<ImageView>(R.id.playerLockIcon)
        lockIcon?.setImageResource(R.drawable.ic_lock_open)
        binding.modalPlayerView.useController = true
        binding.modalPlayerView.findViewById<View>(R.id.playerLockButtonContainer)?.visibility = View.VISIBLE
        binding.modalPlayerView.findViewById<View>(R.id.gestureFeedbackOverlay)?.visibility = View.GONE

        // Reset screen brightness
        val lp = window.attributes
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp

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
                binding.modalWebViewContainer.visibility = View.GONE
                modalWebView?.loadUrl("about:blank") // stops video/audio playback
                updateBackCallbackState()
            }
            .start()
        activeVideo = null
        updateBackCallbackState()
    }

    private fun clearSearchInput() {
        showHeader()
        showBottomNav()
        binding.searchInput.setText("")
        searchQuery = ""
        searchPage = 1
        searchReachedEnd = false
        searchAdapter.clear()
        hideAllSearchStatusMessages()
        updateClearButtonVisibility()
        showSearchHistory()
        
        binding.searchInput.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(binding.searchInput, InputMethodManager.SHOW_IMPLICIT)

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

    private fun hideAllSearchStatusMessages() {
        binding.searchNoResultsMessage.visibility = View.GONE
        binding.searchErrorMessage.visibility = View.GONE
        binding.searchLoadingLayout.visibility = View.GONE
        if (::searchAdapter.isInitialized) {
            searchAdapter.showEndMessage(false)
        }
    }

    private fun showHeader() {
        if (isHeaderVisible) return
        isHeaderVisible = true
        binding.headerSection.animate()
            .translationY(0f)
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
    }

    private fun showBottomNav() {
        if (isBottomNavVisible) return
        isBottomNavVisible = true

        binding.bottomNavBar.animate()
            .translationY(0f)
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()

        val translationDistance = 150f * resources.displayMetrics.density
        binding.telegramButtonsContainer.animate()
            .translationY(translationDistance)
            .alpha(0f)
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                binding.telegramButtonsContainer.visibility = View.GONE
            }
            .start()
    }

    private fun hideBottomNav() {
        if (!isBottomNavVisible || currentTabName == "settings") return
        isBottomNavVisible = false

        val bottomMargin = (binding.bottomNavBar.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.bottomMargin ?: dpToPx(16)
        val translationDistance = (binding.bottomNavBar.height + bottomMargin + dpToPx(32)).toFloat()

        binding.bottomNavBar.animate()
            .translationY(translationDistance)
            .setDuration(300)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .start()

        // Reveal telegram buttons container in place of nav bar
        binding.telegramButtonsContainer.visibility = View.VISIBLE
        binding.telegramButtonsContainer.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(300)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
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
            java.util.Locale.forLanguageTag(langCode)
        }
        java.util.Locale.setDefault(locale)
        val config = android.content.res.Configuration(resources.configuration)
        config.setLocale(locale)
        @Suppress("DEPRECATION")
        resources.updateConfiguration(config, resources.displayMetrics)
        @Suppress("DEPRECATION")
        applicationContext.resources.updateConfiguration(config, applicationContext.resources.displayMetrics)
    }

    private fun getStringResId(key: String): Int {
        return when (key) {
            "search_hint" -> R.string.search_hint
            "loading_content" -> R.string.loading_content
            "please_wait" -> R.string.please_wait
            "enter_query" -> R.string.enter_query
            "no_results" -> R.string.no_results
            "error_msg" -> R.string.error_msg
            "reached_end" -> R.string.reached_end
            "copy_link" -> R.string.copy_link
            "add_favorites" -> R.string.add_favorites
            "remove_favorites" -> R.string.remove_favorites
            "favorites_empty" -> R.string.favorites_empty
            "favorites_loading" -> R.string.favorites_loading
            "loading_indicator_text" -> R.string.loading_indicator_text
            "tab_home" -> R.string.tab_home
            "tab_search" -> R.string.tab_search
            "tab_favorites" -> R.string.tab_favorites
            "tab_about" -> R.string.tab_about
            "tab_settings" -> R.string.tab_settings
            "about_info_header" -> R.string.about_info_header
            "about_info_text" -> R.string.about_info_text
            "about_disclaimer_header" -> R.string.about_disclaimer_header
            "about_disclaimer_text" -> R.string.about_disclaimer_text
            "about_dev_header" -> R.string.about_dev_header
            "about_ad_header" -> R.string.about_ad_header
            "about_api_header" -> R.string.about_api_header
            "settings_language_header" -> R.string.settings_language_header
            "settings_language_system" -> R.string.settings_language_system
            "search_history_title" -> R.string.search_history_title
            "clear_history" -> R.string.clear_history
            "select_quality_title" -> R.string.select_quality_title
            "download_video" -> R.string.download_video
            "download_cover" -> R.string.download_cover
            "added_to_favorites" -> R.string.added_to_favorites
            "removed_from_favorites" -> R.string.removed_from_favorites
            "link_copied" -> R.string.link_copied
            "download_started" -> R.string.download_started
            "download_error" -> R.string.download_error
            "could_not_open_link" -> R.string.could_not_open_link
            "link_not_found" -> R.string.link_not_found
            "video_not_selected" -> R.string.video_not_selected
            "quality_unavailable" -> R.string.quality_unavailable
            "cover_unavailable" -> R.string.cover_unavailable
            "error_fetching_link_fallback" -> R.string.error_fetching_link_fallback
            "quality_changed_to" -> R.string.quality_changed_to
            "error_changing_quality" -> R.string.error_changing_quality
            "quality_unavailable_playback" -> R.string.quality_unavailable_playback
            "playback_error" -> R.string.playback_error
            "download_started_path" -> R.string.download_started_path
            "search_history_empty" -> R.string.search_history_empty
            "seek_seconds_left" -> R.string.seek_seconds_left
            "seek_seconds_right" -> R.string.seek_seconds_right
            "player_screen_locked" -> R.string.player_screen_locked
            "player_screen_unlocked" -> R.string.player_screen_unlocked
            "chip_recommendations" -> R.string.chip_recommendations
            "chip_popular" -> R.string.chip_popular
            "chip_latest" -> R.string.chip_latest
            "chip_top_rated" -> R.string.chip_top_rated
            "settings_update_header" -> R.string.settings_update_header
            "settings_check_updates" -> R.string.settings_check_updates
            "update_available_title" -> R.string.update_available_title
            "update_available_badge" -> R.string.update_available_badge
            "update_up_to_date" -> R.string.update_up_to_date
            "update_check_failed" -> R.string.update_check_failed
            "update_repo_not_configured" -> R.string.update_repo_not_configured
            "update_release_notes_empty" -> R.string.update_release_notes_empty
            "update_action_download" -> R.string.update_action_download
            "update_action_install" -> R.string.update_action_install
            "update_action_later" -> R.string.update_action_later
            "update_action_cancel" -> R.string.update_action_cancel
            "update_downloading" -> R.string.update_downloading
            "update_download_failed" -> R.string.update_download_failed
            "update_permission_required" -> R.string.update_permission_required
            "update_no_apk_asset" -> R.string.update_no_apk_asset
            else -> resources.getIdentifier(key, "string", packageName)
        }
    }

    private fun getLocalizedText(key: String, lang: String): String {
        val resId = getStringResId(key)
        if (resId != 0) {
            try {
                val config = android.content.res.Configuration(resources.configuration)
                config.setLocale(java.util.Locale.forLanguageTag(lang))
                val localizedContext = createConfigurationContext(config)
                val str = localizedContext.resources.getString(resId)
                if (str.isNotEmpty()) return str
            } catch (_: Exception) {}
            try {
                return resources.getString(resId)
            } catch (_: Exception) {}
        }
        return ""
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
            when (sysLocale) {
                "ru" -> "ru"
                "uk", "ua" -> "uk"
                "ja" -> "ja"
                "ko" -> "ko"
                "zh" -> {
                    val country = sysLocaleObj?.country ?: ""
                    val script = sysLocaleObj?.script ?: ""
                    if (country == "TW" || country == "HK" || country == "MO" || script == "Hant") {
                        "zh-TW"
                    } else {
                        "zh-CN"
                    }
                }
                else -> "en"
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
        binding.searchNoResultsMessage.text = getLocalizedText("no_results", resolvedCode)
        binding.searchErrorMessage.text = getLocalizedText("error_msg", resolvedCode)
        
        if (reachedEnd && videoAdapter.itemCount > 0) {
            videoAdapter.showEndMessage(true, getLocalizedText("reached_end", resolvedCode))
        }
        
        binding.tvTabHome.text = getLocalizedText("tab_home", resolvedCode)
        binding.tvTabSearch.text = getLocalizedText("tab_search", resolvedCode)
        binding.tvTabFavorites.text = getLocalizedText("tab_favorites", resolvedCode)
        binding.tvTabSettings.text = getLocalizedText("tab_settings", resolvedCode)

        // Set localized header title dynamically according to active tab
        val activeTab = getSavedTab()
        if (activeTab == "search") {
            binding.headerTitle.visibility = View.GONE
            binding.searchContainer.visibility = View.VISIBLE
        } else {
            binding.headerTitle.visibility = View.VISIBLE
            binding.searchContainer.visibility = View.GONE
            if (activeTab == "home") {
                binding.headerTitle.text = "EPORNER"
            } else {
                binding.headerTitle.text = getLocalizedText("tab_$activeTab", resolvedCode)
            }
        }

        binding.settingsSectionLanguageHeader.text = getLocalizedText("settings_language_header", resolvedCode)
        binding.settingsLanguageHeader.text = getLocalizedText("settings_language_header", resolvedCode)
        binding.languageSelectionScreenTitle.text = getLocalizedText("settings_language_header", resolvedCode)
        binding.sepLangTextSystem.text = getLocalizedText("settings_language_system", resolvedCode)

        binding.settingsSectionUpdateHeader.text = getLocalizedText("settings_update_header", resolvedCode)
        binding.settingsUpdateTitle.text = getLocalizedText("settings_check_updates", resolvedCode)
        updateVersionStatusUI()

        binding.noFavoritesMessage.text = getLocalizedText("favorites_empty", resolvedCode)

        binding.aboutInfoHeader.text = getLocalizedText("about_info_header", resolvedCode)
        binding.aboutInfoText.text = getLocalizedText("about_info_text", resolvedCode)
        binding.aboutDevHeader.text = getLocalizedText("about_dev_header", resolvedCode)
        binding.aboutAdHeader.text = getLocalizedText("about_ad_header", resolvedCode)
        binding.aboutApiHeader.text = getLocalizedText("about_api_header", resolvedCode)
        binding.aboutDisclaimerHeader.text = getLocalizedText("about_disclaimer_header", resolvedCode)
        binding.aboutDisclaimerText.text = getLocalizedText("about_disclaimer_text", resolvedCode)

        binding.copyLinksBtn.text = getLocalizedText("copy_link", resolvedCode)
        binding.btnModalDownloadVideo.text = getLocalizedText("download_video", resolvedCode)
        binding.btnModalDownloadCover.text = getLocalizedText("download_cover", resolvedCode)
        
        activeVideo?.let {
            val fav = isFavorite(it)
            binding.btnToggleFavorite.text = if (fav) {
                getLocalizedText("remove_favorites", resolvedCode)
            } else {
                getLocalizedText("add_favorites", resolvedCode)
            }
            binding.btnToggleFavorite.setIconResource(if (fav) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        }
    }

    // --- FAVORITES ENGINE ---

    // In-memory favorites cache for O(1) checks and async Dispatchers.IO persistence
    private val favoritesCache = mutableListOf<com.offpolice.eporner.model.Video>()
    private val favoriteUrls = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    @Volatile
    private var isFavoritesInitialized = false

    private fun initFavoritesCache() {
        if (isFavoritesInitialized) return
        val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
        val json = prefs.getString("favorites_list", null)
        if (!json.isNullOrEmpty()) {
            try {
                val type = Types.newParameterizedType(List::class.java, com.offpolice.eporner.model.Video::class.java)
                val adapter = moshiLocal.adapter<List<com.offpolice.eporner.model.Video>>(type)
                val list = adapter.fromJson(json) ?: emptyList()
                synchronized(favoritesCache) {
                    favoritesCache.clear()
                    favoritesCache.addAll(list)
                }
                favoriteUrls.clear()
                list.mapNotNull { it.url }.forEach { favoriteUrls.add(it) }
            } catch (_: Exception) {}
        }
        isFavoritesInitialized = true
    }

    private fun getFavorites(): List<com.offpolice.eporner.model.Video> {
        if (!isFavoritesInitialized) {
            initFavoritesCache()
        }
        return synchronized(favoritesCache) { ArrayList(favoritesCache) }
    }

    private fun saveFavoritesAsync() {
        val listCopy = synchronized(favoritesCache) { ArrayList(favoritesCache) }
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
                val type = Types.newParameterizedType(List::class.java, com.offpolice.eporner.model.Video::class.java)
                val adapter = moshiLocal.adapter<List<com.offpolice.eporner.model.Video>>(type)
                val json = adapter.toJson(listCopy)
                prefs.edit().putString("favorites_list", json).apply()
            } catch (_: Exception) {}
        }
    }

    private fun addFavorite(video: com.offpolice.eporner.model.Video) {
        val url = video.url ?: return
        if (!isFavoritesInitialized) initFavoritesCache()
        if (favoriteUrls.add(url)) {
            synchronized(favoritesCache) {
                favoritesCache.add(0, video)
            }
            saveFavoritesAsync()
            recordUserPreference(video.title ?: "", 5)
            Toast.makeText(this, getLocalizedText("added_to_favorites", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
        }
    }

    private fun removeFavorite(video: com.offpolice.eporner.model.Video) {
        val url = video.url ?: return
        if (!isFavoritesInitialized) initFavoritesCache()
        if (favoriteUrls.remove(url)) {
            synchronized(favoritesCache) {
                favoritesCache.removeAll { it.url == url }
            }
            saveFavoritesAsync()
            Toast.makeText(this, getLocalizedText("removed_from_favorites", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
        }
    }

    private fun isFavorite(video: com.offpolice.eporner.model.Video): Boolean {
        val url = video.url ?: return false
        if (!isFavoritesInitialized) {
            initFavoritesCache()
        }
        return favoriteUrls.contains(url)
    }

    private fun refreshFavoritesList(showLoader: Boolean = false) {
        val list = getFavorites()
        if (showLoader && list.isNotEmpty()) {
            favoritesAdapter.showSkeleton(minOf(list.size, 3))
            binding.favoritesLoadingLayout.visibility = View.GONE
            binding.favoritesRecyclerView.visibility = View.VISIBLE
            binding.noFavoritesMessage.visibility = View.GONE
            lifecycleScope.launch {
                kotlinx.coroutines.delay(200)
                favoritesAdapter.setVideos(list)
            }
        } else {
            binding.favoritesLoadingLayout.visibility = View.GONE
            binding.favoritesRecyclerView.visibility = View.VISIBLE
            if (list.isEmpty()) {
                binding.noFavoritesMessage.visibility = View.VISIBLE
                favoritesAdapter.clear()
            } else {
                binding.noFavoritesMessage.visibility = View.GONE
                favoritesAdapter.setVideos(list)
            }
        }
    }

    private fun toggleFavoriteState(video: com.offpolice.eporner.model.Video) {
        val wasFavorite = isFavorite(video)
        if (wasFavorite) {
            removeFavorite(video)
            favoritesAdapter.removeVideo(video)
            if (getFavorites().isEmpty()) {
                binding.noFavoritesMessage.alpha = 0f
                binding.noFavoritesMessage.visibility = View.VISIBLE
                binding.noFavoritesMessage.animate().alpha(1f).setDuration(200).start()
            }
        } else {
            addFavorite(video)
            binding.noFavoritesMessage.visibility = View.GONE
            favoritesAdapter.insertVideo(0, video)
        }

        // Targeted payload update for Home and Search lists (0 frame drop, 0 full re-bind)
        videoAdapter.notifyFavoriteStateChanged(video.url)
        if (::searchAdapter.isInitialized) {
            searchAdapter.notifyFavoriteStateChanged(video.url)
        }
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
            binding.btnToggleFavorite.setIconResource(if (isNowFav) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        }
    }

    // --- NAVIGATION ENGINE ---

    private fun getSavedTab(): String {
        val tab = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).getString("active_tab", "home") ?: "home"
        return if (tab == "about") "settings" else tab
    }

    private fun saveActiveTab(tab: String) {
        getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).edit()
            .putString("active_tab", tab)
            .apply()
    }

    private fun setupBottomNavBar() {
        binding.tabHome.setOnClickListener {
            if (currentTabName == "home") {
                binding.videosRecyclerView.smoothScrollToPosition(0)
            } else {
                switchTab("home")
            }
        }
        binding.tabSearch.setOnClickListener {
            if (currentTabName == "search") {
                binding.searchInput.requestFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(binding.searchInput, InputMethodManager.SHOW_IMPLICIT)
            } else {
                switchTab("search")
            }
        }
        binding.tabFavorites.setOnClickListener {
            if (currentTabName == "favorites") {
                binding.favoritesRecyclerView.smoothScrollToPosition(0)
            } else {
                switchTab("favorites")
            }
        }
        binding.tabSettings.setOnClickListener {
            if (currentTabName == "settings") {
                binding.settingsContainer.smoothScrollTo(0, 0)
            } else {
                switchTab("settings")
            }
        }
        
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
        binding.searchScreenContainer.visibility = if (tab == "search") View.VISIBLE else View.GONE
        binding.favoritesContainer.visibility = if (tab == "favorites") View.VISIBLE else View.GONE
        binding.settingsContainer.visibility = if (tab == "settings") View.VISIBLE else View.GONE
        binding.languageSelectionScreenContainer.visibility = View.GONE
        binding.headerSection.visibility = View.VISIBLE
        
        showHeader()
        showBottomNav()
        if (tab == "settings") {
            binding.telegramButtonsContainer.animate().cancel()
            binding.telegramButtonsContainer.visibility = View.GONE
            binding.telegramButtonsContainer.alpha = 0f
            updateScrollToTopButtonVisibility(false)
        }
        
        if (tab == "favorites") {
            refreshFavoritesList(showLoader = true)
        }

        if (tab == "search") {
            if (searchQuery.isEmpty() || searchAdapter.itemCount == 0) {
                showSearchHistory()
                binding.searchInput.requestFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(binding.searchInput, InputMethodManager.SHOW_IMPLICIT)
            } else {
                hideSearchHistory()
            }
        } else {
            hideSearchHistory()
        }

        // Update header application title dynamically
        val resolvedCode = getResolvedLangCode()

        if (tab == "search") {
            binding.headerTitle.visibility = View.GONE
            binding.searchContainer.visibility = View.VISIBLE
        } else {
            binding.headerTitle.visibility = View.VISIBLE
            binding.searchContainer.visibility = View.GONE
            if (tab == "home") {
                binding.headerTitle.text = "EPORNER"
            } else {
                binding.headerTitle.text = getLocalizedText("tab_$tab", resolvedCode)
            }
        }
        
        val isHome = tab == "home"
        val isSearch = tab == "search"
        val isFavorites = tab == "favorites"
        val isSettings = tab == "settings"

        val activeTextColor = android.graphics.Color.parseColor("#E50914")
        val inactiveTextColor = android.graphics.Color.parseColor("#7F8C99")
        val activeIconColor = android.graphics.Color.parseColor("#E50914")
        val inactiveIconColor = android.graphics.Color.parseColor("#7F8C99")

        binding.pillHome.setBackgroundResource(if (isHome) R.drawable.bg_nav_pill_active else 0)
        binding.ivTabHome.setImageResource(if (isHome) R.drawable.ic_home else R.drawable.ic_home_outline)
        binding.ivTabHome.imageTintList = android.content.res.ColorStateList.valueOf(if (isHome) activeIconColor else inactiveIconColor)
        binding.tvTabHome.setTextColor(if (isHome) activeTextColor else inactiveTextColor)

        binding.pillSearch.setBackgroundResource(if (isSearch) R.drawable.bg_nav_pill_active else 0)
        binding.ivTabSearch.setImageResource(R.drawable.ic_search)
        binding.ivTabSearch.imageTintList = android.content.res.ColorStateList.valueOf(if (isSearch) activeIconColor else inactiveIconColor)
        binding.tvTabSearch.setTextColor(if (isSearch) activeTextColor else inactiveTextColor)

        binding.pillFavorites.setBackgroundResource(if (isFavorites) R.drawable.bg_nav_pill_active else 0)
        binding.ivTabFavorites.setImageResource(if (isFavorites) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        binding.ivTabFavorites.imageTintList = android.content.res.ColorStateList.valueOf(if (isFavorites) activeIconColor else inactiveIconColor)
        binding.tvTabFavorites.setTextColor(if (isFavorites) activeTextColor else inactiveTextColor)

        binding.pillSettings.setBackgroundResource(if (isSettings) R.drawable.bg_nav_pill_active else 0)
        binding.ivTabSettings.setImageResource(if (isSettings) R.drawable.ic_settings else R.drawable.ic_settings_outline)
        binding.ivTabSettings.imageTintList = android.content.res.ColorStateList.valueOf(if (isSettings) activeIconColor else inactiveIconColor)
        binding.tvTabSettings.setTextColor(if (isSettings) activeTextColor else inactiveTextColor)

        val shouldShowScrollTop = when (tab) {
            "home" -> ((binding.videosRecyclerView.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: 0) > 1
            "search" -> ((binding.searchRecyclerView.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: 0) > 1
            "favorites" -> ((binding.favoritesRecyclerView.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: 0) > 1
            "settings" -> false
            else -> false
        }
        updateScrollToTopButtonVisibility(shouldShowScrollTop)

        // Recalculate component paddings as header height values vary on layout transitions
        updateContentPaddings()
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

        binding.sepLangItemJapanese.setBackgroundResource(if (lang == "ja") R.drawable.bg_language_item_selected else R.drawable.bg_language_item_unselected)
        binding.sepLangCheckJapanese.visibility = if (lang == "ja") View.VISIBLE else View.GONE

        binding.sepLangItemKorean.setBackgroundResource(if (lang == "ko") R.drawable.bg_language_item_selected else R.drawable.bg_language_item_unselected)
        binding.sepLangCheckKorean.visibility = if (lang == "ko") View.VISIBLE else View.GONE

        binding.sepLangItemChineseSimplified.setBackgroundResource(if (lang == "zh-CN") R.drawable.bg_language_item_selected else R.drawable.bg_language_item_unselected)
        binding.sepLangCheckChineseSimplified.visibility = if (lang == "zh-CN") View.VISIBLE else View.GONE

        binding.sepLangItemChineseTraditional.setBackgroundResource(if (lang == "zh-TW") R.drawable.bg_language_item_selected else R.drawable.bg_language_item_unselected)
        binding.sepLangCheckChineseTraditional.visibility = if (lang == "zh-TW") View.VISIBLE else View.GONE

        // Update readable string on settings row
        val resolvedCode = getResolvedLangCode()
        binding.settingsCurrentLanguageText.text = when (lang) {
            "system" -> getLocalizedText("settings_language_system", resolvedCode)
            "en" -> "English"
            "ru" -> "Русский"
            "uk" -> "Українська"
            "ja" -> "日本語"
            "ko" -> "한국어"
            "zh-CN" -> "简体中文"
            "zh-TW" -> "繁體中文"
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
                R.id.sepLangItemJapanese -> "ja"
                R.id.sepLangItemKorean -> "ko"
                R.id.sepLangItemChineseSimplified -> "zh-CN"
                R.id.sepLangItemChineseTraditional -> "zh-TW"
                else -> "system"
            }
            val oldLang = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).getString("lang_code", "system") ?: "system"
            if (selectedLang != oldLang) {
                getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).edit()
                    .putString("lang_code", selectedLang)
                    .apply()
                applyLocalization(selectedLang)
                updateLanguageSelectorUI(selectedLang)
            }
        }

        binding.sepLangItemSystem.setOnClickListener(clickListener)
        binding.sepLangItemEnglish.setOnClickListener(clickListener)
        binding.sepLangItemRussian.setOnClickListener(clickListener)
        binding.sepLangItemUkrainian.setOnClickListener(clickListener)
        binding.sepLangItemJapanese.setOnClickListener(clickListener)
        binding.sepLangItemKorean.setOnClickListener(clickListener)
        binding.sepLangItemChineseSimplified.setOnClickListener(clickListener)
        binding.sepLangItemChineseTraditional.setOnClickListener(clickListener)
    }

    private fun setupAboutLinksClickListeners() {
        val links = mapOf(
            binding.btnAboutDevTelegram to "https://t.me/OFFpolice",
            binding.btnAboutDevChannel to "https://t.me/BroadcastOFF",
            binding.btnAboutDevX to "https://x.com/OFFpolice2077",
            binding.btnAboutDevInstagram to "https://www.instagram.com/offpolice2077",
            binding.btnAboutAdBot to "https://t.me/soso?start=a_1741564693",
            binding.btnAboutAdChat1 to "https://t.me/ChineseSearchChat",
            binding.btnAboutAdChat2 to "https://t.me/ChineSearch",
            binding.btnAboutApi to "https://www.eporner.com/api/v2/"
        )

        for ((button, url) in links) {
            button.setOnClickListener {
                try {
                    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                    startActivity(intent)
                } catch (e: Exception) {
                    android.widget.Toast.makeText(this, "Could not open link", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // --- SCROLL TO TOP ENGINE ---

    private fun scrollToTop() {
        showHeader()
        showBottomNav()
        val activeTab = getSavedTab()
        when (activeTab) {
            "home" -> {
                binding.videosRecyclerView.smoothScrollToPosition(0)
            }
            "search" -> {
                binding.searchRecyclerView.smoothScrollToPosition(0)
            }
            "favorites" -> {
                binding.favoritesRecyclerView.smoothScrollToPosition(0)
            }
            "settings" -> {
                binding.settingsContainer.fullScroll(View.FOCUS_UP)
            }
        }
    }

    private fun updateScrollToTopButtonVisibility(shouldBeVisible: Boolean) {
        val targetVisible = if (currentTabName == "settings") false else shouldBeVisible
        if (targetVisible != isScrollToTopVisible) {
            isScrollToTopVisible = targetVisible
            if (targetVisible) {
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

    private val searchHistoryCache = mutableListOf<String>()
    @Volatile
    private var isSearchHistoryInitialized = false

    private fun initSearchHistoryCache() {
        if (isSearchHistoryInitialized) return
        val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
        val json = prefs.getString("search_history", null)
        if (!json.isNullOrEmpty()) {
            try {
                val listType = Types.newParameterizedType(List::class.java, java.lang.String::class.java)
                val adapter = moshiLocal.adapter<List<String>>(listType)
                val list = adapter.fromJson(json) ?: emptyList()
                synchronized(searchHistoryCache) {
                    searchHistoryCache.clear()
                    searchHistoryCache.addAll(list)
                }
            } catch (_: Exception) {}
        }
        isSearchHistoryInitialized = true
    }

    private fun getSearchHistory(): List<String> {
        if (!isSearchHistoryInitialized) {
            initSearchHistoryCache()
        }
        return synchronized(searchHistoryCache) { ArrayList(searchHistoryCache) }
    }

    private fun saveSearchHistoryAsync() {
        val listCopy = synchronized(searchHistoryCache) { ArrayList(searchHistoryCache) }
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
                val listType = Types.newParameterizedType(List::class.java, java.lang.String::class.java)
                val adapter = moshiLocal.adapter<List<String>>(listType)
                val json = adapter.toJson(listCopy)
                prefs.edit().putString("search_history", json).apply()
            } catch (_: Exception) {}
        }
    }

    private fun saveSearchQuery(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        if (!isSearchHistoryInitialized) initSearchHistoryCache()
        synchronized(searchHistoryCache) {
            searchHistoryCache.remove(trimmed)
            searchHistoryCache.add(0, trimmed)
            if (searchHistoryCache.size > 15) {
                searchHistoryCache.removeAt(searchHistoryCache.size - 1)
            }
        }
        saveSearchHistoryAsync()
    }

    private fun removeSearchQuery(query: String) {
        if (!isSearchHistoryInitialized) initSearchHistoryCache()
        val removed = synchronized(searchHistoryCache) {
            searchHistoryCache.remove(query)
        }
        if (removed) {
            saveSearchHistoryAsync()
            updateSearchHistoryUI()
        }
    }

    private fun clearSearchHistory() {
        synchronized(searchHistoryCache) {
            searchHistoryCache.clear()
        }
        isSearchHistoryInitialized = true
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val prefs = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
            prefs.edit().remove("search_history").apply()
        }
        updateSearchHistoryUI()
    }

    private fun showSearchHistory() {
        if (getSavedTab() != "search") return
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
                text = getLocalizedText("search_history_empty", resolvedCode)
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
        modalWebView?.let { wv ->
            binding.modalWebViewContainer.removeView(wv)
            wv.destroy()
        }
        modalWebView = null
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
                    if (videoAdapter.itemCount == 0) {
                        loadVideos(isNewSearch = true)
                    }
                    if (BuildConfig.GITHUB_REPO.isNotBlank()) {
                        checkForUpdates(isManual = false)
                    }
                }
                .start()
        }, 2200)
    }

    private fun sanitizeFilename(name: String): String {
        val invalidChars = "[\\\\/:*?\"<>|\\x00-\\x1F\\x7F]"
        var sanitized = name.replace(Regex(invalidChars), "_")
        sanitized = sanitized.replace(Regex("\\s+"), " ").replace(Regex("_+"), "_")
        sanitized = sanitized.trim('.', ' ', '_')
        if (sanitized.length > 120) {
            sanitized = sanitized.substring(0, 120).trim('.', ' ', '_')
        }
        return sanitized
    }

    private fun downloadFile(url: String, subfolder: String, fileName: String) {
        try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(fileName)
                setDescription("Downloading $fileName")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Eporner/$subfolder/$fileName")
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
            }
            val downloadManager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            downloadManager.enqueue(request)
            Toast.makeText(this, String.format(getLocalizedText("download_started_path", getResolvedLangCode()), subfolder), Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Log.e("MainActivity", "Download failed", e)
            Toast.makeText(this, String.format(getLocalizedText("download_error", getResolvedLangCode()), e.localizedMessage ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    // --- IN-APP GITHUB UPDATE ENGINE ---

    private fun setupUpdateChecker() {
        updateVersionStatusUI()
        binding.updateSettingRow.setOnClickListener {
            val cachedUpdate = availableUpdate
            if (cachedUpdate != null) {
                showUpdateDialog(cachedUpdate)
            } else {
                checkForUpdates(isManual = true)
            }
        }
    }

    private fun updateVersionStatusUI() {
        val resolvedCode = getResolvedLangCode()
        val update = availableUpdate
        if (update != null) {
            binding.updateAvailableDot.visibility = View.VISIBLE
            binding.settingsCurrentVersionText.text = String.format(
                getLocalizedText("update_available_badge", resolvedCode),
                update.displayVersion
            )
            binding.settingsCurrentVersionText.setTextColor(getColor(R.color.brand_red))
        } else {
            binding.updateAvailableDot.visibility = View.GONE
            binding.settingsCurrentVersionText.text = AppUpdateManager.formatDisplayVersion(BuildConfig.VERSION_NAME)
            binding.settingsCurrentVersionText.setTextColor(getColor(R.color.text_grey))
        }
    }

    private fun checkForUpdates(isManual: Boolean) {
        if (isCheckingUpdates) return
        val resolvedCode = getResolvedLangCode()
        val repo = BuildConfig.GITHUB_REPO
        if (repo.isBlank()) {
            if (isManual) {
                Toast.makeText(this, getLocalizedText("update_repo_not_configured", resolvedCode), Toast.LENGTH_LONG).show()
            }
            return
        }

        isCheckingUpdates = true
        if (isManual) {
            binding.settingsUpdateProgress.visibility = View.VISIBLE
            binding.settingsUpdateChevron.visibility = View.GONE
        }

        lifecycleScope.launch {
            try {
                when (val result = AppUpdateManager.checkForUpdate(repo, BuildConfig.VERSION_NAME)) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        availableUpdate = result
                        updateVersionStatusUI()
                        val dismissedTag = getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE)
                            .getString("dismissed_update_tag", null)
                        if (isManual || dismissedTag != result.displayVersion) {
                            showUpdateDialog(result)
                        }
                    }
                    is UpdateCheckResult.UpToDate -> {
                        availableUpdate = null
                        updateVersionStatusUI()
                        if (isManual) {
                            Toast.makeText(
                                this@MainActivity,
                                String.format(getLocalizedText("update_up_to_date", resolvedCode), result.currentVersion),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    is UpdateCheckResult.NoRepoConfigured -> {
                        if (isManual) {
                            Toast.makeText(this@MainActivity, getLocalizedText("update_repo_not_configured", resolvedCode), Toast.LENGTH_LONG).show()
                        }
                    }
                    is UpdateCheckResult.Error -> {
                        Log.w("MainActivity", "Update check failed: ${result.message}")
                        if (isManual) {
                            Toast.makeText(this@MainActivity, getLocalizedText("update_check_failed", resolvedCode), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } finally {
                isCheckingUpdates = false
                binding.settingsUpdateProgress.visibility = View.GONE
                binding.settingsUpdateChevron.visibility = View.VISIBLE
            }
        }
    }

    private fun showUpdateDialog(update: UpdateCheckResult.UpdateAvailable) {
        if (isFinishing || isDestroyed) return
        val resolvedCode = getResolvedLangCode()
        val dialogBinding = DialogAppUpdateBinding.inflate(layoutInflater)
        val dialog = Dialog(this)
        dialog.setContentView(dialogBinding.root)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        val maxWidth = (resources.displayMetrics.widthPixels * 0.90f).toInt().coerceAtMost(dpToPx(480))
        dialog.window?.setLayout(maxWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.setCancelable(true)

        val currentDisplay = AppUpdateManager.formatDisplayVersion(BuildConfig.VERSION_NAME)
        dialogBinding.updateDialogTitle.text = getLocalizedText("update_available_title", resolvedCode)
        dialogBinding.updateDialogVersions.text = "$currentDisplay → ${update.displayVersion}"

        val apkAsset = update.apkAsset
        val sizeStr = if (apkAsset != null) AppUpdateManager.formatBytes(apkAsset.size) else ""
        dialogBinding.updateDialogSize.text = sizeStr
        dialogBinding.updateDialogSize.visibility = if (sizeStr.isNotBlank()) View.VISIBLE else View.GONE

        val notesText = update.release.body?.trim().takeIf { !it.isNullOrEmpty() }
            ?: getLocalizedText("update_release_notes_empty", resolvedCode)
        dialogBinding.updateDialogNotes.text = notesText

        dialogBinding.btnUpdateLater.text = getLocalizedText("update_action_later", resolvedCode)
        dialogBinding.btnUpdateAction.text = getLocalizedText("update_action_download", resolvedCode)

        var downloadedFile: File? = null

        dialogBinding.btnUpdateLater.setOnClickListener {
            updateDownloadJob?.cancel()
            updateDownloadJob = null
            getSharedPreferences("eporner_prefs", Context.MODE_PRIVATE).edit()
                .putString("dismissed_update_tag", update.displayVersion)
                .apply()
            dialog.dismiss()
        }

        dialog.setOnCancelListener {
            updateDownloadJob?.cancel()
            updateDownloadJob = null
        }

        dialogBinding.btnUpdateAction.setOnClickListener {
            val readyFile = downloadedFile
            if (readyFile != null && readyFile.exists()) {
                installOrRequestPermission(readyFile)
                return@setOnClickListener
            }

            if (apkAsset == null) {
                val htmlUrl = update.release.htmlUrl
                if (!htmlUrl.isNullOrBlank()) {
                    try {
                        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(htmlUrl)))
                    } catch (_: Exception) {
                        Toast.makeText(this, getLocalizedText("update_no_apk_asset", resolvedCode), Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this, getLocalizedText("update_no_apk_asset", resolvedCode), Toast.LENGTH_SHORT).show()
                }
                return@setOnClickListener
            }

            dialogBinding.updateProgressContainer.visibility = View.VISIBLE
            dialogBinding.updateProgressStatus.text = getLocalizedText("update_downloading", resolvedCode)
            dialogBinding.updateProgressPercent.text = "0%"
            dialogBinding.updateProgressBar.isIndeterminate = false
            dialogBinding.updateProgressBar.progress = 0
            dialogBinding.btnUpdateAction.isEnabled = false
            dialogBinding.btnUpdateAction.alpha = 0.6f
            dialogBinding.btnUpdateLater.text = getLocalizedText("update_action_cancel", resolvedCode)
            dialog.setCancelable(false)

            updateDownloadJob?.cancel()
            updateDownloadJob = lifecycleScope.launch {
                val downloadResult = AppUpdateManager.downloadApk(
                    context = applicationContext,
                    asset = apkAsset
                ) { downloadedBytes, totalBytes, percent ->
                    runOnUiThread {
                        if (!dialog.isShowing) return@runOnUiThread
                        if (percent >= 0) {
                            dialogBinding.updateProgressBar.isIndeterminate = false
                            dialogBinding.updateProgressBar.progress = percent
                            dialogBinding.updateProgressPercent.text = "$percent%"
                        } else {
                            dialogBinding.updateProgressBar.isIndeterminate = true
                            dialogBinding.updateProgressPercent.text = AppUpdateManager.formatBytes(downloadedBytes)
                        }
                        if (totalBytes > 0L) {
                            dialogBinding.updateProgressStatus.text =
                                "${AppUpdateManager.formatBytes(downloadedBytes)} / ${AppUpdateManager.formatBytes(totalBytes)}"
                        }
                    }
                }

                if (!dialog.isShowing) return@launch
                dialog.setCancelable(true)
                dialogBinding.btnUpdateAction.isEnabled = true
                dialogBinding.btnUpdateAction.alpha = 1.0f
                dialogBinding.btnUpdateLater.text = getLocalizedText("update_action_later", resolvedCode)

                downloadResult.onSuccess { file ->
                    downloadedFile = file
                    dialogBinding.updateProgressBar.isIndeterminate = false
                    dialogBinding.updateProgressBar.progress = 100
                    dialogBinding.updateProgressPercent.text = "100%"
                    dialogBinding.btnUpdateAction.text = getLocalizedText("update_action_install", resolvedCode)
                    installOrRequestPermission(file)
                }.onFailure { err ->
                    if (err !is kotlinx.coroutines.CancellationException) {
                        dialogBinding.updateProgressContainer.visibility = View.GONE
                        Toast.makeText(
                            this@MainActivity,
                            getLocalizedText("update_download_failed", resolvedCode),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }

        dialog.show()
    }

    private fun installOrRequestPermission(apkFile: File) {
        pendingInstallApkFile = apkFile
        val resolvedCode = getResolvedLangCode()
        if (!AppUpdateManager.canInstallPackages(this)) {
            Toast.makeText(this, getLocalizedText("update_permission_required", resolvedCode), Toast.LENGTH_LONG).show()
            try {
                installPermissionLauncher.launch(AppUpdateManager.buildUnknownSourcesSettingsIntent(this))
            } catch (e: Exception) {
                Log.e("MainActivity", "Could not open unknown sources settings", e)
            }
            return
        }
        launchApkInstaller(apkFile)
    }

    private fun launchApkInstaller(apkFile: File) {
        try {
            val intent = AppUpdateManager.buildInstallApkIntent(this, apkFile)
            startActivity(intent)
        } catch (e: Exception) {
            Log.e("MainActivity", "Failed to start APK installer", e)
            Toast.makeText(this, getLocalizedText("update_download_failed", getResolvedLangCode()), Toast.LENGTH_SHORT).show()
        }
    }
}
