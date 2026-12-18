package com.daniel.danielsmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daniel.danielsmusic.data.auth.OtpType
import com.daniel.danielsmusic.data.sync.CloudSyncState
import com.daniel.danielsmusic.data.sync.CloudSyncStatus
import com.daniel.danielsmusic.data.sync.LibraryRestoreUiState
import com.daniel.danielsmusic.data.sync.SyncTrackRow
import com.daniel.danielsmusic.viewmodel.AuthScreen
import com.daniel.danielsmusic.viewmodel.AuthUiState
import java.util.Locale

@Composable
fun AccountScreen(
    authState: AuthUiState,
    syncState: CloudSyncState,
    restoreState: LibraryRestoreUiState,
    downloadedOnlineIds: Set<String>,
    onBack: () -> Unit,
    onOpenSignIn: () -> Unit,
    onOpenSignUp: () -> Unit,
    onOpenForgotPassword: (String) -> Unit,
    onBackToAccount: () -> Unit,
    onBackToSignIn: () -> Unit,
    onSignUp: (String, String, String, String) -> Unit,
    onSignIn: (String, String) -> Unit,
    onRequestEmailCode: (String) -> Unit,
    onVerifyOtp: (String) -> Unit,
    onResendOtp: () -> Unit,
    onRequestPasswordReset: (String) -> Unit,
    onResendPasswordResetOtp: () -> Unit,
    onResetPassword: (String, String, String) -> Unit,
    onClearError: () -> Unit,
    onSignOut: () -> Unit,
    onRetrySync: () -> Unit,
    onRestoreAll: () -> Unit,
    onRestoreTrack: (SyncTrackRow) -> Unit,
    onContinueOffline: (() -> Unit)? = null,
) {
    when (authState.screen) {
        AuthScreen.ACCOUNT -> AccountOverview(
            authState = authState,
            syncState = syncState,
            restoreState = restoreState,
            downloadedOnlineIds = downloadedOnlineIds,
            onBack = onBack,
            onOpenSignIn = onOpenSignIn,
            onOpenSignUp = onOpenSignUp,
            onClearError = onClearError,
            onSignOut = onSignOut,
            onRetrySync = onRetrySync,
            onRestoreAll = onRestoreAll,
            onRestoreTrack = onRestoreTrack,
        )
        AuthScreen.SIGN_IN -> SignInContent(
            authState = authState,
            onBack = onBackToAccount,
            onSignIn = onSignIn,
            onRequestEmailCode = onRequestEmailCode,
            onOpenSignUp = onOpenSignUp,
            onOpenForgotPassword = onOpenForgotPassword,
            onClearError = onClearError,
            onContinueOffline = onContinueOffline,
        )
        AuthScreen.SIGN_UP -> SignUpContent(
            authState = authState,
            onBack = onBackToAccount,
            onSignUp = onSignUp,
            onOpenSignIn = onOpenSignIn,
            onClearError = onClearError,
        )
        AuthScreen.VERIFY_EMAIL, AuthScreen.VERIFY_SIGN_IN_OTP -> VerifyCodeContent(
            authState = authState,
            onBack = onBackToAccount,
            onVerifyOtp = onVerifyOtp,
            onResendOtp = onResendOtp,
            onClearError = onClearError,
        )
        AuthScreen.FORGOT_PASSWORD -> ForgotPasswordContent(
            authState = authState,
            onBack = onBackToSignIn,
            onRequestPasswordReset = onRequestPasswordReset,
            onClearError = onClearError,
        )
        AuthScreen.RESET_PASSWORD -> ResetPasswordContent(
            authState = authState,
            onBack = onBackToSignIn,
            onResendPasswordResetOtp = onResendPasswordResetOtp,
            onResetPassword = onResetPassword,
            onUseDifferentEmail = { onOpenForgotPassword("") },
            onClearError = onClearError,
        )
    }
}

@Composable
private fun AccountTopBar(
    title: String,
    onBack: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            GlassIconButton(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                onClick = onBack,
                size = 40.dp,
            )
            Spacer(Modifier.width(12.dp))
        } else {
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AccountOverview(
    authState: AuthUiState,
    syncState: CloudSyncState,
    restoreState: LibraryRestoreUiState,
    downloadedOnlineIds: Set<String>,
    onBack: () -> Unit,
    onOpenSignIn: () -> Unit,
    onOpenSignUp: () -> Unit,
    onClearError: () -> Unit,
    onSignOut: () -> Unit,
    onRetrySync: () -> Unit,
    onRestoreAll: () -> Unit,
    onRestoreTrack: (SyncTrackRow) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    AuroraBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = { AccountTopBar(title = "Account", onBack = onBack) },
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!authState.errorMessage.isNullOrBlank() ||
                    !authState.infoMessage.isNullOrBlank()
                ) {
                    item(key = "account-messages") {
                        StatusMessages(
                            errorMessage = authState.errorMessage,
                            infoMessage = authState.infoMessage,
                        )
                    }
                }

                if (!authState.configured) {
                    item(key = "account-not-configured") {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(20.dp),
                        ) {
                            GradientTile(
                                icon = Icons.Rounded.Person,
                                size = 52.dp,
                                colors = BrandColors.Orchid,
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = "Account isn't configured",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = scheme.onSurface,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "This build doesn't have NEON_AUTH_URL set, so sign-in and " +
                                    "cloud sync aren't available. Local playback still works offline.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                } else if (!authState.initialized) {
                    item(key = "account-loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = BrandColors.Violet)
                        }
                    }
                } else {
                    val user = authState.user
                    if (user == null) {
                        item(key = "account-signed-out") {
                            GlassCard(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(20.dp),
                            ) {
                                GradientTile(
                                    icon = Icons.Rounded.Person,
                                    size = 54.dp,
                                    colors = BrandColors.Button,
                                )
                                Spacer(Modifier.height(16.dp))
                                Text(
                                    text = "Your music, everywhere",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = scheme.onSurface,
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = "Sign in to sync favorites, playlists, and downloads " +
                                        "across your devices. Daniels Music still works offline " +
                                        "and signed out.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(18.dp))
                                GradientButton(
                                    text = if (authState.isBusy) "Signing in..." else "Sign in",
                                    onClick = onOpenSignIn,
                                    enabled = !authState.isBusy,
                                    icon = Icons.Rounded.Person,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(8.dp))
                                TextButton(
                                    onClick = onOpenSignUp,
                                    enabled = !authState.isBusy,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Create an account")
                                }
                            }
                        }
                    } else {
                        item(key = "account-profile") {
                            ProfileCard(authState)
                        }
                        item(key = "account-sync") {
                            SyncStatusCard(
                                syncState = syncState,
                                onRetrySync = onRetrySync,
                            )
                        }
                        if (syncState.status != CloudSyncStatus.NOT_CONFIGURED) {
                            item(key = "account-restore") {
                                RestoreLibraryCard(
                                    syncState = syncState,
                                    restoreState = restoreState,
                                    downloadedOnlineIds = downloadedOnlineIds,
                                    onRestoreAll = onRestoreAll,
                                    onRestoreTrack = onRestoreTrack,
                                )
                            }
                        }
                        item(key = "account-sign-out") {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                TextButton(
                                    onClick = {
                                        onClearError()
                                        onSignOut()
                                    },
                                    enabled = !authState.isBusy,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Logout,
                                        contentDescription = null,
                                        tint = scheme.error,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (authState.isBusy) "Signing out..." else "Sign out",
                                        color = scheme.error,
                                    )
                                }
                                Text(
                                    text = "Signing out keeps your local library on this device.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileCard(authState: AuthUiState) {
    val user = authState.user ?: return
    val scheme = MaterialTheme.colorScheme
    val displayName = user.name.ifBlank { "Daniels Music listener" }
    val initials = computeInitials(displayName.ifBlank { user.email })
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(brandBrush(BrandColors.Button)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initials,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = user.email,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = if (user.emailVerified) BrandColors.Teal else BrandColors.Amber,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (user.emailVerified) {
                            "Email verified"
                        } else {
                            "Email verification pending"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (user.emailVerified) BrandColors.Teal else BrandColors.Amber,
                    )
                }
            }
        }
    }
}

private fun computeInitials(value: String): String {
    val words = value.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    return when {
        words.isEmpty() -> "DM"
        words.size == 1 -> words.first().take(2).uppercase(Locale.ROOT)
        else -> (words.first().take(1) + words[1].take(1)).uppercase(Locale.ROOT)
    }
}

@Composable
private fun SyncStatusCard(
    syncState: CloudSyncState,
    onRetrySync: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(18.dp),
    ) {
        SectionLabel(
            title = "Cloud sync",
            trailing = if (syncState.pendingCount > 0) {
                {
                    Text(
                        text = "${syncState.pendingCount} pending",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            } else {
                null
            },
        )
        Spacer(Modifier.height(10.dp))
        when (syncState.status) {
            CloudSyncStatus.SYNCING -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = BrandColors.Violet,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Syncing your library...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
            CloudSyncStatus.SYNCED -> {
                StatusLine(
                    icon = Icons.Rounded.Check,
                    text = "Everything is synced",
                    color = BrandColors.Teal,
                )
            }
            CloudSyncStatus.FAILED -> {
                StatusLine(
                    icon = Icons.Rounded.ErrorOutline,
                    text = syncState.statusMessage ?: "Sync failed, will retry",
                    color = scheme.error,
                )
                TextButton(onClick = onRetrySync) {
                    Icon(
                        imageVector = Icons.Rounded.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Retry now")
                }
            }
            CloudSyncStatus.NOT_CONFIGURED -> {
                Text(
                    text = syncState.statusMessage
                        ?: "Cloud sync isn't configured in this build.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            CloudSyncStatus.IDLE -> {
                Text(
                    text = "Waiting to sync your library.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatusLine(
    icon: ImageVector,
    text: String,
    color: Color,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = color,
        )
    }
}

@Composable
private fun RestoreLibraryCard(
    syncState: CloudSyncState,
    restoreState: LibraryRestoreUiState,
    downloadedOnlineIds: Set<String>,
    onRestoreAll: () -> Unit,
    onRestoreTrack: (SyncTrackRow) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val downloads = syncState.remoteDownloads
    val missing = downloads.filterNot { row -> row.trackId in downloadedOnlineIds }
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(18.dp),
    ) {
        SectionLabel(title = "Restore your library")
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Synced downloads are metadata only. Restore them here to download the " +
                "audio again on this device.",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        if (downloads.isEmpty()) {
            val emptyMessage = when (syncState.status) {
                CloudSyncStatus.SYNCING -> "Loading synced downloads..."
                CloudSyncStatus.FAILED ->
                    "Couldn't load synced downloads yet. They'll appear after sync retries."
                else -> "No synced downloads yet."
            }
            Text(
                text = emptyMessage,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        } else {
            if (missing.isEmpty()) {
                StatusLine(
                    icon = Icons.Rounded.Check,
                    text = "All ${downloads.size} synced downloads are on this device",
                    color = BrandColors.Teal,
                )
            } else {
                Text(
                    text = "${missing.size} of ${downloads.size} synced downloads " +
                        "are not on this device",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                GradientButton(
                    text = if (restoreState.isRestoring) {
                        "Restoring..."
                    } else {
                        "Restore all"
                    },
                    onClick = onRestoreAll,
                    enabled = !restoreState.isRestoring,
                    icon = Icons.Rounded.Download,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                downloads.forEach { row ->
                    RestoreDownloadRow(
                        row = row,
                        isDownloaded = row.trackId in downloadedOnlineIds,
                        progress = restoreState.progress[row.trackId],
                        error = restoreState.errors[row.trackId],
                        enabled = !restoreState.isRestoring,
                        onRestore = { onRestoreTrack(row) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RestoreDownloadRow(
    row: SyncTrackRow,
    isDownloaded: Boolean,
    progress: Float?,
    error: String?,
    enabled: Boolean,
    onRestore: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.surfaceContainer.copy(alpha = 0.55f))
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GradientTile(
                icon = Icons.Rounded.Download,
                size = 38.dp,
                shape = RoundedCornerShape(12.dp),
                colors = BrandColors.Lagoon,
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = row.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when {
                    isDownloaded -> {
                        Spacer(Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = BrandColors.Teal,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "On this device",
                                style = MaterialTheme.typography.labelSmall,
                                color = BrandColors.Teal,
                            )
                        }
                    }
                    progress != null -> {
                        Spacer(Modifier.height(6.dp))
                        val clamped = progress.coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { clamped },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50)),
                            color = BrandColors.Teal,
                            trackColor = scheme.surfaceContainerHighest.copy(alpha = 0.7f),
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "${(clamped * 100).toInt().coerceIn(0, 100)}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    error != null -> {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "Couldn't restore: $error",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            if (progress != null && !isDownloaded) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.5.dp,
                    color = BrandColors.Teal,
                )
            } else if (!isDownloaded) {
                TextButton(
                    onClick = onRestore,
                    enabled = enabled,
                ) {
                    Text(if (error != null) "Retry" else "Download")
                }
            }
        }
    }
}

@Composable
private fun StatusMessages(
    errorMessage: String?,
    infoMessage: String?,
) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!errorMessage.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.error.copy(alpha = 0.12f))
                    .padding(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = scheme.error,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.error,
                )
            }
        }
        if (!infoMessage.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(BrandColors.Teal.copy(alpha = 0.14f))
                    .padding(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = BrandColors.Teal,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = infoMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun AuthFormPage(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    showBack: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    AuroraBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                AccountTopBar(
                    title = title,
                    onBack = if (showBack) onBack else null,
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )
                content()
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun SignUpContent(
    authState: AuthUiState,
    onBack: () -> Unit,
    onSignUp: (String, String, String, String) -> Unit,
    onOpenSignIn: () -> Unit,
    onClearError: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    val busy = authState.isBusy
    AuthFormPage(
        title = "Create account",
        subtitle = "Create your Daniels Music account. We'll email a 6-digit code to verify it.",
        onBack = onBack,
    ) {
        StatusMessages(authState.errorMessage, authState.infoMessage)
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(18.dp),
        ) {
            AuthTextField(
                value = name,
                onValueChange = {
                    name = it
                    onClearError()
                },
                label = "Name",
                leadingIcon = Icons.Rounded.Person,
                keyboardType = KeyboardType.Text,
                enabled = !busy,
            )
            Spacer(Modifier.height(12.dp))
            AuthTextField(
                value = email,
                onValueChange = {
                    email = it
                    onClearError()
                },
                label = "Email",
                leadingIcon = Icons.Rounded.Email,
                keyboardType = KeyboardType.Email,
                enabled = !busy,
            )
            Spacer(Modifier.height(12.dp))
            AuthTextField(
                value = password,
                onValueChange = {
                    password = it
                    onClearError()
                },
                label = "Password",
                leadingIcon = Icons.Rounded.Lock,
                keyboardType = KeyboardType.Password,
                enabled = !busy,
                visualTransformation = if (showPassword) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            imageVector = if (showPassword) {
                                Icons.Rounded.VisibilityOff
                            } else {
                                Icons.Rounded.Visibility
                            },
                            contentDescription = if (showPassword) {
                                "Hide password"
                            } else {
                                "Show password"
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                },
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Use at least 8 characters.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(12.dp))
            AuthTextField(
                value = confirmPassword,
                onValueChange = {
                    confirmPassword = it
                    onClearError()
                },
                label = "Confirm password",
                leadingIcon = Icons.Rounded.Lock,
                keyboardType = KeyboardType.Password,
                enabled = !busy,
                visualTransformation = if (showPassword) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
            )
            Spacer(Modifier.height(16.dp))
            GradientButton(
                text = if (busy) "Creating account..." else "Create account",
                onClick = { onSignUp(name, email, password, confirmPassword) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Already have an account?",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onOpenSignIn, enabled = !busy) {
                Text("Sign in")
            }
        }
    }
}

@Composable
private fun SignInContent(
    authState: AuthUiState,
    onBack: () -> Unit,
    onSignIn: (String, String) -> Unit,
    onRequestEmailCode: (String) -> Unit,
    onOpenSignUp: () -> Unit,
    onOpenForgotPassword: (String) -> Unit,
    onClearError: () -> Unit,
    onContinueOffline: (() -> Unit)? = null,
) {
    var useEmailCode by rememberSaveable { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf(authState.suggestedEmail.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    val busy = authState.isBusy
    AuthFormPage(
        title = "Sign in",
        subtitle = "Sign in to sync your favorites, playlists, and downloads across devices.",
        onBack = onBack,
        showBack = onContinueOffline == null,
    ) {
        StatusMessages(authState.errorMessage, authState.infoMessage)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillChip(
                label = "Password",
                selected = !useEmailCode,
                onClick = {
                    if (useEmailCode) {
                        useEmailCode = false
                        onClearError()
                    }
                },
            )
            PillChip(
                label = "Email me a code",
                selected = useEmailCode,
                onClick = {
                    if (!useEmailCode) {
                        useEmailCode = true
                        onClearError()
                    }
                },
            )
        }
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(18.dp),
        ) {
            AuthTextField(
                value = email,
                onValueChange = {
                    email = it
                    onClearError()
                },
                label = "Email",
                leadingIcon = Icons.Rounded.Email,
                keyboardType = KeyboardType.Email,
                enabled = !busy,
            )
            if (!useEmailCode) {
                Spacer(Modifier.height(12.dp))
                AuthTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        onClearError()
                    },
                    label = "Password",
                    leadingIcon = Icons.Rounded.Lock,
                    keyboardType = KeyboardType.Password,
                    enabled = !busy,
                    visualTransformation = if (showPassword) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) {
                                    Icons.Rounded.VisibilityOff
                                } else {
                                    Icons.Rounded.Visibility
                                },
                                contentDescription = if (showPassword) {
                                    "Hide password"
                                } else {
                                    "Show password"
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                )
            }
            Spacer(Modifier.height(16.dp))
            if (useEmailCode) {
                GradientButton(
                    text = if (busy) "Sending code..." else "Email me a code",
                    onClick = { onRequestEmailCode(email) },
                    enabled = !busy,
                    icon = Icons.Rounded.Email,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                GradientButton(
                    text = if (busy) "Signing in..." else "Sign in",
                    onClick = { onSignIn(email, password) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                TextButton(
                    onClick = { onOpenForgotPassword(email) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Forgot password?")
                }
            }
        }
        if (useEmailCode) {
            Text(
                text = "We'll email you a 6-digit code. No password needed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "New to Daniels Music?",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onOpenSignUp, enabled = !busy) {
                Text("Create account")
            }
        }
        if (onContinueOffline != null) {
            Spacer(Modifier.height(2.dp))
            TextButton(
                onClick = onContinueOffline,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Continue without an account")
            }
            Text(
                text = "Your local library still works offline. You can sign in later from the menu.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun VerifyCodeContent(
    authState: AuthUiState,
    onBack: () -> Unit,
    onVerifyOtp: (String) -> Unit,
    onResendOtp: () -> Unit,
    onClearError: () -> Unit,
) {
    var code by rememberSaveable { mutableStateOf("") }
    val pending = authState.pendingVerification
    val isSignInCode = authState.screen == AuthScreen.VERIFY_SIGN_IN_OTP ||
        pending?.purpose == OtpType.SIGN_IN
    val busy = authState.isBusy
    AuthFormPage(
        title = if (isSignInCode) "Check your email" else "Verify your email",
        subtitle = "Enter the 6-digit code sent to ${pending?.email ?: "your email"}.",
        onBack = onBack,
    ) {
        StatusMessages(authState.errorMessage, authState.infoMessage)
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(18.dp),
        ) {
            AuthTextField(
                value = code,
                onValueChange = { raw ->
                    code = raw.filter { char -> char.isDigit() }.take(6)
                    onClearError()
                },
                label = "6-digit code",
                leadingIcon = Icons.Rounded.Lock,
                keyboardType = KeyboardType.NumberPassword,
                enabled = !busy,
                textStyle = MaterialTheme.typography.headlineSmall.copy(
                    letterSpacing = 8.sp,
                    textAlign = TextAlign.Center,
                ),
            )
            Spacer(Modifier.height(16.dp))
            GradientButton(
                text = when {
                    busy -> "Verifying..."
                    isSignInCode -> "Verify & sign in"
                    else -> "Verify email"
                },
                onClick = { onVerifyOtp(code) },
                enabled = !busy && pending != null,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            TextButton(
                onClick = onResendOtp,
                enabled = !busy && pending != null && authState.cooldownSeconds == 0,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (authState.cooldownSeconds > 0) {
                        "Resend code in ${authState.cooldownSeconds}s"
                    } else {
                        "Resend code"
                    },
                )
            }
        }
        if (pending == null) {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
            ) {
                Text(
                    text = "Verification details are no longer available. Go back and try again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        TextButton(
            onClick = onBack,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Use a different email")
        }
    }
}

@Composable
private fun ForgotPasswordContent(
    authState: AuthUiState,
    onBack: () -> Unit,
    onRequestPasswordReset: (String) -> Unit,
    onClearError: () -> Unit,
) {
    var email by rememberSaveable { mutableStateOf(authState.suggestedEmail.orEmpty()) }
    val busy = authState.isBusy
    AuthFormPage(
        title = "Reset password",
        subtitle = "Enter your account email and we'll send a 6-digit code to reset your password.",
        onBack = onBack,
    ) {
        StatusMessages(authState.errorMessage, authState.infoMessage)
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(18.dp),
        ) {
            AuthTextField(
                value = email,
                onValueChange = {
                    email = it
                    onClearError()
                },
                label = "Email",
                leadingIcon = Icons.Rounded.Email,
                keyboardType = KeyboardType.Email,
                enabled = !busy,
            )
            Spacer(Modifier.height(16.dp))
            GradientButton(
                text = if (busy) "Sending code..." else "Send reset code",
                onClick = { onRequestPasswordReset(email) },
                enabled = !busy,
                icon = Icons.Rounded.Email,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(
            text = "If an account exists for that email, you'll receive a 6-digit code. " +
                "The code expires after 5 minutes.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = onBack,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Back to sign in")
        }
    }
}

@Composable
private fun ResetPasswordContent(
    authState: AuthUiState,
    onBack: () -> Unit,
    onResendPasswordResetOtp: () -> Unit,
    onResetPassword: (String, String, String) -> Unit,
    onUseDifferentEmail: () -> Unit,
    onClearError: () -> Unit,
) {
    var code by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    val pending = authState.pendingPasswordReset
    val busy = authState.isBusy
    val passwordTransformation = if (showPassword) {
        VisualTransformation.None
    } else {
        PasswordVisualTransformation()
    }
    AuthFormPage(
        title = "Choose a new password",
        subtitle = "Enter the 6-digit code sent to ${pending?.email ?: "your email"} and choose a new password.",
        onBack = onBack,
    ) {
        StatusMessages(authState.errorMessage, authState.infoMessage)
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(18.dp),
        ) {
            AuthTextField(
                value = code,
                onValueChange = { raw ->
                    code = raw.filter { char -> char.isDigit() }.take(6)
                    onClearError()
                },
                label = "6-digit reset code",
                leadingIcon = Icons.Rounded.Lock,
                keyboardType = KeyboardType.NumberPassword,
                enabled = !busy,
                textStyle = MaterialTheme.typography.headlineSmall.copy(
                    letterSpacing = 8.sp,
                    textAlign = TextAlign.Center,
                ),
            )
            Spacer(Modifier.height(12.dp))
            AuthTextField(
                value = password,
                onValueChange = {
                    password = it
                    onClearError()
                },
                label = "New password",
                leadingIcon = Icons.Rounded.Lock,
                keyboardType = KeyboardType.Password,
                enabled = !busy,
                visualTransformation = passwordTransformation,
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            imageVector = if (showPassword) {
                                Icons.Rounded.VisibilityOff
                            } else {
                                Icons.Rounded.Visibility
                            },
                            contentDescription = if (showPassword) {
                                "Hide password"
                            } else {
                                "Show password"
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                },
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Use at least 8 characters.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(12.dp))
            AuthTextField(
                value = confirmPassword,
                onValueChange = {
                    confirmPassword = it
                    onClearError()
                },
                label = "Confirm new password",
                leadingIcon = Icons.Rounded.Lock,
                keyboardType = KeyboardType.Password,
                enabled = !busy,
                visualTransformation = passwordTransformation,
            )
            Spacer(Modifier.height(16.dp))
            GradientButton(
                text = if (busy) "Updating password..." else "Update password",
                onClick = { onResetPassword(code, password, confirmPassword) },
                enabled = !busy && pending != null,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            TextButton(
                onClick = onResendPasswordResetOtp,
                enabled = !busy && pending != null && authState.cooldownSeconds == 0,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (authState.cooldownSeconds > 0) {
                        "Resend code in ${authState.cooldownSeconds}s"
                    } else {
                        "Resend code"
                    },
                )
            }
        }
        if (pending == null) {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
            ) {
                Text(
                    text = "Reset details are no longer available. Start again from sign in.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        TextButton(
            onClick = onUseDifferentEmail,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Use a different email")
        }
    }
}

@Composable
private fun AuthTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    leadingIcon: ImageVector,
    keyboardType: KeyboardType,
    enabled: Boolean,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: (@Composable () -> Unit)? = null,
    textStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        leadingIcon = {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        },
        trailingIcon = trailingIcon,
        singleLine = true,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = visualTransformation,
        textStyle = textStyle,
    )
}
