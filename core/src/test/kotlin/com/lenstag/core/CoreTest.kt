package com.lenstag.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val RED = outfit(patch(210, 30, 35))
private val BLUE = outfit(patch(30, 70, 200))
private val PURPLE = outfit(patch(130, 40, 170))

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

    @Test fun refillGivesFullMagazineAndStopsReload() {
        val w = WeaponState(Weapons.PISTOL)
        w.tryFire(0)
        w.startReload(10)
        w.refill()
        assertEquals(Weapons.PISTOL.magSize, w.ammo)
        assertFalse(w.isReloading(20))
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
    private fun game() = Game(myId = "me", myName = "Me", myOutfit = RED)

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

    @Test fun helloAddsRosterAndTargetLookupByOutfit() {
        val g = game()
        g.receive(Msg.Hello("bob", "Bob", BLUE, 100, 2, 1, true), now = 0)
        assertEquals("bob", g.targetForOutfit(outfit(patch(35, 75, 195, seed = 8)))?.id)
        assertNull(g.targetForOutfit(RED)) // that's me, not a target
    }

    @Test fun deadPlayersAreNotTargets() {
        val g = game()
        g.receive(Msg.Hello("bob", "Bob", BLUE, 0, 0, 1, false), now = 0)
        assertNull(g.targetForOutfit(BLUE))
    }

    @Test fun silentPlayersDropOut() {
        val g = game()
        g.receive(Msg.Hello("bob", "Bob", BLUE, 100, 0, 0, true), now = 0)
        g.update(Game.PEER_TIMEOUT_MS + 1)
        assertTrue(g.others().isEmpty())
    }

    @Test fun winnerWhenReachingKillTarget() {
        val g = game()
        assertNull(g.winner())
        g.receive(Msg.Hello("bob", "Bob", BLUE, 100, Game.KILLS_TO_WIN, 0, true), now = 0)
        assertEquals("Bob", g.winner()?.name)
    }

    @Test fun lookalikeOutfitIsReported() {
        val g = game()
        g.receive(Msg.Hello("bob", "Bob", outfit(patch(205, 35, 30, seed = 6)), 100, 0, 0, true), now = 0)
        assertTrue(g.outfitClash())
    }
}

class MsgTest {
    @Test fun roundTripsAllMessages() {
        val msgs = listOf(
            Msg.Hello("id1", "Ana | Mae; =x", PURPLE, 55, 3, 4, false),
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
        assertNull(Msg.decode("LT3;zz;room;x"))
        assertNull(Msg.decode("LT3;hit;room;a;b;notanumber;Rifle;1;0"))
        assertNull(Msg.decode("LT3;hit;room;a;b;10;Rifle"))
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
