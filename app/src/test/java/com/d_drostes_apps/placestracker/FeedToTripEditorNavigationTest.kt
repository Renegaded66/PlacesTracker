package com.d_drostes_apps.placestracker

import androidx.navigation.fragment.NavHostFragment
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.d_drostes_apps.placestracker.ui.newtrip.NewTripFragment
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Reproduziert den kompletten Nutzerpfad: Dashboard (FeedFragment) -> Plus -> Trip
 * -> "Reise Tracker". Der Klick ruft findNavController().navigate(R.id.newTripFragment)
 * auf; dieser Test macht genau diese Navigation in der echten MainActivity und
 * prueft, dass der Editor danach wirklich angezeigt wird.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FeedToTripEditorNavigationTest {

    @Test
    fun navigatingToTripEditorShowsEditor() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val navHost =
                    activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
                navHost.navController.navigate(R.id.newTripFragment)
                activity.supportFragmentManager.executePendingTransactions()
            }
            scenario.onActivity { activity ->
                val navHost =
                    activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
                val current = navHost.navController.currentDestination
                assertTrue(
                    "Erwartet newTripFragment, war aber ${current?.displayName}",
                    current?.id == R.id.newTripFragment
                )
                val fragment = navHost.childFragmentManager.fragments.firstOrNull()
                assertTrue("Editor-View fehlt", fragment is NewTripFragment && fragment.view != null)
            }
        }
    }
}
