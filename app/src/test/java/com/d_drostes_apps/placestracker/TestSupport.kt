package com.d_drostes_apps.placestracker

import android.os.Looper
import androidx.navigation.fragment.NavHostFragment
import androidx.test.core.app.ActivityScenario
import com.d_drostes_apps.placestracker.data.AppDatabase
import com.d_drostes_apps.placestracker.ui.feed.FeedFragment
import com.d_drostes_apps.placestracker.ui.newtrip.NewTripFragment
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Gemeinsame Helfer fuer die Robolectric-Tests der Reise-/Tracking-Bereiche. */

fun idle() = shadowOf(Looper.getMainLooper()).idle()

/** Wartet bis die Bedingung erfuellt ist (Room-IO + Main-Looper brauchen echte Zeit). */
fun awaitUntil(timeoutMs: Long = 6000, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < end) {
        idle()
        if (condition()) return
        Thread.sleep(40)
    }
    throw AssertionError("Bedingung nicht innerhalb ${timeoutMs}ms erfuellt")
}

fun MainActivity.host(): NavHostFragment =
    supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment

fun MainActivity.feed(): FeedFragment {
    host().childFragmentManager.executePendingTransactions()
    return host().childFragmentManager.fragments.filterIsInstance<FeedFragment>().first()
}

fun MainActivity.editor(): NewTripFragment {
    host().childFragmentManager.executePendingTransactions()
    return host().childFragmentManager.fragments.filterIsInstance<NewTripFragment>().first()
}

fun MainActivity.db(): AppDatabase = (application as PlacesApplication).database

fun ActivityScenario<MainActivity>.onUi(block: (MainActivity) -> Unit) = onActivity(block)

/** Setzt die Room-Datenbank vor jedem Test zurueck (Robolectric teilt sich den
 *  DB-Singleton ueber Testmethoden hinweg — sonst testen spaetere Tests auf
 *  Daten frueherer Tests). */
fun clearDatabase() {
    val db = (RuntimeEnvironment.getApplication() as PlacesApplication).database
    kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) { db.clearAllTables() }
}
