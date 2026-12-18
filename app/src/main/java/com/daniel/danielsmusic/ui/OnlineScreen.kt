@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.daniel.danielsmusic.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.daniel.danielsmusic.data.OnlineTrack
import com.daniel.danielsmusic.data.OnlineUiState
import com.daniel.danielsmusic.data.WebAudioDownload
import com.daniel.danielsmusic.data.canDownload
import com.daniel.danielsmusic.data.onlineSongId
import com.daniel.danielsmusic.player.PlayerUiState
import org.json.JSONArray
import org.json.JSONTokener
import java.util.Locale

private enum class InternetSearchMode {
    SONGS,
    WEB,
}

/**
 * Full-screen Internet Search. The Songs view turns any query into a list of playable,
 * downloadable songs with related tracks, while the Web view keeps the in-app browser
 * for opening download pages and saving direct HTTPS audio links to Music.
 */
@Composable
fun OnlineScreen(
    state: OnlineUiState,
    query: String,
    searchNonce: Long,
    downloadedIds: Set<String>,
    downloadProgress: Map<String, Float>,
    playerState: PlayerUiState,
    hasMoreOnline: Boolean,
    isLoadingMoreOnline: Boolean,
    onQueryChange: (String) -> Unit,
    onSubmitOnlineSearch: () -> Unit,
    onSubmitWebSearch: () -> Unit,
    onTrackClick: (OnlineTrack) -> Unit,
    onTogglePlayPause: () -> Unit,
    onDownload: (OnlineTrack) -> Unit,
    onRetryOnline: () -> Unit,
    onLoadMoreOnline: () -> Unit,
    onWebDownload: (WebAudioDownload) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onOpenMdundo: (String) -> Unit,
    onSelectTab: (MainTab) -> Unit,
) {
    var modeName by rememberSaveable { mutableStateOf(InternetSearchMode.SONGS.name) }
    val mode = InternetSearchMode.entries.firstOrNull { entry -> entry.name == modeName }
        ?: InternetSearchMode.SONGS

    if (mode == InternetSearchMode.WEB) {
        InternetWebScreen(
            query = query,
            searchNonce = searchNonce,
            playerState = playerState,
            onQueryChange = onQueryChange,
            onSubmitWebSearch = onSubmitWebSearch,
            onWebDownload = onWebDownload,
            onTogglePlayPause = onTogglePlayPause,
            onPrevious = onPrevious,
            onNext = onNext,
            onOpenNowPlaying = onOpenNowPlaying,
            onOpenMdundo = onOpenMdundo,
            onSelectTab = onSelectTab,
            onSwitchToSongs = { modeName = InternetSearchMode.SONGS.name },
        )
    } else {
        InternetSongsScreen(
            state = state,
            query = query,
            downloadedIds = downloadedIds,
            downloadProgress = downloadProgress,
            playerState = playerState,
            hasMoreOnline = hasMoreOnline,
            isLoadingMoreOnline = isLoadingMoreOnline,
            onQueryChange = onQueryChange,
            onSubmitSearch = onSubmitOnlineSearch,
            onTrackClick = onTrackClick,
            onTogglePlayPause = onTogglePlayPause,
            onDownload = onDownload,
            onRetry = onRetryOnline,
            onLoadMore = onLoadMoreOnline,
            onPrevious = onPrevious,
            onNext = onNext,
            onOpenNowPlaying = onOpenNowPlaying,
            onOpenMdundo = onOpenMdundo,
            onSelectTab = onSelectTab,
            onSwitchToWeb = { modeName = InternetSearchMode.WEB.name },
        )
    }
}

@Composable
private fun InternetSongsScreen(
    state: OnlineUiState,
    query: String,
    downloadedIds: Set<String>,
    downloadProgress: Map<String, Float>,
    playerState: PlayerUiState,
    hasMoreOnline: Boolean,
    isLoadingMoreOnline: Boolean,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onTrackClick: (OnlineTrack) -> Unit,
    onTogglePlayPause: () -> Unit,
    onDownload: (OnlineTrack) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onOpenMdundo: (String) -> Unit,
    onSelectTab: (MainTab) -> Unit,
    onSwitchToWeb: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val submitSearch: () -> Unit = {
        focusManager.clearFocus()
        onSubmitSearch()
    }

    AuroraBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassIconButton(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Library",
                            onClick = { onSelectTab(MainTab.LIBRARY) },
                        )

                        Spacer(Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Internet Search",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = scheme.onBackground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Search any song, stream it, or download it to Music",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        GlassIconButton(
                            icon = Icons.Rounded.LibraryMusic,
                            contentDescription = "Open Mdundo search",
                            onClick = { onOpenMdundo(query) },
                        )

                        Spacer(Modifier.width(8.dp))

                        GlassIconButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = "Refresh song results",
                            onClick = onRetry,
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    InternetSearchField(
                        query = query,
                        placeholder = "Search any song or artist",
                        onQueryChange = onQueryChange,
                        onSubmitSearch = submitSearch,
                    )

                    Spacer(Modifier.height(10.dp))

                    InternetModeToggle(
                        mode = InternetSearchMode.SONGS,
                        onSelectSongs = {},
                        onSelectWeb = onSwitchToWeb,
                    )
                }
            },
            bottomBar = {
                MainBottomArea(
                    selectedTab = MainTab.SEARCH,
                    playerState = playerState,
                    onSelectTab = onSelectTab,
                    onTogglePlayPause = onTogglePlayPause,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onOpenNowPlaying = onOpenNowPlaying,
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                InternetSongsBody(
                    state = state,
                    query = query,
                    downloadedIds = downloadedIds,
                    downloadProgress = downloadProgress,
                    playerState = playerState,
                    hasMoreOnline = hasMoreOnline,
                    isLoadingMoreOnline = isLoadingMoreOnline,
                    onQueryChange = onQueryChange,
                    onTrackClick = onTrackClick,
                    onTogglePlayPause = onTogglePlayPause,
                    onDownload = onDownload,
                    onRetry = onRetry,
                    onLoadMore = onLoadMore,
                    onSwitchToWeb = onSwitchToWeb,
                )
            }
        }
    }
}

@Composable
private fun InternetSongsBody(
    state: OnlineUiState,
    query: String,
    downloadedIds: Set<String>,
    downloadProgress: Map<String, Float>,
    playerState: PlayerUiState,
    hasMoreOnline: Boolean,
    isLoadingMoreOnline: Boolean,
    onQueryChange: (String) -> Unit,
    onTrackClick: (OnlineTrack) -> Unit,
    onTogglePlayPause: () -> Unit,
    onDownload: (OnlineTrack) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onSwitchToWeb: () -> Unit,
) {
    val context = LocalContext.current
    val openLicense: (String) -> Unit = { url -> openExternalUrl(context, url) }
    val scheme = MaterialTheme.colorScheme
    val trimmedQuery = query.trim()

    when {
        state.isLoading && state.tracks.isEmpty() -> InternetSearchLoadingState()
        state.errorMessage != null && state.tracks.isEmpty() -> InternetSearchMessage(
            icon = Icons.Rounded.Search,
            title = "Couldn't search songs",
            message = state.errorMessage,
            primaryLabel = "Try again",
            onPrimary = onRetry,
            secondaryLabel = "Open Web",
            onSecondary = onSwitchToWeb,
            colors = BrandColors.Sunset,
        )
        state.tracks.isEmpty() && trimmedQuery.isNotEmpty() -> InternetSearchMessage(
            icon = Icons.Rounded.Search,
            title = "No matching songs",
            message = "No songs were found for \"$trimmedQuery\". Try another spelling or browse download sites in the Web tab.",
            primaryLabel = "Clear search",
            onPrimary = { onQueryChange("") },
            secondaryLabel = "Open Web",
            onSecondary = onSwitchToWeb,
            colors = BrandColors.Lagoon,
        )
        state.tracks.isEmpty() -> InternetSearchMessage(
            icon = Icons.Rounded.LibraryMusic,
            title = "Find your next song",
            message = "Search for any song or artist above to see results you can stream or download.",
            primaryLabel = "Refresh",
            onPrimary = onRetry,
            secondaryLabel = "Open Web",
            onSecondary = onSwitchToWeb,
            colors = BrandColors.Lagoon,
        )
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "internet-songs-section") {
                Column(
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp),
                ) {
                    SectionLabel(
                        title = if (trimmedQuery.isNotEmpty()) "Search results" else "Popular online",
                        trailing = {
                            Text(
                                text = "${state.tracks.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = scheme.onSurfaceVariant,
                            )
                        },
                    )
                    if (trimmedQuery.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Tap a song to stream it, or tap the download button to save it to Music.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }

            items(
                items = state.tracks,
                key = { track -> "song:${track.id}" },
            ) { track ->
                InternetTrackRow(
                    track = track,
                    playerState = playerState,
                    downloadedIds = downloadedIds,
                    downloadProgress = downloadProgress,
                    onTrackClick = onTrackClick,
                    onTogglePlayPause = onTogglePlayPause,
                    onDownload = onDownload,
                    onLicenseClick = openLicense,
                )
            }

            if (hasMoreOnline) {
                item(key = "internet-songs-load-more") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isLoadingMoreOnline) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                color = BrandColors.Magenta,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            PillChip(
                                label = "Load more",
                                selected = false,
                                onClick = onLoadMore,
                                icon = Icons.Rounded.Refresh,
                            )
                        }
                    }
                }
            }

            if (state.isLoadingRelated) {
                item(key = "internet-related-loading") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, top = 14.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Related songs",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = scheme.onBackground,
                        )
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            color = BrandColors.Magenta,
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = "Finding more songs...",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (state.relatedTracks.isNotEmpty()) {
                item(key = "internet-related-section") {
                    Column(
                        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 4.dp),
                    ) {
                        SectionLabel(
                            title = "Related songs",
                            trailing = {
                                Text(
                                    text = "${state.relatedTracks.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = scheme.onSurfaceVariant,
                                )
                            },
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "More songs you might like to stream or download.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }

                items(
                    items = state.relatedTracks,
                    key = { track -> "related:${track.id}" },
                ) { track ->
                    InternetTrackRow(
                        track = track,
                        playerState = playerState,
                        downloadedIds = downloadedIds,
                        downloadProgress = downloadProgress,
                        onTrackClick = onTrackClick,
                        onTogglePlayPause = onTogglePlayPause,
                        onDownload = onDownload,
                        onLicenseClick = openLicense,
                    )
                }
            }

            item(key = "internet-open-web-shortcut") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(scheme.surfaceContainer.copy(alpha = 0.55f))
                        .clickable(onClick = onSwitchToWeb)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Public,
                        contentDescription = null,
                        tint = BrandColors.Magenta,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Need another download source?",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                        )
                        Text(
                            text = "Open the web browser to find more MP3 links.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Open",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = BrandColors.Magenta,
                    )
                }
            }
        }
    }
}

@Composable
private fun InternetTrackRow(
    track: OnlineTrack,
    playerState: PlayerUiState,
    downloadedIds: Set<String>,
    downloadProgress: Map<String, Float>,
    onTrackClick: (OnlineTrack) -> Unit,
    onTogglePlayPause: () -> Unit,
    onDownload: (OnlineTrack) -> Unit,
    onLicenseClick: (String) -> Unit,
) {
    OnlineTrackRow(
        track = track,
        isCurrent = onlineSongId(track.id) == playerState.currentSongId,
        isPlaying = playerState.isPlaying,
        isBuffering = playerState.isBuffering,
        isDownloaded = track.id in downloadedIds,
        canDownload = track.canDownload,
        downloadProgress = downloadProgress[track.id],
        onClick = { onTrackClick(track) },
        onTogglePlayPause = onTogglePlayPause,
        onDownload = { onDownload(track) },
        onLicenseClick = onLicenseClick,
    )
}

@Composable
private fun InternetSearchLoadingState() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(
            color = BrandColors.Magenta,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
        Spacer(Modifier.height(18.dp))
        Text(
            text = "Searching songs and related tracks...",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InternetSearchMessage(
    icon: ImageVector,
    title: String,
    message: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    colors: List<Color>,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(104.dp)
                .clip(RoundedCornerShape(34.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            colors.first().copy(alpha = 0.28f),
                            colors.last().copy(alpha = 0.16f),
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(colors)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(30.dp),
                )
            }
        }
        Spacer(Modifier.height(22.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        GradientButton(
            text = primaryLabel,
            onClick = onPrimary,
        )
        if (secondaryLabel != null && onSecondary != null) {
            Spacer(Modifier.height(12.dp))
            PillChip(
                label = secondaryLabel,
                selected = false,
                onClick = onSecondary,
                icon = Icons.Rounded.Public,
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InternetWebScreen(
    query: String,
    searchNonce: Long,
    playerState: PlayerUiState,
    onQueryChange: (String) -> Unit,
    onSubmitWebSearch: () -> Unit,
    onWebDownload: (WebAudioDownload) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onOpenMdundo: (String) -> Unit,
    onSelectTab: (MainTab) -> Unit,
    onSwitchToSongs: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current

    val canGoBackState = remember { mutableStateOf(false) }
    val isLoadingState = remember { mutableStateOf(true) }
    val errorMessageState = remember { mutableStateOf<String?>(null) }
    val pageTitleState = remember { mutableStateOf("") }
    val pageUrlState = remember { mutableStateOf("") }
    val pageAudioLinksState = remember { mutableStateOf<List<WebAudioLink>>(emptyList()) }
    var audioMenuExpanded by remember { mutableStateOf(false) }
    val currentOnWebDownload = rememberUpdatedState(onWebDownload)

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.mediaPlaybackRequiresUserGesture = true
            settings.setSupportMultipleWindows(false)
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                settings.safeBrowsingEnabled = true
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            val defaultUserAgent = settings.userAgentString

            webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    super.onReceivedTitle(view, title)
                    pageTitleState.value = title.orEmpty()
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean {
                    val uri = request?.url ?: return true
                    val schemeName = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
                    if (schemeName != "https" && schemeName != "http") {
                        return true
                    }
                    if (isDirectAudioUrl(uri)) {
                        if (schemeName != "https") {
                            Toast.makeText(
                                context,
                                "Only HTTPS audio downloads are supported",
                                Toast.LENGTH_SHORT,
                            ).show()
                            return true
                        }
                        currentOnWebDownload.value(
                            WebAudioDownload(
                                url = uri.toString(),
                                pageTitle = pageTitleState.value.trim().takeIf { it.isNotEmpty() },
                                pageUrl = pageUrlState.value.trim().takeIf {
                                    it.startsWith("https://", ignoreCase = true)
                                },
                                userAgent = view?.settings?.userAgentString
                                    ?.takeIf { it.isNotBlank() }
                                    ?: defaultUserAgent,
                            ),
                        )
                        return true
                    }
                    if (schemeName != "https") {
                        Toast.makeText(
                            context,
                            "Only secure HTTPS pages can be opened",
                            Toast.LENGTH_SHORT,
                        ).show()
                        return true
                    }
                    return false
                }

                override fun onPageStarted(
                    view: WebView?,
                    url: String?,
                    favicon: Bitmap?,
                ) {
                    super.onPageStarted(view, url, favicon)
                    isLoadingState.value = true
                    errorMessageState.value = null
                    pageAudioLinksState.value = emptyList()
                    pageTitleState.value = ""
                    pageUrlState.value = url.orEmpty()
                    canGoBackState.value = view?.canGoBack() == true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    isLoadingState.value = false
                    pageUrlState.value = url.orEmpty()
                    canGoBackState.value = view?.canGoBack() == true
                    if (errorMessageState.value == null) {
                        view?.evaluateJavascript(AUDIO_SCAN_SCRIPT) { rawResult ->
                            pageAudioLinksState.value = parseScannedAudioLinks(rawResult)
                        }
                    }
                }

                override fun doUpdateVisitedHistory(
                    view: WebView?,
                    url: String?,
                    isReload: Boolean,
                ) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    pageUrlState.value = url.orEmpty()
                    canGoBackState.value = view?.canGoBack() == true
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?,
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame != true) return
                    isLoadingState.value = false
                    errorMessageState.value = when (error?.errorCode) {
                        WebViewClient.ERROR_HOST_LOOKUP,
                        WebViewClient.ERROR_CONNECT,
                        WebViewClient.ERROR_TIMEOUT,
                        WebViewClient.ERROR_IO
                        -> "No internet connection. Check your connection and try again."
                        else -> "Couldn't load this web page. Please try again."
                    }
                }
            }

            setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                val downloadUrl = url.orEmpty()
                val normalizedMime = mimetype
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase(Locale.ROOT)
                    .orEmpty()
                val isAudioMime = normalizedMime.isEmpty() ||
                    normalizedMime.startsWith("audio/") ||
                    normalizedMime in ALLOWED_DOWNLOAD_MIME_TYPES
                if (!isAudioMime) {
                    Toast.makeText(
                        context,
                        "Only audio downloads can be saved",
                        Toast.LENGTH_SHORT,
                    ).show()
                    return@setDownloadListener
                }
                if (!downloadUrl.startsWith("https://", ignoreCase = true)) {
                    val message = if (downloadUrl.startsWith("blob:", ignoreCase = true) ||
                        downloadUrl.startsWith("data:", ignoreCase = true)
                    ) {
                        "This player doesn't expose a downloadable audio file"
                    } else {
                        "Only HTTPS audio downloads are supported"
                    }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    return@setDownloadListener
                }
                currentOnWebDownload.value(
                    WebAudioDownload(
                        url = downloadUrl,
                        pageTitle = pageTitleState.value.trim().takeIf { it.isNotEmpty() },
                        pageUrl = pageUrlState.value.trim().takeIf {
                            it.startsWith("https://", ignoreCase = true)
                        },
                        contentDisposition = contentDisposition
                            ?.takeIf { it.isNotBlank() },
                        mimeType = mimetype?.takeIf { it.isNotBlank() },
                        userAgent = userAgent?.takeIf { it.isNotBlank() }
                            ?: defaultUserAgent,
                    ),
                )
            }
        }
    }

    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
    }

    LaunchedEffect(searchNonce) {
        focusManager.clearFocus()
        errorMessageState.value = null
        pageAudioLinksState.value = emptyList()
        webView.loadUrl(internetSearchUrl(query))
    }

    val navigateBack: () -> Unit = {
        if (webView.canGoBack()) {
            webView.goBack()
            webView.post { canGoBackState.value = webView.canGoBack() }
        } else {
            onSelectTab(MainTab.LIBRARY)
        }
    }

    BackHandler(enabled = canGoBackState.value) { navigateBack() }

    val submitSearch: () -> Unit = {
        focusManager.clearFocus()
        onSubmitWebSearch()
    }
    val retryPage: () -> Unit = {
        errorMessageState.value = null
        val target = pageUrlState.value.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: internetSearchUrl(query)
        webView.loadUrl(target)
    }

    AuroraBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassIconButton(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = if (canGoBackState.value) {
                                "Back"
                            } else {
                                "Back to Library"
                            },
                            onClick = navigateBack,
                        )

                        Spacer(Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Internet Search",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = scheme.onBackground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Browse the web and save HTTPS audio links to Music",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        GlassIconButton(
                            icon = Icons.Rounded.LibraryMusic,
                            contentDescription = "Open Mdundo search",
                            onClick = { onOpenMdundo(query) },
                        )

                        Spacer(Modifier.width(8.dp))

                        val audioLinks = pageAudioLinksState.value
                        if (audioLinks.isNotEmpty()) {
                            Box {
                                GlassIconButton(
                                    icon = Icons.Rounded.Download,
                                    contentDescription = "Audio links found on this page (${audioLinks.size})",
                                    onClick = { audioMenuExpanded = true },
                                )
                                DropdownMenu(
                                    expanded = audioMenuExpanded,
                                    onDismissRequest = { audioMenuExpanded = false },
                                ) {
                                    Text(
                                        text = "AUDIO FOUND ON THIS PAGE",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.primary,
                                        modifier = Modifier.padding(
                                            horizontal = 16.dp,
                                            vertical = 8.dp,
                                        ),
                                    )
                                    audioLinks.take(15).forEach { link ->
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(
                                                        text = webAudioLinkTitle(link),
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        text = webAudioLinkHost(link),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = scheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            },
                                            onClick = {
                                                audioMenuExpanded = false
                                                currentOnWebDownload.value(
                                                    WebAudioDownload(
                                                        url = link.url,
                                                        pageTitle = pageTitleState.value
                                                            .trim()
                                                            .takeIf { it.isNotEmpty() },
                                                        pageUrl = pageUrlState.value.trim()
                                                            .takeIf {
                                                                it.startsWith(
                                                                    "https://",
                                                                    ignoreCase = true,
                                                                )
                                                            },
                                                        userAgent = webView.settings
                                                            .userAgentString,
                                                        linkLabel = link.label
                                                            .takeIf { it.isNotBlank() },
                                                    ),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        GlassIconButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = "Reload this page",
                            onClick = retryPage,
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    InternetSearchField(
                        query = query,
                        placeholder = "Search the web for songs, artists or MP3s",
                        onQueryChange = onQueryChange,
                        onSubmitSearch = submitSearch,
                    )

                    Spacer(Modifier.height(10.dp))

                    InternetModeToggle(
                        mode = InternetSearchMode.WEB,
                        onSelectSongs = onSwitchToSongs,
                        onSelectWeb = {},
                    )
                }
            },
            bottomBar = {
                MainBottomArea(
                    selectedTab = MainTab.SEARCH,
                    playerState = playerState,
                    onSelectTab = onSelectTab,
                    onTogglePlayPause = onTogglePlayPause,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onOpenNowPlaying = onOpenNowPlaying,
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                AndroidView(
                    factory = { webView },
                    modifier = Modifier.fillMaxSize(),
                )

                if (isLoadingState.value && errorMessageState.value == null) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .align(Alignment.TopCenter),
                        color = BrandColors.Magenta,
                        trackColor = Color.Transparent,
                    )
                }

                errorMessageState.value?.let { message ->
                    InternetWebError(
                        message = message,
                        onRetry = retryPage,
                    )
                }
            }
        }
    }
}

@Composable
private fun InternetModeToggle(
    mode: InternetSearchMode,
    onSelectSongs: () -> Unit,
    onSelectWeb: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PillChip(
            label = "Songs",
            selected = mode == InternetSearchMode.SONGS,
            onClick = onSelectSongs,
            modifier = Modifier.weight(1f),
            icon = Icons.Rounded.LibraryMusic,
        )
        PillChip(
            label = "Web",
            selected = mode == InternetSearchMode.WEB,
            onClick = onSelectWeb,
            modifier = Modifier.weight(1f),
            icon = Icons.Rounded.Public,
        )
    }
}

@Composable
private fun InternetSearchField(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        },
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                IconButton(onClick = onSubmitSearch) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "Search",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmitSearch() }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
            unfocusedContainerColor = scheme.surfaceContainerHigh.copy(alpha = 0.52f),
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            cursorColor = BrandColors.Magenta,
            focusedLeadingIconColor = scheme.onSurfaceVariant,
            unfocusedLeadingIconColor = scheme.onSurfaceVariant,
            focusedTrailingIconColor = scheme.onSurfaceVariant,
            unfocusedTrailingIconColor = scheme.onSurfaceVariant,
            focusedPlaceholderColor = scheme.onSurfaceVariant.copy(alpha = 0.9f),
            unfocusedPlaceholderColor = scheme.onSurfaceVariant.copy(alpha = 0.9f),
            focusedTextColor = scheme.onSurface,
            unfocusedTextColor = scheme.onSurface,
        ),
    )
}

@Composable
private fun InternetWebError(
    message: String,
    onRetry: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background.copy(alpha = 0.97f))
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(BrandColors.Sunset),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Public,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(36.dp),
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = "Couldn't load this page",
            style = MaterialTheme.typography.headlineSmall,
            color = scheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        GradientButton(text = "Try again", onClick = onRetry)
    }
}

private data class WebAudioLink(
    val url: String,
    val label: String,
)

private fun internetSearchUrl(query: String): String {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return "https://www.google.com/"
    return "https://www.google.com/search?q=${Uri.encode(trimmed)}&hl=en"
}

private fun webAudioLinkTitle(link: WebAudioLink): String {
    val label = link.label.trim()
    val generic = setOf(
        "download",
        "download mp3",
        "download audio",
        "free download",
        "play",
        "listen",
        "stream",
        "mp3",
    )
    if (label.length in 2..140 && label.lowercase(Locale.ROOT) !in generic) {
        return label
    }
    val uri = Uri.parse(link.url)
    val fileName = uri.lastPathSegment?.trim().orEmpty()
    return fileName.ifEmpty { link.url.take(80) }
}

private fun webAudioLinkHost(link: WebAudioLink): String =
    Uri.parse(link.url).host.orEmpty().removePrefix("www.").ifEmpty { "Audio file" }

private val AUDIO_URL_EXTENSIONS = setOf(
    "mp3", "m4a", "aac", "wav", "flac", "ogg", "oga", "opus", "weba",
)

private fun isDirectAudioUrl(uri: Uri): Boolean {
    val path = uri.path?.lowercase(Locale.ROOT) ?: return false
    val extension = path.substringAfterLast('.', "")
    return extension in AUDIO_URL_EXTENSIONS
}

private val ALLOWED_DOWNLOAD_MIME_TYPES = setOf(
    "application/octet-stream",
    "binary/octet-stream",
    "application/ogg",
    "application/mp4",
)

private const val AUDIO_SCAN_SCRIPT = """
(function() {
  try {
    var out = [];
    var seen = {};
    function add(raw, label) {
      if (!raw) return;
      try {
        var absolute = new URL(raw, document.baseURI).href;
        if (!/^https?:\/\//i.test(absolute)) return;
        if (seen[absolute]) return;
        seen[absolute] = true;
        out.push({
          url: absolute,
          label: (label || '').replace(/\s+/g, ' ').trim().substring(0, 160)
        });
      } catch (e) {}
    }
    var nodes = document.querySelectorAll('audio, audio source, source[type^="audio"], a[href]');
    for (var i = 0; i < nodes.length && out.length < 30; i++) {
      var el = nodes[i];
      var tag = (el.tagName || '').toLowerCase();
      var raw = '';
      var label = el.getAttribute('title') || el.getAttribute('aria-label') || '';
      if (tag === 'a') {
        raw = el.getAttribute('href') || el.href || '';
        var clean = raw.split('#')[0].split('?')[0].toLowerCase();
        var dot = clean.lastIndexOf('.');
        var ext = dot >= 0 ? clean.substring(dot + 1) : '';
        if (['mp3', 'm4a', 'aac', 'wav', 'flac', 'ogg', 'oga', 'opus', 'weba'].indexOf(ext) < 0) continue;
        label = label || (el.textContent || '');
      } else if (tag === 'audio') {
        raw = el.currentSrc || el.src || el.getAttribute('src') || '';
      } else if (tag === 'source') {
        raw = el.src || el.getAttribute('src') || '';
      }
      add(raw, label);
    }
    var metas = document.querySelectorAll('meta[property="og:audio"], meta[property="og:audio:url"], meta[name="twitter:player:stream"]');
    for (var j = 0; j < metas.length; j++) {
      add(metas[j].content || '', '');
    }
    return JSON.stringify(out);
  } catch (e) {
    return '[]';
  }
})()
"""

private fun parseScannedAudioLinks(rawResult: String?): List<WebAudioLink> {
    if (rawResult == null || rawResult.isBlank() || rawResult == "null") return emptyList()
    val payload = runCatching {
        when (val value = JSONTokener(rawResult).nextValue()) {
            is String -> value
            is JSONArray -> value.toString()
            else -> null
        }
    }.getOrNull() ?: return emptyList()
    val array = runCatching { JSONArray(payload) }.getOrNull() ?: return emptyList()
    val links = ArrayList<WebAudioLink>()
    for (index in 0 until array.length()) {
        val item = array.optJSONObject(index) ?: continue
        val url = item.optString("url").trim()
        if (!url.startsWith("https://", ignoreCase = true)) continue
        if (links.any { existing -> existing.url == url }) continue
        links += WebAudioLink(
            url = url,
            label = item.optString("label").trim(),
        )
        if (links.size >= 30) break
    }
    return links
}
