package com.lenstag.core

/** Something worth telling the player about: shown as a pop-up and played as a sound. */
sealed class GameEvent {
    data class Joined(val name: String) : GameEvent()
    data class Left(val name: String) : GameEvent()
    data class Died(val victim: String, val killer: String, val victimIsMe: Boolean, val killerIsMe: Boolean) : GameEvent()
    data class Respawned(val name: String, val isMe: Boolean = false) : GameEvent()
    data class Won(val winner: String, val isMe: Boolean) : GameEvent()
    /** A new match started: everyone back to 0 kills and full health. */
    data class Rematch(val by: String, val isMe: Boolean) : GameEvent()
    /** Someone reached a kill streak worth announcing: "DOUBLE KILL", "RAMPAGE"... */
    data class Streak(val name: String, val count: Int, val title: String, val isMe: Boolean) : GameEvent()
}

/** Sides in a team match. Teammates can't hurt each other. */
enum class Team(val label: String) {
    RED("Red team"), BLUE("Blue team");

    companion object {
        fun parse(s: String?): Team? = entries.firstOrNull { it.name == s }
    }
}

/** How a match ended: who won (a player or a team) and whether that includes me. */
data class MatchResult(val winner: String, val isMe: Boolean, val team: Team?)

class Player(
    val id: String,
    var name: String,
    var outfit: Outfit,
    var team: Team? = null,
    var joinedAt: Long = 0,
    var settings: MatchSettings = MatchSettings.DEFAULT,
) {
    /** Kills since this player last died. */
    var streak: Int = 0
    var hp: Int = Game.MAX_HP
    var kills: Int = 0
    var deaths: Int = 0
    var alive: Boolean = true
    var lastSeen: Long = 0

    fun toHello(round: Int = 0) = Msg.Hello(id, name, outfit, hp, kills, deaths, alive, round, team, joinedAt, settings)
}

/**
 * The rules of a free-for-all match, as seen from one phone.
 *
 * Every phone owns its own health: a shooter only announces a [Msg.Hit], and the
 * victim's phone applies the damage and announces its own death. That keeps
 * the game working with no central server, over any connection.
 */
class Game(
    myId: String,
    myName: String,
    myOutfit: Outfit,
    myTeam: Team? = null,
    mySettings: MatchSettings = MatchSettings.DEFAULT,
    joinedAt: Long = 0,
) {
    companion object {
        const val MAX_HP = 100
        const val RESPAWN_MS = 10_000L
        const val SPAWN_PROTECT_MS = 3_000L
        const val PEER_TIMEOUT_MS = 8_000L
        const val KILLS_TO_WIN = 10
        /** In a team match, the team's kills added together. */
        const val TEAM_KILLS_TO_WIN = 15
        /** Health starts coming back after this long without being hit... */
        const val REGEN_DELAY_MS = 5_000L
        /** ...at this many points per second. */
        const val REGEN_PER_SECOND = 10
        /** How long the damage boost from a kill streak lasts. */
        const val BOOST_MS = 10_000L

        /** Names for kill streaks, by length. */
        fun streakTitle(n: Int): String? = when (n) {
            2 -> "DOUBLE KILL"
            3 -> "TRIPLE KILL"
            5 -> "RAMPAGE"
            7 -> "UNSTOPPABLE"
            10 -> "LEGENDARY"
            else -> null
        }
    }

    val me = Player(myId, myName, myOutfit, myTeam, joinedAt, mySettings).also { it.hp = mySettings.maxHp }

    /** The player whose lobby settings the room plays by: whoever opened the room first. */
    fun host(): Player = allPlayers().minWith(compareBy<Player>({ it.joinedAt }, { it.id }))
    fun rules(): MatchSettings = host().settings
    private var appliedMaxHp = mySettings.maxHp

    private var boostUntil = Long.MIN_VALUE / 2
    /** On a streak of 3+: shots do extra damage for a while. */
    fun isBoosted(now: Long) = me.alive && now < boostUntil
    fun boostLeftMs(now: Long) = if (isBoosted(now)) boostUntil - now else 0L

    /** Compass direction the shooter of my last hit was facing, and when it landed. */
    var lastHitHeading: Int? = null
        private set
    var lastHitAt = Long.MIN_VALUE / 2
        private set

    /** True when I'm on a team: team scores decide the match and friendly fire is off. */
    val teamMatch get() = me.team != null

    /** Same team as me: can't be shot by me and can't hurt me. */
    fun isTeammate(p: Player?) = p != null && me.team != null && p.team == me.team

    fun teamKills(t: Team) = allPlayers().filter { it.team == t }.sumOf { it.kills }

    /** The match's result once someone (or some team) reached the target, else null. */
    fun result(): MatchResult? {
        val t = me.team
        if (t != null) {
            val won = Team.entries.firstOrNull { teamKills(it) >= rules().teamKillsToWin } ?: return null
            return MatchResult(won.label, isMe = won == t, team = won)
        }
        return winner()?.let { MatchResult(it.name, isMe = it.id == me.id, team = null) }
    }
    private val others = LinkedHashMap<String, Player>()
    private var respawnAt = -1L
    private var protectedUntil = 0L
    private var lastDamageAt = Long.MIN_VALUE / 2
    private var lastUpdate = Long.MIN_VALUE / 2
    private var regenCarry = 0f
    private val events = ArrayList<GameEvent>()
    private var winAnnounced = false

    /** Match number; Play Again moves everyone to the next one. */
    var round = 0
        private set

    /** My current state, to broadcast. */
    fun hello() = me.toHello(round)

    /** I pressed Play Again: reset here and return the message that resets everyone else. */
    fun startRematch(now: Long): Msg {
        newRound(round + 1, now)
        events += GameEvent.Rematch(me.name, isMe = true)
        return Msg.Rematch(me.id, round)
    }

    private fun newRound(r: Int, now: Long) {
        round = r
        me.hp = rules().maxHp
        me.streak = 0
        boostUntil = Long.MIN_VALUE / 2
        me.alive = true
        me.kills = 0
        me.deaths = 0
        respawnAt = -1
        protectedUntil = now + SPAWN_PROTECT_MS
        lastDamageAt = Long.MIN_VALUE / 2
        regenCarry = 0f
        killedBy = null
        lastHitWasHeadshot = false
        winAnnounced = false
        for (p in others.values) {
            p.kills = 0
            p.deaths = 0
            p.streak = 0
            p.hp = rules().maxHp
            p.alive = true
        }
    }

    /** Events since the last call, oldest first. */
    fun takeEvents(): List<GameEvent> = events.toList().also { events.clear() }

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
    /**
     * Shows a hit on the victim's health bar straight away. The victim's own phone
     * has the final say and corrects it with its next hello.
     */
    fun predictHit(targetId: String, damage: Int) {
        others[targetId]?.let { it.hp = (it.hp - damage).coerceAtLeast(0) }
    }

    fun winner(): Player? = allPlayers().firstOrNull { it.kills >= rules().killsToWin }
    fun respawnInMs(now: Long): Long? = if (me.alive) null else (respawnAt - now).coerceAtLeast(0)
    fun isProtected(now: Long) = me.alive && now < protectedUntil
    fun isRegenerating(now: Long) = me.alive && me.hp < rules().maxHp && now - lastDamageAt >= REGEN_DELAY_MS

    /** Handle an incoming message. Returns messages this phone must broadcast in reply. */
    fun receive(msg: Msg, now: Long): List<Msg> {
        when (msg) {
            is Msg.Hello -> {
                if (msg.id == me.id) return emptyList()
                // Someone already started the next match and I missed the message: catch up.
                if (msg.round > round) {
                    newRound(msg.round, now)
                    events += GameEvent.Rematch(msg.name, isMe = false)
                }
                val p = others.getOrPut(msg.id) {
                    events += GameEvent.Joined(msg.name)
                    Player(msg.id, msg.name, msg.outfit).also { it.alive = msg.alive }
                }
                if (!p.alive && msg.alive) events += GameEvent.Respawned(msg.name)
                p.name = msg.name
                p.outfit = msg.outfit
                p.team = msg.team
                p.joinedAt = msg.joinedAt
                p.settings = msg.settings
                p.lastSeen = now
                // A phone still showing the last match's results: keep it listed, ignore its old score.
                if (msg.round < round) return emptyList()
                p.hp = msg.hp
                p.kills = msg.kills
                p.deaths = msg.deaths
                p.alive = msg.alive
                p.lastSeen = now
            }
            is Msg.Hit -> {
                if (msg.to != me.id || !me.alive || now < protectedUntil) return emptyList()
                if (isTeammate(others[msg.from])) return emptyList() // friendly fire is off
                me.hp = (me.hp - msg.damage).coerceAtLeast(0)
                lastDamageAt = now
                regenCarry = 0f
                lastHitWasHeadshot = msg.headshot
                if (msg.heading >= 0) {
                    lastHitHeading = msg.heading
                    lastHitAt = now
                }
                if (me.hp == 0) {
                    me.alive = false
                    me.deaths++
                    me.streak = 0
                    boostUntil = Long.MIN_VALUE / 2
                    others[msg.from]?.let { killer ->
                        killer.streak++
                        streakTitle(killer.streak)?.let { title ->
                            events += GameEvent.Streak(killer.name, killer.streak, title, isMe = false)
                        }
                    }
                    respawnAt = now + rules().respawnMs
                    killedBy = nameOf(msg.from)
                    events += GameEvent.Died(me.name, nameOf(msg.from), victimIsMe = true, killerIsMe = false)
                    return listOf(Msg.Died(me.id, msg.from, round), hello())
                }
            }
            is Msg.Died -> {
                if (msg.id == me.id) return emptyList() // my own death, already handled
                if (msg.round != round) return emptyList() // from another match
                others[msg.id]?.let { it.alive = false; it.hp = 0; it.streak = 0 }
                val killer = if (msg.by == me.id) me else others[msg.by]
                if (killer != null) {
                    if (killer === me) me.kills++
                    killer.streak++
                    streakTitle(killer.streak)?.let { title ->
                        events += GameEvent.Streak(killer.name, killer.streak, title, isMe = killer === me)
                    }
                    if (killer === me && me.streak >= 3) boostUntil = now + BOOST_MS
                }
                events += GameEvent.Died(nameOf(msg.id), nameOf(msg.by), victimIsMe = false, killerIsMe = msg.by == me.id)
            }
            is Msg.Rematch -> if (msg.round > round) {
                newRound(msg.round, now)
                events += GameEvent.Rematch(nameOf(msg.id), isMe = false)
                return listOf(hello())
            }
            is Msg.Bye -> others.remove(msg.id)?.let { events += GameEvent.Left(it.name) }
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
                me.hp = (me.hp + whole).coerceAtMost(rules().maxHp)
                regenCarry -= whole
            }
        } else {
            regenCarry = 0f
        }
        lastUpdate = now
        // The host (and so the rules) can change when players join or leave.
        val maxHp = rules().maxHp
        if (maxHp != appliedMaxHp) {
            if (me.alive && (me.hp >= appliedMaxHp || me.hp > maxHp)) me.hp = maxHp
            appliedMaxHp = maxHp
        }
        if (!me.alive && respawnAt in 0..now) {
            me.alive = true
            me.hp = rules().maxHp
            respawnAt = -1
            protectedUntil = now + SPAWN_PROTECT_MS
            killedBy = null
            events += GameEvent.Respawned(me.name, isMe = true)
        }
        val gone = others.values.filter { now - it.lastSeen > PEER_TIMEOUT_MS }
        for (p in gone) {
            others.remove(p.id)
            events += GameEvent.Left(p.name)
        }
        if (!winAnnounced) {
            result()?.let {
                winAnnounced = true
                events += GameEvent.Won(it.winner, isMe = it.isMe)
            }
        }
    }
}
