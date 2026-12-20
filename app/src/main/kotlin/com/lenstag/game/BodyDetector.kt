package com.lenstag.game

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import com.lenstag.core.Outfit
import kotlin.math.max
import kotlin.math.min

/**
 * A person seen by the camera. Rectangles are in 0..1 coordinates of the
 * upright camera image, so (0.5, 0.5) is exactly under the crosshair.
 */
data class Body(
    val box: RectF,
    /** Where the outfit was read, or null if the shoulders weren't visible. */
    val torso: RectF?,
    /** Outfit fingerprint read from the torso, or null if the chest wasn't visible enough. */
    val outfit: Outfit?,
    /** The head, for headshots, or null when the face points weren't visible. */
    val head: RectF? = null,
)

data class Detection(val body: Body?, val imageAspect: Float, val at: Long)

/** Runs on every camera frame: finds a person's body and reads their outfit colors. */
class BodyDetector(private val onResult: (Detection) -> Unit) : ImageAnalysis.Analyzer {
    companion object {
        private const val TAG = "BodyDetector"
        private const val MIN_LIKELIHOOD = 0.5f
        private const val GRID = 14
    }

    private val detector = PoseDetection.getClient(
        PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
            .build(),
    )

    override fun analyze(image: ImageProxy) {
        try {
            val rotation = image.imageInfo.rotationDegrees
            val raw = image.toBitmap()
            val bitmap = if (rotation == 0) raw else Bitmap.createBitmap(
                raw, 0, 0, raw.width, raw.height,
                Matrix().apply { postRotate(rotation.toFloat()) }, true,
            )
            val pose = Tasks.await(detector.process(InputImage.fromBitmap(bitmap, 0)))
            val body = findBody(pose, bitmap)
            onResult(Detection(body, bitmap.width.toFloat() / bitmap.height, SystemClock.elapsedRealtime()))
        } catch (e: Exception) {
            Log.w(TAG, "frame failed", e)
        } finally {
            image.close()
        }
    }

    fun close() = detector.close()

    private fun findBody(pose: Pose, bmp: Bitmap): Body? {
        val points = pose.allPoseLandmarks.filter { it.inFrameLikelihood >= MIN_LIKELIHOOD }
        if (points.size < 4) return null
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()

        var left = points.minOf { it.position.x }
        var right = points.maxOf { it.position.x }
        var top = points.minOf { it.position.y }
        var bottom = points.maxOf { it.position.y }
        // Landmarks sit inside the body; grow the box so arms, head and clothes count.
        val padX = max((right - left) * 0.2f, w * 0.04f)
        val padY = max((bottom - top) * 0.1f, h * 0.04f)
        left -= padX; right += padX; top -= padY * 1.5f; bottom += padY
        val box = RectF(
            (left / w).coerceIn(0f, 1f), (top / h).coerceIn(0f, 1f),
            (right / w).coerceIn(0f, 1f), (bottom / h).coerceIn(0f, 1f),
        )

        val torso = torsoRect(pose, w, h)
        val outfit = torso?.let {
            val mid = (it.top + it.bottom) / 2f
            Outfit.fromPixels(
                samplePixels(bmp, RectF(it.left, it.top, it.right, mid)),
                samplePixels(bmp, RectF(it.left, mid, it.right, it.bottom)),
            )
        }
        val torsoNorm = torso?.let { RectF(it.left / w, it.top / h, it.right / w, it.bottom / h) }
        val head = headRect(pose)?.let { RectF(it.left / w, it.top / h, it.right / w, it.bottom / h) }
        return Body(box, torsoNorm, outfit, head)
    }

    /** A box around the head, from the face points (nose, eyes, ears), in pixels. */
    private fun headRect(pose: Pose): RectF? {
        val face = listOf(
            PoseLandmark.NOSE, PoseLandmark.LEFT_EYE, PoseLandmark.RIGHT_EYE,
            PoseLandmark.LEFT_EAR, PoseLandmark.RIGHT_EAR,
            PoseLandmark.LEFT_MOUTH, PoseLandmark.RIGHT_MOUTH,
        ).mapNotNull { t -> pose.getPoseLandmark(t)?.takeIf { it.inFrameLikelihood >= MIN_LIKELIHOOD } }
        if (face.size < 3) return null
        val cx = face.sumOf { it.position.x.toDouble() }.toFloat() / face.size
        val cy = face.sumOf { it.position.y.toDouble() }.toFloat() / face.size
        val spread = max(face.maxOf { it.position.x } - face.minOf { it.position.x }, 12f)
        // The face points cover the middle of the face; a head is about twice as wide and a bit taller.
        val half = spread * 0.9f
        return RectF(cx - half, cy - half * 1.4f, cx + half, cy + half * 1.1f)
    }

    /** The chest/belly area between the shoulders and hips, in pixels. */
    private fun torsoRect(pose: Pose, w: Float, h: Float): RectF? {
        fun lm(type: Int) = pose.getPoseLandmark(type)?.takeIf { it.inFrameLikelihood >= MIN_LIKELIHOOD }
        val ls = lm(PoseLandmark.LEFT_SHOULDER) ?: return null
        val rs = lm(PoseLandmark.RIGHT_SHOULDER) ?: return null
        val x1 = min(ls.position.x, rs.position.x)
        val x2 = max(ls.position.x, rs.position.x)
        val shoulderWidth = x2 - x1
        if (shoulderWidth < 10f) return null // too far away or side-on
        val shoulderY = (ls.position.y + rs.position.y) / 2f
        val lh = lm(PoseLandmark.LEFT_HIP)
        val rh = lm(PoseLandmark.RIGHT_HIP)
        val hipY = if (lh != null && rh != null) (lh.position.y + rh.position.y) / 2f else shoulderY + shoulderWidth * 1.3f
        val torsoHeight = hipY - shoulderY
        if (torsoHeight < 10f) return null
        // Stay inside the shirt: skip the neck, the arms and the belt.
        return RectF(
            (x1 + shoulderWidth * 0.18f).coerceIn(0f, w - 1),
            (shoulderY + torsoHeight * 0.15f).coerceIn(0f, h - 1),
            (x2 - shoulderWidth * 0.18f).coerceIn(0f, w - 1),
            (hipY - torsoHeight * 0.1f).coerceIn(0f, h - 1),
        )
    }

    private fun samplePixels(bmp: Bitmap, r: RectF): IntArray {
        val rows = GRID / 2
        val out = IntArray(GRID * rows)
        var n = 0
        for (gy in 0 until rows) {
            val y = (r.top + (r.height() * (gy + 0.5f) / rows)).toInt().coerceIn(0, bmp.height - 1)
            for (gx in 0 until GRID) {
                val x = (r.left + (r.width() * (gx + 0.5f) / GRID)).toInt().coerceIn(0, bmp.width - 1)
                out[n++] = bmp.getPixel(x, y)
            }
        }
        return out
    }
}
