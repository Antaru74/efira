package com.efira.app.modem.sec

import com.efira.app.modem.CellLock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

/** The NR SA lock in NV, values as an Exynos 5400 holds them. */
class NvNrLockTest {
    private fun b(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private val names = NvNrLock.Names("")
    private val none = b(0xFF, 0xFF, 0xFF, 0xFF)

    @Test
    fun aChannelOfZeroIsNoLock() {
        assertNull(NvNrLock.held(b(0, 0, 0, 0), none))
        // 156510 whole channel; 631968 with PCI 386.
        assertEquals(CellLock(156510, -1), NvNrLock.held(b(0x5E, 0x63, 0x02, 0x00), none))
        assertEquals(CellLock(631968, 386), NvNrLock.held(b(0xA0, 0xA4, 0x09, 0x00), b(0x82, 0x01, 0, 0)))
    }

    @Test
    fun aLockWritesTheChannelLast() {
        val writes = NvNrLock.lockWrites(names, b(0, 0, 0, 0), none, b(0xFF), b(0), 631968, 386)
        assertEquals(listOf(names.pci, names.scs, names.skip, names.arfcn), writes.map { it.name })
        assertArrayEquals(b(0x82, 0x01, 0, 0), writes[0].value)
        assertArrayEquals(b(0xFF), writes[1].value)
        assertArrayEquals(b(0), writes[2].value)
        assertArrayEquals(b(0xA0, 0xA4, 0x09, 0x00), writes[3].value)
        // A whole channel: PCI "any"; without SCS and the switch only the two needed items.
        val whole = NvNrLock.lockWrites(names, b(0, 0, 0, 0), b(0x82, 0x01, 0, 0), null, null, 156510, null)
        assertEquals(listOf(names.pci, names.arfcn), whole.map { it.name })
        assertArrayEquals(none, whole[0].value)
        assertThrows(IOException::class.java) { NvNrLock.lockWrites(names, b(0, 0, 0, 0), none, null, null, 156510, 1008) }
    }

    @Test
    fun aReleaseTurnsTheChannelOffFirst() {
        val writes = NvNrLock.releaseWrites(names, b(0xA0, 0xA4, 0x09, 0x00), b(0x82, 0x01, 0, 0))
        assertEquals(listOf(names.arfcn, names.pci), writes.map { it.name })
        assertArrayEquals(b(0, 0, 0, 0), writes[0].value)
        assertArrayEquals(none, writes[1].value)
    }
}
