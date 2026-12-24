package com.d_drostes_apps.placestracker.ui.newentry

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.net.Uri
import android.os.Bundle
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
import androidx.core.widget.NestedScrollView
import androidx.exifinterface.media.ExifInterface
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.d_drostes_apps.placestracker.PlacesApplication
import com.d_drostes_apps.placestracker.R
import com.d_drostes_apps.placestracker.data.Entry
import com.d_drostes_apps.placestracker.ui.themes.newentry.MediaAdapter
import com.d_drostes_apps.placestracker.utils.Feedback
import com.d_drostes_apps.placestracker.utils.SaveButton
import com.d_drostes_apps.placestracker.utils.GlobeUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

class NewEntryFragment : Fragment(R.layout.fragment_new_entry) {

    private lateinit var recycler: RecyclerView
    private lateinit var mediaAdapter: MediaAdapter
    private val mediaFiles = mutableListOf<String>()

    private var selectedDate: Calendar = Calendar.getInstance()
    private var isTimeSet: Boolean = false
    private var isDirty: Boolean = false
    private var selectedLocation: Pair<Double, Double>? = null
    private var selectedCoverImage: String? = null
    private var editingEntryId: Int = -1
    private var isMapFullscreen = false
    private var insetsTopPx: Int = 0

    private lateinit var tvDateDisplay: TextView
    private lateinit var tvTimeDisplay: TextView
    private lateinit var tvCoordinates: TextView
    private lateinit var mapboxWebView: WebView
    private lateinit var cardMap: MaterialCardView
    //private lateinit var switchPublic: SwitchMaterial
    private lateinit var inputTitle: android.widget.EditText
    private lateinit var inputNotes: android.widget.EditText
    private lateinit var scrollView: NestedScrollView
    private lateinit var etPeople: android.widget.AutoCompleteTextView
    private lateinit var chipGroupPeople: com.google.android.material.chip.ChipGroup
    private val selectedPeople = mutableSetOf<String>()

    val mediaPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            val file = copyToInternalStorage(uri)
            mediaFiles.add(file.absolutePath)
            if (selectedCoverImage == null) {
                selectedCoverImage = file.absolutePath
            }
        }
        mediaAdapter.updateCoverImage(selectedCoverImage)
        mediaAdapter.notifyDataSetChanged()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        editingEntryId = arguments?.getInt("entryId") ?: -1
        val repository = (requireActivity().application as PlacesApplication).repository

        inputTitle = view.findViewById(R.id.inputTitle)
        inputNotes = view.findViewById(R.id.inputNotes)
        scrollView = view.findViewById(R.id.newEntryScrollView)

        // keyboard‑aware auto scroll so focused field stays visible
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
        etPeople = view.findViewById(R.id.etExperiencePeople)
        chipGroupPeople = view.findViewById(R.id.chipGroupExperiencePeople)

        lifecycleScope.launch {
            val names = mutableSetOf<String>()
            repository.allEntries.first().forEach { names.addAll(it.people) }
            val adapter = android.widget.ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, names.toList())
            etPeople.setAdapter(adapter)
        }
        //switchPublic = view.findViewById(R.id.switchPublic)
        val btnBack = view.findViewById<ImageButton>(R.id.btnBack)
        val btnLocation = view.findViewById<View>(R.id.btnLocation)
        val btnSave = view.findViewById<MaterialButton>(R.id.btnSave)
        val btnFullscreen = view.findViewById<ImageButton>(R.id.btnFullscreenMap)

        btnBack.setOnClickListener {
            handleBackPressed()
        }

        // Mehr Abstand zum oberen Bildschirmrand (Statusleiste / Notch einrechnen)
        val contentView = view.findViewById<View>(R.id.newEntryContent)
        val baseTop = (24 * resources.displayMetrics.density).toInt()
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            insetsTopPx = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).top
            contentView.setPadding(
                contentView.paddingLeft,
                baseTop + insetsTopPx,
                contentView.paddingRight,
                contentView.paddingBottom
            )
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(view)
        view.findViewById<View>(R.id.btnDeleteEntry).setOnClickListener { confirmDeleteEntry() }
        // Dirty-Erkennung: Änderungen im Entry-Editor tracken
        inputTitle.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { isDirty = true }
        })
        inputNotes.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { isDirty = true }
        })

        // System-Back: ungespeicherte Änderungen nicht still verwerfen
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { handleBackPressed() }
        })

        // Dirty zurücksetzen, wenn ein Entry geladen wurde (Laden feuert die TextWatcher)
        // (direkt nach dem Lade-Block unten via isDirtyFlag[0] = false)

        tvCoordinates = view.findViewById(R.id.tvCoordinates)
        
        tvDateDisplay = view.findViewById(R.id.tvDateDisplay)
        tvTimeDisplay = view.findViewById(R.id.tvTimeDisplay)

        cardMap = view.findViewById(R.id.cardNewEntryMap)
        mapboxWebView = view.findViewById(R.id.newEntryCesiumWebView)
        setupMapboxWebView()

        updateDateDisplay()
        updateTimeDisplay()

        btnFullscreen.setOnClickListener { toggleFullscreen(btnFullscreen) }

        recycler = view.findViewById(R.id.mediaRecycler)
        recycler.layoutManager = GridLayoutManager(requireContext(), 4)
        
        mediaAdapter = MediaAdapter(
            mediaPaths = mediaFiles,
            coverImagePath = selectedCoverImage,
            onAddClick = { mediaPicker.launch(arrayOf("image/*", "video/*")) },
            onMediaClick = { path -> showMediaOptions(path) },
            onRemove = { removed -> removeMedia(removed) },
            onSetCover = { path -> setAsCover(path) }
        )
        recycler.adapter = mediaAdapter

        if (editingEntryId != -1) {
            lifecycleScope.launch {
                val entry = (requireActivity().application as PlacesApplication).database.entryDao().getEntryById(editingEntryId)
                entry?.let {
                    inputTitle.setText(it.title)
                    inputNotes.setText(it.notes)
                    //switchPublic.isChecked = it.isPublic
                    selectedDate.timeInMillis = it.date
                    // EXIF-/Eintrags-Uhrzeit unverändert übernehmen (nicht auf 00:00 nullen)
                    val cal = Calendar.getInstance().apply { timeInMillis = it.date }
                    isTimeSet = cal.get(Calendar.HOUR_OF_DAY) != 0 || cal.get(Calendar.MINUTE) != 0
                    if (isTimeSet) {
                        updateTimeDisplay()
                    }
                    selectedCoverImage = it.coverImage
                    updateDateDisplay()
                    updateTimeDisplay()
                    
                    it.location?.split(",")?.let { coords ->
                        if (coords.size == 2) {
                            val lat = coords[0].trim().toDoubleOrNull()
                            val lon = coords[1].trim().toDoubleOrNull()
                            if (lat != null && lon != null) {
                                selectedLocation = lat to lon
                                tvCoordinates.text = String.format(Locale.getDefault(), "Lat: %.4f, Lon: %.4f", lat, lon)
                                cardMap.visibility = View.VISIBLE
                                updateMapPreview()
                            }
                        }
                    }
                    
                    mediaFiles.clear()
                    mediaFiles.addAll(it.media)
                    mediaAdapter.updateCoverImage(selectedCoverImage)
                    mediaAdapter.notifyDataSetChanged()

                    btnSave.text = getString(R.string.action_save_changes)
                    view?.findViewById<View>(R.id.btnDeleteEntry)?.visibility = View.VISIBLE
                    // Laden feuert die TextWatcher → Dirty-Flag zurücksetzen
                    isDirty = false
                }
            }
        }

        view.findViewById<View>(R.id.cardDate).setOnClickListener {
            com.d_drostes_apps.placestracker.utils.DatePickerHelper.show(this, selectedDate, getString(R.string.date_picker_title)) { y, m, d ->
                selectedDate.set(Calendar.YEAR, y)
                selectedDate.set(Calendar.MONTH, m)
                selectedDate.set(Calendar.DAY_OF_MONTH, d)
                updateDateDisplay()
            }
        }

        view.findViewById<View>(R.id.cardTime).setOnClickListener {
            TimePickerDialog(requireContext(), { _, h, min ->
                selectedDate.set(Calendar.HOUR_OF_DAY, h)
                selectedDate.set(Calendar.MINUTE, min)
                isTimeSet = true
                updateTimeDisplay()
            }, selectedDate.get(Calendar.HOUR_OF_DAY), selectedDate.get(Calendar.MINUTE), false).show()
        }

        btnLocation.setOnClickListener {
            val dialog = LocationPickerDialog { lat, lon ->
                updateLocation(lat, lon)
            }
            dialog.show(parentFragmentManager, "LocationPicker")
        }

        // scroll when keyboard opens for people input
        etPeople.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                scrollView.post {
                    scrollView.smoothScrollTo(0, v.bottom)
                }
            }
        }

        // add person chips when pressing enter
        etPeople.setOnEditorActionListener { v, actionId, event ->
            val isEnter = event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER &&
                event.action == android.view.KeyEvent.ACTION_DOWN
            val isDone = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE

            if (isEnter || isDone) {
                val raw = v.text.toString().trim()
                if (raw.isEmpty()) return@setOnEditorActionListener true

                val name = raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }

                val exists = selectedPeople.any { it.equals(name, ignoreCase = true) }
                if (!exists) {
                    selectedPeople.add(name)

                    val chip = com.google.android.material.chip.Chip(requireContext())
                    chip.text = name
                    chip.isCloseIconVisible = true
                    chip.setOnCloseIconClickListener {
                        selectedPeople.removeIf { it.equals(name, ignoreCase = true) }
                        chipGroupPeople.removeView(chip)
                    }

                    chipGroupPeople.addView(chip)
                    etPeople.setText("")

                    scrollView.post { scrollView.smoothScrollTo(0, chip.bottom) }
                }

                return@setOnEditorActionListener true
            }

            false
        }

        btnSave.setOnClickListener {
            val title = inputTitle.text.toString()
            if (title.isBlank()) {
                // Inline-Feedback statt Toast: Shake + Haptik direkt am Feld
                Feedback.reject(inputTitle)
                Feedback.shake(inputTitle)
                Toast.makeText(requireContext(), getString(R.string.err_title_needed), Toast.LENGTH_SHORT).show()
                inputTitle.requestFocus()
                return@setOnClickListener
            }

            if (!isTimeSet) {
                selectedDate.set(Calendar.HOUR_OF_DAY, 0)
                selectedDate.set(Calendar.MINUTE, 0)
            }

            val wasEditing = editingEntryId != -1
            SaveButton.toLoading(btnSave, getString(R.string.action_saving))
            Feedback.confirm(btnSave)

            val entry = Entry(
                people = selectedPeople.toList(),
                id = if (editingEntryId != -1) editingEntryId else 0,
                title = title,
                date = selectedDate.timeInMillis,
                notes = inputNotes.text?.toString(),
                location = selectedLocation?.let { "${it.first},${it.second}" },
                media = mediaFiles.toList(),
                coverImage = selectedCoverImage ?: mediaFiles.firstOrNull(),
                isDraft = false,
                isPublic = false, //switchPublic.isChecked,
                entryType = "experience"
            )

            lifecycleScope.launch {
                repository.insert(entry)
                isDirty = false
                SaveButton.toIdle(btnSave, getString(R.string.action_saved))
                requireActivity().onBackPressedDispatcher.onBackPressed()
            }
        }
    }

    /** Back im Entry-Editor: bei ungespeicherten Änderungen nachfragen. */
    private fun handleBackPressed() {
        if (isDirty) {
            androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.CustomAlertDialog)
                .setTitle(getString(R.string.unsaved_changes_title))
                .setMessage(getString(R.string.unsaved_changes_message))
                .setPositiveButton(getString(R.string.discard)) { _, _ -> findNavController().navigateUp() }
                .setNegativeButton(getString(R.string.keep_editing), null)
                .show()
        } else {
            findNavController().navigateUp()
        }
    }

    /** Loescht das bearbeitete Erlebnis nach Bestaetigung und kehrt ins Dashboard zurueck. */
    private fun confirmDeleteEntry() {
        if (editingEntryId == -1) return
        androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.CustomAlertDialog)
            .setTitle(R.string.entry_delete_confirm_title)
            .setMessage(R.string.entry_delete_confirm_msg)
            .setPositiveButton(R.string.delete) { _, _ ->
                lifecycleScope.launch {
                    val app = requireActivity().application as PlacesApplication
                    val entry = app.database.entryDao().getEntryById(editingEntryId) ?: return@launch
                    app.repository.delete(entry)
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

    private fun toggleFullscreen(btn: ImageButton) {
        isMapFullscreen = !isMapFullscreen
        val nestedScrollView = view?.findViewById<NestedScrollView>(R.id.newEntryScrollView)
        val linearLayout = cardMap.parent as LinearLayout
        val btnSave = view?.findViewById<View>(R.id.btnSave)

        if (isMapFullscreen) {
            for (i in 0 until linearLayout.childCount) {
                val child = linearLayout.getChildAt(i)
                if (child != cardMap) child.visibility = View.GONE
            }
            btnSave?.visibility = View.GONE
            linearLayout.setPadding(0, 0, 0, 0)
            nestedScrollView?.isFillViewport = false
            
            val params = cardMap.layoutParams as LinearLayout.LayoutParams
            params.height = ViewGroup.LayoutParams.MATCH_PARENT
            params.setMargins(0, 0, 0, 0)
            cardMap.layoutParams = params
            btn.setImageResource(R.drawable.ic_fullscreen_exit)
        } else {
            for (i in 0 until linearLayout.childCount) {
                linearLayout.getChildAt(i).visibility = View.VISIBLE
            }
            btnSave?.visibility = View.VISIBLE
            val density = resources.displayMetrics.density
            linearLayout.setPadding(
                (20 * density).toInt(),
                (24 * density).toInt() + insetsTopPx,
                (20 * density).toInt(),
                0
            )
            nestedScrollView?.isFillViewport = false

            val params = cardMap.layoutParams as LinearLayout.LayoutParams
            params.height = (200 * resources.displayMetrics.density).toInt()
            params.setMargins(0, 0, 0, (32 * resources.displayMetrics.density).toInt())
            cardMap.layoutParams = params
            btn.setImageResource(R.drawable.ic_fullscreen)
        }
    }

    private fun setupMapboxWebView() {
        mapboxWebView.settings.apply {
            // JS MUSS aktiv sein — die Cesium-Globe-HTML rendert per WebGL/JS
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = true
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        mapboxWebView.addJavascriptInterface(object {
            @JavascriptInterface
            fun checkAndMarkSpun(): Boolean = GlobeUtils.checkAndMarkSpun()

            @JavascriptInterface
            fun onLocationPicked(lat: Double, lon: Double) {
                mapboxWebView.post { if (isAdded) updateLocation(lat, lon, fly = false) }
            }

            @JavascriptInterface
            fun onMarkerClicked(id: String) {}
        }, "Android")
        mapboxWebView.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> v.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
        mapboxWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        mapboxWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                view?.evaluateJavascript("javascript:if(window.setEditorMode) window.setEditorMode(true); if(window.setPickerMode) window.setPickerMode(true);", null)
                selectedLocation?.let { updateMapPreview() }
            }
        }
        val html = try { requireContext().assets.open("cesium_globe.html").bufferedReader().use { it.readText() } } catch (e: Exception) { "" }
        mapboxWebView.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
    }

    private fun updateLocation(lat: Double, lon: Double, fly: Boolean = true) {
        selectedLocation = lat to lon
        tvCoordinates.text = String.format(Locale.getDefault(), "Lat: %.4f, Lon: %.4f", lat, lon)
        cardMap.visibility = View.VISIBLE
        updateMapPreview(fly = fly)
    }

    private fun updateMapPreview(fly: Boolean = true) {
        lifecycleScope.launch {
            val base64 = withContext(Dispatchers.Default) {
                GlobeUtils.getBase64Thumbnail(selectedCoverImage)
            }
            selectedLocation?.let {
                mapboxWebView.evaluateJavascript("javascript:if(window.setLocation) window.setLocation(${it.first}, ${it.second}, '${base64 ?: ""}', $fly);", null)
            }
        }
    }

    private fun showMediaOptions(path: String) {
        val bottomSheet = BottomSheetDialog(requireContext())
        val view = layoutInflater.inflate(R.layout.dialog_media_options, null)
        bottomSheet.setContentView(view)

        val btnSetAsCover = view.findViewById<MaterialButton>(R.id.btnSetAsCover)
        val btnUseLocation = view.findViewById<MaterialButton>(R.id.btnUseImageLocation)
        val btnUseDateTime = view.findViewById<MaterialButton>(R.id.btnUseImageDateTime)
        val btnRemove = view.findViewById<MaterialButton>(R.id.btnRemoveMedia)

        val exif = try { ExifInterface(path) } catch (e: Exception) { null }
        val latLong = FloatArray(2)
        val hasLocation = exif?.getLatLong(latLong) ?: false
        val dateTimeString = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif?.getAttribute(ExifInterface.TAG_DATETIME)

        btnUseLocation.isEnabled = hasLocation
        btnUseLocation.alpha = if (hasLocation) 1.0f else 0.5f
        btnUseDateTime.isEnabled = dateTimeString != null
        btnUseDateTime.alpha = if (dateTimeString != null) 1.0f else 0.5f

        btnSetAsCover.setOnClickListener {
            setAsCover(path)
            bottomSheet.dismiss()
        }

        btnUseLocation.setOnClickListener {
            if (hasLocation) {
                updateLocation(latLong[0].toDouble(), latLong[1].toDouble())
            }
            bottomSheet.dismiss()
        }

        btnUseDateTime.setOnClickListener {
            dateTimeString?.let { dt ->
                try {
                    val sdf = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.getDefault())
                    sdf.parse(dt)?.let {
                        selectedDate.time = it
                        // EXIF liefert Datum UND Uhrzeit — beides übernehmen
                        isTimeSet = true
                        updateDateDisplay()
                        updateTimeDisplay()
                    }
                } catch (e: Exception) { }
            }
            bottomSheet.dismiss()
        }

        btnRemove.setOnClickListener {
            removeMedia(path)
            bottomSheet.dismiss()
        }

        bottomSheet.show()
    }

    private fun setAsCover(path: String) {
        selectedCoverImage = path
        mediaAdapter.updateCoverImage(path)
        updateMapPreview(fly = false)
    }

    private fun removeMedia(path: String) {
        mediaFiles.remove(path)
        if (selectedCoverImage == path) {
            selectedCoverImage = mediaFiles.firstOrNull()
            mediaAdapter.updateCoverImage(selectedCoverImage)
            updateMapPreview(fly = false)
        }
        mediaAdapter.notifyDataSetChanged()
    }

    private fun updateDateDisplay() {
        val sdf = SimpleDateFormat("dd. MMMM yyyy", Locale.getDefault())
        tvDateDisplay.text = sdf.format(selectedDate.time)
    }

    private fun updateTimeDisplay() {
        if (isTimeSet) {
            val sdf = SimpleDateFormat("HH:mm 'Uhr'", Locale.getDefault())
            tvTimeDisplay.text = sdf.format(selectedDate.time)
        } else {
            tvTimeDisplay.text = getString(R.string.add_time)
        }
    }

    private fun copyToInternalStorage(uri: Uri): File {
        val extension = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(requireContext().contentResolver.getType(uri))
        val fileName = "${UUID.randomUUID()}.${extension ?: "jpg"}"
        val file = File(requireContext().filesDir, fileName)
        requireContext().contentResolver.openInputStream(uri)!!.use { input ->
            FileOutputStream(file).use { output -> input.copyTo(output) }
        }
        return file
    }
}
