package com.lenstag.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

/** Everything drawn on top of the camera picture. The game screen fills [state] and calls invalidate(). */
class HudView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    data class Row(val name: String, val color: Int, val kills: Int, val deaths: Int, val isMe: Boolean, val alive: Boolean)

    class State {
        var hp = 100
        var maxHp = 100
        var myColor = Color.WHITE
        var weapon = ""
        var ammo = 0
        var mag = 0
        var reload: Float? = null
        var status = ""
        var rows: List<Row> = emptyList()
        var detection: Detection? = null
        var detectionFresh = false
        var onTarget = false
        var targetLabel: String? = null
        var targetColor: Int? = null
        var centerTitle: String? = null
        var centerSub: String? = null
        var feed: List<String> = emptyList()
        var muzzleAt = 0L
        var hitMarkerAt = 0L
        var hurtAt = 0L
    }

    val state = State()

    private val dp = resources.displayMetrics.density
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15 * dp
        setShadowLayer(4 * dp, 0f, 0f, Color.BLACK)
    }
    private val big = Paint(text).apply { textSize = 34 * dp; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    private val mid = Paint(text).apply { textSize = 18 * dp; textAlign = Paint.Align.CENTER }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * dp }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.elapsedRealtime()
        val w = width.toFloat()
        val h = height.toFloat()
        val s = state

        drawBody(canvas, s, w, h)
        drawCrosshair(canvas, s, w / 2, h / 2, now)
        drawHealthAndAmmo(canvas, s)
        drawScoreboard(canvas, s, w)

        // Connection status, top centre.
        text.textAlign = Paint.Align.CENTER
        canvas.drawText(s.status, w / 2, 24 * dp, text)
        text.textAlign = Paint.Align.LEFT

        // Event feed, bottom centre.
        mid.textSize = 15 * dp
        s.feed.forEachIndexed { i, line -> canvas.drawText(line, w / 2, h - 24 * dp - i * 20 * dp, mid) }
        mid.textSize = 18 * dp

        // Muzzle flash: brief warm glow from the bottom-right (where the gun is).
        val sinceShot = now - s.muzzleAt
        if (sinceShot < 70) {
            val a = (1f - sinceShot / 70f)
            fill.shader = RadialGradient(
                w * 0.85f, h, max(w, h) * 0.6f,
                Color.argb((180 * a).toInt(), 255, 230, 150), Color.TRANSPARENT, Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, fill)
            fill.shader = null
        }

        // Took damage: red edges.
        val sinceHurt = now - s.hurtAt
        if (sinceHurt < 450) {
            val a = 1f - sinceHurt / 450f
            fill.shader = RadialGradient(
                w / 2, h / 2, max(w, h) * 0.7f,
                intArrayOf(Color.TRANSPARENT, Color.argb((200 * a).toInt(), 255, 0, 0)),
                floatArrayOf(0.45f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, fill)
            fill.shader = null
        }

        // Big centre message (tagged / respawn / winner / warnings).
        s.centerTitle?.let {
            if (s.hp <= 0) canvas.drawColor(Color.argb(120, 60, 0, 0))
            canvas.drawText(it, w / 2, h * 0.32f, big)
        }
        s.centerSub?.let { canvas.drawText(it, w / 2, h * 0.32f + 30 * dp, mid) }
    }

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
        stroke.pathEffect = null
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
        body.torso?.let {
            stroke.alpha = 90
            canvas.drawRect(mapRect(it, d.imageAspect, w, h), stroke)
        }
        stroke.alpha = 255
        s.targetLabel?.let {
            text.color = color
            canvas.drawText(it, box.left, max(box.top - 8 * dp, 40 * dp), text)
            text.color = Color.WHITE
        }
    }

    private fun drawCrosshair(canvas: Canvas, s: State, cx: Float, cy: Float, now: Long) {
        val col = if (s.onTarget) Color.rgb(255, 60, 60) else Color.WHITE
        stroke.color = col
        stroke.strokeWidth = 2.5f * dp
        val gap = 7 * dp
        val len = 16 * dp
        canvas.drawLine(cx - gap - len, cy, cx - gap, cy, stroke)
        canvas.drawLine(cx + gap, cy, cx + gap + len, cy, stroke)
        canvas.drawLine(cx, cy - gap - len, cx, cy - gap, stroke)
        canvas.drawLine(cx, cy + gap, cx, cy + gap + len, stroke)
        fill.color = col
        canvas.drawCircle(cx, cy, 2.5f * dp, fill)
        // Hit marker: an X flashes when a shot connects.
        if (now - s.hitMarkerAt < 180) {
            stroke.color = Color.rgb(255, 235, 59)
            stroke.strokeWidth = 3.5f * dp
            val a = 10 * dp
            val b = 22 * dp
            canvas.drawLine(cx - b, cy - b, cx - a, cy - a, stroke)
            canvas.drawLine(cx + b, cy - b, cx + a, cy - a, stroke)
            canvas.drawLine(cx - b, cy + b, cx - a, cy + a, stroke)
            canvas.drawLine(cx + b, cy + b, cx + a, cy + a, stroke)
        }
        stroke.strokeWidth = 3 * dp
    }

    private fun drawHealthAndAmmo(canvas: Canvas, s: State) {
        val x = 16 * dp
        val y = 16 * dp
        val bw = 180 * dp
        val bh = 18 * dp
        fill.color = Color.argb(140, 0, 0, 0)
        canvas.drawRoundRect(x, y, x + bw, y + bh, bh / 2, bh / 2, fill)
        val frac = s.hp.toFloat() / s.maxHp
        fill.color = when {
            frac > 0.5f -> Color.rgb(76, 175, 80)
            frac > 0.25f -> Color.rgb(255, 193, 7)
            else -> Color.rgb(244, 67, 54)
        }
        if (frac > 0f) canvas.drawRoundRect(x, y, x + bw * frac, y + bh, bh / 2, bh / 2, fill)
        fill.color = s.myColor
        canvas.drawCircle(x + bw + 16 * dp, y + bh / 2, 8 * dp, fill)
        text.textAlign = Paint.Align.LEFT
        canvas.drawText("${s.hp} HP", x + 8 * dp, y + bh - 4 * dp, text)

        val ammoY = y + bh + 26 * dp
        val reload = s.reload
        if (reload != null) {
            canvas.drawText("${s.weapon}  RELOADING", x, ammoY, text)
            fill.color = Color.WHITE
            canvas.drawRect(x, ammoY + 6 * dp, x + 120 * dp * reload, ammoY + 10 * dp, fill)
        } else {
            canvas.drawText("${s.weapon}  ${s.ammo} / ${s.mag}", x, ammoY, text)
        }
    }

    private fun drawScoreboard(canvas: Canvas, s: State, w: Float) {
        if (s.rows.size <= 1) return
        val right = w - 76 * dp
        var y = 30 * dp
        text.textAlign = Paint.Align.RIGHT
        for (r in s.rows.sortedByDescending { it.kills }.take(8)) {
            val label = (if (r.isMe) "▶ " else "") + "${r.name}  ${r.kills}/${r.deaths}"
            text.alpha = if (r.alive) 255 else 120
            canvas.drawText(label, right, y, text)
            fill.color = r.color
            canvas.drawCircle(right - text.measureText(label) - 10 * dp, y - 5 * dp, 6 * dp, fill)
            y += 22 * dp
        }
        text.alpha = 255
        text.textAlign = Paint.Align.LEFT
    }
}
