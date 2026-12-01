package com.d_drostes_apps.placestracker

import android.Manifest
import android.app.Application
import android.content.Intent
import android.location.Location
import com.d_drostes_apps.placestracker.data.Trip
import com.d_drostes_apps.placestracker.data.TripLocation
import com.d_drostes_apps.placestracker.service.TrackingService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Live-Tracking: Service-Start/-Stopp, Foreground-Notification, fehlende
 * Standortfreigabe, geloeschte Reise, Enddatum und Distanz-Filter.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrackingServiceTest {

    private fun app(): Application = RuntimeEnvironment.getApplication()

    private fun db() = (app() as PlacesApplication).database

    private fun grantLocation() {
        shadowOf(app()).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    }

    private fun startIntent(tripId: Int = -1): Intent =
        Intent(app(), TrackingService::class.java).apply {
            action = TrackingService.ACTION_START_TRACKING
            if (tripId != -1) putExtra(TrackingService.EXTRA_TRIP_ID, tripId)
        }

    private fun newTrip(title: String = "Track", endDate: Long? = null, tracking: Boolean = true): Int = runBlocking {
        db().tripDao().insertTrip(
            Trip(
                title = title,
                notes = null,
                date = System.currentTimeMillis(),
                endDate = endDate,
                isTrackingActive = tracking
            )
        ).toInt()
    }

    private fun location(lat: Double, lon: Double) = Location("test").apply {
        latitude = lat
        longitude = lon
    }

    @Before
    fun resetDatabase() = clearDatabase()

    @Test
    fun ohneTripId_wirdKeinForegroundGestartetUndNichtsStoppt() {
        val service = Robolectric.buildService(TrackingService::class.java, startIntent()).create().get()
        service.onStartCommand(startIntent(), 0, 1)

        val shadow = shadowOf(service)
        assertNull("Ohne Trip-ID darf keine Notification erscheinen", shadow.lastForegroundNotification)
        assertFalse("Service darf nicht von selbst stoppen", shadow.isStoppedBySelf)
    }

    @Test
    fun mitTripId_zeigtForegroundNotification() {
        grantLocation()
        val tripId = newTrip()
        val service = Robolectric.buildService(TrackingService::class.java, startIntent(tripId)).create().get()
        service.onStartCommand(startIntent(tripId), 0, 1)

        assertNotNull("Tracking muss als Foreground-Service laufen",
            shadowOf(service).lastForegroundNotification)
    }

    @Test
    fun ohneStandortFreigabe_stopptSichUndSetztStatusZurueck() {
        val tripId = newTrip(tracking = true)

        val service = Robolectric.buildService(TrackingService::class.java, startIntent(tripId)).create().get()
        service.onStartCommand(startIntent(tripId), 0, 1)

        awaitUntil { shadowOf(service).isStoppedBySelf }
        awaitUntil { runBlocking { db().tripDao().getTripById(tripId) }?.isTrackingActive == false }
        assertNull("Keine Notification ohne Freigabe", shadowOf(service).lastForegroundNotification)
    }

    @Test
    fun stopAction_beendetDenService() {
        grantLocation()
        val tripId = newTrip()
        val service = Robolectric.buildService(TrackingService::class.java, startIntent(tripId)).create().get()
        service.onStartCommand(startIntent(tripId), 0, 1)

        val stop = Intent(app(), TrackingService::class.java).apply {
            action = TrackingService.ACTION_STOP_TRACKING
        }
        service.onStartCommand(stop, 0, 2)

        assertTrue("Service muss sich beenden", shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun geloeschteReise_beendetTracking() {
        grantLocation()
        val tripId = newTrip()
        runBlocking { db().tripDao().updateTrackingStatus(tripId, true) }

        val service = Robolectric.buildService(TrackingService::class.java, startIntent(tripId)).create().get()
        service.onStartCommand(startIntent(tripId), 0, 1)

        runBlocking {
            val trip = db().tripDao().getTripById(tripId)!!
            db().tripDao().deleteTrip(trip)
        }
        service.checkAndSaveLocation(location(52.5, 13.4))

        awaitUntil { shadowOf(service).isStoppedBySelf }
        assertTrue("Ohne Reise darf kein Standort gespeichert werden",
            runBlocking { db().tripDao().getLocationsForTripSync(tripId) }.isEmpty())
    }

    @Test
    fun enddatumInDerVergangenheit_beendetTracking() {
        grantLocation()
        val tripId = newTrip(endDate = System.currentTimeMillis() - 60_000, tracking = true)

        val service = Robolectric.buildService(TrackingService::class.java, startIntent(tripId)).create().get()
        service.onStartCommand(startIntent(tripId), 0, 1)
        service.checkAndSaveLocation(location(48.1, 11.5))

        awaitUntil { shadowOf(service).isStoppedBySelf }
        awaitUntil { runBlocking { db().tripDao().getTripById(tripId) }?.isTrackingActive == false }
        assertTrue(runBlocking { db().tripDao().getLocationsForTripSync(tripId) }.isEmpty())
    }

    @Test
    fun entfernteLocation_wirdGespeichert() {
        grantLocation()
        val tripId = newTrip()

        val service = Robolectric.buildService(TrackingService::class.java, startIntent(tripId)).create().get()
        service.onStartCommand(startIntent(tripId), 0, 1)
        service.checkAndSaveLocation(location(52.5200, 13.4050))

        awaitUntil { runBlocking { db().tripDao().getLocationsForTripSync(tripId) }.isNotEmpty() }
        val saved = runBlocking { db().tripDao().getLocationsForTripSync(tripId) }
        assertEquals(1, saved.size)
        assertEquals(52.52, saved.first().latitude, 0.0001)
    }

    @Test
    fun naheLocation_wirdNichtDoppeltGespeichert() {
        grantLocation()
        val tripId = newTrip()
        runBlocking {
            db().tripDao().insertLocation(
                TripLocation(tripId = tripId, latitude = 52.5200, longitude = 13.4050, timestamp = System.currentTimeMillis())
            )
        }

        val service = Robolectric.buildService(TrackingService::class.java, startIntent(tripId)).create().get()
        service.onStartCommand(startIntent(tripId), 0, 1)
        service.checkAndSaveLocation(location(52.5204, 13.4051)) // ~50 m entfernt

        Thread.sleep(600)
        idle()
        assertEquals("Punkt unter 500 m darf nicht gespeichert werden", 1,
            runBlocking { db().tripDao().getLocationsForTripSync(tripId) }.size)
    }
}
