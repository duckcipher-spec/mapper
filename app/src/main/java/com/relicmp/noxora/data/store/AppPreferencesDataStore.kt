package com.relicmp.noxora.data.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.relicDataStore: DataStore<Preferences> by preferencesDataStore(name = "relic_settings_store")

data class CrashSessionMarker(
    val crashedAtMs: Long = 0L,
    val summary: String = ""
)

class AppPreferencesDataStore(context: Context) {
    private val dataStore = context.applicationContext.relicDataStore

    val storageTreeUriFlow: Flow<String?> = dataStore.data.map { it[KEY_STORAGE_TREE_URI] }
    val activeProfileIdFlow: Flow<String?> = dataStore.data.map { it[KEY_ACTIVE_PROFILE_ID] }
    val batterySaverFlow: Flow<Boolean> = dataStore.data.map { it[KEY_BATTERY_SAVER] ?: false }
    val overlayConfigJsonFlow: Flow<String?> = dataStore.data.map { it[KEY_OVERLAY_CONFIG_JSON] }
    val displayBackupJsonFlow: Flow<String?> = dataStore.data.map { it[KEY_DISPLAY_BACKUP_JSON] }
    val lastCrashFlow: Flow<CrashSessionMarker> = dataStore.data.map {
        CrashSessionMarker(
            crashedAtMs = it[KEY_LAST_CRASH_AT] ?: 0L,
            summary = it[KEY_LAST_CRASH_SUMMARY] ?: ""
        )
    }

    suspend fun setStorageTreeUri(uri: String) {
        dataStore.edit { it[KEY_STORAGE_TREE_URI] = uri }
    }

    suspend fun setActiveProfileId(id: String) {
        dataStore.edit { it[KEY_ACTIVE_PROFILE_ID] = id }
    }

    suspend fun setBatterySaver(enabled: Boolean) {
        dataStore.edit { it[KEY_BATTERY_SAVER] = enabled }
    }

    suspend fun setOverlayConfigJson(json: String) {
        dataStore.edit { it[KEY_OVERLAY_CONFIG_JSON] = json }
    }

    suspend fun setDisplayBackupJson(json: String) {
        dataStore.edit { it[KEY_DISPLAY_BACKUP_JSON] = json }
    }

    suspend fun markLastCrash(timestampMs: Long, summary: String) {
        dataStore.edit {
            it[KEY_LAST_CRASH_AT] = timestampMs
            it[KEY_LAST_CRASH_SUMMARY] = summary.take(240)
        }
    }

    suspend fun clearLastCrash() {
        dataStore.edit {
            it.remove(KEY_LAST_CRASH_AT)
            it.remove(KEY_LAST_CRASH_SUMMARY)
        }
    }

    companion object {
        private val KEY_STORAGE_TREE_URI = stringPreferencesKey("storage_tree_uri")
        private val KEY_ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        private val KEY_BATTERY_SAVER = booleanPreferencesKey("battery_saver")
        private val KEY_OVERLAY_CONFIG_JSON = stringPreferencesKey("overlay_config_json")
        private val KEY_DISPLAY_BACKUP_JSON = stringPreferencesKey("display_backup_json")
        private val KEY_LAST_CRASH_AT = longPreferencesKey("last_crash_at")
        private val KEY_LAST_CRASH_SUMMARY = stringPreferencesKey("last_crash_summary")
    }
}
