package com.d_drostes_apps.placestracker.ui.newtrip

import com.d_drostes_apps.placestracker.R

/** Zentrale Liste der Verkehrsmittel: Schluessel, Icon, Label. */
object TransportModes {
    data class Option(val key: String, val iconRes: Int, val labelRes: Int)

    val options: List<Option> = listOf(
        Option("car", R.drawable.ic_transport_car, R.string.transport_car),
        Option("bike", R.drawable.ic_transport_bike, R.string.transport_bike),
        Option("plane", R.drawable.ic_transport_plane, R.string.transport_plane),
        Option("train", R.drawable.ic_transport_train, R.string.transport_train),
        Option("walk", R.drawable.ic_transport_walk, R.string.transport_walk),
        Option("boat", R.drawable.ic_transport_boat, R.string.transport_boat)
    )

    val noneOption = Option("none", R.drawable.ic_transport_none, R.string.transport_none)

    val optionsWithNone: List<Option> = options + noneOption

    fun iconRes(mode: String?): Int =
        optionsWithNone.firstOrNull { it.key == mode }?.iconRes ?: R.drawable.ic_transport_none

    fun labelRes(mode: String?): Int =
        optionsWithNone.firstOrNull { it.key == mode }?.labelRes ?: R.string.transport_none
}
