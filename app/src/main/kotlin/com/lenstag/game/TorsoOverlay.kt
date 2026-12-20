package com.lenstag.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** Draws the chest area being scanned on top of the camera picture. */
class TorsoOverlay(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    /** Chest area in 0..1 image coordinates, or null when nobody is in view. */
    var torso: RectF? = null
    var imageAspect = 9f / 16f
    /** The selfie camera's picture is shown mirrored, so the box must be mirrored too. */
    var mirrored = false
    var good = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4 * resources.displayMetrics.density
    }

    override fun onDraw(canvas: Canvas) {
        val t = torso ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        val dispW: Float
        val dispH: Float
        if (w / h > imageAspect) { dispW = w; dispH = w / imageAspect } else { dispH = h; dispW = h * imageAspect }
        val ox = (w - dispW) / 2
        val oy = (h - dispH) / 2
        val left = if (mirrored) 1f - t.right else t.left
        val right = if (mirrored) 1f - t.left else t.right
        paint.color = if (good) Color.rgb(76, 175, 80) else Color.WHITE
        canvas.drawRect(ox + left * dispW, oy + t.top * dispH, ox + right * dispW, oy + t.bottom * dispH, paint)
    }
}
