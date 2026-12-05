package com.taskflow.tasks.data

import com.taskflow.auth.domain.ForbiddenException
import com.taskflow.common.domain.ValidationException
import com.taskflow.tasks.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.sql.Connection
import java.sql.Date
import java.sql.ResultSet
import java.time.LocalDate
import javax.sql.DataSource

class PostgresTaskRepository(private val dataSource: DataSource) : TaskRepository {
    override suspend fun findAll(
        userId: Long,
        workspaceId: Long?,
        projectId: Long?,
        mine: Boolean,
        status: TaskStatus?,
        priority: TaskPriority?,
        query: String?,
        fromDate: String?,
        toDate: String?,
        limit: Int,
        offset: Long,
    ): List<Task> = queryDb { connection ->
        val sql = StringBuilder(
            """
            SELECT t.*, p.workspace_id,
                   COALESCE((SELECT string_agg(tl.label, E'\n' ORDER BY tl.label)
                             FROM task_labels tl WHERE tl.task_id = t.id), '') AS labels_text
            FROM tasks t
            JOIN projects p ON p.id = t.project_id
            JOIN workspace_members wm ON wm.workspace_id = p.workspace_id AND wm.user_id = ?
            WHERE p.archived = FALSE
            """.trimIndent()
        )
        val params = mutableListOf<Any>(userId)
        if (workspaceId != null) { sql.append(" AND p.workspace_id = ?"); params += workspaceId }
        if (projectId != null) { sql.append(" AND p.id = ?"); params += projectId }
        if (mine) {
            sql.append(" AND (t.assignee_id = ? OR (t.assignee_id IS NULL AND t.created_by = ?))")
            params += userId
            params += userId
        }
        if (status != null) { sql.append(" AND t.status = ?"); params += status.name }
        if (priority != null) { sql.append(" AND t.priority = ?"); params += priority.name }
        if (!query.isNullOrBlank()) {
            sql.append(" AND (t.title ILIKE ? OR t.description ILIKE ?)")
            val pattern = "%${escapeLike(query)}%"
            params += pattern
            params += pattern
        }
        if (fromDate != null) { sql.append(" AND (t.due_date IS NULL OR t.due_date >= ?)"); params += Date.valueOf(LocalDate.parse(fromDate)) }
        if (toDate != null) { sql.append(" AND (t.due_date IS NULL OR t.due_date <= ?)"); params += Date.valueOf(LocalDate.parse(toDate)) }
        sql.append(" ORDER BY t.id ASC LIMIT ? OFFSET ?")
        params += limit
        params += offset

        connection.prepareStatement(sql.toString()).use { statement ->
            params.forEachIndexed { index, value -> setParameter(statement, index + 1, value) }
            statement.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.toTask()) } }
        }
    }

    override suspend fun allForSearchIndex(): List<Task> = queryDb { connection ->
        connection.prepareStatement(
            """SELECT t.*, p.workspace_id,
                      COALESCE((SELECT string_agg(tl.label, E'\n' ORDER BY tl.label)
                                FROM task_labels tl WHERE tl.task_id=t.id), '') AS labels_text
               FROM tasks t JOIN projects p ON p.id=t.project_id
               WHERE p.archived=FALSE ORDER BY t.id""".trimIndent()
        ).use { statement ->
            statement.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.toTask()) } }
        }
    }

    override suspend fun workspaceMemberIds(userId: Long, workspaceId: Long): Set<Long> = queryDb { connection ->
        connection.prepareStatement(
            """SELECT target.user_id
               FROM workspace_members requester
               JOIN workspace_members target ON target.workspace_id=requester.workspace_id
               WHERE requester.workspace_id=? AND requester.user_id=?""".trimIndent()
        ).use { statement ->
            statement.setLong(1, workspaceId); statement.setLong(2, userId)
            statement.executeQuery().use { rows -> buildSet { while (rows.next()) add(rows.getLong(1)) } }
        }
    }

    override suspend fun findById(userId: Long, id: Long): Task? = queryDb { connection ->
        findByIdInTransaction(connection, userId, id)
    }

    override suspend fun create(
        userId: Long, projectId: Long, title: String, description: String,
        status: TaskStatus, priority: TaskPriority, startDate: String?, dueDate: String?, assigneeId: Long?,
        parentTaskId: Long?, estimateMinutes: Int?, labels: List<String>,
    ): Task = tx { connection ->
        val workspaceId = requireProjectMember(connection, userId, projectId)
        validateAssignment(connection, workspaceId, assigneeId)
        if (parentTaskId != null) requireSameProject(connection, projectId, parentTaskId)

        val id = connection.prepareStatement(
            """INSERT INTO tasks(project_id, created_by, assignee_id, parent_task_id, title, description,
               status, priority, start_date, due_date, estimate_minutes, completed_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CASE WHEN ? = 'DONE' THEN NOW() ELSE NULL END)
               RETURNING id""".trimIndent()
        ).use { statement ->
            statement.setLong(1, projectId)
            statement.setLong(2, userId)
            statement.setNullableLong(3, assigneeId)
            statement.setNullableLong(4, parentTaskId)
            statement.setString(5, title)
            statement.setString(6, description)
            statement.setString(7, status.name)
            statement.setString(8, priority.name)
            statement.setNullableDate(9, startDate)
            statement.setNullableDate(10, dueDate)
            statement.setNullableInt(11, estimateMinutes)
            statement.setString(12, status.name)
            statement.executeQuery().use { rows -> rows.next(); rows.getLong(1) }
        }
        replaceLabels(connection, id, labels)
        audit(connection, workspaceId, userId, "TASK", id, "CREATED",
            """{"title":${JsonPrimitive(title)},"status":${JsonPrimitive(status.name)}}""")
        if (assigneeId != null && assigneeId != userId) {
            notify(connection, workspaceId, assigneeId, "TASK_ASSIGNED", "A task was assigned to you", title, "/app?task=$id")
        }
        checkNotNull(findByIdInTransaction(connection, userId, id))
    }

    override suspend fun update(
        userId: Long, id: Long, title: String, description: String,
        status: TaskStatus, priority: TaskPriority, startDate: String?, dueDate: String?, assigneeId: Long?,
        parentTaskId: Long?, estimateMinutes: Int?, labels: List<String>,
    ): Task? = tx { connection ->
        val old = findByIdInTransaction(connection, userId, id) ?: return@tx null
        requireCanEditTask(connection, userId, id)
        validateAssignment(connection, old.workspaceId, assigneeId)
        if (parentTaskId != null) {
            if (parentTaskId == id) throw ValidationException("A task cannot be its own parent")
            requireSameProject(connection, old.projectId, parentTaskId)
            ensureNoParentCycle(connection, old.projectId, id, parentTaskId)
        }
        connection.prepareStatement(
            """UPDATE tasks SET title=?, description=?, status=?, priority=?, start_date=?, due_date=?, assignee_id=?,
               parent_task_id=?, estimate_minutes=?, updated_at=NOW(),
               completed_at=CASE WHEN ?='DONE' THEN COALESCE(completed_at,NOW()) ELSE NULL END WHERE id=?""".trimIndent()
        ).use { statement ->
            statement.setString(1, title)
            statement.setString(2, description)
            statement.setString(3, status.name)
            statement.setString(4, priority.name)
            statement.setNullableDate(5, startDate)
            statement.setNullableDate(6, dueDate)
            statement.setNullableLong(7, assigneeId)
            statement.setNullableLong(8, parentTaskId)
            statement.setNullableInt(9, estimateMinutes)
            statement.setString(10, status.name)
            statement.setLong(11, id)
            statement.executeUpdate()
        }
        replaceLabels(connection, id, labels)
        val auditChanges = buildJsonObject {
            put("before", buildJsonObject {
                put("title", old.title)
                put("description", old.description)
                put("status", old.status.name)
                put("priority", old.priority.name)
                if (old.assigneeId == null) put("assigneeId", JsonNull) else put("assigneeId", JsonPrimitive(old.assigneeId))
                if (old.parentTaskId == null) put("parentTaskId", JsonNull) else put("parentTaskId", JsonPrimitive(old.parentTaskId))
                if (old.startDate == null) put("startDate", JsonNull) else put("startDate", JsonPrimitive(old.startDate))
                if (old.dueDate == null) put("dueDate", JsonNull) else put("dueDate", JsonPrimitive(old.dueDate))
                if (old.estimateMinutes == null) put("estimateMinutes", JsonNull) else put("estimateMinutes", JsonPrimitive(old.estimateMinutes))
                put("labels", buildJsonArray { old.labels.forEach { add(JsonPrimitive(it)) } })
            })
            put("after", buildJsonObject {
                put("title", title)
                put("description", description)
                put("status", status.name)
                put("priority", priority.name)
                if (assigneeId == null) put("assigneeId", JsonNull) else put("assigneeId", JsonPrimitive(assigneeId))
                if (parentTaskId == null) put("parentTaskId", JsonNull) else put("parentTaskId", JsonPrimitive(parentTaskId))
                if (startDate == null) put("startDate", JsonNull) else put("startDate", JsonPrimitive(startDate))
                if (dueDate == null) put("dueDate", JsonNull) else put("dueDate", JsonPrimitive(dueDate))
                if (estimateMinutes == null) put("estimateMinutes", JsonNull) else put("estimateMinutes", JsonPrimitive(estimateMinutes))
                put("labels", buildJsonArray { labels.distinct().map { it.trim().lowercase() }.filter { it.isNotEmpty() }.forEach { add(JsonPrimitive(it)) } })
            })
        }
        audit(connection, old.workspaceId, userId, "TASK", id, "UPDATED", auditChanges.toString())
        if (assigneeId != null && assigneeId != userId && assigneeId != old.assigneeId) {
            notify(connection, old.workspaceId, assigneeId, "TASK_ASSIGNED", "A task was assigned to you", title, "/app?task=$id")
        }
        findByIdInTransaction(connection, userId, id)
    }

    override suspend fun delete(userId: Long, id: Long, globalAdmin: Boolean): List<String>? = tx { connection ->
        // Lock both the task and the membership row so deletion cannot race a role downgrade,
        // removal from the workspace, or an attachment upload.
        val oldAndRole = connection.prepareStatement(
            """SELECT t.*,p.workspace_id,wm.member_role,
                      COALESCE((SELECT string_agg(tl.label,E'\n' ORDER BY tl.label) FROM task_labels tl WHERE tl.task_id=t.id),'') AS labels_text
               FROM tasks t JOIN projects p ON p.id=t.project_id
               JOIN workspace_members wm ON wm.workspace_id=p.workspace_id
               WHERE t.id=? AND wm.user_id=? AND p.archived=FALSE
               FOR UPDATE OF t,wm""".trimIndent()
        ).use { statement ->
            statement.setLong(1, id); statement.setLong(2, userId)
            statement.executeQuery().use { rows ->
                if (!rows.next()) null else rows.toTask() to rows.getString("member_role")
            }
        } ?: return@tx null
        val old = oldAndRole.first
        val role = oldAndRole.second
        val mayDelete = globalAdmin || role in setOf("OWNER", "MANAGER") || (role == "MEMBER" && old.createdBy == userId)
        if (!mayDelete) throw ForbiddenException()

        val storedFiles = connection.prepareStatement(
            "SELECT stored_name FROM task_attachments WHERE task_id=? ORDER BY id"
        ).use { statement ->
            statement.setLong(1, id)
            statement.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
        }
        audit(connection, old.workspaceId, userId, "TASK", id, "DELETED",
            """{"title":${JsonPrimitive(old.title)}}""")
        val deleted = connection.prepareStatement("DELETE FROM tasks WHERE id=?").use { statement ->
            statement.setLong(1, id)
            statement.executeUpdate() > 0
        }
        if (deleted) storedFiles else null
    }

    override suspend fun comments(userId: Long, taskId: Long): List<TaskComment> = queryDb { connection ->
        requireTask(connection, userId, taskId)
        connection.prepareStatement(
            """SELECT tc.id, tc.task_id, tc.author_id, u.login, tc.content, tc.created_at, tc.updated_at
               FROM task_comments tc JOIN users u ON u.id=tc.author_id
               WHERE tc.task_id=? ORDER BY tc.created_at, tc.id""".trimIndent()
        ).use { statement ->
            statement.setLong(1, taskId)
            statement.executeQuery().use { rows -> buildList {
                while (rows.next()) add(TaskComment(rows.getLong(1), rows.getLong(2), rows.getLong(3), rows.getString(4),
                    rows.getString(5), rows.getTimestamp(6).toInstant().toString(), rows.getTimestamp(7).toInstant().toString()))
            } }
        }
    }

    override suspend fun addComment(userId: Long, taskId: Long, content: String): TaskComment = tx { connection ->
        val task = requireTask(connection, userId, taskId)
        requireCanEditTask(connection, userId, taskId)
        val id = connection.prepareStatement(
            "INSERT INTO task_comments(task_id,author_id,content) VALUES (?,?,?) RETURNING id"
        ).use { statement ->
            statement.setLong(1, taskId); statement.setLong(2, userId); statement.setString(3, content)
            statement.executeQuery().use { rows -> rows.next(); rows.getLong(1) }
        }
        audit(connection, task.workspaceId, userId, "COMMENT", id, "CREATED", """{"taskId":$taskId}""")
        listOfNotNull(task.createdBy, task.assigneeId).distinct()
            .filter { it != userId && isWorkspaceMember(connection, task.workspaceId, it) }
            .forEach { recipient ->
                notify(connection, task.workspaceId, recipient, "TASK_COMMENT", "New comment", task.title, "/app?task=$taskId")
            }
        connection.prepareStatement(
            """SELECT tc.id,tc.task_id,tc.author_id,u.login,tc.content,tc.created_at,tc.updated_at
               FROM task_comments tc JOIN users u ON u.id=tc.author_id WHERE tc.id=?""".trimIndent()
        ).use { statement ->
            statement.setLong(1, id)
            statement.executeQuery().use { rows ->
                rows.next()
                TaskComment(rows.getLong(1), rows.getLong(2), rows.getLong(3), rows.getString(4), rows.getString(5),
                    rows.getTimestamp(6).toInstant().toString(), rows.getTimestamp(7).toInstant().toString())
            }
        }
    }

    override suspend fun checklist(userId: Long, taskId: Long): List<ChecklistItem> = queryDb { connection ->
        requireTask(connection, userId, taskId)
        connection.prepareStatement(
            "SELECT id,task_id,text,is_done,sort_order,created_by FROM task_checklist_items WHERE task_id=? ORDER BY sort_order,id"
        ).use { statement ->
            statement.setLong(1, taskId)
            statement.executeQuery().use { rows -> buildList {
                while (rows.next()) add(ChecklistItem(rows.getLong(1), rows.getLong(2), rows.getString(3), rows.getBoolean(4), rows.getInt(5), rows.getLong(6)))
            } }
        }
    }

    override suspend fun addChecklistItem(userId: Long, taskId: Long, text: String): ChecklistItem = tx { connection ->
        val task = requireTask(connection, userId, taskId)
        requireCanEditTask(connection, userId, taskId)
        val normalized = text.trim()
        if (normalized.isEmpty() || normalized.length > 300) throw ValidationException("Checklist text must contain 1 to 300 characters")
        val result = connection.prepareStatement(
            """INSERT INTO task_checklist_items(task_id,text,created_by,sort_order)
               VALUES (?,?,?,(SELECT COALESCE(MAX(sort_order),0)+1 FROM task_checklist_items WHERE task_id=?))
               RETURNING id,sort_order""".trimIndent()
        ).use { statement ->
            statement.setLong(1, taskId); statement.setString(2, normalized); statement.setLong(3, userId); statement.setLong(4, taskId)
            statement.executeQuery().use { rows -> rows.next(); rows.getLong(1) to rows.getInt(2) }
        }
        audit(connection, task.workspaceId, userId, "CHECKLIST", result.first, "CREATED", """{"taskId":$taskId}""")
        ChecklistItem(result.first, taskId, normalized, false, result.second, userId)
    }

    override suspend fun updateChecklistItem(userId: Long, taskId: Long, itemId: Long, done: Boolean): ChecklistItem? = tx { connection ->
        val task = requireTask(connection, userId, taskId)
        requireCanEditTask(connection, userId, taskId)
        val changed = connection.prepareStatement("UPDATE task_checklist_items SET is_done=? WHERE id=? AND task_id=?").use { statement ->
            statement.setBoolean(1, done); statement.setLong(2, itemId); statement.setLong(3, taskId); statement.executeUpdate()
        }
        if (changed == 0) return@tx null
        audit(connection, task.workspaceId, userId, "CHECKLIST", itemId, "UPDATED", """{"done":$done}""")
        connection.prepareStatement("SELECT id,task_id,text,is_done,sort_order,created_by FROM task_checklist_items WHERE id=?").use { statement ->
            statement.setLong(1, itemId)
            statement.executeQuery().use { rows ->
                rows.next(); ChecklistItem(rows.getLong(1), rows.getLong(2), rows.getString(3), rows.getBoolean(4), rows.getInt(5), rows.getLong(6))
            }
        }
    }

    override suspend fun dependencies(userId: Long, taskId: Long): List<TaskDependency> = queryDb { connection ->
        requireTask(connection, userId, taskId)
        connection.prepareStatement(
            """SELECT td.task_id,td.depends_on_task_id,t.title,t.status FROM task_dependencies td
               JOIN tasks t ON t.id=td.depends_on_task_id WHERE td.task_id=? ORDER BY t.id""".trimIndent()
        ).use { statement ->
            statement.setLong(1, taskId)
            statement.executeQuery().use { rows -> buildList {
                while (rows.next()) add(TaskDependency(rows.getLong(1), rows.getLong(2), rows.getString(3), TaskStatus.valueOf(rows.getString(4))))
            } }
        }
    }

    override suspend fun addDependency(userId: Long, taskId: Long, dependsOnTaskId: Long): Boolean = tx { connection ->
        val task = requireTask(connection, userId, taskId)
        requireCanEditTask(connection, userId, taskId)
        val dependency = requireTask(connection, userId, dependsOnTaskId)
        if (task.projectId != dependency.projectId) throw ValidationException("Dependencies must belong to the same project")
        if (taskId == dependsOnTaskId) throw ValidationException("A task cannot depend on itself")
        connection.prepareStatement("SELECT pg_advisory_xact_lock(?)").use { ps -> ps.setLong(1, task.projectId); ps.execute() }
        val wouldCycle = connection.prepareStatement(
            """WITH RECURSIVE reachable(id) AS (
                 SELECT depends_on_task_id FROM task_dependencies WHERE task_id=?
                 UNION
                 SELECT td.depends_on_task_id FROM task_dependencies td JOIN reachable r ON td.task_id=r.id
               ) SELECT EXISTS(SELECT 1 FROM reachable WHERE id=?)""".trimIndent()
        ).use { statement ->
            statement.setLong(1, dependsOnTaskId); statement.setLong(2, taskId)
            statement.executeQuery().use { rows -> rows.next(); rows.getBoolean(1) }
        }
        if (wouldCycle) throw ValidationException("This dependency would create a cycle")
        val inserted = connection.prepareStatement(
            "INSERT INTO task_dependencies(task_id,depends_on_task_id,created_by) VALUES (?,?,?) ON CONFLICT DO NOTHING"
        ).use { statement -> statement.setLong(1, taskId); statement.setLong(2, dependsOnTaskId); statement.setLong(3, userId); statement.executeUpdate() > 0 }
        if (inserted) audit(connection, task.workspaceId, userId, "DEPENDENCY", taskId, "ADDED", """{"dependsOnTaskId":$dependsOnTaskId}""")
        inserted
    }

    override suspend fun removeDependency(userId: Long, taskId: Long, dependsOnTaskId: Long): Boolean = tx { connection ->
        val task = requireTask(connection, userId, taskId)
        requireCanEditTask(connection, userId, taskId)
        val deleted = connection.prepareStatement("DELETE FROM task_dependencies WHERE task_id=? AND depends_on_task_id=?").use { statement ->
            statement.setLong(1, taskId); statement.setLong(2, dependsOnTaskId); statement.executeUpdate() > 0
        }
        if (deleted) audit(connection, task.workspaceId, userId, "DEPENDENCY", taskId, "REMOVED", """{"dependsOnTaskId":$dependsOnTaskId}""")
        deleted
    }

    override suspend fun analytics(userId: Long, workspaceId: Long?): TaskAnalytics = queryDb { connection ->
        val sql = """
            SELECT COUNT(*) total,
              COUNT(*) FILTER(WHERE t.status='TODO') todo,
              COUNT(*) FILTER(WHERE t.status='IN_PROGRESS') in_progress,
              COUNT(*) FILTER(WHERE t.status='DONE') done,
              COUNT(*) FILTER(WHERE t.status<>'DONE' AND t.due_date<CURRENT_DATE) overdue,
              COUNT(*) FILTER(WHERE t.status<>'DONE' AND t.due_date BETWEEN CURRENT_DATE AND CURRENT_DATE+7) due_soon,
              COUNT(*) FILTER(WHERE t.status='DONE' AND t.completed_at>=NOW()-INTERVAL '7 days') completed_week
            FROM tasks t JOIN projects p ON p.id=t.project_id
            JOIN workspace_members wm ON wm.workspace_id=p.workspace_id AND wm.user_id=?
            WHERE p.archived=FALSE
              AND (t.assignee_id=? OR (t.assignee_id IS NULL AND t.created_by=?))
              AND (? IS NULL OR p.workspace_id=?)
        """.trimIndent()
        connection.prepareStatement(sql).use { statement ->
            statement.setLong(1, userId); statement.setLong(2, userId); statement.setLong(3, userId)
            statement.setNullableLong(4, workspaceId); statement.setNullableLong(5, workspaceId)
            statement.executeQuery().use { rows ->
                rows.next()
                val total = rows.getLong(1); val done = rows.getLong(4)
                TaskAnalytics(total, rows.getLong(2), rows.getLong(3), done, rows.getLong(5), rows.getLong(6), rows.getLong(7),
                    if (total == 0L) 0.0 else done.toDouble() / total * 100.0)
            }
        }
    }

    override suspend fun calendar(userId: Long, workspaceId: Long?, fromDate: String, toDate: String): List<Task> = queryDb { connection ->
        val sql = StringBuilder(taskSelect()).append(" WHERE wm.user_id=? AND p.archived=FALSE AND (t.assignee_id=? OR (t.assignee_id IS NULL AND t.created_by=?)) AND t.due_date BETWEEN ? AND ?")
        if (workspaceId != null) sql.append(" AND p.workspace_id=?")
        sql.append(" ORDER BY t.due_date,t.priority DESC,t.id LIMIT 500")
        connection.prepareStatement(sql.toString()).use { statement ->
            statement.setLong(1,userId); statement.setLong(2,userId); statement.setLong(3,userId)
            statement.setDate(4,Date.valueOf(LocalDate.parse(fromDate))); statement.setDate(5,Date.valueOf(LocalDate.parse(toDate)))
            if (workspaceId != null) statement.setLong(6,workspaceId)
            statement.executeQuery().use { rows -> buildList { while(rows.next()) add(rows.toTask()) } }
        }
    }

    override suspend fun audit(userId: Long, workspaceId: Long?, limit: Int): List<AuditEntry> = queryDb { connection ->
        connection.prepareStatement(
            """SELECT a.id,a.actor_id,u.login,a.entity_type,a.entity_id,a.action,a.changes::text,a.created_at
               FROM audit_logs a JOIN workspace_members wm ON wm.workspace_id=a.workspace_id AND wm.user_id=?
               LEFT JOIN users u ON u.id=a.actor_id WHERE (? IS NULL OR a.workspace_id=?)
               ORDER BY a.created_at DESC LIMIT ?""".trimIndent()
        ).use { statement ->
            statement.setLong(1,userId); statement.setNullableLong(2,workspaceId); statement.setNullableLong(3,workspaceId); statement.setInt(4,limit)
            statement.executeQuery().use { rows -> buildList {
                while(rows.next()) add(AuditEntry(rows.getLong(1),rows.getNullableLong(2),rows.getString(3),rows.getString(4),rows.getNullableLong(5),rows.getString(6),rows.getString(7),rows.getTimestamp(8).toInstant().toString()))
            } }
        }
    }

    override suspend fun addAttachment(userId: Long, taskId: Long, originalName: String, storedName: String, contentType: String, sizeBytes: Long): TaskAttachment = tx { connection ->
        val task = requireTask(connection,userId,taskId); requireCanEditTask(connection,userId,taskId)
        if (sizeBytes !in 1..10_485_760) throw ValidationException("Attachment must be between 1 byte and 10 MB")
        val result = connection.prepareStatement(
            "INSERT INTO task_attachments(task_id,uploaded_by,original_name,stored_name,content_type,size_bytes) VALUES (?,?,?,?,?,?) RETURNING id,created_at"
        ).use { statement ->
            statement.setLong(1,taskId); statement.setLong(2,userId); statement.setString(3,originalName.take(255)); statement.setString(4,storedName)
            statement.setString(5,contentType.take(160)); statement.setLong(6,sizeBytes)
            statement.executeQuery().use { rows -> rows.next(); rows.getLong(1) to rows.getTimestamp(2).toInstant().toString() }
        }
        audit(connection,task.workspaceId,userId,"ATTACHMENT",result.first,"UPLOADED", """{"taskId":$taskId}""")
        TaskAttachment(result.first,taskId,userId,originalName.take(255),contentType.take(160),sizeBytes,result.second)
    }

    override suspend fun attachments(userId: Long, taskId: Long): List<TaskAttachment> = queryDb { connection ->
        requireTask(connection,userId,taskId)
        connection.prepareStatement("SELECT id,task_id,uploaded_by,original_name,content_type,size_bytes,created_at FROM task_attachments WHERE task_id=? ORDER BY created_at DESC").use { statement ->
            statement.setLong(1,taskId)
            statement.executeQuery().use { rows -> buildList {
                while(rows.next()) add(TaskAttachment(rows.getLong(1),rows.getLong(2),rows.getLong(3),rows.getString(4),rows.getString(5),rows.getLong(6),rows.getTimestamp(7).toInstant().toString()))
            } }
        }
    }

    override suspend fun findAttachment(userId: Long, taskId: Long, attachmentId: Long): Pair<TaskAttachment,String>? = queryDb { connection ->
        connection.prepareStatement(
            """SELECT a.id,a.task_id,a.uploaded_by,a.original_name,a.content_type,a.size_bytes,a.created_at,a.stored_name
               FROM task_attachments a JOIN tasks t ON t.id=a.task_id JOIN projects p ON p.id=t.project_id
               JOIN workspace_members wm ON wm.workspace_id=p.workspace_id
               WHERE a.id=? AND a.task_id=? AND wm.user_id=? AND p.archived=FALSE""".trimIndent()
        ).use { statement ->
            statement.setLong(1,attachmentId); statement.setLong(2,taskId); statement.setLong(3,userId)
            statement.executeQuery().use { rows ->
                if(rows.next()) TaskAttachment(rows.getLong(1),rows.getLong(2),rows.getLong(3),rows.getString(4),rows.getString(5),rows.getLong(6),rows.getTimestamp(7).toInstant().toString()) to rows.getString(8) else null
            }
        }
    }

    override suspend fun deleteAttachment(userId: Long, taskId: Long, attachmentId: Long): String? = tx { connection ->
        val row = connection.prepareStatement(
            """SELECT a.stored_name,a.task_id,p.workspace_id FROM task_attachments a JOIN tasks t ON t.id=a.task_id
               JOIN projects p ON p.id=t.project_id JOIN workspace_members wm ON wm.workspace_id=p.workspace_id
               WHERE a.id=? AND a.task_id=? AND wm.user_id=? AND p.archived=FALSE""".trimIndent()
        ).use { statement ->
            statement.setLong(1,attachmentId); statement.setLong(2,taskId); statement.setLong(3,userId)
            statement.executeQuery().use { rows -> if(rows.next()) Triple(rows.getString(1),rows.getLong(2),rows.getLong(3)) else null }
        } ?: return@tx null
        requireCanEditTask(connection,userId,row.second)
        connection.prepareStatement("DELETE FROM task_attachments WHERE id=?").use { statement -> statement.setLong(1,attachmentId); statement.executeUpdate() }
        audit(connection,row.third,userId,"ATTACHMENT",attachmentId,"DELETED", """{"taskId":${row.second}}""")
        row.first
    }


    private fun taskSelect() = """SELECT t.*,p.workspace_id,
        COALESCE((SELECT string_agg(tl.label,E'\n' ORDER BY tl.label) FROM task_labels tl WHERE tl.task_id=t.id),'') AS labels_text
        FROM tasks t JOIN projects p ON p.id=t.project_id JOIN workspace_members wm ON wm.workspace_id=p.workspace_id""".trimIndent()

    private fun findByIdInTransaction(connection:Connection,userId:Long,id:Long):Task? =
        connection.prepareStatement(taskSelect()+" WHERE t.id=? AND wm.user_id=? AND p.archived=FALSE").use { statement ->
            statement.setLong(1,id); statement.setLong(2,userId)
            statement.executeQuery().use { rows -> if(rows.next()) rows.toTask() else null }
        }

    private fun requireTask(connection:Connection,userId:Long,id:Long):Task =
        findByIdInTransaction(connection,userId,id) ?: throw ValidationException("Task was not found or access is denied")

    private fun requireProjectMember(connection:Connection,userId:Long,projectId:Long):Long =
        connection.prepareStatement("SELECT p.workspace_id FROM projects p JOIN workspace_members wm ON wm.workspace_id=p.workspace_id WHERE p.id=? AND wm.user_id=? AND p.archived=FALSE").use { statement ->
            statement.setLong(1,projectId); statement.setLong(2,userId)
            statement.executeQuery().use { rows ->
                if (rows.next()) {
                    val workspaceId=rows.getLong(1)
                    requireCanEditWorkspace(connection,userId,workspaceId)
                    workspaceId
                } else throw ValidationException("Project was not found or access is denied")
            }
        }

    private fun requireCanEditWorkspace(connection:Connection,userId:Long,workspaceId:Long) {
        connection.prepareStatement("SELECT member_role FROM workspace_members WHERE workspace_id=? AND user_id=?").use { statement ->
            statement.setLong(1,workspaceId); statement.setLong(2,userId)
            statement.executeQuery().use { rows -> if(!rows.next() || rows.getString(1)=="VIEWER") throw ForbiddenException() }
        }
    }

    private fun requireCanEditTask(connection:Connection,userId:Long,taskId:Long) {
        connection.prepareStatement(
            """SELECT wm.member_role FROM tasks t JOIN projects p ON p.id=t.project_id
               JOIN workspace_members wm ON wm.workspace_id=p.workspace_id WHERE t.id=? AND wm.user_id=? AND p.archived=FALSE""".trimIndent()
        ).use { statement ->
            statement.setLong(1,taskId); statement.setLong(2,userId)
            statement.executeQuery().use { rows ->
                val role=if(rows.next()) rows.getString(1) else null
                if(role !in setOf("OWNER","MANAGER","MEMBER")) throw ForbiddenException()
            }
        }
    }

    private fun validateAssignment(connection:Connection,workspaceId:Long,assigneeId:Long?) {
        if(assigneeId==null)return
        connection.prepareStatement("SELECT 1 FROM workspace_members WHERE workspace_id=? AND user_id=?").use { statement ->
            statement.setLong(1,workspaceId); statement.setLong(2,assigneeId)
            statement.executeQuery().use { if(!it.next()) throw ValidationException("Assignee must be a member of the task workspace") }
        }
    }

    private fun requireSameProject(connection:Connection,projectId:Long,otherTaskId:Long) {
        connection.prepareStatement("SELECT 1 FROM tasks WHERE id=? AND project_id=?").use { statement ->
            statement.setLong(1,otherTaskId); statement.setLong(2,projectId)
            statement.executeQuery().use { if(!it.next()) throw ValidationException("Parent task must belong to the same project") }
        }
    }

    private fun ensureNoParentCycle(connection:Connection, projectId:Long, taskId:Long, parentTaskId:Long) {
        connection.prepareStatement("SELECT pg_advisory_xact_lock(?)").use { ps -> ps.setLong(1, projectId); ps.execute() }
        val createsCycle = connection.prepareStatement(
            """WITH RECURSIVE ancestors(id) AS (
                 SELECT parent_task_id FROM tasks WHERE id=? AND parent_task_id IS NOT NULL
                 UNION
                 SELECT t.parent_task_id FROM tasks t JOIN ancestors a ON t.id=a.id WHERE t.parent_task_id IS NOT NULL
               ) SELECT EXISTS(SELECT 1 FROM ancestors WHERE id=?)""".trimIndent()
        ).use { ps -> ps.setLong(1,parentTaskId); ps.setLong(2,taskId); ps.executeQuery().use { rs -> rs.next(); rs.getBoolean(1) } }
        if (createsCycle) throw ValidationException("This parent assignment would create a task hierarchy cycle")
    }

    private fun replaceLabels(connection:Connection,taskId:Long,labels:List<String>) {
        connection.prepareStatement("DELETE FROM task_labels WHERE task_id=?").use { it.setLong(1,taskId); it.executeUpdate() }
        labels.distinct().forEach { raw ->
            val label=raw.trim().lowercase()
            if(label.isNotEmpty()) connection.prepareStatement("INSERT INTO task_labels(task_id,label) VALUES (?,?) ON CONFLICT DO NOTHING").use { statement ->
                statement.setLong(1,taskId); statement.setString(2,label); statement.executeUpdate()
            }
        }
    }

    private fun audit(connection:Connection,workspaceId:Long,actorId:Long,entity:String,entityId:Long,action:String,changes:String) {
        connection.prepareStatement("INSERT INTO audit_logs(workspace_id,actor_id,entity_type,entity_id,action,changes) VALUES (?,?,?,?,?,?::jsonb)").use { statement ->
            statement.setLong(1,workspaceId); statement.setLong(2,actorId); statement.setString(3,entity); statement.setLong(4,entityId)
            statement.setString(5,action); statement.setString(6,changes); statement.executeUpdate()
        }
    }

    private fun isWorkspaceMember(connection: Connection, workspaceId: Long, userId: Long): Boolean =
        connection.prepareStatement("SELECT 1 FROM workspace_members WHERE workspace_id=? AND user_id=?").use { statement ->
            statement.setLong(1, workspaceId)
            statement.setLong(2, userId)
            statement.executeQuery().use { it.next() }
        }

    private fun notify(connection:Connection,workspaceId:Long,userId:Long,type:String,title:String,body:String,link:String) {
        connection.prepareStatement("INSERT INTO notifications(workspace_id,user_id,type,title,body,link) VALUES (?,?,?,?,?,?)").use { statement ->
            statement.setLong(1,workspaceId); statement.setLong(2,userId); statement.setString(3,type); statement.setString(4,title); statement.setString(5,body.take(500)); statement.setString(6,link); statement.executeUpdate()
        }
    }

    private fun escapeLike(text:String)=text.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")
    private fun setParameter(statement:java.sql.PreparedStatement,index:Int,value:Any) {
        when(value){is Long->statement.setLong(index,value);is Int->statement.setInt(index,value);is String->statement.setString(index,value);is Date->statement.setDate(index,value);else->statement.setObject(index,value)}
    }
    private fun java.sql.PreparedStatement.setNullableLong(index:Int,value:Long?){if(value==null)setNull(index,java.sql.Types.BIGINT)else setLong(index,value)}
    private fun java.sql.PreparedStatement.setNullableInt(index:Int,value:Int?){if(value==null)setNull(index,java.sql.Types.INTEGER)else setInt(index,value)}
    private fun java.sql.PreparedStatement.setNullableDate(index:Int,value:String?){if(value==null)setNull(index,java.sql.Types.DATE)else setDate(index,Date.valueOf(LocalDate.parse(value)))}
    private fun ResultSet.getNullableLong(index:Int):Long?=getLong(index).let{if(wasNull())null else it}
    private fun ResultSet.getNullableLong(column:String):Long?=getLong(column).let{if(wasNull())null else it}

    private fun ResultSet.toTask():Task {
        val labels=getString("labels_text").takeIf{it.isNotBlank()}?.split('\n') ?: emptyList()
        return Task(
            id=getLong("id"),projectId=getLong("project_id"),workspaceId=getLong("workspace_id"),title=getString("title"),
            description=getString("description"),status=TaskStatus.valueOf(getString("status")),priority=TaskPriority.valueOf(getString("priority")),
            startDate=getDate("start_date")?.toLocalDate()?.toString(),dueDate=getDate("due_date")?.toLocalDate()?.toString(),createdBy=getNullableLong("created_by")?:0L,
            assigneeId=getNullableLong("assignee_id"),parentTaskId=getNullableLong("parent_task_id"),
            estimateMinutes=getNullableLong("estimate_minutes")?.toInt(),labels=labels,
            createdAt=getTimestamp("created_at").toInstant().toString(),updatedAt=getTimestamp("updated_at").toInstant().toString(),
            completedAt=getTimestamp("completed_at")?.toInstant()?.toString(),
        )
    }

    private suspend fun <T> queryDb(block:(Connection)->T):T=withContext(Dispatchers.IO){dataSource.connection.use(block)}
    private suspend fun <T> tx(block:(Connection)->T):T=withContext(Dispatchers.IO){
        dataSource.connection.use { connection ->
            val previous=connection.autoCommit; connection.autoCommit=false
            try{block(connection).also{connection.commit()}}catch(cause:Throwable){connection.rollback();throw cause}finally{connection.autoCommit=previous}
        }
    }
}
