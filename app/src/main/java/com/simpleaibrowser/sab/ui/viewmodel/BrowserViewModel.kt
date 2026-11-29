package com.simpleaibrowser.sab.ui.viewmodel

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.MainActivity
import com.example.R
import com.simpleaibrowser.sab.speech.SabReadAloud
import com.simpleaibrowser.sab.core.browser.AddressBarPosition
import com.simpleaibrowser.sab.core.browser.BootGuard
import com.simpleaibrowser.sab.core.browser.BrowserEngine
import com.simpleaibrowser.sab.core.browser.CrashGuard
import com.simpleaibrowser.sab.core.browser.BrowserTabSession
import com.simpleaibrowser.sab.core.browser.ContextMenuTarget
import com.simpleaibrowser.sab.core.browser.CookieIsolationMode
import com.simpleaibrowser.sab.core.browser.DetectedPageMedia
import com.simpleaibrowser.sab.core.browser.DnsOverHttpsMode
import com.simpleaibrowser.sab.core.browser.IncognitoShield
import com.example.DashboardActivity
import com.simpleaibrowser.sab.core.browser.BrowserMode
import com.simpleaibrowser.sab.core.browser.SecureRouting
import com.simpleaibrowser.sab.core.network.PublicProxyRelay
import com.simpleaibrowser.sab.core.browser.DownloadManagerSettings
import com.simpleaibrowser.sab.core.browser.DownloadRequest
import com.simpleaibrowser.sab.core.browser.DownloadSourceType
import com.simpleaibrowser.sab.core.browser.EngineInfo
import com.simpleaibrowser.sab.core.browser.FindInPageResult
import com.simpleaibrowser.sab.core.browser.IslandColor
import com.simpleaibrowser.sab.core.browser.PrivacyConfig
import com.simpleaibrowser.sab.core.browser.SAB_START_URL
import com.simpleaibrowser.sab.core.browser.SabViewerRequest
import com.simpleaibrowser.sab.core.browser.SearchEngine
import com.simpleaibrowser.sab.core.browser.SessionCallbacks
import com.simpleaibrowser.sab.core.browser.SitePermissionStore
import com.simpleaibrowser.sab.core.browser.StorageLocationMode
import com.simpleaibrowser.sab.core.browser.TabIsland
import com.simpleaibrowser.sab.core.browser.TabUiState
import com.simpleaibrowser.sab.core.browser.ThemePreset
import com.simpleaibrowser.sab.core.browser.TrackingProtectionLevel
import com.simpleaibrowser.sab.ui.components.SabQrCode
import com.simpleaibrowser.sab.core.browser.UrlResolver
import com.simpleaibrowser.sab.core.browser.WebPromptRequest
import com.simpleaibrowser.sab.data.BookmarkEntity
import com.simpleaibrowser.sab.data.BrowserPreferences
import com.simpleaibrowser.sab.data.BrowserRepository
import com.simpleaibrowser.sab.data.BrowserSettings
import com.simpleaibrowser.sab.data.DownloadEntity
import com.simpleaibrowser.sab.data.HistoryEntity
import com.simpleaibrowser.sab.data.SabDatabase
import com.simpleaibrowser.sab.data.SpeedDialEntity
import com.simpleaibrowser.sab.engine.BrowserEngineFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.ArrayDeque
import java.util.Collections
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

sealed interface BrowserOverlay {
    data object None : BrowserOverlay
    data object TabGallery : BrowserOverlay
    data object OperaMenu : BrowserOverlay
    data object ShieldSheet : BrowserOverlay
    data class Library(val initialTab: LibraryTab = LibraryTab.BOOKMARKS) : BrowserOverlay
    data class DownloadManager(val initialTab: DownloadManagerTab = DownloadManagerTab.ALL) : BrowserOverlay
    data object Settings : BrowserOverlay
    data object AddSpeedDial : BrowserOverlay
    data class Extensions(val initialTab: ExtensionsTab = ExtensionsTab.AMO) : BrowserOverlay
}

enum class LibraryTab {
    BOOKMARKS,
    HISTORY,
    DOWNLOADS
}

enum class DownloadManagerTab {
    ALL,
    TORRENTS,
    MEDIA,
    FILES
}

data class ClosedTabRecord(
    val title: String,
    val url: String,
    val closedAt: Long = System.currentTimeMillis()
)

data class OmniboxSuggestion(
    val title: String,
    val url: String,
    val source: String // "Bookmark" | "History" | "Speed Dial"
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class BrowserViewModel(application: Application) : AndroidViewModel(application) {

    val engine: BrowserEngine = BrowserEngineFactory.getOrCreate(application.applicationContext)
    val engineInfo: EngineInfo get() = engine.engineInfo

    private val repository = BrowserRepository(
        database = SabDatabase.getInstance(application.applicationContext),
        preferences = BrowserPreferences(application.applicationContext)
    )

    val settings: StateFlow<BrowserSettings> = repository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = BrowserSettings()
    )

    val speedDials: StateFlow<List<SpeedDialEntity>> = repository.speedDials.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val bookmarks: StateFlow<List<BookmarkEntity>> = repository.bookmarks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val history: StateFlow<List<HistoryEntity>> = repository.history.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val downloads: StateFlow<List<DownloadEntity>> = repository.downloads.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    /** Remembered per-site permission decisions (Settings → Site Permissions manager). */
    val rememberedSitePermissions: StateFlow<List<SitePermissionStore.SitePermission>> =
        repository.sitePermissions.map { rows ->
            rows.map { SitePermissionStore.SitePermission(it.origin, it.permission, it.allow, it.updatedAt) }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    fun revokeSitePermission(origin: String, permission: String) {
        SitePermissionStore.revoke(origin, permission)
    }

    fun resetAllSitePermissions() {
        SitePermissionStore.clearAll()
    }

    private val _sessions = MutableStateFlow<List<BrowserTabSession>>(emptyList())
    private val _activeTabId = MutableStateFlow<String>("")
    val activeTabId: StateFlow<String> = _activeTabId.asStateFlow()

    private val _tabIslandAssignment = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _islands = MutableStateFlow<List<TabIsland>>(emptyList())
    val islands: StateFlow<List<TabIsland>> = _islands.asStateFlow()

    private val _recentlyClosed = MutableStateFlow<List<ClosedTabRecord>>(emptyList())
    val recentlyClosed: StateFlow<List<ClosedTabRecord>> = _recentlyClosed.asStateFlow()

    private val _overlay = MutableStateFlow<BrowserOverlay>(BrowserOverlay.None)
    val overlay: StateFlow<BrowserOverlay> = _overlay.asStateFlow()

    private val _showSplash = MutableStateFlow(true)
    val showSplash: StateFlow<Boolean> = _showSplash.asStateFlow()

    private val _isOmniboxEditing = MutableStateFlow(false)
    val isOmniboxEditing: StateFlow<Boolean> = _isOmniboxEditing.asStateFlow()

    private val _omniboxQuery = MutableStateFlow("")
    val omniboxQuery: StateFlow<String> = _omniboxQuery.asStateFlow()

    private val _isFindInPageVisible = MutableStateFlow(false)
    val isFindInPageVisible: StateFlow<Boolean> = _isFindInPageVisible.asStateFlow()

    private val _findQuery = MutableStateFlow("")
    val findQuery: StateFlow<String> = _findQuery.asStateFlow()

    private val _findResult = MutableStateFlow(FindInPageResult())
    val findResult: StateFlow<FindInPageResult> = _findResult.asStateFlow()

    private val _isFullScreen = MutableStateFlow(false)
    val isFullScreen: StateFlow<Boolean> = _isFullScreen.asStateFlow()

    private val _contextMenuTarget = MutableStateFlow<ContextMenuTarget?>(null)
    val contextMenuTarget: StateFlow<ContextMenuTarget?> = _contextMenuTarget.asStateFlow()

    private val promptQueue = ArrayDeque<WebPromptRequest>()
    private val _activePrompt = MutableStateFlow<WebPromptRequest?>(null)
    val activePrompt: StateFlow<WebPromptRequest?> = _activePrompt.asStateFlow()

    private val _pendingShareRequest = MutableStateFlow<Pair<String, String>?>(null)
    val pendingShareRequest: StateFlow<Pair<String, String>?> = _pendingShareRequest.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _activeViewer = MutableStateFlow<SabViewerRequest?>(null)
    val activeViewer: StateFlow<SabViewerRequest?> = _activeViewer.asStateFlow()

    val extensions = ExtensionStoreCoordinator(
        scope = viewModelScope,
        repository = repository,
        controller = engine.extensionsController,
        onToast = { showToast(it) }
    )

    val downloadManager = DownloadManagerCoordinator(
        context = application.applicationContext,
        scope = viewModelScope,
        repository = repository,
        onToast = { showToast(it) }
    )

    private val pendingTrackerDelta = AtomicLong(0L)
    private val trackerFlushSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val hydrationJob: Job

    @Volatile
    private var isSessionHydrated = false

    val tabs: StateFlow<List<TabUiState>> = combine(_sessions, _tabIslandAssignment) { list, islandMap ->
        list to islandMap
    }.flatMapLatest { (sessions, islandMap) ->
        if (sessions.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(sessions.map { it.state }) { states ->
                states.map { st -> st.copy(islandId = islandMap[st.id]) }
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val activeSession: StateFlow<BrowserTabSession?> = combine(_sessions, _activeTabId) { list, id ->
        list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null
    )

    val activeTab: StateFlow<TabUiState> = combine(tabs, _activeTabId) { tabList, id ->
        tabList.firstOrNull { it.id == id } ?: tabList.firstOrNull() ?: TabUiState(id = "init")
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TabUiState(id = "init")
    )

    val isActivePageBookmarked: StateFlow<Boolean> = combine(activeTab, bookmarks) { tab, list ->
        !tab.isStartPage && list.any { it.url.equals(tab.url, ignoreCase = true) }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = false
    )

    val omniboxSuggestions: StateFlow<List<OmniboxSuggestion>> = combine(
        _omniboxQuery,
        bookmarks,
        history,
        speedDials
    ) { query, bmList, histList, sdList ->
        val q = query.trim().lowercase()
        if (q.isEmpty()) return@combine emptyList()
        val results = LinkedHashMap<String, OmniboxSuggestion>()
        bmList.filter { it.title.lowercase().contains(q) || it.url.lowercase().contains(q) }
            .take(4)
            .forEach { results.putIfAbsent(it.url, OmniboxSuggestion(it.title, it.url, "Bookmark")) }
        sdList.filter { it.title.lowercase().contains(q) || it.url.lowercase().contains(q) }
            .take(3)
            .forEach { results.putIfAbsent(it.url, OmniboxSuggestion(it.title, it.url, "Speed Dial")) }
        histList.filter { it.title.lowercase().contains(q) || it.url.lowercase().contains(q) }
            .take(5)
            .forEach { results.putIfAbsent(it.url, OmniboxSuggestion(it.title, it.url, "History")) }
        results.values.take(6)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    // --- Incognito Auto-Shield + Secure Routing + Public Proxy Relay ---
    // CRITICAL: these state properties MUST be declared before init{}. viewModelScope runs
    // on Dispatchers.Main.immediate — on the Android main thread the init{} collectors
    // execute synchronously during construction (inside the unconfined event loop), and a
    // property declared after init{} still has a null backing field there. v1.6.0–v1.6.2
    // crashed on every device launch exactly this way (NPE writing _incognitoShield at
    // construction time); BrowserViewModelConstructionTest reproduces it.

    @Volatile
    private var lastBrowserSettings: BrowserSettings? = null

    private val _incognitoShield = MutableStateFlow<IncognitoShield.ShieldPhase>(IncognitoShield.ShieldPhase.Idle)
    val incognitoShieldState: StateFlow<IncognitoShield.ShieldPhase> = _incognitoShield.asStateFlow()

    @Volatile
    private var lastShieldedPrivateMode: Boolean? = null

    @Volatile
    private var cachedShieldWinner: IncognitoShield.BenchmarkWinner? = null

    private var shieldJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.Main) {
            repository.seedDefaultSpeedDialsIfEmpty()
        }
        viewModelScope.launch(Dispatchers.Main) {
            runCatching {
                settings.collect { pref ->
                    lastBrowserSettings = pref
                    engine.applyPrivacyConfig(pref.toPrivacyConfig())
                    engine.setPreferredDarkScheme(pref.themePreset.isDark)
                    // A settings change must never silently downgrade an active Incognito
                    // Auto-Shield, and disabling the shield must restore the normal posture.
                    reapplyShieldIfNeeded(pref)
                }
            }.onFailure { Log.e("SabViewModel", "Settings collector failed", it) }
        }
        // Site permission memory: restore persisted decisions and keep the Room table in sync
        // whenever the engine layer records a new "don't ask again" choice.
        viewModelScope.launch(Dispatchers.Main) {
            SitePermissionStore.setPersistenceHooks(
                saver = { item ->
                    viewModelScope.launch {
                        runCatching { repository.upsertSitePermission(item.origin, item.permission, item.allow) }
                    }
                },
                revoker = { origin, permission ->
                    viewModelScope.launch {
                        runCatching {
                            when {
                                origin == "*" -> repository.clearAllSitePermissions()
                                permission == "*" -> repository.deleteAllSitePermissionsForOrigin(origin)
                                else -> repository.deleteSitePermission(origin, permission)
                            }
                        }
                    }
                }
            )
            runCatching {
                SitePermissionStore.replaceAll(
                    repository.getAllSitePermissions().map {
                        SitePermissionStore.SitePermission(it.origin, it.permission, it.allow, it.updatedAt)
                    }
                )
            }
        }
        viewModelScope.launch(Dispatchers.Main) {
            runCatching {
                activeSession.collect { session ->
                    engine.setActiveSession(session)
                    handleIncognitoShield(session?.isPrivate == true)
                }
            }.onFailure { Log.e("SabViewModel", "Session collector failed", it) }
        }
        viewModelScope.launch(Dispatchers.Main) {
            trackerFlushSignal
                .debounce(1_500L)
                .collect {
                    flushPendingTrackers()
                }
        }
        hydrationJob = viewModelScope.launch(Dispatchers.Main) {
            hydratePreviousSessionOrCreateFresh()
        }
        viewModelScope.launch(Dispatchers.Main) {
            hydrationJob.join()
            delay(3_000L)
            val currentSettings = runCatching { repository.settings.first() }.getOrNull()
            if (currentSettings != null && currentSettings.autoUpdateExtensions) {
                val elapsed = System.currentTimeMillis() - currentSettings.lastExtensionUpdateCheckAt
                if (elapsed >= 12 * 3_600_000L) {
                    extensions.checkAndApplyUpdates(silent = true, applyAutomatically = true)
                }
            }
        }
        viewModelScope.launch {
            combine(tabs, _activeTabId, _islands) { tabList, currentId, islandList ->
                Triple(tabList, currentId, islandList)
            }
                .debounce(650L)
                .collect { (tabList, currentId, islandList) ->
                    if (!isSessionHydrated) return@collect
                    if (!settings.value.restoreTabsOnStart) return@collect
                    val regularTabs = tabList.filterNot { it.isPrivate }
                    repository.saveSessionSnapshot(
                        regularTabs = regularTabs,
                        activeTabId = currentId,
                        islands = islandList
                    )
                }
        }
    }

    private suspend fun hydratePreviousSessionOrCreateFresh() {
        val initialSettings = runCatching { repository.settings.first() }.getOrDefault(BrowserSettings())
        if (initialSettings.restoreTabsOnStart) {
            val (savedTabs, savedIslands) = runCatching { repository.loadSessionSnapshot() }
                .getOrDefault(emptyList<com.simpleaibrowser.sab.data.SavedTabEntity>() to emptyList())
            if (savedTabs.isNotEmpty()) {
                val restoredIslands = savedIslands.map { entity ->
                    TabIsland(
                        id = entity.islandId,
                        name = entity.name,
                        color = IslandColor.fromId(entity.colorId),
                        isCollapsed = entity.isCollapsed
                    )
                }
                _islands.value = restoredIslands
                var selectedId: String? = null
                savedTabs.forEach { saved ->
                    val createdId = createNewTab(
                        isPrivate = false,
                        initialUrl = saved.url.takeIf { it != SAB_START_URL && it.isNotBlank() },
                        islandId = saved.islandId,
                        select = false,
                        preferredTabId = saved.tabId
                    )
                    if (saved.isActive) {
                        selectedId = createdId
                    }
                }
                _activeTabId.value = selectedId ?: _sessions.value.firstOrNull()?.id.orEmpty()
                isSessionHydrated = true
                return
            }
        }
        if (_sessions.value.isEmpty()) {
            createNewTab(isPrivate = false, initialUrl = null, select = true)
        }
        isSessionHydrated = true
    }

    fun dismissSplash() {
        _showSplash.value = false
    }

    fun replaySplash() {
        _overlay.value = BrowserOverlay.None
        _showSplash.value = true
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showToast(message: String) {
        _toastMessage.value = message
    }

    fun openOverlay(destination: BrowserOverlay) {
        _isOmniboxEditing.value = false
        if (destination is BrowserOverlay.Extensions) {
            extensions.loadInitialCatalogIfNeeded()
        }
        _overlay.value = destination
    }

    fun closeOverlay() {
        _overlay.value = BrowserOverlay.None
    }

    fun dismissContextMenu() {
        _contextMenuTarget.value = null
    }

    fun consumeShareRequest() {
        _pendingShareRequest.value = null
    }

    private fun enqueuePrompt(prompt: WebPromptRequest) {
        synchronized(promptQueue) {
            if (_activePrompt.value == null) {
                _activePrompt.value = prompt
            } else {
                promptQueue.addLast(prompt)
            }
        }
    }

    fun dismissPrompt(expectedPromptId: String? = null) {
        synchronized(promptQueue) {
            val current = _activePrompt.value
            if (expectedPromptId == null || current?.id == expectedPromptId) {
                _activePrompt.value = if (promptQueue.isNotEmpty()) promptQueue.removeFirst() else null
            }
        }
    }

    private fun cancelPromptsForTab(tabId: String) {
        synchronized(promptQueue) {
            val iter = promptQueue.iterator()
            while (iter.hasNext()) {
                val p = iter.next()
                if (p.tabId == tabId) {
                    p.cancelSilently()
                    iter.remove()
                }
            }
            val current = _activePrompt.value
            if (current != null && current.tabId == tabId) {
                current.cancelSilently()
                _activePrompt.value = if (promptQueue.isNotEmpty()) promptQueue.removeFirst() else null
            }
        }
    }

    private suspend fun flushPendingTrackers() {
        val delta = pendingTrackerDelta.getAndSet(0L)
        if (delta > 0L) {
            repository.incrementBlockedTrackers(delta)
        }
    }

    fun handleIncomingExternalUri(uri: String?) {
        if (uri.isNullOrBlank()) return
        val trimmed = uri.trim()
        if (trimmed.startsWith("magnet:", ignoreCase = true)) {
            downloadManager.handleBrowserDownloadRequest(
                DownloadRequest(
                    url = trimmed,
                    fileName = UrlResolver.guessFileName(trimmed, "application/x-bittorrent"),
                    mimeType = "application/x-bittorrent",
                    sourceType = DownloadSourceType.MAGNET
                )
            )
            openOverlay(BrowserOverlay.DownloadManager(DownloadManagerTab.TORRENTS))
            return
        }
        if (trimmed.startsWith("content://", ignoreCase = true) ||
            trimmed.startsWith("file://", ignoreCase = true)
        ) {
            runCatching { Uri.parse(trimmed) }.getOrNull()?.let { parsed ->
                downloadManager.startTorrentFromPickedUri(parsed)
                openOverlay(BrowserOverlay.DownloadManager(DownloadManagerTab.TORRENTS))
            }
            return
        }
        viewModelScope.launch {
            hydrationJob.join()
            val resolved = prepareNavigableUrl(trimmed)
            createNewTab(isPrivate = false, initialUrl = resolved, select = true)
        }
    }

    private fun prepareNavigableUrl(rawOrUrl: String): String {
        val current = settings.value
        val resolved = UrlResolver.resolve(rawOrUrl, current.searchEngine, current.httpsOnlyEnabled)
        return if (current.stripTrackingParams) {
            UrlResolver.stripTrackingParameters(resolved)
        } else {
            resolved
        }
    }

    fun openViewer(request: SabViewerRequest) {
        _activeViewer.value = request
    }

    fun closeViewer() {
        _activeViewer.value = null
    }

    fun openDetectedMediaInViewer(media: DetectedPageMedia) {
        val url = media.url.trim()
        if (UrlResolver.isPdfTarget(url, media.mimeType)) {
            openViewer(SabViewerRequest.Pdf(title = media.title.ifBlank { UrlResolver.guessFileName(url, media.mimeType) }, sourceUrl = url, shareUri = url))
            return
        }
        val (isMedia, isVideo) = UrlResolver.classifyPlayableMedia(url, media.mimeType)
        if (isMedia) {
            openViewer(
                SabViewerRequest.Media(
                    title = media.title.ifBlank { UrlResolver.extractHost(url) },
                    uri = url,
                    isVideo = isVideo,
                    mimeType = media.mimeType,
                    shareUri = url,
                    fallbackExternalUri = url
                )
            )
        } else {
            navigateToUrl(url)
        }
    }

    fun createNewTab(
        isPrivate: Boolean = false,
        initialUrl: String? = null,
        parentTabId: String? = null,
        islandId: String? = null,
        select: Boolean = true,
        preferredTabId: String? = null
    ): String {
        val tabId = preferredTabId ?: "tab-${UUID.randomUUID().toString().take(8)}"
        val callbacks = SessionCallbacks(
            onNewTabRequested = { url, originTabId, privateFlag ->
                viewModelScope.launch {
                    if (originTabId.isNotBlank()) {
                        createChildTabInIsland(url = url, parentTabId = originTabId, isPrivate = privateFlag)
                    } else {
                        createNewTab(isPrivate = privateFlag, initialUrl = url, select = true)
                    }
                }
            },
            onHistoryVisit = { url, title ->
                viewModelScope.launch {
                    repository.recordHistory(url, title)
                }
            },
            onTrackerBlocked = {
                pendingTrackerDelta.incrementAndGet()
                trackerFlushSignal.tryEmit(Unit)
            },
            onDownloadRequested = { request ->
                enqueueDownload(request)
            },
            onContextMenu = { target ->
                _contextMenuTarget.value = target
            },
            onFullScreenChanged = { fullScreen ->
                _isFullScreen.value = fullScreen
            },
            onPromptRequested = { prompt ->
                enqueuePrompt(prompt)
            },
            onFindResult = { result ->
                _findResult.value = result
            },
            onShareRequested = { title, payload ->
                _pendingShareRequest.value = title to payload
            },
            onSessionRecovered = { _, message ->
                showToast(message)
            }
        )
        val session = engine.createSession(
            tabId = tabId,
            isPrivate = isPrivate,
            callbacks = callbacks
        )
        val currentSettings = settings.value
        if (currentSettings.forceDarkDefault) {
            session.setForceDarkMode(true)
        }
        if (currentSettings.defaultTextZoom != 100) {
            session.setTextZoom(currentSettings.defaultTextZoom)
        }
        _sessions.update { it + session }

        val resolvedIsland = islandId ?: if (!isPrivate && parentTabId != null) {
            ensureIslandForParent(parentTabId)
        } else null
        if (resolvedIsland != null) {
            _tabIslandAssignment.update { it + (tabId to resolvedIsland) }
        }

        if (!initialUrl.isNullOrBlank() && initialUrl != SAB_START_URL) {
            session.loadUrl(initialUrl)
        }
        if (select) {
            _activeTabId.value = tabId
            _overlay.value = BrowserOverlay.None
        }
        return tabId
    }

    fun openLinkInNewTab(url: String, inIsland: Boolean = false, isPrivate: Boolean = false) {
        _contextMenuTarget.value = null
        val prepared = prepareNavigableUrl(url)
        val currentId = _activeTabId.value.takeIf { it.isNotBlank() }
        if (inIsland && !isPrivate && currentId != null) {
            createChildTabInIsland(url = prepared, parentTabId = currentId, isPrivate = false)
        } else {
            createNewTab(isPrivate = isPrivate, initialUrl = prepared, select = true)
        }
    }

    fun copyTextToClipboard(label: String, text: String) {
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        showToast("Copied $label")
    }

    fun copyCleanUrlToClipboard(rawUrl: String) {
        val cleaned = UrlResolver.stripTrackingParameters(rawUrl)
        copyTextToClipboard("clean link", cleaned)
    }

    fun downloadUrl(url: String) {
        _contextMenuTarget.value = null
        val isMagnet = url.trim().startsWith("magnet:", ignoreCase = true)
        enqueueDownload(
            DownloadRequest(
                url = url,
                fileName = UrlResolver.guessFileName(url, if (isMagnet) "application/x-bittorrent" else null),
                mimeType = if (isMagnet) "application/x-bittorrent" else null,
                contentLength = -1L,
                sourceType = if (isMagnet) DownloadSourceType.MAGNET else DownloadSourceType.HTTP,
                referrerUrl = activeTab.value.url.takeIf { it.startsWith("http") }
            )
        )
    }

    fun enqueueDownload(request: DownloadRequest) {
        downloadManager.handleBrowserDownloadRequest(request)
    }

    fun openDownloadedFile(context: Context, item: DownloadEntity) {
        downloadManager.openDownloadedFile(context, item) { viewerRequest ->
            openViewer(viewerRequest)
        }
    }

    fun openVaultFile(context: Context, entry: com.simpleaibrowser.sab.core.browser.SabFileEntry) {
        downloadManager.openVaultFile(context, entry) { viewerRequest ->
            openViewer(viewerRequest)
        }
    }

    fun deleteDownloadRecord(id: Long) {
        viewModelScope.launch {
            val found = repository.getAllDownloads().firstOrNull { it.id == id }
            if (found != null) {
                downloadManager.deleteDownloadRecord(found, deleteFiles = false)
            } else {
                repository.deleteDownloadRecord(id)
            }
        }
    }

    fun clearDownloads() {
        downloadManager.clearFinished()
    }

    private fun createChildTabInIsland(url: String, parentTabId: String, isPrivate: Boolean) {
        val islandId = if (!isPrivate) ensureIslandForParent(parentTabId) else null
        createNewTab(
            isPrivate = isPrivate,
            initialUrl = url,
            parentTabId = parentTabId,
            islandId = islandId,
            select = true
        )
        if (islandId != null) {
            showToast("Grouped into Tab Island")
        }
    }

    private fun ensureIslandForParent(parentTabId: String): String {
        val existing = _tabIslandAssignment.value[parentTabId]
        if (existing != null) return existing
        val parentTab = tabs.value.firstOrNull { it.id == parentTabId }
        val islandName = parentTab?.let {
            UrlResolver.extractHost(it.url).substringBefore(".").replaceFirstChar { c -> c.uppercase() }
        }?.ifBlank { "Research" } ?: "Research"
        val newIslandId = "island-${UUID.randomUUID().toString().take(6)}"
        val color = IslandColor.fromIndex(_islands.value.size)
        _islands.update { it + TabIsland(id = newIslandId, name = islandName, color = color) }
        _tabIslandAssignment.update { it + (parentTabId to newIslandId) }
        return newIslandId
    }

    fun createTabIsland(name: String, tabIds: List<String> = emptyList()) {
        val cleanName = name.trim().ifBlank { "Island ${_islands.value.size + 1}" }
        val islandId = "island-${UUID.randomUUID().toString().take(6)}"
        val color = IslandColor.fromIndex(_islands.value.size)
        _islands.update { it + TabIsland(id = islandId, name = cleanName, color = color) }
        if (tabIds.isNotEmpty()) {
            _tabIslandAssignment.update { map ->
                map + tabIds.associateWith { islandId }
            }
        } else {
            createNewTab(isPrivate = false, islandId = islandId, select = false)
        }
        showToast("Created island \"$cleanName\"")
    }

    fun toggleIslandCollapsed(islandId: String) {
        _islands.update { list ->
            list.map { if (it.id == islandId) it.copy(isCollapsed = !it.isCollapsed) else it }
        }
    }

    fun renameIsland(islandId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        _islands.update { list ->
            list.map { if (it.id == islandId) it.copy(name = trimmed) else it }
        }
        showToast("Renamed island to \"$trimmed\"")
    }

    fun assignTabToIsland(tabId: String, islandId: String?) {
        _tabIslandAssignment.update { map ->
            if (islandId == null) map - tabId else map + (tabId to islandId)
        }
        pruneEmptyIslands()
    }

    fun closeIsland(islandId: String) {
        val memberIds = _tabIslandAssignment.value.filterValues { it == islandId }.keys.toList()
        memberIds.forEach { closeTab(it) }
        _islands.update { list -> list.filterNot { it.id == islandId } }
        showToast("Closed Tab Island")
    }

    fun selectTab(tabId: String) {
        if (_sessions.value.any { it.id == tabId }) {
            _activeTabId.value = tabId
            _overlay.value = BrowserOverlay.None
            _isFindInPageVisible.value = false
            _findResult.value = FindInPageResult()
        }
    }

    fun switchToAdjacentTab(step: Int) {
        val current = activeTab.value
        val sameModeTabs = _sessions.value.filter { it.isPrivate == current.isPrivate }
        if (sameModeTabs.size <= 1) return
        val idx = sameModeTabs.indexOfFirst { it.id == current.id }
        if (idx == -1) return
        val nextIdx = (idx + step).mod(sameModeTabs.size)
        val target = sameModeTabs[nextIdx]
        _activeTabId.value = target.id
        _isFindInPageVisible.value = false
        _findResult.value = FindInPageResult()
        val label = target.state.value.title.take(26)
        showToast("Switched to $label")
    }

    fun closeTab(tabId: String) {
        val currentList = _sessions.value
        val index = currentList.indexOfFirst { it.id == tabId }
        if (index == -1) return
        cancelPromptsForTab(tabId)
        val session = currentList[index]
        val stateSnapshot = session.state.value
        if (!stateSnapshot.isPrivate && !stateSnapshot.isStartPage) {
            _recentlyClosed.update { prev ->
                (listOf(ClosedTabRecord(stateSnapshot.title, stateSnapshot.url)) + prev).take(25)
            }
        }
        session.release()
        val updated = currentList.filterNot { it.id == tabId }
        _sessions.value = updated
        _tabIslandAssignment.update { it - tabId }
        pruneEmptyIslands()

        if (updated.isEmpty()) {
            createNewTab(isPrivate = false, select = true)
        } else if (_activeTabId.value == tabId) {
            val nextIndex = (index - 1).coerceAtLeast(0).coerceAtMost(updated.lastIndex)
            _activeTabId.value = updated[nextIndex].id
        }
    }

    fun closeAllTabs(privateOnly: Boolean) {
        val toClose = _sessions.value.filter { it.isPrivate == privateOnly }
        toClose.forEach { session ->
            cancelPromptsForTab(session.id)
            val st = session.state.value
            if (!st.isPrivate && !st.isStartPage) {
                _recentlyClosed.update { prev ->
                    (listOf(ClosedTabRecord(st.title, st.url)) + prev).take(25)
                }
            }
            session.release()
        }
        val remaining = _sessions.value.filterNot { it.isPrivate == privateOnly }
        _sessions.value = remaining
        val closedIds = toClose.map { it.id }.toSet()
        _tabIslandAssignment.update { map -> map.filterKeys { it !in closedIds } }
        pruneEmptyIslands()
        if (remaining.isEmpty()) {
            createNewTab(isPrivate = false, select = true)
        } else if (_activeTabId.value in closedIds) {
            _activeTabId.value = remaining.last().id
        }
        showToast(if (privateOnly) "Closed all private tabs" else "Closed all tabs")
    }

    fun reopenLastClosedTab() {
        val record = _recentlyClosed.value.firstOrNull() ?: return
        _recentlyClosed.update { it.drop(1) }
        createNewTab(isPrivate = false, initialUrl = record.url, select = true)
    }

    private fun pruneEmptyIslands() {
        val activeIslandIds = _tabIslandAssignment.value.values.toSet()
        _islands.update { list -> list.filter { it.id in activeIslandIds } }
    }

    fun beginOmniboxEdit() {
        val current = activeTab.value
        _omniboxQuery.value = if (current.isStartPage) "" else current.url
        _isOmniboxEditing.value = true
    }

    fun updateOmniboxQuery(query: String) {
        _omniboxQuery.value = query
    }

    fun cancelOmniboxEdit() {
        _isOmniboxEditing.value = false
    }

    fun submitOmnibox(rawInput: String = _omniboxQuery.value) {
        val resolved = prepareNavigableUrl(rawInput)
        _isOmniboxEditing.value = false
        _overlay.value = BrowserOverlay.None
        if (resolved == SAB_START_URL) {
            activeSession.value?.showStartPage()
        } else {
            activeSession.value?.loadUrl(resolved)
        }
    }

    fun navigateToUrl(url: String) {
        _isOmniboxEditing.value = false
        _overlay.value = BrowserOverlay.None
        val resolved = prepareNavigableUrl(url)
        activeSession.value?.loadUrl(resolved)
    }

    fun navigateHome() {
        _isOmniboxEditing.value = false
        _isFindInPageVisible.value = false
        _findResult.value = FindInPageResult()
        activeSession.value?.showStartPage()
    }

    fun exitFullScreen() {
        activeSession.value?.exitFullScreen()
        _isFullScreen.value = false
    }

    fun goBack(): Boolean {
        if (_isFullScreen.value) {
            exitFullScreen()
            return true
        }
        if (_contextMenuTarget.value != null) {
            _contextMenuTarget.value = null
            return true
        }
        if (_isOmniboxEditing.value) {
            _isOmniboxEditing.value = false
            return true
        }
        if (_isFindInPageVisible.value) {
            closeFindInPage()
            return true
        }
        if (_overlay.value != BrowserOverlay.None) {
            _overlay.value = BrowserOverlay.None
            return true
        }
        val tab = activeTab.value
        if (tab.canGoBack || !tab.isStartPage) {
            activeSession.value?.goBack()
            return true
        }
        return false
    }

    fun goForward() = activeSession.value?.goForward()

    fun reloadOrStop() {
        val tab = activeTab.value
        if (tab.isLoading) activeSession.value?.stopLoading() else activeSession.value?.reload()
    }

    fun toggleDesktopMode() {
        val next = !activeTab.value.desktopMode
        activeSession.value?.setDesktopMode(next)
        showToast(if (next) "Desktop site enabled" else "Mobile site restored")
    }

    fun toggleForceDarkMode() {
        val next = !activeTab.value.forceDarkMode
        activeSession.value?.setForceDarkMode(next)
        showToast(if (next) "Force dark active on tab" else "Force dark disabled")
    }

    fun toggleReaderMode() {
        val next = !activeTab.value.readerMode
        activeSession.value?.setReaderMode(next)
        showToast(if (next) "Reader focus active" else "Standard layout restored")
    }

    fun adjustActiveTabTextZoom(delta: Int) {
        val current = activeTab.value.textZoomPercent
        val next = (current + delta).coerceIn(75, 160)
        activeSession.value?.setTextZoom(next)
    }

    fun resetActiveTabTextZoom() {
        activeSession.value?.setTextZoom(100)
    }

    fun openFindInPage() {
        _overlay.value = BrowserOverlay.None
        _isFindInPageVisible.value = true
    }

    fun updateFindQuery(query: String) {
        _findQuery.value = query
        activeSession.value?.findInPage(query)
    }

    fun findNextMatch() {
        val q = _findQuery.value
        if (q.isNotBlank()) activeSession.value?.findNext(q)
    }

    fun findPreviousMatch() {
        val q = _findQuery.value
        if (q.isNotBlank()) activeSession.value?.findPrevious(q)
    }

    fun closeFindInPage() {
        _isFindInPageVisible.value = false
        _findQuery.value = ""
        _findResult.value = FindInPageResult()
        activeSession.value?.clearFindInPage()
    }

    fun toggleCurrentBookmark() {
        val tab = activeTab.value
        if (tab.isStartPage) return
        viewModelScope.launch {
            val added = repository.toggleBookmark(tab.title, tab.url)
            showToast(if (added) "Saved to Bookmarks" else "Removed from Bookmarks")
        }
    }

    fun addCurrentPageToSpeedDial() {
        val tab = activeTab.value
        if (tab.isStartPage) return
        viewModelScope.launch {
            repository.addSpeedDial(tab.title, tab.url)
            showToast("Pinned to Speed Dial")
        }
    }

    fun addSpeedDial(title: String, url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            repository.addSpeedDial(title, url)
            _overlay.value = BrowserOverlay.None
            showToast("Added to Speed Dial")
        }
    }

    fun removeSpeedDial(id: Long) {
        viewModelScope.launch {
            repository.removeSpeedDial(id)
            showToast("Removed from Speed Dial")
        }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch { repository.deleteBookmark(id) }
    }

    fun deleteHistoryItem(id: Long) {
        viewModelScope.launch { repository.deleteHistoryItem(id) }
    }

    fun clearHistoryOnly() {
        viewModelScope.launch {
            repository.clearHistory()
            engine.clearHistoryAndCachesOnly()
            _recentlyClosed.value = emptyList()
            showToast("Browsing history & caches cleared")
        }
    }

    fun clearCookiesAndSiteDataOnly() {
        viewModelScope.launch {
            engine.clearCookiesOnly()
            showToast("Site cookies & DOM storage purged")
        }
    }

    fun clearAllBrowsingData() {
        viewModelScope.launch {
            repository.clearHistory()
            repository.clearSessionSnapshot()
            engine.clearBrowsingData()
            _recentlyClosed.value = emptyList()
            showToast("History, cache, and cookies cleared")
        }
    }

    fun handleAppExitCleanup() {
        if (settings.value.clearPrivateDataOnExit) {
            runCatching { engine.clearCookiesOnly() }
            viewModelScope.launch {
                repository.clearHistory()
                engine.clearHistoryAndCachesOnly()
            }
        }
    }

    fun setAdBlockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAdBlockEnabled(enabled)
            showToast(if (enabled) "Privacy Shield enabled" else "Privacy Shield paused")
        }
    }

    fun setTrackingProtectionLevel(level: TrackingProtectionLevel) {
        viewModelScope.launch {
            repository.setTrackingProtectionLevel(level)
            showToast("Tracking protection: ${level.displayName}")
        }
    }

    fun setDoNotTrackEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setDoNotTrackEnabled(enabled)
            showToast(if (enabled) "DNT: 1 header active" else "Do Not Track header disabled")
        }
    }

    fun setGlobalPrivacyControlEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setGlobalPrivacyControlEnabled(enabled)
            showToast(if (enabled) "Global Privacy Control (Sec-GPC) active" else "GPC signal disabled")
        }
    }

    fun setCookieIsolationMode(mode: CookieIsolationMode) {
        viewModelScope.launch {
            repository.setCookieIsolationMode(mode)
            showToast("Cookies: ${mode.displayName}")
        }
    }

    fun setCookiePurgingEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setCookiePurgingEnabled(enabled) }
    }

    fun setStripTrackingParams(enabled: Boolean) {
        viewModelScope.launch { repository.setStripTrackingParams(enabled) }
    }

    fun setBounceTrackingProtection(enabled: Boolean) {
        viewModelScope.launch { repository.setBounceTrackingProtection(enabled) }
    }

    fun setFingerprintingDefense(enabled: Boolean) {
        viewModelScope.launch { repository.setFingerprintingDefense(enabled) }
    }

    fun setLocalNetworkProtection(enabled: Boolean) {
        viewModelScope.launch { repository.setLocalNetworkProtection(enabled) }
    }

    fun setSafeBrowsingEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setSafeBrowsingEnabled(enabled) }
    }

    fun setDnsOverHttpsConfig(mode: DnsOverHttpsMode, customUrl: String, strict: Boolean) {
        viewModelScope.launch {
            repository.setDnsOverHttpsConfig(mode, customUrl, strict)
            showToast("Encrypted DNS: ${mode.displayName}")
        }
    }

    fun setClearPrivateDataOnExit(enabled: Boolean) {
        viewModelScope.launch { repository.setClearPrivateDataOnExit(enabled) }
    }

    fun setHttpsOnlyEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setHttpsOnlyEnabled(enabled) }
    }

    fun setForceDarkDefault(enabled: Boolean) {
        viewModelScope.launch { repository.setForceDarkDefault(enabled) }
    }

    fun setSearchEngine(engine: SearchEngine) {
        viewModelScope.launch {
            repository.setSearchEngine(engine)
            showToast("Search engine: ${engine.displayName}")
        }
    }

    fun setThemePreset(preset: ThemePreset) {
        viewModelScope.launch { repository.setThemePreset(preset) }
    }

    fun setAddressBarPosition(position: AddressBarPosition) {
        viewModelScope.launch {
            repository.setAddressBarPosition(position)
            showToast(position.displayName)
        }
    }

    fun setRestoreTabsOnStart(enabled: Boolean) {
        viewModelScope.launch {
            repository.setRestoreTabsOnStart(enabled)
            if (!enabled) {
                repository.clearSessionSnapshot()
            }
        }
    }

    fun setDefaultTextZoom(percent: Int) {
        val clamped = percent.coerceIn(75, 160)
        viewModelScope.launch {
            repository.setDefaultTextZoom(clamped)
            activeSession.value?.setTextZoom(clamped)
        }
    }

    fun setShowWallpaperOnStart(enabled: Boolean) {
        viewModelScope.launch { repository.setShowWallpaperOnStart(enabled) }
    }

    /** Lite / Full mode (SAB Dashboard). Live-propagates: the settings collector re-renders UI. */
    fun setBrowserMode(mode: BrowserMode) {
        viewModelScope.launch { repository.setBrowserMode(mode) }
    }

    fun setAutoUpdateExtensions(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoUpdateExtensions(enabled)
            showToast(if (enabled) "Extension auto-updates enabled" else "Extension auto-updates paused")
        }
    }

    fun updateDownloadSettings(transform: (DownloadManagerSettings) -> DownloadManagerSettings) {
        viewModelScope.launch {
            repository.updateDownloadSettings(transform)
        }
    }

    fun clearCustomDownloadFolder() {
        viewModelScope.launch {
            repository.updateDownloadSettings { current ->
                current.copy(
                    storageLocationMode = StorageLocationMode.PUBLIC_DOWNLOADS,
                    customTreeUri = null,
                    customTreeLabel = null
                )
            }
            showToast("Reset download location to Android Downloads")
        }
    }

    // --- Power features: Read Aloud, Screenshot, QR share, Add to Home Screen, Data backup ---

    /** Application context usable inside methods (the constructor param is initializer-only). */
    private val appContext: Context = getApplication<Application>()

    @Volatile
    private var readAloudInstance: SabReadAloud? = null

    private fun readAloud(): SabReadAloud =
        readAloudInstance ?: synchronized(this) {
            readAloudInstance ?: SabReadAloud(appContext).also { readAloudInstance = it }
        }

    val readAloudState: StateFlow<SabReadAloud.ReadAloudState> get() = readAloud().state

    fun startReadAloud() {
        viewModelScope.launch {
            val session = activeSession.value
            if (session == null || session.state.value.isStartPage) {
                showToast("Open a page first to listen to it")
                return@launch
            }
            val snapshot = runCatching { session.extractPageSnapshot() }.getOrNull()
            if (snapshot == null || snapshot.textContent.isBlank()) {
                showToast("Could not extract readable text from this page")
                return@launch
            }
            readAloud().start(
                title = snapshot.title.ifBlank { session.state.value.title },
                text = snapshot.textContent
            )
            val st = readAloudState.value
            if (st.phase == SabReadAloud.Phase.FAILED) {
                showToast(st.message ?: "Speech engine unavailable")
            }
        }
    }

    fun toggleReadAloudPause() {
        when (readAloudState.value.phase) {
            SabReadAloud.Phase.PLAYING -> readAloud().pause()
            SabReadAloud.Phase.PAUSED -> readAloud().resume()
            else -> startReadAloud()
        }
    }

    fun stopReadAloud() {
        readAloud().stop()
    }

    fun changeReadAloudRate(delta: Float) {
        readAloud().setSpeechRate(readAloudState.value.speechRate + delta)
    }

    fun takePageScreenshot() {
        val session = activeSession.value
        if (session == null || session.state.value.isStartPage) {
            showToast("Open a page first")
            return
        }
        viewModelScope.launch {
            val bitmap = runCatching { session.capturePageBitmap() }.getOrNull()
            if (bitmap == null) {
                showToast("Screenshot is not available right now")
                return@launch
            }
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val target = downloadManager.fileSystem.resolveTargetFile(
                        fileName = "sab_screenshot_${System.currentTimeMillis()}.png",
                        subfolder = "Screenshots",
                        ensureUnique = true
                    )
                    FileOutputStream(target).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 92, out)
                    }
                    target
                }.getOrNull()
            }
            if (saved != null) {
                showToast("Screenshot saved to Files • Screenshots")
                downloadManager.refreshExplorer()
            } else {
                showToast("Could not save screenshot")
            }
        }
    }

    fun sharePageAsQrCode() {
        val session = activeSession.value ?: return
        val url = session.state.value.url
        if (url.isBlank() || !url.startsWith("http", ignoreCase = true)) {
            showToast("Open a website first")
            return
        }
        val appCtx = appContext
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bitmap = SabQrCode.encode(url) ?: error("QR generation failed")
                val shareDir = File(appCtx.cacheDir, "share").apply { mkdirs() }
                val file = File(shareDir, "sab_qr_${System.currentTimeMillis()}.png")
                FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                val shareUri = FileProvider.getUriForFile(
                    appCtx,
                    "${appCtx.packageName}.fileprovider",
                    file
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    putExtra(Intent.EXTRA_TEXT, url)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                appCtx.startActivity(
                    Intent.createChooser(intent, "Share page QR")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure {
                showToast("QR share failed: ${it.message ?: it.javaClass.simpleName}")
            }
        }
    }

    fun addCurrentPageToHomeScreen() {
        val session = activeSession.value ?: return
        val st = session.state.value
        if (!st.url.startsWith("http", ignoreCase = true)) {
            showToast("Open a website first")
            return
        }
        val appCtx = appContext
        val shortcutManager = appCtx.getSystemService(Context.SHORTCUT_SERVICE) as? ShortcutManager
        if (shortcutManager == null || !shortcutManager.isRequestPinShortcutSupported) {
            showToast("Your launcher does not support pinned shortcuts")
            return
        }
        val label = st.title.ifBlank { UrlResolver.extractHost(st.url) }.take(40)
        val host = UrlResolver.extractHost(st.url).ifBlank { "site" }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(st.url), appCtx, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val info = ShortcutInfo.Builder(appCtx, "sab_site_${host.hashCode()}")

            .setShortLabel(label)
            .setLongLabel(st.url)
            .setIcon(Icon.createWithResource(appCtx, R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        val ok = runCatching { shortcutManager.requestPinShortcut(info, null) }.getOrDefault(false)
        showToast(if (ok) "Confirm the shortcut on your home screen" else "Shortcut request was rejected")
    }

    /** Serializes bookmarks + speed dials into a JSON backup file chosen via SAF. */
    fun exportUserData(targetUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bookmarks = repository.bookmarks.first()
                val dials = repository.speedDials.first()
                val json = JSONObject().apply {
                    put("version", 1)
                    put("exportedAt", System.currentTimeMillis())
                    put(
                        "bookmarks",
                        JSONArray().apply {
                            bookmarks.forEach { b ->
                                put(
                                    JSONObject().apply {
                                        put("title", b.title)
                                        put("url", b.url)
                                        put("folder", b.folder)
                                    }
                                )
                            }
                        }
                    )
                    put(
                        "speedDials",
                        JSONArray().apply {
                            dials.forEach { d ->
                                put(
                                    JSONObject().apply {
                                        put("title", d.title)
                                        put("url", d.url)
                                    }
                                )
                            }
                        }
                    )
                }.toString(2)
                appContext.contentResolver.openOutputStream(targetUri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                } ?: error("Could not open the selected file for writing")
            }.onSuccess {
                showToast("Backup saved (bookmarks + speed dials)")
            }.onFailure {
                showToast("Backup failed: ${it.message ?: it.javaClass.simpleName}")
            }
        }
    }

    /** Restores bookmarks + speed dials from a previously exported SAB JSON backup. */
    fun importUserData(sourceUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val text = appContext.contentResolver.openInputStream(sourceUri)?.use { input ->
                    input.readBytes().toString(Charsets.UTF_8)
                } ?: error("Could not open the selected file")
                val root = JSONObject(text)
                val bookmarksArr = root.optJSONArray("bookmarks")
                val dialsArr = root.optJSONArray("speedDials")
                var restoredBookmarks = 0
                var restoredDials = 0
                if (bookmarksArr != null) {
                    for (i in 0 until bookmarksArr.length()) {
                        val obj = bookmarksArr.optJSONObject(i) ?: continue
                        val url = obj.optString("url").trim()
                        if (url.isBlank()) continue
                        repository.addBookmark(
                            title = obj.optString("title").ifBlank { url },
                            url = url,
                            folder = obj.optString("folder").ifBlank { "Imported" }
                        )
                        restoredBookmarks += 1
                    }
                }
                if (dialsArr != null) {
                    for (i in 0 until dialsArr.length()) {
                        val obj = dialsArr.optJSONObject(i) ?: continue
                        val url = obj.optString("url").trim()
                        if (url.isBlank()) continue
                        repository.addSpeedDial(
                            title = obj.optString("title").ifBlank { url },
                            url = url
                        )
                        restoredDials += 1
                    }
                }
                if (restoredBookmarks + restoredDials == 0) {
                    error("No bookmarks or speed dials found in this backup")
                }
                "Restored $restoredBookmarks bookmark(s) and $restoredDials speed dial(s)"
            }
            result.onSuccess { showToast(it) }
                .onFailure { showToast("Import failed: ${it.message ?: it.javaClass.simpleName}") }
        }
    }

    /**
     * Incognito Auto-Shield: entering a private tab forces the strictest privacy posture and
     * auto-benchmarks trusted DoH providers; leaving it restores the user's normal settings.
     */
    private fun handleIncognitoShield(isPrivate: Boolean) {
        if (isPrivate == lastShieldedPrivateMode) return
        lastShieldedPrivateMode = isPrivate
        if (!isPrivate) {
            shieldJob?.cancel()
            shieldJob = null
            cachedShieldWinner = null
            _incognitoShield.value = IncognitoShield.ShieldPhase.Idle
            val normal = lastBrowserSettings
            if (normal != null) {
                runCatching { engine.applyPrivacyConfig(normal.toPrivacyConfig()) }
            }
            return
        }
        startIncognitoShield(lastBrowserSettings)
    }

    private fun startIncognitoShield(settings: BrowserSettings?) {
        if (settings?.incognitoAutoShieldEnabled == false) return
        val userConfig = settings?.toPrivacyConfig() ?: PrivacyConfig()
        _incognitoShield.value = IncognitoShield.ShieldPhase.Benchmarking
        shieldJob = viewModelScope.launch {
            val winner = runCatching { IncognitoShield.benchmark() }.getOrNull()
            if (!isActive) return@launch
            cachedShieldWinner = winner
            runCatching {
                engine.applyPrivacyConfig(IncognitoShield.shieldedConfig(userConfig, winner))
            }
            _incognitoShield.value = IncognitoShield.ShieldPhase.Active(winner)
            showToast(
                if (winner != null) {
                    "Incognito Shield ON • fastest secure DNS: ${winner.label} (${winner.bestLatencyMs} ms)"
                } else {
                    "Incognito Shield ON • strict defenses enforced • no secure DNS reachable"
                }
            )
        }
    }

    /** Called on every settings change so the shield is never silently downgraded. */
    private fun reapplyShieldIfNeeded(pref: BrowserSettings) {
        val privateActive = activeSession.value?.isPrivate == true
        if (privateActive && pref.incognitoAutoShieldEnabled) {
            runCatching {
                engine.applyPrivacyConfig(IncognitoShield.shieldedConfig(pref.toPrivacyConfig(), cachedShieldWinner))
            }
        } else if (!privateActive) {
            runCatching { engine.applyPrivacyConfig(pref.toPrivacyConfig()) }
        }
    }

    fun setIncognitoAutoShieldEnabled(enabled: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setIncognitoAutoShieldEnabled(enabled) }
        }
        if (!enabled) {
            shieldJob?.cancel()
            shieldJob = null
            cachedShieldWinner = null
            _incognitoShield.value = IncognitoShield.ShieldPhase.Idle
            lastShieldedPrivateMode = null
            lastBrowserSettings?.let { normal ->
                runCatching { engine.applyPrivacyConfig(normal.toPrivacyConfig()) }
            }
            showToast("Incognito Auto-Shield disabled")
        } else {
            showToast("Incognito Auto-Shield enabled")
            if (activeSession.value?.isPrivate == true) {
                startIncognitoShield(lastBrowserSettings)
            }
        }
    }

    /** Active Secure Routing profile (persisted; applied to Gecko at next launch). */
    val routingConfig: StateFlow<SecureRouting.RoutingConfig> = settings
        .map {
            SecureRouting.RoutingConfig(it.routingMode, it.routingSocksHost, it.routingSocksPort)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SecureRouting.RoutingConfig(SecureRouting.RoutingMode.OFF, "", 0)
        )

    private val _routingPendingRestart = MutableStateFlow(false)
    val routingPendingRestart: StateFlow<Boolean> = _routingPendingRestart.asStateFlow()

    private val _relayState = MutableStateFlow<PublicProxyRelay.RelayPhase>(PublicProxyRelay.RelayPhase.Idle)
    val relayState: StateFlow<PublicProxyRelay.RelayPhase> = _relayState.asStateFlow()

    private var relayScanJob: Job? = null

    fun isOrbotAvailable(): Boolean = SecureRouting.isOrbotInstalled(appContext)

    /**
     * Persists a routing profile, writes the Gecko prefs file (page traffic applies at next
     * launch) and swaps the app-level OkHttp clients to the SOCKS5 proxy immediately
     * (downloads route right away).
     */
    fun setRoutingConfig(mode: SecureRouting.RoutingMode, host: String, port: Int) {
        val normalizedHost = if (mode == SecureRouting.RoutingMode.TOR_ORBOT) {
            SecureRouting.DEFAULT_TOR_HOST
        } else {
            host.trim()
        }
        val normalizedPort = if (mode == SecureRouting.RoutingMode.TOR_ORBOT) {
            SecureRouting.DEFAULT_TOR_PORT
        } else {
            port
        }
        if (mode != SecureRouting.RoutingMode.OFF &&
            (normalizedHost.isBlank() || normalizedPort !in 1..65535)
        ) {
            showToast("Enter a valid SOCKS5 host and port (1-65535)")
            return
        }
        val config = SecureRouting.RoutingConfig(mode, normalizedHost, normalizedPort)
        viewModelScope.launch {
            runCatching { repository.setRoutingConfig(mode, normalizedHost, normalizedPort) }
            SecureRouting.applyPrefsFile(appContext, config)
            downloadManager.updateSocksProxy(SecureRouting.okHttpProxy(config))
            _routingPendingRestart.value =
                mode != SecureRouting.RoutingMode.OFF && engine.engineInfo.isGeckoViewActive
            showToast(
                when (mode) {
                    SecureRouting.RoutingMode.OFF ->
                        "Routing off • downloads direct now • page traffic restores at next launch"
                    else ->
                        "${mode.label} set • downloads route NOW • page traffic at next launch"
                }
            )
        }
    }

    /** One-shot SOCKS5 reachability test (Tor/Orbot or custom endpoint). */
    fun testSocksRoute(host: String, port: Int) {
        val trimmed = host.trim()
        if (trimmed.isBlank() || port !in 1..65535) {
            showToast("Enter a valid host and port first")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val candidate = PublicProxyRelay.ProxyCandidate(trimmed, port, "manual-test")
            val result = runCatching { PublicProxyRelay.probeCandidate(candidate) }.getOrNull()
            showToast(
                if (result != null) {
                    "Route OK • ${result.latencyMs} ms • exit IP ${result.exitIp ?: "unknown"}" +
                        (result.countryCode?.let { " ($it)" } ?: "")
                } else {
                    "Route unreachable — is the proxy/Tor running at $trimmed:$port?"
                }
            )
        }
    }

    /**
     * Public Proxy Relay scan (EXPERIMENTAL): fetch public SOCKS5 feeds, probe every candidate
     * through a real SOCKS5 connection, rank the working ones. The user must explicitly pick
     * one from the confirmation prompt before anything is routed.
     */
    fun startRelayScan() {
        if (relayScanJob?.isActive == true) return
        _relayState.value = PublicProxyRelay.RelayPhase.Fetching
        relayScanJob = viewModelScope.launch {
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
            val rawLists = runCatching {
                PublicProxyRelay.FEED_URLS.map { url ->
                    runCatching {
                        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                            if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                        }
                    }.getOrDefault("")
                }.joinToString("\n")
            }.getOrDefault("")
            val candidates = PublicProxyRelay.parseSocks5Feed(rawLists)
            if (candidates.isEmpty()) {
                _relayState.value = PublicProxyRelay.RelayPhase.Failed(
                    "No public proxies available right now (feeds unreachable or empty)"
                )
                return@launch
            }
            val total = candidates.size
            _relayState.value = PublicProxyRelay.RelayPhase.Probing(total, 0)
            val done = AtomicInteger(0)
            val results = Collections.synchronizedList(ArrayList<PublicProxyRelay.RelayProbeResult>())
            val probeSemaphore = Semaphore(12)
            candidates.map { candidate ->
                launch(Dispatchers.IO) {
                    probeSemaphore.withPermit {
                        runCatching { PublicProxyRelay.probeCandidate(candidate) }
                            .getOrNull()?.let { results.add(it) }
                        _relayState.value =
                            PublicProxyRelay.RelayPhase.Probing(total, done.incrementAndGet())
                    }
                }
            }.joinAll()
            val ranked = PublicProxyRelay.rankResults(results)
            if (ranked.isEmpty()) {
                _relayState.value = PublicProxyRelay.RelayPhase.Failed(
                    "None of the $total public proxies responded — try again later"
                )
            } else {
                _relayState.value = PublicProxyRelay.RelayPhase.Ready(ranked)
            }
        }
    }

    /** Confirms a specific relay candidate (explicit user action after the warning). */
    fun confirmPublicRelay(result: PublicProxyRelay.RelayProbeResult) {
        setRoutingConfig(
            SecureRouting.RoutingMode.PUBLIC_RELAY,
            result.candidate.host,
            result.candidate.port
        )
        _relayState.value = PublicProxyRelay.RelayPhase.Routed(result)
    }

    fun dismissRelayResults() {
        if (_relayState.value is PublicProxyRelay.RelayPhase.Ready ||
            _relayState.value is PublicProxyRelay.RelayPhase.Failed
        ) {
            _relayState.value = PublicProxyRelay.RelayPhase.Idle
        }
    }

    /** Restarts the process so the Gecko prefs file (page-traffic routing) takes effect. */
    fun restartToApplyRouting() {
        showToast("Restarting to apply secure routing…")
        SecureRouting.restartApp(appContext)
    }

    // --- Diagnostics (BootGuard + CrashGuard) ---

    private val _diagnostics = MutableStateFlow<CrashGuard.DiagnosticsSnapshot?>(null)
    val diagnostics: StateFlow<CrashGuard.DiagnosticsSnapshot?> = _diagnostics.asStateFlow()

    /** Collects engine, boot-guard and crash-guard state for Settings → DIAGNOSTICS. */
    fun loadDiagnostics() {
        viewModelScope.launch(Dispatchers.IO) {
            val ctx = appContext
            val snapshot = CrashGuard.DiagnosticsSnapshot(
                engineSummary = runCatching {
                    "${engine.engineInfo.name} ${engine.engineInfo.version}"
                }.getOrDefault("Engine unavailable"),
                bootFailures = runCatching { BootGuard.getBootFailures(ctx) }.getOrDefault(0),
                safeModeNotice = runCatching {
                    BootGuard.isSafeModeNoticePending(ctx)
                }.getOrDefault(false),
                engineLockout = runCatching {
                    BootGuard.isEngineLockout(ctx)
                }.getOrDefault(false),
                routingPrefsFilePresent = runCatching {
                    SecureRouting.prefsFile(ctx).exists()
                }.getOrDefault(false),
                routingModeLabel = routingConfig.value.mode.label,
                lastCrash = runCatching { CrashGuard.readLastCrash(ctx) }.getOrNull()
            )
            _diagnostics.value = snapshot
        }
    }

    /** Clears the sticky engine lockout so the next app restart uses GeckoView again. */
    fun reEnableGeckoEngine() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { BootGuard.setEngineLockout(appContext, false) }
            loadDiagnostics()
        }
        showToast("GeckoView re-enabled — restart SAB to switch back to the fast engine")
    }

    fun clearDiagnostics() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { CrashGuard.clear(appContext) }
            loadDiagnostics()
        }
    }

    /**
     * SAB Dashboard "Start in safe mode" (absorbs the removed SabRecoveryActivity semantics
     * exactly): sticky engine lockout ON, boot counters + safe-mode latch reset, the Secure
     * Routing prefs file deleted (the only generated startup input for Gecko), crash report
     * cleared. The next browser launch boots the CompatWebViewEngine fallback cleanly.
     */
    fun enterSafeModeNow() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                BootGuard.setEngineLockout(appContext, true)
                BootGuard.markInteractive(appContext)
                SecureRouting.prefsFile(appContext).delete()
                CrashGuard.clear(appContext)
            }
            loadDiagnostics()
        }
        showToast("Safe mode armed — next browser start uses the fallback engine")
    }

    /** Opens the SAB Dashboard from inside the browser (menu / start page gear). */
    fun openDashboard() {
        runCatching {
            appContext.startActivity(
                Intent(appContext, DashboardActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK
                )
            )
        }.onFailure { Log.w("SabViewModel", "Could not open dashboard", it) }
    }

    suspend fun crashReportText(): String? = withContext(Dispatchers.IO) {
        runCatching { CrashGuard.readLastCrash(appContext)?.formatted() }.getOrNull()
    }

    override fun onCleared() {
        super.onCleared()
        readAloudInstance?.release()
        downloadManager.release()
        synchronized(promptQueue) {
            _activePrompt.value?.cancelSilently()
            _activePrompt.value = null
            while (promptQueue.isNotEmpty()) {
                promptQueue.removeFirst().cancelSilently()
            }
        }
        _sessions.value.forEach { it.release() }
    }
}
