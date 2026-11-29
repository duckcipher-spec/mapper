package com.relicmp.noxora.data.serializer

import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.model.Profile
import com.relicmp.noxora.data.model.ProfileExportEnvelope
import com.relicmp.noxora.data.model.toDomainProfile
import com.relicmp.noxora.data.model.toWireData
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.security.MessageDigest

sealed interface ProfileImportResult {
    data class Success(
        val profile: GameProfileData,
        val migratedFromVersion: Int? = null
    ) : ProfileImportResult

    data class Error(val reason: String) : ProfileImportResult
}

class ProfileSerializer {
    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val profileAdapter = moshi.adapter(GameProfileData::class.java)
    private val envelopeAdapter = moshi.adapter(ProfileExportEnvelope::class.java).indent("  ")

    fun exportToJson(profile: GameProfileData, exportedAtMs: Long = System.currentTimeMillis()): String {
        val normalized = profile.copy(schemaVersion = GameProfileData.CURRENT_SCHEMA_VERSION)
        val canonicalProfileJson = profileAdapter.toJson(normalized)
        val checksum = sha256Hex(canonicalProfileJson)
        val envelope = ProfileExportEnvelope(
            schemaVersion = GameProfileData.CURRENT_SCHEMA_VERSION,
            exportedAtMs = exportedAtMs,
            profile = normalized,
            sha256Checksum = checksum
        )
        return envelopeAdapter.toJson(envelope)
    }

    fun exportDomainProfile(profile: Profile, exportedAtMs: Long = System.currentTimeMillis()): String {
        return exportToJson(profile.toWireData(), exportedAtMs)
    }

    fun importFromJson(rawJson: String): ProfileImportResult {
        val envelope = runCatching { envelopeAdapter.fromJson(rawJson) }.getOrNull()
            ?: return ProfileImportResult.Error("Format JSON tidak valid.")
        if (envelope.schemaVersion < MIN_SUPPORTED_SCHEMA_VERSION ||
            envelope.schemaVersion > GameProfileData.CURRENT_SCHEMA_VERSION
        ) {
            return ProfileImportResult.Error("Versi schema tidak didukung: ${envelope.schemaVersion}")
        }
        val expectedChecksum = sha256Hex(profileAdapter.toJson(envelope.profile))
        if (!expectedChecksum.equals(envelope.sha256Checksum, ignoreCase = true)) {
            return ProfileImportResult.Error("Checksum SHA-256 tidak cocok. File mungkin rusak.")
        }
        if (envelope.profile.packageName.isBlank()) {
            return ProfileImportResult.Error("Package target profil kosong.")
        }
        val resolved = if (envelope.schemaVersion < GameProfileData.CURRENT_SCHEMA_VERSION) {
            migrateProfile(envelope.profile, envelope.schemaVersion)
        } else {
            envelope.profile
        }
        val validator = com.relicmp.noxora.domain.validator.MappingValidator()
        return when (val check = validator.validateProfile(resolved)) {
            com.relicmp.noxora.domain.validator.ValidationResult.Valid -> {
                val migratedFrom = if (envelope.schemaVersion < GameProfileData.CURRENT_SCHEMA_VERSION) {
                    envelope.schemaVersion
                } else {
                    null
                }
                ProfileImportResult.Success(resolved, migratedFromVersion = migratedFrom)
            }
            is com.relicmp.noxora.domain.validator.ValidationResult.DuplicateKey -> {
                ProfileImportResult.Error("Import ditolak: key duplikat (${check.keyLabel}) terdeteksi.")
            }
            is com.relicmp.noxora.domain.validator.ValidationResult.SingletonExceeded -> {
                ProfileImportResult.Error("Import ditolak: lebih dari 1 node ${check.type.name}.")
            }
            is com.relicmp.noxora.domain.validator.ValidationResult.InvalidMacroInterval -> {
                ProfileImportResult.Error("Import ditolak: interval makro tidak valid (${check.intervalMs} ms).")
            }
        }
    }

    fun importDomainProfile(rawJson: String, installed: Boolean = true): Profile? {
        return when (val result = importFromJson(rawJson)) {
            is ProfileImportResult.Success -> result.profile.toDomainProfile(installed)
            is ProfileImportResult.Error -> null
        }
    }

    private fun migrateProfile(profile: GameProfileData, fromVersion: Int): GameProfileData {
        var current = profile
        if (fromVersion <= 1) {
            val vc = current.viewConfig
            val clampedView = vc.copy(
                sensitivityX = vc.sensitivityX.coerceIn(0f, 10f),
                sensitivityY = vc.sensitivityY.coerceIn(0f, 10f),
                acceleration = vc.acceleration.coerceIn(0f, 2f),
                antiJitterMinCutoff = vc.antiJitterMinCutoff.coerceIn(0.1f, 10f),
                antiJitterBeta = vc.antiJitterBeta.coerceIn(0f, 0.5f),
                aimAssistStrength = vc.aimAssistStrength.coerceIn(0f, 1f),
                joystickExclusionX = vc.joystickExclusionX.coerceIn(0.1f, 0.7f)
            )
            val normalizedNodes = current.nodes.map { node ->
                val safeSlot = when (node.type) {
                    MappingNodeType.VIEW -> 1
                    MappingNodeType.JOYSTICK -> 3
                    MappingNodeType.TYPING_MODE -> 0
                    MappingNodeType.CLICK, MappingNodeType.MACRO,
                    MappingNodeType.SWIPE, MappingNodeType.RADIAL_MENU -> node.slotId.coerceIn(0, 31)
                }
                node.copy(
                    xNorm = node.xNorm.coerceIn(0.02f, 0.98f),
                    yNorm = node.yNorm.coerceIn(0.02f, 0.98f),
                    sizeDp = node.sizeDp.coerceIn(32f, 160f),
                    macroIntervalMs = node.macroIntervalMs.coerceIn(1, 1000),
                    slotId = safeSlot
                )
            }
            current = current.copy(
                nodes = normalizedNodes,
                viewConfig = clampedView
            )
        }
        val safePresetId = if (com.relicmp.noxora.domain.filter.VisualFilterPresetRegistry.isKnownPreset(current.visualFilter.presetId)) {
            current.visualFilter.presetId
        } else {
            com.relicmp.noxora.domain.filter.VisualFilterPresetRegistry.ID_NONE
        }
        val safeFilter = current.visualFilter.copy(
            presetId = safePresetId,
            intensity = current.visualFilter.intensity.coerceIn(0, 100)
        )
        val rawDisp = current.displayPreset
        val safeDispPreset = com.relicmp.noxora.domain.display.DisplayPresetId.fromId(rawDisp.presetId).id
        val safeDisp = rawDisp.copy(
            presetId = safeDispPreset,
            customWidth = if (rawDisp.customWidth == 0) 0 else rawDisp.customWidth.coerceIn(320, 4320),
            customHeight = if (rawDisp.customHeight == 0) 0 else rawDisp.customHeight.coerceIn(320, 4320),
            densityDpi = if (rawDisp.densityDpi == 0) 0 else rawDisp.densityDpi.coerceIn(120, 800)
        )
        return current.copy(
            schemaVersion = GameProfileData.CURRENT_SCHEMA_VERSION,
            visualFilter = safeFilter,
            displayPreset = safeDisp
        )
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val hi = (b.toInt() shr 4) and 0x0F
                val lo = b.toInt() and 0x0F
                append(HEX_CHARS[hi])
                append(HEX_CHARS[lo])
            }
        }
    }

    companion object {
        private const val MIN_SUPPORTED_SCHEMA_VERSION = 1
        private const val HEX_CHARS = "0123456789abcdef"
    }
}
