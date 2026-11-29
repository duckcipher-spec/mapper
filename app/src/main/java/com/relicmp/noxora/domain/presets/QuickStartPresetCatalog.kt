package com.relicmp.noxora.domain.presets

import android.content.Context
import android.os.Environment
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.MappingNodeData
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.model.RadialActionData
import com.relicmp.noxora.data.model.ViewConfigData
import com.relicmp.noxora.data.serializer.ProfileSerializer
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class PresetTemplateId(val title: String, val targetPackage: String) {
    FF_PC_CLASSIC("Free Fire — PC Classic", GameProfileData.PKG_FREE_FIRE),
    FF_RUSH_GLOO("Free Fire — Rush & Gloo", GameProfileData.PKG_FREE_FIRE),
    PUBG_CLASSIC("PUBG Mobile — Classic", "com.tencent.ig"),
    MLBB_MOBA("Mobile Legends — MOBA", "com.mobile.legends")
}

object QuickStartPresetCatalog {

    fun buildPreset(template: PresetTemplateId): GameProfileData = when (template) {
        PresetTemplateId.FF_PC_CLASSIC -> GameProfileData(
            id = "preset-${UUID.randomUUID()}",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = template.title,
            nodes = listOf(
                MappingNodeData(id = "n-joy", type = MappingNodeType.JOYSTICK, xNorm = 0.16f, yNorm = 0.72f, sizeDp = 96f, slotId = 3),
                MappingNodeData(id = "n-view", type = MappingNodeType.VIEW, xNorm = 0.68f, yNorm = 0.48f, sizeDp = 64f, keyCode = 34, slotId = 1),
                MappingNodeData(id = "n-fire", type = MappingNodeType.CLICK, xNorm = 0.86f, yNorm = 0.72f, sizeDp = 60f, keyCode = 0x110, slotId = 4),
                MappingNodeData(id = "n-scope", type = MappingNodeType.CLICK, xNorm = 0.91f, yNorm = 0.46f, sizeDp = 52f, keyCode = 0x111, slotId = 5),
                MappingNodeData(id = "n-jump", type = MappingNodeType.CLICK, xNorm = 0.92f, yNorm = 0.62f, sizeDp = 52f, keyCode = 57, slotId = 6),
                MappingNodeData(id = "n-crouch", type = MappingNodeType.CLICK, xNorm = 0.84f, yNorm = 0.86f, sizeDp = 50f, keyCode = 46, slotId = 7),
                MappingNodeData(id = "n-reload", type = MappingNodeType.CLICK, xNorm = 0.77f, yNorm = 0.22f, sizeDp = 48f, keyCode = 19, slotId = 8),
                MappingNodeData(id = "n-gloo", type = MappingNodeType.CLICK, xNorm = 0.28f, yNorm = 0.82f, sizeDp = 52f, keyCode = 33, slotId = 9)
            ),
            viewConfig = ViewConfigData(sensitivityX = 4.8f, sensitivityY = 4.4f, yDragBoost = 1.15f),
            radialItems = listOf(
                RadialActionData("Medkit", 0.22f, 0.68f, 5),
                RadialActionData("Granat", 0.30f, 0.76f, 6),
                RadialActionData("Tas", 0.12f, 0.56f, 15)
            )
        )
        PresetTemplateId.FF_RUSH_GLOO -> buildPreset(PresetTemplateId.FF_PC_CLASSIC).copy(
            id = "preset-${UUID.randomUUID()}",
            displayName = template.title,
            viewConfig = ViewConfigData(sensitivityX = 6.2f, sensitivityY = 5.6f, acceleration = 0.35f, yDragBoost = 1.25f)
        )
        PresetTemplateId.PUBG_CLASSIC -> GameProfileData(
            id = "preset-${UUID.randomUUID()}",
            packageName = template.targetPackage,
            displayName = template.title,
            nodes = listOf(
                MappingNodeData(id = "p-joy", type = MappingNodeType.JOYSTICK, xNorm = 0.16f, yNorm = 0.72f, sizeDp = 96f, slotId = 3),
                MappingNodeData(id = "p-view", type = MappingNodeType.VIEW, xNorm = 0.66f, yNorm = 0.48f, sizeDp = 64f, keyCode = 34, slotId = 1),
                MappingNodeData(id = "p-fire", type = MappingNodeType.CLICK, xNorm = 0.86f, yNorm = 0.72f, sizeDp = 60f, keyCode = 0x110, slotId = 4),
                MappingNodeData(id = "p-ads", type = MappingNodeType.CLICK, xNorm = 0.90f, yNorm = 0.48f, sizeDp = 52f, keyCode = 0x111, slotId = 5),
                MappingNodeData(id = "p-leanl", type = MappingNodeType.CLICK, xNorm = 0.14f, yNorm = 0.34f, sizeDp = 46f, keyCode = 16, slotId = 6),
                MappingNodeData(id = "p-leanr", type = MappingNodeType.CLICK, xNorm = 0.21f, yNorm = 0.34f, sizeDp = 46f, keyCode = 18, slotId = 7),
                MappingNodeData(id = "p-jump", type = MappingNodeType.CLICK, xNorm = 0.91f, yNorm = 0.65f, sizeDp = 50f, keyCode = 57, slotId = 8)
            ),
            viewConfig = ViewConfigData(sensitivityX = 4.2f, sensitivityY = 3.8f, adsSensitivityMultiplier = 0.55f)
        )
        PresetTemplateId.MLBB_MOBA -> GameProfileData(
            id = "preset-${UUID.randomUUID()}",
            packageName = template.targetPackage,
            displayName = template.title,
            nodes = listOf(
                MappingNodeData(id = "m-joy", type = MappingNodeType.JOYSTICK, xNorm = 0.16f, yNorm = 0.74f, sizeDp = 96f, slotId = 3),
                MappingNodeData(id = "m-atk", type = MappingNodeType.CLICK, xNorm = 0.88f, yNorm = 0.78f, sizeDp = 60f, keyCode = 57, slotId = 4),
                MappingNodeData(id = "m-s1", type = MappingNodeType.CLICK, xNorm = 0.75f, yNorm = 0.82f, sizeDp = 50f, keyCode = 16, slotId = 5),
                MappingNodeData(id = "m-s2", type = MappingNodeType.CLICK, xNorm = 0.78f, yNorm = 0.65f, sizeDp = 50f, keyCode = 18, slotId = 6),
                MappingNodeData(id = "m-s3", type = MappingNodeType.CLICK, xNorm = 0.86f, yNorm = 0.54f, sizeDp = 52f, keyCode = 19, slotId = 7),
                MappingNodeData(id = "m-spell", type = MappingNodeType.CLICK, xNorm = 0.66f, yNorm = 0.84f, sizeDp = 48f, keyCode = 33, slotId = 8),
                MappingNodeData(id = "m-recall", type = MappingNodeType.CLICK, xNorm = 0.54f, yNorm = 0.86f, sizeDp = 46f, keyCode = 48, slotId = 9)
            )
        )
    }

    fun convertExternalJson(rawJson: String): GameProfileData? = runCatching {
        val obj = JSONObject(rawJson)
        val pkg = obj.optString("packageName", obj.optString("package", GameProfileData.PKG_FREE_FIRE))
        val name = obj.optString("displayName", obj.optString("name", "Imported Mapper"))
        val arr = obj.optJSONArray("nodes") ?: obj.optJSONArray("keys") ?: return null
        val nodes = mutableListOf<MappingNodeData>()
        var nextSlot = 4
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            val x = item.optDouble("xNorm", item.optDouble("x", 0.5)).toFloat().coerceIn(0.05f, 0.95f)
            val y = item.optDouble("yNorm", item.optDouble("y", 0.5)).toFloat().coerceIn(0.05f, 0.95f)
            val key = item.optInt("keyCode", item.optInt("key", 0))
            val slot = if (nextSlot <= 10) nextSlot++ else 16 + (i % 15)
            nodes.add(
                MappingNodeData(
                    id = "imp-${UUID.randomUUID()}",
                    type = MappingNodeType.CLICK,
                    xNorm = x,
                    yNorm = y,
                    keyCode = key,
                    slotId = slot
                )
            )
        }
        GameProfileData(
            id = "imp-${UUID.randomUUID()}",
            packageName = pkg,
            displayName = name,
            nodes = nodes
        )
    }.getOrNull()

    fun backupProfilesToDocuments(context: Context, profiles: List<GameProfileData>, serializer: ProfileSerializer): File? = runCatching {
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        val outDir = File(baseDir, "RelicMousePro/backups").apply { mkdirs() }
        val file = File(outDir, "relic_profiles_backup.relic")
        val json = profiles.joinToString(prefix = "[", postfix = "]", separator = ",") {
            serializer.exportToJson(it)
        }
        file.writeText(json)
        file
    }.getOrNull()
}

