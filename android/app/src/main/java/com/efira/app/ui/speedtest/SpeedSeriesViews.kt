package com.efira.app.ui.speedtest

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.efira.app.R
import com.efira.app.speedtest.SpeedOptions
import com.efira.app.speedtest.SpeedResult
import com.efira.app.speedtest.SpeedSeries
import com.efira.app.speedtest.SpeedServer
import com.efira.app.speedtest.SpeedTestState
import com.efira.app.speedtest.SpeedUnit
import com.efira.app.speedtest.repeats
import com.efira.app.ui.components.AppIcon
import com.efira.app.ui.components.pressable
import com.efira.app.ui.settings.SettingsRow
import com.efira.app.ui.settings.StackedRow
import com.efira.app.ui.settings.Text
import com.efira.app.ui.settings.plain
import com.efira.app.ui.statistics.Hairline
import com.efira.app.ui.theme.AppType
import com.efira.app.ui.theme.appColors
import kotlinx.coroutines.delay

/** [SpeedOptions.repeat] with its pause and data limit; [server] may rule repeated tests out. */
@Composable
internal fun RepeatOptions(options: SpeedOptions, server: SpeedServer, onChange: (SpeedOptions) -> Unit) {
    val colors = appColors
    val provider = server.kind.provider?.takeUnless { server.repeats }
    SettingsRow(
        stringResource(R.string.speed_option_repeat),
        plain(if (provider == null) stringResource(R.string.speed_option_repeat_hint) else stringResource(R.string.speed_option_repeat_not, stringResource(provider.label))),
        onClick = { onChange(options.copy(repeat = !options.repeat)) },
        switch = options.repeat,
    )
    AnimatedVisibility(options.repeat, enter = TypedIn, exit = TypedOut) {
        Column {
            Hairline(colors.border.copy(alpha = colors.border.alpha * 0.6f))
            StackedRow(stringResource(R.string.speed_option_pause)) {
                val typed = 1..SpeedOptions.PAUSES_TYPED.last
                NumberChoice(
                    SpeedOptions.PAUSES, options.pause, stringResource(R.string.speed_option_none), typed, TYPED_PAUSE_START,
                    stringResource(R.string.speed_seconds_range, typed.first, typed.last),
                ) { onChange(options.copy(pause = it)) }
            }
            Hairline(colors.border.copy(alpha = colors.border.alpha * 0.6f))
            StackedRow(stringResource(R.string.speed_option_limit)) {
                val typed = 1..SpeedOptions.LIMITS_GB_TYPED.last
                NumberChoice(
                    SpeedOptions.LIMITS_GB, options.limitGb, stringResource(R.string.speed_option_none), typed, SpeedOptions.DEFAULT_LIMIT_GB,
                    stringResource(R.string.speed_option_limit_range, typed.first, typed.last),
                ) { onChange(options.copy(limitGb = it)) }
            }
        }
    }
}

private const val TYPED_PAUSE_START = 10

@Composable
internal fun RepeatLine(options: SpeedOptions, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = appColors
    val text = listOfNotNull(
        stringResource(R.string.speed_repeats),
        options.pause.takeIf { it > 0 }?.let { stringResource(R.string.speed_repeats_pause, it) },
        if (options.limitGb > 0) stringResource(R.string.speed_repeats_limit, options.limitGb) else stringResource(R.string.speed_repeats_no_limit),
    ).joinToString(" · ")
    Row(
        modifier.pressable(onClick, shape = RoundedCornerShape(8.dp), pressedScale = 0.98f).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AppIcon(R.drawable.ic_repeat, tint = colors.mutedForeground, size = 13.dp)
        Text(text, style = AppType.xs, color = colors.mutedForeground, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
    }
}

/** [results]: of this series, newest first. */
@Composable
internal fun SeriesBlock(series: SpeedSeries, state: SpeedTestState, limitGb: Int, results: List<SpeedResult>, unit: SpeedUnit, onOpen: (SpeedResult) -> Unit) {
    val colors = appColors
    Column {
        Hairline(colors.border.copy(alpha = colors.border.alpha * 0.6f))
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val head = when {
                !series.going -> SeriesHead(HeadKind.ENDED, series.tests)
                series.waiting -> SeriesHead(HeadKind.WAITING, until = series.nextAt)
                else -> SeriesHead(HeadKind.TESTING, series.tests + series.failed + 1)
            }
            AnimatedContent(
                head,
                transitionSpec = {
                    (fadeIn(tween(220)) togetherWith fadeOut(tween(160))).using(SizeTransform(clip = false) { _, _ -> tween(220, easing = FastOutSlowInEasing) })
                },
                label = "series head",
            ) { shown ->
                Text(
                    when (shown.kind) {
                        HeadKind.TESTING -> stringResource(R.string.speed_series_test, shown.number)
                        HeadKind.WAITING -> stringResource(R.string.speed_series_next, secondsTo(shown.until))
                        HeadKind.ENDED -> pluralStringResource(R.plurals.speed_series_tests, shown.number, shown.number)
                    },
                    style = AppType.smMedium.copy(fontFeatureSettings = "tnum"),
                    color = colors.foreground,
                    maxLines = 1,
                )
            }
            val elapsed = runMs(series.going, series.startedAt, series.endedAt, SystemClock::elapsedRealtime)
            val moved = bytesText(series.bytes + if (state.testing) state.moved else 0)
            Text(
                listOfNotNull(
                    clock(elapsed),
                    if (series.going && limitGb > 0) stringResource(R.string.script_traffic_of, moved, bytesText(limitGb * 1_000_000_000L)) else stringResource(R.string.script_traffic, moved),
                    series.failed.takeIf { it > 0 }?.let { stringResource(R.string.speed_series_failed, it) },
                ).joinToString(" · "),
                style = AppType.xs.copy(fontFeatureSettings = "tnum"),
                color = colors.mutedForeground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SeriesResults(results, unit, onOpen)
    }
}

private enum class HeadKind { TESTING, WAITING, ENDED }

/** What the block's first line says; equal while only the countdown moves. */
private data class SeriesHead(val kind: HeadKind, val number: Int = 0, val until: Long = 0)

/** Whole seconds to [until] (elapsedRealtime), rounded up. */
@Composable
internal fun secondsTo(until: Long): Int {
    fun left() = ((until - SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)
    var seconds by remember(until) { mutableIntStateOf(left()) }
    LaunchedEffect(until) {
        while (true) {
            seconds = left()
            val ms = until - SystemClock.elapsedRealtime()
            if (ms <= 0) break
            // Wake at the next whole second.
            delay((ms - 1) % 1000 + 1)
        }
    }
    return seconds
}

/** The newest [SERIES_SHOWN]; the one pushed out folds away as the new one unfolds. */
@Composable
private fun SeriesResults(results: List<SpeedResult>, unit: SpeedUnit, onOpen: (SpeedResult) -> Unit) {
    val colors = appColors
    // Already there at the first composition: shown without motion.
    val first = remember { results.take(SERIES_SHOWN).mapTo(HashSet()) { it.at } }
    Column(Modifier.fillMaxWidth()) {
        results.take(SERIES_SHOWN + 1).forEachIndexed { index, result ->
            key(result.at) {
                val shown = remember { MutableTransitionState(result.at in first) }
                shown.targetState = index < SERIES_SHOWN
                AnimatedVisibility(
                    shown,
                    enter = fadeIn(tween(220)) + expandVertically(tween(260, easing = FastOutSlowInEasing), expandFrom = Alignment.Top),
                    exit = fadeOut(tween(160)) + shrinkVertically(tween(260, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Top),
                ) {
                    Column {
                        Hairline(colors.border.copy(alpha = colors.border.alpha * 0.5f))
                        Row(
                            Modifier.fillMaxWidth().pressable({ onOpen(result) }, shape = RoundedCornerShape(0.dp), pressedScale = 1f).padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(timeText(result.at), style = AppType.xs.copy(fontFeatureSettings = "tnum"), color = colors.mutedForeground, maxLines = 1, modifier = Modifier.width(60.dp))
                            Rate(false, result.downBps, unit, Modifier.weight(1f))
                            Rate(true, result.upBps, unit, Modifier.weight(1f))
                            Text(
                                result.pingMs?.let { "${msText(it)} ${stringResource(R.string.speed_ms)}" } ?: "—",
                                style = AppType.xs.copy(fontFeatureSettings = "tnum"), color = colors.mutedForeground, textAlign = TextAlign.End, maxLines = 1,
                                modifier = Modifier.width(56.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

internal const val SERIES_SHOWN = 3
