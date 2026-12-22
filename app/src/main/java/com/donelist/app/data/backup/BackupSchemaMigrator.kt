package com.donelist.app.data.backup

import kotlinx.serialization.json.*

object BackupSchemaMigrator {
    fun migrate(root: JsonObject, localHabitNames: Map<String, String> = emptyMap()): JsonObject {
        val version = root["backupSchemaVersion"]?.jsonPrimitive
        require(version != null && !version.isString && version.content.matches(Regex("[1-9][0-9]*"))) {
            "缺少有效备份版本"
        }
        require(version.intOrNull in 1..BACKUP_SCHEMA_VERSION) { "请先升级新版 App 后再导入" }
        var result = root
        fun current() = result.getValue("backupSchemaVersion").jsonPrimitive.int
        if (current() == 1) result = upgrade1To2(result, localHabitNames)
        if (current() == 2) result = upgrade2To3(result)
        if (current() == 3) result = upgrade3To4(result)
        if (current() == 4) result = JsonObject(result + ("backupSchemaVersion" to JsonPrimitive(5)))
        require(current() == BACKUP_SCHEMA_VERSION)
        return result
    }

    private fun upgrade1To2(root: JsonObject, localHabitNames: Map<String, String>): JsonObject {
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
        return JsonObject(root + mapOf(
            "backupSchemaVersion" to JsonPrimitive(2),
            "data" to JsonObject(migrated + mapOf("doneRecords" to JsonArray(records),
                "focusSessions" to JsonArray(sessions), "preferences" to preferences))
        ))
    }

    private fun upgrade2To3(root: JsonObject): JsonObject {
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

    private fun upgrade3To4(root: JsonObject): JsonObject {
        val data = root.getValue("data").jsonObject
        val links = data.getValue("focusSessions").jsonArray.mapNotNull {
            val row = it.jsonObject
            val item = row.getValue("planItemId")
            if (item == JsonNull) return@mapNotNull null
            buildJsonObject {
                put("sessionId", row.getValue("id"))
                put("planItemId", item)
                put("allocatedSeconds", row.getValue("actualSeconds"))
                put("matchedSubstepsJson", row.getValue("matchedSubstepsJson"))
                put("allocationSource", "WEIGHTED")
                put("sortOrder", 0)
            }
        }
        val records = data.getValue("doneRecords").jsonArray.map {
            it.jsonObject.extend { put("planMatchLocked", false) }
        }
        val preferences = data.getValue("preferences").jsonObject.extend {
            put("dayCutoffHour", 0)
            put("hideCompletedBlueprint", false)
            put("skipCompletedOnImport", false)
        }
        val next = data.extend { put("focusPlanLinks", JsonArray(links)) }
        return JsonObject(root + mapOf("backupSchemaVersion" to JsonPrimitive(4),
            "data" to JsonObject(next + mapOf("doneRecords" to JsonArray(records), "preferences" to preferences))))
    }

    private fun JsonObject.extend(fields: JsonObjectBuilder.() -> Unit): JsonObject {
        val additions = buildJsonObject(fields)
        require(additions.keys.none { it in this }) { "备份字段与版本不匹配" }
        return JsonObject(this + additions)
    }
}
