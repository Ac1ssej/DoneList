package com.donelist.app.data.backup

import kotlinx.serialization.json.*

object BackupSchemaMigrator {
    fun migrate(root: JsonObject): JsonObject {
        val version = root["backupSchemaVersion"]?.jsonPrimitive
        require(version != null && !version.isString && version.content.matches(Regex("[1-9][0-9]*"))) {
            "缺少有效备份版本"
        }
        // Version 1 is the first published format. Add each older-to-newer step here.
        return when (version.intOrNull) {
            BACKUP_SCHEMA_VERSION -> root
            else -> throw IllegalArgumentException("请先升级新版 App 后再导入")
        }
    }
}
