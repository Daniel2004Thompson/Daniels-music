package com.daniel.danielsmusic

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daniel.danielsmusic.data.ThemeMode
import com.daniel.danielsmusic.ui.DanielsMusicApp
import com.daniel.danielsmusic.ui.DanielsMusicTheme
import com.daniel.danielsmusic.ui.SplashScreen
import com.daniel.danielsmusic.viewmodel.AuthViewModel
import com.daniel.danielsmusic.viewmodel.MusicViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: MusicViewModel by viewModels()
    private val authViewModel: AuthViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        setContent {
            // Show the branded splash on fresh launches only, so rotating the
            // device does not replay it.
            var showSplash by rememberSaveable {
                mutableStateOf(savedInstanceState == null)
            }

            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
            val dynamicColor by viewModel.dynamicColor.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }

            LaunchedEffect(darkTheme, showSplash) {
                // Keep light status-bar icons on the dark splash screen even
                // when the app is set to the light theme.
                val useLightBars = !darkTheme && !showSplash
                enableEdgeToEdge(
                    statusBarStyle = if (useLightBars) {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (useLightBars) {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    },
                )
            }

            DanielsMusicTheme(
                darkTheme = darkTheme,
                dynamicColor = dynamicColor,
            ) {
                if (showSplash) {
                    SplashScreen(onFinished = { showSplash = false })
                } else {
                    DanielsMusicApp(
                        viewModel = viewModel,
                        authViewModel = authViewModel,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermission()
    }
}
