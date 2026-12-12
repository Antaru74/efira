package com.efira.app.modem

import android.content.Context
import com.efira.app.modem.qc.lteBandForEarfcn
import com.efira.app.modem.qc.nrBandForArfcn
import com.efira.app.modem.qc.wcdmaBandForUarfcn

/**
 * Bands this phone has been on (serving cells, carriers and measured neighbours from every reading and scan), kept
 * across runs. Without root Android doesn't say which bands the modem supports (the radio HAL accepts any band of the
 * standard), but a measured cell is on a supported band, so band lists put these first ([BandGroups]).
 */
class SeenBands(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    private var known: Map<BandFamily, Set<Int>> = FAMILIES.associateWith { family ->
        prefs.getString(family.name, null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.toSet().orEmpty()
    }

    fun of(family: BandFamily): Set<Int> = known[family].orEmpty()

    fun add(cells: Collection<RadioCell>) {
        if (cells.isEmpty()) return
        val found = cells.mapNotNull(::bandOf).filter { (family, band) -> band !in of(family) }
        if (found.isEmpty()) return
        synchronized(this) {
            val next = known.toMutableMap()
            for ((family, band) in found) next[family] = next[family].orEmpty() + band
            if (next == known) return
            known = next
            prefs.edit().apply { for ((family, bands) in next) putString(family.name, bands.sorted().joinToString(",")) }.apply()
        }
    }

    companion object {
        private const val PREFS = "seen_bands"
        private val FAMILIES = listOf(BandFamily.LTE, BandFamily.NR, BandFamily.WCDMA, BandFamily.GSM)

        /** A cell's band number (GSM by MHz: 850, 900, 1800, 1900); null if the cell doesn't give one. */
        fun bandOf(cell: RadioCell): Pair<BandFamily, Int>? {
            val arfcn = cell.arfcn
            return when (cell.rat) {
                // An EARFCN maps to one band; the cell's band is used only without a channel.
                Rat.LTE -> (arfcn?.let(::lteBandForEarfcn) ?: cell.band)?.let { BandFamily.LTE to it }
                // NR bands overlap (n78 inside n77, n1 inside n65): take the most deployed band holding the channel.
                Rat.NR -> (arfcn?.let { nrBandForArfcn(it.toLong()) } ?: cell.band)?.let { BandFamily.NR to it }
                Rat.WCDMA -> (arfcn?.let(::wcdmaBandForUarfcn) ?: cell.band)?.let { BandFamily.WCDMA to it }
                Rat.GSM -> (gsmBand(arfcn, cell.mcc) ?: cell.band?.takeIf { it in GSM_BANDS })?.let { BandFamily.GSM to it }
            }
        }

        private val GSM_BANDS = setOf(850, 900, 1800, 1900)

        /** TS 45.005 §2: 512–810 is PCS 1900 in the Americas (MCC 3xx), DCS 1800 elsewhere. */
        private fun gsmBand(arfcn: Int?, mcc: String?): Int? = when (arfcn) {
            null -> null
            in 0..124, in 955..1023 -> 900
            in 128..251 -> 850
            in 512..810 -> if (mcc?.startsWith("3") == true) 1900 else 1800
            in 811..885 -> 1800
            else -> null
        }
    }
}
