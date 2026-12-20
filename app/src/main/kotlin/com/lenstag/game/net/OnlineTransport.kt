package com.lenstag.game.net

import android.util.Log
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.concurrent.Executors

/**
 * Internet play through a free public MQTT message broker: every phone in the
 * same room subscribes to one topic, so no server of our own is needed.
 *
 * Public brokers are open: anyone who guesses the room code can read the
 * game messages (names, colors, scores), so pick an unusual room code.
 */
class OnlineTransport(room: String, private val myId: String) : Transport {
    companion object {
        private const val TAG = "OnlineTransport"
        private val BROKERS = listOf(
            "tcp://broker.hivemq.com:1883",
            "tcp://test.mosquitto.org:1883",
            "tcp://broker.emqx.io:1883",
        )
    }

    private val topic = "lenstag/v1/" + room.filter { it.isLetterOrDigit() }.ifEmpty { "lobby" }
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var client: MqttClient? = null
    @Volatile private var running = false
    @Volatile private var state = "Internet · connecting…"

    override val status: String get() = state

    override fun start(onMessage: (String) -> Unit) {
        running = true
        worker.execute {
            for (broker in BROKERS) {
                if (!running) return@execute
                try {
                    val c = MqttClient(broker, "lenstag-$myId", MemoryPersistence())
                    c.setCallback(object : MqttCallbackExtended {
                        override fun connectComplete(reconnect: Boolean, serverURI: String) {
                            try {
                                c.subscribe(topic, 0)
                                state = "Internet · online"
                            } catch (e: Exception) {
                                Log.w(TAG, "subscribe failed", e)
                            }
                        }

                        override fun connectionLost(cause: Throwable?) {
                            state = "Internet · reconnecting…"
                        }

                        override fun messageArrived(t: String, message: MqttMessage) {
                            onMessage(String(message.payload, Charsets.UTF_8))
                        }

                        override fun deliveryComplete(token: IMqttDeliveryToken?) {}
                    })
                    c.connect(MqttConnectOptions().apply {
                        isCleanSession = true
                        isAutomaticReconnect = true
                        keepAliveInterval = 20
                        connectionTimeout = 8
                    })
                    client = c
                    return@execute
                } catch (e: Exception) {
                    Log.w(TAG, "broker $broker failed", e)
                }
            }
            state = "Internet · can't reach a server (check data/Wi-Fi)"
        }
    }

    override fun send(wire: String) {
        if (!running) return
        worker.execute {
            val c = client ?: return@execute
            if (!c.isConnected) return@execute
            try {
                c.publish(topic, MqttMessage(wire.toByteArray(Charsets.UTF_8)).apply { qos = 0 })
            } catch (e: Exception) {
                Log.d(TAG, "publish failed: ${e.message}")
            }
        }
    }

    override fun stop() {
        running = false
        worker.execute {
            try {
                client?.disconnect(500)
                client?.close()
            } catch (e: Exception) {
                Log.d(TAG, "disconnect: ${e.message}")
            }
        }
        worker.shutdown()
    }
}
