package com.d_drostes_apps.placestracker.ui.newentry

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.d_drostes_apps.placestracker.R
import com.d_drostes_apps.placestracker.utils.CitySearch
import com.d_drostes_apps.placestracker.utils.LocationUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LocationPickerDialog(
    private val onLocationSelected: (Double, Double) -> Unit
) : DialogFragment() {

    private lateinit var webView: WebView
    private var selectedLat: Double? = null
    private var selectedLon: Double? = null
    private lateinit var coordText: TextView
    private lateinit var searchEdit: EditText
    private lateinit var suggestionsCard: MaterialCardView
    private lateinit var suggestionsRecycler: RecyclerView
    private lateinit var noResultsText: TextView
    private lateinit var suggestionAdapter: SuggestionAdapter
    private var searchJob: Job? = null
    private var suppressSearch = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val view = inflater.inflate(R.layout.dialog_location_picker, container, false)
        val appContext = requireContext().applicationContext
        // Offline-Staedte-DB schon beim Oeffnen im Hintergrund entpacken.
        CitySearch.preloadAsync(appContext)

        coordText = view.findViewById(R.id.tvCoordinates)
        val btnClose = view.findViewById<ImageButton>(R.id.btnClose)
        val btnConfirm = view.findViewById<MaterialButton>(R.id.btnConfirmLocation)
        val fabCurrentLocation = view.findViewById<FloatingActionButton>(R.id.fabCurrentLocation)
        searchEdit = view.findViewById(R.id.etCitySearch)
        suggestionsCard = view.findViewById(R.id.cardCitySuggestions)
        suggestionsRecycler = view.findViewById(R.id.rvCitySuggestions)
        noResultsText = view.findViewById(R.id.tvCityNoResults)

        webView = view.findViewById(R.id.cesiumWebView)
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowFileAccessFromFileURLs = true
            allowUniversalAccessFromFileURLs = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }

        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun onLocationPicked(lat: Double, lon: Double) {
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    hideSuggestions()
                    clearSearchSilently()
                    updatePickedLocation(lat, lon)
                }
            }
        }, "Android")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                webView.evaluateJavascript("javascript:if(window.setEditorMode) window.setEditorMode(true); if(window.setPickerMode) window.setPickerMode(true);", null)
            }
        }

        val html = requireContext().assets.open("cesium_globe.html").bufferedReader().use { it.readText() }
        webView.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)

        btnClose.setOnClickListener { dismiss() }

        // Offline-Staedtesuche mit Live-Vorschlaegen (debounced, IO-Thread).
        suggestionAdapter = SuggestionAdapter { city, label, rawQuery ->
            suppressSearch = true
            searchEdit.setText(label.title)
            searchEdit.setSelection(searchEdit.text.length)
            suppressSearch = false
            hideKeyboard()
            hideSuggestions()
            val full = searchLabel(label)
            updatePickedLocation(city.lat, city.lon, full)
            webView.evaluateJavascript(
                "javascript:if(window.zoomToPoint) window.zoomToPoint(${city.lat}, ${city.lon}, 0);",
                null
            )
        }
        suggestionsRecycler.layoutManager = LinearLayoutManager(requireContext())
        suggestionsRecycler.adapter = suggestionAdapter

        searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (suppressSearch) return
                val query = s?.toString().orEmpty()
                searchJob?.cancel()
                if (CitySearch.normalize(query).length < 2) {
                    hideSuggestions()
                    return
                }
                searchJob = viewLifecycleOwner.lifecycleScope.launch {
                    delay(110)
                    val locale = java.util.Locale.getDefault()
                    val results = withContext(Dispatchers.IO) {
                        CitySearch.search(appContext, query, 12).map { city ->
                            city to CitySearch.label(city, query, locale)
                        }
                    }
                    if (!isAdded) return@launch
                    if (searchEdit.text.toString() != query) return@launch
                    showSuggestions(results, query)
                }
            }
        })
        searchEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else false
        }

        fabCurrentLocation.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                val loc = LocationUtils.getLastKnownLocation(requireContext())
                loc?.let {
                    hideSuggestions()
                    clearSearchSilently()
                    updatePickedLocation(it.latitude, it.longitude)
                    webView.evaluateJavascript("javascript:if(window.zoomToPoint) window.zoomToPoint(${it.latitude}, ${it.longitude}, 0);", null)
                }
            }
        }

        btnConfirm.setOnClickListener {
            val lat = selectedLat
            val lon = selectedLon
            if (lat != null && lon != null) {
                onLocationSelected(lat, lon)
                dismiss()
            }
        }

        return view
    }

    private fun showSuggestions(results: List<Pair<CitySearch.City, CitySearch.Label>>, rawQuery: String) {
        suggestionAdapter.submit(results, rawQuery)
        val hasResults = results.isNotEmpty()
        suggestionsRecycler.visibility = if (hasResults) View.VISIBLE else View.GONE
        noResultsText.visibility = if (hasResults) View.GONE else View.VISIBLE
        if (hasResults) {
            val rows = minOf(results.size, 6)
            val heightPx = ((rows * 56 + 8) * resources.displayMetrics.density).toInt()
            val lp = suggestionsRecycler.layoutParams
            if (lp.height != heightPx) {
                lp.height = heightPx
                suggestionsRecycler.layoutParams = lp
            }
        }
        suggestionsCard.visibility = View.VISIBLE
    }

    private fun hideSuggestions() {
        searchJob?.cancel()
        suggestionsCard.visibility = View.GONE
    }

    private fun clearSearchSilently() {
        if (searchEdit.text.isNullOrEmpty()) return
        suppressSearch = true
        searchEdit.setText("")
        suppressSearch = false
    }

    private fun searchLabel(label: CitySearch.Label): String {
        return if (label.subtitle.isBlank()) label.title else "${label.title}, ${label.subtitle}"
    }

    private fun hideKeyboard() {
        try {
            val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(searchEdit.windowToken, 0)
        } catch (_: Exception) {}
        searchEdit.clearFocus()
    }

    private fun updatePickedLocation(lat: Double, lon: Double, label: String? = null) {
        selectedLat = lat
        selectedLon = lon
        coordText.text = label
            ?: String.format(java.util.Locale.getDefault(), "Lat: %.4f, Lon: %.4f", lat, lon)
        webView.evaluateJavascript("javascript:if(window.setLocation) window.setLocation($lat, $lon, '', false);", null)
    }

    override fun onStart() {
        super.onStart()
        try {
            dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        } catch (_: Exception) {}
    }

    override fun getTheme(): Int = com.google.android.material.R.style.Theme_Material3_Dark_Dialog_MinWidth

    private class SuggestionAdapter(
        private val onClick: (CitySearch.City, CitySearch.Label, String) -> Unit
    ) : RecyclerView.Adapter<SuggestionAdapter.Holder>() {

        private var items: List<Pair<CitySearch.City, CitySearch.Label>> = emptyList()
        private var rawQuery: String = ""

        fun submit(newItems: List<Pair<CitySearch.City, CitySearch.Label>>, query: String) {
            items = newItems
            rawQuery = query
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_city_suggestion, parent, false)
            return Holder(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val (city, label) = items[position]
            holder.title.text = label.title
            holder.subtitle.text = label.subtitle
            holder.subtitle.visibility = if (label.subtitle.isBlank()) View.GONE else View.VISIBLE
            holder.itemView.setOnClickListener { onClick(city, label, rawQuery) }
        }

        class Holder(v: View) : RecyclerView.ViewHolder(v) {
            val title: TextView = v.findViewById(R.id.tvCitySuggestionTitle)
            val subtitle: TextView = v.findViewById(R.id.tvCitySuggestionSubtitle)
        }
    }
}
