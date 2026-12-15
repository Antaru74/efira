package com.efira.app.modem.sec

import com.efira.app.modem.CellLock
import com.efira.app.modem.ModemJournal
import java.io.IOException

/**
 * NR SA cell or channel lock through NV, on a Pixel: the modem keeps to the SSB ARFCN of `!NRRRC.NR_FIXED_ARFCN` (u32;
 * 0 is no lock) and, unless all its bits are set, the PCI of `!NRRRM.NR_FIXED_PCID` (u32). `!NRRRC.NR_FIXED_SCS` is
 * left "any" (0xFF) and `!NRRRM.NR_FIXED_ARFCN_PCID_SKIP_SCELL_MR` off. These hold what the menu's "NR SA Cell Locking"
 * form writes (its "nothing", channel 0 and PCI −1, is their unlocked value). Read at the modem's start, so a change
 * applies after a modem restart. Seen on an Exynos 5400: the lock holds under load, and the modem takes no SCells. SIM 2
 * has the items with `_DS`.
 *
 * Writes go through [ShannonNv], which journals each element's value before the app's first write.
 */
internal class NvNrLock(private val nv: ShannonNv) {
    /** The lock read from NV; [lock] null: none. */
    class Held(val lock: CellLock?)

    /** The SIM's lock; null when the firmware lacks the items for the SIM in [slot]. */
    fun held(slot: Int): Held? {
        val names = Names.of(slot) ?: return null
        val values = nv.read(listOf(names.arfcn, names.pci))
        val arfcn = values[names.arfcn]?.elements?.firstOrNull() ?: return null
        val pci = values[names.pci]?.elements?.firstOrNull() ?: return null
        return Held(held(arfcn, pci))
    }

    /** Locks the SIM in [slot] to [arfcn] and [pci] (null: the whole channel); the modem keeps to it from its next start. */
    fun lock(slot: Int, arfcn: Int, pci: Int?) {
        val names = Names.of(slot) ?: throw IOException("this modem has no NR SA lock for SIM ${slot + 1}")
        val values = nv.read(names.all)
        fun first(name: String) = values[name]?.elements?.firstOrNull()
        val writes = lockWrites(names, first(names.arfcn), first(names.pci), first(names.scs), first(names.skip), arfcn, pci)
        written(nv.write(writes), "take the NR SA lock")
        ModemJournal.add("NR SA lock through NV: ARFCN $arfcn" + (pci?.let { ", PCI $it" } ?: ""), slot)
    }

    /** Releases the lock: the channel to 0, the PCI to "any". */
    fun release(slot: Int) {
        val names = Names.of(slot) ?: return
        val values = nv.read(listOf(names.arfcn, names.pci))
        val arfcn = values[names.arfcn]?.elements?.firstOrNull() ?: return
        val pci = values[names.pci]?.elements?.firstOrNull() ?: return
        written(nv.write(releaseWrites(names, arfcn, pci)), "let go of the NR SA lock")
        ModemJournal.add("NR SA lock through NV released", slot)
    }

    private fun written(result: NvWriteResult, what: String) {
        if (result.failed.isEmpty() && result.absent.isEmpty()) return
        val why = if (result.intercepted) "; another app holds the modem's AT channel" else ""
        throw IOException("the modem did not $what (${(result.failed + result.absent).distinct().joinToString(", ")})$why")
    }

    /** The items of a SIM: channel and PCI are needed, SCS and the measurement switch set where the firmware has them. */
    class Names(suffix: String) {
        val arfcn = "!NRRRC.NR_FIXED_ARFCN$suffix"
        val pci = "!NRRRM.NR_FIXED_PCID$suffix"
        val scs = "!NRRRC.NR_FIXED_SCS$suffix"
        val skip = "!NRRRM.NR_FIXED_ARFCN_PCID_SKIP_SCELL_MR$suffix"
        val all = listOf(arfcn, pci, scs, skip)

        companion object {
            /** SIM [slot] from 0; null beyond SIM 2. */
            fun of(slot: Int): Names? = when (slot) {
                0 -> Names("")
                1 -> Names("_DS")
                else -> null
            }
        }
    }

    companion object {
        /** The lock of [arfcn] and [pci] as the items hold them; null while the channel is 0. */
        fun held(arfcn: ByteArray, pci: ByteArray): CellLock? {
            val channel = ShannonNv.numberOf(arfcn)
            if (channel <= 0 || channel > MAX_ARFCN) return null
            val cell = ShannonNv.numberOf(pci)
            return CellLock(channel.toInt(), if (cell in 0..MAX_PCI) cell.toInt() else -1)
        }

        /**
         * The writes for a lock to [arfcn] and [pci] (null: any): PCI, SCS and the measurement switch first, the
         * channel last, as it is what turns the lock on. Items given as null are absent and left out (not the channel
         * or PCI, which are needed).
         */
        fun lockWrites(names: Names, arfcn: ByteArray?, pci: ByteArray?, scs: ByteArray?, skip: ByteArray?, channel: Int, cell: Int?): List<NvWrite> {
            if (arfcn == null || pci == null || arfcn.isEmpty() || pci.isEmpty()) throw IOException("this modem has no NR SA lock items")
            if (channel <= 0 || channel > MAX_ARFCN) throw IOException("NR-ARFCN $channel is out of range")
            if (cell != null && cell !in 0..MAX_PCI) throw IOException("NR PCI $cell is out of range")
            return listOfNotNull(
                NvWrite(names.pci, 0, cell?.let { ShannonNv.bytesOf(it.toLong(), pci.size) } ?: ByteArray(pci.size) { 0xFF.toByte() }),
                scs?.takeIf { it.isNotEmpty() }?.let { NvWrite(names.scs, 0, ByteArray(it.size) { 0xFF.toByte() }) },
                skip?.takeIf { it.isNotEmpty() }?.let { NvWrite(names.skip, 0, ByteArray(it.size)) },
                NvWrite(names.arfcn, 0, ShannonNv.bytesOf(channel.toLong(), arfcn.size)),
            )
        }

        /** The writes that release: the channel to 0 first, then the PCI to "any". */
        fun releaseWrites(names: Names, arfcn: ByteArray, pci: ByteArray): List<NvWrite> = listOf(
            NvWrite(names.arfcn, 0, ByteArray(arfcn.size)),
            NvWrite(names.pci, 0, ByteArray(pci.size) { 0xFF.toByte() }),
        )

        /** TS 38.104: NR-ARFCNs reach 3 279 165; PCIs 1007. */
        private const val MAX_ARFCN = 3_279_165L
        private const val MAX_PCI = 1007L
    }
}
