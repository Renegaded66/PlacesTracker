package com.d_drostes_apps.placestracker.utils

import androidx.fragment.app.Fragment
import com.d_drostes_apps.placestracker.R
import com.google.android.material.datepicker.MaterialDatePicker
import java.util.Calendar
import java.util.TimeZone

/**
 * Einheitlicher, dunkel thematisierter Datums-Dialog (MaterialDatePicker).
 * Liefert Jahr/Monat/Tag in lokaler Zeitzone zurueck.
 */
object DatePickerHelper {

    fun show(
        fragment: Fragment,
        initial: Calendar,
        title: String? = null,
        onPicked: (year: Int, month: Int, dayOfMonth: Int) -> Unit
    ) {
        if (!fragment.isAdded) return
        val utcSelection = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(initial.get(Calendar.YEAR), initial.get(Calendar.MONTH), initial.get(Calendar.DAY_OF_MONTH))
        }.timeInMillis
        val builder = MaterialDatePicker.Builder.datePicker()
            .setTheme(R.style.ThemeOverlay_PlacesTracker_DatePicker)
            .setSelection(utcSelection)
        if (!title.isNullOrBlank()) builder.setTitleText(title)
        val picker = builder.build()
        picker.addOnPositiveButtonClickListener { selection ->
            val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = selection }
            onPicked(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH))
        }
        try {
            picker.show(fragment.childFragmentManager, "date_picker_${System.nanoTime()}")
        } catch (_: Exception) {
            try { picker.show(fragment.parentFragmentManager, "date_picker_${System.nanoTime()}") } catch (_: Exception) {}
        }
    }
}
