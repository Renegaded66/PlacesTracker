package com.d_drostes_apps.placestracker

import android.app.Dialog
import android.os.Looper
import android.widget.EditText
import androidx.navigation.fragment.NavHostFragment
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.d_drostes_apps.placestracker.data.FeedItem
import com.d_drostes_apps.placestracker.data.Trip
import com.d_drostes_apps.placestracker.ui.feed.FeedFragment
import com.d_drostes_apps.placestracker.ui.newtrip.NewTripFragment
import com.d_drostes_apps.placestracker.ui.newtrip.TripDetailFragment
import com.d_drostes_apps.placestracker.ui.newtrip.TripPinTimelineView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Regressionen rund um den Reise-Flow:
 *  - Reise Tracker aktiviert den Live-Tracking-Toggle vor
 *  - Speichern landet im Dashboard und oeffnet dort das Trip-Detail (inline)
 *  - Inline-Detail bietet Bearbeiten/Loeschen/Teilen an
 *  - Stopp-Editor laesst sich oeffnen (Layout-Inflation) und ist bedienbar
 *  - Fullscreen-Trip-Detail-Sheet ist ziehbar und nicht wegwischbar
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TripFlowRegressionTest {

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Wartet bis Bedingung erfuellt ist (Room-IO + Main-Looper brauchen echte Zeit). */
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

    private fun editor(activity: MainActivity): NewTripFragment {
        host(activity).childFragmentManager.executePendingTransactions()
        return host(activity).childFragmentManager.fragments.filterIsInstance<NewTripFragment>().first()
    }

    @Before
    fun resetDatabase() = clearDatabase()

    @Test
    fun preTrackingActivatesSwitch() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                host(activity).navController.navigate(
                    R.id.newTripFragment,
                    android.os.Bundle().apply { putBoolean("preTracking", true) }
                )
                val editor = editor(activity)
                val switch = editor.requireView().findViewById<com.d_drostes_apps.placestracker.ui.newtrip.TravelTrackingToggleView>(R.id.switchAutoTrip)
                assertTrue("Live-Tracking-Toggle muss voraktiviert sein", switch.isChecked)
            }
        }
    }

    @Test
    fun savingNewTripOpensInlineDetail() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                host(activity).navController.navigate(R.id.newTripFragment)
                val editor = editor(activity)
                editor.requireView().findViewById<EditText>(R.id.inputTripTitle).setText("Regression-Trip")
                editor.requireView().findViewById<MaterialButton>(R.id.btnSaveTrip).performClick()
            }
            awaitUntil {
                var onFeed = false
                scenario.onActivity { onFeed = host(it).navController.currentDestination?.id == R.id.feedFragment }
                onFeed
            }

            scenario.onActivity { activity ->
                val nav = host(activity).navController
                assertEquals("Nach dem Speichern muss das Dashboard aktiv sein",
                    R.id.feedFragment, nav.currentDestination?.id)

                val feed = host(activity).childFragmentManager.fragments.filterIsInstance<FeedFragment>().first()
                feed.childFragmentManager.executePendingTransactions()
                val detail = feed.childFragmentManager.findFragmentById(R.id.detailFragmentContainer)
                assertTrue("Trip-Detail muss inline geoeffnet sein, war: $detail", detail is TripDetailFragment)
                val tripId = detail!!.requireArguments().getInt("tripId")
                assertTrue("tripId muss gesetzt sein", tripId > 0)

                // und der Datensatz existiert wirklich
                val app = activity.application as PlacesApplication
                val stored = runBlocking { app.database.tripDao().getTripById(tripId) }
                assertNotNull(stored)
                assertEquals("Regression-Trip", stored!!.title)
            }
        }
    }

    @Test
    fun inlineDetailOffersEditAndDelete() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            scenario.onActivity { activity ->
                val app = activity.application as PlacesApplication
                tripId = runBlocking {
                    app.database.tripDao().insertTrip(
                        Trip(title = "Bearbeitbar", notes = null, date = System.currentTimeMillis())
                    ).toInt()
                }
                val feed = host(activity).childFragmentManager.fragments.filterIsInstance<FeedFragment>().first()
                val trip = runBlocking { app.database.tripDao().getTripById(tripId) }!!
                feed.navigateToDetail(FeedItem.TripItem(trip, emptyList()), addToBackStack = false)
                feed.childFragmentManager.executePendingTransactions()
            }
            idle()

            scenario.onActivity { activity ->
                val feed = host(activity).childFragmentManager.fragments.filterIsInstance<FeedFragment>().first()
                val detail = feed.childFragmentManager.findFragmentById(R.id.detailFragmentContainer) as TripDetailFragment
                val toolbar = detail.requireView().findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbarTrip)
                assertTrue("Bearbeiten muss im Inline-Detail sichtbar sein",
                    toolbar.menu.findItem(R.id.action_edit)?.isVisible == true)
                assertTrue("Loeschen muss im Inline-Detail sichtbar sein",
                    toolbar.menu.findItem(R.id.action_delete)?.isVisible == true)
                assertTrue("Teilen muss erreichbar sein",
                    toolbar.menu.findItem(R.id.action_share)?.isVisible == true)
                assertTrue("tripId unerwartet", tripId > 0)
            }
        }
    }

    @Test
    fun stopEditorInflatesWithAllControls() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                host(activity).navController.navigate(R.id.newTripFragment)
                val editor = editor(activity)
                editor.requireView().findViewById<MaterialButton>(R.id.btnAddStop).performClick()

                val dialog: Dialog? = ShadowDialog.getLatestDialog()
                assertNotNull("Stopp-Editor wurde nicht geoeffnet", dialog)
                assertTrue(dialog!!.isShowing)
                val root = dialog.window!!.decorView
                assertNotNull(root.findViewById<EditText>(R.id.inputStopTitle))
                assertNotNull(root.findViewById<EditText>(R.id.inputStopNotes))
                assertNotNull(root.findViewById<MaterialButton>(R.id.btnConfirmStop))
                assertNotNull(root.findViewById<MaterialButton>(R.id.btnDeleteStop))
                assertNotNull(root.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvStopMedia))
                assertNotNull(root.findViewById<android.webkit.WebView>(R.id.stopCesiumWebView))
            }
        }
    }

    @Test
    fun savingStopFromEditorReturnsToTripDetail() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            scenario.onActivity { activity ->
                val app = activity.application as PlacesApplication
                tripId = runBlocking {
                    app.database.tripDao().insertTrip(
                        Trip(title = "Stopp-Trip", notes = null, date = System.currentTimeMillis())
                    ).toInt()
                }
                host(activity).navController.navigate(
                    R.id.newTripFragment,
                    android.os.Bundle().apply {
                        putInt("tripId", tripId)
                        putBoolean("directAddStop", true)
                        putLong("preTime", System.currentTimeMillis())
                    }
                )
            }

            // Editor laedt den Trip und oeffnet automatisch den Stopp-Editor
            awaitUntil { ShadowDialog.getLatestDialog()?.isShowing == true }
            scenario.onActivity {
                val dialog = ShadowDialog.getLatestDialog()
                val root = dialog.window!!.decorView
                root.findViewById<EditText>(R.id.inputStopTitle).setText("Eiffelturm")
                root.findViewById<MaterialButton>(R.id.btnConfirmStop).performClick()
            }
            awaitUntil {
                var current = 0
                scenario.onActivity { current = host(it).navController.currentDestination?.id ?: 0 }
                current == R.id.feedFragment
            }

            scenario.onActivity { activity ->
                val feed = host(activity).childFragmentManager.fragments.filterIsInstance<FeedFragment>().first()
                feed.childFragmentManager.executePendingTransactions()
                val detail = feed.childFragmentManager.findFragmentById(R.id.detailFragmentContainer)
                assertTrue("Nach dem Stopp-Speichern muss das Trip-Detail offen sein, war: $detail",
                    detail is TripDetailFragment)
                assertEquals(tripId, detail!!.requireArguments().getInt("tripId"))

                // Stopp wurde wirklich gespeichert
                val app = activity.application as PlacesApplication
                val stops = runBlocking { app.database.tripDao().getStopsForTripSync(tripId) }
                assertEquals(1, stops.size)
                assertEquals("Eiffelturm", stops.first().title)
            }
        }
    }

    @Test
    fun fullscreenTripSheetIsDraggableAndNotHideable() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var tripId = -1
            scenario.onActivity { activity ->
                val app = activity.application as PlacesApplication
                tripId = runBlocking {
                    app.database.tripDao().insertTrip(
                        Trip(title = "Sheet-Trip", notes = null, date = System.currentTimeMillis())
                    ).toInt()
                }
                host(activity).navController.navigate(
                    R.id.tripDetailFragment,
                    android.os.Bundle().apply { putInt("tripId", tripId) }
                )
                host(activity).childFragmentManager.executePendingTransactions()
            }
            idle()

            scenario.onActivity { activity ->
                val detail = host(activity).childFragmentManager.fragments
                    .filterIsInstance<TripDetailFragment>().first()
                val sheet = detail.requireView().findViewById<android.view.View>(R.id.bottomSheetTrip)
                val behavior = BottomSheetBehavior.from(sheet)
                assertTrue("Sheet muss ziehbar sein", behavior.isDraggable)
                assertFalse("Sheet darf nicht komplett wegwischbar sein", behavior.isHideable)
                assertTrue("Peek muss einen Griff sichtbar lassen", behavior.peekHeight > 0)
            }
        }
    }
}
