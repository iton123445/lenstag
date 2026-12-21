package com.lenstag.game

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.lenstag.core.Weapons
import com.lenstag.game.net.Mode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import java.time.Duration

/** Opens the game screen the way the START button does, and runs its loop for a while. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h400dp-land")
class LaunchTest {
    private fun gameIntent(mode: Mode, weapon: String) =
        Intent(ApplicationProvider.getApplicationContext(), GameActivity::class.java)
            .putExtra(GameActivity.EXTRA_NAME, "Tester")
            .putExtra(GameActivity.EXTRA_WEAPON, weapon)
            .putExtra(GameActivity.EXTRA_MODE, mode.name)
            .putExtra(GameActivity.EXTRA_ROOM, "TEST1")

    private fun runGame(mode: Mode, weapon: String) {
        val controller = Robolectric.buildActivity(GameActivity::class.java, gameIntent(mode, weapon))
        controller.setup()
        // Let the game loop run ~2 seconds of frames.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        // Draw the overlay once, as the screen would.
        val hud = controller.get().findViewById<HudView>(R.id.hud)
        hud.layout(0, 0, 1600, 800)
        hud.draw(Canvas(Bitmap.createBitmap(1600, 800, Bitmap.Config.ARGB_8888)))
        controller.pause().stop().destroy()
    }

    @Test fun practiceWithPistolStarts() = runGame(Mode.PRACTICE, Weapons.PISTOL.name)

    @Test fun practiceWithRifleStarts() = runGame(Mode.PRACTICE, Weapons.RIFLE.name)

    /** Every new overlay (feed, banner, muzzle flash, victory, defeat) draws without crashing. */
    @Test fun celebrationScreensDraw() {
        val controller = Robolectric.buildActivity(GameActivity::class.java, gameIntent(Mode.PRACTICE, Weapons.RIFLE.name))
        controller.setup()
        val hud = controller.get().findViewById<HudView>(R.id.hud)
        hud.layout(0, 0, 1600, 800)
        val canvas = Canvas(Bitmap.createBitmap(1600, 800, Bitmap.Config.ARGB_8888))
        val now = android.os.SystemClock.elapsedRealtime()
        val s = hud.state
        s.rows = listOf(
            HudView.Row("Tester", 0xFFFF0000.toInt(), 10, 2, true, true),
            HudView.Row("Ben", 0xFF00FF00.toInt(), 6, 10, false, false),
        )
        s.feed = listOf(HudView.FeedItem("You ▸ Ben", 0xFFFFD600.toInt(), now), HudView.FeedItem("Ben respawned", 0xFF40C4FF.toInt(), now - 3800))
        s.banner = HudView.Banner("ENEMY DOWN", "You eliminated Ben", 0xFFFF5252.toInt(), now - 100)
        s.muzzleAt = now - 20
        s.swapAt = now - 100
        hud.draw(canvas)
        for (scope in listOf(0.3f, 0.7f, 1f)) {
            s.scope = scope
            hud.draw(canvas)
        }
        s.reload = 0.5f
        s.gun = "pistol"
        hud.draw(canvas)
        s.scope = 0f
        s.teamScores = listOf(com.lenstag.core.Team.RED to 7, com.lenstag.core.Team.BLUE to 4)
        s.aimingAtTeammate = true
        hud.draw(canvas)
        for (victory in listOf(true, false)) {
            for (age in listOf(0L, 200L, 5000L)) {
                s.matchEnd = HudView.MatchEnd(victory, "Ben", now - age)
                hud.draw(canvas)
            }
        }
        controller.pause().stop().destroy()
    }

    @Test fun scopeButtonToggles() {
        val controller = Robolectric.buildActivity(GameActivity::class.java, gameIntent(Mode.PRACTICE, Weapons.RIFLE.name))
        controller.setup()
        val button = controller.get().findViewById<android.widget.TextView>(R.id.scopeButton)
        button.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        org.junit.Assert.assertEquals("UNSCOPE", button.text.toString())
        org.junit.Assert.assertEquals(1f, controller.get().findViewById<HudView>(R.id.hud).state.scope, 0.001f)
        button.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        org.junit.Assert.assertEquals("SCOPE", button.text.toString())
        org.junit.Assert.assertEquals(0f, controller.get().findViewById<HudView>(R.id.hud).state.scope, 0.001f)
        controller.pause().stop().destroy()
    }

    @Test fun playAgainButtonClearsTheEndScreen() {
        val controller = Robolectric.buildActivity(GameActivity::class.java, gameIntent(Mode.PRACTICE, Weapons.PISTOL.name))
        controller.setup()
        val a = controller.get()
        val hud = a.findViewById<HudView>(R.id.hud)
        val button = a.findViewById<android.view.View>(R.id.playAgainButton)
        hud.state.matchEnd = HudView.MatchEnd(true, "Tester", android.os.SystemClock.elapsedRealtime())
        button.visibility = android.view.View.VISIBLE
        button.performClick()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        org.junit.Assert.assertNull(hud.state.matchEnd)
        org.junit.Assert.assertEquals(android.view.View.GONE, button.visibility)
        org.junit.Assert.assertEquals("NEW MATCH", hud.state.banner?.title)
        controller.pause().stop().destroy()
    }

    @Test fun teamMatchStarts() {
        val intent = gameIntent(Mode.PRACTICE, Weapons.RIFLE.name).putExtra(GameActivity.EXTRA_TEAM, "BLUE")
        val controller = Robolectric.buildActivity(GameActivity::class.java, intent)
        controller.setup()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        val hud = controller.get().findViewById<HudView>(R.id.hud)
        org.junit.Assert.assertEquals(2, hud.state.teamScores?.size)
        org.junit.Assert.assertTrue(hud.state.status.startsWith("Blue team"))
        controller.pause().stop().destroy()
    }

    @Test fun shotgunAndSniperStartAndDraw() {
        for (gun in listOf(com.lenstag.core.Weapons.SHOTGUN, com.lenstag.core.Weapons.SNIPER)) {
            val intent = gameIntent(Mode.PRACTICE, gun.name)
                .putExtra(GameActivity.EXTRA_SETTINGS, com.lenstag.core.MatchSettings(5, 5, 200).encode())
            val controller = Robolectric.buildActivity(GameActivity::class.java, intent)
            controller.setup()
            val a = controller.get()
            a.findViewById<android.view.View>(R.id.scopeButton).performClick()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
            val hud = a.findViewById<HudView>(R.id.hud)
            org.junit.Assert.assertEquals(gun.name.lowercase(), hud.state.gun)
            org.junit.Assert.assertEquals(200, hud.state.maxHp)
            val now = android.os.SystemClock.elapsedRealtime()
            hud.state.hitFromDeg = 120f
            hud.state.hitFromAt = now
            hud.state.boost = 0.5f
            hud.state.muzzleAt = now - 10
            hud.layout(0, 0, 1600, 800)
            hud.draw(Canvas(Bitmap.createBitmap(1600, 800, Bitmap.Config.ARGB_8888)))
            controller.pause().stop().destroy()
        }
    }

    @Test fun lobbyStarts() {
        Robolectric.buildActivity(MainActivity::class.java).setup().pause().stop().destroy()
    }

    @Test fun soundsAreBuiltAndNotSilent() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        Sfx(context).release()
        val files = java.io.File(context.cacheDir, "sfx").listFiles().orEmpty()
        org.junit.Assert.assertEquals(Sfx.Sound.entries.size, files.size)
        for (f in files) {
            // 44-byte header + audio: every sound should hold at least ~20 ms of samples.
            org.junit.Assert.assertTrue("${f.name} is empty (${f.length()} bytes)", f.length() > 44 + 1700)
        }
    }
}
