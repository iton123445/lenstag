package com.lenstag.game

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.lenstag.core.MatchSettings
import com.lenstag.core.Team
import com.lenstag.core.Weapons
import com.lenstag.game.net.Mode

class MainActivity : ComponentActivity() {

    private lateinit var nameInput: EditText
    private lateinit var roomInput: EditText
    private lateinit var outfitSwatches: LinearLayout
    private lateinit var outfitLabel: TextView
    private lateinit var weaponGroup: RadioGroup
    private lateinit var modeGroup: RadioGroup
    private lateinit var teamGroup: RadioGroup
    private lateinit var killsGroup: RadioGroup
    private lateinit var respawnGroup: RadioGroup
    private lateinit var hpGroup: RadioGroup
    /** What to do once the camera permission is granted. */
    private var afterPermission: () -> Unit = {}

    private val updater by lazy { Updater(this) }
    private lateinit var updateButton: android.widget.Button
    private var pendingRelease: Updater.Release? = null
    private var downloading = false

    private val prefs by lazy { getSharedPreferences("lobby", Context.MODE_PRIVATE) }

    private val permissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results[Manifest.permission.CAMERA] == false) {
                toast("The camera is needed to aim. Allow it in Settings > Apps > LensTag.")
            } else if (results.values.any { !it }) {
                toast("Bluetooth/Nearby needs the requested permissions. Try another connection type, or allow them in Settings.")
            } else {
                afterPermission()
            }
        }

    private val scanLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { showOutfit() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        keepContentInSafeArea()
        nameInput = findViewById(R.id.nameInput)
        roomInput = findViewById(R.id.roomInput)
        outfitSwatches = findViewById(R.id.outfitSwatches)
        outfitLabel = findViewById(R.id.outfitLabel)
        weaponGroup = findViewById(R.id.weaponGroup)
        modeGroup = findViewById(R.id.modeGroup)
        teamGroup = findViewById(R.id.teamGroup)
        teamGroup.check(
            when (prefs.getString("team", "")) {
                Team.RED.name -> R.id.teamRed
                Team.BLUE.name -> R.id.teamBlue
                else -> R.id.teamNone
            },
        )

        nameInput.setText(prefs.getString("name", ""))
        roomInput.setText(prefs.getString("room", ""))
        weaponGroup.check(weaponIds.entries.first { it.value == Weapons.byName(prefs.getString("weapon", "") ?: "") }.key)
        val saved = MatchSettings.decode(prefs.getString("settings", null))
        killsGroup = findViewById(R.id.killsGroup)
        respawnGroup = findViewById(R.id.respawnGroup)
        hpGroup = findViewById(R.id.hpGroup)
        killsGroup.check(killIds.entries.firstOrNull { it.value == saved.killsToWin }?.key ?: R.id.kills10)
        respawnGroup.check(respawnIds.entries.firstOrNull { it.value == saved.respawnSec }?.key ?: R.id.respawn10)
        hpGroup.check(hpIds.entries.firstOrNull { it.value == saved.maxHp }?.key ?: R.id.hp100)
        modeGroup.check(
            when (prefs.getString("mode", "")) {
                Mode.LAN.name -> R.id.modeLan
                Mode.NEARBY.name -> R.id.modeNearby
                Mode.ONLINE.name -> R.id.modeOnline
                else -> R.id.modePractice
            },
        )
        showOutfit()
        findViewById<View>(R.id.scanButton).setOnClickListener {
            withPermissions(listOf(Manifest.permission.CAMERA)) {
                scanLauncher.launch(Intent(this, ScanActivity::class.java))
            }
        }
        modeGroup.setOnCheckedChangeListener { _, _ -> updateRoomVisibility() }
        updateRoomVisibility()

        updateButton = findViewById(R.id.updateButton)
        updateButton.setOnClickListener { startUpdate() }
        findViewById<TextView>(R.id.versionLabel).text =
            "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})"

        findViewById<View>(R.id.startButton).setOnClickListener { onStartPressed() }
    }

    override fun onResume() {
        super.onResume()
        // Look for a newer build each time the lobby opens (also after allowing installs in Settings).
        if (!downloading) {
            updater.checkForUpdate { release ->
                pendingRelease = release
                updateButton.text = "Update available (build ${release.build}). Tap to install"
                updateButton.isEnabled = true
                updateButton.visibility = View.VISIBLE
            }
        }
    }

    private fun startUpdate() {
        val release = pendingRelease ?: return
        if (!updater.ensureInstallAllowed()) {
            toast("Allow LensTag to install updates, then come back and tap Update again.")
            return
        }
        downloading = true
        updateButton.isEnabled = false
        updateButton.text = "Downloading… 0%"
        updater.downloadAndInstall(
            release,
            onProgress = { pct ->
                updateButton.text = if (pct >= 100) "Opening installer…" else "Downloading… $pct%"
                if (pct >= 100) {
                    downloading = false
                    updateButton.isEnabled = true
                    updateButton.text = "Install update (build ${release.build})"
                }
            },
            onError = { msg ->
                downloading = false
                updateButton.isEnabled = true
                updateButton.text = "Update failed: tap to retry"
                toast("Update download failed ($msg). Check your internet and try again.")
            },
        )
    }

    private fun showOutfit() {
        outfitSwatches.removeAllViews()
        val outfit = ScanActivity.savedOutfit(this)
        val dp = resources.displayMetrics.density
        for (c in outfit?.swatches().orEmpty()) {
            val v = View(this)
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(c)
                setStroke((2 * dp).toInt(), 0xFFFFFFFF.toInt())
            }
            v.layoutParams = LinearLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt()).apply {
                marginEnd = (6 * dp).toInt()
            }
            outfitSwatches.addView(v)
        }
        outfitLabel.text = if (outfit == null) {
            "Not scanned yet. Scan before every match (clothes change!)."
        } else {
            "Scanned. Rescan if you change clothes."
        }
    }

    private fun withPermissions(perms: List<String>, then: () -> Unit) {
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            then()
        } else {
            afterPermission = then
            permissionRequest.launch(missing.toTypedArray())
        }
    }

    private val weaponIds = mapOf(
        R.id.weaponPistol to Weapons.PISTOL,
        R.id.weaponRifle to Weapons.RIFLE,
        R.id.weaponShotgun to Weapons.SHOTGUN,
        R.id.weaponSniper to Weapons.SNIPER,
    )
    private val killIds = mapOf(R.id.kills5 to 5, R.id.kills10 to 10, R.id.kills20 to 20)
    private val respawnIds = mapOf(R.id.respawn5 to 5, R.id.respawn10 to 10, R.id.respawn15 to 15)
    private val hpIds = mapOf(R.id.hp100 to 100, R.id.hp150 to 150, R.id.hp200 to 200)

    private fun selectedSettings() = MatchSettings(
        killIds[killsGroup.checkedRadioButtonId] ?: 10,
        respawnIds[respawnGroup.checkedRadioButtonId] ?: 10,
        hpIds[hpGroup.checkedRadioButtonId] ?: 100,
    )

    private fun selectedTeam(): Team? = when (teamGroup.checkedRadioButtonId) {
        R.id.teamRed -> Team.RED
        R.id.teamBlue -> Team.BLUE
        else -> null
    }

    private fun selectedMode() = when (modeGroup.checkedRadioButtonId) {
        R.id.modeLan -> Mode.LAN
        R.id.modeNearby -> Mode.NEARBY
        R.id.modeOnline -> Mode.ONLINE
        else -> Mode.PRACTICE
    }

    private fun updateRoomVisibility() {
        roomInput.isEnabled = selectedMode() != Mode.PRACTICE
        roomInput.alpha = if (roomInput.isEnabled) 1f else 0.4f
    }

    private fun onStartPressed() {
        val mode = selectedMode()
        if (mode != Mode.PRACTICE && roomInput.text.isBlank()) {
            roomInput.error = "Pick a room code and share it with the other players"
            return
        }
        if (mode != Mode.PRACTICE && ScanActivity.savedOutfit(this) == null) {
            toast("Scan your outfit first, so other phones can recognise you.")
            return
        }
        prefs.edit()
            .putString("name", nameInput.text.toString().trim())
            .putString("room", roomInput.text.toString().trim())
            .putString("weapon", (weaponIds[weaponGroup.checkedRadioButtonId] ?: Weapons.PISTOL).name)
            .putString("settings", selectedSettings().encode())
            .putString("mode", mode.name)
            .putString("team", selectedTeam()?.name.orEmpty())
            .apply()

        withPermissions(requiredPermissions(mode)) { launchGame() }
    }

    private fun requiredPermissions(mode: Mode): List<String> {
        val list = mutableListOf(Manifest.permission.CAMERA)
        if (mode == Mode.NEARBY) {
            if (Build.VERSION.SDK_INT >= 31) {
                list += Manifest.permission.BLUETOOTH_SCAN
                list += Manifest.permission.BLUETOOTH_ADVERTISE
                list += Manifest.permission.BLUETOOTH_CONNECT
            }
            if (Build.VERSION.SDK_INT >= 33) {
                list += Manifest.permission.NEARBY_WIFI_DEVICES
            }
            if (Build.VERSION.SDK_INT <= 32) {
                list += Manifest.permission.ACCESS_FINE_LOCATION
            }
        }
        return list
    }

    private fun launchGame() {
        val name = nameInput.text.toString().trim().ifEmpty { "Player" }
        startActivity(
            Intent(this, GameActivity::class.java)
                .putExtra(GameActivity.EXTRA_NAME, name)
                .putExtra(GameActivity.EXTRA_OUTFIT, ScanActivity.savedOutfit(this)?.encode())
                .putExtra(GameActivity.EXTRA_WEAPON, prefs.getString("weapon", Weapons.PISTOL.name))
                .putExtra(GameActivity.EXTRA_MODE, selectedMode().name)
                .putExtra(GameActivity.EXTRA_TEAM, selectedTeam()?.name)
                .putExtra(GameActivity.EXTRA_SETTINGS, selectedSettings().encode())
                .putExtra(GameActivity.EXTRA_ROOM, roomInput.text.toString().trim().uppercase()),
        )
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
