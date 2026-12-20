package com.lenstag.core

class Player(
    val id: String,
    var name: String,
    var outfit: Outfit,
) {
    var hp: Int = Game.MAX_HP
    var kills: Int = 0
    var deaths: Int = 0
    var alive: Boolean = true
    var lastSeen: Long = 0

    fun toHello() = Msg.Hello(id, name, outfit, hp, kills, deaths, alive)
}

/**
 * The rules of a free-for-all match, as seen from one phone.
 *
 * Every phone owns its own health: a shooter only announces a [Msg.Hit], and the
 * victim's phone applies the damage and announces its own death. That keeps
 * the game working with no central server, over any connection.
 */
class Game(myId: String, myName: String, myOutfit: Outfit) {
    companion object {
        const val MAX_HP = 100
        const val RESPAWN_MS = 10_000L
        const val SPAWN_PROTECT_MS = 3_000L
        const val PEER_TIMEOUT_MS = 8_000L
        const val KILLS_TO_WIN = 10
        /** Health starts coming back after this long without being hit... */
        const val REGEN_DELAY_MS = 5_000L
        /** ...at this many points per second. */
        const val REGEN_PER_SECOND = 10
    }

    val me = Player(myId, myName, myOutfit)
    private val others = LinkedHashMap<String, Player>()
    private var respawnAt = -1L
    private var protectedUntil = 0L
    private var lastDamageAt = Long.MIN_VALUE / 2
    private var lastUpdate = Long.MIN_VALUE / 2
    private var regenCarry = 0f

    /** True when the last hit I took was to the head. */
    var lastHitWasHeadshot = false
        private set

    /** Name of whoever last eliminated me, for the "you were tagged" screen. */
    var killedBy: String? = null
        private set

    fun others(): List<Player> = others.values.toList()
    fun allPlayers(): List<Player> = listOf(me) + others.values

    /** The living player wearing the outfit seen under the crosshair, if it's clear who it is. */
    fun targetForOutfit(seen: Outfit): Player? =
        Outfit.bestMatch(seen, others.values.filter { it.alive }.map { it to it.outfit })?.first
    fun nameOf(id: String): String = if (id == me.id) me.name else others[id]?.name ?: "?"
    /** Someone else's outfit looks so much like mine that hits could go to the wrong person. */
    fun outfitClash(): Boolean = others.values.any { it.outfit.distance(me.outfit) <= Outfit.SAME_PERSON_MAX }
    fun winner(): Player? = allPlayers().firstOrNull { it.kills >= KILLS_TO_WIN }
    fun respawnInMs(now: Long): Long? = if (me.alive) null else (respawnAt - now).coerceAtLeast(0)
    fun isProtected(now: Long) = me.alive && now < protectedUntil
    fun isRegenerating(now: Long) = me.alive && me.hp < MAX_HP && now - lastDamageAt >= REGEN_DELAY_MS

    /** Handle an incoming message. Returns messages this phone must broadcast in reply. */
    fun receive(msg: Msg, now: Long): List<Msg> {
        when (msg) {
            is Msg.Hello -> {
                if (msg.id == me.id) return emptyList()
                val p = others.getOrPut(msg.id) { Player(msg.id, msg.name, msg.outfit) }
                p.name = msg.name
                p.outfit = msg.outfit
                p.hp = msg.hp
                p.kills = msg.kills
                p.deaths = msg.deaths
                p.alive = msg.alive
                p.lastSeen = now
            }
            is Msg.Hit -> {
                if (msg.to != me.id || !me.alive || now < protectedUntil) return emptyList()
                me.hp = (me.hp - msg.damage).coerceAtLeast(0)
                lastDamageAt = now
                regenCarry = 0f
                lastHitWasHeadshot = msg.headshot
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
        // Regeneration: count only the time since the delay ran out.
        if (isRegenerating(now)) {
            val from = maxOf(lastUpdate, lastDamageAt + REGEN_DELAY_MS)
            regenCarry += (now - from).coerceAtLeast(0) * REGEN_PER_SECOND / 1000f
            val whole = regenCarry.toInt()
            if (whole > 0) {
                me.hp = (me.hp + whole).coerceAtMost(MAX_HP)
                regenCarry -= whole
            }
        } else {
            regenCarry = 0f
        }
        lastUpdate = now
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
