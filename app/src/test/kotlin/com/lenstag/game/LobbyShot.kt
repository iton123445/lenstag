package com.lenstag.game

import android.graphics.Bitmap
import android.graphics.Canvas
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h1600dp-port-xhdpi")
class LobbyShot {
    @Test fun shot() {
        val out = System.getProperty("lobbyShot") ?: return
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = a.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
        val w = 720
        root.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
        val inner = (root as android.view.ViewGroup).getChildAt(0)
        inner.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
        inner.layout(0, 0, w, inner.measuredHeight)
        val bmp = Bitmap.createBitmap(w, inner.measuredHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF121212.toInt())
        inner.draw(c)
        java.io.FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w800dp-h360dp-land-xhdpi")
class HudShot {
    @Test fun shot() {
        val out = System.getProperty("lobbyShot") ?: return
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val w = 1600
        val h = 720
        val sheet = Bitmap.createBitmap(w, h * 3, Bitmap.Config.ARGB_8888)
        val sc = Canvas(sheet)
        val now = android.os.SystemClock.elapsedRealtime()
        val setups: List<(HudView.State) -> Unit> = listOf(
            { s -> s.gun = "shotgun"; s.weapon = "Shotgun"; s.ammo = 4; s.mag = 6; s.boost = 0.6f; s.hitFromDeg = 110f; s.hitFromAt = now; s.hurtAt = now - 100; s.muzzleAt = now - 15 },
            { s -> s.gun = "sniper"; s.weapon = "Sniper"; s.ammo = 3; s.mag = 5; s.scope = 1f },
            { s -> s.gun = "sniper"; s.weapon = "Sniper"; s.ammo = 3; s.mag = 5; s.scope = 0f; s.banner = HudView.Banner("TRIPLE KILL", "3 kills in a row · ON FIRE: +25% damage", 0xFFFF9100.toInt(), now - 300) },
        )
        for ((i, setup) in setups.withIndex()) {
            val hud = HudView(a, null)
            hud.state.hp = 140; hud.state.maxHp = 150; hud.state.status = "Practice"
            setup(hud.state)
            hud.layout(0, 0, w, h)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(0xFF7A8C96.toInt())
            hud.draw(c)
            sc.drawBitmap(bmp, 0f, (i * h).toFloat(), null)
        }
        java.io.FileOutputStream(out.replace(".png", "-hud.png")).use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
