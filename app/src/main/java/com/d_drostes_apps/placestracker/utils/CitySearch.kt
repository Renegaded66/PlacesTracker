package com.d_drostes_apps.placestracker.utils

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.text.Normalizer
import java.util.Locale

/**
 * Offline-Staedtesuche auf Basis einer gebuendelten GeoNames-Datenbank
 * (cities5000, ca. 70.000 Orte). Die DB liegt komprimiert im APK und wird beim
 * ersten Zugriff einmal in den App-Speicher entpackt. Abfragen laufen ueber
 * einen FTS4-Index (Diakritika-tolerant) und sind auch auf alten Geraeten
 * schnell genug fuer Live-Vorschlaege.
 */
object CitySearch {

    data class City(
        val name: String,
        val ascii: String,
        val alt: String,
        val altNorm: String,
        val country: String,
        val admin1: String,
        val lat: Double,
        val lon: Double,
        val pop: Int,
        val nameNorm: String,
        val asciiNorm: String
    )

    data class Label(val title: String, val subtitle: String)

    private const val ASSET_NAME = "cities.db"
    private const val ASSET_VERSION = "1"
    private const val PREFS = "city_search_prefs"
    private const val KEY_VERSION = "db_version"

    @Volatile
    private var database: SQLiteDatabase? = null

    private val lock = Any()

    /** Oeffnet (und entpackt beim ersten Mal) die Offline-DB. Thread-safe. */
    fun ensureOpen(context: Context): SQLiteDatabase? {
        database?.let { if (it.isOpen) return it }
        synchronized(lock) {
            database?.let { if (it.isOpen) return it }
            val app = context.applicationContext
            return try {
                val target = File(app.filesDir, ASSET_NAME)
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val upToDate = target.exists() && prefs.getString(KEY_VERSION, null) == ASSET_VERSION
                if (!upToDate) {
                    val tmp = File(app.filesDir, "$ASSET_NAME.tmp")
                    app.assets.open(ASSET_NAME).use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    prefs.edit().putString(KEY_VERSION, ASSET_VERSION).apply()
                }
                SQLiteDatabase.openDatabase(target.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                    .also { database = it }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** Im Hintergrund vorwaermen, damit der erste Tipp nicht auf das Entpacken wartet. */
    fun preloadAsync(context: Context) {
        val thread = Thread {
            try { ensureOpen(context) } catch (_: Exception) {}
        }
        thread.name = "city-search-preload"
        thread.start()
    }

    /** Normalisiert Suchtext: Kleinschreibung, Diakritika weg, nur a-z/0-9. */
    fun normalize(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFKD)
        val sb = StringBuilder(decomposed.length)
        var lastSpace = true
        for (ch in decomposed) {
            if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
            val c = ch.lowercaseChar()
            if (c in 'a'..'z' || c in '0'..'9') {
                sb.append(c); lastSpace = false
            } else if (!lastSpace) {
                sb.append(' '); lastSpace = true
            }
        }
        while (sb.isNotEmpty() && sb.last() == ' ') sb.setLength(sb.length - 1)
        return sb.toString()
    }

    /**
     * Liefert bis zu [limit] Orte. Ergebnisreihenfolge: exakte Namens-/Alias-
     * Treffer vor Praefix-Treffern, innerhalb einer Gruppe nach Einwohnerzahl.
     */
    fun search(context: Context, rawQuery: String, limit: Int = 20): List<City> {
        val q = normalize(rawQuery)
        if (q.length < 2) return emptyList()
        val tokens = q.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val match = tokens.joinToString(" ") { "$it*" }
        val db = ensureOpen(context) ?: return emptyList()
        val candidates = ArrayList<City>(80)
        try {
            db.rawQuery(
                """SELECT c.name, c.ascii, c.alt, c.alt_norm, c.country, c.admin1,
                          c.lat, c.lon, c.pop, c.name_norm, c.ascii_norm
                   FROM cities_fts JOIN cities c ON c.id = cities_fts.rowid
                   WHERE cities_fts MATCH ?
                   ORDER BY c.pop DESC LIMIT 120""",
                arrayOf(match)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    candidates.add(
                        City(
                            name = cursor.getString(0) ?: "",
                            ascii = cursor.getString(1) ?: "",
                            alt = cursor.getString(2) ?: "",
                            altNorm = cursor.getString(3) ?: "",
                            country = cursor.getString(4) ?: "",
                            admin1 = cursor.getString(5) ?: "",
                            lat = cursor.getDouble(6),
                            lon = cursor.getDouble(7),
                            pop = cursor.getInt(8),
                            nameNorm = cursor.getString(9) ?: "",
                            asciiNorm = cursor.getString(10) ?: ""
                        )
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        if (candidates.isEmpty()) return emptyList()

        fun rank(c: City): Int {
            val aliasNorms = if (c.altNorm.isEmpty()) emptyList() else c.altNorm.split('\u001f')
            return when {
                c.nameNorm == q || c.asciiNorm == q || aliasNorms.any { it == q } -> 0
                c.nameNorm.startsWith(q) || c.asciiNorm.startsWith(q) -> 1
                aliasNorms.any { it.startsWith(q) } -> 2
                else -> 3
            }
        }

        return candidates.sortedWith(
            compareBy<City> { rank(it) }.thenByDescending { it.pop }
        ).take(limit)
    }

    /**
     * Anzeigename fuer eine Stadt: wenn die Eingabe exakt (oder als deutlicher
     * Praefix) auf einen Alternativnamen passt, wird dieser angezeigt
     * ("München" statt "Munich"); sonst der GeoNames-Name.
     */
    fun label(city: City, rawQuery: String, locale: Locale = Locale.getDefault()): Label {
        val q = normalize(rawQuery)
        val raws = if (city.alt.isEmpty()) emptyList() else city.alt.split('\u001f')
        val norms = if (city.altNorm.isEmpty()) emptyList() else city.altNorm.split('\u001f')
        var chosen: String? = null
        if (q.isNotEmpty() && raws.isNotEmpty()) {
            val exact = raws.indices.filter { it < norms.size && norms[it] == q }
                .map { raws[it] }
            if (exact.isNotEmpty()) {
                chosen = exact.firstOrNull { a -> a.any { it.code > 127 } }
                    ?: exact.first()
            } else if (q.length >= 3) {
                for (i in raws.indices) {
                    if (i >= norms.size) break
                    val raw = raws[i]
                    if (norms[i].startsWith(q) && raw.length <= q.length + 12 &&
                        raw.split(' ').size <= 3 && raw.any { it.isLetter() }
                    ) {
                        chosen = raw
                        break
                    }
                }
            }
        }
        val title = chosen?.takeIf { it.isNotBlank() } ?: city.name
        val countryName = try {
            if (city.country.isBlank()) "" else
                Locale.Builder().setRegion(city.country).build().getDisplayCountry(locale)
        } catch (_: Exception) { city.country }
        val regionParts = ArrayList<String>(2)
        if (city.admin1.isNotBlank() && !city.admin1.equals(title, ignoreCase = true)) {
            regionParts.add(city.admin1)
        }
        if (countryName.isNotBlank() && !countryName.equals(title, ignoreCase = true)) {
            regionParts.add(countryName)
        }
        return Label(title, regionParts.joinToString(" · "))
    }
}
