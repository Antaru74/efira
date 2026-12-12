package com.efira.app.ui.modem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.efira.app.R
import com.efira.app.modem.ModemMonitor
import com.efira.app.modem.qc.MbnConfig
import com.efira.app.modem.qc.MbnState
import com.efira.app.ui.components.ButtonKind
import com.efira.app.ui.components.AppButton
import com.efira.app.ui.components.pressable
import com.efira.app.ui.settings.CardNote
import com.efira.app.ui.statistics.Hairline
import com.efira.app.ui.theme.AppType
import com.efira.app.ui.theme.appColors
import kotlinx.coroutines.launch

/**
 * Carrier configurations (MBN) loaded in the modem's PDC service (Qualcomm, root), with each SIM's current one and the
 * one pending for the next modem start. Switching deactivates the current one, then selects and activates the new
 * one; the modem applies it at once, losing service for a few seconds, and the list is re-read afterwards.
 */
@Composable
internal fun ColumnScope.MbnPart(modem: ModemMonitor, visible: Boolean, slot: Int?) {
    val colors = appColors
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var state by remember { mutableStateOf<MbnState?>(null) }
    var reading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<String?>(null) }

    fun read() {
        if (reading) return
        reading = true
        error = null
        scope.launch {
            runCatching { modem.mbnRead() }.onSuccess { state = it }.onFailure { error = it.message ?: it.javaClass.simpleName }
            reading = false
        }
    }
    LaunchedEffect(visible) { if (visible && state == null) read() }

    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = LocalCapsBottom.current)) {
        CardNote(stringResource(R.string.modem_mbn_note))
        error?.let { Problem(stringResource(R.string.modem_caps_read_failed, it)) }
        done?.let { Text(it, style = AppType.xs, color = colors.mutedForeground, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
        val now = state
        if (now == null) {
            Text(stringResource(if (reading) R.string.modem_caps_reading else R.string.modem_caps_no_answer), style = AppType.sm, color = colors.mutedForeground, modifier = Modifier.padding(16.dp))
            return@Column
        }
        CapsHeading(stringResource(R.string.modem_mbn_in_use))
        for (sim in 0..1) {
            val active = now.byId(now.active[sim])
            val pending = now.byId(now.pending[sim])
            CapsLine(stringResource(R.string.modem_sim, sim + 1), active?.name ?: now.active[sim]?.let { stringResource(R.string.modem_mbn_unknown) } ?: (now.defaultName ?: "—"))
            if (pending != null && pending.id != active?.id) CapsLine("", stringResource(R.string.modem_mbn_pending, pending.name ?: pending.id))
        }
        now.platform?.let { platform -> CapsLine(stringResource(R.string.modem_mbn_platform), platform.where ?: platform.path ?: platform.id) }
        now.autoSelect[slot ?: 0]?.let { bits ->
            val ways = listOfNotNull(
                "ICCID".takeIf { bits and 0x01 != 0 },
                stringResource(R.string.modem_mbn_auto_flex).takeIf { bits and 0x02 != 0 },
                "IMSI".takeIf { bits and 0x04 != 0 },
            )
            CapsLine(
                stringResource(R.string.modem_mbn_auto),
                (if (ways.isEmpty()) stringResource(R.string.modem_mbn_auto_off) else stringResource(R.string.modem_mbn_auto_on, ways.joinToString(", "))) + "  (0x%02X)".format(bits),
            )
        }

        CapsHeading(stringResource(R.string.modem_mbn_loaded, now.software.size))
        // A modem holds a few hundred: sort once per reading.
        val sorted = remember(now) { now.software.sortedWith(compareBy({ it.name.orEmpty().lowercase() }, { it.where.orEmpty() })) }
        for (config in sorted) {
            Hairline(colors.border.copy(alpha = colors.border.alpha * 0.5f))
            val users = (0..1).filter { now.active[it] == config.id }
            MbnRow(config, users, now.pending.filterValues { it == config.id }.keys, opened = open == config.id) {
                open = if (open == config.id) null else config.id
                confirm = null
            }
            AnimatedVisibility(open == config.id, enter = UNFOLD, exit = FOLD) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                    config.path?.let { Text(it, style = AppType.xs, color = colors.mutedForeground) }
                    val facts = listOfNotNull(config.versionText?.let { stringResource(R.string.modem_mbn_version, it) }, config.size?.let { "%.1f KiB".format(it / 1024.0) })
                    if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = AppType.xs, color = colors.mutedForeground, modifier = Modifier.padding(top = 2.dp))
                    if (slot != null && slot !in users) {
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                            val sure = confirm == config.id
                            AppButton(
                                stringResource(if (sure) R.string.modem_mbn_confirm else R.string.modem_mbn_use, slot + 1),
                                {
                                    if (!sure) {
                                        confirm = config.id
                                    } else if (!busy) {
                                        busy = true
                                        done = null
                                        error = null
                                        scope.launch {
                                            val failure = modem.mbnSelect(slot, config.id, config.name)
                                            busy = false
                                            confirm = null
                                            if (failure != null) {
                                                error = failure
                                            } else {
                                                done = context.getString(R.string.modem_mbn_done, config.name ?: config.id)
                                                // The modem reloads for a few seconds before the list is re-read.
                                                kotlinx.coroutines.delay(RELOAD_MS)
                                                open = null
                                                read()
                                            }
                                        }
                                    }
                                },
                                kind = if (sure) ButtonKind.PRIMARY else ButtonKind.OUTLINE, height = 34.dp, enabled = !busy, loading = busy,
                            )
                        }
                        AnimatedVisibility(confirm == config.id, enter = UNFOLD, exit = FOLD) {
                            Text(stringResource(R.string.modem_mbn_warning), style = AppType.xs, color = colors.amber, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.End) {
            AppButton(stringResource(R.string.modem_caps_reread), { read() }, kind = ButtonKind.OUTLINE, height = 34.dp, enabled = !reading && !busy)
        }
    }
}

private const val FOLD_MS = 240
private val UNFOLD = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(FOLD_MS), expandFrom = Alignment.Top) +
    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(FOLD_MS))
private val FOLD = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(FOLD_MS), shrinkTowards = Alignment.Top) +
    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(FOLD_MS))

/** Time the modem needs to load a new configuration before the list is re-read. */
private const val RELOAD_MS = 8_000L

@Composable
private fun MbnRow(config: MbnConfig, users: List<Int>, pending: Set<Int>, opened: Boolean, onClick: () -> Unit) {
    val colors = appColors
    Column(Modifier.fillMaxWidth().pressable(onClick, shape = RectangleShape, pressedScale = 1f).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(config.name ?: config.id.take(12), style = AppType.smMedium, color = if (users.isNotEmpty()) colors.primary else colors.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val marks = users.map { "SIM ${it + 1}" } + pending.map { "SIM ${it + 1} ⟳" }
            if (marks.isNotEmpty()) Text(marks.joinToString("  "), style = AppType.xs, color = colors.primary)
        }
        // The short location hides while the details show the full path.
        config.where?.let { where ->
            AnimatedVisibility(!opened, enter = UNFOLD, exit = FOLD) {
                Text(where, style = AppType.xs, color = colors.mutedForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
