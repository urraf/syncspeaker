package com.syncspeaker.net

import android.content.Context
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface

data class FoundHost(val name: String, val ip: String, val port: Int, val seenAt: Long)

object NetUtil {
    /** IPv4 addresses of this phone on Wi-Fi / hotspot interfaces. */
    fun localIps(): List<String> = interfaces()
        .flatMap { it.interfaceAddresses }
        .mapNotNull { (it.address as? Inet4Address)?.hostAddress }
        .sortedByDescending { if (it.startsWith("192.168.")) 2 else if (it.startsWith("10.")) 1 else 0 }

    fun broadcastAddresses(): List<InetAddress> = interfaces()
        .flatMap { it.interfaceAddresses }
        .mapNotNull { it.broadcast }

    private fun interfaces(): List<NetworkInterface> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.name.startsWith("rmnet") }
    } catch (_: Exception) {
        emptyList()
    }
}

/** Host: shouts "there is a party here" on every local network once per second. */
class Beacon(private val partyName: String) : Thread("Beacon") {
    @Volatile private var running = true

    init {
        isDaemon = true
    }

    override fun run() {
        val socket = DatagramSocket().apply { broadcast = true }
        val msg = "${Proto.BEACON_PREFIX}|${Proto.STREAM_PORT}|$partyName".toByteArray()
        while (running) {
            val targets = NetUtil.broadcastAddresses() + InetAddress.getByName("255.255.255.255")
            for (t in targets.distinct()) {
                try {
                    socket.send(DatagramPacket(msg, msg.size, t, Proto.DISCOVERY_PORT))
                } catch (_: Exception) {
                }
            }
            try {
                sleep(1000)
            } catch (_: InterruptedException) {
            }
        }
        socket.close()
    }

    fun close() {
        running = false
        interrupt()
    }
}

/** Guest: listens for beacons and reports the parties currently visible. */
class DiscoveryListener(context: Context, private val onUpdate: (List<FoundHost>) -> Unit) :
    Thread("Discovery") {
    @Volatile private var running = true
    private val lock = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
        .createMulticastLock("syncspeaker-discovery").apply { setReferenceCounted(false) }
    private var socket: DatagramSocket? = null

    init {
        isDaemon = true
    }

    override fun run() {
        lock.acquire()
        val found = LinkedHashMap<String, FoundHost>()
        try {
            val s = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 1000
                bind(InetSocketAddress(Proto.DISCOVERY_PORT))
            }
            socket = s
            val buf = ByteArray(512)
            val packet = DatagramPacket(buf, buf.size)
            while (running) {
                try {
                    packet.length = buf.size
                    s.receive(packet)
                    val parts = String(buf, 0, packet.length).split("|", limit = 3)
                    if (parts.size == 3 && parts[0] == Proto.BEACON_PREFIX) {
                        val ip = packet.address.hostAddress ?: continue
                        found[ip] = FoundHost(parts[2], ip, parts[1].toIntOrNull() ?: Proto.STREAM_PORT, System.currentTimeMillis())
                    }
                } catch (_: java.net.SocketTimeoutException) {
                }
                val now = System.currentTimeMillis()
                found.values.removeAll { now - it.seenAt > 4000 }
                onUpdate(found.values.toList())
            }
        } catch (_: Exception) {
        } finally {
            socket?.close()
            if (lock.isHeld) lock.release()
        }
    }

    fun close() {
        running = false
        socket?.close()
    }
}
