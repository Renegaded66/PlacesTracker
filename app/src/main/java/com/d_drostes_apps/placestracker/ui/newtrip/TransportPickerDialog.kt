package com.d_drostes_apps.placestracker.ui.newtrip

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.LinearLayout
import com.d_drostes_apps.placestracker.R
import com.google.android.material.color.MaterialColors
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.button.MaterialButton
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Animiertes Pop-up zur Auswahl des Verkehrsmittels fuer einen Reiseabschnitt.
 * Checkbox "Fuer die ganze Reise uebernehmen" ist standardmaessig NICHT gesetzt.
 */
class TransportPickerDialog(private val context: Context) {

    private var dialog: Dialog? = null
    private var onApply: ((String, Boolean) -> Unit)? = null
    private var selectedMode: String = "car"

    fun show(currentMode: String?, onApply: (mode: String, applyAll: Boolean) -> Unit) {
        this.onApply = onApply
        selectedMode = if (currentMode.isNullOrBlank()) "none" else currentMode

        val d = Dialog(context)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LayoutInflater.from(context).inflate(R.layout.dialog_transport_picker, null)
        d.setContentView(root)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply { dimAmount = 0.55f }
            val width = (context.resources.displayMetrics.widthPixels * 0.90f).toInt()
            val maxW = (380 * context.resources.displayMetrics.density).toInt()
            setLayout(minOf(width, maxW), WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
        }
        dialog = d

        val container = root.findViewById<LinearLayout>(R.id.llTransportOptions)
        val density = context.resources.displayMetrics.density
        val primary = MaterialColors.getColor(root, androidx.appcompat.R.attr.colorPrimary, Color.parseColor("#FF7A45"))
        val onPrimary = MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnPrimary, Color.BLACK)
        val surfaceVar = MaterialColors.getColor(root, com.google.android.material.R.attr.colorSurfaceVariant, Color.parseColor("#2A2D33"))
        val onSurfaceVar = MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.LTGRAY)

        val buttons = mutableListOf<Pair<ImageButton, String>>()
        TransportModes.optionsWithNone.forEachIndexed { index, option ->
            val btn = ImageButton(context).apply {
                val size = (46 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    marginStart = (4 * density).toInt()
                    marginEnd = (4 * density).toInt()
                }
                background = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.bg_transport_circle)?.mutate()
                setImageResource(option.iconRes)
                contentDescription = context.getString(option.labelRes)
                tag = option.key
                alpha = 0f
                scaleX = 0.4f
                scaleY = 0.4f
                translationY = 16f * density
                setOnClickListener {
                    selectedMode = option.key
                    updateButtons(buttons, primary, onPrimary, surfaceVar, onSurfaceVar, density, animateChosen = this)
                }
            }
            container.addView(btn)
            buttons += btn to option.key
        }
        updateButtons(buttons, primary, onPrimary, surfaceVar, onSurfaceVar, density, animateChosen = null)

        val cbApplyAll = root.findViewById<MaterialCheckBox>(R.id.cbApplyAll)
        cbApplyAll.isChecked = false // Default: nein

        val btnApply = root.findViewById<MaterialButton>(R.id.btnTransportApply)
        val btnCancel = root.findViewById<MaterialButton>(R.id.btnTransportCancel)
        btnCancel.setOnClickListener { dismissAnimated(root) }
        btnApply.setOnClickListener {
            val applyAll = cbApplyAll.isChecked
            val mode = selectedMode
            dismissAnimated(root) { onApply?.invoke(mode, applyAll) }
        }
        d.setOnShowListener {
            // Pop-in des Dialogs + gestaffeltes Einfliegen der Verkehrsmittel-Icons
            root.scaleX = 0.82f
            root.scaleY = 0.82f
            root.alpha = 0f
            root.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(260).setInterpolator(OvershootInterpolator(1.5f)).start()
            buttons.forEachIndexed { idx, (btn, _) ->
                btn.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setStartDelay(70L + idx * 35L)
                    .setDuration(240)
                    .setInterpolator(OvershootInterpolator(1.8f))
                    .start()
            }
        }
        d.show()
    }

    private fun updateButtons(
        buttons: List<Pair<ImageButton, String>>,
        primary: Int, onPrimary: Int, surfaceVar: Int, onSurfaceVar: Int,
        density: Float,
        animateChosen: ImageButton?
    ) {
        buttons.forEach { (btn, key) ->
            val selected = key == selectedMode
            btn.backgroundTintList = ColorStateList.valueOf(if (selected) primary else surfaceVar)
            btn.imageTintList = ColorStateList.valueOf(if (selected) onPrimary else onSurfaceVar)
            btn.elevation = if (selected) 6f * density else 0f
            if (btn !== animateChosen) {
                btn.scaleX = if (selected) 1.08f else 1f
                btn.scaleY = if (selected) 1.08f else 1f
            }
        }
        animateChosen?.let { chosen ->
            chosen.animate().scaleX(1.18f).scaleY(1.18f).setDuration(110).withEndAction {
                chosen.animate().scaleX(1.08f).scaleY(1.08f).setDuration(140).start()
            }.start()
        }
    }

    private fun dismissAnimated(root: View, after: (() -> Unit)? = null) {
        val d = dialog
        root.animate().alpha(0f).scaleX(0.88f).scaleY(0.88f)
            .setDuration(170)
            .withEndAction {
                try { d?.dismiss() } catch (_: Exception) {}
                after?.invoke()
            }
            .start()
    }
}
