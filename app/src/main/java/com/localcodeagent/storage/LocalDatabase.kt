package com.localcodeagent.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class ConversationEntity(
    val id: Long,
    val title: String,
    val projectPath: String?,
    val updatedAt: Long
)

data class ChatMessageEntity(
    val id: Long,
    val conversationId: Long,
    val role: String, // "user", "assistant", "tool", "system"
    val content: String,
    val toolName: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

data class FileSnapshotEntity(
    val id: Long,
    val projectPath: String,
    val relativePath: String,
    val previousContent: String?,
    val existedBefore: Boolean,
    val description: String,
    val createdAt: Long
)

data class ProjectEntity(
    val id: Long,
    val name: String,
    val rootPath: String,
    val treeUri: String?,
    val lastOpenedAt: Long
)

class LocalDatabase(context: Context) : SQLiteOpenHelper(
    context,
    "local_code_agent.db",
    null,
    1
) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE conversations (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                project_path TEXT,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                conversation_id INTEGER NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                tool_name TEXT,
                created_at INTEGER NOT NULL,
                FOREIGN KEY(conversation_id) REFERENCES conversations(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE file_snapshots (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                project_path TEXT NOT NULL,
                relative_path TEXT NOT NULL,
                previous_content TEXT,
                existed_before INTEGER NOT NULL,
                description TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE authorized_projects (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                root_path TEXT NOT NULL UNIQUE,
                tree_uri TEXT,
                last_opened_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_messages_conv ON messages(conversation_id, created_at)")
        db.execSQL("CREATE INDEX idx_snapshots_proj ON file_snapshots(project_path, created_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun createConversation(title: String, projectPath: String?): Long {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("title", title)
            put("project_path", projectPath)
            put("updated_at", now)
        }
        return writableDatabase.insert("conversations", null, cv)
    }

    fun listConversations(): List<ConversationEntity> {
        val list = mutableListOf<ConversationEntity>()
        readableDatabase.rawQuery(
            "SELECT id, title, project_path, updated_at FROM conversations ORDER BY updated_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    ConversationEntity(
                        id = c.getLong(0),
                        title = c.getString(1),
                        projectPath = c.getString(2),
                        updatedAt = c.getLong(3)
                    )
                )
            }
        }
        return list
    }

    fun deleteConversation(conversationId: Long) {
        writableDatabase.delete("conversations", "id = ?", arrayOf(conversationId.toString()))
    }

    fun appendMessage(
        conversationId: Long,
        role: String,
        content: String,
        toolName: String? = null
    ): Long {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("conversation_id", conversationId)
            put("role", role)
            put("content", content)
            put("tool_name", toolName)
            put("created_at", now)
        }
        val id = writableDatabase.insert("messages", null, cv)
        val updateConv = ContentValues().apply { put("updated_at", now) }
        writableDatabase.update("conversations", updateConv, "id = ?", arrayOf(conversationId.toString()))
        return id
    }

    fun getMessages(conversationId: Long): List<ChatMessageEntity> {
        val list = mutableListOf<ChatMessageEntity>()
        readableDatabase.rawQuery(
            "SELECT id, conversation_id, role, content, tool_name, created_at FROM messages WHERE conversation_id = ? ORDER BY id ASC",
            arrayOf(conversationId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    ChatMessageEntity(
                        id = c.getLong(0),
                        conversationId = c.getLong(1),
                        role = c.getString(2),
                        content = c.getString(3),
                        toolName = c.getString(4),
                        createdAt = c.getLong(5)
                    )
                )
            }
        }
        return list
    }

    fun saveFileSnapshot(
        projectPath: String,
        relativePath: String,
        previousContent: String?,
        existedBefore: Boolean,
        description: String
    ): Long {
        val cv = ContentValues().apply {
            put("project_path", projectPath)
            put("relative_path", relativePath)
            put("previous_content", previousContent)
            put("existed_before", if (existedBefore) 1 else 0)
            put("description", description)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("file_snapshots", null, cv)
    }

    fun listSnapshots(projectPath: String, limit: Int = 30): List<FileSnapshotEntity> {
        val list = mutableListOf<FileSnapshotEntity>()
        readableDatabase.rawQuery(
            """
            SELECT id, project_path, relative_path, previous_content, existed_before, description, created_at
            FROM file_snapshots WHERE project_path = ? ORDER BY id DESC LIMIT ?
            """.trimIndent(),
            arrayOf(projectPath, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    FileSnapshotEntity(
                        id = c.getLong(0),
                        projectPath = c.getString(1),
                        relativePath = c.getString(2),
                        previousContent = c.getString(3),
                        existedBefore = c.getInt(4) == 1,
                        description = c.getString(5),
                        createdAt = c.getLong(6)
                    )
                )
            }
        }
        return list
    }

    fun deleteSnapshot(snapshotId: Long) {
        writableDatabase.delete("file_snapshots", "id = ?", arrayOf(snapshotId.toString()))
    }

    fun upsertProject(name: String, rootPath: String, treeUri: String? = null) {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("name", name)
            put("root_path", rootPath)
            put("tree_uri", treeUri)
            put("last_opened_at", now)
        }
        writableDatabase.insertWithOnConflict(
            "authorized_projects",
            null,
            cv,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun listProjects(): List<ProjectEntity> {
        val list = mutableListOf<ProjectEntity>()
        readableDatabase.rawQuery(
            "SELECT id, name, root_path, tree_uri, last_opened_at FROM authorized_projects ORDER BY last_opened_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    ProjectEntity(
                        id = c.getLong(0),
                        name = c.getString(1),
                        rootPath = c.getString(2),
                        treeUri = c.getString(3),
                        lastOpenedAt = c.getLong(4)
                    )
                )
            }
        }
        return list
    }
}
