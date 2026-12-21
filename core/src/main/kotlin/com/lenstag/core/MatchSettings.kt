package com.lenstag.core

/**
 * Rules picked in the lobby. Every phone sends its choice; the whole room plays by
 * the choice of the player who has been in the room longest (the host).
 */
data class MatchSettings(
    val killsToWin: Int = Game.KILLS_TO_WIN,
    val respawnSec: Int = (Game.RESPAWN_MS / 1000).toInt(),
    val maxHp: Int = Game.MAX_HP,
) {
    /** Teams need half as many again: 10 kills alone means 15 for a team. */
    val teamKillsToWin get() = (killsToWin * 3 + 1) / 2
    val respawnMs get() = respawnSec * 1000L

    fun encode() = "$killsToWin.$respawnSec.$maxHp"

    companion object {
        val DEFAULT = MatchSettings()
        val KILL_CHOICES = listOf(5, 10, 20)
        val RESPAWN_CHOICES = listOf(5, 10, 15)
        val HP_CHOICES = listOf(100, 150, 200)

        /** Reads [encode]'s text; anything out of range falls back to the default. */
        fun decode(s: String?): MatchSettings {
            val p = s?.split(".")?.mapNotNull { it.toIntOrNull() } ?: return DEFAULT
            if (p.size != 3) return DEFAULT
            return MatchSettings(
                p[0].takeIf { it in 1..100 } ?: DEFAULT.killsToWin,
                p[1].takeIf { it in 1..60 } ?: DEFAULT.respawnSec,
                p[2].takeIf { it in 10..1000 } ?: DEFAULT.maxHp,
            )
        }
    }
}
