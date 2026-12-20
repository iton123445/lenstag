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
import com.lenstag.core.TeamColor
import com.lenstag.core.Weapons
import com.lenstag.game.net.Mode

class MainActivity : ComponentActivity() {

    private lateinit var nameInput: EditText
    private lateinit var roomInput: EditText
    private lateinit var colorRow: LinearLayout
    private lateinit var colorLabel: TextView
    private lateinit var weaponGroup: RadioGroup
    private lateinit var modeGroup: RadioGroup
    private var color = TeamColor.RED

    private val prefs by lazy { getSharedPreferences("lobby", Context.MODE_PRIVATE) }

    private val permissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results[Manifest.permission.CAMERA] == false) {
                toast("The camera is needed to aim. Allow it in Settings > Apps > LensTag.")
            } else if (results.values.any { !it }) {
                toast("Bluetooth/Nearby needs the requested permissions. Try another connection type, or allow them in Settings.")
            } else {
                launchGame()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        nameInput = findViewById(R.id.nameInput)
        roomInput = findViewById(R.id.roomInput)
        colorRow = findViewById(R.id.colorRow)
        colorLabel = findViewById(R.id.colorLabel)
        weaponGroup = findViewById(R.id.weaponGroup)
        modeGroup = findViewById(R.id.modeGroup)

        nameInput.setText(prefs.getString("name", ""))
        roomInput.setText(prefs.getString("room", ""))
        color = TeamColor.fromName(prefs.getString("color", "") ?: "") ?: TeamColor.RED
        weaponGroup.check(if (prefs.getString("weapon", "") == Weapons.RIFLE.name) R.id.weaponRifle else R.id.weaponPistol)
        modeGroup.check(
            when (prefs.getString("mode", "")) {
                Mode.LAN.name -> R.id.modeLan
                Mode.NEARBY.name -> R.id.modeNearby
                Mode.ONLINE.name -> R.id.modeOnline
                else -> R.id.modePractice
            },
        )
        buildColorButtons()
        modeGroup.setOnCheckedChangeListener { _, _ -> updateRoomVisibility() }
        updateRoomVisibility()

        findViewById<View>(R.id.startButton).setOnClickListener { onStartPressed() }
    }

    private fun buildColorButtons() {
        colorRow.removeAllViews()
        val dp = resources.displayMetrics.density
        for (c in TeamColor.entries) {
            val v = View(this)
            val selected = c == color
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(c.argb)
                setStroke(((if (selected) 4 else 1) * dp).toInt(), if (selected) 0xFFFFFFFF.toInt() else 0x55FFFFFF)
            }
            v.contentDescription = c.label
            v.layoutParams = LinearLayout.LayoutParams(0, (40 * dp).toInt(), 1f).apply {
                marginEnd = (6 * dp).toInt()
            }
            v.setOnClickListener {
                color = c
                buildColorButtons()
            }
            colorRow.addView(v)
        }
        colorLabel.text = "Selected: ${color.label}"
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
        prefs.edit()
            .putString("name", nameInput.text.toString().trim())
            .putString("room", roomInput.text.toString().trim())
            .putString("color", color.name)
            .putString("weapon", if (weaponGroup.checkedRadioButtonId == R.id.weaponRifle) Weapons.RIFLE.name else Weapons.PISTOL.name)
            .putString("mode", mode.name)
            .apply()

        val missing = requiredPermissions(mode).filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) launchGame() else permissionRequest.launch(missing.toTypedArray())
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
                .putExtra(GameActivity.EXTRA_COLOR, color.name)
                .putExtra(GameActivity.EXTRA_WEAPON, prefs.getString("weapon", Weapons.PISTOL.name))
                .putExtra(GameActivity.EXTRA_MODE, selectedMode().name)
                .putExtra(GameActivity.EXTRA_ROOM, roomInput.text.toString().trim().uppercase()),
        )
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
