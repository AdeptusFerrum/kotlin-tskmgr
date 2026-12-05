package com.taskflow.tasks.service

import com.taskflow.common.domain.ValidationException
import com.taskflow.tasks.domain.*
import com.taskflow.search.ElasticsearchTaskSearch
import com.taskflow.workspaces.data.PostgresWorkspaceRepository
import java.time.LocalDate

class TaskService(
    private val repository:TaskRepository,
    private val workspaceRepository:PostgresWorkspaceRepository,
    private val changes:TaskChangePublisher,
    private val search:ElasticsearchTaskSearch,
) {
    suspend fun list(userId:Long,workspaceId:Long?,projectId:Long?,mine:Boolean,status:TaskStatus?,priority:TaskPriority?,query:String?,from:String?,to:String?,limit:Int,offset:Long):TaskPage {
        validatePage(limit,offset);validateDateRange(from,to)
        val normalized=query?.trim()?.takeIf{it.isNotEmpty()}
        if(normalized!=null&&normalized.length>120)throw ValidationException("q must be at most 120 characters")
        val rows=repository.findAll(userId,workspaceId,projectId,mine,status,priority,normalized,from,to,limit+1,offset)
        return TaskPage(rows.take(limit),limit,offset,rows.size>limit)
    }
    suspend fun get(userId:Long,id:Long)=repository.findById(userId,id)?:throw TaskNotFoundException(id)

    suspend fun create(userId:Long,projectId:Long?,title:String,description:String,status:TaskStatus,priority:TaskPriority,startDate:String?,dueDate:String?,assigneeId:Long?,parentTaskId:Long?,estimateMinutes:Int?,labels:List<String>):Task {
        val project=projectId?:workspaceRepository.defaultProjectId(userId)?:throw ValidationException("Create a workspace and project before adding tasks")
        validateFields(title,description,startDate,dueDate,estimateMinutes,labels)
        val task=repository.create(userId,project,title.trim(),description.trim(),status,priority,startDate,dueDate,assigneeId,parentTaskId,estimateMinutes,labels)
        search.index(task);changes.publish(TaskChange(TaskChangeType.CREATED,task.id,repository.workspaceMemberIds(userId, task.workspaceId)))
        return task
    }
    suspend fun update(userId:Long,id:Long,title:String,description:String,status:TaskStatus,priority:TaskPriority,startDate:String?,dueDate:String?,assigneeId:Long?,parentTaskId:Long?,estimateMinutes:Int?,labels:List<String>):Task {
        validateFields(title,description,startDate,dueDate,estimateMinutes,labels)
        val before=get(userId,id)
        val updated=repository.update(userId,id,title.trim(),description.trim(),status,priority,startDate,dueDate,assigneeId,parentTaskId,estimateMinutes,labels)?:throw TaskNotFoundException(id)
        search.index(updated);changes.publish(TaskChange(TaskChangeType.UPDATED,id,repository.workspaceMemberIds(userId, updated.workspaceId)))
        return updated
    }
    suspend fun delete(userId:Long,id:Long,globalAdmin:Boolean):List<String> {
        val before=get(userId,id)
        val storedAttachments = repository.delete(userId, id, globalAdmin) ?: throw TaskNotFoundException(id)
        search.delete(id);changes.publish(TaskChange(TaskChangeType.DELETED,id,repository.workspaceMemberIds(userId, before.workspaceId)))
        return storedAttachments
    }
    suspend fun comments(userId:Long,taskId:Long)=repository.comments(userId,taskId)
    suspend fun addComment(userId:Long,taskId:Long,content:String):TaskComment {
        val text=content.trim();if(text.isEmpty()||text.length>4000)throw ValidationException("Comment must contain 1 to 4000 characters")
        val task=get(userId,taskId);val comment=repository.addComment(userId,taskId,text)
        changes.publish(TaskChange(TaskChangeType.COMMENTED,taskId,repository.workspaceMemberIds(userId, task.workspaceId)))
        return comment
    }
    suspend fun checklist(userId:Long,taskId:Long)=repository.checklist(userId,taskId)
    suspend fun addChecklist(userId:Long,taskId:Long,text:String)=repository.addChecklistItem(userId,taskId,text)
    suspend fun updateChecklist(userId:Long,taskId:Long,itemId:Long,done:Boolean)=repository.updateChecklistItem(userId,taskId,itemId,done)?:throw ValidationException("Checklist item was not found")
    suspend fun dependencies(userId:Long,taskId:Long)=repository.dependencies(userId,taskId)
    suspend fun addDependency(userId:Long,taskId:Long,dependsOn:Long)=repository.addDependency(userId,taskId,dependsOn)
    suspend fun removeDependency(userId:Long,taskId:Long,dependsOn:Long)=repository.removeDependency(userId,taskId,dependsOn)
    suspend fun analytics(userId:Long,workspaceId:Long?)=repository.analytics(userId,workspaceId)
    suspend fun calendar(userId:Long,workspaceId:Long?,from:String,to:String):List<Task>{validateDateRange(from,to);return repository.calendar(userId,workspaceId,from!!,to!!)}
    suspend fun audit(userId:Long,workspaceId:Long?,limit:Int)=repository.audit(userId,workspaceId,limit.coerceIn(1,100))
    suspend fun attachments(userId:Long,taskId:Long)=repository.attachments(userId,taskId)
    suspend fun addAttachment(userId:Long,taskId:Long,name:String,stored:String,type:String,size:Long)=repository.addAttachment(userId,taskId,name,stored,type,size)
    suspend fun findAttachment(userId:Long,taskId:Long,attachmentId:Long)=repository.findAttachment(userId,taskId,attachmentId)
    suspend fun deleteAttachment(userId:Long,taskId:Long,id:Long)=repository.deleteAttachment(userId,taskId,id)
    suspend fun search(userId:Long,workspaceId:Long,projectId:Long?,q:String):List<Task> {
        if(!workspaceRepository.list(userId).any{it.id==workspaceId})throw ValidationException("Workspace was not found or access is denied")
        if(search.needsReindex()) search.rebuild(repository.allForSearchIndex())
        val ids=search.search(workspaceId,projectId,q)
        if(ids==null)return repository.findAll(userId,workspaceId,projectId,false,null,null,q,null,null,100,0)
        return ids.mapNotNull { repository.findById(userId,it) }.filter { projectId==null || it.projectId==projectId }
    }
    private fun validatePage(limit:Int,offset:Long){if(limit !in 1..100)throw ValidationException("limit must be between 1 and 100");if(offset !in 0..1_000_000L)throw ValidationException("offset must be between 0 and 1000000")}
    private fun validateFields(title:String,description:String,startDate:String?,dueDate:String?,estimate:Int?,labels:List<String>){
        if(title.trim().isEmpty()||title.trim().length>200)throw ValidationException("title must contain 1 to 200 characters")
        if(description.length>2000)throw ValidationException("description must be at most 2000 characters")
        val parsedStart = startDate?.let { try { LocalDate.parse(it) } catch (_:Exception) { throw ValidationException("startDate must use YYYY-MM-DD format") } }
        val parsedDue = dueDate?.let { try { LocalDate.parse(it) } catch (_:Exception) { throw ValidationException("dueDate must use YYYY-MM-DD format") } }
        if(parsedStart != null && parsedDue != null && parsedStart.isAfter(parsedDue)) throw ValidationException("startDate cannot be after dueDate")
        if(estimate!=null&&estimate !in 1..100_000)throw ValidationException("estimateMinutes must be between 1 and 100000")
        if(labels.size>10||labels.any{it.trim().isEmpty()||it.trim().length>32||it.contains('\n')})throw ValidationException("Use at most 10 labels, each containing 1 to 32 characters")
    }
    private fun validateDateRange(from:String?,to:String?){
        val start=from?.let{try{LocalDate.parse(it)}catch(_:Exception){throw ValidationException("from must use YYYY-MM-DD format")}}
        val end=to?.let{try{LocalDate.parse(it)}catch(_:Exception){throw ValidationException("to must use YYYY-MM-DD format")}}
        if(start!=null&&end!=null&&(end.isBefore(start)||end.isAfter(start.plusDays(180))))throw ValidationException("Date range must be ordered and no longer than 180 days")
    }
}
