package com.efira.app.speedtest

import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

/**
 * Connects over TCP to the first of [addresses] that accepts: test servers often listen on one family only (IPv6 in
 * DNS, the server on IPv4). [setup] runs on each socket before connecting.
 */
internal fun connectFirst(sockets: SocketFactory, addresses: List<InetAddress>, port: Int, timeoutMs: Int, setup: (Socket) -> Unit = {}): Socket {
    if (addresses.isEmpty()) throw IOException("no address")
    var last: IOException? = null
    for (address in addresses) {
        val socket = sockets.createSocket()
        try {
            setup(socket)
            socket.connect(InetSocketAddress(address, port), timeoutMs)
            return socket
        } catch (e: IOException) {
            runCatching { socket.close() }
            last = e
        }
    }
    throw last!!
}

/** Target of a UDP-only test: IPv4 first, since a datagram sent where nobody listens gets no answer. */
internal fun udpAddress(addresses: List<InetAddress>, host: String): InetAddress =
    addresses.sortedBy { it is Inet6Address }.firstOrNull() ?: throw IOException("cannot resolve $host")
