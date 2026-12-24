package com.d_drostes_apps.placestracker.ui.newtrip

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.d_drostes_apps.placestracker.R
import com.d_drostes_apps.placestracker.data.TripLocation
import com.d_drostes_apps.placestracker.data.TripStop
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Reise-Stopps als 2-spaltige Stecknadel-Zeitleiste:
 * - zwei Stopps pro Zeile, grosses Vorschaubild in der Nadel
 * - alle Stopps mit weissen, leicht geschwungenen Linien verbunden (Zickzack)
 * - zentriertes "+"-Icon zwischen den Stopps zum Einfuegen
 * - Tipp auf eine Verbindungslinie -> Verkehrsmittel-Auswahl
 */
class TripPinTimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ViewGroup(context, attrs, defStyleAttr) {

    interface Listener {
        fun onStopClick(stop: TripStop)
        fun onMiniStopClick(location: TripLocation)
        fun onDeleteMiniStop(location: TripLocation)
        fun onToggleExpand(sectionId: String)
        fun onTransportClick(toStopId: Int, currentMode: String?)
        fun onAddStopBetween(before: TripStop, after: TripStop)
        fun onConfirmDraft(stop: TripStop)
        fun onRemoveDraft(stop: TripStop)
        fun onAddStopClick()
    }

    var listener: Listener? = null
    var defaultTransportMode: String? = null
        set(value) {
            if (field == value) return
            field = value
            currentItems?.let { submit(it) }
        }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private data class Block(
        val view: View,
        val items: List<TripItem>,
        val isStopRow: Boolean
    ) {
        var top: Int = 0
        var bottom: Int = 0
    }

    private data class StopEntry(val stop: TripStop, val view: View)

    private class Connection(val from: TripStop, val to: TripStop) {
        var effectiveMode: String? = null
        var points: List<PointF> = emptyList()
        var midY: Float = 0f
        var midX: Float = 0f
    }

    private val blocks = mutableListOf<Block>()
    private val stopEntries = mutableListOf<StopEntry>()
    private val connections = mutableListOf<Connection>()
    private val plusButtons = mutableListOf<ImageButton>()
    private var currentItems: List<TripItem>? = null

    private val lineShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(7f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(150, 10, 12, 16)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3.2f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val path = Path()
    private var lastDownX = 0f
    private var lastDownY = 0f

    init {
        isClickable = true
        setWillNotDraw(false)
    }

    fun stopCount(): Int = stopEntries.size

    fun submit(items: List<TripItem>) {
        currentItems = items
        removeAllViews()
        blocks.clear()
        stopEntries.clear()
        connections.clear()
        plusButtons.clear()

        val inflater = LayoutInflater.from(context)
        val accent = try {
            MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, Color.parseColor("#FF7A45"))
        } catch (_: Exception) {
            Color.parseColor("#FF7A45")
        }

        var stopNumber = 0
        var pendingStop: TripStop? = null
        var pendingView: View? = null

        fun createPin(stop: TripStop): View {
            stopNumber += 1
            val v = inflater.inflate(R.layout.item_trip_stop_pin, this, false)
            bindPin(v, stop, stopNumber, accent)
            return v
        }

        fun addRow(leftStop: TripStop, leftView: View, rightStop: TripStop?, rightView: View?) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.TOP
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            }
            row.addView(leftView, LinearLayout.LayoutParams(0, dp(246f).toInt(), 1f))
            val rowItems = mutableListOf<TripItem>(TripItem.Stop(leftStop))
            if (rightStop != null && rightView != null) {
                row.addView(rightView, LinearLayout.LayoutParams(0, dp(246f).toInt(), 1f))
                rowItems.add(TripItem.Stop(rightStop))
            } else {
                // Einzelner Stopp bleibt in der linken Spalte (Rastertreu, Zickzack stimmt)
                row.addView(View(context), LinearLayout.LayoutParams(0, dp(246f).toInt(), 1f))
            }
            addView(row)
            blocks.add(Block(row, rowItems, true))
            stopEntries.add(StopEntry(leftStop, leftView))
            if (rightStop != null && rightView != null) {
                stopEntries.add(StopEntry(rightStop, rightView))
            }
        }

        // Transport-Items werden nicht mehr als eigene Zeilen gebraucht:
        // die Verbindungen zeichnet diese View selbst (Zickzack + Plus + Tap).
        items.filterNot { it is TripItem.Transport }.forEach { item ->
            when (item) {
                is TripItem.Stop -> {
                    if (pendingStop == null) {
                        pendingStop = item.stop
                        pendingView = createPin(item.stop)
                    } else {
                        val leftStop = pendingStop!!
                        val leftView = pendingView!!
                        val rightView = createPin(item.stop)
                        addRow(leftStop, leftView, item.stop, rightView)
                        pendingStop = null
                        pendingView = null
                    }
                }
                is TripItem.MiniStopExpand -> {
                    if (pendingStop != null) {
                        addRow(pendingStop!!, pendingView!!, null, null)
                        pendingStop = null
                        pendingView = null
                    }
                    val v = inflater.inflate(R.layout.item_mini_stop_expand, this, false)
                    v.findViewById<TextView>(R.id.tvExpandInfo).text = "${item.count} Stopps"
                    v.findViewById<ImageView>(R.id.ivExpandIcon).setImageResource(
                        if (item.isExpanded) R.drawable.ic_remove_circle else R.drawable.ic_add_circle
                    )
                    v.setOnClickListener { listener?.onToggleExpand(item.id) }
                    addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                    blocks.add(Block(v, listOf(item), false))
                }
                is TripItem.MiniStop -> {
                    if (pendingStop != null) {
                        addRow(pendingStop!!, pendingView!!, null, null)
                        pendingStop = null
                        pendingView = null
                    }
                    val v = inflater.inflate(R.layout.item_mini_stop, this, false)
                    val sdf = SimpleDateFormat("dd.MM.yyyy - HH:mm", Locale.getDefault())
                    v.findViewById<TextView>(R.id.tvMiniStopTitle).text = context.getString(R.string.mini_stop)
                    v.findViewById<TextView>(R.id.tvMiniStopDate).text = sdf.format(Date(item.location.timestamp))
                    v.setOnClickListener { listener?.onMiniStopClick(item.location) }
                    v.findViewById<ImageView>(R.id.ivDeleteMiniStop).setOnClickListener { listener?.onDeleteMiniStop(item.location) }
                    addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                    blocks.add(Block(v, listOf(item), false))
                }
                is TripItem.Transport -> { /* gehoert zur Verbindung, nicht in die Liste */ }
            }
        }
        if (pendingStop != null) {
            addRow(pendingStop!!, pendingView!!, null, null)
            pendingStop = null
            pendingView = null
        }

        // "+" am Ende der Reise (neuer Stopp am Ende)
        val addRowView = inflater.inflate(R.layout.item_trip_add_button, this, false)
        val btnAdd = addRowView.findViewById<ImageButton>(R.id.btnBigAddStop)
        btnAdd.backgroundTintList = ColorStateList.valueOf(accent)
        val onPrimary = try {
            MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary, Color.BLACK)
        } catch (_: Exception) { Color.BLACK }
        btnAdd.imageTintList = ColorStateList.valueOf(onPrimary)
        btnAdd.setOnClickListener { listener?.onAddStopClick() }
        addView(addRowView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        blocks.add(Block(addRowView, emptyList(), false))

        // Verbindungen zwischen allen aufeinanderfolgenden Stopps
        for (i in 0 until stopEntries.size - 1) {
            val from = stopEntries[i]
            val to = stopEntries[i + 1]
            val conn = Connection(from.stop, to.stop)
            val own = to.stop.transportMode
            conn.effectiveMode = if (!own.isNullOrBlank()) own else defaultTransportMode
            connections.add(conn)
        }

        // "+"-Buttons zwischen den Stopps (werden in onLayout zentriert gesetzt)
        connections.forEachIndexed { idx, _ ->
            val btn = ImageButton(context).apply {
                background = ContextCompat.getDrawable(context, R.drawable.bg_transport_circle)?.mutate()
                backgroundTintList = ColorStateList.valueOf(accent)
                imageTintList = ColorStateList.valueOf(onPrimary)
                setImageResource(R.drawable.ic_add)
                contentDescription = context.getString(R.string.stop_add)
                elevation = 5f * density
                setPadding(dp(5f).toInt(), dp(5f).toInt(), dp(5f).toInt(), dp(5f).toInt())
                setOnClickListener {
                    val from = stopEntries.getOrNull(idx)?.stop
                    val to = stopEntries.getOrNull(idx + 1)?.stop
                    if (from != null && to != null) listener?.onAddStopBetween(from, to)
                }
            }
            addView(btn)
            plusButtons.add(btn)
        }

        requestLayout()
        invalidate()
    }

    private fun bindPin(view: View, stop: TripStop, number: Int, accent: Int) {
        val pinView = view.findViewById<StopPinView>(R.id.ivStopPin)
        pinView.bind(stop.coverImage ?: stop.media.firstOrNull(), number, accent)

        view.findViewById<TextView>(R.id.tvStopTitle).text = stop.title
        val sdf = SimpleDateFormat("dd.MM.yyyy · HH:mm", Locale.getDefault())
        view.findViewById<TextView>(R.id.tvStopDate).text = sdf.format(Date(stop.date))

        val draftOverlay = view.findViewById<View>(R.id.draftOverlay)
        val draftActions = view.findViewById<View>(R.id.llDraftActions)
        val btnConfirm = view.findViewById<MaterialButton>(R.id.btnConfirmStopDraft)
        val btnRemove = view.findViewById<MaterialButton>(R.id.btnRemoveStopDraft)
        val draft = stop.isDraft
        draftOverlay.visibility = if (draft) View.VISIBLE else View.GONE
        draftActions.visibility = if (draft) View.VISIBLE else View.GONE
        btnConfirm.setOnClickListener { listener?.onConfirmDraft(stop) }
        btnRemove.setOnClickListener { listener?.onRemoveDraft(stop) }
        view.findViewById<View>(R.id.pinContent).setOnClickListener { listener?.onStopClick(stop) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        var totalH = 0
        var prevStopRow = false
        blocks.forEachIndexed { index, block ->
            block.view.measure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            )
            if (index > 0) {
                totalH += if (prevStopRow && block.isStopRow) dp(50f).toInt() else dp(10f).toInt()
            }
            totalH += block.view.measuredHeight
            prevStopRow = block.isStopRow
        }
        val btnSize = dp(28f).toInt()
        plusButtons.forEach {
            it.measure(
                MeasureSpec.makeMeasureSpec(btnSize, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(btnSize, MeasureSpec.EXACTLY)
            )
        }
        val measuredW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) w else MeasureSpec.getSize(widthMeasureSpec)
        val measuredH = resolveSize(totalH, heightMeasureSpec)
        setMeasuredDimension(measuredW, measuredH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        var y = 0
        var prevStopRow = false
        blocks.forEachIndexed { index, block ->
            if (index > 0) {
                y += if (prevStopRow && block.isStopRow) dp(50f).toInt() else dp(10f).toInt()
            }
            val h = block.view.measuredHeight
            block.top = y
            block.bottom = y + h
            block.view.layout(0, y, w, y + h)
            y += h
            prevStopRow = block.isStopRow
        }

        // Ankerpunkte: gleiche Zeile -> zwischen den Pin-Koepfen; Zeilenwechsel ->
        // von der Unterkante der einen zur Oberkante der naechsten Nadel.
        val rects = stopEntries.map { entry -> rectInThisView(entry.view) }
        connections.forEachIndexed { i, conn ->
            if (i + 1 < rects.size) {
                val r1 = rects[i]
                val r2 = rects[i + 1]
                val sameRow = abs(r1.centerY() - r2.centerY()) < dp(20f)
                val p0: PointF
                val p1: PointF
                if (sameRow) {
                    val yMid = r1.top + dp(56f)
                    p0 = PointF(r1.exactCenterX() + dp(56f), yMid)
                    p1 = PointF(r2.exactCenterX() - dp(56f), yMid)
                    conn.points = buildSameRowPoints(p0, p1)
                } else {
                    p0 = PointF(r1.exactCenterX(), r1.bottom.toFloat())
                    p1 = PointF(r2.exactCenterX(), r2.top.toFloat())
                    conn.points = buildCrossRowPoints(p0, p1)
                }
                conn.midY = conn.points[conn.points.size / 2].y
                conn.midX = conn.points[conn.points.size / 2].x
            }
        }

        // Plus-Buttons exakt auf dem Mittelpunkt der Verbindung (zentriert)
        val btnSize = dp(28f).toInt()
        plusButtons.forEachIndexed { i, btn ->
            val conn = connections.getOrNull(i)
            val midX = conn?.midX ?: (w / 2f)
            val midY = conn?.midY ?: (y / 2f)
            val left = (midX - btnSize / 2f).toInt().coerceIn(0, (w - btnSize).coerceAtLeast(0))
            val top = (midY - btnSize / 2f).toInt().coerceIn(0, (height - btnSize).coerceAtLeast(0))
            btn.layout(left, top, left + btnSize, top + btnSize)
        }
        invalidate()
    }

    private fun buildSameRowPoints(p0: PointF, p1: PointF): List<PointF> {
        val pts = ArrayList<PointF>(17)
        val steps = 16
        val cx = (p0.x + p1.x) / 2f
        val cy = p0.y + dp(1f)
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val mt = 1f - t
            val x = mt * mt * p0.x + 2 * mt * t * cx + t * t * p1.x
            val yy = mt * mt * p0.y + 2 * mt * t * cy + t * t * p1.y
            pts.add(PointF(x, yy))
        }
        return pts
    }

    private fun buildCrossRowPoints(p0: PointF, p1: PointF): List<PointF> {
        val pts = ArrayList<PointF>(29)
        val steps = 28
        val dy = p1.y - p0.y
        val c1 = PointF(p0.x, p0.y + dy * 0.55f)
        val c2 = PointF(p1.x, p1.y - dy * 0.55f)
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val mt = 1f - t
            val x = mt * mt * mt * p0.x + 3 * mt * mt * t * c1.x + 3 * mt * t * t * c2.x + t * t * t * p1.x
            val yy = mt * mt * mt * p0.y + 3 * mt * mt * t * c1.y + 3 * mt * t * t * c2.y + t * t * t * p1.y
            pts.add(PointF(x, yy))
        }
        return pts
    }

    override fun dispatchDraw(canvas: Canvas) {
        // Linien HINTER den Pins zeichnen
        connections.forEach { conn ->
            if (conn.points.size >= 2) {
                path.reset()
                path.moveTo(conn.points[0].x, conn.points[0].y)
                for (i in 1 until conn.points.size) {
                    path.lineTo(conn.points[i].x, conn.points[i].y)
                }
                canvas.drawPath(path, lineShadowPaint)
                canvas.drawPath(path, linePaint)
            }
        }
        super.dispatchDraw(canvas)
    }

    private var activeLineTouch = -1

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Plus-Buttons haben Vorrang (Kinder bekommen den Touch).
                val onPlus = plusButtons.any { b ->
                    ev.x >= b.left && ev.x <= b.right && ev.y >= b.top && ev.y <= b.bottom
                }
                if (!onPlus) {
                    val hit = findConnectionAt(ev.x, ev.y)
                    if (hit >= 0) {
                        activeLineTouch = hit
                        lastDownX = ev.x
                        lastDownY = ev.y
                        return true
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> if (activeLineTouch >= 0) return true
            MotionEvent.ACTION_UP -> if (activeLineTouch >= 0) {
                val idx = activeLineTouch
                activeLineTouch = -1
                val moved = hypot((ev.x - lastDownX).toDouble(), (ev.y - lastDownY).toDouble())
                if (moved < dp(28f)) {
                    val conn = connections.getOrNull(idx)
                    if (conn != null) {
                        performClick()
                        listener?.onTransportClick(conn.to.id, conn.effectiveMode)
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> activeLineTouch = -1
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    private fun findConnectionAt(x: Float, y: Float): Int {
        val threshold = dp(24f)
        var best = -1
        var bestDist = threshold
        connections.forEachIndexed { idx, conn ->
            val pts = conn.points
            for (i in 0 until pts.size - 1) {
                val d = distanceToSegment(x, y, pts[i], pts[i + 1])
                if (d < bestDist) {
                    bestDist = d
                    best = idx
                }
            }
        }
        return best
    }

    private fun distanceToSegment(px: Float, py: Float, a: PointF, b: PointF): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len2 = dx * dx + dy * dy
        if (len2 == 0f) return hypot((px - a.x).toDouble(), (py - a.y).toDouble()).toFloat()
        var t = ((px - a.x) * dx + (py - a.y) * dy) / len2
        t = t.coerceIn(0f, 1f)
        val cx = a.x + t * dx
        val cy = a.y + t * dy
        return hypot((px - cx).toDouble(), (py - cy).toDouble()).toFloat()
    }

    /** Liefert das Stop-/MiniStop-Item, das an dieser vertikalen Position liegt. */
    fun itemAtY(y: Int): TripItem? {
        for (block in blocks) {
            if (y >= block.top && y < block.bottom) {
                return block.items.firstOrNull { it is TripItem.Stop || it is TripItem.MiniStop }
            }
        }
        // zwischen zwei Bloecken: naechstes darunterliegendes Item
        return blocks.firstOrNull { it.top > y }?.items?.firstOrNull { it is TripItem.Stop || it is TripItem.MiniStop }
    }

    /** Obere Kante des Stopp-Pins relativ zu dieser View (fuers Scrollen). */
    fun topForStop(stopId: Int): Int? {
        val entry = stopEntries.firstOrNull { it.stop.id == stopId } ?: return null
        return rectInThisView(entry.view).top
    }

    private fun rectInThisView(v: View): Rect {
        val r = Rect()
        v.getDrawingRect(r)
        offsetDescendantRectToMyCoords(v, r)
        return r
    }
}
