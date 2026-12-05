package com.taskflow.tasks.domain

interface TaskRepository {
    /** Returns active tasks used to rebuild the search index. Access to indexed results is still checked by the repository. */
    suspend fun allForSearchIndex(): List<Task>
    suspend fun findAll(userId: Long, workspaceId: Long?, projectId: Long?, mine: Boolean, status: TaskStatus?, priority: TaskPriority?, query: String?, fromDate: String?, toDate: String?, limit: Int, offset: Long): List<Task>
    suspend fun findById(userId: Long, id: Long): Task?
    suspend fun workspaceMemberIds(userId: Long, workspaceId: Long): Set<Long>
    suspend fun create(userId: Long, projectId: Long, title: String, description: String, status: TaskStatus, priority: TaskPriority, startDate: String?, dueDate: String?, assigneeId: Long?, parentTaskId: Long?, estimateMinutes: Int?, labels: List<String>): Task
    suspend fun update(userId: Long, id: Long, title: String, description: String, status: TaskStatus, priority: TaskPriority, startDate: String?, dueDate: String?, assigneeId: Long?, parentTaskId: Long?, estimateMinutes: Int?, labels: List<String>): Task?
    /** Returns stored attachment names atomically with deletion, or null when the task disappeared. */
    suspend fun delete(userId: Long, id: Long, globalAdmin: Boolean): List<String>?
    suspend fun comments(userId: Long, taskId: Long): List<TaskComment>
    suspend fun addComment(userId: Long, taskId: Long, content: String): TaskComment
    suspend fun checklist(userId: Long, taskId: Long): List<ChecklistItem>
    suspend fun addChecklistItem(userId: Long, taskId: Long, text: String): ChecklistItem
    suspend fun updateChecklistItem(userId: Long, taskId: Long, itemId: Long, done: Boolean): ChecklistItem?
    suspend fun dependencies(userId: Long, taskId: Long): List<TaskDependency>
    suspend fun addDependency(userId: Long, taskId: Long, dependsOnTaskId: Long): Boolean
    suspend fun removeDependency(userId: Long, taskId: Long, dependsOnTaskId: Long): Boolean
    suspend fun analytics(userId: Long, workspaceId: Long?): TaskAnalytics
    suspend fun calendar(userId: Long, workspaceId: Long?, fromDate: String, toDate: String): List<Task>
    suspend fun audit(userId: Long, workspaceId: Long?, limit: Int): List<AuditEntry>
    suspend fun addAttachment(userId: Long, taskId: Long, originalName: String, storedName: String, contentType: String, sizeBytes: Long): TaskAttachment
    suspend fun attachments(userId: Long, taskId: Long): List<TaskAttachment>
    suspend fun findAttachment(userId: Long, taskId: Long, attachmentId: Long): Pair<TaskAttachment, String>?
    suspend fun deleteAttachment(userId: Long, taskId: Long, attachmentId: Long): String?
}
