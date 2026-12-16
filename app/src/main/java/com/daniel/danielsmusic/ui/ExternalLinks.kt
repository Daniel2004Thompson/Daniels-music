package com.daniel.danielsmusic.ui

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Opens only HTTPS links; plain HTTP links are upgraded before leaving the app. */
internal fun openExternalUrl(context: Context, url: String?) {
    val value = url?.trim().orEmpty()
    val secureUrl = when {
        value.startsWith("https://", ignoreCase = true) -> value
        value.startsWith("http://", ignoreCase = true) -> "https://" + value.substring(7)
        else -> return
    }
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(secureUrl)))
    }
}
