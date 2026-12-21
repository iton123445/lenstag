package com.lenstag.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NewWeaponsTest {
    @Test fun shotgunHitsHardUpCloseAndWeakFarAway() {
        val close = Weapons.damageFor(Weapons.SHOTGUN, false, closeness = Weapons.closeness(0.9f))
        val far = Weapons.damageFor(Weapons.SHOTGUN, false, closeness = Weapons.closeness(0.15f))
        assertEquals(50, close)
        assertEquals(15, far)
    }

    @Test fun sniperNeedsTheScope() {
        assertEquals(80, Weapons.damageFor(Weapons.SNIPER, false, scoped = true))
        assertEquals(40, Weapons.damageFor(Weapons.SNIPER, false, scoped = false))
        assertTrue(Weapons.damageFor(Weapons.SNIPER, true, scoped = true) >= Game.MAX_HP, "scoped headshot is a one-shot kill")
    }

    @Test fun streakBoostAddsAQuarter() {
        assertEquals(31, Weapons.damageFor(Weapons.PISTOL, false, boosted = true))
    }

    @Test fun allWeaponsCanBePicked() {
        for (w in Weapons.ALL) assertEquals(w, Weapons.byName(w.name))
    }
}

class StreakTest {
    private fun game() = Game("me", "Me", outfit(patch(210, 30, 35)))

    @Test fun streaksAreAnnouncedAndBoost() {
        val g = game()
        g.receive(Msg.Hello("a", "Ann", outfit(patch(0, 200, 30)), 100, 0, 0, true), 0)
        for (i in 1..3) g.receive(Msg.Died("a", "me"), i * 20_000L)
        val streaks = g.takeEvents().filterIsInstance<GameEvent.Streak>()
        assertEquals(listOf("DOUBLE KILL", "TRIPLE KILL"), streaks.map { it.title })
        assertTrue(streaks.all { it.isMe })
        assertTrue(g.isBoosted(60_001))
        assertFalse(g.isBoosted(60_000 + Game.BOOST_MS))
    }

    @Test fun dyingEndsTheStreakAndTheBoost() {
        val g = game()
        g.receive(Msg.Hello("a", "Ann", outfit(patch(0, 200, 30)), 100, 0, 0, true), 0)
        for (i in 1..3) g.receive(Msg.Died("a", "me"), i * 100L)
        g.receive(Msg.Hit("a", "me", 500, "Sniper", 1), 400)
        assertEquals(0, g.me.streak)
        assertFalse(g.isBoosted(500))
    }

    @Test fun otherPlayersStreaksAreAnnouncedToo() {
        val g = game()
        g.receive(Msg.Hello("a", "Ann", outfit(patch(0, 200, 30)), 100, 0, 0, true), 0)
        g.receive(Msg.Hello("b", "Ben", outfit(patch(120, 200, 30)), 100, 0, 0, true), 0)
        g.receive(Msg.Died("b", "a"), 100)
        g.receive(Msg.Died("me", "a"), 200) // ignored: my own death is handled from the hit
        g.receive(Msg.Died("b", "a"), 20_000)
        val s = g.takeEvents().filterIsInstance<GameEvent.Streak>().single()
        assertEquals(GameEvent.Streak("Ann", 2, "DOUBLE KILL", isMe = false), s)
    }
}

class StreakOnMeTest {
    @Test fun killingMeCountsTowardsTheKillersStreak() {
        val g = Game("me", "Me", outfit(patch(210, 30, 35)))
        g.receive(Msg.Hello("a", "Ann", outfit(patch(0, 200, 30)), 100, 0, 0, true), 0)
        g.receive(Msg.Hello("b", "Ben", outfit(patch(120, 200, 30)), 100, 0, 0, true), 0)
        g.receive(Msg.Died("b", "a"), 100)
        g.receive(Msg.Hit("a", "me", 500, "Rifle", 1), 200)
        assertTrue(g.takeEvents().contains(GameEvent.Streak("Ann", 2, "DOUBLE KILL", isMe = false)))
    }
}

class SettingsTest {
    @Test fun settingsTravelAndDecode() {
        val s = MatchSettings(20, 5, 150)
        assertEquals(s, MatchSettings.decode(s.encode()))
        assertEquals(MatchSettings.DEFAULT, MatchSettings.decode("junk"))
        assertEquals(MatchSettings.DEFAULT, MatchSettings.decode(null))
        assertEquals(30, s.teamKillsToWin)
        assertEquals(15, MatchSettings.DEFAULT.teamKillsToWin)
        val h = Msg.Hello("a", "A", outfit(patch(0, 200, 30)), 150, 0, 0, true, 2, Team.RED, 12345L, s)
        assertEquals(h, Msg.decode(Msg.encode("r", h))!!.second)
    }

    @Test fun roomPlaysByTheEarliestPlayersRules() {
        val g = Game("me", "Me", outfit(patch(210, 30, 35)), mySettings = MatchSettings(5, 5, 200), joinedAt = 2000)
        assertEquals(200, g.me.hp)
        val hostRules = MatchSettings(20, 15, 150)
        g.receive(Msg.Hello("h", "Host", outfit(patch(0, 200, 30)), 150, 0, 0, true, 0, null, 1000, hostRules), 0)
        g.update(10)
        assertEquals("Host", g.host().name)
        assertEquals(hostRules, g.rules())
        assertEquals(150, g.me.hp, "full health follows the host's maximum")
        g.receive(Msg.Hit("h", "me", 500, "Rifle", 1), 20)
        assertEquals(15_000, g.respawnInMs(20))
    }

    @Test fun killsToWinFollowsTheRules() {
        val g = Game("me", "Me", outfit(patch(210, 30, 35)), mySettings = MatchSettings(killsToWin = 5))
        g.receive(Msg.Hello("a", "Ann", outfit(patch(0, 200, 30)), 100, 0, 0, true, 0, null, 99, MatchSettings(killsToWin = 5)), 0)
        g.me.kills = 4
        assertNull(g.result())
        g.me.kills = 5
        assertEquals(true, g.result()?.isMe)
    }
}

class HitDirectionTest {
    @Test fun headingTravelsAndIsRemembered() {
        val hit = Msg.Hit("a", "me", 10, "Rifle", 1, false, 275)
        assertEquals(hit, Msg.decode(Msg.encode("r", hit))!!.second)
        val old = Msg.decode("LT3;hit;r;a;me;10;Rifle;1;0")!!.second as Msg.Hit
        assertEquals(-1, old.heading)
        val g = Game("me", "Me", outfit(patch(210, 30, 35)))
        g.receive(hit, 500)
        assertEquals(275, g.lastHitHeading)
        assertEquals(500, g.lastHitAt)
    }
}
