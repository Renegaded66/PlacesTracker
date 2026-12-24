package com.d_drostes_apps.placestracker.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.d_drostes_apps.placestracker.R

class BackgroundOptimizationFragment : Fragment(R.layout.fragment_background_optimization) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val toolbar = view.findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        val statusText = view.findViewById<TextView>(R.id.tvBatteryStatus)
        val statusBox = view.findViewById<View>(R.id.boxBatteryStatus)
        val btnOpenSettings = view.findViewById<Button>(R.id.btnOpenBatterySettings)

        toolbar.setNavigationOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }

        val pm = requireContext().getSystemService(PowerManager::class.java)
        val ignoring = pm.isIgnoringBatteryOptimizations(requireContext().packageName)

        val radius = 18 * resources.displayMetrics.density
        statusText.setTextColor(android.graphics.Color.parseColor("#14201A"))
        if (ignoring) {
            statusText.text = getString(R.string.battery_optimization_disabled)
            statusBox.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(android.graphics.Color.parseColor("#C9F2D0"))
                setStroke((1.5f * resources.displayMetrics.density).toInt(), android.graphics.Color.parseColor("#2E7D4F"))
            }
        } else {
            statusText.text = getString(R.string.battery_optimization_enabled)
            statusBox.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(android.graphics.Color.parseColor("#FFD2CC"))
                setStroke((1.5f * resources.displayMetrics.density).toInt(), android.graphics.Color.parseColor("#B3261E"))
            }
        }

        btnOpenSettings.setOnClickListener {
            try {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                startActivity(intent)
            } catch (e: Exception) {
                val intent = Intent(Settings.ACTION_SETTINGS)
                startActivity(intent)
            }
        }
    }
}
