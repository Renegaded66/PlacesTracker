package com.d_drostes_apps.placestracker

import android.os.Bundle
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.d_drostes_apps.placestracker.data.FeedItem
import com.d_drostes_apps.placestracker.data.Trip
import com.d_drostes_apps.placestracker.data.TripStop
import com.d_drostes_apps.placestracker.ui.newtrip.NewTripFragment
import com.d_drostes_apps.placestracker.ui.newtrip.TripDetailFragment
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Einstiegspunkte und Anzeige der Reise-Screens (Smoke + Navigation). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TripScreensSmokeTest {

    private fun seedTrip(activity: MainActivity, stops: Int = 0): Int = runBlocking {
        val dao = activity.db().tripDao()
        val id = dao.insertTrip(
            Trip(title = "Smoke-Trip", notes = "Notiz", date = System.currentTimeMillis())
        ).toInt()
        repeat(stops) { i ->
            dao.insertStop(TripStop(tripId = id, title = "Stopp $i", date = 1_000L + i, location = null, media = emptyList()))
        }
        id
    }

    @Before
    fun resetDatabase() = clearDatabase()

    @Test
    fun dashboardPlusReiseTracker_oeffnetEditorMitVoraktiviertemTracking() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val feed = activity.feed()
                feed.requireView().findViewById<FloatingActionButton>(R.id.fabAdd).performClick()
                feed.requireView().findViewById<FloatingActionButton>(R.id.fabTrip).performClick()
            }
            idle()

            scenario.onActivity {
                val sheet = ShadowDialog.getLatestDialog()
                assertNotNull("Trip-Auswahl-Sheet fehlt", sheet)
                sheet!!.findViewById<android.view.View>(R.id.optionTripTracker).performClick()
            }
            idle()

            scenario.onActivity { activity ->
                assertEquals(R.id.newTripFragment, activity.host().navController.currentDestination?.id)
                val editor = activity.host().childFragmentManager.fragments
                    .filterIsInstance<NewTripFragment>().first()
                val switch = editor.requireView().findViewById<SwitchMaterial>(R.id.switchAutoTrip)
                assertTrue("Reise Tracker muss Live-Tracking voraktivieren", switch.isChecked)
            }
        }
    }

    @Test
    fun fullscreenTripDetail_zeigtTitelUndInhalt() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            scenario.onActivity { activity ->
                tripId = seedTrip(activity, stops = 2)
                activity.host().navController.navigate(
                    R.id.tripDetailFragment, Bundle().apply { putInt("tripId", tripId) }
                )
                activity.host().childFragmentManager.executePendingTransactions()
            }
            awaitUntil {
                var loaded = false
                scenario.onActivity { activity ->
                    val detail = activity.host().childFragmentManager.fragments
                        .filterIsInstance<TripDetailFragment>().firstOrNull()
                    loaded = detail?.view?.findViewById<TextView>(R.id.tvTripDetailTitle)?.text == "Smoke-Trip"
                }
                loaded
            }

            scenario.onActivity { activity ->
                val detail = activity.host().childFragmentManager.fragments
                    .filterIsInstance<TripDetailFragment>().first()
                assertEquals("Smoke-Trip",
                    detail.requireView().findViewById<TextView>(R.id.tvTripDetailTitle).text.toString())
                val rv = detail.requireView().findViewById<RecyclerView>(R.id.rvTripDetailStops)
                assertNotNull("Stopp-Liste fehlt", rv.adapter)
                assertTrue("Stopps muessen in der Liste stehen", (rv.adapter?.itemCount ?: 0) >= 2)
            }
        }
    }

    @Test
    fun inlineTripDetail_zeigtStopps() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val tripId = seedTrip(activity, stops = 2)
                val dao = activity.db().tripDao()
                val trip = runBlocking { dao.getTripById(tripId) }!!
                val stops = runBlocking { dao.getStopsForTripSync(tripId) }
                activity.feed().navigateToDetail(FeedItem.TripItem(trip, stops), addToBackStack = false)
                activity.feed().childFragmentManager.executePendingTransactions()
            }
            awaitUntil {
                var ready = false
                scenario.onActivity { activity ->
                    val detail = activity.feed().childFragmentManager
                        .findFragmentById(R.id.detailFragmentContainer) as? TripDetailFragment
                    val rv = detail?.view?.findViewById<RecyclerView>(R.id.rvTripDetailStops)
                    ready = (rv?.adapter?.itemCount ?: 0) >= 2
                }
                ready
            }

            scenario.onActivity { activity ->
                val detail = activity.feed().childFragmentManager
                    .findFragmentById(R.id.detailFragmentContainer) as TripDetailFragment
                val rv = detail.requireView().findViewById<RecyclerView>(R.id.rvTripDetailStops)
                assertTrue((rv.adapter?.itemCount ?: 0) >= 2)
            }
        }
    }
}
