package com.daniel.danielsmusic.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * In-app YouTube search and playback using the official mobile website in a WebView.
 * Playback stays inside the app and keeps YouTube's own player, ads and restrictions;
 * no audio extraction or offline downloading is performed.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeScreen(
    initialQuery: String,
    initialMusicMode: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scheme = MaterialTheme.colorScheme

    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var musicMode by rememberSaveable { mutableStateOf(initialMusicMode) }
    var currentUrl by rememberSaveable {
        mutableStateOf(youTubeUrl(initialQuery, initialMusicMode))
    }

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.mediaPlaybackRequiresUserGesture = true
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean {
                    val schemeName = request?.url?.scheme?.lowercase()
                    return schemeName != "https" && schemeName != "http"
                }
            }
            webChromeClient = WebChromeClient()
            loadUrl(currentUrl)
        }
    }

    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
    }

    BackHandler {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            onBack()
        }
    }

    val loadUrl: (String) -> Unit = { url ->
        currentUrl = url
        webView.loadUrl(url)
    }

    val submitSearch: () -> Unit = {
        focusManager.clearFocus()
        loadUrl(youTubeUrl(query, musicMode))
    }

    val selectMode: (Boolean) -> Unit = { targetMusicMode ->
        if (musicMode != targetMusicMode) {
            musicMode = targetMusicMode
            loadUrl(youTubeUrl(query, targetMusicMode))
        }
    }

    AuroraBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 12.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassIconButton(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            onClick = onBack,
                        )

                        Spacer(Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (musicMode) "YouTube Music" else "YouTube",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = scheme.onBackground,
                            )
                            Text(
                                text = "Search and watch inside Daniels Music",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                text = if (musicMode) {
                                    "Search YouTube Music in app"
                                } else {
                                    "Search YouTube in app"
                                },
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
                                    IconButton(onClick = { query = "" }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Clear search",
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                IconButton(onClick = submitSearch) {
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
                        keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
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

                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PillChip(
                            label = "YouTube",
                            selected = !musicMode,
                            icon = Icons.Rounded.PlayCircle,
                            onClick = { selectMode(false) },
                        )
                        PillChip(
                            label = "YouTube Music",
                            selected = musicMode,
                            icon = Icons.Rounded.PlayCircle,
                            onClick = { selectMode(true) },
                        )
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .navigationBarsPadding(),
            ) {
                AndroidView(
                    factory = { webView },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

private fun youTubeUrl(query: String, musicMode: Boolean): String {
    val trimmed = query.trim()
    return if (musicMode) {
        if (trimmed.isEmpty()) {
            "https://music.youtube.com/"
        } else {
            "https://music.youtube.com/search?q=${Uri.encode(trimmed)}"
        }
    } else {
        if (trimmed.isEmpty()) {
            "https://m.youtube.com/"
        } else {
            "https://m.youtube.com/results?search_query=${Uri.encode(trimmed)}"
        }
    }
}
