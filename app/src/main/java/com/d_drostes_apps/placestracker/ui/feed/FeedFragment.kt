package com.d_drostes_apps.placestracker.ui.feed

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.location.Geocoder
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import androidx.activity.result.PickVisualMediaRequest
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.d_drostes_apps.placestracker.PlacesApplication
import com.d_drostes_apps.placestracker.R
import com.d_drostes_apps.placestracker.data.FeedItem
import com.d_drostes_apps.placestracker.data.Trip
import com.d_drostes_apps.placestracker.data.TripStop
import com.d_drostes_apps.placestracker.ui.newtrip.TripDetailFragment
import com.d_drostes_apps.placestracker.ui.newtrip.TransportPickerDialog
import com.d_drostes_apps.placestracker.ui.newtrip.TripStopDetailFragment
import com.d_drostes_apps.placestracker.utils.GlobeUtils
import com.d_drostes_apps.placestracker.utils.FabVisibilityRules
import com.d_drostes_apps.placestracker.utils.ThemeHelper
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.chip.Chip
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.button.MaterialButton
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*
import androidx.core.view.isVisible

class FeedFragment : Fragment(R.layout.fragment_feed) {

    companion object {
        /** Ergebnis-Key: eine Detailansicht soll im Dashboard geoeffnet werden. */
        const val RESULT_OPEN_DETAIL = "feed_open_detail"
        /** Ergebnis-Key: offene Inline-Detailansicht schliessen (z. B. nach Loeschen). */
        const val RESULT_CLOSE_DETAIL = "feed_close_detail"
        const val EXTRA_OPEN_TRIP = "openTripId"
        const val EXTRA_OPEN_ENTRY = "openEntryId"
        const val EXTRA_OPEN_STOP = "openStopId"

        fun resultForTrip(tripId: Int): Bundle = Bundle().apply { putInt(EXTRA_OPEN_TRIP, tripId) }
        fun resultForEntry(entryId: Int): Bundle = Bundle().apply { putInt(EXTRA_OPEN_ENTRY, entryId) }
        fun resultForStop(stopId: Int): Bundle = Bundle().apply { putInt(EXTRA_OPEN_STOP, stopId) }
    }

    override fun onResume() {
        super.onResume()
        if (::cesiumWebView.isInitialized) {
            cesiumWebView.post { updateGlobeData() }
        }
        startUserLocationUpdates()
    }

    private lateinit var recycler: RecyclerView
    private lateinit var cesiumWebView: WebView
    private var adapter: FeedAdapter? = null
    private var isFabMenuOpen = false
    private var lastItems: List<FeedItem> = emptyList()
    private var currentFilteredItems: List<FeedItem> = emptyList()

    private var filterType: String? = null
    private var filterDateStart: Long? = null
    private var filterDateEnd: Long? = null
    private var filterCountries: MutableSet<String> = mutableSetOf()
    private var searchQuery: String = ""
    private val geocoderCache = mutableMapOf<String, Pair<String?, String?>>()

    private var lastZoomedId: String? = null

    /** Cesium-Seite fertig geladen (onPageFinished)? Erst dann existiert window.zoomToPoint. */
    private var globePageReady = false

    /** Nutzer hat ein Trip-Detail geoeffnet: Intro-Rotation darf (auch nachtraeglich) nicht laufen. */
    @VisibleForTesting
    internal var globeRotationStopped = false

    /** Zoom, der vor dem Fertigladen des Globus angefordert wurde — wird nach onPageFinished nachgeholt. */
    private var pendingGlobeZoom: (() -> Unit)? = null

    private lateinit var feedListLayout: View
    private lateinit var detailContainer: View
    private var detailSheetBehavior: BottomSheetBehavior<View>? = null
    private lateinit var feedEmptyState: View

    // Comic-Maennchen auf dem Globus: Konfiguration + letzter GPS-Fix
    private var charVisible = true
    private var charGender = "male"
    private var charSize = "medium"
    private var lastUserLat: Double? = null
    private var lastUserLon: Double? = null

    private var selectedAutoTripUris = mutableListOf<Uri>()

    private val autoTripPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            selectedAutoTripUris.addAll(uris)
            showAutoTripConfirmation(selectedAutoTripUris.toList())
        }
    }

    fun getGlobe(): WebView = cesiumWebView

    /** WebView-Höhe an die aktuelle Sheet-Oberkante koppeln → der Globus wird
     *  dynamisch kleiner, wenn das untere Fragment größer gezogen wird.
     *  +2px Überlappung: OnSlide/OnStateChanged feuern asynchron zum Frame —
     *  ohne Überlappung entstünde zwischen WebView-Ende und Sheet-Kante immer
     *  wieder ein 1px-Spalt, durch den der schwarze Root-Hintergrund als
     *  „minimaler Balken" aufblitzt. Die 2px werden vom Sheet abgedeckt. */
    private fun syncGlobeToSheetTop(sheetTop: Int) {
        if (::cesiumWebView.isInitialized) {
            val lp = cesiumWebView.layoutParams
            val target = sheetTop + 2
            if (lp != null && lp.height != target && sheetTop > 0) {
                lp.height = target
                cesiumWebView.layoutParams = lp
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val app = (requireActivity().application as PlacesApplication)
        val repository = app.repository
        val tripRepository = app.tripRepository
        val userDao = app.userDao

        feedListLayout = view.findViewById(R.id.feedListLayout)
        detailContainer = view.findViewById(R.id.detailFragmentContainer)

        val ivGlobalAvatar = view.findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.ivGlobalUserAvatar)
        val tvGlobalUsername = view.findViewById<TextView>(R.id.tvGlobalUsername)
        val tvGlobalFlag = view.findViewById<TextView>(R.id.tvGlobalUserFlag)
        val btnFriends = view.findViewById<MaterialButton>(R.id.btnFriends)
        val btnTimelineGallery = view.findViewById<ImageButton>(R.id.btnTimelineGallery)
        feedEmptyState = view.findViewById(R.id.feedEmptyState)
        val btnEmptyAddExperience = view.findViewById<MaterialButton>(R.id.btnEmptyAddExperience)

        btnEmptyAddExperience.setOnClickListener {
            com.d_drostes_apps.placestracker.utils.Feedback.tick(btnEmptyAddExperience)
            findNavController().navigate(R.id.newEntryFragment)
        }

        btnFriends.setOnClickListener {
            findNavController().navigate(R.id.action_feedFragment_to_friendsFragment)
        }

        btnTimelineGallery.setOnClickListener {
            findNavController().navigate(R.id.timelineGalleryFragment)
        }

        // --- Cesium 3D Globe Setup ---
        cesiumWebView = view.findViewById(R.id.feedCesiumWebView)

        // Force hardware acceleration for WebGL (required by Cesium)
        cesiumWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        cesiumWebView.settings.loadsImagesAutomatically = true
        cesiumWebView.settings.blockNetworkImage = false
        cesiumWebView.settings.allowContentAccess = true
        cesiumWebView.settings.databaseEnabled = true
        cesiumWebView.settings.cacheMode = WebSettings.LOAD_DEFAULT

        // Enable WebView debugging so JS errors appear in logcat
        WebView.setWebContentsDebuggingEnabled(true)
        setupCesiumWebView()

        recycler = view.findViewById(R.id.feedRecycler)

        // Detail-Ansicht als ziehbares BottomSheet (über dem Feed-Sheet):
        // COLLAPSED (Peek 38%) = Globe oben voll sichtbar, Detail-Inhalt darunter
        // HALF/EXPANDED        = Detail-Inhalt fullscreen
        // Runterziehen         = stoppt an COLLAPSED (Peek) → Detail bleibt immer
        //                        sichtbar/hochziehbar; geschlossen wird nur per
        //                        Zurück-Pfeil (handleBack/closeDetail)
        detailContainer = view.findViewById(R.id.detailFragmentContainer)
        detailSheetBehavior = BottomSheetBehavior.from(detailContainer).apply {
            // hideable=false: Das Sheet kann nie komplett weggezogen werden. Damit bleibt
            // der Detail-Container immer erreichbar — kein "verlorenes Sheet" mehr, das
            // nur noch per Back-Button zurückgeholt werden kann.
            isHideable = false
            // Untergrenze = kleiner Rest-Streifen (~88dp): Der User kann das Detail
            // so weit runterziehen, dass der Globus (fast) Vollbild hat — aber ein
            // Stück Sheet (Handle + Titelzeile) bleibt sichtbar und hochziehbar.
            peekHeight = (88 * resources.displayMetrics.density).toInt()
            // Startposition beim Öffnen: Die untere Magnet-Position (HALF) soll die
            // Hero-Galerie (Bilder) VOLL sichtbar lassen, aber nichts weiter darunter.
            // Sheet-HÖHE bei HALF = ratio × Container-Höhe; sichtbarer Inhalt von
            // unten bis zur Oberkante = Chrome (Drag-Handle 24dp + Toolbar 56dp) +
            // Hero (400dp). ratio = (chrome+hero)/Bildschirmhöhe → z.B. 0.6 auf
            // 800dp: Oberkante bei 320dp, Hero endet exakt an der Sheet-Kante.
            // Im ersten Layout-Pass wird mit der echten Container-Höhe präzisiert.
            val density = resources.displayMetrics.density
            val heroFull = (400 * density).toInt() + (80 * density).toInt()
            val screenH = resources.displayMetrics.heightPixels
            halfExpandedRatio = (heroFull.toFloat() / screenH).coerceIn(0.5f, 0.9f)
            isFitToContents = false
            skipCollapsed = false
        }
        // Sichtbarkeit: nur wenn ein Detail offen ist
        detailContainer.visibility = View.GONE

        // 🌟 Der Globe füllt den ganzen Bildschirm hinter den Sheets. Der WebView folgt
        // dynamisch der unteren Sheet-Kante (Resize wie vor Wochen bewährt): Wird das
        // untere Fragment größer gezogen, schrumpft der Globus entsprechend — die
        // Weltkugel bleibt immer vollständig im sichtbaren Bereich. Beide Sheets
        // (Feed-Liste + Detail) teilen sich einen Callback.
        val feedSheetBehavior = BottomSheetBehavior.from(view.findViewById(R.id.feedListLayout))

        val globeSync = object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                syncGlobeToSheetTop(bottomSheet.top)
                // Nach dem Settle re-compositen (kein JS-Resize-Event — das kann
                // bei Cesium-Frustum-Berechnung auf manchen GPUs crashen; ein
                // View-invalidate reicht, damit der neue WebView-Ausschnitt
                // gezeichnet wird).
                if (::cesiumWebView.isInitialized) {
                    cesiumWebView.invalidate()
                }
                // FAB nur im Dashboard zeigen — nie bei offenem Detail.
                // Vorher stand hier "nur bei STATE_HIDDEN ausblenden": Dadurch hat
                // dieser Callback den Button bei JEDEM Sheet-State != HIDDEN wieder
                // eingeblendet — auch wenn er gerade von navigateToDetail() für ein
                // offenes Detail ausgeblendet wurde.
                updateFabVisibility()
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) {
                syncGlobeToSheetTop(bottomSheet.top)
            }
        }
        feedSheetBehavior.addBottomSheetCallback(globeSync)
        detailSheetBehavior?.addBottomSheetCallback(globeSync)

        // Hinweis: KEIN künstlicher "Drag-Limit"-Callback mehr. Frühere Versionen
        // verglichen bottomSheet.top (> Abstand der Oberkante vom Bildschirmrand)
        // mit peekHeight (Höhe des sichtbaren Streifens) — diese beiden Größen sind
        // NICHT vergleichbar, die Bedingung war fast immer wahr und zerrte das Sheet
        // beim Öffnen/Ziehen auf die Expanded-Position (Globus nur noch 1cm, Sheet
        // nicht mehr nach unten ziehbar). hideable=false + Material-Settling sorgen
        // allein dafür, dass das Sheet an seiner Peek-Kante stoppt und nie
        // komplett verschwindet.

        // Feed-Sheet auf HALF (Ratio 0.4) starten = Standard-Dashboard: Globe oben
        // sichtbar (~60%), Liste unten. Runterziehen → COLLAPSED (88dp-Peek)
        // = Globe fast Vollbild (Rest-Streifen bleibt hochziehbar), hoch → EXPANDED.
        feedSheetBehavior.state = BottomSheetBehavior.STATE_HALF_EXPANDED
        // Auf Edge-to-Edge-Geraeten enden voll ausgezogene Sheets unterhalb der
        // Statusleiste, statt die Kopfzeile dahinter zu schieben.
        view.post {
            try {
                val topInset = androidx.core.view.ViewCompat.getRootWindowInsets(view)
                    ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())?.top ?: 0
                val baseOffset = (16 * resources.displayMetrics.density).toInt()
                detailSheetBehavior?.expandedOffset = topInset + baseOffset
                feedSheetBehavior.expandedOffset = topInset + baseOffset
            } catch (_: Exception) {}
        }
        // Initialer Sync: WebView-Höhe an die aktuelle Sheet-Kante koppeln, damit
        // der Globus von Anfang an im sichtbaren Bereich liegt.
        view.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                val sheetTop = view.findViewById<View>(R.id.feedListLayout).top
                if (sheetTop > 0) {
                    view.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    syncGlobeToSheetTop(sheetTop)
                }
            }
        })

        // Rückkehr aus Globe-Fullscreen: Tippen auf den freigelegten Globus oder ein
        // kleiner "Feed anzeigen"-Griff holt die Liste zurück.
        // (Beide Sheets sind hideable=false — HIDDEN ist normalerweise unerreichbar.
        //  Dieser Handler bleibt als Notnetz, falls ein Zustand je verloren geht.)
        view.findViewById<View>(R.id.globeContainer)?.setOnClickListener {
            if (feedSheetBehavior.state == BottomSheetBehavior.STATE_HIDDEN) {
                feedSheetBehavior.state = BottomSheetBehavior.STATE_COLLAPSED
            } else if (detailContainer.isVisible && detailSheetBehavior?.state == BottomSheetBehavior.STATE_HIDDEN) {
                detailSheetBehavior?.state = BottomSheetBehavior.STATE_COLLAPSED
            }
        }

        // Rückkehr per Geste: Zieht der User im Globe-Fullscreen (Sheet HIDDEN) nach
        // oben, kommt das Sheet zurück — auch wenn der WebView den Tap gefressen hat.
        // (Mit hideable=false können die Sheets nicht mehr weggezogen werden; der
        //  Handler bleibt als Notnetz für unerwartete HIDDEN-Zustände.)
        val touchSlop = android.view.ViewConfiguration.get(requireContext()).scaledTouchSlop * 2
        var dragDownY = 0f
        var dragRestored = false
        view.findViewById<View>(R.id.globeContainer)?.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    dragDownY = event.rawY
                    dragRestored = false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!dragRestored && dragDownY - event.rawY > touchSlop) {
                        dragRestored = true
                        if (feedSheetBehavior.state == BottomSheetBehavior.STATE_HIDDEN) {
                            feedSheetBehavior.state = BottomSheetBehavior.STATE_COLLAPSED
                        } else if (detailContainer.isVisible && detailSheetBehavior?.state == BottomSheetBehavior.STATE_HIDDEN) {
                            detailSheetBehavior?.state = BottomSheetBehavior.STATE_COLLAPSED
                        }
                    }
                }
                android.view.MotionEvent.ACTION_CANCEL -> dragRestored = false
            }
            false // nicht konsumieren: WebView behält Globe-Pan/Rotate
        }
        
        // Handle Back Press to close details — Zurück = immer direkt zum Dashboard,
        // egal wie tief der Inline-Stack ist (Pfeil und System-Back identisch).
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (detailContainer.isVisible) {
                    closeDetail()
                } else {
                    isEnabled = false
                    requireActivity().onBackPressed()
                }
            }
        })

        // Globe-Verbindungen restaurieren, wenn eine Inline-Detailansicht geschlossen wird:
        // TripDetail ruft im Globe window.setTripPath() auf, das ALLE globalen Polylines
        // (die Trip-Verbindungen aller Trips) entfernt. Bei Rückkehr ins Dashboard würde
        // sonst nur die zuletzt angesehene Route als rote Linie übrig bleiben.
        childFragmentManager.addOnBackStackChangedListener {
            if (childFragmentManager.backStackEntryCount == 0 && detailContainer.isVisible) {
                updateGlobeData()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                userDao.getUserProfile().collectLatest { profile ->
                    profile?.themeColor?.let { color ->
                        ThemeHelper.applyThemeColor(view, color)
                        val colorStateList = android.content.res.ColorStateList.valueOf(color)
                        ivGlobalAvatar.strokeColor = colorStateList
                        btnFriends.setTextColor(color)
                        btnFriends.iconTint = colorStateList
                        btnTimelineGallery.imageTintList = colorStateList
                        adapter?.setThemeColor(color)
                    }
                    tvGlobalUsername.text = profile?.username ?: getString(R.string.default_username)
                    if (profile?.profilePicturePath != null) {
                        Glide.with(this@FeedFragment).load(File(profile.profilePicturePath)).centerCrop().into(ivGlobalAvatar)
                    } else {
                        ivGlobalAvatar.setImageResource(R.drawable.placeholder)
                    }
                    profile?.countryCode?.let { tvGlobalFlag.text = getFlagEmoji(it) }

                    profile?.let { p ->
                        charVisible = p.showGlobeCharacter
                        charGender = p.characterGender
                        charSize = p.characterSize
                        pushCharacterConfig()
                    }

                    btnTimelineGallery.visibility = if (profile?.isTimelineGalleryEnabled == true) View.VISIBLE else View.GONE
                }
            }
        }

        val layoutManager = LinearLayoutManager(requireContext())
        recycler.layoutManager = layoutManager

        // --- Live-Tracking Banner im Sheet-Header (Punkt 15: Live muss offensichtlich sein) ---
        val liveBanner = view.findViewById<View>(R.id.liveTrackingBanner)
        val liveDot = view.findViewById<View>(R.id.liveDot)
        val tvLiveTripTitle = view.findViewById<TextView>(R.id.tvLiveTripTitle)
        var currentLiveTripId: Int = -1

        // Puls-Animation für den Live-Dot (Endlos, sanft)
        val liveDotAnimator = ObjectAnimator.ofFloat(liveDot, View.SCALE_X, 1f, 1.5f).apply {
            duration = 700
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            setAutoCancel(true)
        }
        val liveDotAlpha = ObjectAnimator.ofFloat(liveDot, View.ALPHA, 1f, 0.4f).apply {
            duration = 700
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            setAutoCancel(true)
        }

        liveBanner.setOnClickListener {
            // Live-Trip direkt öffnen (inline, ohne Stack-Verbiegung)
            if (currentLiveTripId != -1) {
                val liveItem = lastItems.find { it is FeedItem.TripItem && it.id == currentLiveTripId }
                if (liveItem != null) navigateToDetail(liveItem)
            }
        }

        adapter = FeedAdapter(emptyList(),
            onItemClick = { item, stopId -> navigateToDetail(item, stopId) },
            onConfirmDraft = { item -> confirmDraft(item) },
            onRemoveDraft = { item -> removeDraft(item) }
        )
        recycler.adapter = adapter

        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (detailContainer.visibility == View.VISIBLE) return

                if (!recyclerView.canScrollVertically(-1)) {
                    if (lastZoomedId != "top") {
                        lastZoomedId = "top"
                        cesiumWebView.evaluateJavascript("javascript:if(window.resetGlobeView) window.resetGlobeView();", null)
                    }
                    return
                }

                val pos = layoutManager.findFirstVisibleItemPosition()
                if (pos != RecyclerView.NO_POSITION && pos < lastItems.size) {
                    val item = lastItems[pos]
                    val loc = when(item) {
                        is FeedItem.Experience -> item.entry.location
                        is FeedItem.TripItem -> item.stops.firstOrNull()?.location
                    }
                    val id = when(item) {
                        is FeedItem.Experience -> "exp_${item.id}"
                        is FeedItem.TripItem -> "trip_${item.id}"
                    }

                    if (id != lastZoomedId) {
                        lastZoomedId = id
                        // Kein Sheet-Offset mehr — Globe ist fixierter Header
                        val offset = 0.0

                        if (item is FeedItem.TripItem && item.stops.isNotEmpty()) {
                            val lats = item.stops.mapNotNull { it.location?.split(",")?.getOrNull(0)?.toDoubleOrNull() }
                            val lons = item.stops.mapNotNull { it.location?.split(",")?.getOrNull(1)?.toDoubleOrNull() }

                            if (lats.isNotEmpty() && lons.isNotEmpty()) {
                                val minLat = lats.minOrNull() ?: 0.0
                                val maxLat = lats.maxOrNull() ?: 0.0
                                val minLon = lons.minOrNull() ?: 0.0
                                val maxLon = lons.maxOrNull() ?: 0.0

                                if (minLat == maxLat && minLon == maxLon) {
                                    cesiumWebView.evaluateJavascript("javascript:if(window.zoomToPoint) window.zoomToPoint($minLat, $minLon, $offset);", null)
                                } else {
                                    cesiumWebView.evaluateJavascript("javascript:if(window.zoomToBounds) window.zoomToBounds($minLat, $minLon, $maxLat, $maxLon, $offset);", null)
                                }
                            }
                        } else if (item is FeedItem.Experience && loc != null) {
                            val coords = loc.split(",")
                            if (coords.size == 2) {
                                val lat = coords[0].toDoubleOrNull() ?: 0.0
                                val lon = coords[1].toDoubleOrNull() ?: 0.0
                                cesiumWebView.evaluateJavascript("javascript:if(window.zoomToPoint) window.zoomToPoint($lat, $lon, $offset);", null)
                            }
                        }
                    }
                }
            }
        })

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    repository.allEntries,
                    tripRepository.allTrips,
                    tripRepository.allTripStops
                ) { entries, trips, allStops ->
                    val items = mutableListOf<FeedItem>()
                    entries.forEach { items.add(FeedItem.Experience(it)) }
                    trips.forEach { trip ->
                        val stops = allStops.filter { it.tripId == trip.id }
                        items.add(FeedItem.TripItem(trip, stops))
                    }

                    items.sortWith(compareByDescending<FeedItem> { it.isLive }.thenByDescending { it.sortDate })
                    items
                }.collect { combinedItems ->
                    lastItems = combinedItems
                    if (currentFilteredItems.isEmpty()) currentFilteredItems = combinedItems

                    // Live-Banner: sichtbar wenn ein Trip live aufzeichnet
                    val liveItem = combinedItems.find { it.isLive }
                    if (liveItem is FeedItem.TripItem) {
                        currentLiveTripId = liveItem.id
                        tvLiveTripTitle.text = liveItem.title
                        if (liveBanner.visibility != View.VISIBLE) {
                            liveBanner.visibility = View.VISIBLE
                            liveBanner.alpha = 0f
                            liveBanner.animate().alpha(1f).setDuration(350).start()
                            if (!liveDotAnimator.isStarted) {
                                liveDotAnimator.start()
                                liveDotAlpha.start()
                            }
                        }
                    } else {
                        currentLiveTripId = -1
                        if (liveBanner.visibility == View.VISIBLE) {
                            liveBanner.animate().alpha(0f).setDuration(350).withEndAction {
                                liveBanner.visibility = View.GONE
                            }.start()
                            liveDotAnimator.cancel()
                            liveDotAlpha.cancel()
                        }
                    }

                    applyFilters()
                }
            }
        }

        setupExpandableFab(view)
        setupFilters(view)
        setupViewMode(view)
        maybeShowOnboardingHint(view)
        setupNavigationResults()
        startUserLocationUpdates()

        // Process-Death-/Config-Restore bereinigen: Android stellt die View-Sichtbarkeit
        // aus dem SavedState wieder her (detailContainer war sichtbar) und legt alte
        // Detail-Fragmente in den Container — ohne diesen Reset säße nach dem Neustart
        // ein "Zombie-Detail" (Fragment-Fetzen unter schwarzem Balken) im Dashboard.
        if (savedInstanceState != null) {
            detailContainer.post {
                if (detailContainer.isVisible) {
                    closeDetail()
                    // Nach dem Reset wieder im Standard-Dashboard-Zustand starten.
                    try {
                        BottomSheetBehavior.from(feedListLayout).state = BottomSheetBehavior.STATE_HALF_EXPANDED
                    } catch (_: Exception) {}
                }
            }
        }
    }

    /**
     * Einsteiger-Tipp: zeigt beim ersten App-Start (bis zum ersten Detail-Öffnen) einen
     * dezenten Hinweis über dem Feed an, dass das Panel ziehbar ist — Onboarding ohne Zwang.
     */
    private fun maybeShowOnboardingHint(view: View) {
        val prefs = requireContext().getSharedPreferences("ux_onboarding", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean("sheet_hint_dismissed", false)) return
        if (lastItems.isNotEmpty()) return // nur für echte Neulinge

        viewLifecycleOwner.lifecycleScope.launch {
            // Kurz warten bis erste Flow-Daten da sind; falls dann immer noch leer → Tipp zeigen
            kotlinx.coroutines.delay(1200)
            if (!isAdded || lastItems.isNotEmpty()) return@launch

            val hint = com.google.android.material.chip.Chip(requireContext()).apply {
                text = getString(R.string.onboarding_hint_title)
                isCloseIconVisible = true
                chipStrokeWidth = 0f
                setOnCloseIconClickListener {
                    prefs.edit().putBoolean("sheet_hint_dismissed", true).apply()
                    (view.findViewById<View>(R.id.feedRecycler) ?: view).announceForAccessibility("")
                }
                setOnClickListener {
                    prefs.edit().putBoolean("sheet_hint_dismissed", true).apply()
                    // Tipp weg, FAB-Menü andeuten: das ist die eigentliche Call-to-Action
                    if (!isFabMenuOpen) view.findViewById<FloatingActionButton>(R.id.fabAdd)?.performClick()
                }
            }
            hint.layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
            (view as? android.view.ViewGroup)?.let { root ->
                (root.findViewById<android.view.ViewGroup>(R.id.feedListLayout) as? android.view.ViewGroup)
                    ?.let { listLayout ->
                        val holder = android.widget.FrameLayout(requireContext())
                        holder.addView(hint, android.widget.FrameLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL or android.view.Gravity.BOTTOM })
                        listLayout.post {
                            try {
                                listLayout.addView(holder, 0, android.view.ViewGroup.LayoutParams(
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                                ))
                                com.d_drostes_apps.placestracker.utils.MicroInteractions.popIn(holder)
                            } catch (_: Exception) {}
                        }
                    }
            }
        }
    }

    private fun setupViewMode(view: View) {
        val btnViewMode = view.findViewById<ImageButton>(R.id.btnViewMode)
        btnViewMode.setOnClickListener {
            val popup = PopupMenu(requireContext(), btnViewMode)
            popup.menuInflater.inflate(R.menu.menu_feed_view_mode, popup.menu)
            
            popup.setOnMenuItemClickListener { menuItem ->
                when (menuItem.itemId) {
                    R.id.mode_standard -> {
                        adapter?.setViewMode(FeedAdapter.ViewMode.STANDARD)
                        true
                    }
                    R.id.mode_compact -> {
                        adapter?.setViewMode(FeedAdapter.ViewMode.COMPACT)
                        true
                    }
                    else -> false
                }
            }
            popup.show()
        }
    }

    private fun showAutoTripConfirmation(uris: List<Uri>) {
        val dialog = AlertDialog.Builder(requireContext(), R.style.CustomAlertDialog)
            .setTitle(R.string.auto_trip_default_title)
            .setMessage(getString(R.string.auto_trip_confirm_msg, uris.size))
            .setPositiveButton(R.string.yes_create) { _, _ ->
                createAutoTrip(uris)
                selectedAutoTripUris.clear()
            }
            .setNeutralButton(R.string.add_more_images) { _, _ ->
                autoTripPicker.launch(arrayOf("image/*"))
            }
            .setNegativeButton(R.string.cancel) { _, _ ->
                selectedAutoTripUris.clear()
            }
            .setOnCancelListener {
                selectedAutoTripUris.clear()
            }
            .create()
        
        dialog.show()
        // Kein transparenter Hintergrund mehr — der Dialog braucht eine sichtbare Fläche
        dialog.window?.setDimAmount(0.6f)
    }

    private fun createAutoTrip(uris: List<Uri>) {
        val progressDialog = AlertDialog.Builder(requireContext()).setMessage(R.string.processing_images).setCancelable(false).show()

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val app = requireActivity().application as PlacesApplication
                val tripDao = app.database.tripDao()

                val imageDataList = uris.mapNotNull { uri ->
                    try {
                        val file = copyToInternalStorage(uri)

                        // Read EXIF from the ORIGINAL URI (Google Photos keeps metadata there)
                        val exif = try {
                            requireContext().contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                                ExifInterface(pfd.fileDescriptor)
                            }
                        } catch (_: Exception) {
                            null
                        }

                        val latLong = FloatArray(2)
                        var location: String? = null

                        // Try EXIF GPS first
                        if (exif?.getLatLong(latLong) == true) {
                            location = "${latLong[0]},${latLong[1]}"
                        }

                        // Fallback: some galleries store GPS only in MediaStore
                        if (location == null) {
                            try {
                                val projection = arrayOf(
                                    android.provider.MediaStore.Images.ImageColumns.LATITUDE,
                                    android.provider.MediaStore.Images.ImageColumns.LONGITUDE
                                )

                                requireContext().contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                                    if (cursor.moveToFirst()) {
                                        val lat = cursor.getDouble(0)
                                        val lon = cursor.getDouble(1)
                                        if (lat != 0.0 && lon != 0.0) {
                                            location = "${lat},${lon}"
                                        }
                                    }
                                }
                            } catch (_: Exception) {}
                        }

                        val dateStr =
                            exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                                ?: exif?.getAttribute(ExifInterface.TAG_DATETIME)

                        val parsedDate = dateStr?.let {
                            try {
                                SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.getDefault())
                                    .parse(it)?.time
                            } catch (_: Exception) {
                                null
                            }
                        }

                        val finalDate =
                            parsedDate
                                ?: file.lastModified().takeIf { it > 0 }
                                ?: System.currentTimeMillis()

                        Triple(file.absolutePath, finalDate, location)

                    } catch (e: Exception) {
                        null
                    }
                }.sortedBy { it.second }


                if (imageDataList.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        if (progressDialog.isShowing) progressDialog.dismiss()
                        if (!isAdded) return@withContext
                        Toast.makeText(requireContext(), getString(R.string.no_valid_images), Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                val stops = mutableListOf<MutableList<Triple<String, Long, String?>>>()
                var currentGroup: MutableList<Triple<String, Long, String?>>? = null
                var refLocation: android.location.Location? = null

                for (image in imageDataList) {
                    val locStr = image.third
                    val loc = if (locStr != null) {
                        val parts = locStr.split(",")
                        if (parts.size == 2) {
                            val lat = parts[0].toDoubleOrNull()
                            val lon = parts[1].toDoubleOrNull()
                            if (lat != null && lon != null) {
                                android.location.Location("").apply {
                                    latitude = lat
                                    longitude = lon
                                }
                            } else null
                        } else null
                    } else null

                    if (currentGroup == null) {
                        currentGroup = mutableListOf(image)
                        stops.add(currentGroup)
                        refLocation = loc
                        continue
                    }

                    if (loc != null && refLocation != null) {
                        val distance = refLocation.distanceTo(loc)
                        if (distance > 5000f) {
                            currentGroup = mutableListOf(image)
                            stops.add(currentGroup)
                            refLocation = loc
                        } else {
                            currentGroup.add(image)
                        }
                    } else {
                        currentGroup.add(image)
                    }
                }

                val firstDate = imageDataList.first().second
                val tripId = tripDao.insertTrip(Trip(title = getString(R.string.import_trip_title), date = firstDate, coverImage = imageDataList.first().first)).toInt()

                val geocoder = Geocoder(requireContext(), Locale.getDefault())
                val sdf = SimpleDateFormat("dd.MM.yy", Locale.getDefault())

                stops.forEach { images ->
                    val refImageWithLocation = images.find { it.third != null }
                    val stopLocation = refImageWithLocation?.third
                    val stopDate = images.first().second
                    val stopMedia = images.map { it.first }

                    var stopName = "Stopp am ${sdf.format(Date(stopDate))}"

                    if (stopLocation != null) {
                        try {
                            val coords = stopLocation.split(",")
                            if (coords.size == 2) {
                                @Suppress("DEPRECATION")
                                val addresses = geocoder.getFromLocation(coords[0].toDouble(), coords[1].toDouble(), 1)
                                val address = addresses?.firstOrNull()

                                if (address != null) {
                                    val city = address.locality ?: address.subAdminArea ?: address.adminArea
                                    if (city != null) {
                                        stopName = city
                                    }
                                }
                            }
                        } catch (e: Exception) {
                        }
                    }

                    tripDao.insertStop(TripStop(
                        tripId = tripId,
                        title = stopName,
                        date = stopDate,
                        location = stopLocation,
                        media = stopMedia,
                        coverImage = stopMedia.first()
                    ))
                }

                withContext(Dispatchers.Main) {
                    progressDialog.dismiss()
                    if (!isAdded) return@withContext
                    findNavController().navigate(R.id.newTripFragment, Bundle().apply {
                        putInt("tripId", tripId)
                        putString("title", getString(R.string.import_trip_edit_title))
                    })
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (progressDialog.isShowing) progressDialog.dismiss()
                    if (!isAdded) return@withContext
                    Toast.makeText(requireContext(), "Fehler: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun copyToInternalStorage(uri: Uri): File {
        val mime = requireContext().contentResolver.getType(uri)
        val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "jpg"
        val file = File(requireContext().filesDir, "${UUID.randomUUID()}.$ext")
        requireContext().contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(file).use { output ->
                input.copyTo(output)
            }
        }
        return file
    }

    private fun setupFilters(view: View) {
        val btnSearch = view.findViewById<ImageButton>(R.id.btnSearchFeed)
        val inputSearch = view.findViewById<android.widget.EditText>(R.id.inputSearchFeed)
        val searchDivider = view.findViewById<View>(R.id.searchDivider)
        val chipType = view.findViewById<Chip>(R.id.chipFilterType)
        val chipDate = view.findViewById<Chip>(R.id.chipFilterDate)
        val chipLocation = view.findViewById<Chip>(R.id.chipFilterLocation)
        val btnReset = view.findViewById<MaterialButton>(R.id.btnResetFilter)
        chipType.setOnClickListener {
            val options = arrayOf("Alle", "Erlebnisse", "Trips")
            AlertDialog.Builder(requireContext()).setTitle("Typ wählen").setItems(options) { _, which -> filterType = when(which) { 1 -> "Experience"; 2 -> "Trip"; else -> null }; chipType.text = if (filterType == null) "Typ" else options[which]; chipType.isChecked = filterType != null; updateResetButton(btnReset); applyFilters() }.show()
        }
        chipDate.setOnClickListener {
            val dateRangePicker = MaterialDatePicker.Builder.dateRangePicker().setTitleText("Zeitraum wählen").build()
            dateRangePicker.addOnPositiveButtonClickListener { selection -> filterDateStart = selection.first; filterDateEnd = selection.second; val sdf = SimpleDateFormat("dd.MM.yy", Locale.getDefault()); chipDate.text = "${sdf.format(Date(filterDateStart!!))} - ${sdf.format(Date(filterDateEnd!!))}"; chipDate.isChecked = true; updateResetButton(btnReset); applyFilters() }
            dateRangePicker.show(parentFragmentManager, "DateRangePicker")
        }
        chipLocation.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                val countries = getAvailableCountries()
                if (countries.isEmpty()) { AlertDialog.Builder(requireContext()).setMessage("Noch keine Standorte vorhanden.").setPositiveButton("OK", null).show(); return@launch }
                val countryCodes = countries.keys.toTypedArray(); val countryNames = countries.values.mapIndexed { index, name -> "${getFlagEmoji(countryCodes[index])} $name" }.toTypedArray(); val checkedItems = countryCodes.map { filterCountries.contains(it) }.toBooleanArray()
                AlertDialog.Builder(requireContext()).setTitle("Länder wählen").setMultiChoiceItems(countryNames, checkedItems) { _, which, isChecked -> if (isChecked) filterCountries.add(countryCodes[which]) else filterCountries.remove(countryCodes[which]) }.setPositiveButton("Filtern") { _, _ -> chipLocation.isChecked = filterCountries.isNotEmpty(); chipLocation.text = if (filterCountries.isEmpty()) "Standort" else "${filterCountries.size} Länder"; updateResetButton(btnReset); applyFilters() }.setNeutralButton("Alle abwählen") { _, _ -> filterCountries.clear(); chipLocation.isChecked = false; chipLocation.text = "Standort"; updateResetButton(btnReset); applyFilters() }.show()
            }
        }
        btnReset.setOnClickListener { filterType = null; filterDateStart = null; filterDateEnd = null; filterCountries.clear(); searchQuery = ""; inputSearch.setText(""); inputSearch.visibility = View.GONE; searchDivider.visibility = View.GONE; chipType.text = "Typ"; chipType.isChecked = false; chipDate.text = "Datum"; chipDate.isChecked = false; chipLocation.text = "Standort"; chipLocation.isChecked = false; btnReset.visibility = View.GONE; applyFilters() }
        btnSearch.setOnClickListener { if (inputSearch.visibility == View.GONE) { inputSearch.visibility = View.VISIBLE; searchDivider.visibility = View.VISIBLE; inputSearch.requestFocus() } else { inputSearch.visibility = View.GONE; searchDivider.visibility = View.GONE; inputSearch.setText(""); searchQuery = ""; applyFilters() } }
        inputSearch.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}; override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}; override fun afterTextChanged(s: android.text.Editable?) { searchQuery = s?.toString()?.trim() ?: ""; updateResetButton(btnReset); applyFilters() } })
    }

    private suspend fun getAvailableCountries(): Map<String, String> = withContext(Dispatchers.IO) {
        val countries = mutableMapOf<String, String>(); val geocoder = Geocoder(requireContext(), Locale.getDefault())
        lastItems.forEach { item -> val location = when (item) { is FeedItem.Experience -> item.entry.location; is FeedItem.TripItem -> item.stops.firstOrNull()?.location }; location?.split(",")?.let { coords -> if (coords.size == 2) { try { @Suppress("DEPRECATION") val addresses = geocoder.getFromLocation(coords[0].toDouble(), coords[1].toDouble(), 1) ; addresses?.firstOrNull()?.let { addr -> if (addr.countryCode != null && addr.countryName != null) countries[addr.countryCode] = addr.countryName } } catch (e: Exception) {} } } }
        countries.toList().sortedBy { it.second }.toMap()
    }

    private fun checkSearchMatch(item: FeedItem, query: String, geocoder: Geocoder): Boolean {
        val q = query.lowercase()
        when (item) {
            is FeedItem.Experience -> { if (item.entry.title.lowercase().contains(q)) return true; if (item.entry.notes?.lowercase()?.contains(q) == true) return true; item.entry.location?.let { if (getGeocodedData(it, geocoder).second?.lowercase()?.contains(q) == true) return true } }
            is FeedItem.TripItem -> { if (item.trip.title.lowercase().contains(q)) return true; for (stop in item.stops) { if (stop.title.lowercase().contains(q)) return true; stop.location?.let { if (getGeocodedData(it, geocoder).second?.lowercase()?.contains(q) == true) return true } } }
        }
        return false
    }

    private fun getGeocodedData(location: String, geocoder: Geocoder): Pair<String?, String?> {
        if (geocoderCache.containsKey(location)) return geocoderCache[location]!!
        val coords = location.split(","); var result = Pair<String?, String?>(null, null)
        if (coords.size == 2) { try { @Suppress("DEPRECATION") val addresses = geocoder.getFromLocation(coords[0].toDouble(), coords[1].toDouble(), 1); val addr = addresses?.firstOrNull(); result = Pair(addr?.countryCode, addr?.countryName) } catch (e: Exception) {} }
        geocoderCache[location] = result; return result
    }

    private fun updateResetButton(btn: MaterialButton) { btn.visibility = if (filterType != null || filterDateStart != null || filterCountries.isNotEmpty() || searchQuery.isNotEmpty()) View.VISIBLE else View.GONE }

    private fun applyFilters() {
        if (view == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            var filtered = lastItems; filterType?.let { type -> filtered = filtered.filter { if (type == "Experience") it is FeedItem.Experience else it is FeedItem.TripItem } }; if (filterDateStart != null && filterDateEnd != null) filtered = filtered.filter { it.date in filterDateStart!!..filterDateEnd!! }
            if (filterCountries.isNotEmpty() || searchQuery.isNotEmpty()) { val geocoder = Geocoder(requireContext(), Locale.getDefault()); filtered = withContext(Dispatchers.IO) { filtered.filter { item -> var matchesSearch = true; var matchesCountry = true; if (searchQuery.isNotEmpty()) matchesSearch = checkSearchMatch(item, searchQuery, geocoder); if (filterCountries.isNotEmpty()) { val loc = when (item) { is FeedItem.Experience -> item.entry.location; is FeedItem.TripItem -> item.stops.firstOrNull()?.location }; val code = loc?.let { getGeocodedData(it, geocoder).first }; matchesCountry = code != null && filterCountries.contains(code) }; matchesSearch && matchesCountry } } }
            
            currentFilteredItems = filtered
            adapter?.updateItems(filtered)
            if (filtered.isEmpty()) {
                // Empty State sanft einblenden; 🌍 atmet (lebensnah statt statisch)
                if (feedEmptyState.visibility != View.VISIBLE) {
                    com.d_drostes_apps.placestracker.utils.MicroInteractions.fadeIn(feedEmptyState, 300)
                    feedEmptyState.findViewById<View>(R.id.tvEmptyGlobe)?.let {
                        com.d_drostes_apps.placestracker.utils.MicroInteractions.popIn(it, 150)
                    }
                }
            } else {
                feedEmptyState.visibility = View.GONE
            }
            updateGlobeData()
        }
    }

    private fun confirmDraft(item: FeedItem) {
        if (item is FeedItem.Experience) {
            findNavController().navigate(R.id.newEntryFragment, Bundle().apply { putInt("entryId", item.id); putBoolean("isFromDraft", true) })
        } else if (item is FeedItem.TripItem) {
            // Draft-Stop direkt im Editor bestätigen (Titel/Notizen prüfen, speichern entfernt Draft-Status)
            item.stops.find { it.isDraft }?.let { stop ->
                findNavController().navigate(R.id.newTripFragment, Bundle().apply {
                    putInt("tripId", item.id)
                    putBoolean("directAddStop", true)
                    putInt("stopId", stop.id)
                })
            }
        }
    }

    private fun removeDraft(item: FeedItem) {
        // Löschen ist destruktiv (Fotos wurden bereits kopiert) → nachfragen
        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.CustomAlertDialog)
            .setTitle(getString(R.string.draft_remove_confirm_title))
            .setMessage(getString(R.string.draft_remove_confirm_msg))
            .setPositiveButton(getString(R.string.delete)) { _, _ ->
                lifecycleScope.launch {
                    if (item is FeedItem.Experience) {
                        (requireActivity().application as PlacesApplication).repository.delete(item.entry)
                    } else if (item is FeedItem.TripItem) {
                        item.stops.filter { it.isDraft }.forEach {
                            (requireActivity().application as PlacesApplication).database.tripDao().deleteStop(it)
                        }
                    }
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun pushCharacterConfig() {
        if (!::cesiumWebView.isInitialized || !globePageReady) return
        cesiumWebView.evaluateJavascript(
            "javascript:if(window.setCharacterConfig) window.setCharacterConfig($charVisible, '$charGender', '$charSize');",
            null
        )
    }

    private fun sendUserLocation(lat: Double, lon: Double) {
        if (!::cesiumWebView.isInitialized || !globePageReady) return
        cesiumWebView.evaluateJavascript(
            "javascript:if(window.setUserLocation) window.setUserLocation($lat, $lon);",
            null
        )
    }

    /** Holt den aktuellen GPS-Standort (nur wenn die Freigabe bereits erteilt ist). */
    private fun startUserLocationUpdates() {
        val ctx = context ?: return
        val fine = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val coarse = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return
        try {
            val client = com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(ctx)
            client.getCurrentLocation(com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc: android.location.Location? ->
                    if (loc != null && isAdded) {
                        lastUserLat = loc.latitude
                        lastUserLon = loc.longitude
                        sendUserLocation(loc.latitude, loc.longitude)
                    }
                }
        } catch (_: Exception) {}
    }

    /** Verbindungslinie im Dashboard angetippt -> Verkehrsmittel direkt setzen. */
    private fun showTransportPickerOnDashboard(stopId: Int) {
        if (!isAdded) return
        viewLifecycleOwner.lifecycleScope.launch {
            val app = requireActivity().application as PlacesApplication
            val dao = app.database.tripDao()
            val stop = dao.getStopById(stopId) ?: return@launch
            val trip = dao.getTripById(stop.tripId)
            val effective = if (!stop.transportMode.isNullOrBlank()) stop.transportMode else trip?.defaultTransportMode
            TransportPickerDialog(requireContext()).show(effective) { mode, applyAll ->
                viewLifecycleOwner.lifecycleScope.launch {
                    if (applyAll) {
                        dao.updateAllTransportModes(stop.tripId, mode)
                        dao.updateDefaultTransportMode(stop.tripId, if (mode == "none") null else mode)
                    } else {
                        dao.updateTransportMode(stopId, mode)
                    }
                    updateGlobeData()
                }
            }
        }
    }

    private fun setupCesiumWebView() {
        cesiumWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowFileAccessFromFileURLs = true
            allowUniversalAccessFromFileURLs = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        cesiumWebView.addJavascriptInterface(object {
            @JavascriptInterface
            fun onMarkerClicked(id: String) {
                activity?.runOnUiThread {
                    if (id.startsWith("exp_")) {
                        val entryId = id.substring(4).toIntOrNull()
                        lastItems.find { it is FeedItem.Experience && it.id == entryId }?.let { navigateToDetail(it) }
                    } else if (id.startsWith("stop_")) {
                        val parts = id.split("_")
                        if (parts.size >= 3) {
                            val tripId = parts[1].toIntOrNull()
                            val stopId = parts[2].toIntOrNull()
                            lastItems.find { it is FeedItem.TripItem && it.id == tripId }?.let { navigateToDetail(it, stopId) }
                        }
                    }
                }
            }
            @JavascriptInterface
            fun checkAndMarkSpun(): Boolean = GlobeUtils.checkAndMarkSpun()

            /** Tipp auf eine Verbindungslinie: Verkehrsmittel fuer den Abschnitt waehlen. */
            @JavascriptInterface
            fun onTransportLineClicked(stopId: String, tripId: String) {
                activity?.runOnUiThread {
                    val sid = stopId.toIntOrNull() ?: return@runOnUiThread
                    val tid = tripId.toIntOrNull()
                    val detail = childFragmentManager.findFragmentById(R.id.detailFragmentContainer) as? TripDetailFragment
                    if (detail != null && isAdded && (tid == null || detail.currentTripId() == tid)) {
                        detail.showTransportPickerForStop(sid)
                    } else {
                        showTransportPickerOnDashboard(sid)
                    }
                }
            }

            /** Stopp-Pin in der Trip-Detail-Route: Sheet auf Halbansicht + Liste dorthin scrollen. */
            @JavascriptInterface
            fun onTripStopClicked(stopId: String, tripId: String) {
                activity?.runOnUiThread {
                    val detail = childFragmentManager.findFragmentById(R.id.detailFragmentContainer) as? TripDetailFragment
                    stopId.toIntOrNull()?.let { detail?.handleGlobeStopClick(it) }
                }
            }

            /** "+ Stopp hinzufuegen"-Button an einem Mini-Stopp auf dem Globus. */
            @JavascriptInterface
            fun onAddStopForMiniStop(id: String, lat: Double, lon: Double, timestamp: String, tripId: String) {
                activity?.runOnUiThread {
                    openAddStopForMiniStop(
                        locationId = id.toLongOrNull() ?: -1L,
                        lat = lat,
                        lon = lon,
                        timestamp = timestamp.toLongOrNull() ?: System.currentTimeMillis(),
                        tripId = tripId.toIntOrNull() ?: -1
                    )
                }
            }
        }, "Android")
        cesiumWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                globePageReady = true
                // Zoom-Wunsch nachholen, der kam, bevor window.zoomToPoint existierte
                // (z.B. Dashboard-Klick direkt nach App-Start, während Cesium noch lädt).
                val hadPendingZoom = pendingGlobeZoom != null
                pendingGlobeZoom?.let { it() }
                pendingGlobeZoom = null
                updateGlobeData()
                pushCharacterConfig()
                lastUserLat?.let { lat -> lastUserLon?.let { lon -> sendUserLocation(lat, lon) } }
                startUserLocationUpdates()
                // Offenes Trip-Detail (inline) hat seine Route evtl. gesetzt, bevor
                // Cesium fertig geladen war -> Route jetzt deterministisch nachziehen.
                (childFragmentManager.findFragmentById(R.id.detailFragmentContainer) as? TripDetailFragment)
                    ?.refreshGlobeRoute()
                // Kein Intro-Spin, wenn der Nutzer bereits auf ein Erlebnis/Trip geklickt
                // hat — sonst kämpft die Rotation mit dem Zoom-Flug um die Kamera.
                if (globeRotationStopped) {
                    cesiumWebView.evaluateJavascript("javascript:if(window.stopGlobeRotation) window.stopGlobeRotation();", null)
                } else if (!hadPendingZoom) {
                    cesiumWebView.evaluateJavascript("javascript:if(window.startIntroSpin) window.startIntroSpin();", null)
                }
            }
        }
        val html = try {
            requireContext().assets.open("cesium_globe.html").bufferedReader().use { it.readText() }
        } catch (e: Exception) { "" }

        cesiumWebView.loadDataWithBaseURL(
            "file:///android_asset/",
            html,
            "text/html",
            "UTF-8",
            null
        )
    }

    private fun updateGlobeData() {
        if (view == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            val jsonArray = withContext(Dispatchers.Default) {
                val array = JSONArray()
                currentFilteredItems.forEach { item ->
                    if (item is FeedItem.Experience && !item.entry.location.isNullOrBlank()) {
                        val obj = JSONObject()
                        if (item.entry.entryType == "diary") {
                            obj.put("type", "diary")
                        } else {
                            obj.put("type", "experience")
                        }
                        obj.put("id", item.id)
                        obj.put("title", item.entry.title)
                        val sdf = SimpleDateFormat("dd.MM.yy - HH:mm", Locale.getDefault())
                        obj.put("date", sdf.format(Date(item.entry.date)))
                        val extraImagesArray = JSONArray()
                        item.entry.media.filter { it != item.coverImage }.take(2).forEach {
                            extraImagesArray.put(GlobeUtils.getBase64Thumbnail(it))
                        }
                        if (extraImagesArray.length() > 0) obj.put("extraImages", extraImagesArray)
                        item.entry.location!!.split(",").let { coords ->
                            if (coords.size == 2) {
                                obj.put("lat", coords[0].toDouble())
                                obj.put("lon", coords[1].toDouble())
                                obj.put("image", GlobeUtils.getBase64Thumbnail(item.coverImage))
                                array.put(obj)
                            }
                        }
                    } else if (item is FeedItem.TripItem) {
                        val obj = JSONObject()
                        obj.put("type", "trip")
                        obj.put("id", item.id)
                        obj.put("title", item.trip.title)
                        obj.put("defaultTransportMode", item.trip.defaultTransportMode ?: "")
                        val sdf = SimpleDateFormat("dd.MM.yy - HH:mm", Locale.getDefault())
                        obj.put("date", sdf.format(Date(item.date)))
                        val stopsArray = JSONArray()
                        item.stops.forEach { stop ->
                            if (!stop.location.isNullOrBlank()) {
                                val sObj = JSONObject()
                                sObj.put("id", stop.id)
                                stop.location.split(",").let { coords ->
                                    if (coords.size == 2) {
                                        sObj.put("lat", coords[0].toDouble())
                                        sObj.put("lon", coords[1].toDouble())
                                        sObj.put("image", GlobeUtils.getBase64Thumbnail(stop.coverImage ?: stop.media.firstOrNull()))
                                        sObj.put("transportMode", stop.transportMode ?: "")
                                        stopsArray.put(sObj)
                                    }
                                }
                            }
                        }; if (stopsArray.length() > 0) { obj.put("stops", stopsArray); array.put(obj) }
                    }
                }; array
            }
            cesiumWebView.evaluateJavascript("javascript:if(window.setGlobalData) window.setGlobalData('${jsonArray}');", null)
        }
    }

    fun handleBack() {
        if (childFragmentManager.backStackEntryCount > 0) {
            childFragmentManager.popBackStack()
        } else {
            closeDetail()
        }
    }

    /**
     * Inline vom Dashboard aus direkt zum Trip-Detail wechseln (z.B. Zurück-Pfeil
     * eines Trip-Stop-Details, wenn das Trip-Detail nicht mehr im Inline-Stack liegt).
     */
    fun navigateToTripDetail(tripId: Int) {
        val item = lastItems.find { it is FeedItem.TripItem && it.id == tripId }
        if (item != null) {
            // Ohne BackStack-Eintrag: das Trip-Detail ersetzt den Stop direkt.
            // Sonst würde der nächste Zurück-Klick den Stop wiederherstellen statt
            // zum Dashboard zu führen.
            navigateToDetail(item, addToBackStack = false)
        } else {
            // Trip (noch) nicht in der Feed-Liste (z. B. gerade angelegt):
            // direkt aus der DB laden und oeffnen.
            openTripDetailById(tripId)
        }
    }

    /**
     * Zoom-Befehl an den Globe schicken — aber erst, wenn die Cesium-Seite wirklich
     * geladen ist. Davor existiert window.zoomToPoint nicht und der JS-Guard
     * "if(window.zoomToPoint)" verwirft den Aufruf stillschweigend — genau das hat
     * sich als "Globus lädt nicht / zoomt nicht zum Trip" gezeigt, wenn man direkt
     * nach dem App-Start vom Dashboard auf ein Erlebnis oder einen Trip klickt.
     * Der Wunsch wird gemerkt und nach onPageFinished nachgeholt (nur der letzte zählt).
     */
    private fun dispatchGlobeZoom(js: String) {
        if (!globePageReady) {
            pendingGlobeZoom = { if (::cesiumWebView.isInitialized) cesiumWebView.evaluateJavascript(js, null) }
            return
        }
        cesiumWebView.evaluateJavascript(js, null)
    }

    /** Zoom den Feed-Globe sanft auf einen Ort (von Inline-Detailansichten genutzt). */
    fun zoomGlobeTo(lat: Double, lon: Double) {
        if (::cesiumWebView.isInitialized) {
            dispatchGlobeZoom("javascript:if(window.zoomToPoint) window.zoomToPoint($lat, $lon, 0.35);")
        }
    }

    /**
     * Stoppt die Intro-/Auto-Rotation des Globus dauerhaft. Wird beim Oeffnen eines
     * Trip-Details aufgerufen; solange Cesium noch laedt, verhindert das Flag
     * zusaetzlich den Start des Spins in onPageFinished.
     */
    private fun stopGlobeRotation() {
        globeRotationStopped = true
        if (::cesiumWebView.isInitialized && globePageReady) {
            cesiumWebView.evaluateJavascript("javascript:if(window.stopGlobeRotation) window.stopGlobeRotation();", null)
        }
    }

    /**
     * Ergebnisse aus anderen Screens (Trip-Editor, Kalender, Reise-Partner)
     * oeffnen die gewuenschte Detailansicht direkt hier im Dashboard-Sheet.
     * Das Fragment-Result-API liefert genau einmal — kein doppeltes Oeffnen
     * nach Prozess-Tod oder View-Neuaufbau.
     */
    private fun setupNavigationResults() {
        parentFragmentManager.setFragmentResultListener(RESULT_OPEN_DETAIL, viewLifecycleOwner) { _, bundle ->
            when {
                bundle.containsKey(EXTRA_OPEN_TRIP) -> openTripDetailById(bundle.getInt(EXTRA_OPEN_TRIP))
                bundle.containsKey(EXTRA_OPEN_ENTRY) -> openEntryDetailById(bundle.getInt(EXTRA_OPEN_ENTRY))
                bundle.containsKey(EXTRA_OPEN_STOP) -> openStopDetailById(bundle.getInt(EXTRA_OPEN_STOP))
            }
        }
        parentFragmentManager.setFragmentResultListener(RESULT_CLOSE_DETAIL, viewLifecycleOwner) { _, _ ->
            if (this::detailContainer.isInitialized && detailContainer.isVisible) closeDetail()
        }
    }

    /** Trip-Detail-Sheet auf die halbseitige Ansicht heben (Globus oben, Reise unten). */
    fun expandDetailToHalf() {
        try {
            detailSheetBehavior?.apply {
                // Echte Halbansicht: obere Haelfte Globus, untere Haelfte Reise.
                halfExpandedRatio = 0.5f
                state = BottomSheetBehavior.STATE_HALF_EXPANDED
            }
        } catch (_: Exception) {}
    }

    /**
     * Vom Globus aus "+ Stopp hinzufuegen" an einem Mini-Stopp: Reise-Editor mit
     * vorausgefuelltem Standort/Zeitpunkt oeffnen. Der Mini-Stopp wird erst beim
     * Speichern in einen echten Stopp umgewandelt (Abbruch aendert nichts).
     */
    private fun openAddStopForMiniStop(locationId: Long, lat: Double, lon: Double, timestamp: Long, tripId: Int) {
        if (!isAdded) return
        val currentDetail = childFragmentManager.findFragmentById(R.id.detailFragmentContainer) as? TripDetailFragment
        val targetTripId = if (tripId > 0) tripId else (currentDetail?.currentTripId() ?: -1)
        if (targetTripId <= 0) return
        val bundle = Bundle().apply {
            putInt("tripId", targetTripId)
            putFloat("preLat", lat.toFloat())
            putFloat("preLon", lon.toFloat())
            putLong("preTime", timestamp)
            putLong("preLocationId", locationId)
            putBoolean("directAddStop", true)
        }
        val nav = findNavController()
        try {
            nav.navigate(R.id.action_feedFragment_to_newTripFragment, bundle)
        } catch (_: Exception) {
            try { nav.navigate(R.id.newTripFragment, bundle) } catch (_: Exception) {}
        }
    }

    private fun openTripDetailById(tripId: Int) {
        if (tripId <= 0 || !isAdded) return
        viewLifecycleOwner.lifecycleScope.launch {
            val dao = (requireActivity().application as PlacesApplication).database.tripDao()
            val trip = dao.getTripById(tripId) ?: return@launch
            val stops = dao.getStopsForTripSync(tripId)
            if (!isAdded || view == null) return@launch
            navigateToDetail(FeedItem.TripItem(trip, stops), addToBackStack = false)
        }
    }

    private fun openEntryDetailById(entryId: Int) {
        if (entryId <= 0 || !isAdded) return
        viewLifecycleOwner.lifecycleScope.launch {
            val entry = (requireActivity().application as PlacesApplication).database.entryDao().getEntryById(entryId)
                ?: return@launch
            if (!isAdded || view == null) return@launch
            navigateToDetail(FeedItem.Experience(entry), addToBackStack = false)
        }
    }

    private fun openStopDetailById(stopId: Int) {
        if (stopId <= 0 || !isAdded) return
        viewLifecycleOwner.lifecycleScope.launch {
            val tripDao = (requireActivity().application as PlacesApplication).database.tripDao()
            val stop = tripDao.getStopById(stopId) ?: return@launch
            val trip = tripDao.getTripById(stop.tripId) ?: return@launch
            val stops = tripDao.getStopsForTripSync(stop.tripId)
            if (!isAdded || view == null) return@launch
            navigateToDetail(FeedItem.TripItem(trip, stops), stopId = stopId, addToBackStack = false)
        }
    }

    fun navigateToDetail(item: FeedItem, stopId: Int? = null, addToBackStack: Boolean = true) {
        // Trip geoeffnet -> Weltkugel darf nicht weiter rotieren. Sonst dreht die
        // Kamera gegen den Zoom-Flug zum Trip und der Nutzer kann die Route nicht ruhig ansehen.
        if (item is FeedItem.TripItem) {
            stopGlobeRotation()
        }

        val fragment = when {
            stopId != null -> TripStopDetailFragment().apply {
                arguments = Bundle().apply { putInt("stopId", stopId) }
            }
            item is FeedItem.Experience -> EntryDetailFragment().apply {
                arguments = Bundle().apply { putInt("entryId", item.id) }
            }
            item is FeedItem.TripItem -> TripDetailFragment().apply {
                arguments = Bundle().apply { putInt("tripId", item.id) }
            }
            else -> return
        }

        when (item) {
            is FeedItem.Experience -> {
                item.entry.location?.split(",")?.let { coords ->
                    if (coords.size == 2) {
                        val lat = coords[0].toDoubleOrNull() ?: return@let
                        val lon = coords[1].toDoubleOrNull() ?: return@let
                        dispatchGlobeZoom("javascript:if(window.zoomToPoint) window.zoomToPoint($lat,$lon,0.0);")
                    }
                }
            }
            is FeedItem.TripItem -> {
                val stops = if (stopId != null) item.stops.filter { it.id == stopId } else item.stops
                val lats = stops.mapNotNull { it.location?.split(",")?.getOrNull(0)?.toDoubleOrNull() }
                val lons = stops.mapNotNull { it.location?.split(",")?.getOrNull(1)?.toDoubleOrNull() }

                if (lats.isNotEmpty() && lons.isNotEmpty()) {
                    if (lats.size == 1) {
                        dispatchGlobeZoom("javascript:if(window.zoomToPoint) window.zoomToPoint(${lats[0]},${lons[0]},0.0);")
                    } else {
                        val minLat = lats.minOrNull() ?: return
                        val maxLat = lats.maxOrNull() ?: return
                        val minLon = lons.minOrNull() ?: return
                        val maxLon = lons.maxOrNull() ?: return
                        // Die Trip-Route zeichnet das inline geöffnete TripDetailFragment
                        // selbst (setTripPath + viewer.zoomTo). Hier nur sicherstellen,
                        // dass der Globe auf die Trip-Region zoomt — auch wenn der
                        // Detail-Fragment-Load noch nicht fertig ist.
                        dispatchGlobeZoom("javascript:if(window.zoomToBounds) window.zoomToBounds($minLat,$minLon,$maxLat,$maxLon,0.0);")
                    }
                }
            }
        }

        feedListLayout.visibility = View.GONE
        detailContainer.visibility = View.VISIBLE
        updateFabVisibility()

        // Detail-Sheet auf HALF (Ratio 0.38) starten = bisherige COLLAPSED-Position:
        // Globe oben frei (~62%), Inhalt unten. Von dort kann der User runterziehen
        // bis zur untersten erlaubten Position (COLLAPSED = 88dp-Peek → Globe fast
        // Vollbild); hideable=false + Material-Settling verhindern, dass das Sheet
        // je ganz verschwindet. Hochziehen → EXPANDED (Detail fullscreen).
        // post(): erst nach dem Layout-Pass setzen, sonst springt das Sheet.
        detailContainer.post {
            detailSheetBehavior?.state = BottomSheetBehavior.STATE_HALF_EXPANDED
            // Beim Öffnen feuert evtl. kein Sheet-Callback (State war schon HALF/COLLAPSED).
            // WebView-Höhe explizit an die Detail-Sheet-Kante koppeln, damit der Globus
            // sofort in der richtigen Größe steht (nicht erst beim ersten Ziehen).
            detailContainer.post {
                if (::cesiumWebView.isInitialized) {
                    syncGlobeToSheetTop(detailContainer.top)
                    cesiumWebView.invalidate()
                }
            }
        }
        
        val transaction = childFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.slide_in_right, R.anim.slide_out_left, R.anim.slide_in_left, R.anim.slide_out_right)
            .replace(R.id.detailFragmentContainer, fragment)
        
        if (addToBackStack && childFragmentManager.findFragmentById(R.id.detailFragmentContainer) != null) {
            transaction.addToBackStack(null)
        }
        
        transaction.commit()
    }

    /**
     * Detail schließen UND zum Dashboard zurückkehren — deterministisch:
     * 1. Sichtbarkeit sofort umstellen (Dashboard-Liste da, Detail weg) —
     *    unabhängig von Fragment-Animationen oder laufenden Stack-Operationen.
     * 2. Fragment-Stack räumen (POP_BACK_STACK_INCLUSIVE + remove), damit beim
     *    nächsten Öffnen keine alten Frames unter dem frischen Fragment liegen
     *    ("Pfeil macht nur Änderungen rückgängig" = hängender Stack-Pop).
     * 3. Sheet-/Feed-Zustand zurücksetzen; kein Resize des Globus-WebView
     *    (der bleibt auf voller Fläche, siehe globeSync).
     */
    fun closeDetail() {
        // 1) Sofort Dashboard herstellen
        feedListLayout.visibility = View.VISIBLE
        detailContainer.visibility = View.GONE
        updateFabVisibility()
        lastZoomedId = null

        // 2) Inline-Fragment-Stack vollständig leeren
        try {
            if (childFragmentManager.backStackEntryCount > 0) {
                childFragmentManager.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
            }
            childFragmentManager.findFragmentById(R.id.detailFragmentContainer)?.let { frag ->
                childFragmentManager.beginTransaction().remove(frag).commitNowAllowingStateLoss()
            }
        } catch (_: Exception) {}

        // 3) Sheet-Zustände zurücksetzen (Dashboard: Feed-Sheet auf HALF 0.4) +
        //    Globus-Höhe wieder an die Feed-Kante koppeln.
        try {
            detailSheetBehavior?.state = BottomSheetBehavior.STATE_COLLAPSED
            val feedBehavior = BottomSheetBehavior.from(feedListLayout)
            feedBehavior.state = BottomSheetBehavior.STATE_HALF_EXPANDED
            feedListLayout.post {
                if (isAdded && ::cesiumWebView.isInitialized && cesiumWebView.isAttachedToWindow) {
                    syncGlobeToSheetTop(feedListLayout.top)
                }
            }
        } catch (_: Exception) {}

        cesiumWebView.evaluateJavascript("javascript:if(window.resetGlobeView) window.resetGlobeView();", null)
    }

    /**
     * Einzige Quelle der Wahrheit für die Sichtbarkeit des Dashboard-FAB:
     * sichtbar NUR, wenn (a) kein Detail offen ist und (b) das Feed-Sheet
     * nicht gerade den Globus als Fullscreen freigibt.
     *
     * Hinweis: Beide Sheets sind hideable=false — der Fullscreen-Fall (b) ist damit
     * praktisch unerreichbar; die Regel bleibt als Notnetz bestehen.
     *
     * Vorher gab es zwei unabhängige Stellen (navigateToDetail/closeDetail und
     * der BottomSheet-Callback), die sich gegenseitig überschrieben — der
     * Callback blendete den FAB über geöffneten Details wieder ein.
     */
    private fun updateFabVisibility() {
        val fabContainer = view?.findViewById<View>(R.id.fabContainer) ?: return
        val detailOpen = this::detailContainer.isInitialized && detailContainer.isVisible
        val feedSheetHidden = if (this::feedListLayout.isInitialized) {
            try {
                BottomSheetBehavior.from(feedListLayout).state == BottomSheetBehavior.STATE_HIDDEN
            } catch (_: Exception) {
                false
            }
        } else false
        fabContainer.visibility =
            if (FabVisibilityRules.shouldShow(detailOpen, feedSheetHidden)) View.VISIBLE else View.GONE
    }

    private fun showTripSelectionDialog() {
        // Modernes BottomSheet statt Radio-Dialog: eine Option = eine klare Karte
        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(requireContext())
        val sheetView = layoutInflater.inflate(R.layout.dialog_trip_selection, null)
        bottomSheet.setContentView(sheetView)

        sheetView.findViewById<View>(R.id.optionTripTracker).setOnClickListener {
            bottomSheet.dismiss()
            // Reise Tracker = Live-Tracking: Toggle im Editor direkt voraktivieren.
            findNavController().navigate(
                R.id.newTripFragment,
                Bundle().apply { putBoolean("preTracking", true) }
            )
        }

        sheetView.findViewById<View>(R.id.optionTripAuto).setOnClickListener {
            bottomSheet.dismiss()
            autoTripPicker.launch(arrayOf("image/*"))
        }

        bottomSheet.show()
    }

    private fun setupExpandableFab(view: View) {
        val fabAdd = view.findViewById<FloatingActionButton>(R.id.fabAdd)
        val layoutHelp = view.findViewById<View>(R.id.layoutHelp)
        val layoutExperience = view.findViewById<View>(R.id.layoutAddExperience)
        val layoutTrip = view.findViewById<View>(R.id.layoutAddTrip)
        val layoutAutoTrip = view.findViewById<View>(R.id.layoutAutoTrip)
        val layoutDiary = view.findViewById<View>(R.id.layoutAddDiary)
        val fabHelp = view.findViewById<FloatingActionButton>(R.id.fabHelp)
        val fabExperience = view.findViewById<FloatingActionButton>(R.id.fabExperience)
        val fabTrip = view.findViewById<FloatingActionButton>(R.id.fabTrip)
        val fabAutoTrip = view.findViewById<FloatingActionButton>(R.id.fabAutoTrip)
        val fabDiary = view.findViewById<FloatingActionButton>(R.id.fabDiary)
        val layouts = listOf(layoutHelp, layoutExperience, layoutTrip, layoutAutoTrip, layoutDiary)

        fun closeAndRun(action: () -> Unit) {
            closeFabMenu(fabAdd, layouts)
            action()
        }

        fabAdd.setOnClickListener {
            com.d_drostes_apps.placestracker.utils.Feedback.tick(fabAdd)
            if (isFabMenuOpen) {
                closeFabMenu(fabAdd, layouts)
            } else {
                openFabMenu(fabAdd, layouts)
            }
        }
        fabHelp.setOnClickListener { closeAndRun { showHelpDialog() } }
        fabExperience.setOnClickListener { closeAndRun { findNavController().navigate(R.id.newEntryFragment) } }
        fabTrip.setOnClickListener { closeAndRun { showTripSelectionDialog() } }
        fabAutoTrip.setOnClickListener { closeAndRun { autoTripPicker.launch(arrayOf("image/*")) } }
        fabDiary.setOnClickListener { closeAndRun { findNavController().navigate(R.id.newDiaryEntryFragment) } }
    }

    private fun showHelpDialog() {
        AlertDialog.Builder(requireContext())
            .setTitle(getString(R.string.help_title))
            .setMessage(getString(R.string.help_content))
            .setPositiveButton(getString(R.string.understood), null)
            .show()
    }

    private fun openFabMenu(mainFab: FloatingActionButton, layouts: List<View?>) {
        isFabMenuOpen = true
        mainFab.animate().rotation(45f).setDuration(220).start()

        layouts.filterNotNull().forEachIndexed { index, layout ->
            layout.alpha = 0f
            layout.translationY = 40f
            layout.visibility = View.VISIBLE
            layout.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220)
                .setStartDelay((index * 45).toLong())
                .start()
        }
    }

    private fun closeFabMenu(mainFab: FloatingActionButton, layouts: List<View?>) {
        isFabMenuOpen = false
        mainFab.animate().rotation(0f).setDuration(300).start()

        layouts.filterNotNull().reversed().forEachIndexed { index, layout ->
            layout.animate()
                .alpha(0f)
                .translationY(50f)
                .setDuration(200)
                .setStartDelay((index * 50).toLong())
                .withEndAction { layout.visibility = View.GONE }
                .start()
        }
    }

    private fun getFlagEmoji(countryCode: String): String { if (countryCode.length != 2) return ""; val firstLetter = Character.codePointAt(countryCode, 0) - 0x41 + 0x1F1E6; val secondLetter = Character.codePointAt(countryCode, 1) - 0x41 + 0x1F1E6; return String(Character.toChars(firstLetter)) + String(Character.toChars(secondLetter))
    }
}