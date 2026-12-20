package com.lenstag.game.net

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Same Wi-Fi network (or one phone's hotspot): every message is broadcast as a
 * UDP packet to the whole local network. No server and no internet needed.
 */
class LanTransport(private val context: Context) : Transport {
    companion object {
        const val PORT = 47_777
        private const val TAG = "LanTransport"
    }

    private var socket: DatagramSocket? = null
    private var lock: WifiManager.MulticastLock? = null
    private val sender = Executors.newSingleThreadExecutor()
    private val lastReceived = AtomicLong(0)
    @Volatile private var running = false
    @Volatile private var error: String? = null

    override val status: String
        get() = error ?: if (System.currentTimeMillis() - lastReceived.get() < 3000) {
            "Wi-Fi LAN · connected"
        } else {
            "Wi-Fi LAN · searching…"
        }

    override fun start(onMessage: (String) -> Unit) {
        running = true
        // Many phones drop broadcast packets unless a multicast lock is held.
        val wifi = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        lock = wifi?.createMulticastLock("lenstag")?.apply {
            setReferenceCounted(false)
            acquire()
        }
        Thread({
            try {
                val s = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(PORT))
                }
                socket = s
                val buf = ByteArray(2048)
                while (running) {
                    val packet = DatagramPacket(buf, buf.size)
                    s.receive(packet)
                    lastReceived.set(System.currentTimeMillis())
                    onMessage(String(packet.data, 0, packet.length, Charsets.UTF_8))
                }
            } catch (e: Exception) {
                if (running) {
                    Log.w(TAG, "receive failed", e)
                    error = "Wi-Fi LAN · error: ${e.message}"
                }
            }
        }, "lan-receive").start()
    }

    override fun send(wire: String) {
        if (!running) return
        sender.execute {
            val s = socket ?: return@execute
            val bytes = wire.toByteArray(Charsets.UTF_8)
            for (address in broadcastAddresses()) {
                try {
                    s.send(DatagramPacket(bytes, bytes.size, address, PORT))
                } catch (e: Exception) {
                    Log.d(TAG, "send to $address failed: ${e.message}")
                }
            }
        }
    }

    /** The general broadcast address plus each network's own one (Wi-Fi and hotspot). */
    private fun broadcastAddresses(): Set<InetAddress> {
        val result = linkedSetOf<InetAddress>(InetAddress.getByName("255.255.255.255"))
        try {
            for (nif in NetworkInterface.getNetworkInterfaces()) {
                if (!nif.isUp || nif.isLoopback) continue
                for (ia in nif.interfaceAddresses) {
                    ia.broadcast?.let { result += it }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "interface scan failed: ${e.message}")
        }
        return result
    }

    override fun stop() {
        running = false
        socket?.close()
        sender.shutdown()
        lock?.release()
    }
}
