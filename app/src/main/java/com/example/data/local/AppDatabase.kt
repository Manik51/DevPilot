package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ApiProviderEntity::class,
        ModelRoutingRuleEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        AgentSkillEntity::class,
        McpServerEntity::class,
        WorkspaceProjectEntity::class,
        WorkflowRunEntity::class,
        PipelineRunEntity::class,
        AuditLogEntity::class,
        HarnessLessonEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun apiProviderDao(): ApiProviderDao
    abstract fun routingRuleDao(): RoutingRuleDao
    abstract fun chatDao(): ChatDao
    abstract fun skillDao(): SkillDao
    abstract fun mcpServerDao(): McpServerDao
    abstract fun workspaceDao(): WorkspaceDao
    abstract fun telemetryDao(): TelemetryDao
    abstract fun harnessLessonDao(): HarnessLessonDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "devpilot_mobile.db"
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
