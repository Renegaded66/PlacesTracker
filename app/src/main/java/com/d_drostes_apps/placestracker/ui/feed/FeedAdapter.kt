package com.d_drostes_apps.placestracker.ui.feed

import android.content.Context
import android.graphics.Color
import android.location.Geocoder
import android.location.Location
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.bumptech.glide.Glide
import com.d_drostes_apps.placestracker.PlacesApplication
import com.d_drostes_apps.placestracker.R
import com.d_drostes_apps.placestracker.data.FeedItem
import com.d_drostes_apps.placestracker.data.TripStop
import com.google.android.material.tabs.TabLayoutMediator
import kotlinx.coroutines.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import com.d_drostes_apps.placestracker.BuildConfig
import com.d_drostes_apps.placestracker.data.WeatherIconMapper
import kotlin.math.roundToInt
import java.util.concurrent.TimeUnit
import android.util.TypedValue
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.R as MaterialR

class FeedAdapter(
    private var items: List<FeedItem> = emptyList(),
    private val onItemClick: (FeedItem, Int?) -> Unit,
    private val onConfirmDraft: (FeedItem) -> Unit = {},
    private val onRemoveDraft: (FeedItem) -> Unit = {},
    private val showDrafts: Boolean = true
) : RecyclerView.Adapter<FeedAdapter.FeedViewHolder>() {

    enum class ViewMode { STANDARD, COMPACT }
    private var currentViewMode = ViewMode.STANDARD

    private val expandedTrips = mutableSetOf<Int>()
    private val adapterScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var currentThemeColor: Int? = null

    companion object {
        private const val VIEW_TYPE_STANDARD = 1
        private const val VIEW_TYPE_DIARY = 2
        private const val VIEW_TYPE_COMPACT = 3
    }

    fun setViewMode(mode: ViewMode) {
        currentViewMode = mode
        notifyDataSetChanged()
    }

    fun setThemeColor(color: Int) {
        currentThemeColor = color
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int {
        return when (currentViewMode) {
            ViewMode.COMPACT -> VIEW_TYPE_COMPACT
            ViewMode.STANDARD -> {
                val item = items[position]
                if (item is FeedItem.Experience && item.entry.entryType == "diary") {
                    VIEW_TYPE_DIARY
                } else {
                    VIEW_TYPE_STANDARD
                }
            }
        }
    }

    class FeedViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val cardView: com.google.android.material.card.MaterialCardView = view.findViewById(R.id.feedCard)
        val title: TextView = view.findViewById(R.id.feedTitle)
        val image: ImageView? = view.findViewById(R.id.feedImage)
        val viewPager: ViewPager2? = view.findViewById(R.id.feedViewPager)
        val dotsIndicator: LinearLayout? = view.findViewById(R.id.feedDotsIndicator)
        val tvFeedDateTime: TextView = view.findViewById(R.id.tvFeedDateTime)
        val ivTypeIcon: ImageView? = view.findViewById(R.id.ivTypeIcon)
        val tvLocationFlags: TextView = view.findViewById(R.id.tvLocationFlags)
        val ivWeatherIcon: ImageView? = view.findViewById(R.id.ivWeatherIcon)
        val tvWeatherTemp: TextView? = view.findViewById(R.id.tvWeatherTemp)
        val tvNumStops: TextView? = view.findViewById(R.id.tvNumStops)
        val feedDescription: TextView? = view.findViewById(R.id.feedDescription)

        // Optional views that might not exist in all layouts
        val draftBadge: View? = view.findViewById(R.id.draftBadge)
        val draftOverlay: View? = view.findViewById(R.id.draftOverlay)
        val draftActions: View? = view.findViewById(R.id.draftActions)
        val btnConfirmDraft: Button? = view.findViewById(R.id.btnConfirmDraft)
        val btnRemoveDraft: Button? = view.findViewById(R.id.btnRemoveDraft)

        val rvStopsPreview: RecyclerView? = view.findViewById(R.id.rvTripStopsPreview)
        val tvTrackingBadge: TextView? = view.findViewById(R.id.tvTrackingActiveBadge)

        val feedRating: android.widget.RatingBar? = view.findViewById(R.id.feedRating)
        val ivHasNotes: ImageView? = view.findViewById(R.id.ivHasNotes)
        val liveTripBanner: View? = view.findViewById(R.id.liveTripBanner)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FeedViewHolder {
        val layoutId = when (viewType) {
            VIEW_TYPE_DIARY -> R.layout.item_feed_diary_entry
            VIEW_TYPE_COMPACT -> R.layout.item_feed_compact
            else -> R.layout.item_feed_entry
        }
        val view = LayoutInflater.from(parent.context).inflate(layoutId, parent, false)
        return FeedViewHolder(view)
    }

    override fun getItemCount(): Int = items.size

    fun updateItems(newItems: List<FeedItem>) {
        val diff = object : androidx.recyclerview.widget.DiffUtil.Callback() {
            override fun getOldListSize() = items.size
            override fun getNewListSize() = newItems.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return items[oldItemPosition].id == newItems[newItemPosition].id
            }

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return items[oldItemPosition] == newItems[newItemPosition]
            }
        }

        val result = androidx.recyclerview.widget.DiffUtil.calculateDiff(diff)
        items = newItems
        result.dispatchUpdatesTo(this)
    }

    override fun onBindViewHolder(holder: FeedViewHolder, position: Int) {
        val item = items[position]
        val context = holder.itemView.context

        val typedValue = TypedValue()
        context.theme.resolveAttribute(MaterialR.attr.colorOnPrimary, typedValue, true)
        val activeColor = currentThemeColor ?: typedValue.data

        // Staggered Entrance: neue Items sliden gestaffelt ein (Feed wirkt lebendig wie in Social-Apps).
        // Nur beim ersten Binden — Recycled-Views (rebind ohne Layout) springen nicht erneut.
        if (!holder.itemView.isLaidOut || holder.itemView.translationY != 0f) {
            com.d_drostes_apps.placestracker.utils.MicroInteractions.slideUpIn(holder.itemView, position)
        }

        // Apply shapes only in Standard/Diary mode
        if (currentViewMode == ViewMode.STANDARD) {
            val radiusNormal = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 28f, context.resources.displayMetrics)
            val radiusCut = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 32f, context.resources.displayMetrics)

            if (item is FeedItem.TripItem) {
                // Trip-Karte: ein Cut-Corner als Alleinstellungsmerkmal (Polarstep-Differenzierung)
                holder.cardView.shapeAppearanceModel = ShapeAppearanceModel.builder()
                    .setTopLeftCorner(CornerFamily.ROUNDED, radiusNormal)
                    .setTopRightCorner(CornerFamily.CUT, radiusCut)
                    .setBottomRightCorner(CornerFamily.ROUNDED, radiusNormal)
                    .setBottomLeftCorner(CornerFamily.CUT, radiusCut)
                    .build()

                holder.cardView.strokeColor = activeColor
                holder.cardView.strokeWidth = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 2f, context.resources.displayMetrics).toInt()
            } else {
                holder.cardView.shapeAppearanceModel = ShapeAppearanceModel.builder()
                    .setAllCorners(CornerFamily.ROUNDED, radiusNormal)
                    .build()
                holder.cardView.strokeWidth = 0
            }
        }

        holder.title.text = item.title

        // Weather display
        val app = context.applicationContext as PlacesApplication
        val location = when(item) {
            is FeedItem.Experience -> item.entry.location
            is FeedItem.TripItem -> item.stops.firstOrNull()?.location
        }

        if (!location.isNullOrBlank()) {
            val coords = location.split(",")
            if (coords.size == 2) {
                val lat = coords[0].toDoubleOrNull()
                val lon = coords[1].toDoubleOrNull()

                if (lat != null && lon != null) {
                    adapterScope.launch {
                        val weather = app.weatherRepository.getWeather(
                            lat,
                            lon,
                            when(item) {
                                is FeedItem.Experience -> item.entry.date
                                is FeedItem.TripItem -> item.trip.date
                            },
                            BuildConfig.OPENWEATHER_KEY
                        )

                        withContext(Dispatchers.Main) {
                            holder.ivWeatherIcon?.setImageResource(
                                WeatherIconMapper.getIconResId(weather.iconCode)
                            )
                            holder.tvWeatherTemp?.text = "${weather.temperature.roundToInt()}°C"
                        }
                    }
                }
            }
        }

        // Modern flat style: keine Elevation-Linien mehr, Trip-Stroke bleibt als Akzent
        if (currentViewMode == ViewMode.STANDARD) {
            holder.cardView.cardElevation = 0f
            
            // Description handling
            holder.feedDescription?.visibility = View.VISIBLE
            val notes = when(item) {
                is FeedItem.Experience -> item.entry.notes
                is FeedItem.TripItem -> item.trip.notes
            }
            holder.feedDescription?.text = notes
            holder.feedDescription?.visibility = if (notes.isNullOrBlank()) View.GONE else View.VISIBLE

            // Stop count for trips
            if (item is FeedItem.TripItem) {
                holder.tvNumStops?.visibility = View.VISIBLE
                holder.tvNumStops?.text = context.getString(R.string.num_stops, item.stops.size)
            } else {
                holder.tvNumStops?.visibility = View.GONE
            }

            // Media Slider (ViewPager2)
            var allMedia = when(item) {
                is FeedItem.Experience -> item.entry.media
                is FeedItem.TripItem -> {
                    val media = item.stops.flatMap { it.media }.distinct().toMutableList()
                    item.coverImage?.let { cover ->
                        media.remove(cover)
                        media.add(0, cover)
                    }
                    media
                }
            }
            
            val isPlaceholder = allMedia.isEmpty()
            if (isPlaceholder) {
                allMedia = listOf("placeholder")
            }

            if (allMedia.isNotEmpty()) {
                val vp: ViewPager2? = holder.viewPager
                if (vp != null) {
                    val mediaAdapter = DetailMediaAdapter(allMedia, R.layout.item_feed_media) { _, _ ->
                        onItemClick(item, null)
                    }
                    vp.adapter = mediaAdapter

                    val dots = holder.dotsIndicator
                    if (dots != null) {
                        if (allMedia.size > 1 && !isPlaceholder) {
                            dots.visibility = View.VISIBLE
                            
                            fun updateDots(position: Int) {
                                dots.removeAllViews()
                                val count = allMedia.size
                                
                                val start = when {
                                    count <= 3 -> 0
                                    position == 0 -> 0
                                    position == count - 1 -> count - 3
                                    else -> position - 1
                                }
                                val end = (start + 2).coerceAtMost(count - 1)
                                
                                for (i in start..end) {
                                    val dot = View(context)
                                    val size = (context.resources.displayMetrics.density * 6).toInt()
                                    val params = LinearLayout.LayoutParams(size, size).apply {
                                        setMargins((context.resources.displayMetrics.density * 3).toInt(), 0, (context.resources.displayMetrics.density * 3).toInt(), 0)
                                    }
                                    dot.layoutParams = params
                                    dot.setBackgroundResource(R.drawable.feed_dot_indicator)
                                    
                                    if (i == position) {
                                        dot.alpha = 1.0f
                                        dot.scaleX = 1.2f
                                        dot.scaleY = 1.2f
                                    } else {
                                        dot.alpha = 0.5f
                                        dot.scaleX = 1.0f
                                        dot.scaleY = 1.0f
                                    }
                                    dots.addView(dot)
                                }
                            }

                            vp.registerOnPageChangeCallback(object: ViewPager2.OnPageChangeCallback() {
                                override fun onPageSelected(position: Int) {
                                    updateDots(position)
                                }
                            })

                            updateDots(vp.currentItem)
                        } else {
                            dots.visibility = View.GONE
                        }
                    }
                }
            }
        }

        // Draft handling — auch für Trips mit Draft-Stops und in der Kompaktansicht
        val isDraft = showDrafts && when (item) {
            is FeedItem.Experience -> item.entry.isDraft
            is FeedItem.TripItem -> item.stops.any { it.isDraft }
            else -> false
        }
        holder.draftBadge?.visibility = if (isDraft) View.VISIBLE else View.GONE
        holder.draftOverlay?.visibility = if (isDraft && currentViewMode == ViewMode.COMPACT) View.VISIBLE else View.GONE
        holder.draftActions?.visibility = if (isDraft && currentViewMode == ViewMode.STANDARD) View.VISIBLE else View.GONE
        holder.btnConfirmDraft?.setOnClickListener {
            // Belohnungs-Moment: Haptik + Button-Pop bevor der Editor öffnet
            com.d_drostes_apps.placestracker.utils.Feedback.confirm(it)
            com.d_drostes_apps.placestracker.utils.MicroInteractions.successPulse(it)
            onConfirmDraft(item)
        }
        holder.btnRemoveDraft?.setOnClickListener {
            com.d_drostes_apps.placestracker.utils.Feedback.reject(it)
            onRemoveDraft(item)
        }

        holder.ivTypeIcon?.setColorFilter(activeColor)

        if (item is FeedItem.Experience) {
            holder.ivTypeIcon?.setImageResource(R.drawable.ic_feed)
            holder.tvTrackingBadge?.visibility = View.GONE
            holder.feedRating?.rating = item.entry.rating?.toFloat() ?: 0f
            holder.ivHasNotes?.alpha = if (!item.entry.notes.isNullOrBlank()) 1.0f else 0.3f
        } else {
            holder.ivTypeIcon?.setImageResource(R.drawable.ic_marker)
            if (item is FeedItem.TripItem) {
                holder.tvTrackingBadge?.visibility = if (item.trip.isTrackingActive) View.VISIBLE else View.GONE
            }
        }
        holder.liveTripBanner?.visibility =
            if (item is FeedItem.TripItem && item.trip.isTrackingActive && currentViewMode == ViewMode.STANDARD) View.VISIBLE else View.GONE

        holder.tvLocationFlags.text = ""
        adapterScope.launch {
            val flags = getFlagsForItem(context, item)
            holder.tvLocationFlags.text = flags
        }

        val sdfDate = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
        val sdfDateTime = SimpleDateFormat("dd.MM.yyyy - HH:mm", Locale.getDefault())

        holder.tvFeedDateTime.visibility = View.VISIBLE
        holder.rvStopsPreview?.visibility = View.GONE

        if (item is FeedItem.Experience) {
            holder.tvFeedDateTime.text = if (currentViewMode == ViewMode.COMPACT) sdfDate.format(Date(item.date)) else sdfDateTime.format(Date(item.date))

            val media = item.entry.media
            val coverPath = item.coverImage
            val otherMedia = media.filter { it != coverPath }

            // media preview handled by ViewPager2 slider
        } else if (item is FeedItem.TripItem) {
            var tripInfo = ""
            if (item.stops.isNotEmpty()) {
                // Zeitraum: Start = frühester Stopp, Ende = letzter Stopp ODER gesetztes endDate
                val minDate = item.stops.minOf { it.date }
                val maxDate = maxOf(item.stops.maxOf { it.date }, item.trip.endDate ?: 0L)
                val dateStr = if (sdfDate.format(Date(minDate)) == sdfDate.format(Date(maxDate))) {
                    sdfDate.format(Date(minDate))
                } else {
                    "${sdfDate.format(Date(minDate))} - ${sdfDate.format(Date(maxDate))}"
                }

                val diffInMillis = maxDate - minDate
                val days = TimeUnit.MILLISECONDS.toDays(diffInMillis) + 1
                tripInfo = if (currentViewMode == ViewMode.COMPACT) dateStr else "$dateStr | $days Tage"

                if (currentViewMode == ViewMode.STANDARD) {
                    val allMedia = item.stops.flatMap { it.media }.distinct()
                    val coverPath = item.coverImage
                    val otherMedia = allMedia.filter { it != coverPath }

                    // media preview handled by ViewPager2 slider
                }
            } else {
                tripInfo = sdfDate.format(Date(item.date))
            }

            holder.tvFeedDateTime.text = tripInfo

            if (currentViewMode == ViewMode.STANDARD) {
                adapterScope.launch {
                    val app = (context.applicationContext as PlacesApplication)
                    val locations = app.database.tripDao().getLocationsForTripSync(item.id)
                    if (locations.size > 1) {
                        var totalDist = 0.0
                        for (i in 0 until locations.size - 1) {
                            val results = FloatArray(1)
                            Location.distanceBetween(
                                locations[i].latitude, locations[i].longitude,
                                locations[i+1].latitude, locations[i+1].longitude,
                                results
                            )
                            totalDist += results[0]
                        }
                        val km = totalDist / 1000.0
                        if (km > 0.1) {
                            holder.tvFeedDateTime.text = "$tripInfo | ${String.format("%.1f", km)} km"
                        }
                    }
                }

                val isExpanded = expandedTrips.contains(item.id)
                holder.rvStopsPreview?.visibility = if (isExpanded) View.VISIBLE else View.GONE

                if (isExpanded) {
                    holder.rvStopsPreview?.layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
                    holder.rvStopsPreview?.adapter = TripStopPreviewAdapter(item.stops) { stop ->
                        onItemClick(item, stop.id)
                    }
                }
            }
        }

        val coverPath = item.coverImage
        if (coverPath != null) {
            holder.image?.let {
                Glide.with(context)
                    .load(File(coverPath))
                    .override(if (currentViewMode == ViewMode.COMPACT) 200 else 800)
                    .thumbnail(0.25f)
                    .centerCrop()
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
                    .placeholder(R.drawable.placeholder)
                    .into(it)
            }
        } else {
            holder.image?.setImageResource(R.drawable.vorschaubild)
        }

        holder.itemView.setOnClickListener {
            onItemClick(item, null)
        }
    }

    private suspend fun getFlagsForItem(context: Context, item: FeedItem): String = withContext(Dispatchers.IO) {
        val countryCodes = mutableSetOf<String>()
        when (item) {
            is FeedItem.Experience -> {
                getCountryCode(context, item.entry.location)?.let { countryCodes.add(it) }
            }
            is FeedItem.TripItem -> {
                item.stops.forEach { stop ->
                    getCountryCode(context, stop.location)?.let { countryCodes.add(it) }
                }
            }
        }
        countryCodes.joinToString(" ") { getFlagEmoji(it) }
    }

    private fun getCountryCode(context: Context, location: String?): String? {
        if (location.isNullOrBlank()) return null
        return try {
            val coords = location.split(",")
            if (coords.size != 2) return null
            val lat = coords[0].toDouble()
            val lon = coords[1].toDouble()
            val geocoder = Geocoder(context, Locale.ENGLISH)
            @Suppress("DEPRECATION")
            val addresses = geocoder.getFromLocation(lat, lon, 1)
            addresses?.firstOrNull()?.countryCode
        } catch (e: Exception) {
            null
        }
    }

    private fun getFlagEmoji(countryCode: String): String {
        if (countryCode.length != 2) return ""
        val firstLetter = Character.codePointAt(countryCode, 0) - 0x41 + 0x1F1E6
        val secondLetter = Character.codePointAt(countryCode, 1) - 0x41 + 0x1F1E6
        return String(Character.toChars(firstLetter)) + String(Character.toChars(secondLetter))
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        adapterScope.cancel()
    }
}

class TripStopPreviewAdapter(
    private val stops: List<TripStop>,
    private val onStopClick: (TripStop) -> Unit
) : RecyclerView.Adapter<TripStopPreviewAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val ivPic: ImageView = view.findViewById(R.id.ivStopPreview)
        val tvDate: TextView = view.findViewById(R.id.tvStopPreviewDate)
        val draftOverlay: View = view.findViewById(R.id.draftOverlay)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_trip_stop_preview, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val stop = stops[position]
        val sdf = SimpleDateFormat("dd.yy HH:mm", Locale.getDefault())
        holder.tvDate.text = sdf.format(Date(stop.date))

        holder.draftOverlay.visibility = if (stop.isDraft) View.VISIBLE else View.GONE

        val coverPath = stop.coverImage ?: stop.media.firstOrNull()
        if (coverPath != null) {
            Glide.with(holder.itemView.context)
                .load(File(coverPath))
                .override(300, 300)
                .centerCrop()
                .into(holder.ivPic)
        } else {
            holder.ivPic.setImageResource(R.drawable.vorschaubild)
        }

        // Chips poppen gestaffelt auf, wenn die Stops-Leiste aufgeklappt wird
        if (!holder.itemView.isLaidOut || holder.itemView.scaleX < 1f) {
            com.d_drostes_apps.placestracker.utils.MicroInteractions.popIn(holder.itemView, position * 50L)
        }

        holder.itemView.setOnClickListener {
            com.d_drostes_apps.placestracker.utils.Feedback.tick(holder.itemView)
            onStopClick(stop)
        }
    }

    override fun getItemCount(): Int = stops.size
}