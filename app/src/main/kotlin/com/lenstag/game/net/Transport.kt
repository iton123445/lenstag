package com.lenstag.game.net

import android.content.Context

/** A way to pass game messages (single text lines) between phones. */
interface Transport {
    /** Short connection status for the screen, e.g. "Nearby · 2 linked". */
    val status: String

    /** [onMessage] may be called on any thread. */
    fun start(onMessage: (String) -> Unit)
    fun send(wire: String)
    fun stop()
}

enum class Mode(val label: String) {
    PRACTICE("Practice"),
    LAN("Wi-Fi LAN"),
    NEARBY("Bluetooth/Nearby"),
    ONLINE("Internet"),
}

object Transports {
    fun create(mode: Mode, context: Context, room: String, myId: String): Transport = when (mode) {
        Mode.PRACTICE -> NoTransport()
        Mode.LAN -> LanTransport(context.applicationContext)
        Mode.NEARBY -> NearbyTransport(context.applicationContext, room, myId)
        Mode.ONLINE -> OnlineTransport(room, myId)
    }
}

class NoTransport : Transport {
    override val status = "Practice · solo"
    override fun start(onMessage: (String) -> Unit) {}
    override fun send(wire: String) {}
    override fun stop() {}
}
