package com.relicmp.noxora

import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.MappingNodeData
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.model.ProfileExportEnvelope
import com.relicmp.noxora.data.model.ViewConfigData
import com.relicmp.noxora.data.serializer.ProfileImportResult
import com.relicmp.noxora.data.serializer.ProfileSerializer
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSerializerTest {

    private val serializer = ProfileSerializer()

    @Test
    fun exportAndImportRoundtripValidatesSha256() {
        val profile = GameProfileData(
            id = "ff-max-1",
            packageName = GameProfileData.PKG_FREE_FIRE_MAX,
            displayName = "Free Fire MAX",
            nodes = listOf(
                MappingNodeData(id = "c1", type = MappingNodeType.CLICK, xNorm = 0.85f, yNorm = 0.72f, keyCode = 0x110, slotId = 4),
                MappingNodeData(id = "m1", type = MappingNodeType.MACRO, xNorm = 0.78f, yNorm = 0.55f, keyCode = 19, macroIntervalMs = 25, slotId = 8)
            )
        )
        val json = serializer.exportToJson(profile, exportedAtMs = 1700000000000L)
        val imported = serializer.importFromJson(json)
        assertTrue(imported is ProfileImportResult.Success)
        val ok = imported as ProfileImportResult.Success
        assertNull(ok.migratedFromVersion)
        assertEquals(profile, ok.profile)
    }

    @Test
    fun tamperedProfileJsonIsRejectedByChecksum() {
        val profile = GameProfileData(
            id = "ff-1",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Free Fire"
        )
        val json = serializer.exportToJson(profile)
        val tampered = json.replace("Free Fire", "Tampered")
        val result = serializer.importFromJson(tampered)
        assertTrue(result is ProfileImportResult.Error)
    }

    @Test
    fun corruptedJsonIsRejectedGracefully() {
        val result = serializer.importFromJson("{not-valid-json")
        assertTrue(result is ProfileImportResult.Error)
    }

    @Test
    fun migratesSchemaV1ToV2AndClampsOutOfRangeValues() {
        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val profileAdapter = moshi.adapter(GameProfileData::class.java)
        val envelopeAdapter = moshi.adapter(ProfileExportEnvelope::class.java)

        val v1Profile = GameProfileData(
            schemaVersion = 1,
            id = "legacy-ff",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Free Fire Legacy",
            nodes = listOf(
                MappingNodeData(id = "m1", type = MappingNodeType.MACRO, xNorm = 1.4f, yNorm = -0.2f, keyCode = 19, macroIntervalMs = 2500, slotId = 8),
                MappingNodeData(id = "v1", type = MappingNodeType.VIEW, xNorm = 0.65f, yNorm = 0.5f, keyCode = 34, slotId = 9)
            ),
            viewConfig = ViewConfigData(sensitivityX = 18.0f, sensitivityY = -2.0f, aimAssistStrength = 2.5f)
        )
        val checksum = serializer.sha256Hex(profileAdapter.toJson(v1Profile))
        val rawV1 = envelopeAdapter.toJson(
            ProfileExportEnvelope(
                schemaVersion = 1,
                exportedAtMs = 1700000000000L,
                profile = v1Profile,
                sha256Checksum = checksum
            )
        )

        val imported = serializer.importFromJson(rawV1)
        assertTrue(imported is ProfileImportResult.Success)
        val ok = imported as ProfileImportResult.Success
        assertEquals(1, ok.migratedFromVersion)
        assertEquals(GameProfileData.CURRENT_SCHEMA_VERSION, ok.profile.schemaVersion)
        assertEquals(10.0f, ok.profile.viewConfig.sensitivityX, 0.001f)
        assertEquals(0.0f, ok.profile.viewConfig.sensitivityY, 0.001f)
        assertEquals(1.0f, ok.profile.viewConfig.aimAssistStrength, 0.001f)
        assertEquals(1000, ok.profile.nodes.first { it.id == "m1" }.macroIntervalMs)
        assertEquals(1, ok.profile.nodes.first { it.id == "v1" }.slotId)
    }

    @Test
    fun rejectsUnsupportedFutureSchemaVersion() {
        val profile = GameProfileData(
            id = "ff-future",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Free Fire"
        )
        val json = serializer.exportToJson(profile)
            .replace("\"schemaVersion\": ${GameProfileData.CURRENT_SCHEMA_VERSION}", "\"schemaVersion\": 99")
        val result = serializer.importFromJson(json)
        assertTrue(result is ProfileImportResult.Error)
    }
}
