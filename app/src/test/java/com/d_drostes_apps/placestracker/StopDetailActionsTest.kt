package com.d_drostes_apps.placestracker

import android.content.DialogInterface
import android.os.Looper
import androidx.navigation.fragment.NavHostFragment
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.d_drostes_apps.placestracker.data.FeedItem
import com.d_drostes_apps.placestracker.data.Trip
import com.d_drostes_apps.placestracker.data.TripStop
import com.d_drostes_apps.placestracker.ui.feed.FeedFragment
import com.d_drostes_apps.placestracker.ui.newtrip.NewTripFragment
import com.d_drostes_apps.placestracker.ui.newtrip.TripDetailFragment
import com.d_drostes_apps.placestracker.ui.newtrip.TripStopDetailFragment
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Stopp-Detail: Bearbeiten/Loeschen inkl. Icons, Rueckkehr zum Trip-Detail,
 * und Stopp der Globus-Rotation beim Oeffnen eines Trips.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StopDetailActionsTest {

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun awaitUntil(timeoutMs: Long = 5000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            idle()
            if (condition()) return
            Thread.sleep(40)
        }
        throw AssertionError("Bedingung nicht innerhalb ${timeoutMs}ms erfuellt")
    }

    private fun host(activity: MainActivity): NavHostFragment =
        activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment

    private fun feed(activity: MainActivity): FeedFragment =
        host(activity).childFragmentManager.fragments.filterIsInstance<FeedFragment>().first()

    private fun seedTripWithStop(activity: MainActivity): Pair<Int, Int> = runBlocking {
        val dao = (activity.application as PlacesApplication).database.tripDao()
        val tripId = dao.insertTrip(
            Trip(title = "Stopp-Test", notes = null, date = System.currentTimeMillis())
        ).toInt()
        dao.insertStop(
            TripStop(
                tripId = tripId,
                title = "Aussichtspunkt",
                date = System.currentTimeMillis(),
                location = "52.5200,13.4050",
                media = emptyList()
            )
        )
        val stopId = dao.getStopsForTripSync(tripId).first().id
        tripId to stopId
    }

    private fun openInlineStop(activity: MainActivity, tripId: Int, stopId: Int) {
        val dao = (activity.application as PlacesApplication).database.tripDao()
        val trip = runBlocking { dao.getTripById(tripId) }!!
        val stops = runBlocking { dao.getStopsForTripSync(tripId) }
        feed(activity).navigateToDetail(FeedItem.TripItem(trip, stops), stopId = stopId, addToBackStack = false)
        feed(activity).childFragmentManager.executePendingTransactions()
    }

    private fun stopDetail(activity: MainActivity): TripStopDetailFragment {
        feed(activity).childFragmentManager.executePendingTransactions()
        return feed(activity).childFragmentManager.fragments.filterIsInstance<TripStopDetailFragment>().first()
    }

    @Before
    fun resetDatabase() = clearDatabase()

    @Test
    fun stopDetailShowsEditAndDeleteWithIcons() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val (tripId, stopId) = seedTripWithStop(activity)
                openInlineStop(activity, tripId, stopId)
            }
            idle()

            scenario.onActivity { activity ->
                val detail = stopDetail(activity)
                val toolbar = detail.requireView().findViewById<MaterialToolbar>(R.id.toolbar)
                val edit = toolbar.menu.findItem(R.id.action_edit)
                val delete = toolbar.menu.findItem(R.id.action_delete)
                assertTrue("Bearbeiten fehlt in der Stopp-Ansicht", edit != null && edit.isVisible)
                assertTrue("Loeschen fehlt in der Stopp-Ansicht", delete != null && delete.isVisible)
                assertNotNull("Bearbeiten-Icon fehlt", edit.icon)
                assertNotNull("Loeschen-Icon fehlt", delete.icon)
            }
        }
    }

    @Test
    fun editingStopOpensEditorWithStopId() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            var stopId = -1
            scenario.onActivity { activity ->
                val ids = seedTripWithStop(activity)
                tripId = ids.first
                stopId = ids.second
                openInlineStop(activity, tripId, stopId)
            }
            idle()

            scenario.onActivity { activity ->
                val toolbar = stopDetail(activity).requireView().findViewById<MaterialToolbar>(R.id.toolbar)
                toolbar.menu.performIdentifierAction(R.id.action_edit, 0)
            }
            idle()

            scenario.onActivity { activity ->
                val nav = host(activity).navController
                assertEquals("Editor muss offen sein", R.id.newTripFragment, nav.currentDestination?.id)
                val args = nav.currentBackStackEntry?.arguments
                assertEquals(stopId, args?.getInt("stopId"))
                assertEquals(tripId, args?.getInt("tripId"))
                assertTrue(args?.getBoolean("directAddStop") == true)
            }
        }
    }

    @Test
    fun deletingStopRemovesItAndReturnsToTripDetail() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            var stopId = -1
            scenario.onActivity { activity ->
                val ids = seedTripWithStop(activity)
                tripId = ids.first
                stopId = ids.second
                openInlineStop(activity, tripId, stopId)
            }
            idle()

            scenario.onActivity { activity ->
                val toolbar = stopDetail(activity).requireView().findViewById<MaterialToolbar>(R.id.toolbar)
                toolbar.menu.performIdentifierAction(R.id.action_delete, 0)
            }
            idle()

            scenario.onActivity {
                val alert = org.robolectric.shadows.ShadowDialog.getLatestDialog() as? androidx.appcompat.app.AlertDialog
                assertNotNull("Loesch-Bestaetigung fehlt", alert)
                alert!!.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            }
            awaitUntil {
                val dao = (getApp())!!.database.tripDao()
                runBlocking { dao.getStopById(stopId) } == null
            }
            idle()

            scenario.onActivity { activity ->
                val dao = (activity.application as PlacesApplication).database.tripDao()
                assertTrue("Stopp muss geloescht sein", runBlocking { dao.getStopById(stopId) } == null)

                // Dashboard ist aktiv und das Trip-Detail wieder offen
                assertEquals(R.id.feedFragment, host(activity).navController.currentDestination?.id)
                val f = feed(activity)
                f.childFragmentManager.executePendingTransactions()
                val detail = f.childFragmentManager.findFragmentById(R.id.detailFragmentContainer)
                assertTrue("Trip-Detail muss offen sein, war: $detail", detail is TripDetailFragment)
                assertEquals(tripId, detail!!.requireArguments().getInt("tripId"))
            }
        }
    }

    @Test
    fun openingTripStopsGlobeRotation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val (tripId, _) = seedTripWithStop(activity)
                val dao = (activity.application as PlacesApplication).database.tripDao()
                val trip = runBlocking { dao.getTripById(tripId) }!!
                val stops = runBlocking { dao.getStopsForTripSync(tripId) }
                assertTrue("Vor dem Oeffnen darf nicht gestoppt sein", !feed(activity).globeRotationStopped)
                feed(activity).navigateToDetail(FeedItem.TripItem(trip, stops), addToBackStack = false)
            }
            idle()
            scenario.onActivity { activity ->
                assertTrue("Globus-Rotation muss beim Trip-Oeffnen stoppen",
                    feed(activity).globeRotationStopped)
            }
        }
    }

    /** Application aus dem laufenden Robolectric-Kontext. */
    private fun getApp(): PlacesApplication? =
        org.robolectric.RuntimeEnvironment.getApplication() as? PlacesApplication
}
