package com.efira.app.ui.modem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.efira.app.R
import com.efira.app.core.Settings
import com.efira.app.ui.components.AppIcon
import com.efira.app.ui.components.GlassBox
import com.efira.app.ui.components.pressable
import com.efira.app.ui.theme.AppType
import com.efira.app.ui.theme.appColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** One-time hint for the first tap that hides the floating bar, on the modem pages or on the map. */
@Stable
internal class BarHint(private val settings: Settings) {
    var shown by mutableStateOf(false)
        private set

    /** Call when a tap hid the bar, not when the app hid it itself. */
    fun barHidden() {
        if (settings.modemBarHintShown.value) return
        settings.modemBarHintShown.set(true)
        shown = true
    }

    fun close() {
        shown = false
    }
}

/** [barAway]: the bar is still hidden; the hint goes with its return, or by itself after [HINT_MS]. */
@Composable
internal fun BarHintView(hint: BarHint, barAway: Boolean, modifier: Modifier = Modifier, onShowBar: () -> Unit) {
    val accessibility = LocalAccessibilityManager.current
    val away by rememberUpdatedState(barAway)
    LaunchedEffect(hint.shown) {
        if (!hint.shown) return@LaunchedEffect
        // The bar's state is collected from a flow and can come a frame after the tap.
        snapshotFlow { away }.first { it }
        val time = accessibility?.calculateRecommendedTimeoutMillis(HINT_MS, containsText = true, containsControls = true) ?: HINT_MS
        withTimeoutOrNull(time) { snapshotFlow { away }.first { !it } }
        hint.close()
    }
    AnimatedVisibility(
        hint.shown && barAway,
        modifier,
        enter = fadeIn(tween(220, easing = HintEase)) + scaleIn(tween(260, easing = HintEase), initialScale = 0.92f),
        exit = fadeOut(tween(160, easing = HintEase)) + scaleOut(tween(160, easing = HintEase), targetScale = 0.96f),
    ) {
        val colors = appColors
        // The padding is room for the shadow: a fading layer clips to its bounds.
        GlassBox(colors.glassPanel, HINT_SHAPE, Modifier.padding(16.dp), shadow = 12.dp) {
            Row(
                Modifier
                    .pressable(onShowBar, shape = HINT_SHAPE, pressedScale = 1f)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(start = 14.dp, end = 18.dp, top = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(R.drawable.ic_tap, tint = colors.mutedForeground, size = 22.dp)
                Column {
                    Text(stringResource(R.string.modem_bar_hint_title), style = AppType.smSemibold, color = colors.foreground)
                    Text(stringResource(R.string.modem_bar_hint), style = AppType.xs, color = colors.mutedForeground)
                }
            }
        }
    }
}

private val HINT_SHAPE = RoundedCornerShape(18.dp)
private const val HINT_MS = 6000L
private val HintEase = CubicBezierEasing(0f, 0f, 0.2f, 1f)
