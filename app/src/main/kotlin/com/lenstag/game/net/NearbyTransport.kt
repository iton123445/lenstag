package com.lenstag.game.net

import android.content.Context
import android.util.Log
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import java.util.concurrent.ConcurrentHashMap

/**
 * Phone-to-phone over Bluetooth and Wi-Fi Direct using Google's Nearby
 * Connections. Works with no internet and no Wi-Fi router. Every phone both
 * advertises and searches, and links to every other phone in the same room.
 */
class NearbyTransport(
    context: Context,
    private val room: String,
    private val myId: String,
) : Transport {
    companion object {
        private const val SERVICE_ID = "com.lenstag.game"
        private const val TAG = "NearbyTransport"
        private val STRATEGY = Strategy.P2P_CLUSTER
    }

    private val client = Nearby.getConnectionsClient(context)
    private val connected = ConcurrentHashMap.newKeySet<String>()
    private val pending = ConcurrentHashMap.newKeySet<String>()
    private val myName = "$room|$myId"
    private var onMessage: (String) -> Unit = {}
    @Volatile private var error: String? = null

    override val status: String
        get() = error ?: if (connected.isEmpty()) "Nearby · searching…" else "Nearby · ${connected.size} linked"

    private fun roomOf(endpointName: String) = endpointName.substringBefore('|')
    private fun idOf(endpointName: String) = endpointName.substringAfter('|')

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            payload.asBytes()?.let { onMessage(String(it, Charsets.UTF_8)) }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {}
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (roomOf(info.endpointName) == room) {
                client.acceptConnection(endpointId, payloadCallback)
            } else {
                client.rejectConnection(endpointId)
            }
        }

        override fun onConnectionResult(endpointId: String, resolution: ConnectionResolution) {
            pending.remove(endpointId)
            if (resolution.status.isSuccess) connected += endpointId
        }

        override fun onDisconnected(endpointId: String) {
            connected -= endpointId
        }
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (roomOf(info.endpointName) != room) return
            if (endpointId in connected || !pending.add(endpointId)) return
            // Only one side of each pair asks, so two phones don't dial each other at once.
            if (myId < idOf(info.endpointName)) {
                client.requestConnection(myName, endpointId, lifecycle)
                    .addOnFailureListener { e ->
                        pending.remove(endpointId)
                        Log.w(TAG, "requestConnection failed", e)
                    }
            } else {
                pending.remove(endpointId)
            }
        }

        override fun onEndpointLost(endpointId: String) {
            pending.remove(endpointId)
        }
    }

    override fun start(onMessage: (String) -> Unit) {
        this.onMessage = onMessage
        client.startAdvertising(
            myName, SERVICE_ID, lifecycle,
            AdvertisingOptions.Builder().setStrategy(STRATEGY).build(),
        ).addOnFailureListener { e -> fail("advertise", e) }
        client.startDiscovery(
            SERVICE_ID, discovery,
            DiscoveryOptions.Builder().setStrategy(STRATEGY).build(),
        ).addOnFailureListener { e -> fail("discover", e) }
    }

    private fun fail(what: String, e: Exception) {
        Log.w(TAG, "$what failed", e)
        error = "Nearby · $what failed (Bluetooth/location on?)"
    }

    override fun send(wire: String) {
        if (connected.isEmpty()) return
        client.sendPayload(connected.toList(), Payload.fromBytes(wire.toByteArray(Charsets.UTF_8)))
    }

    override fun stop() {
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        connected.clear()
    }
}
