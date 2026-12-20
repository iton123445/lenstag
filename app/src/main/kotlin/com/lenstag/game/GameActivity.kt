package com.lenstag.game

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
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
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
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
import com.lenstag.core.Msg
import com.lenstag.core.Player
import com.lenstag.core.Outfit
import com.lenstag.core.WeaponState
import com.lenstag.core.Weapons
import com.lenstag.game.net.Mode
import com.lenstag.game.net.Transport
import com.lenstag.game.net.Transports
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class GameActivity : ComponentActivity() {
    companion object {
        const val EXTRA_NAME = "name"
        const val EXTRA_OUTFIT = "outfit"
        const val EXTRA_WEAPON = "weapon"
        const val EXTRA_MODE = "mode"
        const val EXTRA_ROOM = "room"

        private const val TAG = "GameActivity"
        private const val FRAME_MS = 33L
        private const val HELLO_MS = 1000L
        /** Ignore camera results older than this when deciding if a shot hit. */
        private const val DETECTION_MAX_AGE_MS = 400L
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
    private var wasAlive = true
    private val feed = ArrayDeque<Pair<String, Long>>()

    @Volatile private var detection: Detection? = null
    private var detector: BodyDetector? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    private lateinit var cameraExecutor: ExecutorService

    private fun now() = SystemClock.elapsedRealtime()

    // ---- lifecycle ---------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_game)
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
        game = Game(myId, name, outfit)
        sfx = Sfx(this)
        transport = Transports.create(mode, this, room, myId)
        transport.start { wire -> main.post { onWire(wire) } }

        setupControls()
        cameraExecutor = Executors.newSingleThreadExecutor()
        startCamera()
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, main)
        main.post(tick)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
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
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, p, a)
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
            if (!weapon.isReloading(now()) && weapon.ammo < weapon.weapon.magSize) {
                weapon.startReload(now())
                sfx.play(Sfx.Sound.RELOAD)
            }
        }
        findViewById<View>(R.id.swapButton).setOnClickListener {
            val next = Weapons.ALL[(Weapons.ALL.indexOf(weapon.weapon) + 1) % Weapons.ALL.size]
            weapon = weapons.getValue(next)
            sfx.play(Sfx.Sound.RELOAD, 0.5f)
            addFeed("Switched to ${next.name}")
        }
        findViewById<View>(R.id.exitButton).setOnClickListener { finish() }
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

    /** [held] is true when an automatic weapon keeps firing from a held trigger. */
    private fun fire(held: Boolean = false) {
        val now = now()
        if (!game.me.alive || game.winner() != null) return
        val wasReloading = weapon.isReloading(now)
        if (!weapon.tryFire(now)) {
            if (!wasReloading && weapon.isReloading(now)) {
                sfx.play(Sfx.Sound.RELOAD) // empty magazine: reload started by itself
            } else if (!held && (wasReloading || weapon.ammo == 0)) {
                sfx.play(Sfx.Sound.EMPTY)
            }
            return
        }
        sfx.play(if (weapon.weapon == Weapons.RIFLE) Sfx.Sound.RIFLE else Sfx.Sound.PISTOL)
        sfx.vibrate(if (weapon.weapon == Weapons.RIFLE) 25 else 45)
        hud.state.muzzleAt = now
        if (weapon.ammo == 0) {
            weapon.startReload(now)
            sfx.play(Sfx.Sound.RELOAD)
        }

        val aim = currentAim(now)
        if (!onTarget(aim)) return
        if (mode == Mode.PRACTICE) {
            practiceHits++
            hud.state.hitMarkerAt = now
            sfx.play(Sfx.Sound.HIT)
            return
        }
        val targetId = aim.player?.id ?: return
        hud.state.hitMarkerAt = now
        sfx.play(Sfx.Sound.HIT, 0.8f)
        send(Msg.Hit(game.me.id, targetId, weapon.weapon.damage, weapon.weapon.name, ++shotCounter))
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
        val killsBefore = game.me.kills
        val replies = game.receive(msg, now)

        if (game.me.hp < hpBefore) {
            hud.state.hurtAt = now
            sfx.play(Sfx.Sound.HURT)
            sfx.vibrate(120)
        }
        if (game.me.kills > killsBefore && msg is Msg.Died) {
            sfx.play(Sfx.Sound.KILL)
            sfx.vibrate(60)
            addFeed("You tagged ${game.nameOf(msg.id)}!")
        } else if (msg is Msg.Died && msg.id != game.me.id) {
            addFeed("${game.nameOf(msg.by)} tagged ${game.nameOf(msg.id)}")
        }
        if (msg is Msg.Bye) addFeed("A player left")
        for (r in replies) send(r)
    }

    /** Main color of an outfit, for dots and labels on screen. */
    private fun swatch(o: Outfit) = o.swatches().firstOrNull() ?: 0xFFBDBDBD.toInt()

    private fun addFeed(line: String) {
        feed.addFirst(line to now())
        while (feed.size > 3) feed.removeLast()
    }

    // ---- main loop -----------------------------------------------------------

    private val tick = object : Runnable {
        override fun run() {
            val now = now()
            game.update(now)
            if (now - lastHello >= HELLO_MS) {
                lastHello = now
                send(game.me.toHello())
            }
            if (triggerHeld && weapon.weapon.automatic) fire(held = true)

            if (!wasAlive && game.me.alive) addFeed("Back in the game!")
            if (wasAlive && !game.me.alive) {
                sfx.play(Sfx.Sound.TAGGED)
                sfx.vibrate(400)
                triggerHeld = false
            }
            wasAlive = game.me.alive

            updateHud(now)
            main.postDelayed(this, FRAME_MS)
        }
    }

    private fun updateHud(now: Long) {
        val s = hud.state
        val me = game.me
        s.hp = me.hp
        s.maxHp = Game.MAX_HP
        s.myColor = swatch(me.outfit)
        s.weapon = weapon.weapon.name
        s.ammo = weapon.ammo
        s.mag = weapon.weapon.magSize
        s.reload = weapon.reloadProgress(now)

        val players = game.others().size + 1
        s.status = if (mode == Mode.PRACTICE) {
            "Practice · $practiceHits hits"
        } else {
            "${transport.status} · room $room · $players player${if (players == 1) "" else "s"}"
        }
        s.rows = game.allPlayers().map {
            HudView.Row(it.name, swatch(it.outfit), it.kills, it.deaths, it.id == me.id, it.alive)
        }

        val aim = currentAim(now)
        val d = detection
        s.detection = d
        s.detectionFresh = d != null && now - d.at <= DETECTION_MAX_AGE_MS
        s.onTarget = onTarget(aim) && (aim.player != null || mode == Mode.PRACTICE)
        s.targetColor = aim.player?.let { swatch(it.outfit) }
        val seen = aim.body?.outfit
        s.targetLabel = when {
            aim.body == null -> null
            aim.player != null -> aim.player.name
            seen == null && aim.body.torso == null -> "Need to see shoulders + chest"
            seen == null -> "Can't read outfit"
            mode == Mode.PRACTICE && intent.getStringExtra(EXTRA_OUTFIT) != null ->
                "Outfit read · ${((1f - seen.distance(me.outfit)) * 100).toInt()}% like your scan"
            mode == Mode.PRACTICE -> "Outfit read"
            game.others().isEmpty() -> "Outfit read · no players yet"
            else -> "Unknown outfit"
        }

        val winner = game.winner()
        when {
            winner != null -> {
                s.centerTitle = if (winner.id == me.id) "YOU WIN!" else "${winner.name.uppercase()} WINS"
                s.centerSub = "First to ${Game.KILLS_TO_WIN} tags · press ✕ to leave"
            }
            !me.alive -> {
                val secs = ((game.respawnInMs(now) ?: 0) + 999) / 1000
                s.centerTitle = "TAGGED"
                s.centerSub = "by ${game.killedBy ?: "?"} · back in ${secs}s"
            }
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
                s.centerSub = "Waiting for players in room $room…"
            }
            else -> { s.centerTitle = null; s.centerSub = null }
        }

        while (feed.isNotEmpty() && now - feed.last().second > 4000) feed.removeLast()
        s.feed = feed.map { it.first }
        hud.invalidate()
    }
}
