# Kotlin serialization and persisted enum names (Room, DataStore and backups).
-keep @kotlinx.serialization.Serializable class com.donelist.app.** { *; }
-keep class com.donelist.app.**$$serializer { *; }
-keep class com.donelist.app.**$Companion { *; }
-keep enum com.donelist.app.domain.model.* { *; }
-keep enum com.donelist.app.data.local.prefs.ActiveFocus$Phase { *; }

# Room database, generated implementations, DAO contracts and entities.
-keep class com.donelist.app.data.local.DoneListDatabase { *; }
-keep class com.donelist.app.data.local.DoneListDatabase_Impl { *; }
-keep class com.donelist.app.data.local.dao.*Dao { *; }
-keep class com.donelist.app.data.local.dao.*Dao_Impl { *; }
-keep @androidx.room.Entity class com.donelist.app.data.local.entity.* { *; }

# Android and Glance entry points.
-keep class com.donelist.app.DoneListApplication { *; }
-keep class com.donelist.app.MainActivity { *; }
-keep class com.donelist.app.service.FocusTimerService { *; }
-keep class com.donelist.app.service.FocusAlarmReceiver { *; }
-keep class com.donelist.app.widget.DayCutoffReceiver { *; }
-keep class com.donelist.app.widget.DoneListWidget { *; }
-keep class com.donelist.app.widget.DoneListWidgetReceiver { *; }
