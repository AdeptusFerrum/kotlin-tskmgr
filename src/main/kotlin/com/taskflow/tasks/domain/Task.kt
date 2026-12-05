package com.taskflow.tasks.domain

import kotlinx.serialization.Serializable

@Serializable
enum class TaskStatus { TODO, IN_PROGRESS, DONE }
@Serializable
enum class TaskPriority { LOW, NORMAL, HIGH, URGENT }

@Serializable
data class Task(
    val id: Long,
    val projectId: Long,
    val workspaceId: Long,
    val title: String,
    val description: String,
    val status: TaskStatus,
    val priority: TaskPriority,
    val startDate: String? = null,
    val dueDate: String? = null,
    val createdBy: Long,
    val assigneeId: Long? = null,
    val parentTaskId: Long? = null,
    val estimateMinutes: Int? = null,
    val labels: List<String> = emptyList(),
    val createdAt: String,
    val updatedAt: String,
    val completedAt: String? = null,
)

@Serializable
data class TaskPage(val items: List<Task>, val limit: Int, val offset: Long, val hasMore: Boolean)

@Serializable
data class TaskComment(val id: Long, val taskId: Long, val authorId: Long, val authorLogin: String, val content: String, val createdAt: String, val updatedAt: String)
@Serializable
data class ChecklistItem(val id: Long, val taskId: Long, val text: String, val done: Boolean, val sortOrder: Int, val createdBy: Long)
@Serializable
data class TaskDependency(val taskId: Long, val dependsOnTaskId: Long, val dependsOnTitle: String, val dependsOnStatus: TaskStatus)
@Serializable
data class TaskAnalytics(
    val total: Long,
    val todo: Long,
    val inProgress: Long,
    val done: Long,
    val overdue: Long,
    val dueSoon: Long,
    val completedLast7Days: Long,
    val completionRate: Double,
)
@Serializable
data class AuditEntry(val id: Long, val actorId: Long?, val actorLogin: String?, val entityType: String, val entityId: Long?, val action: String, val changes: String, val createdAt: String)
@Serializable
data class TaskAttachment(val id: Long, val taskId: Long, val uploadedBy: Long, val originalName: String, val contentType: String, val sizeBytes: Long, val createdAt: String)
