package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.model.MediaAttachment
import com.example.data.model.MediaKind
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "chat_sessions")
data class ChatSessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val providerName: String,
    val modelId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val isPinned: Boolean = false,
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("sessionId")],
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val role: String, // "user" or "assistant"
    val content: String,
    val attachmentsJson: String = "[]",
    val modelUsed: String = "",
    val providerName: String = "",
    val tokenInfo: String = "",
    val memorySavedNote: String = "",
    val isError: Boolean = false,
    val createdAt: Long,
) {
    fun parsedAttachments(): List<MediaAttachment> {
        if (attachmentsJson.isBlank() || attachmentsJson == "[]") return emptyList()
        return runCatching {
            val arr = JSONArray(attachmentsJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        MediaAttachment(
                            id = obj.optString("id"),
                            localPath = obj.optString("localPath"),
                            displayName = obj.optString("displayName"),
                            mimeType = obj.optString("mimeType"),
                            kind = runCatching {
                                MediaKind.valueOf(obj.optString("kind", "IMAGE"))
                            }.getOrDefault(MediaKind.IMAGE),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            durationMs = obj.optLong("durationMs", 0L),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        fun serializeAttachments(list: List<MediaAttachment>): String {
            val arr = JSONArray()
            list.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("localPath", item.localPath)
                        put("displayName", item.displayName)
                        put("mimeType", item.mimeType)
                        put("kind", item.kind.name)
                        put("sizeBytes", item.sizeBytes)
                        put("durationMs", item.durationMs)
                    }
                )
            }
            return arr.toString()
        }
    }
}

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey val id: String,
    val content: String,
    val category: String,
    val isEnabled: Boolean = true,
    val createdAt: Long,
    val updatedAt: Long,
)
