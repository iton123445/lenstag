package com.lenstag.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

class ColorMatcherTest {
    @Test fun pureRedShirtIsRed() {
        val pixels = IntArray(100) { argb(220, 20, 30) }
        val hue = ColorMatcher.dominantHue(pixels)
        assertNotNull(hue)
        assertEquals(TeamColor.RED, ColorMatcher.match(hue, TeamColor.entries))
    }

    @Test fun blueShirtWithSomeSkinAndShadowIsBlue() {
        val pixels = IntArray(100) { i ->
            when {
                i < 60 -> argb(20, 60, 200)   // blue shirt
                i < 80 -> argb(10, 10, 10)    // dark shadow (ignored)
                else -> argb(230, 180, 150)   // skin (low saturation-ish, orange hue)
            }
        }
        val hue = ColorMatcher.dominantHue(pixels)!!
        assertEquals(TeamColor.BLUE, ColorMatcher.match(hue, TeamColor.entries))
    }

    @Test fun greyShirtHasNoColor() {
        val pixels = IntArray(100) { argb(128, 128, 130) }
        assertNull(ColorMatcher.dominantHue(pixels))
    }

    @Test fun hueWrapsAroundZero() {
        assertEquals(20f, ColorMatcher.hueDistance(350f, 10f), 0.001f)
        // A magenta-red at 350 degrees should still count as red, not pink, when only red is playing.
        assertEquals(TeamColor.RED, ColorMatcher.match(350f, listOf(TeamColor.RED, TeamColor.GREEN)))
    }

    @Test fun onlyMatchesColorsInPlay() {
        // Green shirt, but no green player in the match -> no target.
        assertNull(ColorMatcher.match(120f, listOf(TeamColor.RED, TeamColor.BLUE)))
    }
}

class WeaponStateTest {
    @Test fun pistolEmptiesAndReloads() {
        val w = WeaponState(Weapons.PISTOL)
        var now = 0L
        repeat(Weapons.PISTOL.magSize) {
            assertTrue(w.tryFire(now))
            now += Weapons.PISTOL.fireIntervalMs
        }
        assertEquals(0, w.ammo)
        // Empty magazine starts reloading automatically.
        assertFalse(w.tryFire(now))
        assertTrue(w.isReloading(now))
        now += Weapons.PISTOL.reloadMs
        assertFalse(w.isReloading(now))
        assertEquals(Weapons.PISTOL.magSize, w.ammo)
        assertTrue(w.tryFire(now))
    }

    @Test fun cannotFireFasterThanFireRate() {
        val w = WeaponState(Weapons.RIFLE)
        assertTrue(w.tryFire(1000))
        assertFalse(w.tryFire(1000 + Weapons.RIFLE.fireIntervalMs - 1))
        assertTrue(w.tryFire(1000 + Weapons.RIFLE.fireIntervalMs))
    }

    @Test fun manualReloadOnlyWhenNotFull() {
        val w = WeaponState(Weapons.RIFLE)
        w.startReload(0)
        assertFalse(w.isReloading(0))
        w.tryFire(0)
        w.startReload(10)
        assertTrue(w.isReloading(10))
    }
}

class GameTest {
    private fun game() = Game(myId = "me", myName = "Me", myColor = TeamColor.RED)

    @Test fun hitsReduceHealthAndKill() {
        val g = game()
        val out = g.receive(Msg.Hit(from = "bob", to = "me", damage = 60, weapon = "Rifle"), now = 0)
        assertEquals(40, g.me.hp)
        assertTrue(out.isEmpty())
        val out2 = g.receive(Msg.Hit(from = "bob", to = "me", damage = 60, weapon = "Rifle"), now = 100)
        assertEquals(0, g.me.hp)
        assertFalse(g.me.alive)
        assertEquals(1, g.me.deaths)
        val died = out2.first()
        assertIs<Msg.Died>(died)
        assertEquals("bob", died.by)
    }

    @Test fun hitsForOtherPlayersAreIgnored() {
        val g = game()
        g.receive(Msg.Hit(from = "bob", to = "alice", damage = 50, weapon = "Pistol"), now = 0)
        assertEquals(Game.MAX_HP, g.me.hp)
    }

    @Test fun deadPlayerRespawnsWithSpawnProtection() {
        val g = game()
        g.receive(Msg.Hit("bob", "me", 200, "Rifle"), now = 0)
        assertFalse(g.me.alive)
        g.update(Game.RESPAWN_MS - 1)
        assertFalse(g.me.alive)
        g.update(Game.RESPAWN_MS)
        assertTrue(g.me.alive)
        assertEquals(Game.MAX_HP, g.me.hp)
        // Protected right after respawn.
        g.receive(Msg.Hit("bob", "me", 30, "Rifle"), now = Game.RESPAWN_MS + 100)
        assertEquals(Game.MAX_HP, g.me.hp)
        g.receive(Msg.Hit("bob", "me", 30, "Rifle"), now = Game.RESPAWN_MS + Game.SPAWN_PROTECT_MS)
        assertEquals(Game.MAX_HP - 30, g.me.hp)
    }

    @Test fun killCreditGoesToShooter() {
        val g = game()
        g.receive(Msg.Died(id = "bob", by = "me"), now = 0)
        assertEquals(1, g.me.kills)
        g.receive(Msg.Died(id = "bob", by = "alice"), now = 0)
        assertEquals(1, g.me.kills)
    }

    @Test fun helloAddsRosterAndTargetLookupByColor() {
        val g = game()
        g.receive(Msg.Hello("bob", "Bob", TeamColor.BLUE, 100, 2, 1, true), now = 0)
        assertEquals("bob", g.targetForColor(TeamColor.BLUE)?.id)
        assertNull(g.targetForColor(TeamColor.RED)) // that's me
        assertEquals(listOf(TeamColor.BLUE), g.colorsInPlay())
    }

    @Test fun silentPlayersDropOut() {
        val g = game()
        g.receive(Msg.Hello("bob", "Bob", TeamColor.BLUE, 100, 0, 0, true), now = 0)
        g.update(Game.PEER_TIMEOUT_MS + 1)
        assertTrue(g.others().isEmpty())
    }

    @Test fun winnerWhenReachingKillTarget() {
        val g = game()
        assertNull(g.winner())
        g.receive(Msg.Hello("bob", "Bob", TeamColor.BLUE, 100, Game.KILLS_TO_WIN, 0, true), now = 0)
        assertEquals("Bob", g.winner()?.name)
    }

    @Test fun duplicateColorIsReported() {
        val g = game()
        g.receive(Msg.Hello("bob", "Bob", TeamColor.RED, 100, 0, 0, true), now = 0)
        assertTrue(g.colorClash())
    }
}

class MsgTest {
    @Test fun roundTripsAllMessages() {
        val msgs = listOf(
            Msg.Hello("id1", "Ana | Mae; =x", TeamColor.PURPLE, 55, 3, 4, false),
            Msg.Hit("a", "b", 25, "Pistol", 17),
            Msg.Died("b", "a"),
            Msg.Bye("a"),
        )
        for (m in msgs) {
            val wire = Msg.encode("room 7", m)
            val (room, back) = Msg.decode(wire)!!
            assertEquals("room 7", room)
            assertEquals(m, back)
        }
    }

    @Test fun garbageIsRejected() {
        assertNull(Msg.decode("hello world"))
        assertNull(Msg.decode("LT1;zz;room;x"))
        assertNull(Msg.decode("LT1;hit;room;a;b;notanumber;Rifle;1"))
        assertNull(Msg.decode("LT1;hit;room;a;b;10;Rifle"))
    }
}

class DeduperTest {
    @Test fun dropsRepeatsInsideWindowOnly() {
        val d = Deduper(windowMs = 1000)
        assertTrue(d.firstTime("x", 0))
        assertFalse(d.firstTime("x", 500))
        assertTrue(d.firstTime("y", 600))
        assertTrue(d.firstTime("x", 1001))
    }
}
