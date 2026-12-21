package com.lenstag.game

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.widget.TextView
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.lenstag.core.Deduper
import com.lenstag.core.Game
import com.lenstag.core.GameEvent
import com.lenstag.core.MatchSettings
import com.lenstag.core.Msg
import com.lenstag.core.Player
import com.lenstag.core.Team
import com.lenstag.core.Outfit
import com.lenstag.core.WeaponState
import com.lenstag.core.Weapons
import com.lenstag.game.net.Mode
import com.lenstag.game.net.Transport
import com.lenstag.game.net.Transports
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.random.Random

class GameActivity : ComponentActivity() {
    companion object {
        const val EXTRA_NAME = "name"
        const val EXTRA_OUTFIT = "outfit"
        const val EXTRA_WEAPON = "weapon"
        const val EXTRA_MODE = "mode"
        const val EXTRA_ROOM = "room"
        const val EXTRA_TEAM = "team"
        const val EXTRA_SETTINGS = "settings"

        val TEAM_COLORS = mapOf(Team.RED to 0xFFFF5252.toInt(), Team.BLUE to 0xFF448AFF.toInt())

        private const val TAG = "GameActivity"
        private const val FRAME_MS = 33L
        private const val HELLO_MS = 1000L
        /** Ignore camera results older than this when deciding if a shot hit. */
        private const val DETECTION_MAX_AGE_MS = 400L

        private const val SCOPE_MS = 220L
        private const val HP_SYNC_MS = 250L

        private const val RED = 0xFFFF5252.toInt()
        private const val GREEN = 0xFF69F0AE.toInt()
        private const val GOLD = 0xFFFFD600.toInt()
        private const val ORANGE = 0xFFFF9100.toInt()
        private const val CYAN = 0xFF40C4FF.toInt()
        private const val GREY = 0xFFB0BEC5.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
    }

    private lateinit var hud: HudView
    private lateinit var previewView: PreviewView
    private lateinit var game: Game
    private lateinit var transport: Transport
    private lateinit var sfx: Sfx
    private lateinit var mode: Mode
    private lateinit var room: String

    private val main = Handler(Looper.getMainLooper())
    private val deduper = Deduper()
    private val weapons = Weapons.ALL.associateWith { WeaponState(it) }
    private var weapon = weapons.getValue(Weapons.PISTOL)
    private var shotCounter = 0
    private var practiceHits = 0
    private var triggerHeld = false
    private var lastHello = 0L
    private var lastSentHp = -1
    private var wasAlive = true
    private val feed = ArrayDeque<HudView.FeedItem>()
    private val popups = ArrayDeque<HudView.Popup>()
    private var lastHeartbeat = 0L
    private var lastCountdownSec = -1

    @Volatile private var detection: Detection? = null
    private var detector: BodyDetector? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    private var camera: Camera? = null

    /** Aiming down the sights: the camera zooms in and the gun comes up to the eye. */
    private var scoped = false
    private var scopeChangedAt = 0L
    private var zoomNow = 1f
    private lateinit var cameraExecutor: ExecutorService

    private fun now() = SystemClock.elapsedRealtime()

    // ---- lifecycle ---------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_game)
        keepContentInSafeArea(WindowInsetsCompat.Type.displayCutout())
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        hud = findViewById(R.id.hud)
        previewView = findViewById(R.id.preview)
        previewView.scaleType = PreviewView.ScaleType.FILL_CENTER

        val name = intent.getStringExtra(EXTRA_NAME) ?: "Player"
        // Practice works without a scan: a blank fingerprint stands in.
        val outfit = intent.getStringExtra(EXTRA_OUTFIT)?.let { Outfit.decode(it) }
            ?: Outfit.decode("0".repeat(Outfit.BINS * Outfit.REGIONS))!!
        mode = runCatching { Mode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: "") }.getOrDefault(Mode.PRACTICE)
        room = intent.getStringExtra(EXTRA_ROOM).orEmpty()
        weapon = weapons.getValue(Weapons.byName(intent.getStringExtra(EXTRA_WEAPON) ?: ""))

        val myId = UUID.randomUUID().toString().take(8)
        game = Game(
            myId, name, outfit, Team.parse(intent.getStringExtra(EXTRA_TEAM)),
            MatchSettings.decode(intent.getStringExtra(EXTRA_SETTINGS)), System.currentTimeMillis(),
        )
        sfx = Sfx(this)
        transport = Transports.create(mode, this, room, myId)
        transport.start { wire -> main.post { onWire(wire) } }

        setupControls()
        cameraExecutor = Executors.newSingleThreadExecutor()
        startCamera()
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, main)
        main.post(tick)
        startCompass()
    }

    // ---- compass (for showing where hits came from) -------------------------

    /** Compass direction the camera points, 0..359, or -1 without a rotation sensor. */
    @Volatile private var heading = -1
    private var sensors: SensorManager? = null
    private val compass = object : SensorEventListener {
        private val r = FloatArray(9)
        override fun onSensorChanged(e: SensorEvent) {
            SensorManager.getRotationMatrixFromVector(r, e.values)
            // The camera looks along the phone's -Z axis; turn that into east/north.
            val east = -r[2]
            val north = -r[5]
            if (east * east + north * north < 0.01f) return // pointing straight up or down
            heading = ((Math.toDegrees(kotlin.math.atan2(east, north).toDouble()) + 360) % 360).toInt()
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    private fun startCompass() {
        val sm = getSystemService(SensorManager::class.java) ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
        sensors = sm
        sm.registerListener(compass, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        sensors?.unregisterListener(compass)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        send(Msg.Bye(game.me.id))
        // Give the goodbye a moment to leave before the connection closes.
        val t = transport
        Handler(Looper.getMainLooper()).postDelayed({ t.stop() }, 300)
        cameraExecutor.shutdown()
        detector?.close()
        sfx.release()
        super.onDestroy()
    }

    // ---- camera ------------------------------------------------------------

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val selector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .build()
                val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
                val p = Preview.Builder()
                    .setResolutionSelector(selector)
                    .setTargetRotation(rotation)
                    .build()
                    .also { it.setSurfaceProvider(previewView.surfaceProvider) }
                // Small frames are plenty for finding a body and keep detection fast.
                val analysisSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(640, 360), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    )
                    .build()
                val d = BodyDetector { result -> detection = result }
                val a = ImageAnalysis.Builder()
                    .setResolutionSelector(analysisSelector)
                    .setTargetRotation(rotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                    .also { it.setAnalyzer(cameraExecutor, d) }
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, p, a)
                zoomNow = 1f
                preview = p
                analysis = a
                detector = d
            } catch (e: Exception) {
                Log.e(TAG, "camera failed", e)
                Toast.makeText(this, "Couldn't open the camera: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Keep the picture upright when the phone is flipped to the other landscape side. */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            val rotation = previewView.display?.rotation ?: return
            preview?.targetRotation = rotation
            analysis?.targetRotation = rotation
        }
    }

    // ---- controls ----------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private fun setupControls() {
        findViewById<View>(R.id.fireButton).setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { v.isPressed = true; triggerHeld = true; fire() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; triggerHeld = false }
            }
            true
        }
        findViewById<View>(R.id.reloadButton).setOnClickListener {
            if (game.me.alive && !weapon.isReloading(now()) && weapon.ammo < weapon.weapon.magSize) {
                weapon.startReload(now())
                sfx.play(Sfx.Sound.RELOAD)
            }
        }
        findViewById<View>(R.id.scopeButton).setOnClickListener { setScoped(!scoped) }
        findViewById<View>(R.id.swapButton).setOnClickListener {
            setScoped(false)
            val next = Weapons.ALL[(Weapons.ALL.indexOf(weapon.weapon) + 1) % Weapons.ALL.size]
            weapon = weapons.getValue(next)
            hud.state.swapAt = now()
            sfx.play(Sfx.Sound.SWAP)
        }
        findViewById<View>(R.id.exitButton).setOnClickListener { finish() }
        findViewById<View>(R.id.playAgainButton).setOnClickListener {
            send(game.startRematch(now()))
            send(game.hello())
            handleEvents(now())
        }
    }

    private fun setScoped(on: Boolean) {
        val want = on && game.me.alive && hud.state.matchEnd == null
        if (want == scoped) return
        scoped = want
        scopeChangedAt = now()
        sfx.play(Sfx.Sound.SWAP, 0.6f, rate = if (want) 1.4f else 1.15f)
        findViewById<TextView>(R.id.scopeButton).apply {
            text = if (want) "UNSCOPE" else "SCOPE"
            isSelected = want
        }
    }

    /** 0 at the hip, 1 fully aimed down the sights, eased in between. */
    private fun scopeProgress(now: Long): Float {
        val k = ((now - scopeChangedAt) / SCOPE_MS.toFloat()).coerceIn(0f, 1f)
        val eased = k * k * (3 - 2 * k)
        return if (scoped) eased else 1f - eased
    }

    /** Zoom the real camera along with the gun, within what this phone's camera can do. */
    private fun updateZoom(progress: Float) {
        val cam = camera ?: return
        val state = cam.cameraInfo.zoomState.value ?: return
        val full = weapon.weapon.zoom
        val target = (1f + (full - 1f) * progress).coerceIn(state.minZoomRatio.coerceAtLeast(1f), state.maxZoomRatio)
        if (kotlin.math.abs(target - zoomNow) > 0.02f) {
            zoomNow = target
            cam.cameraControl.setZoomRatio(target)
        }
    }

    /** Volume buttons, and Bluetooth selfie remotes (which send volume-up), work as a trigger. */
    private fun isTriggerKey(code: Int) = code == KeyEvent.KEYCODE_VOLUME_UP ||
        code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_CAMERA ||
        code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_R2

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isTriggerKey(keyCode)) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) {
            triggerHeld = true
            fire()
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (!isTriggerKey(keyCode)) return super.onKeyUp(keyCode, event)
        triggerHeld = false
        return true
    }

    // ---- shooting ----------------------------------------------------------

    /** What's under the crosshair right now: the body, and the player whose outfit it matches. */
    private data class Aim(val body: Body?, val player: Player?)

    private fun currentAim(now: Long): Aim {
        val d = detection
        val body = d?.body?.takeIf { now - d.at <= DETECTION_MAX_AGE_MS }
            ?: return Aim(null, null)
        return Aim(body, body.outfit?.let { game.targetForOutfit(it) })
    }

    private fun onTarget(aim: Aim) = aim.body?.box?.contains(0.5f, 0.5f) == true
    private fun onHead(aim: Aim) = aim.body?.head?.contains(0.5f, 0.5f) == true

    /** [held] is true when an automatic weapon keeps firing from a held trigger. */
    private fun fire(held: Boolean = false) {
        val now = now()
        if (!game.me.alive || game.result() != null) return
        val wasReloading = weapon.isReloading(now)
        if (!weapon.tryFire(now)) {
            if (!wasReloading && weapon.isReloading(now)) {
                sfx.play(Sfx.Sound.RELOAD) // empty magazine: reload started by itself
            } else if (!held && (wasReloading || weapon.ammo == 0)) {
                sfx.play(Sfx.Sound.EMPTY)
            }
            return
        }
        // A slightly different pitch each shot sounds less robotic.
        val pitch = 0.94f + Random.nextFloat() * 0.12f
        val (sound, buzz) = when (weapon.weapon) {
            Weapons.RIFLE -> Sfx.Sound.RIFLE to 30L
            Weapons.SHOTGUN -> Sfx.Sound.SHOTGUN to 90L
            Weapons.SNIPER -> Sfx.Sound.SNIPER to 110L
            else -> Sfx.Sound.PISTOL to 55L
        }
        sfx.play(sound, rate = pitch)
        sfx.vibrate(buzz)
        hud.state.muzzleAt = now
        if (weapon.ammo == 0) {
            weapon.startReload(now)
            sfx.play(Sfx.Sound.RELOAD)
        }

        val aim = currentAim(now)
        if (!onTarget(aim)) return
        val target = aim.player
        if (mode != Mode.PRACTICE && target == null) return
        if (game.isTeammate(target)) return // friendly fire is off
        val headshot = onHead(aim)
        val damage = Weapons.damageFor(
            weapon.weapon,
            headshot,
            scoped = scopeProgress(now) >= 0.9f,
            closeness = aim.body?.box?.let { Weapons.closeness(it.height()) } ?: 1f,
            boosted = game.isBoosted(now),
        )
        if (mode == Mode.PRACTICE) practiceHits++
        showHit(now, damage, headshot)
        if (target != null) {
            send(Msg.Hit(game.me.id, target.id, damage, weapon.weapon.name, ++shotCounter, headshot, heading))
            game.predictHit(target.id, damage)
        }
    }

    private fun showHit(now: Long, damage: Int, headshot: Boolean) {
        hud.state.hitMarkerAt = now
        if (headshot) {
            hud.state.headMarkerAt = now
            sfx.play(Sfx.Sound.HEADSHOT)
            addPopup("HEADSHOT -$damage", 0xFFFFD600.toInt())
        } else {
            sfx.play(Sfx.Sound.HITMARK)
            addPopup("-$damage", 0xFFFFFFFF.toInt())
        }
    }

    // ---- networking --------------------------------------------------------

    private fun send(msg: Msg) {
        val wire = Msg.encode(room, msg)
        transport.send(wire)
    }

    private fun onWire(wire: String) {
        val (msgRoom, msg) = Msg.decode(wire) ?: return
        if (msgRoom != room) return
        val now = now()
        // A hit or a tag delivered twice must not count twice.
        if ((msg is Msg.Hit || msg is Msg.Died) && !deduper.firstTime(wire, now)) return

        val hpBefore = game.me.hp
        val replies = game.receive(msg, now)

        if (game.me.hp < hpBefore && game.me.alive) {
            hud.state.hurtAt = now
            sfx.play(Sfx.Sound.HURT)
            sfx.vibrate(if (game.lastHitWasHeadshot) 220 else 130)
            val from = game.lastHitHeading
            if (from != null && heading >= 0 && game.lastHitAt == now) {
                // The shooter faced me, so they stand in the opposite direction to where they looked.
                hud.state.hitFromDeg = ((from + 180 - heading + 540) % 360 - 180).toFloat()
                hud.state.hitFromAt = now
            }
            if (game.lastHitWasHeadshot) addFeed("Headshot from ${game.nameOf((msg as Msg.Hit).from)}!", RED)
        }
        for (r in replies) send(r)
        handleEvents(now)
    }

    /** Turns what happened in the match into banners, feed lines, sounds and the end screen. */
    private fun handleEvents(now: Long) {
        for (e in game.takeEvents()) when (e) {
            is GameEvent.Joined -> {
                addFeed("${e.name} joined", GREEN)
                sfx.play(Sfx.Sound.BEEP, 0.4f)
            }
            is GameEvent.Left -> addFeed("${e.name} left", GREY)
            is GameEvent.Died -> when {
                e.victimIsMe -> addFeed("${e.killer} ▸ you", RED)
                e.killerIsMe -> {
                    val kills = game.me.kills
                    addFeed("You ▸ ${e.victim}", GOLD)
                    hud.state.banner = HudView.Banner(
                        "ENEMY DOWN", "You eliminated ${e.victim} · $kills/${game.rules().killsToWin} kills", RED, now,
                    )
                    sfx.play(Sfx.Sound.KILL)
                    sfx.vibrate(80)
                }
                else -> addFeed("${e.killer} ▸ ${e.victim}", WHITE)
            }
            is GameEvent.Respawned -> if (e.isMe) {
                hud.state.banner = HudView.Banner("BACK IN THE FIGHT", "Spawn protection for 3 seconds", GREEN, now)
            } else {
                addFeed("${e.name} respawned", CYAN)
                sfx.play(Sfx.Sound.BEEP, 0.35f, rate = 0.75f)
            }
            is GameEvent.Streak -> if (e.isMe) {
                hud.state.banner = HudView.Banner(
                    e.title,
                    "${e.count} kills in a row" + if (e.count >= 3) " · ON FIRE: +25% damage" else "",
                    ORANGE, now,
                )
                sfx.play(Sfx.Sound.STREAK)
                sfx.vibrate(150)
            } else {
                addFeed("${e.name}: ${e.title}!", ORANGE)
            }
            is GameEvent.Rematch -> {
                hud.state.matchEnd = null
                findViewById<View>(R.id.playAgainButton).visibility = View.GONE
                weapons.values.forEach { it.refill() }
                practiceHits = 0
                feed.clear()
                hud.state.banner = HudView.Banner(
                    "NEW MATCH",
                    (if (e.isMe) "You started it" else "${e.by} started it") + " · first to ${target()} kills",
                    GOLD, now,
                )
                sfx.play(Sfx.Sound.RESPAWN)
                sfx.vibrate(120)
            }
            is GameEvent.Won -> {
                findViewById<View>(R.id.playAgainButton).visibility = View.VISIBLE
                triggerHeld = false
                setScoped(false)
                val sub = when {
                    game.teamMatch && e.isMe -> "Your team reached ${target()} kills!"
                    game.teamMatch -> "${e.winner} wins the match"
                    e.isMe -> "You were first to ${target()} kills!"
                    else -> "${e.winner} wins the match"
                }
                hud.state.matchEnd = HudView.MatchEnd(e.isMe, e.winner, now, sub)
                if (e.isMe) {
                    sfx.play(Sfx.Sound.VICTORY)
                    vibratePattern(listOf(80L, 120L, 80L, 120L, 300L))
                } else {
                    sfx.play(Sfx.Sound.DEFEAT)
                    sfx.vibrate(400, 160)
                }
            }
        }
    }

    /** Kills needed to win: per player, or per team in a team match. */
    private fun target() = if (game.teamMatch) game.rules().teamKillsToWin else game.rules().killsToWin

    private var shownRules: MatchSettings? = null

    private fun vibratePattern(pulses: List<Long>) {
        var at = 0L
        for ((i, ms) in pulses.withIndex()) {
            if (i % 2 == 0) main.postDelayed({ sfx.vibrate(ms) }, at)
            at += ms
        }
    }

    /** Main color of an outfit, for dots and labels on screen. */
    private fun swatch(o: Outfit) = o.swatches().firstOrNull() ?: 0xFFBDBDBD.toInt()

    /** Dot colour for a player: their team in a team match, else their outfit. */
    private fun colorOf(p: Player) = p.team?.let { TEAM_COLORS[it] } ?: swatch(p.outfit)

    private fun addPopup(text: String, color: Int) {
        popups.addFirst(HudView.Popup(text, color, now()))
        while (popups.size > 4) popups.removeLast()
    }

    private fun addFeed(line: String, color: Int) {
        feed.addFirst(HudView.FeedItem(line, color, now()))
        while (feed.size > 4) feed.removeLast()
    }

    // ---- main loop -----------------------------------------------------------

    private val tick = object : Runnable {
        override fun run() {
            val now = now()
            game.update(now)
            handleEvents(now)
            // Hello every second, and sooner when my health changed, so enemies' bars stay current.
            val hpChanged = game.me.hp != lastSentHp && now - lastHello >= HP_SYNC_MS
            if (now - lastHello >= HELLO_MS || hpChanged) {
                lastHello = now
                lastSentHp = game.me.hp
                send(game.hello())
            }
            if (triggerHeld && weapon.weapon.automatic) fire(held = true)

            if (!wasAlive && game.me.alive) {
                sfx.play(Sfx.Sound.RESPAWN)
                // Respawn with full magazines.
                weapons.values.forEach { it.refill() }
            }
            if (wasAlive && !game.me.alive) {
                setScoped(false)
                sfx.play(Sfx.Sound.DIED)
                sfx.vibrate(500)
                triggerHeld = false
                lastCountdownSec = -1
            }
            wasAlive = game.me.alive
            playWarnings(now)

            updateHud(now)
            main.postDelayed(this, FRAME_MS)
        }
    }

    /** Heartbeat when health is low, beeps in the last seconds before respawning. */
    private fun playWarnings(now: Long) {
        val me = game.me
        if (me.alive && me.hp in 1..29 && now - lastHeartbeat > 1100) {
            lastHeartbeat = now
            sfx.play(Sfx.Sound.HEARTBEAT, 0.8f)
        }
        val left = game.respawnInMs(now) ?: return
        val secs = ((left + 999) / 1000).toInt()
        if (secs != lastCountdownSec) {
            lastCountdownSec = secs
            if (secs in 1..3) sfx.play(Sfx.Sound.BEEP, 0.7f)
        }
    }

    private fun updateHud(now: Long) {
        val s = hud.state
        val me = game.me
        s.hp = me.hp
        s.maxHp = game.rules().maxHp
        s.teamTarget = game.rules().teamKillsToWin
        s.boost = (game.boostLeftMs(now) / Game.BOOST_MS.toFloat()).coerceIn(0f, 1f)
        val rules = game.rules()
        if (rules != shownRules) {
            // Tell everyone when the room's rules come from someone else's lobby.
            if (shownRules != null || game.host() !== game.me) {
                addFeed("Rules: ${rules.killsToWin} kills · ${rules.respawnSec}s respawn · ${rules.maxHp} HP (${game.host().name})", GREY)
            }
            shownRules = rules
        }
        s.myColor = colorOf(me)
        s.teamScores = if (game.teamMatch) Team.entries.map { it to game.teamKills(it) } else null
        s.weapon = weapon.weapon.name
        s.ammo = weapon.ammo
        s.mag = weapon.weapon.magSize
        s.reload = weapon.reloadProgress(now)
        s.gun = weapon.weapon.name.lowercase()
        s.scope = scopeProgress(now)
        updateZoom(s.scope)
        s.regenerating = game.isRegenerating(now)
        s.respawnSecs = game.respawnInMs(now)?.let { ((it + 999) / 1000).toInt() }
        s.deadBy = game.killedBy
        s.deadHeadshot = game.lastHitWasHeadshot
        while (popups.isNotEmpty() && now - popups.last().at > 900) popups.removeLast()
        s.popups = popups.toList()

        val players = game.others().size + 1
        s.status = (game.me.team?.let { "${it.label} · " } ?: "") + if (mode == Mode.PRACTICE) {
            "Practice · $practiceHits hits"
        } else {
            "${transport.status} · room $room · $players player${if (players == 1) "" else "s"}"
        }
        s.rows = game.allPlayers().map {
            HudView.Row(it.name, colorOf(it), it.kills, it.deaths, it.id == me.id, it.alive)
        }

        val aim = currentAim(now)
        val d = detection
        s.detection = d
        s.detectionFresh = d != null && now - d.at <= DETECTION_MAX_AGE_MS
        val teammate = game.isTeammate(aim.player)
        s.onTarget = onTarget(aim) && (aim.player != null || mode == Mode.PRACTICE) && !teammate
        s.aimingAtTeammate = onTarget(aim) && teammate
        s.onHead = s.onTarget && onHead(aim)
        s.targetColor = aim.player?.let { colorOf(it) }
        s.targetHp = aim.player?.hp
        val seen = aim.body?.outfit
        s.targetLabel = when {
            aim.body == null -> null
            teammate -> "TEAMMATE · ${aim.player?.name}"
            aim.player != null -> aim.player.name
            seen == null && aim.body.torso == null -> "Need to see shoulders + chest"
            seen == null -> "Can't read outfit"
            mode == Mode.PRACTICE && intent.getStringExtra(EXTRA_OUTFIT) != null ->
                "Outfit read · ${((1f - seen.distance(me.outfit)) * 100).toInt()}% like your scan"
            mode == Mode.PRACTICE -> "Outfit read"
            game.others().isEmpty() -> "Outfit read · no players yet"
            else -> "Unknown outfit"
        }

        when {
            s.matchEnd != null -> { s.centerTitle = null; s.centerSub = null } // the end screen shows it
            !me.alive -> { s.centerTitle = null; s.centerSub = null } // the death screen shows it
            game.isProtected(now) -> {
                s.centerTitle = null
                s.centerSub = "Spawn protection"
            }
            game.outfitClash() -> {
                s.centerTitle = null
                s.centerSub = "Someone's outfit looks like yours: one of you change top and rescan"
            }
            mode != Mode.PRACTICE && game.others().isEmpty() -> {
                s.centerTitle = null
                val r = game.rules()
                s.centerSub = "Waiting for players in room $room… · ${r.killsToWin} kills · ${r.respawnSec}s respawn · ${r.maxHp} HP"
            }
            else -> { s.centerTitle = null; s.centerSub = null }
        }

        while (feed.isNotEmpty() && now - feed.last().at > 4000) feed.removeLast()
        s.feed = feed.toList()
        hud.invalidate()
    }
}
