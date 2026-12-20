package com.d_drostes_apps.placestracker

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import com.d_drostes_apps.placestracker.data.Entry
import com.d_drostes_apps.placestracker.data.Trip
import com.d_drostes_apps.placestracker.service.TrackingService
import com.d_drostes_apps.placestracker.utils.SharingManager
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.navigation.NavOptions
import androidx.navigation.NavGraph.Companion.findStartDestination
import android.content.res.ColorStateList
import com.google.android.material.color.MaterialColors
import android.graphics.Color

class MainActivity : AppCompatActivity() {

    private lateinit var navController: NavController


    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val navHostFragment =
            supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment

        navController = navHostFragment.navController

        val bottomNav = findViewById<BottomNavigationView>(R.id.bottomNav)
        // Auf Edge-to-Edge-Geraeten die Navigationsleiste unten freihalten.
        // Wichtig: Die Insets hier konsumieren, sonst wendet die
        // BottomNavigationView sie ein zweites Mal an und ihre Labels werden
        // in einem zu niedrigen Bereich abgeschnitten.
        val bottomNavContainer = findViewById<View>(R.id.bottomNavContainer)
        val navHostView = findViewById<View>(R.id.nav_host_fragment)
        val navBarHeightPx = (80 * resources.displayMetrics.density).toInt()
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(bottomNavContainer) { v, insets ->
            val bottomInset = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, bottomInset)
            val lp = navHostView.layoutParams
            if (lp is android.view.ViewGroup.MarginLayoutParams && lp.bottomMargin != navBarHeightPx + bottomInset) {
                lp.bottomMargin = navBarHeightPx + bottomInset
                navHostView.layoutParams = lp
            }
            return@setOnApplyWindowInsetsListener insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(bottomNavContainer)
        // BottomNavigationView bekommt die System-Insets nicht noch einmal:
        // sonst addiert sie eigenmaechtig Bottom-Padding und schneidet Labels ab.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(bottomNav) { _, _ ->
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
        //    .setupWithNavController(navController)
        bottomNav.setOnItemSelectedListener { item ->
            val options = NavOptions.Builder()
                .setLaunchSingleTop(true)
                .setRestoreState(true)
                .setPopUpTo(navController.graph.findStartDestination().id, inclusive = false, saveState = true)
                // Einfach die weichen Fades nutzen
                .setEnterAnim(R.anim.fade_in)
                .setExitAnim(R.anim.fade_out)
                .setPopEnterAnim(R.anim.fade_in)
                .setPopExitAnim(R.anim.fade_out)
                .build()

            try {
                navController.navigate(item.itemId, null, options)
                true
            } catch (e: Exception) {
                false
            }
        }

        val app = application as PlacesApplication
        lifecycleScope.launch {
            app.userDao.getUserProfile().collectLatest { profile ->
                profile?.themeColor?.let { color ->
                    // Holt sich ein Standard-Grau für die nicht-ausgewählten Tabs
                    val unselectedColor = MaterialColors.getColor(bottomNav, com.google.android.material.R.attr.colorOnSurfaceVariant)

                    // Definiert die Zustände: Ausgewählt vs. Nicht ausgewählt
                    val states = arrayOf(
                        intArrayOf(android.R.attr.state_checked),
                        intArrayOf(-android.R.attr.state_checked)
                    )
                    val colors = intArrayOf(color, unselectedColor)
                    val colorStateList = ColorStateList(states, colors)

                    // Wendet deine Custom-Farbe auf Icons und Text der Navbar an!
                    bottomNav.itemIconTintList = colorStateList
                    bottomNav.itemTextColor = colorStateList
                    
                    // Force transparent active indicator (to remove "gray wall" behind text)
                    try {
                        bottomNav.itemActiveIndicatorColor = ColorStateList.valueOf(Color.TRANSPARENT)
                    } catch (e: Exception) {}
                    bottomNav.clipToPadding = false
                    bottomNav.clipChildren = false
                }
            }
        }

        intent?.let { handleIntent(it) }

        checkAndResumeTracking()
        
        checkBucketList()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val action = intent.action
        val data: Uri? = intent.data

        if (Intent.ACTION_VIEW == action && data != null) {
            val app = application as PlacesApplication
            val sharingManager = SharingManager(this, app.database)
            
            lifecycleScope.launch {
                val friendId = sharingManager.handleImport(data)
                if (friendId != null) {
                    val friend = app.database.friendDao().getFriendById(friendId)
                    Toast.makeText(this@MainActivity, "Import von ${friend?.username} erfolgreich", Toast.LENGTH_LONG).show()
                    
                    val bundle = Bundle().apply {
                        putString("friendId", friendId)
                        putString("username", friend?.username)
                    }
                    navController.navigate(R.id.friendFeedFragment, bundle)
                } else {
                    Toast.makeText(this@MainActivity, "Fehler beim Import der Datei", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun checkAndResumeTracking() {
        lifecycleScope.launch {
            val app = application as PlacesApplication
            val activeTrip = app.database.tripDao().getActiveTrackingTrip()
            activeTrip?.let { trip ->
                // Übergangs-Automation: abgelaufenes Enddatum → Tracking bleibt aus, Trip wird geschlossen
                if (trip.endDate != null && trip.endDate < System.currentTimeMillis()) {
                    app.database.tripDao().updateTrackingStatus(trip.id, false)
                    return@launch
                }
                // Ohne Standortfreigabe wuerde der Service mit einer SecurityException
                // abstuerzen -> Status zuruecksetzen statt starten.
                val granted = ContextCompat.checkSelfPermission(
                    this@MainActivity, android.Manifest.permission.ACCESS_FINE_LOCATION
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(
                        this@MainActivity, android.Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    app.database.tripDao().updateTrackingStatus(trip.id, false)
                    return@launch
                }
                val intent = Intent(this@MainActivity, TrackingService::class.java).apply {
                    action = TrackingService.ACTION_START_TRACKING
                    putExtra(TrackingService.EXTRA_TRIP_ID, trip.id)
                }
                ContextCompat.startForegroundService(this@MainActivity, intent)
            }
        }
    }

    private fun checkBucketList() {
        lifecycleScope.launch {
            val app = application as PlacesApplication
            val bucketDao = app.database.bucketDao()
            val entryDao = app.database.entryDao()
            val tripDao = app.database.tripDao()
            
            val now = System.currentTimeMillis()
            val bucketItems = bucketDao.getAllBucketItems().first()
            
            bucketItems.forEach { item ->
                if (!item.isCompleted && item.date != null && item.date <= now) {
                    if (item.isTrip) {
                        val newTrip = Trip(
                            title = item.title,
                            date = item.date,
                            notes = item.description,
                            coverImage = item.media.firstOrNull()
                        )
                        tripDao.insertTrip(newTrip)
                    } else {
                        val newEntry = Entry(
                            title = item.title,
                            date = item.date,
                            notes = item.description,
                            location = null,
                            media = item.media,
                            coverImage = item.media.firstOrNull()
                        )
                        entryDao.insert(newEntry)
                    }
                    bucketDao.updateBucketItem(item.copy(isCompleted = true))
                    Toast.makeText(this@MainActivity, "'${item.title}' wurde zum Feed hinzugefügt!", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
