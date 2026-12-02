package com.gtrack.map.ui

import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.content.ContextCompat
import com.gtrack.map.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar

fun MaterialAlertDialogBuilder.setGtrackSurface(): MaterialAlertDialogBuilder {
    val surface = GradientDrawable().apply {
        setColor(ContextCompat.getColor(context, R.color.cream))
        cornerRadius = 24f * context.resources.displayMetrics.density
    }
    setBackground(surface)
    return this
}

fun MaterialAlertDialogBuilder.showGtrackDialog(): androidx.appcompat.app.AlertDialog {
    val dialog = create()
    dialog.show()
    dialog.window?.setBackgroundDrawable(
        GradientDrawable().apply {
            setColor(ContextCompat.getColor(context, R.color.cream))
            cornerRadius = 24f * context.resources.displayMetrics.density
        },
    )
    return dialog
}

fun View.showGtrackMessage(message: CharSequence) {
    Snackbar.make(this, message, Snackbar.LENGTH_SHORT).apply {
        setBackgroundTint(ContextCompat.getColor(context, R.color.forest))
        setTextColor(ContextCompat.getColor(context, R.color.cream))
        animationMode = Snackbar.ANIMATION_MODE_FADE
        val anchor = findViewById<View>(R.id.controlCol)
            ?: findViewById<View>(R.id.trackDock)
        anchor?.takeIf { it.isShown }?.let(::setAnchorView)
    }.show()
}
