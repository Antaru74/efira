package com.efira.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.efira.app.EfiraApp
import com.efira.app.core.ThemeMode
import com.efira.app.ui.main.MainScreen
import com.efira.app.ui.modem.CrashNotice
import com.efira.app.ui.settings.LocalThemeFade
import com.efira.app.ui.settings.ThemeFade
import com.efira.app.ui.settings.ThemeFadeLayer
import com.efira.app.ui.theme.AppTheme
import com.efira.app.ui.theme.appColors
import kotlinx.coroutines.flow.first

/**
 * UI root: the theme, the app's screen, and the old screen fading out over it after a theme switch.
 * `onBars(darkContent)` tells the activity which status bar icon colour suits the content under them. [launched]: the
 * launch screen is gone.
 */
@Composable
fun AppRoot(services: EfiraApp.Services, launched: Boolean, onBars: (darkContent: Boolean) -> Unit, onReady: () -> Unit) {
    val mode by services.settings.theme.collectAsStateWithLifecycle()
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    // Set by MainScreen: whether the content under the status bar is dark.
    var mapDark by remember { mutableStateOf(dark) }

    // A theme change fades out a snapshot of the old screen.
    val scope = rememberCoroutineScope()
    val themeFade = remember { ThemeFade(scope) }

    LaunchedEffect(Unit) { onReady() }
    // Switch the status bar icons halfway through the theme fade; before that the old screen dominates under them.
    LaunchedEffect(mapDark) {
        snapshotFlow { themeFade.oldSeen }.first { !it }
        onBars(mapDark)
    }

    AppTheme(mode) {
        Box(Modifier.fillMaxSize().background(appColors.background)) {
            CompositionLocalProvider(LocalThemeFade provides themeFade) {
                MainScreen(services, dark) { mapDark = it }
            }
            ThemeFadeLayer(themeFade, dark)
        }
        if (launched) CrashNotice(services)
    }
}
