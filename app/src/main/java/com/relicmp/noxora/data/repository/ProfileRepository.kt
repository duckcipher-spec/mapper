package com.relicmp.noxora.data.repository

import android.content.Context
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.LogCategory
import com.relicmp.noxora.data.model.OverlayCursorConfig
import com.relicmp.noxora.data.model.Profile
import com.relicmp.noxora.data.model.toDomainProfile
import com.relicmp.noxora.data.serializer.ProfileImportResult
import com.relicmp.noxora.data.serializer.ProfileSerializer
import com.relicmp.noxora.data.store.AppPreferencesDataStore
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

class ProfileRepository(
    context: Context,
    private val serializer: ProfileSerializer,
    private val logRepository: LogRepository,
    private val preferencesDataStore: AppPreferencesDataStore
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val profilesDir = File(appContext.filesDir, "profiles").apply { mkdirs() }
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val configAdapter = moshi.adapter(OverlayCursorConfig::class.java)

    private val _profiles = MutableStateFlow<List<GameProfileData>>(emptyList())
    val profiles: StateFlow<List<GameProfileData>> = _profiles.asStateFlow()

    private val _activeProfile = MutableStateFlow<GameProfileData?>(null)
    val activeProfile: StateFlow<GameProfileData?> = _activeProfile.asStateFlow()

    private val _overlayConfig = MutableStateFlow(loadOverlayConfig())
    val overlayConfig: StateFlow<OverlayCursorConfig> = _overlayConfig.asStateFlow()

    init {
        reloadProfiles()
    }

    fun reloadProfiles() {
        val loaded = profilesDir.listFiles()
            ?.filter { it.isFile && it.extension == "json" }
            ?.mapNotNull { file ->
                when (val parsed = serializer.importFromJson(file.readText())) {
                    is ProfileImportResult.Success -> {
                        if (parsed.migratedFromVersion != null) {
                            file.writeText(serializer.exportToJson(parsed.profile))
                            logRepository.log(
                                LogCategory.MAPPING,
                                "INFO",
                                "ProfileRepo",
                                "Migrasi schema v${parsed.migratedFromVersion}->v${GameProfileData.CURRENT_SCHEMA_VERSION}: ${parsed.profile.displayName}"
                            )
                        }
                        parsed.profile
                    }
                    is ProfileImportResult.Error -> null
                }
            }
            ?.sortedByDescending { it.updatedAtMs }
            .orEmpty()
        _profiles.value = loaded
        val savedActiveId = prefs.getString(KEY_ACTIVE_PROFILE_ID, null)
        _activeProfile.value = loaded.firstOrNull { it.id == savedActiveId } ?: loaded.firstOrNull()
    }

    fun domainProfiles(): List<Profile> = _profiles.value.map { it.toDomainProfile() }

    fun addGameIfMissing(packageName: String, displayName: String): GameProfileData {
        val existing = _profiles.value.firstOrNull { it.packageName == packageName }
        if (existing != null) {
            selectActiveProfile(existing.id)
            return existing
        }
        val created = GameProfileData(
            schemaVersion = GameProfileData.CURRENT_SCHEMA_VERSION,
            id = UUID.randomUUID().toString(),
            packageName = packageName,
            displayName = displayName,
            nodes = emptyList(),
            updatedAtMs = System.currentTimeMillis()
        )
        saveProfile(created)
        selectActiveProfile(created.id)
        logRepository.log(LogCategory.MAPPING, "INFO", "ProfileRepo", "Game ditambahkan: $displayName ($packageName)")
        return created
    }

    fun saveProfile(profile: GameProfileData) {
        val stamped = profile.copy(
            schemaVersion = GameProfileData.CURRENT_SCHEMA_VERSION,
            updatedAtMs = System.currentTimeMillis()
        )
        val outFile = File(profilesDir, "${stamped.id}.json")
        outFile.writeText(serializer.exportToJson(stamped))
        val updated = _profiles.value.filterNot { it.id == stamped.id } + stamped
        _profiles.value = updated.sortedByDescending { it.updatedAtMs }
        if (_activeProfile.value == null || _activeProfile.value?.id == stamped.id) {
            _activeProfile.value = stamped
            prefs.edit().putString(KEY_ACTIVE_PROFILE_ID, stamped.id).apply()
            scope.launch { runCatching { preferencesDataStore.setActiveProfileId(stamped.id) } }
        }
        logRepository.log(LogCategory.MAPPING, "INFO", "ProfileRepo", "Profil disimpan: ${stamped.displayName} (${stamped.nodes.size} node)")
    }

    fun createProfile(
        displayName: String,
        packageName: String = _activeProfile.value?.packageName ?: GameProfileData.PKG_FREE_FIRE
    ): GameProfileData {
        val cleanName = displayName.trim().ifBlank { "Profil Baru" }
        val created = GameProfileData(
            schemaVersion = GameProfileData.CURRENT_SCHEMA_VERSION,
            id = UUID.randomUUID().toString(),
            packageName = packageName,
            displayName = cleanName,
            nodes = emptyList(),
            updatedAtMs = System.currentTimeMillis()
        )
        saveProfile(created)
        selectActiveProfile(created.id)
        logRepository.log(LogCategory.MAPPING, "INFO", "ProfileRepo", "Profil baru dibuat: $cleanName ($packageName)")
        return created
    }

    fun renameProfile(profileId: String, newDisplayName: String): Boolean {
        val cleanName = newDisplayName.trim()
        if (cleanName.isBlank()) return false
        val target = _profiles.value.firstOrNull { it.id == profileId } ?: return false
        val renamed = target.copy(displayName = cleanName)
        saveProfile(renamed)
        logRepository.log(LogCategory.MAPPING, "INFO", "ProfileRepo", "Profil diganti nama: $cleanName")
        return true
    }

    fun deleteProfile(profileId: String): Boolean {
        val target = _profiles.value.firstOrNull { it.id == profileId } ?: return false
        val file = File(profilesDir, "${target.id}.json")
        runCatching { if (file.exists()) file.delete() }
        val remaining = _profiles.value.filterNot { it.id == profileId }
        _profiles.value = remaining
        if (_activeProfile.value?.id == profileId) {
            val nextActive = remaining.firstOrNull()
            _activeProfile.value = nextActive
            prefs.edit().putString(KEY_ACTIVE_PROFILE_ID, nextActive?.id).apply()
            scope.launch { runCatching { preferencesDataStore.setActiveProfileId(nextActive?.id.orEmpty()) } }
        }
        logRepository.log(LogCategory.MAPPING, "INFO", "ProfileRepo", "Profil dihapus: ${target.displayName}")
        return true
    }

    fun selectActiveProfile(profileId: String) {
        val target = _profiles.value.firstOrNull { it.id == profileId } ?: return
        _activeProfile.value = target
        prefs.edit().putString(KEY_ACTIVE_PROFILE_ID, target.id).apply()
        scope.launch { runCatching { preferencesDataStore.setActiveProfileId(target.id) } }
    }

    fun exportActiveProfileJson(): String? {
        val current = _activeProfile.value ?: return null
        return serializer.exportToJson(current)
    }

    fun importProfileJson(rawJson: String): ProfileImportResult {
        val result = serializer.importFromJson(rawJson)
        if (result is ProfileImportResult.Success) {
            saveProfile(result.profile)
            selectActiveProfile(result.profile.id)
            val migrationNote = result.migratedFromVersion?.let { " (migrasi v$it->v${GameProfileData.CURRENT_SCHEMA_VERSION})" }.orEmpty()
            logRepository.log(LogCategory.SETTING, "INFO", "ProfileRepo", "Import profil sukses: ${result.profile.displayName}$migrationNote")
        } else if (result is ProfileImportResult.Error) {
            logRepository.log(LogCategory.SETTING, "WARN", "ProfileRepo", "Import profil ditolak: ${result.reason}")
        }
        return result
    }

    fun updateOverlayConfig(transform: (OverlayCursorConfig) -> OverlayCursorConfig) {
        val next = transform(_overlayConfig.value)
        _overlayConfig.value = next
        val serialized = configAdapter.toJson(next)
        prefs.edit().putString(KEY_OVERLAY_CONFIG, serialized).apply()
        scope.launch {
            runCatching {
                preferencesDataStore.setOverlayConfigJson(serialized)
                preferencesDataStore.setBatterySaver(next.batterySaverEnabled)
            }
        }
        logRepository.log(LogCategory.SETTING, "INFO", "ProfileRepo", "OverlayConfig disimpan ke DataStore")
    }

    fun getStorageTreeUri(): String? = prefs.getString(KEY_STORAGE_TREE_URI, null)

    fun setStorageTreeUri(uriString: String) {
        prefs.edit().putString(KEY_STORAGE_TREE_URI, uriString).apply()
        scope.launch { runCatching { preferencesDataStore.setStorageTreeUri(uriString) } }
        logRepository.log(LogCategory.SETTING, "INFO", "ProfileRepo", "SAF Storage URI disimpan")
    }

    private fun loadOverlayConfig(): OverlayCursorConfig {
        val raw = prefs.getString(KEY_OVERLAY_CONFIG, null) ?: return OverlayCursorConfig()
        return runCatching { configAdapter.fromJson(raw) }.getOrNull() ?: OverlayCursorConfig()
    }

    companion object {
        private const val PREFS_NAME = "relic_mouse_pro_prefs"
        private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
        private const val KEY_OVERLAY_CONFIG = "overlay_config_json"
        private const val KEY_STORAGE_TREE_URI = "storage_tree_uri"
    }
}
