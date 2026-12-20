package com.d_drostes_apps.placestracker

import android.os.Bundle
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.d_drostes_apps.placestracker.data.Entry
import com.d_drostes_apps.placestracker.data.FeedItem
import com.d_drostes_apps.placestracker.data.Trip
import com.d_drostes_apps.placestracker.data.TripLocation
import com.d_drostes_apps.placestracker.data.TripStop
import com.d_drostes_apps.placestracker.ui.feed.EntryDetailFragment
import com.d_drostes_apps.placestracker.ui.newtrip.NewTripFragment
import com.d_drostes_apps.placestracker.ui.newtrip.TripDetailFragment
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Regressionen fuer:
 *  - Erlebnis-Detail (inline) mit Stift + Teilen + Loeschen (kein doppeltes Teilen-Icon)
 *  - Reise/Erlebnis im Editor loeschen
 *  - Mini-Stopp vom Globus: Editor vorausgefuellt, Abbruch aendert nichts,
 *    Speichern wandelt den Mini-Stopp in einen echten Stopp um
 *  - Stopp-Pin auf dem Globus hebt das Sheet in die halbseitige Ansicht
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GlobeMiniStopTest {

    @Before
    fun resetDatabase() = clearDatabase()

    private fun seedTripWithMiniStop(activity: MainActivity): Triple<Int, Long, Long> = runBlocking {
        val dao = activity.db().tripDao()
        val tripId = dao.insertTrip(Trip(title = "Mini-Trip", date = 1_700_000_000_000L)).toInt()
        val ts = 1_700_000_500_000L
        dao.insertLocation(TripLocation(tripId = tripId, latitude = 48.1372, longitude = 11.5755, timestamp = ts))
        val loc = dao.getLocationsForTripSync(tripId).first()
        Triple(tripId, loc.id, ts)
    }

    @Test
    fun inlineEntryDetailShowsPencilShareAndDeleteWithoutDuplicateShare() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var entryId = -1
            scenario.onActivity { activity ->
                entryId = runBlocking {
                    val e = Entry(title = "Inline-Erlebnis", date = System.currentTimeMillis(), media = emptyList())
                    activity.db().entryDao().insert(e)
                    activity.db().entryDao().getAllEntriesSync().first().id
                }
                val entry = runBlocking { activity.db().entryDao().getEntryById(entryId) }!!
                activity.feed().navigateToDetail(FeedItem.Experience(entry), addToBackStack = false)
                activity.feed().childFragmentManager.executePendingTransactions()
            }
            awaitUntil {
                var loaded = false
                scenario.onActivity { activity ->
                    val detail = activity.feed().childFragmentManager.fragments
                        .filterIsInstance<EntryDetailFragment>().firstOrNull()
                    loaded = detail?.view?.findViewById<TextView>(R.id.tvDetailTitle)?.text == "Inline-Erlebnis"
                }
                loaded
            }

            scenario.onActivity { activity ->
                val detail = activity.feed().childFragmentManager.fragments
                    .filterIsInstance<EntryDetailFragment>().first()
                val toolbar = detail.requireView().findViewById<MaterialToolbar>(R.id.toolbar)
                assertTrue("Stift fehlt", toolbar.menu.findItem(R.id.action_edit)?.isVisible == true)
                assertTrue("Teilen fehlt", toolbar.menu.findItem(R.id.action_share)?.isVisible == true)
                assertTrue("Loeschen fehlt", toolbar.menu.findItem(R.id.action_delete)?.isVisible == true)
                var shareItems = 0
                for (i in 0 until toolbar.menu.size()) {
                    if (toolbar.menu.getItem(i).itemId == R.id.action_share) shareItems++
                }
                assertEquals("Teilen darf nur einmal im Menue stehen", 1, shareItems)
            }
        }
    }

    @Test
    fun entryEditorShowsDeleteAndRemovesExperience() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var entryId = -1
            scenario.onActivity { activity ->
                entryId = runBlocking {
                    activity.db().entryDao().insert(Entry(title = "Loesch-Erlebnis", date = System.currentTimeMillis(), media = emptyList()))
                    activity.db().entryDao().getAllEntriesSync().first().id
                }
                activity.host().navController.navigate(R.id.newEntryFragment, Bundle().apply { putInt("entryId", entryId) })
            }
            awaitUntil {
                var ready = false
                scenario.onActivity { activity ->
                    val frag = activity.host().childFragmentManager.fragments
                        .firstOrNull { it.view?.findViewById<android.widget.EditText>(R.id.inputTitle) != null }
                    val del = frag?.view?.findViewById<android.view.View>(R.id.btnDeleteEntry)
                    ready = frag?.view?.findViewById<android.widget.EditText>(R.id.inputTitle)?.text?.toString() == "Loesch-Erlebnis" &&
                        del?.visibility == android.view.View.VISIBLE
                }
                ready
            }
            scenario.onActivity { activity ->
                val frag = activity.host().childFragmentManager.fragments
                    .first { it.view?.findViewById<android.view.View>(R.id.btnDeleteEntry) != null }
                frag.requireView().findViewById<android.view.View>(R.id.btnDeleteEntry).performClick()
            }
            idle()
            scenario.onActivity {
                val alert = ShadowDialog.getLatestDialog() as? androidx.appcompat.app.AlertDialog
                assertNotNull("Loesch-Bestaetigung fehlt", alert)
                alert!!.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            }
            awaitUntil {
                var goneAndBack = false
                scenario.onActivity { activity ->
                    goneAndBack = runBlocking { activity.db().entryDao().getEntryById(entryId) } == null &&
                        activity.host().navController.currentDestination?.id == R.id.feedFragment
                }
                goneAndBack
            }
            scenario.onActivity { activity ->
                assertNull(runBlocking { activity.db().entryDao().getEntryById(entryId) })
                assertEquals(R.id.feedFragment, activity.host().navController.currentDestination?.id)
            }
        }
    }

    @Test
    fun tripEditorShowsDeleteAndRemovesTrip() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            scenario.onActivity { activity ->
                tripId = runBlocking {
                    activity.db().tripDao().insertTrip(Trip(title = "Weg damit", date = System.currentTimeMillis())).toInt()
                }
                activity.host().navController.navigate(R.id.newTripFragment, Bundle().apply { putInt("tripId", tripId) })
            }
            awaitUntil {
                var ready = false
                scenario.onActivity { activity ->
                    val editor = activity.editor()
                    val delete = editor.view?.findViewById<MaterialButton>(R.id.btnDeleteTrip)
                    val title = editor.view?.findViewById<android.widget.EditText>(R.id.inputTripTitle)
                    ready = title?.text?.toString() == "Weg damit" && delete?.visibility == android.view.View.VISIBLE
                }
                ready
            }
            scenario.onActivity { activity ->
                activity.editor().requireView().findViewById<MaterialButton>(R.id.btnDeleteTrip).performClick()
            }
            idle()
            scenario.onActivity {
                val alert = ShadowDialog.getLatestDialog() as? androidx.appcompat.app.AlertDialog
                assertNotNull("Loesch-Bestaetigung fehlt", alert)
                alert!!.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            }
            awaitUntil {
                var gone = false
                scenario.onActivity { activity ->
                    gone = runBlocking { activity.db().tripDao().getTripById(tripId) } == null
                }
                gone
            }
            scenario.onActivity { activity ->
                assertNull(runBlocking { activity.db().tripDao().getTripById(tripId) })
                assertEquals(R.id.feedFragment, activity.host().navController.currentDestination?.id)
            }
        }
    }

    @Test
    fun miniStopCancelChangesNothing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            var locationId = -1L
            var ts = 0L
            scenario.onActivity { activity ->
                val (t, l, time) = seedTripWithMiniStop(activity)
                tripId = t; locationId = l; ts = time
                activity.host().navController.navigate(
                    R.id.newTripFragment,
                    Bundle().apply {
                        putInt("tripId", tripId)
                        putBoolean("directAddStop", true)
                        putFloat("preLat", 48.1372f)
                        putFloat("preLon", 11.5755f)
                        putLong("preTime", ts)
                        putLong("preLocationId", locationId)
                    }
                )
            }
            awaitUntil { ShadowDialog.getLatestDialog()?.isShowing == true }

            scenario.onActivity {
                val dialog = ShadowDialog.getLatestDialog()!!
                val coords = dialog.findViewById<TextView>(R.id.tvStopCoordinates)?.text?.toString() ?: ""
                assertTrue("Standort muss vorausgefuellt sein: $coords", coords.contains("48.1372"))
                val date = dialog.findViewById<TextView>(R.id.tvStopDateDisplay)?.text?.toString()
                assertTrue("Datum muss vorausgefuellt sein", !date.isNullOrBlank())
                dialog.findViewById<android.view.View>(R.id.btnBackToTrip).performClick()
            }
            idle()

            awaitUntil {
                var onFeed = false
                scenario.onActivity { activity -> onFeed = activity.host().navController.currentDestination?.id == R.id.feedFragment }
                onFeed
            }
            scenario.onActivity { activity ->
                val dao = activity.db().tripDao()
                assertNotNull("Mini-Stopp muss nach Abbruch bestehen bleiben",
                    runBlocking { dao.getLocationsForTripSync(tripId) }.firstOrNull { it.id == locationId })
                assertTrue("Es darf kein Stopp entstehen",
                    runBlocking { dao.getStopsForTripSync(tripId) }.isEmpty())
            }
        }
    }

    @Test
    fun miniStopSaveConvertsMiniStopToRegularStop() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            var locationId = -1L
            var ts = 0L
            scenario.onActivity { activity ->
                val (t, l, time) = seedTripWithMiniStop(activity)
                tripId = t; locationId = l; ts = time
                activity.host().navController.navigate(
                    R.id.newTripFragment,
                    Bundle().apply {
                        putInt("tripId", tripId)
                        putBoolean("directAddStop", true)
                        putFloat("preLat", 48.1372f)
                        putFloat("preLon", 11.5755f)
                        putLong("preTime", ts)
                        putLong("preLocationId", locationId)
                    }
                )
            }
            awaitUntil { ShadowDialog.getLatestDialog()?.isShowing == true }

            scenario.onActivity {
                val dialog = ShadowDialog.getLatestDialog()!!
                dialog.findViewById<android.widget.EditText>(R.id.inputStopTitle).setText("Marienplatz")
                dialog.findViewById<MaterialButton>(R.id.btnConfirmStop).performClick()
            }
            awaitUntil {
                var converted = false
                scenario.onActivity { activity ->
                    val dao = activity.db().tripDao()
                    val stops = runBlocking { dao.getStopsForTripSync(tripId) }
                    val locs = runBlocking { dao.getLocationsForTripSync(tripId) }
                    converted = stops.any { it.title == "Marienplatz" } && locs.none { it.id == locationId }
                }
                converted
            }
            scenario.onActivity { activity ->
                val stops = runBlocking { activity.db().tripDao().getStopsForTripSync(tripId) }
                assertEquals(1, stops.size)
                assertEquals("Marienplatz", stops.first().title)
                assertEquals(ts, stops.first().date)
                assertTrue(stops.first().location?.startsWith("48.137") == true)
            }
        }
    }

    @Test
    fun globeStopClickExpandsDetailSheetToHalf() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            var stopId = -1
            scenario.onActivity { activity ->
                val dao = activity.db().tripDao()
                tripId = runBlocking {
                    val id = dao.insertTrip(Trip(title = "Globus-Trip", date = System.currentTimeMillis())).toInt()
                    dao.insertStop(TripStop(tripId = id, title = "Stopp", date = System.currentTimeMillis(), location = "48.1,11.5", media = emptyList()))
                    id
                }
                stopId = runBlocking { dao.getStopsForTripSync(tripId).first().id }
                val trip = runBlocking { dao.getTripById(tripId) }!!
                val stops = runBlocking { dao.getStopsForTripSync(tripId) }
                activity.feed().navigateToDetail(FeedItem.TripItem(trip, stops), addToBackStack = false)
                activity.feed().childFragmentManager.executePendingTransactions()
            }
            awaitUntil {
                var ready = false
                scenario.onActivity { activity ->
                    val detail = activity.feed().childFragmentManager.findFragmentById(R.id.detailFragmentContainer) as? TripDetailFragment
                    ready = detail?.view?.findViewById<TextView>(R.id.tvTripDetailTitle)?.text == "Globus-Trip"
                }
                ready
            }
            scenario.onActivity { activity ->
                val feed = activity.feed()
                val container = feed.requireView().findViewById<android.view.View>(R.id.detailFragmentContainer)
                val behavior = BottomSheetBehavior.from(container)
                behavior.state = BottomSheetBehavior.STATE_COLLAPSED
                val detail = feed.childFragmentManager.findFragmentById(R.id.detailFragmentContainer) as TripDetailFragment
                detail.handleGlobeStopClick(stopId)
            }
            idle()
            scenario.onActivity { activity ->
                val container = activity.feed().requireView().findViewById<android.view.View>(R.id.detailFragmentContainer)
                assertEquals(BottomSheetBehavior.STATE_HALF_EXPANDED, BottomSheetBehavior.from(container).state)
            }
        }
    }
}
