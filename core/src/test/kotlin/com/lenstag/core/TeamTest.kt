package com.lenstag.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TeamTest {
    private fun hello(id: String, team: Team?, kills: Int = 0, hue: Int = 0) =
        Msg.Hello(id, id.uppercase(), outfit(patch(hue, 200, 40)), 100, kills, 0, true, 0, team)

    @Test fun teamTravelsInHello() {
        val h = hello("ann", Team.BLUE)
        assertEquals(h, Msg.decode(Msg.encode("r", h))!!.second)
        val ffa = hello("bob", null)
        assertEquals(ffa, Msg.decode(Msg.encode("r", ffa))!!.second)
    }

    @Test fun oldHelloWithoutTeamStillDecodes() {
        val (_, m) = Msg.decode("LT3;hello;r;a;A;${"0".repeat(30)};100;0;0;1")!!
        assertNull((m as Msg.Hello).team)
    }

    @Test fun teammatesCantHurtEachOther() {
        val g = Game("me", "Me", outfit(patch(210, 30, 35)), Team.RED)
        g.receive(hello("mate", Team.RED), 0)
        g.receive(hello("foe", Team.BLUE, hue = 120), 0)
        g.receive(Msg.Hit("mate", "me", 50, "Rifle", 1), 100)
        assertEquals(100, g.me.hp, "friendly fire is off")
        g.receive(Msg.Hit("foe", "me", 50, "Rifle", 1), 200)
        assertEquals(50, g.me.hp)
        assertTrue(g.isTeammate(g.others().first { it.id == "mate" }))
        assertFalse(g.isTeammate(g.others().first { it.id == "foe" }))
    }

    @Test fun freeForAllHasNoTeammates() {
        val g = Game("me", "Me", outfit(patch(210, 30, 35)))
        g.receive(hello("x", null), 0)
        assertFalse(g.isTeammate(g.others().single()))
        assertFalse(g.teamMatch)
    }

    @Test fun teamKillsAddUpAndDecideTheMatch() {
        val g = Game("me", "Me", outfit(patch(210, 30, 35)), Team.RED)
        g.me.kills = 6
        g.receive(hello("mate", Team.RED, kills = 8), 0)
        g.receive(hello("foe", Team.BLUE, kills = 12, hue = 120), 0)
        assertEquals(14, g.teamKills(Team.RED))
        assertNull(g.result(), "nobody has ${Game.TEAM_KILLS_TO_WIN} yet; one player's 12 isn't a team win")
        g.receive(hello("mate", Team.RED, kills = 9), 10)
        assertEquals(MatchResult("Red team", isMe = true, team = Team.RED), g.result())
        g.update(20)
        assertTrue(g.takeEvents().contains(GameEvent.Won("Red team", isMe = true)))
    }

    @Test fun losingTeamSeesDefeat() {
        val g = Game("me", "Me", outfit(patch(210, 30, 35)), Team.BLUE)
        g.receive(hello("foe", Team.RED, kills = Game.TEAM_KILLS_TO_WIN), 0)
        assertEquals(false, g.result()?.isMe)
    }
}
