package com.lenstag.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Everything drawn on top of the camera picture. The game screen fills [state] and calls invalidate(). */
class HudView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    data class Row(val name: String, val color: Int, val kills: Int, val deaths: Int, val isMe: Boolean, val alive: Boolean)

    /** A number that floats up from the crosshair when a shot lands, e.g. "-25" or "HEADSHOT -50". */
    data class Popup(val text: String, val color: Int, val at: Long)

    class State {
        var hp = 100
        var maxHp = 100
        var regenerating = false
        var myColor = Color.WHITE
        var weapon = ""
        var rifle = false
        var ammo = 0
        var mag = 0
        var reload: Float? = null
        var status = ""
        var rows: List<Row> = emptyList()
        var detection: Detection? = null
        var detectionFresh = false
        var onTarget = false
        var onHead = false
        var targetLabel: String? = null
        var targetColor: Int? = null
        var centerTitle: String? = null
        var centerSub: String? = null
        var feed: List<String> = emptyList()
        var popups: List<Popup> = emptyList()
        var muzzleAt = 0L
        var hitMarkerAt = 0L
        var headMarkerAt = 0L
        var hurtAt = 0L
        var swapAt = 0L

        /** Death screen: who killed me, and seconds until respawn (null while alive). */
        var deadBy: String? = null
        var deadHeadshot = false
        var respawnSecs: Int? = null
    }

    val state = State()

    private val dp = resources.displayMetrics.density
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15 * dp
        setShadowLayer(4 * dp, 0f, 0f, Color.BLACK)
    }
    private val big = Paint(text).apply { textSize = 40 * dp; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    private val mid = Paint(text).apply { textSize = 18 * dp; textAlign = Paint.Align.CENTER }
    private val ammoText = Paint(text).apply { textSize = 26 * dp; isFakeBoldText = true }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * dp }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    private val pistolPath = buildPistol()
    private val riflePath = buildRifle()
    private val bulletPath = buildBullet()
    private val heartPath = buildHeart()

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.elapsedRealtime()
        val w = width.toFloat()
        val h = height.toFloat()
        val s = state

        if (s.respawnSecs != null) {
            drawDeathScreen(canvas, s, w, h, now)
            drawHealth(canvas, s, now)
            drawScoreboard(canvas, s, w)
            return
        }

        drawBody(canvas, s, w, h)
        drawWeapon(canvas, s, w, h, now)
        drawCrosshair(canvas, s, w / 2, h / 2, now)
        drawPopups(canvas, s, w / 2, h / 2, now)
        drawHealth(canvas, s, now)
        drawAmmo(canvas, s, now)
        drawScoreboard(canvas, s, w)

        // Connection status, top centre, with the event feed under it.
        text.textAlign = Paint.Align.CENTER
        canvas.drawText(s.status, w / 2, 24 * dp, text)
        text.textAlign = Paint.Align.LEFT
        mid.textSize = 16 * dp
        s.feed.forEachIndexed { i, line -> canvas.drawText(line, w / 2, 50 * dp + i * 22 * dp, mid) }
        mid.textSize = 18 * dp

        // Muzzle flash: brief warm glow from where the gun is.
        val sinceShot = now - s.muzzleAt
        if (sinceShot < 70) {
            val a = 1f - sinceShot / 70f
            fill.shader = RadialGradient(
                w / 2, h * 0.62f, max(w, h) * 0.5f,
                Color.argb((150 * a).toInt(), 255, 220, 140), Color.TRANSPARENT, Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, fill)
            fill.shader = null
        }

        // Took damage: red edges. Low health: slow red pulse.
        val sinceHurt = now - s.hurtAt
        val hurtA = if (sinceHurt < 500) 1f - sinceHurt / 500f else 0f
        val low = s.hp in 1..29
        val pulse = if (low) 0.35f + 0.25f * sin(now / 180.0).toFloat() else 0f
        val edge = max(hurtA, pulse)
        if (edge > 0f) {
            fill.shader = RadialGradient(
                w / 2, h / 2, max(w, h) * 0.7f,
                intArrayOf(Color.TRANSPARENT, Color.argb((210 * edge).toInt(), 220, 0, 0)),
                floatArrayOf(0.45f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, fill)
            fill.shader = null
        }

        s.centerTitle?.let { canvas.drawText(it, w / 2, h * 0.3f, big) }
        s.centerSub?.let { canvas.drawText(it, w / 2, h * 0.3f + 30 * dp, mid) }
    }

    // ---- death screen ---------------------------------------------------------

    private fun drawDeathScreen(canvas: Canvas, s: State, w: Float, h: Float, now: Long) {
        canvas.drawColor(Color.argb(170, 70, 0, 0))
        big.color = Color.rgb(255, 82, 82)
        big.textSize = 56 * dp
        canvas.drawText("YOU DIED", w / 2, h * 0.32f, big)
        big.textSize = 40 * dp
        big.color = Color.WHITE
        val by = s.deadBy?.let { "Killed by $it" + if (s.deadHeadshot) " · headshot" else "" } ?: ""
        canvas.drawText(by, w / 2, h * 0.32f + 36 * dp, mid)

        // Countdown ring.
        val secs = s.respawnSecs ?: return
        val cx = w / 2
        val cy = h * 0.66f
        val r = 46 * dp
        stroke.color = Color.argb(90, 255, 255, 255)
        stroke.strokeWidth = 6 * dp
        canvas.drawCircle(cx, cy, r, stroke)
        val frac = (now % 1000) / 1000f
        stroke.color = Color.WHITE
        canvas.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, 360f * (1f - frac), false, stroke)
        stroke.strokeWidth = 3 * dp
        big.textSize = 44 * dp
        canvas.drawText(secs.toString(), cx, cy + 16 * dp, big)
        big.textSize = 40 * dp
        canvas.drawText("Respawning…", w / 2, cy + r + 30 * dp, mid)
    }

    // ---- target box -------------------------------------------------------------

    /** Maps 0..1 image coordinates to the screen, matching the camera's centre crop. */
    private fun mapRect(r: RectF, aspect: Float, w: Float, h: Float): RectF {
        val dispW: Float
        val dispH: Float
        if (w / h > aspect) { dispW = w; dispH = w / aspect } else { dispH = h; dispW = h * aspect }
        val ox = (w - dispW) / 2
        val oy = (h - dispH) / 2
        return RectF(ox + r.left * dispW, oy + r.top * dispH, ox + r.right * dispW, oy + r.bottom * dispH)
    }

    private fun drawBody(canvas: Canvas, s: State, w: Float, h: Float) {
        val d = s.detection ?: return
        val body = d.body ?: return
        if (!s.detectionFresh) return
        val color = s.targetColor ?: Color.WHITE
        stroke.color = color
        stroke.alpha = if (s.onTarget) 255 else 140
        val box = mapRect(body.box, d.imageAspect, w, h)
        val c = 18 * dp
        // Corner brackets rather than a full box: less clutter.
        canvas.drawLine(box.left, box.top, box.left + c, box.top, stroke)
        canvas.drawLine(box.left, box.top, box.left, box.top + c, stroke)
        canvas.drawLine(box.right, box.top, box.right - c, box.top, stroke)
        canvas.drawLine(box.right, box.top, box.right, box.top + c, stroke)
        canvas.drawLine(box.left, box.bottom, box.left + c, box.bottom, stroke)
        canvas.drawLine(box.left, box.bottom, box.left, box.bottom - c, stroke)
        canvas.drawLine(box.right, box.bottom, box.right - c, box.bottom, stroke)
        canvas.drawLine(box.right, box.bottom, box.right, box.bottom - c, stroke)
        body.head?.let {
            stroke.alpha = if (s.onHead) 255 else 70
            stroke.color = if (s.onHead) Color.rgb(255, 214, 0) else color
            canvas.drawOval(mapRect(it, d.imageAspect, w, h), stroke)
            stroke.color = color
        }
        stroke.alpha = 255
        s.targetLabel?.let {
            text.color = color
            canvas.drawText(it, box.left, max(box.top - 8 * dp, 70 * dp), text)
            text.color = Color.WHITE
        }
    }

    // ---- crosshair, hit markers, damage numbers -------------------------------

    private fun drawCrosshair(canvas: Canvas, s: State, cx: Float, cy: Float, now: Long) {
        val col = when {
            s.onHead -> Color.rgb(255, 214, 0)
            s.onTarget -> Color.rgb(255, 60, 60)
            else -> Color.WHITE
        }
        // The crosshair opens up a little right after each shot.
        val kick = (1f - ((now - s.muzzleAt) / 150f)).coerceIn(0f, 1f)
        stroke.color = col
        stroke.strokeWidth = 2.5f * dp
        val gap = (7 + 6 * kick) * dp
        val len = 16 * dp
        canvas.drawLine(cx - gap - len, cy, cx - gap, cy, stroke)
        canvas.drawLine(cx + gap, cy, cx + gap + len, cy, stroke)
        canvas.drawLine(cx, cy - gap - len, cx, cy - gap, stroke)
        canvas.drawLine(cx, cy + gap, cx, cy + gap + len, stroke)
        fill.color = col
        canvas.drawCircle(cx, cy, 2.5f * dp, fill)
        val head = now - s.headMarkerAt < 260
        if (now - s.hitMarkerAt < 180 || head) {
            stroke.color = if (head) Color.rgb(255, 82, 82) else Color.WHITE
            stroke.strokeWidth = (if (head) 4.5f else 3.5f) * dp
            val a = 10 * dp
            val b = (if (head) 28 else 22) * dp
            canvas.drawLine(cx - b, cy - b, cx - a, cy - a, stroke)
            canvas.drawLine(cx + b, cy - b, cx + a, cy - a, stroke)
            canvas.drawLine(cx - b, cy + b, cx - a, cy + a, stroke)
            canvas.drawLine(cx + b, cy + b, cx + a, cy + a, stroke)
        }
        stroke.strokeWidth = 3 * dp
    }

    private fun drawPopups(canvas: Canvas, s: State, cx: Float, cy: Float, now: Long) {
        mid.isFakeBoldText = true
        for ((i, p) in s.popups.withIndex()) {
            val age = (now - p.at).coerceAtLeast(0)
            if (age > 800) continue
            val k = age / 800f
            mid.color = p.color
            mid.alpha = (255 * (1f - k)).toInt()
            canvas.drawText(p.text, cx + 60 * dp, cy - 30 * dp - k * 40 * dp - i * 4 * dp, mid)
        }
        mid.color = Color.WHITE
        mid.alpha = 255
        mid.isFakeBoldText = false
    }

    // ---- weapon picture -----------------------------------------------------------

    private fun drawWeapon(canvas: Canvas, s: State, w: Float, h: Float, now: Long) {
        val path = if (s.rifle) riflePath else pistolPath
        val unitW = if (s.rifle) 200f else 100f
        val targetW = if (s.rifle) min(w * 0.42f, h * 0.95f) else min(w * 0.22f, h * 0.48f)
        val scale = targetW / unitW

        // Recoil: kick back and up, then settle. Reloading: dip down and tilt.
        val sinceShot = (now - s.muzzleAt).toFloat()
        val recoil = if (sinceShot < 140f) sin((1f - sinceShot / 140f) * Math.PI / 2).toFloat() else 0f
        val reload = s.reload
        val dip = if (reload != null) sin(reload * Math.PI).toFloat() else 0f
        val swapK = ((now - s.swapAt) / 250f).coerceIn(0f, 1f)
        val raise = (1f - swapK) * h * 0.25f

        canvas.save()
        canvas.translate(
            w / 2 - targetW * 0.35f - recoil * 10 * dp,
            h - 60 * scale * 0.75f + recoil * 6 * dp + dip * h * 0.12f + raise,
        )
        canvas.rotate(-14f - recoil * (if (s.rifle) 3f else 8f) + dip * 22f)
        canvas.scale(scale, scale)

        fill.shader = LinearGradient(0f, 0f, 0f, 60f, Color.rgb(74, 80, 88), Color.rgb(20, 22, 25), Shader.TileMode.CLAMP)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.color = Color.argb(200, 150, 158, 168)
        stroke.strokeWidth = 1.2f
        canvas.drawPath(path, stroke)
        stroke.strokeWidth = 3 * dp

        // Muzzle flash at the barrel tip.
        if (sinceShot < 60f) {
            val tipX = unitW
            val tipY = if (s.rifle) 23f else 14f
            val a = 1f - sinceShot / 60f
            fill.shader = RadialGradient(
                tipX + 8f, tipY, 26f,
                intArrayOf(Color.argb((255 * a).toInt(), 255, 255, 220), Color.argb((200 * a).toInt(), 255, 170, 40), Color.TRANSPARENT),
                floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(tipX + 8f, tipY, 26f, fill)
            fill.shader = null
        }
        canvas.restore()
    }

    // ---- health and ammo panels -------------------------------------------------

    private fun drawHealth(canvas: Canvas, s: State, now: Long) {
        val x = 16 * dp
        val y = 16 * dp
        val bh = 18 * dp
        val bw = 170 * dp
        // Heart icon.
        canvas.save()
        canvas.translate(x, y - 1 * dp)
        canvas.scale(bh / 20f * 1.1f, bh / 20f * 1.1f)
        fill.color = if (s.hp in 1..29 && (now / 300) % 2 == 0L) Color.rgb(255, 120, 120) else Color.rgb(244, 67, 54)
        canvas.drawPath(heartPath, fill)
        canvas.restore()

        val bx = x + 28 * dp
        fill.color = Color.argb(150, 0, 0, 0)
        canvas.drawRoundRect(bx, y, bx + bw, y + bh, bh / 2, bh / 2, fill)
        val frac = s.hp.toFloat() / s.maxHp
        fill.color = when {
            frac > 0.5f -> Color.rgb(76, 175, 80)
            frac > 0.25f -> Color.rgb(255, 193, 7)
            else -> Color.rgb(244, 67, 54)
        }
        if (frac > 0f) canvas.drawRoundRect(bx, y, bx + bw * frac, y + bh, bh / 2, bh / 2, fill)
        text.textAlign = Paint.Align.LEFT
        text.isFakeBoldText = true
        canvas.drawText("${s.hp}", bx + 8 * dp, y + bh - 4 * dp, text)
        text.isFakeBoldText = false
        if (s.regenerating) {
            val blink = 0.5f + 0.5f * sin(now / 150.0).toFloat()
            text.color = Color.argb((255 * blink).toInt(), 129, 255, 140)
            canvas.drawText("+ healing", bx + bw + 10 * dp, y + bh - 4 * dp, text)
            text.color = Color.WHITE
        }
        fill.color = s.myColor
        canvas.drawCircle(bx + bw - 10 * dp, y + bh / 2, 5 * dp, fill)
    }

    private fun drawAmmo(canvas: Canvas, s: State, now: Long) {
        val x = 16 * dp
        val y = 16 * dp + 18 * dp + 12 * dp

        // Small weapon icon + name.
        canvas.save()
        val iconW = if (s.rifle) 64 * dp else 34 * dp
        val unitW = if (s.rifle) 200f else 100f
        canvas.translate(x, y)
        canvas.scale(iconW / unitW, iconW / unitW)
        fill.color = Color.WHITE
        canvas.drawPath(if (s.rifle) riflePath else pistolPath, fill)
        canvas.restore()
        canvas.drawText(s.weapon, x + iconW + 8 * dp, y + 16 * dp, text)

        // Bullet icon + count.
        val ay = y + 30 * dp
        canvas.save()
        canvas.translate(x, ay)
        canvas.scale(1.2f * dp, 1.2f * dp)
        fill.color = Color.rgb(255, 202, 40)
        canvas.drawPath(bulletPath, fill)
        canvas.restore()
        val reload = s.reload
        val tx = x + 18 * dp
        if (reload != null) {
            ammoText.color = Color.rgb(255, 202, 40)
            canvas.drawText("RELOADING", tx, ay + 22 * dp, ammoText)
            ammoText.color = Color.WHITE
            fill.color = Color.argb(120, 0, 0, 0)
            canvas.drawRect(tx, ay + 28 * dp, tx + 140 * dp, ay + 33 * dp, fill)
            fill.color = Color.rgb(255, 202, 40)
            canvas.drawRect(tx, ay + 28 * dp, tx + 140 * dp * reload, ay + 33 * dp, fill)
        } else {
            ammoText.color = when {
                s.ammo == 0 -> Color.rgb(255, 82, 82)
                s.ammo <= s.mag / 4 -> Color.rgb(255, 202, 40)
                else -> Color.WHITE
            }
            val count = "${s.ammo}"
            canvas.drawText(count, tx, ay + 22 * dp, ammoText)
            ammoText.color = Color.WHITE
            val cw = ammoText.measureText(count)
            canvas.drawText("/ ${s.mag}", tx + cw + 6 * dp, ay + 22 * dp, text)
            // Magazine pips: one per round.
            val pip = if (s.mag > 15) 3.5f * dp else 6 * dp
            for (i in 0 until s.mag) {
                fill.color = if (i < s.ammo) Color.WHITE else Color.argb(70, 255, 255, 255)
                canvas.drawRect(tx + i * (pip + 2 * dp), ay + 29 * dp, tx + i * (pip + 2 * dp) + pip, ay + 36 * dp, fill)
            }
        }
    }

    private fun drawScoreboard(canvas: Canvas, s: State, w: Float) {
        if (s.rows.size <= 1) return
        val right = w - 76 * dp
        var y = 30 * dp
        text.textAlign = Paint.Align.RIGHT
        for (r in s.rows.sortedByDescending { it.kills }.take(8)) {
            val label = (if (r.isMe) "▶ " else "") + "${r.name}  ${r.kills}/${r.deaths}" + if (r.alive) "" else " ☠"
            text.alpha = if (r.alive) 255 else 130
            canvas.drawText(label, right, y, text)
            fill.color = r.color
            canvas.drawCircle(right - text.measureText(label) - 10 * dp, y - 5 * dp, 6 * dp, fill)
            y += 22 * dp
        }
        text.alpha = 255
        text.textAlign = Paint.Align.LEFT
    }

    // ---- shapes ---------------------------------------------------------------------

    /** Side view of a pistol facing right, in a 100 x 60 box. */
    private fun buildPistol() = Path().apply {
        // Slide
        moveTo(8f, 6f); lineTo(98f, 6f); lineTo(100f, 9f); lineTo(100f, 22f); lineTo(8f, 22f); close()
        // Frame and grip
        moveTo(14f, 22f); lineTo(84f, 22f); lineTo(84f, 29f); lineTo(46f, 29f)
        lineTo(42f, 31f); lineTo(36f, 58f); lineTo(14f, 58f); lineTo(20f, 30f); lineTo(14f, 28f); close()
        // Trigger guard
        moveTo(46f, 29f); lineTo(64f, 29f); quadTo(64f, 41f, 52f, 41f); lineTo(44f, 41f); lineTo(44f, 37f)
        lineTo(52f, 37f); quadTo(59f, 37f, 59f, 31f); lineTo(46f, 31f); close()
        // Rear sight
        moveTo(12f, 6f); lineTo(12f, 2f); lineTo(18f, 2f); lineTo(18f, 6f); close()
        // Front sight
        moveTo(90f, 6f); lineTo(91f, 2.5f); lineTo(94f, 2.5f); lineTo(95f, 6f); close()
    }

    /** Side view of a rifle facing right, in a 200 x 60 box. */
    private fun buildRifle() = Path().apply {
        // Stock
        moveTo(0f, 20f); lineTo(36f, 16f); lineTo(44f, 18f); lineTo(44f, 34f); lineTo(30f, 36f); lineTo(4f, 44f); lineTo(0f, 40f); close()
        // Receiver
        moveTo(42f, 14f); lineTo(124f, 14f); lineTo(124f, 32f); lineTo(42f, 32f); close()
        // Handguard
        moveTo(122f, 16f); lineTo(172f, 16f); lineTo(172f, 30f); lineTo(122f, 30f); close()
        // Barrel and muzzle
        moveTo(170f, 20f); lineTo(194f, 20f); lineTo(194f, 26f); lineTo(170f, 26f); close()
        moveTo(192f, 18.5f); lineTo(200f, 18.5f); lineTo(200f, 27.5f); lineTo(192f, 27.5f); close()
        // Pistol grip
        moveTo(58f, 32f); lineTo(72f, 32f); lineTo(68f, 54f); lineTo(56f, 54f); close()
        // Magazine (curved)
        moveTo(90f, 32f); lineTo(106f, 32f); quadTo(108f, 46f, 114f, 58f); lineTo(100f, 60f); quadTo(93f, 47f, 90f, 32f); close()
        // Scope and mounts
        moveTo(62f, 4f); lineTo(112f, 4f); lineTo(116f, 2f); lineTo(116f, 12f); lineTo(112f, 10f); lineTo(62f, 10f); close()
        moveTo(70f, 10f); lineTo(76f, 10f); lineTo(76f, 14f); lineTo(70f, 14f); close()
        moveTo(98f, 10f); lineTo(104f, 10f); lineTo(104f, 14f); lineTo(98f, 14f); close()
    }

    /** A bullet standing up, in a 10 x 20 box. */
    private fun buildBullet() = Path().apply {
        moveTo(2f, 8f); quadTo(2f, 0f, 5f, 0f); quadTo(8f, 0f, 8f, 8f); lineTo(8f, 20f); lineTo(2f, 20f); close()
    }

    /** A heart, in a 20 x 18 box. */
    private fun buildHeart() = Path().apply {
        moveTo(10f, 18f)
        cubicTo(-6f, 8f, 3f, -4f, 10f, 4f)
        cubicTo(17f, -4f, 26f, 8f, 10f, 18f)
        close()
    }
}
