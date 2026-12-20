package com.lenstag.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RegenTest {
    private fun game() = Game("me", "Me", outfit(patch(210, 30, 35)))

    /** Runs the game loop like the phone does, one frame every 33 ms. */
    private fun runUntil(g: Game, from: Long, to: Long) {
        var t = from
        while (t <= to) { g.update(t); t += 33 }
        g.update(to)
    }

    @Test fun healthComesBackAfterAQuietSpell() {
        val g = game()
        g.receive(Msg.Hit("bob", "me", 50, "Rifle"), now = 0)
        runUntil(g, 0, Game.REGEN_DELAY_MS - 1)
        assertEquals(50, g.me.hp, "no healing during the delay")
        assertFalse(g.isRegenerating(Game.REGEN_DELAY_MS - 1))
        runUntil(g, Game.REGEN_DELAY_MS, Game.REGEN_DELAY_MS + 1000)
        assertEquals(50 + Game.REGEN_PER_SECOND, g.me.hp)
        assertTrue(g.isRegenerating(Game.REGEN_DELAY_MS + 1000))
        runUntil(g, Game.REGEN_DELAY_MS + 1000, Game.REGEN_DELAY_MS + 60_000)
        assertEquals(Game.MAX_HP, g.me.hp, "never above max")
        assertFalse(g.isRegenerating(Game.REGEN_DELAY_MS + 60_000))
    }

    @Test fun gettingHitRestartsTheDelay() {
        val g = game()
        g.receive(Msg.Hit("bob", "me", 50, "Rifle"), now = 0)
        runUntil(g, 0, 4000)
        g.receive(Msg.Hit("bob", "me", 10, "Rifle"), now = 4000)
        runUntil(g, 4000, 4000 + Game.REGEN_DELAY_MS - 1)
        assertEquals(40, g.me.hp)
    }

    @Test fun deadPlayersDontHeal() {
        val g = game()
        g.receive(Msg.Hit("bob", "me", 500, "Rifle"), now = 0)
        runUntil(g, 0, Game.RESPAWN_MS - 1)
        assertEquals(0, g.me.hp)
    }
}

class HeadshotTest {
    @Test fun headshotDoublesDamage() {
        assertEquals(50, Weapons.damageFor(Weapons.PISTOL, headshot = true))
        assertEquals(25, Weapons.damageFor(Weapons.PISTOL, headshot = false))
    }

    @Test fun headshotFlagTravelsInHitMessage() {
        val hit = Msg.Hit("a", "b", 50, "Pistol", 3, headshot = true)
        assertEquals(hit, Msg.decode(Msg.encode("r", hit))!!.second)
    }

    @Test fun victimLearnsItWasAHeadshot() {
        val g = Game("me", "Me", outfit(patch(210, 30, 35)))
        g.receive(Msg.Hit("bob", "me", 50, "Pistol", 1, headshot = true), now = 0)
        assertTrue(g.lastHitWasHeadshot)
    }
}
