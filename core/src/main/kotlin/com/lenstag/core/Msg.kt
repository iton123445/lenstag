package com.lenstag.core

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Messages sent between phones. They travel the same way over Wi-Fi LAN,
 * Bluetooth (Nearby) and the internet, as one short text line:
 * `LT3;<type>;<room>;<fields...>` with every field URL-encoded.
 */
sealed class Msg {
    /** Sent every second: "I'm here, this is my state". */
    data class Hello(
        val id: String,
        val name: String,
        val outfit: Outfit,
        val hp: Int,
        val kills: Int,
        val deaths: Int,
        val alive: Boolean,
        /** Which match this is: goes up by one each time someone presses Play Again. */
        val round: Int = 0,
        /** Red or Blue in a team match; null when playing free-for-all. */
        val team: Team? = null,
        /** When this player opened the room (wall clock). The earliest sets the rules. */
        val joinedAt: Long = 0,
        val settings: MatchSettings = MatchSettings.DEFAULT,
    ) : Msg()

    /**
     * Shooter -> everyone: "I hit player [to]". The victim's phone applies the damage.
     * [shot] numbers each shot so a message delivered twice is only counted once.
     */
    data class Hit(
        val from: String,
        val to: String,
        val damage: Int,
        val weapon: String,
        val shot: Int = 0,
        val headshot: Boolean = false,
        /** Compass direction the shooter faced, 0..359, or -1 if the phone has no compass. */
        val heading: Int = -1,
    ) : Msg()

    /** Victim -> everyone: "I was eliminated by [by]". */
    data class Died(val id: String, val by: String, val round: Int = 0) : Msg()

    /** "Let's play again": everyone resets to match number [round]. */
    data class Rematch(val id: String, val round: Int) : Msg()

    /** "I'm leaving the match." */
    data class Bye(val id: String) : Msg()

    companion object {
        private const val PREFIX = "LT3"

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")

        fun encode(room: String, msg: Msg): String {
            val fields: List<String> = when (msg) {
                is Hello -> listOf(
                    "hello", msg.id, msg.name, msg.outfit.encode(), msg.hp.toString(),
                    msg.kills.toString(), msg.deaths.toString(), if (msg.alive) "1" else "0", msg.round.toString(),
                    msg.team?.name.orEmpty(), msg.joinedAt.toString(), msg.settings.encode(),
                )
                is Hit -> listOf(
                    "hit", msg.from, msg.to, msg.damage.toString(), msg.weapon, msg.shot.toString(),
                    if (msg.headshot) "1" else "0", msg.heading.toString(),
                )
                is Died -> listOf("died", msg.id, msg.by, msg.round.toString())
                is Rematch -> listOf("again", msg.id, msg.round.toString())
                is Bye -> listOf("bye", msg.id)
            }
            val type = fields.first()
            return (listOf(PREFIX, type, enc(room)) + fields.drop(1).map(::enc)).joinToString(";")
        }

        /** Returns (room, message) or null for anything that isn't a valid message. */
        fun decode(wire: String): Pair<String, Msg>? = try {
            val p = wire.trim().split(";")
            if (p.size < 3 || p[0] != PREFIX) {
                null
            } else {
                val room = dec(p[2])
                val f = p.drop(3).map(::dec)
                val msg: Msg? = when (p[1]) {
                    "hello" -> if (f.size in 7..11) {
                        Hello(
                            f[0], f[1], Outfit.decode(f[2]) ?: return null,
                            f[3].toInt(), f[4].toInt(), f[5].toInt(), f[6] == "1",
                            f.getOrNull(7)?.toInt() ?: 0,
                            Team.parse(f.getOrNull(8)),
                            f.getOrNull(9)?.toLong() ?: 0,
                            MatchSettings.decode(f.getOrNull(10)),
                        )
                    } else null
                    "hit" -> if (f.size == 6 || f.size == 7) {
                        Hit(f[0], f[1], f[2].toInt(), f[3], f[4].toInt(), f[5] == "1", f.getOrNull(6)?.toInt() ?: -1)
                    } else null
                    "died" -> if (f.size == 2 || f.size == 3) Died(f[0], f[1], f.getOrNull(2)?.toInt() ?: 0) else null
                    "again" -> if (f.size == 2) Rematch(f[0], f[1].toInt()) else null
                    "bye" -> if (f.size == 1) Bye(f[0]) else null
                    else -> null
                }
                msg?.let { room to it }
            }
        } catch (e: IllegalArgumentException) {
            // Includes NumberFormatException and bad URL escapes.
            null
        }
    }
}

/**
 * Drops a message seen again within [windowMs]. Broadcast networks can deliver
 * the same line more than once (several network interfaces, retries), and a
 * repeated hit or tag must not count twice.
 */
class Deduper(private val windowMs: Long = 5_000) {
    private val seen = LinkedHashMap<String, Long>()

    fun firstTime(wire: String, now: Long): Boolean {
        val it = seen.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value > windowMs) it.remove() else break
        }
        if (seen.containsKey(wire)) return false
        seen[wire] = now
        return true
    }
}
