package com.taskflow.tasks.api

import com.taskflow.tasks.domain.Task
import com.taskflow.tasks.domain.TaskPage
import com.taskflow.tasks.domain.TaskPriority
import com.taskflow.tasks.domain.TaskStatus
import kotlinx.serialization.Serializable

@Serializable
data class CreateTaskRequest(
    val title: String,
    val description: String = "",
    val status: String = "TODO",
    val priority: String = "NORMAL",
    val projectId: Long? = null,
    val startDate: String? = null,
    val dueDate: String? = null,
    val assigneeId: Long? = null,
    val parentTaskId: Long? = null,
    val estimateMinutes: Int? = null,
    val labels: List<String> = emptyList(),
)

@Serializable
data class UpdateTaskRequest(
    val title: String,
    val description: String = "",
    val status: String = "TODO",
    val priority: String = "NORMAL",
    val startDate: String? = null,
    val dueDate: String? = null,
    val assigneeId: Long? = null,
    val parentTaskId: Long? = null,
    val estimateMinutes: Int? = null,
    val labels: List<String> = emptyList(),
)

/** Stable HTTP representation. The domain model stays independent from transport concerns. */
@Serializable
data class TaskResponse(
    val id: Long,
    val projectId: Long,
    val workspaceId: Long,
    val title: String,
    val description: String,
    val status: String,
    val priority: String,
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

fun Task.toResponse() = TaskResponse(
    id = id,
    projectId = projectId,
    workspaceId = workspaceId,
    title = title,
    description = description,
    status = status.name,
    priority = priority.name,
    startDate = startDate,
    dueDate = dueDate,
    createdBy = createdBy,
    assigneeId = assigneeId,
    parentTaskId = parentTaskId,
    estimateMinutes = estimateMinutes,
    labels = labels,
    createdAt = createdAt,
    updatedAt = updatedAt,
    completedAt = completedAt,
)

@Serializable
data class TaskPageResponse(val items: List<TaskResponse>, val limit: Int, val offset: Long, val hasMore: Boolean)

fun TaskPage.toResponse() = TaskPageResponse(items.map(Task::toResponse), limit, offset, hasMore)

@Serializable data class CreateCommentRequest(val content: String)
@Serializable data class CreateChecklistRequest(val text: String)
@Serializable data class UpdateChecklistRequest(val done: Boolean)
@Serializable data class CreateDependencyRequest(val dependsOnTaskId: Long)
