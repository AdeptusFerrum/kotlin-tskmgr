package com.taskflow.notifications.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.sql.Connection
import javax.sql.DataSource

@Serializable
data class UserNotification(
    val id: Long,
    val type: String,
    val title: String,
    val body: String,
    val link: String?,
    val readAt: String?,
    val createdAt: String,
)

class NotificationRepository(private val dataSource: DataSource) {
    suspend fun list(userId: Long, limit: Int = 50): List<UserNotification> = query { c ->
        c.prepareStatement(
            """SELECT n.id,n.type,n.title,n.body,n.link,n.read_at,n.created_at
               FROM notifications n
               WHERE n.user_id=? AND (n.workspace_id IS NULL OR EXISTS (
                   SELECT 1 FROM workspace_members wm WHERE wm.workspace_id=n.workspace_id AND wm.user_id=?
               ))
               ORDER BY n.created_at DESC LIMIT ?""".trimIndent()
        ).use { ps ->
            ps.setLong(1, userId)
            ps.setLong(2, userId)
            ps.setInt(3, limit.coerceIn(1, 100))
            ps.executeQuery().use { rs -> buildList {
                while (rs.next()) add(
                    UserNotification(
                        rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getTimestamp(6)?.toInstant()?.toString(), rs.getTimestamp(7).toInstant().toString(),
                    )
                )
            } }
        }
    }

    suspend fun unreadCount(userId: Long): Long = query { c ->
        c.prepareStatement(
            """SELECT COUNT(*) FROM notifications n
               WHERE n.user_id=? AND n.read_at IS NULL AND (n.workspace_id IS NULL OR EXISTS (
                   SELECT 1 FROM workspace_members wm WHERE wm.workspace_id=n.workspace_id AND wm.user_id=?
               ))""".trimIndent()
        ).use { ps ->
            ps.setLong(1, userId)
            ps.setLong(2, userId)
            ps.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
        }
    }

    suspend fun markRead(userId: Long, id: Long): Boolean = query { c ->
        c.prepareStatement(
            """UPDATE notifications n SET read_at=COALESCE(n.read_at,NOW())
               WHERE n.id=? AND n.user_id=? AND (n.workspace_id IS NULL OR EXISTS (
                   SELECT 1 FROM workspace_members wm WHERE wm.workspace_id=n.workspace_id AND wm.user_id=?
               ))""".trimIndent()
        ).use { ps ->
            ps.setLong(1, id)
            ps.setLong(2, userId)
            ps.setLong(3, userId)
            ps.executeUpdate() > 0
        }
    }

    suspend fun markAllRead(userId: Long): Int = query { c ->
        c.prepareStatement(
            """UPDATE notifications n SET read_at=NOW()
               WHERE n.user_id=? AND n.read_at IS NULL AND (n.workspace_id IS NULL OR EXISTS (
                   SELECT 1 FROM workspace_members wm WHERE wm.workspace_id=n.workspace_id AND wm.user_id=?
               ))""".trimIndent()
        ).use { ps ->
            ps.setLong(1, userId)
            ps.setLong(2, userId)
            ps.executeUpdate()
        }
    }

    private suspend fun <T> query(block: (Connection) -> T): T =
        withContext(Dispatchers.IO) { dataSource.connection.use(block) }
}
