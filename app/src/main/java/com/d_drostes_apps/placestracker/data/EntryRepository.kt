package com.d_drostes_apps.placestracker.data

import android.content.Context
import com.d_drostes_apps.placestracker.worker.SyncWorker
import kotlinx.coroutines.flow.Flow

class EntryRepository(private val entryDao: EntryDao, private val context: Context) {
    val allEntries: Flow<List<Entry>> = entryDao.getAllEntries()

    suspend fun insert(entry: Entry) {
        entryDao.insert(entry)
        triggerSync()
    }

    suspend fun update(entry: Entry) {
        entryDao.update(entry)
        triggerSync()
    }

    suspend fun delete(entry: Entry) {
        entryDao.delete(entry)
        triggerSync()
    }

    /** Sync-Anstoss darf nie das eigentliche Speichern/Loeschen abbrechen. */
    private fun triggerSync() {
        try {
            SyncWorker.startImmediateSync(context)
        } catch (_: Exception) {
        }
    }
}
