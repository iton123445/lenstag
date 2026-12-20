package com.lenstag.game

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Android 15 draws every app edge to edge, under the status bar, navigation bar and
 * camera notch. This pads the screen's root view by those areas so no text hides under them.
 * [types] picks which areas to avoid: the game screen hides the bars, so it only avoids the notch.
 */
fun Activity.keepContentInSafeArea(
    types: Int = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
) {
    val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0) ?: return
    val start = intArrayOf(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
    ViewCompat.setOnApplyWindowInsetsListener(root) { v: View, insets ->
        val i = insets.getInsets(types)
        v.setPadding(start[0] + i.left, start[1] + i.top, start[2] + i.right, start[3] + i.bottom)
        insets
    }
    ViewCompat.requestApplyInsets(root)
}
