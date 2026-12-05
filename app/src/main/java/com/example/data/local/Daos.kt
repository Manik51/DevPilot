package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ApiProviderDao {
    @Query("SELECT * FROM api_providers ORDER BY priority ASC, name ASC")
    fun observeAll(): Flow<List<ApiProviderEntity>>

    @Query("SELECT * FROM api_providers ORDER BY priority ASC, name ASC")
    suspend fun getAll(): List<ApiProviderEntity>

    @Query("SELECT * FROM api_providers WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ApiProviderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(provider: ApiProviderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(providers: List<ApiProviderEntity>)

    @Query("DELETE FROM api_providers WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface RoutingRuleDao {
    @Query("SELECT * FROM model_routing_rules")
    fun observeAll(): Flow<List<ModelRoutingRuleEntity>>

    @Query("SELECT * FROM model_routing_rules")
    suspend fun getAll(): List<ModelRoutingRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: ModelRoutingRuleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rules: List<ModelRoutingRuleEntity>)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_sessions ORDER BY updatedAt DESC")
    fun observeSessions(): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :id LIMIT 1")
    suspend fun getSession(id: String): ChatSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: ChatSessionEntity)

    @Query("DELETE FROM chat_sessions WHERE id = :id")
    suspend fun deleteSession(id: String)

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC, id ASC")
    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC, id ASC")
    suspend fun getMessages(sessionId: String): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId")
    suspend fun deleteMessagesForSession(sessionId: String)
}

@Dao
interface SkillDao {
    @Query("SELECT * FROM agent_skills ORDER BY isBuiltIn DESC, name ASC")
    fun observeAll(): Flow<List<AgentSkillEntity>>

    @Query("SELECT * FROM agent_skills")
    suspend fun getAll(): List<AgentSkillEntity>

    @Query("SELECT * FROM agent_skills WHERE enabled = 1")
    suspend fun getEnabled(): List<AgentSkillEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(skill: AgentSkillEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(skills: List<AgentSkillEntity>)

    @Query("DELETE FROM agent_skills WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface McpServerDao {
    @Query("SELECT * FROM mcp_servers ORDER BY name ASC")
    fun observeAll(): Flow<List<McpServerEntity>>

    @Query("SELECT * FROM mcp_servers WHERE enabled = 1")
    suspend fun getEnabled(): List<McpServerEntity>

    @Query("SELECT * FROM mcp_servers WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): McpServerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(server: McpServerEntity)

    @Query("DELETE FROM mcp_servers WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface WorkspaceDao {
    @Query("SELECT * FROM workspace_projects ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<WorkspaceProjectEntity>>

    @Query("SELECT * FROM workspace_projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): WorkspaceProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: WorkspaceProjectEntity)

    @Query("DELETE FROM workspace_projects WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface TelemetryDao {
    @Query("SELECT * FROM workflow_runs ORDER BY startedAt DESC LIMIT 50")
    fun observeWorkflowRuns(): Flow<List<WorkflowRunEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkflowRun(run: WorkflowRunEntity)

    @Query("SELECT * FROM pipeline_runs ORDER BY createdAt DESC LIMIT 50")
    fun observePipelineRuns(): Flow<List<PipelineRunEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPipelineRun(run: PipelineRunEntity)

    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC, id DESC LIMIT 300")
    fun observeAuditLogs(): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC, id DESC LIMIT 500")
    suspend fun getRecentAuditLogs(): List<AuditLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuditLog(log: AuditLogEntity)

    @Query("DELETE FROM audit_logs")
    suspend fun clearAuditLogs()
}

@Dao
interface HarnessLessonDao {
    @Query("SELECT * FROM harness_lessons ORDER BY enabled DESC, timesApplied DESC, createdAt DESC")
    fun observeAll(): Flow<List<HarnessLessonEntity>>

    @Query("SELECT * FROM harness_lessons WHERE enabled = 1 ORDER BY probeScore DESC, timesApplied DESC, createdAt DESC")
    suspend fun getEnabled(): List<HarnessLessonEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(lesson: HarnessLessonEntity)

    @Query("UPDATE harness_lessons SET timesApplied = timesApplied + 1 WHERE id = :id")
    suspend fun incrementApplied(id: String)

    @Query("DELETE FROM harness_lessons WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM harness_lessons")
    suspend fun clearAll()
}
