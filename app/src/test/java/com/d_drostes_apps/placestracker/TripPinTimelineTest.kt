package com.d_drostes_apps.placestracker

import android.view.View
import android.widget.ImageButton
import com.d_drostes_apps.placestracker.data.TripLocation
import com.d_drostes_apps.placestracker.data.TripStop
import com.d_drostes_apps.placestracker.ui.newtrip.StopPinView
import com.d_drostes_apps.placestracker.ui.newtrip.TripItem
import com.d_drostes_apps.placestracker.ui.newtrip.TripPinTimelineView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import androidx.test.ext.junit.runners.AndroidJUnit4

/** Stecknadel-Zeitleiste: 2 Stopps pro Zeile, zentrierte Plus-Buttons, Scroll-Zuordnung. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TripPinTimelineTest {

    private fun stop(id: Int, date: Long, mode: String? = null) = TripStop(
        id = id, tripId = 1, title = "Stopp $id", date = date,
        location = "50.9$id,6.9$id", media = emptyList(), transportMode = mode
    )

    @Test
    fun dreiStopps_ergebenZweiZeilenMitZentriertenPlusButtons() {
        val ctx = android.view.ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_PlacesTracker)
        val view = TripPinTimelineView(ctx)
        var addedBetween = 0
        var transportClickedTo = -1
        var transportClickedMode: String? = null
        var stopClicks = 0
        view.listener = object : TripPinTimelineView.Listener {
            override fun onStopClick(stop: TripStop) { stopClicks++ }
            override fun onMiniStopClick(location: TripLocation) {}
            override fun onDeleteMiniStop(location: TripLocation) {}
            override fun onToggleExpand(sectionId: String) {}
            override fun onTransportClick(toStopId: Int, currentMode: String?) { transportClickedTo = toStopId; transportClickedMode = currentMode }
            override fun onAddStopBetween(before: TripStop, after: TripStop) { addedBetween++ }
            override fun onConfirmDraft(stop: TripStop) {}
            override fun onRemoveDraft(stop: TripStop) {}
            override fun onAddStopClick() {}
        }
        val stops = listOf(stop(1, 1000), stop(2, 2000, "car"), stop(3, 3000, "walk"))
        val items = listOf(
            TripItem.Stop(stops[0]),
            TripItem.Transport(1, 2, "car"),
            TripItem.Stop(stops[1]),
            TripItem.Transport(2, 3, "walk"),
            TripItem.Stop(stops[2])
        )
        view.submit(items)

        val w = 720
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        view.layout(0, 0, w, view.measuredHeight)

        assertEquals(3, view.stopCount())
        val pins = mutableListOf<StopPinView>()
        val plusButtons = mutableListOf<ImageButton>()
        fun collectPins(v: View) {
            if (v is StopPinView) pins += v
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) collectPins(v.getChildAt(i))
            }
        }
        collectPins(view)
        for (i in 0 until view.childCount) {
            (view.getChildAt(i) as? ImageButton)?.let { plusButtons += it }
        }

        assertEquals("Drei Stopp-Nadeln erwartet", 3, pins.size)
        assertEquals("Zwei Plus-Buttons zwischen den Stopps erwartet", 2, plusButtons.size)
        assertEquals("Plus-Buttons muessen zentriert sein", (w / 2).toDouble(), (plusButtons[0].left + plusButtons[0].width / 2).toDouble(), 2.0)
        assertEquals("Plus-Buttons muessen zentriert sein", (w / 2).toDouble(), (plusButtons[1].left + plusButtons[1].width / 2).toDouble(), 2.0)

        // Erste Zeile enthaelt zwei Pins nebeneinander, dritte Nadel in zweiter Zeile
        val rects = pins.map {
            val r = android.graphics.Rect()
            it.getDrawingRect(r)
            view.offsetDescendantRectToMyCoords(it, r)
            r
        }
        assertEquals("Erste beiden Stopps in derselben Zeile", rects[0].top, rects[1].top)
        assertTrue("Zwei Stopps muessen nebeneinander stehen", rects[0].centerX() < rects[1].centerX())
        assertTrue("Dritter Stopp muss in der naechsten Zeile stehen", rects[2].top > rects[0].top)

        assertNotNull(view.topForStop(2))
        val firstItem = view.itemAtY(view.topForStop(1)!! + 20)
        assertTrue(firstItem is TripItem.Stop)
        assertEquals(1, (firstItem as TripItem.Stop).stop.id)

        // Plus-Button zwischen Stopp 1 und 2 fuegt "dazwischen" ein
        plusButtons[0].performClick()
        assertEquals(1, addedBetween)

        // Tipp auf die Verbindungslinie (nicht auf Nadel/Plus) oeffnet die Verkehrsmittel-Auswahl
        val lineY = rects[0].top.toFloat() + 49f
        val now = android.os.SystemClock.uptimeMillis()
        val down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, 300f, lineY, 0)
        val up = android.view.MotionEvent.obtain(now, now + 10, android.view.MotionEvent.ACTION_UP, 300f, lineY, 0)
        view.dispatchTouchEvent(down)
        view.dispatchTouchEvent(up)
        down.recycle(); up.recycle()
        assertEquals("Linien-Tipp muss Verkehrsmittel-Dialog fuers Segment ausloesen", 2, transportClickedTo)
        assertEquals("car", transportClickedMode)
        assertEquals("Nadel selbst darf nicht getroffen werden", 0, stopClicks)
    }
}
