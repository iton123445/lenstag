package com.lenstag.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Two phones passing every message to each other, frame by frame, like a real match. */
class TwoPhoneTest {
    private val me = Game("me", "Me", outfit(patch(210, 30, 35)))
    private val enemy = Game("en", "Enemy", outfit(patch(0, 200, 30)))
    private var t = 0L

    private fun deliver(to: Game, msgs: List<Msg>) {
        val replies = msgs.flatMap { to.receive(it, t) }
        if (replies.isNotEmpty()) deliver(if (to === me) enemy else me, replies)
    }

    /** Runs both game loops for [ms], with a hello every second like the app. */
    private fun run(ms: Long) {
        val end = t + ms
        while (t < end) {
            t += 33
            me.update(t); enemy.update(t)
            if (t % 1000 < 33) {
                deliver(enemy, listOf(me.hello()))
                deliver(me, listOf(enemy.hello()))
            }
        }
    }

    private var shot = 0
    private fun shoot(damage: Int) = deliver(enemy, listOf(Msg.Hit("me", "en", damage, "Pistol", ++shot)))

    @Test fun enemyHealsBackAfterBeingLeftOnTenHp() {
        run(2000)
        repeat(9) { shoot(10) }
        assertEquals(10, enemy.me.hp)
        run(15_000)
        assertEquals(Game.MAX_HP, enemy.me.hp, "regenerated to full")
        assertEquals(Game.MAX_HP, me.others().single().hp, "and my phone knows it")
        shoot(25)
        assertTrue(enemy.me.alive)
        assertEquals(75, enemy.me.hp)
    }

    @Test fun respawnedEnemySurvivesOneShot() {
        run(2000)
        repeat(9) { shoot(10) }
        shoot(25) // 10 hp left: this kills
        assertTrue(!enemy.me.alive)
        assertEquals(1, me.me.kills)
        run(Game.RESPAWN_MS + Game.SPAWN_PROTECT_MS + 1500)
        assertTrue(enemy.me.alive)
        assertEquals(Game.MAX_HP, enemy.me.hp)
        shoot(25)
        assertTrue(enemy.me.alive, "one pistol shot must not kill a freshly respawned player")
        assertEquals(75, enemy.me.hp)
    }

    @Test fun myScreenShowsTheHitAtOnceAndTheEnemyCorrectsIt() {
        run(2000)
        me.predictHit("en", 25)
        assertEquals(75, me.others().single().hp)
        run(1100) // the enemy never got that hit, so its hello puts the bar back
        assertEquals(Game.MAX_HP, me.others().single().hp)
    }

    @Test fun rifleTakesOverASecondToKillWithBodyShots() {
        val shots = (Game.MAX_HP + Weapons.RIFLE.damage - 1) / Weapons.RIFLE.damage
        assertTrue((shots - 1) * Weapons.RIFLE.fireIntervalMs >= 1200, "rifle kills too fast")
    }

    private fun winMatch() {
        run(2000)
        repeat(Game.KILLS_TO_WIN) {
            shoot(Game.MAX_HP)
            run(Game.RESPAWN_MS + Game.SPAWN_PROTECT_MS + 1500)
        }
        assertEquals(Game.KILLS_TO_WIN, me.me.kills)
        assertEquals("Me", me.winner()?.name)
        assertEquals("Me", enemy.winner()?.name)
        me.takeEvents(); enemy.takeEvents()
    }

    @Test fun playAgainResetsBothPhones() {
        winMatch()
        deliver(enemy, listOf(me.startRematch(t)))
        for (g in listOf(me, enemy)) {
            assertEquals(1, g.round)
            assertEquals(null, g.winner())
            assertTrue(g.allPlayers().all { it.kills == 0 && it.deaths == 0 && it.alive && it.hp == Game.MAX_HP })
        }
        assertEquals(listOf<GameEvent>(GameEvent.Rematch("Me", isMe = false)), enemy.takeEvents())
        run(3000)
        assertEquals(null, me.winner(), "old scores don't come back")
        assertTrue(me.takeEvents().none { it is GameEvent.Won })
    }

    @Test fun aPhoneThatMissedTheRematchCatchesUpFromAHello() {
        winMatch()
        me.startRematch(t) // the Rematch message got lost on the way
        assertEquals(0, enemy.round)
        run(1100) // ...but my next hello carries the new round
        assertEquals(1, enemy.round)
        assertEquals(null, enemy.winner())
        assertTrue(enemy.takeEvents().any { it is GameEvent.Rematch })
    }

    @Test fun killsFromTheOldMatchDontCount() {
        winMatch()
        me.startRematch(t)
        me.receive(Msg.Died("en", "me", round = 0), t)
        assertEquals(0, me.me.kills)
    }
}
