package com.lenstag.core

class Player(
    val id: String,
    var name: String,
    var color: TeamColor,
) {
    var hp: Int = Game.MAX_HP
    var kills: Int = 0
    var deaths: Int = 0
    var alive: Boolean = true
    var lastSeen: Long = 0

    fun toHello() = Msg.Hello(id, name, color, hp, kills, deaths, alive)
}

/**
 * The rules of a free-for-all match, as seen from one phone.
 *
 * Every phone owns its own health: a shooter only announces a [Msg.Hit], and the
 * victim's phone applies the damage and announces its own death. That keeps
 * the game working with no central server, over any connection.
 */
class Game(myId: String, myName: String, myColor: TeamColor) {
    companion object {
        const val MAX_HP = 100
        const val RESPAWN_MS = 10_000L
        const val SPAWN_PROTECT_MS = 3_000L
        const val PEER_TIMEOUT_MS = 8_000L
        const val KILLS_TO_WIN = 10
    }

    val me = Player(myId, myName, myColor)
    private val others = LinkedHashMap<String, Player>()
    private var respawnAt = -1L
    private var protectedUntil = 0L

    /** Name of whoever last eliminated me, for the "you were tagged" screen. */
    var killedBy: String? = null
        private set

    fun others(): List<Player> = others.values.toList()
    fun allPlayers(): List<Player> = listOf(me) + others.values
    fun colorsInPlay(): List<TeamColor> = others.values.map { it.color }.distinct()
    fun targetForColor(color: TeamColor): Player? = others.values.firstOrNull { it.color == color && it.alive }
    fun nameOf(id: String): String = if (id == me.id) me.name else others[id]?.name ?: "?"
    fun colorClash(): Boolean = others.values.any { it.color == me.color }
    fun winner(): Player? = allPlayers().firstOrNull { it.kills >= KILLS_TO_WIN }
    fun respawnInMs(now: Long): Long? = if (me.alive) null else (respawnAt - now).coerceAtLeast(0)
    fun isProtected(now: Long) = me.alive && now < protectedUntil

    /** Handle an incoming message. Returns messages this phone must broadcast in reply. */
    fun receive(msg: Msg, now: Long): List<Msg> {
        when (msg) {
            is Msg.Hello -> {
                if (msg.id == me.id) return emptyList()
                val p = others.getOrPut(msg.id) { Player(msg.id, msg.name, msg.color) }
                p.name = msg.name
                p.color = msg.color
                p.hp = msg.hp
                p.kills = msg.kills
                p.deaths = msg.deaths
                p.alive = msg.alive
                p.lastSeen = now
            }
            is Msg.Hit -> {
                if (msg.to != me.id || !me.alive || now < protectedUntil) return emptyList()
                me.hp = (me.hp - msg.damage).coerceAtLeast(0)
                if (me.hp == 0) {
                    me.alive = false
                    me.deaths++
                    respawnAt = now + RESPAWN_MS
                    killedBy = nameOf(msg.from)
                    return listOf(Msg.Died(me.id, msg.from), me.toHello())
                }
            }
            is Msg.Died -> {
                if (msg.by == me.id && msg.id != me.id) me.kills++
                others[msg.id]?.let { it.alive = false; it.hp = 0 }
            }
            is Msg.Bye -> others.remove(msg.id)
        }
        return emptyList()
    }

    /** Call regularly (e.g. every frame). Handles respawn and players who went silent. */
    fun update(now: Long) {
        if (!me.alive && respawnAt in 0..now) {
            me.alive = true
            me.hp = MAX_HP
            respawnAt = -1
            protectedUntil = now + SPAWN_PROTECT_MS
            killedBy = null
        }
        others.values.removeAll { now - it.lastSeen > PEER_TIMEOUT_MS }
    }
}
