package com.lenstag.game

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Surface
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.lenstag.core.Outfit
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Scans the player's own outfit with the selfie camera (or the back camera, if
 * a friend does the scan). It reads the chest over a couple of seconds,
 * averages the readings and saves the result as this player's fingerprint.
 */
class ScanActivity : ComponentActivity() {
    companion object {
        const val PREF_OUTFIT = "outfit"
        private const val FRAMES_NEEDED = 20

        fun savedOutfit(context: Context): Outfit? =
            context.getSharedPreferences("lobby", Context.MODE_PRIVATE)
                .getString(PREF_OUTFIT, null)?.let { Outfit.decode(it) }
    }

    private lateinit var previewView: PreviewView
    private lateinit var overlay: TorsoOverlay
    private lateinit var hint: TextView
    private lateinit var swatches: LinearLayout
    private lateinit var saveButton: Button
    private lateinit var executor: ExecutorService

    private var front = true
    private var detector: BodyDetector? = null
    private val readings = ArrayList<Outfit>()
    private var result: Outfit? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scan)
        keepContentInSafeArea()
        previewView = findViewById(R.id.scanPreview)
        previewView.scaleType = PreviewView.ScaleType.FILL_CENTER
        overlay = findViewById(R.id.scanOverlay)
        hint = findViewById(R.id.scanHint)
        swatches = findViewById(R.id.scanSwatches)
        saveButton = findViewById(R.id.scanSave)
        executor = Executors.newSingleThreadExecutor()

        findViewById<Button>(R.id.scanFlip).setOnClickListener {
            front = !front
            restart()
        }
        findViewById<Button>(R.id.scanRetake).setOnClickListener { restart() }
        saveButton.setOnClickListener {
            val outfit = result ?: return@setOnClickListener
            getSharedPreferences("lobby", Context.MODE_PRIVATE).edit()
                .putString(PREF_OUTFIT, outfit.encode())
                .apply()
            setResult(Activity.RESULT_OK)
            finish()
        }
        restart()
    }

    override fun onDestroy() {
        executor.shutdown()
        detector?.close()
        super.onDestroy()
    }

    private fun restart() {
        readings.clear()
        result = null
        saveButton.isEnabled = false
        showSwatches(null)
        hint.text = if (front) {
            "Hold the phone out at arm's length so your shoulders and chest fill the box. Hold still…"
        } else {
            "Point the back camera at the player: shoulders and chest in view. Hold still…"
        }
        overlay.mirrored = front
        startCamera()
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val selector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .build()
                val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
                val preview = Preview.Builder()
                    .setResolutionSelector(selector)
                    .setTargetRotation(rotation)
                    .build()
                    .also { it.setSurfaceProvider(previewView.surfaceProvider) }
                detector?.close()
                val d = BodyDetector { det -> runOnUiThread { onDetection(det) } }
                detector = d
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(selector)
                    .setTargetRotation(rotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                    .also { it.setAnalyzer(executor, d) }
                val camera = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                provider.unbindAll()
                provider.bindToLifecycle(this, camera, preview, analysis)
            } catch (e: Exception) {
                Toast.makeText(this, "Couldn't open the camera: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun onDetection(det: Detection) {
        if (isFinishing || result != null) return
        val body = det.body
        overlay.imageAspect = det.imageAspect
        overlay.torso = body?.torso
        val outfit = body?.outfit
        overlay.good = outfit != null
        overlay.invalidate()
        if (outfit == null) {
            hint.text = when {
                body == null -> "No one in view yet. Step back a little."
                body.torso == null -> "Show both shoulders and your chest."
                else -> "Hold still…"
            }
            return
        }
        readings += outfit
        hint.text = "Scanning… ${readings.size * 100 / FRAMES_NEEDED}%"
        if (readings.size >= FRAMES_NEEDED) {
            val avg = Outfit.average(readings) ?: return
            result = avg
            saveButton.isEnabled = true
            showSwatches(avg)
            hint.text = "Got it! These are the colors the game will look for. " +
                "Tap \"Use this\", or Retake if they look wrong."
        }
    }

    private fun showSwatches(outfit: Outfit?) {
        swatches.removeAllViews()
        val dp = resources.displayMetrics.density
        for (c in outfit?.swatches().orEmpty()) {
            val v = View(this)
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(c)
                setStroke((2 * dp).toInt(), 0xFFFFFFFF.toInt())
            }
            v.layoutParams = LinearLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt()).apply {
                marginEnd = (8 * dp).toInt()
            }
            swatches.addView(v)
        }
    }
}
