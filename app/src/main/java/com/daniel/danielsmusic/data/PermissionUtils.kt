package com.daniel.danielsmusic.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Returns the runtime permission needed to read audio on this Android version.
 * Android 13 (API 33) introduced READ_MEDIA_AUDIO; older versions use READ_EXTERNAL_STORAGE.
 */
fun audioPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

fun hasAudioPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, audioPermission()) == PackageManager.PERMISSION_GRANTED

fun legacyWritePermission(): String = Manifest.permission.WRITE_EXTERNAL_STORAGE

fun needsLegacyWritePermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
        ContextCompat.checkSelfPermission(context, legacyWritePermission()) !=
        PackageManager.PERMISSION_GRANTED
