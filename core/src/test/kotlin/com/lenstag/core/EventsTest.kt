package com.lenstag.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EventsTest {
    private val red = outfit(patch(210, 30, 35))
    private val blue = outfit(patch(30, 70, 200))
    private fun game() = Game("me", "Me", red)
    private fun hello(alive: Boolean = true, kills: Int = 0) = Msg.Hello("bob", "Bob", blue, if (alive) 100 else 0, kills, 0, alive)

    @Test fun joinDeathRespawnAndLeave() {
        val g = game()
        g.receive(hello(), 0)
        assertEquals(listOf<GameEvent>(GameEvent.Joined("Bob")), g.takeEvents())

        g.receive(Msg.Died("bob", "me"), 100)
        assertEquals(listOf<GameEvent>(GameEvent.Died("Bob", "Me", victimIsMe = false, killerIsMe = true)), g.takeEvents())

        g.receive(hello(alive = false), 200) // still dead: nothing new
        assertTrue(g.takeEvents().isEmpty())

        g.receive(hello(alive = true), 300)
        assertEquals(listOf<GameEvent>(GameEvent.Respawned("Bob")), g.takeEvents())

        g.receive(Msg.Bye("bob"), 400)
        assertEquals(listOf<GameEvent>(GameEvent.Left("Bob")), g.takeEvents())
    }

    @Test fun myOwnDeathAndRespawnAreReported() {
        val g = game()
        g.receive(hello(), 0)
        g.takeEvents()
        g.receive(Msg.Hit("bob", "me", 200, "Rifle"), 10)
        assertEquals(listOf<GameEvent>(GameEvent.Died("Me", "Bob", victimIsMe = true, killerIsMe = false)), g.takeEvents())
        g.receive(hello(), Game.RESPAWN_MS) // Bob is still around
        g.update(10 + Game.RESPAWN_MS)
        assertEquals(listOf<GameEvent>(GameEvent.Respawned("Me", isMe = true)), g.takeEvents())
    }

    @Test fun winnerIsAnnouncedOnce() {
        val g = game()
        g.receive(hello(kills = Game.KILLS_TO_WIN), 0)
        g.takeEvents()
        g.update(10)
        assertEquals(listOf<GameEvent>(GameEvent.Won("Bob", isMe = false)), g.takeEvents())
        g.update(20)
        assertTrue(g.takeEvents().isEmpty())
    }

    @Test fun iWinWhenIReachTheTarget() {
        val g = game()
        g.receive(hello(), 0)
        repeat(Game.KILLS_TO_WIN) { g.receive(Msg.Died("bob", "me"), 1L + it) }
        g.takeEvents()
        g.update(100)
        assertEquals(listOf<GameEvent>(GameEvent.Won("Me", isMe = true)), g.takeEvents())
    }

    @Test fun silentPlayerLeaving() {
        val g = game()
        g.receive(hello(), 0)
        g.takeEvents()
        g.update(Game.PEER_TIMEOUT_MS + 1)
        assertEquals(listOf<GameEvent>(GameEvent.Left("Bob")), g.takeEvents())
    }
}
