package com.donelist.app.data.backup

import kotlinx.serialization.json.*

object BackupSchemaMigrator {
    fun migrate(root: JsonObject, localHabitNames: Map<String, String> = emptyMap()): JsonObject {
        val version = root["backupSchemaVersion"]?.jsonPrimitive
        require(version != null && !version.isString && version.content.matches(Regex("[1-9][0-9]*"))) {
            "缺少有效备份版本"
        }
        if (version.intOrNull == BACKUP_SCHEMA_VERSION) return root
        if (version.intOrNull == 2) return upgradePlans(root)
        require(version.intOrNull == 1) { "请先升级新版 App 后再导入" }

        val data = requireNotNull(root["data"]).jsonObject
        fun rows(key: String) = requireNotNull(data[key]).jsonArray.map { it.jsonObject }
        val names = localHabitNames + rows("habits").associate {
            requireNotNull(it["id"]).jsonPrimitive.content to requireNotNull(it["name"]).jsonPrimitive.content
        }
        val records = rows("doneRecords").map { row ->
            row.extend {
                put("tag", names[row["habitId"]?.jsonPrimitive?.contentOrNull].orEmpty())
                put("sourceFocusId", JsonNull)
                put("isAiExtracted", false)
                put("userEdited", false)
            }
        }
        val sessions = rows("focusSessions").map { row ->
            val normalized = if (row["mode"] == JsonPrimitive("POMODORO"))
                JsonObject(row + ("mode" to JsonPrimitive("COUNTDOWN"))) else row
            normalized.extend {
                put("reflection", "")
                put("aiIntensity", 1.0)
                put("aiIntensityReason", "")
                put("intensityLocked", false)
                put("source", "TIMER")
                put("extractionStatus", "NONE")
                put("revision", 1)
            }
        }
        val preferences = requireNotNull(data["preferences"]).jsonObject.extend {
            put("colorPalette", "EMERALD")
            put("countdownBreakReminder", false)
        }
        val migrated = data.extend {
            put("unlockedLandmarks", JsonArray(emptyList()))
            put("hiddenTags", JsonArray(emptyList()))
        }
        return upgradePlans(JsonObject(root + mapOf(
            "backupSchemaVersion" to JsonPrimitive(2),
            "data" to JsonObject(migrated + mapOf("doneRecords" to JsonArray(records),
                "focusSessions" to JsonArray(sessions), "preferences" to preferences))
        )))
    }

    private fun upgradePlans(root: JsonObject): JsonObject {
        val data = root.getValue("data").jsonObject
        fun rows(name: String) = JsonArray(data.getValue(name).jsonArray.map { row ->
            row.jsonObject.extend {
                put("planItemId", JsonNull)
                put("matchedSubstepsJson", "[]")
                if (name == "focusSessions") put("planMatchLocked", false)
            }
        })
        val next = data.extend {
            put("weeklyPlans", JsonArray(emptyList()))
            put("planItems", JsonArray(emptyList()))
        }
        return JsonObject(root + mapOf("backupSchemaVersion" to JsonPrimitive(3),
            "data" to JsonObject(next + mapOf("focusSessions" to rows("focusSessions"),
                "doneRecords" to rows("doneRecords")))))
    }

    private fun JsonObject.extend(fields: JsonObjectBuilder.() -> Unit): JsonObject {
        val additions = buildJsonObject(fields)
        require(additions.keys.none { it in this }) { "备份字段与版本不匹配" }
        return JsonObject(this + additions)
    }
}
