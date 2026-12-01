package com.d_drostes_apps.placestracker

import android.os.Bundle
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.d_drostes_apps.placestracker.data.FeedItem
import com.d_drostes_apps.placestracker.data.Trip
import com.d_drostes_apps.placestracker.data.TripStop
import com.d_drostes_apps.placestracker.ui.newtrip.NewTripFragment
import com.d_drostes_apps.placestracker.ui.newtrip.TripStopDetailFragment
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Stopps: anlegen, bearbeiten, loeschen, Detailanzeige und Fehlerpfade. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TripStopsCrudTest {

    private fun seedTrip(activity: MainActivity, title: String = "Reise"): Int = runBlocking {
        activity.db().tripDao().insertTrip(
            Trip(title = title, notes = null, date = System.currentTimeMillis())
        ).toInt()
    }

    private fun seedStop(activity: MainActivity, tripId: Int, title: String, notes: String? = null): Int = runBlocking {
        val dao = activity.db().tripDao()
        dao.insertStop(TripStop(tripId = tripId, title = title, notes = notes, date = 1_700_000_000_000L, location = null, media = emptyList()))
        dao.getStopsForTripSync(tripId).first { it.title == title }.id
    }

    private fun openStopEditor(scenario: ActivityScenario<MainActivity>, tripId: Int, stopId: Int) {
        scenario.onActivity { activity ->
            activity.host().navController.navigate(
                R.id.newTripFragment,
                Bundle().apply {
                    putInt("tripId", tripId)
                    putBoolean("directAddStop", true)
                    putInt("stopId", stopId)
                }
            )
        }
        awaitUntil { ShadowDialog.getLatestDialog()?.isShowing == true }
    }

    @Before
    fun resetDatabase() = clearDatabase()

    @Test
    fun stoppsImNeuenEntwurf_werdenBeimSpeichernUebernommenUndResteEntfernt() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.host().navController.navigate(R.id.newTripFragment)
                val editor = activity.editor()
                editor.requireView().findViewById<EditText>(R.id.inputTripTitle).setText("Entwurf")
                editor.requireView().findViewById<MaterialButton>(R.id.btnAddStop).performClick()

                val dialog = ShadowDialog.getLatestDialog()
                assertNotNull("Stopp-Dialog fehlt", dialog)
                dialog!!.findViewById<EditText>(R.id.inputStopTitle).setText("Zwischenstopp")
                dialog.findViewById<MaterialButton>(R.id.btnConfirmStop).performClick()
            }
            idle()

            scenario.onActivity { activity ->
                // Entwurfs-Stopp liegt mit tripId = -1 in der DB
                val orphans = runBlocking { activity.db().tripDao().getStopsForTripSync(-1) }
                assertEquals("Entwurfs-Stopp muss im Editor sichtbar sein", 1, orphans.size)
                val editor = activity.editor()
                val save = editor.requireView().findViewById<MaterialButton>(R.id.btnSaveTrip)
                val title = editor.requireView().findViewById<EditText>(R.id.inputTripTitle)
                assertTrue("Save-Button muss aktiv sein (Titel='" + title.text + "')", save.isEnabled)
                save.performClick()
            }
            idle()

            awaitUntil {
                var saved = false
                scenario.onActivity { activity ->
                    saved = runBlocking { activity.db().tripDao().getAllTripsSync() }
                        .any { it.title == "Entwurf" }
                }
                saved
            }
            scenario.onActivity { activity ->
                val trips = runBlocking { activity.db().tripDao().getAllTripsSync() }
                val trip = trips.first { it.title == "Entwurf" }
                val stops = runBlocking { activity.db().tripDao().getStopsForTripSync(trip.id) }
                assertEquals("Stopp muss der Reise zugeordnet sein", 1, stops.size)
                assertEquals("Zwischenstopp", stops.first().title)
            }
            // Aufraeumen der Entwurfs-Reste laeuft in derselben Coroutine nach
            // dem Kopieren -> kurz warten statt sofort zu pruefen.
            awaitUntil {
                var clean = false
                scenario.onActivity { activity ->
                    clean = runBlocking { activity.db().tripDao().getStopsForTripSync(-1) }.isEmpty()
                }
                clean
            }
        }
    }

    @Test
    fun neueReiseStartetOhneAlteEntwurfsReste() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                // Rest eines frueheren, abgebrochenen Entwurfs simulieren
                runBlocking {
                    activity.db().tripDao().insertStop(
                        TripStop(tripId = -1, title = "Alter Rest", date = 1L, location = null, media = emptyList())
                    )
                }
                activity.host().navController.navigate(R.id.newTripFragment)
            }
            awaitUntil {
                var empty = false
                scenario.onActivity { activity ->
                    empty = runBlocking { activity.db().tripDao().getStopsForTripSync(-1) }.isEmpty()
                }
                empty
            }
            scenario.onActivity { activity ->
                assertTrue(runBlocking { activity.db().tripDao().getStopsForTripSync(-1) }.isEmpty())
            }
        }
    }

    @Test
    fun stoppOhneTitel_wirdAbgelehnt() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.host().navController.navigate(R.id.newTripFragment)
                activity.editor().requireView().findViewById<MaterialButton>(R.id.btnAddStop).performClick()
                ShadowDialog.getLatestDialog()
                    ?.findViewById<MaterialButton>(R.id.btnConfirmStop)
                    ?.performClick()
            }
            idle()

            scenario.onActivity { activity ->
                assertTrue("Dialog muss offen bleiben",
                    ShadowDialog.getLatestDialog()?.isShowing == true)
                val allStops = runBlocking { activity.db().tripDao().getAllTripStops().first() }
                assertTrue("Es darf kein Stopp entstehen, gefunden: " +
                    allStops.map { "${it.title}/${it.tripId}" }, allStops.isEmpty())
            }
        }
    }

    @Test
    fun stoppBearbeiten_aendertTitelOhneDuplikat() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            var stopId = -1
            scenario.onActivity { activity ->
                tripId = seedTrip(activity)
                stopId = seedStop(activity, tripId, "Alter Name", "Alte Notiz")
            }
            openStopEditor(scenario, tripId, stopId)

            scenario.onActivity {
                val dialog = ShadowDialog.getLatestDialog()!!
                val title = dialog.findViewById<EditText>(R.id.inputStopTitle)
                assertEquals("Dialog muss vorausgefuellt sein", "Alter Name", title.text.toString())
                title.setText("Neuer Name")
                dialog.findViewById<MaterialButton>(R.id.btnConfirmStop).performClick()
            }
            awaitUntil {
                var updated = false
                scenario.onActivity { activity ->
                    updated = runBlocking { activity.db().tripDao().getStopById(stopId) }?.title == "Neuer Name"
                }
                updated
            }

            scenario.onActivity { activity ->
                val stops = runBlocking { activity.db().tripDao().getStopsForTripSync(tripId) }
                assertEquals("Bearbeiten darf kein Duplikat erzeugen", 1, stops.size)
                assertEquals("Neuer Name", stops.first().title)
            }
        }
    }

    @Test
    fun stoppLoeschenImEditorDialog_entferntIhn() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            var stopId = -1
            scenario.onActivity { activity ->
                tripId = seedTrip(activity)
                stopId = seedStop(activity, tripId, "Weg damit")
            }
            openStopEditor(scenario, tripId, stopId)

            scenario.onActivity {
                val dialog = ShadowDialog.getLatestDialog()!!
                dialog.findViewById<MaterialButton>(R.id.btnDeleteStop).performClick()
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
                    gone = runBlocking { activity.db().tripDao().getStopById(stopId) } == null
                }
                gone
            }

            scenario.onActivity { activity ->
                assertNull(runBlocking { activity.db().tripDao().getStopById(stopId) })
            }
        }
    }

    @Test
    fun stoppDetail_zeigtTitelUndNotizen() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            var stopId = -1
            scenario.onActivity { activity ->
                tripId = seedTrip(activity)
                stopId = seedStop(activity, tripId, "Aussicht", "Toller Blick")
                val dao = activity.db().tripDao()
                val trip = runBlocking { dao.getTripById(tripId) }!!
                val stops = runBlocking { dao.getStopsForTripSync(tripId) }
                activity.feed().navigateToDetail(FeedItem.TripItem(trip, stops), stopId = stopId, addToBackStack = false)
                activity.feed().childFragmentManager.executePendingTransactions()
            }
            awaitUntil {
                var shown = false
                scenario.onActivity { activity ->
                    val detail = activity.feed().childFragmentManager.fragments
                        .filterIsInstance<TripStopDetailFragment>().firstOrNull()
                    shown = detail?.view?.findViewById<android.widget.TextView>(R.id.tvDetailTitle)?.text == "Aussicht"
                }
                shown
            }

            scenario.onActivity { activity ->
                val detail = activity.feed().childFragmentManager.fragments
                    .filterIsInstance<TripStopDetailFragment>().first()
                assertEquals("Aussicht",
                    detail.requireView().findViewById<android.widget.TextView>(R.id.tvDetailTitle).text.toString())
                assertEquals("Toller Blick",
                    detail.requireView().findViewById<android.widget.TextView>(R.id.tvDetailNotes).text.toString())
            }
        }
    }

    @Test
    fun stoppDetail_mitUnbekannterId_schliesstOhneAbsturz() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val tripId = seedTrip(activity, "Ohne Stopp")
                val dao = activity.db().tripDao()
                val trip = runBlocking { dao.getTripById(tripId) }!!
                activity.feed().navigateToDetail(
                    FeedItem.TripItem(trip, emptyList()), stopId = 999_999, addToBackStack = false
                )
                activity.feed().childFragmentManager.executePendingTransactions()
            }

            awaitUntil {
                var gone = false
                scenario.onActivity { activity ->
                    activity.feed().childFragmentManager.executePendingTransactions()
                    gone = activity.feed().childFragmentManager.fragments
                        .filterIsInstance<TripStopDetailFragment>().isEmpty()
                }
                gone
            }
        }
    }

    @Test
    fun tripDetail_mitUnbekannterId_schliesstOhneAbsturz() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                // Reise, die es in der DB nicht gibt (z. B. Sync-Rest)
                val ghost = Trip(id = 999_999, title = "Geist", notes = null, date = System.currentTimeMillis())
                activity.feed().navigateToDetail(FeedItem.TripItem(ghost, emptyList()), addToBackStack = false)
                activity.feed().childFragmentManager.executePendingTransactions()
            }

            awaitUntil {
                var closed = false
                scenario.onActivity { activity ->
                    activity.feed().childFragmentManager.executePendingTransactions()
                    closed = activity.feed().childFragmentManager.findFragmentById(R.id.detailFragmentContainer) == null
                }
                closed
            }
        }
    }
}
