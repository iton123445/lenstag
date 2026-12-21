package com.lenstag.game

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Everything drawn on top of the camera picture. The game screen fills [state] and calls invalidate(). */
class HudView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    data class Row(val name: String, val color: Int, val kills: Int, val deaths: Int, val isMe: Boolean, val alive: Boolean)

    /** A number that floats up from the crosshair when a shot lands, e.g. "-25" or "HEADSHOT -50". */
    data class Popup(val text: String, val color: Int, val at: Long)

    /** One line in the kill feed, e.g. "Ana ▸ Ben" or "Ben respawned". */
    data class FeedItem(val text: String, val color: Int, val at: Long)

    /** A big announcement across the top of the screen: "ENEMY DOWN", "BACK IN THE FIGHT"... */
    data class Banner(val title: String, val sub: String, val color: Int, val at: Long)

    /** End of the match. [victory] is true on the winner's phone. */
    data class MatchEnd(val victory: Boolean, val winner: String, val at: Long, val sub: String = "$winner wins the match")

    class State {
        var hp = 100
        var maxHp = 100
        var regenerating = false
        var myColor = Color.WHITE
        var weapon = ""
        /** Which gun is in hand: "pistol", "rifle", "shotgun" or "sniper". */
        var gun = "pistol"
        /** Any long gun (held with both hands at the shoulder). */
        val rifle get() = gun != "pistol"
        /** 1 = streak damage boost just started, falling to 0 as it runs out; 0 = no boost. */
        var boost = 0f
        /** Where the last shot that hit me came from, in degrees from straight ahead (clockwise), and when. */
        var hitFromDeg: Float? = null
        var hitFromAt = 0L
        /** Kills a team needs, for the team score box. */
        var teamTarget = 15
        /** 0 = gun at the hip, 1 = aiming down the sights. */
        var scope = 0f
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
        /** Health of the player under the crosshair, as their phone last reported it. */
        var targetHp: Int? = null
        /** The crosshair is on a teammate: shots won't hurt them. */
        var aimingAtTeammate = false
        /** Kills per team in a team match, null in free-for-all. */
        var teamScores: List<Pair<com.lenstag.core.Team, Int>>? = null
        var centerTitle: String? = null
        var centerSub: String? = null
        var feed: List<FeedItem> = emptyList()
        var banner: Banner? = null
        var matchEnd: MatchEnd? = null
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
    private val shotgunPath = buildShotgun()
    private val sniperPath = buildSniper()

    /** Small side-view outline of the gun in hand, and the width of its box. */
    private fun iconFor(s: State): Pair<Path, Float> = when (s.gun) {
        "rifle" -> riflePath to 200f
        "shotgun" -> shotgunPath to 200f
        "sniper" -> sniperPath to 200f
        else -> pistolPath to 100f
    }
    private val bulletPath = buildBullet()
    private val heartPath = buildHeart()

    /** First-person gun pictures rendered by tools/weapon-render, with the muzzle's spot in each. */
    private class GunArt(val bitmap: Bitmap, val muzzleX: Float, val muzzleY: Float, val ads: Bitmap?, val adsMuzzleY: Float)
    private val gunArt: Map<String, GunArt> = loadGunArt()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    private fun loadGunArt(): Map<String, GunArt> = runCatching {
        val json = JSONObject(context.assets.open("weapons/weapons.json").bufferedReader().use { it.readText() })
        listOf("rifle", "pistol", "shotgun", "sniper").mapNotNull { name ->
            val bmp = context.assets.open("weapons/$name.webp").use { BitmapFactory.decodeStream(it) } ?: return@mapNotNull null
            val info = json.getJSONObject(name)
            val m = info.getJSONArray("muzzle")
            val ads = runCatching { context.assets.open("weapons/${name}_ads.webp").use { BitmapFactory.decodeStream(it) } }.getOrNull()
            val adsY = info.optJSONArray("adsMuzzle")?.getDouble(1)?.toFloat() ?: m.getDouble(1).toFloat()
            name to GunArt(bmp, m.getDouble(0).toFloat(), m.getDouble(1).toFloat(), ads, adsY)
        }.toMap()
    }.getOrDefault(emptyMap())

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.elapsedRealtime()
        val w = width.toFloat()
        val h = height.toFloat()
        val s = state

        val end = s.matchEnd
        if (end != null) {
            drawMatchEnd(canvas, s, end, w, h, now)
            return
        }
        if (s.respawnSecs != null) {
            drawDeathScreen(canvas, s, w, h, now)
            drawHealth(canvas, s, now)
            drawScoreboard(canvas, s, w)
            return
        }

        drawBody(canvas, s, w, h)
        drawWeapon(canvas, s, w, h, now)
        if (s.scope < 0.6f) drawCrosshair(canvas, s, w / 2, h / 2, now) else drawScopeReticle(canvas, s, w, h, now)
        drawPopups(canvas, s, w / 2, h / 2, now)
        drawHitDirection(canvas, s, w, h, now)
        drawHealth(canvas, s, now)
        drawAmmo(canvas, s, now)
        drawScoreboard(canvas, s, w)

        // Connection status, top centre, with the event feed under it.
        text.textAlign = Paint.Align.CENTER
        canvas.drawText(s.status, w / 2, 24 * dp, text)
        text.textAlign = Paint.Align.LEFT
        val scoreH = drawTeamScore(canvas, s, w)
        drawFeed(canvas, s, w, now, scoreH)
        drawBanner(canvas, s, w, h, now)

        // Muzzle flash: brief warm glow over the whole picture, from the gun.
        val sinceShot = now - s.muzzleAt
        if (sinceShot < 70) {
            val a = 1f - sinceShot / 70f
            fill.shader = RadialGradient(
                w / 2, h * 0.6f, max(w, h) * 0.5f,
                Color.argb((110 * a).toInt(), 255, 220, 140), Color.TRANSPARENT, Shader.TileMode.CLAMP,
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
        val labelY = max(box.top - 8 * dp, 70 * dp)
        s.targetLabel?.let {
            text.color = color
            canvas.drawText(it, box.left, labelY, text)
            text.color = Color.WHITE
        }
        s.targetHp?.let { hp ->
            // Enemy health bar under their name.
            val bw = max(box.width(), 90 * dp).coerceAtMost(200 * dp)
            val by = labelY + 6 * dp
            val bh = 7 * dp
            fill.color = Color.argb(160, 0, 0, 0)
            canvas.drawRoundRect(box.left, by, box.left + bw, by + bh, bh / 2, bh / 2, fill)
            val frac = hp.coerceIn(0, s.maxHp) / s.maxHp.toFloat()
            fill.color = when {
                frac > 0.5f -> Color.rgb(76, 175, 80)
                frac > 0.25f -> Color.rgb(255, 193, 7)
                else -> Color.rgb(244, 67, 54)
            }
            if (frac > 0f) canvas.drawRoundRect(box.left, by, box.left + bw * frac, by + bh, bh / 2, bh / 2, fill)
            text.textSize = 12 * dp
            canvas.drawText("$hp HP", box.left + bw + 6 * dp, by + bh, text)
            text.textSize = 15 * dp
        }
    }

    // ---- crosshair, hit markers, damage numbers -------------------------------

    private fun drawCrosshair(canvas: Canvas, s: State, cx: Float, cy: Float, now: Long) {
        val col = when {
            s.aimingAtTeammate -> Color.rgb(105, 240, 174)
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
        val art = gunArt[s.gun] ?: return drawWeaponShape(canvas, s, w, h, now)
        // The picture is a full 16:9 first-person frame with the gun at the bottom centre:
        // fit it to the screen height and centre it.
        val ih = h
        val iw = ih * art.bitmap.width / art.bitmap.height
        val sinceShot = (now - s.muzzleAt).toFloat()
        val kickMs = when (s.gun) { "rifle" -> 90f; "shotgun" -> 260f; "sniper" -> 320f; else -> 150f }
        val kick = when (s.gun) { "rifle" -> 1f; "shotgun" -> 2.6f; "sniper" -> 2.2f; else -> 1.6f }
        val recoil = if (sinceShot < kickMs) sin((1f - sinceShot / kickMs) * Math.PI / 2).toFloat() else 0f
        val reload = s.reload
        val dip = if (reload != null) sin(reload * Math.PI).toFloat() else 0f
        val swapK = ((now - s.swapAt) / 300f).coerceIn(0f, 1f)
        val raise = (1f - swapK) * (1f - swapK)
        // Gentle breathing sway so the gun feels held, not pasted on.
        val swayX = sin(now / 900.0).toFloat() * 4 * dp
        val swayY = cos(now / 450.0).toFloat() * 2.5f * dp

        val left = (w - iw) / 2 + swayX
        val top = h - ih + swayY + recoil * 11f * kick * dp + dip * h * 0.35f + raise * h * 0.6f
        canvas.save()
        // Pivot around the bottom centre: the gun kicks up and tilts on reload.
        canvas.rotate(-recoil * 1.6f * kick + dip * 18f, w / 2, h)
        val k = s.scope
        if (k < 1f) {
            // Hip picture slides down and fades as the gun comes up to the eye.
            val drop = k * h * 0.25f
            bitmapPaint.alpha = (255 * (1f - k)).toInt()
            canvas.drawBitmap(art.bitmap, null, RectF(left, top + drop, left + iw, top + ih + drop), bitmapPaint)
        }
        if (k > 0f && art.ads != null) {
            // Aimed picture rises into place and grows slightly, like bringing the sight to your eye.
            val grow = 0.85f + 0.15f * k
            val aw = iw * grow
            val ah = ih * grow
            val ax = (w - aw) / 2 + swayX * 0.3f
            val ay = (h - ah) / 2 + (1f - k) * h * 0.2f + (top - (h - ih) - swayY)
            bitmapPaint.alpha = (255 * k).toInt()
            canvas.drawBitmap(art.ads, null, RectF(ax, ay, ax + aw, ay + ah), bitmapPaint)
        }
        bitmapPaint.alpha = 255

        if (sinceShot < 60f) {
            val mx = left + art.muzzleX * iw
            val muzzleY = art.muzzleY + (art.adsMuzzleY - art.muzzleY) * k
            val my = top + muzzleY * ih - recoil * 4 * dp
            val a = 1f - sinceShot / 60f
            val r = (when (s.gun) { "rifle" -> 34f; "shotgun" -> 60f; "sniper" -> 52f; else -> 42f }) * dp * (0.8f + 0.4f * a)
            fill.shader = RadialGradient(
                mx, my, r,
                intArrayOf(Color.argb((255 * a).toInt(), 255, 255, 225), Color.argb((210 * a).toInt(), 255, 170, 40), Color.TRANSPARENT),
                floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(mx, my, r, fill)
            fill.shader = null
            // A few spikes so it reads as a flash, not a glow.
            stroke.color = Color.argb((230 * a).toInt(), 255, 230, 150)
            stroke.strokeWidth = 3 * dp
            val spin = (s.muzzleAt % 90).toFloat()
            for (k in 0 until 5) {
                val ang = Math.toRadians((spin + k * 72).toDouble())
                canvas.drawLine(mx, my, mx + cos(ang).toFloat() * r * 1.3f, my + sin(ang).toFloat() * r * 1.3f, stroke)
            }
        }
        canvas.restore()
    }

    /** While aimed: a glowing red dot for the rifle's sight, a dark ring round the edges for both guns. */
    private fun drawScopeReticle(canvas: Canvas, s: State, w: Float, h: Float, now: Long) {
        val a = ((s.scope - 0.6f) / 0.4f).coerceIn(0f, 1f)
        if (s.gun == "sniper") return drawSniperScope(canvas, s, w, h, now, a)
        fill.shader = RadialGradient(
            w / 2, h / 2, max(w, h) * 0.62f,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb((150 * a).toInt(), 0, 0, 0)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, fill)
        fill.shader = null
        val cx = w / 2
        val cy = h / 2
        val color = when {
            s.onHead -> Color.rgb(255, 214, 0)
            s.onTarget -> Color.rgb(255, 60, 60)
            else -> Color.rgb(255, 40, 40)
        }
        if (s.gun == "rifle") {
            fill.shader = RadialGradient(
                cx, cy, 9 * dp,
                intArrayOf(withAlpha(color, (255 * a).toInt()), withAlpha(color, (90 * a).toInt()), Color.TRANSPARENT),
                floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, 9 * dp, fill)
            fill.shader = null
        } else {
            // Pistol: the sights are the aim; add a tiny dot so the exact centre is clear.
            fill.color = withAlpha(color, (220 * a).toInt())
            canvas.drawCircle(cx, cy, 2 * dp, fill)
        }
        // Hit markers still show while aiming.
        val head = now - s.headMarkerAt < 260
        if (now - s.hitMarkerAt < 180 || head) {
            stroke.color = if (head) Color.rgb(255, 82, 82) else Color.WHITE
            stroke.strokeWidth = 3 * dp
            val i = 12 * dp
            val o = 22 * dp
            canvas.drawLine(cx - o, cy - o, cx - i, cy - i, stroke)
            canvas.drawLine(cx + o, cy - o, cx + i, cy - i, stroke)
            canvas.drawLine(cx - o, cy + o, cx - i, cy + i, stroke)
            canvas.drawLine(cx + o, cy + o, cx + i, cy + i, stroke)
        }
    }

    /** Full-screen sniper scope: black all round a round lens, fine crosshair with range marks. */
    private fun drawSniperScope(canvas: Canvas, s: State, w: Float, h: Float, now: Long, a: Float) {
        val cx = w / 2
        val cy = h / 2
        val r = h * 0.47f
        val mask = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(0f, 0f, w, h, Path.Direction.CW)
            addCircle(cx, cy, r, Path.Direction.CW)
        }
        fill.color = Color.argb((255 * a).toInt(), 0, 0, 0)
        canvas.drawPath(mask, fill)
        // Lens edge: dark rim fading inwards.
        fill.shader = RadialGradient(
            cx, cy, r,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb((200 * a).toInt(), 0, 0, 0)),
            floatArrayOf(0f, 0.85f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r, fill)
        fill.shader = null
        val color = when {
            s.onHead -> Color.rgb(255, 214, 0)
            s.onTarget -> Color.rgb(255, 60, 60)
            else -> Color.BLACK
        }
        // Thick outer posts, thin lines towards the middle.
        stroke.color = withAlpha(Color.BLACK, (230 * a).toInt())
        stroke.strokeWidth = 5 * dp
        canvas.drawLine(cx - r, cy, cx - r * 0.35f, cy, stroke)
        canvas.drawLine(cx + r * 0.35f, cy, cx + r, cy, stroke)
        canvas.drawLine(cx, cy + r * 0.35f, cx, cy + r, stroke)
        stroke.color = withAlpha(color, (230 * a).toInt())
        stroke.strokeWidth = 1.5f * dp
        canvas.drawLine(cx - r * 0.35f, cy, cx + r * 0.35f, cy, stroke)
        canvas.drawLine(cx, cy - r, cx, cy + r * 0.35f, stroke)
        fill.color = withAlpha(color, (230 * a).toInt())
        for (i in 1..4) {
            val d = r * 0.08f * i
            canvas.drawCircle(cx - d, cy, 2 * dp, fill)
            canvas.drawCircle(cx + d, cy, 2 * dp, fill)
            canvas.drawCircle(cx, cy + d, 2 * dp, fill)
        }
        fill.color = withAlpha(Color.rgb(255, 40, 40), (255 * a).toInt())
        canvas.drawCircle(cx, cy, 2.5f * dp, fill)
        if (now - s.hitMarkerAt < 220 || now - s.headMarkerAt < 300) {
            stroke.color = if (now - s.headMarkerAt < 300) Color.rgb(255, 82, 82) else Color.WHITE
            stroke.strokeWidth = 3 * dp
            val i = 14 * dp
            val o = 26 * dp
            canvas.drawLine(cx - o, cy - o, cx - i, cy - i, stroke)
            canvas.drawLine(cx + o, cy - o, cx + i, cy - i, stroke)
            canvas.drawLine(cx - o, cy + o, cx - i, cy + i, stroke)
            canvas.drawLine(cx + o, cy + o, cx + i, cy + i, stroke)
        }
        stroke.strokeWidth = 3 * dp
    }

    /** Red arc round the crosshair pointing to where the last hit came from. */
    private fun drawHitDirection(canvas: Canvas, s: State, w: Float, h: Float, now: Long) {
        val deg = s.hitFromDeg ?: return
        val age = now - s.hitFromAt
        if (age > 1600) return
        val a = 1f - age / 1600f
        val cx = w / 2
        val cy = h / 2
        val r = min(w, h) * 0.3f
        canvas.save()
        canvas.rotate(deg, cx, cy)
        stroke.color = Color.argb((230 * a).toInt(), 255, 40, 40)
        stroke.strokeWidth = 7 * dp
        stroke.strokeCap = Paint.Cap.ROUND
        canvas.drawArc(cx - r, cy - r, cx + r, cy + r, -90f - 22f, 44f, false, stroke)
        stroke.strokeCap = Paint.Cap.BUTT
        fill.color = Color.argb((230 * a).toInt(), 255, 40, 40)
        val tip = Path().apply {
            moveTo(cx, cy - r - 22 * dp)
            lineTo(cx - 12 * dp, cy - r - 6 * dp)
            lineTo(cx + 12 * dp, cy - r - 6 * dp)
            close()
        }
        canvas.drawPath(tip, fill)
        canvas.restore()
        stroke.strokeWidth = 3 * dp
    }

    /** Fallback when the gun pictures can't be loaded: a flat side-view outline. */
    private fun drawWeaponShape(canvas: Canvas, s: State, w: Float, h: Float, now: Long) {
        val (path, unitW) = iconFor(s)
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

    // ---- kill feed and banners ---------------------------------------------------

    /** "RED 5 : 3 BLUE" under the status line in a team match. Returns the height it used. */
    private fun drawTeamScore(canvas: Canvas, s: State, w: Float): Float {
        val scores = s.teamScores ?: return 0f
        val y = 34 * dp
        val boxW = 64 * dp
        val boxH = 30 * dp
        for ((i, pair) in scores.withIndex()) {
            val (team, kills) = pair
            val left = if (i == 0) w / 2 - boxW - 4 * dp else w / 2 + 4 * dp
            fill.color = withAlpha(GameActivity.TEAM_COLORS.getValue(team), 210)
            canvas.drawRoundRect(left, y, left + boxW, y + boxH, 8 * dp, 8 * dp, fill)
            ammoText.textAlign = Paint.Align.CENTER
            ammoText.textSize = 20 * dp
            canvas.drawText("$kills", left + boxW / 2, y + boxH - 7 * dp, ammoText)
        }
        ammoText.textAlign = Paint.Align.LEFT
        ammoText.textSize = 26 * dp
        text.textAlign = Paint.Align.CENTER
        text.textSize = 11 * dp
        canvas.drawText("first to ${s.teamTarget}", w / 2, y + boxH + 13 * dp, text)
        text.textSize = 15 * dp
        text.textAlign = Paint.Align.LEFT
        return boxH + 20 * dp
    }

    private fun drawFeed(canvas: Canvas, s: State, w: Float, now: Long, offset: Float) {
        text.textAlign = Paint.Align.CENTER
        text.textSize = 14 * dp
        var y = 46 * dp + offset
        for (item in s.feed) {
            val age = now - item.at
            val slide = (age / 180f).coerceIn(0f, 1f)
            val fade = if (age > 3500) (1f - (age - 3500) / 500f).coerceIn(0f, 1f) else 1f
            val tw = text.measureText(item.text)
            val x = w / 2 + (1f - slide) * 60 * dp
            fill.color = Color.argb((140 * fade).toInt(), 0, 0, 0)
            canvas.drawRoundRect(x - tw / 2 - 12 * dp, y - 15 * dp, x + tw / 2 + 12 * dp, y + 6 * dp, 10 * dp, 10 * dp, fill)
            fill.color = item.color
            fill.alpha = (255 * fade).toInt()
            canvas.drawRect(x - tw / 2 - 12 * dp, y - 15 * dp, x - tw / 2 - 9 * dp, y + 6 * dp, fill)
            fill.alpha = 255
            text.color = item.color
            text.alpha = (255 * fade).toInt()
            canvas.drawText(item.text, x, y, text)
            y += 26 * dp
        }
        text.alpha = 255
        text.color = Color.WHITE
        text.textSize = 15 * dp
        text.textAlign = Paint.Align.LEFT
    }

    private fun drawBanner(canvas: Canvas, s: State, w: Float, h: Float, now: Long) {
        val b = s.banner ?: return
        val age = now - b.at
        if (age > 2200) return
        // Punch in (overshoot), hold, fade out.
        val inK = (age / 220f).coerceIn(0f, 1f)
        val pop = 1f + 0.35f * sin(inK * Math.PI).toFloat() * (1f - inK) + (1f - inK) * 0.6f
        val alpha = if (age > 1700) 1f - (age - 1700) / 500f else 1f
        val cy = h * 0.27f
        // Coloured stripe behind the words.
        fill.shader = LinearGradient(
            0f, 0f, w, 0f,
            intArrayOf(Color.TRANSPARENT, withAlpha(b.color, (150 * alpha).toInt()), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP,
        )
        val bandH = 34 * dp * inK
        canvas.drawRect(0f, cy - bandH, w, cy + bandH * 0.9f, fill)
        fill.shader = null
        canvas.save()
        canvas.scale(pop, pop, w / 2, cy)
        big.textSize = 36 * dp
        big.color = Color.WHITE
        big.alpha = (255 * alpha).toInt()
        canvas.drawText(b.title, w / 2, cy + 4 * dp, big)
        canvas.restore()
        mid.alpha = (255 * alpha).toInt()
        canvas.drawText(b.sub, w / 2, cy + 26 * dp, mid)
        mid.alpha = 255
        big.alpha = 255
        big.textSize = 40 * dp
    }

    private fun withAlpha(c: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    // ---- end of match ---------------------------------------------------------------

    private val confettiColors = intArrayOf(
        Color.rgb(255, 214, 0), Color.rgb(255, 82, 82), Color.rgb(64, 196, 255),
        Color.rgb(105, 240, 174), Color.rgb(224, 64, 251), Color.WHITE,
    )

    private fun drawMatchEnd(canvas: Canvas, s: State, end: MatchEnd, w: Float, h: Float, now: Long) {
        val age = (now - end.at).coerceAtLeast(0)
        val t = age / 1000f
        if (end.victory) {
            // Golden sunburst behind everything.
            canvas.drawColor(Color.argb(150, 20, 14, 0))
            val cx = w / 2
            val cy = h * 0.36f
            fill.color = Color.argb(40, 255, 214, 0)
            canvas.save()
            canvas.rotate(t * 12f, cx, cy)
            val ray = max(w, h)
            for (k in 0 until 12) {
                val p = Path()
                p.moveTo(cx, cy)
                val a1 = Math.toRadians(k * 30.0)
                val a2 = Math.toRadians(k * 30.0 + 12)
                p.lineTo(cx + cos(a1).toFloat() * ray, cy + sin(a1).toFloat() * ray)
                p.lineTo(cx + cos(a2).toFloat() * ray, cy + sin(a2).toFloat() * ray)
                p.close()
                canvas.drawPath(p, fill)
            }
            canvas.restore()
            drawConfetti(canvas, w, h, t)
        } else {
            canvas.drawColor(Color.argb(190, 10, 10, 18))
        }

        // Title slams in.
        val k = (age / 350f).coerceIn(0f, 1f)
        val scale = 1f + (1f - k) * 1.5f
        val title = if (end.victory) "VICTORY" else "DEFEAT"
        big.textSize = 64 * dp
        big.color = if (end.victory) Color.rgb(255, 214, 0) else Color.rgb(255, 82, 82)
        big.alpha = (255 * k).toInt()
        canvas.save()
        canvas.scale(scale, scale, w / 2, h * 0.36f)
        canvas.drawText(title, w / 2, h * 0.36f, big)
        canvas.restore()
        big.alpha = 255
        big.color = Color.WHITE
        big.textSize = 40 * dp

        val sub = end.sub
        mid.alpha = (255 * ((age - 300) / 400f).coerceIn(0f, 1f)).toInt()
        canvas.drawText(sub, w / 2, h * 0.36f + 34 * dp, mid)

        // Final standings.
        var y = h * 0.36f + 74 * dp
        mid.textSize = 16 * dp
        for ((i, r) in s.rows.sortedByDescending { it.kills }.take(4).withIndex()) {
            val medal = when (i) { 0 -> "🥇"; 1 -> "🥈"; 2 -> "🥉"; else -> "  " }
            mid.color = if (r.isMe) Color.rgb(255, 214, 0) else Color.WHITE
            canvas.drawText("$medal ${r.name}   ${r.kills} kills · ${r.deaths} deaths", w / 2, y, mid)
            y += 24 * dp
        }
        mid.color = Color.WHITE
        mid.textSize = 18 * dp
        mid.alpha = 255
    }

    /** A repeatable 0..1 value for confetti piece [i]. */
    private fun rand(i: Int, salt: Int): Float {
        var x = (i * 374761393 + salt * 668265263).toLong() and 0xffffffffL
        x = (x xor (x ushr 13)) * 1274126177L and 0xffffffffL
        return (x % 10000) / 10000f
    }

    private fun drawConfetti(canvas: Canvas, w: Float, h: Float, t: Float) {
        // Every piece is a pure function of its index and the time, so nothing needs storing.
        for (i in 0 until 120) {
            val r1 = rand(i, 1)
            val r2 = rand(i, 2)
            val r3 = rand(i, 3)
            val speed = h * (0.25f + 0.35f * r2)
            val start = -h * 0.2f - r3 * h * 1.2f
            val y = (start + t * speed) % (h * 1.4f) - h * 0.1f
            val x = r1 * w + sin(t * (1.5f + r3 * 2f) + i).toFloat() * 24 * dp
            fill.color = confettiColors[i % confettiColors.size]
            canvas.save()
            canvas.rotate(t * (120f + 240f * r2) + i * 37f, x, y)
            val pw = (5 + 4 * r3) * dp
            canvas.scale(1f, cos(t * (4f + r1 * 4f) + i).toFloat().coerceIn(-1f, 1f), x, y) // flutter
            canvas.drawRect(x - pw, y - pw * 0.4f, x + pw, y + pw * 0.4f, fill)
            canvas.restore()
        }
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
        val (iconPath, unitW) = iconFor(s)
        val iconW = if (s.rifle) 64 * dp else 34 * dp
        canvas.translate(x, y)
        canvas.scale(iconW / unitW, iconW / unitW)
        fill.color = Color.WHITE
        canvas.drawPath(iconPath, fill)
        canvas.restore()
        canvas.drawText(s.weapon, x + iconW + 8 * dp, y + 16 * dp, text)
        if (s.boost > 0f) {
            // Kill streak boost: label plus a bar running down.
            val bx = x + iconW + 8 * dp + text.measureText(s.weapon) + 12 * dp
            val pulse = 0.75f + 0.25f * sin(now / 120.0).toFloat()
            text.color = Color.argb((255 * pulse).toInt(), 255, 145, 0)
            text.isFakeBoldText = true
            canvas.drawText("ON FIRE +25%", bx, y + 16 * dp, text)
            text.isFakeBoldText = false
            text.color = Color.WHITE
            fill.color = Color.rgb(255, 145, 0)
            canvas.drawRect(bx, y + 21 * dp, bx + 100 * dp * s.boost, y + 24 * dp, fill)
        }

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

    /** Side view of a pump shotgun facing right, in a 200 x 60 box. */
    private fun buildShotgun() = Path().apply {
        moveTo(0f, 22f); lineTo(40f, 17f); lineTo(46f, 19f); lineTo(46f, 33f); lineTo(32f, 34f); lineTo(4f, 44f); lineTo(0f, 40f); close()
        moveTo(44f, 15f); lineTo(100f, 15f); lineTo(100f, 33f); lineTo(44f, 33f); close() // receiver
        moveTo(98f, 17f); lineTo(198f, 17f); lineTo(198f, 23f); lineTo(98f, 23f); close() // barrel
        moveTo(98f, 25f); lineTo(178f, 25f); lineTo(178f, 30f); lineTo(98f, 30f); close() // magazine tube
        moveTo(118f, 23f); lineTo(156f, 23f); lineTo(156f, 33f); lineTo(118f, 33f); close() // pump
        moveTo(58f, 33f); lineTo(72f, 33f); lineTo(68f, 54f); lineTo(56f, 54f); close() // grip
        moveTo(193f, 13f); lineTo(197f, 13f); lineTo(197f, 17f); lineTo(193f, 17f); close() // bead
    }

    /** Side view of a scoped sniper rifle facing right, in a 200 x 60 box. */
    private fun buildSniper() = Path().apply {
        moveTo(0f, 24f); lineTo(36f, 20f); lineTo(46f, 22f); lineTo(46f, 34f); lineTo(30f, 36f); lineTo(4f, 46f); lineTo(0f, 42f); close()
        moveTo(44f, 20f); lineTo(112f, 20f); lineTo(112f, 32f); lineTo(44f, 32f); close() // receiver
        moveTo(110f, 22f); lineTo(140f, 22f); lineTo(140f, 31f); lineTo(110f, 31f); close() // handguard
        moveTo(138f, 24f); lineTo(194f, 24f); lineTo(194f, 28f); lineTo(138f, 28f); close() // barrel
        moveTo(192f, 22f); lineTo(200f, 22f); lineTo(200f, 30f); lineTo(192f, 30f); close() // brake
        moveTo(56f, 32f); lineTo(70f, 32f); lineTo(66f, 52f); lineTo(54f, 52f); close() // grip
        moveTo(80f, 32f); lineTo(92f, 32f); lineTo(92f, 44f); lineTo(80f, 44f); close() // magazine
        moveTo(58f, 8f); lineTo(104f, 8f); lineTo(112f, 4f); lineTo(112f, 16f); lineTo(104f, 13f); lineTo(58f, 13f); lineTo(52f, 15f); lineTo(52f, 6f); close() // scope
        moveTo(66f, 13f); lineTo(72f, 13f); lineTo(72f, 20f); lineTo(66f, 20f); close()
        moveTo(92f, 13f); lineTo(98f, 13f); lineTo(98f, 20f); lineTo(92f, 20f); close()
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
