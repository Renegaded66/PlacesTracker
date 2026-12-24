package com.d_drostes_apps.placestracker.ui.newtrip

import android.annotation.SuppressLint
import android.app.DatePickerDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import android.widget.RatingBar
import android.widget.AutoCompleteTextView
import android.widget.ArrayAdapter
import com.google.android.material.chip.ChipGroup
import com.google.android.material.chip.Chip
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavOptions
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.d_drostes_apps.placestracker.PlacesApplication
import com.d_drostes_apps.placestracker.R
import com.d_drostes_apps.placestracker.data.Trip
import com.d_drostes_apps.placestracker.data.TripStop
import com.d_drostes_apps.placestracker.service.TrackingService
import com.d_drostes_apps.placestracker.ui.newentry.LocationPickerDialog
import com.d_drostes_apps.placestracker.ui.newentry.MediaAdapter
import com.d_drostes_apps.placestracker.utils.GlobeUtils
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

class NewTripFragment : Fragment(R.layout.fragment_new_trip) {

    private val stops = mutableListOf<TripStop>()
    private lateinit var adapter: TripStopsAdapter
    private var editingTripId: Int = -1
    private var tripCoverImagePath: String? = null
    private val selectedPeople = mutableSetOf<String>()
    private lateinit var ratingBar: RatingBar
    private lateinit var etPeople: AutoCompleteTextView
    private lateinit var chipGroupPeople: ChipGroup

    // Zeitraum (Start = trip.date, optionales Ende = trip.endDate)
    private val tripStartDate = Calendar.getInstance()
    private var tripEndDate: Long? = null
    private lateinit var tvStartDateDisplay: TextView
    private lateinit var tvEndDateDisplay: TextView
    private lateinit var ivEndDateIcon: ImageView

    // Unsaved-Changes-Erkennung
    private var initialSnapshot: String? = null
    private var isDirty: Boolean = false
        set(value) { field = value }

    /** War die geladene Reise vor dem Bearbeiten aktiv getrackt? Nur dann darf
     *  beim Speichern ohne Tracking der Service gestoppt werden. */
    private var loadedTripWasTracking = false
    private var switchTracking: TravelTrackingToggleView? = null
    private var selectedDefaultTransportMode: String? = null
    private lateinit var containerDefaultTransport: android.widget.LinearLayout

    /** true, sobald die Reise + ihre Stopps geladen sind (Save erst dann erlaubt). */
    private var isTripLoadComplete = false

    /** Unterdrueckt den Switch-Listener beim programmatischen Setzen (Laden). */
    private var suppressSwitchListener = false

    /** Fragt die Standortfreigabe an, wenn Live-Tracking aktiviert wird. */
    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions[android.Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            permissions[android.Manifest.permission.ACCESS_COARSE_LOCATION] == true
        switchTracking?.setChecked(granted, animate = true, notify = false)
        if (!granted) {
            context?.let {
                Toast.makeText(it, getString(R.string.err_location_permission), Toast.LENGTH_LONG).show()
            }
        }
    }

    private var currentMediaAdapter: MediaAdapter? = null
    private var currentMediaList: MutableList<String>? = null

    private var lastZoomedStopIndex: Int = -1 
    private var stopsExpanded = false

    private val stopMediaPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        lifecycleScope.launch(Dispatchers.IO) {
            val paths = uris.map { copyToInternalStorage(it).absolutePath }
            withContext(Dispatchers.Main) {
                currentMediaList?.addAll(paths)
                currentMediaAdapter?.notifyDataSetChanged()
            }
        }
    }

    private val tripCoverPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            lifecycleScope.launch(Dispatchers.IO) {
                val file = copyToInternalStorage(it)
                withContext(Dispatchers.Main) {
                    tripCoverImagePath = file.absolutePath
                    val ivCoverPreview = view?.findViewById<ImageView>(R.id.ivTripCoverPreview)
                    ivCoverPreview?.let { iv ->
                        Glide.with(this@NewTripFragment).load(file).centerCrop().into(iv)
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        editingTripId = arguments?.getInt("tripId") ?: -1
        val tripDao = (requireActivity().application as PlacesApplication).database.tripDao()
        
        val inputTitle = view.findViewById<android.widget.EditText>(R.id.inputTripTitle)
        val inputNotes = view.findViewById<android.widget.EditText>(R.id.inputTripNotes)
        val switchAutoTrip = view.findViewById<TravelTrackingToggleView>(R.id.switchAutoTrip)
        containerDefaultTransport = view.findViewById(R.id.llDefaultTransportModes)
        setupDefaultTransportSelector()
        // Reise-Tracker-Einstieg (Dashboard -> Plus -> Trip -> Reise Tracker):
        // Live-Tracking ist dort der Zweck der Reise -> Toggle voraktivieren.
        // Bewusst VOR setupDirtyTracking, damit das keinen "ungespeichert"-Zustand erzeugt.
        val preTracking = arguments?.getBoolean("preTracking") ?: false
        if (editingTripId == -1 && preTracking) {
            switchAutoTrip.setChecked(true, animate = false, notify = false)
        }
        //val switchPublicTrip = view.findViewById<SwitchMaterial>(R.id.switchPublicTrip)
        val rvStops = view.findViewById<RecyclerView>(R.id.rvTripStops)
        val btnAddStop = view.findViewById<MaterialButton>(R.id.btnAddStop)
        val toolbar = view.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbarNewTrip)
        toolbar.setNavigationOnClickListener { handleBackPressed() }

        // Mehr Abstand zum oberen Bildschirmrand (Statusleiste / Notch einrechnen)
        val appBarNewTrip = view.findViewById<View>(R.id.appBarNewTrip)
        val baseAppBarTop = (16 * resources.displayMetrics.density).toInt()
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            val topInset = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).top
            appBarNewTrip.setPadding(
                appBarNewTrip.paddingLeft,
                baseAppBarTop + topInset,
                appBarNewTrip.paddingRight,
                appBarNewTrip.paddingBottom
            )
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(view)
        view.findViewById<View>(R.id.btnDeleteTrip).setOnClickListener { confirmDeleteTrip() }

        val btnSave = view.findViewById<MaterialButton>(R.id.btnSaveTrip)
        // Beim Bearbeiten erst speichern, wenn Reise + Stopps geladen sind
        // (sonst wuerde der Save-Pfad die noch ungeladenen Stopps loeschen).
        if (editingTripId != -1) btnSave.isEnabled = false
        // btnAddTripCover ist im Layout ein LinearLayout (Icon + Label) — NICHT
        // als MaterialButton casten, sonst ClassCastException beim Oeffnen.
        val btnAddCover = view.findViewById<View>(R.id.btnAddTripCover)
        val ivCoverPreview = view.findViewById<ImageView>(R.id.ivTripCoverPreview)

        // rating + people (same behaviour as diary)
        ratingBar = view.findViewById(R.id.ratingTrip)
        etPeople = view.findViewById(R.id.etTripPeople)
        chipGroupPeople = view.findViewById(R.id.chipGroupTripPeople)

        // --- Zeitraum-UI (Start optional? nein — Start ist Pflicht und default heute) ---
        tvStartDateDisplay = view.findViewById(R.id.tvTripStartDateDisplay)
        tvEndDateDisplay = view.findViewById(R.id.tvTripEndDateDisplay)
        ivEndDateIcon = view.findViewById(R.id.ivEndDateIcon)
        updateStartDateDisplay()
        updateEndDateDisplay()

        view.findViewById<View>(R.id.cardTripStartDate).setOnClickListener {
            com.d_drostes_apps.placestracker.utils.DatePickerHelper.show(this, tripStartDate, getString(R.string.date_picker_title)) { y, m, d ->
                tripStartDate.set(y, m, d)
                updateStartDateDisplay()
                markDirty()
                // Enddatum nie vor Startdatum
                if (tripEndDate != null && tripEndDate!! < tripStartDate.timeInMillis) {
                    tripEndDate = tripStartDate.timeInMillis
                    updateEndDateDisplay()
                }
            }
        }

        view.findViewById<View>(R.id.cardTripEndDate).setOnClickListener {
            // Bei gesetztem Enddatum: Long-Press-ähnliche Auswahl per Dialog
            val options = if (tripEndDate == null) arrayOf(getString(R.string.trip_end_set_option))
            else arrayOf(getString(R.string.trip_end_change_option), getString(R.string.trip_end_remove_option))
            androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.CustomAlertDialog)
                .setTitle(getString(R.string.trip_end_title))
                .setItems(options) { _, which ->
                    if (tripEndDate == null || which == 0) {
                        com.d_drostes_apps.placestracker.utils.DatePickerHelper.show(this, tripStartDate, getString(R.string.date_picker_title)) { y, m, d ->
                            val cal = Calendar.getInstance().apply { set(y, m, d, 23, 59, 59) }
                            tripEndDate = cal.timeInMillis
                            updateEndDateDisplay()
                            markDirty()
                        }
                    } else {
                        tripEndDate = null
                        updateEndDateDisplay()
                        markDirty()
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        // Dirty-Erkennung: jede Nutzereingabe markiert den Editor als geändert
        setupDirtyTracking(inputTitle, inputNotes, switchAutoTrip)

        // Live-Tracking braucht die Standortfreigabe. Wird der Schalter ohne
        // Freigabe aktiviert, sofort nachfragen statt spaeter im Service eine
        // SecurityException auszuloesen.
        switchTracking = switchAutoTrip
        switchAutoTrip.setOnCheckedChangeListener { checked ->
            markDirty()
            if (checked && !suppressSwitchListener && !hasLocationPermission()) {
                locationPermissionLauncher.launch(
                    arrayOf(
                        android.Manifest.permission.ACCESS_FINE_LOCATION,
                        android.Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }
        }

        // System-Back abfangen, damit ungespeicherte Änderungen nicht still verloren gehen
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { handleBackPressed() }
        })

        setupPeopleAutocomplete()

        val scrollView = view.findViewById<androidx.core.widget.NestedScrollView>(R.id.tripScrollView)

        // keyboard‑aware auto scroll so focused field is always visible
        val rootView = view.rootView
        val rect = android.graphics.Rect()
        rootView.viewTreeObserver.addOnGlobalLayoutListener {
            rootView.getWindowVisibleDisplayFrame(rect)
            val screenHeight = rootView.height
            val keypadHeight = screenHeight - rect.bottom

            if (keypadHeight > screenHeight * 0.15) { // keyboard visible
                val focused = view.findFocus()
                focused?.let {
                    scrollView.post {
                        scrollView.smoothScrollTo(0, it.bottom)
                    }
                }
            }
        }

        // ensure people input is visible above keyboard
        etPeople.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                scrollView.post {
                    scrollView.smoothScrollTo(0, v.bottom)
                }
            }
        }

        // Map preview removed from TripEdit screen; keep scrollView only for layout behavior
        // map scroll logic removed

        adapter = TripStopsAdapter(emptyList(), 
            onStopClick = { showAddStopDialog(it) },
            onMiniStopClick = { location ->
                val bundle = Bundle().apply {
                    putInt("tripId", editingTripId)
                    putFloat("preLat", location.latitude.toFloat())
                    putFloat("preLon", location.longitude.toFloat())
                    putLong("preTime", location.timestamp)
                    putLong("preLocationId", location.id)
                    putBoolean("directAddStop", true)
                }
                findNavController().navigate(R.id.newTripFragment, bundle)
            },
            onDeleteMiniStop = { location ->
                // Sicherheitsfrage vor dem Löschen eines Mini-Stops
                androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.CustomAlertDialog)
                    .setTitle(getString(R.string.mini_stop_delete_title))
                    .setMessage(getString(R.string.mini_stop_delete_msg))
                    .setPositiveButton(R.string.delete) { _, _ ->
                        lifecycleScope.launch {
                            tripDao.deleteLocation(location)
                            //updateTripMap()
                        }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            },
            onToggleExpand = { id ->
                if (id == "stops") {
                    stopsExpanded = !stopsExpanded
                    updateAdapterItems()
                }
            },
            onTransportClick = { _, _ -> },
            onConfirmDraft = { _ -> },
            onRemoveDraft = { _ -> },
            onAddStopClick = { showAddStopDialog() },
            onMediaClick = null,
            scope = lifecycleScope
        )
        rvStops.layoutManager = LinearLayoutManager(requireContext())
        rvStops.adapter = adapter

        if (editingTripId != -1) {
            lifecycleScope.launch {
                val trip = tripDao.getTripById(editingTripId)
                if (trip == null) {
                    // Reise wurde zwischenzeitlich geloescht -> Editor schliessen
                    // statt eine leere, nicht speicherbare Maske zu zeigen.
                    Toast.makeText(requireContext(), R.string.trip_not_found, Toast.LENGTH_SHORT).show()
                    findNavController().navigateUp()
                    return@launch
                }
                trip.let {
                    inputTitle.setText(it.title)
                    inputNotes.setText(it.notes)
                    loadedTripWasTracking = it.isTrackingActive
                    suppressSwitchListener = true
                    switchAutoTrip.setChecked(it.isTrackingActive, animate = false, notify = false)
                    suppressSwitchListener = false
                    selectedDefaultTransportMode = it.defaultTransportMode
                    renderDefaultTransportSelector()

                    // Zeitraum laden (Start + optionales Ende)
                    tripStartDate.timeInMillis = it.date
                    tripEndDate = it.endDate
                    updateStartDateDisplay()
                    updateEndDateDisplay()

                    // load rating
                    ratingBar.rating = it.rating

                    // load people chips
                    selectedPeople.clear()
                    chipGroupPeople.removeAllViews()
                    it.people.forEach { person ->
                        if (person.isNotBlank()) {
                            selectedPeople.add(person)
                            val chip = com.google.android.material.chip.Chip(requireContext())
                            chip.text = person
                            chip.isCloseIconVisible = true
                            chip.setOnCloseIconClickListener {
                                selectedPeople.remove(person)
                                chipGroupPeople.removeView(chip)
                            }
                            chipGroupPeople.addView(chip)
                        }
                    }

                    tripCoverImagePath = it.coverImage
                    it.coverImage?.let { path ->
                        Glide.with(this@NewTripFragment).load(File(path)).centerCrop().into(ivCoverPreview)
                    }

                    val dbStops = tripDao.getStopsForTrip(editingTripId).first()
                    stops.clear()
                    stops.addAll(dbStops)
                    updateAdapterItems()
                    //updateTripMap()

                    // Loading setzt via TextWatcher fälschlich isDirty → zurücksetzen
                    isDirty = false
                    // Erst jetzt darf gespeichert werden — vor dem Laden wuerde
                    // der Save-Pfad mit leeren/default Feldern arbeiten (Titel,
                    // Stopps, Datum) und die Reise ueberschreiben.
                    isTripLoadComplete = true
                    view?.findViewById<MaterialButton>(R.id.btnSaveTrip)?.apply {
                        isEnabled = true
                        text = getString(R.string.action_save_changes)
                    }
                    view?.findViewById<View>(R.id.btnDeleteTrip)?.visibility = View.VISIBLE

                    val directAddStop = arguments?.getBoolean("directAddStop") ?: false
                    if (directAddStop && editingTripId != -1) {
                        val stopId = arguments?.getInt("stopId") ?: -1
                        if (stopId != -1) {
                            val stop = tripDao.getStopById(stopId)
                            showAddStopDialog(stop, returnToTripOnCancel = true)
                        } else {
                            val preLat = arguments?.getFloat("preLat") ?: 0.0f
                            val preLon = arguments?.getFloat("preLon") ?: 0.0f
                            val preTime = arguments?.getLong("preTime")?.takeIf { it > 0L } ?: System.currentTimeMillis()
                            val preLocationId = arguments?.getLong("preLocationId") ?: -1L
                            val hasCoords = preLocationId > 0L || preLat != 0.0f || preLon != 0.0f

                            showAddStopDialog(
                                initialLat = if (hasCoords) preLat.toDouble() else null,
                                initialLon = if (hasCoords) preLon.toDouble() else null,
                                initialTime = preTime,
                                miniStopIdToDelete = preLocationId,
                                returnToTripOnCancel = true
                            )
                        }
                    }
                }
            }
        } else {
            // Neuer Entwurf: Ueberreste abgebrochener Entwuerfe (tripId = -1)
            // entfernen, damit sie nicht im naechsten Entwurf auftauchen.
            lifecycleScope.launch { tripDao.deleteStopsForTrip(-1) }
            if (arguments?.getBoolean("directAddStop") ?: false) {
                showAddStopDialog()
            }
        }

        btnAddCover.setOnClickListener { tripCoverPicker.launch("image/*") }
        btnAddStop.setOnClickListener { showAddStopDialog() }

        btnSave.setOnClickListener {
            val title = inputTitle.text.toString()
            val notes = inputNotes.text.toString()
            // Schutz: beim Bearbeiten nie speichern, bevor Stopps geladen sind —
            // der Save-Pfad ersetzt alle Stopps und wuerde sie sonst loeschen.
            if (editingTripId != -1 && !isTripLoadComplete) {
                Toast.makeText(requireContext(), R.string.action_loading, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (title.isBlank()) {
                // Inline-Feedback statt Toast: Shake + Haptik direkt am Feld
                com.d_drostes_apps.placestracker.utils.Feedback.reject(inputTitle)
                com.d_drostes_apps.placestracker.utils.Feedback.shake(inputTitle)
                Toast.makeText(requireContext(), getString(R.string.err_title_needed), Toast.LENGTH_SHORT).show()
                inputTitle.requestFocus()
                return@setOnClickListener
            }

            // Zeitraum-Validierung: Ende nie vor Start
            if (tripEndDate != null && tripEndDate!! < tripStartDate.timeInMillis) {
                tripEndDate = tripStartDate.timeInMillis
            }

            // Doppel-Save-Schutz + sichtbarer Ladezustand
            val saveBtn = view?.findViewById<MaterialButton>(R.id.btnSaveTrip)
            saveBtn?.let { com.d_drostes_apps.placestracker.utils.SaveButton.toLoading(it, getString(R.string.action_saving)) }
            com.d_drostes_apps.placestracker.utils.Feedback.confirm(saveBtn ?: inputTitle)

            lifecycleScope.launch {
                // Ohne Standortfreigabe darf kein Tracking gestartet werden —
                // der Service wuerde sonst mit einer SecurityException abstuerzen.
                val wantsTracking = switchAutoTrip.isChecked
                val canTrack = hasLocationPermission()
                if (wantsTracking && !canTrack) {
                    Toast.makeText(requireContext(), R.string.err_location_permission, Toast.LENGTH_LONG).show()
                }
                val isTrackingNow = wantsTracking && canTrack
                // Übergangs-Automation: Tracking nur starten, wenn die Reise nicht schon vorbei ist
                val trackingAllowed = tripEndDate == null || tripEndDate!! >= System.currentTimeMillis()

                if (isTrackingNow && trackingAllowed) {
                    tripDao.deactivateAllTracking()
                }

                val trip = Trip(
                    id = if (editingTripId != -1) editingTripId else 0,
                    title = title,
                    notes = if (notes.isBlank()) null else notes,
                    date = tripStartDate.timeInMillis,
                    endDate = tripEndDate,
                    coverImage = tripCoverImagePath,
                    defaultTransportMode = selectedDefaultTransportMode,
                    isTrackingActive = isTrackingNow && trackingAllowed,
                    isAutoTrip = isTrackingNow && trackingAllowed,
                    rating = ratingBar.rating,
                    people = selectedPeople.toList(),
                    isPublic = false
                )
                
                val finalTripId = if (editingTripId != -1) {
                    tripDao.updateTrip(trip)
                    editingTripId
                } else {
                    tripDao.insertTrip(trip).toInt()
                }
                
                if (isTrackingNow && trackingAllowed) {
                    val intent = Intent(requireContext(), TrackingService::class.java).apply {
                        action = TrackingService.ACTION_START_TRACKING
                        putExtra(TrackingService.EXTRA_TRIP_ID, finalTripId)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        requireContext().startForegroundService(intent)
                    } else {
                        requireContext().startService(intent)
                    }
                } else if (editingTripId != -1 && loadedTripWasTracking) {
                    // Nur stoppen, wenn DIESE Reise vorher getrackt wurde —
                    // sonst wuerde das Speichern einer anderen Reise das laufende
                    // Tracking eines dritten Trips beenden.
                    val intent = Intent(requireContext(), TrackingService::class.java).apply {
                        action = TrackingService.ACTION_STOP_TRACKING
                    }
                    requireContext().stopService(intent)
                    tripDao.updateTrackingStatus(finalTripId, false)
                }
                
                // Stopps:
                //  - Neue Reise: Entwurfs-Stopps (tripId = -1) als Kopien uebernehmen
                //    und die Originale entfernen.
                //  - Bestehende Reise: NICHTS loeschen/neu einfuegen. Stopps wurden
                //    bereits mit der echten tripId angelegt bzw. geloescht — ein
                //    Delete+Reinsert wuerde bei unvollstaendig geladener Liste
                //    Stopps vernichten und alle IDs neu vergeben.
                if (editingTripId == -1) {
                    // Quelle der Wahrheit ist die DB: Entwurfs-Stopps koennen
                    // schneller gespeichert sein als die In-Memory-Liste sie
                    // nachzieht (z. B. Save direkt nach "Stopp hinzufuegen").
                    val draftStops = tripDao.getStopsForTripSync(-1)
                    draftStops.forEach { stop ->
                        tripDao.insertStop(stop.copy(id = 0, tripId = finalTripId))
                    }
                    tripDao.deleteStopsForTrip(-1)
                }

                saveBtn?.let {
                    com.d_drostes_apps.placestracker.utils.SaveButton.toIdle(it, getString(R.string.action_saved))
                }

                // Nach dem Speichern IMMER zurueck ins Dashboard und dort das
                // Trip-Detail oeffnen — einheitlich fuer Neu-Anlegen und Bearbeiten.
                // Frueher landete man im Fullscreen-Detail (dessen Sheet nicht sauber
                // ziehbar war) bzw. blieb bei "Stopp hinzufuegen" im Editor haengen.
                returnToTripDetail(finalTripId)
            }
        }
    }

    private fun setupDefaultTransportSelector() {
        val density = resources.displayMetrics.density
        val primary = com.google.android.material.color.MaterialColors.getColor(
            containerDefaultTransport, androidx.appcompat.R.attr.colorPrimary, android.graphics.Color.parseColor("#FF7A45")
        )
        val onPrimary = com.google.android.material.color.MaterialColors.getColor(
            containerDefaultTransport, com.google.android.material.R.attr.colorOnPrimary, android.graphics.Color.BLACK
        )
        val surfaceVar = com.google.android.material.color.MaterialColors.getColor(
            containerDefaultTransport, com.google.android.material.R.attr.colorSurfaceVariant, android.graphics.Color.parseColor("#2A2D33")
        )
        val onSurfaceVar = com.google.android.material.color.MaterialColors.getColor(
            containerDefaultTransport, com.google.android.material.R.attr.colorOnSurfaceVariant, android.graphics.Color.LTGRAY
        )
        containerDefaultTransport.removeAllViews()
        TransportModes.options.forEach { option ->
            val btn = android.widget.ImageButton(requireContext()).apply {
                val size = (48 * density).toInt()
                layoutParams = android.widget.LinearLayout.LayoutParams(size, size).apply {
                    marginStart = (4 * density).toInt()
                    marginEnd = (4 * density).toInt()
                }
                setImageResource(option.iconRes)
                background = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.bg_transport_circle)?.mutate()
                contentDescription = getString(option.labelRes)
                tag = option.key
                setOnClickListener { clicked ->
                    selectedDefaultTransportMode = if (selectedDefaultTransportMode == option.key) null else option.key
                    renderDefaultTransportSelector()
                    markDirty()
                    com.d_drostes_apps.placestracker.utils.Feedback.tick(clicked)
                    com.d_drostes_apps.placestracker.utils.MicroInteractions.popIn(clicked, 90)
                }
            }
            // Referenzen fuer das Einfaerben merken
            btn.setTag(R.id.llDefaultTransportModes, Triple(primary, onPrimary, Pair(surfaceVar, onSurfaceVar)))
            containerDefaultTransport.addView(btn)
        }
        renderDefaultTransportSelector()
    }

    private fun renderDefaultTransportSelector() {
        if (!::containerDefaultTransport.isInitialized) return
        val density = resources.displayMetrics.density
        for (i in 0 until containerDefaultTransport.childCount) {
            val child = containerDefaultTransport.getChildAt(i) as? android.widget.ImageButton ?: continue
            val colors = child.getTag(R.id.llDefaultTransportModes) as? Triple<Int, Int, Pair<Int, Int>> ?: continue
            val (primary, onPrimary, surfacePair) = colors
            val (surfaceVar, onSurfaceVar) = surfacePair
            val selected = child.tag == selectedDefaultTransportMode
            val states = android.content.res.ColorStateList.valueOf(if (selected) primary else surfaceVar)
            child.backgroundTintList = states
            child.imageTintList = android.content.res.ColorStateList.valueOf(if (selected) onPrimary else onSurfaceVar)
            child.elevation = if (selected) 5f * density else 0f
            child.scaleX = if (selected) 1f else 0.94f
            child.scaleY = if (selected) 1f else 0.94f
        }
    }

    private fun updateStartDateDisplay() {
        val sdf = SimpleDateFormat("dd. MMMM yyyy", Locale.getDefault())
        tvStartDateDisplay.text = sdf.format(tripStartDate.time)
    }

    private fun updateEndDateDisplay() {
        if (tripEndDate == null) {
            tvEndDateDisplay.text = getString(R.string.trip_end_open)
            tvEndDateDisplay.setTextColor(android.content.res.ColorStateList.valueOf(0xB3FFFFFF.toInt()).defaultColor)
            ivEndDateIcon.setImageResource(R.drawable.ic_add)
        } else {
            val sdf = SimpleDateFormat("dd. MMMM yyyy", Locale.getDefault())
            tvEndDateDisplay.text = sdf.format(Date(tripEndDate!!))
            tvEndDateDisplay.setTextColor(0xFFFFFFFF.toInt())
            ivEndDateIcon.setImageResource(R.drawable.ic_calendar)
        }
    }

    /** Zentraler_dirty-Flag: jede Nutzerinteraktion ruft das hier. */
    private fun markDirty() { isDirty = true }

    /** Grobe ODER feine Freigabe — mehr braucht die Fused-Location-API nicht. */
    private fun hasLocationPermission(): Boolean {
        val ctx = context ?: return false
        return ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private fun setupDirtyTracking(inputTitle: android.widget.EditText, inputNotes: android.widget.EditText, switchAutoTrip: TravelTrackingToggleView) {
        inputTitle.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { markDirty() }
        })
        inputNotes.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { markDirty() }
        })
        switchAutoTrip.setOnCheckedChangeListener { markDirty() }
        ratingBar.setOnRatingBarChangeListener { _, _, _ -> markDirty() }
    }

    /**
     * Back im Editor: bei ungespeicherten Aenderungen nachfragen.
     * Bei einer BESTEHENDEN Reise fuehrt Back immer zurueck in deren
     * Detailansicht (nicht auf die nackte Feed-Liste) — konsistent mit dem
     * Speichern. Nur beim Neu-Anlegen geht es direkt ins Dashboard.
     */
    private fun handleBackPressed() {
        if (isDirty) {
            androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.CustomAlertDialog)
                .setTitle(getString(R.string.unsaved_changes_title))
                .setMessage(getString(R.string.unsaved_changes_message))
                .setPositiveButton(getString(R.string.discard)) { _, _ -> leaveEditor() }
                .setNegativeButton(getString(R.string.keep_editing), null)
                .show()
        } else {
            leaveEditor()
        }
    }

    /** Verlässt den Editor: bestehende Reise -> Detail, neue Reise -> Dashboard. */
    private fun leaveEditor() {
        if (editingTripId != -1) {
            returnToTripDetail(editingTripId)
        } else {
            findNavController().navigateUp()
        }
    }

    /**
     * Zurueck ins Dashboard und dort das Trip-Detail oeffnen.
     * Das Fragment-Result wird VOR dem Pop gesetzt, damit der Feed es beim
     * naechsten ON_START genau einmal empfaengt (kein Doppel-Oeffnen).
     */
    private fun returnToTripDetail(tripId: Int) {
        if (tripId <= 0) { findNavController().navigateUp(); return }
        parentFragmentManager.setFragmentResult(
            com.d_drostes_apps.placestracker.ui.feed.FeedFragment.RESULT_OPEN_DETAIL,
            com.d_drostes_apps.placestracker.ui.feed.FeedFragment.resultForTrip(tripId)
        )
        val nav = findNavController()
        if (!nav.popBackStack(R.id.feedFragment, false)) {
            // Kein Feed im Stack (z. B. Deep-Link): normal zum Dashboard navigieren.
            com.d_drostes_apps.placestracker.utils.BackNavigation.toDashboard(nav)
        }
    }

    /** Loescht die bearbeitete Reise nach Bestaetigung und kehrt ins Dashboard zurueck. */
    private fun confirmDeleteTrip() {
        if (editingTripId == -1) return
        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.CustomAlertDialog)
            .setTitle(R.string.trip_delete_confirm_title)
            .setMessage(R.string.trip_delete_confirm_msg)
            .setPositiveButton(R.string.delete) { _, _ ->
                lifecycleScope.launch {
                    val app = requireActivity().application as PlacesApplication
                    val tripDao = app.database.tripDao()
                    val trip = tripDao.getTripById(editingTripId)
                    tripDao.deleteStopsForTrip(editingTripId)
                    tripDao.deleteLocationsForTrip(editingTripId)
                    trip?.let { tripDao.deleteTrip(it) }
                    if (loadedTripWasTracking) {
                        val intent = Intent(requireContext(), TrackingService::class.java).apply {
                            action = TrackingService.ACTION_STOP_TRACKING
                        }
                        requireContext().stopService(intent)
                    }
                    isDirty = false
                    parentFragmentManager.setFragmentResult(
                        com.d_drostes_apps.placestracker.ui.feed.FeedFragment.RESULT_CLOSE_DETAIL,
                        Bundle()
                    )
                    val nav = findNavController()
                    if (!nav.popBackStack(R.id.feedFragment, false)) {
                        com.d_drostes_apps.placestracker.utils.BackNavigation.toDashboard(nav)
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun updateAdapterItems() {
        val items = mutableListOf<TripItem>()

        if (stops.isNotEmpty()) {
            items.add(TripItem.MiniStopExpand(stopsExpanded, stops.size, "stops"))
        }

        if (stopsExpanded) {
            stops.forEachIndexed { index, stop ->
                items.add(TripItem.Stop(stop))
                if (index < stops.size - 1) {
                    items.add(TripItem.Transport(stop.id, stops[index+1].id, stops[index+1].transportMode))
                }
            }
        }

        adapter.updateItems(items)
    }

    private fun zoomToStop(index: Int) {
        // Karten-Preview im Editor entfernt — Funktion bewusst deaktiviert
    }

    /*
    private fun updateTripMap() {
        lifecycleScope.launch {
            val tripDao = (requireActivity().application as PlacesApplication).database.tripDao()
            val locations = tripDao.getLocationsForTrip(editingTripId).first().filter { !it.isConvertedToStop }
            
            val points = (stops.map { true to it.location } + locations.map { false to "${it.latitude},${it.longitude}" })
                .mapNotNull { (isStop, loc) -> 
                    loc?.split(",")?.let { coords ->
                        if (coords.size == 2) {
                            val lat = coords[0].toDouble()
                            val lon = coords[1].toDouble()
                            mapOf("lat" to lat, "lon" to lon, "isMini" to !isStop)
                        } else null
                    }
                }
            
            if (points.isNotEmpty()) {
                view?.findViewById<View>(R.id.tripMapPreview)?.parent?.let { (it as View).visibility = View.VISIBLE }
                val json = com.google.gson.Gson().toJson(points)
                mapWebView.evaluateJavascript("javascript:if(window.setTripPath) window.setTripPath($json);", null)
            }
        }
    }

     */

    @SuppressLint("ClickableViewAccessibility")
    private fun showAddStopDialog(
        existingStop: TripStop? = null,
        initialLat: Double? = null,
        initialLon: Double? = null,
        initialTime: Long? = null,
        miniStopIdToDelete: Long = -1L,
        returnToTripOnCancel: Boolean = false
    ) {
        val dialog = Dialog(requireContext(), R.style.Theme_PlacesTracker)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_add_trip_stop)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        // Stopp-Editor auf Edge-to-Edge-Geraeten unterhalb der Statusleiste halten
        val editorScroll = dialog.findViewById<View>(R.id.stopEditorScroll)
        val editorHeader = dialog.findViewById<View>(R.id.stopEditorHeader)
        val baseScrollTop = (92 * resources.displayMetrics.density).toInt()
        val baseHeaderTop = (10 * resources.displayMetrics.density).toInt()
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(dialog.findViewById(R.id.stopEditorRoot)) { _, insets ->
            val topInset = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).top
            editorScroll?.setPadding(
                editorScroll.paddingLeft,
                baseScrollTop + topInset,
                editorScroll.paddingRight,
                editorScroll.paddingBottom
            )
            editorHeader?.setPadding(
                editorHeader.paddingLeft,
                baseHeaderTop + topInset,
                editorHeader.paddingRight,
                editorHeader.paddingBottom
            )
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(dialog.findViewById(R.id.stopEditorRoot))

        val inputStopTitle = dialog.findViewById<android.widget.EditText>(R.id.inputStopTitle)
        val inputStopNotes = dialog.findViewById<android.widget.EditText>(R.id.inputStopNotes)
        val tvDate = dialog.findViewById<TextView>(R.id.tvStopDateDisplay)
        val tvTime = dialog.findViewById<TextView>(R.id.tvStopTimeDisplay)
        val tvCoords = dialog.findViewById<TextView>(R.id.tvStopCoordinates)
        val btnLocation = dialog.findViewById<View>(R.id.btnStopLocation)
        val cardDate = dialog.findViewById<View>(R.id.cardStopDateEditor)
        val cardTime = dialog.findViewById<View>(R.id.cardStopTimeEditor)
        val btnConfirm = dialog.findViewById<MaterialButton>(R.id.btnConfirmStop)
        val btnDelete = dialog.findViewById<MaterialButton>(R.id.btnDeleteStop)
        val btnBack = dialog.findViewById<View>(R.id.btnBackToTrip)
        val rvMedia = dialog.findViewById<RecyclerView>(R.id.rvStopMedia)
        val webView = dialog.findViewById<WebView>(R.id.stopCesiumWebView)
        val cardMap = dialog.findViewById<View>(R.id.cardStopPreviewMap)

        val tempMediaFiles = mutableListOf<String>()
        val selectedDate = Calendar.getInstance()
        var selectedLocation: String? = null
        var selectedCoverImage: String? = null

        if (initialLat != null && initialLon != null) {
            selectedLocation = "$initialLat,$initialLon"
            tvCoords.text = String.format(Locale.getDefault(), "Lat: %.4f, Lon: %.4f", initialLat, initialLon)
            cardMap.visibility = View.VISIBLE
        }
        if (initialTime != null) {
            selectedDate.timeInMillis = initialTime
            tvDate.text = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(initialTime)
            tvTime.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(initialTime)
        }
        // Mini-Stopp -> Stopp: sinnvoller Titel vorbelegt, damit Speichern direkt
        // moeglich ist (Titel bleibt editierbar).
        if (existingStop == null && miniStopIdToDelete != -1L) {
            inputStopTitle.setText(getString(R.string.default_stop_title))
        }

        setupCesiumWebView(webView, selectedLocation ?: existingStop?.location) { lat, lon ->
            selectedLocation = "$lat,$lon"
            tvCoords.text = String.format(Locale.getDefault(), "Lat: %.4f, Lon: %.4f", lat, lon)
            cardMap.visibility = View.VISIBLE
            val base64 = GlobeUtils.getBase64Thumbnail(selectedCoverImage)
            webView.evaluateJavascript("javascript:if(window.setLocation) window.setLocation($lat, $lon, '${base64 ?: ""}', false);", null)
        }

        webView.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> v.parent.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP -> v.parent.requestDisallowInterceptTouchEvent(false)
            }
            false
        }

        existingStop?.let {
            dialog.findViewById<TextView>(R.id.tvStopEditorHeadline)?.text = getString(R.string.stop_editor_edit_headline)
            inputStopTitle.setText(it.title)
            inputStopNotes.setText(it.notes)
            selectedDate.timeInMillis = it.date
            tvDate.text = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(it.date)
            tvTime.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(it.date)
            selectedLocation = it.location
            tempMediaFiles.addAll(it.media)
            selectedCoverImage = it.coverImage
            btnConfirm.text = getString(R.string.save)
            btnDelete.visibility = View.VISIBLE
            
            if (!it.location.isNullOrBlank()) {
                val coords = it.location.split(",")
                if (coords.size == 2) {
                    tvCoords.text = String.format(Locale.getDefault(), "Lat: %.4f, Lon: %.4f", coords[0].toDouble(), coords[1].toDouble())
                    cardMap.visibility = View.VISIBLE
                }
            }
        }

        btnBack.setOnClickListener { dialog.dismiss() }

        var stopSaved = false
        // Abbruch (Zurueck / Dialog schliessen): nichts aendern und sauber zum
        // Reise-Detail zurueckkehren, statt im Reise-Editor haengen zu bleiben.
        dialog.setOnDismissListener {
            if (!stopSaved && returnToTripOnCancel && isAdded && editingTripId != -1 && !isDirty) {
                returnToTripDetail(editingTripId)
            }
        }

        val mediaAdapter = MediaAdapter(
            tempMediaFiles, 
            selectedCoverImage, 
            onAddClick = {
                currentMediaList = tempMediaFiles
                stopMediaPicker.launch(arrayOf("image/*", "video/*"))
                currentMediaAdapter = rvMedia.adapter as? MediaAdapter
            },
            onMediaClick = { path ->
                showMediaOptionsForStop(path, tempMediaFiles, rvMedia.adapter as MediaAdapter, { lat, lon ->
                    selectedLocation = "$lat,$lon"
                    tvCoords.text = String.format(Locale.getDefault(), "Lat: %.4f, Lon: %.4f", lat, lon)
                    cardMap.visibility = View.VISIBLE
                    val base64 = GlobeUtils.getBase64Thumbnail(selectedCoverImage)
                    webView.evaluateJavascript("javascript:if(window.setLocation) window.setLocation($lat, $lon, '${base64 ?: ""}', true);", null)
                }, { date ->
                    selectedDate.time = date
                    tvDate.text = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(selectedDate.time)
                    tvTime.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(selectedDate.time)
                }, { cover ->
                    selectedCoverImage = cover
                })
            },
            onRemove = { path ->
                tempMediaFiles.remove(path)
                if (selectedCoverImage == path) selectedCoverImage = tempMediaFiles.firstOrNull()
                rvMedia.adapter?.notifyDataSetChanged()
            },
            onSetCover = { path ->
                selectedCoverImage = path
            }
        )

        rvMedia.layoutManager = GridLayoutManager(requireContext(), 4)
        rvMedia.adapter = mediaAdapter
        currentMediaAdapter = mediaAdapter

        fun pickDate() {
            com.d_drostes_apps.placestracker.utils.DatePickerHelper.show(this, selectedDate, getString(R.string.date_picker_title)) { y, m, d ->
                selectedDate.set(y, m, d)
                tvDate.text = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(selectedDate.time)
            }
        }
        fun pickTime() {
            TimePickerDialog(requireContext(), { _, h, m ->
                selectedDate.set(Calendar.HOUR_OF_DAY, h)
                selectedDate.set(Calendar.MINUTE, m)
                tvTime.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(selectedDate.time)
            }, selectedDate.get(Calendar.HOUR_OF_DAY), selectedDate.get(Calendar.MINUTE), true).show()
        }

        // Ganze Karte antippbar (nicht nur das kleine Icon) — grosszuegige Touch-Ziele.
        cardDate.setOnClickListener { pickDate() }
        cardTime.setOnClickListener { pickTime() }
        dialog.findViewById<View>(R.id.ivStopCalendar).setOnClickListener { pickDate() }
        dialog.findViewById<View>(R.id.ivStopTime).setOnClickListener { pickTime() }

        btnLocation.setOnClickListener {
            LocationPickerDialog { lat, lon ->
                selectedLocation = "$lat,$lon"
                tvCoords.text = String.format(Locale.getDefault(), "Lat: %.4f, Lon: %.4f", lat, lon)
                cardMap.visibility = View.VISIBLE
                val base64 = GlobeUtils.getBase64Thumbnail(selectedCoverImage)
                webView.evaluateJavascript("javascript:if(window.setLocation) window.setLocation($lat, $lon, '${base64 ?: ""}', true);", null)
            }.show(parentFragmentManager, "StopLocation")
        }

        btnDelete.setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.stop_delete_confirm_title)
                .setMessage(R.string.stop_delete_confirm_msg)
                .setPositiveButton(R.string.delete) { _, _ ->
                    lifecycleScope.launch {
                        val tripDao = (requireActivity().application as PlacesApplication).database.tripDao()
                        existingStop?.let { tripDao.deleteStop(it) }
                        
                        val dbStops = tripDao.getStopsForTrip(editingTripId).first()
                        stops.clear()
                        stops.addAll(dbStops)
                        updateAdapterItems()
                       // updateTripMap()
                        val backToTrip = returnToTripOnCancel && editingTripId != -1 && !isDirty
                        stopSaved = true
                        dialog.dismiss()
                        if (backToTrip) returnToTripDetail(editingTripId)
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        btnConfirm.setOnClickListener {
            val titleStr = inputStopTitle.text.toString()
            val notesStr = inputStopNotes.text.toString()
            if (titleStr.isBlank()) {
                // Inline-Feedback: Shake + Haptik direkt am Titelfeld
                com.d_drostes_apps.placestracker.utils.Feedback.reject(inputStopTitle)
                com.d_drostes_apps.placestracker.utils.Feedback.shake(inputStopTitle)
                Toast.makeText(requireContext(), getString(R.string.err_stop_title_needed), Toast.LENGTH_SHORT).show()
                inputStopTitle.requestFocus()
                return@setOnClickListener
            }

            // Doppel-Save-Schutz + sichtbarer Ladezustand
            com.d_drostes_apps.placestracker.utils.SaveButton.toLoading(btnConfirm, getString(R.string.action_saving))
            com.d_drostes_apps.placestracker.utils.Feedback.confirm(btnConfirm)
            lifecycleScope.launch {
                val newStop = TripStop(
                    id = existingStop?.id ?: 0,
                    tripId = editingTripId,
                    title = titleStr,
                    notes = if (notesStr.isBlank()) null else notesStr,
                    date = selectedDate.timeInMillis,
                    location = selectedLocation,
                    media = tempMediaFiles.toList(),
                    coverImage = selectedCoverImage ?: tempMediaFiles.firstOrNull(),
                    transportMode = existingStop?.transportMode
                )
                
                val tripDao = (requireActivity().application as PlacesApplication).database.tripDao()
                tripDao.insertStop(newStop)
                
                if (miniStopIdToDelete != -1L) {
                    tripDao.deleteLocationById(miniStopIdToDelete)
                }

                val dbStops = tripDao.getStopsForTrip(editingTripId).first()
                stops.clear()
                stops.addAll(dbStops)
                updateAdapterItems()
               // updateTripMap()
                com.d_drostes_apps.placestracker.utils.SaveButton.toIdle(btnConfirm, getString(R.string.action_saved))
                // Bei einer bestehenden Reise zurueck zum Trip-Detail — genau wie
                // nach dem Speichern des Trips. Bei einem NEUEN Trip bleiben wir im
                // Editor, sonst ginge die ungespeicherte Reise verloren.
                val returnToDetail = editingTripId != -1 && !isDirty
                stopSaved = true
                dialog.dismiss()

                Toast.makeText(requireContext(), getString(R.string.stop_saved), Toast.LENGTH_SHORT).show()
                if (returnToDetail) returnToTripDetail(editingTripId)
            }
        }
        dialog.show()
    }

    private fun setupCesiumWebView(webView: WebView, initialLocation: String?, onLocationPicked: ((Double, Double) -> Unit)? = null) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = true
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun checkAndMarkSpun(): Boolean = GlobeUtils.checkAndMarkSpun()

            @JavascriptInterface
            fun onLocationPicked(lat: Double, lon: Double) {
                webView.post {
                    onLocationPicked?.invoke(lat, lon)
                }
            }
        }, "Android")
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                webView.evaluateJavascript("javascript:if(window.setEditorMode) window.setEditorMode(true);", null)
                if (onLocationPicked != null) {
                    webView.evaluateJavascript("javascript:if(window.setPickerMode) window.setPickerMode(true);", null)
                }
                initialLocation?.split(",")?.let { coords ->
                    if (coords.size == 2) {
                        val base64 = GlobeUtils.getBase64Thumbnail(null) // Or get from existing if editing
                        webView.evaluateJavascript("javascript:if(window.setLocation) window.setLocation(${coords[0]}, ${coords[1]}, '${base64 ?: ""}');", null)
                    }
                    //if (webView == mapWebView) {
                    //    updateTripMap()
                    //}
                }
            }
        }
        val html = requireContext().assets.open("cesium_globe.html").bufferedReader().use { it.readText() }
        webView.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
    }

    private fun showMediaOptionsForStop(path: String, media: MutableList<String>, adapter: MediaAdapter, onLocation: (Double, Double) -> Unit, onDate: (Date) -> Unit, onCover: (String) -> Unit) {
        val options = arrayOf("Als Titelbild festlegen", "Datum & Standort aus EXIF laden", "Löschen")
        AlertDialog.Builder(requireContext())
            .setItems(options) { _, which ->
                when (which) {
                    0 -> onCover(path)
                    1 -> {
                        try {
                            val exif = ExifInterface(path)
                            val latLong = FloatArray(2)
                            if (exif.getLatLong(latLong)) {
                                onLocation(latLong[0].toDouble(), latLong[1].toDouble())
                            }
                            val dateStr = exif.getAttribute(ExifInterface.TAG_DATETIME)
                            if (dateStr != null) {
                                val sdf = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.getDefault())
                                sdf.parse(dateStr)?.let { onDate(it) }
                            }
                        } catch (e: Exception) {}
                    }
                    2 -> {
                        media.remove(path)
                        adapter.notifyDataSetChanged()
                    }
                }
            }.show()
    }

    private fun setupPeopleAutocomplete() {
        lifecycleScope.launch {
            val app = requireActivity().application as PlacesApplication
            val allPeopleRaw = app.database.entryDao().getAllPeopleRaw()
            val allPeople = allPeopleRaw.flatMap { it.split(",") }.filter { it.isNotBlank() }.map { it.trim() }.distinct()

            val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, allPeople)
            etPeople.setAdapter(adapter)

            etPeople.setOnItemClickListener { parent, _, position, _ ->
                val person = parent.getItemAtPosition(position) as String
                addPersonChip(person)
                etPeople.setText("")
            }

            etPeople.setOnEditorActionListener { _, _, _ ->
                val person = etPeople.text.toString().trim()
                if (person.isNotEmpty()) {
                    addPersonChip(person)
                    etPeople.setText("")
                }
                true
            }
        }
    }

    private fun addPersonChip(name: String) {
        if (selectedPeople.contains(name)) return
        selectedPeople.add(name)

        val chip = Chip(requireContext()).apply {
            text = name
            isCloseIconVisible = true
            setOnCloseIconClickListener {
                selectedPeople.remove(name)
                chipGroupPeople.removeView(this)
            }
        }

        chipGroupPeople.addView(chip)
    }

    private fun copyToInternalStorage(uri: Uri): File {
        val inputStream = requireContext().contentResolver.openInputStream(uri)
        val file = File(requireContext().filesDir, "media_${System.currentTimeMillis()}.${MimeTypeMap.getSingleton().getExtensionFromMimeType(requireContext().contentResolver.getType(uri))}")
        val outputStream = FileOutputStream(file)
        inputStream?.copyTo(outputStream)
        inputStream?.close()
        outputStream.close()
        return file
    }
}
