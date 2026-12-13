package com.efira.app.ui.modem

import android.content.Context
import com.efira.app.modem.CellRole
import com.efira.app.modem.PlmnNames
import com.efira.app.modem.Reading
import com.efira.app.modem.asn1.CapabilityCombos
import com.efira.app.modem.log.ModemSession
import com.efira.app.modem.qc.CaComboSet
import com.efira.app.modem.qc.L3Message

/**
 * The phone a UE Capability Information went from, as its log describes it, and the network it went to: the serving
 * cell's MCC and MNC (null if no reading names them).
 */
internal class CapabilityOrigin(val device: String, val baseband: String, val mcc: String?, val mnc: String?)

/**
 * [CapabilityOrigin] of a message sent at [at] by the SIM in [slot]. The serving network is the reading's at that
 * moment, else the first one after it that names a network, up to [PLMN_AFTER_MS] later: the capability goes out while
 * the phone registers, and readings name the network only once it has. Blocking: unpacks up to one reading a second.
 */
internal fun capabilityOrigin(session: ModemSession, slot: Int, at: Long): CapabilityOrigin {
    val serving = (0..PLMN_AFTER_MS step 1_000L).asSequence().mapNotNull { after ->
        (session.readingAt(at + after).first as? Reading.Cells)?.snapshot?.sims?.firstOrNull { it.slot == slot }?.cells
            ?.firstOrNull { it.role == CellRole.PRIMARY && !it.mcc.isNullOrEmpty() && !it.mnc.isNullOrEmpty() }
    }.firstOrNull()
    // Android's baseband version repeats itself on some phones ("MPSS…,MPSS…").
    val baseband = session.meta.baseband.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).distinct().joinToString(", ")
    return CapabilityOrigin(session.meta.device, baseband, serving?.mcc, serving?.mnc)
}

private const val PLMN_AFTER_MS = 60_000L

/**
 * A UE Capability Information's combinations as ComboShareSheet shares them: the lists, and where they went (without
 * [origin], this phone and an unknown network). Blocking: loads the network names.
 */
internal fun capabilityShare(context: Context, app: String, message: L3Message, overview: CapabilityCombos.Overview, origin: CapabilityOrigin?): Pair<CaComboSet, ComboSource> {
    val set = CaComboSet(overview.lte, overview.endc, overview.nrca, null, null, emptySet(), message.at, emptyList())
    val mcc = origin?.mcc
    val mnc = origin?.mnc
    val network = if (mcc == null || mnc == null) "" else PlmnNames.of(context).network(mcc, mnc)?.let { "$it ($mcc $mnc)" } ?: "$mcc $mnc"
    val asked = listOf(overview.requestedLte.joinToString(" ") { "B$it" }, overview.requestedNr.joinToString(" ") { "n$it" }).filter { it.isNotEmpty() }.joinToString(" ")
    val device = origin?.device ?: "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
    val source = ComboSource(app, device, origin?.baseband.orEmpty(), message.at, message.name, sent = ComboSent(network, asked))
    return set to source
}
