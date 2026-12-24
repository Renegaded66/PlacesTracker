package com.d_drostes_apps.placestracker

import android.Manifest
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.d_drostes_apps.placestracker.data.FeedItem
import com.d_drostes_apps.placestracker.data.Trip
import com.d_drostes_apps.placestracker.data.TripStop
import com.d_drostes_apps.placestracker.service.TrackingService
import com.d_drostes_apps.placestracker.ui.newtrip.NewTripFragment
import com.d_drostes_apps.placestracker.ui.newtrip.TripDetailFragment
import com.d_drostes_apps.placestracker.ui.newtrip.TripPinTimelineView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.d_drostes_apps.placestracker.ui.newtrip.TravelTrackingToggleView
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Erstellen, Bearbeiten, Loeschen und Tracking einer Reise — inklusive der
 * Zustandsregeln (nur eine Reise trackt, Status bleibt konsistent) und der
 * Schutzpfade (fehlende Standortfreigabe, Doppel-Save).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TripCrudTest {

    private fun grantLocation() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    }

    private fun startedServices(): List<Intent> {
        val shadow = shadowOf(RuntimeEnvironment.getApplication())
        val out = mutableListOf<Intent>()
        while (true) {
            val next = shadow.nextStartedService ?: break
            out += next
        }
        return out
    }

    private fun stoppedServices(): List<Intent> {
        val shadow = shadowOf(RuntimeEnvironment.getApplication())
        val out = mutableListOf<Intent>()
        while (true) {
            val next = shadow.nextStoppedService ?: break
            out += next
        }
        return out
    }

    /** Oeffnet den Editor (optional fuer eine bestehende Reise) und wartet, bis
     *  die Felder aus der DB geladen sind — sonst ueberschreibt der Async-Load
     *  spaeter die Testeingaben. */
    private fun openEditor(scenario: ActivityScenario<MainActivity>, tripId: Int = -1, expectedTitle: String? = null) {
        scenario.onActivity { activity ->
            val args = Bundle()
            if (tripId != -1) args.putInt("tripId", tripId)
            activity.host().navController.navigate(R.id.newTripFragment, args)
            activity.host().childFragmentManager.executePendingTransactions()
        }
        if (expectedTitle != null) {
            awaitUntil {
                var loaded = false
                scenario.onActivity { activity ->
                    val editor = activity.host().childFragmentManager.fragments
                        .filterIsInstance<NewTripFragment>().firstOrNull()
                    val field = editor?.view?.findViewById<EditText>(R.id.inputTripTitle)
                    val save = editor?.view?.findViewById<MaterialButton>(R.id.btnSaveTrip)
                    // Save wird erst freigegeben, wenn Reise + Stopps geladen sind
                    loaded = field?.text?.toString() == expectedTitle && save?.isEnabled == true
                }
                loaded
            }
        }
    }

    @Before
    fun resetDatabase() = clearDatabase()

    @Test
    fun tripMitTracking_startetServiceUndMerktFlag() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            grantLocation()
            startedServices()

            scenario.onActivity { activity ->
                activity.host().navController.navigate(R.id.newTripFragment)
                val editor = activity.editor()
                editor.requireView().findViewById<EditText>(R.id.inputTripTitle).setText("Tracking-Trip")
                editor.requireView().findViewById<TravelTrackingToggleView>(R.id.switchAutoTrip).isChecked = true
                editor.requireView().findViewById<MaterialButton>(R.id.btnSaveTrip).performClick()
            }
            idle()

            var start: Intent? = null
            awaitUntil {
                start = startedServices().firstOrNull { it.action == TrackingService.ACTION_START_TRACKING }
                start != null
            }

            scenario.onActivity { activity ->
                val trip = runBlocking { activity.db().tripDao().getAllTripsSync() }
                    .first { it.title == "Tracking-Trip" }
                assertTrue("isTrackingActive muss gesetzt sein", trip.isTrackingActive)
                assertTrue("isAutoTrip muss gesetzt sein", trip.isAutoTrip)
                assertEquals(trip.id, start!!.getIntExtra(TrackingService.EXTRA_TRIP_ID, -1))
            }
        }
    }

    @Test
    fun tripMitTrackingOhneFreigabe_startetKeinenServiceUndBleibtInaktiv() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            startedServices()

            scenario.onActivity { activity ->
                activity.host().navController.navigate(R.id.newTripFragment)
                val editor = activity.editor()
                editor.requireView().findViewById<EditText>(R.id.inputTripTitle).setText("Ohne Freigabe")
                editor.requireView().findViewById<TravelTrackingToggleView>(R.id.switchAutoTrip).isChecked = true
                editor.requireView().findViewById<MaterialButton>(R.id.btnSaveTrip).performClick()
            }
            idle()

            awaitUntil {
                var exists = false
                scenario.onActivity { activity ->
                    exists = runBlocking { activity.db().tripDao().getAllTripsSync() }
                        .any { it.title == "Ohne Freigabe" }
                }
                exists
            }
            scenario.onActivity { activity ->
                val trip = runBlocking { activity.db().tripDao().getAllTripsSync() }
                    .first { it.title == "Ohne Freigabe" }
                assertFalse("Ohne Freigabe darf nicht getrackt werden", trip.isTrackingActive)
                assertTrue("Kein Tracking-Service erwartet",
                    startedServices().none { it.action == TrackingService.ACTION_START_TRACKING })
            }
        }
    }

    @Test
    fun doppelterSaveKlick_erzeugtNurEineReise() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.host().navController.navigate(R.id.newTripFragment)
                val editor = activity.editor()
                editor.requireView().findViewById<EditText>(R.id.inputTripTitle).setText("Doppelklick")
                val save = editor.requireView().findViewById<MaterialButton>(R.id.btnSaveTrip)
                save.performClick()
                // Waehrend des Speicherns ist der Button gesperrt; ist der Save
                // bereits durch, ist der Editor schon verlassen. Beides verhindert
                // einen zweiten Datensatz.
                val locked = !save.isEnabled
                val leftEditor = activity.host().navController.currentDestination?.id != R.id.newTripFragment
                assertTrue("Save muss sperren oder bereits abgeschlossen sein", locked || leftEditor)
            }
            idle()

            scenario.onActivity { activity ->
                val trips = runBlocking { activity.db().tripDao().getAllTripsSync() }
                    .filter { it.title == "Doppelklick" }
                assertEquals("Doppelklick darf nur eine Reise anlegen", 1, trips.size)
            }
        }
    }

    @Test
    fun reiseOhneTitel_wirdAbgelehntUndBleibtImEditor() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripsBefore = 0
            scenario.onActivity { activity ->
                tripsBefore = runBlocking { activity.db().tripDao().getAllTripsSync() }.size
                activity.host().navController.navigate(R.id.newTripFragment)
                val editor = activity.editor()
                editor.requireView().findViewById<MaterialButton>(R.id.btnSaveTrip).performClick()
            }
            idle()

            scenario.onActivity { activity ->
                assertEquals("Editor muss offen bleiben", R.id.newTripFragment,
                    activity.host().navController.currentDestination?.id)
                assertEquals("Es darf keine zusaetzliche Reise entstehen", tripsBefore,
                    runBlocking { activity.db().tripDao().getAllTripsSync() }.size)
            }
        }
    }

    @Test
    fun reiseBearbeiten_aktualisiertTitelUndKehrtInsDetailZurueck() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            scenario.onActivity { activity ->
                tripId = runBlocking {
                    activity.db().tripDao().insertTrip(
                        Trip(title = "Alt", notes = null, date = System.currentTimeMillis())
                    ).toInt()
                }
            }
            openEditor(scenario, tripId, expectedTitle = "Alt")

            scenario.onActivity { activity ->
                val editor = activity.editor()
                editor.requireView().findViewById<EditText>(R.id.inputTripTitle).setText("Neu")
                editor.requireView().findViewById<MaterialButton>(R.id.btnSaveTrip).performClick()
            }
            idle()

            awaitUntil {
                var onFeed = false
                scenario.onActivity { onFeed = it.host().navController.currentDestination?.id == R.id.feedFragment }
                onFeed
            }
            scenario.onActivity { activity ->
                assertEquals("Neu", runBlocking { activity.db().tripDao().getTripById(tripId) }?.title)
                assertEquals(R.id.feedFragment, activity.host().navController.currentDestination?.id)
                activity.feed().childFragmentManager.executePendingTransactions()
                val detail = activity.feed().childFragmentManager.findFragmentById(R.id.detailFragmentContainer)
                assertTrue("Trip-Detail muss offen sein", detail is TripDetailFragment)
            }
        }
    }

    @Test
    fun reiseBearbeitenOhneTracking_stopptFremdesTrackingNicht() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var trackedTripId = -1
            var otherTripId = -1
            scenario.onActivity { activity ->
                val dao = activity.db().tripDao()
                runBlocking {
                    trackedTripId = dao.insertTrip(
                        Trip(title = "Laeuft", notes = null, date = System.currentTimeMillis(), isTrackingActive = true)
                    ).toInt()
                    otherTripId = dao.insertTrip(
                        Trip(title = "Andere", notes = null, date = System.currentTimeMillis())
                    ).toInt()
                }
                stoppedServices() // Queue leeren
            }
            openEditor(scenario, otherTripId, expectedTitle = "Andere")

            scenario.onActivity { activity ->
                val editor = activity.editor()
                editor.requireView().findViewById<EditText>(R.id.inputTripNotes).setText("nur eine Notiz")
                editor.requireView().findViewById<MaterialButton>(R.id.btnSaveTrip).performClick()
            }
            idle()

            scenario.onActivity { activity ->
                assertTrue("Speichern einer anderen Reise darf laufendes Tracking nicht beenden",
                    stoppedServices().none { it.action == TrackingService.ACTION_STOP_TRACKING })
                val tracked = runBlocking { activity.db().tripDao().getTripById(trackedTripId) }
                assertTrue("Getrackte Reise muss aktiv bleiben", tracked?.isTrackingActive == true)
            }
        }
    }

    @Test
    fun trackingAusschalten_stopptServiceUndSetztStatus() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            scenario.onActivity { activity ->
                tripId = runBlocking {
                    activity.db().tripDao().insertTrip(
                        Trip(title = "Stoppen", notes = null, date = System.currentTimeMillis(), isTrackingActive = true)
                    ).toInt()
                }
                stoppedServices()
            }
            openEditor(scenario, tripId, expectedTitle = "Stoppen")

            scenario.onActivity { activity ->
                val editor = activity.editor()
                val switch = editor.requireView().findViewById<TravelTrackingToggleView>(R.id.switchAutoTrip)
                assertTrue("Tracking-Switch muss beim Laden an sein", switch.isChecked)
                switch.isChecked = false
                editor.requireView().findViewById<MaterialButton>(R.id.btnSaveTrip).performClick()
            }
            idle()

            awaitUntil {
                var cleared = false
                scenario.onActivity { activity ->
                    cleared = runBlocking { activity.db().tripDao().getTripById(tripId) }?.isTrackingActive == false
                }
                cleared
            }
            scenario.onActivity { activity ->
                assertTrue("Service muss gestoppt werden",
                    stoppedServices().any { it.action == TrackingService.ACTION_STOP_TRACKING })
                val stored = runBlocking { activity.db().tripDao().getTripById(tripId) }
                assertFalse("Status muss zurueckgesetzt sein", stored?.isTrackingActive == true)
            }
        }
    }

    @Test
    fun reiseLoeschen_entferntDatensatzUndSchliesstDetail() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            scenario.onActivity { activity ->
                tripId = runBlocking {
                    activity.db().tripDao().insertTrip(
                        Trip(title = "Weg damit", notes = null, date = System.currentTimeMillis())
                    ).toInt()
                }
                val trip = runBlocking { activity.db().tripDao().getTripById(tripId) }!!
                activity.feed().navigateToDetail(FeedItem.TripItem(trip, emptyList()), addToBackStack = false)
                activity.feed().childFragmentManager.executePendingTransactions()
            }
            idle()

            scenario.onActivity { activity ->
                val detail = activity.feed().childFragmentManager
                    .findFragmentById(R.id.detailFragmentContainer) as TripDetailFragment
                val toolbar = detail.requireView().findViewById<MaterialToolbar>(R.id.toolbarTrip)
                toolbar.menu.performIdentifierAction(R.id.action_delete, 0)
            }
            idle()

            scenario.onActivity {
                val alert = ShadowDialog.getLatestDialog() as? androidx.appcompat.app.AlertDialog
                assertTrue("Loesch-Bestaetigung fehlt", alert != null)
                alert!!.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            }
            awaitUntil {
                var gone = false
                scenario.onActivity { activity ->
                    gone = runBlocking { activity.db().tripDao().getTripById(tripId) } == null
                }
                gone
            }

            scenario.onActivity { activity ->
                assertNull("Reise muss geloescht sein",
                    runBlocking { activity.db().tripDao().getTripById(tripId) })
                activity.feed().childFragmentManager.executePendingTransactions()
                assertNull("Detail muss geschlossen sein",
                    activity.feed().childFragmentManager.findFragmentById(R.id.detailFragmentContainer))
            }
        }
    }

    @Test
    fun reiseBearbeiten_erhaeltAlleStopps() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            scenario.onActivity { activity ->
                val dao = activity.db().tripDao()
                tripId = runBlocking {
                    val id = dao.insertTrip(
                        Trip(title = "Mit Stopps", notes = null, date = System.currentTimeMillis())
                    ).toInt()
                    dao.insertStop(TripStop(tripId = id, title = "Eins", date = 1000L, location = null, media = emptyList()))
                    dao.insertStop(TripStop(tripId = id, title = "Zwei", date = 2000L, location = null, media = emptyList()))
                    id
                }
            }
            openEditor(scenario, tripId, expectedTitle = "Mit Stopps")

            scenario.onActivity { activity ->
                val editor = activity.editor()
                val save = editor.requireView().findViewById<MaterialButton>(R.id.btnSaveTrip)
                editor.requireView().findViewById<EditText>(R.id.inputTripTitle).setText("Mit Stopps 2")
                save.performClick()
            }
            idle()

            scenario.onActivity { activity ->
                val stops = runBlocking { activity.db().tripDao().getStopsForTripSync(tripId) }
                assertEquals("Stopps duerfen beim Bearbeiten nicht verloren gehen", 2, stops.size)
                assertEquals(listOf("Eins", "Zwei"), stops.map { it.title })
                assertNotEquals("Titel muss aktualisiert sein", "Mit Stopps",
                    runBlocking { activity.db().tripDao().getTripById(tripId) }?.title)
            }
        }
    }
}
