package com.d_drostes_apps.placestracker

import androidx.fragment.app.testing.launchFragmentInContainer
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.d_drostes_apps.placestracker.ui.newtrip.NewTripFragment
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Reproduziert den gemeldeten Absturz: Dashboard -> Plus -> Trip -> "Reise Tracker"
 * navigiert zu NewTripFragment. Dieser Test startet den Editor frisch (tripId=-1)
 * unter Robolectric, damit ein Startup-Crash (Inflation, null-View, Room) als
 * echter Stacktrace sichtbar wird.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NewTripFragmentLaunchTest {

    @Test
    fun freshTripEditorOpensWithoutCrash() {
        val scenario = launchFragmentInContainer<NewTripFragment>(themeResId = R.style.Theme_PlacesTracker)
        scenario.onFragment { fragment ->
            assertNotNull("Fragment-View wurde nicht erzeugt", fragment.view)
        }
    }
}
