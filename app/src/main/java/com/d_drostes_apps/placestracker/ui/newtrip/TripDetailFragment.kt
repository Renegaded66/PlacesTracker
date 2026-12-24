package com.d_drostes_apps.placestracker.ui.newtrip

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.OnBackPressedCallback
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.d_drostes_apps.placestracker.PlacesApplication
import com.d_drostes_apps.placestracker.R
import com.d_drostes_apps.placestracker.data.FeedItem
import com.d_drostes_apps.placestracker.data.Trip
import com.d_drostes_apps.placestracker.data.TripLocation
import com.d_drostes_apps.placestracker.data.TripStop
import com.d_drostes_apps.placestracker.service.TrackingService
import com.d_drostes_apps.placestracker.ui.feed.FeedFragment
import com.d_drostes_apps.placestracker.utils.GlobeUtils
import com.d_drostes_apps.placestracker.utils.SharingManager
import com.d_drostes_apps.placestracker.utils.ThemeHelper
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.d_drostes_apps.placestracker.ui.feed.MediaDialogFragment
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.*

class TripDetailFragment : Fragment(R.layout.fragment_trip_detail) {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_trip_detail, container, false)
    }

    private var mapboxWebView: WebView? = null
    private lateinit var tvNoLocation: View
    private lateinit var llFlags: LinearLayout
    private lateinit var cvCountryName: MaterialCardView
    private lateinit var tvCountryNamePopup: TextView
    private lateinit var pinTimeline: TripPinTimelineView
    private lateinit var tvTripNotes: TextView
    private lateinit var cvTripNotes: MaterialCardView
    private lateinit var llDateRange: LinearLayout
    private lateinit var tvDateRange: TextView
    private lateinit var ivCalendarIcon: android.widget.ImageView
    private lateinit var llRouteHeader: View
    private lateinit var tvRouteCount: TextView
    private lateinit var cvGlobeHint: MaterialCardView
    private lateinit var ivGlobeHintIcon: android.widget.ImageView

    private lateinit var cvDayIndicator: MaterialCardView
    private lateinit var tvDayNumber: TextView
    private lateinit var nestedScroll: NestedScrollView
    private var bottomSheetBehavior: BottomSheetBehavior<View>? = null

    private var currentTrip: Trip? = null
    private var allStops: List<TripStop> = emptyList()
    private var allLocations: List<TripLocation> = emptyList()
    private var tripId: Int = -1
    private var isMapFullscreen = false
    private var lastFocusedStopId: Int? = null
    private var livePillAnimator: android.animation.ObjectAnimator? = null
    private var livePillAlphaAnimator: android.animation.ObjectAnimator? = null
    private var charVisible = true
    private var charGender = "male"
    private var charSize = "medium"

    private val expandedSections = MutableStateFlow<Set<String>>(emptySet())

    @RequiresApi(Build.VERSION_CODES.O)
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val locationGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        if (locationGranted) {
            startTrackingService()
            startUserLocationUpdates()
        } else {
            context?.let {
                Toast.makeText(it, getString(R.string.err_location_permission), Toast.LENGTH_SHORT).show()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @RequiresApi(Build.VERSION_CODES.O)
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        tripId = arguments?.getInt("tripId") ?: return
        val app = (requireActivity().application as PlacesApplication)
        val tripDao = app.database.tripDao()
        val userDao = app.userDao

        val toolbar = view.findViewById<MaterialToolbar>(R.id.toolbarTrip)
        val tvTitle = view.findViewById<TextView>(R.id.tvTripDetailTitle)
        val ivHero = view.findViewById<android.widget.ImageView>(R.id.ivTripHero)
        val tvTripStats = view.findViewById<TextView>(R.id.tvTripStats)
        tvTripNotes = view.findViewById(R.id.tvTripDetailNotes)
        cvTripNotes = view.findViewById(R.id.cvTripNotes)
        pinTimeline = view.findViewById(R.id.tripPinTimeline)
        llDateRange = view.findViewById(R.id.llTripDateRange)
        tvDateRange = view.findViewById(R.id.tvTripDateRange)
        ivCalendarIcon = view.findViewById(R.id.ivCalendarIcon)
        llRouteHeader = view.findViewById(R.id.llRouteHeader)
        tvRouteCount = view.findViewById(R.id.tvRouteCount)
        cvGlobeHint = view.findViewById(R.id.cvGlobeHint)
        ivGlobeHintIcon = view.findViewById(R.id.ivGlobeHintIcon)

        val chipGroupPeople = view.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chipGroupTripPeopleDetail)
        val ratingBar = view.findViewById<android.widget.RatingBar>(R.id.ratingTripDetail)
        val ratingLayout = view.findViewById<View>(R.id.layoutTripRating)
        val btnFullscreen = view.findViewById<ImageButton>(R.id.btnFullscreenMap)
        nestedScroll = view.findViewById(R.id.tripNestedScroll)

        cvDayIndicator = view.findViewById(R.id.cvDayIndicator)
        tvDayNumber = view.findViewById(R.id.tvDayNumber)
        val cvLiveTrackingPill = view.findViewById<MaterialCardView>(R.id.cvLiveTrackingPill)
        val liveTripPillDot = view.findViewById<View>(R.id.liveTripPillDot)

        mapboxWebView = view.findViewById(R.id.tripCesiumWebView)
        tvNoLocation = view.findViewById(R.id.tvNoLocation)
        llFlags = view.findViewById(R.id.llTripFlags)
        cvCountryName = view.findViewById(R.id.cvTripCountryName)
        tvCountryNamePopup = view.findViewById(R.id.tvTripCountryNamePopup)

        val isInline = parentFragment is FeedFragment
        val bottomSheet = view.findViewById<View>(R.id.bottomSheetTrip)

        if (isInline) {
            view.findViewById<View>(R.id.mapContainer)?.visibility = View.GONE

            toolbar.setNavigationIcon(R.drawable.ic_arrow_back)
            toolbar.setNavigationOnClickListener {
                // Inline immer direkt zum Dashboard (kein innerer BackStack-Pop).
                (parentFragment as? FeedFragment)?.closeDetail()
            }

            // Inline läuft TripDetail IM äußeren Detail-BottomSheet des Dashboards
            // (FeedFragment.detailSheetBehavior — ziehbar: runter = Globe, hoch = fullscreen).
            // Das innere bottomSheetTrip-Sheet darf NICHT selbst ein Behavior haben: Es würde
            // alle Drags abfangen, das äußere Sheet nie erreichen und den Globus verdecken.
            try {
                val behavior = BottomSheetBehavior.from(bottomSheet)
                behavior.isDraggable = false
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
            } catch (e: Exception) {}
            // Inneres Behavior neutralisieren: EXPANDED + Höhe fixiert, kein Nested-Slave
            (bottomSheet?.layoutParams as? androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams)
                ?.behavior = null
            bottomSheet?.elevation = 0f
            // Elevation-Schatten der CardView an der Oberkante aus: der Schatten
            // zeichnete einen schmalen dunklen Balken zwischen Globus und Trip-
            // Detail (cardElevation bleibt sonst trotz view.elevation=0 aktiv).
            (bottomSheet as? androidx.cardview.widget.CardView)?.cardElevation = 0f

            // 🌍 Globe-Hinweis einblenden (Design-Sprache der Erlebnis-Detailansicht):
            // lädt ein, das äußere Dashboard-Sheet nach unten zu ziehen und den Globus freizugeben.
            cvGlobeHint.visibility = View.VISIBLE
            cvGlobeHint.alpha = 0f
            cvGlobeHint.scaleX = 0.9f
            cvGlobeHint.scaleY = 0.9f
            val pulse = android.view.animation.AccelerateDecelerateInterpolator()
            cvGlobeHint.animate()
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(400L)
                .setStartDelay(700L)
                .setInterpolator(pulse)
                .withEndAction {
                    cvGlobeHint.animate()
                        .scaleX(1.05f).scaleY(1.05f)
                        .setDuration(600L).setStartDelay(900L)
                        .setInterpolator(pulse)
                        .withEndAction {
                            cvGlobeHint.animate()
                                .scaleX(1f).scaleY(1f)
                                .setDuration(600L)
                                .setInterpolator(pulse)
                                .start()
                        }
                        .start()
                }
                .start()
            cvGlobeHint.setOnClickListener {
                // Äußeres Sheet (detailFragmentContainer im Feed) nach unten ziehen:
                // der Globus kommt voll zum Vorschein.
                val sheet = view.parent as? View
                if (sheet != null) {
                    try {
                        val behavior = BottomSheetBehavior.from(sheet)
                        behavior.state = BottomSheetBehavior.STATE_COLLAPSED
                    } catch (_: Exception) {
                        // Fullscreen-Modus: kein Sheet vorhanden
                    }
                }
            }
        } else {
            mapboxWebView?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            if (mapboxWebView != null) setupCesiumWebView()

            toolbar.setNavigationIcon(R.drawable.ic_arrow_back)
            toolbar.setNavigationOnClickListener {
                com.d_drostes_apps.placestracker.utils.BackNavigation.toDashboard(findNavController())
            }
            com.d_drostes_apps.placestracker.utils.DetailChrome.applyTopInset(view)

            // System-Zurück konsistent zum Pfeil: Vollbild-Trip-Detail → direkt zum Dashboard.
            // Gate: nur solange dieses Fragment die aktuelle Nav-Destination ist — das
            // Stop-Detail-Dialog-Fragment (action_tripDetailFragment_to_tripStopDetailFragment)
            // und der Trip-Editor (action_tripDetailFragment_to_newTripFragment) darüber
            // poppen weiter normal (zurück zum Trip-Detail bzw. Editor-Stack).
            requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val nav = findNavController()
                    if (nav.currentDestination?.id == R.id.tripDetailFragment) {
                        com.d_drostes_apps.placestracker.utils.BackNavigation.toDashboard(nav)
                    } else {
                        // Darüberliegende Destination (Stop-Dialog/Trip-Editor) normal poppen
                        // lassen; danach wieder aktivieren, damit der nächste Back auf dem
                        // Detail erneut zum Dashboard führt.
                        isEnabled = false
                        requireActivity().onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            })

            if (bottomSheet != null) {
                try {
                    bottomSheetBehavior = BottomSheetBehavior.from(bottomSheet)
                    bottomSheetBehavior?.apply {
                        isFitToContents = false
                        halfExpandedRatio = 0.6f
                        // Frueher konnte das Sheet komplett weggewischt werden; dann
                        // blieb nur die Karte und es gab keinen Weg zurueck. Peek haelt
                        // Griff + Kopfzeile immer sichtbar, hideable=false verhindert
                        // das Verschwinden.
                        isHideable = false
                        skipCollapsed = false
                        peekHeight = (120 * resources.displayMetrics.density).toInt()
                        isDraggable = true
                        state = BottomSheetBehavior.STATE_HALF_EXPANDED
                    }
                    // Auf Edge-to-Edge-Geraeten endet die ausgezogene Sheet-Kante
                    // unterhalb der Statusleiste (statt dahinter).
                    view.post {
                        try {
                            val topInset = androidx.core.view.ViewCompat.getRootWindowInsets(view)
                                ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())?.top ?: 0
                            bottomSheetBehavior?.expandedOffset =
                                topInset + (4 * resources.displayMetrics.density).toInt()
                        } catch (_: Exception) {}
                    }
                } catch (e: IllegalArgumentException) {}
            }

            // KEIN eigener Touch-Listener mehr: Der deaktivierte waehrend jeder
            // Beruehrung isDraggable und liess sich nur ueber den Griff ziehen —
            // nach dem Erstellen wirkte das Sheet dadurch "festgefroren".
            // BottomSheetBehavior + NestedScrollView regeln Scrollen/Ziehen selbst.
        }

        view.findViewById<View>(R.id.llTripContent)?.apply {
            alpha = 0f
            translationY = 50f
            animate().alpha(1f).translationY(0f).setDuration(600).setStartDelay(150).start()
        }

        // Info-Icons themefarben tinten (XML-Attr imageTintList ist hier nicht linkbar)
        // — gleiche Behandlung wie in der Erlebnis-Detailansicht (EntryDetailFragment).
        try {
            val onSurfaceVariant = MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSurfaceVariant)
            ivCalendarIcon.setColorFilter(onSurfaceVariant)
            ivGlobeHintIcon.setColorFilter(onSurfaceVariant)
        } catch (_: Exception) {}

        mapboxWebView?.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> v.parent.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP -> v.parent.requestDisallowInterceptTouchEvent(false)
            }
            false
        }

        btnFullscreen?.setOnClickListener {
            toggleFullscreen()
        }

        view.findViewById<View>(R.id.tripDetailRootLayout)?.setOnClickListener {
            cvCountryName.visibility = View.GONE
        }

        toolbar.inflateMenu(R.menu.menu_entry_detail)

        pinTimeline.listener = object : TripPinTimelineView.Listener {
            override fun onStopClick(stop: TripStop) {
                if (isInline) {
                    (parentFragment as? FeedFragment)?.navigateToDetail(FeedItem.TripItem(currentTrip!!, allStops), stop.id)
                } else {
                    val bundle = Bundle().apply { putInt("stopId", stop.id) }
                    findNavController().navigate(R.id.action_tripDetailFragment_to_tripStopDetailFragment, bundle)
                }
            }

            override fun onMiniStopClick(location: TripLocation) {
                val bundle = Bundle().apply {
                    putInt("tripId", tripId)
                    putFloat("preLat", location.latitude.toFloat())
                    putFloat("preLon", location.longitude.toFloat())
                    putLong("preTime", location.timestamp)
                    putLong("preLocationId", location.id)
                    putBoolean("directAddStop", true)
                }
                val destination = if (isInline) R.id.action_feedFragment_to_newTripFragment else R.id.action_tripDetailFragment_to_newTripFragment
                findNavController().navigate(destination, bundle)
            }

            override fun onDeleteMiniStop(location: TripLocation) {
                androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.CustomAlertDialog)
                    .setTitle(getString(R.string.mini_stop_delete_title))
                    .setMessage(getString(R.string.mini_stop_delete_msg))
                    .setPositiveButton(R.string.delete) { _, _ ->
                        lifecycleScope.launch { tripDao.deleteLocation(location) }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }

            override fun onToggleExpand(sectionId: String) {
                val current = expandedSections.value
                expandedSections.value = if (current.contains(sectionId)) current - sectionId else current + sectionId
            }

            override fun onTransportClick(toStopId: Int, currentMode: String?) {
                showTransportPickerForStop(toStopId, currentMode)
            }

            override fun onAddStopBetween(before: TripStop, after: TripStop) {
                openAddStopBetween(before, after)
            }

            override fun onConfirmDraft(stop: TripStop) {
                val bundle = Bundle().apply {
                    putInt("tripId", tripId)
                    putBoolean("directAddStop", true)
                    putInt("stopId", stop.id)
                }
                val destination = if (isInline) R.id.action_feedFragment_to_newTripFragment else R.id.action_tripDetailFragment_to_newTripFragment
                findNavController().navigate(destination, bundle)
            }

            override fun onRemoveDraft(stop: TripStop) {
                androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.CustomAlertDialog)
                    .setTitle(getString(R.string.draft_remove_confirm_title))
                    .setMessage(getString(R.string.draft_remove_confirm_msg))
                    .setPositiveButton(getString(R.string.delete)) { _, _ ->
                        lifecycleScope.launch { tripDao.deleteStop(stop) }
                    }
                    .setNegativeButton(getString(R.string.cancel), null)
                    .show()
            }

            override fun onAddStopClick() {
                val currentContext = context ?: return
                val fusedLocationClient = com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(currentContext)
                if (androidx.core.content.ContextCompat.checkSelfPermission(currentContext, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    fusedLocationClient.getCurrentLocation(com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY, null)
                        .addOnSuccessListener { location: android.location.Location? ->
                            val bundle = Bundle().apply {
                                putInt("tripId", tripId)
                                putBoolean("directAddStop", true)
                                location?.let {
                                    putFloat("preLat", it.latitude.toFloat())
                                    putFloat("preLon", it.longitude.toFloat())
                                    putLong("preTime", System.currentTimeMillis())
                                }
                            }
                            val destination = if (isInline) R.id.action_feedFragment_to_newTripFragment else R.id.action_tripDetailFragment_to_newTripFragment
                            findNavController().navigate(destination, bundle)
                        }
                } else {
                    val bundle = Bundle().apply {
                        putInt("tripId", tripId)
                        putBoolean("directAddStop", true)
                        putLong("preTime", System.currentTimeMillis())
                    }
                    val destination = if (isInline) R.id.action_feedFragment_to_newTripFragment else R.id.action_tripDetailFragment_to_newTripFragment
                    findNavController().navigate(destination, bundle)
                }
            }
        }

        nestedScroll.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, _ ->
            updateDayIndicatorPosition()

            if (scrollY <= 5) {
                lastFocusedStopId = null
                val feedFragment = parentFragmentManager.fragments.find { it is FeedFragment } as? FeedFragment
                val globe = if (isInline) (parentFragment as? FeedFragment)?.getGlobe() else feedFragment?.getGlobe() ?: mapboxWebView

                val js = """
                    javascript:(function(){
                        try {
                            if (typeof viewer !== 'undefined') {
                                if (typeof polylineEntities !== 'undefined' && polylineEntities.length > 0) {
                                    window.zoomToRoute(polylineEntities);
                                } else if (typeof detailEntities !== 'undefined' && detailEntities.length > 0) {
                                    window.zoomToRoute(detailEntities);
                                }
                            }
                        } catch(e) {}
                    })();
                """.trimIndent()
                globe?.evaluateJavascript(js, null)
                return@OnScrollChangeListener
            }

            val yInTimeline = scrollY + 150 - pinTimeline.top
            val item = pinTimeline.itemAtY(yInTimeline)
            if (item != null) {
                val visibleDate = when (item) {
                    is TripItem.Stop -> item.stop.date
                    is TripItem.MiniStop -> item.location.timestamp
                    else -> null
                }
                if (visibleDate != null) updateCurrentDay(visibleDate)

                val feedFragment = parentFragmentManager.fragments.find { it is FeedFragment } as? FeedFragment
                val globe = if (isInline) (parentFragment as? FeedFragment)?.getGlobe() else feedFragment?.getGlobe() ?: mapboxWebView

                when (item) {
                    is TripItem.Stop -> {
                        if (lastFocusedStopId != item.stop.id) {
                            lastFocusedStopId = item.stop.id
                            item.stop.location?.split(",")?.let { coords ->
                                if (coords.size == 2) {
                                    val lat = coords[0].toDoubleOrNull()
                                    val lon = coords[1].toDoubleOrNull()
                                    if (lat != null && lon != null) {
                                        globe?.evaluateJavascript("javascript:if(window.zoomToPoint) window.zoomToPoint($lat, $lon);", null)
                                    }
                                }
                            }
                        }
                    }
                    is TripItem.MiniStop -> {
                        val miniId = -(item.location.id.toInt())
                        if (lastFocusedStopId != miniId) {
                            lastFocusedStopId = miniId
                            globe?.evaluateJavascript("javascript:if(window.zoomToPoint) window.zoomToPoint(${item.location.latitude}, ${item.location.longitude});", null)
                        }
                    }
                    else -> {}
                }
            }
        })

        viewLifecycleOwner.lifecycleScope.launch {
            userDao.getUserProfile().collectLatest { profile ->
                profile?.themeColor?.let { color ->
                    ThemeHelper.applyThemeColor(view, color)
                }
                profile?.let { p ->
                    charVisible = p.showGlobeCharacter
                    charGender = p.characterGender
                    charSize = p.characterSize
                    pushCharacterConfig()
                }
            }
        }

        lifecycleScope.launch {
            val trip = tripDao.getTripById(tripId)
            if (trip == null) {
                // Reise wurde zwischenzeitlich geloescht -> Detail schliessen
                // statt eine leere Huelle stehen zu lassen.
                closeMissingTrip()
                return@launch
            }
            trip.let { t ->
                currentTrip = t
                tvTitle.text = t.title
                pinTimeline.defaultTransportMode = t.defaultTransportMode
                if (allStops.isNotEmpty() || allLocations.isNotEmpty()) {
                    updateTripRoute(allStops, allLocations)
                }

                // Dezenter Live-Tracking-Hinweis in der Detailansicht
                if (t.isTrackingActive) {
                    cvLiveTrackingPill.visibility = View.VISIBLE
                    cvLiveTrackingPill.alpha = 0f
                    cvLiveTrackingPill.scaleX = 0.9f
                    cvLiveTrackingPill.scaleY = 0.9f
                    cvLiveTrackingPill.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(380).setStartDelay(250)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
                    if (livePillAnimator == null) {
                        livePillAnimator = android.animation.ObjectAnimator.ofFloat(liveTripPillDot, View.SCALE_X, 1f, 1.55f).apply {
                            duration = 750
                            repeatCount = android.animation.ObjectAnimator.INFINITE
                            repeatMode = android.animation.ObjectAnimator.REVERSE
                        }
                        livePillAnimator?.start()
                        livePillAlphaAnimator = android.animation.ObjectAnimator.ofFloat(liveTripPillDot, View.ALPHA, 1f, 0.35f).apply {
                            duration = 750
                            repeatCount = android.animation.ObjectAnimator.INFINITE
                            repeatMode = android.animation.ObjectAnimator.REVERSE
                        }
                        livePillAlphaAnimator?.start()
                    }
                } else {
                    cvLiveTrackingPill.visibility = View.GONE
                }

                // hero image
                if (t.coverImage != null) {
                    com.bumptech.glide.Glide.with(this@TripDetailFragment)
                        .load(java.io.File(t.coverImage))
                        .centerCrop()
                        .into(ivHero)
                }

                // compute trip stats + Zeitraum (Redesign: Editorial-Kopfzeile)
                lifecycleScope.launch {
                    val stopsForTrip = tripDao.getStopsForTrip(tripId).first()

                    tvRouteCount.text = getString(R.string.trip_route_count, stopsForTrip.size)

                    if (stopsForTrip.isNotEmpty()) {
                        val minDate = stopsForTrip.minOf { it.date }
                        val maxDate = maxOf(stopsForTrip.maxOf { it.date }, t.endDate ?: 0L)
                        val days = ((maxDate - minDate) / (1000 * 60 * 60 * 24)).toInt() + 1
                        val stopCount = stopsForTrip.size

                        // Zeitraum-Zeile (Kalender-Icon + Datumsbereich)
                        val dateFmt = java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.getDefault())
                        tvDateRange.text = dateFmt.format(java.util.Date(minDate)) + " – " + dateFmt.format(java.util.Date(maxDate))
                        llDateRange.visibility = View.VISIBLE

                        val countries = mutableSetOf<String>()
                        var distance = 0f

                        for (i in 0 until stopsForTrip.size) {
                            val loc = stopsForTrip[i].location
                            if (loc != null) {
                                val parts = loc.split(",")
                                if (parts.size == 2) {
                                    try {
                                        val geocoder = android.location.Geocoder(requireContext(), java.util.Locale.getDefault())
                                        val addr = geocoder.getFromLocation(parts[0].toDouble(), parts[1].toDouble(), 1)
                                        val code = addr?.firstOrNull()?.countryCode
                                        if (code != null) countries.add(code)
                                    } catch (_: Exception) {}
                                }
                            }

                            if (i < stopsForTrip.size - 1) {
                                val a = stopsForTrip[i].location
                                val b = stopsForTrip[i + 1].location
                                if (a != null && b != null) {
                                    val pa = a.split(",")
                                    val pb = b.split(",")
                                    if (pa.size == 2 && pb.size == 2) {
                                        val res = FloatArray(1)
                                        android.location.Location.distanceBetween(
                                            pa[0].toDouble(), pa[1].toDouble(),
                                            pb[0].toDouble(), pb[1].toDouble(),
                                            res
                                        )
                                        distance += res[0]
                                    }
                                }
                            }
                        }

                        val km = (distance / 1000).toInt()
                        tvTripStats.text = getString(R.string.trip_stats_format, days, stopCount, countries.size, km)
                    }
                }

                if (t.isTrackingActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startTrackingService()
                }

                if (!t.notes.isNullOrBlank()) {
                    tvTripNotes.text = t.notes
                    cvTripNotes.visibility = View.VISIBLE
                } else {
                    cvTripNotes.visibility = View.GONE
                }

                // rating
                if (t.rating > 0f) {
                    ratingBar.rating = t.rating
                    ratingLayout.visibility = View.VISIBLE
                } else {
                    ratingLayout.visibility = View.GONE
                }

                // people
                chipGroupPeople.removeAllViews()
                if (t.people.isNotEmpty()) {
                    chipGroupPeople.visibility = View.VISIBLE
                    t.people.forEach { person ->
                        val chip = com.google.android.material.chip.Chip(requireContext())
                        chip.text = person
                        chip.isClickable = false
                        chip.isCheckable = false
                        chipGroupPeople.addView(chip)
                    }
                } else {
                    chipGroupPeople.visibility = View.GONE
                }

                val isShared = t.friendId != null

                // Bearbeiten/Loeschen/Teilen sind AUCH im Dashboard-Inline-Detail
                // erreichbar — vorher waren sie dort ausgeblendet, wodurch es
                // ueberhaupt keinen Weg mehr gab, einen Trip zu bearbeiten/loeschen.
                val onSurface = MaterialColors.getColor(toolbar, com.google.android.material.R.attr.colorOnSurface)
                toolbar.overflowIcon?.mutate()?.setTint(onSurface)
                toolbar.menu.findItem(R.id.action_edit)?.apply {
                    isVisible = true
                    setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM)
                    icon?.setTint(onSurface)
                }
                toolbar.menu.findItem(R.id.action_share)?.apply {
                    isVisible = true
                    icon?.setTint(onSurface)
                }
                toolbar.menu.findItem(R.id.action_delete)?.apply {
                    isVisible = true
                    icon?.setTint(onSurface)
                }
                toolbar.menu.findItem(R.id.action_add_shared)?.apply {
                    isVisible = isShared && !isInline
                }
            }

        lifecycleScope.launch {
            combine(
                tripDao.getStopsForTrip(tripId),
                tripDao.getLocationsForTrip(tripId)
            ) { stops, locations ->
                stops to locations
            }.collect { (stops, locations) ->
                allStops = stops.sortedBy { it.date }
                allLocations = locations.filter { !it.isConvertedToStop }.sortedBy { it.timestamp }
                updateTripRoute(allStops, allLocations)
                loadCountryFlags(allStops)
            }
        }

        lifecycleScope.launch {
            combine(
                tripDao.getStopsForTrip(tripId),
                tripDao.getLocationsForTrip(tripId),
                expandedSections
            ) { stops, locations, expanded ->
                val sortedStops = stops.sortedBy { it.date }
                val sortedLocations = locations.filter { !it.isConvertedToStop }.sortedBy { it.timestamp }

                val items = mutableListOf<TripItem>()

                if (sortedStops.isEmpty()) {
                    items.addAll(sortedLocations.map { TripItem.MiniStop(it) })
                } else {
                    val beforeFirst = sortedLocations.filter { it.timestamp < sortedStops.first().date }
                    if (beforeFirst.isNotEmpty()) {
                        items.add(TripItem.MiniStopExpand(expanded.contains("start"), beforeFirst.size, "start"))
                        if (expanded.contains("start")) items.addAll(beforeFirst.map { TripItem.MiniStop(it) })
                    }

                    sortedStops.forEachIndexed { index, stop ->
                        items.add(TripItem.Stop(stop))

                        if (index < sortedStops.size - 1) {
                            val nextStop = sortedStops[index + 1]
                            items.add(TripItem.Transport(stop.id, nextStop.id, nextStop.transportMode))

                            val between = sortedLocations.filter { it.timestamp > stop.date && it.timestamp < nextStop.date }
                            if (between.isNotEmpty()) {
                                val sectionId = "after_${stop.id}"
                                items.add(TripItem.MiniStopExpand(expanded.contains(sectionId), between.size, sectionId))
                                if (expanded.contains(sectionId)) items.addAll(between.map { TripItem.MiniStop(it) })
                            }
                        } else {
                            val afterLast = sortedLocations.filter { it.timestamp > stop.date }
                            if (afterLast.isNotEmpty()) {
                                val sectionId = "after_last"
                                items.add(TripItem.MiniStopExpand(expanded.contains(sectionId), afterLast.size, sectionId))
                                if (expanded.contains(sectionId)) items.addAll(afterLast.map { TripItem.MiniStop(it) })
                            }
                        }
                    }
                }
                items
            }.collect { items ->
                pinTimeline.submit(items)
            }
        }
        }

        toolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.action_edit -> {
                    val bundle = Bundle().apply {
                        putInt("tripId", tripId)
                        putString("title", "Trip bearbeiten")
                    }
                    // ZUERST navigieren, DANN Inline-Detail schließen (sonst: Fragment detached -> NavController-Crash)
                    findNavController().navigate(R.id.newTripFragment, bundle)
                    if (parentFragment is FeedFragment) (parentFragment as FeedFragment).closeDetail()
                    true
                }
                R.id.action_delete -> {
                    showDeleteConfirmation(app)
                    true
                }
                R.id.action_share -> {
                    handleShare()
                    true
                }
                R.id.action_add_shared -> {
                    showAddSharedTripConfirmation()
                    true
                }
                else -> false
            }
        }

        checkPermissionsAndStartUserLocation()
    }

    private fun showAddSharedTripConfirmation() {
        val trip = currentTrip ?: return
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.add_to_my_feed)
            .setMessage(R.string.add_to_my_feed_confirm_trip)
            .setPositiveButton(R.string.save) { _, _ ->
                lifecycleScope.launch {
                    val app = (requireActivity().application as PlacesApplication)
                    val tripDao = app.database.tripDao()
                    val newTrip = trip.copy(id = 0, friendId = null)
                    val newTripId = tripDao.insertTrip(newTrip).toInt()
                    val stops = tripDao.getStopsForTripSync(tripId)
                    stops.forEach { stop ->
                        val newStop = stop.copy(id = 0, tripId = newTripId)
                        tripDao.insertStop(newStop)
                    }
                    val locations = tripDao.getLocationsForTripSync(tripId)
                    locations.forEach { location ->
                        val newLocation = location.copy(id = 0, tripId = newTripId)
                        tripDao.insertLocation(newLocation)
                    }
                    Toast.makeText(requireContext(), R.string.added_to_my_feed_success, Toast.LENGTH_SHORT).show()
                    com.d_drostes_apps.placestracker.utils.BackNavigation.toDashboard(findNavController())
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun updateDayIndicatorPosition() {
        val scrollMax = nestedScroll.getChildAt(0).height - nestedScroll.height
        if (scrollMax <= 0) return
        val percent = nestedScroll.scrollY.toFloat() / scrollMax
        val parentContainer = cvDayIndicator.parent as View
        val maxTravelDistance = parentContainer.height - cvDayIndicator.height
        var targetY = percent * maxTravelDistance
        if (targetY < 0f) targetY = 0f
        if (targetY > maxTravelDistance.toFloat()) targetY = maxTravelDistance.toFloat()
        cvDayIndicator.translationY = targetY
    }

    private fun updateCurrentDay(timestamp: Long) {
        val firstDate = getFirstItemDate()
        if (firstDate == 0L) return
        val calStart = Calendar.getInstance().apply {
            timeInMillis = firstDate
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val calCurrent = Calendar.getInstance().apply {
            timeInMillis = timestamp
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val diff = calCurrent.timeInMillis - calStart.timeInMillis
        val day = (diff / (1000 * 60 * 60 * 24)).toInt() + 1
        tvDayNumber.text = day.toString()
    }

    /** Oeffentliche Bruecke fuer die Globus-Verbindungslinien (auch inline). */
    fun showTransportPickerForStop(stopId: Int, currentMode: String? = null) {
        if (!isAdded) return
        val stop = allStops.firstOrNull { it.id == stopId }
        val effective = when {
            stop != null && !stop.transportMode.isNullOrBlank() -> stop.transportMode
            !currentMode.isNullOrBlank() -> currentMode
            else -> currentTrip?.defaultTransportMode
        }
        TransportPickerDialog(requireContext()).show(effective) { mode, applyAll ->
            lifecycleScope.launch {
                val tripDao = (requireActivity().application as PlacesApplication).database.tripDao()
                if (applyAll) {
                    tripDao.updateAllTransportModes(tripId, mode)
                    tripDao.updateDefaultTransportMode(tripId, if (mode == "none") null else mode)
                } else {
                    tripDao.updateTransportMode(stopId, mode)
                }
            }
        }
    }

    /** "+" zwischen zwei Stopps: neuen Stopp mit Zeitpunkt dazwischen anlegen. */
    private fun openAddStopBetween(before: TripStop, after: TripStop) {
        val mid = before.date + ((after.date - before.date) / 2L).coerceAtLeast(1L)
        val bundle = Bundle().apply {
            putInt("tripId", tripId)
            putBoolean("directAddStop", true)
            putLong("preTime", mid)
        }
        val destination = if (parentFragment is FeedFragment) R.id.action_feedFragment_to_newTripFragment else R.id.action_tripDetailFragment_to_newTripFragment
        try {
            findNavController().navigate(destination, bundle)
        } catch (_: Exception) {
            try { findNavController().navigate(R.id.newTripFragment, bundle) } catch (_: Exception) {}
        }
    }

    private fun handleShare() {
        val trip = currentTrip ?: return
        val activity = activity ?: return
        val app = (activity.application as PlacesApplication)
        lifecycleScope.launch {
            val profile = app.database.userDao().getUserProfile().first()
            val currentContext = context ?: return@launch
            if (profile != null) {
                val sharingManager = SharingManager(currentContext, app.database)
                val locations = app.database.tripDao().getLocationsForTripSync(tripId)
                sharingManager.shareTrip(trip, allStops, locations, profile)
            } else {
                Toast.makeText(currentContext, getString(R.string.err_profile_needed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Aktuelle Reise-ID (fuer die Inline-Globus-Bruecke im FeedFragment). */
    fun currentTripId(): Int = tripId

    /** Route nach erneutem Cesium-Laden (onPageFinished) still nachziehen. */
    fun refreshGlobeRoute() {
        if (isAdded) updateTripRoute(allStops, allLocations)
    }

    /**
     * Stopp-Pin auf dem Globus angetippt: Detail-Sheet auf die halbseitige
     * Ansicht heben (Globus oben, Reise unten) und die Stopp-Liste so scrollen,
     * dass der gewaehlte Stopp sichtbar ist.
     */
    fun handleGlobeStopClick(stopId: Int) {
        if (!isAdded) return
        if (parentFragment is FeedFragment) {
            (parentFragment as FeedFragment).expandDetailToHalf()
        } else {
            try {
                bottomSheetBehavior?.apply {
                    halfExpandedRatio = 0.5f
                    state = BottomSheetBehavior.STATE_HALF_EXPANDED
                }
            } catch (_: Exception) {}
        }
        // Erst nach dem Settle der Sheet-Animation scrollen, damit die Zielhoehe steht.
        view?.postDelayed({ scrollToStopId(stopId) }, 380L)
    }

    private fun scrollToStopId(stopId: Int, attempt: Int = 0) {
        val topInTimeline = pinTimeline.topForStop(stopId)
        if (topInTimeline == null) {
            if (attempt < 4) view?.postDelayed({ scrollToStopId(stopId, attempt + 1) }, 120L)
            return
        }
        val offset = (14 * resources.displayMetrics.density).toInt()
        val y = (pinTimeline.top + topInTimeline - offset).coerceAtLeast(0)
        nestedScroll.smoothScrollTo(0, y)
    }

    /**
     * Vom Globus aus "+ Stopp hinzufuegen" an einem Mini-Stopp: Stopp-Editor mit
     * vorausgefuelltem Standort und Zeitpunkt oeffnen. Gespeichert wird erst dort;
     * ein Abbruch laesst den Mini-Stopp unveraendert.
     */
    private fun navigateToAddStopForMiniStop(locationId: Long, lat: Double, lon: Double, timestamp: Long, tripId: Int) {
        if (!isAdded) return
        val targetTripId = if (tripId > 0) tripId else this.tripId
        if (targetTripId <= 0) return
        val bundle = Bundle().apply {
            putInt("tripId", targetTripId)
            putFloat("preLat", lat.toFloat())
            putFloat("preLon", lon.toFloat())
            putLong("preTime", timestamp)
            putLong("preLocationId", locationId)
            putBoolean("directAddStop", true)
        }
        val destination = if (parentFragment is FeedFragment) {
            R.id.action_feedFragment_to_newTripFragment
        } else {
            R.id.action_tripDetailFragment_to_newTripFragment
        }
        try {
            findNavController().navigate(destination, bundle)
        } catch (_: Exception) {
            try { findNavController().navigate(R.id.newTripFragment, bundle) } catch (_: Exception) {}
        }
    }

    private fun toggleFullscreen() {
        isMapFullscreen = !isMapFullscreen
        val container = view?.findViewById<View>(R.id.mapContainer) ?: return
        if (isMapFullscreen) {
            view?.findViewById<View>(R.id.toolbarTrip)?.visibility = View.GONE
            view?.findViewById<View>(R.id.bottomSheetTrip)?.visibility = View.GONE
            val params = container.layoutParams as ViewGroup.MarginLayoutParams
            params.bottomMargin = 0
            container.layoutParams = params
            view?.findViewById<ImageButton>(R.id.btnFullscreenMap)?.setImageResource(R.drawable.ic_fullscreen_exit)
        } else {
            view?.findViewById<View>(R.id.toolbarTrip)?.visibility = View.VISIBLE
            view?.findViewById<View>(R.id.bottomSheetTrip)?.visibility = View.VISIBLE
            val params = container.layoutParams as ViewGroup.MarginLayoutParams
            params.bottomMargin = (120 * resources.displayMetrics.density).toInt()
            container.layoutParams = params
            view?.findViewById<ImageButton>(R.id.btnFullscreenMap)?.setImageResource(R.drawable.ic_fullscreen)
        }
    }

    private fun checkPermissionsAndStartUserLocation() {
        val currentContext = context ?: return
        if (ContextCompat.checkSelfPermission(currentContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            startUserLocationUpdates()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startUserLocationUpdates() {
        val currentContext = context ?: return
        val fusedLocationClient = LocationServices.getFusedLocationProviderClient(currentContext)
        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { location: Location? ->
                if (!isAdded) return@addOnSuccessListener
                location?.let {
                    val feedFragment = parentFragmentManager.fragments.find { f -> f is FeedFragment } as? FeedFragment
                    val globe = if (parentFragment is FeedFragment) (parentFragment as FeedFragment).getGlobe() else feedFragment?.getGlobe() ?: mapboxWebView
                    globe?.evaluateJavascript("javascript:if(window.setUserLocation) window.setUserLocation(${it.latitude}, ${it.longitude});", null)
                }
            }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun startTrackingService() {
        val currentContext = context ?: return
        // Ohne Standortfreigabe darf der Foreground-Service nicht starten —
        // requestLocationUpdates wuerde eine SecurityException ausloesen.
        if (ContextCompat.checkSelfPermission(currentContext, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(currentContext, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            lifecycleScope.launch {
                val app = activity?.application as? PlacesApplication ?: return@launch
                app.database.tripDao().updateTrackingStatus(tripId, false)
            }
            return
        }
        lifecycleScope.launch {
            val activity = activity ?: return@launch
            val app = (activity.application as PlacesApplication)
            app.database.tripDao().updateTrackingStatus(tripId, true)
            val ctx = context ?: return@launch
            val intent = Intent(ctx, TrackingService::class.java).apply {
                action = TrackingService.ACTION_START_TRACKING
                putExtra(TrackingService.EXTRA_TRIP_ID, tripId)
            }
            ctx.startForegroundService(intent)
        }
    }

    /** Schliesst das Detail, wenn die Reise nicht (mehr) existiert. */
    private fun closeMissingTrip() {
        if (!isAdded) return
        val feed = parentFragment as? FeedFragment
        val close = {
            if (isAdded) {
                if (feed != null) feed.closeDetail() else findNavController().navigateUp()
            }
        }
        // Nicht waehrend der laufenden Fragment-Transaktion schliessen — sonst
        // wirft commitNow im Feed ("already executing transactions") und das
        // leere Detail bleibt stehen. Deshalb auf den naechsten Looper-Tick legen.
        val v = view
        if (v != null) v.post(close) else close()
    }

    private fun setupCesiumWebView() {
        mapboxWebView?.settings?.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = true
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }

        class JsInterface {
            @JavascriptInterface
            fun checkAndMarkSpun(): Boolean = GlobeUtils.checkAndMarkSpun()

            /** Stopp-Pin angetippt: Sheet halbseitig zeigen und Liste zum Stopp scrollen. */
            @JavascriptInterface
            fun onTripStopClicked(stopId: String, tripId: String) {
                view?.post { stopId.toIntOrNull()?.let { handleGlobeStopClick(it) } }
            }

            /** Tipp auf eine Verbindungslinie der Route: Verkehrsmittel waehlen. */
            @JavascriptInterface
            fun onTransportLineClicked(stopId: String, tripId: String) {
                view?.post { stopId.toIntOrNull()?.let { showTransportPickerForStop(it) } }
            }

            /** "+ Stopp hinzufuegen"-Button an einem Mini-Stopp. */
            @JavascriptInterface
            fun onAddStopForMiniStop(id: String, lat: Double, lon: Double, timestamp: String, tripId: String) {
                view?.post {
                    navigateToAddStopForMiniStop(
                        locationId = id.toLongOrNull() ?: -1L,
                        lat = lat,
                        lon = lon,
                        timestamp = timestamp.toLongOrNull() ?: System.currentTimeMillis(),
                        tripId = tripId.toIntOrNull() ?: this@TripDetailFragment.tripId
                    )
                }
            }
        }

        mapboxWebView?.addJavascriptInterface(JsInterface(), "Android")

        mapboxWebView?.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (!isAdded) return
                updateTripRoute(allStops, allLocations)
                startUserLocationUpdates()
                pushCharacterConfig()
            }
        }
        val currentContext = context ?: return
        val html = try {
            currentContext.assets.open("cesium_globe.html").bufferedReader().use { it.readText() }
        } catch (e: Exception) { "" }
        mapboxWebView?.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
    }

    private fun updateTripRoute(stops: List<TripStop>, locations: List<TripLocation>) {
        if (!isAdded) return
        val defaultMode = currentTrip?.defaultTransportMode ?: ""
        lifecycleScope.launch {
            val jsonArray = withContext(Dispatchers.Default) {
                val array = JSONArray()
                val allPoints = (stops.map { it.date to it } + locations.map { it.timestamp to it })
                    .sortedBy { it.first }

                allPoints.forEach { (_, item) ->
                    val point = JSONObject()
                    when (item) {
                        is TripStop -> {
                            item.location?.split(",")?.let { coords ->
                                if (coords.size == 2) {
                                    point.put("id", item.id)
                                    point.put("tripId", tripId)
                                    point.put("title", item.title)
                                    point.put("date", java.text.SimpleDateFormat("dd.MM.yy - HH:mm", Locale.getDefault()).format(Date(item.date)))
                                    point.put("lat", coords[0].toDouble())
                                    point.put("lon", coords[1].toDouble())
                                    val stopImg = item.coverImage ?: item.media.firstOrNull()
                                    point.put("image", GlobeUtils.getBase64Thumbnail(stopImg))
                                    point.put("isMini", false)
                                    point.put("transportMode", item.transportMode ?: "")
                                    point.put("defaultTransportMode", defaultMode)
                                    array.put(point)
                                }
                            }
                        }
                        is TripLocation -> {
                            point.put("id", item.id)
                            point.put("tripId", tripId)
                            point.put("timestamp", item.timestamp)
                            point.put("title", getString(R.string.mini_stop))
                            point.put("date", java.text.SimpleDateFormat("dd.MM.yy - HH:mm", Locale.getDefault()).format(Date(item.timestamp)))
                            point.put("lat", item.latitude)
                            point.put("lon", item.longitude)
                            point.put("isMini", true)
                            point.put("transportMode", "")
                            point.put("defaultTransportMode", defaultMode)
                            array.put(point)
                        }
                    }
                }
                array
            }

            val feedFragment = parentFragmentManager.fragments.find { it is FeedFragment } as? FeedFragment
            val globe = if (parentFragment is FeedFragment) (parentFragment as FeedFragment).getGlobe() else feedFragment?.getGlobe() ?: mapboxWebView

            if (jsonArray.length() == 0) {
                if (parentFragment !is FeedFragment) mapboxWebView?.visibility = View.GONE
                tvNoLocation.visibility = View.VISIBLE
            } else {
                if (parentFragment !is FeedFragment) mapboxWebView?.visibility = View.VISIBLE
                tvNoLocation.visibility = View.GONE
                val pathData = jsonArray.toString()
                globe?.evaluateJavascript("javascript:window.lastPathData = '$pathData'; if(window.setTripPath) window.setTripPath('$pathData');", null)
            }
        }
    }

    private fun loadCountryFlags(stops: List<TripStop>) {
        lifecycleScope.launch {
            val currentContext = context ?: return@launch
            val countryCodes = mutableSetOf<String>()
            val countryNames = mutableMapOf<String, String>()
            stops.forEach { stop ->
                stop.location?.let { loc ->
                    getCountryInfo(currentContext, loc)?.let { info ->
                        countryCodes.add(info.first)
                        countryNames[info.first] = info.second
                    }
                }
            }
            if (!isAdded) return@launch
            llFlags.removeAllViews()
            countryCodes.forEach { code ->
                val flagView = TextView(currentContext).apply {
                    text = getFlagEmoji(code)
                    textSize = 24f
                    setPadding(0, 0, 16, 0)
                    setOnClickListener {
                        tvCountryNamePopup.text = countryNames[code] ?: "Unbekannt"
                        cvCountryName.visibility = View.VISIBLE
                    }
                }
                llFlags.addView(flagView)
            }
        }
    }

    private suspend fun getCountryInfo(context: Context, location: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        try {
            val coords = location.split(",")
            val geocoder = Geocoder(context, Locale.getDefault())
            @Suppress("DEPRECATION")
            val addresses = geocoder.getFromLocation(coords[0].toDouble(), coords[1].toDouble(), 1)
            val addr: Address? = addresses?.firstOrNull()
            if (addr?.countryCode != null && addr.countryName != null) addr.countryCode!! to addr.countryName!! else null
        } catch (e: Exception) { null }
    }

    private fun getFlagEmoji(countryCode: String): String {
        if (countryCode.length != 2) return ""
        val firstLetter = Character.codePointAt(countryCode, 0) - 0x41 + 0x1F1E6
        val secondLetter = Character.codePointAt(countryCode, 1) - 0x41 + 0x1F1E6
        return String(Character.toChars(firstLetter)) + String(Character.toChars(secondLetter))
    }

    private fun getFirstItemDate(): Long {
        val firstStopDate = allStops.firstOrNull()?.date ?: Long.MAX_VALUE
        val firstLocDate = allLocations.firstOrNull()?.timestamp ?: Long.MAX_VALUE
        val minDate = minOf(firstStopDate, firstLocDate)
        return if (minDate != Long.MAX_VALUE) minDate else (currentTrip?.date ?: 0L)
    }

    private fun pushCharacterConfig() {
        if (parentFragment is FeedFragment) return // Feed-Globus wird zentral vom Dashboard konfiguriert
        val wv = mapboxWebView ?: return
        if (!isAdded) return
        wv.evaluateJavascript(
            "javascript:if(window.setCharacterConfig) window.setCharacterConfig($charVisible, '$charGender', '$charSize');",
            null
        )
    }

    override fun onDestroyView() {
        super.onDestroyView()
        livePillAnimator?.cancel()
        livePillAnimator = null
        livePillAlphaAnimator?.cancel()
        livePillAlphaAnimator = null
    }

    private fun showDeleteConfirmation(app: PlacesApplication) {
        val currentContext = context ?: return
        AlertDialog.Builder(currentContext)
            .setTitle(R.string.trip_delete_confirm_title)
            .setMessage(R.string.trip_delete_confirm_msg)
            .setPositiveButton(R.string.delete) { _, _ ->
                lifecycleScope.launch {
                    val tripDao = app.database.tripDao()
                    val trip = tripDao.getTripById(tripId)
                    trip?.let {
                        // ensure everything belonging to the trip is removed
                        tripDao.deleteStopsForTrip(tripId)
                        tripDao.deleteLocationsForTrip(tripId)
                        tripDao.deleteTrip(it)
                    }
                    if (isAdded) {
                        if (parentFragment is FeedFragment) {
                            (parentFragment as FeedFragment).closeDetail()
                        } else {
                            com.d_drostes_apps.placestracker.utils.BackNavigation.toDashboard(findNavController())
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}