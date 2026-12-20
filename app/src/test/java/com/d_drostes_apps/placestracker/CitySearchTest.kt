package com.d_drostes_apps.placestracker

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.d_drostes_apps.placestracker.utils.CitySearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CitySearchTest {

    private fun ctx(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun findetMuenchenUeberUmlautUndAnzeigeName() {
        val results = CitySearch.search(ctx(), "München")
        assertTrue("Keine Treffer fuer München", results.isNotEmpty())
        val first = results.first()
        assertEquals("Munich", first.name)
        assertEquals(48.13743, first.lat, 0.05)
        assertEquals(11.57549, first.lon, 0.05)
        val label = CitySearch.label(first, "München", Locale.GERMAN)
        assertEquals("München", label.title)
        assertTrue(label.subtitle.contains("Bayern"))
        assertTrue(label.subtitle.contains("Deutschland"))
    }

    @Test
    fun findetMuenchenAuchOhneUmlaut() {
        val results = CitySearch.search(ctx(), "munchen")
        assertTrue(results.isNotEmpty())
        assertEquals("Munich", results.first().name)
        assertEquals("München", CitySearch.label(results.first(), "munchen", Locale.GERMAN).title)
    }

    @Test
    fun findetNewYorkAlsTopTreffer() {
        val results = CitySearch.search(ctx(), "New York")
        assertTrue(results.isNotEmpty())
        assertEquals("New York City", results.first().name)
    }

    @Test
    fun findetWienUeberDeutschenNamen() {
        val results = CitySearch.search(ctx(), "wien")
        assertTrue(results.isNotEmpty())
        assertEquals("Vienna", results.first().name)
        assertEquals("Wien", CitySearch.label(results.first(), "wien", Locale.GERMAN).title)
    }

    @Test
    fun findetBerlinUndKleineStaedte() {
        val berlin = CitySearch.search(ctx(), "Berlin")
        assertEquals("Berlin", berlin.first().name)
        // Kleiner Ort (in cities5000 enthalten) ist ebenfalls auffindbar.
        val klein = CitySearch.search(ctx(), "Haar")
        assertTrue(klein.any { it.name == "Haar" && it.country == "DE" })
    }

    @Test
    fun unbekannterNameLiefertLeereListe() {
        assertTrue(CitySearch.search(ctx(), "xzqwkv keine stadt").isEmpty())
        assertFalse(CitySearch.search(ctx(), "").isNotEmpty())
    }
}
